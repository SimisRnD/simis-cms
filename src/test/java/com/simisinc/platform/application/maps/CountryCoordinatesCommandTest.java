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

package com.simisinc.platform.application.maps;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;

import org.junit.jupiter.api.Test;

/**
 * The fixed point per country that the analytics map draws each country's circle on.
 *
 * @author elizabeth houser
 */
class CountryCoordinatesCommandTest {

  @Test
  void findReturnsTheTablesPointForACountry() {
    // Paris and Tokyo, to two decimal places
    assertArrayEquals(new double[] {48.87, 2.33}, CountryCoordinatesCommand.find("FR"), 0.001);
    assertArrayEquals(new double[] {35.65, 139.74}, CountryCoordinatesCommand.find("JP"), 0.001);
  }

  @Test
  void findIgnoresCaseAndSurroundingSpace() {
    assertArrayEquals(CountryCoordinatesCommand.find("FR"), CountryCoordinatesCommand.find(" fr "), 0);
  }

  @Test
  void findReturnsNullForACodeItDoesNotKnow() {
    assertNull(CountryCoordinatesCommand.find(null));
    assertNull(CountryCoordinatesCommand.find(""));
    assertNull(CountryCoordinatesCommand.find("ZZ"));
    assertNull(CountryCoordinatesCommand.find("USA"), "three-letter codes are not in the table");
  }

  @Test
  void findReturnsACopySoACallerCannotChangeTheTable() {
    double[] point = CountryCoordinatesCommand.find("FR");
    point[0] = 0;
    point[1] = 0;

    assertArrayEquals(new double[] {48.87, 2.33}, CountryCoordinatesCommand.find("FR"), 0.001);
  }

  /**
   * The first zone.tab row for each of these is an outlying island or exclave, or one edge of a
   * very wide country, so the table names a different row. A regenerated table that dropped an
   * override would put, for example, Australia's circle on Lord Howe Island.
   */
  @Test
  void theSixOverriddenCountriesUseTheirNamedCity() {
    assertArrayEquals(new double[] {-33.87, 151.22}, CountryCoordinatesCommand.find("AU"), 0.001, "Sydney");
    assertArrayEquals(new double[] {-23.53, -46.62}, CountryCoordinatesCommand.find("BR"), 0.001, "Sao Paulo");
    assertArrayEquals(new double[] {49.88, -97.15}, CountryCoordinatesCommand.find("CA"), 0.001, "Winnipeg");
    assertArrayEquals(new double[] {55.76, 37.62}, CountryCoordinatesCommand.find("RU"), 0.001, "Moscow");
    assertArrayEquals(new double[] {50.43, 30.52}, CountryCoordinatesCommand.find("UA"), 0.001, "Kyiv");
    assertArrayEquals(new double[] {41.85, -87.65}, CountryCoordinatesCommand.find("US"), 0.001, "Chicago");
  }

  @Test
  void kosovoIsInTheTableAlthoughItHasNoIsoCode() {
    // MaxMind reports XK, which zone.tab does not carry
    assertNotNull(CountryCoordinatesCommand.find("XK"));
  }

  @Test
  void theTableCoversTheIsoCountriesWithPointsThatAreOnTheGlobe() {
    int found = 0;
    for (String countryIso : Locale.getISOCountries()) {
      double[] point = CountryCoordinatesCommand.find(countryIso);
      if (point == null) {
        continue;
      }
      ++found;
      assertEquals(2, point.length, countryIso);
      assertTrue(point[0] >= -90 && point[0] <= 90, countryIso + " latitude " + point[0]);
      assertTrue(point[1] >= -180 && point[1] <= 180, countryIso + " longitude " + point[1]);
      // (0, 0) is open ocean; a country there means its row lost its numbers
      assertTrue(point[0] != 0 || point[1] != 0, countryIso + " is at (0, 0)");
    }
    // zone.tab has no row for two uninhabited territories (BV, HM). A floor rather than an exact
    // count, so a JDK that adds a country code does not fail a build that changed nothing here.
    assertTrue(found >= 240, "only " + found + " ISO countries have a point");
    assertTrue(CountryCoordinatesCommand.size() >= found);
  }
}
