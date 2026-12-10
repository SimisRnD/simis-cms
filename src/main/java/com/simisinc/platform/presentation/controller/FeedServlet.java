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

import com.simisinc.platform.application.admin.LoadSitePropertyCommand;
import com.simisinc.platform.application.cms.HtmlCommand;
import com.simisinc.platform.application.cms.ValidateUserAccessToWebPageCommand;
import com.simisinc.platform.domain.model.cms.Blog;
import com.simisinc.platform.domain.model.cms.BlogPost;
import com.simisinc.platform.infrastructure.persistence.cms.BlogPostRepository;
import com.simisinc.platform.application.cms.UrlCommand;
import com.simisinc.platform.infrastructure.database.DataConstraints;
import com.simisinc.platform.infrastructure.persistence.cms.BlogPostSpecification;
import com.simisinc.platform.infrastructure.persistence.cms.BlogRepository;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Serves an Atom 1.0 feed of published blog posts (issue #1182).
 *
 * <p>Two routes, both handled here:
 *
 * <ul>
 * <li>{@code /feed.xml} -- every published post across every blog</li>
 * <li>{@code /feed/{blogUniqueId}} -- one blog's posts; the {@code .xml} suffix is accepted too,
 * but the bare form is what the page advertises and what {@code rel="self"} names</li>
 * </ul>
 *
 * <p>The per-blog route deliberately lives under {@code /feed/} rather than at
 * {@code /{blogUniqueId}/feed.xml}. A blog post's own URL is
 * {@code /{blogUniqueId}/{postUniqueId}} (see SitemapServlet#blogPostEntries), so the latter
 * shape would collide with a real post whose uniqueId happened to be "feed.xml" -- and which of
 * the two won would depend on servlet mapping precedence rather than on anything an author could
 * see. Keeping feeds in their own namespace makes the collision impossible.
 *
 * <p>Atom rather than RSS 2.0: Atom requires a globally unique {@code id} per entry and a
 * well-defined date format, both of which this content already has, and every consumer that
 * reads RSS also reads Atom.
 */
@WebServlet(name = "FeedServlet", urlPatterns = {"/feed.xml", "/feed/*"})
public class FeedServlet extends HttpServlet {

  private static final long serialVersionUID = 8465216157905L;
  private static Log LOG = LogFactory.getLog(FeedServlet.class);

  /** A feed is a summary surface, not an archive -- cap it so one long-lived blog can't grow unbounded. */
  private static final int MAX_ENTRIES = 50;

  @Override
  protected void doGet(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {
    try {
      Map<String, String> sitePropertyMap = LoadSitePropertyCommand.loadAsMap("site");
      String siteUrl = StringUtils.trimToNull(sitePropertyMap.get("site.url"));

      if (siteUrl == null) {
        response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        return;
      }

      // The same gates SitemapServlet applies, and for the same reason: a site an admin has not
      // taken online yet should not be syndicating its content either
      if (!"true".equals(sitePropertyMap.getOrDefault("site.online", "false"))) {
        response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        return;
      }
      if (!"true".equals(sitePropertyMap.getOrDefault("site.feed.xml", "false"))) {
        response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        return;
      }

      // Resolve the requested blog, if any. A /feed/... path that names a blog which does not
      // exist or is disabled is a 404 rather than a silent fall-through to the site-wide feed --
      // quietly serving a different feed than the one asked for is worse than saying no.
      //
      // A blog a signed-out visitor cannot open gets the same answer. An empty feed would not do:
      // its title carries the blog's name.
      Blog blog = null;
      String blogUniqueId = blogUniqueIdFrom(request.getPathInfo());
      if (blogUniqueId != null) {
        blog = BlogRepository.findByUniqueId(blogUniqueId);
        if (blog == null || !blog.getEnabled() || !guestCanReadPostsOf(blog)) {
          response.setStatus(HttpServletResponse.SC_NOT_FOUND);
          return;
        }
      } else if (isPerBlogPath(request.getPathInfo())) {
        // /feed/ with nothing after it names no blog at all
        response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        return;
      }

      RenderedFeed rendered = renderFeed(siteUrl, sitePropertyMap, blog);

      response.setContentType("application/atom+xml");
      response.setCharacterEncoding("UTF-8");
      // State a cache lifetime rather than leaving one to be inferred. With no Cache-Control the
      // response is still cached -- a CDN in front of the site simply applies its own default TTL,
      // so how long a newly published post stays invisible to subscribers is decided by edge
      // configuration nobody chose and nobody can see from here. Observed on the pilot: /feed.xml
      // returned TCP_MISS then TCP_HIT seconds later, with no Cache-Control and no Age on either.
      //
      // 300s, not the 3600s SitemapServlet uses, because the two have opposite jobs. A sitemap is
      // pulled by crawlers on their own schedule and an hour of staleness costs nothing. A feed
      // exists to deliver new posts promptly, and its delay is additive: edge TTL first, then the
      // reader's own poll interval, which is typically 15-60 minutes on its own. Five minutes keeps
      // the part we control small without making every subscriber poll re-run the post query.
      //
      // Conditional requests (#2042). The helpers now live in ConditionalRequest, shared with
      // SitemapServlet. A reader polls on a fixed schedule and almost always finds nothing new, so
      // the validator is what turns those polls into empty 304s instead of resending the document.
      //
      // The tag hashes the rendered body rather than deriving from the newest entry's timestamp. A
      // post edited in place, or newly excluded from syndication (#1419), changes the feed without
      // moving that timestamp, and a timestamp-derived tag would call those unchanged. The cost is
      // that renderFeed has already run by this point: a 304 saves the transfer, not the query.
      // Gating on Last-Modified before rendering would save the query too, but it would answer 304
      // for exactly the edits the body hash exists to catch, so the order here is deliberate.
      String etag = ConditionalRequest.entityTag(rendered.xml);
      response.setHeader("ETag", etag);
      long mostRecentTimestamp = rendered.mostRecentMillis;
      if (mostRecentTimestamp > 0) {
        response.setDateHeader("Last-Modified", mostRecentTimestamp);
      }
      response.setHeader("Cache-Control", "public, max-age=300");

      if (ConditionalRequest.isNotModified(request, mostRecentTimestamp, etag)) {
        response.setStatus(HttpServletResponse.SC_NOT_MODIFIED);
        return;
      }
      response.getWriter().print(rendered.xml);
    } catch (Exception e) {
      LOG.error("Error generating feed: " + e.getMessage());
      response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
    }
  }

  /**
   * True when the request came in on the {@code /feed/*} mapping rather than {@code /feed.xml}.
   * Container behaviour differs on whether an exact {@code /feed} match yields null or "/", so
   * both are treated as the per-blog route with no blog named.
   */
  static boolean isPerBlogPath(String pathInfo) {
    return pathInfo != null;
  }

  /**
   * Extracts the blog uniqueId from a {@code /feed/*} path, tolerating the optional {@code .xml}
   * suffix and a trailing slash. Returns null when the path names no blog.
   */
  static String blogUniqueIdFrom(String pathInfo) {
    if (pathInfo == null) {
      return null;
    }
    String candidate = StringUtils.strip(pathInfo, "/");
    if (StringUtils.isBlank(candidate)) {
      return null;
    }
    if (candidate.toLowerCase().endsWith(".xml")) {
      candidate = candidate.substring(0, candidate.length() - 4);
    }
    // A nested path is not a blog id; only a single segment can name one
    if (candidate.contains("/")) {
      return null;
    }
    return StringUtils.trimToNull(candidate);
  }

  /**
   * Builds the Atom document. Posts are read with the same published/archived filters
   * SitemapServlet uses, so the feed, the sitemap and the site's own search agree about what is
   * public -- a feed that syndicates a post the site will not show is a content leak, not a
   * convenience.
   *
   * <p>Published is not the whole test, so three more conditions are applied to each row: the
   * blog is enabled, the post is inside its start and end dates (the window BlogPostListWidget
   * shows it in), and a signed-out visitor can open the blog's posts
   * ({@link #guestCanReadPostsOf(Blog)}).
   */
  private RenderedFeed renderFeed(String siteUrl, Map<String, String> sitePropertyMap, Blog blog) {
    BlogPostSpecification spec = new BlogPostSpecification();
    spec.setPublishedOnly(true);
    spec.setArchivedOnly(false);
    // Syndication opt-out (#1419): a post can stay published and searchable while being kept out
    // of the feed. Archiving would hide it from the site as well, which is a different decision.
    spec.setExcludedFromFeed(false);
    if (blog != null) {
      spec.setBlogId(blog.getId());
    }

    // Newest first. The <published> element below uses startDate when set and falls back to
    // published, so the ordering has to key on the same value or the feed's own dates come back
    // out of sequence. Without any ORDER BY the database returned rows in arbitrary (effectively
    // insertion) order and the MAX_ENTRIES cap kept whichever 50 arrived first -- on a site whose
    // posts were bulk-imported that was the oldest 50, so recent posts never reached subscribers.
    //
    // No page size is set: the cap is applied below, after posts that are not public (a disabled
    // or restricted blog, a post outside its dates) are skipped, so a SQL LIMIT here would
    // silently under-fill the feed.
    DataConstraints constraints = new DataConstraints();
    constraints.setUseCount(false);
    // setColumnsToSortBy, not setDefaultColumnToSortBy: the "default" setter is the repository's
    // own, and BlogPostRepository#findAll overwrites whatever a caller put there with "post_id"
    // one line after receiving it. Issue #1418 set the sort here and it never reached the SQL --
    // the feed has been in insertion order since, which with MAX_ENTRIES means a site publishes
    // its OLDEST entries and never its recent ones, the exact failure that issue set out to fix.
    // columnsToSortBy is read before the default in DB#appendSortClause, so it survives.
    constraints.setColumnsToSortBy(new String[] { "COALESCE(start_date, published) DESC", "post_id DESC" });
    List<BlogPost> posts = BlogPostRepository.findAll(spec, constraints);
    List<FeedEntry> entries = new ArrayList<>();

    if (posts != null) {
      // BlogPost#getLink() re-queries its Blog on every call; batch-load each referenced Blog
      // once instead, the same way SitemapServlet avoids the equivalent N+1
      Map<Long, Blog> blogById = new HashMap<>();
      // Access belongs to the blog's page, not to each post, so it is decided once per blog
      Map<Long, Boolean> guestCanReadBlog = new HashMap<>();
      if (blog != null) {
        blogById.put(blog.getId(), blog);
        // doGet has already refused a named blog a guest cannot open
        guestCanReadBlog.put(blog.getId(), Boolean.TRUE);
      }
      Timestamp now = new Timestamp(System.currentTimeMillis());
      for (BlogPost post : posts) {
        if (post == null || StringUtils.isBlank(post.getUniqueId())) {
          continue;
        }
        // A post with no start date has no schedule, so it is not held back here. Only a start
        // date that has not arrived, or an end date that has passed, leaves a post out.
        if (!isInsideItsDates(post, now)) {
          continue;
        }
        Blog postBlog = blogById.computeIfAbsent(post.getBlogId(), BlogRepository::findById);
        // A disabled blog's posts are not public even when the post itself is published
        if (postBlog == null || !postBlog.getEnabled() || StringUtils.isBlank(postBlog.getUniqueId())) {
          continue;
        }
        // Nor are the posts of a blog whose page a signed-out visitor cannot open
        if (!guestCanReadBlog.computeIfAbsent(post.getBlogId(), blogId -> guestCanReadPostsOf(postBlog))) {
          continue;
        }
        entries.add(new FeedEntry(post, siteUrl + "/" + postBlog.getUniqueId() + "/" + post.getUniqueId()));
        if (entries.size() >= MAX_ENTRIES) {
          break;
        }
      }
    }

    String siteName = StringUtils.defaultIfBlank(sitePropertyMap.get("site.name"), "Site");
    // A blog may name its own feed. The composed "<site name> - <blog name>" is a reasonable
    // default but a poor publication name: it puts the site's legal suffix in front of every feed,
    // so a reader lists "SimIS, Inc. - Industry News" beside "Dark Reading" and "Ars Technica".
    // Renaming the site is not the answer -- "SimIS, Inc." is right in a page title -- so the blog
    // carries an optional override instead. Blank keeps the composed default.
    String feedTitle = blog != null ? StringUtils.trimToNull(blog.getFeedTitle()) : null;
    if (feedTitle == null) {
      feedTitle = blog != null ? siteName + " - " + blog.getName() : siteName;
    }
    // <id> is the feed's permanent identity, so it keeps the ".xml" spelling every feed was first
    // published with. A reader that keys on it would otherwise take a changed id for a different
    // publication and re-notify subscribers about entries they have already read.
    String feedId = blog != null
        ? siteUrl + "/feed/" + blog.getUniqueId() + ".xml"
        : siteUrl + "/feed.xml";
    // rel="self" is a different thing: it names where the document is actually served, and Atom
    // asks it to match the location it was fetched from. The per-blog route answers both
    // /feed/{blogUniqueId} and the ".xml" spelling, but main.jsp advertises the bare one in the
    // page's <link rel="alternate">, so that is the URL a subscriber holds and the one to name
    // here. Pointing self at a URL nobody fetched is what the W3C validator flags as "Self
    // reference doesn't match document location", and a reader that re-resolves a feed from its
    // own contents follows it to the spelling the site does not advertise.
    String selfUrl = blog != null
        ? siteUrl + "/feed/" + blog.getUniqueId()
        : siteUrl + "/feed.xml";

    StringBuilder xml = new StringBuilder();
    xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
    xml.append("<feed xmlns=\"http://www.w3.org/2005/Atom\">\n");
    xml.append("  <title>").append(escapeXml(feedTitle)).append("</title>\n");
    xml.append("  <link href=\"").append(escapeXml(siteUrl)).append("/\"/>\n");
    xml.append("  <link rel=\"self\" href=\"").append(escapeXml(selfUrl)).append("\"/>\n");
    xml.append("  <id>").append(escapeXml(feedId)).append("</id>\n");
    // Atom requires <updated>; derive it from the newest entry rather than "now" so a feed whose
    // content has not changed keeps a stable value that conditional-GET tooling can rely on
    // Computed once and carried back to doGet: it is both the feed-level <updated> and the
    // Last-Modified validator, and the two must agree or a conditional request answers against a
    // date the feed never advertised.
    Timestamp newest = mostRecent(entries);
    xml.append("  <updated>").append(formatDate(newest)).append("</updated>\n");
    // Atom requires an author on every entry unless the feed carries one of its own (RFC 4287
    // 4.1.2), and this document had neither: the W3C validator rejected it outright with "Missing
    // entry element: author", once per entry. Forgiving readers filled the gap with the feed title;
    // strict ones are entitled to refuse the document.
    //
    // The author is the site, not the staff member who wrote the post. A per-entry author would put
    // individual employees' names on a public surface nothing else here exposes, and would re-query
    // the user record for every entry. site.name is what the feed is listed under anyway.
    xml.append("  <author>\n");
    xml.append("    <name>").append(escapeXml(siteName)).append("</name>\n");
    xml.append("  </author>\n");
    // Prefer the blog's own description. site.description is the company's elevator pitch --
    // "CMMI Level 3 certified, Veteran-Owned Small Business..." -- which is right on a home page and
    // wrong here: a reader prints the subtitle directly under the feed title, so every feed a site
    // publishes introduced itself with the same marketing copy instead of saying what it carries.
    // Two feeds from one site were indistinguishable below the title.
    //
    // Falls back to site.description when a blog has none of its own, so nothing regresses for a
    // site that has not filled one in.
    String feedSubtitle = blog != null ? StringUtils.trimToNull(blog.getDescription()) : null;
    if (feedSubtitle == null) {
      feedSubtitle = StringUtils.trimToNull(sitePropertyMap.get("site.description"));
    }
    if (feedSubtitle != null) {
      xml.append("  <subtitle>").append(escapeXml(feedSubtitle)).append("</subtitle>\n");
    }

    for (FeedEntry entry : entries) {
      BlogPost post = entry.post;
      xml.append("  <entry>\n");
      xml.append("    <title>").append(escapeXml(StringUtils.defaultString(post.getTitle()))).append("</title>\n");
      // #1420: for a curated link post, rel="alternate" -- the link a reader opens -- is the
      // original article. <id> is deliberately NOT changed: Atom requires it to be permanent and
      // unique, and deriving it from the source would collide whenever two posts cite the same
      // article and would change identity if a source URL were corrected, so readers would drop
      // entries or re-notify for old ones. The post's own permalink stays the identity, and is
      // still reachable as rel="related" so the commentary is not lost.
      String sourceUrl = UrlCommand.sanitizeUrl(post.getSourceUrl());
      String alternateUrl = sourceUrl != null ? sourceUrl : entry.url;
      xml.append("    <link rel=\"alternate\" href=\"").append(escapeXml(alternateUrl)).append("\"/>\n");
      if (sourceUrl != null) {
        xml.append("    <link rel=\"related\" href=\"").append(escapeXml(entry.url)).append("\"/>\n");
      }
      xml.append("    <id>").append(escapeXml(entry.url)).append("</id>\n");
      xml.append("    <updated>").append(formatDate(entry.updated())).append("</updated>\n");
      if (post.getStartDate() != null || post.getPublished() != null) {
        xml.append("    <published>")
            .append(formatDate(post.getStartDate() != null ? post.getStartDate() : post.getPublished()))
            .append("</published>\n");
      }
      String summary = summaryFor(post);
      if (summary != null) {
        xml.append("    <summary>").append(escapeXml(summary)).append("</summary>\n");
      }
      xml.append("  </entry>\n");
    }

    xml.append("</feed>\n");
    return new RenderedFeed(xml.toString(), newest == null ? 0L : newest.getTime());
  }

  /** The rendered document and the timestamp used by both its {@code <updated>} element and Last-Modified. */
  private static class RenderedFeed {
    final String xml;
    final long mostRecentMillis;

    RenderedFeed(String xml, long mostRecentMillis) {
      this.xml = xml;
      this.mostRecentMillis = mostRecentMillis;
    }
  }

  /**
   * True when a signed-out visitor can open the blog's posts.
   *
   * <p>A blog's posts are served by a web page record like any other page:
   * LoadWebPageCommand.loadByLink() resolves "/a-blog/a-post" to the "/a-blog/*" page. So every
   * post carries that page's internal flag and its role and group restrictions, and none of those
   * show on the post or on the blog. The blog's route is asked about rather than one post's
   * address because the per-blog feed has to decide before any post has been read.
   *
   * <p>The question is always put as a guest, whoever is requesting the feed: the response is
   * cacheable and feed readers do not sign in.
   */
  static boolean guestCanReadPostsOf(Blog blog) {
    if (blog == null || StringUtils.isBlank(blog.getUniqueId())) {
      return false;
    }
    return ValidateUserAccessToWebPageCommand.hasAccess("/" + blog.getUniqueId() + "/*", new UserSession());
  }

  /**
   * True when now falls inside the post's dates. Either date may be unset: no start date means
   * the post has no schedule, and no end date means it does not expire.
   */
  static boolean isInsideItsDates(BlogPost post, Timestamp now) {
    if (post.getStartDate() != null && post.getStartDate().after(now)) {
      return false;
    }
    return post.getEndDate() == null || !post.getEndDate().before(now);
  }

  /**
   * Prefers the curated summary and falls back to the body with markup stripped. Atom's
   * {@code <summary>} is declared as text here, so raw HTML would have to be escaped into
   * unreadable noise rather than rendered.
   */
  static String summaryFor(BlogPost post) {
    String summary = StringUtils.trimToNull(post.getSummary());
    if (summary != null) {
      return summary;
    }
    if (StringUtils.isBlank(post.getBody())) {
      return null;
    }
    return StringUtils.trimToNull(StringUtils.abbreviate(HtmlCommand.text(post.getBody()), 500));
  }

  private static Timestamp mostRecent(List<FeedEntry> entries) {
    Timestamp newest = null;
    for (FeedEntry entry : entries) {
      Timestamp candidate = entry.updated();
      if (candidate != null && (newest == null || candidate.after(newest))) {
        newest = candidate;
      }
    }
    return newest;
  }

  /** Atom demands RFC 3339; a null date falls back to the epoch so the element is never empty. */
  static String formatDate(Timestamp timestamp) {
    if (timestamp == null) {
      return Instant.EPOCH.toString();
    }
    return timestamp.toInstant().toString();
  }

  static String escapeXml(String value) {
    if (value == null) {
      return "";
    }
    return value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;");
  }

  /** A post paired with the absolute URL it was resolved to, so the blog lookup happens once. */
  private static class FeedEntry {
    private final BlogPost post;
    private final String url;

    FeedEntry(BlogPost post, String url) {
      this.post = post;
      this.url = url;
    }

    Timestamp updated() {
      if (post.getModified() != null) {
        return post.getModified();
      }
      if (post.getStartDate() != null) {
        return post.getStartDate();
      }
      return post.getPublished();
    }
  }
}
