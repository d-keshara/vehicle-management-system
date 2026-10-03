package com.lankaautocare.api.service.quota;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

// Sri Lanka's National Fuel Pass (fuelpass.gov.lk).
//
// The national system has no interface that outside software can call: a
// licensed dealer scans the driver's QR and deducts the litres in the official
// station app. So this provider does NOT verify anything with the government.
// It records that the attendant did the deduction there — an attested entry, not
// a checked one. The vehicle number and the app's reference are optional notes:
// with a queue at the pump the attendant shouldn't have to type either.
//
// If the station is ever given official API access, authorise() is the one place
// to change: call the national service with the vehicle and litres, and return
// its transaction id as the reference. Nothing else in the sale flow moves.
@Component
public class NationalFuelPassQuotaProvider implements FuelQuotaProvider {

    @Override
    public String source() {
        return NATIONAL_FUEL_PASS;
    }

    @Override
    public boolean handles(QuotaRequest request) {
        return request.nationalConfirmed();
    }

    @Override
    public QuotaClearance authorise(QuotaRequest request) {
        String vehicle = request.vehicleRegNo() == null || request.vehicleRegNo().isBlank()
                ? null : request.vehicleRegNo().trim().toUpperCase();
        if (vehicle != null && !vehicle.matches("[A-Z0-9 -]{3,15}"))
            throw bad("Vehicle number looks wrong — use letters, digits and dashes (e.g. CAB-4521).");
        if (!request.nationalConfirmed())
            throw bad("Confirm the litres were deducted in the National Fuel Pass app.");

        String reference = request.nationalReference() == null || request.nationalReference().isBlank()
                ? null : request.nationalReference().trim();
        if (reference != null && !reference.matches("[A-Za-z0-9 ./#-]{1,40}"))
            throw bad("The National Fuel Pass reference can only hold letters, digits and - / . # (40 at most).");

        // <-- An official API call would go here, replacing the attendant's confirmation.
        return new QuotaClearance(NATIONAL_FUEL_PASS, vehicle, null, reference);
    }

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }
}
