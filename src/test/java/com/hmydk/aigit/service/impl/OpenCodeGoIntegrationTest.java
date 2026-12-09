package com.hmydk.aigit.service.impl;

import com.hmydk.aigit.config.ApiKeySettings;
import com.hmydk.aigit.constant.Constants;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import org.apache.commons.lang3.tuple.Pair;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * End-to-end checks for the OpenCode Go provider: authentication and session
 * headers must reach the server on both validation and streaming requests,
 * without an Authorization header, and the streamed content must be parsed.
 */
public class OpenCodeGoIntegrationTest extends BasePlatformTestCase {

    private HttpServer server;
    private String endpoint;
    private final BlockingQueue<Map<String, List<String>>> captured = new LinkedBlockingQueue<>();
    private ApiKeySettings.ModuleConfig previousConfig;
    private String previousModule;
    private String previousReasoningEffort;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            captured.add(snapshot(exchange.getRequestHeaders()));
            byte[] body = ("data: {\"id\":\"chatcmpl-test\",\"choices\":[{\"delta\":{\"content\":\"feat: opencode go\"}}]}\n\n"
                    + "data: [DONE]\n\n").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream; charset=UTF-8");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions";

        ApiKeySettings settings = ApiKeySettings.getInstance();
        previousConfig = settings.getModuleConfigs().get(Constants.OpenCodeGo);
        previousModule = settings.getSelectedModule();
        previousReasoningEffort = settings.getReasoningEffort();
        settings.getModuleConfigs().put(Constants.OpenCodeGo,
                new ApiKeySettings.ModuleConfig(endpoint, "test-key"));
        settings.setSelectedModule("test-model");
        settings.setReasoningEffort("");
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            ApiKeySettings settings = ApiKeySettings.getInstance();
            if (settings != null) {
                if (previousConfig == null) {
                    settings.getModuleConfigs().remove(Constants.OpenCodeGo);
                } else {
                    settings.getModuleConfigs().put(Constants.OpenCodeGo, previousConfig);
                }
                settings.setSelectedModule(previousModule);
                settings.setReasoningEffort(previousReasoningEffort);
            }
            if (server != null) {
                server.stop(0);
                server = null;
            }
        } finally {
            super.tearDown();
        }
    }

    public void testValidateConfigSendsOpenCodeHeaders() {
        Pair<Boolean, String> result = new OpenCodeGoService().validateConfig(validationConfig());
        assertTrue(result.getRight(), result.getLeft());

        Map<String, List<String>> headers = takeCaptured();
        assertEquals("Bearer test-key", first(headers, "Authorization"));
        assertNull(first(headers, "x-api-key"));
        assertTrue(first(headers, "x-opencode-session").matches("idea-git-commit-gen-\\d+-\\d{3}"));
    }

    public void testStreamingSendsHeadersAndParsesSseContent() throws Exception {
        List<String> chunks = new ArrayList<>();
        boolean[] completed = {false};

        new OpenCodeGoService().generateCommitMessageStream("write a commit message", chunks::add,
                error -> fail("unexpected error: " + error), () -> completed[0] = true);

        assertEquals("feat: opencode go", String.join("", chunks));
        assertTrue(completed[0]);
        Map<String, List<String>> headers = takeCaptured();
        assertEquals("Bearer test-key", first(headers, "Authorization"));
        assertNull(first(headers, "x-api-key"));
        assertTrue(first(headers, "x-opencode-session").matches("idea-git-commit-gen-\\d+-\\d{3}"));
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

    private Map<String, String> validationConfig() {
        return Map.of("url", endpoint, "module", "test-model", "apiKey", "test-key");
    }

    private Map<String, List<String>> takeCaptured() {
        Map<String, List<String>> headers = captured.poll();
        assertNotNull("the server did not receive a request", headers);
        return headers;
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
