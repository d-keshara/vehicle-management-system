package com.lankaautocare.api.service.quota;

import com.lankaautocare.api.entity.FuelPass;
import com.lankaautocare.api.service.FuelPassService;
import com.lankaautocare.api.service.quota.FuelQuotaProvider.QuotaClearance;
import com.lankaautocare.api.service.quota.FuelQuotaProvider.QuotaRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FuelQuotaServiceTest {

    private FuelPassService fuelPassService;
    private FuelQuotaService service;

    @BeforeEach
    void setUp() {
        fuelPassService = mock(FuelPassService.class);
        LocalPassQuotaProvider local = new LocalPassQuotaProvider();
        ReflectionTestUtils.setField(local, "fuelPassService", fuelPassService);

        service = new FuelQuotaService();
        ReflectionTestUtils.setField(service, "providers", List.of(local, new NationalFuelPassQuotaProvider()));
        ReflectionTestUtils.setField(service, "required", true);
        mode("BOTH");
    }

    private void mode(String mode) {
        ReflectionTestUtils.setField(service, "mode", mode);
    }

    private static QuotaRequest scanned(String code) {
        return new QuotaRequest(code, null, 10, false, null);
    }

    private static QuotaRequest national(String vehicle, String reference) {
        return new QuotaRequest(null, vehicle, 10, true, reference);
    }

    @Test
    void scannedPassIsClearedByOurOwnPass() {
        FuelPass pass = new FuelPass();
        pass.setPassId(7L);
        pass.setVehicleRegNo("CAB-4521");
        when(fuelPassService.authorise("ABCD2345EFGH", 10)).thenReturn(pass);

        QuotaClearance c = service.authorise(scanned("ABCD2345EFGH"));
        assertEquals(FuelQuotaProvider.LOCAL_PASS, c.source());
        assertEquals("CAB-4521", c.vehicleRegNo());
        assertEquals(7L, c.fuelPassId());
    }

    @Test
    void nationalDeductionIsRecordedAsConfirmedByTheAttendant() {
        QuotaClearance c = service.authorise(national(" cab-4521 ", "NFP-88213"));
        assertEquals(FuelQuotaProvider.NATIONAL_FUEL_PASS, c.source());
        assertEquals("CAB-4521", c.vehicleRegNo());
        assertEquals("NFP-88213", c.reference());
        assertNull(c.fuelPassId());
    }

    @Test
    void nationalDeductionDoesNotNeedTheVehicleNumber() {
        QuotaClearance c = service.authorise(national(" ", null));
        assertEquals(FuelQuotaProvider.NATIONAL_FUEL_PASS, c.source());
        assertNull(c.vehicleRegNo());
        assertThrows(ResponseStatusException.class, () -> service.authorise(national("??", null)));
    }

    @Test
    void nothingPresentedIsRefusedWhenQuotaIsRequired() {
        assertThrows(ResponseStatusException.class, () -> service.authorise(new QuotaRequest(null, "CAB-4521", 10, false, null)));
        ReflectionTestUtils.setField(service, "required", false);
        assertNull(service.authorise(new QuotaRequest(null, "CAB-4521", 10, false, null)));
    }

    @Test
    void aProviderTheStationHasTurnedOffIsRefused() {
        mode("LOCAL");
        assertThrows(ResponseStatusException.class, () -> service.authorise(national("CAB-4521", null)));
        mode("NATIONAL");
        assertThrows(ResponseStatusException.class, () -> service.authorise(scanned("ABCD2345EFGH")));
        assertEquals(FuelQuotaProvider.NATIONAL_FUEL_PASS, service.authorise(national("CAB-4521", null)).source());
    }
}
