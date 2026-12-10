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
import com.simisinc.platform.application.cms.ValidateUserAccessToWebPageCommand;
import com.simisinc.platform.domain.model.cms.Blog;
import com.simisinc.platform.domain.model.cms.BlogPost;
import com.simisinc.platform.domain.model.cms.CalendarEvent;
import com.simisinc.platform.domain.model.cms.Wiki;
import com.simisinc.platform.domain.model.cms.WikiPage;
import com.simisinc.platform.domain.model.cms.WebPage;
import com.simisinc.platform.domain.model.items.Item;
import com.simisinc.platform.infrastructure.persistence.cms.BlogPostRepository;
import com.simisinc.platform.infrastructure.persistence.cms.BlogPostSpecification;
import com.simisinc.platform.infrastructure.persistence.cms.BlogRepository;
import com.simisinc.platform.infrastructure.persistence.cms.CalendarEventRepository;
import com.simisinc.platform.infrastructure.persistence.cms.CalendarEventSpecification;
import com.simisinc.platform.infrastructure.persistence.cms.WebPageRepository;
import com.simisinc.platform.infrastructure.persistence.cms.WebPageSpecification;
import com.simisinc.platform.infrastructure.persistence.cms.WikiPageRepository;
import com.simisinc.platform.infrastructure.persistence.cms.WikiPageSpecification;
import com.simisinc.platform.infrastructure.persistence.cms.WikiRepository;
import com.simisinc.platform.infrastructure.persistence.items.ItemRepository;
import com.simisinc.platform.infrastructure.persistence.items.ItemSpecification;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@WebServlet(name = "SitemapServlet", urlPatterns = "/sitemap.xml")
public class SitemapServlet extends HttpServlet {

  private static final Log LOG = LogFactory.getLog(SitemapServlet.class);

  // The sitemap protocol's own documented default -- omitted from output (see formatPriority)
  // rather than emitted, both because stating it explicitly is redundant and because it lets a
  // genuinely-unset priority (which now reads back as this same value, see WebPage's field default)
  // render identically to an explicit admin choice of 0.5
  private static final BigDecimal DEFAULT_PRIORITY = new BigDecimal("0.5");

  // The sitemap protocol's own hard cap: 50,000 URLs (or 50MB uncompressed, whichever comes
  // first) per sitemap file. Used both as the "is a single file still enough" threshold and as
  // the per-child chunk size once we're over it -- at plausible per-<url> sizes, 50,000 entries
  // stays far under the 50MB half of the cap, so URL count is the only limit worth tracking here.
  static final int MAX_URLS_PER_SITEMAP = 50_000;

  protected void doGet(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {

    response.setContentType("application/xml;charset=UTF-8");

    try {
      Map<String, String> sitePropertyMap = LoadSitePropertyCommand.loadAsMap("site");
      String siteUrl = sitePropertyMap.get("site.url");

      if (StringUtils.isBlank(siteUrl)) {
        response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        response.getWriter().print("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        response.getWriter().print("<!-- Site URL not configured -->\n");
        return;
      }

      // Same "not yet public" gate PageServlet uses for anonymous visitors -- a site an admin
      // hasn't taken online shouldn't be discoverable via its sitemap either
      if (!"true".equals(sitePropertyMap.getOrDefault("site.online", "false"))) {
        response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        return;
      }

      if (!"true".equals(sitePropertyMap.getOrDefault("site.sitemap.xml", "false"))) {
        response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        return;
      }

      List<SitemapUrlEntry> allEntries = buildAllEntries(siteUrl);
      int totalUrls = allEntries.size();
      int totalPages = (int) Math.ceil(totalUrls / (double) MAX_URLS_PER_SITEMAP);

      // Exactly one of these three shapes goes out: a single page's chunk (issue #621), the
      // sitemapindex pointing at all chunks (also #621), or -- the common case -- one flat
      // urlset. mostRecentTimestamp is scoped to whichever entries are actually in the response,
      // not the whole site, so a paginated chunk's own Last-Modified reflects only its own pages.
      String content;
      long mostRecentTimestamp;

      String pageParam = request.getParameter("page");
      if (pageParam != null) {
        // A ?page=N sitemap chunk only exists as its own resource once pagination actually
        // kicked in -- below the threshold there's nothing for it to address but the single
        // unparameterized sitemap, so treat it as a 404 rather than silently re-serving that.
        Integer page = parsePositiveInt(pageParam);
        if (totalUrls <= MAX_URLS_PER_SITEMAP || page == null || page < 1 || page > totalPages) {
          response.setStatus(HttpServletResponse.SC_NOT_FOUND);
          return;
        }
        List<SitemapUrlEntry> pageEntries = pageOf(allEntries, page);
        content = renderUrlset(pageEntries);
        mostRecentTimestamp = mostRecentTimestamp(pageEntries);
      } else if (totalUrls > MAX_URLS_PER_SITEMAP) {
        content = renderSitemapIndex(siteUrl, totalPages);
        mostRecentTimestamp = mostRecentTimestamp(allEntries);
      } else {
        content = renderUrlset(allEntries);
        mostRecentTimestamp = mostRecentTimestamp(allEntries);
      }

      // Conditional-request support (issue #619): a sitemap is re-fetched periodically by
      // crawlers, almost always unchanged -- avoid resending the full body (and, via
      // If-Modified-Since, avoid even the DB queries above on a future request a reverse proxy
      // short-circuits) when nothing has changed since the client's last fetch. Per RFC 7232
      // section 3.3, If-None-Match takes precedence over If-Modified-Since when both are present.
      String etag = ConditionalRequest.entityTag(content);
      response.setHeader("ETag", etag);
      if (mostRecentTimestamp > 0) {
        response.setDateHeader("Last-Modified", mostRecentTimestamp);
      }
      response.setHeader("Cache-Control", "public, max-age=3600");

      if (ConditionalRequest.isNotModified(request, mostRecentTimestamp, etag)) {
        response.setStatus(HttpServletResponse.SC_NOT_MODIFIED);
        return;
      }

      response.setStatus(HttpServletResponse.SC_OK);
      if (ConditionalRequest.gzipSupported(request)) {
        byte[] gzipped = ConditionalRequest.gzip(content);
        response.setHeader("Content-Encoding", "gzip");
        response.setContentLength(gzipped.length);
        try (OutputStream os = response.getOutputStream()) {
          os.write(gzipped);
        }
      } else {
        response.getWriter().print(content);
      }
    } catch (Exception e) {
      LOG.error("Error generating sitemap.xml: " + e.getMessage(), e);
      response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
      response.getWriter().print("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
      response.getWriter().print("<!-- Error generating sitemap -->\n");
    }
  }

  // isNotModified, gzipSupported and gzip moved to ConditionalRequest (#2042) so FeedServlet
  // can use the same conditional-request handling. Behavior here is unchanged.

  private List<SitemapUrlEntry> buildAllEntries(String siteUrl) {
    List<SitemapUrlEntry> entries = new ArrayList<>();
    entries.add(new SitemapUrlEntry(escapeXml(siteUrl) + "/", null, "daily", "1.0", 0L));
    entries.addAll(webPageEntries(siteUrl));
    entries.addAll(itemEntries(siteUrl));
    entries.addAll(blogPostEntries(siteUrl));
    entries.addAll(wikiPageEntries(siteUrl));
    entries.addAll(calendarEventEntries(siteUrl));
    return entries;
  }

  private static List<SitemapUrlEntry> pageOf(List<SitemapUrlEntry> allEntries, int page) {
    int fromIndex = (page - 1) * MAX_URLS_PER_SITEMAP;
    int toIndex = Math.min(fromIndex + MAX_URLS_PER_SITEMAP, allEntries.size());
    return allEntries.subList(fromIndex, toIndex);
  }

  private static long mostRecentTimestamp(List<SitemapUrlEntry> entries) {
    long mostRecent = 0L;
    for (SitemapUrlEntry entry : entries) {
      mostRecent = Math.max(mostRecent, entry.modifiedTimestamp);
    }
    return mostRecent;
  }

  private static Integer parsePositiveInt(String value) {
    try {
      return Integer.parseInt(value);
    } catch (NumberFormatException e) {
      return null;
    }
  }

  private String renderUrlset(List<SitemapUrlEntry> entries) {
    StringBuilder xml = new StringBuilder();
    xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
    xml.append("<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n");
    for (SitemapUrlEntry entry : entries) {
      xml.append("  <url>\n");
      xml.append("    <loc>").append(entry.loc).append("</loc>\n");
      if (entry.lastmod != null) {
        xml.append("    <lastmod>").append(entry.lastmod).append("</lastmod>\n");
      }
      if (entry.changefreq != null) {
        xml.append("    <changefreq>").append(entry.changefreq).append("</changefreq>\n");
      }
      if (entry.priority != null) {
        xml.append("    <priority>").append(entry.priority).append("</priority>\n");
      }
      xml.append("  </url>\n");
    }
    xml.append("</urlset>");
    return xml.toString();
  }

  /**
   * Rendered in place of a single &lt;urlset&gt; once the total URL count exceeds
   * {@link #MAX_URLS_PER_SITEMAP} -- points at MAX_URLS_PER_SITEMAP-sized child sitemaps served
   * by this same servlet via {@code ?page=1..N}, per the sitemap protocol's own chunking scheme.
   */
  private String renderSitemapIndex(String siteUrl, int totalPages) {
    StringBuilder xml = new StringBuilder();
    xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
    xml.append("<sitemapindex xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n");
    for (int page = 1; page <= totalPages; page++) {
      xml.append("  <sitemap>\n");
      xml.append("    <loc>").append(escapeXml(siteUrl + "/sitemap.xml?page=" + page)).append("</loc>\n");
      xml.append("  </sitemap>\n");
    }
    xml.append("</sitemapindex>");
    return xml.toString();
  }

  private List<SitemapUrlEntry> webPageEntries(String siteUrl) {
    List<SitemapUrlEntry> entries = new ArrayList<>();
    try {
      WebPageSpecification spec = new WebPageSpecification();
      spec.setEnabled(1);
      spec.setInSitemap(true);
      spec.setArchivedOnly(false);
      List<WebPage> pages = WebPageRepository.findAll(spec, null);

      // sitemap.xml is fully public and unauthenticated -- a page's own enabled/inSitemap flags
      // say nothing about whether an anonymous visitor is actually allowed to reach it (a role- or
      // group-restricted page can still have "Show in Sitemap.xml?" on). Same check
      // LlmsTxtServlet.buildPagesSection() already applies to this same entity, for the same
      // reason: don't advertise a URL a guest would just be denied on.
      UserSession anonymousSession = new UserSession();
      Timestamp now = new Timestamp(System.currentTimeMillis());

      if (pages != null) {
        for (WebPage page : pages) {
          // Draft is deliberately not filtered here: a page keeps its published page_xml when
          // draft=true (draft only means it also has a pending edit -- see WebPageRepository.publish(),
          // the only place that clears page_xml, which always flips draft back to false in the same
          // statement). Blank pageXml is what correctly excludes a page that has never been published.
          // A link ending in "/*" is a wildcard route template, not a page: one web page record
          // renders every URL beneath it (e.g. "/news/*" renders each news article). The literal
          // string answers 404, so it must never reach a file that tells crawlers what to fetch.
          // PageServlet.computeCanonicalUrl() already excludes these links for the same reason.
          // A page can hold published content and still be closed to visitors by its dates:
          // PageServlet answers 404 before publishAt and 410 after expiresAt, and neither is part
          // of the access check below.
          if (page != null && StringUtils.isNotBlank(page.getLink()) && !page.getLink().endsWith("/*")
              && StringUtils.isNotBlank(page.getPageXml())
              && isInsideItsDates(page.getPublishAt(), page.getExpiresAt(), now)
              && ValidateUserAccessToWebPageCommand.hasAccess(page.getLink(), anonymousSession)) {
            String lastmod = page.getModified() != null ? formatDate(page.getModified()) : null;
            long modifiedTimestamp = page.getModified() != null ? page.getModified().getTime() : 0L;
            String changefreq = StringUtils.isNotBlank(page.getSitemapChangeFrequency())
                ? escapeXml(page.getSitemapChangeFrequency())
                : null;
            String priority = formatPriority(page.getSitemapPriority());
            entries.add(new SitemapUrlEntry(escapeXml(siteUrl + page.getLink()), lastmod, changefreq, priority, modifiedTimestamp));
          }
        }
      }
    } catch (Exception e) {
      LOG.warn("Error adding web pages to sitemap: " + e.getMessage());
    }
    return entries;
  }

  private List<SitemapUrlEntry> itemEntries(String siteUrl) {
    List<SitemapUrlEntry> entries = new ArrayList<>();
    try {
      ItemSpecification spec = new ItemSpecification();
      spec.setApprovedOnly(true);
      // sitemap.xml is fully public and unauthenticated -- without this, an approved item in a
      // private, group-restricted collection was still listed (existence, URL, and last-modified
      // date disclosed to anyone), even though the item detail page itself correctly denies an
      // anonymous visitor who follows the link. GUEST_ID is what actually applies the
      // collections.allows_guests / group-membership restriction at the query level (see
      // ItemRepository.createSearchWhereStatement) -- the same mechanism ItemsSearchResultsWidget
      // already uses for real, live guest-facing search results.
      spec.setForUserId(UserSession.GUEST_ID);
      List<Item> items = ItemRepository.findAll(spec, null);

      if (items != null) {
        for (Item item : items) {
          if (item != null && item.getId() != null && StringUtils.isNotBlank(item.getUniqueId())) {
            String itemLink = "/show/" + item.getUniqueId();
            String lastmod = item.getModified() != null ? formatDate(item.getModified()) : null;
            long modifiedTimestamp = item.getModified() != null ? item.getModified().getTime() : 0L;
            entries.add(new SitemapUrlEntry(escapeXml(siteUrl + itemLink), lastmod, "monthly", "0.6", modifiedTimestamp));
          }
        }
      }
    } catch (Exception e) {
      LOG.warn("Error adding items to sitemap: " + e.getMessage());
    }
    return entries;
  }

  /**
   * One entry per blog post a guest can read. The query keeps BlogPostSearchResultsWidget's
   * definition of "publicly findable" (setPublishedOnly(true) -- published IS NOT NULL), and three
   * more conditions are applied to each row, because published says nothing about any of them:
   * the blog is enabled (BlogPostWidget refuses a disabled blog to everyone but an editor), the
   * post is inside its start and end dates (the window BlogPostListWidget shows it in), and a
   * guest can open its address (see the comment in the loop). No changefreq/priority is set
   * since, unlike WebPage, BlogPost has no per-post override for either -- inventing a value here
   * would be a guess, not real data.
   */
  private List<SitemapUrlEntry> blogPostEntries(String siteUrl) {
    List<SitemapUrlEntry> entries = new ArrayList<>();
    try {
      BlogPostSpecification spec = new BlogPostSpecification();
      spec.setPublishedOnly(true);
      spec.setArchivedOnly(false);
      List<BlogPost> posts = BlogPostRepository.findAll(spec, null);

      if (posts != null) {
        // BlogPost#getLink() re-queries its Blog on every call; batch-load each referenced Blog
        // once instead, the same way WikiSearchResultsWidget avoids the equivalent N+1 for wikis
        Map<Long, Blog> blogById = new HashMap<>();

        // A blog's URLs are served by a web page record like any other page --
        // LoadWebPageCommand.loadByLink() resolves "/a-blog/a-post" to the "/a-blog/*" page -- so a
        // post carries that page's internal flag and its role and group restrictions.
        // wikiPageEntries() below applies this check for the same reason: don't advertise a URL a
        // guest would just be denied on (issue #1402).
        UserSession anonymousSession = new UserSession();

        // Access is a property of the blog's route page, not of the individual post, so it is
        // decided once per blog rather than once per post
        Map<Long, Boolean> guestCanReachBlog = new HashMap<>();

        Timestamp now = new Timestamp(System.currentTimeMillis());

        for (BlogPost post : posts) {
          if (post == null || StringUtils.isBlank(post.getUniqueId())) {
            continue;
          }
          // A post with no start date has no schedule, so it is not held back here. Only a date
          // that is set and has not arrived, or an end date that has passed, leaves a post out.
          if (!isInsideItsDates(post.getStartDate(), post.getEndDate(), now)) {
            continue;
          }
          Blog blog = blogById.computeIfAbsent(post.getBlogId(), BlogRepository::findById);
          if (blog == null || !blog.getEnabled()) {
            continue;
          }
          String blogPostPath = "/" + blog.getUniqueId() + "/" + post.getUniqueId();
          if (!guestCanReachBlog.computeIfAbsent(post.getBlogId(),
              blogId -> ValidateUserAccessToWebPageCommand.hasAccess(blogPostPath, anonymousSession))) {
            continue;
          }
          String lastmod = post.getModified() != null ? formatDate(post.getModified()) : null;
          long modifiedTimestamp = post.getModified() != null ? post.getModified().getTime() : 0L;
          entries.add(new SitemapUrlEntry(
              escapeXml(siteUrl + blogPostPath), lastmod, null, null, modifiedTimestamp));
        }
      }
    } catch (Exception e) {
      LOG.warn("Error adding blog posts to sitemap: " + e.getMessage());
    }
    return entries;
  }

  /**
   * One entry per wiki page belonging to an enabled wiki. Wiki pages have no draft/published
   * concept of their own (see WikiPage/WikiPageSpecification) -- the parent Wiki's enabled flag
   * is the only visibility signal that exists, so it's the only one enforced here, matching what
   * WikiSearchResultsWidget itself checks.
   */
  private List<SitemapUrlEntry> wikiPageEntries(String siteUrl) {
    List<SitemapUrlEntry> entries = new ArrayList<>();
    try {
      List<WikiPage> pages = WikiPageRepository.findAll(new WikiPageSpecification(), null);

      if (pages != null) {
        Map<Long, Wiki> wikiById = new HashMap<>();

        // sitemap.xml is fully public and unauthenticated, and wiki.enabled says nothing about
        // whether an anonymous visitor may actually reach the wiki. A wiki's URLs are served by a
        // web page record like any other page -- LoadWebPageCommand.loadByLink() resolves
        // "/a-wiki/a-page" to the "/a-wiki" page whose XML carries name="/*" -- so the wiki route
        // carries the same role and group restrictions every other page does. webPageEntries()
        // above already applies this check for the same reason: don't advertise a URL a guest
        // would just be denied on (issue #1402).
        UserSession anonymousSession = new UserSession();

        // Access is a property of the wiki's route page, not of the individual wiki page: every
        // page beneath a wiki resolves to that same web page record, so its layout is loaded and
        // its group rules walked once per wiki rather than once per page.
        Map<Long, Boolean> guestCanReachWiki = new HashMap<>();

        for (WikiPage page : pages) {
          if (page == null || StringUtils.isBlank(page.getUniqueId())) {
            continue;
          }
          Wiki wiki = wikiById.computeIfAbsent(page.getWikiId(), WikiRepository::findById);
          if (wiki == null || !wiki.getEnabled()) {
            continue;
          }
          String wikiPagePath = "/" + wiki.getUniqueId() + "/" + page.getUniqueId();
          if (!guestCanReachWiki.computeIfAbsent(page.getWikiId(),
              wikiId -> ValidateUserAccessToWebPageCommand.hasAccess(wikiPagePath, anonymousSession))) {
            continue;
          }
          String lastmod = page.getModified() != null ? formatDate(page.getModified()) : null;
          long modifiedTimestamp = page.getModified() != null ? page.getModified().getTime() : 0L;
          entries.add(new SitemapUrlEntry(
              escapeXml(siteUrl + wikiPagePath), lastmod, null, null, modifiedTimestamp));
        }
      }
    } catch (Exception e) {
      LOG.warn("Error adding wiki pages to sitemap: " + e.getMessage());
    }
    return entries;
  }

  /**
   * One entry per publicly-viewable calendar event (issue #1181). Events were previously absent
   * from the sitemap entirely, so /calendar-event/... URLs were discoverable only by following a
   * link out of a rendered calendar widget.
   *
   * <p>Visibility is enforced with three filters rather than one. calendarEnabledOnly mirrors the
   * check CalendarEventDetailsWidget performs before it will render an event at all, so the
   * sitemap can never advertise a URL that answers 404 to a visitor. publishedOnly and
   * archivedOnly are deliberately stricter than that widget, which today gates on the parent
   * calendar alone: an unpublished or archived event is not something to hand a crawler, and
   * erring toward advertising less is the only safe direction for a file whose whole purpose is
   * to tell search engines what to index.
   *
   * <p>No changefreq/priority is set -- like BlogPost, CalendarEvent has no per-record override
   * for either, and inventing one would be a guess rather than real data.
   */
  private List<SitemapUrlEntry> calendarEventEntries(String siteUrl) {
    List<SitemapUrlEntry> entries = new ArrayList<>();
    try {
      CalendarEventSpecification spec = new CalendarEventSpecification();
      spec.setCalendarEnabledOnly(true);
      spec.setPublishedOnly(true);
      spec.setArchivedOnly(false);
      List<CalendarEvent> calendarEvents = CalendarEventRepository.findAll(spec, null);

      if (calendarEvents != null) {
        for (CalendarEvent calendarEvent : calendarEvents) {
          if (calendarEvent == null || StringUtils.isBlank(calendarEvent.getUniqueId())) {
            continue;
          }
          String lastmod = calendarEvent.getModified() != null ? formatDate(calendarEvent.getModified()) : null;
          long modifiedTimestamp = calendarEvent.getModified() != null ? calendarEvent.getModified().getTime() : 0L;
          entries.add(new SitemapUrlEntry(
              escapeXml(siteUrl + "/calendar-event/" + calendarEvent.getUniqueId()), lastmod, null, null,
              modifiedTimestamp));
        }
      }
    } catch (Exception e) {
      LOG.warn("Error adding calendar events to sitemap: " + e.getMessage());
    }
    return entries;
  }

  /**
   * True when now falls inside a record's dates. Either date may be unset: no opening date means
   * the record is already open, and no closing date means it never closes.
   */
  static boolean isInsideItsDates(Timestamp opens, Timestamp closes, Timestamp now) {
    if (opens != null && opens.after(now)) {
      return false;
    }
    return closes == null || !closes.before(now);
  }

  /**
   * Returns the priority formatted to one decimal place, or null when it should be omitted from
   * the output entirely -- either because it's genuinely unset, because it's the sitemap
   * protocol's own documented default of 0.5 (redundant to state explicitly), or because it's
   * exactly 0. WebPage's sitemapPriority field used to default to a bare `new BigDecimal(0)`
   * instead of the intended 0.5, so any page saved before that default was fixed has 0 stored even
   * though no admin ever deliberately chose the sitemap's lowest possible priority for their page.
   * Treating a stored 0 the same as "unset" for rendering avoids a data migration that couldn't
   * reliably tell that apart from a genuine (if unlikely) admin choice of exactly 0.0.
   */
  static String formatPriority(BigDecimal priority) {
    if (priority == null
        || priority.compareTo(BigDecimal.ZERO) == 0
        || priority.compareTo(DEFAULT_PRIORITY) == 0) {
      return null;
    }
    return priority.setScale(1, RoundingMode.HALF_UP).toPlainString();
  }

  private String formatDate(Date date) {
    if (date == null) return "";
    SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd");
    return sdf.format(date);
  }

  private String escapeXml(String text) {
    if (text == null) return "";
    return text.replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;");
  }

  /** One &lt;url&gt; entry's already-formatted, already-escaped field values. */
  private static class SitemapUrlEntry {
    final String loc;
    final String lastmod;
    final String changefreq;
    final String priority;
    final long modifiedTimestamp;

    SitemapUrlEntry(String loc, String lastmod, String changefreq, String priority, long modifiedTimestamp) {
      this.loc = loc;
      this.lastmod = lastmod;
      this.changefreq = changefreq;
      this.priority = priority;
      this.modifiedTimestamp = modifiedTimestamp;
    }
  }
}
