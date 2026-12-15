/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.cloud.mcp.transport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.cloud.mcp.McpToolboxClient;
import com.google.cloud.mcp.ProtocolVersion;
import com.google.cloud.mcp.testutil.FakeMcpServer;
import java.net.CookieManager;
import java.net.http.HttpClient;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

@Timeout(value = 10, unit = TimeUnit.SECONDS)
class CookieIsolationTest {

  @ParameterizedTest
  @EnumSource(ProtocolVersion.class)
  void defaultClient_neverReplaysCookies(ProtocolVersion version) throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.extraResponseHeader("Set-Cookie", "SESSION=user-a-secret; Path=/");

      McpToolboxClient client =
          McpToolboxClient.builder().baseUrl(server.baseUrl()).protocolVersion(version).build();

      client.loadToolset().join();
      client.invokeTool("t", Map.of("user", "A")).join();
      client.invokeTool("t", Map.of("user", "B")).join();

      List<FakeMcpServer.Recorded> recorded = server.requests();
      assertEquals(5, recorded.size());
      for (FakeMcpServer.Recorded req : recorded) {
        assertFalse(
            req.headers().containsKey("cookie"),
            "Cookie header must not be sent on " + req.method());
      }
    }
  }

  @Test
  void defaultClientWithCustomExecutor_neverReplaysCookies() throws Exception {
    ExecutorService executor = Executors.newSingleThreadExecutor();
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.extraResponseHeader("Set-Cookie", "SESSION=user-a-secret; Path=/");

      McpToolboxClient client =
          McpToolboxClient.builder().baseUrl(server.baseUrl()).executor(executor).build();

      client.loadToolset().join();
      client.invokeTool("t", Map.of("user", "A")).join();
      client.invokeTool("t", Map.of("user", "B")).join();

      List<FakeMcpServer.Recorded> recorded = server.requests();
      assertEquals(5, recorded.size());
      for (FakeMcpServer.Recorded req : recorded) {
        assertFalse(
            req.headers().containsKey("cookie"),
            "Cookie header must not be sent on " + req.method());
      }
    } finally {
      executor.shutdownNow();
    }
  }

  @Test
  void callerSuppliedCookieHandler_isHonoured() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.extraResponseHeader("Set-Cookie", "SESSION=user-a-secret; Path=/");

      HttpClient customClient = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
      McpToolboxClient client =
          McpToolboxClient.builder().baseUrl(server.baseUrl()).httpClient(customClient).build();

      client.loadToolset().join();
      client.invokeTool("t", Map.of("user", "A")).join();
      client.invokeTool("t", Map.of("user", "B")).join();

      List<FakeMcpServer.Recorded> recorded = server.requests();
      assertEquals(5, recorded.size());
      boolean replayed =
          recorded.stream()
              .anyMatch(
                  req ->
                      req.headers().containsKey("cookie")
                          && req.headers().get("cookie").contains("SESSION=user-a-secret"));
      assertTrue(replayed, "Caller-supplied CookieManager should replay Set-Cookie");
    }
  }

  @Test
  void callerSuppliedCookieHandlerWithRedirectingClient_isHonoured() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.extraResponseHeader("Set-Cookie", "SESSION=user-a-secret; Path=/");

      HttpClient customClient =
          HttpClient.newBuilder()
              .followRedirects(HttpClient.Redirect.NORMAL)
              .cookieHandler(new CookieManager())
              .build();
      McpToolboxClient client =
          McpToolboxClient.builder().baseUrl(server.baseUrl()).httpClient(customClient).build();

      client.loadToolset().join();
      client.invokeTool("t", Map.of("user", "A")).join();
      client.invokeTool("t", Map.of("user", "B")).join();

      List<FakeMcpServer.Recorded> recorded = server.requests();
      assertEquals(5, recorded.size());
      boolean replayed =
          recorded.stream()
              .anyMatch(
                  req ->
                      req.headers().containsKey("cookie")
                          && req.headers().get("cookie").contains("SESSION=user-a-secret"));
      assertTrue(replayed, "CookieManager from redirecting client should be carried over");
    }
  }
}
