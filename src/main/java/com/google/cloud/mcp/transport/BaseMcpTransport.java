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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.cloud.mcp.ProtocolVersion;
import com.google.cloud.mcp.auth.CredentialsProvider;
import com.google.cloud.mcp.exception.McpException;
import com.google.cloud.mcp.tool.ToolDefinition;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

public abstract class BaseMcpTransport implements Transport {

  protected static final Logger logger = Logger.getLogger(BaseMcpTransport.class.getName());
  protected static final String HTTP_WARNING =
      "This connection is using HTTP. To prevent credential exposure, please ensure all"
          + " communication is sent over HTTPS.";

  protected final String baseUrl;
  protected final Map<String, String> clientHeaders;
  protected final CredentialsProvider credentialsProvider;
  protected final HttpClient httpClient;
  protected final ObjectMapper objectMapper;
  protected final ProtocolVersion preferredProtocolVersion;
  protected final Object initLock = new Object();
  protected CompletableFuture<Void> initFuture;

  protected BaseMcpTransport(
      final String baseUrl,
      final Map<String, String> clientHeaders,
      final CredentialsProvider credentialsProvider,
      final ProtocolVersion preferredProtocolVersion,
      final HttpClient httpClient,
      final java.util.concurrent.Executor executor) {
    if (baseUrl == null || baseUrl.isEmpty()) {
      throw new IllegalArgumentException("Base URL must be provided");
    }
    this.baseUrl =
        (baseUrl.endsWith("/") && baseUrl.indexOf('?') < 0)
            ? baseUrl.substring(0, baseUrl.length() - 1)
            : baseUrl;
    this.clientHeaders =
        clientHeaders != null
            ? java.util.Collections.unmodifiableMap(new java.util.HashMap<>(clientHeaders))
            : java.util.Collections.emptyMap();
    this.credentialsProvider = credentialsProvider;
    this.preferredProtocolVersion =
        preferredProtocolVersion != null
            ? preferredProtocolVersion
            : ProtocolVersion.VERSION_2025_11_25;
    if (httpClient != null) {
      this.httpClient = withoutRedirects(httpClient);
    } else {
      HttpClient.Builder builder =
          HttpClient.newBuilder()
              .followRedirects(HttpClient.Redirect.NEVER)
              .connectTimeout(Duration.ofSeconds(10));
      if (executor != null) {
        builder.executor(executor);
      }
      this.httpClient = builder.build();
    }
    this.objectMapper = new ObjectMapper();
  }

  private static HttpClient withoutRedirects(final HttpClient client) {
    HttpClient.Redirect policy = client.followRedirects();
    if (policy == HttpClient.Redirect.NEVER) {
      return client;
    }
    if (policy == null) {
      throw new IllegalArgumentException(
          "Custom HttpClient must report a redirect policy (followRedirects() returned null)");
    }
    HttpClient.Builder builder =
        HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .version(client.version())
            .sslContext(client.sslContext())
            .sslParameters(client.sslParameters());
    client.cookieHandler().ifPresent(builder::cookieHandler);
    client.connectTimeout().ifPresent(builder::connectTimeout);
    client.proxy().ifPresent(builder::proxy);
    client.authenticator().ifPresent(builder::authenticator);
    client.executor().ifPresent(builder::executor);
    return builder.build();
  }

  @Override
  public final String getBaseUrl() {
    return this.baseUrl;
  }

  final CompletableFuture<Map<String, String>> mergeHeaders(
      final Map<String, String> extraMetadata) {
    CompletableFuture<String> authFuture =
        this.credentialsProvider != null
            ? this.credentialsProvider.getAuthorizationHeader()
            : CompletableFuture.completedFuture(null);

    return authFuture.thenApply(
        providerAuth -> {
          Map<String, String> merged = new HashMap<>();

          // 1. Find dynamic or static Authorization header
          String finalAuthHeader = null;

          // A. Check extraMetadata first
          if (extraMetadata != null) {
            String authKeyInExtra =
                extraMetadata.keySet().stream()
                    .filter(k -> "Authorization".equalsIgnoreCase(k))
                    .findFirst()
                    .orElse(null);
            if (authKeyInExtra != null) {
              finalAuthHeader = extraMetadata.get(authKeyInExtra);
            }
          }

          // B. If not in extraMetadata, check credentialsProvider
          if (finalAuthHeader == null) {
            finalAuthHeader = providerAuth;
          }

          // C. If still null, check clientHeaders
          if (finalAuthHeader == null) {
            for (Map.Entry<String, String> entry : this.clientHeaders.entrySet()) {
              if ("Authorization".equalsIgnoreCase(entry.getKey())) {
                finalAuthHeader = entry.getValue();
                break;
              }
            }
          }

          // 2. Put all client-level headers except Authorization
          this.clientHeaders.forEach(
              (k, v) -> {
                if (!"Authorization".equalsIgnoreCase(k)) {
                  merged.put(k, v);
                }
              });

          // 3. Put all extra/call-level metadata except Authorization
          if (extraMetadata != null) {
            extraMetadata.forEach(
                (k, v) -> {
                  if (!"Authorization".equalsIgnoreCase(k)) {
                    merged.put(k, v);
                  }
                });
          }

          // 4. Put the final Authorization header if found
          if (finalAuthHeader != null) {
            merged.put("Authorization", finalAuthHeader);
          }

          return merged;
        });
  }

  final CompletableFuture<Void> ensureInitialized(final Map<String, String> extraMetadata) {
    synchronized (initLock) {
      if (initFuture == null) {
        Map<String, String> handshakeMetadata = new HashMap<>();
        if (extraMetadata != null) {
          String authKey =
              extraMetadata.keySet().stream()
                  .filter(k -> "Authorization".equalsIgnoreCase(k))
                  .findFirst()
                  .orElse(null);
          if (authKey != null) {
            handshakeMetadata.put("Authorization", extraMetadata.get(authKey));
          }
        }
        initFuture =
            mergeHeaders(handshakeMetadata)
                .thenCompose(
                    handshakeHeaders -> {
                      String authHeader = handshakeHeaders.get("Authorization");
                      return performInitialization(authHeader, handshakeHeaders);
                    });
      }
      return initFuture;
    }
  }

  /**
   * Rejects HTTP 3xx redirect responses to prevent unintended credential leakage or redirect
   * attacks.
   *
   * @param response The HTTP response to check.
   * @throws McpException if the response has a 3xx status code.
   */
  static void rejectRedirect(final HttpResponse<?> response) {
    int status = response.statusCode();
    if (status >= 300 && status < 400) {
      String location =
          response
              .headers()
              .firstValue("Location")
              .filter(value -> !value.isEmpty())
              .map(value -> " to " + value)
              .orElse("");
      throw new McpException(
          "Toolbox server responded with HTTP "
              + status
              + " redirect"
              + location
              + "; automatic redirects are disabled for security. Configure the client with the"
              + " final server URL.");
    }
  }

  /**
   * Validates the HTTP response to {@code notifications/initialized}, rejecting 3xx redirects and
   * any non-2xx status code.
   *
   * @param response The HTTP response returned for the initialized notification.
   * @throws McpException if the response is a redirect or has a non-2xx status code.
   */
  static void checkInitializedNotification(final HttpResponse<String> response) {
    rejectRedirect(response);
    int status = response.statusCode();
    if (status / 100 != 2) {
      throw new McpException("Initialized notification failed: " + status + " " + response.body());
    }
  }

  protected abstract CompletableFuture<Void> performInitialization(
      final String authHeader, final Map<String, String> handshakeHeaders);

  protected abstract void applyProtocolHeaders(final HttpRequest.Builder builder);

  private URI toolsetUri(final String toolsetName) {
    if (toolsetName == null || toolsetName.isEmpty()) {
      return URI.create(baseUrl);
    }
    if (".".equals(toolsetName) || "..".equals(toolsetName)) {
      throw new IllegalArgumentException(
          "Invalid toolset name '" + toolsetName + "'. Toolset names must not be '.' or '..'.");
    }
    URI base = URI.create(baseUrl);
    if (base.getRawAuthority() == null) {
      throw new IllegalArgumentException("Base URL must include a host: " + baseUrl);
    }
    String path = base.getRawPath();
    if (path.endsWith("/")) {
      path = path.substring(0, path.length() - 1);
    }
    String segment = encodeToolsetName(toolsetName);
    String query = base.getRawQuery() != null ? "?" + base.getRawQuery() : "";
    return URI.create(
        base.getScheme() + "://" + base.getRawAuthority() + path + "/" + segment + query);
  }

  private static final String SEGMENT_SAFE = "-._~!$&'()*+,;=:@";

  private static String encodeToolsetName(final String name) {
    final ByteBuffer utf8;
    try {
      utf8 =
          StandardCharsets.UTF_8
              .newEncoder()
              .onMalformedInput(CodingErrorAction.REPORT)
              .onUnmappableCharacter(CodingErrorAction.REPORT)
              .encode(CharBuffer.wrap(name));
    } catch (CharacterCodingException e) {
      throw new IllegalArgumentException("Invalid toolset name: not valid Unicode text", e);
    }
    StringBuilder out = new StringBuilder(utf8.remaining());
    while (utf8.hasRemaining()) {
      int c = utf8.get() & 0xFF;
      boolean safe =
          (c >= 'A' && c <= 'Z')
              || (c >= 'a' && c <= 'z')
              || (c >= '0' && c <= '9')
              || SEGMENT_SAFE.indexOf(c) >= 0;
      if (safe) {
        out.append((char) c);
      } else {
        out.append('%')
            .append(Character.toUpperCase(Character.forDigit(c >> 4, 16)))
            .append(Character.toUpperCase(Character.forDigit(c & 0xF, 16)));
      }
    }
    return out.toString();
  }

  @Override
  public final CompletableFuture<TransportManifest> listTools(
      final String toolsetName, final Map<String, String> metadata) {
    final URI uri;
    try {
      uri = toolsetUri(toolsetName);
    } catch (IllegalArgumentException e) {
      return CompletableFuture.failedFuture(e);
    }
    if (this.baseUrl.toLowerCase(java.util.Locale.ROOT).startsWith("http://")
        && !metadata.isEmpty()) {
      logger.warning(HTTP_WARNING);
    }
    return ensureInitialized(metadata)
        .thenCompose(v -> mergeHeaders(metadata))
        .thenCompose(
            mergedHeaders -> {
              try {
                JsonRpc.Request listReq = new JsonRpc.Request("tools/list", Map.of());
                String body = objectMapper.writeValueAsString(listReq);
                HttpRequest.Builder req =
                    HttpRequest.newBuilder()
                        .uri(uri)
                        .POST(HttpRequest.BodyPublishers.ofString(body));
                mergedHeaders.forEach(req::setHeader);
                applyProtocolHeaders(req);

                return httpClient
                    .sendAsync(req.build(), HttpResponse.BodyHandlers.ofString())
                    .thenApply(this::handleListToolsResponse);
              } catch (Exception e) {
                return CompletableFuture.failedFuture(e);
              }
            });
  }

  @Override
  public final CompletableFuture<TransportResponse> invokeTool(
      final String toolName,
      final Map<String, Object> arguments,
      final Map<String, String> metadata) {
    if (this.baseUrl.toLowerCase(java.util.Locale.ROOT).startsWith("http://")
        && !metadata.isEmpty()) {
      logger.warning(HTTP_WARNING);
    }
    return ensureInitialized(metadata)
        .thenCompose(v -> mergeHeaders(metadata))
        .thenCompose(
            mergedHeaders -> {
              try {
                JsonRpc.Request invokeReq =
                    new JsonRpc.Request(
                        "tools/call", new JsonRpc.CallToolParams(toolName, arguments));
                String requestBody = objectMapper.writeValueAsString(invokeReq);

                HttpRequest.Builder requestBuilder =
                    HttpRequest.newBuilder()
                        .uri(URI.create(baseUrl))
                        .POST(HttpRequest.BodyPublishers.ofString(requestBody));

                mergedHeaders.forEach(requestBuilder::setHeader);
                applyProtocolHeaders(requestBuilder);

                return httpClient
                    .sendAsync(requestBuilder.build(), HttpResponse.BodyHandlers.ofString())
                    .thenApply(
                        res -> {
                          rejectRedirect(res);
                          return new TransportResponse(res.statusCode(), res.body());
                        });
              } catch (Exception e) {
                return CompletableFuture.failedFuture(e);
              }
            });
  }

  @Override
  public void close() {
    // No-op for HttpClient in Java 11
  }

  private TransportManifest handleListToolsResponse(final HttpResponse<String> response) {
    rejectRedirect(response);
    if (response.statusCode() != 200) {
      throw new RuntimeException(
          "Failed to list tools. Status: " + response.statusCode() + " " + response.body());
    }
    try {
      JsonNode root = objectMapper.readTree(response.body());
      if (root.has("error")) {
        throw new RuntimeException("MCP Error: " + root.get("error").toString());
      }
      JsonNode result = root.get("result");
      JsonNode toolsNode = result.get("tools");

      Map<String, ToolDefinition> toolsMap = new HashMap<>();
      if (toolsNode != null && toolsNode.isArray()) {
        for (JsonNode toolNode : toolsNode) {
          String name = toolNode.get("name").asText();
          String description =
              toolNode.has("description") ? toolNode.get("description").asText() : "";

          List<String> authRequired = new ArrayList<>();
          JsonNode metaNode = toolNode.get("_meta");
          if (metaNode != null && metaNode.has("toolbox/authInvoke")) {
            JsonNode invokeAuthNode = metaNode.get("toolbox/authInvoke");
            if (invokeAuthNode != null && invokeAuthNode.isArray()) {
              for (JsonNode src : invokeAuthNode) {
                authRequired.add(src.asText());
              }
            }
          }

          List<ToolDefinition.Parameter> params = new ArrayList<>();
          JsonNode inputSchema = toolNode.get("inputSchema");
          JsonNode requiredNode = inputSchema != null ? inputSchema.get("required") : null;
          Set<String> requiredSet = new HashSet<>();
          if (requiredNode != null && requiredNode.isArray()) {
            for (JsonNode req : requiredNode) {
              requiredSet.add(req.asText());
            }
          }

          JsonNode propertiesNode = inputSchema != null ? inputSchema.get("properties") : null;
          if (propertiesNode != null && propertiesNode.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = propertiesNode.fields();
            while (fields.hasNext()) {
              Map.Entry<String, JsonNode> entry = fields.next();
              String paramName = entry.getKey();
              JsonNode propNode = entry.getValue();

              String paramType = propNode.has("type") ? propNode.get("type").asText() : "string";
              String paramDesc =
                  propNode.has("description") ? propNode.get("description").asText() : "";

              List<String> authSources = new ArrayList<>();
              if (metaNode != null && metaNode.has("toolbox/authParam")) {
                JsonNode paramAuthNode = metaNode.get("toolbox/authParam").get(paramName);
                if (paramAuthNode != null && paramAuthNode.isArray()) {
                  for (JsonNode src : paramAuthNode) {
                    authSources.add(src.asText());
                  }
                }
              }

              Object defaultValue = null;
              if (propNode.has("default")) {
                JsonNode defNode = propNode.get("default");
                defaultValue = objectMapper.treeToValue(defNode, Object.class);
              }

              params.add(
                  new ToolDefinition.Parameter(
                      paramName,
                      paramType,
                      requiredSet.contains(paramName),
                      paramDesc,
                      authSources,
                      defaultValue));
            }
          }

          Boolean readOnlyHint =
              toolNode.has("readOnlyHint") ? toolNode.get("readOnlyHint").asBoolean() : null;
          Boolean destructiveHint =
              toolNode.has("destructiveHint") ? toolNode.get("destructiveHint").asBoolean() : null;

          toolsMap.put(
              name,
              new ToolDefinition(description, params, authRequired, readOnlyHint, destructiveHint));
        }
      }
      return new TransportManifest(toolsMap);
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }
}
