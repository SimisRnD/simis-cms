/**
 * Web Vitals Collector — Real User Measurement (RUM) for Core Web Vitals
 *
 * Collects Core Web Vitals (LCP, CLS, INP, FCP, TTFB) from real visitor sessions
 * and reports them to /rum/vitals for performance monitoring.
 *
 * Features:
 * - Consent-aware: respects analytics.consentRequired setting
 * - Lightweight: no third-party network calls after bundle
 * - Non-blocking: reports are sent asynchronously
 * - Batching: multiple metrics sent in single request
 * - One report per page view, sent when the visitor leaves the page, so it carries what the
 *   whole visit measured (an interaction cannot have happened yet when the page first goes idle)
 *
 * Usage: Include this script in the page footer after <body> content
 */

(function() {
  'use strict';

  /**
   * Initialize web vitals collection
   */
  function initWebVitals() {
    // Check if collection is enabled and consent is given
    if (!shouldCollectMetrics()) {
      return;
    }

    // Collect metrics when available
    collectMetrics();
  }

  /**
   * Determine if we should collect metrics based on consent and settings
   */
  function shouldCollectMetrics() {
    // Check for opt-out flag (e.g., if user disabled analytics)
    if (typeof window.disableAnalytics !== 'undefined' && window.disableAnalytics) {
      return false;
    }

    // Check the site's real consent cookie (set by the banner in main.jsp):
    // analytics-consent=accepted|declined
    var consentCookie = getCookie('analytics-consent');
    if (consentCookie === 'declined') {
      return false;
    }

    // If no consent cookie but consent is not explicitly required, collect
    // (consent banner handles the requirement; this script is also only ever
    // loaded server-side when the same consent condition already passed)
    return true;
  }

  /**
   * Get a cookie value by name
   */
  function getCookie(name) {
    var value = '; ' + document.cookie;
    var parts = value.split('; ' + name + '=');
    if (parts.length === 2) {
      return parts.pop().split(';').shift();
    }
    return null;
  }

  // Google Core Web Vitals thresholds, mirroring WebVitalsWidget.java so
  // ingestion-time ratings agree with the admin dashboard's own classification.
  var THRESHOLDS = {
    LCP: { good: 2500, needsWork: 4000 },
    CLS: { good: 0.1, needsWork: 0.25 },
    INP: { good: 200, needsWork: 500 },
    FCP: { good: 1800, needsWork: 3000 },
    TTFB: { good: 600, needsWork: 1800 }
  };

  function rate(metricType, value) {
    var t = THRESHOLDS[metricType];
    if (value <= t.good) {
      return 'good';
    } else if (value <= t.needsWork) {
      return 'needs-improvement';
    }
    return 'poor';
  }

  /**
   * Tracks the worst (highest-duration) user interaction observed via "event" performance
   * entries, for INP (Interaction to Next Paint).
   *
   * "first-input" (First Input Delay) only ever fires once per page load and only measures the
   * very first interaction; INP replaced FID as a Core Web Vital in March 2024 specifically
   * because it instead measures the worst interaction latency across the page's entire
   * lifetime. A single logical interaction (e.g. a tap or keystroke) can emit more than one
   * "event" entry sharing the same interactionId, so entries are deduped down to each
   * interaction's own worst entry.duration before comparing across interactions. This mirrors
   * the core logic of Google's web-vitals.js library, simplified to a single worst value
   * (this codebase does not track a percentile across many interactions).
   */
  function createInpTracker() {
    var longestByInteractionId = {};

    return {
      // Processes one batch of PerformanceEventTiming entries (a PerformanceObserver callback
      // may fire many times over a page's life, once per batch of new entries) and returns the
      // worst interaction duration seen so far across all batches, or null if no qualifying
      // interaction has been observed yet.
      record: function(entries) {
        entries.forEach(function(entry) {
          // Entries without a positive interactionId are not real user interactions (some
          // "event" entries fire for non-interactive events) -- ignore them.
          if (!entry.interactionId) {
            return;
          }
          var existing = longestByInteractionId[entry.interactionId] || 0;
          if (entry.duration > existing) {
            longestByInteractionId[entry.interactionId] = entry.duration;
          }
        });

        var worst = null;
        for (var id in longestByInteractionId) {
          if (Object.prototype.hasOwnProperty.call(longestByInteractionId, id)) {
            var duration = longestByInteractionId[id];
            if (worst === null || duration > worst) {
              worst = duration;
            }
          }
        }
        return worst;
      }
    };
  }

  /**
   * Tracks CLS (Cumulative Layout Shift) across every batch of "layout-shift" entries the page
   * produces while it is open.
   *
   * CLS is the worst burst of shifting, not the total: shifts less than a second apart belong to
   * one burst, a burst is cut off at five seconds, and the page's score is its largest burst.
   * Adding up every shift instead would make a page score worse the longer it stayed open. A
   * shift within half a second of the visitor's own input (hadRecentInput) is expected movement
   * and does not count.
   */
  function createClsTracker() {
    var worstBurst = 0;
    var burst = 0;
    var burstStart = 0;
    var lastShift = 0;
    var inBurst = false;

    return {
      // Processes one batch of entries and returns the largest burst seen so far across all
      // batches (0 when nothing has counted yet).
      record: function(entries) {
        entries.forEach(function(entry) {
          if (entry.hadRecentInput) {
            return;
          }
          if (inBurst && entry.startTime - lastShift < 1000 && entry.startTime - burstStart < 5000) {
            burst += entry.value;
          } else {
            burst = entry.value;
            burstStart = entry.startTime;
            inBurst = true;
          }
          lastShift = entry.startTime;
          if (burst > worstBurst) {
            worstBurst = burst;
          }
        });
        return worstBurst;
      }
    };
  }

  /**
   * Collect Core Web Vitals using the standard Navigation Timing API
   * and Intersection Observer / PerformanceObserver APIs
   */
  function collectMetrics() {
    // Only metrics that actually fired are included: the backend omits
    // a metric entirely if the page was left before it finalized.
    var metrics = {};

    function setMetric(metricType, value) {
      metrics[metricType] = { value: value, rating: rate(metricType, value) };
    }

    // A page opened in a background tab is not painted until someone looks at it, so its paint
    // times would measure how long the tab waited rather than how fast the page was.
    var openedInBackground = document.visibilityState === 'hidden';

    // Every observer started below, so each can hand over what it still holds and be stopped
    // when the report is sent
    var observers = [];
    function observe(entryType, callback, observeOptions) {
      var observer = captureMetric(entryType, callback, observeOptions);
      if (observer) {
        observers.push(observer);
      }
    }

    // Use PerformanceObserver to capture metrics as they fire
    if ('PerformanceObserver' in window) {
      // Capture LCP (Largest Contentful Paint). The browser revises it as larger content
      // appears, so the last entry before the visitor leaves is the one that counts.
      if (!openedInBackground) {
        observe('largest-contentful-paint', function(entries) {
          var lastEntry = entries[entries.length - 1];
          setMetric('LCP', Math.round(lastEntry.renderTime || lastEntry.loadTime));
        });
      }

      // Capture Layout Shift (CLS)
      var clsTracker = createClsTracker();
      observe('layout-shift', function(entries) {
        setMetric('CLS', clsTracker.record(entries));
      });

      // Capture INP (Interaction to Next Paint): the worst interaction latency observed so
      // far. durationThreshold keeps sub-40ms entries (the vast majority, and not
      // user-perceptible) out of the observer callback entirely, matching the default the
      // web-vitals.js library itself uses.
      var inpTracker = createInpTracker();
      observe('event', function(entries) {
        var worst = inpTracker.record(entries);
        if (worst !== null) {
          setMetric('INP', Math.round(worst));
        }
      }, { durationThreshold: 40 });

      // Capture FCP (First Contentful Paint)
      if (!openedInBackground) {
        observe('paint', function(entries) {
          entries.forEach(function(entry) {
            if (entry.name === 'first-contentful-paint') {
              setMetric('FCP', Math.round(entry.startTime));
            }
          });
        });
      }

      // Capture TTFB (Time to First Byte)
      if (window.performance && window.performance.timing) {
        var timing = window.performance.timing;
        setMetric('TTFB', Math.round(timing.responseStart - timing.navigationStart));
      }
    }

    // Report once, when the visitor leaves the page or switches away from it. That is the last
    // moment a page can count on, and the first at which its measurements are final: the delay
    // of an interaction (INP) does not exist until the visitor has interacted, and the largest
    // paint and the layout shifts keep changing while the page is open. The server stores every
    // report it receives, so a visitor who comes back and leaves again is not reported twice.
    var reported = false;
    function reportOnce() {
      if (reported) {
        return;
      }
      reported = true;
      observers.forEach(function(observer) {
        observer.finish();
      });
      reportMetrics(metrics);
    }

    document.addEventListener('visibilitychange', function() {
      if (document.visibilityState === 'hidden') {
        reportOnce();
      }
    });
    // Not every browser announces a page that is closing with visibilitychange
    window.addEventListener('pagehide', reportOnce);
  }

  /**
   * Capture a specific metric using PerformanceObserver.
   *
   * @param {string} entryType   the PerformanceObserver entry type to observe
   * @param {function} callback  invoked with each batch of new entries
   * @param {Object} [observeOptions]  optional extra observe() options, e.g. durationThreshold
   *   (used for "event" entries, per the Event Timing API)
   * @returns {Object|null}  an object whose finish() ends the observation, or null when nothing
   *   is being observed
   */
  function captureMetric(entryType, callback, observeOptions) {
    // Ask only for what this browser offers. Asked for an entry type it does not have, a browser
    // writes a warning to the console of the visitor's page. One too old to list what it offers
    // is also too old for the observe() form used below, so it is not asked for anything.
    var offered = PerformanceObserver.supportedEntryTypes;
    if (!offered || offered.indexOf(entryType) === -1) {
      return null;
    }

    try {
      var observer = new PerformanceObserver(function(list) {
        callback(list.getEntries());
      });

      // Capture entries that have already fired and those that fire in the future. This script
      // loads at the end of the page, so the first paint can be among the ones that already
      // fired. "buffered" is what delivers those, and it is honored only by the single-type form
      // ("type"). Given "entryTypes" instead, the browser ignores the flag and warns in the
      // console on every call.
      var observeInit = { type: entryType, buffered: true };
      if (observeOptions && typeof observeOptions.durationThreshold === 'number') {
        observeInit.durationThreshold = observeOptions.durationThreshold;
      }
      observer.observe(observeInit);

      return {
        // The browser hands entries over a little after they happen. takeRecords() collects the
        // ones still waiting, so a visitor who clicks and leaves at once does not lose that click.
        finish: function() {
          try {
            var waiting = observer.takeRecords();
            if (waiting && waiting.length > 0) {
              callback(waiting);
            }
            observer.disconnect();
          } catch (e) {
            // Nothing more to collect
          }
        }
      };
    } catch (e) {
      console.warn('Failed to capture metric: ' + entryType, e);
      return null;
    }
  }

  /**
   * Report collected metrics to the backend
   */
  function reportMetrics(metrics) {
    // Skip if metrics collection is disabled
    if (!shouldCollectMetrics()) {
      return;
    }

    // Only report if at least one metric actually finalized
    if (!metrics || Object.keys(metrics).length === 0) {
      return;
    }

    var payload = {
      // The path only. The query string can hold a search term, an email address or a
      // one-time token, and none of that belongs in a performance measurement. The server
      // drops it too (WebVitalsApiController.storedPath), so this is not the only guard.
      url: window.location.pathname,
      metrics: metrics,
      viewportWidth: window.innerWidth || null,
      // navigator.connection is Chromium-only; absent elsewhere
      connectionType: (navigator.connection && navigator.connection.effectiveType) || null
    };

    try {
      var body = JSON.stringify(payload);
      // Use sendBeacon if available for reliable delivery, even if page unloads.
      // Note: sendBeacon cannot carry custom headers, so context (viewport/connection)
      // travels in the JSON body instead, for both delivery paths below.
      if (navigator.sendBeacon) {
        navigator.sendBeacon('/rum/vitals', body);
      } else {
        // Fallback to fetch
        fetch('/rum/vitals', {
          method: 'POST',
          headers: {
            'Content-Type': 'application/json'
          },
          body: body,
          keepalive: true  // Keep connection alive even if page unloads
        }).catch(function(error) {
          console.warn('Failed to report web vitals', error);
        });
      }
    } catch (e) {
      console.warn('Error reporting metrics', e);
    }
  }

  // Initialize when page is interactive
  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', initWebVitals);
  } else {
    initWebVitals();
  }
})();
