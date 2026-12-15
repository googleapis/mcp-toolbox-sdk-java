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
import com.google.cloud.mcp.auth.ResolvedAuth;
import com.google.cloud.mcp.exception.McpException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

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

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" ", "\t"})
  void authRequired_getterResolvesToNullOrEmpty_fails(String tokenValue) {
    Tool tool =
        new Tool("t", new ToolDefinition("d", List.of(), List.of("a")), client)
            .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture(tokenValue));
    assertFailsMissingAuth(tool, Map.of(), "a");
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
  void checkRequirements_nullServiceEntry_reportsNullString() {
    McpException ex =
        assertThrows(
            McpException.class,
            () ->
                new ResolvedAuth(Map.of())
                    .checkRequirements(
                        new ToolDefinition("d", null, Arrays.asList((String) null))));
    assertEquals(MSG + "null", ex.getMessage());
  }

  @Test
  void authRequired_multipleServices_blankGetterSkippedWhenOtherValid() {
    Tool tool =
        new Tool("t", new ToolDefinition("d", List.of(), List.of("a", "b")), client)
            .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture(" "))
            .addAuthTokenGetter("b", () -> CompletableFuture.completedFuture("tok-b"));

    tool.execute(Map.of()).join();
    assertEquals(Map.of("b_token", "tok-b"), capturedHeaders.get());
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
        true,
        ex.getMessage().contains("email") && ex.getMessage().contains("a"),
        "Unexpected message: " + ex.getMessage());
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
        true,
        ex.getMessage().contains("email") && ex.getMessage().contains("a"),
        "Unexpected message: " + ex.getMessage());
    verifyNoInteractions(client);
  }

  @Test
  void bindParam_onAuthSourcedParameterWithGetterAlreadyRegistered_stillThrows() {
    Tool tool =
        new Tool("t", emailAndLimitDef(), client)
            .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a"));
    assertThrows(IllegalArgumentException.class, () -> tool.bindParam("email", "spoofed@evil.com"));
    verifyNoInteractions(client);
  }

  @Test
  void bindParam_rejectedLeavesOriginalToolUnchanged() {
    Tool original = new Tool("t", emailAndLimitDef(), client);
    assertThrows(
        IllegalArgumentException.class, () -> original.bindParam("email", "spoofed@evil.com"));
    assertFailsMissingAuth(original, Map.of(), "a");

    Tool authed =
        original.addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a"));
    authed.execute(Map.of()).join();
    assertEquals(Map.of("a_token", "tok-a"), capturedHeaders.get());
    assertEquals("tok-a", capturedArgs.get().get("email"));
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
