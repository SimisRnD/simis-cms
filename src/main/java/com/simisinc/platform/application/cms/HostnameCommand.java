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

package com.simisinc.platform.application.cms;

import com.simisinc.platform.application.admin.LoadSitePropertyCommand;
import com.simisinc.platform.application.filesystem.FileSystemCommand;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import java.io.File;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Checks the requested hostname
 *
 * @author matt rajkowski
 * @created 4/21/22 6:00 PM
 */
public class HostnameCommand {

  private static Log LOG = LogFactory.getLog(HostnameCommand.class);
  public static final String HOSTNAME_ALLOW_LIST = "hostname-allow-list.csv";

  private static Map<String, List<String>> listMap = new HashMap<>();
  private static Map<String, Long> lastModifiedMap = new HashMap<>();

  public static synchronized void load() {
    load(HOSTNAME_ALLOW_LIST);
  }

  private static void load(String filename) {
    // Get a file handle
    String serverConfigPath = FileSystemCommand.getFileServerConfigPath();
    File file = new File(serverConfigPath + "cms/" + filename);

    // Determine if the file is new
    if (lastModifiedMap.containsKey(filename) && !FileSystemCommand.isModified(file, lastModifiedMap.get(filename))) {
      return;
    }

    // Load the file
    List<String> list = FileSystemCommand.loadFileToList(file);

    // Cache the result
    listMap.put(filename, list);
    lastModifiedMap.put(filename, file.lastModified());
  }

  public static void setList(String filename, List<String> list) {
    listMap.put(filename, list);
    lastModifiedMap.put(filename, 0L);
  }

  public static boolean passesCheck(String hostname) {
    // If allowed, return quickly
    List<String> hostnameAllowList = listMap.get(HOSTNAME_ALLOW_LIST);
    if (hostnameAllowList == null || hostnameAllowList.isEmpty() || hostnameAllowList.contains(hostname)) {
      LOG.debug("Allowed hostname: " + hostname);
      return true;
    }
    LOG.warn("Invalid hostname: " + hostname);
    return false;
  }

  /**
   * Determines if an allow list is configured and names this hostname. Unlike passesCheck, an unconfigured allow list
   * does not vouch for the hostname, so callers can tell "explicitly trusted" apart from "nothing was configured".
   *
   * @param hostname the hostname to look for
   * @return true when a non-empty allow list contains the hostname
   */
  public static boolean isExplicitlyAllowed(String hostname) {
    List<String> hostnameAllowList = listMap.get(HOSTNAME_ALLOW_LIST);
    return hostnameAllowList != null && !hostnameAllowList.isEmpty() && hostnameAllowList.contains(hostname);
  }

  /**
   * Restricts a request URI so it is safe to append to a base URL in a redirect Location header.
   * Rejects protocol-relative paths, backslash variants, and control characters that could change
   * the redirect host or split the header. Anything unexpected collapses to "/".
   *
   * @param requestURI the value of HttpServletRequest.getRequestURI()
   * @return the same path when it is a plain absolute path, otherwise "/"
   */
  public static String safeRedirectPath(String requestURI) {
    if (requestURI == null || !requestURI.startsWith("/") || requestURI.startsWith("//")
        || requestURI.startsWith("/\\")) {
      return "/";
    }
    for (int i = 0; i < requestURI.length(); i++) {
      char c = requestURI.charAt(i);
      if (c < 0x20 || c == 0x7f) {
        return "/";
      }
    }
    return requestURI;
  }

  /**
   * Determines if a host name taken from an untrusted header, such as the Referer, names this site.
   *
   * <p>The request's own server name cannot answer that alone. Behind a proxy that forwards a fixed
   * origin host, the application is handed the origin's name on every request while browsers report
   * the public one, so the two never match and every same-site referrer looks external. The public
   * name is the one in the site.url site property, so that is accepted as well.
   *
   * <p>The server name still counts, so a site with no site.url set, and one reached directly,
   * behave as they always have. The property is read only when the server name does not match.
   *
   * <p>Only those two configured names are accepted. Nothing is inferred from the header's own
   * value, so a neighboring host -- the other "www." spelling, another host under the same domain
   * -- is not this site unless site.url says so.
   *
   * @param host       the host name to check, as the untrusted header gave it
   * @param serverName the value of HttpServletRequest.getServerName()
   * @return true when the host is the one this request arrived on, or the one site.url names
   */
  public static boolean isThisSite(String host, String serverName) {
    if (StringUtils.isBlank(host)) {
      return false;
    }
    if (host.equalsIgnoreCase(serverName)) {
      return true;
    }
    return matchesSiteUrl(host, LoadSitePropertyCommand.loadByName("site.url"));
  }

  /**
   * Compares a host name with the one a site.url value names, ignoring case and nothing else.
   * site.url is admin-entered free text, so a missing scheme, a port, a path and a trailing slash
   * are all tolerated; a value that names no host matches nothing. The scheme is not compared: the
   * callers ask which site a page belongs to, not how it was reached, and a site.url typed with the
   * wrong scheme must not switch the check off.
   *
   * <p>Package-private for tests.
   */
  static boolean matchesSiteUrl(String host, String siteUrl) {
    if (StringUtils.isBlank(host) || StringUtils.isBlank(siteUrl)) {
      return false;
    }
    String value = siteUrl.trim();
    if (!value.contains("://")) {
      value = "https://" + value;
    }
    String siteHost;
    try {
      siteHost = new URI(value).getHost();
    } catch (URISyntaxException e) {
      return false;
    }
    if (siteHost == null) {
      return false;
    }
    return siteHost.equalsIgnoreCase(host);
  }

}
