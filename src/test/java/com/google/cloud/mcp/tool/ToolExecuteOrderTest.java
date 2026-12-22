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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.google.cloud.mcp.McpToolboxClient;
import com.google.cloud.mcp.exception.McpException;
import java.util.ArrayList;
import java.util.Collections;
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

@Timeout(10)
class ToolExecuteOrderTest {

  private static final String MSG =
      "One or more of the following authn services are required to invoke this tool: ";
  private static final String TYPEMSG =
      "Parameter 'count' expected type 'integer' but got 'String'.";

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

  private static ToolDefinition.Parameter qParam() {
    return new ToolDefinition.Parameter("q", "string", true, "q", List.of());
  }

  private static ToolDefinition.Parameter countParam() {
    return new ToolDefinition.Parameter("count", "integer", false, "count", List.of());
  }

  private static ToolDefinition.Parameter dynParam() {
    return new ToolDefinition.Parameter("dyn", "string", false, "dyn", List.of());
  }

  private static ToolDefinition.Parameter emailParam() {
    return new ToolDefinition.Parameter("email", "string", false, "email", List.of("a"));
  }

  private static ToolDefinition baseDef() {
    return new ToolDefinition(
        "d", List.of(qParam(), countParam(), dynParam(), emailParam()), List.of());
  }

  private static String missing(String param) {
    return String.format("Missing required parameter '%s' for tool 't'.", param);
  }

  private static String authMsg(String param, String services) {
    return String.format(
        "Cannot provide parameter '%s' of tool 't': its value is provided by authentication"
            + " service(s) %s.",
        param, services);
  }

  private void assertRejected(Tool tool, Map<String, Object> args, String expectedMessage) {
    CompletionException ex =
        assertThrows(CompletionException.class, () -> tool.execute(args).join());
    IllegalArgumentException cause =
        assertInstanceOf(IllegalArgumentException.class, ex.getCause());
    assertEquals(expectedMessage, cause.getMessage());
    verifyNoInteractions(client);
  }

  @Test
  void validCall_runsSupplierThenGetterThenClient() {
    List<String> events = Collections.synchronizedList(new ArrayList<>());
    when(client.invokeTool(anyString(), anyMap(), anyMap()))
        .thenAnswer(
            inv -> {
              events.add("client");
              capturedArgs.set(new HashMap<>(inv.getArgument(1)));
              capturedHeaders.set(new HashMap<>(inv.getArgument(2)));
              return CompletableFuture.completedFuture(
                  new ToolResult(List.of(new ToolResult.Content("text", "ok")), false));
            });

    Tool tool =
        new Tool("t", baseDef(), client)
            .bindParam(
                "dyn",
                (Supplier<Object>)
                    () -> {
                      events.add("supplier");
                      return "val";
                    })
            .addAuthTokenGetter(
                "a",
                () -> {
                  events.add("getter");
                  return CompletableFuture.completedFuture("tok-a");
                });

    tool.execute(Map.of("q", "x")).join();

    assertEquals(List.of("supplier", "getter", "client"), events);
    assertEquals(Map.of("q", "x", "dyn", "val"), capturedArgs.get());
    assertEquals(Map.of("a_token", "tok-a"), capturedHeaders.get());
  }

  private static Stream<Arguments> invalidArgumentsCases() {
    Map<String, Object> qxEmailNull = new HashMap<>();
    qxEmailNull.put("q", "x");
    qxEmailNull.put("email", null);

    Map<String, Object> qNull = new HashMap<>();
    qNull.put("q", null);

    return Stream.of(
        Arguments.of("missingRequired", Map.of(), missing("q")),
        Arguments.of("wrongType", Map.of("q", "x", "count", "not-an-int"), TYPEMSG),
        Arguments.of(
            "authParamString", Map.of("q", "x", "email", "spoof"), authMsg("email", "[a]")),
        Arguments.of("authParamNull", qxEmailNull, authMsg("email", "[a]")),
        Arguments.of("requiredNull", qNull, missing("q")));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("invalidArgumentsCases")
  void invalidArguments_failBeforeSupplierAndGetterRun(
      String label, Map<String, Object> args, String expectedMessage) {
    AtomicInteger supplierCalls = new AtomicInteger();
    AtomicInteger getterCalls = new AtomicInteger();
    Tool tool =
        new Tool("t", baseDef(), client)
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
                });

    assertRejected(tool, args, expectedMessage);
    assertEquals(0, supplierCalls.get());
    assertEquals(0, getterCalls.get());
  }

  @Test
  void validationError_winsOverFailingSupplierAndFailingGetter() {
    Tool tool =
        new Tool("t", baseDef(), client)
            .bindParam(
                "dyn",
                (Supplier<Object>)
                    () -> {
                      throw new IllegalStateException("supplier boom");
                    })
            .addAuthTokenGetter(
                "a",
                () -> CompletableFuture.failedFuture(new IllegalStateException("getter boom")));

    assertRejected(tool, Map.of(), missing("q"));
  }

  private static Stream<Arguments> errorPrecedenceCases() {
    List<ToolDefinition.Parameter> order1 = List.of(countParam(), emailParam(), qParam());
    List<ToolDefinition.Parameter> order2 = List.of(qParam(), emailParam(), countParam());

    Map<String, Object> qNullEmailSpoof = new HashMap<>();
    qNullEmailSpoof.put("q", null);
    qNullEmailSpoof.put("email", "spoof");

    Map<String, Object> qNull = new HashMap<>();
    qNull.put("q", null);

    return Stream.of(
        Arguments.of("order1_countBad", order1, Map.of("count", "bad"), missing("q")),
        Arguments.of("order1_emailSpoof", order1, Map.of("email", "spoof"), missing("q")),
        Arguments.of(
            "order1_countBadAndEmailSpoof",
            order1,
            Map.of("q", "x", "count", "bad", "email", "spoof"),
            authMsg("email", "[a]")),
        Arguments.of("order1_qNullAndEmailSpoof", order1, qNullEmailSpoof, authMsg("email", "[a]")),
        Arguments.of("order1_qNull", order1, qNull, missing("q")),
        Arguments.of("order2_countBad", order2, Map.of("count", "bad"), missing("q")),
        Arguments.of("order2_emailSpoof", order2, Map.of("email", "spoof"), missing("q")),
        Arguments.of(
            "order2_countBadAndEmailSpoof",
            order2,
            Map.of("q", "x", "count", "bad", "email", "spoof"),
            authMsg("email", "[a]")),
        Arguments.of("order2_qNullAndEmailSpoof", order2, qNullEmailSpoof, authMsg("email", "[a]")),
        Arguments.of("order2_qNull", order2, qNull, missing("q")));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("errorPrecedenceCases")
  void errorPrecedence_isPresenceThenAuthParameterThenValue(
      String label,
      List<ToolDefinition.Parameter> manifestOrder,
      Map<String, Object> args,
      String expectedMessage) {
    Tool tool =
        new Tool("t", new ToolDefinition("d", manifestOrder, List.of()), client)
            .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a"));

    assertRejected(tool, args, expectedMessage);
  }

  @Test
  void preProcessorSuppliesRequiredParameter_callSucceeds() {
    Tool tool =
        new Tool("t", baseDef(), client)
            .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a"))
            .addPreProcessor(
                (name, args) -> {
                  Map<String, Object> updated = new HashMap<>(args);
                  updated.put("q", "from-pre");
                  return CompletableFuture.completedFuture(updated);
                });

    tool.execute(Map.of()).join();

    assertEquals("from-pre", capturedArgs.get().get("q"));
  }

  @Test
  void unmetAuthRequirement_winsOverInvalidArgumentsAndSkipsPreProcessors() {
    AtomicInteger preCalls = new AtomicInteger();
    AtomicInteger supplierCalls = new AtomicInteger();
    Tool tool =
        new Tool("t", baseDef(), client)
            .addPreProcessor(
                (name, args) -> {
                  preCalls.incrementAndGet();
                  return CompletableFuture.completedFuture(args);
                })
            .bindParam(
                "dyn",
                (Supplier<Object>)
                    () -> {
                      supplierCalls.incrementAndGet();
                      return "val";
                    });

    CompletionException ex =
        assertThrows(
            CompletionException.class,
            () -> tool.execute(Map.of("email", "spoof", "count", "bad")).join());
    McpException cause = assertInstanceOf(McpException.class, ex.getCause());
    assertEquals(MSG + "a", cause.getMessage());
    assertEquals(0, preCalls.get());
    assertEquals(0, supplierCalls.get());
    verifyNoInteractions(client);
  }

  @Test
  void boundValueResolvingToNull_isNotSent() {
    Tool withNullSupplier =
        new Tool("t", baseDef(), client)
            .bindParam("dyn", (Supplier<Object>) () -> null)
            .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a"));
    withNullSupplier.execute(Map.of("q", "x")).join();
    assertEquals(Map.of("q", "x"), capturedArgs.get());

    Tool withNullValue =
        new Tool("t", baseDef(), client)
            .bindParam("dyn", (Object) null)
            .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a"));
    withNullValue.execute(Map.of("q", "x")).join();
    assertEquals(Map.of("q", "x"), capturedArgs.get());
  }

  @Test
  void boundValueOverridesCallerValue_andUnknownKeysPassThrough() {
    Tool tool =
        new Tool("t", baseDef(), client)
            .bindParam("dyn", "bound")
            .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a"));

    tool.execute(Map.of("q", "x", "dyn", "caller", "extra", 1)).join();

    assertEquals(Map.of("q", "x", "dyn", "bound", "extra", 1), capturedArgs.get());
  }

  @Test
  void defaults_injectedForOrdinaryParameters_neverForAuthParameters() {
    ToolDefinition.Parameter qWithDefault =
        new ToolDefinition.Parameter("q", "string", true, "q", List.of(), "dflt");
    ToolDefinition.Parameter emailWithDefault =
        new ToolDefinition.Parameter(
            "email", "string", true, "email", List.of("a"), "e@example.com");
    Tool tool =
        new Tool(
                "t",
                new ToolDefinition("d", List.of(qWithDefault, emailWithDefault), List.of()),
                client)
            .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a"));

    tool.execute(Map.of()).join();
    assertEquals(Map.of("q", "dflt"), capturedArgs.get());

    Map<String, Object> nullQ = new HashMap<>();
    nullQ.put("q", null);
    tool.execute(nullQ).join();
    assertEquals(Map.of("q", "dflt"), capturedArgs.get());
  }

  @Test
  void clientThrowingSynchronously_failsReturnedFuture() {
    when(client.invokeTool(anyString(), anyMap(), anyMap()))
        .thenThrow(new IllegalStateException("sync boom"));
    Tool tool = new Tool("t", new ToolDefinition("d", List.of(qParam()), List.of()), client);

    CompletableFuture<ToolResult> future = tool.execute(Map.of("q", "x"));

    CompletionException ex = assertThrows(CompletionException.class, future::join);
    IllegalStateException cause = assertInstanceOf(IllegalStateException.class, ex.getCause());
    assertEquals("sync boom", cause.getMessage());
  }

  @Test
  void executeWithNullArgs_throwsSynchronouslyOnlyAfterAuthCheckPasses() {
    Tool openTool = new Tool("t", new ToolDefinition("d", List.of(), List.of()), client);
    assertThrows(NullPointerException.class, () -> openTool.execute(null));
    verifyNoInteractions(client);

    Tool authedTool = new Tool("t", new ToolDefinition("d", List.of(), List.of("a")), client);
    CompletableFuture<ToolResult> future = assertDoesNotThrow(() -> authedTool.execute(null));
    CompletionException ex = assertThrows(CompletionException.class, future::join);
    McpException cause = assertInstanceOf(McpException.class, ex.getCause());
    assertEquals(MSG + "a", cause.getMessage());
    verifyNoInteractions(client);
  }

  @Test
  void failingBoundSupplier_skipsTokenGettersAndClient() {
    AtomicInteger getterCalls = new AtomicInteger();
    Tool tool =
        new Tool("t", baseDef(), client)
            .bindParam(
                "dyn",
                (Supplier<Object>)
                    () -> {
                      throw new IllegalStateException("supplier boom");
                    })
            .addAuthTokenGetter(
                "a",
                () -> {
                  getterCalls.incrementAndGet();
                  return CompletableFuture.completedFuture("tok-a");
                });

    CompletionException ex =
        assertThrows(CompletionException.class, () -> tool.execute(Map.of("q", "x")).join());
    IllegalStateException cause = assertInstanceOf(IllegalStateException.class, ex.getCause());
    assertEquals("supplier boom", cause.getMessage());
    assertEquals(0, getterCalls.get());
    verifyNoInteractions(client);
  }

  @Test
  void postProcessors_runInOrderAfterSuccess_andAreSkippedAfterAnyFailure() {
    List<String> events = Collections.synchronizedList(new ArrayList<>());
    when(client.invokeTool(anyString(), anyMap(), anyMap()))
        .thenAnswer(
            inv -> {
              events.add("client");
              return CompletableFuture.completedFuture(
                  new ToolResult(List.of(new ToolResult.Content("text", "ok")), false));
            });

    Tool successTool =
        new Tool("t", baseDef(), client)
            .bindParam(
                "dyn",
                (Supplier<Object>)
                    () -> {
                      events.add("supplier");
                      return "val";
                    })
            .addAuthTokenGetter(
                "a",
                () -> {
                  events.add("getter");
                  return CompletableFuture.completedFuture("tok-a");
                })
            .addPostProcessor(
                (name, res) -> {
                  events.add("post1");
                  return CompletableFuture.completedFuture(res);
                })
            .addPostProcessor(
                (name, res) -> {
                  events.add("post2");
                  return CompletableFuture.completedFuture(res);
                });

    successTool.execute(Map.of("q", "x")).join();
    assertEquals(
        List.of("client", "post1", "post2"), events.subList(events.size() - 3, events.size()));

    AtomicInteger postCalls = new AtomicInteger();
    ToolPostProcessor countingPost1 =
        (name, res) -> {
          postCalls.incrementAndGet();
          return CompletableFuture.completedFuture(res);
        };
    ToolPostProcessor countingPost2 =
        (name, res) -> {
          postCalls.incrementAndGet();
          return CompletableFuture.completedFuture(res);
        };

    List<Tool> failureTools =
        List.of(
            new Tool("t", baseDef(), client),
            new Tool("t", baseDef(), client)
                .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a"))
                .addPreProcessor(
                    (name, args) -> CompletableFuture.failedFuture(new RuntimeException("pre"))),
            new Tool("t", baseDef(), client)
                .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a")),
            new Tool("t", baseDef(), client)
                .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a"))
                .bindParam(
                    "dyn",
                    (Supplier<Object>)
                        () -> {
                          throw new IllegalStateException("sup");
                        }),
            new Tool("t", baseDef(), client)
                .addAuthTokenGetter(
                    "a", () -> CompletableFuture.failedFuture(new IllegalStateException("get"))),
            new Tool("t", baseDef(), mockFailedClient())
                .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a")));

    List<Map<String, Object>> failureArgs =
        List.of(
            Map.of("q", "x"),
            Map.of("q", "x"),
            Map.of(),
            Map.of("q", "x"),
            Map.of("q", "x"),
            Map.of("q", "x"));

    List<Class<? extends Throwable>> expectedTypes =
        List.of(
            McpException.class,
            RuntimeException.class,
            IllegalArgumentException.class,
            IllegalStateException.class,
            IllegalStateException.class,
            RuntimeException.class);
    List<String> expectedMessages =
        List.of(MSG + "a", "pre", missing("q"), "sup", "get", "rpc boom");

    for (int i = 0; i < failureTools.size(); i++) {
      Tool t = failureTools.get(i).addPostProcessor(countingPost1).addPostProcessor(countingPost2);
      Map<String, Object> args = failureArgs.get(i);
      CompletionException ex =
          assertThrows(CompletionException.class, () -> t.execute(args).join());
      assertEquals(expectedTypes.get(i), ex.getCause().getClass());
      assertEquals(expectedMessages.get(i), ex.getCause().getMessage());
      assertEquals(0, postCalls.get(), "Post-processors must be skipped on failure index " + i);
    }
  }

  private static McpToolboxClient mockFailedClient() {
    McpToolboxClient failing = mock(McpToolboxClient.class);
    when(failing.invokeTool(anyString(), anyMap(), anyMap()))
        .thenReturn(CompletableFuture.failedFuture(new RuntimeException("rpc boom")));
    return failing;
  }

  @Test
  void requiredParameterWithDefault_isNotAPresenceError_soAuthParameterErrorWins() {
    ToolDefinition.Parameter qWithDefault =
        new ToolDefinition.Parameter("q", "string", true, "q", List.of(), "dflt");
    Tool tool =
        new Tool(
                "t",
                new ToolDefinition("d", List.of(qWithDefault, emailParam()), List.of()),
                client)
            .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a"));

    assertRejected(tool, Map.of("email", "spoof"), authMsg("email", "[a]"));
  }
}
