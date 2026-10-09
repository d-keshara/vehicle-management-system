package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.RmaRequest;
import com.lankaautocare.api.entity.SparePart;
import com.lankaautocare.api.entity.Supplier;
import com.lankaautocare.api.repository.RmaRequestRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;

@Service
public class RmaService {

    @Autowired
    private RmaRequestRepository rmaRepository;

    public RmaRequest raise(SparePart part, int quantity, String reason, Supplier supplier) {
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
