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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.simisinc.platform.application.RateLimitCommand;
import com.simisinc.platform.application.admin.LoadSitePropertyCommand;
import com.simisinc.platform.domain.model.cms.WebPage;
import com.simisinc.platform.infrastructure.cache.WebVitalsCollector;
import com.simisinc.platform.infrastructure.persistence.cms.WebPageRepository;
import com.simisinc.platform.presentation.widgets.login.AccountValidationWidget;
import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import java.io.IOException;
import java.io.Reader;
import java.util.List;
import java.util.Set;

/**
 * API endpoint for receiving Core Web Vitals metrics from client-side collectors.
 *
 * Accepts POST requests with JSON payload containing real user metrics:
 *   {
 *     "url": "/news/article",
 *     "metrics": {
 *       "LCP": {"value": 2500, "rating": "good"},
 *       "CLS": {"value": 0.1, "rating": "good"},
 *       "INP": {"value": 150, "rating": "good"},
 *       "FCP": {"value": 1200, "rating": "good"},
 *       "TTFB": {"value": 400, "rating": "good"}
 *     }
 *   }
 *
 * Metrics that are undefined (user left page before metric finalized) are omitted.
 * Stores metrics server-side for trend analysis and admin dashboard display.
 *
 * Only the page's path is stored; see {@link #storedPath(String)}.
 *
 * The endpoint is anonymous, because every public page posts to it, so it trusts nothing about a
 * post: it is rate-limited by address, size-capped, refused from another site, and every field is
 * checked before anything is stored.
 *
 * @author claude
 * @created 7/26/26
 */
@WebServlet(name = "WebVitalsApi", urlPatterns = "/rum/vitals")
public class WebVitalsApiController extends HttpServlet {

  private static Log LOG = LogFactory.getLog(WebVitalsApiController.class);
  private static ObjectMapper objectMapper = new ObjectMapper();

  /**
   * Pages whose path carries a one-time token after this prefix. An account setup or
   * password-reset link is {@code /validate-account/<token>}, so the path itself is a credential
   * until the link is used or expires. A measurement from such a page is stored under the prefix.
   */
  static final List<String> TOKEN_ROUTES = List.of(AccountValidationWidget.BASE_PATH);

  /**
   * The address a measurement is stored under: the page's path, and nothing else.
   *
   * <p>The query string and fragment are dropped. They can hold what a visitor searched for, an
   * email address, or a one-time token (mailing-list confirm and unsubscribe links, page preview
   * links), and the stored address is kept for up to a year in the daily aggregates and listed on
   * the Web Vitals dashboard. A page whose path carries a token is stored as its route instead,
   * see {@link #TOKEN_ROUTES}.
   *
   * <p>This is done here, on the server, so it holds whatever a client sends.
   *
   * @param url the address the client reported
   * @return the path to store, or null when the value is not a path on this site
   */
  static String storedPath(String url) {
    if (url == null) {
      return null;
    }
    String path = url.trim();
    int end = path.length();
    int query = path.indexOf('?');
    if (query > -1) {
      end = query;
    }
    int fragment = path.indexOf('#');
    if (fragment > -1 && fragment < end) {
      end = fragment;
    }
    path = path.substring(0, end);
    if (!path.startsWith("/")) {
      return null;
    }
    for (String route : TOKEN_ROUTES) {
      if (path.startsWith(route + "/")) {
        return route;
      }
    }
    return path;
  }

  /** A real post is a few hundred bytes: five metrics, a path, a width and a connection type. */
  static final int MAX_BODY_CHARS = 4096;

  /** The url column's length */
  static final int MAX_PATH_LENGTH = 2048;

  /** The values {@code navigator.connection.effectiveType} can take */
  static final Set<String> CONNECTION_TYPES = Set.of("slow-2g", "2g", "3g", "4g");

  /** The viewport_width column is a SMALLINT */
  static final int MAX_VIEWPORT_WIDTH = 32767;

  /**
   * Whether the browser says this request came from this site's own pages.
   *
   * <p>{@code Sec-Fetch-Site} is set by the browser and cannot be set by a page's script. A post
   * from another site's page says so and is refused. A request without the header is let through:
   * older browsers do not send it, and a client that is not a browser can send whatever it likes,
   * which is what the rate limit and the field checks are for.
   */
  static boolean isFromThisSite(HttpServletRequest request) {
    String fetchSite = request.getHeader("Sec-Fetch-Site");
    return fetchSite == null || "same-origin".equals(fetchSite);
  }

  /**
   * Whether this site would have given this visitor the collector script at all. main.jsp only
   * emits it when analytics is allowed for the visitor; this is the same condition, checked again
   * here so the visitor's choice holds on the server and not only in the page.
   */
  static boolean isAnalyticsAllowed(HttpServletRequest request) {
    if ("true".equals(LoadSitePropertyCommand.loadByName("analytics.honorDnt"))
        && ("1".equals(request.getHeader("DNT")) || "1".equals(request.getHeader("Sec-GPC")))) {
      return false;
    }
    if (!"true".equals(LoadSitePropertyCommand.loadByName("analytics.consentRequired"))) {
      return true;
    }
    Cookie[] cookies = request.getCookies();
    if (cookies != null) {
      for (Cookie cookie : cookies) {
        if ("analytics-consent".equals(cookie.getName())) {
          return "accepted".equals(cookie.getValue());
        }
      }
    }
    return false;
  }

  /**
   * Reads the body, or returns null when it is longer than {@link #MAX_BODY_CHARS}. Nothing past
   * the limit is read, so an oversized post costs no more than a full-sized one.
   */
  static String readBody(Reader reader) throws IOException {
    char[] buffer = new char[MAX_BODY_CHARS + 1];
    int length = 0;
    while (length < buffer.length) {
      int read = reader.read(buffer, length, buffer.length - length);
      if (read < 0) {
        break;
      }
      length += read;
    }
    return length > MAX_BODY_CHARS ? null : new String(buffer, 0, length);
  }

  /** @return the width if it is a whole number a real window could have, otherwise null */
  static Integer plausibleViewportWidth(JsonNode node) {
    if (node == null || !node.isIntegralNumber() || !node.canConvertToInt()) {
      return null;
    }
    int width = node.asInt();
    return width >= 1 && width <= MAX_VIEWPORT_WIDTH ? width : null;
  }

  /** @return the connection type if it is one a browser reports, otherwise null */
  static String knownConnectionType(JsonNode node) {
    if (node == null || !node.isTextual()) {
      return null;
    }
    String value = node.asText();
    return CONNECTION_TYPES.contains(value) ? value : null;
  }

  @Override
  protected void doPost(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {

    response.setContentType("application/json");

    if (!isFromThisSite(request)) {
      response.setStatus(403);
      return;
    }

    // Counted before anything is read, so a refused post spends the allowance too
    if (!RateLimitCommand.isWebVitalsIpAllowedRightNow(request.getRemoteAddr())) {
      response.setStatus(429);
      return;
    }

    try {
      if (!isAnalyticsAllowed(request)) {
        // Answered like a stored measurement: the visitor's choice is nobody else's business
        response.setStatus(204);
        return;
      }

      if (request.getContentLengthLong() > MAX_BODY_CHARS) {
        response.setStatus(413);
        return;
      }
      String body = readBody(request.getReader());
      if (body == null) {
        response.setStatus(413);
        return;
      }

      JsonNode payload;
      try {
        payload = objectMapper.readTree(body);
      } catch (IOException notJson) {
        payload = null;
      }
      if (payload == null || !payload.isObject()) {
        response.setStatus(400);
        response.getWriter().write("{\"error\":\"the body is not a JSON object\"}");
        return;
      }

      // Only the path is kept from here on; the query string never reaches a log line or a table
      String path = storedPath(payload.path("url").asText(null));
      JsonNode metricsNode = payload.path("metrics");

      if (path == null || path.length() > MAX_PATH_LENGTH || !metricsNode.isObject()) {
        response.setStatus(400);
        response.getWriter().write("{\"error\":\"missing url or metrics\"}");
        return;
      }

      // Extract and store each metric
      String sessionId = request.getSession(false) != null ?
          request.getSession().getId() : null;

      // Resolve the CMS page this metric belongs to, if the path matches one
      WebPage page = WebPageRepository.findByLink(path);
      Long webPageId = page != null ? page.getId() : null;

      // Capture request context (no raw user agent is stored, only its hash).
      // Viewport/connection come from the JSON body, not headers: the client uses
      // navigator.sendBeacon() for reliable delivery, which cannot set custom headers.
      // Both are the client's word, so each is kept only if it is a value a browser reports.
      String userAgentRaw = request.getHeader("User-Agent");
      String userAgentHash = userAgentRaw != null ? DigestUtils.sha256Hex(userAgentRaw) : null;
      Integer viewportWidth = plausibleViewportWidth(payload.get("viewportWidth"));
      String connectionType = knownConnectionType(payload.get("connectionType"));

      WebVitalsCollector.collectMetrics(path, metricsNode, sessionId, webPageId, userAgentHash, viewportWidth, connectionType);

      LOG.debug("Stored web vitals for: " + path);

      // Return 204 No Content (success, no response body)
      response.setStatus(204);

    } catch (Exception e) {
      LOG.error("Error processing web vitals: " + e.getMessage(), e);
      response.setStatus(500);
      response.getWriter().write("{\"error\":\"failed to store metrics\"}");
    }
  }

  @Override
  protected void doOptions(HttpServletRequest request, HttpServletResponse response) {
    // No CORS grant: this site's own pages need none to post here, and no other site may
    response.setHeader("Allow", "POST, OPTIONS");
    response.setStatus(204);
  }
}
