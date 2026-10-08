package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.CustomerProfile;
import com.lankaautocare.api.entity.FuelPass;
import com.lankaautocare.api.repository.CustomerProfileRepository;
import com.lankaautocare.api.repository.FuelPassRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class FuelPassServiceTest {

    @Mock private FuelPassRepository passRepository;
    @Mock private CustomerProfileRepository customerProfileRepository;
    @Mock private CustomerProfileService customerProfileService;
    @Mock private AuditLogService auditLogService;

    @InjectMocks private FuelPassService service;

    private FuelPass car;

    @BeforeEach
    void setUp() {
        car = new FuelPass();
        car.setPassId(7L);
        car.setCode("ABCD2345EFGH");
        car.setVehicleRegNo("CAB-4521");
        when(passRepository.findByCode("ABCD2345EFGH")).thenReturn(Optional.of(car));
        when(passRepository.findByVehicleRegNoIgnoreCase("CAB-4521")).thenReturn(Optional.of(car));
        when(customerProfileService.findForUser(anyString())).thenReturn(Optional.empty());
        when(customerProfileRepository.findFirstByVehicleRegNoIgnoreCase(anyString())).thenReturn(Optional.empty());
    }

    private static CustomerProfile customer(String name) {
        CustomerProfile p = new CustomerProfile();
        p.setCustomerID(3L);
        p.setName(name);
        return p;
    }

    @Test
    void scanShowsTheVehicleAndWhoEarnsThePoints() {
        car.setCustomerUsername("nimal");
        when(customerProfileService.findForUser("nimal")).thenReturn(Optional.of(customer("Nimal Perera")));
        Map<String, Object> view = service.lookup("LAC-FUELPASS:ABCD2345EFGH");
        assertEquals("CAB-4521", view.get("vehicleRegNo"));
        assertEquals(true, view.get("earnsPoints"));
        assertEquals("Nimal Perera", view.get("customerName"));
    }

    @Test
    void cardWithoutACustomerAccountEarnsNoPoints() {
        Map<String, Object> view = service.lookup("ABCD2345EFGH");
        assertEquals(false, view.get("earnsPoints"));
        assertNull(view.get("customerName"));
    }

    @Test
    void customerIsFoundByTheVehicleWhenTheCardHasNoAccount() {
        when(customerProfileRepository.findFirstByVehicleRegNoIgnoreCase("CAB-4521")).thenReturn(Optional.of(customer("Kamala")));
        assertEquals("Kamala", service.customerFor(car).map(CustomerProfile::getName).orElse(null));
    }

    @Test
    void cardCanAlsoBeFoundByTypedCodeOrVehicleNumber() {
        assertEquals("CAB-4521", service.lookup(" abcd2345efgh ").get("vehicleRegNo"));
        assertEquals("CAB-4521", service.lookup("cab-4521").get("vehicleRegNo"));
    }

    @Test
    void activeCardIsUsedForTheSale() {
        assertSame(car, service.forSale("LAC-FUELPASS:ABCD2345EFGH"));
    }

    @Test
    void suspendedCardIsRefused() {
        car.setStatus(FuelPass.SUSPENDED);
        assertThrows(ResponseStatusException.class, () -> service.forSale("ABCD2345EFGH"));
    }

    @Test
    void unknownQrIsRefused() {
        when(passRepository.findByCode("SOMETHINGELSE")).thenReturn(Optional.empty());
        when(passRepository.findByVehicleRegNoIgnoreCase("SOMETHINGELSE")).thenReturn(Optional.empty());
        assertThrows(ResponseStatusException.class, () -> service.lookup("SOMETHINGELSE"));
    }

    @Test
    void blankCodeIsRefused() {
        assertThrows(ResponseStatusException.class, () -> service.forSale(" "));
    }
}
