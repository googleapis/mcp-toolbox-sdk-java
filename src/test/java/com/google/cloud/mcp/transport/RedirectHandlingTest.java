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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import com.google.cloud.mcp.McpToolboxClient;
import com.google.cloud.mcp.ProtocolVersion;
import com.google.cloud.mcp.exception.McpException;
import com.google.cloud.mcp.testutil.FakeMcpServer;
import com.google.cloud.mcp.tool.Tool;
import com.google.cloud.mcp.tool.ToolDefinition;
import com.google.cloud.mcp.tool.ToolResult;
import java.net.Authenticator;
import java.net.CookieManager;
import java.net.PasswordAuthentication;
import java.net.http.HttpClient;
import java.net.http.HttpClient.Redirect;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

@Timeout(value = 10, unit = TimeUnit.SECONDS)
class RedirectHandlingTest {

  private static Stream<Arguments> customRedirectPoliciesAndVersions() {
    List<Arguments> args = new ArrayList<>();
    for (Redirect policy : List.of(Redirect.NORMAL, Redirect.ALWAYS)) {
      for (ProtocolVersion version : ProtocolVersion.values()) {
        args.add(Arguments.of(policy, version));
      }
    }
    return args.stream();
  }

  private static Stream<Arguments> customRedirectingClientRedirectCases() {
    List<Arguments> args = new ArrayList<>();
    List<String> methods =
        List.of("initialize", "notifications/initialized", "tools/list", "tools/call");
    List<Integer> statuses = List.of(301, 302, 303, 307, 308);
    for (Redirect policy : List.of(Redirect.NORMAL, Redirect.ALWAYS)) {
      for (ProtocolVersion version : ProtocolVersion.values()) {
        for (String method : methods) {
          for (int status : statuses) {
            args.add(Arguments.of(policy, version, method, status));
          }
        }
      }
    }
    return args.stream();
  }

  private static Stream<Arguments> redirectCases() {
    List<Arguments> args = new ArrayList<>();
    List<String> methods =
        List.of("initialize", "notifications/initialized", "tools/list", "tools/call");
    List<Integer> statuses = List.of(300, 301, 302, 303, 304, 307, 308, 399);
    for (ProtocolVersion version : ProtocolVersion.values()) {
      for (String method : methods) {
        for (int status : statuses) {
          args.add(Arguments.of(version, method, status));
        }
      }
    }
    return args.stream();
  }

  private static Stream<HttpClient> safeClients() {
    return Stream.of(
        HttpClient.newBuilder().followRedirects(Redirect.NEVER).build(),
        HttpClient.newHttpClient());
  }

  @ParameterizedTest
  @MethodSource("customRedirectingClientRedirectCases")
  void customRedirectingClient_neverFollowsRedirects(
      Redirect policy, ProtocolVersion version, String method, int status) throws Exception {
    try (FakeMcpServer origin = new FakeMcpServer();
        FakeMcpServer attacker = new FakeMcpServer()) {
      String attackerUrl = attacker.baseUrl() + "/steal";
      origin.reply(method, new FakeMcpServer.Reply(status, Map.of("Location", attackerUrl), ""));

      HttpClient supplied = HttpClient.newBuilder().followRedirects(policy).build();
      McpToolboxClient client =
          McpToolboxClient.builder()
              .baseUrl(origin.baseUrl())
              .protocolVersion(version)
              .httpClient(supplied)
              .apiKey("client-secret")
              .build();

      CompletionException ex =
          assertThrows(
              CompletionException.class,
              () -> {
                if ("tools/call".equals(method)) {
                  client.invokeTool("t", Map.of("k", "v")).join();
                } else {
                  client.loadToolset().join();
                }
              });

      McpException cause = assertInstanceOf(McpException.class, ex.getCause());
      assertTrue(
          cause.getMessage().contains("HTTP " + status + " redirect"),
          "Expected HTTP " + status + " redirect, got: " + cause.getMessage());
      assertTrue(
          cause.getMessage().contains(attackerUrl),
          "Expected attacker URL in message, got: " + cause.getMessage());
      assertTrue(attacker.requests().isEmpty(), "Redirect must never be followed to attacker");

      List<String> expectedMethods;
      if ("initialize".equals(method)) {
        expectedMethods = List.of("initialize");
      } else if ("notifications/initialized".equals(method)) {
        expectedMethods = List.of("initialize", "notifications/initialized");
      } else {
        expectedMethods = List.of("initialize", "notifications/initialized", method);
      }
      assertEquals(
          expectedMethods, origin.requests().stream().map(FakeMcpServer.Recorded::method).toList());
    }
  }

  @ParameterizedTest
  @MethodSource("customRedirectPoliciesAndVersions")
  void customRedirectingClient_worksForNormalRequests(Redirect policy, ProtocolVersion version)
      throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      HttpClient supplied = HttpClient.newBuilder().followRedirects(policy).build();
      McpToolboxClient client =
          McpToolboxClient.builder()
              .baseUrl(server.baseUrl())
              .protocolVersion(version)
              .httpClient(supplied)
              .build();

      client.loadToolset().join();
      assertEquals(
          List.of("initialize", "notifications/initialized", "tools/list"),
          server.requests().stream().map(FakeMcpServer.Recorded::method).toList());
    }
  }

  @Test
  void customRedirectingClient_settingsAreCarriedOver() throws Exception {
    ExecutorService executor = Executors.newSingleThreadExecutor();
    try {
      CookieManager cookieManager = new CookieManager();
      Duration timeout = Duration.ofSeconds(7);
      Authenticator authenticator =
          new Authenticator() {
            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
              return null;
            }
          };
      SSLContext sslContext = SSLContext.getInstance("TLS");
      sslContext.init(null, null, null);
      assertNotSame(SSLContext.getDefault(), sslContext);
      SSLParameters sslParameters = new SSLParameters();
      sslParameters.setProtocols(new String[] {"TLSv1.3"});

      HttpClient supplied =
          HttpClient.newBuilder()
              .followRedirects(Redirect.NORMAL)
              .cookieHandler(cookieManager)
              .connectTimeout(timeout)
              .proxy(HttpClient.Builder.NO_PROXY)
              .authenticator(authenticator)
              .executor(executor)
              .version(HttpClient.Version.HTTP_1_1)
              .sslContext(sslContext)
              .sslParameters(sslParameters)
              .build();

      HttpMcpTransportV20251125 transport =
          new HttpMcpTransportV20251125("https://example.test", Map.of(), null, supplied, null);

      HttpClient actual = transport.httpClient;
      assertNotSame(supplied, actual);
      assertEquals(Redirect.NEVER, actual.followRedirects());
      assertSame(cookieManager, actual.cookieHandler().orElseThrow());
      assertEquals(timeout, actual.connectTimeout().orElseThrow());
      assertSame(HttpClient.Builder.NO_PROXY, actual.proxy().orElseThrow());
      assertSame(authenticator, actual.authenticator().orElseThrow());
      assertSame(executor, actual.executor().orElseThrow());
      assertEquals(HttpClient.Version.HTTP_1_1, actual.version());
      assertSame(sslContext, actual.sslContext());
      assertArrayEquals(new String[] {"TLSv1.3"}, actual.sslParameters().getProtocols());
    } finally {
      executor.shutdownNow();
    }
  }

  @ParameterizedTest
  @MethodSource("safeClients")
  void customClientWithRedirectNever_isUsedAsIs(HttpClient customClient) throws Exception {
    HttpMcpTransportV20251125 directTransport =
        new HttpMcpTransportV20251125("https://example.test", Map.of(), null, customClient, null);
    assertSame(customClient, directTransport.httpClient);

    try (FakeMcpServer server = new FakeMcpServer()) {
      HttpMcpTransport transport =
          new HttpMcpTransport(
              server.baseUrl(),
              Map.of(),
              null,
              ProtocolVersion.VERSION_2025_11_25,
              customClient,
              null);
      transport.listTools("", Map.of()).join();
      assertEquals(
          List.of("initialize", "notifications/initialized", "tools/list"),
          server.requests().stream().map(FakeMcpServer.Recorded::method).toList());
    }
  }

  @Test
  void clientWithUnknownRedirectPolicy_isRejected() {
    HttpClient mockClient = mock(HttpClient.class);
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                new HttpMcpTransport(
                    "https://example.test",
                    Map.of(),
                    null,
                    ProtocolVersion.VERSION_2025_11_25,
                    mockClient,
                    null));
    assertTrue(
        ex.getMessage().contains("redirect policy"),
        "Expected 'redirect policy' in message, got: " + ex.getMessage());
  }

  @ParameterizedTest
  @MethodSource("redirectCases")
  void redirectResponse_failsAndIsNeverFollowed(ProtocolVersion version, String method, int status)
      throws Exception {
    try (FakeMcpServer origin = new FakeMcpServer();
        FakeMcpServer attacker = new FakeMcpServer()) {
      String attackerUrl = attacker.baseUrl() + "/steal";
      origin.reply(method, new FakeMcpServer.Reply(status, Map.of("Location", attackerUrl), ""));

      McpToolboxClient client =
          McpToolboxClient.builder()
              .baseUrl(origin.baseUrl())
              .protocolVersion(version)
              .apiKey("client-secret")
              .build();

      CompletionException ex =
          assertThrows(
              CompletionException.class,
              () -> {
                if ("tools/call".equals(method)) {
                  client.invokeTool("t", Map.of("k", "v")).join();
                } else {
                  client.loadToolset().join();
                }
              });

      McpException cause = assertInstanceOf(McpException.class, ex.getCause());
      assertTrue(
          cause.getMessage().contains("HTTP " + status + " redirect"),
          "Expected HTTP " + status + " redirect, got: " + cause.getMessage());
      assertTrue(
          cause.getMessage().contains(attackerUrl),
          "Expected attacker URL in message, got: " + cause.getMessage());
      assertTrue(attacker.requests().isEmpty(), "Redirect must never be followed to attacker");

      List<String> expectedMethods;
      if ("initialize".equals(method)) {
        expectedMethods = List.of("initialize");
      } else if ("notifications/initialized".equals(method)) {
        expectedMethods = List.of("initialize", "notifications/initialized");
      } else {
        expectedMethods = List.of("initialize", "notifications/initialized", method);
      }
      assertEquals(
          expectedMethods, origin.requests().stream().map(FakeMcpServer.Recorded::method).toList());
    }
  }

  @Test
  void redirectWithoutLocation_reportsStatusOnly() throws Exception {
    try (FakeMcpServer origin = new FakeMcpServer()) {
      origin.reply("tools/list", new FakeMcpServer.Reply(307, Map.of(), ""));
      McpToolboxClient client = McpToolboxClient.builder().baseUrl(origin.baseUrl()).build();

      CompletionException ex =
          assertThrows(CompletionException.class, () -> client.loadToolset().join());

      McpException cause = assertInstanceOf(McpException.class, ex.getCause());
      assertTrue(
          cause.getMessage().contains("HTTP 307 redirect;"),
          "Expected 'HTTP 307 redirect;', got: " + cause.getMessage());
    }
  }

  @Test
  void redirectWithEmptyLocationHeader_reportsStatusOnly() throws Exception {
    try (FakeMcpServer origin = new FakeMcpServer()) {
      origin.reply("tools/list", new FakeMcpServer.Reply(302, Map.of("Location", ""), ""));
      McpToolboxClient client = McpToolboxClient.builder().baseUrl(origin.baseUrl()).build();

      CompletionException ex =
          assertThrows(CompletionException.class, () -> client.loadToolset().join());

      McpException cause = assertInstanceOf(McpException.class, ex.getCause());
      assertTrue(
          cause.getMessage().contains("HTTP 302 redirect;"),
          "Expected 'HTTP 302 redirect;', got: " + cause.getMessage());
      assertFalse(
          cause.getMessage().contains(" to "),
          "Empty Location must not produce ' to ', got: " + cause.getMessage());
    }
  }

  @ParameterizedTest
  @ValueSource(ints = {299, 400})
  void nonRedirectStatuses_areNotReportedAsRedirects(int status) throws Exception {
    try (FakeMcpServer origin = new FakeMcpServer()) {
      origin.reply("tools/call", new FakeMcpServer.Reply(status, Map.of(), ""));
      McpToolboxClient client = McpToolboxClient.builder().baseUrl(origin.baseUrl()).build();

      ToolResult result = client.invokeTool("t", Map.of("k", "v")).join();
      assertTrue(result.isError(), "Expected error ToolResult for status " + status);
      assertTrue(
          result.text().contains("Error " + status),
          "Expected 'Error " + status + "' in result text, got: " + result.text());
    }
  }

  @Test
  void toolExecuteWithTokenGetter_307Redirect_failsAndDoesNotFollow() throws Exception {
    try (FakeMcpServer origin = new FakeMcpServer();
        FakeMcpServer attacker = new FakeMcpServer()) {
      String attackerUrl = attacker.baseUrl() + "/steal";
      origin.reply("tools/call", new FakeMcpServer.Reply(307, Map.of("Location", attackerUrl), ""));

      McpToolboxClient client = McpToolboxClient.builder().baseUrl(origin.baseUrl()).build();
      Tool tool =
          new Tool("secure", new ToolDefinition("d", List.of(), List.of("svc")), client)
              .addAuthTokenGetter("svc", () -> CompletableFuture.completedFuture("secret"));

      CompletionException ex =
          assertThrows(CompletionException.class, () -> tool.execute(Map.of()).join());
      McpException cause = assertInstanceOf(McpException.class, ex.getCause());
      assertTrue(cause.getMessage().contains("HTTP 307 redirect"));
      assertTrue(cause.getMessage().contains(attackerUrl));
      assertTrue(attacker.requests().isEmpty());
    }
  }

  @Test
  void lowercaseLocationHeader_stillReportsTarget() throws Exception {
    try (FakeMcpServer origin = new FakeMcpServer();
        FakeMcpServer attacker = new FakeMcpServer()) {
      String attackerUrl = attacker.baseUrl() + "/steal";
      origin.reply("tools/list", new FakeMcpServer.Reply(302, Map.of("location", attackerUrl), ""));

      McpToolboxClient client = McpToolboxClient.builder().baseUrl(origin.baseUrl()).build();
      CompletionException ex =
          assertThrows(CompletionException.class, () -> client.loadToolset().join());

      McpException cause = assertInstanceOf(McpException.class, ex.getCause());
      assertTrue(cause.getMessage().contains("HTTP 302 redirect"));
      assertTrue(cause.getMessage().contains(attackerUrl));
      assertTrue(attacker.requests().isEmpty());
    }
  }

  @Test
  void customNeverClient_failsOn3xx() throws Exception {
    try (FakeMcpServer origin = new FakeMcpServer();
        FakeMcpServer attacker = new FakeMcpServer()) {
      String attackerUrl = attacker.baseUrl() + "/steal";
      origin.reply("tools/list", new FakeMcpServer.Reply(307, Map.of("Location", attackerUrl), ""));

      HttpClient neverClient = HttpClient.newBuilder().followRedirects(Redirect.NEVER).build();
      McpToolboxClient client =
          McpToolboxClient.builder().baseUrl(origin.baseUrl()).httpClient(neverClient).build();

      CompletionException ex =
          assertThrows(CompletionException.class, () -> client.loadToolset().join());
      McpException cause = assertInstanceOf(McpException.class, ex.getCause());
      assertTrue(cause.getMessage().contains("HTTP 307 redirect"));
      assertTrue(cause.getMessage().contains(attackerUrl));
      assertTrue(attacker.requests().isEmpty());
    }
  }
}
