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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import com.simisinc.platform.application.admin.LoadSitePropertyCommand;
import com.simisinc.platform.application.cms.ValidateUserAccessToWebPageCommand;
import com.simisinc.platform.domain.model.cms.Blog;
import com.simisinc.platform.domain.model.cms.BlogPost;
import com.simisinc.platform.infrastructure.persistence.cms.BlogPostRepository;
import com.simisinc.platform.infrastructure.database.DataConstraints;
import com.simisinc.platform.infrastructure.persistence.cms.BlogPostSpecification;
import com.simisinc.platform.infrastructure.persistence.cms.BlogRepository;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Atom feed for blog posts (issue #1182).
 */
class FeedServletTest {

  private static Map<String, String> siteProperties(boolean online, boolean feedEnabled) {
    Map<String, String> properties = new HashMap<>();
    properties.put("site.url", "https://example.org");
    properties.put("site.name", "Example");
    properties.put("site.online", String.valueOf(online));
    properties.put("site.feed.xml", String.valueOf(feedEnabled));
    return properties;
  }

  private static Blog blog(long id, String uniqueId, boolean enabled) {
    Blog blog = new Blog();
    blog.setId(id);
    blog.setUniqueId(uniqueId);
    blog.setName("News");
    blog.setEnabled(enabled);
    return blog;
  }

  private static BlogPost post(long blogId, String uniqueId, String title) {
    BlogPost post = new BlogPost();
    post.setBlogId(blogId);
    post.setUniqueId(uniqueId);
    post.setTitle(title);
    post.setModified(Timestamp.valueOf("2026-03-15 12:30:00"));
    post.setStartDate(Timestamp.valueOf("2026-03-14 09:00:00"));
    return post;
  }

  /** Runs doGet with the repositories mocked; returns the response body. */
  private String runDoGet(Map<String, String> properties, String pathInfo, List<BlogPost> posts,
      Blog blogByUniqueId, Blog blogById, HttpServletResponse response,
      ArgumentCaptor<BlogPostSpecification> specCaptor) throws Exception {
    HttpServletRequest request = mock(HttpServletRequest.class);
    when(request.getPathInfo()).thenReturn(pathInfo);
    StringWriter body = new StringWriter();
    when(response.getWriter()).thenReturn(new PrintWriter(body));

    try (MockedStatic<LoadSitePropertyCommand> siteProps = mockStatic(LoadSitePropertyCommand.class);
        MockedStatic<BlogPostRepository> blogPostRepository = mockStatic(BlogPostRepository.class);
        MockedStatic<BlogRepository> blogRepository = mockStatic(BlogRepository.class);
        MockedStatic<ValidateUserAccessToWebPageCommand> access = mockStatic(ValidateUserAccessToWebPageCommand.class)) {
      // Every blog here is open to a signed-out visitor. The tests about a blog that is not
      // stub this themselves instead of using the shared helpers.
      access.when(() -> ValidateUserAccessToWebPageCommand.hasAccess(any(), any())).thenReturn(true);
      siteProps.when(() -> LoadSitePropertyCommand.loadAsMap("site")).thenReturn(properties);
      blogRepository.when(() -> BlogRepository.findByUniqueId(any())).thenReturn(blogByUniqueId);
      blogRepository.when(() -> BlogRepository.findById(org.mockito.ArgumentMatchers.anyLong()))
          .thenReturn(blogById);
      if (specCaptor != null) {
        blogPostRepository.when(() -> BlogPostRepository.findAll(specCaptor.capture(), any())).thenReturn(posts);
      } else {
        blogPostRepository.when(() -> BlogPostRepository.findAll(any(), any())).thenReturn(posts);
      }

      new FeedServlet().doGet(request, response);
    }

    return body.toString();
  }

  private String runDoGetCapturingConstraints(List<BlogPost> posts, Blog blog,
      ArgumentCaptor<DataConstraints> constraintsCaptor) throws Exception {
    HttpServletRequest request = mock(HttpServletRequest.class);
    when(request.getPathInfo()).thenReturn(null);
    HttpServletResponse response = mock(HttpServletResponse.class);
    StringWriter body = new StringWriter();
    when(response.getWriter()).thenReturn(new PrintWriter(body));

    try (MockedStatic<LoadSitePropertyCommand> siteProps = mockStatic(LoadSitePropertyCommand.class);
        MockedStatic<BlogPostRepository> blogPostRepository = mockStatic(BlogPostRepository.class);
        MockedStatic<BlogRepository> blogRepository = mockStatic(BlogRepository.class);
        MockedStatic<ValidateUserAccessToWebPageCommand> access = mockStatic(ValidateUserAccessToWebPageCommand.class)) {
      access.when(() -> ValidateUserAccessToWebPageCommand.hasAccess(any(), any())).thenReturn(true);
      siteProps.when(() -> LoadSitePropertyCommand.loadAsMap("site")).thenReturn(siteProperties(true, true));
      blogRepository.when(() -> BlogRepository.findByUniqueId(any())).thenReturn(blog);
      blogRepository.when(() -> BlogRepository.findById(org.mockito.ArgumentMatchers.anyLong())).thenReturn(blog);
      blogPostRepository.when(() -> BlogPostRepository.findAll(any(), constraintsCaptor.capture()))
          .thenReturn(posts);
      new FeedServlet().doGet(request, response);
    }
    return body.toString();
  }

  private String runSiteWideFeed(Map<String, String> properties, List<BlogPost> posts, Blog blog)
      throws Exception {
    return runDoGet(properties, null, posts, blog, blog, mock(HttpServletResponse.class), null);
  }

  /** doGet with a caller-supplied request, so conditional headers can be set on it. */
  private String runDoGetWithRequest(HttpServletRequest request, HttpServletResponse response,
      List<BlogPost> posts, Blog blog) throws Exception {
    when(request.getPathInfo()).thenReturn(null);
    StringWriter body = new StringWriter();
    when(response.getWriter()).thenReturn(new PrintWriter(body));
    try (MockedStatic<LoadSitePropertyCommand> siteProps = mockStatic(LoadSitePropertyCommand.class);
        MockedStatic<BlogPostRepository> blogPostRepository = mockStatic(BlogPostRepository.class);
        MockedStatic<BlogRepository> blogRepository = mockStatic(BlogRepository.class);
        MockedStatic<ValidateUserAccessToWebPageCommand> access = mockStatic(ValidateUserAccessToWebPageCommand.class)) {
      access.when(() -> ValidateUserAccessToWebPageCommand.hasAccess(any(), any())).thenReturn(true);
      siteProps.when(() -> LoadSitePropertyCommand.loadAsMap("site")).thenReturn(siteProperties(true, true));
      blogRepository.when(() -> BlogRepository.findByUniqueId(any())).thenReturn(blog);
      blogRepository.when(() -> BlogRepository.findById(org.mockito.ArgumentMatchers.anyLong())).thenReturn(blog);
      blogPostRepository.when(() -> BlogPostRepository.findAll(any(), any())).thenReturn(posts);
      new FeedServlet().doGet(request, response);
    }
    return body.toString();
  }

  /** The ETag the servlet computes for this exact set of posts. */
  private String etagFor(List<BlogPost> posts, Blog blog) throws Exception {
    HttpServletResponse response = mock(HttpServletResponse.class);
    runDoGetWithRequest(mock(HttpServletRequest.class), response, posts, blog);
    ArgumentCaptor<String> etag = ArgumentCaptor.forClass(String.class);
    verify(response).setHeader(eq("ETag"), etag.capture());
    return etag.getValue();
  }

  // --- conditional requests (#2042) ---

  @Test
  void doGetSetsAnETagAndLastModifiedSoAReaderCanRevalidate() throws Exception {
    Blog blog = blog(1L, "news", true);
    HttpServletResponse response = mock(HttpServletResponse.class);
    runDoGetWithRequest(mock(HttpServletRequest.class), response,
        List.of(post(1L, "a-post", "A Post")), blog);

    ArgumentCaptor<String> etag = ArgumentCaptor.forClass(String.class);
    verify(response).setHeader(eq("ETag"), etag.capture());
    assertTrue(etag.getValue().startsWith("\"") && etag.getValue().endsWith("\""),
        "ETag must be a quoted entity tag: " + etag.getValue());
    verify(response).setDateHeader(eq("Last-Modified"),
        eq(Timestamp.valueOf("2026-03-15 12:30:00").getTime()));
  }

  @Test
  void lastModifiedMatchesTheFeedLevelUpdatedElement() throws Exception {
    // The two are the same value by construction. If they ever diverge, a reader revalidating
    // against Last-Modified would be answered about a date the document never advertised.
    Blog blog = blog(1L, "news", true);
    HttpServletResponse response = mock(HttpServletResponse.class);
    String xml = runDoGetWithRequest(mock(HttpServletRequest.class), response,
        List.of(post(1L, "a-post", "A Post")), blog);

    ArgumentCaptor<Long> lastModified = ArgumentCaptor.forClass(Long.class);
    verify(response).setDateHeader(eq("Last-Modified"), lastModified.capture());
    assertTrue(xml.contains("<updated>"), "feed should carry a feed-level updated element");
    assertEquals(Timestamp.valueOf("2026-03-15 12:30:00").getTime(), lastModified.getValue());
  }

  @Test
  void doGetReturns304WhenIfNoneMatchMatchesTheCurrentETag() throws Exception {
    Blog blog = blog(1L, "news", true);
    List<BlogPost> posts = List.of(post(1L, "a-post", "A Post"));
    String etag = etagFor(posts, blog);

    HttpServletRequest request = mock(HttpServletRequest.class);
    when(request.getHeader("If-None-Match")).thenReturn(etag);
    HttpServletResponse response = mock(HttpServletResponse.class);
    String body = runDoGetWithRequest(request, response, posts, blog);

    verify(response).setStatus(HttpServletResponse.SC_NOT_MODIFIED);
    assertEquals("", body, "a 304 must not carry a body");
  }

  @Test
  void doGetReturns200WhenIfNoneMatchIsAStaleETag() throws Exception {
    Blog blog = blog(1L, "news", true);
    HttpServletRequest request = mock(HttpServletRequest.class);
    when(request.getHeader("If-None-Match")).thenReturn("\"a-tag-from-an-older-feed\"");
    HttpServletResponse response = mock(HttpServletResponse.class);
    String body = runDoGetWithRequest(request, response, List.of(post(1L, "a-post", "A Post")), blog);

    verify(response, never()).setStatus(HttpServletResponse.SC_NOT_MODIFIED);
    assertTrue(body.contains("<feed"), "a stale validator must be answered with the document");
  }

  @Test
  void doGetReturns304WhenIfModifiedSinceIsAtOrAfterTheNewestEntry() throws Exception {
    Blog blog = blog(1L, "news", true);
    HttpServletRequest request = mock(HttpServletRequest.class);
    when(request.getDateHeader("If-Modified-Since"))
        .thenReturn(Timestamp.valueOf("2026-03-15 12:30:00").getTime());
    HttpServletResponse response = mock(HttpServletResponse.class);
    runDoGetWithRequest(request, response, List.of(post(1L, "a-post", "A Post")), blog);

    verify(response).setStatus(HttpServletResponse.SC_NOT_MODIFIED);
  }

  @Test
  void doGetReturns200WhenIfModifiedSinceIsOlderThanTheNewestEntry() throws Exception {
    Blog blog = blog(1L, "news", true);
    HttpServletRequest request = mock(HttpServletRequest.class);
    when(request.getDateHeader("If-Modified-Since"))
        .thenReturn(Timestamp.valueOf("2026-01-01 00:00:00").getTime());
    HttpServletResponse response = mock(HttpServletResponse.class);
    String body = runDoGetWithRequest(request, response, List.of(post(1L, "a-post", "A Post")), blog);

    verify(response, never()).setStatus(HttpServletResponse.SC_NOT_MODIFIED);
    assertTrue(body.contains("<feed"));
  }

  @Test
  void theETagChangesWhenAPostLeavesTheFeedEvenThoughTheNewestTimestampDoesNot() throws Exception {
    // The reason the tag hashes the body instead of the newest timestamp. Excluding an older post
    // from syndication (#1419) shortens the feed without moving its newest entry, so a
    // timestamp-derived validator would answer 304 and the reader would keep showing the post.
    Blog blog = blog(1L, "news", true);
    BlogPost newest = post(1L, "newest", "Newest");
    BlogPost older = post(1L, "older", "Older");
    older.setModified(Timestamp.valueOf("2026-02-01 08:00:00"));
    older.setStartDate(Timestamp.valueOf("2026-02-01 08:00:00"));

    String withBoth = etagFor(List.of(newest, older), blog);
    String withoutOlder = etagFor(List.of(newest), blog);

    assertNotEquals(withBoth, withoutOlder,
        "dropping a post must change the validator even when the newest entry is untouched");
  }

  @Test
  void doGet404sWhenTheSiteIsNotOnline() throws Exception {
    // Same gate SitemapServlet applies: a site an admin has not taken online should not syndicate
    HttpServletResponse response = mock(HttpServletResponse.class);
    runDoGet(siteProperties(false, true), null, new ArrayList<>(), null, null, response, null);
    verify(response).setStatus(HttpServletResponse.SC_NOT_FOUND);
  }

  @Test
  void doGet404sWhenTheFeedPropertyIsOff() throws Exception {
    // site.feed.xml defaults to false, so syndication stays opt-in
    HttpServletResponse response = mock(HttpServletResponse.class);
    runDoGet(siteProperties(true, false), null, new ArrayList<>(), null, null, response, null);
    verify(response).setStatus(HttpServletResponse.SC_NOT_FOUND);
  }

  @Test
  void doGet404sWhenSiteUrlIsBlank() throws Exception {
    Map<String, String> properties = siteProperties(true, true);
    properties.remove("site.url");
    HttpServletResponse response = mock(HttpServletResponse.class);
    runDoGet(properties, null, new ArrayList<>(), null, null, response, null);
    verify(response).setStatus(HttpServletResponse.SC_NOT_FOUND);
  }

  @Test
  void doGetEmitsAnAtomDocumentWithAnEntryPerPost() throws Exception {
    Blog blog = blog(1L, "news", true);
    String xml = runSiteWideFeed(siteProperties(true, true), List.of(post(1L, "first-post", "First Post")), blog);

    assertTrue(xml.contains("<feed xmlns=\"http://www.w3.org/2005/Atom\">"), xml);
    assertTrue(xml.contains("<title>First Post</title>"), xml);
    assertTrue(xml.contains("https://example.org/news/first-post"), xml);
    assertTrue(xml.contains("<link rel=\"self\" href=\"https://example.org/feed.xml\"/>"), xml);
  }

  @Test
  void doGetQueriesPostsWithTheSameVisibilityFiltersAsTheSitemap() throws Exception {
    // A feed that syndicates a post the site will not show is a content leak, not a convenience
    ArgumentCaptor<BlogPostSpecification> specCaptor = ArgumentCaptor.forClass(BlogPostSpecification.class);
    Blog blog = blog(1L, "news", true);

    runDoGet(siteProperties(true, true), null, List.of(post(1L, "first-post", "First Post")), blog, blog,
        mock(HttpServletResponse.class), specCaptor);

    BlogPostSpecification spec = specCaptor.getValue();
    assertEquals(DataConstants.TRUE, spec.getPublishedOnly(), "publishedOnly must be set");
    assertEquals(DataConstants.FALSE, spec.getArchivedOnly(), "archivedOnly must be false");
  }

  @Test
  void doGetLeavesOutPostsFlaggedToSkipTheFeed() throws Exception {
    // #1419: a post can opt out of syndication while staying published and searchable. Archiving
    // would hide it from the site too, which is a different editorial decision.
    ArgumentCaptor<BlogPostSpecification> specCaptor = ArgumentCaptor.forClass(BlogPostSpecification.class);
    Blog blog = blog(1L, "news", true);

    runDoGet(siteProperties(true, true), null, List.of(post(1L, "first-post", "First Post")), blog, blog,
        mock(HttpServletResponse.class), specCaptor);

    assertEquals(DataConstants.FALSE, specCaptor.getValue().getExcludedFromFeed(),
        "the feed must ask for posts that have not opted out");
  }

  @Test
  void doGetSkipsAPostWhoseBlogIsDisabled() throws Exception {
    // A disabled blog's posts are not public even when the post itself is published
    Blog disabled = blog(1L, "news", false);
    String xml = runSiteWideFeed(siteProperties(true, true), List.of(post(1L, "first-post", "First Post")), disabled);

    assertFalse(xml.contains("first-post"), xml);
  }

  @Test
  void doGet404sForAPerBlogFeedNamingAnUnknownBlog() throws Exception {
    // Quietly serving the site-wide feed instead would be worse than saying no
    HttpServletResponse response = mock(HttpServletResponse.class);
    runDoGet(siteProperties(true, true), "/missing.xml", new ArrayList<>(), null, null, response, null);
    verify(response).setStatus(HttpServletResponse.SC_NOT_FOUND);
  }

  @Test
  void doGet404sForAPerBlogFeedNamingADisabledBlog() throws Exception {
    HttpServletResponse response = mock(HttpServletResponse.class);
    runDoGet(siteProperties(true, true), "/news.xml", new ArrayList<>(), blog(1L, "news", false), null,
        response, null);
    verify(response).setStatus(HttpServletResponse.SC_NOT_FOUND);
  }

  // --- posts a signed-out visitor cannot read ---

  private static final long ONE_DAY = 24L * 60L * 60L * 1000L;

  private static Timestamp daysFromNow(int days) {
    return new Timestamp(System.currentTimeMillis() + days * ONE_DAY);
  }

  @Test
  void doGetLeavesOutAPostOutsideItsDates() throws Exception {
    // The site's own post list (BlogPostListWidget) shows a post only from its start date until
    // its end date. A feed carries the post's title and summary, so syndicating one earlier
    // publishes it ahead of its date, and syndicating one later keeps publishing what the site
    // has taken down.
    BlogPost notYet = post(1L, "embargoed-announcement", "Embargoed Announcement");
    notYet.setStartDate(daysFromNow(1));
    BlogPost over = post(1L, "last-years-offer", "Last Year's Offer");
    over.setStartDate(daysFromNow(-30));
    over.setEndDate(daysFromNow(-1));
    BlogPost running = post(1L, "this-months-offer", "This Month's Offer");
    running.setStartDate(daysFromNow(-1));
    running.setEndDate(daysFromNow(1));
    BlogPost unscheduled = post(1L, "welcome-post", "Welcome");
    unscheduled.setStartDate(null);
    unscheduled.setPublished(Timestamp.valueOf("2026-03-14 09:00:00"));
    Blog blog = blog(1L, "news", true);

    String xml = runSiteWideFeed(siteProperties(true, true), List.of(notYet, over, running, unscheduled), blog);

    assertFalse(xml.contains("embargoed-announcement"), "a post must not be syndicated before its start date: " + xml);
    assertFalse(xml.contains("Embargoed Announcement"), xml);
    assertFalse(xml.contains("last-years-offer"), "a post must not be syndicated after its end date: " + xml);
    assertTrue(xml.contains("https://example.org/news/this-months-offer"), "a post inside its dates must still appear: " + xml);
    assertTrue(xml.contains("https://example.org/news/welcome-post"), "a post with no start date must still appear: " + xml);
  }

  @Test
  void doGetLeavesOutPostsOfABlogAGuestCannotOpen() throws Exception {
    // A blog's posts are served by a web page record like any other page -- "/staff-news/a-post"
    // resolves to the "/staff-news/*" page -- so they carry that page's internal flag and its role
    // and group restrictions. A published post in an enabled blog says nothing about whether a
    // signed-out visitor may read it, and a feed hands its title and summary to anyone who asks.
    Blog staffNews = blog(1L, "staff-news", true);
    Blog news = blog(2L, "news", true);
    List<BlogPost> posts = List.of(
        post(1L, "reorganization", "Reorganization"),
        post(2L, "first-post", "First Post"),
        post(1L, "office-move", "Office Move"));

    HttpServletRequest request = mock(HttpServletRequest.class);
    when(request.getPathInfo()).thenReturn(null);
    HttpServletResponse response = mock(HttpServletResponse.class);
    StringWriter body = new StringWriter();
    when(response.getWriter()).thenReturn(new PrintWriter(body));

    try (MockedStatic<LoadSitePropertyCommand> siteProps = mockStatic(LoadSitePropertyCommand.class);
        MockedStatic<BlogPostRepository> blogPostRepository = mockStatic(BlogPostRepository.class);
        MockedStatic<BlogRepository> blogRepository = mockStatic(BlogRepository.class);
        MockedStatic<ValidateUserAccessToWebPageCommand> access = mockStatic(ValidateUserAccessToWebPageCommand.class)) {
      siteProps.when(() -> LoadSitePropertyCommand.loadAsMap("site")).thenReturn(siteProperties(true, true));
      blogRepository.when(() -> BlogRepository.findById(anyLong()))
          .thenAnswer(invocation -> ((Long) invocation.getArgument(0)) == 1L ? staffNews : news);
      blogPostRepository.when(() -> BlogPostRepository.findAll(any(), any())).thenReturn(posts);
      // Answered only for a signed-out session: the question is what a guest may read, whoever
      // happens to be requesting the feed. Anything else gets the mock's default, false.
      access.when(() -> ValidateUserAccessToWebPageCommand.hasAccess(eq("/news/*"),
          argThat(session -> session != null && !session.isLoggedIn()))).thenReturn(true);
      access.when(() -> ValidateUserAccessToWebPageCommand.hasAccess(eq("/staff-news/*"), any())).thenReturn(false);

      new FeedServlet().doGet(request, response);

      // Access belongs to the blog's page, not to each post, so it is asked once per blog
      access.verify(() -> ValidateUserAccessToWebPageCommand.hasAccess(eq("/staff-news/*"), any()));
    }

    String xml = body.toString();
    assertTrue(xml.contains("https://example.org/news/first-post"), "a blog a guest can open must still appear: " + xml);
    assertFalse(xml.contains("staff-news"), "a blog a guest cannot open must not be syndicated: " + xml);
    assertFalse(xml.contains("Reorganization"), xml);
    assertFalse(xml.contains("Office Move"), xml);
  }

  @Test
  void doGet404sForAPerBlogFeedNamingABlogAGuestCannotOpen() throws Exception {
    // The same answer a disabled blog gets. An empty feed would still carry the blog's name.
    Blog staffNews = blog(1L, "staff-news", true);
    HttpServletRequest request = mock(HttpServletRequest.class);
    when(request.getPathInfo()).thenReturn("/staff-news");
    HttpServletResponse response = mock(HttpServletResponse.class);
    StringWriter body = new StringWriter();
    when(response.getWriter()).thenReturn(new PrintWriter(body));

    try (MockedStatic<LoadSitePropertyCommand> siteProps = mockStatic(LoadSitePropertyCommand.class);
        MockedStatic<BlogPostRepository> blogPostRepository = mockStatic(BlogPostRepository.class);
        MockedStatic<BlogRepository> blogRepository = mockStatic(BlogRepository.class);
        MockedStatic<ValidateUserAccessToWebPageCommand> access = mockStatic(ValidateUserAccessToWebPageCommand.class)) {
      siteProps.when(() -> LoadSitePropertyCommand.loadAsMap("site")).thenReturn(siteProperties(true, true));
      blogRepository.when(() -> BlogRepository.findByUniqueId("staff-news")).thenReturn(staffNews);
      blogRepository.when(() -> BlogRepository.findById(anyLong())).thenReturn(staffNews);
      blogPostRepository.when(() -> BlogPostRepository.findAll(any(), any()))
          .thenReturn(List.of(post(1L, "reorganization", "Reorganization")));
      access.when(() -> ValidateUserAccessToWebPageCommand.hasAccess(eq("/staff-news/*"), any())).thenReturn(false);

      new FeedServlet().doGet(request, response);
    }

    verify(response).setStatus(HttpServletResponse.SC_NOT_FOUND);
    assertEquals("", body.toString(), "nothing about the blog may be written");
    verify(response, never()).setHeader(eq("Cache-Control"), org.mockito.ArgumentMatchers.anyString());
  }

  @Test
  void doGetPerBlogFeedPointsSelfAtThePerBlogUrl() throws Exception {
    // The bare /feed/{blogUniqueId} spelling, which is what main.jsp advertises to readers and so
    // what they actually fetch. Naming the ".xml" spelling here instead made the W3C validator
    // report "Self reference doesn't match document location".
    Blog blog = blog(1L, "news", true);
    String xml = runDoGet(siteProperties(true, true), "/news.xml",
        List.of(post(1L, "first-post", "First Post")), blog, blog, mock(HttpServletResponse.class), null);

    assertTrue(xml.contains("<link rel=\"self\" href=\"https://example.org/feed/news\"/>"), xml);
    assertTrue(xml.contains("<title>Example - News</title>"), xml);
  }

  @Test
  void doGetPerBlogFeedKeepsTheXmlSpellingAsItsPermanentId() throws Exception {
    // <id> must not follow rel="self" to the bare URL: it is the feed's permanent identity, and a
    // reader keying on it would treat a changed id as a new publication and re-notify subscribers
    // about entries they have already read. Atom does not require the two to agree.
    Blog blog = blog(1L, "news", true);
    String xml = runDoGet(siteProperties(true, true), "/news.xml",
        List.of(post(1L, "first-post", "First Post")), blog, blog, mock(HttpServletResponse.class), null);

    assertTrue(xml.contains("<id>https://example.org/feed/news.xml</id>"), xml);
  }

  @Test
  void doGetCarriesAFeedLevelAuthorSoEntriesDoNotNeedTheirOwn() throws Exception {
    // Atom requires an author on every entry unless the feed carries one (RFC 4287 4.1.2). Without
    // either the document does not validate -- the W3C validator reported "Missing entry element:
    // author" once per entry -- and a strict reader may refuse it.
    Blog blog = blog(1L, "news", true);
    String xml = runSiteWideFeed(siteProperties(true, true), List.of(post(1L, "first-post", "First Post")), blog);

    assertTrue(xml.contains("<author>"), xml);
    assertTrue(xml.contains("<name>Example</name>"), xml);
    assertTrue(xml.indexOf("<author>") < xml.indexOf("<entry>"),
        "the author must sit at feed level, not inside an entry: " + xml);
  }

  @Test
  void doGetFeedLevelAuthorIsNamedEvenWithoutASiteName() throws Exception {
    // site.name is optional, and an empty <name> would fail validation just as its absence does
    Map<String, String> properties = siteProperties(true, true);
    properties.remove("site.name");
    Blog blog = blog(1L, "news", true);

    String xml = runSiteWideFeed(properties, List.of(post(1L, "first-post", "First Post")), blog);

    assertTrue(xml.contains("<name>Site</name>"), xml);
  }

  @Test
  void blogUniqueIdFromTolerantOfSuffixAndSlashes() {
    assertEquals("news", FeedServlet.blogUniqueIdFrom("/news.xml"));
    assertEquals("news", FeedServlet.blogUniqueIdFrom("/news"));
    assertEquals("news", FeedServlet.blogUniqueIdFrom("/news/"));
    assertEquals("news", FeedServlet.blogUniqueIdFrom("/news.XML"));
  }

  @Test
  void blogUniqueIdFromRejectsPathsThatNameNoSingleBlog() {
    assertNull(FeedServlet.blogUniqueIdFrom(null));
    assertNull(FeedServlet.blogUniqueIdFrom("/"));
    assertNull(FeedServlet.blogUniqueIdFrom(""));
    // A nested path is not a blog id
    assertNull(FeedServlet.blogUniqueIdFrom("/news/first-post"));
  }

  @Test
  void escapeXmlEscapesEveryXmlSignificantCharacter() {
    assertEquals("&amp;&lt;&gt;&quot;&apos;", FeedServlet.escapeXml("&<>\"'"));
    assertEquals("", FeedServlet.escapeXml(null));
  }

  @Test
  void summaryForPrefersTheCuratedSummary() {
    BlogPost post = post(1L, "p", "P");
    post.setSummary("A curated summary");
    post.setBody("<p>Body text</p>");
    assertEquals("A curated summary", FeedServlet.summaryFor(post));
  }

  @Test
  void summaryForFallsBackToTheBodyWithMarkupStripped() {
    // Atom <summary> is declared as text here, so raw HTML would be escaped into unreadable noise
    BlogPost post = post(1L, "p", "P");
    post.setBody("<p>Meet us at <strong>booth 412</strong></p>");
    assertEquals("Meet us at booth 412", FeedServlet.summaryFor(post));
  }

  @Test
  void summaryForReturnsNullWithNeitherSummaryNorBody() {
    assertNull(FeedServlet.summaryFor(post(1L, "p", "P")));
  }

  @Test
  void formatDateFallsBackToTheEpochRatherThanEmittingAnEmptyElement() {
    // Atom requires <updated>; an empty element would make the document invalid
    assertEquals("1970-01-01T00:00:00Z", FeedServlet.formatDate(null));
  }

  // --- curated link posts (#1420) ---------------------------------------------------------------

  @Test
  void doGetPointsRelAlternateAtTheSourceButKeepsThePermalinkAsTheId() throws Exception {
    // A curation feed's entry link has to be the article; a stub page makes the feed useless.
    // <id> must NOT follow it: Atom requires a permanent, unique identifier, and two posts citing
    // the same article would collide.
    BlogPost post = post(1L, "first-post", "First Post");
    post.setSourceUrl("https://example.org/some-article");

    String body = runSiteWideFeed(siteProperties(true, true), List.of(post), blog(1L, "news", true));

    assertTrue(body.contains("<link rel=\"alternate\" href=\"https://example.org/some-article\"/>"),
        "rel=alternate must be the source article: " + body);
    assertTrue(body.contains("<id>") && body.contains("/news/first-post</id>"),
        "the id must stay the post's own permalink: " + body);
    assertTrue(body.contains("<link rel=\"related\"") && body.contains("/news/first-post\"/>"),
        "the commentary page must stay reachable as rel=related: " + body);
  }

  @Test
  void doGetKeepsTheInternalLinkWhenNoSourceUrlIsSet() throws Exception {
    String body = runSiteWideFeed(siteProperties(true, true),
        List.of(post(1L, "first-post", "First Post")), blog(1L, "news", true));

    assertTrue(body.contains("<link rel=\"alternate\"") && body.contains("/news/first-post"),
        "an ordinary post still links to its own page: " + body);
    assertFalse(body.contains("rel=\"related\""), "no related link without a source url: " + body);
  }

  @Test
  void doGetRefusesAnUnsafeSourceUrlRatherThanEmittingIt() throws Exception {
    // Defense in depth: save-time validation rejects non-http(s), but a value arriving another way
    // must not reach the feed either.
    BlogPost post = post(1L, "first-post", "First Post");
    post.setSourceUrl("javascript:alert(1)");

    String body = runSiteWideFeed(siteProperties(true, true), List.of(post), blog(1L, "news", true));

    assertFalse(body.contains("javascript:"), "an active-scheme url must never be emitted: " + body);
    assertTrue(body.contains("/news/first-post"), "it falls back to the permalink: " + body);
  }

  // --- ordering ------------------------------------------------------------------------------
  // The feed caps at MAX_ENTRIES. Without an ORDER BY the database returned rows in arbitrary
  // order, so on a bulk-imported site the cap kept the oldest posts and nothing recent was ever
  // syndicated.

  @Test
  void doGetOrdersPostsNewestFirstSoTheEntryCapKeepsRecentOnes() throws Exception {
    ArgumentCaptor<DataConstraints> constraintsCaptor = ArgumentCaptor.forClass(DataConstraints.class);
    Blog blog = blog(1L, "news", true);

    runDoGetCapturingConstraints(List.of(post(1L, "first-post", "First Post")), blog, constraintsCaptor);

    DataConstraints constraints = constraintsCaptor.getValue();
    assertNotNull(constraints, "the feed must ask for an explicit order, not whatever the table returns");

    // Asserted on columnsToSortBy, not defaultColumnToSortBy. That distinction is the whole bug:
    // this test used to check the default setter had been called, which it had -- and the sort
    // still never reached the SQL, because BlogPostRepository#findAll overwrites that field with
    // "post_id" one line after receiving the constraints. Checking the call rather than the effect
    // is why the feed stayed in insertion order through a fix, a review and a green suite.
    String[] sortColumns = constraints.getColumnsToSortBy();
    assertNotNull(sortColumns, "the feed must set the application-facing sort, which the repository cannot overwrite");
    String sort = String.join(", ", sortColumns);
    assertTrue(sort.toUpperCase().contains("DESC"), "newest first, got: " + sort);
    // <published> falls back from startDate to published, so the ordering must key on the same value
    assertTrue(sort.contains("start_date") && sort.contains("published"),
        "ordering must match the date the feed actually publishes, got: " + sort);

    // And prove the repository cannot displace it. This is exactly what findAll does next.
    constraints.setDefaultColumnToSortBy("post_id");
    assertNotNull(constraints.getColumnsToSortBy(),
        "the repository's own default must not displace the feed's order");
    assertEquals(sort, String.join(", ", constraints.getColumnsToSortBy()),
        "the feed's order must survive the repository setting its default");
  }

  @Test
  void doGetDoesNotLimitTheQuerySoDisabledBlogPostsCannotUnderFillTheFeed() throws Exception {
    // The MAX_ENTRIES cap is applied after posts on a disabled blog are skipped; a SQL LIMIT at
    // the same number would quietly return fewer entries than the feed is meant to carry.
    ArgumentCaptor<DataConstraints> constraintsCaptor = ArgumentCaptor.forClass(DataConstraints.class);
    Blog blog = blog(1L, "news", true);

    runDoGetCapturingConstraints(List.of(post(1L, "first-post", "First Post")), blog, constraintsCaptor);

    assertTrue(constraintsCaptor.getValue().getPageSize() <= 0,
        "the feed must not apply a SQL row limit");
  }

  @Test
  void doGetStatesAnExplicitCacheLifetime() throws Exception {
    // Without Cache-Control the response is still cached -- a CDN just applies its own default TTL,
    // so how long a new post stays invisible to subscribers is decided by configuration nobody
    // chose. 300s, not the sitemap's 3600s: feed delay is additive with the reader's poll interval.
    Blog blog = blog(1L, "news", true);
    HttpServletResponse response = mock(HttpServletResponse.class);

    runDoGet(siteProperties(true, true), null, List.of(post(1L, "first-post", "First Post")),
        blog, blog, response, null);

    verify(response).setHeader("Cache-Control", "public, max-age=300");
  }

  @Test
  void doGetDoesNotMakeAnErrorResponseCacheable() throws Exception {
    // The header is set on the success path only. A cacheable 404 would pin the feed as missing at
    // the edge for the whole max-age, long after whatever caused it was fixed.
    HttpServletResponse response = mock(HttpServletResponse.class);

    runDoGet(siteProperties(false, true), null, List.of(post(1L, "first-post", "First Post")),
        blog(1L, "news", true), blog(1L, "news", true), response, null);

    verify(response).setStatus(HttpServletResponse.SC_NOT_FOUND);
    verify(response, never()).setHeader(org.mockito.ArgumentMatchers.eq("Cache-Control"),
        org.mockito.ArgumentMatchers.anyString());
  }
}
