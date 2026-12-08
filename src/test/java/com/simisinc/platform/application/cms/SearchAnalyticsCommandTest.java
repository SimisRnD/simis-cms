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

package com.simisinc.platform.application.cms;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import com.simisinc.platform.WidgetBase;
import com.simisinc.platform.application.DoNotTrackCommand;
import com.simisinc.platform.application.admin.LoadSitePropertyCommand;
import com.simisinc.platform.domain.model.cms.SearchAnalytics;
import com.simisinc.platform.infrastructure.persistence.cms.SearchAnalyticsRepository;

/**
 * @author SimIS
 * @created 7/29/2026
 */
class SearchAnalyticsCommandTest extends WidgetBase {

  private static final String A_BROWSER =
      "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

  private MockedStatic<LoadBotUserAgentListCommand> botList;

  /**
   * Every test starts from a visitor's own search: a browser that is not a listed bot, refining a
   * search on the results page of this site. Each test then changes the one thing it is about.
   */
  @BeforeEach
  void aVisitorSearchingFromAPageOfThisSite() {
    when(request.getHeader("User-Agent")).thenReturn(A_BROWSER);
    when(request.getServerName()).thenReturn("example.com");
    when(request.getHeader("Referer")).thenReturn("https://example.com/example/path");
    botList = mockStatic(LoadBotUserAgentListCommand.class);
    botList.when(LoadBotUserAgentListCommand::retrieveCachedUserAgentList)
        .thenReturn(List.of("Googlebot", "python-requests"));
  }

  @AfterEach
  void releaseTheBotList() {
    botList.close();
  }

  @Test
  void recordSavesANormalizedEvent() {
    try (MockedStatic<SearchAnalyticsRepository> repository = mockStatic(SearchAnalyticsRepository.class);
        MockedStatic<DoNotTrackCommand> dnt = mockStatic(DoNotTrackCommand.class)) {
      dnt.when(() -> DoNotTrackCommand.isDoNotTrack(any(), any())).thenReturn(false);

      SearchAnalyticsCommand.record(widgetContext, "  Widgets  ", "pages", 3);

      ArgumentCaptor<SearchAnalytics> captor = ArgumentCaptor.forClass(SearchAnalytics.class);
      repository.verify(() -> SearchAnalyticsRepository.save(captor.capture()));
      SearchAnalytics saved = captor.getValue();
      assertEqualsAll(saved, "widgets", "pages", 3, "/example/path");
    }
  }

  @Test
  void recordDoesNothingForABlankQuery() {
    try (MockedStatic<SearchAnalyticsRepository> repository = mockStatic(SearchAnalyticsRepository.class)) {
      SearchAnalyticsCommand.record(widgetContext, null, "pages", 3);
      SearchAnalyticsCommand.record(widgetContext, "", "pages", 3);
      SearchAnalyticsCommand.record(widgetContext, "   ", "pages", 3);

      repository.verify(() -> SearchAnalyticsRepository.save(any()), never());
    }
  }

  @Test
  void recordSkipsALoggedInAdmin() {
    setRoles(widgetContext, ADMIN);

    try (MockedStatic<SearchAnalyticsRepository> repository = mockStatic(SearchAnalyticsRepository.class)) {
      SearchAnalyticsCommand.record(widgetContext, "widgets", "pages", 3);

      repository.verify(() -> SearchAnalyticsRepository.save(any()), never());
    }
  }

  @Test
  void recordSkipsALoggedInContentManager() {
    setRoles(widgetContext, CONTENT_MANAGER);

    try (MockedStatic<SearchAnalyticsRepository> repository = mockStatic(SearchAnalyticsRepository.class)) {
      SearchAnalyticsCommand.record(widgetContext, "widgets", "pages", 3);

      repository.verify(() -> SearchAnalyticsRepository.save(any()), never());
    }
  }

  @Test
  void recordDoesNotSkipAnAnonymousSearcher() {
    logout(widgetContext);

    try (MockedStatic<SearchAnalyticsRepository> repository = mockStatic(SearchAnalyticsRepository.class);
        MockedStatic<DoNotTrackCommand> dnt = mockStatic(DoNotTrackCommand.class)) {
      dnt.when(() -> DoNotTrackCommand.isDoNotTrack(any(), any())).thenReturn(false);

      SearchAnalyticsCommand.record(widgetContext, "widgets", "pages", 3);

      repository.verify(() -> SearchAnalyticsRepository.save(any()), times(1));
    }
  }

  @Test
  void recordSkipsWhenDoNotTrackIsSignaled() {
    try (MockedStatic<SearchAnalyticsRepository> repository = mockStatic(SearchAnalyticsRepository.class);
        MockedStatic<DoNotTrackCommand> dnt = mockStatic(DoNotTrackCommand.class)) {
      dnt.when(() -> DoNotTrackCommand.isDoNotTrack(any(), any())).thenReturn(true);

      SearchAnalyticsCommand.record(widgetContext, "widgets", "pages", 3);

      repository.verify(() -> SearchAnalyticsRepository.save(any()), never());
    }
  }

  @Test
  void recordSkipsAListedBot() {
    try (MockedStatic<SearchAnalyticsRepository> repository = mockStatic(SearchAnalyticsRepository.class);
        MockedStatic<DoNotTrackCommand> dnt = mockStatic(DoNotTrackCommand.class)) {
      dnt.when(() -> DoNotTrackCommand.isDoNotTrack(any(), any())).thenReturn(false);

      when(request.getHeader("User-Agent"))
          .thenReturn("Mozilla/5.0 (compatible; Googlebot/2.1; +http://www.google.com/bot.html)");
      SearchAnalyticsCommand.record(widgetContext, "widgets", "pages", 3);

      when(request.getHeader("User-Agent")).thenReturn("python-requests/2.32.3");
      SearchAnalyticsCommand.record(widgetContext, "widgets", "pages", 3);

      repository.verify(() -> SearchAnalyticsRepository.save(any()), never());
    }
  }

  @Test
  void recordSkipsARequestThatNamesNoBrowserAtAll() {
    // Session, page hit and download tracking all read a missing user agent as a bot
    try (MockedStatic<SearchAnalyticsRepository> repository = mockStatic(SearchAnalyticsRepository.class);
        MockedStatic<DoNotTrackCommand> dnt = mockStatic(DoNotTrackCommand.class)) {
      dnt.when(() -> DoNotTrackCommand.isDoNotTrack(any(), any())).thenReturn(false);

      when(request.getHeader("User-Agent")).thenReturn(null);
      SearchAnalyticsCommand.record(widgetContext, "widgets", "pages", 3);

      when(request.getHeader("User-Agent")).thenReturn("  ");
      SearchAnalyticsCommand.record(widgetContext, "widgets", "pages", 3);

      repository.verify(() -> SearchAnalyticsRepository.save(any()), never());
    }
  }

  @Test
  void recordSkipsASearchThatDidNotComeFromAPageOfThisSite() {
    // The search box is a form on the site's own pages, so a visitor's search arrives with a
    // Referer naming this site. A request made straight at the search address has none, or
    // another site's -- a crawler revisiting a URL, a script trying values.
    try (MockedStatic<SearchAnalyticsRepository> repository = mockStatic(SearchAnalyticsRepository.class);
        MockedStatic<DoNotTrackCommand> dnt = mockStatic(DoNotTrackCommand.class);
        MockedStatic<LoadSitePropertyCommand> siteProperty = mockStatic(LoadSitePropertyCommand.class)) {
      dnt.when(() -> DoNotTrackCommand.isDoNotTrack(any(), any())).thenReturn(false);
      siteProperty.when(() -> LoadSitePropertyCommand.loadByName("site.url")).thenReturn(null);

      for (String referer : new String[] {null, "", "   ", "https://search.example.net/results?q=widgets",
          "https://example.com.evil.example.net/search", "http://  not a uri", "/search"}) {
        when(request.getHeader("Referer")).thenReturn(referer);
        SearchAnalyticsCommand.record(widgetContext, "widgets", "pages", 3);
      }

      repository.verify(() -> SearchAnalyticsRepository.save(any()), never());
    }
  }

  @Test
  void recordKeepsASearchFromThisSiteWhenTheServerNameIsTheOrigins() {
    // Behind a proxy that forwards a fixed origin host, "this site" is the host site.url names.
    // Without that, every visitor's search would look off-site and nothing would be recorded.
    when(request.getServerName()).thenReturn("origin.example.org");
    when(request.getHeader("Referer")).thenReturn("https://www.example.com/solutions");

    try (MockedStatic<SearchAnalyticsRepository> repository = mockStatic(SearchAnalyticsRepository.class);
        MockedStatic<DoNotTrackCommand> dnt = mockStatic(DoNotTrackCommand.class);
        MockedStatic<LoadSitePropertyCommand> siteProperty = mockStatic(LoadSitePropertyCommand.class)) {
      dnt.when(() -> DoNotTrackCommand.isDoNotTrack(any(), any())).thenReturn(false);
      siteProperty.when(() -> LoadSitePropertyCommand.loadByName("site.url")).thenReturn("https://www.example.com");

      SearchAnalyticsCommand.record(widgetContext, "widgets", "pages", 3);

      ArgumentCaptor<SearchAnalytics> captor = ArgumentCaptor.forClass(SearchAnalytics.class);
      repository.verify(() -> SearchAnalyticsRepository.save(captor.capture()));
      assertEqualsAll(captor.getValue(), "widgets", "pages", 3, "/solutions");
    }
  }

  @Test
  void recordKeepsANumberTypedIntoTheSearchBox() {
    // Nothing is decided from what a term looks like. A year or a part number is a real search
    // when a visitor typed it, and it is who sent it, not its shape, that keeps the rest out.
    try (MockedStatic<SearchAnalyticsRepository> repository = mockStatic(SearchAnalyticsRepository.class);
        MockedStatic<DoNotTrackCommand> dnt = mockStatic(DoNotTrackCommand.class)) {
      dnt.when(() -> DoNotTrackCommand.isDoNotTrack(any(), any())).thenReturn(false);

      SearchAnalyticsCommand.record(widgetContext, "2025", "pages", 0);

      ArgumentCaptor<SearchAnalytics> captor = ArgumentCaptor.forClass(SearchAnalytics.class);
      repository.verify(() -> SearchAnalyticsRepository.save(captor.capture()));
      assertEqualsAll(captor.getValue(), "2025", "pages", 0, "/example/path");
    }
  }

  @Test
  void recordFloorsANegativeResultCountToZero() {
    try (MockedStatic<SearchAnalyticsRepository> repository = mockStatic(SearchAnalyticsRepository.class);
        MockedStatic<DoNotTrackCommand> dnt = mockStatic(DoNotTrackCommand.class)) {
      dnt.when(() -> DoNotTrackCommand.isDoNotTrack(any(), any())).thenReturn(false);

      SearchAnalyticsCommand.record(widgetContext, "widgets", "pages", -1);

      ArgumentCaptor<SearchAnalytics> captor = ArgumentCaptor.forClass(SearchAnalytics.class);
      repository.verify(() -> SearchAnalyticsRepository.save(captor.capture()));
      assertEqualsAll(captor.getValue(), "widgets", "pages", 0, "/example/path");
    }
  }

  @Test
  void recordWithNoFacetKeyArgumentLeavesItNull() {
    try (MockedStatic<SearchAnalyticsRepository> repository = mockStatic(SearchAnalyticsRepository.class);
        MockedStatic<DoNotTrackCommand> dnt = mockStatic(DoNotTrackCommand.class)) {
      dnt.when(() -> DoNotTrackCommand.isDoNotTrack(any(), any())).thenReturn(false);

      SearchAnalyticsCommand.record(widgetContext, "widgets", "pages", 3);

      ArgumentCaptor<SearchAnalytics> captor = ArgumentCaptor.forClass(SearchAnalytics.class);
      repository.verify(() -> SearchAnalyticsRepository.save(captor.capture()));
      assertEquals(null, captor.getValue().getFacetKey());
    }
  }

  @Test
  void recordWithAFacetKeySavesIt() {
    try (MockedStatic<SearchAnalyticsRepository> repository = mockStatic(SearchAnalyticsRepository.class);
        MockedStatic<DoNotTrackCommand> dnt = mockStatic(DoNotTrackCommand.class)) {
      dnt.when(() -> DoNotTrackCommand.isDoNotTrack(any(), any())).thenReturn(false);

      SearchAnalyticsCommand.record(widgetContext, "widgets", "items", 3, "categoryId,dateFacet");

      ArgumentCaptor<SearchAnalytics> captor = ArgumentCaptor.forClass(SearchAnalytics.class);
      repository.verify(() -> SearchAnalyticsRepository.save(captor.capture()));
      assertEquals("categoryId,dateFacet", captor.getValue().getFacetKey());
    }
  }

  @Test
  void recordWithAFacetKeyStillSkipsABlankQuery() {
    try (MockedStatic<SearchAnalyticsRepository> repository = mockStatic(SearchAnalyticsRepository.class)) {
      SearchAnalyticsCommand.record(widgetContext, "   ", "items", 3, "categoryId");

      repository.verify(() -> SearchAnalyticsRepository.save(any()), never());
    }
  }

  @Test
  void recordStoresTheReferringPageRatherThanTheResultsPage() {
    // The regression this guards: a search runs on the results page, so getRequestURI() is always
    // that page. Every row said "/example/path" and the top-search-paths reports could only ever
    // name the search page itself.
    when(request.getServerName()).thenReturn("example.com");
    when(request.getHeader("Referer")).thenReturn("https://example.com/solutions");

    try (MockedStatic<SearchAnalyticsRepository> repository = mockStatic(SearchAnalyticsRepository.class);
        MockedStatic<DoNotTrackCommand> dnt = mockStatic(DoNotTrackCommand.class)) {
      dnt.when(() -> DoNotTrackCommand.isDoNotTrack(any(), any())).thenReturn(false);

      SearchAnalyticsCommand.record(widgetContext, "widgets", "pages", 3);

      ArgumentCaptor<SearchAnalytics> captor = ArgumentCaptor.forClass(SearchAnalytics.class);
      repository.verify(() -> SearchAnalyticsRepository.save(captor.capture()));
      assertEquals("/solutions", captor.getValue().getPagePath());
    }
  }

  @Test
  void resolveOriginatingPathKeepsOnlyThePathSoPreviousSearchTermsAreNotStored() {
    // A referral from one search to another carries the earlier query in the referer's query
    // string; page_path is an admin-facing report, so only the path is retained.
    when(request.getServerName()).thenReturn("example.com");
    when(request.getHeader("Referer")).thenReturn("https://example.com/search?query=someones+private+term");

    assertEquals("/search", SearchAnalyticsCommand.resolveOriginatingPath(request));
  }

  @Test
  void resolveOriginatingPathIgnoresAnOffSiteReferer() {
    // Referer is client-supplied. An external value must not be written into an admin report.
    when(request.getServerName()).thenReturn("example.com");
    when(request.getHeader("Referer")).thenReturn("https://evil.example.net/attacker/path");

    try (MockedStatic<LoadSitePropertyCommand> siteProperty = mockStatic(LoadSitePropertyCommand.class)) {
      siteProperty.when(() -> LoadSitePropertyCommand.loadByName("site.url")).thenReturn(null);

      assertEquals("/example/path", SearchAnalyticsCommand.resolveOriginatingPath(request));
    }
  }

  @Test
  void resolveOriginatingPathAcceptsThePublicHostWhenTheServerNameIsTheOrigins() {
    // The regression this guards: behind a proxy that forwards a fixed origin host, the server name
    // is the origin's and no browser ever reports it. Every referer was rejected as off-site, so
    // both top-pages reports went back to naming only the results page.
    when(request.getServerName()).thenReturn("origin.example.org");

    try (MockedStatic<LoadSitePropertyCommand> siteProperty = mockStatic(LoadSitePropertyCommand.class)) {
      siteProperty.when(() -> LoadSitePropertyCommand.loadByName("site.url")).thenReturn("https://www.example.com");

      when(request.getHeader("Referer")).thenReturn("https://www.example.com/solutions");
      assertEquals("/solutions", SearchAnalyticsCommand.resolveOriginatingPath(request));

      // Still only the path, never the previous search terms
      when(request.getHeader("Referer")).thenReturn("https://www.example.com/search?query=someones+private+term");
      assertEquals("/search", SearchAnalyticsCommand.resolveOriginatingPath(request));
    }
  }

  @Test
  void resolveOriginatingPathStillIgnoresAnOffSiteRefererBehindAProxy() {
    // Accepting the public host must not open the door to anyone else's.
    when(request.getServerName()).thenReturn("origin.example.org");

    try (MockedStatic<LoadSitePropertyCommand> siteProperty = mockStatic(LoadSitePropertyCommand.class)) {
      siteProperty.when(() -> LoadSitePropertyCommand.loadByName("site.url")).thenReturn("https://www.example.com");

      when(request.getHeader("Referer")).thenReturn("https://evil.example.net/attacker/path");
      assertEquals("/example/path", SearchAnalyticsCommand.resolveOriginatingPath(request));

      // A host that merely begins or ends with the site's name is still someone else's
      when(request.getHeader("Referer")).thenReturn("https://www.example.com.evil.example.net/attacker/path");
      assertEquals("/example/path", SearchAnalyticsCommand.resolveOriginatingPath(request));

      when(request.getHeader("Referer")).thenReturn("https://notexample.com/attacker/path");
      assertEquals("/example/path", SearchAnalyticsCommand.resolveOriginatingPath(request));

      // Nor is a neighboring host this site unless site.url names it
      when(request.getHeader("Referer")).thenReturn("https://example.com/solutions");
      assertEquals("/example/path", SearchAnalyticsCommand.resolveOriginatingPath(request));
    }
  }

  @Test
  void resolveOriginatingPathWithNoSiteUrlGoesByTheServerNameAlone() {
    // A freshly installed site has no site.url yet, so the host the request arrived on is all there
    // is to go by -- exactly what the check did before it learned about site.url.
    when(request.getServerName()).thenReturn("example.com");

    try (MockedStatic<LoadSitePropertyCommand> siteProperty = mockStatic(LoadSitePropertyCommand.class)) {
      siteProperty.when(() -> LoadSitePropertyCommand.loadByName("site.url")).thenReturn("");

      when(request.getHeader("Referer")).thenReturn("https://example.com/solutions");
      assertEquals("/solutions", SearchAnalyticsCommand.resolveOriginatingPath(request));

      when(request.getHeader("Referer")).thenReturn("https://www.example.com/solutions");
      assertEquals("/example/path", SearchAnalyticsCommand.resolveOriginatingPath(request));
    }
  }

  @Test
  void resolveOriginatingPathFallsBackWhenTheRefererIsAbsentOrUnusable() {
    when(request.getServerName()).thenReturn("example.com");

    when(request.getHeader("Referer")).thenReturn(null);
    assertEquals("/example/path", SearchAnalyticsCommand.resolveOriginatingPath(request));

    when(request.getHeader("Referer")).thenReturn("   ");
    assertEquals("/example/path", SearchAnalyticsCommand.resolveOriginatingPath(request));

    when(request.getHeader("Referer")).thenReturn("http://  not a uri");
    assertEquals("/example/path", SearchAnalyticsCommand.resolveOriginatingPath(request));

    // Same-host but no path component
    when(request.getHeader("Referer")).thenReturn("https://example.com");
    assertEquals("/example/path", SearchAnalyticsCommand.resolveOriginatingPath(request));
  }

  @Test
  void resolveOriginatingPathTruncatesToTheColumnWidth() {
    // page_path is VARCHAR(255); an over-length path would otherwise fail the insert.
    when(request.getServerName()).thenReturn("example.com");
    when(request.getHeader("Referer")).thenReturn("https://example.com/" + "a".repeat(400));

    assertEquals(255, SearchAnalyticsCommand.resolveOriginatingPath(request).length());
  }

  private static void assertEqualsAll(SearchAnalytics saved, String query, String searchType, int resultCount, String pagePath) {
    assertEquals(query, saved.getQuery());
    assertEquals(searchType, saved.getSearchType());
    assertEquals(resultCount, saved.getResultCount());
    assertEquals(pagePath, saved.getPagePath());
  }
}
