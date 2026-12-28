# SimIS CMS database image

PostgreSQL 17 with PostGIS, used by `docker-compose` and published as
`ghcr.io/simisrnd/simis-cms-db`. Built from [`Dockerfile`](Dockerfile).

## Container CVE posture

The image is scanned with Trivy on every publish
(`.github/workflows/publish-images.yml`); results appear under the repository's
**Security → Code scanning** tab, category `image-simis-cms-db`.

The Dockerfile is hardened to clear every finding that actually has a fix:

- **Base pinned to Debian 12 "bookworm"** rather than the newer trixie default.
  Bookworm's packages are more fully triaged by Debian security, so far fewer
  CVEs are outstanding (~92 vs ~138 HIGH/CRITICAL at the time of writing).
- **`gosu` is rebuilt** from source with a current Go toolchain, so its static
  binary no longer carries the base image's outdated Go-stdlib CVEs.
- **`apt-get upgrade`** applies any OS-package fixes Debian has already published.

### The remaining findings are not fixable here

After the above, the residual HIGH/CRITICAL alerts are all Debian OS-package
CVEs that Trivy reports with **no fixed version available** — status
`affected`, `fix_deferred`, or `will_not_fix`. There is nothing to upgrade to;
Debian has not shipped a fix.

They are pulled in almost entirely by **PostGIS and its GDAL dependency tree**
(gdal, libheif, libcurl, perl, the MariaDB client libraries, and so on). In this
image that surface is not reachable the way the CVEs describe: it is a
database-only container, not internet-facing, and PostgreSQL serving SQL does
not exercise those libraries, apart from the few that PostGIS's PROJ dependency
loads (see below). Real-world exploitability is low.

### Machine-readable VEX

The reasoning above is also published as an [OpenVEX](https://openvex.dev) document so a
scanner can act on it without a human reading this file:

    docker/db/vex/simis-cms-db.openvex.json

Use it to suppress the findings we have justified, while still surfacing anything new:

```sh
trivy image --vex docker/db/vex/simis-cms-db.openvex.json \
  --scanners vuln --severity HIGH,CRITICAL ghcr.io/simisrnd/simis-cms-db
```

**What it claims, and what it deliberately does not.** Statements are `not_affected` only
where there is a concrete, checkable reason, and each carries an `impact_statement` saying
what was verified:

- **PostGIS/GDAL dependency chain** (gdal, libaom, libheif, libde265, libhdf5, libcfitsio,
  libjxl, libexpat, libcurl3-gnutls) — `vulnerable_code_not_in_execute_path`. The database
  enables **vector PostGIS only** (`CREATE EXTENSION postgis`); `postgis_raster` is never
  created, so GDAL's raster decoders and remote-dataset drivers are never loaded.
- **Libraries PROJ loads into the server** (libsqlite3, libtiff, libcurl4, libssh2) — these
  are *not* GDAL-only. Vector PostGIS links PROJ, and PROJ links them, so they are loaded
  whenever PostGIS is; until 2026-11-08 they were wrongly listed under the GDAL chain above.
  - **libcurl4 and libssh2** — `vulnerable_code_not_in_execute_path` for the package as a
    whole: PROJ calls libcurl only to download grids, and only with its networking on, which
    `proj.ini` turns off; libssh2 is used only through libcurl.
  - **libsqlite3 and libtiff** — triaged one CVE at a time, because PROJ does run their code:
    it reads its own `proj.db` through SQLite and would read GeoTIFF grids through libtiff.
    The FTS5 and session-extension flaws (CVE-2026-11822, -11824, -119373, -119374,
    -119379, -154739, -154740) and the PixarLog flaw (CVE-2026-12912) are
    `vulnerable_code_not_in_execute_path`, since PROJ never uses those features. CVE-2025-7458 (SQLite), CVE-2023-52355 and
    CVE-2026-36849 (libtiff) are `vulnerable_code_cannot_be_controlled_by_adversary`: PROJ
    runs only its own SQL, and no TIFF exists on the image for it to read. Placing one needs
    file-write privileges that already amount to superuser. A new CVE in either library
    arrives as `under_investigation`.
  - **Command-line tools** — CVE-2026-52490 (`tiffcrop`), CVE-2026-12064 (the `curl` tool) and
    CVE-2026-119586 (the `sqlite3` shell's `.recover`) are `vulnerable_code_not_present`: none of
    these tools is installed.
- **MariaDB client library** (libmariadb3, mariadb-common) — triaged one CVE at a time. Both
  packages are installed only because GDAL links the client library, and only
  `postgis_raster`, which is never created, loads GDAL. Flaws in the MariaDB or MySQL server
  (most recently CVE-2026-101775, -101796 and -144663) are `vulnerable_code_not_present`: no
  server is installed, only the client library and one configuration file. CVE-2026-101679,
  in the client programs, is `vulnerable_code_not_in_execute_path`: no client program is
  installed, and no running process loads the library.
- **Perl** (perl, perl-base, perl-modules, libperl) — `vulnerable_code_not_in_execute_path`.
  `postgresql-17-plperl` is **not installed**, so the engine cannot invoke Perl, and the
  entrypoint is the stock postgres shell entrypoint.
- **libxml2** — `vulnerable_code_not_in_execute_path`. Reached only via the `xml` type and
  `xpath()`/`xmltable()`; the shipped schema declares no xml columns.
- **zlib1g / CVE-2023-45853** — `vulnerable_code_not_present`. The flaw is in zlib's MiniZip
  contrib component, which Debian does not build into the shared libz shipped here (hence
  Debian's will-not-fix). **CVE-2026-85091** is `vulnerable_code_not_present` too: its
  `gz_vacate()` does not exist in zlib 1.2.13. **CVE-2026-76844** is
  `vulnerable_code_not_in_execute_path`: it is in zlib's gzFile write API, which the server,
  PostGIS and PROJ never call; only `pg_dump`, `pg_basebackup` and libxml2's compressed-file
  output do, and nothing here runs those.
- **postgis and postgresql-\*-postgis-3(-scripts) / CVE-2026-73515** —
  `vulnerable_code_not_in_execute_path`. The flaw is in PostGIS's own
  `ST_FromFlatGeobuf()`/`ST_AsFlatGeobuf()` functions (memory disclosure and DoS via a
  malformed FlatGeobuf buffer) — this is PostGIS's native code, not the GDAL/OGR chain covered
  above, so it needed its own entry. The application never calls either function (a
  full-repository search finds zero references), so the vulnerable parser is never invoked.
- **postgresql-\*-postgis-3(-scripts) / CVE-2026-144603** — `vulnerable_code_not_present`. The
  raster integer overflow is fixed in PostGIS 3.7.0, the installed version. Scanners still report
  it because Debian tracks its own, older bookworm package as unfixed, while this image installs
  PostGIS from PGDG. The raster extension is never created either.
- **dpkg / CVE-2026-91094** — `vulnerable_code_not_present`. The flaw is in unpacking Debian
  *source* packages, which needs `dpkg-source` (dpkg-dev, libdpkg-perl); neither is installed.
- **libcryptsetup12 / CVE-2026-154197** — `vulnerable_code_not_in_execute_path`. It needs
  something to open a crafted LUKS volume. The library is here only because postgresql-common
  depends on systemd, whose disk tools link it; systemd does not run, and the server never
  loads the library.
- **General-purpose OS utilities** (ncurses, gzip, util-linux, libldap, sysstat, libacl1) —
  triaged one CVE at a time, because the reasoning is per-flaw rather than per-package: the
  ncurses overflow is in the `infocmp` binary nothing here invokes; `gzip` runs only over the
  image's own plain-text `init.sql`; sysstat's collectors start only from cron or systemd
  timers, and neither runs here; the libldap path needs LDAP authentication, which is not
  configured. Three carry their own justification rather than
  `vulnerable_code_not_in_execute_path` — **CVE-2026-14456** (libssl3, openssl) is
  `vulnerable_code_not_present`, since the flaw is in OpenSSL's QUIC listener, introduced in
  3.5.0 and absent from bookworm's 3.0.x; **CVE-2026-107494** (libssl3, openssl) is too, since
  it is in OpenSSL's QUIC stack (affected from 3.5.0) and the 3.0.x line has no QUIC code at
  all; **CVE-2026-53613** (util-linux) is
  `inline_mitigations_already_exist`, since the Dockerfile's `chmod u-s` on `mount`/`umount`
  removes the setuid transition the TOCTOU needs.
- **Zstandard / CVE-2026-124851** (libzstd1, zstd) —
  `vulnerable_code_cannot_be_controlled_by_adversary`. The installed 1.5.4 is affected, but the
  flaw leaks zstd's internal buffer through decompressed output, so it needs an attacker who can
  supply compressed data and read the result. Nothing here decompresses such data:
  PostgreSQL decompresses zstd only to restore full-page images from WAL it wrote itself; the
  JIT feeds LLVM only the server's own uncompressed bitcode; PROJ's libtiff and libcurl never
  see a zstd-compressed TIFF or HTTP response, since no TIFF exists on the image and PROJ's
  networking is off; and the `zstd` tool runs only over `*.sql.zst` init scripts, of which the
  image ships none.
- **MIT krb5** (libkrb5-3, libgssapi-krb5-2, libk5crypto3, libkrb5support0) — only the client
  libraries are installed, and PostgreSQL links them. Flaws in the KDC, kadmind and the
  libraries only they use (libkdb5, libkadm5, libgssrpc) are `vulnerable_code_not_present`.
  CVE-2026-71199 (authentication indicators) is `vulnerable_code_not_in_execute_path`: it needs
  a ticket decrypted with a keytab key, and there is no keytab. CVE-2026-107364 and
  CVE-2026-137717 are in the KDC's own request handling, so `vulnerable_code_not_present`.
  CVE-2026-119079 is in libkrb5's shared ASN.1 decoder but `vulnerable_code_not_in_execute_path`: the only untrusted Kerberos input is
  the token PostgreSQL passes to `gss_accept_sec_context()` for a GSSAPI encryption request,
  with no acceptor credential. With no keytab, the krb5 and SPNEGO acceptors stop at acquiring
  credentials before decoding it, and the GSS-API layer refuses IAKERB (not a default
  mechanism) whenever no acceptor credential is given.
- **Linux-PAM / CVE-2025-6020** — `vulnerable_code_not_in_execute_path`. The flaw is in
  `pam_namespace`, which no stack in `/etc/pam.d` lists, and nothing in the container opens a
  PAM session.

Because those reasons are about individual flaws, they are keyed by CVE in the generator and say
nothing about the next CVE in the same package: a newly published ncurses or util-linux issue
still arrives as **`under_investigation`**, not `not_affected`. That remains the default for
anything not yet analysed. We make no exploitability claim we cannot support; uncertainty is
never rendered as "safe".

> **Scope.** These statements describe the image **as shipped and configured**. If an operator
> installs PL/Perl, creates `postgis_raster`, uses PostgreSQL's `xml` type, configures LDAP,
> PAM or GSSAPI (Kerberos) authentication or adds a keytab, adds compressed `*.sql.gz` or
> `*.sql.zst` init scripts from an untrusted source, replays WAL or a base backup from an
> untrusted source, or runs `pg_dump` or `pg_basebackup` with gzip compression, or PostgreSQL's
> client tools over untrusted zstd-compressed input, inside the container, the corresponding
> statements no longer hold and the VEX should be re-evaluated.

Update the document after any rebuild changes the finding set (it only ever emits statements
for findings with **no** available fix):

```sh
python3 tools/generate-db-vex.py
```

This **merges** the open code-scanning alerts into the existing document. Every statement
already there is kept exactly as written -- including ones whose alert has been dismissed, since
a dismissed or closed alert is not evidence that the CVE left the image. A CVE the document
lacks gets a statement from the policy tables (`not_affected` where they cover it,
`under_investigation` otherwise), and `version` and `last_updated` are bumped. An existing
statement is re-derived only when the feed shows a package it does not cover yet, so a newly
affected, unanalysed package still downgrades it to `under_investigation` rather than
inheriting a claim made for other packages -- and a statement still `under_investigation` is
re-derived on every run, so it picks up its triage as soon as that is added to `CVE_POLICY`.
A merge never drops a statement, and a run with nothing new writes nothing.

The script writes the document itself rather than being redirected into it. `>` truncates
the target before the script starts, so a refusal to write could not protect a file the
shell had already emptied -- a merge that finds the document unreadable refuses rather than
starting over. `--replace` rebuilds the whole document from the open alerts alone (the old
behaviour); it still refuses an empty document, and refuses to reduce the statement count
without `--allow-shrink` -- losing suppressions un-suppresses findings the image scan gate
currently clears.

### Triaged alerts are dismissed, so an open one means work

The triage scan (`image-simis-cms-db-triage` in `publish-images.yml`) reports the unfixable
findings deliberately, and re-reports them on every build. Writing a statement here does not
close a code-scanning alert, so the list grew to 141 open alerts that no one could act on --
exactly where a genuinely new CVE would have been lost.

Since 2026-09-12, a finding whose CVE has a settled `not_affected` statement is **dismissed** in
code scanning as *won't fix*, with that statement's justification and CVE id in the dismissal
comment. What stays open is then the real queue: a CVE with no statement yet, which today means
the `under_investigation` entries carrying expiries in `.trivyignore`. The first pass dismissed
99 alerts (46 CVEs) and left 42 alerts (6 CVEs) open.

This changes nothing about the scan gate, which reads this document and `.trivyignore` rather
than alert states. It is also why the generator merges: with the triaged alerts dismissed, the
open ones are only the untriaged remainder, so a rebuild from them (`--replace`) produces a
fraction of the document and its shrink guard refuses the write. Until the merge existed, that
meant every pending entry was turned into a statement by hand. Now the pending queue drains
the intended way: once a pending CVE's alert is open, run the generator, check the new
statement, and delete its `.trivyignore` entry if it came out `not_affected`. A CVE that comes
out `under_investigation` keeps its entry until it is assessed; write the outcome into
`CVE_POLICY`, run the generator again, and delete the entry then.

Statements identify the image and its packages by **bare** PURL — `pkg:oci/simis-cms-db` and
`pkg:deb/debian/<pkg>`, with no version and no `distro=` qualifier. Trivy matches VEX
identifiers by PURL, and a qualifier in the statement must also match what it scanned; a
mismatch is skipped in silence, so a statement that does not match looks exactly like a VEX
that was never passed. Both qualifiers were removed by hand once the gate proved they did
not match — the subcomponent in `52718205`, the product in `4a2bde1e` — and the generator
now emits the bare form to match.

**A statement can match most of its packages and miss one.** Trivy applies an image-level
statement by walking from the package up its dependency graph to the image, and keeps the finding
if any path ends early. Packages that depend on each other, like `libdevmapper1.02.1` and
`dmsetup`, make such a path, which is why `libudev1` kept CVE-2026-16742 after the other systemd
packages were cleared. `libc6` is in the same position. `STANDALONE_PRODUCTS` in the generator adds that package to the statement
as a product of its own, which Trivy checks first. Use it only when the reason holds for the
package itself, not just for how this image uses it.

**Verify a regeneration actually suppresses something.** A VEX that matches nothing fails
silently, so scan with it before committing it; the run below must report *fewer* findings
than the same scan with no `--vex` at all:

```sh
docker build --pull -f docker/db/Dockerfile -t simis-cms-db:check .
trivy image --scanners vuln --severity CRITICAL,HIGH --exit-code 1 \
  --vex docker/db/vex/simis-cms-db.openvex.json \
  --ignorefile docker/db/.trivyignore simis-cms-db:check
```

**The policy tables and this document are kept in sync by a test.** They are two copies of
the same triage decisions, and for a while nothing held them together: statements were added
and enriched by hand while `CVE_POLICY`/`PACKAGE_POLICY` stood still, until a regeneration
would have downgraded eight triaged CVEs to `under_investigation` — which suppresses nothing
— and dropped the recorded evidence from six more, exiting 0 either way.
`test_policy_reproduces_every_committed_statement` now regenerates from this document's own
contents and requires the statements back byte-for-byte, so a hand-edit that skips the tables
fails in CI rather than in somebody's scan. **If you add a statement by hand, add its
reasoning to the tables in the same commit.**

That test fixes the *decisions*, not the statement count, and the two are not the same thing.
A scan of the current build reports 54 of the document's 60 CVEs, so a `--replace` rebuild driven
from one produces 54 statements and the shrink guard refuses the write until you pass
`--allow-shrink` to say the reduction is intended. Usually it is not. Checked on 2026-08-26, only two of the six
(`CVE-2026-55199`, `CVE-2026-55200`, libssh2) had actually gone away; the other four —
`CVE-2026-8932` (libcurl), `CVE-2026-26197` (libhdf5), `CVE-2026-56131` and `CVE-2026-56407`
(libexpat) — are **still present and still unfixed**, and merely re-rated LOW or MEDIUM, which
puts them outside the `--severity CRITICAL,HIGH` window the gate scans in. Dropping those
statements would un-suppress real findings for anyone scanning at a lower threshold, and a
re-rating back up would un-suppress them here. Statements for CVEs outside the current window
cost nothing, so keep them: before using `--allow-shrink`, scan at every severity and confirm
each dropped CVE is genuinely gone rather than merely quieter.

### They clear over time on their own

`publish-images.yml` rebuilds and re-scans the image on a monthly schedule, so
as Debian releases fixes the image adopts them automatically and the alert count
falls with no code change.

### New CVEs are found daily

`image-cve-watch.yml` scans the published images every day with the same settings as the
publish gates. When something new would fail the next publish it opens an issue, "New CVEs will
fail the next image publish", and closes it once a scan is clean. Triage the findings as described
above; the issue only gives early notice.

### Re-check locally

```sh
docker build -f docker/db/Dockerfile -t simis-cms-db:check .
trivy image --scanners vuln --severity HIGH,CRITICAL simis-cms-db:check
```
