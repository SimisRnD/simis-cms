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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.mockito.ArgumentCaptor;

import com.simisinc.platform.domain.model.cms.CalendarEvent;
import com.simisinc.platform.infrastructure.persistence.cms.CalendarEventRepository;
import com.simisinc.platform.infrastructure.persistence.cms.CalendarEventSpecification;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import com.simisinc.platform.application.admin.LoadSitePropertyCommand;
import com.simisinc.platform.application.cms.ValidateUserAccessToWebPageCommand;
import com.simisinc.platform.domain.model.cms.Blog;
import com.simisinc.platform.domain.model.cms.BlogPost;
import com.simisinc.platform.domain.model.cms.WebPage;
import com.simisinc.platform.domain.model.cms.Wiki;
import com.simisinc.platform.domain.model.cms.WikiPage;
import com.simisinc.platform.domain.model.items.Item;
import com.simisinc.platform.infrastructure.persistence.cms.BlogPostRepository;
import com.simisinc.platform.infrastructure.persistence.cms.BlogPostSpecification;
import com.simisinc.platform.infrastructure.persistence.cms.BlogRepository;
import com.simisinc.platform.infrastructure.persistence.cms.WebPageRepository;
import com.simisinc.platform.infrastructure.persistence.cms.WebPageSpecification;
import com.simisinc.platform.infrastructure.persistence.cms.WikiPageRepository;
import com.simisinc.platform.infrastructure.persistence.cms.WikiRepository;
import com.simisinc.platform.infrastructure.persistence.items.ItemRepository;
import com.simisinc.platform.infrastructure.persistence.items.ItemSpecification;

import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * @author SimIS Inc.
 */
class SitemapServletTest {

  @Test
  void formatPriorityOmitsANullPriority() {
    assertNull(SitemapServlet.formatPriority(null));
  }

  @Test
  void formatPriorityOmitsZero() {
    // WebPage.sitemapPriority used to default to a bare 0 instead of the intended 0.5, so any
    // page saved before that was fixed has a stored 0 nobody actually chose
    assertNull(SitemapServlet.formatPriority(BigDecimal.ZERO));
  }

  @Test
  void formatPriorityOmitsTheSitemapProtocolDefaultOfPointFive() {
    assertNull(SitemapServlet.formatPriority(new BigDecimal("0.5")));
    assertNull(SitemapServlet.formatPriority(new BigDecimal("0.50")));
  }

  @Test
  void formatPriorityReturnsAnExplicitNonDefaultValue() {
    assertEquals("0.8", SitemapServlet.formatPriority(new BigDecimal("0.8")));
    assertEquals("1.0", SitemapServlet.formatPriority(new BigDecimal("1")));
    assertEquals("0.1", SitemapServlet.formatPriority(new BigDecimal("0.1")));
  }

  @Test
  void formatPriorityRoundsToOneDecimalPlace() {
    assertEquals("0.3", SitemapServlet.formatPriority(new BigDecimal("0.33")));
  }

  private static Map<String, String> siteProperties(boolean online, boolean sitemapEnabled) {
    Map<String, String> properties = new HashMap<>();
    properties.put("site.url", "https://example.org");
    properties.put("site.online", String.valueOf(online));
    properties.put("site.sitemap.xml", String.valueOf(sitemapEnabled));
    return properties;
  }

  private static WebPage webPage(String link, String changeFrequency, BigDecimal priority) {
    WebPage webPage = new WebPage();
    webPage.setLink(link);
    webPage.setSitemapChangeFrequency(changeFrequency);
    if (priority != null) {
      webPage.setSitemapPriority(priority);
    }
    webPage.setModified(Timestamp.valueOf("2026-03-15 12:30:00"));
    // Every fixture defaults to published/live content -- tests that specifically need an
    // unpublished page (blank page_xml) override this explicitly rather than relying on the default.
    webPage.setPageXml("<page/>");
    return webPage;
  }

  private static Item item(long id, String uniqueId) {
    Item item = new Item();
    item.setId(id);
    item.setUniqueId(uniqueId);
    return item;
  }

  private String runDoGet(Map<String, String> properties, List<WebPage> webPageList, List<Item> itemList) throws Exception {
    HttpServletRequest request = mock(HttpServletRequest.class);
    HttpServletResponse response = mock(HttpServletResponse.class);
    StringWriter body = new StringWriter();
    when(response.getWriter()).thenReturn(new PrintWriter(body));

    try (MockedStatic<LoadSitePropertyCommand> siteProps = mockStatic(LoadSitePropertyCommand.class);
        MockedStatic<WebPageRepository> webPageRepository = mockStatic(WebPageRepository.class);
        MockedStatic<ItemRepository> itemRepository = mockStatic(ItemRepository.class);
        MockedStatic<ValidateUserAccessToWebPageCommand> access = mockStatic(ValidateUserAccessToWebPageCommand.class)) {
      siteProps.when(() -> LoadSitePropertyCommand.loadAsMap("site")).thenReturn(properties);
      webPageRepository.when(() -> WebPageRepository.findAll(any(), any())).thenReturn(webPageList);
      itemRepository.when(() -> ItemRepository.findAll(any(), any())).thenReturn(itemList);
      // These helper-driven tests aren't exercising the guest-access gate itself (that's covered
      // by doGetExcludesAWebPageAGuestCannotAccess) -- default every page to guest-accessible so
      // they keep testing what they were already testing.
      access.when(() -> ValidateUserAccessToWebPageCommand.hasAccess(any(), any())).thenReturn(true);

      new SitemapServlet().doGet(request, response);
    }

    return body.toString();
  }

  @Test
  void doGetReturns404WhenSiteUrlIsBlank() throws Exception {
    HttpServletRequest request = mock(HttpServletRequest.class);
    HttpServletResponse response = mock(HttpServletResponse.class);
    when(response.getWriter()).thenReturn(new PrintWriter(new StringWriter()));

    try (MockedStatic<LoadSitePropertyCommand> siteProps = mockStatic(LoadSitePropertyCommand.class)) {
      siteProps.when(() -> LoadSitePropertyCommand.loadAsMap("site")).thenReturn(new HashMap<>());
      new SitemapServlet().doGet(request, response);
    }

    verify(response).setStatus(HttpServletResponse.SC_NOT_FOUND);
  }

  @Test
  void doGetReturns404WhenSiteIsNotOnline() throws Exception {
    HttpServletRequest request = mock(HttpServletRequest.class);
    HttpServletResponse response = mock(HttpServletResponse.class);
    when(response.getWriter()).thenReturn(new PrintWriter(new StringWriter()));

    try (MockedStatic<LoadSitePropertyCommand> siteProps = mockStatic(LoadSitePropertyCommand.class)) {
      siteProps.when(() -> LoadSitePropertyCommand.loadAsMap("site")).thenReturn(siteProperties(false, true));
      new SitemapServlet().doGet(request, response);
    }

    verify(response).setStatus(HttpServletResponse.SC_NOT_FOUND);
  }

  @Test
  void doGetReturns404WhenSitemapXmlIsDisabled() throws Exception {
    HttpServletRequest request = mock(HttpServletRequest.class);
    HttpServletResponse response = mock(HttpServletResponse.class);
    when(response.getWriter()).thenReturn(new PrintWriter(new StringWriter()));

    try (MockedStatic<LoadSitePropertyCommand> siteProps = mockStatic(LoadSitePropertyCommand.class)) {
      siteProps.when(() -> LoadSitePropertyCommand.loadAsMap("site")).thenReturn(siteProperties(true, false));
      new SitemapServlet().doGet(request, response);
    }

    verify(response).setStatus(HttpServletResponse.SC_NOT_FOUND);
  }

  @Test
  void doGetReturns200AndIncludesTheHomepageWhenOnlineAndEnabled() throws Exception {
    String body = runDoGet(siteProperties(true, true), new ArrayList<>(), new ArrayList<>());

    assertTrue(body.contains("<loc>https://example.org/</loc>"));
    assertTrue(body.contains("<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">"));
  }

  @Test
  void doGetFiltersOnShowInSitemap() throws Exception {
    List<WebPage> pages = new ArrayList<>();
    pages.add(webPage("/about", null, null));

    ArgumentCaptor<WebPageSpecification> captor = ArgumentCaptor.forClass(WebPageSpecification.class);
    HttpServletRequest request = mock(HttpServletRequest.class);
    HttpServletResponse response = mock(HttpServletResponse.class);
    when(response.getWriter()).thenReturn(new PrintWriter(new StringWriter()));

    try (MockedStatic<LoadSitePropertyCommand> siteProps = mockStatic(LoadSitePropertyCommand.class);
        MockedStatic<WebPageRepository> webPageRepository = mockStatic(WebPageRepository.class);
        MockedStatic<ItemRepository> itemRepository = mockStatic(ItemRepository.class)) {
      siteProps.when(() -> LoadSitePropertyCommand.loadAsMap("site")).thenReturn(siteProperties(true, true));
      webPageRepository.when(() -> WebPageRepository.findAll(captor.capture(), any())).thenReturn(pages);
      itemRepository.when(() -> ItemRepository.findAll(any(), any())).thenReturn(new ArrayList<>());

      new SitemapServlet().doGet(request, response);
    }

    assertEquals(DataConstants.TRUE, captor.getValue().getInSitemap());
  }

  // --- draft must never be filtered at the specification level: a page keeps its published
  // page_xml when draft=true (draft only means it also has a pending edit -- see
  // WebPageRepository.publish(), the only place that clears page_xml, which always flips draft
  // back to false in the same statement). Filtering draft=false silently dropped an
  // already-published page from the sitemap the instant an editor made any layout tweak to it.
  // Same conflation already fixed for PageServlet (#768), nav/search visibility (#770), and
  // content search (#776) -- here the specification-level filter has no downstream pageXml check
  // to fall back on, so one is added below instead of simply deleting the filter. ---

  @Test
  void doGetDoesNotFilterBySpecificationLevelDraft() throws Exception {
    List<WebPage> pages = new ArrayList<>();
    pages.add(webPage("/about", null, null));

    ArgumentCaptor<WebPageSpecification> captor = ArgumentCaptor.forClass(WebPageSpecification.class);
    HttpServletRequest request = mock(HttpServletRequest.class);
    HttpServletResponse response = mock(HttpServletResponse.class);
    when(response.getWriter()).thenReturn(new PrintWriter(new StringWriter()));

    try (MockedStatic<LoadSitePropertyCommand> siteProps = mockStatic(LoadSitePropertyCommand.class);
        MockedStatic<WebPageRepository> webPageRepository = mockStatic(WebPageRepository.class);
        MockedStatic<ItemRepository> itemRepository = mockStatic(ItemRepository.class)) {
      siteProps.when(() -> LoadSitePropertyCommand.loadAsMap("site")).thenReturn(siteProperties(true, true));
      webPageRepository.when(() -> WebPageRepository.findAll(captor.capture(), any())).thenReturn(pages);
      itemRepository.when(() -> ItemRepository.findAll(any(), any())).thenReturn(new ArrayList<>());

      new SitemapServlet().doGet(request, response);
    }

    assertEquals(DataConstants.UNDEFINED, captor.getValue().getDraft(),
        "a published page can have draft=true (a pending edit) and must still appear in the sitemap");
  }

  @Test
  void doGetIncludesAPublishedPageThatHasAPendingDraftEdit() throws Exception {
    WebPage publishedWithPendingDraft = webPage("/about", null, null);
    publishedWithPendingDraft.setDraft(true);
    List<WebPage> pages = new ArrayList<>();
    pages.add(publishedWithPendingDraft);

    String body = runDoGet(siteProperties(true, true), pages, new ArrayList<>());

    assertTrue(body.contains("<loc>https://example.org/about</loc>"),
        "an already-published page with a pending draft edit must still appear in the sitemap: " + body);
  }

  @Test
  void doGetExcludesAWebPageThatHasNeverBeenPublished() throws Exception {
    // draft=true with a BLANK page_xml is the one case that must still be excluded: it means the
    // page has never been published, unlike a live page with a merely-pending draft edit.
    WebPage neverPublished = webPage("/coming-soon", null, null);
    neverPublished.setDraft(true);
    neverPublished.setPageXml(null);
    List<WebPage> pages = new ArrayList<>();
    pages.add(neverPublished);

    String body = runDoGet(siteProperties(true, true), pages, new ArrayList<>());

    assertFalse(body.contains("coming-soon"),
        "a page that has never been published must not be linked from the public sitemap: " + body);
  }

  @Test
  void doGetUsesTheRealPerPageChangeFrequencyAndPriorityWhenSet() throws Exception {
    List<WebPage> pages = new ArrayList<>();
    pages.add(webPage("/about", "daily", new BigDecimal("0.9")));

    String body = runDoGet(siteProperties(true, true), pages, new ArrayList<>());

    assertTrue(body.contains("<loc>https://example.org/about</loc>"));
    assertTrue(body.contains("<changefreq>daily</changefreq>"));
    assertTrue(body.contains("<priority>0.9</priority>"));
  }

  @Test
  void doGetOmitsChangeFrequencyAndPriorityWhenNeitherIsSet() throws Exception {
    List<WebPage> pages = new ArrayList<>();
    pages.add(webPage("/about", null, null));

    String body = runDoGet(siteProperties(true, true), pages, new ArrayList<>());

    String[] lines = body.split("\n");
    boolean insideAboutUrl = false;
    for (String line : lines) {
      if (line.contains("<loc>https://example.org/about</loc>")) {
        insideAboutUrl = true;
      } else if (insideAboutUrl && line.contains("</url>")) {
        break;
      } else if (insideAboutUrl) {
        assertFalse(line.contains("<changefreq>"), "unset changefreq must be omitted, not fabricated: " + line);
        assertFalse(line.contains("<priority>"), "unset (0.5-default) priority must be omitted: " + line);
      }
    }
    assertTrue(insideAboutUrl, "the /about page should have been in the sitemap");
  }

  @Test
  void doGetUsesTheShowUrlPrefixForItems() throws Exception {
    List<Item> items = new ArrayList<>();
    items.add(item(1L, "widget"));

    String body = runDoGet(siteProperties(true, true), new ArrayList<>(), items);

    assertTrue(body.contains("<loc>https://example.org/show/widget</loc>"),
        "items must use /show/{uniqueId}, matching every other item link in the app: " + body);
    assertFalse(body.contains("/item/widget"));
  }

  @Test
  void doGetOnlyQueriesGuestVisibleItems() throws Exception {
    // Regression: itemEntries() previously queried with only approvedOnly=true, with no
    // setForUserId(...) call at all -- that's the one thing that actually applies the
    // collections.allows_guests / group-membership restriction (see
    // ItemRepository.createSearchWhereStatement). Without it, an approved item in a private,
    // group-restricted collection was still listed on this fully public, unauthenticated endpoint.
    ArgumentCaptor<ItemSpecification> captor = ArgumentCaptor.forClass(ItemSpecification.class);
    HttpServletRequest request = mock(HttpServletRequest.class);
    HttpServletResponse response = mock(HttpServletResponse.class);
    when(response.getWriter()).thenReturn(new PrintWriter(new StringWriter()));

    try (MockedStatic<LoadSitePropertyCommand> siteProps = mockStatic(LoadSitePropertyCommand.class);
        MockedStatic<WebPageRepository> webPageRepository = mockStatic(WebPageRepository.class);
        MockedStatic<ItemRepository> itemRepository = mockStatic(ItemRepository.class)) {
      siteProps.when(() -> LoadSitePropertyCommand.loadAsMap("site")).thenReturn(siteProperties(true, true));
      webPageRepository.when(() -> WebPageRepository.findAll(any(), any())).thenReturn(new ArrayList<>());
      itemRepository.when(() -> ItemRepository.findAll(captor.capture(), any())).thenReturn(new ArrayList<>());

      new SitemapServlet().doGet(request, response);
    }

    assertEquals(UserSession.GUEST_ID, captor.getValue().getForUserId(),
        "the sitemap is public and unauthenticated -- it must only ever list what a guest can see");
  }

  @Test
  void doGetExcludesAWildcardRouteTemplate() throws Exception {
    // Regression: a web page whose link ends in "/*" is a route template, not a page -- one record
    // renders every URL beneath it (e.g. "/news/*" renders each news article). The literal string
    // answers 404, so emitting it verbatim hands crawlers a URL that cannot resolve.
    // PageServlet.computeCanonicalUrl() already excludes these links for the same reason.
    List<WebPage> pages = new ArrayList<>();
    pages.add(webPage("/news/*", "daily", null));
    pages.add(webPage("/news/a-real-article", "daily", null));

    String body = runDoGet(siteProperties(true, true), pages, new ArrayList<>());

    assertFalse(body.contains("/news/*"),
        "a wildcard route template must not be advertised as a URL: " + body);
    assertTrue(body.contains("<loc>https://example.org/news/a-real-article</loc>"),
        "a real page under the same prefix must still appear: " + body);
  }

  @Test
  void doGetExcludesAWebPageAGuestCannotAccess() throws Exception {
    // Regression: webPageEntries() never checked ValidateUserAccessToWebPageCommand.hasAccess(),
    // unlike LlmsTxtServlet's buildPagesSection() for this same entity -- a role/group-restricted
    // page with "Show in Sitemap.xml?" on was still listed on this public, unauthenticated endpoint.
    List<WebPage> pages = new ArrayList<>();
    pages.add(webPage("/public-page", null, null));
    pages.add(webPage("/restricted-page", null, null));

    try (MockedStatic<LoadSitePropertyCommand> siteProps = mockStatic(LoadSitePropertyCommand.class);
        MockedStatic<WebPageRepository> webPageRepository = mockStatic(WebPageRepository.class);
        MockedStatic<ItemRepository> itemRepository = mockStatic(ItemRepository.class);
        MockedStatic<ValidateUserAccessToWebPageCommand> access = mockStatic(ValidateUserAccessToWebPageCommand.class)) {
      siteProps.when(() -> LoadSitePropertyCommand.loadAsMap("site")).thenReturn(siteProperties(true, true));
      webPageRepository.when(() -> WebPageRepository.findAll(any(), any())).thenReturn(pages);
      itemRepository.when(() -> ItemRepository.findAll(any(), any())).thenReturn(new ArrayList<>());
      access.when(() -> ValidateUserAccessToWebPageCommand.hasAccess(eq("/public-page"), any())).thenReturn(true);
      access.when(() -> ValidateUserAccessToWebPageCommand.hasAccess(eq("/restricted-page"), any())).thenReturn(false);

      HttpServletRequest request = mock(HttpServletRequest.class);
      HttpServletResponse response = mock(HttpServletResponse.class);
      StringWriter body = new StringWriter();
      when(response.getWriter()).thenReturn(new PrintWriter(body));

      new SitemapServlet().doGet(request, response);

      assertTrue(body.toString().contains("<loc>https://example.org/public-page</loc>"),
          "a guest-accessible page must still appear: " + body);
      assertFalse(body.toString().contains("restricted-page"),
          "a page a guest cannot access must not be disclosed via the public sitemap: " + body);
    }
  }

  private static final long ONE_DAY = 24L * 60L * 60L * 1000L;

  private static Timestamp daysFromNow(int days) {
    return new Timestamp(System.currentTimeMillis() + days * ONE_DAY);
  }

  @Test
  void doGetExcludesAScheduledPageBeforeItsPublishDate() throws Exception {
    // A page can hold published content and still be scheduled: PageServlet answers 404 to a
    // visitor until publishAt arrives, so listing it here would hand crawlers a dead link and
    // announce the page ahead of its date.
    WebPage scheduled = webPage("/spring-launch", null, null);
    scheduled.setPublishAt(daysFromNow(1));
    WebPage alreadyOut = webPage("/winter-launch", null, null);
    alreadyOut.setPublishAt(daysFromNow(-1));
    List<WebPage> pages = new ArrayList<>();
    pages.add(scheduled);
    pages.add(alreadyOut);

    String body = runDoGet(siteProperties(true, true), pages, new ArrayList<>());

    assertFalse(body.contains("spring-launch"), "a page must not be listed before its publish date: " + body);
    assertTrue(body.contains("<loc>https://example.org/winter-launch</loc>"),
        "a page whose publish date has passed must still appear: " + body);
  }

  @Test
  void doGetExcludesAPageAfterItsExpiryDate() throws Exception {
    // PageServlet answers 410 Gone to a visitor once expiresAt has passed
    WebPage expired = webPage("/summer-event", null, null);
    expired.setExpiresAt(daysFromNow(-1));
    WebPage stillRunning = webPage("/autumn-event", null, null);
    stillRunning.setExpiresAt(daysFromNow(1));
    List<WebPage> pages = new ArrayList<>();
    pages.add(expired);
    pages.add(stillRunning);

    String body = runDoGet(siteProperties(true, true), pages, new ArrayList<>());

    assertFalse(body.contains("summer-event"), "a page must not be listed after its expiry date: " + body);
    assertTrue(body.contains("<loc>https://example.org/autumn-event</loc>"),
        "a page that has not expired yet must still appear: " + body);
  }

  private static BlogPost blogPost(long blogId, String uniqueId, Timestamp modified) {
    BlogPost post = new BlogPost();
    post.setBlogId(blogId);
    post.setUniqueId(uniqueId);
    post.setModified(modified);
    return post;
  }

  private static Blog blog(String uniqueId) {
    return blog(uniqueId, true);
  }

  private static Blog blog(String uniqueId, boolean enabled) {
    Blog blog = new Blog();
    blog.setUniqueId(uniqueId);
    blog.setEnabled(enabled);
    return blog;
  }

  private static WikiPage wikiPage(long wikiId, String uniqueId, Timestamp modified) {
    WikiPage page = new WikiPage();
    page.setWikiId(wikiId);
    page.setUniqueId(uniqueId);
    page.setModified(modified);
    return page;
  }

  private static Wiki wiki(String uniqueId, boolean enabled) {
    Wiki wiki = new Wiki();
    wiki.setUniqueId(uniqueId);
    wiki.setEnabled(enabled);
    return wiki;
  }

  private String runDoGetWithBlogAndWiki(List<BlogPost> blogPostList, Map<Long, Blog> blogById,
      List<WikiPage> wikiPageList, Map<Long, Wiki> wikiById) throws Exception {
    HttpServletRequest request = mock(HttpServletRequest.class);
    HttpServletResponse response = mock(HttpServletResponse.class);
    StringWriter body = new StringWriter();
    when(response.getWriter()).thenReturn(new PrintWriter(body));

    try (MockedStatic<LoadSitePropertyCommand> siteProps = mockStatic(LoadSitePropertyCommand.class);
        MockedStatic<WebPageRepository> webPageRepository = mockStatic(WebPageRepository.class);
        MockedStatic<ItemRepository> itemRepository = mockStatic(ItemRepository.class);
        MockedStatic<BlogPostRepository> blogPostRepository = mockStatic(BlogPostRepository.class);
        MockedStatic<BlogRepository> blogRepository = mockStatic(BlogRepository.class);
        MockedStatic<WikiPageRepository> wikiPageRepository = mockStatic(WikiPageRepository.class);
        MockedStatic<WikiRepository> wikiRepository = mockStatic(WikiRepository.class);
        MockedStatic<ValidateUserAccessToWebPageCommand> access = mockStatic(ValidateUserAccessToWebPageCommand.class)) {
      siteProps.when(() -> LoadSitePropertyCommand.loadAsMap("site")).thenReturn(siteProperties(true, true));
      webPageRepository.when(() -> WebPageRepository.findAll(any(), any())).thenReturn(new ArrayList<>());
      itemRepository.when(() -> ItemRepository.findAll(any(), any())).thenReturn(new ArrayList<>());
      blogPostRepository.when(() -> BlogPostRepository.findAll(any(), any())).thenReturn(blogPostList);
      blogRepository.when(() -> BlogRepository.findById(anyLong())).thenAnswer(invocation -> blogById.get((Long) invocation.getArgument(0)));
      wikiPageRepository.when(() -> WikiPageRepository.findAll(any(), any())).thenReturn(wikiPageList);
      wikiRepository.when(() -> WikiRepository.findById(anyLong())).thenAnswer(invocation -> wikiById.get((Long) invocation.getArgument(0)));
      // Every fixture is reachable by an anonymous visitor by default -- the dedicated ACL test
      // below stubs this per-path itself instead of using this shared helper.
      access.when(() -> ValidateUserAccessToWebPageCommand.hasAccess(any(), any())).thenReturn(true);

      new SitemapServlet().doGet(request, response);
    }

    return body.toString();
  }

  @Test
  void doGetOnlyQueriesPublishedBlogPosts() throws Exception {
    ArgumentCaptor<BlogPostSpecification> captor = ArgumentCaptor.forClass(BlogPostSpecification.class);
    HttpServletRequest request = mock(HttpServletRequest.class);
    HttpServletResponse response = mock(HttpServletResponse.class);
    when(response.getWriter()).thenReturn(new PrintWriter(new StringWriter()));

    try (MockedStatic<LoadSitePropertyCommand> siteProps = mockStatic(LoadSitePropertyCommand.class);
        MockedStatic<WebPageRepository> webPageRepository = mockStatic(WebPageRepository.class);
        MockedStatic<ItemRepository> itemRepository = mockStatic(ItemRepository.class);
        MockedStatic<BlogPostRepository> blogPostRepository = mockStatic(BlogPostRepository.class);
        MockedStatic<WikiPageRepository> wikiPageRepository = mockStatic(WikiPageRepository.class)) {
      siteProps.when(() -> LoadSitePropertyCommand.loadAsMap("site")).thenReturn(siteProperties(true, true));
      webPageRepository.when(() -> WebPageRepository.findAll(any(), any())).thenReturn(new ArrayList<>());
      itemRepository.when(() -> ItemRepository.findAll(any(), any())).thenReturn(new ArrayList<>());
      blogPostRepository.when(() -> BlogPostRepository.findAll(captor.capture(), any())).thenReturn(new ArrayList<>());
      wikiPageRepository.when(() -> WikiPageRepository.findAll(any(), any())).thenReturn(new ArrayList<>());

      new SitemapServlet().doGet(request, response);
    }

    assertEquals(DataConstants.TRUE, captor.getValue().getPublishedOnly());
  }

  @Test
  void doGetIncludesPublishedBlogPostsUsingTheBlogAndPostUniqueIds() throws Exception {
    List<BlogPost> posts = new ArrayList<>();
    posts.add(blogPost(1L, "welcome-post", Timestamp.valueOf("2026-03-15 12:30:00")));
    Map<Long, Blog> blogById = new HashMap<>();
    blogById.put(1L, blog("news"));

    String body = runDoGetWithBlogAndWiki(posts, blogById, new ArrayList<>(), new HashMap<>());

    assertTrue(body.contains("<loc>https://example.org/news/welcome-post</loc>"),
        "blog post URL must be /{blogUniqueId}/{postUniqueId}: " + body);
    assertTrue(body.contains("<lastmod>2026-03-15</lastmod>"));
  }

  @Test
  void doGetOmitsABlogPostWhoseBlogNoLongerExists() throws Exception {
    List<BlogPost> posts = new ArrayList<>();
    posts.add(blogPost(99L, "orphaned-post", Timestamp.valueOf("2026-03-15 12:30:00")));

    String body = runDoGetWithBlogAndWiki(posts, new HashMap<>(), new ArrayList<>(), new HashMap<>());

    assertFalse(body.contains("orphaned-post"), "a post whose Blog can't be resolved must not be linked: " + body);
  }

  @Test
  void doGetOmitsBlogPostsFromADisabledBlog() throws Exception {
    // BlogPostWidget refuses a disabled blog to everyone but an editor, so none of its posts
    // can be opened by the visitors and crawlers this file is written for
    List<BlogPost> posts = new ArrayList<>();
    posts.add(blogPost(1L, "retired-post", Timestamp.valueOf("2026-03-15 12:30:00")));
    posts.add(blogPost(2L, "welcome-post", Timestamp.valueOf("2026-03-15 12:30:00")));
    Map<Long, Blog> blogById = new HashMap<>();
    blogById.put(1L, blog("old-news", false));
    blogById.put(2L, blog("news"));

    String body = runDoGetWithBlogAndWiki(posts, blogById, new ArrayList<>(), new HashMap<>());

    assertFalse(body.contains("retired-post"), "posts in a disabled blog must not appear in the sitemap: " + body);
    assertTrue(body.contains("<loc>https://example.org/news/welcome-post</loc>"),
        "posts in an enabled blog must still appear: " + body);
  }

  @Test
  void doGetOmitsABlogPostOutsideItsDates() throws Exception {
    // The site's own post list (BlogPostListWidget) shows a post only from its start date until
    // its end date. The sitemap must not announce one earlier, or keep announcing one after.
    BlogPost notYet = blogPost(1L, "embargoed-announcement", Timestamp.valueOf("2026-03-15 12:30:00"));
    notYet.setStartDate(daysFromNow(1));
    BlogPost over = blogPost(1L, "last-years-offer", Timestamp.valueOf("2026-03-15 12:30:00"));
    over.setStartDate(daysFromNow(-30));
    over.setEndDate(daysFromNow(-1));
    BlogPost running = blogPost(1L, "this-months-offer", Timestamp.valueOf("2026-03-15 12:30:00"));
    running.setStartDate(daysFromNow(-1));
    running.setEndDate(daysFromNow(1));
    BlogPost undated = blogPost(1L, "welcome-post", Timestamp.valueOf("2026-03-15 12:30:00"));
    List<BlogPost> posts = new ArrayList<>();
    posts.add(notYet);
    posts.add(over);
    posts.add(running);
    posts.add(undated);
    Map<Long, Blog> blogById = new HashMap<>();
    blogById.put(1L, blog("news"));

    String body = runDoGetWithBlogAndWiki(posts, blogById, new ArrayList<>(), new HashMap<>());

    assertFalse(body.contains("embargoed-announcement"), "a post must not be listed before its start date: " + body);
    assertFalse(body.contains("last-years-offer"), "a post must not be listed after its end date: " + body);
    assertTrue(body.contains("<loc>https://example.org/news/this-months-offer</loc>"),
        "a post inside its dates must still appear: " + body);
    assertTrue(body.contains("<loc>https://example.org/news/welcome-post</loc>"),
        "a post with no dates set must still appear: " + body);
  }

  @Test
  void doGetExcludesABlogAGuestCannotAccess() throws Exception {
    // Same gap #1402 closed for wikis. A blog's posts are served by a web page record like any
    // other page -- "/staff-news/a-post" resolves to the "/staff-news/*" page -- so they carry that
    // page's internal flag and its role and group restrictions. A published post in an enabled
    // blog says nothing about whether a guest may open it.
    List<BlogPost> posts = new ArrayList<>();
    posts.add(blogPost(1L, "reorganization", Timestamp.valueOf("2026-03-15 12:30:00")));
    posts.add(blogPost(2L, "welcome-post", Timestamp.valueOf("2026-03-15 12:30:00")));
    Map<Long, Blog> blogById = new HashMap<>();
    blogById.put(1L, blog("staff-news"));
    blogById.put(2L, blog("news"));

    HttpServletRequest request = mock(HttpServletRequest.class);
    HttpServletResponse response = mock(HttpServletResponse.class);
    StringWriter body = new StringWriter();
    when(response.getWriter()).thenReturn(new PrintWriter(body));

    try (MockedStatic<LoadSitePropertyCommand> siteProps = mockStatic(LoadSitePropertyCommand.class);
        MockedStatic<WebPageRepository> webPageRepository = mockStatic(WebPageRepository.class);
        MockedStatic<ItemRepository> itemRepository = mockStatic(ItemRepository.class);
        MockedStatic<BlogPostRepository> blogPostRepository = mockStatic(BlogPostRepository.class);
        MockedStatic<BlogRepository> blogRepository = mockStatic(BlogRepository.class);
        MockedStatic<ValidateUserAccessToWebPageCommand> access = mockStatic(ValidateUserAccessToWebPageCommand.class)) {
      siteProps.when(() -> LoadSitePropertyCommand.loadAsMap("site")).thenReturn(siteProperties(true, true));
      webPageRepository.when(() -> WebPageRepository.findAll(any(), any())).thenReturn(new ArrayList<>());
      itemRepository.when(() -> ItemRepository.findAll(any(), any())).thenReturn(new ArrayList<>());
      blogPostRepository.when(() -> BlogPostRepository.findAll(any(), any())).thenReturn(posts);
      blogRepository.when(() -> BlogRepository.findById(anyLong()))
          .thenAnswer(invocation -> blogById.get((Long) invocation.getArgument(0)));
      access.when(() -> ValidateUserAccessToWebPageCommand.hasAccess(eq("/staff-news/reorganization"), any())).thenReturn(false);
      access.when(() -> ValidateUserAccessToWebPageCommand.hasAccess(eq("/news/welcome-post"), any())).thenReturn(true);

      new SitemapServlet().doGet(request, response);
    }

    assertTrue(body.toString().contains("<loc>https://example.org/news/welcome-post</loc>"),
        "a blog a guest can open must still appear: " + body);
    assertFalse(body.toString().contains("staff-news"),
        "a blog a guest cannot reach must not be disclosed via the public sitemap: " + body);
  }

  @Test
  void doGetIncludesWikiPagesFromAnEnabledWiki() throws Exception {
    List<WikiPage> pages = new ArrayList<>();
    pages.add(wikiPage(1L, "getting-started", Timestamp.valueOf("2026-04-01 09:00:00")));
    Map<Long, Wiki> wikiById = new HashMap<>();
    wikiById.put(1L, wiki("docs", true));

    String body = runDoGetWithBlogAndWiki(new ArrayList<>(), new HashMap<>(), pages, wikiById);

    assertTrue(body.contains("<loc>https://example.org/docs/getting-started</loc>"),
        "wiki page URL must be /{wikiUniqueId}/{pageUniqueId}: " + body);
    assertTrue(body.contains("<lastmod>2026-04-01</lastmod>"));
  }

  @Test
  void doGetOmitsWikiPagesFromADisabledWiki() throws Exception {
    List<WikiPage> pages = new ArrayList<>();
    pages.add(wikiPage(1L, "internal-only", Timestamp.valueOf("2026-04-01 09:00:00")));
    Map<Long, Wiki> wikiById = new HashMap<>();
    wikiById.put(1L, wiki("archive", false));

    String body = runDoGetWithBlogAndWiki(new ArrayList<>(), new HashMap<>(), pages, wikiById);

    assertFalse(body.contains("internal-only"), "pages in a disabled wiki must not appear in the sitemap: " + body);
  }

  @Test
  void doGetExcludesAWikiAGuestCannotAccess() throws Exception {
    // Regression for #1402: wikiPageEntries() filtered only on wiki.getEnabled(), so a wiki whose
    // route is role- or group-restricted was advertised on this public, unauthenticated endpoint
    // even though every URL under it answers 404 to the guest who followed it. Enabled is not a
    // visibility signal on its own -- a wiki's route is a web page record like any other, and
    // webPageEntries() already applies exactly this check to that same entity.
    List<WikiPage> pages = new ArrayList<>();
    pages.add(wikiPage(1L, "home", Timestamp.valueOf("2026-04-01 09:00:00")));
    pages.add(wikiPage(2L, "welcome", Timestamp.valueOf("2026-04-01 09:00:00")));
    Map<Long, Wiki> wikiById = new HashMap<>();
    wikiById.put(1L, wiki("internal-docs", true));
    wikiById.put(2L, wiki("public-handbook", true));

    HttpServletRequest request = mock(HttpServletRequest.class);
    HttpServletResponse response = mock(HttpServletResponse.class);
    StringWriter body = new StringWriter();
    when(response.getWriter()).thenReturn(new PrintWriter(body));

    try (MockedStatic<LoadSitePropertyCommand> siteProps = mockStatic(LoadSitePropertyCommand.class);
        MockedStatic<WebPageRepository> webPageRepository = mockStatic(WebPageRepository.class);
        MockedStatic<ItemRepository> itemRepository = mockStatic(ItemRepository.class);
        MockedStatic<WikiPageRepository> wikiPageRepository = mockStatic(WikiPageRepository.class);
        MockedStatic<WikiRepository> wikiRepository = mockStatic(WikiRepository.class);
        MockedStatic<ValidateUserAccessToWebPageCommand> access = mockStatic(ValidateUserAccessToWebPageCommand.class)) {
      siteProps.when(() -> LoadSitePropertyCommand.loadAsMap("site")).thenReturn(siteProperties(true, true));
      webPageRepository.when(() -> WebPageRepository.findAll(any(), any())).thenReturn(new ArrayList<>());
      itemRepository.when(() -> ItemRepository.findAll(any(), any())).thenReturn(new ArrayList<>());
      wikiPageRepository.when(() -> WikiPageRepository.findAll(any(), any())).thenReturn(pages);
      wikiRepository.when(() -> WikiRepository.findById(anyLong()))
          .thenAnswer(invocation -> wikiById.get((Long) invocation.getArgument(0)));
      access.when(() -> ValidateUserAccessToWebPageCommand.hasAccess(eq("/internal-docs/home"), any())).thenReturn(false);
      access.when(() -> ValidateUserAccessToWebPageCommand.hasAccess(eq("/public-handbook/welcome"), any())).thenReturn(true);

      new SitemapServlet().doGet(request, response);
    }

    assertTrue(body.toString().contains("<loc>https://example.org/public-handbook/welcome</loc>"),
        "a guest-accessible wiki must still appear: " + body);
    assertFalse(body.toString().contains("internal-docs"),
        "a wiki a guest cannot reach must not be disclosed via the public sitemap: " + body);
  }

  private HttpServletResponse runDoGetForResponse(Map<String, String> properties, List<WebPage> webPageList,
      List<Item> itemList, HttpServletRequest request) throws Exception {
    HttpServletResponse response = mock(HttpServletResponse.class);
    when(response.getWriter()).thenReturn(new PrintWriter(new StringWriter()));

    try (MockedStatic<LoadSitePropertyCommand> siteProps = mockStatic(LoadSitePropertyCommand.class);
        MockedStatic<WebPageRepository> webPageRepository = mockStatic(WebPageRepository.class);
        MockedStatic<ItemRepository> itemRepository = mockStatic(ItemRepository.class);
        MockedStatic<ValidateUserAccessToWebPageCommand> access = mockStatic(ValidateUserAccessToWebPageCommand.class)) {
      siteProps.when(() -> LoadSitePropertyCommand.loadAsMap("site")).thenReturn(properties);
      webPageRepository.when(() -> WebPageRepository.findAll(any(), any())).thenReturn(webPageList);
      itemRepository.when(() -> ItemRepository.findAll(any(), any())).thenReturn(itemList);
      access.when(() -> ValidateUserAccessToWebPageCommand.hasAccess(any(), any())).thenReturn(true);

      new SitemapServlet().doGet(request, response);
    }
    return response;
  }

  @Test
  void doGetSetsETagAndLastModifiedForCachingClients() throws Exception {
    List<WebPage> pages = new ArrayList<>();
    pages.add(webPage("/about", null, null));

    HttpServletRequest request = mock(HttpServletRequest.class);
    HttpServletResponse response = runDoGetForResponse(siteProperties(true, true), pages, new ArrayList<>(), request);

    ArgumentCaptor<String> etagCaptor = ArgumentCaptor.forClass(String.class);
    verify(response).setHeader(eq("ETag"), etagCaptor.capture());
    assertTrue(etagCaptor.getValue().startsWith("\"") && etagCaptor.getValue().endsWith("\""),
        "ETag should be a quoted entity tag: " + etagCaptor.getValue());
    verify(response).setDateHeader("Last-Modified", Timestamp.valueOf("2026-03-15 12:30:00").getTime());
  }

  @Test
  void doGetReturns304WhenIfNoneMatchMatchesTheCurrentETag() throws Exception {
    List<WebPage> pages = new ArrayList<>();
    pages.add(webPage("/about", null, null));

    // First request captures the real ETag computed for this exact content
    HttpServletRequest firstRequest = mock(HttpServletRequest.class);
    HttpServletResponse firstResponse = runDoGetForResponse(siteProperties(true, true), pages, new ArrayList<>(), firstRequest);
    ArgumentCaptor<String> etagCaptor = ArgumentCaptor.forClass(String.class);
    verify(firstResponse).setHeader(eq("ETag"), etagCaptor.capture());

    // A second request presents that ETag back via If-None-Match
    HttpServletRequest secondRequest = mock(HttpServletRequest.class);
    when(secondRequest.getHeader("If-None-Match")).thenReturn(etagCaptor.getValue());
    HttpServletResponse secondResponse = runDoGetForResponse(siteProperties(true, true), pages, new ArrayList<>(), secondRequest);

    verify(secondResponse).setStatus(HttpServletResponse.SC_NOT_MODIFIED);
  }

  @Test
  void doGetReturns200WhenIfNoneMatchIsAStaleETag() throws Exception {
    List<WebPage> pages = new ArrayList<>();
    pages.add(webPage("/about", null, null));

    HttpServletRequest request = mock(HttpServletRequest.class);
    when(request.getHeader("If-None-Match")).thenReturn("\"stale-value-from-a-previous-version\"");
    HttpServletResponse response = runDoGetForResponse(siteProperties(true, true), pages, new ArrayList<>(), request);

    verify(response).setStatus(HttpServletResponse.SC_OK);
  }

  @Test
  void doGetReturns304WhenIfModifiedSinceIsAtOrAfterTheMostRecentModification() throws Exception {
    List<WebPage> pages = new ArrayList<>();
    pages.add(webPage("/about", null, null)); // modified = 2026-03-15 12:30:00

    HttpServletRequest request = mock(HttpServletRequest.class);
    when(request.getDateHeader("If-Modified-Since")).thenReturn(Timestamp.valueOf("2026-03-15 12:30:00").getTime());
    HttpServletResponse response = runDoGetForResponse(siteProperties(true, true), pages, new ArrayList<>(), request);

    verify(response).setStatus(HttpServletResponse.SC_NOT_MODIFIED);
  }

  @Test
  void doGetReturns200WhenIfModifiedSinceIsBeforeTheMostRecentModification() throws Exception {
    List<WebPage> pages = new ArrayList<>();
    pages.add(webPage("/about", null, null)); // modified = 2026-03-15 12:30:00

    HttpServletRequest request = mock(HttpServletRequest.class);
    when(request.getDateHeader("If-Modified-Since")).thenReturn(Timestamp.valueOf("2026-01-01 00:00:00").getTime());
    HttpServletResponse response = runDoGetForResponse(siteProperties(true, true), pages, new ArrayList<>(), request);

    verify(response).setStatus(HttpServletResponse.SC_OK);
  }

  @Test
  void doGetGzipsTheResponseWhenTheClientAcceptsGzipEncoding() throws Exception {
    List<WebPage> pages = new ArrayList<>();
    pages.add(webPage("/about", null, null));

    HttpServletRequest request = mock(HttpServletRequest.class);
    when(request.getHeader("Accept-Encoding")).thenReturn("gzip, deflate, br");

    HttpServletResponse response = mock(HttpServletResponse.class);
    ByteArrayOutputStream capturedOutput = new ByteArrayOutputStream();
    ServletOutputStream servletOutputStream = new ServletOutputStream() {
      @Override
      public boolean isReady() {
        return true;
      }

      @Override
      public void setWriteListener(WriteListener writeListener) {
      }

      @Override
      public void write(int b) {
        capturedOutput.write(b);
      }
    };
    when(response.getOutputStream()).thenReturn(servletOutputStream);

    try (MockedStatic<LoadSitePropertyCommand> siteProps = mockStatic(LoadSitePropertyCommand.class);
        MockedStatic<WebPageRepository> webPageRepository = mockStatic(WebPageRepository.class);
        MockedStatic<ItemRepository> itemRepository = mockStatic(ItemRepository.class);
        MockedStatic<ValidateUserAccessToWebPageCommand> access = mockStatic(ValidateUserAccessToWebPageCommand.class)) {
      siteProps.when(() -> LoadSitePropertyCommand.loadAsMap("site")).thenReturn(siteProperties(true, true));
      webPageRepository.when(() -> WebPageRepository.findAll(any(), any())).thenReturn(pages);
      itemRepository.when(() -> ItemRepository.findAll(any(), any())).thenReturn(new ArrayList<>());
      access.when(() -> ValidateUserAccessToWebPageCommand.hasAccess(any(), any())).thenReturn(true);

      new SitemapServlet().doGet(request, response);
    }

    verify(response).setHeader("Content-Encoding", "gzip");

    ByteArrayOutputStream decompressed = new ByteArrayOutputStream();
    try (GZIPInputStream gis = new GZIPInputStream(new ByteArrayInputStream(capturedOutput.toByteArray()))) {
      gis.transferTo(decompressed);
    }
    assertTrue(decompressed.toString("UTF-8").contains("<loc>https://example.org/about</loc>"),
        "the decompressed body must still be the real sitemap content");
  }

  private static List<WebPage> manyWebPages(int count) {
    List<WebPage> pages = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      pages.add(webPage("/page-" + i, null, null));
    }
    return pages;
  }

  private String runDoGetWithPage(String page, List<WebPage> webPageList) throws Exception {
    HttpServletRequest request = mock(HttpServletRequest.class);
    when(request.getParameter("page")).thenReturn(page);
    HttpServletResponse response = mock(HttpServletResponse.class);
    StringWriter body = new StringWriter();
    when(response.getWriter()).thenReturn(new PrintWriter(body));

    try (MockedStatic<LoadSitePropertyCommand> siteProps = mockStatic(LoadSitePropertyCommand.class);
        MockedStatic<WebPageRepository> webPageRepository = mockStatic(WebPageRepository.class);
        MockedStatic<ItemRepository> itemRepository = mockStatic(ItemRepository.class);
        MockedStatic<ValidateUserAccessToWebPageCommand> access = mockStatic(ValidateUserAccessToWebPageCommand.class)) {
      siteProps.when(() -> LoadSitePropertyCommand.loadAsMap("site")).thenReturn(siteProperties(true, true));
      webPageRepository.when(() -> WebPageRepository.findAll(any(), any())).thenReturn(webPageList);
      itemRepository.when(() -> ItemRepository.findAll(any(), any())).thenReturn(new ArrayList<>());
      access.when(() -> ValidateUserAccessToWebPageCommand.hasAccess(any(), any())).thenReturn(true);

      new SitemapServlet().doGet(request, response);
    }

    return body.toString();
  }

  private HttpServletResponse runDoGetForResponseWithPage(String page, List<WebPage> webPageList) throws Exception {
    HttpServletRequest request = mock(HttpServletRequest.class);
    when(request.getParameter("page")).thenReturn(page);
    HttpServletResponse response = mock(HttpServletResponse.class);
    when(response.getWriter()).thenReturn(new PrintWriter(new StringWriter()));

    try (MockedStatic<LoadSitePropertyCommand> siteProps = mockStatic(LoadSitePropertyCommand.class);
        MockedStatic<WebPageRepository> webPageRepository = mockStatic(WebPageRepository.class);
        MockedStatic<ItemRepository> itemRepository = mockStatic(ItemRepository.class);
        MockedStatic<ValidateUserAccessToWebPageCommand> access = mockStatic(ValidateUserAccessToWebPageCommand.class)) {
      siteProps.when(() -> LoadSitePropertyCommand.loadAsMap("site")).thenReturn(siteProperties(true, true));
      webPageRepository.when(() -> WebPageRepository.findAll(any(), any())).thenReturn(webPageList);
      itemRepository.when(() -> ItemRepository.findAll(any(), any())).thenReturn(new ArrayList<>());
      access.when(() -> ValidateUserAccessToWebPageCommand.hasAccess(any(), any())).thenReturn(true);

      new SitemapServlet().doGet(request, response);
    }
    return response;
  }

  @Test
  void doGetDoesNotPaginateWhenAtExactlyTheLimit() throws Exception {
    // MAX_URLS_PER_SITEMAP - 1 web pages + the homepage = exactly the limit
    List<WebPage> pages = manyWebPages(SitemapServlet.MAX_URLS_PER_SITEMAP - 1);
    String body = runDoGet(siteProperties(true, true), pages, new ArrayList<>());

    assertTrue(body.contains("<urlset"), "at exactly the limit, a single file is still enough: " + body.substring(0, 200));
    assertFalse(body.contains("<sitemapindex"));
  }

  @Test
  void doGetWritesASitemapIndexWhenTotalUrlsExceedsTheLimit() throws Exception {
    // MAX_URLS_PER_SITEMAP web pages + the homepage = one over the limit, needs exactly 2 pages
    List<WebPage> pages = manyWebPages(SitemapServlet.MAX_URLS_PER_SITEMAP);
    String body = runDoGet(siteProperties(true, true), pages, new ArrayList<>());

    assertTrue(body.contains("<sitemapindex"), "must switch to a sitemap index once over the limit: " + body.substring(0, 200));
    assertFalse(body.contains("<urlset"), "must not also emit a flat urlset: " + body.substring(0, 200));
    assertTrue(body.contains("<loc>https://example.org/sitemap.xml?page=1</loc>"));
    assertTrue(body.contains("<loc>https://example.org/sitemap.xml?page=2</loc>"));
    assertFalse(body.contains("page=3"), "one URL over the limit needs exactly 2 pages, not 3: " + body);
  }

  @Test
  void doGetServesEachChunkAsAUrlsetWithTheRequestedPage() throws Exception {
    List<WebPage> pages = manyWebPages(SitemapServlet.MAX_URLS_PER_SITEMAP);
    int last = SitemapServlet.MAX_URLS_PER_SITEMAP - 1;

    String firstPage = runDoGetWithPage("1", pages);
    assertTrue(firstPage.contains("<urlset"));
    assertTrue(firstPage.contains("<loc>https://example.org/</loc>"), "the homepage is entry #1, so it belongs on page 1");
    assertTrue(firstPage.contains("<loc>https://example.org/page-" + (last - 1) + "</loc>"));
    assertFalse(firstPage.contains("<loc>https://example.org/page-" + last + "</loc>"),
        "the last web page must roll over onto page 2, not stay on page 1");

    String secondPage = runDoGetWithPage("2", pages);
    assertTrue(secondPage.contains("<urlset"));
    assertTrue(secondPage.contains("<loc>https://example.org/page-" + last + "</loc>"));
    assertFalse(secondPage.contains("<loc>https://example.org/</loc>"), "the homepage belongs on page 1 only");
  }

  @Test
  void doGetReturns404ForAnOutOfRangePageParameter() throws Exception {
    List<WebPage> pages = manyWebPages(SitemapServlet.MAX_URLS_PER_SITEMAP); // exactly 2 pages
    HttpServletResponse response = runDoGetForResponseWithPage("3", pages);
    verify(response).setStatus(HttpServletResponse.SC_NOT_FOUND);
  }

  @Test
  void doGetReturns404ForPageZero() throws Exception {
    List<WebPage> pages = manyWebPages(SitemapServlet.MAX_URLS_PER_SITEMAP);
    HttpServletResponse response = runDoGetForResponseWithPage("0", pages);
    verify(response).setStatus(HttpServletResponse.SC_NOT_FOUND);
  }

  @Test
  void doGetReturns404ForANonNumericPageParameter() throws Exception {
    List<WebPage> pages = manyWebPages(SitemapServlet.MAX_URLS_PER_SITEMAP);
    HttpServletResponse response = runDoGetForResponseWithPage("not-a-number", pages);
    verify(response).setStatus(HttpServletResponse.SC_NOT_FOUND);
  }

  @Test
  void doGetReturns404ForAPageParameterWhenNoPaginationIsNeeded() throws Exception {
    // Well under the limit -- ?page=1 doesn't exist as its own resource when unpaginated
    List<WebPage> pages = new ArrayList<>();
    pages.add(webPage("/about", null, null));
    HttpServletResponse response = runDoGetForResponseWithPage("1", pages);
    verify(response).setStatus(HttpServletResponse.SC_NOT_FOUND);
  }

  @Test
  void doGetReturns500AndDoesNotThrowWhenSitePropertiesFail() throws Exception {
    HttpServletRequest request = mock(HttpServletRequest.class);
    HttpServletResponse response = mock(HttpServletResponse.class);
    when(response.getWriter()).thenReturn(new PrintWriter(new StringWriter()));

    try (MockedStatic<LoadSitePropertyCommand> siteProps = mockStatic(LoadSitePropertyCommand.class)) {
      siteProps.when(() -> LoadSitePropertyCommand.loadAsMap("site")).thenThrow(new RuntimeException("db unavailable"));
      new SitemapServlet().doGet(request, response);
    }

    verify(response).setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
  }

  private static CalendarEvent calendarEvent(String uniqueId) {
    CalendarEvent calendarEvent = new CalendarEvent();
    calendarEvent.setUniqueId(uniqueId);
    calendarEvent.setTitle("Sea Air Space");
    calendarEvent.setModified(Timestamp.valueOf("2026-03-15 12:30:00"));
    return calendarEvent;
  }

  private String runDoGetWithCalendarEvents(List<CalendarEvent> calendarEvents,
      ArgumentCaptor<CalendarEventSpecification> specCaptor) throws Exception {
    HttpServletRequest request = mock(HttpServletRequest.class);
    HttpServletResponse response = mock(HttpServletResponse.class);
    StringWriter body = new StringWriter();
    when(response.getWriter()).thenReturn(new PrintWriter(body));

    try (MockedStatic<LoadSitePropertyCommand> siteProps = mockStatic(LoadSitePropertyCommand.class);
        MockedStatic<WebPageRepository> webPageRepository = mockStatic(WebPageRepository.class);
        MockedStatic<ItemRepository> itemRepository = mockStatic(ItemRepository.class);
        MockedStatic<CalendarEventRepository> calendarEventRepository = mockStatic(CalendarEventRepository.class);
        MockedStatic<ValidateUserAccessToWebPageCommand> access = mockStatic(ValidateUserAccessToWebPageCommand.class)) {
      siteProps.when(() -> LoadSitePropertyCommand.loadAsMap("site")).thenReturn(siteProperties(true, true));
      webPageRepository.when(() -> WebPageRepository.findAll(any(), any())).thenReturn(new ArrayList<>());
      itemRepository.when(() -> ItemRepository.findAll(any(), any())).thenReturn(new ArrayList<>());
      access.when(() -> ValidateUserAccessToWebPageCommand.hasAccess(any(), any())).thenReturn(true);
      calendarEventRepository
          .when(() -> CalendarEventRepository.findAll(specCaptor.capture(), any()))
          .thenReturn(calendarEvents);

      new SitemapServlet().doGet(request, response);
    }

    return body.toString();
  }

  @Test
  void doGetIncludesCalendarEventsAtTheirSingleEventUrl() throws Exception {
    // Calendar events were absent from the sitemap entirely before issue #1181, so
    // /calendar-event/... URLs were discoverable only by following a link out of a calendar widget
    String xml = runDoGetWithCalendarEvents(List.of(calendarEvent("sea-air-space-2026")),
        ArgumentCaptor.forClass(CalendarEventSpecification.class));

    assertTrue(xml.contains("https://example.org/calendar-event/sea-air-space-2026"),
        "expected the event URL in the sitemap, got: " + xml);
  }

  @Test
  void doGetSkipsACalendarEventWithNoUniqueId() throws Exception {
    // A uniqueId-less event has no resolvable URL; emitting siteUrl + "/calendar-event/null"
    // would point crawlers at a guaranteed 404
    String xml = runDoGetWithCalendarEvents(List.of(calendarEvent(null)),
        ArgumentCaptor.forClass(CalendarEventSpecification.class));

    assertFalse(xml.contains("/calendar-event/"), "expected no event URL at all, got: " + xml);
  }

  @Test
  void doGetQueriesCalendarEventsWithAllThreeVisibilityFilters() throws Exception {
    // The load-bearing assertion for this feature. calendarEnabledOnly mirrors the check
    // CalendarEventDetailsWidget performs before it will render an event, so the sitemap can
    // never advertise a URL that answers 404. publishedOnly/archivedOnly are deliberately
    // stricter than that widget -- sitemap.xml has leaked non-public records before, and
    // advertising less than is reachable is the only safe direction for this file.
    ArgumentCaptor<CalendarEventSpecification> specCaptor =
        ArgumentCaptor.forClass(CalendarEventSpecification.class);

    runDoGetWithCalendarEvents(List.of(calendarEvent("sea-air-space-2026")), specCaptor);

    CalendarEventSpecification spec = specCaptor.getValue();
    assertTrue(spec.isCalendarEnabledOnly(), "calendarEnabledOnly must be set");
    assertEquals(DataConstants.TRUE, spec.getPublishedOnly(), "publishedOnly must be set");
    assertEquals(DataConstants.FALSE, spec.getArchivedOnly(), "archivedOnly must be false");
  }
}
