package com.hmydk.aigit.service.impl;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Request-shaping tests for the OpenCode Go provider.
 */
class OpenCodeGoServiceTest {

    @Test
    void formatsSessionIdAsThreeDigitsWithLeadingZeros() {
        assertEquals("idea-git-commit-gen-1700000000000-007",
                OpenCodeGoService.formatSessionId(1_700_000_000_000L, 7));
        assertEquals("idea-git-commit-gen-1700000000000-000",
                OpenCodeGoService.formatSessionId(1_700_000_000_000L, 0));
        assertEquals("idea-git-commit-gen-1700000000000-999",
                OpenCodeGoService.formatSessionId(1_700_000_000_000L, 999));
    }

    @Test
    void generatedSessionIdMatchesExpectedFormat() {
        assertTrue(OpenCodeGoService.newSessionId().matches("idea-git-commit-gen-\\d+-\\d{3}"));
    }

    @Test
    void requestHeadersCarryApiKeyAndSessionWithoutBearer() {
        OpenCodeGoService service = new OpenCodeGoService();
        Map<String, String> headers = service.requestHeaders("sk-test");

        assertEquals("sk-test", headers.get("x-api-key"));
        assertTrue(headers.get("x-opencode-session").matches("idea-git-commit-gen-\\d+-\\d{3}"));
        assertFalse(service.addBearerAuthorization());
    }

    @Test
    void requestHeadersTolerateNullApiKey() {
        assertEquals("", new OpenCodeGoService().requestHeaders(null).get("x-api-key"));
    }
}
