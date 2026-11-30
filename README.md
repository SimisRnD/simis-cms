<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="src/main/webapp/images/logo-white-color.png">
    <img alt="SimIS CMS" src="src/main/webapp/images/logo-header.png" width="360">
  </picture>
</p>

<p align="center">
  <strong>An all-in-one, security-first content platform: pages, commerce, data and analytics in one Java application that you host yourself.</strong>
</p>

<p align="center">
  <a href="https://github.com/SimisRnD/simis-cms/actions/workflows/ant.yml"><img alt="Java CI" src="https://github.com/SimisRnD/simis-cms/actions/workflows/ant.yml/badge.svg"></a>
  <a href="https://github.com/SimisRnD/simis-cms/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/SimisRnD/simis-cms?display_name=tag&label=release"></a>
  <a href="LICENSE.txt"><img alt="License: Apache-2.0" src="https://img.shields.io/github/license/SimisRnD/simis-cms"></a>
  <img alt="Java 21" src="https://img.shields.io/badge/Java-21-orange">
</p>

<p align="center">
  <img alt="A website home page built with SimIS CMS, and the built-in Analytics page showing daily sessions and bot traffic" src="docs/assets/simis-cms-platform.png" width="820">
</p>

---

SimIS CMS is an open-source content management system and web portal, written in Java. SimIS Inc. builds it and runs it in production: it is the platform behind [simisinc.com](https://www.simisinc.com). It is a complete product that you download, deploy and own, not a starter kit.

Pages, blogs, calendars, forms, datasets, e-commerce, CRM and analytics ship in one application, with security built into the core instead of added through plug-ins. Use and configure what's there, and customize what isn't.

**Get it:** [latest release](https://github.com/SimisRnD/simis-cms/releases/latest) · **What changed:** [CHANGELOG.md](CHANGELOG.md) · **Questions and ideas:** [Discussions](https://github.com/SimisRnD/simis-cms/discussions) · **Bugs and feature requests:** [Issues](https://github.com/SimisRnD/simis-cms/issues/new/choose)

## Why SimIS CMS

- **All in one.** CMS, e-commerce, CRM, datasets and analytics in a single deployable. There are no plug-ins to match, patch and audit.
- **Secure by default.** Multi-factor authentication, Argon2id password hashing, a fully enforced Content Security Policy, a built-in firewall and rate limiting. Every change is checked by static analysis, a secret scanner and an image vulnerability scan, and every release ships a signed SBOM with build-provenance attestation, so you can verify what you run.
- **Accessible.** Public and admin pages meet WCAG AA contrast in light and dark mode, with correct heading levels, named controls, and help and error text linked to their fields. Automated checks keep it that way.
- **Privacy-respecting analytics.** First-party tracking, with optional cookieless mode, IP anonymization, and honoring of Do Not Track and Global Privacy Control. No third party is required.
- **You own it.** Self-hosted, Apache-2.0 licensed and PostgreSQL-backed. Your data stays inside your boundary, which suits government, education and regulated environments.
- **Built to extend.** Micro-widgets, an expression engine, a workflow engine, feature flags and a REST API with an OpenAPI specification. Configure it online, or drop to code.

## Quick start

### Deploy a release

1. **Download** `simis-cms.war` from the [latest release](https://github.com/SimisRnD/simis-cms/releases/latest). [VERIFYING.md](VERIFYING.md) shows how to check that the file is the one this project built.
2. **Start a database.** PostgreSQL 17 with PostGIS 3. Bring your own, or build the bundled image: `docker build -f docker/db/Dockerfile .`
3. **Deploy** the file as `ROOT.war` on Apache Tomcat 11.0.x with Java 21, and set the database and first-administrator environment variables listed in the [installation guide](docs/installation.md). The application creates its schema on first start.
4. **Sign in** by adding `/login` to your site URL, then follow the Getting Started list in Admin.

To upgrade, replace the `.war` with a newer one. Database migrations run on startup. Back up the database first, and read that release's upgrade notes in the [changelog](CHANGELOG.md).

### Try it locally with Docker

This builds the application from source and starts it with its database. You need JDK 21, Apache Ant 1.10 or later, and Docker.

```sh
ant -lib lib/war package

cat > .env <<'EOF'
DB_USER=simis
DB_PASSWORD=local-only-password
DB_NAME=simis-cms
DB_SERVER_NAME=db
DB_SSL=false
CMS_ADMIN_USERNAME=admin@example.com
CMS_ADMIN_PASSWORD=Local-Only#2026
CMS_FORCE_SSL=false
CMS_NODE_TYPE=standalone
EOF

docker compose up -d --build db app
```

The site comes up at <http://localhost>. Sign in at <http://localhost/login> with the administrator account from `.env`. These values are for a local trial only.

## Requirements

| | |
| --- | --- |
| Java | OpenJDK 21 or later |
| Servlet container | Apache Tomcat 11.0.x. The application targets Jakarta Servlet 6.1 and does not start on Tomcat 9. |
| Database | PostgreSQL 17 with PostGIS 3 |
| Operating system | Tested on Linux, macOS, and Windows with WSL |

## Built for every role

SimIS CMS works from day one, and each role can get straight to work:

- An **administrator** signs in, creates the sitemap and starts adding pages, alone or with a team.
- A **designer** sets the shared look and layout that every page inherits, then improves individual pages while authors fill in the content.
- **Content authors** work with searchable text, images and video, and drop in dynamic elements: slideshows, news feeds, calendar events, blog posts and more.
- A **developer** extends the platform or builds new functionality, working online or off.

Larger teams can hand off further. Built-in Community, Data and E-commerce Manager roles limit each person's access to their part of the site.

## Features

- **Content:** sitemap and navigation menus up to three levels deep; web pages with templates, a visual page designer, SEO settings and search; a draft, review and publish workflow with version history; blogs with optional Atom feeds; calendars and an editorial calendar; wikis; folders and files; videos; site alerts; URL redirects.
- **Images:** an Image Library that stores alt text once and uses it wherever the image appears, finds duplicates, tracks where each image is used, and serves resized WebP versions.
- **Forms:** a form builder with spam and privacy options, captcha, confirmation emails and optional image upload fields; submissions are reviewed in the admin console and export to CSV.
- **Design:** design tokens, light and dark mode, a CSS editor, responsive templates, and sticky headers and buttons. See [theming](docs/theming.md).
- **Security:** multi-factor authentication (TOTP and recovery codes), Argon2id password hashing, OAuth sign-in, an enforced Content Security Policy and security headers, a firewall with blocked-IP lists, a geo filter, rate limiting, a spam filter, bot detection, captcha (Google reCAPTCHA or Cloudflare Turnstile), secrets encrypted at rest, a tamper-evident audit log, and an optional data-only database login.
- **Analytics:** first-party tracking of sessions, hits, geolocation, content, searches and referrals; optional cookieless mode, IP anonymization, and Do Not Track and GPC honoring; charts; Core Web Vitals; xAPI; pixels.
- **Data:** datasets from CSV, TSV, JSON, GeoJSON and RSS sources; collections with profiles, geolocation, categories, relationships, custom fields and search.
- **Collaboration:** user registration, validation and invitations; user groups; collection membership and permissions; chat.
- **E-commerce:** products, SKUs, categories, customers, orders, account management, shipping methods, carriers, tracking numbers, and pricing rules for constraints, discounts and promotions.
- **CRM:** forms, leads and customers, orders.
- **Email:** mailing lists and newsletters. See [mailing lists](docs/mailing-lists.md).
- **Integrations:** Google Analytics, OpenStreetMap, Square, Stripe, TaxJar, Boxzooka, Instagram, Power BI, and ClamAV for scanning uploaded files.
- **API:** a REST API, described in an [OpenAPI specification](docs/openapi.yaml).
- **Platform:** micro-widgets, a connection pool, a cache, a job scheduler, a workflow engine, an expression engine, feature flags, a health endpoint, and automatic database migrations.

## Security

- **Report a vulnerability privately.** Use a [security advisory](https://github.com/SimisRnD/simis-cms/security/advisories/new), never a public issue. [SECURITY.md](SECURITY.md) has the policy.
- **Verify what you download.** Each release attaches a signed SBOM and a build-provenance attestation for the `.war`. [VERIFYING.md](VERIFYING.md) lists the commands.
- **See how changes are checked.** The [pipeline guide](docs/pipeline.md) describes the checks every pull request passes.

## Documentation

The documentation lives in [`docs/`](docs/index.md) and is written for [MkDocs](https://www.mkdocs.org/).

| To do this | Read |
| --- | --- |
| Install, configure and upgrade | [Installation](docs/installation.md) |
| Set up a development environment | [Developer environment](docs/developer-environment.md), [Project structure](docs/project-structure.md) |
| Change the look | [Theming](docs/theming.md), [Customization](docs/customization.md) |
| Build forms and mailing lists | [Forms](docs/forms.md), [Mailing lists](docs/mailing-lists.md) |
| Sign users in with another provider | [OAuth](docs/oauth.md) |
| Call the API | [API](docs/api.md), [OpenAPI specification](docs/openapi.yaml) |
| Turn features on and off | [Feature flags](docs/feature-flags.md) |
| Block unwanted traffic | [IP blocking](docs/ip-blocking.md) |
| Understand the build and its checks | [DevSecOps pipeline](docs/pipeline.md), [Architecture decisions](docs/decisions.md) |

## Contributing

Pull requests are welcome. [CONTRIBUTING.md](CONTRIBUTING.md) explains how to build the project and what a pull request needs.

## License

Apache License 2.0. See [LICENSE.txt](LICENSE.txt). Copyright 2023–2026 SimIS Inc.

SimIS CMS is built on the work of many open-source projects. [ATTRIBUTION.md](ATTRIBUTION.md) lists them and their licenses.
