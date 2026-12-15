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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.cloud.mcp.McpToolboxClient;
import com.google.cloud.mcp.ProtocolVersion;
import com.google.cloud.mcp.exception.McpException;
import com.google.cloud.mcp.testutil.FakeMcpServer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

@Timeout(value = 10, unit = TimeUnit.SECONDS)
class InitializedNotificationStatusTest {

  private static Stream<Arguments> failingStatuses() {
    List<Arguments> args = new ArrayList<>();
    for (ProtocolVersion version : ProtocolVersion.values()) {
      for (int status : List.of(400, 401, 403, 404, 500, 503)) {
        args.add(Arguments.of(version, status));
      }
    }
    return args.stream();
  }

  private static Stream<Arguments> succeedingStatuses() {
    List<Arguments> args = new ArrayList<>();
    for (ProtocolVersion version : ProtocolVersion.values()) {
      for (int status : List.of(200, 201, 202, 204, 299)) {
        args.add(Arguments.of(version, status));
      }
    }
    return args.stream();
  }

  @ParameterizedTest
  @MethodSource("failingStatuses")
  void non2xxNotificationResponse_failsInitialization(ProtocolVersion version, int status)
      throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.reply(
          "notifications/initialized", new FakeMcpServer.Reply(status, Map.of(), "denied"));
      McpToolboxClient client =
          McpToolboxClient.builder().baseUrl(server.baseUrl()).protocolVersion(version).build();

      CompletionException ex =
          assertThrows(CompletionException.class, () -> client.loadToolset().join());

      McpException cause = assertInstanceOf(McpException.class, ex.getCause());
      assertTrue(
          cause.getMessage().contains("Initialized notification failed: " + status),
          "Expected 'Initialized notification failed: " + status + "', got: " + cause.getMessage());
      assertEquals(
          List.of("initialize", "notifications/initialized"),
          server.requests().stream().map(FakeMcpServer.Recorded::method).toList());
    }
  }

  @ParameterizedTest
  @MethodSource("succeedingStatuses")
  void twoXxNotificationResponse_succeeds(ProtocolVersion version, int status) throws Exception {
    try (FakeMcpServer server = new FakeMcpServer()) {
      server.reply("notifications/initialized", new FakeMcpServer.Reply(status, Map.of(), ""));
      McpToolboxClient client =
          McpToolboxClient.builder().baseUrl(server.baseUrl()).protocolVersion(version).build();

      client.loadToolset().join();
      assertEquals(
          List.of("initialize", "notifications/initialized", "tools/list"),
          server.requests().stream().map(FakeMcpServer.Recorded::method).toList());
    }
  }
}
