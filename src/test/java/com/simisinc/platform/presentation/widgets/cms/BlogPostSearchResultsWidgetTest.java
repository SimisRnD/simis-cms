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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mockStatic;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import com.simisinc.platform.WidgetBase;
import com.simisinc.platform.application.cms.LoadBlogCommand;
import com.simisinc.platform.application.cms.SearchAnalyticsCommand;
import com.simisinc.platform.application.cms.ValidateUserAccessToWebPageCommand;
import com.simisinc.platform.domain.model.cms.Blog;
import com.simisinc.platform.domain.model.cms.BlogPost;
import com.simisinc.platform.infrastructure.persistence.cms.BlogPostRepository;
import com.simisinc.platform.infrastructure.persistence.cms.BlogPostSpecification;
import com.simisinc.platform.infrastructure.persistence.cms.BlogRepository;
import com.simisinc.platform.presentation.controller.DataConstants;

/**
 * Verifies the optional blogUniqueId preference added for issue #633: when set, results are
 * scoped to that blog; when unset (the pre-existing behavior), the search stays site-wide.
 *
 * @author elizabeth houser
 */
class BlogPostSearchResultsWidgetTest extends WidgetBase {

  @Test
  void aConfiguredBlogUniqueIdScopesTheSearchToThatBlog() {
    preferences.put("blogUniqueId", "news");
    addQueryParameter(widgetContext, "query", "widget");

    Blog blog = new Blog();
    blog.setId(5L);
    blog.setUniqueId("news");

    try (MockedStatic<LoadBlogCommand> loadBlog = mockStatic(LoadBlogCommand.class);
        MockedStatic<BlogPostRepository> repository = mockStatic(BlogPostRepository.class);
        MockedStatic<SearchAnalyticsCommand> analytics = mockStatic(SearchAnalyticsCommand.class);
        MockedStatic<BlogRepository> blogs = mockStatic(BlogRepository.class);
        MockedStatic<ValidateUserAccessToWebPageCommand> access = mockStatic(ValidateUserAccessToWebPageCommand.class)) {
      // This test is about the blogUniqueId preference, not about who may read which blog
      blogs.when(BlogRepository::findAll).thenReturn(List.of(blog(5L, "news", true)));
      access.when(() -> ValidateUserAccessToWebPageCommand.hasAccess(any(), any())).thenReturn(true);
      loadBlog.when(() -> LoadBlogCommand.loadBlogByUniqueId(eq("news"))).thenReturn(blog);
      repository.when(() -> BlogPostRepository.findAll(any(), any())).thenReturn(new ArrayList<>());

      new BlogPostSearchResultsWidget().execute(widgetContext);

      ArgumentCaptor<BlogPostSpecification> specCaptor = ArgumentCaptor.forClass(BlogPostSpecification.class);
      repository.verify(() -> BlogPostRepository.findAll(specCaptor.capture(), any()));
      assertEquals(5L, specCaptor.getValue().getBlogId());
    }
  }

  @Test
  void noBlogUniqueIdPreferenceSearchesAllBlogs() {
    addQueryParameter(widgetContext, "query", "widget");

    try (MockedStatic<LoadBlogCommand> loadBlog = mockStatic(LoadBlogCommand.class);
        MockedStatic<BlogPostRepository> repository = mockStatic(BlogPostRepository.class);
        MockedStatic<SearchAnalyticsCommand> analytics = mockStatic(SearchAnalyticsCommand.class);
        MockedStatic<BlogRepository> blogs = mockStatic(BlogRepository.class);
        MockedStatic<ValidateUserAccessToWebPageCommand> access = mockStatic(ValidateUserAccessToWebPageCommand.class)) {
      // This test is about the blogUniqueId preference, not about who may read which blog
      blogs.when(BlogRepository::findAll).thenReturn(List.of(blog(5L, "news", true)));
      access.when(() -> ValidateUserAccessToWebPageCommand.hasAccess(any(), any())).thenReturn(true);
      repository.when(() -> BlogPostRepository.findAll(any(), any())).thenReturn(new ArrayList<>());

      new BlogPostSearchResultsWidget().execute(widgetContext);

      ArgumentCaptor<BlogPostSpecification> specCaptor = ArgumentCaptor.forClass(BlogPostSpecification.class);
      repository.verify(() -> BlogPostRepository.findAll(specCaptor.capture(), any()));
      assertEquals(-1L, specCaptor.getValue().getBlogId(), "no blog preference set -- results should not be scoped");
      loadBlog.verifyNoInteractions();
    }
  }

  @Test
  void anUnrecognizedBlogUniqueIdIsIgnoredRatherThanErroring() {
    preferences.put("blogUniqueId", "does-not-exist");
    addQueryParameter(widgetContext, "query", "widget");

    List<BlogPost> results = new ArrayList<>();

    try (MockedStatic<LoadBlogCommand> loadBlog = mockStatic(LoadBlogCommand.class);
        MockedStatic<BlogPostRepository> repository = mockStatic(BlogPostRepository.class);
        MockedStatic<SearchAnalyticsCommand> analytics = mockStatic(SearchAnalyticsCommand.class);
        MockedStatic<BlogRepository> blogs = mockStatic(BlogRepository.class);
        MockedStatic<ValidateUserAccessToWebPageCommand> access = mockStatic(ValidateUserAccessToWebPageCommand.class)) {
      // This test is about the blogUniqueId preference, not about who may read which blog
      blogs.when(BlogRepository::findAll).thenReturn(List.of(blog(5L, "news", true)));
      access.when(() -> ValidateUserAccessToWebPageCommand.hasAccess(any(), any())).thenReturn(true);
      loadBlog.when(() -> LoadBlogCommand.loadBlogByUniqueId(eq("does-not-exist"))).thenReturn(null);
      repository.when(() -> BlogPostRepository.findAll(any(), any())).thenReturn(results);

      new BlogPostSearchResultsWidget().execute(widgetContext);

      ArgumentCaptor<BlogPostSpecification> specCaptor = ArgumentCaptor.forClass(BlogPostSpecification.class);
      repository.verify(() -> BlogPostRepository.findAll(specCaptor.capture(), any()));
      assertEquals(-1L, specCaptor.getValue().getBlogId());
    }
  }

  // --- what a visitor may find ---
  //
  // A result shows a post's title, its summary and an excerpt of its body, so search may only
  // return a post this visitor could open.

  private static Blog blog(long id, String uniqueId, boolean enabled) {
    Blog blog = new Blog();
    blog.setId(id);
    blog.setUniqueId(uniqueId);
    blog.setEnabled(enabled);
    return blog;
  }

  /**
   * Runs a search on a site with three blogs: "news" (public), "staff-news" (its page is not open
   * to this visitor unless staffNewsIsOpen) and "old-news" (disabled). Returns the specification
   * the widget queried with.
   */
  private BlogPostSpecification searchASiteWithThreeBlogs(boolean staffNewsIsOpen) {
    addQueryParameter(widgetContext, "query", "widget");

    try (MockedStatic<LoadBlogCommand> loadBlog = mockStatic(LoadBlogCommand.class);
        MockedStatic<BlogPostRepository> repository = mockStatic(BlogPostRepository.class);
        MockedStatic<SearchAnalyticsCommand> analytics = mockStatic(SearchAnalyticsCommand.class);
        MockedStatic<BlogRepository> blogs = mockStatic(BlogRepository.class);
        MockedStatic<ValidateUserAccessToWebPageCommand> access = mockStatic(ValidateUserAccessToWebPageCommand.class)) {
      loadBlog.when(() -> LoadBlogCommand.loadBlogByUniqueId(eq("staff-news"))).thenReturn(blog(2L, "staff-news", true));
      blogs.when(BlogRepository::findAll).thenReturn(
          List.of(blog(1L, "news", true), blog(2L, "staff-news", true), blog(3L, "old-news", false)));
      // Answered only for this visitor's own session: an admin searching must still find what an
      // admin can open, so the question cannot be put as a guest. Anything else gets false.
      access.when(() -> ValidateUserAccessToWebPageCommand.hasAccess(eq("/news/*"), same(widgetContext.getUserSession())))
          .thenReturn(true);
      access.when(() -> ValidateUserAccessToWebPageCommand.hasAccess(eq("/staff-news/*"), same(widgetContext.getUserSession())))
          .thenReturn(staffNewsIsOpen);
      access.when(() -> ValidateUserAccessToWebPageCommand.hasAccess(eq("/old-news/*"), same(widgetContext.getUserSession())))
          .thenReturn(true);
      repository.when(() -> BlogPostRepository.findAll(any(), any())).thenReturn(new ArrayList<>());

      new BlogPostSearchResultsWidget().execute(widgetContext);

      ArgumentCaptor<BlogPostSpecification> specCaptor = ArgumentCaptor.forClass(BlogPostSpecification.class);
      repository.verify(() -> BlogPostRepository.findAll(specCaptor.capture(), any()));
      return specCaptor.getValue();
    }
  }

  @Test
  void aVisitorOnlySearchesTheBlogsTheyCanOpen() {
    // "staff-news" is enabled and its posts are published, but its posts are served by a page
    // this visitor cannot open. "old-news" is disabled, which the post page refuses to visitors.
    BlogPostSpecification spec = searchASiteWithThreeBlogs(false);

    assertEquals(List.of(1L), new ArrayList<>(spec.getBlogIdList()),
        "only the blog this visitor can open may be searched");
  }

  @Test
  void aVisitorDoesNotFindArchivedPostsOrPostsScheduledForLater() {
    // The post page refuses both to a visitor, so a result would show an excerpt of a post whose
    // own link is refused
    BlogPostSpecification spec = searchASiteWithThreeBlogs(false);

    assertEquals(DataConstants.FALSE, spec.getArchivedOnly(), "archived posts must be left out");
    assertTrue(spec.isExcludeScheduledForLater(), "posts whose start date has not arrived must be left out");
    assertEquals(DataConstants.TRUE, spec.getPublishedOnly());
  }

  @Test
  void anEditorStillFindsWhatAnEditorCanOpen() {
    // The post page lets an admin or content manager open a disabled blog, an archived post and
    // a scheduled post, so search does not hide them from one
    setRoles(widgetContext, CONTENT_MANAGER);

    BlogPostSpecification spec = searchASiteWithThreeBlogs(true);

    assertEquals(List.of(1L, 2L, 3L), new ArrayList<>(spec.getBlogIdList()));
    assertEquals(DataConstants.UNDEFINED, spec.getArchivedOnly());
    assertFalse(spec.isExcludeScheduledForLater());
  }

  @Test
  void aSearchScopedToABlogTheVisitorCannotOpenFindsNothing() {
    // The widget's blogUniqueId preference narrows the search; it must not widen it. The query
    // is still scoped to that blog, and the blog is not among the ones the visitor may search,
    // so the two conditions together match nothing.
    preferences.put("blogUniqueId", "staff-news");

    BlogPostSpecification spec = searchASiteWithThreeBlogs(false);

    assertEquals(2L, spec.getBlogId());
    assertFalse(spec.getBlogIdList().contains(2L), "the scoped blog is not one this visitor may search");
  }
}
