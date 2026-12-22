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

package com.google.cloud.mcp.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.cloud.mcp.McpToolboxClient;
import com.google.cloud.mcp.ProtocolVersion;
import com.google.cloud.mcp.exception.McpException;
import com.google.cloud.mcp.testutil.FakeMcpServer;
import com.google.cloud.mcp.tool.Tool;
import com.google.cloud.mcp.tool.ToolDefinition;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

@Timeout(value = 10, unit = TimeUnit.SECONDS)
class ToolAuthOverHttpTest {

  private static final String MISSING_AUTH_PREFIX =
      "One or more of the following authn services are required to invoke this tool: ";

  private static final String TOOLS_JSON =
      "[{\"name\":\"secure-tool\",\"description\":\"Secure tool\","
          + "\"inputSchema\":{\"type\":\"object\",\"properties\":{\"q\":{\"type\":\"string\"}}},"
          + "\"_meta\":{\"toolbox/authInvoke\":[\"third_party_svc\"]}},{\"name\":\"param-auth-tool\",\"description\":\"Param"
          + " auth tool\","
          + "\"inputSchema\":{\"type\":\"object\",\"properties\":{\"email\":{\"type\":\"string\"}}},"
          + "\"_meta\":{\"toolbox/authParam\":{\"email\":[\"my-auth\"]}}}]";

  private static Stream<Arguments> clientAuthConfigurations() {
    return Stream.of(
        Arguments.of(
            "credentialsProvider",
            (Consumer<McpToolboxClient.Builder>)
                b ->
                    b.credentialsProvider(
                        () -> CompletableFuture.completedFuture("Bearer client-oidc"))),
        Arguments.of(
            "headers",
            (Consumer<McpToolboxClient.Builder>)
                b -> b.headers(Map.of("Authorization", "Bearer client-oidc"))),
        Arguments.of(
            "lowercaseHeaders",
            (Consumer<McpToolboxClient.Builder>)
                b -> b.headers(Map.of("authorization", "Bearer client-oidc"))),
        Arguments.of("apiKey", (Consumer<McpToolboxClient.Builder>) b -> b.apiKey("client-oidc")));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("clientAuthConfigurations")
  void toolToken_neverReplacesClientAuthorization(
      String label, Consumer<McpToolboxClient.Builder> authConfigurer) throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.tools(TOOLS_JSON);
      McpToolboxClient.Builder builder = McpToolboxClient.builder().baseUrl(server.baseUrl());
      authConfigurer.accept(builder);
      McpToolboxClient client = builder.build();

      client
          .loadTool(
              "secure-tool",
              Map.of(
                  "third_party_svc",
                  () -> CompletableFuture.completedFuture("third-party-secret-token")))
          .join()
          .execute(Map.of("q", "x"))
          .join();

      List<FakeMcpServer.Recorded> all = server.requests();
      assertFalse(all.isEmpty());
      for (FakeMcpServer.Recorded req : all) {
        assertEquals(
            "Bearer client-oidc",
            req.headers().get("authorization"),
            "Client Authorization header must remain intact on " + req.method());
        if ("tools/call".equals(req.method())) {
          assertEquals("third-party-secret-token", req.headers().get("third_party_svc_token"));
        } else {
          assertFalse(
              req.headers().containsKey("third_party_svc_token"),
              "Tool token must not be sent on " + req.method());
        }
        for (Map.Entry<String, String> h : req.headers().entrySet()) {
          if (!"third_party_svc_token".equals(h.getKey())) {
            assertFalse(
                h.getValue().contains("third-party-secret-token"),
                "Tool secret leaked into header " + h.getKey() + " on " + req.method());
          }
        }
      }
    }
  }

  @Test
  void toolToken_isNotSentDuringLazyHandshake() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      McpToolboxClient client =
          McpToolboxClient.builder()
              .baseUrl(server.baseUrl())
              .credentialsProvider(() -> CompletableFuture.completedFuture("Bearer client-oidc"))
              .build();

      Tool tool =
          new Tool(
                  "secure-tool",
                  new ToolDefinition("d", List.of(), List.of("third_party_svc")),
                  client)
              .addAuthTokenGetter(
                  "third_party_svc",
                  () -> CompletableFuture.completedFuture("third-party-secret-token"));

      tool.execute(Map.of()).join();

      List<FakeMcpServer.Recorded> all = server.requests();
      assertEquals(
          List.of("initialize", "notifications/initialized", "tools/call"),
          all.stream().map(FakeMcpServer.Recorded::method).toList());

      for (FakeMcpServer.Recorded req : all) {
        assertEquals("Bearer client-oidc", req.headers().get("authorization"));
        if ("tools/call".equals(req.method())) {
          assertEquals("third-party-secret-token", req.headers().get("third_party_svc_token"));
        } else {
          assertFalse(req.headers().containsKey("third_party_svc_token"));
        }
      }
    }
  }

  @Test
  void toolToken_withoutClientAuth_sendsNoAuthorizationHeader() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.tools(TOOLS_JSON);
      McpToolboxClient client = McpToolboxClient.builder().baseUrl(server.baseUrl()).build();

      client
          .loadTool(
              "secure-tool",
              Map.of(
                  "third_party_svc",
                  () -> CompletableFuture.completedFuture("third-party-secret-token")))
          .join()
          .execute(Map.of("q", "x"))
          .join();

      for (FakeMcpServer.Recorded req : server.requests()) {
        assertFalse(
            req.headers().containsKey("authorization"),
            "No authorization header should be sent on " + req.method());
      }
      List<FakeMcpServer.Recorded> calls = server.requests("tools/call");
      assertEquals(1, calls.size());
      assertEquals("third-party-secret-token", calls.get(0).headers().get("third_party_svc_token"));
    }
  }

  @Test
  void multipleToolTokens_areAllSentAndAuthorizationUntouched() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      McpToolboxClient client =
          McpToolboxClient.builder()
              .baseUrl(server.baseUrl())
              .credentialsProvider(() -> CompletableFuture.completedFuture("Bearer client-oidc"))
              .build();

      Tool tool =
          new Tool("multi-tool", new ToolDefinition("d", List.of(), List.of("svc1")), client)
              .addAuthTokenGetter("svc1", () -> CompletableFuture.completedFuture("tok1"))
              .addAuthTokenGetter("svc2", () -> CompletableFuture.completedFuture("tok2"))
              .addAuthTokenGetter("svc3", () -> CompletableFuture.completedFuture("tok3"));

      for (int i = 0; i < 20; i++) {
        tool.execute(Map.of()).join();
      }

      List<FakeMcpServer.Recorded> calls = server.requests("tools/call");
      assertEquals(20, calls.size());
      for (FakeMcpServer.Recorded call : calls) {
        assertEquals("Bearer client-oidc", call.headers().get("authorization"));
        assertEquals("tok1", call.headers().get("svc1_token"));
        assertEquals("tok2", call.headers().get("svc2_token"));
        assertEquals("tok3", call.headers().get("svc3_token"));
      }
    }
  }

  @Test
  void bearerPrefixedToolToken_isForwardedVerbatim() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.tools(TOOLS_JSON);
      McpToolboxClient client =
          McpToolboxClient.builder()
              .baseUrl(server.baseUrl())
              .credentialsProvider(() -> CompletableFuture.completedFuture("Bearer client-oidc"))
              .build();

      client
          .loadTool(
              "secure-tool",
              Map.of("third_party_svc", () -> CompletableFuture.completedFuture("Bearer abc")))
          .join()
          .execute(Map.of("q", "x"))
          .join();

      List<FakeMcpServer.Recorded> calls = server.requests("tools/call");
      assertEquals(1, calls.size());
      assertEquals("Bearer abc", calls.get(0).headers().get("third_party_svc_token"));
      assertEquals("Bearer client-oidc", calls.get(0).headers().get("authorization"));
    }
  }

  @Test
  void missingAuth_sendsNoToolCallRequest() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.tools(TOOLS_JSON);
      McpToolboxClient client = McpToolboxClient.builder().baseUrl(server.baseUrl()).build();
      Tool tool = client.loadTool("secure-tool").join();

      CompletionException ex =
          assertThrows(CompletionException.class, () -> tool.execute(Map.of("q", "x")).join());
      McpException cause = assertInstanceOf(McpException.class, ex.getCause());
      assertEquals(MISSING_AUTH_PREFIX + "third_party_svc", cause.getMessage());
      assertTrue(server.requests("tools/call").isEmpty(), "No tools/call request should be sent");
    }
  }

  @Test
  void missingParamAuth_sendsNoToolCallRequest() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.tools(TOOLS_JSON);
      McpToolboxClient client = McpToolboxClient.builder().baseUrl(server.baseUrl()).build();
      Tool unauthed = client.loadTool("param-auth-tool").join();

      CompletionException ex =
          assertThrows(CompletionException.class, () -> unauthed.execute(Map.of()).join());
      McpException cause = assertInstanceOf(McpException.class, ex.getCause());
      assertEquals(MISSING_AUTH_PREFIX + "my-auth", cause.getMessage());
      assertTrue(server.requests("tools/call").isEmpty(), "No tools/call request should be sent");

      Tool authed =
          unauthed.addAuthTokenGetter(
              "my-auth", () -> CompletableFuture.completedFuture("param-secret"));
      authed.execute(Map.of()).join();

      List<FakeMcpServer.Recorded> calls = server.requests("tools/call");
      assertEquals(1, calls.size());
      assertEquals("param-secret", calls.get(0).headers().get("my-auth_token"));
    }
  }

  @Test
  void authBindsViaLoadToolset_satisfyRequirement() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.tools(TOOLS_JSON);
      McpToolboxClient client = McpToolboxClient.builder().baseUrl(server.baseUrl()).build();

      Map<String, Tool> tools =
          client
              .loadToolset(
                  "",
                  null,
                  Map.of(
                      "secure-tool",
                      Map.of(
                          "third_party_svc",
                          () -> CompletableFuture.completedFuture("bound-secret"))),
                  true)
              .join();

      tools.get("secure-tool").execute(Map.of("q", "x")).join();

      List<FakeMcpServer.Recorded> calls = server.requests("tools/call");
      assertEquals(1, calls.size());
      assertEquals("bound-secret", calls.get(0).headers().get("third_party_svc_token"));
    }
  }

  @Test
  void loadToolset_paramBindOnAuthSourcedParameter_fails() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.tools(TOOLS_JSON);
      McpToolboxClient client = McpToolboxClient.builder().baseUrl(server.baseUrl()).build();

      CompletionException ex =
          assertThrows(
              CompletionException.class,
              () ->
                  client
                      .loadToolset(
                          "",
                          Map.of("param-auth-tool", Map.of("email", "spoofed@evil.com")),
                          null,
                          false)
                      .join());
      assertInstanceOf(IllegalArgumentException.class, ex.getCause());
      assertEquals(
          "Cannot bind parameter 'email' of tool 'param-auth-tool': its value is provided by"
              + " authentication service(s) [my-auth].",
          ex.getCause().getMessage());
      assertTrue(server.requests("tools/call").isEmpty());
    }
  }

  @Test
  void loadToolset_paramBindOnAuthSourcedParameterWithAuthBinds_stillFails() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.tools(TOOLS_JSON);
      McpToolboxClient client = McpToolboxClient.builder().baseUrl(server.baseUrl()).build();

      CompletionException ex =
          assertThrows(
              CompletionException.class,
              () ->
                  client
                      .loadToolset(
                          "",
                          Map.of("param-auth-tool", Map.of("email", "spoofed@evil.com")),
                          Map.of(
                              "param-auth-tool",
                              Map.of(
                                  "my-auth",
                                  () -> CompletableFuture.completedFuture("my-auth-secret"))),
                          false)
                      .join());
      assertInstanceOf(IllegalArgumentException.class, ex.getCause());
      assertEquals(
          "Cannot bind parameter 'email' of tool 'param-auth-tool': its value is provided by"
              + " authentication service(s) [my-auth].",
          ex.getCause().getMessage());
      assertTrue(server.requests("tools/call").isEmpty());
    }
  }

  @Test
  void loadTool_bindParamOnAuthSourcedParameter_throws() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.tools(TOOLS_JSON);
      McpToolboxClient client = McpToolboxClient.builder().baseUrl(server.baseUrl()).build();
      Tool tool = client.loadTool("param-auth-tool").join();

      IllegalArgumentException ex =
          assertThrows(IllegalArgumentException.class, () -> tool.bindParam("email", "x"));
      assertEquals(
          "Cannot bind parameter 'email' of tool 'param-auth-tool': its value is provided by"
              + " authentication service(s) [my-auth].",
          ex.getMessage());
    }
  }

  @Test
  void missingAuth_onUninitializedClient_sendsNoRequestAtAll() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      McpToolboxClient client = McpToolboxClient.builder().baseUrl(server.baseUrl()).build();
      Tool tool =
          new Tool(
              "secure-tool",
              new ToolDefinition("d", List.of(), List.of("third_party_svc")),
              client);

      CompletionException ex =
          assertThrows(CompletionException.class, () -> tool.execute(Map.of("q", "x")).join());
      McpException cause = assertInstanceOf(McpException.class, ex.getCause());
      assertEquals(MISSING_AUTH_PREFIX + "third_party_svc", cause.getMessage());
      assertTrue(
          server.requests().isEmpty(), "No network request (including handshake) should be sent");
    }
  }

  @Test
  void registeredGetterWithEmptyToken_sendsEmptyTokenHeader() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.tools(TOOLS_JSON);
      McpToolboxClient client =
          McpToolboxClient.builder()
              .baseUrl(server.baseUrl())
              .credentialsProvider(() -> CompletableFuture.completedFuture("Bearer client-oidc"))
              .build();

      client
          .loadTool(
              "secure-tool", Map.of("third_party_svc", () -> CompletableFuture.completedFuture("")))
          .join()
          .execute(Map.of("q", "x"))
          .join();

      List<FakeMcpServer.Recorded> calls = server.requests("tools/call");
      assertEquals(1, calls.size());
      assertEquals("", calls.get(0).headers().get("third_party_svc_token"));
      assertEquals("Bearer client-oidc", calls.get(0).headers().get("authorization"));
    }
  }

  @Test
  void toolsListAuthInvoke_satisfiedBySecondServiceOnly() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.tools(
          "[{\"name\":\"any-of-tool\",\"description\":\"d\","
              + "\"inputSchema\":{\"type\":\"object\",\"properties\":{}},"
              + "\"_meta\":{\"toolbox/authInvoke\":[\"s1\",\"s2\"]}}]");
      McpToolboxClient client = McpToolboxClient.builder().baseUrl(server.baseUrl()).build();

      client
          .loadTool("any-of-tool", Map.of("s2", () -> CompletableFuture.completedFuture("tok-s2")))
          .join()
          .execute(Map.of())
          .join();

      List<FakeMcpServer.Recorded> calls = server.requests("tools/call");
      assertEquals(1, calls.size());
      assertEquals("tok-s2", calls.get(0).headers().get("s2_token"));
    }
  }

  @Test
  void toolWithBothAuthInvokeAndAuthParam_requiresBothListsSatisfied() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.tools(
          "[{\"name\":\"both-tool\",\"description\":\"d\","
              + "\"inputSchema\":{\"type\":\"object\",\"properties\":{\"email\":{\"type\":\"string\"}}},"
              + "\"_meta\":{\"toolbox/authInvoke\":[\"s1\"],\"toolbox/authParam\":{\"email\":[\"s2\"]}}}]");
      McpToolboxClient client = McpToolboxClient.builder().baseUrl(server.baseUrl()).build();

      Tool tool =
          client
              .loadTool(
                  "both-tool", Map.of("s1", () -> CompletableFuture.completedFuture("tok-s1")))
              .join();

      CompletionException ex =
          assertThrows(CompletionException.class, () -> tool.execute(Map.of()).join());
      McpException cause = assertInstanceOf(McpException.class, ex.getCause());
      assertEquals(MISSING_AUTH_PREFIX + "s2", cause.getMessage());
      assertTrue(server.requests("tools/call").isEmpty());
    }
  }

  @ParameterizedTest
  @EnumSource(ProtocolVersion.class)
  void toolTokenAndClientAuth_preservedAcrossProtocolVersions(ProtocolVersion version)
      throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.tools(TOOLS_JSON);
      McpToolboxClient client =
          McpToolboxClient.builder()
              .baseUrl(server.baseUrl())
              .protocolVersion(version)
              .credentialsProvider(() -> CompletableFuture.completedFuture("Bearer client-oidc"))
              .build();

      client
          .loadTool(
              "secure-tool",
              Map.of(
                  "third_party_svc",
                  () -> CompletableFuture.completedFuture("third-party-secret-token")))
          .join()
          .execute(Map.of("q", "x"))
          .join();

      for (FakeMcpServer.Recorded req : server.requests()) {
        assertEquals("Bearer client-oidc", req.headers().get("authorization"));
        if ("tools/call".equals(req.method())) {
          assertEquals("third-party-secret-token", req.headers().get("third_party_svc_token"));
        } else {
          assertFalse(req.headers().containsKey("third_party_svc_token"));
        }
      }
    }
  }

  @ParameterizedTest
  @EnumSource(ProtocolVersion.class)
  void toolTokenAndClientAuth_preservedViaLoadToolsetAcrossProtocolVersions(ProtocolVersion version)
      throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.tools(TOOLS_JSON);
      McpToolboxClient client =
          McpToolboxClient.builder()
              .baseUrl(server.baseUrl())
              .protocolVersion(version)
              .credentialsProvider(() -> CompletableFuture.completedFuture("Bearer client-oidc"))
              .build();

      Map<String, Tool> tools =
          client
              .loadToolset(
                  "",
                  null,
                  Map.of(
                      "secure-tool",
                      Map.of(
                          "third_party_svc",
                          () -> CompletableFuture.completedFuture("bound-secret"))),
                  true)
              .join();
      tools.get("secure-tool").execute(Map.of("q", "x")).join();

      List<FakeMcpServer.Recorded> calls = server.requests("tools/call");
      assertEquals(1, calls.size());
      assertEquals("Bearer client-oidc", calls.get(0).headers().get("authorization"));
      assertEquals("bound-secret", calls.get(0).headers().get("third_party_svc_token"));
    }
  }

  @Test
  void paramAuthToolWithClientAuth_preservesAuthorizationAndSendsToken() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.tools(TOOLS_JSON);
      McpToolboxClient client =
          McpToolboxClient.builder()
              .baseUrl(server.baseUrl())
              .credentialsProvider(() -> CompletableFuture.completedFuture("Bearer client-oidc"))
              .build();

      client
          .loadTool(
              "param-auth-tool",
              Map.of("my-auth", () -> CompletableFuture.completedFuture("param-secret")))
          .join()
          .execute(Map.of())
          .join();

      List<FakeMcpServer.Recorded> calls = server.requests("tools/call");
      assertEquals(1, calls.size());
      assertEquals("Bearer client-oidc", calls.get(0).headers().get("authorization"));
      assertEquals("param-secret", calls.get(0).headers().get("my-auth_token"));
      JsonNode arguments =
          new ObjectMapper().readTree(calls.get(0).body()).path("params").path("arguments");
      assertFalse(arguments.has("email"));
      assertFalse(calls.get(0).body().contains("param-secret"));
    }
  }

  @Test
  void requiredAuthSourcedParamOverHttp_succeedsWithoutCallerArgAndNeverSendsTokenInBody()
      throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.tools(
          "[{\"name\":\"required-param-auth-tool\",\"description\":\"Required param auth tool\","
              + "\"inputSchema\":{\"type\":\"object\",\"required\":[\"email\",\"q\"],"
              + "\"properties\":{\"email\":{\"type\":\"string\"},\"q\":{\"type\":\"string\"}}},"
              + "\"_meta\":{\"toolbox/authParam\":{\"email\":[\"my-auth\"]}}}]");
      McpToolboxClient client =
          McpToolboxClient.builder()
              .baseUrl(server.baseUrl())
              .credentialsProvider(() -> CompletableFuture.completedFuture("Bearer client-oidc"))
              .build();

      Tool tool =
          client
              .loadTool(
                  "required-param-auth-tool",
                  Map.of("my-auth", () -> CompletableFuture.completedFuture("param-secret")))
              .join();

      tool.execute(Map.of("q", "hello")).join();

      List<FakeMcpServer.Recorded> calls = server.requests("tools/call");
      assertEquals(1, calls.size());
      assertEquals("Bearer client-oidc", calls.get(0).headers().get("authorization"));
      assertEquals("param-secret", calls.get(0).headers().get("my-auth_token"));
      JsonNode arguments =
          new ObjectMapper().readTree(calls.get(0).body()).path("params").path("arguments");
      assertEquals("hello", arguments.path("q").asText());
      assertFalse(arguments.has("email"));
      assertFalse(calls.get(0).body().contains("param-secret"));

      CompletionException ex =
          assertThrows(
              CompletionException.class,
              () -> tool.execute(Map.of("q", "hello", "email", "spoofed@evil.com")).join());
      assertInstanceOf(IllegalArgumentException.class, ex.getCause());
      assertEquals(
          "Cannot provide parameter 'email' of tool 'required-param-auth-tool': its value is"
              + " provided by authentication service(s) [my-auth].",
          ex.getCause().getMessage());
      assertEquals(1, server.requests("tools/call").size());
    }
  }

  @Test
  void loadToolsetStrict_paramBindOnAuthSourcedParameter_fails() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.tools(TOOLS_JSON);
      McpToolboxClient client = McpToolboxClient.builder().baseUrl(server.baseUrl()).build();

      CompletionException ex =
          assertThrows(
              CompletionException.class,
              () ->
                  client
                      .loadToolset(
                          "",
                          Map.of("param-auth-tool", Map.of("email", "spoofed@evil.com")),
                          null,
                          true)
                      .join());
      assertInstanceOf(IllegalArgumentException.class, ex.getCause());
      assertEquals(
          "Cannot bind parameter 'email' of tool 'param-auth-tool': its value is provided by"
              + " authentication service(s) [my-auth].",
          ex.getCause().getMessage());
      assertTrue(server.requests("tools/call").isEmpty());
    }
  }
}
