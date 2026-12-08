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

import com.simisinc.platform.application.maps.CountryCoordinatesCommand;
import com.simisinc.platform.domain.model.dashboard.LocationStats;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns ranked visit counts by place into what the Site Analytics page shows: each place's share
 * of the total, a cut-off with the remainder added up, and a point on the map for each country.
 *
 * @author elizabeth houser
 */
public class LocationStatsCommand {

  /**
   * Sets each row's share of all the visits in {@code ranked} and keeps the first
   * {@code recordLimit} rows. When rows are cut off they are added up into one closing row, so the
   * shares shown still account for every visit. A limit below 1 keeps every row.
   *
   * @param ranked places with their visit counts, most visits first; null is treated as empty
   * @return a new list; the rows in {@code ranked} have their percentage set
   */
  public static List<LocationStats> summarize(List<LocationStats> ranked, int recordLimit) {
    List<LocationStats> summary = new ArrayList<>();
    if (ranked == null || ranked.isEmpty()) {
      return summary;
    }
    long total = 0;
    for (LocationStats stats : ranked) {
      total += stats.getSessionCount();
    }
    long otherCount = 0;
    int otherPlaces = 0;
    for (LocationStats stats : ranked) {
      stats.setPercentage(percentageOf(stats.getSessionCount(), total));
      if (recordLimit < 1 || summary.size() < recordLimit) {
        summary.add(stats);
      } else {
        otherCount += stats.getSessionCount();
        ++otherPlaces;
      }
    }
    if (otherPlaces > 0) {
      LocationStats other = new LocationStats("All others (" + otherPlaces + ")", null, otherCount);
      other.setPercentage(percentageOf(otherCount, total));
      other.setOther(true);
      summary.add(other);
    }
    return summary;
  }

  /**
   * Gives each country its fixed point for the map and drops the ones that have none, such as a
   * code the lookup does not know. Those countries still appear in the Top Countries table.
   *
   * @param countries rows whose code is an ISO 3166-1 alpha-2 country code; null is treated as empty
   */
  public static List<LocationStats> withCoordinates(List<LocationStats> countries) {
    List<LocationStats> mapped = new ArrayList<>();
    if (countries == null) {
      return mapped;
    }
    for (LocationStats stats : countries) {
      double[] point = CountryCoordinatesCommand.find(stats.getCode());
      if (point != null) {
        stats.setCoordinates(point[0], point[1]);
        mapped.add(stats);
      }
    }
    return mapped;
  }

  /** A share of the total as a percentage rounded to one decimal place; 0 when there is no total. */
  static double percentageOf(long count, long total) {
    if (total <= 0) {
      return 0;
    }
    return Math.round((count * 1000.0) / total) / 10.0;
  }
}
