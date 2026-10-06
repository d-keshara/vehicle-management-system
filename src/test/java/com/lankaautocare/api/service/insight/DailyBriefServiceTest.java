package com.lankaautocare.api.service.insight;

import com.lankaautocare.api.service.ai.AiProvider.AiReply;
import com.lankaautocare.api.service.ai.AiService;
import com.lankaautocare.api.service.insight.DailyBriefService.Brief;
import com.lankaautocare.api.service.insight.DailyBriefService.Fact;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class DailyBriefServiceTest {

    static final List<Fact> FACTS = List.of(
            new Fact("HIGH", "2 of 6 shifts ended short of cash, the largest Rs. 4,200 by nimal on pump 3.", List.of("Rs. 4,200", "nimal")),
            new Fact("MEDIUM", "Takings were Rs. 412,350, down 12.1% on last Saturday (Rs. 468,900).", List.of("Rs. 412,350", "12.1%")),
            new Fact("MEDIUM", "3 customer invoices totalling Rs. 57,800 are unpaid for over 30 days.", List.of("3", "Rs. 57,800")));

    static final String GOOD = "Two shifts ended short, the largest Rs. 4,200 by nimal on pump 3. Takings were Rs. 412,350, "
            + "down 12.1% on last Saturday. 3 invoices totalling Rs. 57,800 are unpaid for over 30 days.";

    @Test
    void faithfulParagraphPasses() {
        assertEquals(Optional.empty(), DailyBriefService.check(GOOD, FACTS));
    }

    @Test
    void changedOrMissingFigureFails() {
        String changed = GOOD.replace("Rs. 412,350", "Rs. 412,000");
        assertTrue(DailyBriefService.check(changed, FACTS).orElseThrow().contains("Rs. 412,350"));

        String noName = GOOD.replace("by nimal ", "");
        assertTrue(DailyBriefService.check(noName, FACTS).orElseThrow().contains("nimal"));
    }

    @Test
    void addedNumberFails() {
        // The kind of mistake the models made in testing: a figure that isn't in the books.
        String invented = GOOD.replace("down 12.1% on last Saturday", "down 12.1% on last Saturday while workshop sales rose 4.2%");
        assertTrue(DailyBriefService.check(invented, FACTS).orElseThrow().contains("4.2"));
    }

    @Test
    void tyingAPersonToAnotherFactFails() {
        // phi3 really wrote this in testing: it linked the attendant to the drop in takings.
        String blamed = GOOD.replace("Takings were Rs. 412,350, down 12.1% on last Saturday.",
                "Nimal is an outlier, with takings at Rs. 412,350, down 12.1% on last Saturday.");
        assertTrue(DailyBriefService.check(blamed, FACTS).orElseThrow().contains("nimal"));
    }

    @Test
    void mergingOrSplittingFactsFails() {
        String merged = GOOD.replace("pump 3. Takings", "pump 3, and takings");
        assertTrue(DailyBriefService.check(merged, FACTS).orElseThrow().contains("2 sentences for 3 facts"));
    }

    @Test
    void garbledWordsFailButNormalApostrophesPass() {
        // Real phi3 output: "The shop'thetaken was Rs. ..."
        String garbled = GOOD.replace("Takings were", "The shop'thetaken was");
        assertTrue(DailyBriefService.check(garbled, FACTS).orElseThrow().contains("shop'thetaken"));

        String normal = GOOD.replace("Takings were", "The day's takings were").replace("are unpaid", "aren't paid");
        assertEquals(Optional.empty(), DailyBriefService.check(normal, FACTS));
    }

    @Test
    void numberWordsAreCheckedLikeDigits() {
        assertEquals(Optional.empty(), DailyBriefService.check(GOOD.replace("3 invoices", "three invoices"), FACTS));
        assertTrue(DailyBriefService.check(GOOD.replace("3 invoices", "four invoices"), FACTS).isPresent());
    }

    @Test
    void aCountIsNotFoundInsideALargerNumber() {
        // "3" must not be satisfied by the "3" in "30 days".
        String dropped = GOOD.replace("3 invoices totalling", "Invoices totalling");
        assertTrue(DailyBriefService.check(dropped, FACTS).orElseThrow().contains("\"3\""));
    }

    @Test
    void sentencesAreNotSplitAfterRs() {
        assertEquals(2, DailyBriefService.sentences("Takings were Rs. 412,350 today. Fuel was Rs. 9,000.").size());
    }

    @Test
    void numbersAtTheEndOfASentenceAreRead() {
        assertEquals(List.of("57,800", "30", "12.1"), DailyBriefService.numbersIn("Rs. 57,800, over 30. Down 12.1%."));
    }

    @Test
    void quotesAndLineBreaksAreTidied() {
        assertEquals("One. Two.", DailyBriefService.tidy("\"One.\n\nTwo.\""));
    }

    private DailyBriefService serviceAnswering(String... replies) {
        AiService ai = mock(AiService.class);
        var stub = when(ai.generate(any()));
        for (String r : replies) stub = stub.thenReturn(Optional.of(new AiReply(r, "ollama", "phi3", 5000)));
        DailyBriefService service = new DailyBriefService();
        ReflectionTestUtils.setField(service, "aiService", ai);
        return service;
    }

    @Test
    void goodAnswerIsUsedAndMarkedAsChecked() {
        Brief b = serviceAnswering(GOOD).write(LocalDate.of(2026, 10, 3), FACTS);
        assertEquals(DailyBriefService.AI, b.source());
        assertEquals(GOOD, b.text());
        assertTrue(b.note().contains("checked"));
    }

    @Test
    void secondTryIsUsedWhenTheFirstGetsAFigureWrong() {
        Brief b = serviceAnswering(GOOD.replace("12.1%", "12%"), GOOD).write(LocalDate.of(2026, 10, 3), FACTS);
        assertEquals(DailyBriefService.AI, b.source());
    }

    @Test
    void factsAboutStaffAreKeptWordForWordAndNeverSentToTheAi() {
        Fact person = new Fact("HIGH", "nimal stands out from the other attendants for voided sales over the last 30 days.", List.of("nimal"), true);
        Fact takings = FACTS.get(1);
        AiService ai = mock(AiService.class);
        when(ai.generate(any())).thenReturn(Optional.of(new AiReply("Takings came to Rs. 412,350, down 12.1% on last Saturday.", "ollama", "qwen", 3000)));
        DailyBriefService service = new DailyBriefService();
        ReflectionTestUtils.setField(service, "aiService", ai);

        Brief b = service.write(LocalDate.of(2026, 10, 3), List.of(person, takings));

        var sent = org.mockito.ArgumentCaptor.forClass(com.lankaautocare.api.service.ai.AiProvider.AiRequest.class);
        verify(ai).generate(sent.capture());
        assertFalse(sent.getValue().prompt().contains("nimal"), "the AI must not see facts about staff");
        assertEquals(DailyBriefService.AI, b.source());
        assertTrue(b.text().startsWith(person.sentence()), b.text());
        assertTrue(b.note().contains("staff"));
    }

    @Test
    void aiNamingSomeoneItWasNotToldAboutIsRefused() {
        Fact person = new Fact("HIGH", "nimal stands out from the other attendants for voided sales over the last 30 days.", List.of("nimal"), true);
        assertTrue(DailyBriefService.mentionsPeople("Takings fell because nimal voided sales.", List.of(person)).isPresent());
        assertTrue(DailyBriefService.mentionsPeople("Takings were Rs. 412,350.", List.of(person)).isEmpty());
    }

    @Test
    void usesTheBriefModelWhenOneIsSet() {
        DailyBriefService service = serviceAnswering(GOOD);
        ReflectionTestUtils.setField(service, "briefModel", "qwen2.5:3b");
        AiService ai = (AiService) ReflectionTestUtils.getField(service, "aiService");
        service.write(LocalDate.of(2026, 10, 3), FACTS);

        var sent = org.mockito.ArgumentCaptor.forClass(com.lankaautocare.api.service.ai.AiProvider.AiRequest.class);
        verify(ai).generate(sent.capture());
        assertEquals("qwen2.5:3b", sent.getValue().model());
    }

    @Test
    void retryAsksForADifferentAnswer() {
        AiService ai = mock(AiService.class);
        when(ai.generate(any())).thenReturn(Optional.of(new AiReply(GOOD.replace("12.1%", "12%"), "ollama", "phi3", 5000)));
        DailyBriefService service = new DailyBriefService();
        ReflectionTestUtils.setField(service, "aiService", ai);
        service.write(LocalDate.of(2026, 10, 3), FACTS);

        var sent = org.mockito.ArgumentCaptor.forClass(com.lankaautocare.api.service.ai.AiProvider.AiRequest.class);
        verify(ai, times(2)).generate(sent.capture());
        assertEquals(0.0, sent.getAllValues().get(0).temperature());
        assertEquals(DailyBriefService.RETRY_TEMPERATURE, sent.getAllValues().get(1).temperature());
    }

    @Test
    void twoBadAnswersFallBackToThePlainVersionAndSayWhy() {
        String bad = GOOD.replace("Rs. 57,800", "Rs. 58,000");
        Brief b = serviceAnswering(bad, bad).write(LocalDate.of(2026, 10, 3), FACTS);
        assertEquals(DailyBriefService.PLAIN, b.source());
        assertEquals(DailyBriefService.plainText(FACTS), b.text());
        assertTrue(b.note().contains("Rs. 57,800"), b.note());
    }

    @Test
    void aiOffGivesThePlainVersion() {
        AiService ai = mock(AiService.class);
        when(ai.generate(any())).thenReturn(Optional.empty());
        DailyBriefService service = new DailyBriefService();
        ReflectionTestUtils.setField(service, "aiService", ai);
        assertEquals(DailyBriefService.PLAIN, service.write(LocalDate.of(2026, 10, 3), FACTS).source());
    }
}
