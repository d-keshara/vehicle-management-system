package com.lankaautocare.api.dto;

import lombok.Data;
import java.util.List;

@Data
public class PosCheckoutRequest {
    private String customerName;
    private List<CartItem> cartItems;

    // How the customer pays at the counter: CASH (default), CARD or BANK_TRANSFER.
    private String paymentMethod;
    // Cash only: what was handed over (change is worked out by the server).
    private Double amountTendered;
    // Card slip last digits or bank transfer reference.
    private String paymentReference;

    @Data
    public static class CartItem {
        private Long partId;
        private int quantity;
    }
}