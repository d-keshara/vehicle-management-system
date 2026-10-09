package com.lankaautocare.api.util;

import java.math.BigDecimal;
import java.math.RoundingMode;

public final class Money {

    public static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

    private Money() {}

    // For values arriving from JSON (request DTOs keep Double fields).
    public static BigDecimal of(Double amount) {
        return amount == null ? null : BigDecimal.valueOf(amount).setScale(2, RoundingMode.HALF_UP);
    }

    // liters x price-per-liter, rounded once, at the end.
    public static BigDecimal times(Double liters, BigDecimal pricePerLiter) {
        return BigDecimal.valueOf(liters).multiply(pricePerLiter).setScale(2, RoundingMode.HALF_UP);
    }

    public static BigDecimal nz(BigDecimal amount) {
        return amount == null ? ZERO : amount;
    }

    public static boolean isPositive(BigDecimal amount) {
        return amount != null && amount.signum() > 0;
    }
}
