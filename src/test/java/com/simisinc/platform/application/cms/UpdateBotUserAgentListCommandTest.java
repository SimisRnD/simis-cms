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
package com.simisinc.platform.application.cms;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import com.simisinc.platform.domain.model.BotUserAgent;
import com.simisinc.platform.infrastructure.persistence.BotUserAgentRepository;

/**
 * The bot list is a table admins edit, and until this command existed nothing added to it after
 * its one-time seed. The startup merge adds what the shipped file has and the table lacks. These
 * tests hold the three promises the admin page makes about it: an existing entry is left alone, an
 * entry an admin removed is not added back, and nothing shorter than the admin form allows gets in.
 */
class UpdateBotUserAgentListCommandTest {

  private static final Path SHIPPED_FILE = Path.of("src/main/webapp/WEB-INF/bot-list/bot-signatures.csv");
  private static final Path INSTALL_SEED = Path.of("src/main/resources/database/install/NEW_10190__new_bot_list.sql");

  private static InputStream csv(String... lines) {
    return new ByteArrayInputStream(String.join("\n", lines).getBytes(StandardCharsets.UTF_8));
  }

  private static BotUserAgent existing(String userAgent) {
    BotUserAgent record = new BotUserAgent();
    record.setUserAgent(userAgent);
    return record;
  }

  @Test
  void aSignatureMissingFromTheListIsAddedWithItsLabelAndTheCacheIsRefreshed() {
    try (MockedStatic<BotUserAgentRepository> repository = mockStatic(BotUserAgentRepository.class);
        MockedStatic<LoadBotUserAgentListCommand> cache = mockStatic(LoadBotUserAgentListCommand.class)) {
      repository.when(BotUserAgentRepository::findAll).thenReturn(List.of(existing("Googlebot")));
      repository.when(BotUserAgentRepository::findRemovedUserAgents).thenReturn(Set.of());
      repository.when(() -> BotUserAgentRepository.addIfAbsent(any(BotUserAgent.class))).thenReturn(true);

      int added = UpdateBotUserAgentListCommand.merge(csv(
          "Partial User Agent,Label",
          "Googlebot,Google",
          "Amazonbot,Amazon crawler"));

      Assertions.assertEquals(1, added);
      ArgumentCaptor<BotUserAgent> captor = ArgumentCaptor.forClass(BotUserAgent.class);
      repository.verify(() -> BotUserAgentRepository.addIfAbsent(captor.capture()), times(1));
      Assertions.assertEquals("Amazonbot", captor.getValue().getUserAgent());
      Assertions.assertEquals("Amazon crawler", captor.getValue().getLabel());
      cache.verify(LoadBotUserAgentListCommand::refreshCachedUserAgentList, times(1));
    }
  }

  @Test
  void anExistingSignatureIsRecognizedWhateverItsCase() {
    // Matching ignores case, so "googlebot" entered by an admin already covers a shipped "Googlebot"
    try (MockedStatic<BotUserAgentRepository> repository = mockStatic(BotUserAgentRepository.class);
        MockedStatic<LoadBotUserAgentListCommand> cache = mockStatic(LoadBotUserAgentListCommand.class)) {
      repository.when(BotUserAgentRepository::findAll).thenReturn(List.of(existing("googlebot")));
      repository.when(BotUserAgentRepository::findRemovedUserAgents).thenReturn(Set.of());

      int added = UpdateBotUserAgentListCommand.merge(csv("Partial User Agent,Label", "Googlebot,Google"));

      Assertions.assertEquals(0, added);
      repository.verify(() -> BotUserAgentRepository.addIfAbsent(any(BotUserAgent.class)), never());
      cache.verify(LoadBotUserAgentListCommand::refreshCachedUserAgentList, never());
    }
  }

  @Test
  void aSignatureAnAdminRemovedIsNotAddedBack() {
    try (MockedStatic<BotUserAgentRepository> repository = mockStatic(BotUserAgentRepository.class);
        MockedStatic<LoadBotUserAgentListCommand> cache = mockStatic(LoadBotUserAgentListCommand.class)) {
      repository.when(BotUserAgentRepository::findAll).thenReturn(new ArrayList<>());
      // Removals are stored lower-cased
      repository.when(BotUserAgentRepository::findRemovedUserAgents).thenReturn(Set.of("python-requests"));
      repository.when(() -> BotUserAgentRepository.addIfAbsent(any(BotUserAgent.class))).thenReturn(true);

      int added = UpdateBotUserAgentListCommand.merge(csv(
          "Partial User Agent,Label",
          "Python-Requests,Python requests library",
          "Scrapy,Scrapy scraping framework"));

      Assertions.assertEquals(1, added);
      ArgumentCaptor<BotUserAgent> captor = ArgumentCaptor.forClass(BotUserAgent.class);
      repository.verify(() -> BotUserAgentRepository.addIfAbsent(captor.capture()), times(1));
      Assertions.assertEquals("Scrapy", captor.getValue().getUserAgent());
    }
  }

  @Test
  void aSignatureShorterThanTheAdminFormAllowsIsSkipped() {
    try (MockedStatic<BotUserAgentRepository> repository = mockStatic(BotUserAgentRepository.class);
        MockedStatic<LoadBotUserAgentListCommand> cache = mockStatic(LoadBotUserAgentListCommand.class)) {
      repository.when(BotUserAgentRepository::findAll).thenReturn(new ArrayList<>());
      repository.when(BotUserAgentRepository::findRemovedUserAgents).thenReturn(Set.of());

      int added = UpdateBotUserAgentListCommand.merge(csv("Partial User Agent,Label", "curl,curl", ",blank"));

      Assertions.assertEquals(0, added);
      repository.verify(() -> BotUserAgentRepository.addIfAbsent(any(BotUserAgent.class)), never());
    }
  }

  @Test
  void aSignatureListedTwiceInTheFileIsAddedOnce() {
    try (MockedStatic<BotUserAgentRepository> repository = mockStatic(BotUserAgentRepository.class);
        MockedStatic<LoadBotUserAgentListCommand> cache = mockStatic(LoadBotUserAgentListCommand.class)) {
      repository.when(BotUserAgentRepository::findAll).thenReturn(new ArrayList<>());
      repository.when(BotUserAgentRepository::findRemovedUserAgents).thenReturn(Set.of());
      repository.when(() -> BotUserAgentRepository.addIfAbsent(any(BotUserAgent.class))).thenReturn(true);

      int added = UpdateBotUserAgentListCommand.merge(csv("Partial User Agent,Label", "CCBot,a", "ccbot,b"));

      Assertions.assertEquals(1, added);
    }
  }

  @Test
  void aFileWithoutTheSignatureColumnAddsNothing() {
    try (MockedStatic<BotUserAgentRepository> repository = mockStatic(BotUserAgentRepository.class);
        MockedStatic<LoadBotUserAgentListCommand> cache = mockStatic(LoadBotUserAgentListCommand.class)) {
      int added = UpdateBotUserAgentListCommand.merge(csv("User Agent,Label", "Amazonbot,Amazon"));

      Assertions.assertEquals(0, added);
      repository.verify(() -> BotUserAgentRepository.addIfAbsent(any(BotUserAgent.class)), never());
    }
  }

  @Test
  void theShippedFileIsUsableAsIs() throws IOException {
    // Guards the file a release actually ships: every row must survive the merge's own checks,
    // and it must still carry every signature the install script seeds, so a fresh install and an
    // upgraded one end up with the same list
    List<String> lines = Files.readAllLines(SHIPPED_FILE, StandardCharsets.UTF_8);
    Assertions.assertEquals("Partial User Agent,Label", lines.get(0));
    Set<String> shipped = new HashSet<>();
    for (String line : lines.subList(1, lines.size())) {
      String userAgent = line.split(",", 2)[0].trim();
      Assertions.assertTrue(userAgent.length() >= SaveBotUserAgentCommand.MIN_USER_AGENT_LENGTH,
          "too short to ship: " + userAgent);
      Assertions.assertTrue(shipped.add(userAgent.toLowerCase(Locale.ROOT)), "listed twice: " + userAgent);
    }
    String seed = Files.readString(INSTALL_SEED, StandardCharsets.UTF_8);
    java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("\\('([^']+)', '[^']*'\\)").matcher(seed);
    int seeded = 0;
    while (matcher.find()) {
      seeded++;
      Assertions.assertTrue(shipped.contains(matcher.group(1).toLowerCase(Locale.ROOT)),
          "seeded by the install script but missing from the shipped file: " + matcher.group(1));
    }
    Assertions.assertTrue(seeded >= 27, "the install seed was not parsed; found " + seeded + " rows");
  }
}
