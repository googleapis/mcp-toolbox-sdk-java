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

import com.google.cloud.mcp.McpToolboxClient;
import com.google.cloud.mcp.auth.AuthResolver;
import com.google.cloud.mcp.auth.AuthTokenGetter;
import com.google.cloud.mcp.exception.McpException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Represents a loaded tool ready to be invoked. Handles parameter binding, authentication token
 * resolution, and input validation.
 */
@SuppressWarnings("deprecation")
public class Tool {
  private final String name;
  private final ToolDefinition definition;
  private final McpToolboxClient client;
  private final List<String> authRequired;
  private final List<ToolDefinition.Parameter> authParameters;
  private final Set<String> authParameterNames;

  private final Map<String, Object> boundParameters;
  private final Map<String, AuthTokenGetter> authGetters;
  private final List<ToolPreProcessor> preProcessors;
  private final List<ToolPostProcessor> postProcessors;

  /**
   * Constructs a new Tool.
   *
   * @param toolName The name of the tool.
   * @param toolDefinition The definition of the tool as loaded from the server. Parameters
   *     populated from an authentication service are kept for authentication checks and are not
   *     exposed by {@link #definition()}. The authentication requirements are copied when the tool
   *     is constructed; later changes to the lists in the definition do not affect the tool's
   *     authentication checks.
   * @param toolboxClient The client used to invoke the tool.
   */
  public Tool(
      final String toolName,
      final ToolDefinition toolDefinition,
      final McpToolboxClient toolboxClient) {
    this.name = toolName;
    this.client = toolboxClient;
    this.authRequired = toolDefinition == null ? null : snapshot(toolDefinition.authRequired());
    this.authParameters = authSourcedParameters(toolDefinition);
    this.authParameterNames = namesOf(this.authParameters);
    this.definition = callerFacingDefinition(toolDefinition);
    this.boundParameters = Collections.emptyMap();
    this.authGetters = Collections.emptyMap();
    this.preProcessors = Collections.emptyList();
    this.postProcessors = Collections.emptyList();
  }

  private Tool(
      final Tool source,
      final ToolDefinition toolDefinition,
      final Map<String, Object> initialBoundParameters,
      final Map<String, AuthTokenGetter> initialAuthGetters,
      final List<ToolPreProcessor> initialPreProcessors,
      final List<ToolPostProcessor> initialPostProcessors) {
    this.name = source.name;
    this.definition = toolDefinition;
    this.client = source.client;
    this.authRequired = source.authRequired;
    this.authParameters = source.authParameters;
    this.authParameterNames = source.authParameterNames;
    this.boundParameters = Collections.unmodifiableMap(initialBoundParameters);
    this.authGetters = Collections.unmodifiableMap(initialAuthGetters);
    this.preProcessors = Collections.unmodifiableList(initialPreProcessors);
    this.postProcessors = Collections.unmodifiableList(initialPostProcessors);
  }

  /**
   * Returns the name of the tool.
   *
   * @return The tool name.
   */
  public String name() {
    return name;
  }

  /**
   * Returns the definition of the tool as seen by the caller.
   *
   * <p>The definition lists only the parameters that the caller supplies to {@link #execute}.
   * Parameters bound with {@code bindParam} and parameters populated from an authentication service
   * are not listed.
   *
   * @return The tool definition.
   */
  public ToolDefinition definition() {
    return definition;
  }

  /**
   * Binds a static value to a parameter.
   *
   * @param key The parameter name.
   * @param value The value to bind.
   * @return A new tool instance with the parameter bound and pruned from definition.
   * @throws IllegalArgumentException if the parameter is populated from an authentication service.
   */
  public Tool bindParam(final String key, final Object value) {
    requireBindable(key);
    Map<String, Object> newBound = new HashMap<>(this.boundParameters);
    newBound.put(key, value);
    ToolDefinition newDef = pruneParameter(this.definition, key);
    return new Tool(
        this, newDef, newBound, this.authGetters, this.preProcessors, this.postProcessors);
  }

  /**
   * Binds a dynamic value supplier to a parameter.
   *
   * @param key The parameter name.
   * @param valueSupplier The supplier that provides the value at execution time.
   * @return A new tool instance with the parameter bound and pruned from definition.
   * @throws IllegalArgumentException if the parameter is populated from an authentication service.
   */
  public Tool bindParam(final String key, final Supplier<Object> valueSupplier) {
    requireBindable(key);
    Map<String, Object> newBound = new HashMap<>(this.boundParameters);
    newBound.put(key, valueSupplier);
    ToolDefinition newDef = pruneParameter(this.definition, key);
    return new Tool(
        this, newDef, newBound, this.authGetters, this.preProcessors, this.postProcessors);
  }

  /**
   * Registers an authentication token getter for a specific service.
   *
   * <p>The token returned by the getter is sent as returned in the {@code <serviceName>_token}
   * header, including an empty string; a {@code null} token sends no header.
   *
   * @param serviceName The name of the service.
   * @param getter The token getter.
   * @return A new tool instance with the token getter registered.
   */
  public Tool addAuthTokenGetter(final String serviceName, final AuthTokenGetter getter) {
    Map<String, AuthTokenGetter> newAuth = new HashMap<>(this.authGetters);
    newAuth.put(serviceName, getter);
    return new Tool(
        this,
        this.definition,
        this.boundParameters,
        newAuth,
        this.preProcessors,
        this.postProcessors);
  }

  private static boolean isAuthSourced(final ToolDefinition.Parameter param) {
    return param.authSources() != null && !param.authSources().isEmpty();
  }

  private static List<String> snapshot(final List<String> services) {
    return services == null ? null : Collections.unmodifiableList(new ArrayList<>(services));
  }

  private static List<ToolDefinition.Parameter> authSourcedParameters(
      final ToolDefinition toolDefinition) {
    List<ToolDefinition.Parameter> selected = new ArrayList<>();
    if (toolDefinition != null && toolDefinition.parameters() != null) {
      for (ToolDefinition.Parameter param : toolDefinition.parameters()) {
        if (param != null && isAuthSourced(param)) {
          selected.add(
              new ToolDefinition.Parameter(
                  param.name(),
                  param.type(),
                  param.required(),
                  param.description(),
                  snapshot(param.authSources()),
                  param.defaultValue()));
        }
      }
    }
    return Collections.unmodifiableList(selected);
  }

  private static Set<String> namesOf(final List<ToolDefinition.Parameter> parameters) {
    Set<String> names = new HashSet<>();
    for (ToolDefinition.Parameter param : parameters) {
      names.add(param.name());
    }
    return Collections.unmodifiableSet(names);
  }

  private boolean isAuthParameterName(final String paramName) {
    return authParameterNames.contains(paramName);
  }

  /**
   * Returns the parameters of the definition, ignoring every entry that shares a name with an
   * authentication-sourced parameter, so that no value is ever injected or required for such a
   * name.
   */
  private List<ToolDefinition.Parameter> callerParameters() {
    List<ToolDefinition.Parameter> params = new ArrayList<>();
    if (definition.parameters() != null) {
      for (ToolDefinition.Parameter param : definition.parameters()) {
        if (!isAuthParameterName(param.name())) {
          params.add(param);
        }
      }
    }
    return params;
  }

  private ToolDefinition callerFacingDefinition(final ToolDefinition toolDefinition) {
    if (authParameters.isEmpty()) {
      return toolDefinition;
    }
    List<ToolDefinition.Parameter> visible = new ArrayList<>();
    for (ToolDefinition.Parameter param : toolDefinition.parameters()) {
      if (param == null || !isAuthParameterName(param.name())) {
        visible.add(param);
      }
    }
    return withParameters(toolDefinition, visible);
  }

  private static ToolDefinition withParameters(
      final ToolDefinition original, final List<ToolDefinition.Parameter> parameters) {
    return new ToolDefinition(
        original.description(),
        parameters,
        original.authRequired(),
        original.readOnlyHint(),
        original.destructiveHint());
  }

  private void requireBindable(final String key) {
    for (ToolDefinition.Parameter param : authParameters) {
      if (param.name().equals(key)) {
        throw new IllegalArgumentException(
            String.format(
                "Cannot bind parameter '%s' of tool '%s': its value is provided by authentication"
                    + " service(s) %s.",
                key, this.name, param.authSources()));
      }
    }
  }

  private static ToolDefinition pruneParameter(
      final ToolDefinition original, final String paramName) {
    if (original.parameters() == null) {
      return original;
    }
    List<ToolDefinition.Parameter> newParams = new ArrayList<>();
    for (ToolDefinition.Parameter param : original.parameters()) {
      if (!param.name().equals(paramName)) {
        newParams.add(param);
      }
    }
    return withParameters(original, newParams);
  }

  /**
   * Adds a pre-processor to the tool.
   *
   * @param processor The pre-processor to add.
   * @return The tool instance.
   * @deprecated Use orchestration framework callbacks instead of tool-level pre-processors.
   */
  @Deprecated
  public Tool addPreProcessor(final ToolPreProcessor processor) {
    List<ToolPreProcessor> newPre = new ArrayList<>(this.preProcessors);
    newPre.add(processor);
    return new Tool(
        this, this.definition, this.boundParameters, this.authGetters, newPre, this.postProcessors);
  }

  /**
   * Adds a post-processor to the tool.
   *
   * @param processor The post-processor to add.
   * @return A new tool instance with the post-processor added.
   * @deprecated Use orchestration framework callbacks instead of tool-level post-processors.
   */
  @Deprecated
  public Tool addPostProcessor(final ToolPostProcessor processor) {
    List<ToolPostProcessor> newPost = new ArrayList<>(this.postProcessors);
    newPost.add(processor);
    return new Tool(
        this, this.definition, this.boundParameters, this.authGetters, this.preProcessors, newPost);
  }

  /**
   * Executes the tool with the provided arguments, applying any bound parameters and resolving
   * authentication tokens.
   *
   * <ol>
   *   <li>If the tool declares an authentication requirement for which no token getter is
   *       registered, the returned future fails with {@link McpException}.
   *   <li>Pre-processors run on a copy of {@code args}.
   *   <li>The resulting arguments are validated against {@link #definition()} in this order: a
   *       required parameter without a default that is absent from the arguments; an argument for a
   *       parameter populated from an authentication service (with any value, including {@code
   *       null}); then value checks, where an argument whose value is {@code null} is treated as
   *       omitted (so an explicit {@code null} for a required parameter without a default is
   *       reported at this stage) and a value of the wrong type is rejected. Each failure completes
   *       the returned future with {@link IllegalArgumentException}.
   *   <li>Bound parameter values are resolved, then every registered token getter is invoked.
   *   <li>The request is sent; parameters populated from an authentication service are never part
   *       of the request arguments, the service derives them from the {@code <service>_token}
   *       header.
   *   <li>Post-processors run on the result of the request.
   * </ol>
   *
   * <p>When one of the first three steps fails, no bound parameter supplier or token getter is
   * invoked and no request is sent. Post-processors do not run when an earlier step fails.
   *
   * @param args The arguments for the tool invocation.
   * @return A CompletableFuture containing the result of the tool execution.
   */
  public CompletableFuture<ToolResult> execute(final Map<String, Object> args) {
    Set<String> missing = missingAuthServices();
    if (!missing.isEmpty()) {
      return CompletableFuture.failedFuture(
          new McpException(
              "One or more of the following authn services are required to invoke this tool: "
                  + String.join(",", missing)));
    }

    CompletableFuture<Map<String, Object>> argsFuture =
        CompletableFuture.completedFuture(new HashMap<>(args));

    for (ToolPreProcessor preProcessor : preProcessors) {
      argsFuture = argsFuture.thenCompose(currentArgs -> preProcessor.process(name, currentArgs));
    }

    CompletableFuture<ToolResult> resultFuture =
        argsFuture.thenCompose(
            processedArgs -> {
              Map<String, Object> finalArgs =
                  java.util.Collections.synchronizedMap(new HashMap<>(processedArgs));
              Map<String, String> extraHeaders =
                  java.util.Collections.synchronizedMap(new HashMap<>());

              // 1. Validation & Cleanup
              validateAndSanitizeArgs(finalArgs);

              // 2. Apply Bound Parameters
              for (Map.Entry<String, Object> entry : boundParameters.entrySet()) {
                Object val = entry.getValue();
                if (val instanceof Supplier) {
                  finalArgs.put(entry.getKey(), ((Supplier<?>) val).get());
                } else {
                  finalArgs.put(entry.getKey(), val);
                }
              }
              // Null values (omitted arguments and bound values that resolve to null) are never
              // sent.
              finalArgs.values().removeIf(Objects::isNull);

              // 3. Resolve Auth & Execute
              return AuthResolver.resolve(authGetters)
                  .thenCompose(
                      resolvedAuth -> {
                        try {
                          // Apply extra auth headers
                          resolvedAuth.applyTo(finalArgs, extraHeaders, definition);
                          return client.invokeTool(name, finalArgs, extraHeaders);
                        } catch (Exception e) {
                          return CompletableFuture.failedFuture(e);
                        }
                      });
            });

    for (ToolPostProcessor postProcessor : postProcessors) {
      resultFuture = resultFuture.thenCompose(res -> postProcessor.process(name, res));
    }

    return resultFuture;
  }

  private Set<String> missingAuthServices() {
    Set<String> missing = new TreeSet<>();
    collectMissing(authRequired, missing);
    for (ToolDefinition.Parameter param : authParameters) {
      collectMissing(param.authSources(), missing);
    }
    return missing;
  }

  private void collectMissing(final List<String> services, final Set<String> missing) {
    if (services == null || services.isEmpty()) {
      return;
    }
    for (String service : services) {
      if (authGetters.containsKey(service)) {
        return;
      }
    }
    for (String service : services) {
      missing.add(String.valueOf(service));
    }
  }

  private IllegalArgumentException missingRequiredException(final ToolDefinition.Parameter param) {
    return new IllegalArgumentException(
        String.format("Missing required parameter '%s' for tool '%s'.", param.name(), this.name));
  }

  /**
   * Validates arguments in three stages: missing required parameters without defaults, any argument
   * supplied for an authentication-sourced parameter (including {@code null}), and value checks
   * (where {@code null} values are treated as omitted here and removed in {@link #execute} before
   * the request is sent) covering default injection, required checks, and type checks. Entries of
   * the definition that share a name with an authentication-sourced parameter are ignored.
   *
   * @param args The arguments to validate.
   */
  private void validateAndSanitizeArgs(final Map<String, Object> args) {
    List<ToolDefinition.Parameter> params = callerParameters();

    // Stage 1: Missing required parameters without defaults.
    for (ToolDefinition.Parameter param : params) {
      if (param.required() && param.defaultValue() == null && !args.containsKey(param.name())) {
        throw missingRequiredException(param);
      }
    }

    // Stage 2: Arguments supplied for authentication-sourced parameters (with any value).
    for (ToolDefinition.Parameter param : authParameters) {
      if (args.containsKey(param.name())) {
        throw new IllegalArgumentException(
            String.format(
                "Cannot provide parameter '%s' of tool '%s': its value is provided by"
                    + " authentication service(s) %s.",
                param.name(), this.name, param.authSources()));
      }
    }

    // Stage 3: Value checks (null values are treated as omitted here and removed in execute before
    // the request is sent): inject defaults, then check required and type constraints.
    for (ToolDefinition.Parameter param : params) {
      Object value = args.get(param.name());

      if (value == null && param.defaultValue() != null) {
        value = deepCopy(param.defaultValue());
        args.put(param.name(), value);
      }

      // A. Check Required Parameters
      if (param.required() && value == null) {
        throw missingRequiredException(param);
      }

      // B. Check Parameter Types (only if value is present)
      if (value != null && param.type() != null) {
        if (!isTypeMatch(value, param.type())) {
          throw new IllegalArgumentException(
              String.format(
                  "Parameter '%s' expected type '%s' but got '%s'.",
                  param.name(), param.type(), value.getClass().getSimpleName()));
        }
      }
    }
  }

  private Object deepCopy(final Object value) {
    if (value instanceof Map) {
      Map<?, ?> map = (Map<?, ?>) value;
      Map<Object, Object> copy = new HashMap<>();
      for (Map.Entry<?, ?> entry : map.entrySet()) {
        copy.put(deepCopy(entry.getKey()), deepCopy(entry.getValue()));
      }
      return copy;
    } else if (value instanceof List) {
      List<?> list = (List<?>) value;
      List<Object> copy = new ArrayList<>();
      for (Object item : list) {
        copy.add(deepCopy(item));
      }
      return copy;
    }
    return value;
  }

  private boolean isTypeMatch(final Object value, final String type) {
    switch (type.toLowerCase()) {
      case "string":
        return value instanceof String;
      case "integer":
        return value instanceof Integer || value instanceof Long;
      case "number":
        return value instanceof Number; // Covers Integer, Long, Float, Double
      case "boolean":
        return value instanceof Boolean;
      case "array":
        return value instanceof java.util.List || value.getClass().isArray();
      case "object":
        return value instanceof Map;
      default:
        return true;
    }
  }
}
