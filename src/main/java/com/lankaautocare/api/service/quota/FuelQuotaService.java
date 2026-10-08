package com.lankaautocare.api.service.quota;

import com.lankaautocare.api.service.quota.FuelQuotaProvider.QuotaClearance;
import com.lankaautocare.api.service.quota.FuelQuotaProvider.QuotaRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// Picks the quota provider for a pump sale. Today that is only the National Fuel
// Pass; another authority (or official API access) is one more provider, with no
// change to the sale flow.
@Service
public class FuelQuotaService {

    @Autowired
    private List<FuelQuotaProvider> providers;

    // When true, no fuel is sold without a quota clearance.
    @Value("${autocare.fuelpass.required:true}")
    private boolean required;

    // Where the attendant opens the official station app.
    @Value("${autocare.fuelpass.national.station-url:https://fuelpass.gov.lk/}")
    private String nationalStationUrl;

    public Map<String, Object> settings() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("required", required);
        out.put("nationalStationUrl", nationalStationUrl);
        return out;
    }

    // Returns the clearance to record on the sale, or null when no quota check
    // applies (nothing presented and it isn't required).
    public QuotaClearance authorise(QuotaRequest request) {
        for (FuelQuotaProvider provider : providers) {
            if (provider.handles(request)) return provider.authorise(request);
        }
        if (!required) return null;
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "Deduct the litres in the National Fuel Pass app and confirm it before selling fuel.");
    }
}
