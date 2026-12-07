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
package com.simisinc.platform.infrastructure.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.Properties;
import java.util.Set;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import com.simisinc.platform.application.cms.UpdateBotUserAgentListCommand;
import com.simisinc.platform.domain.model.BotUserAgent;
import com.simisinc.platform.infrastructure.database.DB;
import com.simisinc.platform.infrastructure.database.DataSource;

/**
 * Runs the bot list's removal bookkeeping and the shipped-signature merge against a real
 * PostgreSQL (Testcontainers). The unit tests mock the repository, so they cannot tell whether the
 * SQL it builds is valid: the ON CONFLICT inserts, the query over bot_list_removed, and the
 * lower-casing all only exist here. Skipped when no Docker daemon is reachable.
 */
class BotUserAgentRemovedIntegrationTest {

  private static final String DEFAULT_IMAGE = "postgres:15-alpine";
  private static final int POSTGRES_PORT = 5432;
  private static final String DB_NAME = "simis_cms_test";
  private static final String DB_USER = "simis";
  private static final String DB_PASSWORD = "simis";

  private static GenericContainer<?> postgres;

  @BeforeAll
  static void startDatabase() {
    Assumptions.assumeTrue(isDockerAvailable(),
        "Docker is not available - skipping the bot list removal integration test");

    postgres = new GenericContainer<>(DockerImageName.parse(resolveImage()))
        .withEnv("POSTGRES_USER", DB_USER)
        .withEnv("POSTGRES_PASSWORD", DB_PASSWORD)
        .withEnv("POSTGRES_DB", DB_NAME)
        .withExposedPorts(POSTGRES_PORT)
        .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*", 2)
            .withStartupTimeout(Duration.ofSeconds(120)));
    try {
      postgres.start();
    } catch (Throwable t) {
      Assumptions.abort("Unable to start PostgreSQL test container: " + t.getMessage());
    }

    String jdbcUrl = "jdbc:postgresql://" + postgres.getHost() + ":" + postgres.getMappedPort(POSTGRES_PORT)
        + "/" + DB_NAME;
    Properties properties = new Properties();
    properties.setProperty("jdbcUrl", jdbcUrl);
    properties.setProperty("username", DB_USER);
    properties.setProperty("password", DB_PASSWORD);
    DataSource.init(properties);

    // The same two tables NEW_10190__new_bot_list.sql creates, without its seed rows
    execute("CREATE TABLE bot_list ("
        + "bot_list_id BIGSERIAL PRIMARY KEY, "
        + "user_agent VARCHAR(255) UNIQUE NOT NULL, "
        + "label VARCHAR(100), "
        + "created TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP)");
    execute("CREATE TABLE bot_list_removed ("
        + "user_agent VARCHAR(255) PRIMARY KEY, "
        + "removed TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP)");
  }

  @AfterAll
  static void stopDatabase() {
    try {
      DataSource.shutdown();
    } catch (Exception e) {
      // The DataSource is never initialized when Docker is unavailable
    }
    if (postgres != null) {
      postgres.stop();
    }
  }

  @BeforeEach
  void resetTables() {
    if (postgres == null || !postgres.isRunning()) {
      return;
    }
    execute("TRUNCATE TABLE bot_list RESTART IDENTITY");
    execute("TRUNCATE TABLE bot_list_removed");
  }

  @Test
  void aRemovalIsStoredLowerCasedOnceAndCanBeForgotten() {
    BotUserAgentRepository.markRemoved("  Python-Requests ");
    // Marking it again, in another case, must neither fail nor store a second row
    BotUserAgentRepository.markRemoved("python-requests");

    assertEquals(Set.of("python-requests"), BotUserAgentRepository.findRemovedUserAgents());

    BotUserAgentRepository.clearRemoved("PYTHON-REQUESTS");
    assertTrue(BotUserAgentRepository.findRemovedUserAgents().isEmpty());
  }

  @Test
  void aBlankRemovalIsIgnored() {
    BotUserAgentRepository.markRemoved("   ");
    assertTrue(BotUserAgentRepository.findRemovedUserAgents().isEmpty());
  }

  @Test
  void addIfAbsentLeavesAnExistingRowAlone() {
    BotUserAgent first = new BotUserAgent();
    first.setUserAgent("Amazonbot");
    first.setLabel("Amazon crawler");
    assertTrue(BotUserAgentRepository.addIfAbsent(first));

    BotUserAgent again = new BotUserAgent();
    again.setUserAgent("Amazonbot");
    again.setLabel("A different label");
    assertFalse(BotUserAgentRepository.addIfAbsent(again), "nothing is inserted over an existing row");

    assertEquals(1, BotUserAgentRepository.findAll().size());
    assertEquals("Amazon crawler", BotUserAgentRepository.findByUserAgent("Amazonbot").getLabel());
  }

  @Test
  void theMergeAddsWhatIsMissingAndKeepsARemovedSignatureOut() {
    BotUserAgent existing = new BotUserAgent();
    existing.setUserAgent("googlebot");
    existing.setLabel("Entered by an admin");
    assertNotNull(BotUserAgentRepository.add(existing));
    BotUserAgentRepository.markRemoved("Scrapy");

    String csv = "Partial User Agent,Label\n"
        + "Googlebot,Google\n"
        + "Scrapy,Scrapy scraping framework\n"
        + "Amazonbot,Amazon crawler\n";
    int added = UpdateBotUserAgentListCommand.merge(
        new java.io.ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));

    assertEquals(1, added);
    assertEquals(2, BotUserAgentRepository.findAll().size());
    assertNotNull(BotUserAgentRepository.findByUserAgent("Amazonbot"));
    assertEquals("Entered by an admin", BotUserAgentRepository.findByUserAgent("googlebot").getLabel());

    // A second start changes nothing
    assertEquals(0, UpdateBotUserAgentListCommand.merge(
        new java.io.ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
    assertEquals(2, BotUserAgentRepository.findAll().size());
  }

  private static boolean isDockerAvailable() {
    try {
      return DockerClientFactory.instance().isDockerAvailable();
    } catch (Throwable t) {
      return false;
    }
  }

  private static String resolveImage() {
    String image = System.getenv("TEST_POSTGRES_IMAGE");
    return (image != null && !image.isBlank()) ? image : DEFAULT_IMAGE;
  }

  private static void execute(String sql) {
    try (Connection connection = DB.getConnection();
        Statement statement = connection.createStatement()) {
      statement.execute(sql);
    } catch (SQLException se) {
      throw new IllegalStateException("SQL failed: " + sql, se);
    }
  }
}
