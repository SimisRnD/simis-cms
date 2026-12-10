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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.simisinc.platform.application.admin.LoadSitePropertyCommand;
import com.simisinc.platform.application.cms.LoadBlogCommand;
import com.simisinc.platform.application.cms.LoadWebPageCommand;
import com.simisinc.platform.application.cms.ValidateUserAccessToWebPageCommand;
import com.simisinc.platform.domain.model.cms.Blog;
import com.simisinc.platform.domain.model.cms.BlogPost;
import com.simisinc.platform.domain.model.cms.WebPage;
import com.simisinc.platform.infrastructure.persistence.cms.WebPageRepository;
import com.simisinc.platform.presentation.controller.UserSession;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

/**
 * Tells IndexNow-participating search engines (Bing, Yandex, Naver, Seznam and others) that a
 * public URL was added, changed or removed, instead of waiting for their next crawl. See
 * https://www.indexnow.org/documentation. A submission goes to the shared endpoint, which passes
 * it on to every participating engine.
 *
 * <p>Configuration is one environment variable.</p>
 * <ul>
 *   <li>{@code INDEXNOW_KEY} -- 8 to 128 characters of a-z, A-Z, 0-9 and '-'. Generate one with
 *   {@code uuidgen | tr -d '-'} or any random hex string. It is not a secret: IndexNow requires it
 *   to be publicly readable at {@code /indexnow-key.txt} (served by {@code IndexNowKeyServlet}), and
 *   it only proves the submitter controls this host.</li>
 * </ul>
 * <p>The site must also be online ({@code site.online=true}) with an https {@code site.url}, so a
 * development or staging instance never notifies search engines even if the key is set.</p>
 *
 * <p>What is submitted: only an address a signed-out visitor can open right now and that the site
 * already offers in sitemap.xml. Nothing is sent that sitemap.xml does not already disclose; this
 * class only sends it sooner.</p>
 * <ul>
 *   <li>A web page must be enabled, shown in the sitemap, published, not archived, not internal,
 *   inside its publish and expiry dates, and open to a guest under the page's own role and group
 *   rules -- the same access test sitemap.xml and llms.txt apply. The draft flag is deliberately
 *   not part of this: it marks a pending edit on a page whose published content is still live, so
 *   a page that has never been published is recognized by its empty published content instead.</li>
 *   <li>A blog post must be published, not archived, inside its dates, in an enabled blog, and at
 *   an address a guest can open.</li>
 *   <li>A deleted page is reported only when it passed that test just before it was removed, so
 *   deleting a page that was never public does not disclose its address.</li>
 * </ul>
 * <p>A page that goes offline some other way (archived, expired, made internal) is not reported,
 * and neither is a scheduled page at the moment its publish date arrives; search engines find
 * those at their next crawl, as they do without this class.</p>
 *
 * <p>Submissions are coalesced: each notification adds a URL to a pending set and a single flush
 * runs {@link #FLUSH_DELAY_SECONDS} later on a daemon thread, so a burst of saves (the page editor
 * saves several times while someone works, and bulk actions in the page list fire once per page)
 * becomes one POST. The publish request itself never waits on the network and can never fail
 * because of this class.</p>
 *
 * @created 12/9/26
 */
public class IndexNowNotifier {

  private static Log LOG = LogFactory.getLog(IndexNowNotifier.class);

  static final String KEY_ENV = "INDEXNOW_KEY";
  static final String KEY_FILE_PATH = "/indexnow-key.txt";
  static final String ENDPOINT = "https://api.indexnow.org/indexnow";
  static final int FLUSH_DELAY_SECONDS = 30;
  static final int MAX_URLS_PER_REQUEST = 10000;

  private static final Pattern KEY_PATTERN = Pattern.compile("^[a-zA-Z0-9-]{8,128}$");
  private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(10);
  private static final int MAX_LOGGED_RESPONSE_LENGTH = 300;

  private static final Set<String> pending = new LinkedHashSet<>();
  private static boolean flushScheduled = false;
  private static volatile boolean loggedNotConfigured = false;

  private static final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r -> {
    Thread t = new Thread(r, "indexnow-notifier");
    t.setDaemon(true);
    return t;
  });

  private IndexNowNotifier() {
  }

  /** A web page was created, published or updated. */
  public static void onPageSaved(WebPage webPage) {
    try {
      if (!isConfigured() || webPage == null) {
        return;
      }
      if (isPublic(webPage, now())) {
        queue(webPage.getLink());
      }
    } catch (Exception e) {
      LOG.warn("IndexNow: could not queue page: " + e.getMessage());
    }
  }

  /**
   * Whether search engines should be told this page is gone once it is deleted. Ask before
   * removing the page: the answer comes from the stored page, which no longer exists afterwards.
   */
  public static boolean shouldReportRemoval(WebPage webPage) {
    try {
      return isConfigured() && webPage != null && isPublic(webPage, now());
    } catch (Exception e) {
      LOG.warn("IndexNow: could not check a page before its removal: " + e.getMessage());
      return false;
    }
  }

  /** A web page that {@link #shouldReportRemoval(WebPage)} answered true for was deleted. */
  public static void onPageDeleted(String webPageLink) {
    try {
      if (!isConfigured()) {
        return;
      }
      if (StringUtils.isNotBlank(webPageLink) && isPublicPath(webPageLink)) {
        queue(webPageLink);
      }
    } catch (Exception e) {
      LOG.warn("IndexNow: could not queue deleted page: " + e.getMessage());
    }
  }

  /** A blog post was saved. Only a post a guest can read is submitted. */
  public static void onBlogPostSaved(BlogPost blogPost) {
    try {
      if (!isConfigured()) {
        return;
      }
      String link = linkIfPublic(blogPost, now());
      if (link != null) {
        queue(link);
      }
    } catch (Exception e) {
      LOG.warn("IndexNow: could not queue blog post: " + e.getMessage());
    }
  }

  // ---------------------------------------------------------------------------------------------
  // What counts as public. The rules that read only the record are kept pure so they can be unit
  // tested without a database; the two that ask the application are isPublic and guestCanOpen.
  // ---------------------------------------------------------------------------------------------

  /**
   * True when this page is one the site offers to search engines and a guest can open it.
   *
   * <p>The decision is made on the page as stored, not on the object handed in. Several callers
   * publish a pending draft and then pass along the object they loaded beforehand, which still
   * describes the page as it was before the publish.</p>
   */
  static boolean isPublic(WebPage webPage, Timestamp now) {
    WebPage stored = WebPageRepository.findById(webPage.getId());
    return isListable(stored, now) && guestCanOpen(stored.getLink(), now);
  }

  /** The page's own record says it is published and offered to search engines. */
  static boolean isListable(WebPage webPage, Timestamp now) {
    if (!isLive(webPage, now)) {
      return false;
    }
    String link = webPage.getLink();
    // A link ending in "/*" is a route template that renders every address beneath it, not a page
    // of its own; the literal address answers 404
    if (StringUtils.isBlank(link) || link.endsWith("/*")) {
      return false;
    }
    if (!webPage.isEnabled() || !webPage.getShowInSitemap() || webPage.isInternal()) {
      return false;
    }
    // Empty published content is what marks a page that has never been published; the draft flag
    // only says an edit is pending
    if (StringUtils.isBlank(webPage.getPageXml())) {
      return false;
    }
    return isPublicPath(link);
  }

  /** Not archived, and inside its publish and expiry dates. */
  static boolean isLive(WebPage webPage, Timestamp now) {
    if (webPage == null || webPage.getArchived() != null) {
      return false;
    }
    if (webPage.getPublishAt() != null && webPage.getPublishAt().after(now)) {
      return false;
    }
    return webPage.getExpiresAt() == null || !webPage.getExpiresAt().before(now);
  }

  /**
   * True when a signed-out visitor who asked for this address right now would be served it. The
   * address may be a page's own link or one rendered by a route template, such as a blog post.
   */
  static boolean guestCanOpen(String link, Timestamp now) {
    if (!isLive(LoadWebPageCommand.loadByLink(link), now)) {
      return false;
    }
    return ValidateUserAccessToWebPageCommand.hasAccess(link, new UserSession());
  }

  /** The post's own record says it is published and inside its dates. */
  static boolean isListable(BlogPost blogPost, Timestamp now) {
    if (blogPost == null || blogPost.getPublished() == null || blogPost.getArchived() != null) {
      return false;
    }
    if (StringUtils.isBlank(blogPost.getUniqueId()) || blogPost.getPublished().after(now)) {
      return false;
    }
    if (blogPost.getStartDate() != null && blogPost.getStartDate().after(now)) {
      return false;
    }
    return blogPost.getEndDate() == null || !blogPost.getEndDate().before(now);
  }

  /** The post's address when a guest can read the post, otherwise null. */
  static String linkIfPublic(BlogPost blogPost, Timestamp now) {
    if (!isListable(blogPost, now)) {
      return null;
    }
    Blog blog = LoadBlogCommand.loadBlogById(blogPost.getBlogId());
    if (blog == null || !blog.getEnabled() || StringUtils.isBlank(blog.getUniqueId())) {
      return null;
    }
    String link = "/" + blog.getUniqueId() + "/" + blogPost.getUniqueId();
    return guestCanOpen(link, now) ? link : null;
  }

  /** Paths that are never public content, whatever their page record says. */
  static boolean isPublicPath(String link) {
    String path = normalizePath(link);
    return !(path.equals("/admin") || path.startsWith("/admin/")
        || path.startsWith("/json/") || path.startsWith("/api/")
        || path.equals("/my-page") || path.startsWith("/my-page/")
        || path.equals("/login") || path.equals("/logout"));
  }

  // ---------------------------------------------------------------------------------------------
  // Key and payload rules, also pure
  // ---------------------------------------------------------------------------------------------

  static boolean isValidKey(String key) {
    return key != null && KEY_PATTERN.matcher(key).matches();
  }

  static String normalizePath(String link) {
    String trimmed = StringUtils.trimToEmpty(link);
    return "/" + trimmed.replaceAll("^/+", "");
  }

  /** Absolute URL for a site-relative path, or null if siteUrl is not an https origin. */
  static String toAbsoluteUrl(String siteUrl, String link) {
    String origin = StringUtils.stripEnd(StringUtils.trimToEmpty(siteUrl), "/");
    if (!origin.startsWith("https://")) {
      return null;
    }
    String path = normalizePath(link);
    return "/".equals(path) ? origin + "/" : origin + path;
  }

  static String hostOf(String siteUrl) {
    try {
      return URI.create(StringUtils.trimToEmpty(siteUrl)).getHost();
    } catch (Exception e) {
      return null;
    }
  }

  static String buildPayload(String siteUrl, String key, List<String> absoluteUrls) throws Exception {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("host", hostOf(siteUrl));
    body.put("key", key);
    body.put("keyLocation", toAbsoluteUrl(siteUrl, KEY_FILE_PATH));
    body.put("urlList", absoluteUrls);
    return new ObjectMapper().writeValueAsString(body);
  }

  /** The configured key, or null when IndexNow is not configured. */
  public static String configuredKey() {
    String key = StringUtils.trimToNull(System.getenv(KEY_ENV));
    return isValidKey(key) ? key : null;
  }

  // ---------------------------------------------------------------------------------------------
  // Queueing and delivery
  // ---------------------------------------------------------------------------------------------

  /** Checked before any other work, so an unconfigured install never loads a page or a blog. */
  private static boolean isConfigured() {
    if (configuredKey() == null) {
      logNotConfiguredOnce();
      return false;
    }
    return true;
  }

  private static void queue(String link) {
    synchronized (pending) {
      pending.add(normalizePath(link));
      if (!flushScheduled) {
        flushScheduled = true;
        executor.schedule(IndexNowNotifier::flush, FLUSH_DELAY_SECONDS, TimeUnit.SECONDS);
      }
    }
  }

  private static void flush() {
    List<String> paths;
    synchronized (pending) {
      paths = new ArrayList<>(pending);
      pending.clear();
      flushScheduled = false;
    }
    if (paths.isEmpty()) {
      return;
    }
    try {
      String key = configuredKey();
      if (key == null) {
        return;
      }
      if (!"true".equals(LoadSitePropertyCommand.loadByName("site.online", "false"))) {
        LOG.debug("IndexNow: site is not online; skipping " + paths.size() + " URL(s)");
        return;
      }
      String siteUrl = LoadSitePropertyCommand.loadByName("site.url");
      List<String> urls = new ArrayList<>();
      for (String path : paths) {
        String url = toAbsoluteUrl(siteUrl, path);
        if (url != null) {
          urls.add(url);
        }
      }
      if (urls.isEmpty() || hostOf(siteUrl) == null) {
        LOG.info("IndexNow: site.url is not an https origin; nothing submitted");
        return;
      }
      for (int i = 0; i < urls.size(); i += MAX_URLS_PER_REQUEST) {
        submit(siteUrl, key, urls.subList(i, Math.min(urls.size(), i + MAX_URLS_PER_REQUEST)));
      }
    } catch (Exception e) {
      LOG.warn("IndexNow: flush failed, continuing: " + e.getMessage(), e);
    }
  }

  private static void submit(String siteUrl, String key, List<String> urls) throws Exception {
    HttpRequest request = HttpRequest.newBuilder()
        .uri(URI.create(ENDPOINT))
        .timeout(HTTP_TIMEOUT)
        .header("Content-Type", "application/json; charset=utf-8")
        .POST(HttpRequest.BodyPublishers.ofString(buildPayload(siteUrl, key, urls)))
        .build();
    HttpClient client = HttpClient.newBuilder().connectTimeout(HTTP_TIMEOUT).build();
    HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
    int status = response.statusCode();
    // 200 = accepted, 202 = accepted pending key validation (normal on first use)
    if (status == 200 || status == 202) {
      LOG.info("IndexNow: submitted " + urls.size() + " URL(s) (status " + status + ")");
    } else {
      LOG.warn("IndexNow: submission rejected (status " + status + "): "
          + StringUtils.abbreviate(StringUtils.normalizeSpace(response.body()), MAX_LOGGED_RESPONSE_LENGTH)
          + " -- 403 usually means " + KEY_FILE_PATH + " is not serving the configured key");
    }
  }

  private static void logNotConfiguredOnce() {
    if (!loggedNotConfigured) {
      loggedNotConfigured = true;
      LOG.info("IndexNow is not configured (" + KEY_ENV + " env var missing or invalid); "
          + "search engines will find changes on their next crawl instead.");
    }
  }

  private static Timestamp now() {
    return new Timestamp(System.currentTimeMillis());
  }
}
