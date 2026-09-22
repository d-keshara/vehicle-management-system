package com.lankaautocare.api.entity;

import jakarta.persistence.Embeddable;
import lombok.Data;
import java.time.LocalDateTime;

@Embeddable
@Data
public class PaymentRecord {
    private Double amountPaid;
    private LocalDateTime paymentDate;
    private String processedBy;
}