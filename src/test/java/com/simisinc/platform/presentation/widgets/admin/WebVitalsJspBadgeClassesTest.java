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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/**
 * Every badge on the Web Vitals dashboard gets its color from a rule in the page's own style block.
 *
 * <p>The Score column used three class names that no stylesheet defined, so every score fell back to
 * the default badge color and a score of 50 looked the same as a score of 100.
 *
 * @author SimIS Inc.
 */
class WebVitalsJspBadgeClassesTest {

  private static final Path DASHBOARD_JSP = Path.of("src/main/webapp/WEB-INF/jsp/admin/web-vitals.jsp");

  private static final Pattern JSP_COMMENT = Pattern.compile("<%--.*?--%>", Pattern.DOTALL);
  private static final Pattern STYLE_BLOCK = Pattern.compile("<style\\b[^>]*>(.*?)</style>", Pattern.DOTALL);
  private static final Pattern BADGE_RULE =
      Pattern.compile("\\.badge-([A-Za-z][\\w-]*)\\s*\\{([^}]*)}", Pattern.DOTALL);
  private static final Pattern BACKGROUND = Pattern.compile("background-color\\s*:\\s*([^;]+);");
  private static final Pattern CLASS_ATTRIBUTE = Pattern.compile("\\bclass=\"([^\"]*)\"");
  // A name written out in the markup; "badge-${summary.lcpStatus}" is filled in by the widget instead
  private static final Pattern LITERAL_BADGE_CLASS = Pattern.compile("(?<![\\w-])badge-([A-Za-z][\\w-]*)");
  private static final Pattern TABLE_CELL = Pattern.compile("<td\\b[^>]*>(.*?)</td>", Pattern.DOTALL);

  /** The ratings WebVitalsWidget gives a metric, which the page turns into "badge-" class names. */
  private static final List<String> METRIC_RATINGS = List.of("good", "needsWork", "poor", "unknown");

  private static String dashboard() throws IOException {
    assertTrue(Files.isRegularFile(DASHBOARD_JSP), "run from the project root: " + DASHBOARD_JSP.toAbsolutePath());
    return JSP_COMMENT.matcher(Files.readString(DASHBOARD_JSP, StandardCharsets.UTF_8)).replaceAll("");
  }

  /** Badge class name to its background color, from the page's style blocks. */
  private static Map<String, String> badgeColors(String page) {
    Map<String, String> colors = new LinkedHashMap<>();
    Matcher style = STYLE_BLOCK.matcher(page);
    while (style.find()) {
      Matcher rule = BADGE_RULE.matcher(style.group(1));
      while (rule.find()) {
        Matcher background = BACKGROUND.matcher(rule.group(2));
        assertTrue(background.find(), ".badge-" + rule.group(1) + " sets no background color");
        colors.put(rule.group(1), background.group(1).trim().toLowerCase());
      }
    }
    return colors;
  }

  private static Set<String> literalBadgeClasses(String markup) {
    Set<String> names = new LinkedHashSet<>();
    Matcher attribute = CLASS_ATTRIBUTE.matcher(markup);
    while (attribute.find()) {
      Matcher badge = LITERAL_BADGE_CLASS.matcher(attribute.group(1));
      while (badge.find()) {
        names.add(badge.group(1));
      }
    }
    return names;
  }

  @Test
  void everyBadgeClassWrittenInThePageHasAStyleRule() throws IOException {
    String page = dashboard();
    Set<String> used = literalBadgeClasses(page);
    assertTrue(used.size() >= 3, "expected the page to name badge classes, found " + used);

    Set<String> styled = badgeColors(page).keySet();
    for (String name : used) {
      assertTrue(styled.contains(name), "badge-" + name + " is used in the page but has no style rule; styled: " + styled);
    }
  }

  @Test
  void everyMetricRatingHasAStyleRule() throws IOException {
    Set<String> styled = badgeColors(dashboard()).keySet();
    for (String rating : METRIC_RATINGS) {
      assertTrue(styled.contains(rating), "badge-" + rating + " has no style rule; styled: " + styled);
    }
  }

  @Test
  void theThreeScoreStatesHaveThreeDifferentColors() throws IOException {
    String page = dashboard();
    String scoreCell = null;
    Matcher cell = TABLE_CELL.matcher(page);
    while (cell.find()) {
      if (cell.group(1).contains("summary.overallScore")) {
        scoreCell = cell.group(1);
        break;
      }
    }
    assertTrue(scoreCell != null, "no table cell shows summary.overallScore");

    Set<String> scoreClasses = literalBadgeClasses(scoreCell);
    assertEquals(3, scoreClasses.size(), "the score cell should name one badge class per state: " + scoreClasses);

    Map<String, String> colors = badgeColors(page);
    Set<String> scoreColors = new LinkedHashSet<>();
    for (String name : scoreClasses) {
      assertTrue(colors.containsKey(name), "badge-" + name + " has no style rule");
      scoreColors.add(colors.get(name));
    }
    assertEquals(3, scoreColors.size(), "each score state needs its own color, found " + scoreColors);
  }
}
