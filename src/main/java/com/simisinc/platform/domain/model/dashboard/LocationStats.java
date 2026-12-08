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

package com.simisinc.platform.domain.model.dashboard;

import com.simisinc.platform.domain.model.Entity;

/**
 * One row of a visits-by-place report: a country or a region, how many visits it had, and its
 * share of the visits the report covers. Backs the Top Countries and Top Regions tables and the
 * country map on the Site Analytics page.
 *
 * <p>The coordinates are a fixed point for the country (see CountryCoordinatesCommand), set only
 * for the map. They are never a visitor's location.
 *
 * @author elizabeth houser
 */
public class LocationStats extends Entity {

  private String label = null;
  private String code = null;
  private long sessionCount = 0;
  private double percentage = 0;
  private boolean other = false;
  private boolean mapped = false;
  private double latitude = 0;
  private double longitude = 0;

  public LocationStats() {
  }

  public LocationStats(String label, String code, long sessionCount) {
    this.label = label;
    this.code = code;
    this.sessionCount = sessionCount;
  }

  /** The country or region name as recorded with the visit. */
  public String getLabel() {
    return label;
  }

  public void setLabel(String label) {
    this.label = label;
  }

  /** The ISO code recorded with the visit (country or subdivision), when there is one. */
  public String getCode() {
    return code;
  }

  public void setCode(String code) {
    this.code = code;
  }

  public long getSessionCount() {
    return sessionCount;
  }

  public void setSessionCount(long sessionCount) {
    this.sessionCount = sessionCount;
  }

  /** Share of the report's visits, 0 to 100, rounded to one decimal place. */
  public double getPercentage() {
    return percentage;
  }

  public void setPercentage(double percentage) {
    this.percentage = percentage;
  }

  /** True for the closing row that adds up every place below the report's limit. */
  public boolean isOther() {
    return other;
  }

  public void setOther(boolean other) {
    this.other = other;
  }

  /** True when the country has a point to plot; false leaves it off the map but in the tables. */
  public boolean isMapped() {
    return mapped;
  }

  public double getLatitude() {
    return latitude;
  }

  public double getLongitude() {
    return longitude;
  }

  public void setCoordinates(double latitude, double longitude) {
    this.latitude = latitude;
    this.longitude = longitude;
    this.mapped = true;
  }
}
