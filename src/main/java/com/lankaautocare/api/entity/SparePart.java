package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Data
@Table(name = "spare_part")
public class SparePart {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long partID;

    @Column(nullable = false, unique = true)
    private String partCode;

    @Column(nullable = false)
    private String name;

    private String description;

    @Column(nullable = false)
    private String category;

    @Column(nullable = false)
    private BigDecimal unitPrice;

    // What we pay the supplier — distinct from unitPrice (what we charge the
    // customer). Previously there was only one price field on this entity,
    // which meant a restock's "Agreed Unit Price" had nothing accurate to
    // default from and ended up pre-filled with the RETAIL price instead —
    // a purchase order that silently matched the sale price has zero margin
    // and misrepresents true cost of goods in the payables ledger. This gets
    // updated automatically whenever a purchase order for this part is
    // received (see SupplyRequestController.receiveOrder), so it reflects
    // the most recent real price actually paid, not a guess.
    @Column(nullable = true)
    private BigDecimal costPrice;

    @Column(nullable = false)
    private Integer currentStock;

    @Column(nullable = false)
    private Integer minimumStockLevel;

    private LocalDateTime lastUpdated;

    @PrePersist
    @PreUpdate
    protected void onUpdate() {
        lastUpdated = LocalDateTime.now();
    }
}