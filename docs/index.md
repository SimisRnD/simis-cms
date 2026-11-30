---
id: introduction
title: What is SimIS CMS?
# prettier-ignore
description: SimIS CMS is an open platform for building portals. Powered by a centralized content management system, SimIS CMS includes features and frameworks to get a project up and running quickly.
---

SimIS CMS comes out-of-the-box with modules, easy setup, and powerful developer features. Use and configure what's there, and customize what's not. The flexible Open Source license lets you move beyond the technology to focus on delivering a quality website. The application is an all-in-one solution with many features. It can be extended at the code and configuration level, through custom external modules, and with remote content.

## Features

- **Content**: sitemap and navigation menus up to three levels deep; web pages with templates, a visual page designer, SEO settings and search; a draft, review and publish workflow with version history; blogs with optional Atom feeds; calendars and an editorial calendar; wikis; folders and files; videos; site alerts; URL redirects
- **Images**: an Image Library that stores alt text once and uses it wherever the image appears, finds duplicates, tracks where each image is used, and serves resized WebP versions
- **Forms**: a form builder with spam and privacy options, captcha, confirmation emails and optional image upload fields; submissions are reviewed in the admin console and export to CSV
- **Design**: design tokens, light and dark mode, a CSS editor, responsive templates, sticky headers and buttons
- **Security**: multi-factor authentication (TOTP and recovery codes), Argon2id password hashing, OAuth sign-in, an enforced Content Security Policy and security headers, a firewall with blocked-IP lists, a geo filter, rate limiting, a spam filter, bot detection, captcha (Google reCAPTCHA or Cloudflare Turnstile), secrets encrypted at rest, a tamper-evident audit log, and an optional data-only database login
- **Analytics**: first-party tracking of sessions, hits, geolocation, content, searches and referrals; optional cookieless mode, IP anonymization, and Do Not Track and GPC honoring; charts; Core Web Vitals; xAPI; pixels
- **Data**: datasets from CSV, TSV, JSON, GeoJSON and RSS sources; collections with profiles, geolocation, categories, relationships, custom fields and search
- **Collaboration**: user registration, validation and invitations; user groups; collection membership and permissions; chat
- **E-commerce**: products, SKUs, categories, customers, orders, account management, shipping methods, carriers, tracking numbers, and pricing rules for constraints, discounts and promotions
- **CRM**: forms, leads and customers, orders
- **Email**: mailing lists and newsletters
- **Integrations**: Google Analytics, OpenStreetMap, Square, Stripe, TaxJar, Boxzooka, Instagram, Power BI, and ClamAV for scanning uploaded files
- **API**: a REST API, described in an OpenAPI specification
- **Platform**: micro-widgets, a connection pool, a cache, a job scheduler, a workflow engine, an expression engine, feature flags, a health endpoint, and automatic database migrations

## Where to go next

- **Install or upgrade a site:** [Production Installation](installation.md)
- **Run and configure features:** [Forms](forms.md), [Mailing Lists](mailing-lists.md), [Theming](theming.md), [Feature Flags](feature-flags.md), [IP Blocking](ip-blocking.md)
- **Connect other systems:** [OAuth](oauth.md), [API](api.md), [Power BI](powerbi-embed.md)
- **Work on the code:** [Developer's Local Environment](developer-environment.md), [Project Structure](project-structure.md), [DevSecOps Pipeline](pipeline.md)

## Release Process

In general:

1. Deploy
2. Login
3. Configure
4. Create
5. Maintain

## Creation Process

1. Once installed the portal administrator signs in and can quickly create a sitemap. Working on their own, or with others, the pages of the site are added.
2. Each web page can have shared elements and styles, as well as their own elements and styles.
3. A designer can work on the site's global style and layout, then target page-by-page improvements, while content authors fill out the web page content.
4. Content authors work with the page elements which include searchable text, images, and videos. There are many dynamic elements which can be added to a page, including slideshows, news feeds, calendar events, blog posts, and more.
5. For more complex components, a developer can work both online and off to enable the functionality or create it.
6. Turn on the website so users can access it!
