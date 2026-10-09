package com.lankaautocare.api.service.quota;

public interface FuelQuotaProvider {

    String NATIONAL_FUEL_PASS = "NATIONAL_FUEL_PASS";

    // What the attendant presents at the pump for one sale.
    record QuotaRequest(String vehicleRegNo, double litres, boolean nationalConfirmed, String nationalReference) {}

    // The outcome recorded on the sale.
    //   source      which provider cleared it (NATIONAL_FUEL_PASS)
    //   reference   the other system's reference for the deduction, when there is one
    record QuotaClearance(String source, String vehicleRegNo, String reference) {}

    // Stored on the sale as its quota source.
    String source();

    // Whether this request is meant for this provider.
    boolean handles(QuotaRequest request);

    // Clears the sale or throws ResponseStatusException saying why not.
    QuotaClearance authorise(QuotaRequest request);
}
