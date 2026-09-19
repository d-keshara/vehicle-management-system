package com.lankaautocare.api.dto;

import lombok.Data;
import java.util.List;

@Data
public class PosCheckoutRequest {
    private String customerName;
    private List<CartItem> cartItems;

    @Data
    public static class CartItem {
        private Long partId;
        private int quantity;
    }
}