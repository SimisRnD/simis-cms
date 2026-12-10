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
 * The page is served from a made-up origin by request interception, so nothing here needs a
 * running application.
 * </p>
 */
class WebVitalsCollectorBrowserTest {

  private static final File COLLECTOR = new File("src/main/webapp/javascript/web-vitals-collector.js");
  private static final String PAGE_URL = "https://web-vitals.test/a-page";
  private static final String COLLECTOR_PATH = "/javascript/web-vitals-collector.js";
  private static final String REPORT_PATH = "/rum/vitals";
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

  private static final ObjectMapper JSON = new ObjectMapper();

  private static String collectorJs;
  private static Playwright playwright;
  private static Browser browser;

  private Page page;
  private final List<String> consoleLines = Collections.synchronizedList(new ArrayList<>());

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
        route.fulfill(new Route.FulfillOptions().setStatus(204));
      } else {
        route.fulfill(new Route.FulfillOptions().setContentType("text/html").setBody(html));
      }
    });
  }

  /** Runs the action and returns the metrics the collector then reports. */
  private JsonNode reportedMetricsAfter(Runnable action) throws IOException {
    Request report = page.waitForRequest(request -> request.url().endsWith(REPORT_PATH), action);
    return JSON.readTree(report.postData()).path("metrics");
  }

  /** Loads a page that carries the collector where main.jsp puts it: at the end of the body. */
  private JsonNode loadAPageAndAwaitItsReport() throws IOException {
    serve(pageWith(COLLECTOR_TAG));
    return reportedMetricsAfter(() -> page.navigate(PAGE_URL));
  }

  private String observed() {
    return (String) page.evaluate("() => JSON.stringify(window.__observed)");
  }

  @Test
  void loadingAPageWritesNothingToTheBrowserConsole() throws IOException {
    loadAPageAndAwaitItsReport();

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

    JsonNode metrics = reportedMetricsAfter(
        () -> page.addScriptTag(new Page.AddScriptTagOptions().setUrl(COLLECTOR_PATH)));

    assertTrue(metrics.has("FCP"), "the first contentful paint had already happened and must be reported: " + metrics);
    assertTrue(metrics.has("LCP"), "the largest contentful paint had already happened and must be reported: " + metrics);
  }

  @Test
  void theInteractionObserverKeepsItsDurationThreshold() throws IOException {
    // INP is the one metric that passes an extra option. It must survive being asked for in the
    // same form as the others, or every sub-40ms event entry starts reaching the callback.
    loadAPageAndAwaitItsReport();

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

    JsonNode metrics = loadAPageAndAwaitItsReport();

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

    JsonNode metrics = loadAPageAndAwaitItsReport();

    assertEquals("[]", observed());
    assertEquals(List.of(), consoleLines);
    assertTrue(metrics.has("TTFB"), "the report still goes out: " + metrics);
  }
}
