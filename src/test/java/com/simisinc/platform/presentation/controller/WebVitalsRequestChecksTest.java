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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.io.StringReader;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.simisinc.platform.application.admin.LoadSitePropertyCommand;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;

/**
 * The checks {@link WebVitalsApiController} makes on an anonymous post before it stores anything.
 * These need no database; the stored result of each is covered in WebVitalsApiControllerTest.
 *
 * @author SimIS
 */
class WebVitalsRequestChecksTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  private static JsonNode json(String value) throws Exception {
    return JSON.readTree(value);
  }

  @Test
  void aBodyUpToTheLimitIsReadWhole() throws Exception {
    String atLimit = "x".repeat(WebVitalsApiController.MAX_BODY_CHARS);
    assertEquals(atLimit, WebVitalsApiController.readBody(new StringReader(atLimit)));
    assertEquals("", WebVitalsApiController.readBody(new StringReader("")));
  }

  @Test
  void aBodyOverTheLimitIsRefused() throws Exception {
    String overLimit = "x".repeat(WebVitalsApiController.MAX_BODY_CHARS + 1);
    assertNull(WebVitalsApiController.readBody(new StringReader(overLimit)));
    assertNull(WebVitalsApiController.readBody(new StringReader("x".repeat(1_000_000))));
  }

  @Test
  void aWindowWidthIsKeptOnlyWhenARealWindowCouldHaveIt() throws Exception {
    assertEquals(1024, WebVitalsApiController.plausibleViewportWidth(json("1024")));
    assertEquals(32767, WebVitalsApiController.plausibleViewportWidth(json("32767")));
    assertNull(WebVitalsApiController.plausibleViewportWidth(json("32768")), "past what the column holds");
    assertNull(WebVitalsApiController.plausibleViewportWidth(json("0")));
    assertNull(WebVitalsApiController.plausibleViewportWidth(json("-5")));
    assertNull(WebVitalsApiController.plausibleViewportWidth(json("1024.5")));
    assertNull(WebVitalsApiController.plausibleViewportWidth(json("99999999999999")));
    assertNull(WebVitalsApiController.plausibleViewportWidth(json("\"1024\"")));
    assertNull(WebVitalsApiController.plausibleViewportWidth(json("null")));
    assertNull(WebVitalsApiController.plausibleViewportWidth(null));
  }

  @Test
  void aConnectionTypeIsKeptOnlyWhenItIsOneABrowserReports() throws Exception {
    for (String known : new String[] {"slow-2g", "2g", "3g", "4g"}) {
      assertEquals(known, WebVitalsApiController.knownConnectionType(json("\"" + known + "\"")));
    }
    assertNull(WebVitalsApiController.knownConnectionType(json("\"5g\"")));
    assertNull(WebVitalsApiController.knownConnectionType(json("\"a-very-long-made-up-connection-type\"")));
    assertNull(WebVitalsApiController.knownConnectionType(json("4")));
    assertNull(WebVitalsApiController.knownConnectionType(json("null")));
    assertNull(WebVitalsApiController.knownConnectionType(null));
  }

  @Test
  void aRequestIsFromThisSiteUnlessTheBrowserSaysOtherwise() {
    HttpServletRequest request = mock(HttpServletRequest.class);
    assertTrue(WebVitalsApiController.isFromThisSite(request), "older browsers send no Sec-Fetch-Site");

    when(request.getHeader("Sec-Fetch-Site")).thenReturn("same-origin");
    assertTrue(WebVitalsApiController.isFromThisSite(request));

    for (String elsewhere : new String[] {"cross-site", "same-site", "none"}) {
      when(request.getHeader("Sec-Fetch-Site")).thenReturn(elsewhere);
      assertFalse(WebVitalsApiController.isFromThisSite(request), elsewhere);
    }
  }

  @Test
  void analyticsIsAllowedWhenNeitherPrivacySettingIsOn() {
    try (MockedStatic<LoadSitePropertyCommand> settings = mockStatic(LoadSitePropertyCommand.class)) {
      HttpServletRequest request = mock(HttpServletRequest.class);
      when(request.getHeader("DNT")).thenReturn("1");
      assertTrue(WebVitalsApiController.isAnalyticsAllowed(request),
          "a Do Not Track header changes nothing on a site that has not chosen to honor it");
    }
  }

  @Test
  void doNotTrackAndGlobalPrivacyControlAreHonoredWhenTheSettingIsOn() {
    try (MockedStatic<LoadSitePropertyCommand> settings = mockStatic(LoadSitePropertyCommand.class)) {
      settings.when(() -> LoadSitePropertyCommand.loadByName("analytics.honorDnt")).thenReturn("true");

      HttpServletRequest neither = mock(HttpServletRequest.class);
      assertTrue(WebVitalsApiController.isAnalyticsAllowed(neither));

      HttpServletRequest dnt = mock(HttpServletRequest.class);
      when(dnt.getHeader("DNT")).thenReturn("1");
      assertFalse(WebVitalsApiController.isAnalyticsAllowed(dnt));

      HttpServletRequest gpc = mock(HttpServletRequest.class);
      when(gpc.getHeader("Sec-GPC")).thenReturn("1");
      assertFalse(WebVitalsApiController.isAnalyticsAllowed(gpc));
    }
  }

  @Test
  void whereConsentIsRequiredOnlyAnAcceptedCookieAllowsAnalytics() {
    try (MockedStatic<LoadSitePropertyCommand> settings = mockStatic(LoadSitePropertyCommand.class)) {
      settings.when(() -> LoadSitePropertyCommand.loadByName("analytics.consentRequired")).thenReturn("true");

      HttpServletRequest noCookies = mock(HttpServletRequest.class);
      assertFalse(WebVitalsApiController.isAnalyticsAllowed(noCookies));

      HttpServletRequest otherCookies = mock(HttpServletRequest.class);
      when(otherCookies.getCookies()).thenReturn(new Cookie[] {new Cookie("theme", "dark")});
      assertFalse(WebVitalsApiController.isAnalyticsAllowed(otherCookies));

      HttpServletRequest declined = mock(HttpServletRequest.class);
      when(declined.getCookies()).thenReturn(new Cookie[] {new Cookie("analytics-consent", "declined")});
      assertFalse(WebVitalsApiController.isAnalyticsAllowed(declined));

      HttpServletRequest accepted = mock(HttpServletRequest.class);
      when(accepted.getCookies()).thenReturn(
          new Cookie[] {new Cookie("theme", "dark"), new Cookie("analytics-consent", "accepted")});
      assertTrue(WebVitalsApiController.isAnalyticsAllowed(accepted));
    }
  }
}
