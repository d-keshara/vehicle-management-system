package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.*;
import com.lankaautocare.api.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// A profile shows the right section for the role, a customer's money adds up,
// and only contact details can be changed.
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ProfileServiceTest {

    @Mock private UserAccountRepository userAccountRepository;
    @Mock private CustomerProfileService customerProfileService;
    @Mock private CustomerProfileRepository customerProfileRepository;
    @Mock private CustomerInvoiceRepository invoiceRepository;
    @Mock private InvoicePaymentRepository paymentRepository;
    @Mock private ServiceBookingRepository bookingRepository;
    @Mock private FuelSaleService fuelSaleService;
    @Mock private TechnicianSalaryRepository salaryRepository;
    @Mock private StaffShiftRepository shiftRepository;
    @Mock private SupplierRepository supplierRepository;
    @Mock private AuditLogRepository auditLogRepository;
    @Mock private AuditLogService auditLogService;
    @InjectMocks private ProfileService service;

    private UserAccount customer;
    private CustomerProfile crmProfile;

    private static UserAccount account(String username, String role) {
        UserAccount a = new UserAccount();
        a.setUsername(username);
        a.setFullName("Nimal Perera");
        a.setEmail(username + "@example.com");
        a.setRole(role);
        return a;
    }

    private static CustomerInvoice invoice(long id, String status, String due) {
        CustomerInvoice i = new CustomerInvoice();
        i.setInvoiceId(id);
        i.setInvoiceNumber("INV-2026-0000" + id);
        i.setDescription("Service — JOB-" + id);
        i.setStatus(status);
        i.setBalanceDue(new BigDecimal(due));
        return i;
    }

    private static InvoicePayment payment(CustomerInvoice inv, String method, String amount) {
        InvoicePayment p = new InvoicePayment();
        p.setInvoice(inv);
        p.setMethod(method);
        p.setAmount(new BigDecimal(amount));
        p.setReceiptNumber("RCT-2026-00001");
        ReflectionTestUtils.setField(p, "paidAt", LocalDateTime.now());
        return p;
    }

    private static ServiceBooking booking(String vehicle, String status) {
        ServiceBooking b = new ServiceBooking();
        b.setVehicleRegNo(vehicle);
        b.setServicePackage("Basic Mileage Service");
        b.setStatus(status);
        b.setPreferredDate(LocalDateTime.now().minusDays(3));
        return b;
    }

    @BeforeEach
    void setUp() {
        customer = account("nimal", "CUSTOMER");
        when(userAccountRepository.findByUsername("nimal")).thenReturn(Optional.of(customer));
        when(userAccountRepository.save(any(UserAccount.class))).thenAnswer(a -> a.getArgument(0));
        crmProfile = new CustomerProfile();
        crmProfile.setName("Nimal Perera");
        crmProfile.setVehicleRegNo("CAB-4521");
        crmProfile.setContactNumber("0771234567");
        when(customerProfileService.findForUser("nimal")).thenReturn(Optional.of(crmProfile));

        CustomerInvoice paidBill = invoice(1, CustomerInvoice.PAID, "0.00");
        CustomerInvoice openBill = invoice(2, CustomerInvoice.PARTIALLY_PAID, "4000.00");
        when(invoiceRepository.findByCustomerUsernameOrderByIssuedAtDesc("nimal")).thenReturn(List.of(openBill, paidBill));
        when(paymentRepository.findByInvoiceCustomerUsernameOrderByPaidAtDesc("nimal")).thenReturn(List.of(
                payment(openBill, InvoicePayment.CASH, "1000.00"),
                payment(paidBill, InvoicePayment.ONLINE, "9000.00"),
                payment(paidBill, InvoicePayment.LOYALTY_POINTS, "500.00")));
        when(bookingRepository.findByCustomerUsernameOrderByPreferredDateDesc("nimal")).thenReturn(List.of(
                booking("CAB-4521", ServiceBooking.PAID), booking("cab-4521", ServiceBooking.COMPLETED), booking("KX-9087", ServiceBooking.PENDING)));
        when(fuelSaleService.mySales("nimal")).thenReturn(List.of());
        when(auditLogRepository.findTop15ByPerformedByOrderByTimestampDesc(anyString())).thenReturn(List.of());
    }

    @SuppressWarnings("unchecked")
    @Test
    void customerProfileAddsUpPaymentsBillsAndVehicles() {
        Map<String, Object> view = service.view("nimal");

        assertNull(view.get("staff"));
        Map<String, Object> c = (Map<String, Object>) view.get("customer");
        // Loyalty points are not money.
        assertEquals(new BigDecimal("10000.00"), c.get("totalPaid"));
        assertEquals(new BigDecimal("4000.00"), c.get("outstanding"));
        assertEquals(1L, c.get("unpaidInvoices"));
        assertEquals(2, c.get("servicesCompleted"));
        assertEquals(1L, c.get("upcomingBookings"));
        assertEquals(3, ((List<?>) c.get("payments")).size());

        List<Map<String, Object>> vehicles = (List<Map<String, Object>>) c.get("vehicles");
        assertEquals(2, vehicles.size());
        assertEquals("CAB-4521", vehicles.get(0).get("regNo"));
        assertEquals(true, vehicles.get(0).get("primary"));
        assertEquals(2, vehicles.get(0).get("visits"));
    }

    @Test
    void staffGetTheStaffSectionInstead() {
        when(userAccountRepository.findByUsername("kasun")).thenReturn(Optional.of(account("kasun", "TECHNICIAN")));
        when(salaryRepository.findByTechnicianNameOrderBySalaryIdDesc("kasun")).thenReturn(List.of());
        when(shiftRepository.findByStaffUsernameAndShiftDateBetweenOrderByShiftDateAsc(anyString(), any(), any())).thenReturn(List.of());
        when(bookingRepository.findByAssignedTechnicianUsernameOrderByPreferredDateAsc("kasun"))
                .thenReturn(List.of(booking("CAB-4521", ServiceBooking.IN_PROGRESS), booking("CAB-4521", ServiceBooking.PAID)));

        Map<String, Object> view = service.view("kasun");

        assertNull(view.get("customer"));
        @SuppressWarnings("unchecked") Map<String, Object> staff = (Map<String, Object>) view.get("staff");
        assertEquals(1L, staff.get("activeJobs"));
        assertEquals(1L, staff.get("completedJobs"));
    }

    @Test
    void updatingContactDetailsKeepsTheCustomerRecordInStep() {
        service.update("nimal", new ProfileService.UpdateRequest("  Nimal   Perera Jr ", "077 765 4321", "12 Lake Road", "Malabe"));

        assertEquals("Nimal Perera Jr", customer.getFullName());
        assertEquals("077 765 4321", customer.getPhone());
        assertEquals("12 Lake Road", customer.getAddressLine());
        assertEquals("Malabe", customer.getCity());
        assertEquals("Nimal Perera Jr", crmProfile.getName());
        assertEquals("077 765 4321", crmProfile.getContactNumber());
        verify(customerProfileRepository).save(crmProfile);
        // Sign-in details are untouched.
        assertEquals("nimal@example.com", customer.getEmail());
        assertEquals("CUSTOMER", customer.getRole());
    }

    @Test
    void badDetailsAndUnknownUsersAreRejected() {
        assertThrows(ResponseStatusException.class, () -> service.update("nimal", new ProfileService.UpdateRequest("N", null, null, null)));
        assertThrows(ResponseStatusException.class, () -> service.update("nimal", new ProfileService.UpdateRequest("Nimal Perera", "call me", null, null)));
        assertThrows(ResponseStatusException.class, () -> service.view("nobody"));
    }
}
