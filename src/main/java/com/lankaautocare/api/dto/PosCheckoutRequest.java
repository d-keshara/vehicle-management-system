package com.lankaautocare.api.dto;

import lombok.Data;
import java.util.List;

@Data
public class PosCheckoutRequest {
    private String customerName;
    private List<CartItem> cartItems;

    private String paymentMethod;
    private Double amountTendered;
    private String paymentReference;

    @Data
    public static class CartItem {
        private Long partId;
        private int quantity;
    }
}