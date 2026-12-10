/*
 * Copyright 2026 SimIS Inc. (https://www.simiscms.com)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.simisinc.platform.presentation.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Request;
import com.microsoft.playwright.Route;

/**
 * Runs {@code web-vitals-collector.js} in a real browser, because both things it got wrong are
 * things only a browser does.
 *
 * <p>
 * The collector asked {@code PerformanceObserver} for entries with {@code { entryTypes: [...],
 * buffered: true }}. {@code buffered} is only honored by the single-type form ({@code type}). Given
 * the other form, Chrome ignores the flag and writes a warning to the console, once per call: three
 * warnings on every page a visitor loads. And because the flag was ignored, an entry that fired
 * before the script ran was never delivered. The script loads at the end of the page, so that can
 * be the first paint itself.
 * </p>
 *
 * <p>
 * The collector also sent its one report as soon as the browser was idle after loading. A visitor
 * has not clicked anything by then, so the delay of an interaction (INP) was measured and never
 * sent, and the largest paint and the layout shifts were sent as they stood at that moment. The
 * report now goes out once, when the visitor leaves the page or switches away from it.
 * </p>
 *
 * <p>
 * The page is served from a made-up origin by request interception, so nothing here needs a
 * running application. Leaving the page is played by changing {@code document.visibilityState}
 * and dispatching {@code visibilitychange}, which is all the collector can see of it; one test
 * leaves by really navigating away.
 * </p>
 */
class WebVitalsCollectorBrowserTest {

  private static final File COLLECTOR = new File("src/main/webapp/javascript/web-vitals-collector.js");
  private static final String PAGE_URL = "https://web-vitals.test/a-page";
  private static final String COLLECTOR_PATH = "/javascript/web-vitals-collector.js";
  private static final String REPORT_PATH = "/rum/vitals";
  private static final String SETTLED_PATH = "/settled";
  private static final String ANOTHER_PAGE_URL = "https://web-vitals.test/another-page";
  private static final double REPORT_TIMEOUT_MS = 5000;
  private static final String COLLECTOR_TAG = "<script src=\"" + COLLECTOR_PATH + "\"></script>";

  /**
   * Records what the collector asks PerformanceObserver for, then lets the real call through. The
   * list is what the tests about older browsers read: in this browser every entry type exists, so
   * its console cannot show whether a type was asked for.
   */
  private static final String RECORD_OBSERVE_CALLS = "(() => {\n"
      + "  window.__observed = [];\n"
      + "  const observe = PerformanceObserver.prototype.observe;\n"
      + "  PerformanceObserver.prototype.observe = function (init) {\n"
      + "    window.__observed.push(JSON.parse(JSON.stringify(init)));\n"
      + "    return observe.call(this, init);\n"
      + "  };\n"
      + "})();";

  /**
   * What the tests need from the page: a way to wait until it has settled, a way to play the
   * visitor leaving and coming back, a way to move the layout, and the page's own record of its
   * largest paints, layout shifts and slow interactions to compare the report against.
   */
  private static final String TEST_HOOKS = "(() => {\n"
      + "  const setTimer = window.setTimeout.bind(window);\n"
      + "  window.__whenSettled = () => new Promise(resolve => {\n"
      + "    const mark = () => fetch('" + SETTLED_PATH + "', { method: 'POST' })\n"
      + "        .then(() => resolve('settled'), error => resolve('the marker request failed: ' + error));\n"
      + "    requestIdleCallback(mark, { timeout: 1000 });\n"
      + "    setTimer(() => resolve('the page never went idle'), 10000);\n"
      + "  });\n"
      + "  window.__setVisibility = function (state) {\n"
      + "    Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => state });\n"
      + "    document.dispatchEvent(new Event('visibilitychange'));\n"
      + "  };\n"
      + "  window.__shiftLayout = function (pixels) {\n"
      + "    const spacer = document.createElement('div');\n"
      + "    spacer.style.height = pixels + 'px';\n"
      + "    document.body.insertBefore(spacer, document.body.firstChild);\n"
      + "  };\n"
      + "  window.__largestPaints = [];\n"
      + "  window.__shifts = [];\n"
      + "  window.__slowInteractions = 0;\n"
      + "  const watch = (type, each, extra) => new PerformanceObserver(list => list.getEntries().forEach(each))\n"
      + "      .observe(Object.assign({ type: type, buffered: true }, extra));\n"
      + "  watch('largest-contentful-paint', entry => window.__largestPaints.push(entry));\n"
      + "  watch('layout-shift', entry => window.__shifts.push({ value: entry.value, startTime: entry.startTime }));\n"
      + "  watch('event', entry => { if (entry.interactionId && entry.duration >= 100) { window.__slowInteractions++; } },\n"
      + "      { durationThreshold: 40 });\n"
      + "})();";

  private static final ObjectMapper JSON = new ObjectMapper();

  private static String collectorJs;
  private static Playwright playwright;
  private static Browser browser;

  private Page page;
  private final List<String> consoleLines = Collections.synchronizedList(new ArrayList<>());
  private final List<String> reports = Collections.synchronizedList(new ArrayList<>());

  @BeforeAll
  static void launchBrowser() throws IOException, InterruptedException {
    assertTrue(COLLECTOR.isFile(),
        "web-vitals-collector.js not found (run from the project root): " + COLLECTOR.getAbsolutePath());
    collectorJs = Files.readString(COLLECTOR.toPath(), StandardCharsets.UTF_8);
    String nodePath = resolveSystemNodePath();
    System.setProperty("playwright.nodejs.path", nodePath);
    installChromiumIfMissing(nodePath);
    playwright = Playwright.create();
    browser = playwright.chromium().launch();
  }

  /**
   * See {@code ContentSliderSwiperLoopTest#resolveSystemNodePath()} -- same requirement, duplicated
   * here rather than shared because that class keeps it private.
   */
  private static String resolveSystemNodePath() throws IOException, InterruptedException {
    String fromEnv = System.getenv("PLAYWRIGHT_NODEJS_PATH");
    if (fromEnv != null && !fromEnv.isBlank()) {
      return fromEnv;
    }
    Process which = new ProcessBuilder("which", "node").start();
    String output = new String(which.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
    if (which.waitFor() != 0 || output.isEmpty()) {
      throw new IllegalStateException(
          "No system Node.js found on PATH and PLAYWRIGHT_NODEJS_PATH is not set. "
              + "WebVitalsCollectorBrowserTest needs a Node.js install to run Playwright's driver "
              + "(the vendored jar is the small driver artifact, not driver-bundle - see CONTRIBUTING.md). "
              + "Install Node.js or set PLAYWRIGHT_NODEJS_PATH to an existing install.");
    }
    return output;
  }

  /**
   * See {@code ContentSliderSwiperLoopTest#installChromiumIfMissing(String)} -- {@code CLI.main}
   * calls {@code System.exit}, so it runs as a child process rather than in the test JVM.
   */
  private static void installChromiumIfMissing(String nodePath) throws IOException, InterruptedException {
    String javaBin = System.getProperty("java.home") + File.separator + "bin" + File.separator + "java";
    Process process = new ProcessBuilder(javaBin, "-Dplaywright.nodejs.path=" + nodePath,
        "-cp", System.getProperty("java.class.path"),
        "com.microsoft.playwright.CLI", "install", "chromium")
        .inheritIO()
        .start();
    int exitCode = process.waitFor();
    if (exitCode != 0) {
      throw new IllegalStateException("Playwright chromium install failed with exit code " + exitCode);
    }
  }

  @AfterAll
  static void closeBrowser() {
    if (browser != null) {
      browser.close();
    }
    if (playwright != null) {
      playwright.close();
    }
  }

  @BeforeEach
  void newPage() {
    page = browser.newPage();
    // Everything the browser shows in its console: what a script logs, what the browser itself
    // warns about, and anything a script throws
    page.onConsoleMessage(message -> consoleLines.add(message.type() + ": " + message.text()));
    page.onPageError(error -> consoleLines.add("uncaught: " + error));
    // The hooks start observers of their own. They go in first, so that only the collector's
    // requests are recorded.
    page.addInitScript(TEST_HOOKS);
    page.addInitScript(RECORD_OBSERVE_CALLS);
  }

  @AfterEach
  void closePage() {
    if (page != null) {
      page.close();
    }
  }

  /** A page with something to paint. The icon link keeps the browser from requesting a favicon. */
  private static String pageWith(String endOfBody) {
    return "<!DOCTYPE html>\n"
        + "<html lang=\"en\">\n"
        + "<head>\n"
        + "  <meta charset=\"utf-8\">\n"
        + "  <title>A page</title>\n"
        + "  <link rel=\"icon\" href=\"data:,\">\n"
        + "</head>\n"
        + "<body>\n"
        + "  <h1>A page</h1>\n"
        + "  <p>Some text for the browser to paint.</p>\n"
        + "  <button id=\"slow\" type=\"button\">A button that takes its time</button>\n"
        + "  <script>\n"
        + "    document.getElementById('slow').addEventListener('click', function () {\n"
        + "      var until = performance.now() + 120;\n"
        + "      while (performance.now() < until) { /* keep the page busy */ }\n"
        + "    });\n"
        + "  </script>\n"
        + "  " + endOfBody + "\n"
        + "</body>\n"
        + "</html>\n";
  }

  private void serve(String html) {
    page.route("**/*", route -> {
      String url = route.request().url();
      if (url.contains(COLLECTOR_PATH)) {
        route.fulfill(new Route.FulfillOptions().setContentType("application/javascript").setBody(collectorJs));
      } else if (url.endsWith(REPORT_PATH)) {
        reports.add(route.request().postData());
        route.fulfill(new Route.FulfillOptions().setStatus(204));
      } else if (url.endsWith(SETTLED_PATH)) {
        route.fulfill(new Route.FulfillOptions().setStatus(204));
      } else if (url.equals(ANOTHER_PAGE_URL)) {
        // Somewhere to go that measures nothing, so any report is the first page's
        route.fulfill(new Route.FulfillOptions().setContentType("text/html").setBody(pageWith("")));
      } else {
        route.fulfill(new Route.FulfillOptions().setContentType("text/html").setBody(html));
      }
    });
  }

  /** Runs the action and returns the report the collector then sends. */
  private JsonNode reportAfter(Runnable action) throws IOException {
    Request report = page.waitForRequest(request -> request.url().endsWith(REPORT_PATH),
        new Page.WaitForRequestOptions().setTimeout(REPORT_TIMEOUT_MS), action);
    return JSON.readTree(report.postData());
  }

  /** Runs the action and returns the metrics the collector then reports. */
  private JsonNode reportedMetricsAfter(Runnable action) throws IOException {
    return reportAfter(action).path("metrics");
  }

  /**
   * Waits until the page has been idle and anything it sent before then has arrived here. The
   * page ends the wait with a marker request: the browser issues requests in order, so a report
   * sent earlier is in {@link #reports} by the time the marker is answered. A page with nothing
   * left to do is not always given an idle callback, so the wait has its own limit.
   */
  private void settle() {
    assertEquals("settled", page.evaluate("() => window.__whenSettled()"));
  }

  /** Loads a page that carries the collector where main.jsp puts it: at the end of the body. */
  private void loadAPage() {
    serve(pageWith(COLLECTOR_TAG));
    page.navigate(PAGE_URL);
    settle();
  }

  private void setVisibility(String state) {
    page.evaluate("() => window.__setVisibility('" + state + "')");
  }

  /** The visitor switches away from the page, or closes it. Returns what is then reported. */
  private JsonNode leaveThePage() throws IOException {
    return reportedMetricsAfter(() -> setVisibility("hidden"));
  }

  private JsonNode loadAPageAndLeaveIt() throws IOException {
    loadAPage();
    return leaveThePage();
  }

  private String observed() {
    return (String) page.evaluate("() => JSON.stringify(window.__observed)");
  }

  @Test
  void loadingAPageWritesNothingToTheBrowserConsole() throws IOException {
    loadAPageAndLeaveIt();

    assertEquals(List.of(), consoleLines,
        "a page that only measures its own speed has nothing to say in a visitor's console");
  }

  @Test
  void aPaintFromBeforeTheCollectorRanIsStillReported() throws IOException {
    // The collector runs at the end of the page, after the browser may already have painted.
    // Here that order is forced: the page paints, and only then is the collector added.
    serve(pageWith(""));
    page.navigate(PAGE_URL);
    page.waitForFunction(
        "() => performance.getEntriesByType('paint').some(entry => entry.name === 'first-contentful-paint')");

    page.addScriptTag(new Page.AddScriptTagOptions().setUrl(COLLECTOR_PATH));
    settle();
    JsonNode metrics = leaveThePage();

    assertTrue(metrics.has("FCP"), "the first contentful paint had already happened and must be reported: " + metrics);
    assertTrue(metrics.has("LCP"), "the largest contentful paint had already happened and must be reported: " + metrics);
  }

  @Test
  void theInteractionObserverKeepsItsDurationThreshold() throws IOException {
    // INP is the one metric that passes an extra option. It must survive being asked for in the
    // same form as the others, or every sub-40ms event entry starts reaching the callback.
    loadAPage();

    assertTrue(observed().contains("{\"type\":\"event\",\"buffered\":true,\"durationThreshold\":40}"), observed());
  }

  @Test
  void anEntryTypeTheBrowserDoesNotOfferIsNotAskedFor() throws IOException {
    // Not every browser measures layout shifts. One that does not warns in its console when it is
    // asked to, so the collector has to check before it asks.
    page.addInitScript("(() => {\n"
        + "  const offered = PerformanceObserver.supportedEntryTypes.filter(type => type !== 'layout-shift');\n"
        + "  Object.defineProperty(PerformanceObserver, 'supportedEntryTypes', { get: () => offered });\n"
        + "})();");

    JsonNode metrics = loadAPageAndLeaveIt();

    assertFalse(observed().contains("layout-shift"), observed());
    assertTrue(observed().contains("\"type\":\"paint\""), "the types it does offer are still asked for: " + observed());
    assertTrue(metrics.has("TTFB"), "the report still goes out: " + metrics);
  }

  @Test
  void aBrowserThatCannotSayWhatItOffersIsNotAskedForAnything() throws IOException {
    // A browser old enough to have no supportedEntryTypes is also too old for the single-type
    // form: asking would throw. It still reports what needs no observer.
    page.addInitScript(
        "Object.defineProperty(PerformanceObserver, 'supportedEntryTypes', { get: () => undefined });");

    JsonNode metrics = loadAPageAndLeaveIt();

    assertEquals("[]", observed());
    assertEquals(List.of(), consoleLines);
    assertTrue(metrics.has("TTFB"), "the report still goes out: " + metrics);
  }

  // --- when the report is sent ---

  @Test
  void nothingIsReportedWhileTheVisitorIsStillOnThePage() {
    // The report used to go out as soon as the browser was idle after loading. Whatever the
    // visitor did after that was measured and then never sent.
    loadAPage();

    assertEquals(List.of(), reports, "the page is still open, so the measurements are not final");
  }

  @Test
  void anInteractionAfterThePageLoadedIsReported() throws IOException {
    // INP is the delay of a click or key press. A visitor cannot have clicked anything by the
    // time the page first goes idle, which is when the one report used to be sent.
    loadAPage();
    page.click("#slow");
    page.waitForFunction("() => window.__slowInteractions > 0");

    JsonNode metrics = leaveThePage();

    assertTrue(metrics.has("INP"), "the click took over 100 ms to answer and must be reported: " + metrics);
    assertTrue(metrics.path("INP").path("value").asDouble() >= 100, "the slow click's own delay: " + metrics);
  }

  @Test
  void theLargestPaintReportedIsTheLastOneBeforeTheVisitorLeft() throws IOException {
    // The browser revises its largest paint as bigger things appear. The one that counts is the
    // last, and it can come well after the page first goes idle.
    loadAPage();
    int paintsSoFar = (int) page.evaluate("() => window.__largestPaints.length");
    page.evaluate("() => {\n"
        + "  const late = document.createElement('div');\n"
        + "  late.style.fontSize = '96px';\n"
        + "  late.textContent = 'A much larger block that arrives late';\n"
        + "  document.body.appendChild(late);\n"
        + "}");
    page.waitForFunction("count => window.__largestPaints.length > count", paintsSoFar);
    int lastLargestPaint = (int) page.evaluate("() => {\n"
        + "  const last = window.__largestPaints[window.__largestPaints.length - 1];\n"
        + "  return Math.round(last.renderTime || last.loadTime);\n"
        + "}");

    JsonNode metrics = leaveThePage();

    assertEquals(lastLargestPaint, metrics.path("LCP").path("value").asInt(), metrics.toString());
  }

  /** Moves the layout twice, {@code gapMs} apart, and returns the two shifts the browser scored. */
  private double[] shiftTheLayoutTwice(int gapMs) {
    loadAPage();
    int shiftsSoFar = (int) page.evaluate("() => window.__shifts.length");
    page.evaluate("() => window.__shiftLayout(120)");
    page.waitForFunction("count => window.__shifts.length === count + 1", shiftsSoFar);
    page.waitForTimeout(gapMs);
    page.evaluate("() => window.__shiftLayout(160)");
    page.waitForFunction("count => window.__shifts.length === count + 2", shiftsSoFar);
    String json = (String) page.evaluate("count => JSON.stringify(window.__shifts.slice(count))", shiftsSoFar);
    try {
      JsonNode shifts = JSON.readTree(json);
      return new double[] {
          shifts.get(0).path("value").asDouble(), shifts.get(1).path("value").asDouble(),
          shifts.get(1).path("startTime").asDouble() - shifts.get(0).path("startTime").asDouble() };
    } catch (IOException e) {
      throw new IllegalStateException(json, e);
    }
  }

  @Test
  void layoutShiftsCloseTogetherAddUp() throws IOException {
    // The two shifts reach the collector in separate batches. Each batch used to replace the
    // value the one before it had stored, so only the last shift was reported.
    double[] shifts = shiftTheLayoutTwice(100);
    assertTrue(shifts[0] > 0 && shifts[1] > 0, "the browser must have scored both shifts");
    assertTrue(shifts[2] < 1000, "this test needs the two shifts under a second apart, got " + shifts[2] + " ms");

    JsonNode metrics = leaveThePage();

    assertEquals(shifts[0] + shifts[1], metrics.path("CLS").path("value").asDouble(), 0.000001, metrics.toString());
  }

  @Test
  void layoutShiftsFarApartAreNotAddedTogether() throws IOException {
    // CLS is the worst burst of shifting, where a burst ends after a second of calm. Adding up
    // every shift of a long visit would make a page look worse the longer it stays open.
    double[] shifts = shiftTheLayoutTwice(1200);
    assertTrue(shifts[0] > 0 && shifts[1] > 0, "the browser must have scored both shifts");

    JsonNode metrics = leaveThePage();

    assertEquals(Math.max(shifts[0], shifts[1]), metrics.path("CLS").path("value").asDouble(), 0.000001,
        metrics.toString());
  }

  @Test
  void theReportIsSentOnlyOnce() throws IOException {
    // The server stores every report it is sent, so a visitor who switches away and comes back
    // several times must not be counted several times
    loadAPageAndLeaveIt();

    setVisibility("visible");
    setVisibility("hidden");
    page.evaluate("() => window.dispatchEvent(new Event('pagehide'))");
    settle();

    assertEquals(1, reports.size(), reports.toString());
  }

  @Test
  void comingBackToThePageIsNotLeavingIt() {
    loadAPage();

    setVisibility("visible");
    settle();

    assertEquals(List.of(), reports);
  }

  @Test
  void aPageClosedWithoutAVisibilityChangeStillReports() throws IOException {
    // Not every browser announces a closing page with visibilitychange. pagehide is the fallback.
    loadAPage();

    JsonNode metrics = reportedMetricsAfter(() -> page.evaluate("() => window.dispatchEvent(new Event('pagehide'))"));

    assertTrue(metrics.has("TTFB"), metrics.toString());
  }

  @Test
  void leavingForAnotherPageSendsTheReport() throws IOException {
    // Nothing played here: the browser itself leaves the page
    loadAPage();
    page.waitForFunction(
        "() => performance.getEntriesByType('paint').some(entry => entry.name === 'first-contentful-paint')");

    JsonNode report = reportAfter(() -> page.navigate(ANOTHER_PAGE_URL));

    assertEquals("/a-page", report.path("url").asText(), "the report is about the page that was left: " + report);
    assertTrue(report.path("metrics").has("TTFB"), report.toString());
    assertTrue(report.path("metrics").has("FCP"), report.toString());
  }

  @Test
  void aPageOpenedInTheBackgroundReportsNoPaintTimes() throws IOException {
    // A tab opened in the background is not painted until someone looks at it. Its paint times
    // would measure how long the tab waited, not how fast the page was.
    page.addInitScript(
        "Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => 'hidden' });");
    loadAPage();
    setVisibility("visible");
    // The page has painted by now: there is a paint time to be had, and it must not be taken
    page.waitForFunction(
        "() => performance.getEntriesByType('paint').some(entry => entry.name === 'first-contentful-paint')");

    JsonNode metrics = leaveThePage();

    assertFalse(metrics.has("FCP"), metrics.toString());
    assertFalse(metrics.has("LCP"), metrics.toString());
    assertTrue(metrics.has("TTFB"), "what does not depend on painting is still reported: " + metrics);
  }

  /**
   * Replaces PerformanceObserver with a stand-in that never calls back and holds exactly the given
   * entries, by entry type, until it is asked for them. It gives a test entries with known values
   * and times, which a real page cannot.
   */
  private void standInObserverHolding(String entriesByType) {
    page.addInitScript("(() => {\n"
        + "  const held = " + entriesByType + ";\n"
        + "  class QueuedOnlyObserver {\n"
        + "    observe(init) { this.type = init.type; }\n"
        + "    takeRecords() { return held[this.type] || []; }\n"
        + "    disconnect() { window.__disconnected = (window.__disconnected || 0) + 1; }\n"
        + "  }\n"
        + "  QueuedOnlyObserver.supportedEntryTypes = ['largest-contentful-paint', 'layout-shift', 'event', 'paint'];\n"
        + "  window.PerformanceObserver = QueuedOnlyObserver;\n"
        + "})();");
  }

  @Test
  void entriesTheBrowserHasNotHandedOverYetAreCollectedBeforeTheReport() throws IOException {
    // The browser hands entries to an observer a little after they happen. A visitor who clicks
    // and leaves at once would lose that click, so the collector asks for what is still queued.
    standInObserverHolding("{ event: [{ interactionId: 7, duration: 304 }] }");

    JsonNode metrics = loadAPageAndLeaveIt();

    assertEquals(304, metrics.path("INP").path("value").asInt(), metrics.toString());
    assertEquals(4, (int) page.evaluate("() => window.__disconnected"), "every observer is stopped once the report is sent");
  }

  @Test
  void aBurstOfLayoutShiftsIsCutOffAtFiveSeconds() throws IOException {
    // Seven shifts of 0.1, each 900 ms after the last: never a second of calm, so without a
    // limit they would be one burst of 0.7. The burst is cut off five seconds after it began,
    // which leaves the first six. The shift the visitor caused by typing is not counted at all.
    standInObserverHolding("{ 'layout-shift': ["
        + "{ value: 0.1, startTime: 1000 }, { value: 0.1, startTime: 1900 }, { value: 0.1, startTime: 2800 },"
        + "{ value: 0.5, startTime: 3000, hadRecentInput: true },"
        + "{ value: 0.1, startTime: 3700 }, { value: 0.1, startTime: 4600 }, { value: 0.1, startTime: 5500 },"
        + "{ value: 0.1, startTime: 6400 }] }");

    JsonNode metrics = loadAPageAndLeaveIt();

    assertEquals(0.6, metrics.path("CLS").path("value").asDouble(), 0.000001, metrics.toString());
  }

  @Test
  void anInteractionLateInAVisitIsStillReported() throws IOException {
    // The collector used to stop watching five seconds after the page loaded. Here every long
    // timer fires at once, so anything that waits five seconds to stop has already stopped.
    page.addInitScript("(() => {\n"
        + "  const setTimer = window.setTimeout;\n"
        + "  window.setTimeout = function (callback, delay) {\n"
        + "    return setTimer.call(window, callback, delay >= 1000 ? 0 : delay);\n"
        + "  };\n"
        + "})();");
    loadAPage();
    page.click("#slow");
    page.waitForFunction("() => window.__slowInteractions > 0");

    JsonNode metrics = leaveThePage();

    assertTrue(metrics.has("INP"), "the visit was still going, so its interactions still count: " + metrics);
  }
}
