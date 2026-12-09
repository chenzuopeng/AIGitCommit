package com.hmydk.aigit.util;

import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Verifies the generic request-header and authorization overrides used by
 * OpenAI-format providers. Existing providers must keep sending
 * {@code Authorization: Bearer}; providers such as OpenCode Go pass their own
 * headers and suppress the Bearer header.
 */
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
