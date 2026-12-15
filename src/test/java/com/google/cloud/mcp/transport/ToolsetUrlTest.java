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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.cloud.mcp.McpToolboxClient;
import com.google.cloud.mcp.ProtocolVersion;
import com.google.cloud.mcp.testutil.FakeMcpServer;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

@Timeout(value = 10, unit = TimeUnit.SECONDS)
class ToolsetUrlTest {

  private static Stream<Arguments> encodedToolsetCases() {
    return Stream.of(
        Arguments.of("my-toolset", "/mcp/my-toolset"),
        Arguments.of("my_toolset.v2", "/mcp/my_toolset.v2"),
        Arguments.of("AZaz09", "/mcp/AZaz09"),
        Arguments.of(
            "../admin/internal?debug=true#frag", "/mcp/..%2Fadmin%2Finternal%3Fdebug=true%23frag"),
        Arguments.of("a/b", "/mcp/a%2Fb"),
        Arguments.of("a\\b", "/mcp/a%5Cb"),
        Arguments.of("a b", "/mcp/a%20b"),
        Arguments.of("a+b", "/mcp/a+b"),
        Arguments.of("100%", "/mcp/100%25"),
        Arguments.of("%2e%2e", "/mcp/%252e%252e"),
        Arguments.of("a\nb", "/mcp/a%0Ab"),
        Arguments.of("x\r\nX-Injected: 1", "/mcp/x%0D%0AX-Injected:%201"),
        Arguments.of("tööl", "/mcp/t%C3%B6%C3%B6l"),
        Arguments.of("...", "/mcp/..."),
        Arguments.of(".hidden", "/mcp/.hidden"),
        Arguments.of("a;b=c", "/mcp/a;b=c"),
        Arguments.of("//evil.example/x", "/mcp/%2F%2Fevil.example%2Fx"),
        Arguments.of(" ", "/mcp/%20"),
        Arguments.of("~tilde", "/mcp/~tilde"),
        Arguments.of("a+b:c@d=e;f,g$h&i!j'k(l)m*n", "/mcp/a+b:c@d=e;f,g$h&i!j'k(l)m*n"),
        Arguments.of(".\t.", "/mcp/.%09."),
        Arguments.of("\t..", "/mcp/%09.."),
        Arguments.of("..\n", "/mcp/..%0A"),
        Arguments.of(".. ", "/mcp/..%20"),
        Arguments.of("..\u0000\u001f\u007f", "/mcp/..%00%1F%7F"),
        Arguments.of("..\\admin", "/mcp/..%5Cadmin"),
        Arguments.of("a b?c=d#e", "/mcp/a%20b%3Fc=d%23e"),
        Arguments.of("a\"b", "/mcp/a%22b"),
        Arguments.of("a<b>", "/mcp/a%3Cb%3E"),
        Arguments.of("a{b}", "/mcp/a%7Bb%7D"),
        Arguments.of("a|b", "/mcp/a%7Cb"),
        Arguments.of("a^b", "/mcp/a%5Eb"),
        Arguments.of("a`b", "/mcp/a%60b"),
        Arguments.of("a[b]", "/mcp/a%5Bb%5D"),
        Arguments.of("a\u00A0b", "/mcp/a%C2%A0b"),
        Arguments.of("工具", "/mcp/%E5%B7%A5%E5%85%B7"),
        Arguments.of("café", "/mcp/caf%C3%A9"),
        Arguments.of("\uD83D\uDE80", "/mcp/%F0%9F%9A%80"));
  }

  @ParameterizedTest
  @MethodSource("encodedToolsetCases")
  void toolsetName_isSentAsOneEscapedPathSegment(String toolsetName, String expectedTarget)
      throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      HttpMcpTransport transport = new HttpMcpTransport(server.baseUrl() + "/mcp");
      transport.listTools(toolsetName, Map.of()).join();

      List<FakeMcpServer.Recorded> initReqs = server.requests("initialize");
      assertEquals(1, initReqs.size());
      assertEquals("/mcp", initReqs.get(0).requestTarget());

      List<FakeMcpServer.Recorded> notifReqs = server.requests("notifications/initialized");
      assertEquals(1, notifReqs.size());
      assertEquals("/mcp", notifReqs.get(0).requestTarget());

      List<FakeMcpServer.Recorded> listReqs = server.requests("tools/list");
      assertEquals(1, listReqs.size());
      FakeMcpServer.Recorded listReq = listReqs.get(0);
      assertEquals(expectedTarget, listReq.requestTarget());
      assertFalse(
          listReq.headers().containsKey("x-injected"),
          "Header injection must not occur: " + listReq.headers());
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {".", ".."})
  void dotSegmentNames_areRejectedBeforeAnyRequest(String dotName) throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      HttpMcpTransport transport = new HttpMcpTransport(server.baseUrl() + "/mcp");
      CompletionException ex =
          assertThrows(
              CompletionException.class, () -> transport.listTools(dotName, Map.of()).join());
      IllegalArgumentException cause =
          assertInstanceOf(IllegalArgumentException.class, ex.getCause());
      assertTrue(
          cause.getMessage().contains("Invalid toolset name"),
          "Expected 'Invalid toolset name', got: " + cause.getMessage());
      assertTrue(server.requests().isEmpty(), "No network request must be sent");
    }
  }

  @ParameterizedTest
  @NullAndEmptySource
  void nullOrEmptyName_targetsBaseUrl(String toolsetName) throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      HttpMcpTransport transport = new HttpMcpTransport(server.baseUrl() + "/mcp");
      transport.listTools(toolsetName, Map.of()).join();

      List<FakeMcpServer.Recorded> listReqs = server.requests("tools/list");
      assertEquals(1, listReqs.size());
      assertEquals("/mcp", listReqs.get(0).requestTarget());
    }
  }

  @Test
  void baseUrlQuery_isPreserved() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      HttpMcpTransport transport = new HttpMcpTransport(server.baseUrl() + "/mcp?key=abc%20d&x=1");
      transport.listTools("my set/../x", Map.of()).join();
      transport.listTools("", Map.of()).join();

      assertEquals("/mcp?key=abc%20d&x=1", server.requests("initialize").get(0).requestTarget());
      List<FakeMcpServer.Recorded> listReqs = server.requests("tools/list");
      assertEquals(2, listReqs.size());
      assertEquals("/mcp/my%20set%2F..%2Fx?key=abc%20d&x=1", listReqs.get(0).requestTarget());
      assertEquals("/mcp?key=abc%20d&x=1", listReqs.get(1).requestTarget());
    }
  }

  @Test
  void baseUrlTrailingSlashWithQuery() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      HttpMcpTransport transport = new HttpMcpTransport(server.baseUrl() + "/mcp/?k=v");
      transport.listTools("x", Map.of()).join();

      List<FakeMcpServer.Recorded> listReqs = server.requests("tools/list");
      assertEquals(1, listReqs.size());
      assertEquals("/mcp/x?k=v", listReqs.get(0).requestTarget());
    }
  }

  @Test
  void baseUrlWithoutPath() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      HttpMcpTransport transport = new HttpMcpTransport(server.baseUrl());
      transport.listTools("x", Map.of()).join();

      List<FakeMcpServer.Recorded> listReqs = server.requests("tools/list");
      assertEquals(1, listReqs.size());
      assertEquals("/x", listReqs.get(0).requestTarget());
    }
  }

  @Test
  void baseUrlWithoutHost_isRejected() {
    CompletionException ex =
        assertThrows(
            CompletionException.class,
            () -> new HttpMcpTransport("localhost:8080").listTools("x", Map.of()).join());
    IllegalArgumentException cause =
        assertInstanceOf(IllegalArgumentException.class, ex.getCause());
    assertTrue(
        cause.getMessage().contains("Base URL must include a host"),
        "Expected 'Base URL must include a host', got: " + cause.getMessage());
  }

  @Test
  void viaClientApi() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      String base = server.baseUrl() + "/mcp";
      McpToolboxClient client = McpToolboxClient.builder().baseUrl(base).build();
      String name = "../admin/internal?debug=true#frag";
      client.loadToolset(name).join();
      client.loadToolset(name, null, null, false).join();

      List<FakeMcpServer.Recorded> listReqs = server.requests("tools/list");
      assertEquals(2, listReqs.size());
      assertEquals(
          "/mcp/..%2Fadmin%2Finternal%3Fdebug=true%23frag", listReqs.get(0).requestTarget());
      assertEquals(
          "/mcp/..%2Fadmin%2Finternal%3Fdebug=true%23frag", listReqs.get(1).requestTarget());
    }
  }

  @Test
  void dotSegmentNamesViaClientApi_areRejectedBeforeAnyRequest() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      McpToolboxClient client =
          McpToolboxClient.builder().baseUrl(server.baseUrl() + "/mcp").build();

      CompletionException ex1 =
          assertThrows(CompletionException.class, () -> client.loadToolset("..").join());
      IllegalArgumentException cause1 =
          assertInstanceOf(IllegalArgumentException.class, ex1.getCause());
      assertTrue(
          cause1.getMessage().contains("Invalid toolset name"),
          "Expected 'Invalid toolset name', got: " + cause1.getMessage());

      CompletionException ex2 =
          assertThrows(
              CompletionException.class, () -> client.loadToolset(".", null, null, false).join());
      IllegalArgumentException cause2 =
          assertInstanceOf(IllegalArgumentException.class, ex2.getCause());
      assertTrue(
          cause2.getMessage().contains("Invalid toolset name"),
          "Expected 'Invalid toolset name', got: " + cause2.getMessage());

      assertTrue(server.requests().isEmpty(), "No network request must be sent");
    }
  }

  @Test
  void baseUrlQueryTrailingSlash_isPreservedThroughTransportAndClient() throws Exception {
    String query = "?next=https://app.example/";
    try (FakeMcpServer server = new FakeMcpServer()) {
      String base = server.baseUrl() + "/mcp" + query;
      HttpMcpTransport transport = new HttpMcpTransport(base);
      transport.listTools("ts", Map.of()).join();

      assertEquals("/mcp" + query, server.requests("initialize").get(0).requestTarget());
      assertEquals("/mcp/ts" + query, server.requests("tools/list").get(0).requestTarget());
    }

    try (FakeMcpServer server = new FakeMcpServer()) {
      String base = server.baseUrl() + "/mcp" + query;
      McpToolboxClient client = McpToolboxClient.builder().baseUrl(base).build();
      client.loadToolset("ts").join();

      assertEquals("/mcp" + query, server.requests("initialize").get(0).requestTarget());
      assertEquals("/mcp/ts" + query, server.requests("tools/list").get(0).requestTarget());
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"\uD800", ".\uD800."})
  void invalidUtf16SurrogateNames_areRejectedBeforeAnyRequest(String badName) throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      HttpMcpTransport transport = new HttpMcpTransport(server.baseUrl() + "/mcp");
      CompletionException ex =
          assertThrows(
              CompletionException.class, () -> transport.listTools(badName, Map.of()).join());
      IllegalArgumentException cause =
          assertInstanceOf(IllegalArgumentException.class, ex.getCause());
      assertTrue(
          cause.getMessage().contains("Invalid toolset name"),
          "Expected 'Invalid toolset name', got: " + cause.getMessage());
      assertTrue(server.requests().isEmpty(), "No network request must be sent");
    }
  }

  @Test
  void baseUrlWithMatrixParameters_isPreserved() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      HttpMcpTransport transport = new HttpMcpTransport(server.baseUrl() + "/base;v=1/mcp/");
      transport.listTools("my_toolset", Map.of()).join();

      List<FakeMcpServer.Recorded> listReqs = server.requests("tools/list");
      assertEquals(1, listReqs.size());
      assertEquals("/base;v=1/mcp/my_toolset", listReqs.get(0).requestTarget());
    }
  }

  @Test
  void baseUrlWithPercentEncodedPathSegment_isPreserved() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      HttpMcpTransport transport = new HttpMcpTransport(server.baseUrl() + "/my%20mcp");
      transport.listTools("x", Map.of()).join();

      List<FakeMcpServer.Recorded> listReqs = server.requests("tools/list");
      assertEquals(1, listReqs.size());
      assertEquals("/my%20mcp/x", listReqs.get(0).requestTarget());
    }
  }

  @Test
  void baseUrlWithEmptyAuthority_isRejected() {
    CompletionException ex =
        assertThrows(
            CompletionException.class,
            () -> new HttpMcpTransport("http:///mcp").listTools("x", Map.of()).join());
    IllegalArgumentException cause =
        assertInstanceOf(IllegalArgumentException.class, ex.getCause());
    assertTrue(
        cause.getMessage().contains("Base URL must include a host"),
        "Expected 'Base URL must include a host', got: " + cause.getMessage());
  }

  @ParameterizedTest
  @NullAndEmptySource
  void baseUrlWithEmptyAuthorityAndEmptyToolsetName_isRejected(String toolsetName) {
    CompletionException ex =
        assertThrows(
            CompletionException.class,
            () -> new HttpMcpTransport("http:///mcp").listTools(toolsetName, Map.of()).join());
    IllegalArgumentException cause =
        assertInstanceOf(IllegalArgumentException.class, ex.getCause());
    assertTrue(
        cause.getMessage().contains("Base URL must include a host"),
        "Expected 'Base URL must include a host', got: " + cause.getMessage());
  }

  @Test
  void toolsCall_keepsBaseTarget() throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      McpToolboxClient client =
          McpToolboxClient.builder().baseUrl(server.baseUrl() + "/mcp/?k=v").build();
      client.invokeTool("t", Map.of()).join();

      List<FakeMcpServer.Recorded> calls = server.requests("tools/call");
      assertEquals(1, calls.size());
      assertEquals("/mcp/?k=v", calls.get(0).requestTarget());
    }

    try (FakeMcpServer server = new FakeMcpServer()) {
      McpToolboxClient client =
          McpToolboxClient.builder()
              .baseUrl(server.baseUrl() + "/mcp?next=https://app.example/")
              .build();
      client.invokeTool("t", Map.of()).join();

      List<FakeMcpServer.Recorded> calls = server.requests("tools/call");
      assertEquals(1, calls.size());
      assertEquals("/mcp?next=https://app.example/", calls.get(0).requestTarget());
    }
  }

  @ParameterizedTest
  @EnumSource(ProtocolVersion.class)
  void namedToolset_targetsToolsetSegmentAcrossProtocolVersions(ProtocolVersion version)
      throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      McpToolboxClient client =
          McpToolboxClient.builder()
              .baseUrl(server.baseUrl() + "/mcp")
              .protocolVersion(version)
              .build();
      client.loadToolset("retail-tools").join();

      List<FakeMcpServer.Recorded> listReqs = server.requests("tools/list");
      assertEquals(1, listReqs.size());
      assertEquals("/mcp/retail-tools", listReqs.get(0).requestTarget());
    }
  }
}
