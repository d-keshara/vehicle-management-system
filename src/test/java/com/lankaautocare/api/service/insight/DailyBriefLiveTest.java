package com.lankaautocare.api.service.insight;

import com.lankaautocare.api.service.ai.AiProvider.AiReply;
import com.lankaautocare.api.service.ai.AiProvider.AiRequest;
import com.lankaautocare.api.service.ai.OllamaProvider;
import com.lankaautocare.api.service.insight.DailyBriefService.Fact;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

// How often the local model's paragraph passes the figure check. Skipped normally; run with:
//   mvn test -Dtest=DailyBriefLiveTest -Dai.live=true
class DailyBriefLiveTest {

    static final List<List<Fact>> DAYS = List.of(
            List.of(
                    new Fact("HIGH", "2 of 6 shifts ended short of cash, the largest Rs. 4,200 by nimal on pump 3.", List.of("Rs. 4,200", "nimal"), true),
                    new Fact("HIGH", "nimal stands out from the other attendants for voided sales and cash shortages over the last 30 days.", List.of("nimal"), true),
                    new Fact("MEDIUM", "Takings were Rs. 412,350, down 12.1% on last Saturday (Rs. 468,900).", List.of("Rs. 412,350", "12.1%")),
                    new Fact("MEDIUM", "3 customer invoices totalling Rs. 57,800 are unpaid for over 30 days.", List.of("3", "Rs. 57,800")),
                    new Fact("INFO", "Fuel brought in Rs. 301,200, the workshop Rs. 96,150 and counter sales Rs. 15,000.", List.of("Rs. 301,200", "Rs. 96,150", "Rs. 15,000"))),
            List.of(
                    new Fact("HIGH", "2 items will run out before a new delivery could arrive, so they need to be ordered now: Auto Diesel and Petrol 95.", List.of("Auto Diesel", "Petrol 95")),
                    new Fact("INFO", "Takings were Rs. 289,940, up 3.4% on last Tuesday (Rs. 280,410).", List.of("Rs. 289,940", "3.4%")),
                    new Fact("INFO", "Fuel brought in Rs. 251,300, the workshop Rs. 34,640 and counter sales Rs. 4,000.", List.of("Rs. 251,300", "Rs. 34,640", "Rs. 4,000")),
                    new Fact("INFO", "742 litres of fuel were sold and 4 sales were voided.", List.of("742"))));

    @Test
    void passRate() {
        Assumptions.assumeTrue(Boolean.getBoolean("ai.live"), "live AI test not requested");
        OllamaProvider ollama = new OllamaProvider();
        ReflectionTestUtils.setField(ollama, "url", "http://localhost:11434");
        ReflectionTestUtils.setField(ollama, "model", System.getProperty("ai.model", "phi3"));
        ReflectionTestUtils.setField(ollama, "keepAlive", "2m");
        ReflectionTestUtils.setField(ollama, "contextTokens", 2048);
        ReflectionTestUtils.setField(ollama, "timeoutSeconds", 120);
        Assumptions.assumeTrue(ollama.isAvailable(), "Ollama or the model is not available");

        int runs = 0, passed = 0;
        for (List<Fact> all : DAYS) {
            List<Fact> facts = DailyBriefService.forAi(all);
            List<Fact> people = all.stream().filter(Fact::aboutPerson).toList();
            StringBuilder prompt = new StringBuilder();
            for (int i = 0; i < facts.size(); i++) prompt.append(i + 1).append(". ").append(facts.get(i).sentence()).append('\n');
            for (int attempt = 0; attempt < 3; attempt++) {
                AiReply r = ollama.generate(new AiRequest(DailyBriefService.SYSTEM_PROMPT, prompt.toString(), null, 260));
                String text = DailyBriefService.tidy(r.text());
                Optional<String> problem = DailyBriefService.check(text, facts);
                if (problem.isEmpty()) problem = DailyBriefService.mentionsPeople(text, people);
                runs++;
                if (problem.isEmpty()) passed++;
                System.out.printf("BRIEF %5d ms %s%n      %s%n", r.millis(), problem.map(p -> "FAILED: " + p).orElse("PASSED"), text);
            }
        }
        System.out.printf("BRIEF passed the figure check %d of %d times%n", passed, runs);
    }
}
