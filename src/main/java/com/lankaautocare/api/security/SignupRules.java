package com.lankaautocare.api.security;

import java.util.regex.Pattern;

// Rules for people's names, emails and phone numbers: the public sign-up form
// and the walk-in customer on a job card or invoice. The frontend checks the
// same rules as the user types (utils/signupRules.ts); these are the ones that count.
public final class SignupRules {

    // Starts with a letter; then letters, numbers, dots or underscores. No spaces.
    private static final Pattern USERNAME = Pattern.compile("^[A-Za-z][A-Za-z0-9._]*$");
    // Letters in any script (Sinhala and Tamil names too), single spaces, . ' -
    private static final Pattern FULL_NAME = Pattern.compile("^\\p{L}[\\p{L} .'-]*$");
    private static final Pattern PHONE = Pattern.compile("^(\\+94|0)\\d{9}$");
    private static final Pattern EMAIL =Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,}$");

    private SignupRules() {}

    // Trims and squeezes repeated spaces, so "  Nimal   Perera " is stored as "Nimal Perera".
    public static String tidyName(String fullName) {
        return fullName == null ? null : fullName.trim().replaceAll("\\s+", " ");
    }

    public static String tidyEmail(String email) {
        return email == null ? null : email.trim().toLowerCase();
    }

    // Each returns a message describing what's wrong, or null if the value is acceptable.

    public static String problemWithUsername(String username) {
        if (username == null || username.isEmpty()) return "Username is required.";
        if (username.chars().anyMatch(Character::isWhitespace)) return "Username cannot contain spaces.";
        if (username.length() < 3) return "Username must be at least 3 characters.";
        if (username.length() > 20) return "Username must be at most 20 characters.";
        if (!USERNAME.matcher(username).matches())
            return "Username must start with a letter and use only letters, numbers, dots or underscores.";
        if (username.endsWith(".") || username.endsWith("_")) return "Username cannot end with a dot or underscore.";
        if (username.contains("..") || username.contains("__")) return "Username cannot have two dots or underscores in a row.";
        return null;
    }

    public static String problemWithFullName(String fullName) {
        if (fullName == null || fullName.isEmpty()) return "Full name is required.";
        if (fullName.length() < 2) return "Full name must be at least 2 characters.";
        if (fullName.length() > 60) return "Full name must be at most 60 characters.";
        if (!FULL_NAME.matcher(fullName).matches()) return "Full name can only contain letters, spaces, dots, apostrophes and hyphens.";
        return null;
    }

    // "077 123-4567" -> "0771234567"; "+94 77 123 4567" -> "+94771234567".
    public static String tidyPhone(String phone) {
        return phone == null ? null : phone.replaceAll("[\\s()-]", "");
    }

    // Sri Lankan numbers: 0 + 9 digits, or +94 + 9 digits.
    public static String problemWithPhone(String phone) {
        if (phone == null || phone.isEmpty()) return null; // optional
        if (!PHONE.matcher(phone).matches()) return "Enter a valid phone number, e.g. 0771234567.";
        return null;
    }

    public static String problemWithEmail(String email) {
        if (email == null || email.isEmpty()) return "Email address is required.";
        if (email.length() > 100) return "Email address must be at most 100 characters.";
        if (!EMAIL.matcher(email).matches()) return "Please enter a valid email address.";
        return null;
    }
}
