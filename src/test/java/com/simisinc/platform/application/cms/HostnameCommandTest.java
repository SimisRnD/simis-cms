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
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.ArrayList;
import java.util.List;

import static com.simisinc.platform.application.cms.HostnameCommand.HOSTNAME_ALLOW_LIST;
import static org.mockito.Mockito.mockStatic;

/**
 * @author matt rajkowski
 * @created 5/3/2022 7:00 PM
 */
class HostnameCommandTest {

  @Test
  void passesCheckWithEmptyConfiguration() {
    String hostname = "localhost";
    boolean passesCheck = HostnameCommand.passesCheck(hostname);
    Assertions.assertTrue(passesCheck);
  }

  @Test
  void passesCheckWithConfiguration() {
    // Mock directory path
    try (MockedStatic<FileSystemCommand> staticFileSystemCommand = mockStatic(FileSystemCommand.class)) {
      staticFileSystemCommand.when(FileSystemCommand::getFileServerConfigPath).thenReturn(".");
      HostnameCommand.load();

      String hostname = "localhost";
      List<String> approvedList = new ArrayList<>();
      approvedList.add(hostname);
      HostnameCommand.setList(HOSTNAME_ALLOW_LIST, approvedList);
      Assertions.assertTrue(HostnameCommand.passesCheck(hostname));
    }
  }

  @Test
  void doesNotPassCheck() {
    // Mock directory path
    try (MockedStatic<FileSystemCommand> staticFileSystemCommand = mockStatic(FileSystemCommand.class)) {
      staticFileSystemCommand.when(FileSystemCommand::getFileServerConfigPath).thenReturn(".");
      HostnameCommand.load();

      String hostnameAllowed = "localhost";
      List<String> approvedList = new ArrayList<>();
      approvedList.add(hostnameAllowed);
      HostnameCommand.setList(HOSTNAME_ALLOW_LIST, approvedList);
      Assertions.assertFalse(HostnameCommand.passesCheck("example.com"));
    }
  }

  @Test
  void theHostTheRequestArrivedOnIsThisSite() {
    try (MockedStatic<LoadSitePropertyCommand> siteProperty = mockStatic(LoadSitePropertyCommand.class)) {
      Assertions.assertTrue(HostnameCommand.isThisSite("example.com", "example.com"));
      Assertions.assertTrue(HostnameCommand.isThisSite("EXAMPLE.com", "example.com"));
      // The answer was already known, so the property is not read
      siteProperty.verifyNoInteractions();
    }
  }

  @Test
  void theHostSiteUrlNamesIsThisSiteWhenTheServerNameIsTheOrigins() {
    // Behind a proxy that forwards a fixed origin host, the server name is the origin's and the
    // public name is only known from site.url.
    try (MockedStatic<LoadSitePropertyCommand> siteProperty = mockStatic(LoadSitePropertyCommand.class)) {
      siteProperty.when(() -> LoadSitePropertyCommand.loadByName("site.url")).thenReturn("https://www.example.com");

      Assertions.assertTrue(HostnameCommand.isThisSite("www.example.com", "origin.example.org"));
      Assertions.assertTrue(HostnameCommand.isThisSite("WWW.Example.COM", "origin.example.org"));
      // and the origin's own name still counts for a request that arrived on it
      Assertions.assertTrue(HostnameCommand.isThisSite("origin.example.org", "origin.example.org"));
    }
  }

  @Test
  void anyOtherHostIsNotThisSite() {
    try (MockedStatic<LoadSitePropertyCommand> siteProperty = mockStatic(LoadSitePropertyCommand.class)) {
      siteProperty.when(() -> LoadSitePropertyCommand.loadByName("site.url")).thenReturn("https://www.example.com");

      Assertions.assertFalse(HostnameCommand.isThisSite("evil.example.net", "origin.example.org"));
      // names that only begin or end like the site's
      Assertions.assertFalse(HostnameCommand.isThisSite("www.example.com.evil.example.net", "origin.example.org"));
      Assertions.assertFalse(HostnameCommand.isThisSite("notexample.com", "origin.example.org"));
      Assertions.assertFalse(HostnameCommand.isThisSite("example.com.au", "origin.example.org"));
      // a neighboring host is a different site unless site.url names it: nothing is inferred
      // from the value being checked, not even the other "www." spelling
      Assertions.assertFalse(HostnameCommand.isThisSite("example.com", "origin.example.org"));
      Assertions.assertFalse(HostnameCommand.isThisSite("shop.example.com", "origin.example.org"));
      Assertions.assertFalse(HostnameCommand.isThisSite("www.www.example.com", "origin.example.org"));
      // no host to check
      Assertions.assertFalse(HostnameCommand.isThisSite(null, "origin.example.org"));
      Assertions.assertFalse(HostnameCommand.isThisSite("", "origin.example.org"));
    }
  }

  @Test
  void withSiteUrlUnsetOnlyTheServerNameCounts() {
    try (MockedStatic<LoadSitePropertyCommand> siteProperty = mockStatic(LoadSitePropertyCommand.class)) {
      for (String unset : new String[] {null, "", "   "}) {
        siteProperty.when(() -> LoadSitePropertyCommand.loadByName("site.url")).thenReturn(unset);

        Assertions.assertTrue(HostnameCommand.isThisSite("example.com", "example.com"));
        Assertions.assertFalse(HostnameCommand.isThisSite("www.example.com", "example.com"));
        Assertions.assertFalse(HostnameCommand.isThisSite("evil.example.net", "example.com"));
        Assertions.assertFalse(HostnameCommand.isThisSite("example.com", null));
      }
    }
  }

  @Test
  void siteUrlIsReadAsTheFreeTextItIs() {
    // An admin types site.url by hand: any scheme or none, a port, a path, a trailing slash, spaces
    for (String siteUrl : new String[] {"https://www.example.com", "https://www.example.com/", "http://www.example.com",
        "www.example.com", "www.example.com/", "  https://www.example.com  ",
        "https://www.example.com:8443/site/", "HTTPS://WWW.EXAMPLE.COM"}) {
      Assertions.assertTrue(HostnameCommand.matchesSiteUrl("www.example.com", siteUrl), siteUrl);
      Assertions.assertFalse(HostnameCommand.matchesSiteUrl("example.com", siteUrl), siteUrl);
      Assertions.assertFalse(HostnameCommand.matchesSiteUrl("evil.example.net", siteUrl), siteUrl);
    }
    // The host is whichever one was typed, with "www." or without
    Assertions.assertTrue(HostnameCommand.matchesSiteUrl("example.com", "https://example.com"));
    Assertions.assertFalse(HostnameCommand.matchesSiteUrl("www.example.com", "https://example.com"));
    // A value that names no host matches nothing, rather than everything
    for (String siteUrl : new String[] {null, "", "   ", "https://", "://", "not a url", "/just/a/path"}) {
      Assertions.assertFalse(HostnameCommand.matchesSiteUrl("www.example.com", siteUrl), String.valueOf(siteUrl));
      Assertions.assertFalse(HostnameCommand.matchesSiteUrl("", siteUrl), String.valueOf(siteUrl));
    }
  }

}
