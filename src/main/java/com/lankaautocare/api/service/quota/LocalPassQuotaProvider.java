package com.lankaautocare.api.service.quota;

import com.lankaautocare.api.entity.FuelPass;
import com.lankaautocare.api.service.FuelPassService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

// The station's own QR pass: the code scanned at the pump is looked up in our
// database and the litres must fit in what is left of that vehicle's week.
@Component
public class LocalPassQuotaProvider implements FuelQuotaProvider {

    @Autowired
    private FuelPassService fuelPassService;

    @Override
    public String source() {
        return LOCAL_PASS;
    }

    @Override
    public boolean handles(QuotaRequest request) {
        return request.fuelPassCode() != null && !request.fuelPassCode().isBlank();
    }

    @Override
    public QuotaClearance authorise(QuotaRequest request) {
        FuelPass pass = fuelPassService.authorise(request.fuelPassCode(), request.litres());
        return new QuotaClearance(LOCAL_PASS, pass.getVehicleRegNo(), pass.getPassId(), null);
    }
}
