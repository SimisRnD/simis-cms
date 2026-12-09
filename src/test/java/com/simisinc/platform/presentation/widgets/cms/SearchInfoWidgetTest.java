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

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import com.simisinc.platform.WidgetBase;
import com.simisinc.platform.application.admin.LoadSitePropertyCommand;
import com.simisinc.platform.application.cms.LoadBotUserAgentListCommand;
import com.simisinc.platform.domain.model.cms.WebSearch;
import com.simisinc.platform.infrastructure.persistence.cms.WebSearchRepository;

/**
 * The search page records what was searched for in web_searches, with the ip and the session id.
 * A visitor who sends Do Not Track or Global Privacy Control, on a site that honors them, must not
 * get that row -- the same request already gets no session row and no search_analytics row.
 *
 * <p>The site setting is stubbed rather than DoNotTrackCommand, so the real headers are what decide.
 *
 * <p>Whose searches are recorded is SearchAnalyticsCommand.shouldRecord's answer, shared with
 * search_analytics, and it is left unstubbed here so that this widget is shown to follow it: a
 * listed bot, and a request that did not come from a page of this site, get no row either.
 *
 * @author elizabeth houser
 * @created 12/8/2026
 */
class SearchInfoWidgetTest extends WidgetBase {

  private MockedStatic<LoadBotUserAgentListCommand> botList;

  /** Every test starts from a visitor's own search: a browser, on a page of this site */
  @BeforeEach
  void aVisitorSearchingFromAPageOfThisSite() {
    when(request.getHeader("User-Agent")).thenReturn(
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36");
    when(request.getServerName()).thenReturn("example.com");
    when(request.getHeader("Referer")).thenReturn("https://example.com/solutions");
    botList = mockStatic(LoadBotUserAgentListCommand.class);
    botList.when(LoadBotUserAgentListCommand::retrieveCachedUserAgentList).thenReturn(List.of("Googlebot"));
  }

  @AfterEach
  void releaseTheBotList() {
    botList.close();
  }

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
  void aListedBotsSearchIsNotRecorded() {
    logout(widgetContext);
    when(request.getHeader("User-Agent"))
        .thenReturn("Mozilla/5.0 (compatible; Googlebot/2.1; +http://www.google.com/bot.html)");

    try (MockedStatic<WebSearchRepository> repository = mockStatic(WebSearchRepository.class);
        MockedStatic<LoadSitePropertyCommand> siteProperty = mockStatic(LoadSitePropertyCommand.class)) {
      search("widgets", true, siteProperty);

      repository.verify(() -> WebSearchRepository.save(any()), never());
    }
  }

  @Test
  void aSearchThatDidNotComeFromAPageOfThisSiteIsNotRecorded() {
    logout(widgetContext);

    try (MockedStatic<WebSearchRepository> repository = mockStatic(WebSearchRepository.class);
        MockedStatic<LoadSitePropertyCommand> siteProperty = mockStatic(LoadSitePropertyCommand.class)) {
      // requested directly, and arriving from somewhere else
      for (String referer : new String[] {null, "https://search.example.net/results?q=widgets"}) {
        when(request.getHeader("Referer")).thenReturn(referer);
        search("widgets", true, siteProperty);
      }

      repository.verify(() -> WebSearchRepository.save(any()), never());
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
