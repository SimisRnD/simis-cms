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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.simisinc.platform.presentation.widgets.login.AccountValidationWidget;

/**
 * What a Core Web Vitals measurement is stored under: the page's path, and nothing a visitor or a
 * link put after it. See {@link WebVitalsApiController#storedPath(String)}.
 *
 * @author SimIS
 */
class WebVitalsStoredPathTest {

  @Test
  void aPlainPathIsKeptAsItIs() {
    assertEquals("/", WebVitalsApiController.storedPath("/"));
    assertEquals("/news/article", WebVitalsApiController.storedPath("/news/article"));
    assertEquals("/show/an-item", WebVitalsApiController.storedPath("  /show/an-item  "));
  }

  @Test
  void theQueryStringIsDropped() {
    assertEquals("/search", WebVitalsApiController.storedPath("/search?query=a+private+question"));
    assertEquals("/unsubscribe", WebVitalsApiController.storedPath("/unsubscribe?token=abc123"));
    assertEquals("/confirm-subscription", WebVitalsApiController.storedPath("/confirm-subscription?token=abc123"));
    assertEquals("/about-us", WebVitalsApiController.storedPath("/about-us?previewToken=abc123"));
    assertEquals("/", WebVitalsApiController.storedPath("/?email=someone@example.com"));
  }

  @Test
  void theFragmentIsDroppedWhicheverComesFirst() {
    assertEquals("/faq", WebVitalsApiController.storedPath("/faq#billing"));
    assertEquals("/faq", WebVitalsApiController.storedPath("/faq?topic=1#billing"));
    assertEquals("/faq", WebVitalsApiController.storedPath("/faq#billing?not-a-query"));
  }

  @Test
  void anAccountLinkIsStoredAsItsRouteWithoutTheToken() {
    assertEquals("/validate-account", WebVitalsApiController.storedPath("/validate-account/0a1b2c3d4e5f"));
    assertEquals("/validate-account", WebVitalsApiController.storedPath("/validate-account/0a1b2c3d4e5f?status=x"));
    assertEquals("/validate-account", WebVitalsApiController.storedPath("/validate-account?status=complete"));
    assertEquals("/validate-account", WebVitalsApiController.storedPath("/validate-account"));
  }

  @Test
  void aPageThatOnlySharesThePrefixIsNotCollapsed() {
    assertEquals("/validate-accounting/2026", WebVitalsApiController.storedPath("/validate-accounting/2026"));
  }

  @Test
  void theTokenRouteIsTheOneTheAccountLinksUse() {
    // EmailTask and UserDetailsWidget build account links as BASE_PATH + "/" + token. If that path
    // ever changes, this list has to follow it, or tokens start being stored again.
    assertTrue(WebVitalsApiController.TOKEN_ROUTES.contains(AccountValidationWidget.BASE_PATH));
    assertEquals("/validate-account", AccountValidationWidget.BASE_PATH);
  }

  @Test
  void aValueThatIsNotAPathOnThisSiteIsRefused() {
    assertNull(WebVitalsApiController.storedPath(null));
    assertNull(WebVitalsApiController.storedPath(""));
    assertNull(WebVitalsApiController.storedPath("   "));
    assertNull(WebVitalsApiController.storedPath("?only=a-query"));
    assertNull(WebVitalsApiController.storedPath("https://elsewhere.example/page"));
    assertNull(WebVitalsApiController.storedPath("news/article"));
  }
}
