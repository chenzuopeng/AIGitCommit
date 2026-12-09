package com.hmydk.aigit.service;

import com.hmydk.aigit.config.ApiKeySettings;
import com.hmydk.aigit.util.OpenAIUtil;
import org.apache.commons.lang3.tuple.Pair;

import java.net.HttpURLConnection;
import java.util.Map;
import java.util.function.Consumer;

/**
 * AIService
 *
 * @author hmydk
 */
public interface AIService {

    boolean generateByStream();

    String generateCommitMessage(String content) throws Exception;

    void generateCommitMessageStream(String content, Consumer<String> onNext, Consumer<Throwable> onError, Runnable onComplete) throws Exception;

    boolean checkNecessaryModuleConfigIsRight();

    /**
     * Extra request headers for providers that need more than Bearer authentication
     * (for example OpenCode Go's {@code x-api-key} and session headers).
     */
    default Map<String, String> requestHeaders(String apiKey) {
        return Map.of();
    }

    /**
     * Whether to send the default {@code Authorization: Bearer {apiKey}} header.
     * Providers that authenticate with another header override this to {@code false}.
     */
    default boolean addBearerAuthorization() {
        return true;
    }


    default Pair<Boolean, String> validateConfig(Map<String, String> config) {
        HttpURLConnection connection = null;
        try {
            ApiKeySettings settings = ApiKeySettings.getInstance();
            String reasoningEffort = settings == null ? null : settings.getReasoningEffort();
            connection = OpenAIUtil.getHttpURLConnection(config.get("url"), config.get("module"),
                    config.get("apiKey"), "hi", reasoningEffort,
                    requestHeaders(config.get("apiKey")), addBearerAuthorization());
            if (connection.getResponseCode() != 200) {
                // 读取错误响应
                StringBuilder response = new StringBuilder();
                try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(connection.getErrorStream()))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        response.append(line);
                    }
                }
                return Pair.of(false, response.toString());
            }
        } catch (Exception e) {
            return Pair.of(false, e.getMessage());
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
        
        return Pair.of(true, "");
    }
}
