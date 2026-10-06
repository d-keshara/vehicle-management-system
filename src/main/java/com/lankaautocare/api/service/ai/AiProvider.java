package com.lankaautocare.api.service.ai;

import java.util.Map;

// One AI back end: a free local model today, a paid cloud model once the system is
// sold. Features only ever talk to AiService, never to a provider, so moving to a
// different back end means adding one class and changing autocare.ai.provider.
public interface AiProvider {

    String OLLAMA = "ollama";

    // What a feature asks for.
    //   system      the task's fixed instructions
    //   prompt      this request's input
    //   jsonSchema  when set, the reply must be JSON matching it (null = plain text)
    //   maxTokens   cap on the reply length, so one request can't hog the model
    //   temperature 0 = the same input always gives the same answer (the default);
    //               higher lets a retry come out differently
    //   model       a different model for this task, or null for the provider's main one
    //               (small models differ: one may sort complaints better, another write better)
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
