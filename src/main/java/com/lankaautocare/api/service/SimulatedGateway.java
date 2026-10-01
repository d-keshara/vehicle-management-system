package com.lankaautocare.api.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

// Stand-in for a real payment processor (e.g. PayHere/Stripe) so online payment
// can be demonstrated without merchant keys or internet. It validates the
// details the way a gateway would and returns only a token-like reference and
// a masked account — card numbers, CVCs and OTPs are never stored or logged.
//
// Bad input is rejected with 400 (the customer fixes the form); a decline by
// the "issuer" is 402 and counts as a failed attempt on the checkout session.
//
// Sandbox test data:
//   Card    4242 4242 4242 4242 approved · 4000 0000 0000 0002 declined · 4000 0000 0000 9995 insufficient funds
//   Bank    any account approved · ending 0000 rejected by the bank · ending 9995 insufficient funds
//   Wallet  OTP 123456 approved · any other OTP wrong · mobile ending 000 insufficient balance
public final class SimulatedGateway {

    public static final String CARD = "CARD";
    public static final String BANK = "BANK";
    public static final String WALLET = "WALLET";
    public static final String SANDBOX_OTP = "123456";

    // Generic names on purpose: this is a sandbox, not a connection to any real bank or wallet.
    public static final Map<String, String> BANKS = new LinkedHashMap<>();
    public static final Map<String, String> WALLETS = new LinkedHashMap<>();
    static {
        BANKS.put("CITY", "City Commercial Bank");
        BANKS.put("ISLAND", "Island National Bank");
        BANKS.put("HARBOUR", "Harbour Savings Bank");
        BANKS.put("UNION", "Union Trust Bank");
        BANKS.put("LOTUS", "Lotus Development Bank");
        BANKS.put("PEARL", "Pearl Co-operative Bank");
        WALLETS.put("QUICKCASH", "QuickCash");
        WALLETS.put("MPOCKET", "mPocket");
        WALLETS.put("TAPPAY", "TapPay");
    }

    // channel: CARD / BANK / WALLET. provider: bank or wallet name. brand: card scheme. mask: last digits only.
    public record Result(String reference, String channel, String provider, String brand, String mask) {}

    private SimulatedGateway() {}

    public static Result charge(String cardNumber, String expiry, String cvc, String cardholderName) {
        String digits = cardNumber == null ? "" : cardNumber.replaceAll("[\\s-]", "");
        if (!digits.matches("\\d{13,19}") || !luhn(digits)) throw invalid("The card number isn't valid.");
        if (cardholderName == null || cardholderName.trim().length() < 2) throw invalid("Enter the name on the card.");
        if (cvc == null || !cvc.trim().matches("\\d{3,4}")) throw invalid("Enter the 3 or 4-digit security code.");
        YearMonth exp;
        try {
            exp = YearMonth.parse(expiry.trim(), DateTimeFormatter.ofPattern("MM/yy"));
        } catch (Exception e) {
            throw invalid("Enter the expiry date as MM/YY.");
        }
        if (exp.isBefore(YearMonth.now())) throw invalid("This card has expired.");

        if (digits.equals("4000000000000002")) throw declined("Your card was declined by the issuing bank (simulated).");
        if (digits.equals("4000000000009995")) throw declined("Insufficient funds on this card (simulated).");

        return new Result(reference(), CARD, null, brand(digits), digits.substring(digits.length() - 4));
    }

    // Online banking: the customer approves a debit from their own account.
    public static Result bank(String bankCode, String accountNumber, String accountHolder) {
        String bank = BANKS.get(bankCode == null ? "" : bankCode.trim().toUpperCase());
        if (bank == null) throw invalid("Choose your bank.");
        String digits = accountNumber == null ? "" : accountNumber.replaceAll("[\\s-]", "");
        if (!digits.matches("\\d{8,16}")) throw invalid("Enter your account number (8 to 16 digits).");
        if (accountHolder == null || accountHolder.trim().length() < 2) throw invalid("Enter the account holder's name.");

        if (digits.endsWith("0000")) throw declined(bank + " rejected the payment (simulated).");
        if (digits.endsWith("9995")) throw declined("Insufficient funds in this account (simulated).");

        return new Result(reference(), BANK, bank, null, digits.substring(digits.length() - 4));
    }

    // Mobile wallet: confirmed with a one-time code sent to the phone.
    public static Result wallet(String provider, String mobileNumber, String otp) {
        String wallet = WALLETS.get(provider == null ? "" : provider.trim().toUpperCase());
        if (wallet == null) throw invalid("Choose your mobile wallet.");
        String mobile = mobileNumber == null ? "" : mobileNumber.replaceAll("[\\s-]", "");
        if (!mobile.matches("07\\d{8}")) throw invalid("Enter the mobile number as 07XXXXXXXX.");
        if (otp == null || !otp.trim().matches("\\d{6}")) throw invalid("Enter the 6-digit code sent to your phone.");

        if (!SANDBOX_OTP.equals(otp.trim())) throw declined("That code is incorrect (simulated).");
        if (mobile.endsWith("000")) throw declined("Insufficient balance in this wallet (simulated).");

        return new Result(reference(), WALLET, wallet, null, mobile.substring(mobile.length() - 4));
    }

    private static String reference() {
        return "SIM-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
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

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException declined(String message) {
        return new ResponseStatusException(HttpStatus.PAYMENT_REQUIRED, message);
    }
}
