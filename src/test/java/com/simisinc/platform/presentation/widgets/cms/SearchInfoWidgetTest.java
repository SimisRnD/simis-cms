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

package com.simisinc.platform.presentation.widgets.cms;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import com.simisinc.platform.WidgetBase;
import com.simisinc.platform.application.admin.LoadSitePropertyCommand;
import com.simisinc.platform.domain.model.cms.WebSearch;
import com.simisinc.platform.infrastructure.persistence.cms.WebSearchRepository;

/**
 * The search page records what was searched for in web_searches, with the ip and the session id.
 * A visitor who sends Do Not Track or Global Privacy Control, on a site that honors them, must not
 * get that row -- the same request already gets no session row and no search_analytics row.
 *
 * <p>The site setting is stubbed rather than DoNotTrackCommand, so the real headers are what decide.
 *
 * @author elizabeth houser
 * @created 12/8/2026
 */
class SearchInfoWidgetTest extends WidgetBase {

  /** Runs the widget for a search, on a site that does or does not honor the signals */
  private void search(String query, boolean siteHonorsTheSignals, MockedStatic<LoadSitePropertyCommand> siteProperty) {
    siteProperty.when(() -> LoadSitePropertyCommand.loadByNameAsBoolean("analytics.honorDnt"))
        .thenReturn(siteHonorsTheSignals);
    addQueryParameter(widgetContext, "query", query);
    new SearchInfoWidget().execute(widgetContext);
  }

  @Test
  void aSearchIsRecordedWhenTheVisitorSendsNoSignal() {
    logout(widgetContext);

    try (MockedStatic<WebSearchRepository> repository = mockStatic(WebSearchRepository.class);
        MockedStatic<LoadSitePropertyCommand> siteProperty = mockStatic(LoadSitePropertyCommand.class)) {
      search("widgets", true, siteProperty);

      ArgumentCaptor<WebSearch> captor = ArgumentCaptor.forClass(WebSearch.class);
      repository.verify(() -> WebSearchRepository.save(captor.capture()));
      assertEquals("widgets", captor.getValue().getQuery());
    }
  }

  @Test
  void aSearchIsNotRecordedWhenDoNotTrackIsSent() {
    logout(widgetContext);
    when(request.getHeader("DNT")).thenReturn("1");

    try (MockedStatic<WebSearchRepository> repository = mockStatic(WebSearchRepository.class);
        MockedStatic<LoadSitePropertyCommand> siteProperty = mockStatic(LoadSitePropertyCommand.class)) {
      search("widgets", true, siteProperty);

      repository.verify(() -> WebSearchRepository.save(any()), never());
    }
  }

  @Test
  void aSearchIsNotRecordedWhenGlobalPrivacyControlIsSent() {
    logout(widgetContext);
    when(request.getHeader("Sec-GPC")).thenReturn("1");

    try (MockedStatic<WebSearchRepository> repository = mockStatic(WebSearchRepository.class);
        MockedStatic<LoadSitePropertyCommand> siteProperty = mockStatic(LoadSitePropertyCommand.class)) {
      search("widgets", true, siteProperty);

      repository.verify(() -> WebSearchRepository.save(any()), never());
    }
  }

  @Test
  void aSignedInVisitorWhoSendsTheSignalIsNotRecordedEither() {
    // WidgetBase signs in an ordinary user, who is recorded like any visitor -- and is owed the same
    when(request.getHeader("DNT")).thenReturn("1");

    try (MockedStatic<WebSearchRepository> repository = mockStatic(WebSearchRepository.class);
        MockedStatic<LoadSitePropertyCommand> siteProperty = mockStatic(LoadSitePropertyCommand.class)) {
      search("widgets", true, siteProperty);

      repository.verify(() -> WebSearchRepository.save(any()), never());
    }
  }

  @Test
  void theVisitorStillSeesTheirSearchWhenItIsNotRecorded() {
    // Only the record is skipped; the page shows what was searched for as it always has
    logout(widgetContext);
    when(request.getHeader("DNT")).thenReturn("1");

    try (MockedStatic<WebSearchRepository> repository = mockStatic(WebSearchRepository.class);
        MockedStatic<LoadSitePropertyCommand> siteProperty = mockStatic(LoadSitePropertyCommand.class)) {
      search("widgets", true, siteProperty);

      assertEquals("widgets", request.getAttribute("query"));
      assertEquals(SearchInfoWidget.JSP, widgetContext.getJsp());
    }
  }

  @Test
  void theSignalChangesNothingOnASiteThatDoesNotHonorIt() {
    // analytics.honorDnt is opt-in, and this recorder follows it like the others do
    logout(widgetContext);
    when(request.getHeader("DNT")).thenReturn("1");
    when(request.getHeader("Sec-GPC")).thenReturn("1");

    try (MockedStatic<WebSearchRepository> repository = mockStatic(WebSearchRepository.class);
        MockedStatic<LoadSitePropertyCommand> siteProperty = mockStatic(LoadSitePropertyCommand.class)) {
      search("widgets", false, siteProperty);

      repository.verify(() -> WebSearchRepository.save(any()));
    }
  }

  @Test
  void anEditorsOwnSearchIsStillNotRecorded() {
    for (String role : new String[] {ADMIN, CONTENT_MANAGER}) {
      login(widgetContext);
      setRoles(widgetContext, role);

      try (MockedStatic<WebSearchRepository> repository = mockStatic(WebSearchRepository.class);
          MockedStatic<LoadSitePropertyCommand> siteProperty = mockStatic(LoadSitePropertyCommand.class)) {
        search("widgets", true, siteProperty);

        repository.verify(() -> WebSearchRepository.save(any()), never());
      }
    }
  }

  @Test
  void aBlankSearchIsStillNotRecorded() {
    logout(widgetContext);

    try (MockedStatic<WebSearchRepository> repository = mockStatic(WebSearchRepository.class);
        MockedStatic<LoadSitePropertyCommand> siteProperty = mockStatic(LoadSitePropertyCommand.class)) {
      search("   ", true, siteProperty);

      repository.verify(() -> WebSearchRepository.save(any()), never());
    }
  }
}
