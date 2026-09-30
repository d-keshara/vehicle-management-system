package com.lankaautocare.api.security;

import java.security.SecureRandom;

// One place for password rules and for generating temporary passwords.
public final class PasswordPolicy {

    // No 0/O, 1/l/I — temporary passwords get read out or copied by hand.
    private static final String LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghjkmnpqrstuvwxyz";
    private static final String DIGITS = "23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private PasswordPolicy() {}

    // Returns a message describing what's wrong, or null if the password is acceptable.
    public static String problemWith(String password) {
        if (password == null || password.length() < 8) return "Password must be at least 8 characters.";
        if (password.length() > 72) return "Password must be at most 72 characters.";
        if (password.chars().noneMatch(Character::isLetter)) return "Password must contain at least one letter.";
        if (password.chars().noneMatch(Character::isDigit)) return "Password must contain at least one number.";
        return null;
    }

    // 12 characters, always with letters and digits, so it passes the policy.
    public static String generateTemporary() {
        String all = LETTERS + DIGITS;
        StringBuilder sb = new StringBuilder();
        sb.append(LETTERS.charAt(RANDOM.nextInt(LETTERS.length())));
        sb.append(DIGITS.charAt(RANDOM.nextInt(DIGITS.length())));
        for (int i = 0; i < 10; i++) sb.append(all.charAt(RANDOM.nextInt(all.length())));
        return sb.toString();
    }
}
