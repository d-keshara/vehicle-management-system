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

    // Optimistic locking (proposal NFR): two jobs/sales taking the same part at
    // the same moment can no longer overwrite each other's stock change — the
    // second one fails with a conflict and is retried instead of losing units.
    // Primitive + column default so existing rows start at 0.
    @Version
    @Column(nullable = false, columnDefinition = "BIGINT NOT NULL DEFAULT 0")
    private long version;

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
    // received (see SparePartService.receivePurchase), so it reflects
    // the most recent real price actually paid, not a guess.
    @Column(nullable = true)
    private BigDecimal costPrice;

    // Changed only through SparePartService, which records every movement.
    @Column(nullable = false)
    private Integer currentStock;

    @Column(nullable = false)
    private Integer minimumStockLevel;

    // Suggested quantity for a restock order (null = top back up to 2x the minimum).
    @Column(nullable = true)
    private Integer reorderQuantity;

    // Discontinued parts stay for history but can't be used, sold or reordered.
    // Nullable so existing rows (null) count as active.
    @Column(nullable = true)
    private Boolean active;

    // Customer warranty in months from the date of sale. Null = the shop default
    // (autocare.warranty.default-months); 0 = sold without warranty.
    @Column(nullable = true)
    private Integer warrantyMonths;

    private LocalDateTime lastUpdated;

    @PrePersist
    @PreUpdate
    protected void onUpdate() {
        lastUpdated = LocalDateTime.now();
    }

    public Boolean getActive() {
        return active == null || active;
    }

    public boolean isLowStock() {
        return currentStock != null && minimumStockLevel != null && currentStock <= minimumStockLevel;
    }

    public int getSuggestedReorderQuantity() {
        if (reorderQuantity != null && reorderQuantity > 0) return reorderQuantity;
        int min = minimumStockLevel == null ? 0 : minimumStockLevel;
        int stock = currentStock == null ? 0 : currentStock;
        return Math.max(1, min * 2 - stock);
    }
}
