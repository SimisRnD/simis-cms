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

package com.simisinc.platform.presentation.theme;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.options.ColorScheme;

/**
 * Measures the label of a tab in the admin console in each state the pointer or the keyboard can
 * put it in, as the browser paints it.
 *
 * <p><b>The defect this guards.</b> The tab strip ({@code ul.tabs}) has its own colors for a
 * hovered, a focused and a selected tab. In the admin console the general link rule,
 * {@code body.admin-console a:not(.button):hover} and {@code :focus}, outranked every one of
 * them. A selected tab kept its filled background and took the link-hover text color: #02626c on
 * #06828f in the light theme, which is 1.55 to 1 against a floor of 4.5 to 1. A tab takes the
 * focus when it is chosen, so the label that could not be read was the one just selected, on
 * every range switch (7, 30 and 90 days) and every other tab strip in the console.
 *
 * <p><b>A second defect, in the dark theme.</b> The range switches on the admin statistics
 * panels mark the selected tab with {@code is-active} on the list item. The dark layer painted a
 * selected tab only where the link carried {@code aria-selected}, as Foundation's own tabs do, so
 * in the dark and auto themes a selected range switch was painted exactly like the others and
 * nothing showed which range was on screen.
 *
 * <p><b>Why a browser.</b> Nothing was wrong with either rule's colors. The failure was which
 * rule won, and that is decided by specificity and load order across three stylesheets. Reading
 * the declarations cannot settle it; running the cascade can. See
 * {@link RenderedPlaceholderContrastTest} for the longer argument.
 *
 * <p><b>What is asserted.</b> No palette value is pinned. Each assertion is either the WCAG floor
 * for text or a relationship between two measurements, so a repaint moves both sides together
 * and only a broken cascade separates them.
 *
 * @author elizabeth houser
 */
class RenderedAdminTabContrastTest {

  /** Load order taken from main.jsp: Foundation, then platform.css, then the token layer. */
  private static final File[] STYLESHEETS = {
      new File("src/main/webapp/css/foundation-6.8.1/foundation.tokens.min.css"),
      new File("src/main/webapp/css/platform.css"),
      new File("src/main/webapp/css/platform-tokens.css"),
  };

  /** SC 1.4.3 Contrast (Minimum) for normal-size text. */
  private static final double TEXT_FLOOR = 4.5;

  /** The class main.jsp puts on the body of an admin console page. */
  private static final String ADMIN_CONSOLE = "admin-console";

  /** A page in the site's own chrome, where the console's link rule does not apply. */
  private static final String SITE_PAGE = "platform-body";

  private static Playwright playwright;
  private static Browser browser;

  @BeforeAll
  static void launchBrowser() throws IOException, InterruptedException {
    for (File css : STYLESHEETS) {
      assertTrue(css.isFile(), "stylesheet not found (run from the project root): " + css.getAbsolutePath());
    }
    String nodePath = resolveSystemNodePath();
    System.setProperty("playwright.nodejs.path", nodePath);
    installChromiumIfMissing(nodePath);
    playwright = Playwright.create();
    browser = playwright.chromium().launch();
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

  // ---------------------------------------------------------------- the checks

  /**
   * The calculator has to be right before any number it produces means anything. #767676 on white
   * is the canonical pass at 4.54 to 1 and #777777, one step lighter, is the fail at 4.48 to 1.
   */
  @Test
  void theContrastCalculatorResolvesThePassFailBoundary() {
    assertEquals(21.00, round2(contrast(new int[] {0, 0, 0}, new int[] {255, 255, 255})));
    assertEquals(4.54, round2(contrast(new int[] {0x76, 0x76, 0x76}, new int[] {255, 255, 255})));
    assertEquals(4.48, round2(contrast(new int[] {0x77, 0x77, 0x77}, new int[] {255, 255, 255})));
  }

  /**
   * The control. Outside the admin console the tab rules have always won, so this proves the
   * harness puts a tab into each state and reads the colors that result, rather than reading the
   * resting colors six times.
   */
  @Test
  void onASitePageTheSelectedTabKeepsItsInkInEveryState() {
    Map<String, Reading> tab = measure("light", ColorScheme.LIGHT, SITE_PAGE);
    print("site page, light", tab);
    assertSelectedInkNeverChanges(tab);
    assertTrue(!tab.get("other, hovered").bgHex().equals(tab.get("other, at rest").bgHex()),
        "hovering a tab should change its background; if it does not, no state is being applied");
  }

  @Test
  void inTheLightAdminConsoleEveryTabStateClearsTheTextFloor() {
    Map<String, Reading> tab = measure("light", ColorScheme.LIGHT, ADMIN_CONSOLE);
    print("admin console, light", tab);
    assertEveryStateClearsTheFloor(tab);
    assertSelectedInkNeverChanges(tab);
  }

  @Test
  void inTheDarkAdminConsoleEveryTabStateClearsTheTextFloor() {
    Map<String, Reading> tab = measure("dark", ColorScheme.LIGHT, ADMIN_CONSOLE);
    print("admin console, dark", tab);
    assertEveryStateClearsTheFloor(tab);
  }

  /** The auto theme follows the system, so it is the dark palette on a dark system. */
  @Test
  void inTheAutoAdminConsoleOnADarkSystemEveryTabStateClearsTheTextFloor() {
    Map<String, Reading> tab = measure("auto", ColorScheme.DARK, ADMIN_CONSOLE);
    print("admin console, auto on a dark system", tab);
    assertEveryStateClearsTheFloor(tab);
  }

  /** The control for the two checks below: the light theme has always marked the selected tab. */
  @Test
  void inTheLightAdminConsoleTheSelectedTabIsMarked() {
    assertSelectedTabIsMarked(measure("light", ColorScheme.LIGHT, ADMIN_CONSOLE));
  }

  /**
   * The dark layer repaints every tab, and it painted the selected one only where the link
   * carried aria-selected. A tab marked with is-active alone came out like its neighbors.
   */
  @Test
  void inTheDarkAdminConsoleTheSelectedTabIsMarked() {
    Map<String, Reading> tab = measure("dark", ColorScheme.LIGHT, ADMIN_CONSOLE);
    assertSelectedTabIsMarked(tab);
    assertSelectedInkNeverChanges(tab);
  }

  /** The auto block is a second copy of the dark rules, so it is measured on its own. */
  @Test
  void inTheAutoAdminConsoleOnADarkSystemTheSelectedTabIsMarked() {
    Map<String, Reading> tab = measure("auto", ColorScheme.DARK, ADMIN_CONSOLE);
    assertSelectedTabIsMarked(tab);
    assertSelectedInkNeverChanges(tab);
  }

  /**
   * The fix takes tab links out of the console's hover and focus rule for links. Every other
   * link has to stay in it: if the selector were mistyped, or dropped by the browser, this is the
   * check that would notice, because the tab checks above would still pass.
   */
  @Test
  void anOrdinaryConsoleLinkStillTakesTheHoverInk() {
    try (Page page = open("light", ColorScheme.LIGHT, ADMIN_CONSOLE)) {
      settle(page);
      Reading atRest = read(page, "link");
      page.hover("#link");
      Reading hovered = read(page, "link");
      String declared = (String) page.evaluate(
          "() => getComputedStyle(document.documentElement).getPropertyValue('--sc-link-hover').trim()");
      System.out.printf("  %-38s %-22s %s%n", "admin console, light", "link, at rest", atRest.describe());
      System.out.printf("  %-38s %-22s %s%n", "admin console, light", "link, hovered", hovered.describe());
      assertEquals(declared.toLowerCase(Locale.ROOT), hovered.fgHex(),
          "a hovered link in the console should render the declared --sc-link-hover");
      assertTrue(!atRest.fgHex().equals(hovered.fgHex()),
          "a link in the console should change ink when it is hovered");
      assertTrue(hovered.ratio() >= TEXT_FLOOR, "a hovered link is below SC 1.4.3: " + hovered.describe());
    }
  }

  private static void assertEveryStateClearsTheFloor(Map<String, Reading> tab) {
    tab.forEach((state, reading) -> assertTrue(reading.ratio() >= TEXT_FLOOR,
        "the label of a tab (" + state + ") is below SC 1.4.3: " + reading.describe()));
  }

  /**
   * At rest, the selected tab must not be painted like the tab beside it. Which of the two colors
   * differs is the palette's business; that the pair differs is what tells a user which tab is
   * selected.
   */
  private static void assertSelectedTabIsMarked(Map<String, Reading> tab) {
    Reading selected = tab.get("selected, at rest");
    Reading other = tab.get("other, at rest");
    assertTrue(!(selected.fgHex().equals(other.fgHex()) && selected.bgHex().equals(other.bgHex())),
        "the selected tab is painted exactly like an unselected one (" + selected.describe()
            + "), so nothing shows which tab is selected");
  }

  /**
   * A selected tab is filled, and the fill does not change when it is pointed at or focused, so
   * the ink on it must not change either. This is the relationship the console's link rule broke.
   */
  private static void assertSelectedInkNeverChanges(Map<String, Reading> tab) {
    Reading atRest = tab.get("selected, at rest");
    for (String state : new String[] {"selected, hovered", "selected, focused", "selected, just chosen"}) {
      assertEquals(atRest.bgHex(), tab.get(state).bgHex(),
          "the fill of the selected tab should not change when it is " + state);
      assertEquals(atRest.fgHex(), tab.get(state).fgHex(),
          "the ink of the selected tab should not change when it is " + state
              + "; a rule from outside the tab strip is winning");
    }
  }

  private static void print(String where, Map<String, Reading> tab) {
    tab.forEach((state, reading) ->
        System.out.printf("  %-38s %-22s %s%n", where, state, reading.describe()));
  }

  // ---------------------------------------------------------------- measurement

  /** The text color of a tab's label and the color painted behind it. */
  private record Reading(int[] fg, int[] bg) {
    double ratio() {
      return contrast(fg, bg);
    }

    String fgHex() {
      return toHex(fg);
    }

    String bgHex() {
      return toHex(bg);
    }

    String describe() {
      return String.format(Locale.ROOT, "%s on %s = %.2f:1", fgHex(), bgHex(), ratio());
    }
  }

  /**
   * Renders a two-tab strip, one tab selected, and reads each tab at rest, hovered and focused,
   * plus the selected tab hovered and focused at once, which is how it is left by the click that
   * chose it.
   *
   */
  private Map<String, Reading> measure(String theme, ColorScheme system, String bodyClass) {
    try (Page page = open(theme, system, bodyClass)) {
      Map<String, Reading> readings = new LinkedHashMap<>();
      settle(page);
      readings.put("selected, at rest", read(page, "selected"));
      readings.put("other, at rest", read(page, "other"));
      for (String tab : new String[] {"selected", "other"}) {
        settle(page);
        page.hover("#" + tab);
        readings.put(tab + ", hovered", read(page, tab));
        settle(page);
        page.focus("#" + tab);
        readings.put(tab + ", focused", read(page, tab));
      }
      settle(page);
      page.focus("#selected");
      page.hover("#selected");
      readings.put("selected, just chosen", read(page, "selected"));
      return readings;
    }
  }

  /**
   * A page holding a two-tab strip and one ordinary link, styled by the three stylesheets.
   *
   * <p>The markup is the one the admin pages write: the selected tab is marked with
   * {@code is-active} on the list item, not with {@code aria-selected} on the link.
   *
   * <p>The strip fades between states over 0.35 seconds. The fade is switched off so that a read
   * straight after a state change returns the color the tab settles on, not a blend.
   */
  private Page open(String theme, ColorScheme system, String bodyClass) {
    Page page = browser.newPage(new Browser.NewPageOptions().setColorScheme(system));
    page.setContent("<html data-theme=\"" + theme + "\"><body class=\"" + bodyClass + "\">"
        + "<ul class=\"tabs\">"
        + "<li class=\"tabs-title is-active\"><a id=\"selected\" href=\"#\">30 Days</a></li>"
        + "<li class=\"tabs-title\"><a id=\"other\" href=\"#\">90 Days</a></li>"
        + "</ul>"
        + "<p><a id=\"link\" href=\"#\">An ordinary link</a></p>"
        + "<p id=\"elsewhere\">Elsewhere on the page</p>"
        + "</body></html>");
    for (File css : STYLESHEETS) {
      page.addStyleTag(new Page.AddStyleTagOptions().setPath(css.toPath()));
    }
    page.addStyleTag(new Page.AddStyleTagOptions().setContent(".tabs li a { transition: none !important; }"));
    return page;
  }

  /** Moves the pointer off the strip and drops the focus, so the next state starts from rest. */
  private static void settle(Page page) {
    page.hover("#elsewhere");
    page.evaluate("() => document.activeElement && document.activeElement.blur()");
  }

  /**
   * The label's color and its effective background. {@code getComputedStyle} reports a
   * transparent element as {@code rgba(0, 0, 0, 0)} rather than the color behind it, so the
   * background is taken from the first ancestor that paints one.
   */
  private static Reading read(Page page, String id) {
    String fg = (String) page.evaluate("id => getComputedStyle(document.getElementById(id)).color", id);
    String bg = (String) page.evaluate(
        """
        id => {
          for (let el = document.getElementById(id); el; el = el.parentElement) {
            const c = getComputedStyle(el).backgroundColor;
            const m = c.match(/rgba?\\(([^)]+)\\)/);
            if (m) {
              const parts = m[1].split(/[,\\s/]+/).filter(Boolean).map(Number);
              if (parts.length < 4 || parts[3] > 0) return c;
            }
          }
          return 'rgb(255, 255, 255)';
        }
        """, id);
    return new Reading(parseCssColor(fg), parseCssColor(bg));
  }

  // ---------------------------------------------------------------- color math

  /** Parses the {@code rgb(r, g, b)} / {@code rgba(r, g, b, a)} form getComputedStyle returns. */
  private static int[] parseCssColor(String value) {
    String inner = value.substring(value.indexOf('(') + 1, value.lastIndexOf(')'));
    String[] parts = inner.split("[,\\s/]+");
    return new int[] {
        (int) Math.round(Double.parseDouble(parts[0])),
        (int) Math.round(Double.parseDouble(parts[1])),
        (int) Math.round(Double.parseDouble(parts[2])),
    };
  }

  private static String toHex(int[] rgb) {
    return String.format(Locale.ROOT, "#%02x%02x%02x", rgb[0], rgb[1], rgb[2]);
  }

  /** WCAG relative luminance. */
  private static double luminance(int[] rgb) {
    double[] linear = new double[3];
    for (int i = 0; i < 3; i++) {
      double c = rgb[i] / 255.0;
      linear[i] = c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }
    return 0.2126 * linear[0] + 0.7152 * linear[1] + 0.0722 * linear[2];
  }

  private static double contrast(int[] fg, int[] bg) {
    double a = luminance(fg);
    double b = luminance(bg);
    double lighter = Math.max(a, b);
    double darker = Math.min(a, b);
    return (lighter + 0.05) / (darker + 0.05);
  }

  private static double round2(double value) {
    return Math.round(value * 100.0) / 100.0;
  }

  // ---------------------------------------------------------------- harness plumbing
  // Mirrors RenderedPlaceholderContrastTest; see CONTRIBUTING.md on the Node.js requirement.

  private static String resolveSystemNodePath() throws IOException, InterruptedException {
    String fromEnv = System.getenv("PLAYWRIGHT_NODEJS_PATH");
    if (fromEnv != null && !fromEnv.isBlank()) {
      return fromEnv;
    }
    Process which = new ProcessBuilder("which", "node").start();
    String output = new String(which.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
    if (which.waitFor() != 0 || output.isEmpty()) {
      throw new IllegalStateException(
          "No system Node.js found on PATH and PLAYWRIGHT_NODEJS_PATH is not set - see CONTRIBUTING.md.");
    }
    return output;
  }

  private static void installChromiumIfMissing(String nodePath) throws IOException, InterruptedException {
    String javaBin = System.getProperty("java.home") + File.separator + "bin" + File.separator + "java";
    Process process = new ProcessBuilder(javaBin, "-Dplaywright.nodejs.path=" + nodePath,
        "-cp", System.getProperty("java.class.path"),
        "com.microsoft.playwright.CLI", "install", "chromium")
        .inheritIO()
        .start();
    if (process.waitFor() != 0) {
      throw new IllegalStateException("Playwright chromium install failed");
    }
  }
}
