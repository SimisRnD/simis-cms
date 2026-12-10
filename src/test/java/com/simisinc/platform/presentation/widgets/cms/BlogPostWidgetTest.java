/*
 * Copyright 2022 SimIS Inc. (https://www.simiscms.com)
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

import com.simisinc.platform.WidgetBase;
import com.simisinc.platform.application.LoadUserCommand;
import com.simisinc.platform.application.admin.LoadSitePropertyCommand;
import com.simisinc.platform.application.cms.LoadBlogCommand;
import com.simisinc.platform.application.cms.LoadBlogPostCommand;
import com.simisinc.platform.domain.model.User;
import com.simisinc.platform.domain.model.cms.Blog;
import com.simisinc.platform.domain.model.cms.BlogPost;
import com.simisinc.platform.infrastructure.persistence.cms.BlogPostRepository;
import com.simisinc.platform.presentation.controller.AuditEventCommand;
import com.simisinc.platform.presentation.controller.WidgetContext;
import java.sql.Timestamp;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;

/**
 * deletePostViaPostCallsRepositoryAndAudits guards a real regression: the blog post's delete button submits
 * via a real HTTP POST (issue #358 moved state-changing admin actions off GET query strings), so
 * WebContainerContext routes the request to post(), not action() below -- action()'s "deletePost" dispatch
 * (and its admin/content-manager role check) was correct but unreachable, and this widget had no post()
 * override at all, so the request silently no-opped (redirect back to the same page, no error, no repository
 * call). This test calls post() directly, the same method a real request now reaches, so it fails if that
 * dispatch gap reopens.
 */
class BlogPostWidgetTest extends WidgetBase {

  @Test
  void deletePostViaPostCallsRepositoryAndAudits() throws Exception {
    setRoles(widgetContext, CONTENT_MANAGER);

    Blog blog = new Blog();
    blog.setId(2L);
    blog.setUniqueId("news");

    BlogPost blogPost = new BlogPost();
    blogPost.setId(9L);
    blogPost.setBlogId(2L);
    blogPost.setTitle("Launch Announcement");

    addQueryParameter(widgetContext, "blogPostId", "9");
    addQueryParameter(widgetContext, "action", "deletePost");

    try (MockedStatic<LoadBlogPostCommand> loadBlogPost = mockStatic(LoadBlogPostCommand.class);
        MockedStatic<LoadBlogCommand> loadBlog = mockStatic(LoadBlogCommand.class);
        MockedStatic<BlogPostRepository> blogPostRepository = mockStatic(BlogPostRepository.class);
        MockedStatic<AuditEventCommand> audit = mockStatic(AuditEventCommand.class)) {
      loadBlogPost.when(() -> LoadBlogPostCommand.loadBlogPostById(anyLong())).thenReturn(blogPost);
      loadBlog.when(() -> LoadBlogCommand.loadBlogById(anyLong())).thenReturn(blog);
      blogPostRepository.when(() -> BlogPostRepository.remove(blogPost)).thenReturn(true);

      WidgetContext result = new BlogPostWidget().post(widgetContext);

      blogPostRepository.verify(() -> BlogPostRepository.remove(blogPost), times(1));
      audit.verify(() -> AuditEventCommand.record(any(), eq(AuditEventCommand.CONTENT), eq("content.delete"),
          eq(AuditEventCommand.SUCCESS), eq("blog_post"), eq("9"), eq("Launch Announcement"), any()), times(1));
      Assertions.assertEquals("Post was deleted", result.getSuccessMessage());
    }
  }

  @Test
  void executeSetsArticleSchemaFieldsForAPublishedPost() throws Exception {
    Mockito.when(request.getRequestURI()).thenReturn("/news/launch-announcement");
    preferences.put("blogUniqueId", "news");

    Blog blog = new Blog();
    blog.setId(2L);
    blog.setUniqueId("news");
    blog.setName("News");
    blog.setEnabled(true);

    BlogPost blogPost = new BlogPost();
    blogPost.setId(9L);
    blogPost.setBlogId(2L);
    blogPost.setTitle("Launch Announcement");
    blogPost.setCreatedBy(7L);
    blogPost.setPublished(Timestamp.valueOf("2026-07-01 09:00:00"));
    blogPost.setModified(Timestamp.valueOf("2026-07-15 14:30:00"));

    User author = new User();
    author.setId(7L);
    author.setNickname("Jane Author");

    try (MockedStatic<LoadBlogCommand> loadBlog = mockStatic(LoadBlogCommand.class);
        MockedStatic<LoadBlogPostCommand> loadBlogPost = mockStatic(LoadBlogPostCommand.class);
        MockedStatic<LoadUserCommand> loadUser = mockStatic(LoadUserCommand.class)) {
      loadBlog.when(() -> LoadBlogCommand.loadBlogByUniqueId("news")).thenReturn(blog);
      loadBlogPost.when(() -> LoadBlogPostCommand.loadBlogPostByUniqueId(2L, "launch-announcement")).thenReturn(blogPost);
      loadUser.when(() -> LoadUserCommand.loadUser(7L)).thenReturn(author);

      new BlogPostWidget().execute(widgetContext);
    }

    Assertions.assertEquals("Launch Announcement", widgetContext.getArticleHeadline());
    // The headline alone, renders as "Launch Announcement | <site name>": the blog name made 87 of
    // the site's 91 over-long titles too long. Composed, so the /news/* page's title isn't added.
    Assertions.assertEquals("Launch Announcement", widgetContext.getPageTitle());
    Assertions.assertTrue(widgetContext.isPageTitleComposed());
    Assertions.assertEquals(blogPost.getPublished(), widgetContext.getArticlePublishedDate());
    Assertions.assertEquals(blogPost.getModified(), widgetContext.getArticleModifiedDate());
    Assertions.assertEquals("Jane Author", widgetContext.getArticleAuthorName());
  }

  @Test
  void executeDoesNotSetArticleSchemaFieldsForAnUnpublishedPost() throws Exception {
    setRoles(widgetContext, CONTENT_MANAGER);
    Mockito.when(request.getRequestURI()).thenReturn("/news/draft-post");
    preferences.put("blogUniqueId", "news");

    Blog blog = new Blog();
    blog.setId(2L);
    blog.setUniqueId("news");
    blog.setName("News");
    blog.setEnabled(true);

    BlogPost blogPost = new BlogPost();
    blogPost.setId(10L);
    blogPost.setBlogId(2L);
    blogPost.setTitle("Draft Post");
    blogPost.setCreatedBy(7L);
    // published is intentionally left null -- this post is still a draft

    try (MockedStatic<LoadBlogCommand> loadBlog = mockStatic(LoadBlogCommand.class);
        MockedStatic<LoadBlogPostCommand> loadBlogPost = mockStatic(LoadBlogPostCommand.class)) {
      loadBlog.when(() -> LoadBlogCommand.loadBlogByUniqueId("news")).thenReturn(blog);
      loadBlogPost.when(() -> LoadBlogPostCommand.loadBlogPostByUniqueId(2L, "draft-post")).thenReturn(blogPost);

      new BlogPostWidget().execute(widgetContext);
    }

    Assertions.assertNull(widgetContext.getArticleHeadline());
    Assertions.assertNull(widgetContext.getArticlePublishedDate());
    Assertions.assertNull(widgetContext.getArticleModifiedDate());
    Assertions.assertNull(widgetContext.getArticleAuthorName());
  }

  // Issue #427: bulk Archive on a blog post must actually take it offline for the public --
  // review caught that BlogPostRepository.findByUniqueId never considers the archived column, so
  // retrieveValidatedBlogPostFromUrl is the only remaining place that can enforce it.

  @Test
  void retrieveValidatedBlogPostFromUrlBlocksAGuestFromAnArchivedPost() {
    Mockito.when(request.getRequestURI()).thenReturn("/news/launch-announcement");

    Blog blog = new Blog();
    blog.setId(2L);

    BlogPost blogPost = new BlogPost();
    blogPost.setId(9L);
    blogPost.setPublished(Timestamp.valueOf("2026-07-01 09:00:00"));
    blogPost.setArchived(Timestamp.valueOf("2026-08-01 09:00:00"));

    try (MockedStatic<LoadBlogPostCommand> loadBlogPost = mockStatic(LoadBlogPostCommand.class)) {
      loadBlogPost.when(() -> LoadBlogPostCommand.loadBlogPostByUniqueId(2L, "launch-announcement")).thenReturn(blogPost);

      BlogPost result = BlogPostWidget.retrieveValidatedBlogPostFromUrl(widgetContext, blog);

      Assertions.assertNull(result, "a guest must not be able to reach an archived post's permalink");
    }
  }

  @Test
  void retrieveValidatedBlogPostFromUrlStillAllowsAContentManagerToSeeAnArchivedPost() {
    setRoles(widgetContext, CONTENT_MANAGER);
    Mockito.when(request.getRequestURI()).thenReturn("/news/launch-announcement");

    Blog blog = new Blog();
    blog.setId(2L);

    BlogPost blogPost = new BlogPost();
    blogPost.setId(9L);
    blogPost.setPublished(Timestamp.valueOf("2026-07-01 09:00:00"));
    blogPost.setArchived(Timestamp.valueOf("2026-08-01 09:00:00"));

    try (MockedStatic<LoadBlogPostCommand> loadBlogPost = mockStatic(LoadBlogPostCommand.class)) {
      loadBlogPost.when(() -> LoadBlogPostCommand.loadBlogPostByUniqueId(2L, "launch-announcement")).thenReturn(blogPost);

      BlogPost result = BlogPostWidget.retrieveValidatedBlogPostFromUrl(widgetContext, blog);

      Assertions.assertSame(blogPost, result, "a content-manager should still be able to preview an archived post");
    }
  }

  // A post's start date is offered in the editor as "Display starting at a specific date/time".
  // The post lists hold a post back until then; its own address has to as well.

  private static final long ONE_DAY = 24L * 60L * 60L * 1000L;

  private static Timestamp daysFromNow(int days) {
    return new Timestamp(System.currentTimeMillis() + days * ONE_DAY);
  }

  private BlogPost retrievePublishedPost(Timestamp startDate, Timestamp endDate) {
    Mockito.when(request.getRequestURI()).thenReturn("/news/launch-announcement");

    Blog blog = new Blog();
    blog.setId(2L);

    BlogPost blogPost = new BlogPost();
    blogPost.setId(9L);
    blogPost.setPublished(daysFromNow(-60));
    blogPost.setStartDate(startDate);
    blogPost.setEndDate(endDate);

    try (MockedStatic<LoadBlogPostCommand> loadBlogPost = mockStatic(LoadBlogPostCommand.class)) {
      loadBlogPost.when(() -> LoadBlogPostCommand.loadBlogPostByUniqueId(2L, "launch-announcement")).thenReturn(blogPost);
      return BlogPostWidget.retrieveValidatedBlogPostFromUrl(widgetContext, blog);
    }
  }

  @Test
  void retrieveValidatedBlogPostFromUrlBlocksAGuestFromAPostBeforeItsStartDate() {
    Assertions.assertNull(retrievePublishedPost(daysFromNow(1), null),
        "a guest must not be able to read a scheduled post ahead of its start date");
  }

  @Test
  void retrieveValidatedBlogPostFromUrlStillAllowsAContentManagerToSeeAPostBeforeItsStartDate() {
    setRoles(widgetContext, CONTENT_MANAGER);

    Assertions.assertNotNull(retrievePublishedPost(daysFromNow(1), null),
        "a content-manager should still be able to preview a scheduled post");
  }

  @Test
  void retrieveValidatedBlogPostFromUrlServesAPostOnceItsStartDateHasPassed() {
    Assertions.assertNotNull(retrievePublishedPost(daysFromNow(-1), null));
  }

  @Test
  void retrieveValidatedBlogPostFromUrlServesAPostWithNoStartDate() {
    // No start date means no schedule, not "never"
    Assertions.assertNotNull(retrievePublishedPost(null, null));
  }

  @Test
  void retrieveValidatedBlogPostFromUrlStillServesAPostAfterItsEndDate() {
    // Deliberate: a past end date takes a post out of the lists while its address keeps working,
    // so links already shared keep resolving. Only the start date closes the address.
    Assertions.assertNotNull(retrievePublishedPost(daysFromNow(-30), daysFromNow(-1)),
        "a post past its end date leaves the lists but its address must still open");
  }

  private static String backTo(String referer) {
    return backTo(referer, "example.com", null);
  }

  /** The link built for a request that arrived on serverName, on a site whose site.url is siteUrl */
  private static String backTo(String referer, String serverName, String siteUrl) {
    try (MockedStatic<LoadSitePropertyCommand> siteProperty = mockStatic(LoadSitePropertyCommand.class)) {
      siteProperty.when(() -> LoadSitePropertyCommand.loadByName("site.url")).thenReturn(siteUrl);
      return BlogPostWidget.buildBackToListUrl("/news", referer, serverName);
    }
  }

  @Test
  void backToListKeepsThePageTheReaderCameFrom() {
    Assertions.assertEquals("/news?page=4", backTo("https://example.com/news?page=4"));
  }

  @Test
  void backToListKeepsAChangedSortToo() {
    Assertions.assertEquals("/news?page=3&sortBy=title&sortOrder=oldest",
        backTo("https://example.com/news?page=3&sortBy=title&sortOrder=oldest"));
    Assertions.assertEquals("/news?sortBy=title&sortOrder=oldest",
        backTo("https://example.com/news?sortBy=title&sortOrder=oldest"));
  }

  @Test
  void pageOneEarnsNoQueryStringBecauseThePlainLinkAlreadyGoesThere() {
    Assertions.assertEquals("/news", backTo("https://example.com/news?page=1"));
    Assertions.assertEquals("/news", backTo("https://example.com/news"));
  }

  @Test
  void anythingOtherThanThisListingFallsBackToThePlainLink() {
    Assertions.assertEquals("/news", backTo(null));
    Assertions.assertEquals("/news", backTo(""));
    // another article, a search engine, a different blog, a bookmark
    Assertions.assertEquals("/news", backTo("https://example.com/news/some-article?page=4"));
    Assertions.assertEquals("/news", backTo("https://www.google.com/news?page=4"));
    Assertions.assertEquals("/news", backTo("https://example.com/blog?page=4"));
    Assertions.assertEquals("/news", backTo("not a url at all"));
  }

  @Test
  void backToListKeepsThePageWhenTheServerNameIsTheOrigins() {
    // The regression this guards: behind a proxy that forwards a fixed origin host, the server name
    // is the origin's and no browser ever reports it. The listing's own referer was rejected as
    // another host, so the button returned every reader to page 1.
    Assertions.assertEquals("/news?page=4",
        backTo("https://www.example.com/news?page=4", "origin.example.org", "https://www.example.com"));
    Assertions.assertEquals("/news?page=3&sortBy=title&sortOrder=oldest",
        backTo("https://www.example.com/news?page=3&sortBy=title&sortOrder=oldest", "origin.example.org",
            "https://www.example.com"));
  }

  @Test
  void anotherSitesListingIsStillIgnoredWhenTheServerNameIsTheOrigins() {
    // Accepting the public host must not open the door to anyone else's.
    Assertions.assertEquals("/news",
        backTo("https://www.google.com/news?page=4", "origin.example.org", "https://www.example.com"));
    Assertions.assertEquals("/news",
        backTo("https://www.example.com.evil.example.net/news?page=4", "origin.example.org",
            "https://www.example.com"));
    // nor is a neighboring host this site unless site.url names it
    Assertions.assertEquals("/news",
        backTo("https://example.com/news?page=4", "origin.example.org", "https://www.example.com"));
    // and what does come from this site is still validated, not echoed
    Assertions.assertEquals("/news?page=4",
        backTo("https://www.example.com/news?page=4&sortBy=title%27&sortOrder=oldest", "origin.example.org",
            "https://www.example.com"));
  }

  @Test
  void withNoSiteUrlTheServerNameAloneDecides() {
    Assertions.assertEquals("/news?page=4", backTo("https://example.com/news?page=4", "example.com", ""));
    Assertions.assertEquals("/news", backTo("https://www.example.com/news?page=4", "example.com", ""));
  }

  @Test
  void refererValuesAreValidatedRatherThanEchoed() {
    // The header is untrusted: only an integer page and alphabetic sort names survive, so nothing
    // from it can reach the markup verbatim.
    Assertions.assertEquals("/news", backTo("https://example.com/news?page=4\" onmouseover=alert(1)"));
    Assertions.assertEquals("/news", backTo("https://example.com/news?page=notanumber"));
    Assertions.assertEquals("/news?page=4",
        backTo("https://example.com/news?page=4&sortBy=title%27&sortOrder=oldest"));
    Assertions.assertEquals("/news?page=4", backTo("https://example.com/news?page=4&sortBy=title"));
  }
}
