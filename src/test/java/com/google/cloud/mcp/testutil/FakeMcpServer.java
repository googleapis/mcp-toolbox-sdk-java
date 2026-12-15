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

package com.google.cloud.mcp.testutil;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** Lightweight loopback HTTP MCP server for unit and integration tests. */
public final class FakeMcpServer implements AutoCloseable {

  /** Recorded incoming HTTP request. */
  public record Recorded(
      String method, String requestTarget, Map<String, String> headers, String body) {}

  /** Custom HTTP reply override for a JSON-RPC method. */
  public record Reply(int status, Map<String, String> headers, String body) {}

  private final HttpServer server;
  private final int port;
  private final ObjectMapper objectMapper = new ObjectMapper();
  private final List<Recorded> requests = Collections.synchronizedList(new ArrayList<>());
  private final Map<String, Reply> replies = new ConcurrentHashMap<>();
  private final List<Map.Entry<String, String>> extraResponseHeaders = new CopyOnWriteArrayList<>();
  private volatile String toolsJsonArray = "[]";

  /**
   * Starts a FakeMcpServer bound to the loopback address on an ephemeral port.
   *
   * @throws IOException if the HTTP server cannot be created.
   */
  public FakeMcpServer() throws IOException {
    this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    this.port = server.getAddress().getPort();
    this.server.createContext("/", this::handle);
    this.server.start();
  }

  /** Returns the base URL of the running server. */
  public String baseUrl() {
    return "http://127.0.0.1:" + port;
  }

  /** Returns a snapshot of all recorded requests in arrival order. */
  public List<Recorded> requests() {
    synchronized (requests) {
      return List.copyOf(requests);
    }
  }

  /** Returns a snapshot of recorded requests matching the given JSON-RPC method. */
  public List<Recorded> requests(String method) {
    synchronized (requests) {
      return requests.stream().filter(r -> Objects.equals(r.method(), method)).toList();
    }
  }

  /** Overrides the response for the specified JSON-RPC method. */
  public void reply(String method, Reply reply) {
    replies.put(method, reply);
  }

  /** Sets the JSON array string returned in the {@code tools/list} result. */
  public void tools(String jsonArray) {
    this.toolsJsonArray = jsonArray;
  }

  /** Adds a response header included on every response. */
  public void extraResponseHeader(String name, String value) {
    extraResponseHeaders.add(new AbstractMap.SimpleImmutableEntry<>(name, value));
  }

  @Override
  public void close() {
    server.stop(0);
  }

  private void handle(HttpExchange exchange) throws IOException {
    byte[] rawBody = exchange.getRequestBody().readAllBytes();
    String body = new String(rawBody, StandardCharsets.UTF_8);
    String requestTarget = exchange.getRequestURI().toString();

    Map<String, String> headers = new LinkedHashMap<>();
    for (Map.Entry<String, List<String>> entry : exchange.getRequestHeaders().entrySet()) {
      if (entry.getKey() != null && entry.getValue() != null && !entry.getValue().isEmpty()) {
        headers.put(entry.getKey().toLowerCase(Locale.ROOT), String.join(", ", entry.getValue()));
      }
    }

    String method = null;
    JsonNode root = null;
    try {
      if (!body.isEmpty()) {
        root = objectMapper.readTree(body);
        if (root != null && root.has("method") && root.get("method").isTextual()) {
          method = root.get("method").asText();
        }
      }
    } catch (Exception ignored) {
      // Unparsable JSON; method remains null.
    }

    requests.add(new Recorded(method, requestTarget, Collections.unmodifiableMap(headers), body));

    for (Map.Entry<String, String> extra : extraResponseHeaders) {
      exchange.getResponseHeaders().add(extra.getKey(), extra.getValue());
    }

    Reply override = method != null ? replies.get(method) : null;
    if (override != null) {
      sendReply(exchange, override.status(), override.headers(), override.body());
      return;
    }

    String idJson = "null";
    if (root != null && root.has("id")) {
      idJson = objectMapper.writeValueAsString(root.get("id"));
    }

    if ("initialize".equals(method)) {
      String protocolVersion = "2025-11-25";
      if (root != null && root.has("params") && root.get("params").has("protocolVersion")) {
        protocolVersion = root.get("params").get("protocolVersion").asText();
      }
      String versionJson = objectMapper.writeValueAsString(protocolVersion);
      String respBody =
          "{\"jsonrpc\":\"2.0\",\"id\":"
              + idJson
              + ",\"result\":{\"protocolVersion\":"
              + versionJson
              + ",\"capabilities\":{\"tools\":{}},"
              + "\"serverInfo\":{\"name\":\"fake\",\"version\":\"1\"}}}";
      sendReply(
          exchange,
          200,
          Map.of("Content-Type", "application/json", "Mcp-Session-Id", "test-session"),
          respBody);
    } else if ("notifications/initialized".equals(method)) {
      sendReply(exchange, 202, Map.of(), null);
    } else if ("tools/list".equals(method)) {
      String respBody =
          "{\"jsonrpc\":\"2.0\",\"id\":"
              + idJson
              + ",\"result\":{\"tools\":"
              + toolsJsonArray
              + "}}";
      sendReply(exchange, 200, Map.of("Content-Type", "application/json"), respBody);
    } else if ("tools/call".equals(method)) {
      String respBody =
          "{\"jsonrpc\":\"2.0\",\"id\":"
              + idJson
              + ",\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"ok\"}]}}";
      sendReply(exchange, 200, Map.of("Content-Type", "application/json"), respBody);
    } else {
      sendReply(exchange, 404, Map.of(), null);
    }
  }

  private static void sendReply(
      HttpExchange exchange, int status, Map<String, String> headers, String body)
      throws IOException {
    if (headers != null) {
      for (Map.Entry<String, String> entry : headers.entrySet()) {
        exchange.getResponseHeaders().set(entry.getKey(), entry.getValue());
      }
    }
    if (body == null || body.isEmpty()) {
      exchange.sendResponseHeaders(status, -1);
      exchange.close();
    } else {
      byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
      exchange.sendResponseHeaders(status, bytes.length);
      try (OutputStream os = exchange.getResponseBody()) {
        os.write(bytes);
      }
    }
  }
}
