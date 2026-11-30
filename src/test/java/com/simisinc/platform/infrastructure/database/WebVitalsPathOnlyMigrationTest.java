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

package com.simisinc.platform.infrastructure.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Drives UPGRADE_20261201.1000__web_vitals_path_only.sql against a real PostgreSQL holding the kind
 * of rows the endpoint used to store: addresses with a query string, a fragment, and an account
 * link's token in the path. See {@link ItemOrderMigrationTest} for the pattern this follows.
 *
 * @author SimIS
 */
class WebVitalsPathOnlyMigrationTest {

  private static final String MIGRATION = "20261201.1000";

  private static MigrationTestHarness harness;
  private static MigrateResult migrateResult;

  @BeforeAll
  static void migrate() {
    harness = MigrationTestHarness.start("the web vitals path-only migration test");

    // Only the columns this migration reads and the keys that could get in its way
    harness.execute(
        "CREATE TABLE web_vitals (id BIGSERIAL PRIMARY KEY, url VARCHAR(2048) NOT NULL,"
            + " metric_type VARCHAR(50) NOT NULL, value NUMERIC(10, 2) NOT NULL)",
        "CREATE TABLE web_vitals_aggregates (id BIGSERIAL PRIMARY KEY, url VARCHAR(2048) NOT NULL,"
            + " metric_type VARCHAR(50) NOT NULL, p75_value NUMERIC(10, 2),"
            + " aggregated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL,"
            + " UNIQUE (url, metric_type, aggregated_at))",
        "INSERT INTO web_vitals (url, metric_type, value) VALUES"
            + " ('/news/article', 'LCP', 2100),"
            + " ('/search?query=a+private+question', 'LCP', 2200),"
            + " ('/unsubscribe?token=abc123', 'LCP', 2300),"
            + " ('/faq#billing', 'LCP', 2400),"
            + " ('/faq?topic=1#billing', 'LCP', 2500),"
            + " ('/validate-account/0a1b2c3d4e5f', 'LCP', 2600),"
            + " ('/validate-account/0a1b2c3d4e5f?status=x', 'LCP', 2700),"
            + " ('/validate-account?status=complete', 'LCP', 2800),"
            + " ('?only=a-query', 'LCP', 2900),"
            + " ('https://elsewhere.example/page', 'LCP', 3000)",
        "INSERT INTO web_vitals_aggregates (url, metric_type, p75_value, aggregated_at) VALUES"
            + " ('/news/article', 'LCP', 2100, '2026-11-01'),"
            + " ('/search', 'LCP', 2150, '2026-11-01'),"
            + " ('/search?query=a+private+question', 'LCP', 2200, '2026-11-01'),"
            + " ('/faq#billing', 'LCP', 2400, '2026-11-01'),"
            + " ('/validate-account/0a1b2c3d4e5f', 'LCP', 2600, '2026-11-01'),"
            + " ('https://elsewhere.example/page', 'LCP', 3000, '2026-11-01')");

    migrateResult = harness.applyOnly(MIGRATION);
  }

  @AfterAll
  static void stopDatabase() {
    try {
      DataSource.shutdown();
    } catch (Exception e) {
      // Never initialized when Docker is unavailable
    }
    if (harness != null) {
      harness.close();
    }
  }

  @Test
  void migrationAppliesSuccessfully() {
    assertTrue(migrateResult.success, "the migration did not apply cleanly: " + migrateResult.warnings);
    assertEquals(1, migrateResult.migrationsExecuted, "exactly this migration should have run");
  }

  @Test
  void measurementsKeepTheirRowsAndLoseEverythingAfterThePath() throws SQLException {
    assertEquals(
        List.of("/faq", "/faq", "/news/article", "/search", "/unsubscribe",
            "/validate-account", "/validate-account", "/validate-account"),
        urls("web_vitals"));
  }

  @Test
  void noTokenOrQueryStringSurvivesInEitherTable() throws SQLException {
    for (String table : List.of("web_vitals", "web_vitals_aggregates")) {
      for (String url : urls(table)) {
        assertTrue(url.startsWith("/"), table + " still holds a value that is not a path: " + url);
        assertTrue(!url.contains("?") && !url.contains("#") && !url.contains("0a1b2c3d4e5f"),
            table + " still holds more than a path: " + url);
      }
    }
  }

  @Test
  void aggregatesFiledUnderARemovedAddressAreDeletedAndTheRestAreUntouched() throws SQLException {
    // A percentile can't be merged into another row's, so nothing is rewritten here: the two
    // aggregates that were already filed under a bare path are exactly what remains.
    assertEquals(List.of("/news/article", "/search"), urls("web_vitals_aggregates"));
    try (Connection connection = harness.connection();
        Statement statement = connection.createStatement();
        ResultSet rs = statement.executeQuery(
            "SELECT p75_value FROM web_vitals_aggregates WHERE url = '/search'")) {
      assertTrue(rs.next());
      assertEquals(0, rs.getBigDecimal(1).compareTo(new java.math.BigDecimal("2150")),
          "the aggregate for the bare path keeps the value it was calculated with");
    }
  }

  private static List<String> urls(String table) throws SQLException {
    List<String> urls = new ArrayList<>();
    try (Connection connection = harness.connection();
        Statement statement = connection.createStatement();
        ResultSet rs = statement.executeQuery("SELECT url FROM " + table + " ORDER BY url, id")) {
      while (rs.next()) {
        urls.add(rs.getString(1));
      }
    }
    return urls;
  }
}
