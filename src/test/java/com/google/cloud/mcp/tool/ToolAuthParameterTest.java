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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.google.cloud.mcp.McpToolboxClient;
import com.google.cloud.mcp.auth.AuthTokenGetter;
import com.google.cloud.mcp.exception.McpException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

@Timeout(10)
class ToolAuthParameterTest {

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

  private void assertRejected(Tool tool, Map<String, Object> args, String expectedMessage) {
    CompletionException ex =
        assertThrows(CompletionException.class, () -> tool.execute(args).join());
    IllegalArgumentException cause =
        assertInstanceOf(IllegalArgumentException.class, ex.getCause());
    assertEquals(expectedMessage, cause.getMessage());
    verifyNoInteractions(client);
  }

  private void assertFailsMissingAuth(Tool tool, Map<String, Object> args, String expectedMissing) {
    CompletionException ex =
        assertThrows(CompletionException.class, () -> tool.execute(args).join());
    McpException cause = assertInstanceOf(McpException.class, ex.getCause());
    assertEquals(MSG + expectedMissing, cause.getMessage());
    verifyNoInteractions(client);
  }

  private static String authMsg(String param, String services) {
    return String.format(
        "Cannot provide parameter '%s' of tool 't': its value is provided by authentication"
            + " service(s) %s.",
        param, services);
  }

  private static String bindMsg(String services) {
    return String.format(
        "Cannot bind parameter 'email' of tool 't': its value is provided by authentication"
            + " service(s) %s.",
        services);
  }

  private static List<String> paramNames(Tool tool) {
    return tool.definition().parameters().stream().map(ToolDefinition.Parameter::name).toList();
  }

  @Test
  void definition_hidesAuthSourcedParameters() {
    ToolDefinition.Parameter q =
        new ToolDefinition.Parameter("q", "string", true, "query", List.of());
    ToolDefinition.Parameter email =
        new ToolDefinition.Parameter("email", "string", true, "email", List.of("a"));
    ToolDefinition.Parameter limit =
        new ToolDefinition.Parameter("limit", "integer", false, "limit", null);
    ToolDefinition def =
        new ToolDefinition(
            "d", List.of(q, email, limit), List.of("z"), Boolean.TRUE, Boolean.FALSE);

    Tool tool = new Tool("t", def, client);

    assertEquals(List.of(q, limit), tool.definition().parameters());
    assertEquals("d", tool.definition().description());
    assertEquals(List.of("z"), tool.definition().authRequired());
    assertEquals(Boolean.TRUE, tool.definition().readOnlyHint());
    assertEquals(Boolean.FALSE, tool.definition().destructiveHint());
    assertEquals(List.of(q, email, limit), def.parameters());
  }

  @Test
  void definition_withoutAuthSourcedParameters_isSameInstance() {
    ToolDefinition.Parameter q =
        new ToolDefinition.Parameter("q", "string", true, "query", List.of());
    ToolDefinition.Parameter limit =
        new ToolDefinition.Parameter("limit", "integer", false, "limit", null);

    ToolDefinition def1 = new ToolDefinition("d", List.of(q, limit), List.of("z"));
    assertSame(def1, new Tool("t", def1, client).definition());

    ToolDefinition def2 = new ToolDefinition("d", null, List.of());
    assertSame(def2, new Tool("t", def2, client).definition());

    ToolDefinition def3 =
        new ToolDefinition(
            "d",
            List.of(new ToolDefinition.Parameter("p", "string", false, "", List.of())),
            List.of());
    assertSame(def3, new Tool("t", def3, client).definition());

    ToolDefinition def4 = new ToolDefinition("d", Arrays.asList(q, null), List.of());
    assertSame(def4, new Tool("t", def4, client).definition());

    ToolDefinition def5 = new ToolDefinition("d", List.of(), null);
    Tool tool5 = new Tool("t", def5, client);
    assertSame(def5, tool5.definition());
    tool5.execute(Map.of()).join();
    verify(client, times(1)).invokeTool(anyString(), anyMap(), anyMap());

    assertNull(new Tool("t", null, client).definition());
  }

  @Test
  void definition_withOnlyAuthSourcedParameters_exposesEmptyList() {
    ToolDefinition.Parameter email =
        new ToolDefinition.Parameter("email", "string", true, "email", List.of("a"));
    ToolDefinition def = new ToolDefinition("d", List.of(email), List.of());

    Tool tool = new Tool("t", def, client);

    assertNotNull(tool.definition().parameters());
    assertTrue(tool.definition().parameters().isEmpty());
  }

  @Test
  void definition_keepsAuthSourcedParametersHiddenOnDerivedTools() {
    ToolDefinition.Parameter q =
        new ToolDefinition.Parameter("q", "string", true, "query", List.of());
    ToolDefinition.Parameter email =
        new ToolDefinition.Parameter("email", "string", true, "email", List.of("a"));
    ToolDefinition.Parameter limit =
        new ToolDefinition.Parameter("limit", "integer", false, "limit", null);
    Tool base =
        new Tool(
            "t",
            new ToolDefinition(
                "d", List.of(q, email, limit), List.of("z"), Boolean.TRUE, Boolean.FALSE),
            client);

    Tool withGetter =
        base.addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a"));
    Tool withBoundValue = base.bindParam("limit", 5);
    Tool withBoundSupplier = base.bindParam("limit", (Supplier<Object>) () -> 5);
    Tool withPreProcessor = base.addPreProcessor((n, a) -> CompletableFuture.completedFuture(a));
    Tool withPostProcessor = base.addPostProcessor((n, r) -> CompletableFuture.completedFuture(r));

    assertEquals(List.of("q", "limit"), paramNames(withGetter));
    assertEquals(List.of("q"), paramNames(withBoundValue));
    assertEquals(List.of("q"), paramNames(withBoundSupplier));
    assertEquals(List.of("q", "limit"), paramNames(withPreProcessor));
    assertEquals(List.of("q", "limit"), paramNames(withPostProcessor));
  }

  @Test
  void hiddenAuthParameter_stillRequiresItsServiceOnDerivedTools() {
    ToolDefinition.Parameter q = new ToolDefinition.Parameter("q", "string", true, "q", List.of());
    ToolDefinition.Parameter email =
        new ToolDefinition.Parameter("email", "string", false, "email", List.of("a"));
    Tool base = new Tool("t", new ToolDefinition("d", List.of(q, email), List.of()), client);

    AuthTokenGetter otherGetter = () -> CompletableFuture.completedFuture("tok-other");
    List<Tool> callerArgsTools =
        List.of(
            base,
            base.addPreProcessor((n, a) -> CompletableFuture.completedFuture(a)),
            base.addPostProcessor((n, r) -> CompletableFuture.completedFuture(r)),
            base.addAuthTokenGetter("other", otherGetter));
    for (Tool derived : callerArgsTools) {
      assertFailsMissingAuth(derived, Map.of("q", "x"), "a");
    }

    assertFailsMissingAuth(base.bindParam("q", "x"), Map.of(), "a");
    assertFailsMissingAuth(base.bindParam("q", (Supplier<Object>) () -> "x"), Map.of(), "a");
  }

  @Test
  void bindParam_onHiddenAuthParameter_isRejectedOnBaseAndDerivedTools() {
    ToolDefinition.Parameter q = new ToolDefinition.Parameter("q", "string", true, "q", List.of());
    ToolDefinition.Parameter email =
        new ToolDefinition.Parameter("email", "string", false, "email", List.of("a", "b"));
    Tool base = new Tool("t", new ToolDefinition("d", List.of(q, email), List.of()), client);
    String expected =
        "Cannot bind parameter 'email' of tool 't': its value is provided by authentication"
            + " service(s) [a, b].";

    List<Tool> variants =
        List.of(
            base,
            base.addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a")),
            base.bindParam("q", "v"));

    for (Tool variant : variants) {
      IllegalArgumentException staticEx =
          assertThrows(IllegalArgumentException.class, () -> variant.bindParam("email", "x"));
      assertEquals(expected, staticEx.getMessage());

      IllegalArgumentException supplierEx =
          assertThrows(
              IllegalArgumentException.class,
              () -> variant.bindParam("email", (Supplier<Object>) () -> "x"));
      assertEquals(expected, supplierEx.getMessage());
    }
    verifyNoInteractions(client);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"spoofed@evil.com", ""})
  void optionalAuthParameter_callerSuppliedValue_isRejected(String value) {
    ToolDefinition.Parameter email =
        new ToolDefinition.Parameter(
            "email", "string", false, "email", List.of("a"), "d@example.com");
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
    args.put("email", value);
    assertRejected(tool, args, authMsg("email", "[a]"));
    assertEquals(0, getterCalls.get());
  }

  @ParameterizedTest
  @ValueSource(strings = {"spoof"})
  @NullSource
  void preProcessorSuppliedAuthParameter_isRejectedBeforeGettersRun(String value) {
    ToolDefinition.Parameter q = new ToolDefinition.Parameter("q", "string", false, "q", List.of());
    ToolDefinition.Parameter dyn =
        new ToolDefinition.Parameter("dyn", "string", false, "dyn", List.of());
    ToolDefinition.Parameter email =
        new ToolDefinition.Parameter("email", "string", false, "email", List.of("a"));
    AtomicInteger getterCalls = new AtomicInteger();
    AtomicInteger supplierCalls = new AtomicInteger();
    Tool tool =
        new Tool("t", new ToolDefinition("d", List.of(q, dyn, email), List.of()), client)
            .bindParam(
                "dyn",
                (Supplier<Object>)
                    () -> {
                      supplierCalls.incrementAndGet();
                      return "val";
                    })
            .addAuthTokenGetter(
                "a",
                () -> {
                  getterCalls.incrementAndGet();
                  return CompletableFuture.completedFuture("tok-a");
                })
            .addPreProcessor(
                (name, args) -> {
                  Map<String, Object> updated = new HashMap<>(args);
                  updated.put("email", value);
                  return CompletableFuture.completedFuture(updated);
                });

    assertRejected(tool, Map.of(), authMsg("email", "[a]"));
    assertEquals(0, getterCalls.get());
    assertEquals(0, supplierCalls.get());
  }

  @Test
  void parametersSharingOneService_areOmittedAndGetterRunsOnce() {
    ToolDefinition.Parameter email =
        new ToolDefinition.Parameter("email", "string", true, "email", List.of("a"));
    ToolDefinition.Parameter uid =
        new ToolDefinition.Parameter("uid", "string", true, "uid", List.of("a"));
    ToolDefinition.Parameter q = new ToolDefinition.Parameter("q", "string", true, "q", List.of());
    AtomicInteger getterCalls = new AtomicInteger();
    Tool tool =
        new Tool("t", new ToolDefinition("d", List.of(email, uid, q), List.of()), client)
            .addAuthTokenGetter(
                "a",
                () -> {
                  getterCalls.incrementAndGet();
                  return CompletableFuture.completedFuture("tok-a");
                });

    tool.execute(Map.of("q", "x")).join();

    assertEquals(Map.of("q", "x"), capturedArgs.get());
    assertEquals(Map.of("a_token", "tok-a"), capturedHeaders.get());
    assertEquals(1, getterCalls.get());
  }

  @Test
  void parameterWithTwoServices_bothGettersRegistered_sendsBothHeaders() {
    ToolDefinition.Parameter email =
        new ToolDefinition.Parameter("email", "string", false, "email", List.of("a", "b"));
    Tool tool =
        new Tool("t", new ToolDefinition("d", List.of(email), List.of()), client)
            .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a"))
            .addAuthTokenGetter("b", () -> CompletableFuture.completedFuture("tok-b"));

    tool.execute(Map.of()).join();

    assertTrue(capturedArgs.get().isEmpty());
    assertEquals(Map.of("a_token", "tok-a", "b_token", "tok-b"), capturedHeaders.get());
  }

  private static Stream<Arguments> tokenValuesAndHeaders() {
    return Stream.of(
        Arguments.of(null, Map.of()),
        Arguments.of("", Map.of("a_token", "")),
        Arguments.of(" ", Map.of("a_token", " ")));
  }

  @ParameterizedTest
  @MethodSource("tokenValuesAndHeaders")
  void requiredAuthParameterWithDefault_nullEmptyOrBlankToken(
      String token, Map<String, String> expectedHeaders) {
    ToolDefinition.Parameter email =
        new ToolDefinition.Parameter(
            "email", "string", true, "email", List.of("a"), "default@example.com");
    Tool tool =
        new Tool("t", new ToolDefinition("d", List.of(email), List.of()), client)
            .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture(token));

    tool.execute(Map.of()).join();

    verify(client, times(1)).invokeTool(anyString(), anyMap(), anyMap());
    assertTrue(capturedArgs.get().isEmpty());
    assertEquals(expectedHeaders, capturedHeaders.get());
    clearInvocations(client);
  }

  @Test
  void authParameterTool_failingGetter_propagatesCauseWithoutInvokingClient() {
    ToolDefinition.Parameter email =
        new ToolDefinition.Parameter("email", "string", false, "email", List.of("a"));
    Tool tool =
        new Tool("t", new ToolDefinition("d", List.of(email), List.of()), client)
            .addAuthTokenGetter(
                "a", () -> CompletableFuture.failedFuture(new IllegalStateException("boom")));

    CompletionException ex =
        assertThrows(CompletionException.class, () -> tool.execute(Map.of()).join());
    IllegalStateException cause = assertInstanceOf(IllegalStateException.class, ex.getCause());
    assertEquals("boom", cause.getMessage());
    verifyNoInteractions(client);
  }

  @Test
  void mutatingDefinitionAuthRequired_doesNotDisableLocalAuthCheck() {
    ToolDefinition def1 = new ToolDefinition("d", List.of(), new ArrayList<>(List.of("a")));
    Tool tool1 = new Tool("t", def1, client);
    tool1.definition().authRequired().clear();
    assertFailsMissingAuth(tool1, Map.of(), "a");

    ToolDefinition.Parameter email =
        new ToolDefinition.Parameter("email", "string", false, "email", List.of("a"));
    List<String> rawAuthRequired = new ArrayList<>(List.of("z"));
    ToolDefinition def2 = new ToolDefinition("d", List.of(email), rawAuthRequired);
    Tool tool2 =
        new Tool("t", def2, client)
            .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a"));
    assertSame(rawAuthRequired, tool2.definition().authRequired());
    tool2.definition().authRequired().clear();
    assertFailsMissingAuth(tool2, Map.of(), "z");
  }

  @Test
  void mutatingCallerHeldAuthSources_doesNotDisableChecks() {
    List<String> sources = new ArrayList<>(List.of("a"));
    ToolDefinition.Parameter email =
        new ToolDefinition.Parameter("email", "string", false, "email", sources);
    Tool tool = new Tool("t", new ToolDefinition("d", List.of(email), List.of()), client);

    sources.clear();

    assertFailsMissingAuth(tool, Map.of(), "a");

    IllegalArgumentException bindEx =
        assertThrows(IllegalArgumentException.class, () -> tool.bindParam("email", "x"));
    assertEquals(
        "Cannot bind parameter 'email' of tool 't': its value is provided by authentication"
            + " service(s) [a].",
        bindEx.getMessage());

    Tool authed = tool.addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a"));
    assertRejected(authed, Map.of("email", "spoof"), authMsg("email", "[a]"));
    assertTrue(authed.definition().parameters().isEmpty());
  }

  @Test
  void duplicateNameOrdinaryParameter_isHiddenAndNeverSent() {
    ToolDefinition.Parameter dup =
        new ToolDefinition.Parameter("email", "string", false, "dup", List.of(), "leaked");
    ToolDefinition.Parameter authEmail =
        new ToolDefinition.Parameter("email", "string", true, "email", List.of("a"));
    Tool tool =
        new Tool("t", new ToolDefinition("d", List.of(dup, authEmail), List.of()), client)
            .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a"));

    assertTrue(tool.definition().parameters().isEmpty());

    tool.execute(Map.of()).join();
    assertTrue(capturedArgs.get().isEmpty());
    assertEquals(Map.of("a_token", "tok-a"), capturedHeaders.get());
    clearInvocations(client);

    assertRejected(tool, Map.of("email", "x"), authMsg("email", "[a]"));
  }

  @Test
  void definition_withNullElementAndAuthParameter_keepsNullElementVisible() {
    ToolDefinition.Parameter q = new ToolDefinition.Parameter("q", "string", true, "q", List.of());
    ToolDefinition.Parameter email =
        new ToolDefinition.Parameter("email", "string", false, "email", List.of("a"));
    Tool tool =
        new Tool("t", new ToolDefinition("d", Arrays.asList(q, null, email), List.of()), client);

    assertEquals(Arrays.asList(q, null), tool.definition().parameters());
  }

  @Test
  void mutationsAfterConstruction_doNotAffectDerivedTools() {
    List<String> authRequired = new ArrayList<>(List.of("z"));
    List<String> sources = new ArrayList<>(List.of("a"));
    ToolDefinition.Parameter q = new ToolDefinition.Parameter("q", "string", false, "q", List.of());
    ToolDefinition.Parameter email =
        new ToolDefinition.Parameter("email", "string", false, "email", sources);
    Tool base = new Tool("t", new ToolDefinition("d", List.of(q, email), authRequired), client);

    Tool d1 = base.bindParam("q", "v");
    Tool d2 = base.addPreProcessor((n, a) -> CompletableFuture.completedFuture(a));
    Tool d3 = base.addPostProcessor((n, r) -> CompletableFuture.completedFuture(r));
    Tool d4 =
        base.addAuthTokenGetter("other", () -> CompletableFuture.completedFuture("tok-other"));

    authRequired.clear();
    sources.clear();

    Tool d5 = base.bindParam("q", (Supplier<Object>) () -> "v");

    for (Tool variant : List.of(base, d1, d2, d3, d4, d5)) {
      assertFailsMissingAuth(variant, Map.of(), "a,z");
      IllegalArgumentException bindEx =
          assertThrows(IllegalArgumentException.class, () -> variant.bindParam("email", "x"));
      assertEquals(bindMsg("[a]"), bindEx.getMessage());
    }
    verifyNoInteractions(client);
  }

  @Test
  void additionsAfterConstruction_doNotAddRequirements() {
    List<String> authRequired = new ArrayList<>();
    List<String> sources = new ArrayList<>(List.of("a"));
    ToolDefinition.Parameter email =
        new ToolDefinition.Parameter("email", "string", false, "email", sources);
    Tool tool =
        new Tool("t", new ToolDefinition("d", List.of(email), authRequired), client)
            .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a"));

    authRequired.add("y");
    sources.add("b");

    tool.execute(Map.of()).join();
    verify(client, times(1)).invokeTool(anyString(), anyMap(), anyMap());
    assertTrue(capturedArgs.get().isEmpty());
    assertEquals(Map.of("a_token", "tok-a"), capturedHeaders.get());
  }

  @Test
  void parameterWithInitiallyEmptyAuthSources_staysOrdinaryAfterMutation() {
    List<String> sources = new ArrayList<>();
    ToolDefinition.Parameter email =
        new ToolDefinition.Parameter("email", "string", false, "email", sources);
    ToolDefinition def = new ToolDefinition("d", List.of(email), List.of());
    Tool tool = new Tool("t", def, client);

    sources.add("a");

    assertSame(def, tool.definition());
    tool.execute(Map.of("email", "e@x")).join();
    assertEquals(Map.of("email", "e@x"), capturedArgs.get());
    assertTrue(capturedHeaders.get().isEmpty());
    tool.bindParam("email", "x");
  }

  @Test
  void duplicateNames_otherShapes() {
    // (a) Auth-sourced parameter followed by required ordinary duplicate.
    ToolDefinition.Parameter authFirst =
        new ToolDefinition.Parameter("email", "string", true, "email", List.of("a"));
    ToolDefinition.Parameter requiredDup =
        new ToolDefinition.Parameter("email", "string", true, "dup", List.of());
    Tool toolA =
        new Tool("t", new ToolDefinition("d", List.of(authFirst, requiredDup), List.of()), client)
            .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a"));

    assertTrue(toolA.definition().parameters().isEmpty());
    toolA.execute(Map.of()).join();
    assertTrue(capturedArgs.get().isEmpty());
    assertEquals(Map.of("a_token", "tok-a"), capturedHeaders.get());
    clearInvocations(client);
    assertRejected(toolA, Map.of("email", "x"), authMsg("email", "[a]"));
    IllegalArgumentException bindExA =
        assertThrows(IllegalArgumentException.class, () -> toolA.bindParam("email", "x"));
    assertEquals(bindMsg("[a]"), bindExA.getMessage());

    // (b) Ordinary duplicate with null authSources and a default followed by auth-sourced entry.
    ToolDefinition.Parameter nullSourcesDup =
        new ToolDefinition.Parameter("email", "string", false, "dup", null, "leaked");
    Tool toolB =
        new Tool(
                "t", new ToolDefinition("d", List.of(nullSourcesDup, authFirst), List.of()), client)
            .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a"));

    assertTrue(toolB.definition().parameters().isEmpty());
    toolB.execute(Map.of()).join();
    assertTrue(capturedArgs.get().isEmpty());
    clearInvocations(client);

    // (c) Two auth-sourced entries sharing the same parameter name.
    ToolDefinition.Parameter e1 =
        new ToolDefinition.Parameter("email", "string", false, "e1", List.of("svcA"));
    ToolDefinition.Parameter e2 =
        new ToolDefinition.Parameter("email", "string", false, "e2", List.of("svcB"));
    Tool toolCBase = new Tool("t", new ToolDefinition("d", List.of(e1, e2), List.of()), client);
    Tool toolCSvcAOnly =
        toolCBase.addAuthTokenGetter("svcA", () -> CompletableFuture.completedFuture("tok-a"));
    assertFailsMissingAuth(toolCSvcAOnly, Map.of(), "svcB");

    Tool toolCBoth =
        toolCSvcAOnly.addAuthTokenGetter("svcB", () -> CompletableFuture.completedFuture("tok-b"));
    assertTrue(toolCBoth.definition().parameters().isEmpty());
    toolCBoth.execute(Map.of()).join();
    assertTrue(capturedArgs.get().isEmpty());
    assertEquals(Map.of("svcA_token", "tok-a", "svcB_token", "tok-b"), capturedHeaders.get());
    IllegalArgumentException bindExC =
        assertThrows(IllegalArgumentException.class, () -> toolCBoth.bindParam("email", "x"));
    assertEquals(bindMsg("[svcA]"), bindExC.getMessage());
  }
}
