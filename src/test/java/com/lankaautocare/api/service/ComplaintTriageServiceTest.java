package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.Complaint;
import com.lankaautocare.api.entity.ComplaintSuggestion;
import com.lankaautocare.api.repository.ComplaintRepository;
import com.lankaautocare.api.repository.ComplaintSuggestionRepository;
import com.lankaautocare.api.service.ai.AiProvider.AiReply;
import com.lankaautocare.api.service.ai.AiProvider.AiRequest;
import com.lankaautocare.api.service.ai.AiService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ComplaintTriageServiceTest {

    private AiService ai;
    private ComplaintSuggestionRepository suggestions;
    private ComplaintTriageService service;
    private ComplaintSuggestion row;

    @BeforeEach
    void setUp() {
        ai = mock(AiService.class);
        ComplaintRepository complaints = mock(ComplaintRepository.class);
        suggestions = mock(ComplaintSuggestionRepository.class);

        Complaint ticket = new Complaint();
        ticket.setTicketId(7L);
        ticket.setCategory("GENERAL");
        ticket.setIssueDescription("I was charged twice for invoice INV-00231 on my card.");
        when(complaints.findById(7L)).thenReturn(Optional.of(ticket));

        row = new ComplaintSuggestion();
        row.setTicketId(7L);
        row.setStatus(ComplaintSuggestion.PENDING);
        when(suggestions.findByTicketId(7L)).thenReturn(Optional.of(row));
        when(suggestions.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service = new ComplaintTriageService();
        ReflectionTestUtils.setField(service, "aiService", ai);
        ReflectionTestUtils.setField(service, "complaintRepository", complaints);
        ReflectionTestUtils.setField(service, "suggestionRepository", suggestions);
    }

    private void aiAnswers(String json) {
        when(ai.generate(any())).thenReturn(Optional.of(new AiReply(json, "ollama", "phi3", 4200)));
    }

    @Test
    void goodAnswerBecomesAReadySuggestionWithTheMatchingDesk() {
        aiAnswers("{\"category\":\"FINANCE\",\"priority\":\"HIGH\",\"summary\":\"Customer was double-charged.\",\"nextStep\":\"Check the card payments on INV-00231.\"}");

        service.triage(7L);

        assertEquals(ComplaintSuggestion.READY, row.getStatus());
        assertEquals("FINANCE", row.getCategory());
        assertEquals("Accounts & Finance Officer", row.getDesk());
        assertEquals("HIGH", row.getPriority());
        assertEquals("Check the card payments on INV-00231.", row.getNextStep());
        assertEquals("phi3", row.getModel());
        assertNotNull(row.getCompletedAt());
    }

    @Test
    void generalSuggestionRoutesToCustomerRelations() {
        aiAnswers("{\"category\":\"GENERAL\",\"priority\":\"LOW\",\"summary\":\"Suggests a coffee shop.\",\"nextStep\":\"Pass to management.\"}");
        service.triage(7L);
        assertEquals("Customer Relations", row.getDesk());
    }

    @Test
    void sendsTheTicketTextAndTheSchemaToTheModel() {
        aiAnswers("{\"category\":\"FINANCE\",\"priority\":\"HIGH\",\"summary\":\"x\",\"nextStep\":\"y\"}");
        service.triage(7L);

        ArgumentCaptor<AiRequest> sent = ArgumentCaptor.forClass(AiRequest.class);
        verify(ai).generate(sent.capture());
        assertTrue(sent.getValue().prompt().contains("charged twice"));
        assertTrue(sent.getValue().prompt().contains("GENERAL"), "the customer's own category is given as a hint");
        assertSame(ComplaintTriageService.SCHEMA, sent.getValue().jsonSchema());
    }

    @Test
    void aiOffMeansUnavailableNotAnError() {
        when(ai.generate(any())).thenReturn(Optional.empty());
        service.triage(7L);
        assertEquals(ComplaintSuggestion.UNAVAILABLE, row.getStatus());
    }

    @Test
    void valuesOutsideTheAllowedListsAreRefused() {
        assertTrue(ComplaintTriageService.parse("{\"category\":\"PLUMBING\",\"priority\":\"HIGH\",\"summary\":\"x\",\"nextStep\":\"y\"}").isEmpty());
        assertTrue(ComplaintTriageService.parse("{\"category\":\"FUEL\",\"priority\":\"CRITICAL\",\"summary\":\"x\",\"nextStep\":\"y\"}").isEmpty());
        assertTrue(ComplaintTriageService.parse("{\"category\":\"FUEL\",\"priority\":\"HIGH\",\"summary\":\" \",\"nextStep\":\"y\"}").isEmpty());
        assertTrue(ComplaintTriageService.parse("not json at all").isEmpty());
        assertTrue(ComplaintTriageService.parse("{\"category\":\"FUEL\",\"priority\":\"HIGH\",\"summary\":\"x\",\"nextStep\":\"y\"}").isPresent());
    }

    @Test
    void ticketDeletedWhileWaitingIsSkipped() {
        when(suggestions.findByTicketId(7L)).thenReturn(Optional.empty());
        service.triage(7L);
        verifyNoInteractions(ai);
    }

    @Test
    void overlongTextIsClipped() {
        aiAnswers("{\"category\":\"FUEL\",\"priority\":\"MEDIUM\",\"summary\":\"" + "a".repeat(500) + "\",\"nextStep\":\"y\"}");
        service.triage(7L);
        assertEquals(300, row.getSummary().length());
    }
}
