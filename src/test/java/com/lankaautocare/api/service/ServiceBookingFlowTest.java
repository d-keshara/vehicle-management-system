package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.ServiceBooking;
import com.lankaautocare.api.repository.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

// The job flow's guard rails: no work without the manager's allocation, no
// under-charging by a technician, and no hand-over before the bill is paid.
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ServiceBookingFlowTest {

    @Mock private ServiceBookingRepository serviceBookingRepository;
    @Mock private BookingEventRepository eventRepository;
    @Mock private ServicePackageRepository packageRepository;
    @Mock private SparePartService sparePartService;
    @Mock private AuditLogService auditLogService;
    @Mock private PricingRuleRepository pricingRuleRepository;
    @Mock private InvoiceService invoiceService;
    @Mock private CustomerProfileService customerProfileService;
    @Mock private CustomerProfileRepository customerProfileRepository;
    @Mock private UserAccountRepository userAccountRepository;
    @Mock private StaffShiftRepository shiftRepository;
    @Mock private StaffLeaveRepository leaveRepository;
    @Mock private EmailService emailService;
    @InjectMocks private ServiceBookingService service;

    private ServiceBooking job;

    @BeforeEach
    void setUp() {
        job = new ServiceBooking();
        job.setBookingID(30L);
        job.setVehicleRegNo("CAB-4521");
        job.setServicePackage("Basic Mileage Service");
        job.setQuotedPrice(4500.0);
        job.setPreferredDate(LocalDateTime.now().minusHours(1));
        when(serviceBookingRepository.findById(30L)).thenReturn(Optional.of(job));
        when(serviceBookingRepository.save(any(ServiceBooking.class))).thenAnswer(a -> a.getArgument(0));
        when(pricingRuleRepository.findByIsActiveTrue()).thenReturn(List.of());
        when(customerProfileRepository.findFirstByVehicleRegNoIgnoreCase(any())).thenReturn(Optional.empty());
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static void signIn(String username, String role) {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(username, "n/a", role));
    }

    private void allocate() {
        job.setAssignedTechnicianUsername("tech1");
        job.setTechnicianName("Kasun J");
        job.setAssignedServiceBay("Bay 1 - Hydraulic Lift");
        job.setAssignedBy("manager1");
        job.setAssignedAt(LocalDateTime.now().minusHours(2));
    }

    private static String reason(Runnable action) {
        return assertThrows(ResponseStatusException.class, action::run).getReason();
    }

    @Test
    void aJobLinkedToATechnicianWithoutTheManagersAllocationCannotBeWorkedOn() {
        // How older jobs ended up: a technician on the card, but nobody allocated it.
        job.setAssignedTechnicianUsername("tech1");
        signIn("tech1", "TECHNICIAN");

        job.setStatus(ServiceBooking.CONFIRMED);
        assertTrue(reason(() -> service.start(30L)).contains("hasn't allocated"));

        job.setStatus(ServiceBooking.IN_PROGRESS);
        assertTrue(reason(() -> service.completeService(30L, Map.of(), "Done", 4500.0)).contains("hasn't allocated"));
        verify(invoiceService, never()).ensureInvoiceForBooking(any());

        // Not even a manager can skip the allocation step.
        signIn("manager1", "SERVICE_CENTER_MANAGER");
        assertTrue(reason(() -> service.completeService(30L, Map.of(), "Done", 4500.0)).contains("hasn't allocated"));
    }

    @Test
    void anAllocatedJobRunsThroughStartAndCompletion() {
        allocate();
        job.setStatus(ServiceBooking.CONFIRMED);
        signIn("tech1", "TECHNICIAN");

        assertEquals(ServiceBooking.IN_PROGRESS, service.start(30L).getStatus());
        ServiceBooking done = service.completeService(30L, Map.of(), "Oil and filters changed", 5000.0);

        assertEquals(ServiceBooking.COMPLETED, done.getStatus());
        assertEquals(5000.0, done.getNetTotal());
        verify(invoiceService).ensureInvoiceForBooking(done);
    }

    @Test
    void onlyTheAssignedTechnicianMayWorkOnTheJob() {
        allocate();
        job.setStatus(ServiceBooking.CONFIRMED);
        signIn("someone_else", "TECHNICIAN");

        ResponseStatusException e = assertThrows(ResponseStatusException.class, () -> service.start(30L));
        assertEquals(HttpStatus.FORBIDDEN.value(), e.getStatusCode().value());
    }

    @Test
    void aTechnicianCannotChargeLessThanTheQuoteOrCloseAJobForNothing() {
        allocate();
        job.setStatus(ServiceBooking.IN_PROGRESS);
        signIn("tech1", "TECHNICIAN");

        assertTrue(reason(() -> service.completeService(30L, Map.of(), "Done", 1000.0)).contains("can't be less than the quoted"));
        job.setQuotedPrice(0.0);
        assertTrue(reason(() -> service.completeService(30L, Map.of(), "Done", 0.0)).contains("no labour or parts"));

        // The manager can approve both.
        signIn("manager1", "SERVICE_CENTER_MANAGER");
        assertEquals(ServiceBooking.COMPLETED, service.completeService(30L, Map.of(), "Goodwill repair", 0.0).getStatus());
    }

    @Test
    void theVehicleIsHandedOverOnlyAfterTheBillIsPaid() {
        allocate();
        signIn("manager1", "SERVICE_CENTER_MANAGER");

        job.setStatus(ServiceBooking.COMPLETED);
        assertTrue(reason(() -> service.handOver(30L)).contains("hasn't been paid"));

        job.setStatus(ServiceBooking.PAID);
        ServiceBooking released = service.handOver(30L);
        assertNotNull(released.getHandedOverAt());
        assertEquals("manager1", released.getHandedOverBy());
        assertTrue(reason(() -> service.handOver(30L)).contains("already handed over"));

        signIn("tech1", "TECHNICIAN");
        assertEquals(HttpStatus.FORBIDDEN.value(), assertThrows(ResponseStatusException.class, () -> service.handOver(30L)).getStatusCode().value());
    }
}
