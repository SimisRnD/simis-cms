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

package com.simisinc.platform.application.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.simisinc.platform.domain.model.dashboard.LocationStats;

/**
 * The share, cut-off and map-point rules behind the Top Countries and Top Regions tables and the
 * country map on the Site Analytics page.
 *
 * @author elizabeth houser
 */
class LocationStatsCommandTest {

  private static List<LocationStats> ranked(Object... labelCodeCount) {
    List<LocationStats> list = new ArrayList<>();
    for (int i = 0; i < labelCodeCount.length; i += 3) {
      list.add(new LocationStats((String) labelCodeCount[i], (String) labelCodeCount[i + 1],
          ((Number) labelCodeCount[i + 2]).longValue()));
    }
    return list;
  }

  @Test
  void summarizeSetsEachRowsShareOfAllTheVisits() {
    List<LocationStats> summary = LocationStatsCommand.summarize(
        ranked("United States", "US", 60, "Canada", "CA", 30, "France", "FR", 10), 10);

    assertEquals(3, summary.size());
    assertEquals("United States", summary.get(0).getLabel());
    assertEquals(60.0, summary.get(0).getPercentage());
    assertEquals(30.0, summary.get(1).getPercentage());
    assertEquals(10.0, summary.get(2).getPercentage());
    assertFalse(summary.get(2).isOther(), "nothing was cut off, so there is no closing row");
  }

  @Test
  void summarizeRoundsSharesToOneDecimalPlace() {
    List<LocationStats> summary = LocationStatsCommand.summarize(
        ranked("A", "AA", 2, "B", "BB", 1), 10);

    assertEquals(66.7, summary.get(0).getPercentage());
    assertEquals(33.3, summary.get(1).getPercentage());
  }

  @Test
  void summarizeAddsUpEverythingBelowTheLimitIntoOneClosingRow() {
    List<LocationStats> summary = LocationStatsCommand.summarize(
        ranked("United States", "US", 70, "Canada", "CA", 15, "France", "FR", 10, "Japan", "JP", 4, "Chile", "CL", 1), 2);

    assertEquals(3, summary.size(), "the two rows kept, then the closing row");
    assertEquals("Canada", summary.get(1).getLabel());
    LocationStats other = summary.get(2);
    assertTrue(other.isOther());
    assertEquals("All others (3)", other.getLabel());
    assertNull(other.getCode());
    assertEquals(15, other.getSessionCount());
    assertEquals(15.0, other.getPercentage());
    // The shares are of every visit, not just the rows kept, so with the closing row they still
    // account for the whole
    assertEquals(100.0, summary.stream().mapToDouble(LocationStats::getPercentage).sum(), 0.05);
  }

  @Test
  void summarizeAddsNoClosingRowWhenTheRowsExactlyFillTheLimit() {
    List<LocationStats> summary = LocationStatsCommand.summarize(
        ranked("United States", "US", 3, "Canada", "CA", 1), 2);

    assertEquals(2, summary.size());
    assertFalse(summary.get(1).isOther());
  }

  @Test
  void summarizeKeepsEveryRowWhenTheLimitIsBelowOne() {
    List<LocationStats> all = ranked("A", "AA", 5, "B", "BB", 3, "C", "CC", 2);

    assertEquals(3, LocationStatsCommand.summarize(all, 0).size());
    assertEquals(3, LocationStatsCommand.summarize(all, -1).size());
  }

  @Test
  void summarizeTreatsNullAndEmptyAsNoRows() {
    assertTrue(LocationStatsCommand.summarize(null, 10).isEmpty());
    assertTrue(LocationStatsCommand.summarize(new ArrayList<>(), 10).isEmpty());
  }

  @Test
  void percentageOfIsZeroWhenThereIsNoTotal() {
    assertEquals(0.0, LocationStatsCommand.percentageOf(0, 0));
    assertEquals(0.0, LocationStatsCommand.percentageOf(5, 0));
  }

  @Test
  void withCoordinatesGivesAKnownCountryItsFixedPoint() {
    List<LocationStats> mapped = LocationStatsCommand.withCoordinates(ranked("France", "FR", 10));

    assertEquals(1, mapped.size());
    assertTrue(mapped.get(0).isMapped());
    // Paris
    assertEquals(48.87, mapped.get(0).getLatitude(), 0.01);
    assertEquals(2.33, mapped.get(0).getLongitude(), 0.01);
  }

  @Test
  void withCoordinatesLeavesOutACountryItCannotPlace() {
    List<LocationStats> countries = ranked("France", "FR", 10, "Nowhere", "ZZ", 4, "No code", null, 2);

    List<LocationStats> mapped = LocationStatsCommand.withCoordinates(countries);

    // Dropped rather than plotted at (0, 0), which is a point in the Gulf of Guinea
    assertEquals(1, mapped.size());
    assertSame(countries.get(0), mapped.get(0));
    assertFalse(countries.get(1).isMapped());
  }

  @Test
  void withCoordinatesTreatsNullAsNoRows() {
    assertTrue(LocationStatsCommand.withCoordinates(null).isEmpty());
  }
}
