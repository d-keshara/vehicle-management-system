package com.lankaautocare.api.service.ai;

import com.lankaautocare.api.service.ai.AiProvider.AiReply;
import com.lankaautocare.api.service.ai.AiProvider.AiRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

// The one door every AI feature goes through. It picks the provider named in
// autocare.ai.provider and never lets AI trouble reach the user: when AI is switched
// off, the model isn't running, the queue is full or the call fails, the answer is
// simply empty and the feature carries on without it, as the system works today.
@Service
public class AiService {

    private static final Logger log = LoggerFactory.getLogger(AiService.class);

    @Autowired
    private List<AiProvider> providers;

    @Value("${autocare.ai.enabled:true}")
    private boolean enabled;

    @Value("${autocare.ai.provider:ollama}")
    private String providerName;

    // How long a request may wait for its turn before it is dropped.
    @Value("${autocare.ai.queue-wait-seconds:30}")
    private int queueWaitSeconds;

    @Value("${autocare.ai.warm-up:true}")
    private boolean warmUpOnStart;

    // One request at a time: a local model on a laptop GPU slows the whole machine
    // when asked for several answers at once. Fair, so requests run in arrival order.
    private final Semaphore slot = new Semaphore(1, true);

    public Optional<AiReply> generate(AiRequest request) {
        AiProvider provider = provider();
        if (provider == null || !provider.isAvailable()) return Optional.empty();

        boolean acquired = false;
        try {
            acquired = slot.tryAcquire(queueWaitSeconds, TimeUnit.SECONDS);
            if (!acquired) {
                log.warn("AI busy for over {}s; request skipped.", queueWaitSeconds);
                return Optional.empty();
            }
            return Optional.of(provider.generate(request));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (Exception e) {
            log.warn("AI request to {} failed: {}", provider.name(), e.getMessage());
            return Optional.empty();
        } finally {
            if (acquired) slot.release();
        }
    }

    public boolean isAvailable() {
        AiProvider provider = provider();
        return provider != null && provider.isAvailable();
    }

    public Map<String, Object> status() {
        AiProvider provider = provider();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", enabled);
        out.put("provider", provider == null ? null : provider.name());
        out.put("model", provider == null ? null : provider.model());
        out.put("available", provider != null && provider.isAvailable());
        out.put("busy", slot.availablePermits() == 0);
        return out;
    }

    // Loads the model in the background at startup, so the first user isn't the one
    // who waits for it. Never holds up the server starting.
    @EventListener(ApplicationReadyEvent.class)
    public void warmUp() {
        AiProvider provider = provider();
        if (!warmUpOnStart || provider == null) return;
        Thread thread = new Thread(() -> {
            try {
                if (!provider.isAvailable()) {
                    log.info("AI provider '{}' (model {}) not available; AI features stay off.", provider.name(), provider.model());
                    return;
                }
                provider.warmUp();
                log.info("AI model {} loaded via {}.", provider.model(), provider.name());
            } catch (Exception e) {
                log.warn("AI warm-up failed: {}", e.getMessage());
            }
        }, "ai-warm-up");
        thread.setDaemon(true);
        thread.start();
    }

    private AiProvider provider() {
        if (!enabled || providerName == null) return null;
        String wanted = providerName.trim().toLowerCase();
        return providers.stream().filter(p -> p.name().equals(wanted)).findFirst().orElse(null);
    }
}
