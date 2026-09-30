package com.lankaautocare.api.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;

// Vendor master record: the supplier COMPANY. Portal logins (UserAccount
// with role SUPPLIER) belong to a supplier via UserAccount.supplierId, the
// same way ERP systems separate the business partner from its users.
//
// "What a supplier sells" is its categories, not its role: one SUPPLIER role
// grants portal access, and categories decide which procurement flows
// (fuel / spare parts) it can be ordered from and which portal pages it sees.
@Entity
@Data
@Table(name = "supplier")
public class Supplier {

    public static final String FUEL = "FUEL";
    public static final String SPARE_PARTS = "SPARE_PARTS";
    public static final Set<String> ALL_CATEGORIES = Set.of(FUEL, SPARE_PARTS);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // e.g. SUP-0007. Assigned from the id right after the first insert.
    @Column(nullable = true, unique = true)
    private String supplierCode;

    @Column(nullable = false, unique = true)
    private String companyName;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "supplier_category", joinColumns = @JoinColumn(name = "supplier_id"))
    @Column(name = "category", nullable = false)
    private Set<String> categories = new HashSet<>();

    // ACTIVE can be ordered from; SUSPENDED keeps its history and open
    // obligations but can't receive new orders.
    @Column(nullable = false)
    private String status = "ACTIVE";

    @Column(nullable = true)
    private String contactPerson;

    @Column(nullable = true)
    private String phone;

    @Column(nullable = true)
    private String email;

    @Column(nullable = true, length = 500)
    private String address;

    // VAT / TIN registration number printed on the supplier's invoices.
    @Column(nullable = true)
    private String taxId;

    // Payment details are Finance-only; the ordering screens get a slim
    // SupplierOption view without them.
    @Column(nullable = true)
    private String bankName;

    @Column(nullable = true)
    private String bankAccountNumber;

    // Invoice due date = received date + this many days.
    @Column(nullable = false)
    private Integer paymentTermsDays = 30;

    // Who last set the bank details / terms (always Finance). The people who
    // onboard a supplier never touch where its money is paid.
    @Column(nullable = true)
    private String paymentDetailsSetBy;

    @Column(nullable = true)
    private LocalDateTime paymentDetailsSetAt;

    @Column(nullable = true, length = 1000)
    private String notes;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(nullable = true)
    private String createdBy;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }

    @JsonIgnore
    public boolean isActive() {
        return "ACTIVE".equals(status);
    }

    public boolean supplies(String category) {
        return categories != null && categories.contains(category);
    }
}
