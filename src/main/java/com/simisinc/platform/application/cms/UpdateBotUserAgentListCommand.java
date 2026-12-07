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

import com.simisinc.platform.domain.model.BotUserAgent;
import com.simisinc.platform.infrastructure.persistence.BotUserAgentRepository;
import com.univocity.parsers.common.record.Record;
import com.univocity.parsers.csv.CsvParser;
import com.univocity.parsers.csv.CsvParserSettings;
import jakarta.servlet.ServletContext;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Adds the bot user-agent signatures shipped with this release to the database-backed bot list.
 *
 * <p>
 * The bot list is a database table that admins edit, seeded once when the table was created.
 * Nothing added to it afterwards, so new crawlers were counted as human visitors until someone
 * noticed and entered them by hand. The signatures now ship in the WAR, in
 * {@code WEB-INF/bot-list/bot-signatures.csv}, and each startup adds the ones the database does
 * not have. Deploying a release is what updates the list; the application makes no outbound
 * request for it.
 * </p>
 *
 * <p>
 * This runs at startup from {@code ContextListener} rather than as a Flyway migration so that the
 * list has one source, the shipped file, instead of a new migration for every batch of additions.
 * It is safe to repeat on every restart and on every node: a signature already in the table is
 * left alone, and the insert ignores a conflict if two nodes add the same row at once.
 * </p>
 *
 * <p>
 * The merge only ever adds. It does not change a label an admin edited and does not delete a
 * signature that was dropped from the file. A signature an admin removed stays removed: removals
 * are recorded in {@code bot_list_removed} (see {@link DeleteBotUserAgentListCommand}) and skipped
 * here. Comparisons ignore case, because matching does (see
 * {@code SessionCommand.checkForBot()}).
 * </p>
 *
 * @author elizabeth houser
 */
public class UpdateBotUserAgentListCommand {

  private static Log LOG = LogFactory.getLog(UpdateBotUserAgentListCommand.class);

  public static final String SIGNATURES_RESOURCE = "/WEB-INF/bot-list/bot-signatures.csv";

  private UpdateBotUserAgentListCommand() {
    // Static utility, not instantiated
  }

  /**
   * Reads the shipped signature file and adds what is missing. Never throws: a problem here must
   * not stop the application from starting, since the list only affects how sessions are counted.
   *
   * @return the number of signatures added
   */
  public static int updateFromShippedList(ServletContext servletContext) {
    try (InputStream is = servletContext.getResourceAsStream(SIGNATURES_RESOURCE)) {
      if (is == null) {
        LOG.warn("The shipped bot signature file was not found: " + SIGNATURES_RESOURCE);
        return 0;
      }
      return merge(is);
    } catch (Exception e) {
      LOG.error("The shipped bot signatures could not be merged into the bot list", e);
      return 0;
    }
  }

  /**
   * Adds every signature in the CSV (columns "Partial User Agent" and optional "Label", the same
   * format the admin page uploads and downloads) that is neither in the bot list already nor
   * recorded as removed by an admin.
   *
   * @return the number of signatures added
   */
  public static int merge(InputStream csv) {
    CsvParserSettings parserSettings = new CsvParserSettings();
    parserSettings.setLineSeparatorDetectionEnabled(true);
    parserSettings.setHeaderExtractionEnabled(true);
    CsvParser parser = new CsvParser(parserSettings);
    List<Record> recordList = parser.parseAllRecords(new InputStreamReader(csv, StandardCharsets.UTF_8));
    if (!parser.getRecordMetadata().containsColumn("Partial User Agent")) {
      LOG.error("The shipped bot signature file has no Partial User Agent column");
      return 0;
    }
    boolean hasLabel = parser.getRecordMetadata().containsColumn("Label");

    // Everything the merge must not add: what is already listed, and what an admin removed
    Set<String> known = new HashSet<>();
    for (BotUserAgent existing : BotUserAgentRepository.findAll()) {
      if (existing.getUserAgent() != null) {
        known.add(existing.getUserAgent().toLowerCase(Locale.ROOT));
      }
    }
    Set<String> removed = BotUserAgentRepository.findRemovedUserAgents();

    int added = 0;
    int removedByAdmin = 0;
    int invalid = 0;
    for (Record record : recordList) {
      String userAgent = StringUtils.trimToNull(record.getString("Partial User Agent"));
      if (userAgent == null) {
        continue;
      }
      // The same floor the admin form enforces; a shorter value would match real browsers
      if (userAgent.length() < SaveBotUserAgentCommand.MIN_USER_AGENT_LENGTH || userAgent.length() > 255) {
        invalid++;
        LOG.warn("Skipping a shipped bot signature of an unusable length: " + userAgent);
        continue;
      }
      String key = userAgent.toLowerCase(Locale.ROOT);
      if (removed.contains(key)) {
        removedByAdmin++;
        continue;
      }
      if (!known.add(key)) {
        continue;
      }
      BotUserAgent botUserAgent = new BotUserAgent();
      botUserAgent.setUserAgent(userAgent);
      if (hasLabel) {
        botUserAgent.setLabel(StringUtils.abbreviate(StringUtils.trimToNull(record.getString("Label")), 100));
      }
      // False here means the row was already there, which happens when another node starting at
      // the same moment added it first
      if (BotUserAgentRepository.addIfAbsent(botUserAgent)) {
        added++;
      }
    }

    if (added > 0) {
      // Sessions are checked against the in-memory copy
      LoadBotUserAgentListCommand.refreshCachedUserAgentList();
    }
    if (added > 0 || invalid > 0) {
      LOG.info("Shipped bot signatures: " + added + " added, " + removedByAdmin
          + " left out because an admin removed them, " + invalid + " skipped (invalid)");
    }
    return added;
  }
}
