package com.lankaautocare.api.service.quota;

// One way of checking a vehicle's fuel quota before a pump sale. The sale itself
// (pump, tank, price, receipt) doesn't know or care which provider answered — so a
// different quota authority can be added without touching the sale flow.
public interface FuelQuotaProvider {

    String LOCAL_PASS = "LOCAL_PASS";
    String NATIONAL_FUEL_PASS = "NATIONAL_FUEL_PASS";

    // What the attendant presents at the pump for one sale.
    record QuotaRequest(String fuelPassCode, String vehicleRegNo, double litres,
                        boolean nationalConfirmed, String nationalReference) {}

    // The outcome recorded on the sale.
    //   source      which provider cleared it (LOCAL_PASS / NATIONAL_FUEL_PASS)
    //   fuelPassId  our own pass, when one was scanned
    //   reference   the other system's reference for the deduction, when there is one
    record QuotaClearance(String source, String vehicleRegNo, Long fuelPassId, String reference) {}

    // Stored on the sale as its quota source.
    String source();

    // Whether this request is meant for this provider.
    boolean handles(QuotaRequest request);

    // Clears the sale or throws ResponseStatusException saying why not.
    QuotaClearance authorise(QuotaRequest request);
}
