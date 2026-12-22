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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.google.cloud.mcp.McpToolboxClient;
import com.google.cloud.mcp.exception.McpException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

@Timeout(10)
class ToolAuthRequirementTest {

  private static final String MSG =
      "One or more of the following authn services are required to invoke this tool: ";

  private McpToolboxClient client;
  private AtomicReference<Map<String, Object>> capturedArgs;
  private AtomicReference<Map<String, String>> capturedHeaders;

  @BeforeEach
  void setUp() {
    client = mock(McpToolboxClient.class);
    capturedArgs = new AtomicReference<>();
    capturedHeaders = new AtomicReference<>();
    when(client.invokeTool(anyString(), anyMap(), anyMap()))
        .thenAnswer(
            inv -> {
              capturedArgs.set(new HashMap<>(inv.getArgument(1)));
              capturedHeaders.set(new HashMap<>(inv.getArgument(2)));
              return CompletableFuture.completedFuture(
                  new ToolResult(List.of(new ToolResult.Content("text", "ok")), false));
            });
  }

  private void assertFailsMissingAuth(Tool tool, Map<String, Object> args, String expectedMissing) {
    CompletionException ex =
        assertThrows(CompletionException.class, () -> tool.execute(args).join());
    McpException cause = assertInstanceOf(McpException.class, ex.getCause());
    assertEquals(MSG + expectedMissing, cause.getMessage());
    verifyNoInteractions(client);
  }

  @Test
  void authRequired_singleServiceMissing_failsWithoutInvokingClient() {
    Tool tool = new Tool("t", new ToolDefinition("d", List.of(), List.of("a")), client);
    assertFailsMissingAuth(tool, Map.of(), "a");
  }

  @Test
  void authRequired_multipleServices_satisfiedByOneGetter() {
    Tool tool =
        new Tool("t", new ToolDefinition("d", List.of(), List.of("a", "b")), client)
            .addAuthTokenGetter("b", () -> CompletableFuture.completedFuture("tok-b"));

    tool.execute(Map.of()).join();
    assertEquals(Map.of("b_token", "tok-b"), capturedHeaders.get());
  }

  @Test
  void authRequired_onlyUnrelatedGetterProvided_fails() {
    Tool tool =
        new Tool("t", new ToolDefinition("d", List.of(), List.of("a")), client)
            .addAuthTokenGetter("other", () -> CompletableFuture.completedFuture("tok-other"));
    assertFailsMissingAuth(tool, Map.of(), "a");
  }

  private static Stream<Arguments> registeredGetterEdgeCases() {
    return Stream.of(
        Arguments.of(null, Map.of()),
        Arguments.of("", Map.of("a_token", "")),
        Arguments.of(" ", Map.of("a_token", " ")));
  }

  @ParameterizedTest
  @MethodSource("registeredGetterEdgeCases")
  void authRequired_registeredGetterResolvingToNullEmptyOrBlank_satisfiesLocalCheck(
      String tokenValue, Map<String, String> expectedHeaders) {
    Tool tool =
        new Tool("t", new ToolDefinition("d", List.of(), List.of("a")), client)
            .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture(tokenValue));

    tool.execute(Map.of()).join();
    verify(client, times(1)).invokeTool(anyString(), anyMap(), anyMap());
    assertEquals(expectedHeaders, capturedHeaders.get());
  }

  @Test
  void requiredAuthSourcedParameter_withEmptyToken_isDispatched() {
    ToolDefinition.Parameter email =
        new ToolDefinition.Parameter("email", "string", true, "email", List.of("a"));
    Tool tool =
        new Tool("t", new ToolDefinition("d", List.of(email), List.of()), client)
            .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture(""));

    tool.execute(Map.of()).join();
    verify(client, times(1)).invokeTool(anyString(), anyMap(), anyMap());
    assertFalse(capturedArgs.get().containsKey("email"));
    assertEquals(Map.of("a_token", ""), capturedHeaders.get());
  }

  @Test
  void requiredAuthSourcedParameter_succeedsWithoutCallerArgAndOmitsFromArgs() {
    ToolDefinition.Parameter email =
        new ToolDefinition.Parameter(
            "email", "string", true, "email", List.of("a"), "default@example.com");
    ToolDefinition.Parameter query =
        new ToolDefinition.Parameter("q", "string", true, "query", List.of());
    Tool tool =
        new Tool("t", new ToolDefinition("d", List.of(email, query), List.of()), client)
            .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a"));

    tool.execute(Map.of("q", "hello")).join();
    verify(client, times(1)).invokeTool(anyString(), anyMap(), anyMap());
    assertEquals(Map.of("q", "hello"), capturedArgs.get());
    assertFalse(capturedArgs.get().containsKey("email"));
    assertEquals(Map.of("a_token", "tok-a"), capturedHeaders.get());
  }

  @Test
  void authSourcedParameter_callerSuppliedValue_throwsAndDoesNotInvokeClient() {
    ToolDefinition.Parameter email =
        new ToolDefinition.Parameter("email", "string", true, "email", List.of("a"));
    Tool tool =
        new Tool("t", new ToolDefinition("d", List.of(email), List.of()), client)
            .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a"));

    CompletionException ex =
        assertThrows(
            CompletionException.class,
            () -> tool.execute(Map.of("email", "spoofed@evil.com")).join());
    IllegalArgumentException cause =
        assertInstanceOf(IllegalArgumentException.class, ex.getCause());
    assertEquals(
        "Cannot provide parameter 'email' of tool 't': its value is provided by authentication"
            + " service(s) [a].",
        cause.getMessage());
    verifyNoInteractions(client);
  }

  @Test
  void authSourcedParameter_callerSuppliedNullValue_isRejected() {
    ToolDefinition.Parameter email =
        new ToolDefinition.Parameter("email", "string", true, "email", List.of("a"));
    AtomicInteger getterCalls = new AtomicInteger();
    Tool tool =
        new Tool("t", new ToolDefinition("d", List.of(email), List.of()), client)
            .addAuthTokenGetter(
                "a",
                () -> {
                  getterCalls.incrementAndGet();
                  return CompletableFuture.completedFuture("tok-a");
                });

    Map<String, Object> args = new HashMap<>();
    args.put("email", null);
    CompletionException ex =
        assertThrows(CompletionException.class, () -> tool.execute(args).join());
    IllegalArgumentException cause =
        assertInstanceOf(IllegalArgumentException.class, ex.getCause());
    assertEquals(
        "Cannot provide parameter 'email' of tool 't': its value is provided by authentication"
            + " service(s) [a].",
        cause.getMessage());
    verifyNoInteractions(client);
    assertEquals(0, getterCalls.get());
  }

  @Test
  void missingAuth_checkedBeforeParameterValidationAndBoundSuppliers() {
    AtomicBoolean supplierRan = new AtomicBoolean(false);
    ToolDefinition.Parameter requiredParam =
        new ToolDefinition.Parameter("q", "string", true, "required", List.of());
    ToolDefinition.Parameter typedParam =
        new ToolDefinition.Parameter("count", "integer", false, "count", List.of());
    ToolDefinition.Parameter boundParam =
        new ToolDefinition.Parameter("dyn", "string", false, "dyn", List.of());

    Tool tool =
        new Tool(
                "t",
                new ToolDefinition(
                    "d", List.of(requiredParam, typedParam, boundParam), List.of("a")),
                client)
            .bindParam(
                "dyn",
                () -> {
                  supplierRan.set(true);
                  return "val";
                });

    assertFailsMissingAuth(tool, Map.of("count", "not-an-int"), "a");
    assertFalse(supplierRan.get(), "Bound supplier must not run when auth check fails");
  }

  @Test
  void authRequired_getterFailsExceptionally_propagatesCauseWithoutInvokingClient() {
    Tool tool =
        new Tool("t", new ToolDefinition("d", List.of(), List.of("a")), client)
            .addAuthTokenGetter(
                "a",
                () -> CompletableFuture.failedFuture(new RuntimeException("Token unavailable")));

    CompletionException ex =
        assertThrows(CompletionException.class, () -> tool.execute(Map.of()).join());
    RuntimeException cause = assertInstanceOf(RuntimeException.class, ex.getCause());
    assertEquals("Token unavailable", cause.getMessage());
    verifyNoInteractions(client);
  }

  @Test
  void optionalParameterWithAuthSources_missingGetter_fails() {
    ToolDefinition.Parameter param =
        new ToolDefinition.Parameter("email", "string", false, "email", List.of("a"));
    Tool tool = new Tool("t", new ToolDefinition("d", List.of(param), List.of()), client);
    assertFailsMissingAuth(tool, Map.of(), "a");
  }

  @Test
  void parameterAuthSources_satisfiedByOneOfMultiple() {
    ToolDefinition.Parameter param =
        new ToolDefinition.Parameter("email", "string", false, "email", List.of("a", "b"));
    Tool tool =
        new Tool("t", new ToolDefinition("d", List.of(param), List.of()), client)
            .addAuthTokenGetter("b", () -> CompletableFuture.completedFuture("tok-b"));

    tool.execute(Map.of()).join();
    assertEquals(Map.of("b_token", "tok-b"), capturedHeaders.get());
  }

  @Test
  void twoParametersWithDistinctAuthSources_oneMissing_failsWithMissingOnly() {
    ToolDefinition.Parameter p1 =
        new ToolDefinition.Parameter("p1", "string", false, "", List.of("a"));
    ToolDefinition.Parameter p2 =
        new ToolDefinition.Parameter("p2", "string", false, "", List.of("b"));
    Tool tool =
        new Tool("t", new ToolDefinition("d", List.of(p1, p2), List.of()), client)
            .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a"));
    assertFailsMissingAuth(tool, Map.of(), "b");
  }

  @Test
  void combinedAuthRequiredAndParameterAuthSources_deduplicatesAndSortsMissing() {
    ToolDefinition.Parameter p1 =
        new ToolDefinition.Parameter("p1", "string", false, "", List.of("m"));
    ToolDefinition.Parameter p2 =
        new ToolDefinition.Parameter("p2", "string", false, "", List.of("a", "c"));
    Tool tool = new Tool("t", new ToolDefinition("d", List.of(p1, p2), List.of("z", "a")), client);
    assertFailsMissingAuth(tool, Map.of(), "a,c,m,z");
  }

  @Test
  void noAuthRequirements_succeedsWithoutGetters() {
    List<ToolDefinition> noReqDefs = new ArrayList<>();
    noReqDefs.add(new ToolDefinition("d", null, null));
    noReqDefs.add(new ToolDefinition("d", List.of(), List.of()));
    noReqDefs.add(
        new ToolDefinition(
            "d", List.of(new ToolDefinition.Parameter("p", "string", false, "", null)), List.of()));
    noReqDefs.add(
        new ToolDefinition(
            "d",
            List.of(new ToolDefinition.Parameter("p", "string", false, "", List.of())),
            List.of()));

    for (ToolDefinition def : noReqDefs) {
      new Tool("t", def, client).execute(Map.of()).join();
    }
    verify(client, times(noReqDefs.size())).invokeTool(anyString(), anyMap(), anyMap());
  }

  @Test
  void authRequiredWithNullParameters_fails() {
    Tool tool = new Tool("t", new ToolDefinition("d", null, List.of("a")), client);
    assertFailsMissingAuth(tool, Map.of(), "a");
  }

  @Test
  void addAuthTokenGetter_preservesImmutabilityOfBaseTool() {
    Tool base = new Tool("t", new ToolDefinition("d", List.of(), List.of("a")), client);
    assertFailsMissingAuth(base, Map.of(), "a");

    Tool authed = base.addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a"));
    authed.execute(Map.of()).join();
    assertEquals(Map.of("a_token", "tok-a"), capturedHeaders.get());
    clearInvocations(client);

    assertFailsMissingAuth(base, Map.of(), "a");
  }

  @Test
  void missingAuth_skipsPostProcessorsAndClient() {
    AtomicBoolean postProcessorRan = new AtomicBoolean(false);
    Tool tool =
        new Tool("t", new ToolDefinition("d", List.of(), List.of("a")), client)
            .addPostProcessor(
                (name, res) -> {
                  postProcessorRan.set(true);
                  return CompletableFuture.completedFuture(res);
                });

    assertFailsMissingAuth(tool, Map.of(), "a");
    assertFalse(postProcessorRan.get(), "Post-processor must not run when auth check fails");
  }

  @Test
  void authRequired_nullServiceEntry_reportsNullString() {
    Tool tool = new Tool("t", new ToolDefinition("d", null, Arrays.asList((String) null)), client);
    assertFailsMissingAuth(tool, Map.of(), "null");
  }

  @Test
  void missingAuth_failsBeforePreProcessorsAndTokenGetters() {
    AtomicBoolean preProcessorRan = new AtomicBoolean(false);
    AtomicBoolean otherGetterRan = new AtomicBoolean(false);
    Tool tool =
        new Tool("t", new ToolDefinition("d", List.of(), List.of("a")), client)
            .addPreProcessor(
                (name, args) -> {
                  preProcessorRan.set(true);
                  return CompletableFuture.completedFuture(args);
                })
            .addAuthTokenGetter(
                "b",
                () -> {
                  otherGetterRan.set(true);
                  return CompletableFuture.completedFuture("tok-b");
                });

    assertFailsMissingAuth(tool, Map.of(), "a");
    assertFalse(preProcessorRan.get(), "Pre-processor must not run when auth is missing");
    assertFalse(otherGetterRan.get(), "Token getters must not run when auth is missing");
  }

  @Test
  void satisfiedAuth_preservesProcessorsAndBoundParams() {
    ToolDefinition.Parameter limit =
        new ToolDefinition.Parameter("limit", "integer", false, "limit", List.of());
    ToolResult replacedResult =
        new ToolResult(List.of(new ToolResult.Content("text", "post-processed")), false);
    Tool tool =
        new Tool("t", new ToolDefinition("d", List.of(limit), List.of("a")), client)
            .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a"))
            .bindParam("limit", 5)
            .addPreProcessor(
                (name, args) -> {
                  Map<String, Object> updated = new HashMap<>(args);
                  updated.put("extra", "x");
                  return CompletableFuture.completedFuture(updated);
                })
            .addPostProcessor((name, res) -> CompletableFuture.completedFuture(replacedResult));

    ToolResult actual = tool.execute(Map.of()).join();
    assertEquals(replacedResult, actual);
    assertEquals(5, capturedArgs.get().get("limit"));
    assertEquals("x", capturedArgs.get().get("extra"));
    assertEquals(Map.of("a_token", "tok-a"), capturedHeaders.get());
  }

  private ToolDefinition emailAndLimitDef() {
    ToolDefinition.Parameter email =
        new ToolDefinition.Parameter("email", "string", false, "email", List.of("a"));
    ToolDefinition.Parameter limit =
        new ToolDefinition.Parameter("limit", "integer", false, "limit", List.of());
    return new ToolDefinition("d", List.of(email, limit), List.of());
  }

  @Test
  void bindParam_staticOnAuthSourcedParameter_throwsAndDoesNotInvokeClient() {
    Tool tool = new Tool("t", emailAndLimitDef(), client);
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class, () -> tool.bindParam("email", "spoofed@evil.com"));
    assertEquals(
        "Cannot bind parameter 'email' of tool 't': its value is provided by authentication"
            + " service(s) [a].",
        ex.getMessage());
    verifyNoInteractions(client);
  }

  @Test
  void bindParam_supplierOnAuthSourcedParameter_throwsAndDoesNotInvokeClient() {
    Tool tool = new Tool("t", emailAndLimitDef(), client);
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> tool.bindParam("email", () -> "spoofed@evil.com"));
    assertEquals(
        "Cannot bind parameter 'email' of tool 't': its value is provided by authentication"
            + " service(s) [a].",
        ex.getMessage());
    verifyNoInteractions(client);
  }

  @Test
  void bindParam_onAuthSourcedParameterWithGetterAlreadyRegistered_stillThrows() {
    Tool tool =
        new Tool("t", emailAndLimitDef(), client)
            .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a"));
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class, () -> tool.bindParam("email", "spoofed@evil.com"));
    assertEquals(
        "Cannot bind parameter 'email' of tool 't': its value is provided by authentication"
            + " service(s) [a].",
        ex.getMessage());
    verifyNoInteractions(client);
  }

  @Test
  void bindParam_rejectedLeavesOriginalToolUnchanged() {
    Tool original = new Tool("t", emailAndLimitDef(), client);
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class, () -> original.bindParam("email", "spoofed@evil.com"));
    assertEquals(
        "Cannot bind parameter 'email' of tool 't': its value is provided by authentication"
            + " service(s) [a].",
        ex.getMessage());
    assertFailsMissingAuth(original, Map.of(), "a");

    Tool authed =
        original.addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a"));
    authed.execute(Map.of()).join();
    assertEquals(Map.of("a_token", "tok-a"), capturedHeaders.get());
    assertFalse(capturedArgs.get().containsKey("email"));
  }

  @Test
  void bindParam_nonAuthParameterStillWorksAndKeepsAuthEnforcement() {
    Tool bound = new Tool("t", emailAndLimitDef(), client).bindParam("limit", 5);
    assertFailsMissingAuth(bound, Map.of(), "a");

    Tool authed = bound.addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a"));
    authed.execute(Map.of()).join();
    assertEquals(5, capturedArgs.get().get("limit"));
  }

  @Test
  void bindParam_parameterWithNullAuthSources_isBindable() {
    ToolDefinition.Parameter limit =
        new ToolDefinition.Parameter("limit", "integer", false, "limit", null);
    Tool bound =
        new Tool("t", new ToolDefinition("d", List.of(limit), List.of()), client)
            .bindParam("limit", 7);
    bound.execute(Map.of()).join();
    assertEquals(7, capturedArgs.get().get("limit"));
    verify(client, times(1)).invokeTool(anyString(), anyMap(), anyMap());
  }
}
