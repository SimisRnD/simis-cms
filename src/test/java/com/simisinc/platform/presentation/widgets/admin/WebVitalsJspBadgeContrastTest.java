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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/**
 * The colored badges on the Web Vitals dashboard hold small text, so the text and background of each
 * one need a contrast ratio of at least 4.5 to 1 (WCAG 2.2 success criterion 1.4.3, level AA).
 *
 * <p>The green "good" badge had white text on #28a745, which is 3.13 to 1.
 *
 * @author SimIS Inc.
 */
class WebVitalsJspBadgeContrastTest {

  private static final Path DASHBOARD_JSP = Path.of("src/main/webapp/WEB-INF/jsp/admin/web-vitals.jsp");

  /** The floor for text smaller than 18pt, or 14pt bold. */
  private static final double SMALL_TEXT_FLOOR = 4.5;

  private static final Pattern JSP_COMMENT = Pattern.compile("<%--.*?--%>", Pattern.DOTALL);
  private static final Pattern STYLE_BLOCK = Pattern.compile("<style\\b[^>]*>(.*?)</style>", Pattern.DOTALL);
  private static final Pattern BADGE_RULE =
      Pattern.compile("\\.badge-([A-Za-z][\\w-]*)\\s*\\{([^}]*)}", Pattern.DOTALL);
  private static final Pattern BACKGROUND = Pattern.compile("background-color\\s*:\\s*([^;}]+)");
  // "color" on its own, not the tail of "background-color"
  private static final Pattern TEXT_COLOR = Pattern.compile("(?<![\\w-])color\\s*:\\s*([^;}]+)");
  private static final Pattern HEX_COLOR = Pattern.compile("#([0-9a-f]{3}|[0-9a-f]{6})");

  /** The ratings WebVitalsWidget gives a metric, which the page turns into "badge-" class names. */
  private static final List<String> METRIC_RATINGS = List.of("good", "needsWork", "poor", "unknown");

  /** Badge class name to its {text color, background color}, from the page's style blocks. */
  private static Map<String, String[]> badgeColors() throws IOException {
    assertTrue(Files.isRegularFile(DASHBOARD_JSP), "run from the project root: " + DASHBOARD_JSP.toAbsolutePath());
    String page = JSP_COMMENT.matcher(Files.readString(DASHBOARD_JSP, StandardCharsets.UTF_8)).replaceAll("");

    Map<String, String[]> colors = new LinkedHashMap<>();
    Matcher style = STYLE_BLOCK.matcher(page);
    while (style.find()) {
      Matcher rule = BADGE_RULE.matcher(style.group(1));
      while (rule.find()) {
        String name = rule.group(1);
        Matcher text = TEXT_COLOR.matcher(rule.group(2));
        Matcher background = BACKGROUND.matcher(rule.group(2));
        assertTrue(text.find(), ".badge-" + name + " sets no text color");
        assertTrue(background.find(), ".badge-" + name + " sets no background color");
        colors.put(name, new String[] {text.group(1).trim(), background.group(1).trim()});
      }
    }
    return colors;
  }

  /** Red, green and blue from 0 to 255 for the color forms the page uses. */
  private static int[] rgb(String color) {
    String value = color.toLowerCase();
    if ("white".equals(value)) {
      return new int[] {255, 255, 255};
    }
    if ("black".equals(value)) {
      return new int[] {0, 0, 0};
    }
    Matcher hex = HEX_COLOR.matcher(value);
    assertTrue(hex.matches(), "this test reads white, black and hex colors, not \"" + color + "\"");
    String digits = hex.group(1);
    if (digits.length() == 3) {
      digits = "" + digits.charAt(0) + digits.charAt(0) + digits.charAt(1) + digits.charAt(1) + digits.charAt(2)
          + digits.charAt(2);
    }
    return new int[] {
        Integer.parseInt(digits.substring(0, 2), 16),
        Integer.parseInt(digits.substring(2, 4), 16),
        Integer.parseInt(digits.substring(4, 6), 16)};
  }

  /** WCAG relative luminance, from 0 for black to 1 for white. */
  private static double luminance(String color) {
    int[] channels = rgb(color);
    double[] linear = new double[3];
    for (int i = 0; i < 3; i++) {
      double channel = channels[i] / 255.0;
      linear[i] = channel <= 0.04045 ? channel / 12.92 : Math.pow((channel + 0.055) / 1.055, 2.4);
    }
    return 0.2126 * linear[0] + 0.7152 * linear[1] + 0.0722 * linear[2];
  }

  /** WCAG contrast ratio, from 1 for two equal colors to 21 for black and white. */
  private static double contrast(String first, String second) {
    double lighter = Math.max(luminance(first), luminance(second));
    double darker = Math.min(luminance(first), luminance(second));
    return (lighter + 0.05) / (darker + 0.05);
  }

  @Test
  void theContrastMathMatchesPublishedRatios() {
    assertEquals(21.0, contrast("white", "black"), 0.001);
    assertEquals(1.0, contrast("#abc", "#aabbcc"), 0.001);
    // #767676 is the lightest gray that passes with white text
    assertEquals(4.54, contrast("#ffffff", "#767676"), 0.005);
    assertEquals(4.54, contrast("#767676", "#FFFFFF"), 0.005);
  }

  @Test
  void everyMetricRatingBadgeSetsItsOwnColors() throws IOException {
    Map<String, String[]> colors = badgeColors();
    for (String rating : METRIC_RATINGS) {
      assertTrue(colors.containsKey(rating), "badge-" + rating + " has no style rule; styled: " + colors.keySet());
    }
  }

  @Test
  void everyBadgeHasEnoughContrastForSmallText() throws IOException {
    Map<String, String[]> colors = badgeColors();
    assertTrue(colors.size() >= METRIC_RATINGS.size(), "expected the page to style its badges, found " + colors.keySet());

    for (Map.Entry<String, String[]> badge : colors.entrySet()) {
      String text = badge.getValue()[0];
      String background = badge.getValue()[1];
      double ratio = contrast(text, background);
      assertTrue(ratio >= SMALL_TEXT_FLOOR, String.format(
          ".badge-%s puts %s text on %s, a contrast ratio of %.2f to 1; small text needs %.1f to 1",
          badge.getKey(), text, background, ratio, SMALL_TEXT_FLOOR));
    }
  }
}
