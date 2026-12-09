# OpenCode Go Provider Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add an “OpenCode Go” AI provider that uses the OpenAI chat-completions protocol with `x-api-key` authentication and an automatically generated `x-opencode-session` header on every request.

**Architecture:** Extend `OpenAIUtil` and `AIService` with a generic extra-headers channel plus a switch for the default `Authorization: Bearer` header, then add a thin `OpenCodeGoService` that supplies `x-api-key` and a fresh session ID. Register the provider in `Constants` and `CommitMessageService`, updating the README and plugin description.

**Tech Stack:** Java 17, IntelliJ Platform 2024.1 APIs, Gson (platform-bundled), JUnit 5, `BasePlatformTestCase`, `com.sun.net.httpserver.HttpServer`.

**Spec:** `docs/superpowers/specs/2026-12-09-opencodego-provider-design.md`

## Global Constraints

- Default endpoint is exactly `https://opencode.ai/zen/go/v1/chat/completions`.
- Authentication header is exactly `x-api-key: {apiKey}`; this provider must not send `Authorization`.
- Session header is exactly `x-opencode-session: idea-git-commit-gen-{epoch millis}-{3 digits 000–999}`; generate a new value for every HTTP request, including “Check Config”.
- Model list for the provider is empty (`new String[]{""}`); users type the model ID in the editable combo box.
- No new runtime dependencies (the plugin ships without third-party jars); tests may use existing test-only libraries.
- Existing providers must keep byte-for-byte request semantics: no extra headers, still `Authorization: Bearer`.
- Work on a feature branch, e.g. `feat/opencode-go-provider`; commit after each task.

## Review Focus

- Empty or null API key: `requestHeaders(null)` must return an empty `x-api-key` value instead of throwing; pinned by a unit test in Task 2.
- Existing OpenAI-format providers: the default overload must still send `Authorization: Bearer {key}` and no new headers; pinned by Task 1's second integration test.
- Session random part: must always be exactly 3 digits, including leading zeros (`007`, `000`); pinned deterministically by `formatSessionId(…, 7)` tests in Task 2.
- Session freshness: two separate requests must carry different session values; pinned by the 5 ms-separated `validateConfig` calls in Task 2's integration test.
- No Bearer leakage for OpenCode Go: neither validation nor streaming may send `Authorization`; pinned by both Task 2 integration tests.

---

### Task 1: Generic request-header and auth plumbing

**Files:**
- Modify: `src/main/java/com/hmydk/aigit/util/OpenAIUtil.java`
- Modify: `src/main/java/com/hmydk/aigit/service/AIService.java`
- Test: `src/test/java/com/hmydk/aigit/util/OpenAIUtilHeaderIntegrationTest.java`

**Interfaces:**
- Consumes: nothing new.
- Produces (used by Task 2):
  - `OpenAIUtil.getHttpURLConnection(String url, String module, String apiKey, String textContent, String reasoningEffort, Map<String, String> extraHeaders, boolean addBearerAuthorization)`
  - `OpenAIUtil.getAIResponseStream(String client, String content, Consumer<String> onNext, Consumer<Throwable> onError, Runnable onComplete, Map<String, String> extraHeaders, boolean addBearerAuthorization)`
  - `AIService.requestHeaders(String apiKey)` returning `Map<String, String>` (default empty)
  - `AIService.addBearerAuthorization()` returning `boolean` (default `true`)

- [ ] **Step 1: Write the failing integration test**

Create `OpenAIUtilHeaderIntegrationTest` with a local `HttpServer` that snapshots request headers. Assert that the new overload sends the extra header without `Authorization`, and that the old 5-argument overload still sends `Authorization: Bearer`.

```java
public class OpenAIUtilHeaderIntegrationTest extends BasePlatformTestCase {
    private HttpServer server;
    private String endpoint;
    private final List<Map<String, List<String>>> captured = new CopyOnWriteArrayList<>();

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            captured.add(snapshot(exchange.getRequestHeaders()));
            byte[] body = "data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream; charset=UTF-8");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions";
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            if (server != null) {
                server.stop(0);
            }
        } finally {
            super.tearDown();
        }
    }

    public void testExtraHeadersAreSentAndBearerIsSuppressed() throws Exception {
        HttpURLConnection connection = OpenAIUtil.getHttpURLConnection(endpoint, "test-model", "test-key", "hi",
                null, Map.of("x-test-header", "test-value"), false);
        assertEquals(200, connection.getResponseCode());
        connection.disconnect();

        Map<String, List<String>> headers = captured.get(0);
        assertEquals("test-value", first(headers, "x-test-header"));
        assertNull(first(headers, "Authorization"));
    }

    public void testDefaultOverloadStillSendsBearerAuthorization() throws Exception {
        HttpURLConnection connection = OpenAIUtil.getHttpURLConnection(endpoint, "test-model", "test-key", "hi", null);
        assertEquals(200, connection.getResponseCode());
        connection.disconnect();

        assertEquals("Bearer test-key", first(captured.get(0), "Authorization"));
    }

    private static Map<String, List<String>> snapshot(Headers headers) {
        Map<String, List<String>> copy = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        headers.forEach((name, values) -> copy.put(name, List.copyOf(values)));
        return copy;
    }

    private static String first(Map<String, List<String>> headers, String name) {
        List<String> values = headers.get(name);
        return values == null || values.isEmpty() ? null : values.get(0);
    }
}
```

- [ ] **Step 2: Run the test to verify it fails**

Run: `./gradlew test --tests "com.hmydk.aigit.util.OpenAIUtilHeaderIntegrationTest"`
Expected: compilation failure because the 6-argument `getHttpURLConnection` overload does not exist.

- [ ] **Step 3: Implement the plumbing**

In `OpenAIUtil`:
- Change the existing `getHttpURLConnection(…, reasoningEffort)` signature body to delegate to the new overload with `Map.of()` and `true`.
- Add the new 6-argument overload. It always sets `Content-Type` and `Accept-Charset`; it sets `Authorization: Bearer {apiKey}` only when `addBearerAuthorization` is `true`; then it applies every entry of `extraHeaders` with `connection.setRequestProperty`.
- Change the existing `getAIResponseStream` 5-argument method to delegate to the new 7-argument overload with `Map.of()` and `true`.
- The new streaming overload passes both parameters through to `getHttpURLConnection`.

In `AIService`, add:

```java
default Map<String, String> requestHeaders(String apiKey) {
    return Map.of();
}

default boolean addBearerAuthorization() {
    return true;
}
```

Change the default `validateConfig` call to:

```java
connection = OpenAIUtil.getHttpURLConnection(config.get("url"), config.get("module"),
        config.get("apiKey"), "hi", reasoningEffort,
        requestHeaders(config.get("apiKey")), addBearerAuthorization());
```

- [ ] **Step 4: Run the test to verify it passes**

Run: `./gradlew test --tests "com.hmydk.aigit.util.OpenAIUtilHeaderIntegrationTest"`
Expected: PASS (2 tests).

- [ ] **Step 5: Run the full suite to verify no regressions**

Run: `./gradlew test`
Expected: BUILD SUCCESSFUL, all existing tests pass.

- [ ] **Step 6: Commit**

```bash
git add src/main/java/com/hmydk/aigit/util/OpenAIUtil.java \
        src/main/java/com/hmydk/aigit/service/AIService.java \
        src/test/java/com/hmydk/aigit/util/OpenAIUtilHeaderIntegrationTest.java
git commit -m "feat: add request-header and auth-scheme overrides for OpenAI-format providers"
```

---

### Task 2: OpenCode Go provider

**Files:**
- Create: `src/main/java/com/hmydk/aigit/service/impl/OpenCodeGoService.java`
- Modify: `src/main/java/com/hmydk/aigit/constant/Constants.java`
- Modify: `src/main/java/com/hmydk/aigit/service/CommitMessageService.java`
- Modify: `README.md:35-51`
- Modify: `src/main/resources/META-INF/plugin.xml:22-23`
- Test: `src/test/java/com/hmydk/aigit/service/impl/OpenCodeGoServiceTest.java`
- Test: `src/test/java/com/hmydk/aigit/service/impl/OpenCodeGoIntegrationTest.java`
- Test: `src/test/java/com/hmydk/aigit/service/CommitMessageServiceTest.java` (add two tests)

**Interfaces:**
- Consumes: Task 1's overloads and `AIService.requestHeaders(String)` / `addBearerAuthorization()`.
- Produces:
  - `Constants.OpenCodeGo` = `"OpenCode Go"`
  - `OpenCodeGoService implements AIService`
  - `static String OpenCodeGoService.newSessionId()`
  - `static String OpenCodeGoService.formatSessionId(long timestamp, int random)`
  - `public Map<String, String> OpenCodeGoService.requestHeaders(String apiKey)` containing `x-api-key` and `x-opencode-session`
  - `public boolean OpenCodeGoService.addBearerAuthorization()` returning `false`

- [ ] **Step 1: Write the failing tests**

**Unit tests** — `OpenCodeGoServiceTest` (package `com.hmydk.aigit.service.impl`, plain JUnit 5):

```java
@Test void formatsSessionIdAsThreeDigitsWithLeadingZeros() {
    assertEquals("idea-git-commit-gen-1700000000000-007",
            OpenCodeGoService.formatSessionId(1_700_000_000_000L, 7));
    assertEquals("idea-git-commit-gen-1700000000000-000",
            OpenCodeGoService.formatSessionId(1_700_000_000_000L, 0));
    assertEquals("idea-git-commit-gen-1700000000000-999",
            OpenCodeGoService.formatSessionId(1_700_000_000_000L, 999));
}

@Test void generatedSessionIdMatchesExpectedFormat() {
    assertTrue(OpenCodeGoService.newSessionId().matches("idea-git-commit-gen-\\d+-\\d{3}"));
}

@Test void requestHeadersCarryApiKeyAndSessionWithoutBearer() {
    OpenCodeGoService service = new OpenCodeGoService();
    Map<String, String> headers = service.requestHeaders("sk-test");

    assertEquals("sk-test", headers.get("x-api-key"));
    assertTrue(headers.get("x-opencode-session").matches("idea-git-commit-gen-\\d+-\\d{3}"));
    assertFalse(service.addBearerAuthorization());
}

@Test void requestHeadersTolerateNullApiKey() {
    assertEquals("", new OpenCodeGoService().requestHeaders(null).get("x-api-key"));
}
```

**Registration tests** — add to `CommitMessageServiceTest`:

```java
@Test void providesOpenCodeGoDefaults() {
    assertTrue(List.of(Constants.LLM_CLIENTS).contains(Constants.OpenCodeGo));
    assertArrayEquals(new String[]{""}, Constants.CLIENT_MODULES.get(Constants.OpenCodeGo));
    assertEquals("https://opencode.ai/zen/go/v1/chat/completions",
            Constants.moduleConfigs.get(Constants.OpenCodeGo).getUrl());
}

@Test void resolvesOpenCodeGoService() {
    assertTrue(CommitMessageService.getAIService(Constants.OpenCodeGo) instanceof OpenCodeGoService);
}
```

**Integration tests** — `OpenCodeGoIntegrationTest` (`BasePlatformTestCase`, local `HttpServer`). Configure `settings.getModuleConfigs().put(Constants.OpenCodeGo, new ModuleConfig(endpoint, "test-key"))` and `settings.setSelectedModule("test-model")` in `setUp`, restore them in `tearDown`. The handler snapshots headers into a `LinkedBlockingQueue` and returns:

```text
data: {"id":"chatcmpl-test","choices":[{"delta":{"content":"feat: opencode go"}}]}

data: [DONE]

```

Tests:

```java
public void testValidateConfigSendsOpenCodeHeaders() {
    Pair<Boolean, String> result = new OpenCodeGoService().validateConfig(Map.of(
            "url", endpoint, "module", "test-model", "apiKey", "test-key"));
    assertTrue(result.getRight(), result.getLeft());

    Map<String, List<String>> headers = takeCaptured();
    assertEquals("test-key", first(headers, "x-api-key"));
    assertTrue(first(headers, "x-opencode-session").matches("idea-git-commit-gen-\\d+-\\d{3}"));
    assertNull(first(headers, "Authorization"));
}

public void testStreamingSendsHeadersAndParsesSseContent() throws Exception {
    List<String> chunks = new ArrayList<>();
    boolean[] completed = {false};

    new OpenCodeGoService().generateCommitMessageStream("write a commit message", chunks::add,
            error -> fail("unexpected error: " + error), () -> completed[0] = true);

    assertEquals("feat: opencode go", String.join("", chunks));
    assertTrue(completed[0]);
    Map<String, List<String>> headers = takeCaptured();
    assertEquals("test-key", first(headers, "x-api-key"));
    assertTrue(first(headers, "x-opencode-session").matches("idea-git-commit-gen-\\d+-\\d{3}"));
    assertNull(first(headers, "Authorization"));
}

public void testEachRequestUsesAFreshSessionValue() throws Exception {
    OpenCodeGoService service = new OpenCodeGoService();
    assertTrue(service.validateConfig(validationConfig()).getLeft());
    Thread.sleep(5);
    assertTrue(service.validateConfig(validationConfig()).getLeft());

    String firstSession = first(takeCaptured(), "x-opencode-session");
    String secondSession = first(takeCaptured(), "x-opencode-session");
    assertFalse("session values must differ between requests", firstSession.equals(secondSession));
}
```

Reuse the `snapshot`/`first` helpers from Task 1's test.

- [ ] **Step 2: Run the tests to verify they fail**

Run: `./gradlew test --tests "com.hmydk.aigit.service.impl.OpenCodeGoServiceTest" --tests "com.hmydk.aigit.service.impl.OpenCodeGoIntegrationTest" --tests "com.hmydk.aigit.service.CommitMessageServiceTest"`
Expected: compilation failure because `Constants.OpenCodeGo` and `OpenCodeGoService` do not exist.

- [ ] **Step 3: Implement the provider**

`OpenCodeGoService` (package `com.hmydk.aigit.service.impl`):

```java
public class OpenCodeGoService implements AIService {
    static final String SESSION_HEADER = "x-opencode-session";
    static final String API_KEY_HEADER = "x-api-key";

    @Override public boolean generateByStream() { return true; }
    @Override public String generateCommitMessage(String content) { return "null"; }

    @Override
    public void generateCommitMessageStream(String content, Consumer<String> onNext,
            Consumer<Throwable> onError, Runnable onComplete) throws Exception {
        ApiKeySettings.ModuleConfig config =
                ApiKeySettings.getInstance().getModuleConfigs().get(Constants.OpenCodeGo);
        String apiKey = config == null || config.getApiKey() == null ? "" : config.getApiKey();
        OpenAIUtil.getAIResponseStream(Constants.OpenCodeGo, content, onNext, onError, onComplete,
                requestHeaders(apiKey), false);
    }

    @Override
    public boolean checkNecessaryModuleConfigIsRight() {
        return OpenAIUtil.checkNecessaryModuleConfigIsRight(Constants.OpenCodeGo);
    }

    @Override
    public Map<String, String> requestHeaders(String apiKey) {
        return Map.of(API_KEY_HEADER, apiKey == null ? "" : apiKey,
                SESSION_HEADER, newSessionId());
    }

    @Override
    public boolean addBearerAuthorization() {
        return false;
    }

    static String newSessionId() {
        return formatSessionId(System.currentTimeMillis(), ThreadLocalRandom.current().nextInt(1000));
    }

    static String formatSessionId(long timestamp, int random) {
        return "idea-git-commit-gen-" + timestamp + "-"
                + String.format(Locale.ROOT, "%03d", random);
    }
}
```

`Constants` registration (exact values):
- `public static final String OpenCodeGo = "OpenCode Go";`
- Add `OpenCodeGo` to `LLM_CLIENTS` immediately after `OpenAI_Compatible`.
- `CLIENT_MODULES.put(OpenCodeGo, new String[]{""});`
- `moduleConfigs.put(OpenCodeGo, new ApiKeySettings.ModuleConfig("https://opencode.ai/zen/go/v1/chat/completions", ""));`
- `CLIENT_HELP_URLS.put(Constants.OpenCodeGo, "https://opencode.ai/zen");`
- Add a `getHelpText` case stating: OpenAI-compatible OpenCode Go subscription; paste the OpenCode Zen API key (sent as `x-api-key`); enter the model ID manually; the plugin adds `x-opencode-session` automatically.
- Leave `supportsReasoningEffort` unchanged (OpenCode Go is OpenAI-format and therefore supported).

`CommitMessageService.getAIService` gains `case Constants.OpenCodeGo -> new OpenCodeGoService();` and the matching import.

- [ ] **Step 4: Run the tests to verify they pass**

Run: `./gradlew test --tests "com.hmydk.aigit.service.impl.OpenCodeGoServiceTest" --tests "com.hmydk.aigit.service.impl.OpenCodeGoIntegrationTest" --tests "com.hmydk.aigit.service.CommitMessageServiceTest"`
Expected: PASS.

- [ ] **Step 5: Update the documentation**

- `README.md` supported-provider list: add `- [OpenCode Go](https://opencode.ai/zen) (OpenAI-compatible subscription; sends the required x-opencode-session header automatically)`.
- `plugin.xml` description line listing supported services: add `OpenCode Go`.

- [ ] **Step 6: Run the full suite**

Run: `./gradlew test`
Expected: BUILD SUCCESSFUL, all tests pass.

- [ ] **Step 7: Commit**

```bash
git add src/main/java/com/hmydk/aigit/constant/Constants.java \
        src/main/java/com/hmydk/aigit/service/impl/OpenCodeGoService.java \
        src/main/java/com/hmydk/aigit/service/CommitMessageService.java \
        src/test/java/com/hmydk/aigit/service/impl/OpenCodeGoServiceTest.java \
        src/test/java/com/hmydk/aigit/service/impl/OpenCodeGoIntegrationTest.java \
        src/test/java/com/hmydk/aigit/service/CommitMessageServiceTest.java \
        README.md src/main/resources/META-INF/plugin.xml
git commit -m "feat: add OpenCode Go provider with x-api-key and session header"
```
