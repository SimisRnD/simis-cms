-- Core Web Vitals measurements were stored under the page's whole address: path, query string and
-- fragment. A query string can hold what a visitor searched for, an email address, or a one-time
-- token (mailing-list confirm and unsubscribe links, page preview links), and the address is kept
-- for a year in the daily aggregates and listed on /admin/web-vitals. The endpoint now stores the
-- path alone (WebVitalsApiController.storedPath). This brings the rows already stored into line.
--
-- An account setup or password-reset link carries its token in the path itself
-- (/validate-account/<token>), so those rows are filed under the route.
--
-- Data only: nothing here changes the schema, so the install scripts need no matching change.

-- Measurements (kept 30 days): keep the row, trim the address.
UPDATE web_vitals SET url = '/validate-account' WHERE url LIKE '/validate-account/%';

UPDATE web_vitals SET url = split_part(split_part(url, '?', 1), '#', 1)
 WHERE url LIKE '%?%' OR url LIKE '%#%';

-- What is left without a leading slash was never a page on this site.
DELETE FROM web_vitals WHERE url NOT LIKE '/%';

-- Daily aggregates (kept 1 year): a percentile cannot be merged into another row's percentile, so
-- an aggregate filed under an address that is going away is removed, not rewritten. The aggregate
-- for the bare path on the same day, where there is one, stays as it was calculated.
DELETE FROM web_vitals_aggregates
 WHERE url LIKE '%?%'
    OR url LIKE '%#%'
    OR url LIKE '/validate-account/%'
    OR url NOT LIKE '/%';
