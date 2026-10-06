package com.lankaautocare.api.service.ai;

import com.lankaautocare.api.service.ai.AiProvider.AiReply;
import com.lankaautocare.api.service.ai.AiProvider.AiRequest;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

// Talks to the real Ollama on this machine. Skipped in normal builds because loading
// the model takes ~30 s; run with:  mvn test -Dtest=OllamaProviderLiveTest -Dai.live=true
class OllamaProviderLiveTest {

    private OllamaProvider provider;

    @BeforeEach
    void setUp() {
        Assumptions.assumeTrue(Boolean.getBoolean("ai.live"), "live AI test not requested");
        provider = new OllamaProvider();
        ReflectionTestUtils.setField(provider, "url", "http://localhost:11434");
        ReflectionTestUtils.setField(provider, "model", System.getProperty("ai.model", "phi3"));
        ReflectionTestUtils.setField(provider, "keepAlive", "0"); // unload straight after the test
        ReflectionTestUtils.setField(provider, "contextTokens", 2048);
        ReflectionTestUtils.setField(provider, "timeoutSeconds", 120);
        Assumptions.assumeTrue(provider.isAvailable(), "Ollama or the model is not available");
    }

    @Test
    void returnsJsonThatMatchesTheSchema() {
        Map<String, Object> schema = Map.of(
                "type", "object",
                "properties", Map.of("category", Map.of("type", "string",
                        "enum", List.of("FUEL", "FINANCE", "SERVICE", "WEB", "GENERAL"))),
                "required", List.of("category"));

        AiReply reply = provider.generate(new AiRequest(
                "Sort the customer complaint into one category: FUEL, FINANCE, SERVICE, WEB or GENERAL. Reply in JSON.",
                "I was charged twice for invoice INV-00231 on my card.", schema, 40));

        System.out.println("Ollama replied in " + reply.millis() + " ms: " + reply.text());
        assertEquals("ollama", reply.provider());
        assertTrue(reply.text().startsWith("{"), "expected JSON, got: " + reply.text());
        assertTrue(reply.text().contains("FINANCE"), "expected FINANCE, got: " + reply.text());
    }

    @Test
    void reportsAMissingModelAsUnavailable() {
        ReflectionTestUtils.setField(provider, "model", "no-such-model-xyz");
        ReflectionTestUtils.setField(provider, "checkedAt", 0L);
        assertFalse(provider.isAvailable());
    }
}
