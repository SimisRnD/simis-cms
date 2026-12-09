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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.PrintWriter;
import java.io.StringWriter;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import com.simisinc.platform.infrastructure.indexnow.IndexNowNotifier;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * The file search engines fetch to confirm an IndexNow submission came from this site.
 */
class IndexNowKeyServletTest {

  /** Requests the key file on a site whose configured key is the given value. */
  private String request(String configuredKey, HttpServletResponse response) throws Exception {
    StringWriter out = new StringWriter();
    when(response.getWriter()).thenReturn(new PrintWriter(out, true));
    try (MockedStatic<IndexNowNotifier> notifier = mockStatic(IndexNowNotifier.class)) {
      notifier.when(IndexNowNotifier::configuredKey).thenReturn(configuredKey);
      new IndexNowKeyServlet().doGet(mock(HttpServletRequest.class), response);
    }
    return out.toString();
  }

  @Test
  void theFileIsTheKeyAndNothingElse() throws Exception {
    HttpServletResponse response = mock(HttpServletResponse.class);
    String body = request("a1b2c3d4e5f6", response);
    // Search engines compare the body with the submitted key, so not even a trailing newline
    assertEquals("a1b2c3d4e5f6", body);
    verify(response).setStatus(HttpServletResponse.SC_OK);
    verify(response).setContentType("text/plain;charset=UTF-8");
  }

  @Test
  void withNoKeyThereIsNoFile() throws Exception {
    HttpServletResponse response = mock(HttpServletResponse.class);
    String body = request(null, response);
    assertEquals("", body);
    verify(response).setStatus(HttpServletResponse.SC_NOT_FOUND);
    verify(response, never()).setStatus(HttpServletResponse.SC_OK);
  }

  @Test
  void theMissingFileIsNotCachedSoSettingAKeyTakesEffectAtOnce() throws Exception {
    HttpServletResponse response = mock(HttpServletResponse.class);
    request(null, response);
    verify(response).setHeader("Cache-Control", "no-store");
  }
}
