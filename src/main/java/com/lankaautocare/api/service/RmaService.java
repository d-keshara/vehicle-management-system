package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.RmaRequest;
import com.lankaautocare.api.entity.SparePart;
import com.lankaautocare.api.entity.Supplier;
import com.lankaautocare.api.repository.RmaRequestRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;

// The one place a supplier return (RMA) is created. Used when the inventory
// manager returns defective shelf stock and when a customer warranty claim
// sends a faulty unit back — both end up in the same RMA list.
@Service
public class RmaService {

    @Autowired
    private RmaRequestRepository rmaRepository;

    // Stock movements are the caller's job: shelf returns take the units out of
    // stock, warranty returns don't (the faulty unit came back from the customer).
    public RmaRequest raise(SparePart part, int quantity, String reason, Supplier supplier) {
        // Credit value is what we PAID for the parts (cost price), which is
        // what the supplier refunds — not our retail selling price. Falls
        // back to retail only for parts with no recorded cost.
        BigDecimal perUnit = part.getCostPrice() != null && part.getCostPrice().signum() > 0 ? part.getCostPrice() : part.getUnitPrice();

        RmaRequest rma = new RmaRequest();
        rma.setPartCode(part.getPartCode());
        rma.setPartName(part.getName());
        rma.setQuantity(quantity);
        rma.setReason(reason);
        rma.setSupplierId(supplier.getId());
        rma.setSupplierName(supplier.getCompanyName());
        rma.setTotalValue(perUnit == null ? 0.0 : perUnit.multiply(BigDecimal.valueOf(quantity)).doubleValue());
        return rmaRepository.save(rma);
    }

    public static String reference(Long rmaId) {
        return String.format("RMA-%04d", rmaId);
    }
}
