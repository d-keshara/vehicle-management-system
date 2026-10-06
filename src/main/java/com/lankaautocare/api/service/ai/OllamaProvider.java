package com.lankaautocare.api.service.ai;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// A model running on this machine through Ollama (https://ollama.com): free, and
// customer data never leaves the laptop. Tuned to stay light on a 4 GB laptop GPU —
// small context window, capped reply length, and the model is unloaded after a few
// idle minutes (keep-alive) so its memory goes back to the rest of the system.
@Component
public class OllamaProvider implements AiProvider {

    // How long a reachability check is trusted before asking Ollama again.
    private static final long AVAILABILITY_TTL_MS = 30_000;

    @Value("${autocare.ai.ollama.url:http://localhost:11434}")
    private String url;

    @Value("${autocare.ai.model:phi3}")
    private String model;

    @Value("${autocare.ai.keep-alive:10m}")
    private String keepAlive;

    // A model used for one task only is unloaded sooner, so the main model gets its memory back.
    @Value("${autocare.ai.secondary-keep-alive:1m}")
    private String secondaryKeepAlive;

    @Value("${autocare.ai.context-tokens:2048}")
    private int contextTokens;

    @Value("${autocare.ai.timeout-seconds:60}")
    private int timeoutSeconds;

    private volatile RestClient client;
    private volatile boolean available;
    private volatile long checkedAt;

    @Override
    public String name() {
        return OLLAMA;
    }

    @Override
    public String model() {
        return model;
    }

    @Override
    public boolean isAvailable() {
        long now = System.currentTimeMillis();
        if (now - checkedAt < AVAILABILITY_TTL_MS) return available;
        boolean found = false;
        try {
            Map<?, ?> tags = client().get().uri("/api/tags").retrieve().body(Map.class);
            if (tags != null && tags.get("models") instanceof List<?> models) {
                for (Object m : models) {
                    if (m instanceof Map<?, ?> entry && isOurModel(String.valueOf(entry.get("name")))) {
                        found = true;
                        break;
                    }
                }
            }
        } catch (Exception e) {
            found = false; // Ollama not running
        }
        available = found;
        checkedAt = now;
        return found;
    }

    @Override
    public void warmUp() {
        // An empty prompt makes Ollama load the model without generating anything.
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("prompt", "");
        body.put("keep_alive", keepAlive);
        // Same context size as real requests, or Ollama reloads the model on the first one.
        body.put("options", Map.of("num_ctx", contextTokens));
        client().post().uri("/api/generate").contentType(MediaType.APPLICATION_JSON).body(body).retrieve().toBodilessEntity();
    }

    @Override
    public AiReply generate(AiRequest request) {
        List<Map<String, String>> messages = new ArrayList<>();
        if (request.system() != null && !request.system().isBlank())
            messages.add(Map.of("role", "system", "content", request.system()));
        messages.add(Map.of("role", "user", "content", request.prompt() == null ? "" : request.prompt()));

        boolean main = request.model() == null || request.model().isBlank() || request.model().equals(model);
        String useModel = main ? model : request.model();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", useModel);
        body.put("messages", messages);
        body.put("stream", false);
        body.put("keep_alive", main ? keepAlive : secondaryKeepAlive);
        if (request.jsonSchema() != null) body.put("format", request.jsonSchema());
        body.put("options", Map.of("temperature", request.temperature(), "num_ctx", contextTokens, "num_predict", request.maxTokens()));

        long started = System.currentTimeMillis();
        Map<?, ?> response = client().post().uri("/api/chat").contentType(MediaType.APPLICATION_JSON)
                .body(body).retrieve().body(Map.class);
        long millis = System.currentTimeMillis() - started;

        String text = null;
        if (response != null && response.get("message") instanceof Map<?, ?> message
                && message.get("content") instanceof String content) {
            text = content.trim();
        }
        if (text == null || text.isEmpty()) throw new IllegalStateException("Ollama returned an empty reply.");
        return new AiReply(text, OLLAMA, useModel, millis);
    }

    private boolean isOurModel(String installed) {
        return installed.equals(model) || installed.equals(model + ":latest");
    }

    private RestClient client() {
        if (client == null) {
            HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
            JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
            factory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));
            client = RestClient.builder().baseUrl(url).requestFactory(factory).build();
        }
        return client;
    }
}
