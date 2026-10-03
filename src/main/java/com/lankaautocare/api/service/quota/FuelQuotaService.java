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

// Picks the quota provider for a pump sale. Which providers the station uses is
// a setting, so moving from our own pass to the national one (or running both)
// needs no code change.
@Service
public class FuelQuotaService {

    public static final String MODE_LOCAL = "LOCAL";
    public static final String MODE_NATIONAL = "NATIONAL";
    public static final String MODE_BOTH = "BOTH";

    @Autowired
    private List<FuelQuotaProvider> providers;

    // LOCAL = our own QR pass, NATIONAL = National Fuel Pass via the official app, BOTH = attendant chooses.
    @Value("${autocare.fuelpass.mode:BOTH}")
    private String mode;

    // When true, no fuel is sold without a quota clearance from an enabled provider.
    @Value("${autocare.fuelpass.required:true}")
    private boolean required;

    // Where the attendant opens the official station app.
    @Value("${autocare.fuelpass.national.station-url:https://fuelpass.gov.lk/}")
    private String nationalStationUrl;

    public Map<String, Object> settings() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("required", required);
        out.put("mode", mode());
        out.put("localEnabled", enabled(FuelQuotaProvider.LOCAL_PASS));
        out.put("nationalEnabled", enabled(FuelQuotaProvider.NATIONAL_FUEL_PASS));
        out.put("nationalStationUrl", nationalStationUrl);
        return out;
    }

    // Returns the clearance to record on the sale, or null when no quota check
    // applies (nothing presented and it isn't required).
    public QuotaClearance authorise(QuotaRequest request) {
        for (FuelQuotaProvider provider : providers) {
            if (!provider.handles(request)) continue;
            if (!enabled(provider.source()))
                throw bad(FuelQuotaProvider.LOCAL_PASS.equals(provider.source())
                        ? "This station uses the National Fuel Pass. Deduct the litres in the official app instead."
                        : "This station uses its own fuel pass. Scan the vehicle's pass QR instead.");
            return provider.authorise(request);
        }
        if (!required) return null;
        throw bad(switch (mode()) {
            case MODE_LOCAL -> "Scan the vehicle's fuel pass QR before selling fuel.";
            case MODE_NATIONAL -> "Deduct the litres in the National Fuel Pass app and confirm it before selling fuel.";
            default -> "Scan the vehicle's fuel pass QR, or confirm the National Fuel Pass deduction, before selling fuel.";
        });
    }

    private String mode() {
        String m = mode == null ? "" : mode.trim().toUpperCase();
        return MODE_LOCAL.equals(m) || MODE_NATIONAL.equals(m) ? m : MODE_BOTH;
    }

    private boolean enabled(String source) {
        return switch (mode()) {
            case MODE_LOCAL -> FuelQuotaProvider.LOCAL_PASS.equals(source);
            case MODE_NATIONAL -> FuelQuotaProvider.NATIONAL_FUEL_PASS.equals(source);
            default -> true;
        };
    }

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }
}
