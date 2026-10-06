package com.lankaautocare.api.service.ai;

import com.lankaautocare.api.service.ai.AiProvider.AiReply;
import com.lankaautocare.api.service.ai.AiProvider.AiRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class AiServiceTest {

    private static final AiRequest REQUEST = new AiRequest("system", "hello", null, 50);

    // Stands in for a real back end so each failure case can be set up.
    static class FakeProvider implements AiProvider {
        final String name;
        boolean available = true;
        RuntimeException failure;
        CountDownLatch started;
        CountDownLatch release;
        int calls;

        FakeProvider(String name) { this.name = name; }

        @Override public String name() { return name; }
        @Override public String model() { return "fake-model"; }
        @Override public boolean isAvailable() { return available; }

        @Override
        public AiReply generate(AiRequest request) {
            calls++;
            if (failure != null) throw failure;
            if (started != null) started.countDown();
            if (release != null) {
                try { release.await(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
            }
            return new AiReply("answer from " + name, name, "fake-model", 1);
        }
    }

    private FakeProvider ollama;
    private FakeProvider other;
    private AiService service;

    @BeforeEach
    void setUp() {
        ollama = new FakeProvider("ollama");
        other = new FakeProvider("cloud");
        service = new AiService();
        ReflectionTestUtils.setField(service, "providers", List.of(other, ollama));
        ReflectionTestUtils.setField(service, "enabled", true);
        ReflectionTestUtils.setField(service, "providerName", "ollama");
        ReflectionTestUtils.setField(service, "queueWaitSeconds", 30);
    }

    @Test
    void usesTheProviderNamedInSettings() {
        assertEquals("answer from ollama", service.generate(REQUEST).orElseThrow().text());
        assertEquals(0, other.calls);

        ReflectionTestUtils.setField(service, "providerName", " Cloud ");
        assertEquals("answer from cloud", service.generate(REQUEST).orElseThrow().text());
    }

    @Test
    void switchedOffGivesNoAnswerAndCallsNothing() {
        ReflectionTestUtils.setField(service, "enabled", false);
        assertTrue(service.generate(REQUEST).isEmpty());
        assertEquals(0, ollama.calls);
        assertEquals(false, service.status().get("available"));
    }

    @Test
    void unknownProviderGivesNoAnswer() {
        ReflectionTestUtils.setField(service, "providerName", "nothing-by-this-name");
        assertTrue(service.generate(REQUEST).isEmpty());
    }

    @Test
    void modelNotRunningGivesNoAnswer() {
        ollama.available = false;
        assertTrue(service.generate(REQUEST).isEmpty());
        assertEquals(0, ollama.calls);
    }

    @Test
    void failureIsSwallowedAndTheSlotIsFreedAgain() {
        ollama.failure = new IllegalStateException("connection refused");
        assertTrue(service.generate(REQUEST).isEmpty());

        ollama.failure = null;
        assertTrue(service.generate(REQUEST).isPresent(), "a failed call must not keep the slot");
    }

    @Test
    void onlyOneRequestRunsAtATimeAndAWaitingOneGivesUp() throws Exception {
        ReflectionTestUtils.setField(service, "queueWaitSeconds", 0);
        ollama.started = new CountDownLatch(1);
        ollama.release = new CountDownLatch(1);

        AtomicReference<Optional<AiReply>> first = new AtomicReference<>();
        Thread running = new Thread(() -> first.set(service.generate(REQUEST)));
        running.start();
        assertTrue(ollama.started.await(5, TimeUnit.SECONDS));

        assertEquals(true, service.status().get("busy"));
        assertTrue(service.generate(REQUEST).isEmpty(), "second request must not run alongside the first");

        ollama.release.countDown();
        running.join(5000);
        assertTrue(first.get().isPresent());
        assertEquals(false, service.status().get("busy"));
        assertEquals(1, ollama.calls);
    }
}
