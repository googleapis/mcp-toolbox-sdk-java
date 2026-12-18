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

package com.google.cloud.mcp.auth;

import com.google.cloud.mcp.tool.ToolDefinition;
import java.util.Map;

/** Represents a resolved set of authentication credentials for a tool execution. */
public final class ResolvedAuth {
  private final Map<String, String> tokens;

  /**
   * Constructs a new ResolvedAuth.
   *
   * @param tokens The map of resolved auth tokens.
   */
  public ResolvedAuth(Map<String, String> tokens) {
    Map<String, String> copy = new java.util.HashMap<>();
    if (tokens != null) {
      for (Map.Entry<String, String> entry : tokens.entrySet()) {
        if (entry.getKey() != null && entry.getValue() != null) {
          copy.put(entry.getKey(), entry.getValue());
        }
      }
    }
    this.tokens = Map.copyOf(copy);
  }

  /**
   * Applies the resolved credentials to the outgoing request headers.
   *
   * <p>Each token is written only to the {@code <service>_token} header; {@code Authorization} and
   * {@code finalArgs} are never modified. An empty token is sent as an empty value.
   *
   * @param finalArgs The map of arguments for the tool execution (unused; retained for binary
   *     compatibility).
   * @param extraHeaders The map of extra headers for the tool execution.
   * @param definition The tool definition (unused; retained for binary compatibility).
   */
  public void applyTo(
      Map<String, Object> finalArgs, Map<String, String> extraHeaders, ToolDefinition definition) {

    for (Map.Entry<String, String> entry : tokens.entrySet()) {
      String serviceName = entry.getKey();
      String token = entry.getValue();
      extraHeaders.put(serviceName + "_token", token);
    }
  }
}
