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

package com.simisinc.platform.infrastructure.cache;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * What {@link WebVitalsCollector} believes of a value an anonymous client reported.
 *
 * @author SimIS
 */
class WebVitalsCollectorValidationTest {

  @Test
  void ordinaryMeasurementsAreBelieved() {
    assertTrue(WebVitalsCollector.isPlausible("LCP", 2200));
    assertTrue(WebVitalsCollector.isPlausible("INP", 0));
    assertTrue(WebVitalsCollector.isPlausible("TTFB", WebVitalsCollector.MAX_TIMING_MS));
    assertTrue(WebVitalsCollector.isPlausible("CLS", 0.08));
    assertTrue(WebVitalsCollector.isPlausible("CLS", WebVitalsCollector.MAX_LAYOUT_SHIFT));
  }

  @Test
  void aValueBeyondWhatABrowserReportsIsNot() {
    assertFalse(WebVitalsCollector.isPlausible("LCP", WebVitalsCollector.MAX_TIMING_MS + 1));
    assertFalse(WebVitalsCollector.isPlausible("FCP", 99_999_999_999d), "this would overflow the column");
    assertFalse(WebVitalsCollector.isPlausible("CLS", 5000), "a timing-sized number is not a layout shift");
  }

  @Test
  void aValueThatIsNotAMeasurementIsNot() {
    assertFalse(WebVitalsCollector.isPlausible("LCP", -1));
    assertFalse(WebVitalsCollector.isPlausible("LCP", Double.NaN));
    assertFalse(WebVitalsCollector.isPlausible("LCP", Double.POSITIVE_INFINITY));
  }

  @Test
  void onlyTheThreeRatingsTheCollectorAssignsAreKept() {
    assertEquals("good", WebVitalsCollector.knownRating("good"));
    assertEquals("needs-improvement", WebVitalsCollector.knownRating("needs-improvement"));
    assertEquals("poor", WebVitalsCollector.knownRating("poor"));
    assertNull(WebVitalsCollector.knownRating("Good"));
    assertNull(WebVitalsCollector.knownRating("excellent"));
    assertNull(WebVitalsCollector.knownRating(""));
    assertNull(WebVitalsCollector.knownRating(null));
  }
}
