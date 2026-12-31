#!/usr/bin/env python3
"""Generate an OpenVEX document for the simis-cms-db container image.

WHY THIS EXISTS
---------------
Every HIGH/CRITICAL Trivy finding on `simis-cms-db` is a Debian bookworm OS package
with NO fixed version available -- there is nothing to upgrade to (see docker/db/README.md).
A customer scanning the published image therefore sees a wall of red with no context.
VEX (Vulnerability Exploitability eXchange) is the machine-readable way to say
"present, but not exploitable here, and here is why" so their scanner can suppress it
honestly rather than us asking them to read a README.

HONESTY RULES (the whole point -- a VEX that overclaims is worse than no VEX)
----------------------------------------------------------------------------
1. `not_affected` is asserted ONLY where there is a concrete, checkable reason, and every
   claim carries an impact_statement saying what was verified.
2. Anything not covered by the policy below falls through to `under_investigation`.
   Silence/uncertainty is never rendered as "not affected".
3. Claims are scoped to the image AS SHIPPED AND CONFIGURED. If an operator enables
   PL/Perl, creates postgis_raster, or uses PostgreSQL's xml type, the corresponding
   statements no longer hold -- this is stated in the document itself.
4. The policy tables below and the committed document are two copies of the same triage
   decisions. ADDING A STATEMENT BY HAND WITHOUT ADDING ITS REASONING HERE IS THE ONE
   EDIT THAT BREAKS THIS TOOL: the statement keeps working, so nothing complains, and the
   next regeneration quietly downgrades it to under_investigation -- which suppresses
   nothing. That is what happened by 2026-08-26, to eight CVEs at once. Both directions
   are now held together by test_policy_reproduces_every_committed_statement, which
   regenerates from the document's own contents and demands the statements back exactly.

Update the committed document (adds what the alert feed shows, keeps everything else):
    python3 tools/generate-db-vex.py

By default the run MERGES into the existing document rather than rebuilding it. The alert
feed is not an inventory of the image: triaged alerts are dismissed in code scanning
(docker/db/README.md, "Triaged alerts are dismissed"), so the open alerts are only the
untriaged remainder, while the scan gate reads this document against the image itself.
Rebuilding from the feed therefore always lost the triaged statements and ran into the
shrink guard, and every pending .trivyignore entry had to be turned into a statement by
hand. A merge keeps every existing statement exactly as written, adds one for each CVE the
feed shows that the document lacks, and re-derives an existing statement only when the feed
shows a package it does not cover yet -- so a newly affected, unanalysed package still
downgrades the statement to under_investigation instead of inheriting a claim it was never
assessed for -- or when it is still under_investigation, so a pending CVE picks up its triage
once that is written into CVE_POLICY. Statements are never dropped by a merge; retiring one
is a deliberate edit.
`--replace` keeps the old whole-document rebuild, still behind the shrink guard.

The script writes the document itself rather than being redirected into it. That is
deliberate. `> the-file` truncates the target before this process even starts, so a
refusal to write cannot protect a file the shell has already emptied -- and the one
failure this tool must never have is quietly replacing 50-odd suppressions with none.
Owning the write is what makes the guards in write_document() worth anything.

Exit codes: 0 = a document was written or there was nothing to change, 1 = a write was
refused by the guards in write_document() or the existing document could not be merged into,
2 = the alert source could not be read. A generator that never
reached its input has not decided anything, and must not be mistaken for one that
looked at the alerts and refused.
"""

import argparse
import datetime
import json
import os
import re
import subprocess
import sys
import tempfile
from collections import OrderedDict

REPO = "SimisRnD/simis-cms"
# Bare, deliberately. Trivy matches VEX identifiers by PURL, and any qualifier present in
# the statement must also match what it scanned -- a mismatch is skipped in silence, with
# no warning, and the CVE simply stays unsuppressed. See package_purl() below for the
# whole story; the product identifier carried `?repository_url=ghcr.io/simisrnd` and was
# stripped by hand in 4a2bde1e, the commit that first made the gate enforce.
PRODUCT_PURL = "pkg:oci/simis-cms-db"
VEX_ID = "https://github.com/SimisRnD/simis-cms/docker/db/vex/simis-cms-db"
DEFAULT_OUTPUT = "docker/db/vex/simis-cms-db.openvex.json"
AUTHOR = "SimIS Inc. (SimIS CMS maintainers)"

NOT_IN_PATH = "vulnerable_code_not_in_execute_path"
NOT_PRESENT = "vulnerable_code_not_present"
# Used where the flaw is real and reachable in principle, but the image removes the
# precondition it needs -- a mitigation baked into the build, not an absence.
INLINE_MITIGATIONS = "inline_mitigations_already_exist"
# Used where the vulnerable code does run, but only on input an attacker cannot supply.
CANNOT_CONTROL = "vulnerable_code_cannot_be_controlled_by_adversary"

# --- Justification policy -----------------------------------------------------------
# Each entry: reason string shown as the statement's impact_statement.
# Verified against upstream/main: the schema issues only `CREATE EXTENSION postgis`
# (vector); postgis_raster is never created; postgresql-plperl is not installed by
# docker/db/Dockerfile; the schema declares no xml columns and the app calls no
# XML/xpath functions.

# libgdal39 is the PGDG build of GDAL that postgresql-17-postgis-3 now depends on; libgdal32
# (Debian's own) is kept so statements already written for it still regenerate.
GDAL_CHAIN = {
    "libgdal32", "libgdal39", "gdal-plugins", "gdal-data", "libaom3", "libheif1", "libde265-0",
    "libhdf5-103-1", "libhdf5-hl-100", "libcurl3-gnutls", "libexpat1", "libcfitsio10",
    "libjxl0.7",
}

# These four were in GDAL_CHAIN until 2026-11-08, but they are not GDAL-only. Vector PostGIS's
# postgis-3.so links PROJ (libproj.so.25), and PROJ links libsqlite3, libtiff and libcurl4
# (which brings libssh2), so all four are loaded into the database server -- checked with ldd
# against the image built from docker/db/Dockerfile. GDAL_REASON's "never loaded" is false for
# them. libsqlite3 and libtiff code does run there, so their CVEs are triaged one at a time in
# CVE_POLICY; libcurl4 and libssh2 are loaded but never called, which PROJ_NETWORK_OFF covers.
# test_libraries_proj_loads_are_kept_out_of_the_gdal_rule() keeps them out of GDAL_CHAIN.
PROJ_LOADED = {"libsqlite3-0", "libtiff6", "libcurl4", "libssh2-1"}
GDAL_REASON = (
    "Present only as a transitive dependency of the PostGIS package's GDAL stack. The "
    "database enables vector PostGIS only (`CREATE EXTENSION postgis`); postgis_raster is "
    "never created, so GDAL's raster/image decoders, its remote-dataset (curl/ssh2) drivers "
    "and its embedded SQLite/HDF5/XML readers are never loaded or reachable from SQL."
)

PERL_PKGS = {"perl", "perl-base", "perl-modules-5.36", "libperl5.36"}
PERL_REASON = (
    "Perl is present as a Debian base/tooling dependency but is never executed at runtime: "
    "the image does not install postgresql-17-plperl, so the database engine cannot invoke "
    "Perl, and the container entrypoint is the stock postgres shell entrypoint, not a Perl "
    "script. No process in the running container executes these modules."
)

LIBXML2_REASON = (
    "PostgreSQL only enters libxml2 through the `xml` data type and the xpath()/xmltable() "
    "family. The shipped schema declares no xml columns and the application issues no XML "
    "functions, so the parser is never invoked. (GDAL's XML drivers are likewise unreachable "
    "- see the PostGIS/GDAL rationale.)"
)

# CVE-specific overrides take precedence over package rules.
#
# The split between this table and PACKAGE_POLICY is the honesty rule in structural form.
# A PACKAGE_POLICY entry generalises: it claims the reason holds for every CVE in that
# package, including ones not yet published, so it is only honest where the package as a
# whole is unreachable (the GDAL stack is never loaded, Perl never executes, the libxml2
# parser is never entered). The entries below are each about one specific function, binary
# or API inside an otherwise-live package -- infocmp, libblkid's DOS prober, mount's setuid
# transition, OpenSSL's QUIC listener, sar/sadc, pathname-based ACL calls, gzip decompressing
# init scripts, libldap's client path. Those reasons say nothing about the next CVE in the
# same package, so they are keyed by CVE and a new CVE in ncurses or util-linux still falls
# through to under_investigation, which is the correct default.
#
# Each impact_statement below is the triage that was recorded for that CVE by hand in
# docker/db/vex/simis-cms-db.openvex.json. They are transcribed, not re-derived: this table
# exists so a regeneration reproduces those decisions instead of silently downgrading them
# to under_investigation. test_policy_reproduces_every_committed_statement() holds the two
# in sync.
# Shared by the MariaDB server CVEs below: what the two flagged packages are doing in a
# PostgreSQL image at all.
MARIADB_CLIENT_ONLY = (
    "Both arrive only as dependencies of the PostGIS install's GDAL stack: GDAL's shared library "
    "(packaged as libgdal39 at the time of writing) is the sole installed package depending on "
    "libmariadb3 (and libmariadb3 the sole one depending on "
    "mariadb-common), and the only binaries linking libmariadb.so.3 are libgdal and "
    "postgis_raster, which is never created."
)

# Shared by the SQLite CVEs below. libsqlite3 IS loaded into the database server -- through
# vector PostGIS's PROJ dependency, see PROJ_LOADED -- which is why these are triaged per CVE
# rather than by a package rule. Verified against the image built from docker/db/Dockerfile on
# 2026-11-08 (postgresql-17-postgis-3 3.7.0, libproj25 9.9.0, libsqlite3-0 3.40.1-2+deb12u2).
SQLITE_VIA_PROJ = (
    "libsqlite3 is loaded into the database server through vector PostGIS: postgis-3.so links "
    "PROJ (libproj.so.25), which opens its coordinate-system database, /usr/share/proj/proj.db, "
    "with sqlite3_open_v2() to resolve CRS definitions. That is the only SQLite database the "
    "server opens. proj.db ships with the PROJ package and is owned by root, and PostGIS imports "
    "none of PROJ's functions that change where it looks for its database "
    "(proj_context_set_database_path, proj_context_set_search_paths), so no database user can "
    "point it at another file. The other installed packages depending on libsqlite3 are GDAL "
    "and libspatialite (loaded only by postgis_raster, which is never created), libnss3 (pulled "
    "in by GDAL's poppler) and gpg, which nothing runs at runtime."
)

# Shared by the libtiff CVEs below. Same image and versions as above, plus libtiff6
# 4.5.0-6+deb12u4.
TIFF_VIA_PROJ = (
    "libtiff is loaded into the database server through vector PostGIS: postgis-3.so links PROJ "
    "(libproj.so.25), which uses libtiff only to read GeoTIFF grid files. It imports "
    "TIFFClientOpen, TIFFReadDirectory, TIFFReadEncodedStrip/Tile and TIFFGetField, and no write "
    "or TIFFSetField function. No crafted TIFF can reach it. There is no TIFF file anywhere on the "
    "image's filesystem: its seven grids are NTv2 (.gsb) and GTX (.gtx) files, which PROJ reads "
    "with its own code. PROJ's networking is off, so it downloads none. A database user can name "
    "a grid file in a PROJ string passed to ST_Transform() or ST_TransformPipeline(), but only "
    "one already on the server's disk, and placing a file there from SQL needs "
    "pg_write_server_files or superuser, which PostgreSQL's documentation notes can be used to "
    "gain superuser-level access; a crafted TIFF would give such a user nothing they do not "
    "already have. The other installed packages depending on libtiff6 (GDAL, libgeotiff5 and "
    "poppler) are loaded only by postgis_raster, which is never created."
)

# Why libcurl4 never runs although PROJ loads it. Checked against PROJ 9.9.0's source
# (src/filemanager.cpp, src/networkfilemanager.cpp), the version libproj25 9.9.0 packages.
PROJ_NETWORK_OFF = (
    "PROJ refuses every http(s) resource unless its networking is enabled, and reaches "
    "curl_easy_init() only behind that check (FileManager::open and NetworkFile::open in PROJ "
    "9.9.0's source). Networking is enabled only by PROJ_NETWORK=ON, network = on in proj.ini, or "
    "proj_context_set_enable_network(). The image's proj.ini sets network = off, nothing in the "
    "image or this repository sets PROJ_NETWORK, and PostGIS imports no "
    "proj_context_set_enable_network, so PROJ never calls libcurl and no transfer is ever made. "
    "Enabling PROJ networking would void this claim."
)
CURL4_REASON = (
    "libcurl4 is loaded into the database server through vector PostGIS: postgis-3.so links PROJ "
    "(libproj.so.25), which links libcurl to download remote grid files. " + PROJ_NETWORK_OFF +
    " libcurl4's other installed dependents, GDAL and libhdf5, are loaded only by postgis_raster, "
    "which is never created."
)
CURL_GNUTLS_GDAL = (
    "libcurl3-gnutls is used only by GDAL's dependencies (cfitsio, netCDF and Xerces-C), which "
    "only postgis_raster loads, and it is never created."
)
LIBSSH2_REASON = (
    "libssh2 is used only by libcurl, for SCP and SFTP transfers: libcurl4 and libcurl3-gnutls are "
    "the only installed packages depending on it. " + CURL_GNUTLS_GDAL + " libcurl4 is loaded "
    "into the server through vector PostGIS's PROJ, but never called. " + PROJ_NETWORK_OFF
)
# Shared by the libcurl CVEs below, each of which needs libcurl to make transfers.
CURL_NO_TRANSFERS = (
    "Here libcurl makes no transfers at all. " + CURL_GNUTLS_GDAL + " " + CURL4_REASON
)

# Shared by the MIT krb5 CVEs below whose code is in the KDC or the admin server. Checked in the
# image built from docker/db/Dockerfile on 2026-11-19 (krb5 1.20.1-2+deb12u5): dpkg lists only the
# four client libraries, and none of the vulnerable functions is in libkrb5.so.3 or
# libgssapi_krb5.so.2.
KRB5_CLIENT_ONLY = (
    "The image has only MIT krb5's client libraries -- libkrb5-3, libgssapi-krb5-2, libk5crypto3 "
    "and libkrb5support0, pulled in by PostgreSQL, libpq, libcurl and libtirpc. The KDC "
    "(krb5-kdc), the admin server (krb5-admin-server) and the libraries only they use (libkdb5, "
    "libkadm5srv/libkadm5clnt and libgssrpc) are not installed, no Kerberos daemon or "
    "command-line tool is present, and none of their code is in the installed libraries."
)

CVE_POLICY = {
    "CVE-2023-2953": (
        NOT_IN_PATH,
        "The server binary links libldap, but the vulnerable code runs only during LDAP client "
        "operations, and LDAP authentication is not configured in this image (SCRAM password "
        "authentication; no ldap method in the active auth configuration). Configuring LDAP "
        "authentication would void this claim.",
    ),
    "CVE-2023-33204": (
        NOT_IN_PATH,
        "The overflow is in check_overflow(), reached when sar or sadf processes a crafted sa "
        "data file, and nothing in the image runs either. sysstat is present only as a "
        "Recommends of postgresql-17, and its collectors start only from its cron job "
        "(/etc/cron.d/sysstat) or its systemd timers (sysstat-collect.timer, "
        "sysstat-summary.timer). The image has no cron daemon, systemd is not running (PID 1 is "
        "postgres, uid 999), and /etc/default/sysstat sets ENABLED=\"false\", which the "
        "debian-sa1 collector script checks before doing anything.",
    ),
    "CVE-2026-16742": (
        NOT_PRESENT,
        "The flaw is in systemd-homed's handling of home-record signatures. PostGIS pulls in "
        "the systemd binary package as a transitive dependency, so Trivy flags the whole "
        "source package, but systemd-homed ships in its own binary package (systemd-homed) "
        "which this image does not install: neither /usr/lib/systemd/systemd-homed nor "
        "homectl exists in the built image, and PID 1 is the postgres entrypoint shell, not "
        "systemd. Verified by inspecting an image built from the pinned base digest plus the "
        "PostGIS install - the five packages Trivy reports (libsystemd-shared, libsystemd0, "
        "libudev1, systemd, systemd-timesyncd) are all present, and the vulnerable component "
        "is not among them.",
    ),
    "CVE-2023-45853": (
        NOT_PRESENT,
        "This vulnerability is in zlib's MiniZip contrib component "
        "(zipOpenNewFileInZip4_64), which Debian does not build into the shared libz "
        "shipped in this image - which is why Debian classifies it will-not-fix. The "
        "vulnerable code is not present in the delivered library.",
    ),
    "CVE-2025-69720": (
        NOT_IN_PATH,
        "The overflow is in the infocmp diagnostic binary (progs/infocmp.c), which no service in "
        "the image ever invokes; database operation processes no terminfo input. Debian rates the "
        "issue minor (no-DSA).",
    ),
    "CVE-2026-14456": (
        NOT_PRESENT,
        "This vulnerability is in OpenSSL's built-in QUIC server listener/channel API, which "
        "allocates a new channel object for every QUIC Initial packet bearing an unrecognized "
        "connection ID with no cap on the pending queue. That API was introduced in OpenSSL 3.5.0 "
        "and affects only the 3.5.x/3.6.x/4.0.x lines per OpenSSL's own advisory; Debian "
        "bookworm's libssl3 package (3.0.20-1~deb12u2) is built from the OpenSSL 3.0.x line, "
        "which predates the QUIC server code entirely. Independently, even if the affected code "
        "were present, nothing in this image would invoke it: the only network-facing process is "
        "the postgres server binary, whose wire protocol is TCP-only and whose libssl usage is "
        "the classic TLS-over-TCP SSL_accept() path, not OpenSSL's QUIC listener API; no other "
        "component (gosu, postgis/GDAL, the stock entrypoint) opens a UDP listener or calls into "
        "OpenSSL's QUIC surface.",
    ),
    "CVE-2026-107494": (
        NOT_PRESENT,
        "This vulnerability is in OpenSSL's QUIC stack, which queues a RETIRE_CONNECTION_ID frame "
        "for every retransmitted NEW_CONNECTION_ID frame without a limit (the incomplete fix for "
        "CVE-2026-84784). OpenSSL's CVE record lists only 3.5.0 before 3.5.10, 4.0.0 before 4.0.4 "
        "and 4.1.0 as affected, and the fix changes only ssl/quic/quic_channel.c and its headers. "
        "Debian bookworm's libssl3 and openssl packages (3.0.22-1~deb12u2) are built from the "
        "OpenSSL 3.0.x line, which has no QUIC implementation at all: there is no ssl/quic "
        "directory on the openssl-3.0 branch. Independently, nothing in this image would reach "
        "QUIC: the postgres server speaks TCP only and uses libssl for TLS over TCP, and no "
        "component opens a UDP socket for QUIC.",
    ),
    "CVE-2026-41992": (
        NOT_IN_PATH,
        "gzip executes only to decompress *.sql.gz initialization scripts on first boot; this "
        "image ships a single plain-text init.sql, and initialization content is operator-baked "
        "image content, not adversary-supplied input. Adding compressed init scripts from "
        "untrusted sources would void this claim.",
    ),
    "CVE-2026-53613": (
        INLINE_MITIGATIONS,
        "TOCTOU in util-linux's mount program. Debian bookworm has no fixed version, so the "
        "package cannot be upgraded out of the image; all nine entries are binary packages built "
        "from the one util-linux source, so this is a single defect counted nine times. "
        "Exploitation requires an unprivileged local user to invoke mount across its setuid-root "
        "privilege transition. docker/db/Dockerfile removes that transition: the build runs "
        "`chmod u-s` on /usr/bin/mount, /usr/bin/umount, /bin/mount and /bin/umount, so no "
        "privilege boundary is crossed when they execute and the race has no privilege to win. "
        "Verified on the built image -- mount and umount are mode 0755 root:root, and neither "
        "appears in the image's remaining setuid set. The binaries stay functional for a caller "
        "that is already root, which is the only caller this image has: PostgreSQL never mounts a "
        "filesystem, and the base entrypoint never invokes mount (it appears only in comments and "
        "one diagnostic message). Confirmed the mitigation is behaviour-preserving by building "
        "the image and starting it -- pg_isready accepted connections and CREATE EXTENSION "
        "postgis reported 3.6 USE_GEOS=1 USE_PROJ=1 USE_STATS=1.",
    ),
    "CVE-2026-53615": (
        NOT_IN_PATH,
        "The flaw is an integer overflow in libblkid's DOS partition-table prober "
        "(libblkid/src/partitions/dos.c), reached only when a program probes a crafted device or "
        "disk image. Nothing in this container does. PostgreSQL and the PostGIS modules do not "
        "link libblkid, and the programs that do (util-linux's mount, blkid and fsck, e2fsprogs, "
        "systemd's tools) are never run: the entrypoint's root phase runs only mkdir, chmod, find "
        "and chown before gosu drops to postgres, and PID 1 is postgres, not systemd. There is "
        "also nothing to probe: /dev holds no block devices, and a block-device node created "
        "with mknod cannot be opened (Operation not permitted, under Docker's default device "
        "cgroup). Root in the container lacks CAP_SYS_ADMIN (CapBnd 00000000a80425fb), so it "
        "cannot mount a device either.",
    ),
    "CVE-2026-54369": (
        NOT_IN_PATH,
        "Exploitation requires a privileged process to call libacl's pathname-based functions "
        "(acl_get_file(), acl_set_file(), acl_extended_file(), acl_delete_def_file()) on a path "
        "an attacker controls. No privileged process in this image does. The only code that "
        "runs as root is the entrypoint's setup step, which runs mkdir, chmod, find and chown -- "
        "none of which link libacl1 -- before gosu drops to postgres (uid 999), the user PID 1 "
        "runs as. PostgreSQL does not link libacl1, and the programs that do (cp, mv, install, "
        "sed, tar, systemd's tools) run, if at all, as that unprivileged user. No setuid or "
        "setgid program in the image links libacl1, and setfacl and getfacl are not installed.",
    ),
    "CVE-2026-57433": (
        NOT_IN_PATH,
        "Perl is present only as package-management dependency; no runtime component invokes it, "
        "the image contains no plperl library (so PL/Perl cannot be enabled), and nothing "
        "deserializes Storable blobs. The flaw is a deserialization panic (denial of service) "
        "even where reachable. Consistent with the six existing perl statements.",
    ),
    "CVE-2026-73515": (
        NOT_IN_PATH,
        "This vulnerability is in PostGIS's native ST_FromFlatGeobuf()/ST_AsFlatGeobuf() "
        "functions (memory disclosure and DoS via a malformed FlatGeobuf buffer passed to them), "
        "not the GDAL/OGR FlatGeobuf driver -- it affects the postgis and "
        "postgresql-*-postgis-3(-scripts) packages directly, not the GDAL dependency chain "
        "covered above. The application never calls either function: a full-repository search for "
        "FlatGeobuf/ST_FromFlatGeobuf/ST_AsFlatGeobuf finds zero references in src/. The schema "
        "does use PostGIS geometry/geography columns (world_cities, item locations), but nothing "
        "in the codebase serializes or parses FlatGeobuf, so the vulnerable code path is never "
        "reached by anything this application does.",
    ),
    # util-linux 2.38.1-5+deb12u3 (Debian bookworm, no fixed version). Each CVE below covers the
    # same nine binary packages built from the one util-linux source. Verified 2026-09-27 on the
    # published image (sha256:39d6544d) and against the upstream v2.38.1 source tree.
    "CVE-2026-76642": (
        NOT_PRESENT,
        "The flaw is in util-linux's post-mount hook framework: when an external mount helper "
        "fails, its X-mount.idmap or X-mount.owner hooks still run with privilege. util-linux "
        "2.38.1, the version in this image, has neither the hook framework nor those options. "
        "The upstream v2.38.1 source contains no X-mount.idmap, X-mount.owner or hookset "
        "reference, and the shipped binaries agree: libmount.so.1 and /usr/bin/mount recognize "
        "only X-mount.mkdir and X-mount.subdir. Independently, the escalation needs an "
        "unprivileged caller to cross mount's setuid-root transition, which docker/db/Dockerfile "
        "removes with `chmod u-s` on mount and umount.",
    ),
    "CVE-2026-78408": (
        NOT_PRESENT,
        "The flaw is in nsenter's --join-cgroup option, which opens the target's cgroup.procs as "
        "root and keeps that descriptor across later credential changes. The nsenter in this "
        "image (util-linux 2.38.1) has no such option: its --help lists only -C/--cgroup, which "
        "opens /proc/<pid>/ns/cgroup to enter a cgroup namespace and never opens cgroup.procs, "
        "and neither the binary nor the upstream v2.38.1 source contains 'join-cgroup'. "
        "Independently, the CVE needs a privileged operator to run nsenter against an "
        "attacker-controlled target; nothing in the image invokes nsenter, and the container's "
        "/sys/fs/cgroup is mounted read-only.",
    ),
    "CVE-2026-78409": (
        INLINE_MITIGATIONS,
        "The flaw is in X-mount.subdir's detached-tree fast path, which passes the subdirectory "
        "to open_tree() on Linux 6.15 and later. util-linux 2.38.1 has no such path -- neither "
        "libmount.so.1 nor the upstream v2.38.1 source references open_tree -- and implements "
        "X-mount.subdir by mounting on a temporary target and bind-mounting <tmp>/<subdir> by "
        "path. That older path also resolves the subdirectory by path, so this statement does "
        "not rest on the fast path being absent. It rests on the precondition: exploitation "
        "needs a local unprivileged user with an fstab-authorized X-mount.subdir entry to run "
        "mount across its setuid-root transition. The image's /etc/fstab has no entries "
        "(\"# UNCONFIGURED FSTAB FOR BASE SYSTEM\"), and docker/db/Dockerfile runs `chmod u-s` "
        "on mount and umount, so invoking mount confers no privilege. Root in the container "
        "cannot mount either: under the db service's docker-compose.yaml settings it holds "
        "Docker's default capability set, which lacks CAP_SYS_ADMIN (CapBnd 00000000a80425fb), "
        "and `mount -t tmpfs` fails with permission denied.",
    ),
    "CVE-2026-78410": (
        INLINE_MITIGATIONS,
        "Restricted (non-root) bind mounts take their source from fstab without pinning it, so a "
        "user who can replace that source can redirect setuid mount(8) to bind another host "
        "directory; if the entry also sets X-mount.owner, X-mount.group or X-mount.mode, root "
        "then changes that inode's ownership or mode. The second half is not present in "
        "util-linux 2.38.1: none of those three options appears in the upstream v2.38.1 source "
        "or in the shipped libmount.so.1 and /usr/bin/mount. The first half needs an fstab entry "
        "authorizing a user mount and a setuid-root mount, and the image has neither: /etc/fstab "
        "has no entries, and docker/db/Dockerfile runs `chmod u-s` on mount and umount, so a "
        "restricted mount never runs with privilege. Root in the container holds Docker's "
        "default capability set, which lacks CAP_SYS_ADMIN (CapBnd 00000000a80425fb), and "
        "cannot mount at all.",
    ),
    "CVE-2026-84782": (
        NOT_IN_PATH,
        "The flaw is in OpenSSL's DTLS handshake retransmission logic, which only a DTLS "
        "(datagram TLS) connection reaches. Every binary in the image that links libssl.so.3 was "
        "checked for DTLS imports: the postgres server, the PostgreSQL client tools and the "
        "PostGIS loaders use libssl only for TLS over TCP and import no DTLS_* function. The one "
        "binary that does is the openssl command-line tool (/usr/bin/openssl), which nothing in "
        "the running container invokes -- the stock entrypoint does not call it and every "
        "running process is postgres. Server-side TLS is also off in the shipped configuration "
        "(SHOW ssl returns off).",
    ),
    "CVE-2026-88647": (
        NOT_IN_PATH,
        "The flaw is in GnuTLS's certificate hostname verification (its Common Name fallback), "
        "which runs only when a GnuTLS client verifies a server's certificate. The image's "
        "GnuTLS consumers are libldap (linked into the postgres server and used only for LDAP "
        "authentication, which is not configured: the active pg_hba.conf rules are trust for "
        "local connections and scram-sha-256 for remote ones, with no ldap method), "
        "libcurl3-gnutls and librtmp1 (reachable only through GDAL's remote-dataset drivers, "
        "never loaded), and apt and dirmngr (package-management and GnuPG network tools the "
        "running container never executes -- every running process is postgres). Configuring "
        "LDAP authentication over TLS would void this claim.",
    ),
    "CVE-2026-88648": (
        NOT_IN_PATH,
        "The flaw is in GnuTLS's X.509 chain validation (cross-domain restrictions on "
        "certificates issued by a subordinate CA), which runs only when a GnuTLS client "
        "validates a peer's certificate chain. The image's GnuTLS consumers are libldap (linked "
        "into the postgres server and used only for LDAP authentication, which is not "
        "configured: the active pg_hba.conf rules are trust for local connections and "
        "scram-sha-256 for remote ones, with no ldap method), libcurl3-gnutls and librtmp1 "
        "(reachable only through GDAL's remote-dataset drivers, never loaded), and apt and "
        "dirmngr (package-management and GnuPG network tools the running container never "
        "executes -- every running process is postgres). Configuring LDAP authentication over "
        "TLS would void this claim.",
    ),
    "CVE-2026-107815": (
        NOT_PRESENT,
        "The flaw is in the MariaDB server's CONNECT storage engine (its DOS table type). The "
        "image ships no MariaDB server and no CONNECT engine: libmariadb3 is the client library "
        "with its client authentication plugins, and mariadb-common is a single configuration "
        "file. " + MARIADB_CLIENT_ONLY,
    ),
    "CVE-2026-107818": (
        NOT_PRESENT,
        "The flaw is in the MariaDB server's mariadb.service systemd unit, which reads "
        "/run/mysqld/wsrep-new-cluster on restart. The image ships no MariaDB server and no "
        "mariadb.service unit: libmariadb3 is the client library with its client authentication "
        "plugins, and mariadb-common is a single configuration file. " + MARIADB_CLIENT_ONLY,
    ),
    "CVE-2026-107823": (
        NOT_PRESENT,
        "The flaw is in the MariaDB server's view (FRM) definition parser. The image ships no "
        "MariaDB server and so no view parser: libmariadb3 is the client library with its client "
        "authentication plugins, and mariadb-common is a single configuration file. "
        + MARIADB_CLIENT_ONLY,
    ),
    "CVE-2026-86047": (
        NOT_PRESENT,
        "The flaw is in how the MariaDB server's SHOW CREATE SERVER and SHOW CREATE USER "
        "statements, and the mariadb-dump client program, quote identifiers and values when they "
        "serialize SQL. The image ships no MariaDB server and no mariadb-dump (nor any other "
        "MariaDB client program): libmariadb3 is the client library with its client "
        "authentication plugins, and mariadb-common is a single configuration file. "
        + MARIADB_CLIENT_ONLY + " MariaDB also names 10.11.19, the installed version, as the fix.",
    ),
    "CVE-2026-97380": (
        NOT_PRESENT,
        "The flaw is in the MariaDB server's privilege check for GRANT PROXY, which treats an "
        "IDENTIFIED clause with an empty password as if no authentication were given. The image "
        "ships no MariaDB server and so no GRANT handling: libmariadb3 is the client library with "
        "its client authentication plugins, and mariadb-common is a single configuration file. "
        + MARIADB_CLIENT_ONLY + " MariaDB also names 10.11.19, the installed version, as the fix.",
    ),
    "CVE-2026-85746": (
        NOT_PRESENT,
        "The flaw is in the MariaDB server's ST_AsText() SQL function, which can write past its "
        "output buffer when it serializes deeply nested GeometryCollections as WKT. The image "
        "ships no MariaDB server and so no SQL functions: libmariadb3 is the client library with "
        "its client authentication plugins, and mariadb-common is a single configuration file. "
        "PostGIS's own ST_AsText() is separate code (liblwgeom) and is not the subject of this "
        "CVE. " + MARIADB_CLIENT_ONLY + " MariaDB also names 10.11.19, the installed version, as "
        "the fix.",
    ),
    "CVE-2026-92262": (
        NOT_PRESENT,
        "The flaw is in the MariaDB server's handling of the #mysql50# table-name prefix, which "
        "bypasses the server's encoding of table names into filesystem paths. The image ships no "
        "MariaDB server and so no table storage: libmariadb3 is the client library with its "
        "client authentication plugins, and mariadb-common is a single configuration file. "
        + MARIADB_CLIENT_ONLY + " MariaDB also names 10.11.19, the installed version, as the fix.",
    ),
    "CVE-2026-102523": (
        NOT_PRESENT,
        "The flaw is in the MariaDB server's ALTER TABLE ... CONVERT ... PARTITION, which builds "
        "table file paths from partition names without applying filename encoding. The image "
        "ships no MariaDB server and so no tables or partitions: libmariadb3 is the client library "
        "with its client authentication plugins, and mariadb-common is a single configuration "
        "file. " + MARIADB_CLIENT_ONLY + " MariaDB also names 10.11.19, the installed version, as "
        "the fix.",
    ),
    # The next three are Oracle MySQL CVEs that MariaDB lists as fixed in 10.11.20, one release
    # after the installed 10.11.19, so none of them can rest on the version. Verified against
    # the image built from docker/db/Dockerfile (libmariadb3 and mariadb-common
    # 1:10.11.19-0+deb12u1): no mariadb-server, mariadb-client or mysql-* program package is
    # installed, and postgres and postgis-3.so do not load libmariadb.so.3 (ldd).
    "CVE-2026-101679": (
        NOT_IN_PATH,
        "Oracle's record places the flaw in the client programs shipped with MySQL Server "
        "(component: Client programs), and MariaDB lists it as fixed in 10.11.20. The image "
        "ships no MariaDB or MySQL client program and no server: libmariadb3 is the client "
        "library with its client authentication plugins, and mariadb-common is a single "
        "configuration file. Neither vendor names the code at fault, so this does not rest "
        "on the client library being free of it: no running process loads the library. "
        + MARIADB_CLIENT_ONLY,
    ),
    "CVE-2026-101775": (
        NOT_PRESENT,
        "Oracle's record places the flaw in the server's replication component (component: "
        "Server: Replication), and MariaDB lists it as fixed in 10.11.20. The image ships no "
        "MariaDB or MySQL server and so no replication code: libmariadb3 is the client library "
        "with its client authentication plugins, and mariadb-common is a single configuration "
        "file. " + MARIADB_CLIENT_ONLY,
    ),
    "CVE-2026-101796": (
        NOT_PRESENT,
        "Oracle's record places the flaw in the server's replication component (component: "
        "Server: Replication), and MariaDB lists it as fixed in 10.11.20. The image ships no "
        "MariaDB or MySQL server and so no replication code: libmariadb3 is the client library "
        "with its client authentication plugins, and mariadb-common is a single configuration "
        "file. " + MARIADB_CLIENT_ONLY,
    ),
    "CVE-2026-144663": (
        NOT_PRESENT,
        "The flaw is in the MariaDB server's InnoDB storage engine, in "
        "wsrep_store_key_val_for_row(), which builds Galera write-set certification keys on a "
        "cluster node. The image ships no MariaDB server and so no InnoDB or Galera code: "
        "libmariadb3 is the client library with its client authentication plugins, and "
        "mariadb-common is a single configuration file. " + MARIADB_CLIENT_ONLY + " The CVE "
        "record also lists the 10.11 line as affected only before 10.11.16, and the installed "
        "version is 10.11.19.",
    ),
    "CVE-2026-85091": (
        NOT_PRESENT,
        "The overflow is in gz_vacate(), part of zlib's gzFile write path. The advisory bounds the "
        "affected range at zlib 1.3.1.2 through 1.3.2, and upstream zlib 1.2.13's gzwrite.c has no "
        "gz_vacate() at all (it first appears in later releases). The installed zlib1g is "
        "1:1.2.13.dfsg-1, built from 1.2.13 with only two build patches (cflags-for-minizip, "
        "use-dso-really), neither touching gzwrite.c. The vulnerable code is not present in the "
        "delivered library.",
    ),
    "CVE-2026-76844": (
        NOT_IN_PATH,
        "The overflow is in zlib's gzFile write path: after an underlying write() fails, "
        "gz_write() leaves a stale input pointer that a later gzwrite(), gzfwrite(), gzprintf(), "
        "gzputs() or gzputc() call writes through. The running database never uses that API. The "
        "postgres server binary imports deflate() and no gz* function, and PostGIS "
        "(postgis-3.so), PROJ (libproj.so.25) and libpq import none either. The installed code "
        "that does call gzwrite() is the pg_dump and pg_basebackup client tools, for "
        "gzip-compressed output, and libxml2's compressed-file output. Nothing in the image's "
        "entrypoint or in this repository runs pg_dump or pg_basebackup, and neither "
        "PostgreSQL's xml functions nor PostGIS's GML/KML input writes files through libxml2. "
        "Running pg_dump or pg_basebackup with gzip compression inside this container would void "
        "this claim. (Trivy titles this CVE as a webpack-dev-middleware issue; its description, "
        "as above, is zlib's.)",
    ),
    "CVE-2026-119373": (
        NOT_IN_PATH,
        "The overflow is in SQLite's FTS5 full-text extension, fts5MergeRowidLists(), and needs a "
        "detail=none FTS5 table populated with negative rowids and then a prefix MATCH query. "
        + SQLITE_VIA_PROJ + " proj.db defines no FTS5 or other virtual tables (none among its "
        "107 schema objects), and PROJ issues only its own fixed queries against it, so the FTS5 "
        "code never runs and no database user can create such a table. PostgreSQL's own "
        "full-text search (tsvector/tsquery) is unrelated code and does not use SQLite.",
    ),
    "CVE-2026-119374": (
        NOT_IN_PATH,
        "The overflow is in SQLite's FTS5 full-text extension, fts5DoSecureDelete(), and needs a "
        "database file with a corrupted FTS5 index that is then deleted from with secure-delete "
        "enabled. " + SQLITE_VIA_PROJ + " proj.db has no FTS5 index (no FTS5 or other virtual "
        "tables among its 107 schema objects), PROJ only reads it, and no attacker-supplied "
        "database file reaches SQLite.",
    ),
    "CVE-2026-119379": (
        NOT_IN_PATH,
        "The overflow is in sqlite3changeset_apply(), part of SQLite's session extension, and "
        "needs an attacker-supplied changeset. " + SQLITE_VIA_PROJ + " Neither PROJ nor PostGIS "
        "imports any session, changeset or rebaser function, so the session extension never "
        "runs.",
    ),
    # Triaged 2026-12-21 against the image built from docker/db/Dockerfile (libsqlite3-0
    # 3.40.1-2+deb12u2, libproj25 9.9.0). proj.db still has 107 schema objects, none virtual.
    "CVE-2026-119586": (
        NOT_PRESENT,
        "The injection is in the .recover command of the sqlite3 command-line shell, which can "
        "print attacker-planted dot-commands from a crafted database for a second sqlite3 shell to "
        "run (upstream fix: ext/recover/sqlite3recover.c). The shell ships in Debian's sqlite3 "
        "package, which is not installed: there is no sqlite3 binary in the image, and "
        "libsqlite3-0 is the library alone, with none of the recovery extension's sqlite3_recover "
        "functions in it.",
    ),
    "CVE-2026-154739": (
        NOT_IN_PATH,
        "The heap overflow is in SQLite's FTS5 full-text extension, fts5ExprNearIsMatch(), and "
        "needs an attacker who can run SQL that sets an FTS5 table's page size to 65536 and then "
        "issues a NEAR query. " + SQLITE_VIA_PROJ + " proj.db defines no FTS5 or other virtual "
        "tables (none among its 107 schema objects), and PROJ issues only its own fixed queries "
        "against it, none of them a MATCH query, so the FTS5 code never runs and no database user "
        "can create such a table. PostgreSQL's own full-text search (tsvector/tsquery) is "
        "unrelated code and does not use SQLite.",
    ),
    "CVE-2026-154740": (
        NOT_IN_PATH,
        "The heap overflow is in SQLite's FTS5 full-text extension, fts5MergePrefixLists(), and "
        "needs a malformed FTS5 index, from a crafted database file or attacker-run SQL, followed "
        "by a prefix MATCH query. " + SQLITE_VIA_PROJ + " proj.db defines no FTS5 or other "
        "virtual tables (none among its 107 schema objects), and PROJ issues only its own fixed "
        "queries against it, none of them a MATCH query, so the FTS5 code never runs. "
        "PostgreSQL's own full-text search (tsvector/tsquery) is unrelated code and does not use "
        "SQLite.",
    ),
    # Triaged 2026-12-31. The SQLITE_VIA_PROJ facts were re-checked against an image built from
    # docker/db/Dockerfile on 2026-12-21, which has the same versions of all three packages.
    "CVE-2026-159452": (
        NOT_IN_PATH,
        "The heap overflow is in SQLite's FTS5 full-text extension, fts5PoslistFilterCallback() "
        "(upstream fix: SQLite commit fce5d438), and needs a malformed FTS5 index, from a crafted "
        "database file or attacker-run SQL, followed by a column-filtered MATCH query. "
        + SQLITE_VIA_PROJ + " proj.db defines no FTS5 or other virtual tables (none among its "
        "107 schema objects), and PROJ issues only its own fixed queries against it, none of "
        "them a MATCH query, so the FTS5 code never runs. PostgreSQL's own full-text search "
        "(tsvector/tsquery) is unrelated code and does not use SQLite.",
    ),
    # The statements below were written under the GDAL package rule, whose "never loaded" does
    # not hold for the libraries PROJ loads (see PROJ_LOADED). Re-triaged 2026-11-08; the
    # conclusions are unchanged except where a justification is now more precise.
    "CVE-2025-7458": (
        CANNOT_CONTROL,
        "The integer overflow in sqlite3KeyInfoFromExprList() needs an attacker who can run "
        "arbitrary SQL, with a SELECT whose ORDER BY has a very large number of expressions. "
        + SQLITE_VIA_PROJ + " The SQL run against it is PROJ's own. The values PostGIS hands "
        "PROJ, such as authority names and codes from a PROJ string, are bound as parameters "
        "(libproj imports sqlite3_bind_text and the other bind functions), and PostGIS imports "
        "none of PROJ's insert-statement or database-path functions, so no database user can "
        "change a query's shape, let alone its ORDER BY.",
    ),
    "CVE-2026-11822": (
        NOT_IN_PATH,
        "The out-of-bounds read is in SQLite's FTS5 full-text extension, fts5LeafSeek(), and "
        "needs a crafted database with a malformed FTS5 leaf page queried with MATCH. "
        + SQLITE_VIA_PROJ + " proj.db defines no FTS5 or other virtual tables (none among its "
        "107 schema objects), and PROJ issues no MATCH query, so the FTS5 code never runs. "
        "PostgreSQL's own full-text search (tsvector/tsquery) is unrelated code and does not use "
        "SQLite.",
    ),
    "CVE-2026-11824": (
        NOT_IN_PATH,
        "The heap overflow is in SQLite's FTS5 full-text extension, fts5ChunkIterate(), and needs "
        "a crafted database with malformed FTS5 continuation-page metadata queried with MATCH. "
        + SQLITE_VIA_PROJ + " proj.db defines no FTS5 or other virtual tables (none among its "
        "107 schema objects), and PROJ issues no MATCH query, so the FTS5 code never runs. "
        "PostgreSQL's own full-text search (tsvector/tsquery) is unrelated code and does not use "
        "SQLite.",
    ),
    "CVE-2023-52355": (
        CANNOT_CONTROL,
        "The out-of-memory condition needs a crafted TIFF passed to TIFFRasterScanlineSize64(), "
        "which PROJ does not call itself. " + TIFF_VIA_PROJ,
    ),
    "CVE-2026-12912": (
        NOT_IN_PATH,
        "The overflow is in decoding PixarLog-compressed images to the PIXARLOGDATAFMT_8BITABGR "
        "output format. libtiff 4.5.0 uses that format only when the application selects it with "
        "TIFFSetField(TIFFTAG_PIXARLOGDATAFMT); its own guess, PixarLogGuessDataFmt(), never "
        "picks it. PROJ imports no TIFFSetField, so the vulnerable decoding never runs, whatever "
        "file it opens. " + TIFF_VIA_PROJ,
    ),
    "CVE-2026-36849": (
        CANNOT_CONTROL,
        "The denial of service needs a crafted TIFF with an oversized SamplesPerPixel tag, which "
        "libtiff reads whenever it opens a file. " + TIFF_VIA_PROJ,
    ),
    "CVE-2026-52490": (
        NOT_PRESENT,
        "The flaw is in process_command_opts() in tools/tiffcrop.c, the tiffcrop command-line "
        "tool. That tool ships in libtiff-tools, which is not installed (no tiffcrop, tiffcp or "
        "tiff2pdf binary is present); libtiff6 is the library alone.",
    ),
    "CVE-2026-12064": (
        NOT_PRESENT,
        "The flaw is in the curl command-line tool, which mishandles a schemeless URL combined "
        "with --proto-default sftp or scp and so skips its SSH host-verification options; libcurl "
        "itself honors the request as made. The curl tool is not installed (no curl binary is "
        "present); libcurl4 and libcurl3-gnutls are the libraries alone.",
    ),
    "CVE-2026-6276": (
        NOT_IN_PATH,
        "The cookie leak needs an application to send two HTTP requests on the same easy handle, "
        "the first with a custom Host: header. " + CURL_NO_TRANSFERS,
    ),
    "CVE-2026-8286": (
        NOT_IN_PATH,
        "The flaw needs libcurl to reuse a live connection for a STARTTLS transfer whose TLS "
        "configuration does not match. " + CURL_NO_TRANSFERS,
    ),
    "CVE-2026-8458": (
        NOT_IN_PATH,
        "The flaw needs libcurl to reuse a connection for Negotiate-authenticated transfers set "
        "to different services. " + CURL_NO_TRANSFERS,
    ),
    "CVE-2026-8927": (
        NOT_IN_PATH,
        "The leak needs a reused handle making sequential transfers through different proxies "
        "configured from the environment, the first with Digest proxy authentication. "
        + CURL_NO_TRANSFERS,
    ),
    "CVE-2026-8932": (
        NOT_IN_PATH,
        "The flaw needs libcurl to reuse a pooled connection after its client-certificate "
        "(mTLS) options change. " + CURL_NO_TRANSFERS,
    ),
    # MIT krb5, triaged 2026-11-19.
    # MIT krb5, triaged 2026-12-22.
    "CVE-2026-144713": (
        NOT_IN_PATH,
        "The flaw is in the auth_to_local rules libkrb5 uses to turn a Kerberos principal into a "
        "local account name (src/lib/krb5/os/localauth*.c; upstream fix krb5 commit 944dcae7), "
        "so it is in the installed libkrb5-3, but nothing in the image calls that mapping. "
        "PostgreSQL is the only Kerberos user, and it reads the client's name with "
        "gss_display_name() and maps it with its own pg_ident.conf; neither the server, libpq "
        "nor any other program in the image refers to krb5_aname_to_localname, krb5_kuserok, "
        "gss_localname or gss_userok. The flaw also needs auth_to_local rules and a trusted "
        "second realm, and the image has no krb5.conf and no keytab.",
    ),
    # MIT krb5, triaged 2026-12-28.
    "CVE-2026-144715": (
        NOT_PRESENT,
        "The overflow is in krb5_dbe_def_encrypt_key_data() in libkdb5 (src/lib/kdb/encrypt_key.c; "
        "upstream fix krb5 commit ed42e81d), which the KDC and kadmind use to store a key in the "
        "Kerberos database. " + KRB5_CLIENT_ONLY,
    ),
    # NSS, triaged 2026-12-28.
    "CVE-2026-149235": (
        NOT_IN_PATH,
        "The race condition is in how NSS's TLS code (libssl3.so, lib/ssl/ssl3con.c and "
        "tls13con.c) sends records during a TLS 1.3 key update, so it needs a program holding an "
        "NSS TLS connection. Nothing here does. libnss3 is installed "
        "only as a dependency of poppler (libpoppler126), itself a dependency of GDAL for its PDF "
        "driver, and poppler's is the only library outside NSS itself that links it. GDAL is "
        "loaded only by postgis_raster, which is never created; neither the postgres binary nor "
        "postgis-3.so links NSS, poppler or GDAL, and PostgreSQL's TLS uses OpenSSL.",
    ),
    # GNU C Library, triaged 2026-12-22.
    "CVE-2026-146838": (
        NOT_IN_PATH,
        "The fault is a wrong MB_CUR_MAX in the CP1255 and CP1258 character maps, which only "
        "takes effect in a compiled locale that uses one of them; the upstream fix (glibc commit "
        "622b721b) changes only those two source files. The one such locale glibc supports is "
        "yi_US, and it is not compiled in this image: `locale -a` lists only C, C.utf8, "
        "en_US.utf8 and POSIX, and the server runs in en_US.utf8. The locales package does carry "
        "the character map sources, but they do nothing until someone builds a locale from them.",
    ),
    "CVE-2026-107364": (
        NOT_PRESENT,
        "The read overrun is in the KDC's own fetch_asn1_field() in src/kdc/kdc_util.c, which "
        "krb5kdc uses to find the body inside a request it has decoded; the upstream fix (krb5 "
        "commit cf44b0658) changes only that file. " + KRB5_CLIENT_ONLY,
    ),
    "CVE-2026-119079": (
        NOT_IN_PATH,
        "The repeated reallocation is in decode_sequence_of() in libkrb5's shared ASN.1 decoder "
        "(lib/krb5/asn.1/asn1_encode.c; upstream fix krb5 commit 782e5ac4), so it is in the "
        "installed libkrb5-3, but nothing in the image passes untrusted Kerberos data to it. "
        "PostgreSQL is the only Kerberos user: before sign-in it hands a client's GSSAPI "
        "encryption token to gss_accept_sec_context() with no acceptor credential, and no "
        "keytab is installed, so every mechanism stops before decoding the token. The krb5 and "
        "SPNEGO acceptors stop at acquiring credentials (kg_accept_krb5 does so before "
        "decode_krb5_ap_req), and the GSS-API layer refuses IAKERB outright when no acceptor "
        "credential is given, since krb5 marks it as not a default mechanism, so IAKERB never "
        "forwards a request to a KDC or decodes a reply. pg_hba.conf has no gss entries. "
        "Probing this image with krb5, SPNEGO and IAKERB tokens carrying a 3,000-element "
        "SEQUENCE OF, each was refused for lack of credentials. This holds while the image "
        "has no Kerberos keytab.",
    ),
    "CVE-2026-137717": (
        NOT_PRESENT,
        "The stack exhaustion is in the KDC's own check_padata() in src/kdc/kdc_preauth.c, which "
        "krb5kdc runs over the pre-authentication elements of an AS-REQ; the upstream fix (krb5 "
        "commit cfe13f2e) caps their number there. " + KRB5_CLIENT_ONLY,
    ),
    "CVE-2026-71200": (
        NOT_PRESENT,
        "The NULL dereference is in the KDC's PKINIT pre-authentication handling, which runs only "
        "in a KDC (krb5kdc) configured for PKINIT. " + KRB5_CLIENT_ONLY,
    ),
    "CVE-2026-112317": (
        NOT_PRESENT,
        "The leak is in krb5_ktkdb_get_entry() in lib/kdb/keytab.c, the KDB keytab the KDC and "
        "kadmind use, which is part of libkdb5. " + KRB5_CLIENT_ONLY,
    ),
    "CVE-2026-118380": (
        NOT_PRESENT,
        "The flaw is in MIT krb5's RPCSEC_GSS support for RPC services such as kadmind (lib/rpc, "
        "built as libgssrpc). " + KRB5_CLIENT_ONLY + " libtirpc has its own, separate RPC code, "
        "and nothing in the image runs an RPC service.",
    ),
    "CVE-2026-112315": (
        NOT_PRESENT,
        "The leak is in the RPCSEC_GSS routines in lib/rpc/authgss_prot.c, part of libgssrpc, as "
        "used by kadmind. " + KRB5_CLIENT_ONLY,
    ),
    "CVE-2026-112316": (
        NOT_PRESENT,
        "The leak is in xdr_krb5_tl_data() in lib/kadm5/kadm_rpc_xdr.c, part of the kadm5 "
        "libraries, as used by kadmind. " + KRB5_CLIENT_ONLY,
    ),
    "CVE-2026-112318": (
        NOT_PRESENT,
        "The NULL dereference is in kadmind's policy RPC stubs, kadmin/server/server_stubs.c. "
        + KRB5_CLIENT_ONLY,
    ),
    "CVE-2026-112319": (
        NOT_PRESENT,
        "The unbounded allocation is in the GSS-RPC layer's XDR decoding (libgssrpc), as used by "
        "kadmind. " + KRB5_CLIENT_ONLY,
    ),
    "CVE-2026-112320": (
        NOT_PRESENT,
        "The leak is in the GSS-RPC transport layer (libgssrpc), when a kadmind client switches "
        "authentication flavors on one connection. " + KRB5_CLIENT_ONLY,
    ),
    "CVE-2026-112321": (
        NOT_PRESENT,
        "The leak is in the AUTH_GSSAPI handler, lib/rpc/svc_auth_gssapi.c (libgssrpc), as used by "
        "kadmind. " + KRB5_CLIENT_ONLY,
    ),
    "CVE-2026-112322": (
        NOT_PRESENT,
        "The quadratic cleanup is in clean_client() in the AUTH_GSSAPI handler, "
        "lib/rpc/svc_auth_gssapi.c (libgssrpc), as used by kadmind. " + KRB5_CLIENT_ONLY,
    ),
    "CVE-2026-112323": (
        NOT_PRESENT,
        "The memory exhaustion is in the AUTH_GSSAPI handler, lib/rpc/svc_auth_gssapi.c "
        "(libgssrpc), as used by kadmind. " + KRB5_CLIENT_ONLY,
    ),
    "CVE-2026-71199": (
        NOT_IN_PATH,
        "The bypass is in verifying authentication indicators in a ticket's CAMMAC authorization "
        "data. That data is inside the ticket's encrypted part, so it is read only after an "
        "acceptor decrypts the ticket with a key from its keytab, and only a KDC or an application "
        "that asks for authentication indicators acts on it. The image has no keytab: neither "
        "/etc/krb5.keytab nor PostgreSQL's krb_server_keyfile "
        "(FILE:/etc/postgresql-common/krb5.keytab) exists, so PostgreSQL can never complete a "
        "Kerberos authentication, and it never asks for authentication indicators. No KDC is "
        "installed. Adding a keytab and configuring gss authentication would void this claim.",
    ),
    # Linux-PAM, triaged 2026-11-19
    "CVE-2025-6020": (
        NOT_IN_PATH,
        "The flaw is in the pam_namespace module, which runs only when a PAM service's stack lists "
        "it, while opening a session for a local user. No stack in /etc/pam.d lists pam_namespace "
        "(checked in the image). Nothing in the container opens a PAM session: the entrypoint "
        "switches users with gosu, which does not use PAM; no login, su or sshd session runs; and "
        "PostgreSQL uses PAM only for the pam authentication method, which is not configured "
        "(SCRAM password authentication). Configuring pam authentication with a stack that "
        "includes pam_namespace would void this claim.",
    ),
    # Zstandard, triaged 2026-11-26 against the image built from docker/db/Dockerfile
    # (libzstd1 and zstd 1.5.4+dfsg2-5, postgresql-17 17.12-1.pgdg12+1, libLLVM 19).
    "CVE-2026-124851": (
        CANNOT_CONTROL,
        "The flaw lets crafted compressed data expose the contents of zstd's internal buffer "
        "through the decompressed output, so it needs an attacker who can both supply "
        "zstd-compressed data and read what it decompresses to. The installed versions are in "
        "the affected range (libzstd1 and the zstd tool, 1.5.4+dfsg2-5; upstream lists 1.5.1 "
        "through 1.5.7), so this rests on what reaches the decoder. PostgreSQL itself "
        "decompresses zstd in one place: RestoreBlockImage() in xlogreader.c, for full-page "
        "images in WAL written with wal_compression = zstd. The postgres binary imports "
        "ZSTD_decompress and no streaming decoder. That WAL is the server's own, read back in "
        "recovery; wal_compression is off by default and set nowhere in this image or "
        "repository, which also configures no replication, WAL archive or restore_command. "
        "Crafted WAL could come only from someone who can already write the data directory "
        "(the postgres account, or a database user with superuser or pg_write_server_files), "
        "which gives them nothing they do not already have. postgres links libsystemd only for "
        "sd_notify(), which decompresses nothing. PostgreSQL's JIT provider, llvmjit.so, loads "
        "libLLVM, which decompresses zstd when it reads compressed sections or profile data from "
        "files it is given. The JIT gives it only IR that PostgreSQL builds itself and the "
        "server's own bitcode files under /usr/lib/postgresql/17/lib/bitcode, all uncompressed "
        "LLVM bitcode owned by root, so no database user supplies its input. Vector PostGIS "
        "reaches zstd through PROJ, in libtiff's ZSTD codec and libcurl's content decoding. "
        + TIFF_VIA_PROJ + " " + PROJ_NETWORK_OFF + " Outside the server, the zstd tool runs "
        "only in the stock entrypoint, to decompress *.sql.zst initialization scripts on first "
        "boot, and this image ships a single plain-text init.sql. PostgreSQL's client tools "
        "(pg_dump, pg_restore, pg_basebackup, pg_receivewal, pg_rewind, pg_waldump), PROJ's "
        "command-line tools, apt, dpkg and util-linux's logger and lslogins also link libzstd, "
        "but nothing in the entrypoint or this repository runs them. libarchive13 and libblosc1 "
        "are used only by GDAL, which only postgis_raster loads, and it is never created. "
        "Adding compressed init scripts from an untrusted source, replaying WAL or a base backup "
        "from an untrusted source, or running PostgreSQL's client tools over untrusted "
        "zstd-compressed input inside the container would void this claim.",
    ),
    # Triaged 2026-12-21 against the image built from docker/db/Dockerfile (dpkg 1.21.23,
    # libcryptsetup12 2:2.6.1-4~deb12u2, postgresql-17-postgis-3 3.7.0+dfsg-3.pgdg12+1).
    "CVE-2026-91094": (
        NOT_PRESENT,
        "The directory traversal is in unpacking \"3.0 (quilt)\" Debian source packages, which is "
        "done by dpkg-source and the Dpkg::Source Perl modules. Those ship in dpkg-dev and "
        "libdpkg-perl, which are not installed: the image has no dpkg-source and no "
        "/usr/share/perl5/Dpkg. The installed dpkg package handles binary packages only.",
    ),
    "CVE-2026-154197": (
        NOT_IN_PATH,
        "The flaw is in opening a LUKS volume whose header has been crafted, where the header's "
        "cipher string can alter the device-mapper table, so it needs something to open a LUKS "
        "volume. Nothing in the image does. libcryptsetup12 is installed only as a dependency of "
        "the systemd package, itself a dependency of postgresql-common. The programs that link it "
        "are systemd's disk tools (such as systemd-cryptsetup and systemd-cryptenroll), and "
        "systemd is not running (PID 1 is postgres). libmount can also load it, but only to set up "
        "dm-verity for a mount given verity options, and it asks for the dm-verity format, not "
        "LUKS. Neither postgres nor postgis-3.so links libcryptsetup or libmount, the entrypoint "
        "opens no volume, the cryptsetup tool is not installed, there is no /etc/crypttab, and "
        "/etc/fstab has no entries. The server also runs as the postgres user with no effective "
        "capabilities, and device-mapper needs CAP_SYS_ADMIN.",
    ),
    "CVE-2026-144603": (
        NOT_PRESENT,
        "The integer overflow is in rt_raster_generate_new_band() in PostGIS's raster code, in "
        "versions before 3.7.0. The installed version is 3.7.0, which contains the upstream fix "
        "(PostGIS commit b76210d7): the band size is computed in size_t from 16-bit dimensions "
        "and checked before allocation. Scanners still report it because Debian tracks its own "
        "bookworm package (3.3.2) as unfixed, while this image installs PostGIS from PGDG. "
        "Independently, the function is reached only through the postgis_raster extension, which "
        "is never created: the database enables vector PostGIS only.",
    ),
}

# CVE-specific evidence layered ON TOP of a package rule, rather than replacing it.
#
# These are the statements where the recorded triage is the package rationale plus a
# sentence or two naming what the individual flaw needs and why that is still unreachable.
# They are kept here rather than in CVE_POLICY on purpose: a CVE_POLICY entry answers for
# every package attached to the CVE, which would bypass the per-package check below, so a
# newly affected package outside GDAL_CHAIN would silently inherit a GDAL rationale. Via
# this table the package rule is still consulted for each package, and an uncovered one
# still forces the whole statement to under_investigation.
CVE_ADDENDUM = {
    "CVE-2026-26197": (
        "The CVE's out-of-bounds read requires opening a corrupted HDF5 file through libhdf5's "
        "own reader, which is only reachable via GDAL's HDF5 driver -- never loaded here, "
        "consistent with the existing CVE-2018-11205 statement for these same two packages."
    ),
    "CVE-2026-77214": (
        "The over-read is in XML_ParseBuffer, reached only by a process that parses XML through "
        "expat. libexpat1 is not in the postgres base image; it arrives with the PostGIS install, "
        "whose other expat consumers (dbus, via libdbus-1-3, and fontconfig, via GDAL's poppler) "
        "never run here either -- no dbus daemon is started and every running process is "
        "postgres. Consistent with the existing CVE-2025-59375 and CVE-2026-66046 statements for "
        "this same package."
    ),
    "CVE-2026-115504": (
        "The overflow is in ffgcls2(), reached only when CFITSIO reads a variable-length string "
        "column from a crafted FITS file. libcfitsio10 arrives only as a dependency of GDAL, for "
        "its FITS raster driver, which postgis_raster alone could load; nothing in this image "
        "opens a FITS file."
    ),
    "CVE-2026-111124": (
        "The out-of-bounds read is in CFITSIO's tile-decompression code (imcompress.c), reached "
        "only when a program reads pixels from a crafted compressed FITS image. libcfitsio10 "
        "arrives only as a dependency of GDAL, for its FITS raster driver, which postgis_raster "
        "alone could load; nothing in this image opens a FITS file."
    ),
    "CVE-2026-111125": (
        "The out-of-bounds read is in CFITSIO's HCOMPRESS tile decoder (fits_hdecompress.c), "
        "reached only when a program reads pixels from a crafted compressed FITS image. "
        "libcfitsio10 arrives only as a dependency of GDAL, for its FITS raster driver, which "
        "postgis_raster alone could load; nothing in this image opens a FITS file."
    ),
    "CVE-2026-155199": (
        "The out-of-bounds write is in EHgetmetavalue() in GDAL's HDF4 raster driver "
        "(frmts/hdf4/hdf-eos/EHapi.c), reached only by opening a crafted HDF4-EOS file; nothing "
        "in this image opens one, and GDAL's command-line tools are not installed."
    ),
    "CVE-2026-159352": (
        "The overflow is in NCDFGet1DVar() in GDAL's netCDF driver "
        "(frmts/netcdf/netcdfdataset.cpp), reached only by opening a crafted netCDF file; nothing "
        "in this image opens one, and GDAL's command-line tools are not installed."
    ),
    "CVE-2026-84450": (
        "Upstream places the affected range at libheif 1.19.0 through 1.23.2; the installed "
        "libheif1 is 1.15.1-1+deb12u1, which predates it. Independently, libheif is reached only "
        "through GDAL's HEIF raster driver, which postgis_raster alone could load."
    ),
    "CVE-2026-84451": (
        "Upstream places the affected range at libheif 1.19.0 through 1.23.2 (an incomplete fix "
        "for CVE-2026-62292); the installed libheif1 is 1.15.1-1+deb12u1, which predates it. "
        "Independently, libheif is reached only through GDAL's HEIF raster driver, which "
        "postgis_raster alone could load."
    ),
}

PACKAGE_POLICY = {}
for _p in GDAL_CHAIN:
    PACKAGE_POLICY[_p] = (NOT_IN_PATH, GDAL_REASON)
for _p in PERL_PKGS:
    PACKAGE_POLICY[_p] = (NOT_IN_PATH, PERL_REASON)
PACKAGE_POLICY["libxml2"] = (NOT_IN_PATH, LIBXML2_REASON)
# Loaded by PROJ but never called (PROJ_NETWORK_OFF), so the claim holds for the package as a
# whole. libsqlite3-0 and libtiff6 get no package rule: PROJ runs their code, so each new CVE
# has to be read on its own and arrives as under_investigation until it is.
PACKAGE_POLICY["libcurl4"] = (NOT_IN_PATH, CURL4_REASON)
PACKAGE_POLICY["libssh2-1"] = (NOT_IN_PATH, LIBSSH2_REASON)

# Packages which also need a product entry of their own for a CVE. Trivy applies an image-level
# statement by walking from the package up its dependency graph to the image, and keeps the
# finding if any path ends early. libdevmapper1.02.1 and dmsetup depend on each other, and one path
# from each package below ends in that loop, so an image-level statement never clears it. Trivy
# checks a package named as the product first, before it walks anything.
# Only list a package here when the reason holds for the package itself, wherever it is installed:
# libudev1 is a library with no systemd-homed code in it, and libc6 carries neither the faulty
# character maps (they are in locales) nor a locale compiled from them.
STANDALONE_PRODUCTS = {
    "CVE-2026-146838": {"libc6"},
    "CVE-2026-16742": {"libudev1"},
}

UNDER_INVESTIGATION_NOTE = (
    "General-purpose OS package. Not yet individually analysed for reachability in this "
    "image; no exploitability claim is made. Tracked for the next review."
)


def fail(message):
    """Exit 2: the alert source could not be read.

    Distinct from exit 1 (a deliberate refusal to write) on purpose -- an unreachable
    input is a broken run, not a triage decision about the document.
    """
    print("error: " + message, file=sys.stderr)
    sys.exit(2)


def fetch_alerts():
    """Open Trivy alerts for the db image, from GitHub code scanning."""
    out = subprocess.run(
        ["gh", "api", "repos/%s/code-scanning/alerts?state=open&per_page=100" % REPO, "--paginate"],
        capture_output=True, text=True,
    )
    if out.returncode != 0:
        fail("gh api failed: %s" % out.stderr.strip())
    alerts = []
    for chunk in re.findall(r"\[.*?\](?=\s*\[|\s*$)", out.stdout, re.S) or [out.stdout]:
        try:
            alerts.extend(json.loads(chunk))
        except json.JSONDecodeError:
            pass
    return [a for a in alerts if a.get("tool", {}).get("name") == "Trivy"]


def field(msg, key):
    m = re.search(key + r":[ \t]*([^\n]*)", msg)
    return m.group(1).strip() if m else ""


def package_purl(name):
    """The identifier Trivy will actually match against a scanned Debian package.

    Bare on purpose: no version, no `distro=` qualifier. Trivy matches VEX subcomponents by
    PURL, and any qualifier present in the statement must also match the scanned package.
    A mismatch is not an error and not a warning -- the statement is skipped in silence and
    the CVE stays unsuppressed, so the failure looks exactly like a VEX that was never
    passed at all.

    This generator used to emit `pkg:deb/debian/<pkg>@<version>?distro=debian-12`. The image
    is Debian 12.15, so `distro=debian-12` never matched, and pinning the version meant the
    statement also expired the moment the package was rebuilt. Every statement in the
    working document uses the bare form, because both qualifiers were already removed by
    hand once the gate proved they did not match -- the subcomponent in 52718205 ("so Trivy
    actually applies it") and the product identifier in 4a2bde1e. The generator was never
    brought in line, so regenerating would have re-introduced both at once and produced a
    document that suppresses nothing while looking entirely correct.
    """
    return "pkg:deb/debian/%s" % name


def existing_statement_count(path):
    """How many statements the document at `path` already has; None if unreadable."""
    try:
        with open(path, encoding="utf-8") as fh:
            return len(json.load(fh).get("statements", []))
    except (OSError, ValueError):
        return None


def write_document(doc, path, allow_shrink=False):
    """Write `doc` to `path`, refusing the two writes that destroy the suppression set.

    This tool's failure mode is uniquely bad: its input is a remote alert list, and an
    empty input produces a structurally valid document that asserts nothing. Committed,
    that silently drops every not_affected statement the image scan gate depends on, and
    the run reports success while doing it. Both guards exist because that is not
    hypothetical -- it is what this tool did on 2026-08-26, once every code-scanning alert
    had been dismissed and fetch_alerts() began returning an empty list (issue #1463).

    Returns the number of statements written. Raises SystemExit on refusal.
    """
    new_count = len(doc.get("statements", []))
    old_count = existing_statement_count(path)

    if new_count == 0:
        raise SystemExit(
            "refusing to write an empty VEX document to %s.\n"
            "No statements were generated, which almost always means the alert source is\n"
            "empty rather than that nothing is vulnerable -- check that open Trivy alerts\n"
            "exist in code scanning before trusting this result." % path
        )

    if old_count is not None and new_count < old_count and not allow_shrink:
        raise SystemExit(
            "refusing to shrink %s from %d statements to %d.\n"
            "Dropping suppressions un-suppresses findings the image scan gate currently\n"
            "clears, so this is a gate failure waiting to happen. If the reduction is\n"
            "intended, re-run with --allow-shrink and say why in the commit message."
            % (path, old_count, new_count)
        )

    # Temp file in the same directory, then rename: an interrupted or failed write leaves
    # the previous document intact rather than a half-written one.
    directory = os.path.dirname(os.path.abspath(path)) or "."
    os.makedirs(directory, exist_ok=True)
    fd, tmp = tempfile.mkstemp(dir=directory, suffix=".tmp")
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as fh:
            json.dump(doc, fh, indent=2)
            fh.write("\n")
        os.replace(tmp, path)
    except BaseException:
        if os.path.exists(tmp):
            os.unlink(tmp)
        raise
    return new_count


def parse_args(argv=None):
    ap = argparse.ArgumentParser(description="Generate the simis-cms-db OpenVEX document.")
    ap.add_argument("--output", default=DEFAULT_OUTPUT,
                    help="where to write the document (default: %(default)s)")
    ap.add_argument("--replace", action="store_true",
                    help="rebuild the whole document from the open alerts instead of merging "
                         "into the existing one. The open alerts omit every triaged (dismissed) "
                         "CVE, so this almost always shrinks the document; the shrink guard "
                         "still applies.")
    ap.add_argument("--allow-shrink", action="store_true",
                    help="permit writing fewer statements than the existing document has. "
                         "Losing suppressions un-suppresses findings the scan gate clears, "
                         "so this needs a reason in the commit message.")
    return ap.parse_args(argv)


def group_alerts(alerts):
    """vulnerability -> {affected package names}, for alerts that have no fix.

    Versions are deliberately not carried: statements identify packages by bare PURL, so a
    version here would be collected and then dropped. See package_purl().
    """
    grouped = OrderedDict()
    for a in alerts:
        msg = a.get("most_recent_instance", {}).get("message", {}).get("text", "")
        pkg, fixed = field(msg, "Package"), field(msg, "Fixed Version")
        if fixed:
            continue  # a fix exists -> fix it, never VEX it
        cve = a["rule"]["id"]
        grouped.setdefault(cve, set()).add(pkg)
    return grouped


def build_statement(cve, pkgs):
    """One statement for `cve` covering every package in `pkgs`, decided by the policy tables."""
    # A statement's justification must hold for every affected package in it.
    decisions = set()
    reasons = []
    # sorted(), not raw iteration order: `reasons` is joined into the impact_statement,
    # and set iteration order varies between processes, which would make every
    # regeneration produce a spurious diff.
    for pkg in sorted(pkgs):
        if cve in CVE_POLICY:
            st, why = CVE_POLICY[cve]
        elif pkg in PACKAGE_POLICY:
            st, why = PACKAGE_POLICY[pkg]
            if cve in CVE_ADDENDUM:
                why = "%s %s" % (why, CVE_ADDENDUM[cve])
        else:
            st, why = None, UNDER_INVESTIGATION_NOTE
        decisions.add(st)
        if why not in reasons:
            reasons.append(why)

    subcomponents = [{"@id": package_purl(p)} for p in sorted(pkgs)]
    products = [{"@id": PRODUCT_PURL, "subcomponents": subcomponents}]
    products += [{"@id": package_purl(p)}
                 for p in sorted(STANDALONE_PRODUCTS.get(cve, set()) & set(pkgs))]
    stmt = {
        "vulnerability": {"name": cve},
        "products": products,
    }
    # Only claim not_affected when EVERY affected package in this CVE is justified.
    if None in decisions or len(decisions) != 1:
        stmt["status"] = "under_investigation"
        stmt["impact_statement"] = UNDER_INVESTIGATION_NOTE
    else:
        stmt["status"] = "not_affected"
        stmt["justification"] = decisions.pop()
        stmt["impact_statement"] = " ".join(reasons)
    return stmt


def statement_packages(stmt):
    """Package names a statement already covers, read back from its bare subcomponent PURLs."""
    return {
        sc["@id"].rsplit("/", 1)[-1]
        for product in stmt.get("products", [])
        for sc in product.get("subcomponents", [])
    }


def merge_statements(existing, grouped):
    """Fold the alert feed into the existing statements without losing any of them.

    Returns (statements, added, updated): the merged list, and the CVEs that were added and
    re-derived. Existing statements keep their position and their exact content -- including
    any whose alert has since been dismissed or closed, because a closed alert is not evidence
    that the CVE left the image -- with two exceptions, both re-derived from the policy tables:

    - the feed shows a package the statement does not cover yet, so the claim has to be
      re-checked for it rather than extended to it;
    - the statement is still under_investigation. It records no triage decision to protect,
      so re-deriving it can only pick up a policy entry added since (the pending queue
      draining) or leave it as it is. Without this, a CVE merged in as under_investigation
      would stay that way after its triage was written into CVE_POLICY.

    New CVEs are appended in CVE order, after everything already recorded.
    """
    statements, added, updated = [], [], []
    seen = set()
    for stmt in existing:
        cve = stmt["vulnerability"]["name"]
        seen.add(cve)
        covered = statement_packages(stmt)
        new_pkgs = grouped.get(cve, set()) - covered
        if new_pkgs or stmt.get("status") == "under_investigation":
            rebuilt = build_statement(cve, covered | new_pkgs)
            if rebuilt != stmt:
                statements.append(rebuilt)
                updated.append(cve)
                continue
        statements.append(stmt)
    for cve in sorted(c for c in grouped if c not in seen):
        statements.append(build_statement(cve, grouped[cve]))
        added.append(cve)
    return statements, added, updated


def load_existing(path):
    """The document already at `path` (key order kept), or None if there is none.

    A document that exists but cannot be parsed is a refusal, not a fresh start: merging
    means keeping what is there, and the likeliest cause is a shell redirect (`> path`)
    that emptied the file before this process started.
    """
    try:
        with open(path, encoding="utf-8") as fh:
            return json.load(fh, object_pairs_hook=OrderedDict)
    except FileNotFoundError:
        return None
    except (OSError, ValueError) as exc:
        raise SystemExit(
            "cannot merge into %s: %s.\n"
            "If it was emptied by a shell redirect, restore it (git checkout -- %s) and run\n"
            "the tool without '>' -- it writes the document itself. --replace rebuilds from\n"
            "the alerts alone instead." % (path, exc, path)
        )


def summarize(statements):
    n_na = sum(1 for s in statements if s["status"] == "not_affected")
    return "%d not_affected, %d under_investigation" % (n_na, len(statements) - n_na)


def main():
    args = parse_args()
    alerts = fetch_alerts()
    grouped = group_alerts(alerts)
    now = datetime.datetime.now(datetime.timezone.utc).replace(microsecond=0).isoformat()

    existing = None if args.replace else load_existing(args.output)
    if existing is None:
        statements = [build_statement(cve, pkgs) for cve, pkgs in sorted(grouped.items())]
        doc = OrderedDict([
            ("@context", "https://openvex.dev/ns/v0.2.0"),
            ("@id", VEX_ID),
            ("author", AUTHOR),
            ("timestamp", now),
            ("version", 1),
            ("tooling", "tools/generate-db-vex.py"),
            ("statements", statements),
        ])
        written = write_document(doc, args.output, allow_shrink=args.allow_shrink)
        print("wrote %d statements to %s: %s" % (written, args.output, summarize(statements)),
              file=sys.stderr)
        return

    statements, added, updated = merge_statements(existing.get("statements", []), grouped)
    if not added and not updated:
        print("no change: every CVE in the %d open alert(s) already has a statement in %s"
              % (len(alerts), args.output), file=sys.stderr)
        return

    doc = OrderedDict(existing)
    doc["statements"] = statements
    doc["version"] = int(existing.get("version", 0)) + 1
    doc["last_updated"] = now
    written = write_document(doc, args.output, allow_shrink=args.allow_shrink)
    new = [s for s in statements if s["vulnerability"]["name"] in added]
    print("merged into %s: %d statements (was %d), version %d" % (
        args.output, written, len(existing.get("statements", [])), doc["version"]), file=sys.stderr)
    if added:
        print("  added %d: %s -- %s" % (len(added), ", ".join(added), summarize(new)),
              file=sys.stderr)
    if updated:
        print("  re-derived %d (newly affected package, or pending triage now in the policy): %s"
              % (len(updated), ", ".join(updated)), file=sys.stderr)


if __name__ == "__main__":
    main()
