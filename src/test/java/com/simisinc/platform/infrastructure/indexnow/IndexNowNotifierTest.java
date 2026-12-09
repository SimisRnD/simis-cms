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

package com.simisinc.platform.infrastructure.indexnow;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockStatic;

import java.sql.Timestamp;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.simisinc.platform.application.cms.LoadBlogCommand;
import com.simisinc.platform.application.cms.LoadWebPageCommand;
import com.simisinc.platform.application.cms.ValidateUserAccessToWebPageCommand;
import com.simisinc.platform.domain.model.cms.Blog;
import com.simisinc.platform.domain.model.cms.BlogPost;
import com.simisinc.platform.domain.model.cms.WebPage;
import com.simisinc.platform.infrastructure.persistence.cms.WebPageRepository;

/**
 * What IndexNow is told about, and what it is never told about. The rule under test is that an
 * address is submitted only when a signed-out visitor can open it and the site already offers it
 * in sitemap.xml.
 */
class IndexNowNotifierTest {

  private static final Timestamp NOW = new Timestamp(1_800_000_000_000L);
  private static final Timestamp PAST = new Timestamp(NOW.getTime() - 3_600_000L);
  private static final Timestamp FUTURE = new Timestamp(NOW.getTime() + 3_600_000L);

  private static final long PAGE_ID = 7L;
  private static final long BLOG_ID = 3L;

  private MockedStatic<WebPageRepository> pages;
  private MockedStatic<LoadWebPageCommand> pageLoader;
  private MockedStatic<ValidateUserAccessToWebPageCommand> access;
  private MockedStatic<LoadBlogCommand> blogs;

  /** Nothing is stored and a guest can open nothing, until a test says otherwise. */
  @BeforeEach
  void anEmptySite() {
    pages = mockStatic(WebPageRepository.class);
    pageLoader = mockStatic(LoadWebPageCommand.class);
    access = mockStatic(ValidateUserAccessToWebPageCommand.class);
    blogs = mockStatic(LoadBlogCommand.class);
  }

  @AfterEach
  void release() {
    blogs.close();
    access.close();
    pageLoader.close();
    pages.close();
  }

  /** A page that is published and offered to search engines. */
  private static WebPage page(String link) {
    WebPage page = new WebPage();
    page.setId(PAGE_ID);
    page.setLink(link);
    page.setPageXml("<page><section><column><widget name=\"content\"/></column></section></page>");
    return page;
  }

  /** Stores the page, so it is what a lookup by id or by its link returns. */
  private void store(WebPage page) {
    pages.when(() -> WebPageRepository.findById(PAGE_ID)).thenReturn(page);
    pageLoader.when(() -> LoadWebPageCommand.loadByLink(page.getLink())).thenReturn(page);
  }

  /** A signed-out visitor, and only a signed-out visitor, is let in at this address. */
  private void aGuestCanOpen(String link) {
    access.when(() -> ValidateUserAccessToWebPageCommand.hasAccess(eq(link), argThat(session -> !session.isLoggedIn())))
        .thenReturn(true);
  }

  // ---- web pages: the record ----

  @Test
  void aPublishedPageIsListable() {
    assertTrue(IndexNowNotifier.isListable(page("/services"), NOW));
  }

  @Test
  void aPublishedPageWithAPendingEditIsStillListable() {
    // The draft flag marks a pending edit; the published content is still what visitors see
    WebPage page = page("/services");
    page.setDraft(true);
    assertTrue(IndexNowNotifier.isListable(page, NOW));
  }

  @Test
  void aPageThatHasNeverBeenPublishedIsNotListable() {
    WebPage page = page("/unannounced-product");
    page.setDraft(true);
    page.setPageXml(null);
    assertFalse(IndexNowNotifier.isListable(page, NOW));
  }

  @Test
  void anInternalPageIsNotListable() {
    WebPage page = page("/staff-handbook");
    page.setInternal(true);
    assertFalse(IndexNowNotifier.isListable(page, NOW));
  }

  @Test
  void anArchivedPageIsNotListable() {
    WebPage page = page("/services");
    page.setArchived(PAST);
    assertFalse(IndexNowNotifier.isListable(page, NOW));
  }

  @Test
  void aPageTheSiteKeepsOutOfItsSitemapIsNotListable() {
    WebPage hidden = page("/thank-you");
    hidden.setShowInSitemap(false);
    assertFalse(IndexNowNotifier.isListable(hidden, NOW));

    WebPage disabled = page("/services");
    disabled.setEnabled(false);
    assertFalse(IndexNowNotifier.isListable(disabled, NOW));
  }

  @Test
  void aRouteTemplateIsNotAPageOfItsOwn() {
    assertFalse(IndexNowNotifier.isListable(page("/news/*"), NOW));
  }

  @Test
  void aScheduledPageIsNotListableBeforeItsPublishDate() {
    WebPage page = page("/announcement");
    page.setPublishAt(FUTURE);
    assertFalse(IndexNowNotifier.isListable(page, NOW));
    page.setPublishAt(PAST);
    assertTrue(IndexNowNotifier.isListable(page, NOW));
  }

  @Test
  void anExpiredPageIsNotListable() {
    WebPage page = page("/spring-event");
    page.setExpiresAt(PAST);
    assertFalse(IndexNowNotifier.isListable(page, NOW));
    page.setExpiresAt(FUTURE);
    assertTrue(IndexNowNotifier.isListable(page, NOW));
  }

  @Test
  void adminAndAccountPathsAreNeverListable() {
    assertFalse(IndexNowNotifier.isListable(page("/admin/web-page"), NOW));
    assertFalse(IndexNowNotifier.isListable(page("/my-page"), NOW));
    assertFalse(IndexNowNotifier.isListable(page("/json/emailSubscribe"), NOW));
    assertFalse(IndexNowNotifier.isListable(page("/login"), NOW));
    assertTrue(IndexNowNotifier.isPublicPath("/administration-services"));
  }

  @Test
  void aMissingOrUnaddressedPageIsNotListable() {
    assertFalse(IndexNowNotifier.isListable((WebPage) null, NOW));
    assertFalse(IndexNowNotifier.isListable(page("  "), NOW));
  }

  // ---- web pages: the decision ----

  @Test
  void aListablePageAGuestCanOpenIsPublic() {
    store(page("/services"));
    aGuestCanOpen("/services");
    assertTrue(IndexNowNotifier.isPublic(page("/services"), NOW));
  }

  @Test
  void aPageIsJudgedAsStoredNotAsHandedOver() {
    // Publishing a draft updates the stored page; the caller then hands over the object it loaded
    // beforehand. That object still shows a first-time page as unpublished.
    WebPage loadedBeforeThePublish = page("/services");
    loadedBeforeThePublish.setDraft(true);
    loadedBeforeThePublish.setPageXml(null);
    store(page("/services"));
    aGuestCanOpen("/services");
    assertTrue(IndexNowNotifier.isPublic(loadedBeforeThePublish, NOW));

    // And the other way round: a stale object must not make an archived page public
    WebPage archived = page("/services");
    archived.setArchived(PAST);
    store(archived);
    assertFalse(IndexNowNotifier.isPublic(page("/services"), NOW));
  }

  @Test
  void aPageRestrictedToAGroupOrRoleIsNotPublic() {
    // Nothing on the record marks it: the restriction is in the page's layout, so only the access
    // check a real request goes through can tell
    store(page("/partner-portal"));
    assertFalse(IndexNowNotifier.isPublic(page("/partner-portal"), NOW));
  }

  @Test
  void aPageOpenOnlyToSomeoneSignedInIsNotPublic() {
    store(page("/partner-portal"));
    access.when(() -> ValidateUserAccessToWebPageCommand.hasAccess(eq("/partner-portal"), argThat(session -> session.isLoggedIn())))
        .thenReturn(true);
    assertFalse(IndexNowNotifier.isPublic(page("/partner-portal"), NOW));
  }

  @Test
  void aPageThatIsNoLongerStoredIsNotPublic() {
    aGuestCanOpen("/services");
    assertFalse(IndexNowNotifier.isPublic(page("/services"), NOW));
  }

  // ---- blog posts ----

  private static BlogPost post(String uniqueId) {
    BlogPost post = new BlogPost();
    post.setBlogId(BLOG_ID);
    post.setUniqueId(uniqueId);
    post.setPublished(PAST);
    return post;
  }

  /** An enabled blog at /news, rendered by a /news/* page a guest can open. */
  private void aPublicBlog() {
    Blog blog = new Blog();
    blog.setUniqueId("news");
    blog.setEnabled(true);
    blogs.when(() -> LoadBlogCommand.loadBlogById(BLOG_ID)).thenReturn(blog);
    WebPage template = page("/news/*");
    pageLoader.when(() -> LoadWebPageCommand.loadByLink("/news/new-office")).thenReturn(template);
    aGuestCanOpen("/news/new-office");
  }

  @Test
  void aBlogPostIsListableOnlyWhilePublishedAndInsideItsDates() {
    BlogPost post = new BlogPost();
    post.setUniqueId("new-office");
    assertFalse(IndexNowNotifier.isListable(post, NOW), "a draft");
    post.setPublished(PAST);
    assertTrue(IndexNowNotifier.isListable(post, NOW));
    post.setStartDate(FUTURE);
    assertFalse(IndexNowNotifier.isListable(post, NOW), "starts in the future");
    post.setStartDate(null);
    post.setEndDate(PAST);
    assertFalse(IndexNowNotifier.isListable(post, NOW), "already ended");
    post.setEndDate(null);
    post.setArchived(PAST);
    assertFalse(IndexNowNotifier.isListable(post, NOW), "archived");
    post.setArchived(null);
    post.setPublished(FUTURE);
    assertFalse(IndexNowNotifier.isListable(post, NOW), "published in the future");
    assertFalse(IndexNowNotifier.isListable((BlogPost) null, NOW));
  }

  @Test
  void aPublishedPostInAPublicBlogGivesItsAddress() {
    aPublicBlog();
    assertEquals("/news/new-office", IndexNowNotifier.linkIfPublic(post("new-office"), NOW));
  }

  @Test
  void aDraftPostGivesNoAddressAndItsBlogIsNotEvenLoaded() {
    aPublicBlog();
    BlogPost draft = post("new-office");
    draft.setPublished(null);
    assertNull(IndexNowNotifier.linkIfPublic(draft, NOW));
    blogs.verifyNoInteractions();
  }

  @Test
  void aPostInADisabledBlogGivesNoAddress() {
    aPublicBlog();
    Blog disabled = new Blog();
    disabled.setUniqueId("news");
    disabled.setEnabled(false);
    blogs.when(() -> LoadBlogCommand.loadBlogById(BLOG_ID)).thenReturn(disabled);
    assertNull(IndexNowNotifier.linkIfPublic(post("new-office"), NOW));
  }

  @Test
  void aPostOnAPageAGuestCannotOpenGivesNoAddress() {
    aPublicBlog();
    access.when(() -> ValidateUserAccessToWebPageCommand.hasAccess(anyString(), any()))
        .thenReturn(false);
    assertNull(IndexNowNotifier.linkIfPublic(post("new-office"), NOW));
  }

  @Test
  void aPostWhoseBlogHasNoPageOrAnArchivedOneGivesNoAddress() {
    aPublicBlog();
    pageLoader.when(() -> LoadWebPageCommand.loadByLink("/news/new-office")).thenReturn(null);
    assertNull(IndexNowNotifier.linkIfPublic(post("new-office"), NOW));

    WebPage archivedTemplate = page("/news/*");
    archivedTemplate.setArchived(PAST);
    pageLoader.when(() -> LoadWebPageCommand.loadByLink("/news/new-office")).thenReturn(archivedTemplate);
    assertNull(IndexNowNotifier.linkIfPublic(post("new-office"), NOW));
  }

  // ---- the key and the request ----

  @Test
  void keyValidationFollowsTheIndexNowSpec() {
    assertTrue(IndexNowNotifier.isValidKey("a1b2c3d4"));
    assertTrue(IndexNowNotifier.isValidKey("0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0"));
    assertFalse(IndexNowNotifier.isValidKey("short"));
    assertFalse(IndexNowNotifier.isValidKey("has spaces in it"));
    assertFalse(IndexNowNotifier.isValidKey("bad/char.txt"));
    assertFalse(IndexNowNotifier.isValidKey(null));
  }

  @Test
  void absoluteUrlsRequireHttpsAndNormalizeSlashes() {
    assertEquals("https://www.example.com/services",
        IndexNowNotifier.toAbsoluteUrl("https://www.example.com/", "services"));
    assertEquals("https://www.example.com/news/new-office",
        IndexNowNotifier.toAbsoluteUrl("https://www.example.com", "//news/new-office"));
    assertEquals("https://www.example.com/", IndexNowNotifier.toAbsoluteUrl("https://www.example.com", "/"));
    assertNull(IndexNowNotifier.toAbsoluteUrl("http://localhost:8080", "/services"));
    assertNull(IndexNowNotifier.toAbsoluteUrl("www.example.com", "/services"));
    assertNull(IndexNowNotifier.toAbsoluteUrl(null, "/services"));
  }

  @Test
  @SuppressWarnings("unchecked")
  void payloadMatchesTheIndexNowJsonFormat() throws Exception {
    List<String> urls = Arrays.asList("https://www.example.com/services", "https://www.example.com/news/new-office");
    String json = IndexNowNotifier.buildPayload("https://www.example.com", "a1b2c3d4e5f6", urls);
    Map<String, Object> body = new ObjectMapper().readValue(json, Map.class);
    assertEquals("www.example.com", body.get("host"));
    assertEquals("a1b2c3d4e5f6", body.get("key"));
    assertEquals("https://www.example.com/indexnow-key.txt", body.get("keyLocation"));
    assertEquals(urls, body.get("urlList"));
  }

  // ---- switched off ----

  @Test
  void withNoKeyNothingIsLookedUpAndNothingIsReported() {
    Assumptions.assumeTrue(System.getenv(IndexNowNotifier.KEY_ENV) == null,
        "INDEXNOW_KEY is set in this environment; the unconfigured path can't be exercised here");
    store(page("/services"));
    aGuestCanOpen("/services");
    aPublicBlog();
    pages.clearInvocations();
    pageLoader.clearInvocations();
    access.clearInvocations();
    blogs.clearInvocations();

    assertNull(IndexNowNotifier.configuredKey());
    assertDoesNotThrow(() -> IndexNowNotifier.onPageSaved(page("/services")));
    assertFalse(IndexNowNotifier.shouldReportRemoval(page("/services")));
    assertDoesNotThrow(() -> IndexNowNotifier.onPageDeleted("/services"));
    assertDoesNotThrow(() -> IndexNowNotifier.onBlogPostSaved(post("new-office")));

    pages.verifyNoInteractions();
    pageLoader.verifyNoInteractions();
    access.verifyNoInteractions();
    blogs.verifyNoInteractions();
  }
}
