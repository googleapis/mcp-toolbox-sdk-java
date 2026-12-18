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

package com.google.cloud.mcp.tool;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * Represents the definition of a tool, including its description and parameters.
 *
 * @param description A description of what the tool does.
 * @param parameters The parameters of the tool. A definition returned by the server includes
 *     parameters populated from an authentication service; {@link Tool#definition()} lists only the
 *     parameters the caller supplies, so parameters bound with {@code bindParam} and parameters
 *     populated from an authentication service are not listed there.
 * @param authRequired List of auth services required by the tool.
 * @param readOnlyHint Hint indicating whether the tool is read-only.
 * @param destructiveHint Hint indicating whether the tool is destructive.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ToolDefinition(
    String description,
    List<Parameter> parameters,
    List<String> authRequired,
    Boolean readOnlyHint,
    Boolean destructiveHint) {

  /**
   * Backward-compatible constructor.
   *
   * @param description A description of what the tool does.
   * @param parameters The parameters of the tool. A definition returned by the server includes
   *     parameters populated from an authentication service; {@link Tool#definition()} lists only
   *     the parameters the caller supplies, so parameters bound with {@code bindParam} and
   *     parameters populated from an authentication service are not listed there.
   * @param authRequired List of auth services required.
   */
  public ToolDefinition(String description, List<Parameter> parameters, List<String> authRequired) {
    this(description, parameters, authRequired, null, null);
  }

  /**
   * Represents a parameter of a tool.
   *
   * @param name The name of the parameter.
   * @param type The type of the parameter (e.g., "string", "number").
   * @param required Whether the parameter is required.
   * @param description A description of the parameter.
   * @param authSources The authentication services that can populate this parameter. When
   *     non-empty, the caller must not supply the parameter.
   * @param defaultValue The default value for the parameter.
   */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record Parameter(
      String name,
      String type,
      boolean required,
      String description,
      List<String> authSources, // Maps services to parameters
      @JsonProperty("default") Object defaultValue) {

    /**
     * Backward-compatible constructor.
     *
     * @param name The name of the parameter.
     * @param type The type of the parameter.
     * @param required Whether the parameter is required.
     * @param description A description of the parameter.
     * @param authSources The authentication services that can populate this parameter. When
     *     non-empty, the caller must not supply the parameter.
     */
    public Parameter(
        String name, String type, boolean required, String description, List<String> authSources) {
      this(name, type, required, description, authSources, null);
    }
  }
}
