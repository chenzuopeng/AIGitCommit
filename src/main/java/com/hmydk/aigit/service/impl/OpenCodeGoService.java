package com.hmydk.aigit.service.impl;

import com.hmydk.aigit.config.ApiKeySettings;
import com.hmydk.aigit.constant.Constants;
import com.hmydk.aigit.service.AIService;
import com.hmydk.aigit.util.OpenAIUtil;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

/**
 * OpenCode Go subscription service.
 *
 * <p>Uses the OpenAI chat-completions protocol but authenticates with the
 * {@code x-api-key} header instead of {@code Authorization: Bearer}. Every
 * request also carries a fresh {@code x-opencode-session} header of the form
 * {@code idea-git-commit-gen-{epoch millis}-{3 digits}}.</p>
 */
public class OpenCodeGoService implements AIService {

    static final String SESSION_HEADER = "x-opencode-session";
    static final String API_KEY_HEADER = "x-api-key";
    private static final String SESSION_PREFIX = "idea-git-commit-gen-";

    @Override
    public boolean generateByStream() {
        return true;
    }

    @Override
    public String generateCommitMessage(String content) {
        return "null";
    }

    @Override
    public void generateCommitMessageStream(String content, Consumer<String> onNext,
            Consumer<Throwable> onError, Runnable onComplete) throws Exception {
        ApiKeySettings.ModuleConfig config = ApiKeySettings.getInstance().getModuleConfigs().get(Constants.OpenCodeGo);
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
        return SESSION_PREFIX + timestamp + "-" + String.format(Locale.ROOT, "%03d", random);
    }
}
