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

package com.simisinc.platform.application;

import com.github.benmanes.caffeine.cache.Cache;
import com.simisinc.platform.application.admin.LoadSitePropertyCommand;
import com.simisinc.platform.domain.model.App;
import com.simisinc.platform.infrastructure.cache.CacheManager;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import java.time.Duration;

/**
 * Methods for rate limiting
 *
 * @author matt rajkowski
 * @created 9/20/2022 9:05 PM
 */
public class RateLimitCommand {

  public static final String INVALID_ATTEMPTS = "Too many attempts. Please try again later.";
  private static Log LOG = LogFactory.getLog(RateLimitCommand.class);

  static final int DEFAULT_IP_MAX_ATTEMPTS = 10;
  static final int DEFAULT_IP_WINDOW_MINUTES = 30;
  static final int DEFAULT_USERNAME_MAX_ATTEMPTS = 5;
  static final int DEFAULT_USERNAME_WINDOW_MINUTES = 30;
  static final int WEB_VITALS_MAX_POSTS = 120;
  static final int WEB_VITALS_WINDOW_MINUTES = 10;

  /**
   * Parses a rate-limit site property to a bounded positive integer -- the value comes from an
   * admin-editable site property, so it must not be able to produce a zero/negative bucket
   * (accidentally disabling rate limiting entirely) or an absurdly large one.
   */
  static int resolveLimitValue(String value, int defaultValue, int max) {
    if (StringUtils.isBlank(value)) {
      return defaultValue;
    }
    try {
      int parsed = Integer.parseInt(value.trim());
      if (parsed < 1) {
        return defaultValue;
      }
      return Math.min(parsed, max);
    } catch (NumberFormatException nfe) {
      return defaultValue;
    }
  }

  /**
   * Rate limiting on a login page can be applied according to the user's username.
   *
   * @param username
   * @param startWatching
   * @return
   */
  public static boolean isUsernameAllowedRightNow(String username, boolean startWatching) {
    Cache cache = CacheManager.getCache(CacheManager.RATE_LIMIT_LOGIN_ATTEMPT_BY_USERNAME_CACHE);
    Bucket bucket;
    synchronized (RateLimitCommand.class) {
      bucket = (Bucket) cache.getIfPresent(username);
      if (bucket == null) {
        if (startWatching) {
          int maxAttempts = resolveLimitValue(
              LoadSitePropertyCommand.loadByName("security.rateLimit.usernameMaxAttempts"), DEFAULT_USERNAME_MAX_ATTEMPTS, 1000);
          int windowMinutes = resolveLimitValue(
              LoadSitePropertyCommand.loadByName("security.rateLimit.usernameWindowMinutes"), DEFAULT_USERNAME_WINDOW_MINUTES, 1440);
          Bandwidth limit = Bandwidth.simple(maxAttempts, Duration.ofMinutes(windowMinutes));
          bucket = Bucket.builder().addLimit(limit).build();
          cache.put(username, bucket);
        }
        return true;
      }
    }
    return bucket.tryConsume(1);
  }

  /**
   * Rate limiting can be applied according to the IP address trying to log in, or access the site.
   * Shared by every feature that rate-limits by raw IP -- web login, forgot-password, newsletter
   * subscribe/unsubscribe, generic form submission, etc. -- so its bucket-keying must not change
   * without checking all of those call sites.
   *
   * @param ipAddress
   * @param startWatching
   * @return
   */
  public static boolean isIpAllowedRightNow(String ipAddress, boolean startWatching) {
    Cache cache = CacheManager.getCache(CacheManager.RATE_LIMIT_ATTEMPT_BY_IP_CACHE);
    return isIpAllowedRightNowInCache(cache, ipAddress, startWatching);
  }

  /**
   * Rate limiting for the REST API's own pre-auth checks in {@code RestRequestFilter} (an initial
   * per-IP throttle, and a second check specifically for invalid/failed API-key attempts). This
   * deliberately reads and writes a cache separate from {@link #isIpAllowedRightNow(String, boolean)}
   * so that an IP repeatedly submitting a bad API key only throttles future API requests from that
   * IP -- it never shares a bucket with, and can never exhaust the allowance for, that same IP's
   * unrelated web login, forgot-password, newsletter, or form-submission attempts.
   *
   * @param ipAddress
   * @param startWatching
   * @return
   */
  public static boolean isApiIpAllowedRightNow(String ipAddress, boolean startWatching) {
    Cache cache = CacheManager.getCache(CacheManager.RATE_LIMIT_ATTEMPT_BY_IP_API_CACHE);
    return isIpAllowedRightNowInCache(cache, ipAddress, startWatching);
  }

  /**
   * Shared bucket-check logic for {@link #isIpAllowedRightNow(String, boolean)} and
   * {@link #isApiIpAllowedRightNow(String, boolean)} -- identical behavior and site-property-driven
   * limit resolution, differing only in which cache (bucket namespace) is consulted.
   */
  private static boolean isIpAllowedRightNowInCache(Cache cache, String ipAddress, boolean startWatching) {
    Bucket bucket;
    synchronized (RateLimitCommand.class) {
      bucket = (Bucket) cache.getIfPresent(ipAddress);
      if (bucket == null) {
        if (startWatching) {
          int maxAttempts = resolveLimitValue(
              LoadSitePropertyCommand.loadByName("security.rateLimit.ipMaxAttempts"), DEFAULT_IP_MAX_ATTEMPTS, 1000);
          int windowMinutes = resolveLimitValue(
              LoadSitePropertyCommand.loadByName("security.rateLimit.ipWindowMinutes"), DEFAULT_IP_WINDOW_MINUTES, 1440);
          Bandwidth limit = Bandwidth.simple(maxAttempts, Duration.ofMinutes(windowMinutes));
          bucket = Bucket.builder().addLimit(limit).build();
          cache.put(ipAddress, bucket);
        }
        return true;
      }
    }
    return bucket.tryConsume(1);
  }

  /**
   * Rate limiting for the Core Web Vitals endpoint, by IP address.
   *
   * <p>The endpoint is anonymous and each post writes up to five rows, so without a ceiling one
   * client can fill the table. The ceiling is well above what browsing produces, one post a page
   * view, and it is fixed: a measurement that is turned away costs nothing but a sample.
   *
   * <p>It uses a cache of its own. Page views must not spend the allowance that
   * {@link #isIpAllowedRightNow(String, boolean)} shares between login and form submissions.
   *
   * @param ipAddress the client's address
   * @return false once the address has used its allowance for the current window
   */
  public static boolean isWebVitalsIpAllowedRightNow(String ipAddress) {
    String key = StringUtils.defaultIfBlank(ipAddress, "unknown");
    Cache cache = CacheManager.getCache(CacheManager.RATE_LIMIT_WEB_VITALS_BY_IP_CACHE);
    Bucket bucket;
    synchronized (RateLimitCommand.class) {
      bucket = (Bucket) cache.getIfPresent(key);
      if (bucket == null) {
        Bandwidth limit = Bandwidth.simple(WEB_VITALS_MAX_POSTS, Duration.ofMinutes(WEB_VITALS_WINDOW_MINUTES));
        bucket = Bucket.builder().addLimit(limit).build();
        cache.put(key, bucket);
      }
    }
    return bucket.tryConsume(1);
  }

  /**
   * Rate limiting can be applied according to the API client trying to access the site
   *
   * @param thisApp
   * @return
   */
  public static boolean isAppAllowedRightNow(App thisApp) {
    Cache cache = CacheManager.getCache(CacheManager.RATE_LIMIT_BY_APP_CACHE);
    Bucket bucket;
    synchronized (RateLimitCommand.class) {
      bucket = (Bucket) cache.getIfPresent(thisApp.getId());
      if (bucket == null) {
        Bandwidth limit = Bandwidth.simple(1500, Duration.ofMinutes(15));
        bucket = Bucket.builder().addLimit(limit).build();
        cache.put(thisApp.getId(), bucket);
      }
    }
    return bucket.tryConsume(1);
  }

  /**
   * Rate limiting can be applied according to the API client trying to access the site
   *
   * @param thisApp
   * @param userId
   * @return
   */
  public static boolean isAppUserAllowedRightNow(App thisApp, long userId) {
    Cache cache = CacheManager.getCache(CacheManager.RATE_LIMIT_BY_APP_USER_CACHE);
    Bucket bucket;
    synchronized (RateLimitCommand.class) {
      bucket = (Bucket) cache.getIfPresent(thisApp.getId() + "-" + userId);
      if (bucket == null) {
        Bandwidth limit = Bandwidth.simple(200, Duration.ofMinutes(15));
        bucket = Bucket.builder().addLimit(limit).build();
        cache.put(thisApp.getId() + "-" + userId, bucket);
      }
    }
    return bucket.tryConsume(1);
  }

}
