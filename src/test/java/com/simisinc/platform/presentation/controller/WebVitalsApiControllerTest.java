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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.io.BufferedReader;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import com.simisinc.platform.application.RateLimitCommand;
import com.simisinc.platform.application.admin.LoadSitePropertyCommand;
import com.simisinc.platform.infrastructure.database.DB;
import com.simisinc.platform.infrastructure.database.DataSource;
import com.simisinc.platform.infrastructure.persistence.cms.WebPageRepository;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Covers the client -> {@link WebVitalsApiController} -> {@link
 * com.simisinc.platform.infrastructure.cache.WebVitalsCollector} -> {@code web_vitals} storage
 * path, focused on INP (issue: INP dashboard column read "--"/empty because the client-side
 * collector read a nonexistent {@code processingDuration} property off "first-input" entries,
 * which JSON.stringify silently turned into {@code null}, which the server's {@code
 * asDouble(-1)}/{@code value < 0} guard silently dropped).
 *
 * <p>
 * The bug was entirely client-side (see {@code web-vitals-collector.js}); these tests exist to
 * confirm the server side was already correct for a valid numeric value, and to guard the
 * specific "missing/null value is silently skipped" mechanism that let the client bug hide with
 * no error anywhere, for INP specifically and not just in isolation from the other metrics in the
 * same payload.
 * </p>
 *
 * <p>
 * This is an integration test: it starts a throwaway PostgreSQL container (Testcontainers) and
 * exercises the real doPost -> WebVitalsCollector -> DB.insertInto path, mirroring {@code
 * WebVitalsAggregateRepositoryTest}. It is skipped automatically when Docker is not available.
 * </p>
 */
class WebVitalsApiControllerTest {

  private static final String DEFAULT_IMAGE = "postgres:15-alpine";
  private static final int POSTGRES_PORT = 5432;
  private static final String DB_NAME = "simis_cms_test";
  private static final String DB_USER = "simis";
  private static final String DB_PASSWORD = "simis";

  private static GenericContainer<?> postgres;

  @BeforeAll
  static void startDatabase() {
    Assumptions.assumeTrue(isDockerAvailable(),
        "Docker is not available - skipping WebVitalsApiController integration test");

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

    createSchema();
  }

  @AfterAll
  static void stopDatabase() {
    try {
      DataSource.shutdown();
    } catch (Exception e) {
      // Never initialized when Docker is unavailable
    }
    if (postgres != null) {
      postgres.stop();
    }
  }

  @BeforeEach
  void resetTable() {
    if (postgres == null || !postgres.isRunning()) {
      return;
    }
    try (Connection connection = DB.getConnection();
        Statement statement = connection.createStatement()) {
      statement.execute("TRUNCATE TABLE web_vitals RESTART IDENTITY");
    } catch (SQLException se) {
      throw new IllegalStateException("Could not reset web_vitals table", se);
    }
  }

  /** Captures the JSON body written to the response, along with whatever status was set. */
  private static class Recorded {
    String body;
    int status = 200; // HttpServletResponse's own default when setStatus is never called
  }

  private static HttpServletRequest requestWithBody(String jsonBody) throws Exception {
    HttpServletRequest request = mock(HttpServletRequest.class);
    when(request.getReader()).thenReturn(new BufferedReader(new StringReader(jsonBody)));
    when(request.getSession(false)).thenReturn(null);
    when(request.getHeader("User-Agent")).thenReturn("Mozilla/5.0 (test-agent)");
    // An address of its own, so no test spends another's rate-limit allowance (or that of the
    // bucket every address-less request shares, which RateLimitCommandTest deliberately empties)
    when(request.getRemoteAddr()).thenReturn("203.0.113.9-" + System.nanoTime());
    return request;
  }

  private static Recorded runDoPost(HttpServletRequest request) throws Exception {
    return runDoPost(request, Map.of());
  }

  /**
   * @param analyticsSettings the analytics.* site properties in force; one that is absent reads as
   *     unset, which is the state of a site that has not turned either privacy setting on
   */
  private static Recorded runDoPost(HttpServletRequest request, Map<String, String> analyticsSettings)
      throws Exception {
    try (MockedStatic<LoadSitePropertyCommand> settings = mockStatic(LoadSitePropertyCommand.class)) {
      for (Map.Entry<String, String> setting : analyticsSettings.entrySet()) {
        settings.when(() -> LoadSitePropertyCommand.loadByName(setting.getKey())).thenReturn(setting.getValue());
      }
      return post(request);
    }
  }

  private static Recorded post(HttpServletRequest request) throws Exception {
    HttpServletResponse response = mock(HttpServletResponse.class);
    StringWriter body = new StringWriter();
    when(response.getWriter()).thenReturn(new PrintWriter(body));
    Recorded recorded = new Recorded();
    doAnswer(inv -> {
      recorded.status = inv.getArgument(0);
      return null;
    }).when(response).setStatus(anyInt());

    new WebVitalsApiController().doPost(request, response);
    recorded.body = body.toString();
    return recorded;
  }

  private static List<Map<String, Object>> selectAllRows() throws SQLException {
    List<Map<String, Object>> rows = new ArrayList<>();
    try (Connection connection = DB.getConnection();
        PreparedStatement statement = connection.prepareStatement(
            "SELECT url, metric_type, value, rating FROM web_vitals ORDER BY metric_type");
        ResultSet rs = statement.executeQuery()) {
      while (rs.next()) {
        Map<String, Object> row = new HashMap<>();
        row.put("url", rs.getString("url"));
        row.put("metric_type", rs.getString("metric_type"));
        row.put("value", rs.getBigDecimal("value"));
        row.put("rating", rs.getString("rating"));
        rows.add(row);
      }
    }
    return rows;
  }

  @Test
  void postValidInpMetricRoundTripsThroughStorageAndIsReadableFromTheRealDatabase() throws Exception {
    // Shape a real fixed client would now send: INP as a genuine numeric millisecond value
    // (the worst tracked "event" entry duration), not the undefined/NaN/null the
    // processingDuration bug used to produce.
    String jsonBody = "{"
        + "\"url\":\"/checkout\","
        + "\"metrics\":{"
        + "  \"LCP\":{\"value\":2200,\"rating\":\"good\"},"
        + "  \"INP\":{\"value\":180,\"rating\":\"good\"}"
        + "},"
        + "\"viewportWidth\":1024,"
        + "\"connectionType\":\"4g\""
        + "}";

    try (MockedStatic<WebPageRepository> pages = mockStatic(WebPageRepository.class)) {
      pages.when(() -> WebPageRepository.findByLink("/checkout")).thenReturn(null);

      HttpServletRequest request = requestWithBody(jsonBody);
      Recorded result = runDoPost(request);

      assertEquals(204, result.status, "a valid payload must be accepted with no content");
    }

    List<Map<String, Object>> rows = selectAllRows();
    assertEquals(2, rows.size(), "both LCP and INP should have been stored: " + rows);

    Map<String, Object> inpRow = rows.stream()
        .filter(r -> "INP".equals(r.get("metric_type")))
        .findFirst()
        .orElseThrow(() -> new AssertionError("no INP row was stored: " + rows));

    assertEquals("/checkout", inpRow.get("url"));
    assertEquals(0, BigDecimal.valueOf(180.00).compareTo((BigDecimal) inpRow.get("value")),
        "the INP value must round-trip as the real numeric millisecond figure, not be dropped");
    assertEquals("good", inpRow.get("rating"));
  }

  @Test
  void postMetricsWithAMissingOrNullInpValueIsSilentlySkippedWhileSiblingMetricsStillStore() throws Exception {
    // Reproduces the server side of the original bug shape directly: a client sending
    // JSON.stringify(NaN) for INP serializes to a JSON null for "value" (this is exactly what the
    // old processingDuration-typo client used to produce). The server's asDouble(-1)/"value < 0"
    // guard is *supposed* to skip only that single bad metric, not silently corrupt storage and
    // not take down the rest of the payload -- this pins that contract down explicitly for INP so
    // a future regression of the same shape fails a test instead of just going quiet again.
    String jsonBody = "{"
        + "\"url\":\"/checkout\","
        + "\"metrics\":{"
        + "  \"LCP\":{\"value\":2200,\"rating\":\"good\"},"
        + "  \"INP\":{\"value\":null,\"rating\":\"good\"}"
        + "}"
        + "}";

    try (MockedStatic<WebPageRepository> pages = mockStatic(WebPageRepository.class)) {
      pages.when(() -> WebPageRepository.findByLink("/checkout")).thenReturn(null);

      HttpServletRequest request = requestWithBody(jsonBody);
      Recorded result = runDoPost(request);

      assertEquals(204, result.status, "the request as a whole must still succeed");
    }

    List<Map<String, Object>> rows = selectAllRows();
    assertEquals(1, rows.size(), "only LCP should have been stored: " + rows);
    assertEquals("LCP", rows.get(0).get("metric_type"));
    assertFalse(rows.stream().anyMatch(r -> "INP".equals(r.get("metric_type"))),
        "a null INP value must never be stored as a fabricated -1 or 0");
  }

  @Test
  void onlyThePathIsStoredWhenTheAddressCarriesAQueryString() throws Exception {
    // What the collector sent before it was changed, and what anything else may still send: the
    // server is the guard, so the query string must not reach the table whatever the client does.
    String jsonBody = "{"
        + "\"url\":\"/search?query=a+private+question&email=someone%40example.com#results\","
        + "\"metrics\":{\"LCP\":{\"value\":2200,\"rating\":\"good\"}}"
        + "}";

    try (MockedStatic<WebPageRepository> pages = mockStatic(WebPageRepository.class)) {
      pages.when(() -> WebPageRepository.findByLink("/search")).thenReturn(null);

      Recorded result = runDoPost(requestWithBody(jsonBody));

      assertEquals(204, result.status);
      pages.verify(() -> WebPageRepository.findByLink("/search"));
    }

    List<Map<String, Object>> rows = selectAllRows();
    assertEquals(1, rows.size(), "the measurement itself is still stored: " + rows);
    assertEquals("/search", rows.get(0).get("url"), "the stored address is the path alone");
  }

  @Test
  void anAccountLinkIsStoredWithoutItsToken() throws Exception {
    // Account setup and password-reset links are /validate-account/<token>: the path is the secret
    String jsonBody = "{"
        + "\"url\":\"/validate-account/0a1b2c3d4e5f6a7b8c9d\","
        + "\"metrics\":{\"TTFB\":{\"value\":310,\"rating\":\"good\"}}"
        + "}";

    try (MockedStatic<WebPageRepository> pages = mockStatic(WebPageRepository.class)) {
      pages.when(() -> WebPageRepository.findByLink("/validate-account")).thenReturn(null);

      Recorded result = runDoPost(requestWithBody(jsonBody));

      assertEquals(204, result.status);
    }

    List<Map<String, Object>> rows = selectAllRows();
    assertEquals(1, rows.size(), "the measurement is kept, filed under the route: " + rows);
    assertEquals("/validate-account", rows.get(0).get("url"));
    assertFalse(rows.toString().contains("0a1b2c3d4e5f6a7b8c9d"), "no part of the token is stored: " + rows);
  }

  @Test
  void anAddressThatIsNotAPathOnThisSiteIsRefusedAndNothingIsStored() throws Exception {
    String jsonBody = "{"
        + "\"url\":\"https://elsewhere.example/page?x=1\","
        + "\"metrics\":{\"LCP\":{\"value\":2200,\"rating\":\"good\"}}"
        + "}";

    try (MockedStatic<WebPageRepository> pages = mockStatic(WebPageRepository.class)) {
      Recorded result = runDoPost(requestWithBody(jsonBody));

      assertEquals(400, result.status);
      pages.verifyNoInteractions();
    }

    assertEquals(0, selectAllRows().size(), "nothing is stored for a refused address");
  }

  private static final String ONE_GOOD_METRIC = "{"
      + "\"url\":\"/checkout\","
      + "\"metrics\":{\"LCP\":{\"value\":2200,\"rating\":\"good\"}}"
      + "}";

  @Test
  void aPostFromAnotherSitesPageIsRefused() throws Exception {
    HttpServletRequest request = requestWithBody(ONE_GOOD_METRIC);
    when(request.getHeader("Sec-Fetch-Site")).thenReturn("cross-site");

    assertEquals(403, runDoPost(request).status);
    assertEquals(0, selectAllRows().size(), "nothing is stored for a post from another site");
  }

  @Test
  void aPostThisSitesOwnPageSendsIsAccepted() throws Exception {
    HttpServletRequest request = requestWithBody(ONE_GOOD_METRIC);
    when(request.getHeader("Sec-Fetch-Site")).thenReturn("same-origin");

    try (MockedStatic<WebPageRepository> pages = mockStatic(WebPageRepository.class)) {
      assertEquals(204, runDoPost(request).status);
    }
    assertEquals(1, selectAllRows().size());
  }

  @Test
  void anAddressThatHasUsedItsAllowanceIsTurnedAway() throws Exception {
    try (MockedStatic<RateLimitCommand> limiter = mockStatic(RateLimitCommand.class)) {
      limiter.when(() -> RateLimitCommand.isWebVitalsIpAllowedRightNow(org.mockito.ArgumentMatchers.any()))
          .thenReturn(false);

      assertEquals(429, runDoPost(requestWithBody(ONE_GOOD_METRIC)).status);
    }
    assertEquals(0, selectAllRows().size(), "a post over the limit must not reach the table");
  }

  @Test
  void anOversizedBodyIsRefusedWithoutBeingStored() throws Exception {
    StringBuilder padding = new StringBuilder();
    while (padding.length() <= WebVitalsApiController.MAX_BODY_CHARS) {
      padding.append("0123456789");
    }
    String jsonBody = "{\"url\":\"/checkout\",\"padding\":\"" + padding + "\","
        + "\"metrics\":{\"LCP\":{\"value\":2200,\"rating\":\"good\"}}}";

    assertEquals(413, runDoPost(requestWithBody(jsonBody)).status);
    assertEquals(0, selectAllRows().size());
  }

  @Test
  void aBodyThatIsNotJsonIsABadRequestNotAServerError() throws Exception {
    assertEquals(400, runDoPost(requestWithBody("this is not json")).status);
    assertEquals(400, runDoPost(requestWithBody("[1, 2, 3]")).status);
    assertEquals(0, selectAllRows().size());
  }

  @Test
  void aValueNoBrowserWouldReportIsSkippedAndTheRestOfThePostIsKept() throws Exception {
    String jsonBody = "{"
        + "\"url\":\"/checkout\","
        + "\"metrics\":{"
        + "  \"LCP\":{\"value\":99999999999,\"rating\":\"poor\"},"
        + "  \"CLS\":{\"value\":5000,\"rating\":\"poor\"},"
        + "  \"TTFB\":{\"value\":310,\"rating\":\"good\"}"
        + "}}";

    try (MockedStatic<WebPageRepository> pages = mockStatic(WebPageRepository.class)) {
      assertEquals(204, runDoPost(requestWithBody(jsonBody)).status);
    }

    List<Map<String, Object>> rows = selectAllRows();
    assertEquals(1, rows.size(), "only the believable metric is stored: " + rows);
    assertEquals("TTFB", rows.get(0).get("metric_type"));
  }

  @Test
  void aRatingTheCollectorNeverAssignsIsNotStored() throws Exception {
    String jsonBody = "{"
        + "\"url\":\"/checkout\","
        + "\"metrics\":{"
        + "  \"LCP\":{\"value\":2200,\"rating\":\"<script>alert(1)</script>\"},"
        + "  \"TTFB\":{\"value\":310,\"rating\":\"needs-improvement\"}"
        + "}}";

    try (MockedStatic<WebPageRepository> pages = mockStatic(WebPageRepository.class)) {
      assertEquals(204, runDoPost(requestWithBody(jsonBody)).status);
    }

    List<Map<String, Object>> rows = selectAllRows();
    assertEquals(2, rows.size(), "the measurements themselves are kept: " + rows);
    assertNull(rows.get(0).get("rating"), "LCP's made-up rating is dropped: " + rows);
    assertEquals("needs-improvement", rows.get(1).get("rating"));
  }

  @Test
  void aWindowWidthOrConnectionTypeNoBrowserReportsIsNotStored() throws Exception {
    String jsonBody = "{"
        + "\"url\":\"/checkout\","
        + "\"metrics\":{\"LCP\":{\"value\":2200,\"rating\":\"good\"}},"
        + "\"viewportWidth\":4000000,"
        + "\"connectionType\":\"a-very-long-made-up-connection-type\""
        + "}";

    try (MockedStatic<WebPageRepository> pages = mockStatic(WebPageRepository.class)) {
      // Before, either value overflowed its column and the whole measurement was lost to an error
      assertEquals(204, runDoPost(requestWithBody(jsonBody)).status);
    }

    assertEquals(1, selectAllRows().size(), "the measurement is stored without the two bad fields");
    try (Connection connection = DB.getConnection();
        Statement statement = connection.createStatement();
        ResultSet rs = statement.executeQuery("SELECT viewport_width, connection_type FROM web_vitals")) {
      rs.next();
      assertNull(rs.getObject("viewport_width"));
      assertNull(rs.getString("connection_type"));
    }
  }

  @Test
  void aVisitorWhoAskedNotToBeTrackedIsNotMeasuredWhenTheSiteHonorsThat() throws Exception {
    HttpServletRequest request = requestWithBody(ONE_GOOD_METRIC);
    when(request.getHeader("Sec-GPC")).thenReturn("1");

    Recorded result = runDoPost(request, Map.of("analytics.honorDnt", "true"));

    assertEquals(204, result.status, "answered like any other post");
    assertEquals(0, selectAllRows().size(), "nothing is stored for a visitor who opted out");
  }

  @Test
  void whereConsentIsRequiredAMeasurementIsStoredOnlyOnceTheVisitorHasAccepted() throws Exception {
    Map<String, String> consentRequired = Map.of("analytics.consentRequired", "true");

    assertEquals(204, runDoPost(requestWithBody(ONE_GOOD_METRIC), consentRequired).status);
    assertEquals(0, selectAllRows().size(), "no consent cookie, nothing stored");

    HttpServletRequest declined = requestWithBody(ONE_GOOD_METRIC);
    when(declined.getCookies()).thenReturn(new Cookie[] {new Cookie("analytics-consent", "declined")});
    assertEquals(204, runDoPost(declined, consentRequired).status);
    assertEquals(0, selectAllRows().size(), "declined, nothing stored");

    HttpServletRequest accepted = requestWithBody(ONE_GOOD_METRIC);
    when(accepted.getCookies()).thenReturn(new Cookie[] {new Cookie("analytics-consent", "accepted")});
    try (MockedStatic<WebPageRepository> pages = mockStatic(WebPageRepository.class)) {
      assertEquals(204, runDoPost(accepted, consentRequired).status);
    }
    assertEquals(1, selectAllRows().size(), "accepted, stored");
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

  private static void createSchema() {
    // A focused subset of the real web_vitals table (matches UPGRADE_20260726.2000 +
    // UPGRADE_20260727.1001) -- enough for the doPost -> WebVitalsCollector -> storeMetric path
    // under test, without needing a real web_pages table for the optional FK.
    try (Connection connection = DB.getConnection();
        Statement statement = connection.createStatement()) {
      statement.execute("DROP TABLE IF EXISTS web_vitals CASCADE");
      statement.execute("CREATE TABLE web_vitals ("
          + "id BIGSERIAL PRIMARY KEY, "
          + "url VARCHAR(2048) NOT NULL, "
          + "metric_type VARCHAR(50) NOT NULL, "
          + "value NUMERIC(10, 2) NOT NULL, "
          + "rating VARCHAR(20), "
          + "session_id VARCHAR(64), "
          + "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL, "
          + "web_page_id BIGINT, "
          + "user_agent_hash VARCHAR(64), "
          + "viewport_width SMALLINT, "
          + "connection_type VARCHAR(16), "
          + "CONSTRAINT metric_type_check CHECK (metric_type IN ('LCP', 'CLS', 'INP', 'FCP', 'TTFB')))");
    } catch (SQLException se) {
      throw new IllegalStateException("Could not create the web_vitals schema", se);
    }
  }
}
