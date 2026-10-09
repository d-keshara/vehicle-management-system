package com.lankaautocare.api.dto;

import com.lankaautocare.api.entity.AccountsPayable;
import com.lankaautocare.api.entity.FuelDelivery;
import com.lankaautocare.api.entity.RmaRequest;
import com.lankaautocare.api.entity.Supplier;
import com.lankaautocare.api.entity.SupplyRequest;
import com.lankaautocare.api.entity.UserAccount;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;


public final class SupplierDtos {

    private SupplierDtos() {}

    public record SupplierRequest(String companyName, Set<String> categories, String contactPerson, String phone,
                                  String email, String address, String taxId, String notes) {}

    public record PaymentDetailsRequest(String bankName, String bankAccountNumber, Integer paymentTermsDays) {}

    public record StatusRequest(String status, String reason) {}

    public record SupplierOption(Long id, String supplierCode, String companyName, Set<String> categories) {
        public static SupplierOption of(Supplier s) {
            return new SupplierOption(s.getId(), s.getSupplierCode(), s.getCompanyName(), s.getCategories());
        }
    }

    public record SupplierDirectoryEntry(Long id, String supplierCode, String companyName, Set<String> categories,
                                         String status, String contactPerson, String phone, String email,
                                         String address, String taxId, String notes, Integer paymentTermsDays,
                                         boolean bankDetailsOnFile, long activeLogins, LocalDateTime createdAt,
                                         String createdBy, boolean canManage, boolean canChangeStatus) {}

    public record SupplierPortalView(Long id, String supplierCode, String companyName, Set<String> categories,
                                     String status, Integer paymentTermsDays, String contactPerson, String phone,
                                     String email, String taxId) {
        public static SupplierPortalView of(Supplier s) {
            return new SupplierPortalView(s.getId(), s.getSupplierCode(), s.getCompanyName(), s.getCategories(),
                    s.getStatus(), s.getPaymentTermsDays(), s.getContactPerson(), s.getPhone(), s.getEmail(), s.getTaxId());
        }
    }

    public record SupplierFinancials(
            Long supplierId, String supplierCode, String companyName, Set<String> categories, String status,
            Integer paymentTermsDays,
            boolean bankDetailsOnFile,      // can't pay by transfer without them
            BigDecimal invoiced,            // all bills ever raised
            BigDecimal paid,                // all payments made against them
            BigDecimal outstanding,         // invoiced - paid, unpaid bills only
            BigDecimal overdue,             // outstanding past its due date
            long overdueInvoices,
            BigDecimal fuelInvoiced,
            BigDecimal partsInvoiced,
            BigDecimal openOrdersValue,     // ordered/dispatched, not yet received (future liability)
            long openOrders,
            BigDecimal pendingRefundCredit, // RMA refunds approved by the supplier, not yet settled
            BigDecimal netPayable           // outstanding - pendingRefundCredit
    ) {}

    // Bills from payees that aren't registered suppliers (utilities, etc.).
    public record OtherPayeesSummary(long invoices, BigDecimal invoiced, BigDecimal outstanding, BigDecimal overdue) {}

    public record FinancialsResponse(List<SupplierFinancials> suppliers, OtherPayeesSummary otherPayees,
                                     BigDecimal totalOutstanding, BigDecimal totalOverdue,
                                     BigDecimal totalOpenOrders, BigDecimal totalPendingRefundCredit) {}

    // Everything about one supplier in one place. `supplier` is the full
    // record for Finance, or SupplierPortalView for the supplier itself.
    public record SupplierStatement(Object supplier, SupplierFinancials summary, List<AccountsPayable> invoices,
                                    List<FuelDelivery> fuelOrders, List<SupplyRequest> partOrders,
                                    List<RmaRequest> returns) {}

    // Supplier portal logins

    public record CreateLoginRequest(String fullName, String username, String email) {}

    public record ActiveRequest(Boolean active) {}

    public record EmailCredentialsRequest(String temporaryPassword, Boolean isReset) {}

    public record LoginView(Long id, String username, String fullName, String email, boolean active,
                            boolean awaitingFirstLogin, LocalDateTime lastLoginAt) {
        public static LoginView of(UserAccount u) {
            return new LoginView(u.getId(), u.getUsername(), u.getFullName(), u.getEmail(), u.isAccountEnabled(),
                    u.isPasswordChangeRequired(), u.getLastLoginAt());
        }
    }


    public record LoginCredentials(LoginView login, String temporaryPassword, boolean emailSent, String loginUrl) {}
}
