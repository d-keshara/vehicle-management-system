package com.lankaautocare.api.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

// Stand-in for a real card gateway (e.g. PayHere/Stripe) so online payment can
// be demonstrated without merchant keys or internet. It validates the card the
// way a gateway would and returns only a token-like reference, brand and last 4
// digits — the card number and CVC are never stored or logged.
//
// Test cards (any future expiry, any 3-digit CVC):
//   4242 4242 4242 4242  -> approved
//   4000 0000 0000 0002  -> declined by issuer
//   4000 0000 0000 9995  -> insufficient funds
public final class SimulatedGateway {

    public record Result(String reference, String brand, String last4) {}

    private SimulatedGateway() {}

    public static Result charge(String cardNumber, String expiry, String cvc, String cardholderName) {
        String digits = cardNumber == null ? "" : cardNumber.replaceAll("[\\s-]", "");
        if (!digits.matches("\\d{13,19}") || !luhn(digits)) throw declined("The card number isn't valid.");
        if (cardholderName == null || cardholderName.trim().length() < 2) throw declined("Enter the name on the card.");
        if (cvc == null || !cvc.trim().matches("\\d{3,4}")) throw declined("Enter the 3 or 4-digit security code.");
        YearMonth exp;
        try {
            exp = YearMonth.parse(expiry.trim(), DateTimeFormatter.ofPattern("MM/yy"));
        } catch (Exception e) {
            throw declined("Enter the expiry date as MM/YY.");
        }
        if (exp.isBefore(YearMonth.now())) throw declined("This card has expired.");

        if (digits.equals("4000000000000002")) throw declined("Your card was declined by the issuing bank (simulated).");
        if (digits.equals("4000000000009995")) throw declined("Insufficient funds on this card (simulated).");

        String reference = "SIM-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        return new Result(reference, brand(digits), digits.substring(digits.length() - 4));
    }

    private static String brand(String digits) {
        if (digits.startsWith("4")) return "VISA";
        int two = Integer.parseInt(digits.substring(0, 2));
        int four = Integer.parseInt(digits.substring(0, 4));
        if ((two >= 51 && two <= 55) || (four >= 2221 && four <= 2720)) return "MASTERCARD";
        if (two == 34 || two == 37) return "AMEX";
        return "CARD";
    }

    private static boolean luhn(String digits) {
        int sum = 0;
        boolean dbl = false;
        for (int i = digits.length() - 1; i >= 0; i--) {
            int d = digits.charAt(i) - '0';
            if (dbl) {
                d *= 2;
                if (d > 9) d -= 9;
            }
            sum += d;
            dbl = !dbl;
        }
        return sum % 10 == 0;
    }

    private static ResponseStatusException declined(String message) {
        return new ResponseStatusException(HttpStatus.PAYMENT_REQUIRED, message);
    }
}
