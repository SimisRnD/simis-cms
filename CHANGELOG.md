# Changelog

All notable changes to SimIS CMS are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).
Versions follow the project's `YYYYMMDD.NNNNN` release scheme; the git tag is the
version prefixed with `v` (for example `v20260719.10000`). Database migrations
apply automatically on startup — always take a database backup before upgrading.

## [20261130.10000] - 2026-11-30

First release since `v20260807.10002` (2026-08-07), covering 791 merged pull
requests. The Content Security Policy is now fully enforced, with no inline
styles or handlers in the templates. Public and admin pages meet WCAG AA
contrast in light and dark mode, with correct heading levels, named controls,
and field help and errors linked to their fields. Editors get an Image Library
with shared alt text, a third menu level, richer calendar events and blog
feeds. The look is rebuilt on design tokens, with dark mode and a redesigned
admin console. Forms gain spam and privacy options, confirmation emails and
file upload fields.

### Added
- Image Library: upload from the Media Library page, store alt text once and
  use it wherever the image appears, find duplicates, and set a focal point
  for cropped views (#1193, #1325, #1326, #1374, #1375, #1444). Image usage is
  tracked across pages, stylesheets and settings, so unused images can be
  found (#1313, #1344, #1381).
- Blog: Atom feeds, off by default, with a title per blog and a per-post
  opt-out (#1185, #1419, #1548, #2045). Curated posts can link to the article
  they cite (#1420, #1958), a post can have a share image (#1975), and a
  showcase view shows images uncropped (#1428).
- Calendar: events can carry an address, an image and social card, an
  organizer and speaker, and ticket details (#1888, #1889, #1911, #1924,
  #2092). A single event has its own page layout (#1896).
- Navigation: a third menu level in the data, the menu editor, the header and
  the public site, with drag and drop between levels (#1733, #1746, #1760,
  #1774, #1794). The menu editor holds adds and deletes until Save and
  suggests page paths as you type (#1234, #1272).
- Web Pages list: filtering, sorting and export (#1127), flags for pages
  missing from the menu or without a description (#1271, #1716), and a report
  of redirects whose target is gone (#1948).
- Templates: a page to browse every template (#1262) and a starter template
  with a news sidebar (#1226).
- Site pieces: a `/subscribe` page (#1255), a full-width search bar (#1252),
  separate header and footer logo colors with a dark-mode logo (#1309, #1317),
  and an optional "Last updated" line under content (#1707).
- Widgets: upcoming federal holidays (#1560), a compact news sidebar (#1216),
  and weather from the National Weather Service API (#1304).
- Forms: a hidden honeypot field (#1159), an optional privacy notice (#1160),
  an optional confirmation email to the submitter (#1161), a one-click review
  link in the notification (#1165), and a Send Test Email button (#1157). Form
  Data shows each submission's review state (#2051), review actions are
  audit-logged (#1164), and the CSV export includes field values (#1150).
  Accepted submissions are reported to Google Analytics as `generate_lead`
  (#2074, #2117).
- Form file uploads, behind a feature flag and off by default. Each file is
  checked for size and type, images are rebuilt so only their pixels are
  stored, and files are scanned with ClamAV and served only to reviewers
  (#2161-2166, #2168). Images are limited to JPEG and PNG, and a site can turn
  off the scan for them (#2200).
- Dark mode for the base palette, tables and components (#1452, #1665).
- Design tokens: stylesheet colors route through theme tokens generated from a
  few base hues, and type sizes follow one scale (#1431, #1432, #1577, #1621,
  #1804).
- Structured data for search engines: events, news articles, breadcrumbs, the
  organization, videos and the site itself (#1183, #1369, #1796, #1829,
  #1911). A widget can set a page's Open Graph type and image (#1357, #1361).
- Reports: traffic by bot (#1144), downloads (#1892), a time-range control on
  the session charts (#1718), admin-curated High-Value Search Terms (#1148),
  and a zero-result alert based on failed searches (#1918).
- Admin tools: the Health Dashboard records recent service errors (#1128), the
  job queue dashboard shows error messages (#1126), a report lists schema
  objects the code needs that the database lacks (#1758), and a CSP Violations
  page shows what the policy refused and where it was first seen (#1476,
  #2153).
- Accounts: a break-glass administrator account whose every use alerts the
  other administrators (#1555, #1713). The user page shows whether a setup
  link is outstanding and lets an admin copy it instead of reissuing it
  (#1838, #1841). Any account can be deleted, with its content kept under a
  holding account (#2141). People can show the password they're typing
  (#1706).
- Email: STARTTLS for SMTP (#1332), branded emails (#1714), and workflow
  emails that can address everyone holding a capability (#1554).
- REST API: write endpoints for mailing list members (#1122) and an OpenAPI
  spec for every endpoint (#2198).
- Single sign-on has a settings page instead of database updates (#1600).
- A `security.txt` file served from settings (#1907).
- Carousels have a pause control and respect reduced-motion settings (#1224,
  #1228).
- Server settings: `CMS_CLIENT_IP_HEADER` for sites behind a proxy (#1676) and
  `DB_MAX_POOL_SIZE` for the connection pool (#2032).
- Build checks that fail on a regression: inline handlers and styles (#1227,
  #2000), heading levels (#1662), token contrast (#1496), unnamed icon-only
  controls (#1964), unlinked field help (#2184), security headers (#1709),
  admin menu permissions (#1770) and code style (#1703). Every upgrade
  migration runs on every build (#1801), and a migration that transforms data
  needs a test (#1781).

### Changed
- Redesigned admin console with a warm palette, a new sidebar and a clearer
  type hierarchy, and its own color scheme setting (#1579, #1669, #1670,
  #1678, #1806).
- Settings screens are grouped on a page instead of listed in the menu
  (#1783), settings for a switched-off module are hidden (#1766), and settings
  labels use sentence case (#1204).
- The template catalog has accurate names and example content (#1286, #1291,
  #1295).
- Starter content for new installs: rewritten FAQ and Contact examples (#1301)
  and a seeded About Us page (#1141).
- Images: resized versions are encoded as WebP (#1901), there is a new 400px
  size (#1426), and images wider than 1600px are downscaled when they enter
  the library (#2113). Admin-run backfills cover existing images (#1902,
  #2129).
- Caching and compression: version-stamped styles and scripts, fonts and
  images are cached long-term (#1828, #1874, #1880), and generated pages are
  compressed in the application (#1878).
- Fewer database queries per page: caching page-link lookups removes about 50
  queries per page, and image lookups are remembered within a render (#2035,
  #2036).
- Faster first paint: the first hero image loads eagerly, the hero slider no
  longer shifts the page, and web fonts use `font-display: swap` (#1815,
  #1819, #1821).
- The application image is half the size (#1897) and runs Tomcat 11 on Ubuntu
  24.04 with security updates applied (#2075, #2079). The application waits
  for the database at startup instead of failing (#2088).
- Upload areas state the size limit, now 50 MB (#1346), and file lists show
  type icons (#1580, #1599).
- The video widget recognizes the links YouTube and Vimeo hand out (#1798),
  and hand-written YouTube embeds use the no-cookie host (#1623).
- A themed button's text color is derived from its fill, so it stays readable
  (#1543).
- Mailing lists have a stable id that survives a rename (#1729) and a required
  title (#1736).
- The invitation email is rebuilt (#1450), and the form notification subject
  is clearer (#1658).
- Calendar dates follow the site timezone (#1417).
- Account lockout thresholds are settings (#1694).
- Top Pages leaves out static files and non-page paths (#1259, #1742).
- Library updates: TinyMCE 8 (#2124), mermaid 12 (#2143), PrismJS 1.30
  (#1930), JobRunr 9 (#2071) and Stripe's Java library 34 (#2070), plus 82
  Dependabot updates to Java libraries, base images and build actions. Files
  that no page can load were removed from the package (#1882, #1890), and so
  was the RestFB library, which nothing used (#2214).

### Fixed
- Contrast meets WCAG AA in light and dark mode across calendars, buttons,
  labels, the page editor and admin panels (#1485, #1500, #1505, #1512,
  #1521).
- Heading levels: a blog post's title is the page's `h1` (#1522), widget
  titles are `h2` (#1562, #1612), and about 45 heading skips in admin pages
  are fixed (#1663, #1664).
- Controls have accessible names: icon-only buttons on public and admin pages
  (#1964, #1965) and 47 admin form controls (#1995).
- Form errors and help are linked to their fields: validation errors (#1960),
  settings help (#2178), and help on the calendar, form-builder and other
  admin forms (#2186-2188).
- Sign-up and payment forms: fields are labeled and marked for autocomplete
  (#2183, #2185), and status messages are announced (#2190).
- Keyboard: the focus ring is restored on links, buttons and inputs (#1504,
  #1985), and submenus expose whether they're open (#1756). Password managers
  can fill the sign-in form (#1932).
- Video captions pass through the content filter (#1466, #1629).
- About 20 fixes for controls the security policy had silently broken: delete
  buttons, pickers, uploads and reordering (#1134, #1202, #1334-1340).
- Forms: checkbox fields (#1136, #1138), default values (#1655), and values
  kept when a form redisplays with an error (#1596, #1672).
- Pages that silently failed to save (#1249, #1270), search results missing
  pages that aren't in the menu (#1752), and the favicon served where browsers
  ask for it (#1887).
- Crawling: template routes stay out of `sitemap.xml` and `llms.txt` (#1401),
  account and utility pages stay out of search indexes (#2022), paginated
  listings point to themselves (#1899), a trailing-slash URL redirects instead
  of returning 404 (#1846), and breadcrumbs skip parents with no published
  page (#2194).
- Email: the retry actually runs (#1125), and an admin is no longer told an
  invitation went out when mail isn't configured (#1411).
- A mailing-list signup form can't create a new list from a mistyped name
  (#1727).
- Long entries are refused with a message instead of failing at the database
  (#1751, #1883, #2112).
### Security
- The Content Security Policy is fully enforced. Styles, fonts, images, embeds
  and network calls each have a rule, with `default-src 'self'` behind them
  (#1447, #1471, #1472, #2154).
- No inline styles: templates and page content no longer carry `style`
  attributes, so the policy needs no `'unsafe-inline'` (#2001, #2014).
- Embeds come only from allowed hosts, checked when content is saved and again
  by the browser (#1472). A stored cross-site scripting hole in iframe
  addresses is closed (#1474).
- Security headers on every response: HSTS with `includeSubDomains`,
  `nosniff`, Cross-Origin-Resource-Policy, Permissions-Policy and COOP (#1826,
  #1913, #1936, #1949).
- Administrators can't act on accounts that outrank them: password resets,
  unlocking, unsuspending, and changing an email or username (#1843, #1845,
  #1850, #1856).
- An MFA policy that would lock everyone out is refused (#1553).
- Account links: setup links expire (#1840), setup and password-reset links
  carry their token in the URL path (#1813), and a password-reset request no
  longer reveals whether an address exists or destroys an outstanding link
  (#1864, #1866).
- Sign-in: single sign-on refuses suspended accounts (#2151), and permissions
  are re-read on every request (#2150).
- Restricted content: the Internal page flag limits who can view a page
  (#1700), the content API checks page access (#1712), and wiki search
  respects access (#2084).
- An optional data-only database login. With `DB_MIGRATION_USER` and
  `DB_MIGRATION_PASSWORD` set, migrations run as a separate login that owns
  the schema, and the login the application uses for every request can only
  read and write rows. With neither set, nothing changes (#2201).
- Captcha: a misconfigured captcha no longer accepts every submission. The
  form shows the built-in image captcha instead (#1618). reCAPTCHA can be
  verified through Google's Enterprise API (#1631).
- Database driver: the PostgreSQL JDBC driver moves to 42.7.15, which fixes
  flaws in how the driver reads SQL text that could let part of a string
  literal run as SQL (GHSA-4743-5rfh-f7mp, #2213).
- Database image: 32 pull requests assessed new, unfixable CVEs in the
  database image and recorded each result in the VEX document. The generator
  that writes it was repaired (#1470, #1473, #2056).
- Release integrity: the attestation covers the right image digest (#1644),
  the SBOM format is pinned (#1649), the secret scanner is pinned (#2068), and
  a failed publish opens an issue instead of notifying one person (#1451).

### Upgrade notes
- Drop-in WAR replacement. 69 database migrations run automatically on
  startup, adding 5 tables, 37 columns and 34 settings. Take a database backup
  first.
- Java 21, Tomcat 11.0.x and PostgreSQL 17 with PostGIS 3 are the supported
  baseline.
- Inline styles stop working. `style` attributes in page content no longer
  apply, and custom templates can't use inline handlers or styles (#2001,
  #2014).
- Embeds from hosts outside the built-in list need adding to
  `security.iframe.allowedHosts` (#1472).
- HSTS now sends `includeSubDomains`, which covers subdomains of the host that
  serves the site (#1936).
- A captcha with missing keys now shows the built-in image captcha instead of
  accepting every submission (#1618). To verify Google reCAPTCHA through the
  Enterprise API, set `captcha.google.projectid` and `captcha.google.apikey`;
  without them the earlier verification endpoint is still used (#1631).
- The content API now requires access to a page that shows the content
  (`security.contentApi.enforcePageAccess`, on by default) (#1712).
- Images wider than 1600px are downscaled on upload (#2113). Existing images
  change only when an admin runs the backfill.
- Mailing lists need a title (#1736).
- Account setup links expire (#1840).
- Off by default: blog feeds (`site.feed.xml`), form file uploads
  (`features.form-file-uploads`) and SMTP STARTTLS (`mail.starttls`).
- `security.txt` is on by default and served at `/.well-known/security.txt`.
  Set the security contact (#1907).
- For whoever runs the server: `CMS_CLIENT_IP_HEADER` for sites behind a proxy
  (#1676), `DB_MAX_POOL_SIZE` for the connection pool (#2032), and an
  application image based on Tomcat 11 and Ubuntu 24.04 (#2079).
- Major library versions: JobRunr 9 (#2071), Stripe's Java library 34 (#2070)
  and TinyMCE 8 (#2124).

## [20260807.10002] - 2026-08-07

Third tagged release since `v20260719.10000` (2026-07-20): the governed
draft/submit/approve/publish review workflow now extends to blog posts with
full version history, alongside a new admin-managed form builder and a
database-backed URL redirect manager. A parallel admin-UX overhaul pairs a
redesigned admin shell (Black Pearl palette, Inter typography) with in-page
guidance rolled out across nearly every admin dashboard, plus a new
editorial calendar and reorganized site/content analytics, Web Vitals, and
search-analytics reporting. Mailing lists gained double opt-in confirmation
and quarantine-reactivation hardening, and images moved to responsive
srcset delivery. A full-codebase security/quality audit sweep fixed
IDOR/mass-assignment, media-library ACL, secret-logging, and
broken-access-control findings, alongside several other access-control and
information-disclosure fixes found in parallel work this release (149
merged pull requests).

### Added
- REST API: read-only endpoints for retrieving web pages, blog posts, and
  folder files, each enforcing the same visibility/access rules as the live
  site, plus an authenticated endpoint for writing content blocks (#929,
  #978).
- Governed publish-review workflow: extended the existing
  draft-submit-approve-publish flow to blog posts; added bulk
  publish/unpublish/archive/delete actions to the admin web pages and blog
  posts lists, with archiving now actually taking a page or post offline
  instead of only hiding it from the admin view; added the same bulk actions
  for collection items; and added a "Get Preview Link" option in the visual
  editor that generates a time-limited, no-index link to an unpublished
  draft at its real page URL (#951, #961, #968-970).
- Content versioning: content blocks now keep a version history with a
  word-level diff between any two versions and the ability to restore an
  earlier one, matching the existing web page version history (#963).
- Editorial calendar: added an admin view aggregating scheduled, draft, and
  published web pages, blog posts, and calendar events by date, plus a
  "drafts with no dates" section surfacing content with no publish or
  expiration date set at all (#987, #999).
- Forms: added an admin-managed form builder at /admin/forms for
  configuring fields, CAPTCHA/spam settings, and notification emails from
  the UI instead of hand-editing widget XML; form submissions can now be
  auto-purged after a configurable retention period (default 90 days) once
  resolved; the Form Data page gained a spam-flagged filter; and a new
  admin documentation guide covers the builder's validation, captcha, spam
  heuristics, and rate limiting (#988, #1024-1025, #1027).
- Mailing lists: public self-service signups (footer form, its AJAX
  variant, and the checkout newsletter checkbox) now require confirming via
  an emailed link before activating, with an expiring token and a "Pending
  Confirmation" admin filter; admin-driven paths like CSV import continue
  to activate immediately since consent is already established there
  (#1026).
- Image handling: added lazy-loading, async decoding, and known
  width/height attributes across roughly 35 widget templates, and a
  focal-point picker so the server-generated square crop can center on an
  image's actual subject instead of dead center (#975, #991).
- Media library: added Date/Name/Size sorting and an Orphaned/Used filter
  to the Images admin page, plus a tagging system with a per-image
  assignment modal, a search filter, and an admin tag-management panel
  (#1055-1056).
- URL redirects: added a database-backed redirect manager with an admin UI
  for creating, editing, and disabling redirects without server file
  access, replacing the CSV-only mechanism (#981).
- Site analytics & stats: added a 30-day page view count column to the
  admin web pages list, a geographic-anomaly tile flagging countries that
  newly appear in top-5 traffic sources, and moved Facet Usage Breakdown to
  a new Search Analytics page alongside new search-volume,
  zero-result-rate, top-page, and near-miss reports broken down by content
  type (#930, #956, #1058).
- Cache management: added an admin dashboard for inspecting and clearing
  the application's in-memory caches, with hit/miss/eviction stats and an
  audit trail of clear actions (#933).
- SEO & AI visibility: added a /llms.txt endpoint publishing an
  admin-editable, access-filtered summary of the site's content for LLM and
  agentic-browsing clients, and grouped Sitemap, LLM/AI Visibility, and
  Robots/Crawlers settings into a new SEO & AI admin navigation section
  (#935, #1035).
- Theming: added automatic light/dark logo swapping, and a Footer Layout
  site property exposing the previously-unreachable 4-column footer
  template (#1004, #1065).
- Security & access control: added an admin "Reset MFA" action for
  clearing a locked-out user's second factor, extended the capability-grant
  permission system to the Users and Groups admin pages via a new
  users:manage capability, added a warning banner and on-demand trigger for
  the nightly audit-log tamper-evidence integrity check, and added a
  warning log when an App's private key falls back to unencrypted storage
  (#1036-1037, #1077, #1100).
- User & group management: added a Download CSV button to the admin users
  list, built from an explicit safe column list that excludes passwords,
  MFA secrets, and tokens (#1033).
- Audit & activity log: added a unified /admin/activity feed covering all
  six audit categories with a default 7-day window, category filters, and
  plain-language event descriptions, replacing an old page that only
  merged half the categories with no time bound (#1064).
- Database & job infrastructure: added a CI check that scans Flyway
  migration filenames for duplicate version numbers across install and
  upgrade sets, catching collisions between branches before they merge
  (#1090).
- In-app admin documentation: added in-page explanatory guidance to the
  System Health, Database Maintenance, Send Newsletter, User Groups,
  Users, Form Builder, Navigation Menu Editor/Edit Links, Web Pages, and
  Web Redirects admin pages (#1008, #1010, #1039, #1041-1042, #1045,
  #1051-1053).

### Changed
- Removed the USPS address-validation and package-tracking integration,
  since USPS shut down the underlying API and the feature had no reachable
  admin setting or active callers (#938).
- Removed the unused legacy Font Awesome 5 compatibility stylesheet, which
  duplicated icon fonts already loaded under Font Awesome 6 (#943).
- Redesigned the admin shell's visual style with a new
  Black Pearl/Anthracite/Frost color palette and Inter typography for the
  sidebar and topbar (previously falling back to a system font), added
  missing medium-weight font files, and grouped the admin dashboard's stat
  tiles into labeled sections (#1003).
- Reorganized the Site Analytics and Content Analytics admin pages into
  labeled sections (Traffic & Sessions, Users & Accounts, Mailing Lists,
  Forms, Content Engagement, etc.) with inline explanations of each tile's
  counting logic, and split the search-term tiles out to a new dedicated
  Search Analytics page since they're driven by a different data source
  (#1015, #1048).
- Removed the unreachable Apple Maps code path from MapWidget, since the
  map-tiles service resolver can never actually return a value other than
  openstreetmap or custom (#1084).
- Replaced three inconsistent, weak password-length checks (6-8 characters,
  no complexity) across registration, account activation, and checkout with
  a single configurable policy defaulting to a 15-character minimum with
  required character-class complexity (#1087).
- Reformatted the site properties editor's JSP so each per-property
  conditional sits on its own line instead of being packed onto a few very
  long lines, reducing the chance that unrelated branches editing different
  properties silently overwrite each other's changes on merge (#1091).
- Updated the mermaid npm dependency from 10.9.6 to 10.9.8 (#1092).

### Fixed
- Fixed several governed-publish-workflow gaps where a page or blog post's
  draft/review/approval status could be lost or bypassed: publishing a
  draft left its prior approval status in place instead of clearing it
  (#950), discarding a draft didn't clear its submission/approval status
  (#960), restoring an earlier version let the replacement inherit a stale
  approval (#966), and the legacy raw-XML and designer-canvas editors could
  write straight to the live page and skip review altogether (#959).
- Fixed the homepage's draft preview link being overridden by the
  pre-launch "setup mode" placeholder (#965), restored the Web Page Review
  widget's page and widget-library registrations after a merge had
  silently dropped them and made the review/approve step unreachable
  (#1096), and made sure content published outside the governed review
  process still gets a version-history snapshot before being overwritten
  (#967).
- Fixed WebP image uploads being rejected and WebP variant thumbnails
  failing to record dimensions (#932), replaced the third-party
  placehold.it hotlink used as the product-listing no-image fallback with a
  locally bundled placeholder (#977), and wired the previously-unused
  image-variant pipeline into page templates and rich-text content so
  images are served as appropriately sized, lazy-loaded srcset variants
  instead of always the full-resolution original (#986).
- Fixed robots.txt error responses being cached for 24 hours so a
  temporary failure no longer masked a working response for a full day
  (#937), restored Article/Author JSON-LD structured data that had
  silently disappeared from blog posts in an earlier merge, and fixed the
  SEO Sitemap status banner and default robots.txt so they stop
  advertising a sitemap that isn't actually being served (#1078).
- Fixed a malformed XML comment that silently broke startup parsing of the
  REST services configuration and took every /api endpoint offline with no
  error identifying the cause (#939), fixed REST endpoints returning HTTP
  500 instead of JSON whenever a response included a timestamp field
  (#941), and fixed the REST API request filter to reject non-GET/HEAD
  requests lacking a valid Bearer token instead of silently treating them
  as an unauthenticated guest (#984). Also fixed the Apps admin page
  silently failing to delete any App that had ever authenticated a
  request, closed a mass-assignment gap in the App form, added an audit
  trail for App changes, and split REST API rate limiting into its own
  bucket separate from web login/form throttling (#1076).
- Fixed the site favicon and several other logo/icon references (touch
  icon, header/footer logos, chat avatar) 404ing on installs without an
  uploaded custom asset, by falling back to a bundled default until a
  custom one is uploaded (#945, #949).
- Added an aria-label with the platform name to footer social media icon
  links so screen readers no longer announce an unlabeled icon-only link
  (#952), and corrected the ARIA role Foundation's menu JavaScript assigns
  to nested dropdown/drilldown submenus, clearing a critical accessibility
  violation on every Foundation dropdown menu site-wide (#955).
- Fixed system/site/theme/social property maps not being published to the
  request before widgets render, so a widget's JSP can now read values
  like the site's asset-path prefix correctly (#954); fixed saving a web
  page recording the form's modifiedBy value instead of overwriting it
  with the page's createdBy value (#962); fixed a site-wide jQuery console
  error on bare href="#" admin action icons (#990); fixed a crash on the
  login, registration, and forgot-password pages when a site hadn't yet
  been switched online (#1034); and corrected a repeated letter-ordering
  typo (uvwyxz instead of uvwxyz) in 23 character-allowlist constants
  (#1059).
- Fixed a bug where loading and saving an item — including archiving one
  from the admin page — silently stripped all of its tags, because the tag
  list was never populated when read from the database (#964).
- Pinned the trufflehog and attest-build-provenance GitHub Actions to
  specific commit SHAs instead of floating references, closing
  supply-chain risk in jobs that hold package-publish and signing
  permissions (#971, #972); fixed the failing publish-images.yml Trivy
  gate by adding a missing OpenVEX statement for CVE-2026-8458, unblocking
  :latest image publishing (#1067); and fixed the TruffleHog secret scan
  to check out full git history instead of a shallow clone so it can
  actually detect secrets that were committed and later removed (#1101).
- Fixed the public add-an-item form so its Browse Images and Upload Image
  File buttons are hidden for users who lack the required permissions
  (#980); fixed the orphaned/used image-usage scan to also check wiki page
  bodies, so wiki-referenced images no longer show as falsely orphaned
  (#1054); and closed a Media Library access-control gap where a user
  could register a media asset pointing at an arbitrary file path and read
  it back, by restricting uploads to the reserved media-library prefix and
  rejecting path traversal (#1094).
- Fixed calendar event JSON feeds and LocalDateCommand to use the site's
  configured timezone instead of the server's default, so events near
  local midnight no longer show on the wrong day (#982, #985); fixed the
  editorial calendar's keyboard-navigable date grid so clicking a day cell
  actually moves keyboard focus to it (#997); fixed the Editorial Calendar
  page mislabeling a page or post still awaiting review as "Scheduled,"
  dropping multi-day events that started before the visible range, and
  linking community-managers to pages they can't edit (#1063); fixed
  offline calendars whose events still appeared in the calendar grid,
  search results, and upcoming-events widget even though only the event's
  own details page respected the calendar's Online setting (#1060); and
  fixed a calendar-event data-loss bug where editing an event through the
  single-event form silently blanked its location, links, tags, and
  published status, plus two timezone bugs, an N+1 query, and missing
  permission checks (#1062).
- Fixed checkbox and checkbox-group fields in the public form widget,
  which had rendered as plain text inputs and kept only one selected value
  when several boxes were checked (#983); fixed the form builder's
  client-side validation for required dropdown and checkbox-group fields
  (#1000) and its "date" field type, which had silently fallen back to a
  plain text input (#1001); fixed the "Rejected Submissions by Reason"
  tile undercounting rejections by capturing three previously-silent
  early-return cases and database save failures (#1020); fixed the Form
  Data admin page's GeoIP Location column echoing the raw IP instead of
  the standard "--" placeholder on lookup failure (#1022); fixed CSV
  downloads from the Form Data admin page always exporting the whole table
  instead of respecting the active filters (#1023); fixed the Enabled and
  Check for Spam checkboxes on a form's settings always saving as on
  regardless of what was checked (#1044); and fixed two fields on the same
  form silently colliding on the same internal name, which discarded one
  field's submitted answers (#1046).
- Fixed editing an existing calendar event, web page, or blog post
  overwriting the original author's createdBy value with the editing
  user's id in the in-memory save result (the underlying database column
  was never actually affected) (#989).
- Fixed the login, register, and forgot-password pages so they show the
  site's header branding even while the site is still offline, without
  exposing the real navigation menu or footer links to an unauthenticated
  visitor before launch (#1007).
- Fixed the background job queue to actually use shared database-backed
  storage instead of an unshared in-memory store that silently duplicated
  recurring jobs across replicas and lost job history on every restart,
  disabled the unauthenticated built-in JobRunr dashboard, and added
  in-page guidance to the admin job queue dashboard (#1009).
- Fixed six admin/content caches that had no time-based expiry, which let
  a stale value persist indefinitely on a non-writing instance in
  multi-instance (Azure) deployments; they now expire within roughly one
  to five minutes, matching the existing redirect-cache pattern (#1011).
- Fixed the Community Analytics page crashing to a blank response whenever
  a report's value was pre-formatted text instead of a raw number (#1012);
  fixed the "Expiring Soon" dashboard tile counting any future expiration
  date instead of only the next 30 days (#1013); fixed DAU/MAU counts
  undercounting returning users by recording a login only once per session
  instead of once per calendar day, across the password, remember-me, and
  OAuth sign-in paths (#1017); fixed the Web Vitals summary showing up to
  six days of stale data as current and added a sample-count display
  (#1019); fixed the INP Core Web Vital never recording a value because
  the collector read a browser property that doesn't exist, and
  reimplemented it against interaction events (#1021); fixed a CSV
  bulk-import bug in the Bot User Agent list where whitespace in quoted
  cells could silently fail to match a record, most seriously causing
  removal rows to no-op, and fixed a misleading import summary (#1071);
  and fixed video embeds being permanently hidden behind a consent cookie
  that could never be set on a default install, aligned client-side Do Not
  Track/GPC handling with the server-side setting, and fixed the Social
  Media Settings page to reject duplicate platforms, support editing
  entries, and expose the link-ordering field (#1081).
- Fixed a quarantined email address (spamtrap, invalid, or abuse) being
  silently reinstated as active the moment it resubscribed through any
  signup, checkout, or CSV-import path; reactivation now requires
  deliberate admin review, recorded as an audit event (#1018).
- Fixed the CSV user-import summary silently counting rows as successful
  even when the database save failed, and added a matching audit failure
  record (#1029); fixed users created through CSV import not receiving the
  invite/welcome email that manually-added users already got (#1030);
  reduced the admin users list from one database round trip per user to
  two batched queries, fixing a performance bottleneck that scaled with
  page size (#1031); and fixed editing a user's email to one already in
  use returning a generic system error instead of a clear duplicate-email
  message (#1040).
- Fixed the Home navigation tab's delete protection, which had been dead
  code that couldn't actually stop a direct request from deleting the Home
  tab (#1049), and fixed the Navigation Menu editors attempting a failing,
  error-logging database update on save for every tab whose name/icon
  fields aren't rendered on the page (#1050).
- Fixed inefficient N+1 and O(posts×blogs) lookups on the Blogs and Blog
  Posts admin list pages, added pagination to the Blogs admin list, and
  added in-page guidance on how Blog categories and their two-step setup
  work (#1057).
- Fixed the Content admin page's shared/template detection incorrectly
  flagging single-page fragments as site-wide, a delete icon shown to a
  role that can't access the page, and a missing duplicate-unique-ID check
  (#1061).
- Fixed multiple Files & Folders admin bugs, including failed uploads
  reported as successful, file expiration dates that didn't actually block
  access, delete-permission gaps on several paths, and a non-functional
  bulk-delete button (#1066).
- Fixed a wiki-rename bug that silently orphaned an entire wiki's public
  pages, a New Page title-collision bug that could overwrite an existing
  page, and a search-results widget ignoring its empty-state setting, and
  added per-page delete (#1068).
- Fixed the BI Settings "Enable bi?" label incorrectly implying a global
  toggle when it only controls Superset, and corrected a stale comment
  claiming the site-property cache never expires (#1082); fixed several
  Map Settings inconsistencies including a page-title mismatch, a URL
  field's capitalization, a misspelled class name, and leftover dead
  Google Maps scaffolding (#1083); fixed a page-title/widget-title
  mismatch on the Email Settings page (#1085); and fixed the "Enable
  e-learning?" master switch having no actual effect on the
  Moodle/LRS/PERLS integrations, and removed a dead LRS auth-header
  property that was never read anywhere (#1086).
- Fixed several gaps left by the Black Pearl admin redesign so a fresh
  install actually shows the intended look: white dashboard tiles instead
  of yellow, the Inter font loading by default, a black utility bar
  instead of blue, and dark anthracite buttons instead of old Foundation
  blue (#1088).
- Restored three aria-describedby links on security settings in the site
  properties editor that were silently dropped when a prior merge
  collided on a long single-line JSP condition, leaving the related help
  text no longer associated with its input for screen readers (#1089).
- Fixed the Capability Grants link on the User Details page being visible
  to users not authorized to open it (#1028); fixed edit-user role
  checkboxes and the bulk role-assignment dropdown not matching the
  server's actual role-level enforcement (#1032); and fixed the admin
  users list, editorial-calendar author dropdown, and user autocomplete
  needlessly decrypting each user's stored MFA secret just to build a row
  that never displays it (#1038).
- Fixed bot/crawler detection never actually working in any Docker or
  Azure deployment because its CSV data file was never included in the
  container image; detection now reads from a database-backed table with
  an admin management page, seeded with 27 real crawler signatures
  (#1016).

### Security
- Fixed the Content-Security-Policy `script-src` restriction being
  silently overwritten and its script nonces never reaching the page,
  meaning the policy had provided no real protection since it was
  introduced (#946).
- Fixed the reserved-path denylist used when saving redirects so case
  variants of protected paths (like `/ADMIN` or `/Login`) are correctly
  rejected instead of slipping through a lowercase-only comparison (#998),
  and fixed a critical IP-block bypass where a blocked visitor could still
  load full page content whose URL slug merely started with a
  static-asset prefix (#1074).
- Closed a gap where the edit-user form, CSV user-import, and OAuth
  group-claim mapping could each grant a real, logged-in user membership
  in the "All Guests" group — an exclusion the New User form already
  enforced — while preserving any such membership a user already held
  (#1043, #1047).
- Fixed a stored XSS vulnerability in the table-of-contents link renderer
  shared by Useful Links and Sticky Page Buttons (#1069), and closed a
  CSS-injection hole in the Collection and Category theme editors' color
  fields (#1070).
- Fixed the admin:manage self-lockout guard, which had counted roles
  rather than actual enabled/validated users holding the capability and
  never checked direct-grant revocations, so a zero-member role or a lone
  direct grant could lock out every admin (#1072).
- Made the site-offline setting actually redirect visitors away from every
  non-home page instead of only swapping the homepage's content, and made
  the login-disabled setting actually block the login form server-side
  instead of only hiding the nav link to it (#1079).
- Fixed `/sitemap.xml` publicly listing privacy-restricted collection
  items and role/group-restricted web pages that an anonymous visitor
  could never actually view, and fixed archived web pages continuing to
  be served through the REST API and listed in `llms.txt` even though the
  live site already blocks access to them once archived (#1080, #1099).
- Fixed an IDOR vulnerability where a user could submit another item's or
  file's hidden-field ID during a form save and have the update applied to
  that record instead, letting them hijack a collection item or file they
  had no permission on (#1093).
- Restored the admin-only role restriction on the `/admin/apps` and
  `/admin/app` pages after a later merge had silently reverted it back to
  also allowing the data-manager role, closing a privilege gap on pages
  that expose OAuth2 client credentials (#1095).
- Stopped DEBUG-level logging from writing full OAuth access tokens and
  API keys embedded in request URLs (including Moodle's `wstoken` and
  other query-string credentials) into application logs (#1097).
- Added missing internal authorization checks to the mailing list member
  removal action and the item member add form, which previously relied
  only on the surrounding page/widget configuration and could be invoked
  directly by any logged-in user (#1098).
- Fixed the release-triggered container-image secret scan silently falling
  back to an unbounded full-history scan instead of an incremental one
  (the pinned TruffleHog action has no event-detection branch for
  `release`, only for push/workflow_dispatch/schedule/pull_request), and
  excluded two confirmed false-positive matches it surfaced -- a checksum
  manifest entry and a pytest function name neither of which is a real
  credential (#1106, #1107). A follow-up fix corrected the previous-tag
  lookup glob so it also matches same-day decimal-increment release tags
  like `v20260807.10001`, which had been falling through and re-triggering
  the same unbounded-scan fallback (#1109). This is a same-day
  decimal-increment release (10002) solely to get a clean image publish
  through the fully-fixed workflow; no application code changed from
  20260807.10000.

## [20260719.10000] - 2026-07-20

First tagged release since `v20240106.10000` (2024-01-06): a broad security,
authentication, privacy, and platform-modernization uplift (76 merged pull
requests).

### Added
- Multi-factor authentication (TOTP): self-service enrollment, enforced login,
  recovery codes, and brute-force rate limiting (#89–#94, #101, #111, #112).
- Opt-in cookieless analytics — a daily rotating salted visitor hash with no
  persistent identifier (#116).
- Privacy-by-default analytics controls: opt-in IP-address anonymization
  (IPv4 /24, IPv6 /48), Do-Not-Track and Global Privacy Control honoring, and a
  configurable data-retention window (#135, #136, #137).
- On-site search-terms reporting in the analytics dashboard, with the searcher's
  IP anonymized at capture (#138).
- Self-hosted map-tile server option with a secured OpenStreetMap fallback, for
  air-gapped / in-boundary deployments (#118).
- Signed CycloneDX SBOM published with each release, generated from the built
  WAR so it describes exactly what ships (#85, #123).
- SimIS-owned container images published from CI (#88).
- CI safeguards: JaCoCo code-coverage reporting published as a build artifact, a
  coverage gate that fails the build if a hardened security class loses its unit
  tests, and a standalone JSP-precompile syntax gate (#141, #147, #148, #150).
- Governance docs: `SECURITY.md` (#78), `CONTRIBUTING.md` (#108), Code of
  Conduct (#99).

### Changed
- Runtime baseline moved to Java 21 (#87, #106) and PostgreSQL 17 (#103).
- Passwords are hashed with Argon2id; legacy Argon2i hashes still verify and are
  transparently re-hashed to Argon2id on the next successful login (#117, #145).
- Mermaid upgraded 10.6.1 → 10.9.6 (and wiki mermaid fences now render) (#119).
- Deprecated `URL(String)` usages modernized to `URI.create().toURL()` (#122).
- CodeQL scanning now excludes vendored third-party JavaScript to focus on
  first-party code (#139).
- Build hygiene: line-number debug info enabled for better stack traces and
  line-level coverage, and deprecated commons-io and Jackson APIs modernized
  (#142, #143, #146).
- Least-privilege `GITHUB_TOKEN` and serialized image publishing in CI (#95, #105).

### Removed
- Unused declared dependencies removed: `resilience4j-bulkhead` and
  `archunit-junit5` (#140).

### Fixed
- Content deletion now removes the content instead of silently reporting success
  without deleting (#152).

### Security
- Encryption at rest (AES-256-GCM, `CMS_SECRET_KEY`) for MFA/TOTP seeds (#114)
  and stored integration/payment secrets (#131); secret site properties masked
  in the admin editor (#120); previously-stored disabled payment secrets
  re-encrypted on upgrade (#144).
- Transport & browser hardening: HSTS (#84), a Content-Security-Policy baseline
  (#86), session-id rotation on login, and SameSite=Lax cookies (#113).
- Cross-site-scripting remediation across the JSP surface — reflected, stored,
  and attribute-context vectors — plus DOM-based, admin-input, widget,
  activity-message, remote-content, and site-copyright fixes
  (#98, #121, #124–#130, #151, #153, #154, #155).
- Injection & traversal: SQL-injection fix in the product SKU filter (#77),
  upload paths resolved within the file-server root (#96, #102), parameterized
  geo-search (#97), SSL redirect no longer trusts the client Host header (#83).
- Dependency CVEs cleared: vendored jars — thymeleaf, postgresql, jackson,
  commons (#115); unused Pushy/netty stack removed (#104); frontend npm
  vulnerabilities (#73). Embedded Mapbox token removed from source (#82, #91).

### Upgrade notes
- Drop-in WAR replacement; database migrations run automatically on startup.
  Take a database backup first.
- Java 21 and PostgreSQL 17 are the supported baseline.
- Set `CMS_SECRET_KEY` (a base64 256-bit key) to enable encryption at rest for
  MFA seeds and stored integration/payment secrets; if unset, those are stored
  as plaintext (backward compatible). Keep a secure backup of the key. See
  `docs/installation.md`.
- Analytics privacy controls (IP anonymization, DNT/GPC honoring, retention
  window) are opt-in site settings; existing installs keep prior behavior until
  enabled.

## [20240106.10000] - 2024-01-06
Earlier releases predate this changelog; see the GitHub releases page for history.

[20260804.10000]: https://github.com/SimisRnD/simis-cms/releases/tag/v20260804.10000
[20260719.10000]: https://github.com/SimisRnD/simis-cms/releases/tag/v20260719.10000
[20240106.10000]: https://github.com/SimisRnD/simis-cms/releases/tag/v20240106.10000
