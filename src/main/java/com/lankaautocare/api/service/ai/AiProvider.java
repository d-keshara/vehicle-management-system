package com.lankaautocare.api.service.ai;

import java.util.Map;

public interface AiProvider {

    String OLLAMA = "ollama";

    record AiRequest(String system, String prompt, Map<String, Object> jsonSchema, int maxTokens, double temperature, String model) {
        public AiRequest(String system, String prompt, Map<String, Object> jsonSchema, int maxTokens) {
            this(system, prompt, jsonSchema, maxTokens, 0, null);
        }
    }

    record AiReply(String text, String provider, String model, long millis) {}

    // Matched against autocare.ai.provider.
    String name();

    String model();

    // Whether the back end is reachable and the model is installed. Must answer quickly.
    boolean isAvailable();

    // Loads the model ahead of the first real request. Nothing to do for a cloud API.
    default void warmUp() {}

    // Throws on any failure; AiService turns failures into "no answer".
    AiReply generate(AiRequest request);
}
