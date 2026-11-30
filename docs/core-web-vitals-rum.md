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
| **CLS**, Cumulative Layout Shift | How much the layout moves while the page loads | Up to 0.1 | Up to 0.25 | Over 0.25 |
| **INP**, Interaction to Next Paint | Delay between a click or key press and the page responding | Up to 200 ms | Up to 500 ms | Over 500 ms |
| **FCP**, First Contentful Paint | Time until the first content appears | Up to 1.8 s | Up to 3 s | Over 3 s |
| **TTFB**, Time to First Byte | Time until the server starts to answer | Up to 600 ms | Up to 1.8 s | Over 1.8 s |

## How it works

1. Public pages load a small script, `web-vitals-collector.js`. It uses the browser's `PerformanceObserver` API and has no external dependencies.
2. Once the page has loaded and the browser is idle, the script posts the metrics that have settled to `/rum/vitals`. It uses `navigator.sendBeacon()`, so the request survives the visitor leaving the page.
3. The server stores one row per metric in the `web_vitals` table.
4. A nightly job works out the 50th, 75th and 95th percentile for each page and metric and stores them in `web_vitals_aggregates`.
5. The dashboard reads those nightly results.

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

The script checks the consent cookie again in the browser, and sends nothing if the visitor has declined.

## What is stored

Each measurement stores:

- the page's address as the browser reports it, including any query string
- the metric, its value and its rating
- the visitor's session ID, when there is one
- the web page it matches, when the address matches one
- a SHA-256 hash of the browser's User-Agent header; the header itself is not stored
- the width of the browser window
- the connection type, on browsers that report one

No IP address, account or location is stored with a measurement.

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
3. **Check the request.** In the browser's developer tools, on the Network tab, filter for `/rum/vitals`. A working request answers `204`.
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
