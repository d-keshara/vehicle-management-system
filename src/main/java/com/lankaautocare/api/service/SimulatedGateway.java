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
    public static final Map<String, String> BRAND_NAMES = Map.of("VISA", "Visa", "MASTERCARD", "Mastercard", "AMEX", "Amex");
    public static final Map<String, String> ACCOUNT_TYPES = new LinkedHashMap<>();
    public static final Map<String, String> WALLETS = new LinkedHashMap<>();
    static {
        BANKS.put("CITY", "City Commercial Bank");
        BANKS.put("ISLAND", "Island National Bank");
        BANKS.put("HARBOUR", "Harbour Savings Bank");
        BANKS.put("UNION", "Union Trust Bank");
        BANKS.put("LOTUS", "Lotus Development Bank");
        BANKS.put("PEARL", "Pearl Co-operative Bank");
        ACCOUNT_TYPES.put("SAVINGS", "Savings");
        ACCOUNT_TYPES.put("CURRENT", "Current");
        WALLETS.put("QUICKCASH", "QuickCash");
        WALLETS.put("MPOCKET", "mPocket");
        WALLETS.put("TAPPAY", "TapPay");
    }

    // channel: CARD / BANK / WALLET. provider: bank or wallet name. brand: card scheme. mask: last digits only.
    public record Result(String reference, String channel, String provider, String brand, String mask) {}

    private SimulatedGateway() {}

    // The same checks, in the same words, as utils/paymentRules.ts on the payment page.
    public static Result charge(String cardType, String cardNumber, String expiry, String cvc, String cardholderName) {
        // The customer picks Visa / Mastercard / Amex first; the number must be one.
        String chosen = cardType == null ? "" : cardType.trim().toUpperCase();
        if (!BRAND_NAMES.containsKey(chosen)) throw invalid("Choose your card type first.");
        String digits = cardNumber == null ? "" : cardNumber.replaceAll("[\\s-]", "");
        if (!digits.matches("\\d{12,19}")) throw invalid("Enter the card number.");
        String brand = brand(digits);
        if (brand.equals("CARD")) throw invalid("We accept Visa, Mastercard and Amex — check the first digits.");
        if (!brand.equals(chosen))
            throw invalid("This looks like " + (brand.equals("AMEX") ? "an " : "a ") + BRAND_NAMES.get(brand) + " number, but you chose " + BRAND_NAMES.get(chosen)
                    + ". Pick " + BRAND_NAMES.get(brand) + " above or check the number.");
        if (!validLength(brand, digits.length())) throw invalid("This card number has the wrong number of digits.");
        if (!luhn(digits)) throw invalid("This card number isn't valid — check for a mistyped digit.");
        YearMonth exp;
        try {
            exp = YearMonth.parse(expiry.trim(), DateTimeFormatter.ofPattern("MM/yy"));
        } catch (Exception e) {
            throw invalid("Enter the expiry as MM/YY.");
        }
        if (exp.isBefore(YearMonth.now())) throw invalid("This card has expired.");
        if (exp.isAfter(YearMonth.now().plusYears(20))) throw invalid("That expiry date is too far ahead.");
        int cvcDigits = brand.equals("AMEX") ? 4 : 3;
        if (cvc == null || !cvc.trim().matches("\\d{" + cvcDigits + "}"))
            throw invalid(cvcDigits == 4 ? "Amex codes have 4 digits (front of the card)." : "The security code has 3 digits (back of the card).");
        String nameProblem = holderNameProblem(cardholderName, "Enter the name as printed on the card.");
        if (nameProblem != null) throw invalid(nameProblem);

        if (digits.equals("4000000000000002")) throw declined("Your card was declined by the issuing bank (simulated).");
        if (digits.equals("4000000000009995")) throw declined("Insufficient funds on this card (simulated).");

        return new Result(reference(), CARD, null, brand(digits), digits.substring(digits.length() - 4));
    }

    // Online banking: the customer approves a debit from their own account.
    public static Result bank(String bankCode, String accountType, String accountNumber, String accountHolder) {
        String bank = BANKS.get(bankCode == null ? "" : bankCode.trim().toUpperCase());
        if (bank == null) throw invalid("Choose your bank.");
        String type = ACCOUNT_TYPES.get(accountType == null ? "" : accountType.trim().toUpperCase());
        if (type == null) throw invalid("Choose the account type.");
        String digits = accountNumber == null ? "" : accountNumber.replaceAll("[\\s-]", "");
        if (!digits.matches("\\d{8,16}")) throw invalid("Account numbers have 8 to 16 digits.");
        if (digits.matches("0+")) throw invalid("That isn't a valid account number.");
        String nameProblem = holderNameProblem(accountHolder, "Enter the account holder's name.");
        if (nameProblem != null) throw invalid(nameProblem);

        if (digits.endsWith("0000")) throw declined(bank + " rejected the payment (simulated).");
        if (digits.endsWith("9995")) throw declined("Insufficient funds in this account (simulated).");

        return new Result(reference(), BANK, bank + " · " + type, null, digits.substring(digits.length() - 4));
    }

    // Mobile wallet: confirmed with a one-time code sent to the phone.
    public static Result wallet(String provider, String mobileNumber, String otp) {
        String wallet = WALLETS.get(provider == null ? "" : provider.trim().toUpperCase());
        if (wallet == null) throw invalid("Choose your mobile wallet.");
        String mobile = mobileNumber == null ? "" : mobileNumber.replaceAll("[\\s-]", "");
        // Sri Lankan mobile prefixes 070-078 (073 isn't one).
        if (!mobile.matches("07[0-24-8]\\d{7}")) throw invalid("Enter the mobile number as 07XXXXXXXX.");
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

    private static boolean validLength(String brand, int length) {
        return switch (brand) {
            case "VISA" -> length == 13 || length == 16 || length == 19;
            case "MASTERCARD" -> length == 16;
            case "AMEX" -> length == 15;
            default -> false;
        };
    }

    // Letters (any script), spaces, dots, apostrophes and hyphens, 2 to 50 long.
    private static String holderNameProblem(String raw, String missing) {
        String v = raw == null ? "" : raw.trim().replaceAll("\\s+", " ");
        if (v.isEmpty()) return missing;
        if (v.length() < 2) return "The name is too short.";
        if (v.length() > 50) return "The name is too long.";
        if (!v.matches("\\p{L}[\\p{L} .'-]*")) return "Use letters only (spaces, dots, apostrophes and hyphens are fine).";
        return null;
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
