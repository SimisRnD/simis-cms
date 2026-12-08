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

package com.simisinc.platform.presentation.widgets.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.options.AriaRole;

/**
 * Regression guard for the date-range switch above the admin statistics reports: the link for the
 * range on screen must say so to assistive technology, and must go on saying so as ranges change.
 *
 * <p><b>Context:</b> the switch is a list of links ("7 Days", "30 Days", "90 Days"). The range in
 * use was shown by an {@code is-active} class on its list item and by nothing else. A class is
 * paint, so a screen reader read out three links that sounded the same, with no word on which one
 * the figures underneath belonged to. The selected link now carries {@code aria-current="true"},
 * and the script that moves the highlight moves the attribute with it.
 *
 * <p>Three templates carry the same switch, each with its own copy of the markup and its own
 * script, so every test here runs once per template. The markup and the script are both lifted out
 * of the template rather than restated: a test that typed its own {@code aria-current} into a page
 * would pass whether or not the template still wrote it. Lifting the markup means resolving a
 * handful of JSTL tags by hand, and each one is matched exactly, so a template that changes shape
 * fails here with a message saying which tag moved instead of quietly testing something else.
 *
 * <p>The requests a range link makes are real and are answered by route interception, including
 * one that fails. That case matters because the templates disagree about when the highlight moves:
 * the tables move it on the click, the chart only once the new data has drawn. The rule that holds
 * for all of them is that the link marked current is the highlighted one, and that is what is
 * asserted.
 *
 * @author elizabeth houser
 */
class SiteStatsRangeSwitchCurrentTest {

  private static final String JSP_FOLDER = "src/main/webapp/WEB-INF/jsp/admin/";
  private static final File JQUERY = new File("src/main/webapp/javascript/jquery-3.7.1/jquery.min.js");

  private static final String UNIQUE_ID = "siteStats4";
  private static final String PAGE_URL = "https://site-stats.test/admin/community/analytics";
  private static final String REQUEST_MARKER = "action=get";
  /** Nothing in this title is changed by c:out, so it can be written into the page as it is. */
  private static final String TITLE = "Top Pages";

  /** The ranges offered, as admin-layout.xml lists them for most reports: display name, then value. */
  private static final Map<String, String> RANGES = new LinkedHashMap<>();
  static {
    RANGES.put("7 Days", "7d");
    RANGES.put("30 Days", "30d");
    RANGES.put("90 Days", "90d");
  }

  /** The test the templates use to decide which range is selected, mirrored in {@link #isSelected}. */
  private static final String SELECTED_EXPRESSION =
      "(empty currentValue and status.first) or option.value eq currentValue";

  /**
   * One template that carries the switch, with what its script needs around it in order to run.
   *
   * @param jsp the template's file name
   * @param scaffold the elements the script reaches for, with {id} standing for the widget's unique id
   * @param prelude script to run before the template's own, with {id} as above
   * @param response what a request for a range is answered with
   * @param marker text from that response that is on the page once the new data has been drawn
   */
  private record Report(String jsp, String scaffold, String prelude, String response, String marker) {
    @Override
    public String toString() {
      return jsp;
    }
  }

  private static Stream<Report> reports() {
    return Stream.of(
        new Report("site-stats-table.jsp",
            "<div id=\"stats{id}\">"
                + "<table class=\"unstriped\" id=\"table{id}\">"
                + "<thead><tr><th>Link</th><th class=\"text-center\">Hits</th></tr></thead>"
                + "<tbody><tr><td>/original</td><td class=\"text-center\">1</td></tr></tbody>"
                + "</table>"
                + "<div class=\"callout radius warning\" id=\"stopped{id}\" role=\"alert\" hidden></div>"
                + "</div>",
            "",
            "[{\"label\":\"/refreshed\",\"value\":\"7\"}]",
            "/refreshed"),
        new Report("site-stats-bot-identity-table.jsp",
            "<div id=\"stats{id}\">"
                + "<table class=\"unstriped\" id=\"table{id}\">"
                + "<thead><tr><th>Bot</th><th class=\"text-center\">Sessions</th></tr></thead>"
                + "<tbody><tr><td>OriginalBot</td><td class=\"text-center\">1</td></tr></tbody>"
                + "</table>"
                + "</div>",
            "",
            "[{\"identity\":\"RefreshedBot\",\"sessionCount\":\"3\",\"firstSeen\":\"2026-01-01\","
                + "\"lastSeen\":\"2026-01-02\",\"topPage\":\"/page\",\"topPageHits\":\"2\"}]",
            "RefreshedBot"),
        // The chart itself is a stand-in: the template builds it in an earlier script block from
        // Chart.js, and nothing about how a line is drawn bears on which range link is current
        new Report("site-stats-line-chart.jsp",
            "<table class=\"show-for-sr\" id=\"srTable{id}\">"
                + "<tbody><tr><th scope=\"row\">Original</th><td>1</td></tr></tbody>"
                + "</table>",
            "var myChart{id} = { data: { labels: [], datasets: [{ data: [] }] }, update: function () {} };",
            "[{\"label\":\"Refreshed\",\"value\":\"7\"}]",
            "Refreshed"));
  }

  private static String jquery;
  private static Playwright playwright;
  private static Browser browser;

  private Page page;

  @BeforeAll
  static void launchBrowser() throws IOException, InterruptedException {
    jquery = Files.readString(JQUERY.toPath(), StandardCharsets.UTF_8);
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
              + "SiteStatsRangeSwitchCurrentTest needs a Node.js install to run Playwright's driver "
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
  }

  @AfterEach
  void closePage() {
    if (page != null) {
      page.close();
    }
  }

  private static String read(Report report) {
    File jsp = new File(JSP_FOLDER + report.jsp());
    assertTrue(jsp.isFile(), report + " not found (run from the project root): " + jsp.getAbsolutePath());
    try {
      return Files.readString(jsp.toPath(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  /** The template's own rule for which range is selected, which {@link #SELECTED_EXPRESSION} pins. */
  private static boolean isSelected(String currentValue, boolean first, String value) {
    return (currentValue.isEmpty() && first) || value.equals(currentValue);
  }

  /** Keeps or drops the body of every {@code <c:if>} that tests exactly this expression. */
  private static String resolveIf(String markup, String expression, boolean keep) {
    Pattern tag = Pattern.compile("<c:if test=\"" + Pattern.quote(expression) + "\">(.*?)</c:if>", Pattern.DOTALL);
    return tag.matcher(markup).replaceAll(match -> keep ? Matcher.quoteReplacement(match.group(1)) : "");
  }

  /**
   * Lifts the switch out of the template and writes it the way the container would for these
   * ranges, so that what the browser is given is the template's markup and not a copy of it.
   */
  private static String renderSwitch(Report report, String currentValue, String title) {
    String jsp = read(report);
    String open = "<ul class=\"tabs\"";
    int start = jsp.indexOf(open);
    assertTrue(start >= 0, report + " must carry the range switch");
    assertEquals(-1, jsp.indexOf(open, start + open.length()), report + " must carry exactly one range switch");
    String markup = jsp.substring(start, jsp.indexOf("</ul>", start) + "</ul>".length());

    String forEach = "<c:forEach items=\"${optionsList}\" var=\"option\" varStatus=\"status\">";
    int rowStart = markup.indexOf(forEach);
    int rowEnd = markup.indexOf("</c:forEach>");
    assertTrue(rowStart >= 0 && rowEnd > rowStart, report + " must write one list item for each range");
    String head = markup.substring(0, rowStart);
    String row = markup.substring(rowStart + forEach.length(), rowEnd);
    String tail = markup.substring(rowEnd + "</c:forEach>".length());

    String selected = "<c:set var=\"isSelected\" value=\"${" + SELECTED_EXPRESSION + "}\"/>";
    assertTrue(row.contains(selected), report + " must decide the selected range once, as isSelected, with the "
        + "expression this test mirrors in isSelected(): " + SELECTED_EXPRESSION);
    row = row.replace(selected, "");

    StringBuilder html = new StringBuilder();
    html.append(resolveIf(head, "${!empty title}", !title.isEmpty()).replace("<c:out value=\"${title}\"/>", title));
    boolean first = true;
    for (Map.Entry<String, String> range : RANGES.entrySet()) {
      html.append(resolveIf(row, "${isSelected}", isSelected(currentValue, first, range.getValue()))
          .replace("<c:out value=\"${option.value}\"/>", range.getValue())
          .replace("<c:out value=\"${option.key}\"/>", range.getKey()));
      first = false;
    }
    html.append(tail);
    String rendered = html.toString().replace("${widgetContext.uniqueId}", UNIQUE_ID);
    assertFalse(rendered.contains("${"), "unresolved EL left in the switch from " + report + ": " + rendered);
    assertFalse(rendered.contains("<c:") || rendered.contains("</c:"),
        "unresolved JSTL left in the switch from " + report + ": " + rendered);
    return rendered;
  }

  /**
   * Lifts the script that drives the switch out of the template and resolves the expressions the
   * container would have resolved. It is the last script block in each of these templates; the
   * chart template has an earlier one that builds the chart.
   */
  private static String liftScript(Report report, String currentValue) {
    String jsp = read(report);
    String open = "<script nonce=\"${cspNonce}\">";
    int start = jsp.lastIndexOf(open);
    assertTrue(start >= 0, report + " must carry a nonce'd script block");
    String script = jsp.substring(start + open.length(), jsp.indexOf("</script>", start));
    assertTrue(script.contains(".js-updateStats${widgetContext.uniqueId}"),
        "the last script block in " + report + " must be the one that binds the range links");
    String shown = currentValue.isEmpty() ? RANGES.values().iterator().next() : currentValue;
    script = script.replace(
        "<c:out value=\"${empty currentValue ? optionsList.entrySet().toArray()[0].value : currentValue}\"/>", shown);
    script = script.replace("${widgetContext.uniqueId}", UNIQUE_ID);
    script = script.replace("${widgetContext.uri}", "/admin/community/analytics");
    script = script.replace("${userSession.formToken}", "form-token");
    assertFalse(script.contains("${"), "unresolved EL left in the script from " + report + ": " + script);
    assertFalse(script.contains("<c:"), "unresolved JSTL left in the script from " + report + ": " + script);
    return script;
  }

  /**
   * Opens a page holding the report's switch and script, and answers each request a range link
   * makes: with the report's data, or with the 404 PageServlet gives a request it will not accept.
   */
  private void open(Report report, String currentValue, String title, boolean requestsSucceed) {
    String html = "<!DOCTYPE html>\n"
        + "<html lang=\"en\">\n"
        + "<head><title>Range switch</title></head>\n"
        + "<body>\n"
        + renderSwitch(report, currentValue, title) + "\n"
        + report.scaffold().replace("{id}", UNIQUE_ID) + "\n"
        + "<script>" + jquery + "</script>\n"
        + "<script>" + report.prelude().replace("{id}", UNIQUE_ID) + "</script>\n"
        + "<script>" + liftScript(report, currentValue) + "</script>\n"
        + "</body>\n"
        + "</html>\n";
    page.route("**/*", route -> {
      if (!route.request().url().contains(REQUEST_MARKER)) {
        route.fulfill(new Route.FulfillOptions().setContentType("text/html").setBody(html));
      } else if (requestsSucceed) {
        route.fulfill(new Route.FulfillOptions().setStatus(200).setContentType("application/json")
            .setBody(report.response()));
      } else {
        route.fulfill(new Route.FulfillOptions().setStatus(404).setContentType("text/html").setBody("Not Found"));
      }
    });
    page.navigate(PAGE_URL);
  }

  /** Chooses a range the way a person does, then waits for the request it makes to be dealt with. */
  private void choose(String value) {
    page.click("#tabs" + UNIQUE_ID + " a[data-value='" + value + "']");
    // The click handler starts the request before it returns, and jQuery counts a request as
    // finished only after its done or fail callbacks have run
    page.waitForFunction("() => window.jQuery.active === 0");
  }

  /**
   * What the switch says about itself, as "highlighted|current": the ranges whose list item has the
   * highlight, then the ranges whose link carries aria-current together with the value it carries.
   * A switch in order reads, for example, "30d|30d=true".
   */
  private String state() {
    return (String) page.evaluate("() => {"
        + "  const strip = document.getElementById('tabs" + UNIQUE_ID + "');"
        + "  const highlighted = [...strip.querySelectorAll('li.is-active > a')].map(a => a.dataset.value);"
        + "  const current = [...strip.querySelectorAll('a[aria-current]')]"
        + "      .map(a => a.dataset.value + '=' + a.getAttribute('aria-current'));"
        + "  return highlighted.join(',') + '|' + current.join(',');"
        + "}");
  }

  @ParameterizedTest
  @MethodSource("reports")
  void theRangeOnScreenIsMarkedCurrentWhenThePageLoads(Report report) {
    open(report, "30d", TITLE, true);

    assertEquals("30d|30d=true", state(),
        "the link for the range on screen, and no other, must carry aria-current=\"true\"");
  }

  @ParameterizedTest
  @MethodSource("reports")
  void withNoRangeGivenTheFirstIsMarkedCurrent(Report report) {
    open(report, "", TITLE, true);

    assertEquals("7d|7d=true", state(),
        "with no range given the first is the one on screen, and its link must carry aria-current=\"true\"");
  }

  @ParameterizedTest
  @MethodSource("reports")
  void choosingARangeMovesTheMarkToIt(Report report) {
    open(report, "30d", TITLE, true);

    choose("90d");
    page.waitForFunction("marker => document.body.textContent.includes(marker)", report.marker());

    assertEquals("90d|90d=true", state(),
        "once a range is chosen its link must be the only one carrying aria-current=\"true\"");
  }

  @ParameterizedTest
  @MethodSource("reports")
  void aRequestThatFailsLeavesTheMarkOnTheHighlightedRange(Report report) {
    open(report, "30d", TITLE, false);

    choose("90d");

    String state = state();
    String highlighted = state.substring(0, state.indexOf('|'));
    assertTrue(RANGES.containsValue(highlighted), "exactly one range should be highlighted, but the switch read " + state);
    assertEquals(highlighted + "|" + highlighted + "=true", state,
        "the link marked current must be the highlighted one, whichever range that is after a failed request");
  }

  @ParameterizedTest
  @MethodSource("reports")
  void theSwitchIsAListNamedForItsReport(Report report) {
    open(report, "30d", TITLE, true);

    assertEquals(1, page.getByRole(AriaRole.LIST,
        new Page.GetByRoleOptions().setName("Date range for " + TITLE).setExact(true)).count(),
        "the switch must be exposed as a list named for the report it changes");
    // Not something this browser can show: it treats a ul as a list either way. Safari stops doing
    // so once the bullets are styled away, as Foundation styles them away here, and the name goes
    // unannounced with the role. The attribute looks redundant and is not, so it is pinned.
    assertEquals("list", page.getAttribute("#tabs" + UNIQUE_ID, "role"),
        "the switch must state role=\"list\" itself, so that it is still a list where its bullets are removed");
  }

  @ParameterizedTest
  @MethodSource("reports")
  void aSwitchWithNoReportTitleIsStillNamed(Report report) {
    open(report, "30d", "", true);

    assertEquals(1, page.getByRole(AriaRole.LIST,
        new Page.GetByRoleOptions().setName("Date range").setExact(true)).count(),
        "a report with no title must still name its switch");
  }
}
