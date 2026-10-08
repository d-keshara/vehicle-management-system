package com.lankaautocare.api.service.quota;

import com.lankaautocare.api.service.quota.FuelQuotaProvider.QuotaClearance;
import com.lankaautocare.api.service.quota.FuelQuotaProvider.QuotaRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FuelQuotaServiceTest {

    private FuelQuotaService service;

    @BeforeEach
    void setUp() {
        service = new FuelQuotaService();
        ReflectionTestUtils.setField(service, "providers", List.of(new NationalFuelPassQuotaProvider()));
        ReflectionTestUtils.setField(service, "required", true);
    }

    private static QuotaRequest national(String vehicle, String reference) {
        return new QuotaRequest(vehicle, 10, true, reference);
    }

    @Test
    void nationalDeductionIsRecordedAsConfirmedByTheAttendant() {
        QuotaClearance c = service.authorise(national(" cab-4521 ", "NFP-88213"));
        assertEquals(FuelQuotaProvider.NATIONAL_FUEL_PASS, c.source());
        assertEquals("CAB-4521", c.vehicleRegNo());
        assertEquals("NFP-88213", c.reference());
    }

    @Test
    void nationalDeductionDoesNotNeedTheVehicleNumber() {
        QuotaClearance c = service.authorise(national(" ", null));
        assertEquals(FuelQuotaProvider.NATIONAL_FUEL_PASS, c.source());
        assertNull(c.vehicleRegNo());
        assertThrows(ResponseStatusException.class, () -> service.authorise(national("??", null)));
    }

    @Test
    void nothingConfirmedIsRefusedWhenQuotaIsRequired() {
        assertThrows(ResponseStatusException.class, () -> service.authorise(new QuotaRequest("CAB-4521", 10, false, null)));
        ReflectionTestUtils.setField(service, "required", false);
        assertNull(service.authorise(new QuotaRequest("CAB-4521", 10, false, null)));
    }
}
