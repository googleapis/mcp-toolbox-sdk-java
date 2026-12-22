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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.cloud.mcp.McpToolboxClient;
import com.google.cloud.mcp.testutil.FakeMcpServer;
import com.google.cloud.mcp.tool.Tool;
import com.google.cloud.mcp.tool.ToolDefinition;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(10)
class ToolAuthParameterOverHttpTest {

  private static final String TOOL_NAME = "required-param-auth-tool";

  private static final String SINGLE_SERVICE_TOOLS_JSON =
      "[{\"name\":\"required-param-auth-tool\",\"description\":\"Required param auth tool\","
          + "\"inputSchema\":{\"type\":\"object\",\"required\":[\"email\",\"q\"],"
          + "\"properties\":{\"email\":{\"type\":\"string\"},\"q\":{\"type\":\"string\"}}},"
          + "\"_meta\":{\"toolbox/authParam\":{\"email\":[\"my-auth\"]}}}]";

  private static String headerIgnoreCase(Map<String, String> headers, String target) {
    for (Map.Entry<String, String> entry : headers.entrySet()) {
      if (entry.getKey().equalsIgnoreCase(target)) {
        return entry.getValue();
      }
    }
    return null;
  }

  @Test
  void loadTool_hidesAuthParameter_whileListToolsReturnsRawManifest() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.tools(SINGLE_SERVICE_TOOLS_JSON);
      McpToolboxClient client = McpToolboxClient.builder().baseUrl(server.baseUrl()).build();

      Tool tool = client.loadTool(TOOL_NAME).join();
      assertEquals(
          List.of("q"),
          tool.definition().parameters().stream().map(ToolDefinition.Parameter::name).toList());

      Map<String, ToolDefinition> rawDefs = client.listTools().join();
      ToolDefinition.Parameter rawEmail =
          rawDefs.get(TOOL_NAME).parameters().stream()
              .filter(p -> "email".equals(p.name()))
              .findFirst()
              .orElse(null);
      assertNotNull(rawEmail);
      assertEquals(List.of("my-auth"), rawEmail.authSources());
    }
  }

  @Test
  void loadToolsetWithBindings_hidesAuthParameter() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.tools(SINGLE_SERVICE_TOOLS_JSON);
      McpToolboxClient client = McpToolboxClient.builder().baseUrl(server.baseUrl()).build();

      Map<String, Tool> tools = client.loadToolset("", Map.of(), Map.of(), false).join();
      assertEquals(
          List.of("q"),
          tools.get(TOOL_NAME).definition().parameters().stream()
              .map(ToolDefinition.Parameter::name)
              .toList());
    }
  }

  @Test
  void nullForAuthParameter_isRejectedWithoutToolsCallRequest() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.tools(SINGLE_SERVICE_TOOLS_JSON);
      McpToolboxClient client = McpToolboxClient.builder().baseUrl(server.baseUrl()).build();
      AtomicInteger getterCalls = new AtomicInteger();
      Tool tool =
          client
              .loadTool(
                  TOOL_NAME,
                  Map.of(
                      "my-auth",
                      () -> {
                        getterCalls.incrementAndGet();
                        return CompletableFuture.completedFuture("param-secret");
                      }))
              .join();

      Map<String, Object> args = new HashMap<>();
      args.put("q", "hello");
      args.put("email", null);

      CompletionException ex =
          assertThrows(CompletionException.class, () -> tool.execute(args).join());
      IllegalArgumentException cause =
          assertInstanceOf(IllegalArgumentException.class, ex.getCause());
      assertEquals(
          "Cannot provide parameter 'email' of tool '"
              + TOOL_NAME
              + "': its value is provided by authentication service(s) [my-auth].",
          cause.getMessage());
      assertTrue(server.requests("tools/call").isEmpty());
      assertEquals(0, getterCalls.get());
    }
  }

  @Test
  void parametersSharingOneService_overHttp() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.tools(
          "[{\"name\":\"shared-param-auth-tool\",\"description\":\"Shared param auth tool\","
              + "\"inputSchema\":{\"type\":\"object\",\"required\":[\"email\",\"uid\",\"q\"],"
              + "\"properties\":{\"email\":{\"type\":\"string\"},\"uid\":{\"type\":\"string\"},"
              + "\"q\":{\"type\":\"string\"}}},"
              + "\"_meta\":{\"toolbox/authParam\":{\"email\":[\"my-auth\"],"
              + "\"uid\":[\"my-auth\"]}}}]");
      McpToolboxClient client = McpToolboxClient.builder().baseUrl(server.baseUrl()).build();

      client
          .loadTool(
              "shared-param-auth-tool",
              Map.of("my-auth", () -> CompletableFuture.completedFuture("param-secret")))
          .join()
          .execute(Map.of("q", "hello"))
          .join();

      List<FakeMcpServer.Recorded> calls = server.requests("tools/call");
      assertEquals(1, calls.size());
      ObjectMapper mapper = new ObjectMapper();
      JsonNode arguments = mapper.readTree(calls.get(0).body()).path("params").path("arguments");
      assertEquals(mapper.readTree("{\"q\":\"hello\"}"), arguments);
      assertEquals("param-secret", headerIgnoreCase(calls.get(0).headers(), "my-auth_token"));
      assertFalse(calls.get(0).body().contains("param-secret"));
    }
  }

  @Test
  void parameterWithTwoServices_bothGettersRegistered_overHttp() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.tools(
          "[{\"name\":\"two-svc-param-tool\",\"description\":\"Two service param tool\","
              + "\"inputSchema\":{\"type\":\"object\","
              + "\"properties\":{\"email\":{\"type\":\"string\"}}},"
              + "\"_meta\":{\"toolbox/authParam\":{\"email\":[\"svc-a\",\"svc-b\"]}}}]");
      McpToolboxClient client = McpToolboxClient.builder().baseUrl(server.baseUrl()).build();

      client
          .loadTool(
              "two-svc-param-tool",
              Map.of(
                  "svc-a", () -> CompletableFuture.completedFuture("tok-a"),
                  "svc-b", () -> CompletableFuture.completedFuture("tok-b")))
          .join()
          .execute(Map.of())
          .join();

      List<FakeMcpServer.Recorded> calls = server.requests("tools/call");
      assertEquals(1, calls.size());
      JsonNode arguments =
          new ObjectMapper().readTree(calls.get(0).body()).path("params").path("arguments");
      assertTrue(arguments.isObject());
      assertTrue(arguments.isEmpty());
      assertEquals("tok-a", headerIgnoreCase(calls.get(0).headers(), "svc-a_token"));
      assertEquals("tok-b", headerIgnoreCase(calls.get(0).headers(), "svc-b_token"));
    }
  }

  @Test
  void loadToolsetOverloadsReturningDefinitions_keepAuthParameters() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.tools(SINGLE_SERVICE_TOOLS_JSON);
      McpToolboxClient client = McpToolboxClient.builder().baseUrl(server.baseUrl()).build();

      for (Map<String, ToolDefinition> defs :
          List.of(client.loadToolset().join(), client.loadToolset("my-toolset").join())) {
        ToolDefinition.Parameter email =
            defs.get(TOOL_NAME).parameters().stream()
                .filter(p -> "email".equals(p.name()))
                .findFirst()
                .orElse(null);
        assertNotNull(email);
        assertEquals(List.of("my-auth"), email.authSources());
      }
    }
  }

  @Test
  void rejectedCallOnFreshClient_sendsNoHttpRequestAtAll() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      McpToolboxClient client = McpToolboxClient.builder().baseUrl(server.baseUrl()).build();
      ToolDefinition def =
          new ToolDefinition(
              "d",
              List.of(
                  new ToolDefinition.Parameter("q", "string", true, "q", List.of()),
                  new ToolDefinition.Parameter(
                      "email", "string", true, "email", List.of("my-auth"))),
              List.of());
      Tool tool =
          new Tool(TOOL_NAME, def, client)
              .addAuthTokenGetter("my-auth", () -> CompletableFuture.completedFuture("secret"));

      Map<String, Object> args = new HashMap<>();
      args.put("q", "hello");
      args.put("email", null);

      CompletionException ex =
          assertThrows(CompletionException.class, () -> tool.execute(args).join());
      IllegalArgumentException cause =
          assertInstanceOf(IllegalArgumentException.class, ex.getCause());
      assertEquals(
          "Cannot provide parameter 'email' of tool '"
              + TOOL_NAME
              + "': its value is provided by authentication service(s) [my-auth].",
          cause.getMessage());
      assertTrue(server.requests().isEmpty());
    }
  }

  @Test
  void parameterWithEmptyAuthSourcesOverHttp_isAnOrdinaryParameter() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.tools(
          "[{\"name\":\"empty-auth-param-tool\",\"description\":\"Empty auth sources\","
              + "\"inputSchema\":{\"type\":\"object\",\"required\":[\"q\"],"
              + "\"properties\":{\"q\":{\"type\":\"string\"},\"email\":{\"type\":\"string\"}}},"
              + "\"_meta\":{\"toolbox/authParam\":{\"email\":[]}}}]");
      McpToolboxClient client = McpToolboxClient.builder().baseUrl(server.baseUrl()).build();

      Tool tool = client.loadTool("empty-auth-param-tool").join();
      List<String> paramNames =
          tool.definition().parameters().stream().map(ToolDefinition.Parameter::name).toList();
      assertTrue(paramNames.contains("email"));

      tool.execute(Map.of("q", "hello", "email", "e@x")).join();

      List<FakeMcpServer.Recorded> calls = server.requests("tools/call");
      assertEquals(1, calls.size());
      ObjectMapper mapper = new ObjectMapper();
      JsonNode arguments = mapper.readTree(calls.get(0).body()).path("params").path("arguments");
      assertEquals(mapper.readTree("{\"q\":\"hello\",\"email\":\"e@x\"}"), arguments);
    }
  }

  @Test
  void failingGetterOnFreshClient_sendsNoHttpRequestAtAll() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      McpToolboxClient client = McpToolboxClient.builder().baseUrl(server.baseUrl()).build();
      ToolDefinition def =
          new ToolDefinition(
              "d",
              List.of(
                  new ToolDefinition.Parameter("q", "string", true, "q", List.of()),
                  new ToolDefinition.Parameter(
                      "email", "string", true, "email", List.of("my-auth"))),
              List.of());
      Tool tool =
          new Tool(TOOL_NAME, def, client)
              .addAuthTokenGetter(
                  "my-auth",
                  () -> CompletableFuture.failedFuture(new IllegalStateException("boom")));

      CompletionException ex =
          assertThrows(CompletionException.class, () -> tool.execute(Map.of("q", "hello")).join());
      IllegalStateException cause = assertInstanceOf(IllegalStateException.class, ex.getCause());
      assertEquals("boom", cause.getMessage());
      assertTrue(server.requests().isEmpty());
    }
  }

  @Test
  void registeredGetterWithBlankToken_sendsTokenHeader() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.tools(
          "[{\"name\":\"svc-invoke-tool\",\"description\":\"Svc invoke tool\","
              + "\"inputSchema\":{\"type\":\"object\",\"properties\":{}},"
              + "\"_meta\":{\"toolbox/authInvoke\":[\"svc\"]}}]");
      McpToolboxClient client = McpToolboxClient.builder().baseUrl(server.baseUrl()).build();

      client
          .loadTool("svc-invoke-tool", Map.of("svc", () -> CompletableFuture.completedFuture(" ")))
          .join()
          .execute(Map.of())
          .join();

      List<FakeMcpServer.Recorded> calls = server.requests("tools/call");
      assertEquals(1, calls.size());
      String tokenHeader = headerIgnoreCase(calls.get(0).headers(), "svc_token");
      assertNotNull(tokenHeader);
      assertTrue(tokenHeader.isBlank());
    }
  }

  @Test
  void registeredGetterWithNullToken_sendsNoTokenHeader() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.tools(
          "[{\"name\":\"svc-invoke-tool\",\"description\":\"Svc invoke tool\","
              + "\"inputSchema\":{\"type\":\"object\",\"properties\":{}},"
              + "\"_meta\":{\"toolbox/authInvoke\":[\"svc\"]}}]");
      McpToolboxClient client = McpToolboxClient.builder().baseUrl(server.baseUrl()).build();

      client
          .loadTool("svc-invoke-tool", Map.of("svc", () -> CompletableFuture.completedFuture(null)))
          .join()
          .execute(Map.of())
          .join();

      List<FakeMcpServer.Recorded> calls = server.requests("tools/call");
      assertEquals(1, calls.size());
      assertNull(headerIgnoreCase(calls.get(0).headers(), "svc_token"));
    }
  }
}
