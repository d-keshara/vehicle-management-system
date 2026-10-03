package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.FuelPass;
import com.lankaautocare.api.repository.FuelPassRepository;
import com.lankaautocare.api.repository.FuelSaleRepository;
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

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class FuelPassServiceTest {

    @Mock private FuelPassRepository passRepository;
    @Mock private FuelSaleRepository fuelSaleRepository;
    @Mock private CustomerProfileService customerProfileService;
    @Mock private AuditLogService auditLogService;

    @InjectMocks private FuelPassService service;

    private FuelPass car;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "weeklyQuota", Map.of("CAR", 15, "MOTORCYCLE", 5));

        car = new FuelPass();
        car.setPassId(7L);
        car.setCode("ABCD2345EFGH");
        car.setVehicleRegNo("CAB-4521");
        car.setVehicleCategory("CAR");
        when(passRepository.findByCode("ABCD2345EFGH")).thenReturn(Optional.of(car));
        when(passRepository.findByVehicleRegNoIgnoreCase("CAB-4521")).thenReturn(Optional.of(car));
        when(passRepository.lockById(7L)).thenReturn(Optional.of(car));
    }

    private void used(double litres) {
        when(fuelSaleRepository.sumLitersForPassSince(eq(7L), any())).thenReturn(litres);
    }

    @Test
    void scanShowsWhatIsLeftOfTheWeeklyQuota() {
        used(4.5);
        Map<String, Object> view = service.lookup("LAC-FUELPASS:ABCD2345EFGH");
        assertEquals("CAB-4521", view.get("vehicleRegNo"));
        assertEquals(15, view.get("weeklyQuota"));
        assertEquals(4.5, view.get("usedThisWeek"));
        assertEquals(10.5, view.get("remaining"));
    }

    @Test
    void passCanAlsoBeFoundByTypedCodeOrVehicleNumber() {
        used(0);
        assertEquals("CAB-4521", service.lookup(" abcd2345efgh ").get("vehicleRegNo"));
        assertEquals("CAB-4521", service.lookup("cab-4521").get("vehicleRegNo"));
    }

    @Test
    void saleWithinTheRemainingQuotaIsAllowed() {
        used(5);
        assertSame(car, service.authorise("LAC-FUELPASS:ABCD2345EFGH", 10));
    }

    @Test
    void saleOverTheRemainingQuotaIsRefused() {
        used(5);
        ResponseStatusException e = assertThrows(ResponseStatusException.class,
                () -> service.authorise("LAC-FUELPASS:ABCD2345EFGH", 10.5));
        assertTrue(e.getReason().contains("only 10 L left"), e.getReason());
    }

    @Test
    void suspendedPassIsRefused() {
        used(0);
        car.setStatus(FuelPass.SUSPENDED);
        assertThrows(ResponseStatusException.class, () -> service.authorise("ABCD2345EFGH", 1));
    }

    @Test
    void unknownQrIsRefused() {
        when(passRepository.findByCode("SOMETHINGELSE")).thenReturn(Optional.empty());
        when(passRepository.findByVehicleRegNoIgnoreCase("SOMETHINGELSE")).thenReturn(Optional.empty());
        assertThrows(ResponseStatusException.class, () -> service.lookup("SOMETHINGELSE"));
    }

    @Test
    void blankCodeIsRefused() {
        assertThrows(ResponseStatusException.class, () -> service.authorise(" ", 5));
    }
}
