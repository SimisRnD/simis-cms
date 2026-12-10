---
id: core-web-vitals
title: Core Web Vitals
# prettier-ignore
description: How SimIS CMS measures page speed from real visits, where to see the results, and what is stored.
---

SimIS CMS measures how quickly pages load and respond for real visitors, and shows the results in the admin console. The measurements are taken in the visitor's browser and stored in the site's own database. Nothing is sent to a third party.

## What is measured

| Metric | What it measures | Good | Needs improvement | Poor |
| --- | --- | --- | --- | --- |
| **LCP**, Largest Contentful Paint | Time until the largest element on the page is drawn | Up to 2.5 s | Up to 4 s | Over 4 s |
| **CLS**, Cumulative Layout Shift | How much the layout moves unexpectedly while the page is open | Up to 0.1 | Up to 0.25 | Over 0.25 |
| **INP**, Interaction to Next Paint | Delay between a click or key press and the page responding | Up to 200 ms | Up to 500 ms | Over 500 ms |
| **FCP**, First Contentful Paint | Time until the first content appears | Up to 1.8 s | Up to 3 s | Over 3 s |
| **TTFB**, Time to First Byte | Time until the server starts to answer | Up to 600 ms | Up to 1.8 s | Over 1.8 s |

## How it works

1. Public pages load a small script, `web-vitals-collector.js`. It uses the browser's `PerformanceObserver` API and has no external dependencies.
2. When the visitor leaves the page, or switches to another tab or app, the script posts what it measured to `/rum/vitals`. It does this once for each page view, and uses `navigator.sendBeacon()`, so the request survives the page closing.
3. The server stores one row per metric in the `web_vitals` table.
4. A nightly job works out the 50th, 75th and 95th percentile for each page and metric and stores them in `web_vitals_aggregates`.
5. The dashboard reads those nightly results.

## What a report covers

A report holds what was measured from the moment the page opened until the visitor left it:

- **LCP** is the last largest paint the browser recorded. The browser revises it as larger content appears.
- **CLS** is the worst burst of layout shifts during the visit, not the total. Shifts less than a second apart count as one burst, and a burst is cut off at five seconds. A shift that follows the visitor's own click or key press is not counted.
- **INP** is the slowest click, tap or key press of the visit. A visit with no interaction reports no INP.
- A page opened in a background tab reports no LCP or FCP. A browser does not draw a page nobody is looking at, so those times would measure how long the tab waited.

## Where to see the results

Open **Admin**, then **Web Vitals** (`/admin/web-vitals`). The page shows:

- **A summary of the last 7 days** for each page, at the 75th percentile, sorted with the slowest LCP first and colored by the ratings above.
- **A trend chart** for one page and one metric over 7, 30 or 90 days.

The dashboard reads the nightly results, so a new site shows nothing until the first night has passed.

## When measurements are collected

The script is only included in a page when all of these are true:

- The page is not part of the admin console.
- The analytics setting **Honor Do-Not-Track / Global Privacy Control?** is off, or the visitor's browser sends neither signal.
- The analytics setting **Require visitor consent before loading analytics?** is off, or the visitor has accepted analytics in the consent banner.

The script checks the consent cookie again in the browser, and sends nothing if the visitor has declined. The server applies the same conditions to every measurement it receives, so a visitor's choice holds even if a page with the script reaches them.

## What is stored

Each measurement stores:

- the page's path. The query string is never stored, and an account setup or password-reset link is stored as `/validate-account`, without its token.
- the metric, its value and its rating
- the visitor's session ID, when there is one
- the web page it matches, when the address matches one
- a SHA-256 hash of the browser's User-Agent header; the header itself is not stored
- the width of the browser window
- the connection type, on browsers that report one

No IP address, account or location is stored with a measurement.

## Limits on what is accepted

`/rum/vitals` is anonymous, because every public page posts to it, so it checks each post before storing anything:

| Check | What happens otherwise |
| --- | --- |
| At most 120 posts per 10 minutes from one address | `429`, nothing stored |
| A body of at most 4 KB | `413`, nothing stored |
| Not sent by another site's page | `403`, nothing stored |
| A JSON object with a path on this site and a set of metrics | `400`, nothing stored |
| Each value is one a browser could report | That metric is skipped; the rest of the post is stored |
| A rating, window width or connection type a browser reports | That field is left empty |

If the site runs behind a reverse proxy, set `CMS_TRUSTED_PROXIES` (see [Production Installation](installation.md)). Without it every visitor appears to come from the proxy's address and shares one allowance, so most measurements are turned away.

## Retention

| Data | Kept for | Removed by |
| --- | --- | --- |
| Individual measurements (`web_vitals`) | 30 days | A daily cleanup job at 04:05, server time |
| Nightly percentiles (`web_vitals_aggregates`) | 1 year | The same job |

The nightly percentiles are calculated at 23:00, server time.

## Troubleshooting

### Nothing shows on the dashboard

1. **Wait a night.** The dashboard reads results the nightly job produces.
2. **Check the script loads.** View the source of a public page while signed out and look for `web-vitals-collector.js`. If it is missing, one of the conditions under "When measurements are collected" is not met for you. Your own browser may be sending Do Not Track.
3. **Check the request.** The report is sent when you leave the page. In the browser's developer tools, on the Network tab, turn on **Preserve log** and filter for `/rum/vitals`, then switch to another tab or follow a link. A working request answers `204`. A `429` means the address has used its allowance; see "Limits on what is accepted".
4. **Check the table.** `SELECT COUNT(*) FROM web_vitals WHERE created_at > NOW() - INTERVAL '1 hour';`

### Every page is rated poor

That usually reflects a real slowdown, not a measurement problem. Start with TTFB: if the server is slow to answer, every other metric suffers. Then look at caching and at large images near the top of the page.

## For developers

| Part | Where |
| --- | --- |
| Browser script | `src/main/webapp/javascript/web-vitals-collector.js` |
| Endpoint | `WebVitalsApiController`, mapped to `/rum/vitals` |
| Storage | `WebVitalsCollector` |
| Nightly percentiles | `WebVitalsAggregationJob` |
| Cleanup | `WebVitalsCleanupJob` |
| Dashboard | `WebVitalsWidget`, registered as `webVitals` in `widget-library.xml` |

The endpoint sits outside `/api/` on purpose. Everything under `/api/` requires the API to be enabled and an API key, and neither makes sense for a request every public page sends anonymously.
