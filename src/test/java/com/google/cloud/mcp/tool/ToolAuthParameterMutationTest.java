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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.google.cloud.mcp.McpToolboxClient;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(10)
class ToolAuthParameterMutationTest {

  private static final ToolDefinition.Parameter LEAK =
      new ToolDefinition.Parameter(
          "email", "string", false, "dup", List.of(), "leaked@example.com");

  private static final String AUTHMSG =
      "Cannot provide parameter 'email' of tool 't': its value is provided by authentication"
          + " service(s) [a].";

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

  private Tool baseTool() {
    ToolDefinition.Parameter q = new ToolDefinition.Parameter("q", "string", false, "q", List.of());
    ToolDefinition.Parameter email =
        new ToolDefinition.Parameter("email", "string", true, "email", List.of("a"));
    return new Tool(
            "t", new ToolDefinition("d", new ArrayList<>(List.of(q, email)), List.of()), client)
        .addAuthTokenGetter("a", () -> CompletableFuture.completedFuture("tok-a"));
  }

  @Test
  void entryReAddedToReturnedDefinition_defaultIsNeverSent() {
    Tool base = baseTool();
    base.definition().parameters().add(LEAK);

    base.execute(Map.of()).join();

    verify(client, times(1)).invokeTool(anyString(), anyMap(), anyMap());
    assertEquals(Map.of(), capturedArgs.get());
    assertEquals(Map.of("a_token", "tok-a"), capturedHeaders.get());
  }

  @Test
  void requiredEntryReAddedToReturnedDefinition_isNotEnforced() {
    Tool base = baseTool();
    base.definition()
        .parameters()
        .add(new ToolDefinition.Parameter("email", "string", true, "dup", List.of()));

    base.execute(Map.of()).join();

    verify(client, times(1)).invokeTool(anyString(), anyMap(), anyMap());
    assertEquals(Map.of(), capturedArgs.get());
  }

  @Test
  void entryReAdded_suppliedArgumentIsStillRejected() {
    Tool base = baseTool();
    base.definition().parameters().add(LEAK);

    CompletionException ex =
        assertThrows(CompletionException.class, () -> base.execute(Map.of("email", "x")).join());
    IllegalArgumentException cause =
        assertInstanceOf(IllegalArgumentException.class, ex.getCause());
    assertEquals(AUTHMSG, cause.getMessage());
    verifyNoInteractions(client);
  }

  @Test
  void entryReAdded_derivedToolsAlsoIgnoreIt() {
    Tool base = baseTool();
    base.definition().parameters().add(LEAK);

    Tool d1 = base.bindParam("q", "v");
    Tool d2 = base.addPreProcessor((n, a) -> CompletableFuture.completedFuture(a));
    Tool d3 = base.addPostProcessor((n, r) -> CompletableFuture.completedFuture(r));

    d1.execute(Map.of()).join();
    assertEquals(Map.of("q", "v"), capturedArgs.get());

    d2.execute(Map.of()).join();
    assertEquals(Map.of(), capturedArgs.get());

    d3.execute(Map.of()).join();
    assertEquals(Map.of(), capturedArgs.get());
  }

  private List<Tool> fiveDerivedTools(Tool base) {
    return List.of(
        base.bindParam("q", "v"),
        base.bindParam("q", (Supplier<Object>) () -> "v"),
        base.addPreProcessor((n, a) -> CompletableFuture.completedFuture(a)),
        base.addPostProcessor((n, r) -> CompletableFuture.completedFuture(r)),
        base.addAuthTokenGetter("other", () -> CompletableFuture.completedFuture("tok-o")));
  }

  @Test
  void entryReAdded_everyDerivationPathIgnoresItsDefault() {
    Tool base = baseTool();
    base.definition().parameters().add(LEAK);
    List<Tool> derived = fiveDerivedTools(base);

    for (int i = 0; i < derived.size(); i++) {
      derived.get(i).execute(Map.of()).join();
      assertEquals(i < 2 ? Map.of("q", "v") : Map.of(), capturedArgs.get());
      if (i == 4) {
        assertEquals(Map.of("a_token", "tok-a", "other_token", "tok-o"), capturedHeaders.get());
      }
    }
  }

  @Test
  void entryReAdded_derivedToolsStillRejectSuppliedArgument() {
    Tool base = baseTool();
    base.definition().parameters().add(LEAK);

    for (Tool variant : fiveDerivedTools(base)) {
      CompletionException ex =
          assertThrows(
              CompletionException.class, () -> variant.execute(Map.of("email", "x")).join());
      IllegalArgumentException cause =
          assertInstanceOf(IllegalArgumentException.class, ex.getCause());
      assertEquals(AUTHMSG, cause.getMessage());
    }
    verifyNoInteractions(client);
  }

  @Test
  void requiredEntryReAdded_derivedToolsDoNotEnforceIt() {
    Tool base = baseTool();
    base.definition()
        .parameters()
        .add(new ToolDefinition.Parameter("email", "string", true, "dup", List.of()));
    List<Tool> derived = fiveDerivedTools(base);

    for (int i = 0; i < derived.size(); i++) {
      derived.get(i).execute(Map.of()).join();
      assertEquals(i < 2 ? Map.of("q", "v") : Map.of(), capturedArgs.get());
    }
    verify(client, times(5)).invokeTool(anyString(), anyMap(), anyMap());
  }

  @Test
  void wrongTypedEntryReAdded_isNotTypeChecked() {
    Tool base = baseTool();
    base.definition()
        .parameters()
        .add(
            new ToolDefinition.Parameter("email", "integer", true, "dup", List.of(), "not-an-int"));

    base.execute(Map.of()).join();

    verify(client, times(1)).invokeTool(anyString(), anyMap(), anyMap());
    assertEquals(Map.of(), capturedArgs.get());
  }
}
