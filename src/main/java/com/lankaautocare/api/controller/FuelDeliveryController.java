package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.AccountsPayable;
import com.lankaautocare.api.entity.FuelDelivery;
import com.lankaautocare.api.entity.FuelTank;
import com.lankaautocare.api.entity.Supplier;
import com.lankaautocare.api.repository.AccountsPayableRepository;
import com.lankaautocare.api.repository.FuelDeliveryRepository;
import com.lankaautocare.api.repository.FuelTankRepository;
import com.lankaautocare.api.service.AuditLogService;
import com.lankaautocare.api.service.FuelTankService;
import com.lankaautocare.api.service.SupplierService;
import com.lankaautocare.api.util.Money;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

// Deliberately no @CrossOrigin(origins = "*") here — SecurityConfig's global
// CorsConfigurationSource bean is what Spring Security actually enforces for
// CORS; the annotation would be inert at best and a misleading signal in the
// code at worst (see the earlier note on PumpAssignmentController).
@RestController
@RequestMapping("/api/fuel-deliveries")
public class FuelDeliveryController {

    @Autowired
    private FuelDeliveryRepository fuelDeliveryRepository;

    @Autowired
    private FuelTankRepository fuelTankRepository;

    @Autowired
    private AccountsPayableRepository accountsPayableRepository;

    @Autowired
    private SupplierService supplierService;

    @Autowired
    private AuditLogService auditLogService;

    @Autowired
    private FuelTankService fuelTankService;

    // supplierId is a Supplier (company) record approved for FUEL — see
    // GET /api/suppliers/options?category=FUEL.
    public record OrderRequest(Long supplierId, String fuelType, Double litersOrdered, Double agreedPricePerLiter) {}
    public record ReceiveRequest(Double litersReceived, Double newPumpPrice, String deliveryNoteNumber, String vehicleNumber) {}
    public record DispatchRequest(Double confirmedPricePerLiter) {}
    public record CancelRequest(String reason) {}

    // 1. Fetch deliveries — a supplier sees only its own company's orders;
    // the supervisor, Finance (read-only: open orders are future liabilities)
    // and the owner see all of them.
    @GetMapping
    @PreAuthorize("hasAnyAuthority('FUEL_STATION_SUPERVISOR', 'SUPPLIER', 'ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN', 'EXECUTIVE_OWNER')")
    public ResponseEntity<?> getDeliveries() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (SupplierService.isSupplier(auth)) {
            try {
                return ResponseEntity.ok(fuelDeliveryRepository.findBySupplierId(supplierService.currentSupplier().getId()));
            } catch (RuntimeException e) {
                return ResponseEntity.badRequest().body(e.getMessage());
            }
        }
        return ResponseEntity.ok(fuelDeliveryRepository.findAll());
    }

    // 2. Supervisor places a fuel purchase order
    // @Transactional + locked tank read: two orders placed at the same moment
    // can't both pass the space check below.
    @Transactional
    @PostMapping("/order")
    @PreAuthorize("hasAnyAuthority('FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN')")
    public ResponseEntity<?> placeOrder(@RequestBody OrderRequest request) {
        if (request.fuelType() == null || request.fuelType().isBlank())
            return ResponseEntity.badRequest().body("Fuel type is required.");
        if (request.litersOrdered() == null || request.litersOrdered() <= 0)
            return ResponseEntity.badRequest().body("Liters ordered must be greater than zero.");
        if (request.agreedPricePerLiter() == null || request.agreedPricePerLiter() <= 0)
            return ResponseEntity.badRequest().body("Agreed price per liter must be greater than zero.");

        // Only an ACTIVE supplier approved for fuel can be ordered from.
        Supplier supplier;
        try {
            supplier = supplierService.requireOrderable(request.supplierId(), Supplier.FUEL);
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }

        // Fail fast rather than at receiving time: this fuel type needs a
        // tank to physically receive into later.
        Optional<FuelTank> tankOpt = fuelTankRepository.findByFuelTypeForUpdate(request.fuelType());
        if (tankOpt.isEmpty())
            return ResponseEntity.badRequest().body("No tank exists for " + request.fuelType() + " yet — create the tank first.");

        // Space (ullage) check at ORDER time. Checking only at receiving is
        // too late — the bowser is already on the forecourt with fuel that
        // won't fit. Liters already ordered but not yet received count as
        // taken, since they're on their way into the same tank.
        FuelTank tank = tankOpt.get();
        double ullage = tank.getCapacity() - tank.getCurrentStock();
        double onOrder = fuelDeliveryRepository
                .findByFuelTypeAndStatusIn(request.fuelType(), List.of("ORDERED", "DISPATCHED")).stream()
                .mapToDouble(FuelDelivery::getLitersOrdered)
                .sum();
        double available = Math.max(0, ullage - onOrder);
        if (request.litersOrdered() > available)
            return ResponseEntity.badRequest().body(String.format(
                    "Not enough space in the %s tank: %.0fL free, %.0fL already on order, so at most %.0fL can be ordered.",
                    request.fuelType(), ullage, onOrder, available));

        // Built server-side: binding the entity directly let a caller send an
        // existing id and overwrite another delivery.
        FuelDelivery order = new FuelDelivery();
        order.setSupplierId(supplier.getId());
        order.setSupplierName(supplier.getCompanyName());
        order.setFuelType(request.fuelType());
        order.setLitersOrdered(request.litersOrdered());
        BigDecimal price = Money.of(request.agreedPricePerLiter());
        order.setAgreedPricePerLiter(price);
        order.setOrderedPricePerLiter(price);
        order.setTotalExpectedValue(Money.times(request.litersOrdered(), price));
        order.setStatus("ORDERED");
        return ResponseEntity.ok(fuelDeliveryRepository.save(order));
    }

    // 3. Supplier dispatches the bowser — and CONFIRMS the real price here.
    // Fuel prices move day to day more than almost anything else in this
    // system, so the price agreed when the order was placed can easily be
    // stale by the time the bowser actually leaves the depot. This is where
    // the supplier locks in what it actually costs today.
    @Transactional
    @PutMapping("/{id}/dispatch")
    @PreAuthorize("hasAnyAuthority('SUPPLIER', 'SUPER_ADMIN')")
    public ResponseEntity<?> dispatchDelivery(@PathVariable Long id, @RequestBody(required = false) DispatchRequest request) {
        Optional<FuelDelivery> reqOpt = fuelDeliveryRepository.findByIdForUpdate(id);
        if (reqOpt.isEmpty()) return ResponseEntity.badRequest().body("Delivery not found.");

        FuelDelivery delivery = reqOpt.get();

        // A supplier may only act on its own company's orders.
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (SupplierService.isSupplier(auth)) {
            try {
                supplierService.assertOwnedByCurrentSupplier(delivery.getSupplierId());
            } catch (SecurityException e) {
                return ResponseEntity.status(403).body(e.getMessage());
            } catch (RuntimeException e) {
                return ResponseEntity.badRequest().body(e.getMessage());
            }
        }

        if (!"ORDERED".equals(delivery.getStatus()))
            return ResponseEntity.badRequest().body("Only ordered deliveries can be dispatched.");

        if (request != null && request.confirmedPricePerLiter() != null) {
            if (request.confirmedPricePerLiter() <= 0) return ResponseEntity.badRequest().body("Confirmed price must be greater than zero.");
            BigDecimal previous = delivery.getAgreedPricePerLiter();
            BigDecimal confirmed = Money.of(request.confirmedPricePerLiter());
            delivery.setAgreedPricePerLiter(confirmed);
            delivery.setTotalExpectedValue(Money.times(delivery.getLitersOrdered(), confirmed));
            if (previous == null || previous.compareTo(confirmed) != 0) {
                auditLogService.logAction("FUEL_PRICE_CONFIRMED", String.format(
                        "Supplier %s changed FD-%05d price from Rs.%s to Rs.%s per liter at dispatch.",
                        auth.getName(), delivery.getId(), previous == null ? "-" : previous.toPlainString(), confirmed.toPlainString()));
            }
        }
        delivery.setStatus("DISPATCHED");
        return ResponseEntity.ok(fuelDeliveryRepository.save(delivery));
    }

    // 4. Supervisor receives the bowser at the station -> Triggers Tank &
    // Finance Automation, adapted from SupplyRequestController.receiveOrder:
    //   - Billing is based on the ACTUAL measured liters received (the
    //     supervisor's dip-stick reading), not the originally ordered amount
    //     — real bowser deliveries commonly vary slightly, and this keeps the
    //     invoice honest to what genuinely arrived rather than what was
    //     merely requested.
    //   - Tank stock updates through the SAME pessimistic-locked finder
    //     FuelSaleService uses for sales, since a delivery landing at the
    //     same moment as a live sale on that tank needs the same protection
    //     against a lost update that sales already have.
    //   - Wrapped in @Transactional because it writes to three things
    //     together (the delivery record, the tank, and a new payable
    //     invoice) — a partial failure must roll all three back, not leave
    //     them out of sync.
    @Transactional
    @PutMapping("/{id}/receive")
    @PreAuthorize("hasAnyAuthority('FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN')")
    public ResponseEntity<?> receiveDelivery(@PathVariable Long id, @RequestBody ReceiveRequest request) {
        if (request.litersReceived() == null || request.litersReceived() <= 0)
            return ResponseEntity.badRequest().body("Enter the measured liters received.");
        // The supplier's delivery note is the paper trail the invoice is
        // checked against — no note, no receipt.
        if (request.deliveryNoteNumber() == null || request.deliveryNoteNumber().isBlank())
            return ResponseEntity.badRequest().body("Enter the supplier's delivery note number.");
        if (request.newPumpPrice() != null && request.newPumpPrice() > FuelTankService.MAX_PRICE_PER_LITRE.doubleValue())
            return ResponseEntity.badRequest().body("That pump price looks wrong - a litre can't cost more than Rs. "
                    + FuelTankService.MAX_PRICE_PER_LITRE.toPlainString() + ".");

        // Locked before the status check: the tank lock below alone let a second click
        // pass this check with a stale status and receive the same delivery twice.
        Optional<FuelDelivery> reqOpt = fuelDeliveryRepository.findByIdForUpdate(id);
        if (reqOpt.isEmpty()) return ResponseEntity.badRequest().body("Delivery not found.");

        FuelDelivery delivery = reqOpt.get();
        if (!"DISPATCHED".equals(delivery.getStatus()))
            return ResponseEntity.badRequest().body("Only dispatched deliveries can be received.");

        FuelTank tank = fuelTankRepository.findByFuelTypeForUpdate(delivery.getFuelType())
                .orElseThrow(() -> new RuntimeException("Master tank not found for " + delivery.getFuelType()));

        if (tank.getCurrentStock() + request.litersReceived() > tank.getCapacity()) {
            return ResponseEntity.badRequest().body("Delivery rejected: exceeds the tank's safe capacity. Confirm the measured amount before retrying.");
        }

        delivery.setLitersReceived(request.litersReceived());
        delivery.setStatus("RECEIVED");
        delivery.setReceivedDate(LocalDate.now());
        delivery.setDeliveryNoteNumber(request.deliveryNoteNumber().trim());
        delivery.setVehicleNumber(request.vehicleNumber() == null || request.vehicleNumber().isBlank() ? null : request.vehicleNumber().trim().toUpperCase());

        // AUTOMATION A: top up the live tank with the actual delivered amount
        tank.setCurrentStock(tank.getCurrentStock() + request.litersReceived());
        // Optional: update the pump (retail) price at the same time stock
        // arrives. Left optional rather than automatic — unlike spare parts,
        // fuel pump pricing is often set by broader market/regulatory
        // factors, not simply cost-plus-margin per delivery, so this should
        // stay a deliberate choice by the supervisor, not an automatic tie.
        if (request.newPumpPrice() != null && request.newPumpPrice() > 0) {
            fuelTankService.applyPriceChange(tank, Money.of(request.newPumpPrice()), "DELIVERY", String.format("FD-%05d", delivery.getId()));
        }
        fuelTankRepository.save(tank);

        // AUTOMATION B: generate the Accounts Payable invoice, billed on what
        // actually arrived. "FUEL" is already a recognized supplyCategory —
        // the manual "Log Utility/Fuel Bill" form on the Payables page uses
        // the same value, so this shows up in the same ledger, filterable
        // the same way, with no special-casing needed on the frontend.
        BigDecimal actualInvoiceAmount = Money.times(request.litersReceived(), delivery.getAgreedPricePerLiter());

        AccountsPayable invoice = new AccountsPayable();
        invoice.setSupplierName(delivery.getSupplierName());
        invoice.setSupplierId(delivery.getSupplierId());
        invoice.setSupplyCategory("FUEL");
        // AccountsPayable is shared with the rest of the system and still
        // stores Double; the amount is already rounded to the cent here.
        invoice.setTotalInvoiceAmount(actualInvoiceAmount.doubleValue());
        invoice.setAmountPaid(0.0);
        invoice.setStatus("UNPAID");
        // Due on the supplier's agreed payment terms, not a fixed 30 days.
        invoice.setDueDate(delivery.getSupplierId() != null
                ? supplierService.dueDateFor(supplierService.require(delivery.getSupplierId()))
                : LocalDate.now().plusDays(30));
        AccountsPayable savedInvoice = accountsPayableRepository.save(invoice);

        // Two-way link: delivery -> the bill that pays for it.
        delivery.setPayableId(savedInvoice.getInvoiceId());
        fuelDeliveryRepository.save(delivery);

        double variance = request.litersReceived() - delivery.getLitersOrdered();
        String varianceNote = Math.abs(variance) > 0.01
                ? String.format(" Variance from order: %.2fL.", variance)
                : "";

        return ResponseEntity.ok(String.format(
                "Delivery received. Tank topped up %.2fL and invoice #%d for Rs.%s was sent to Finance.%s",
                request.litersReceived(), savedInvoice.getInvoiceId(), actualInvoiceAmount.toPlainString(), varianceNote
        ));
    }

    // 5. Cancel an order that hasn't left the depot. The supervisor may
    // cancel (plans changed); the supplier may decline its own order. Once
    // DISPATCHED the bowser is on the road, so it has to be received (or
    // refused at the gate) instead.
    @Transactional
    @PutMapping("/{id}/cancel")
    @PreAuthorize("hasAnyAuthority('FUEL_STATION_SUPERVISOR', 'SUPPLIER', 'SUPER_ADMIN')")
    public ResponseEntity<?> cancelDelivery(@PathVariable Long id, @RequestBody CancelRequest request) {
        if (request.reason() == null || request.reason().trim().length() < 5)
            return ResponseEntity.badRequest().body("Give a reason for cancelling (at least 5 characters).");

        Optional<FuelDelivery> reqOpt = fuelDeliveryRepository.findByIdForUpdate(id);
        if (reqOpt.isEmpty()) return ResponseEntity.badRequest().body("Delivery not found.");
        FuelDelivery delivery = reqOpt.get();

        // A supplier may only act on its own company's orders.
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (SupplierService.isSupplier(auth)) {
            try {
                supplierService.assertOwnedByCurrentSupplier(delivery.getSupplierId());
            } catch (SecurityException e) {
                return ResponseEntity.status(403).body(e.getMessage());
            } catch (RuntimeException e) {
                return ResponseEntity.badRequest().body(e.getMessage());
            }
        }

        if (!"ORDERED".equals(delivery.getStatus()))
            return ResponseEntity.badRequest().body("Only orders that haven't been dispatched can be cancelled.");

        delivery.setStatus("CANCELLED");
        delivery.setCancelReason(request.reason().trim());
        delivery.setCancelledBy(auth.getName());
        fuelDeliveryRepository.save(delivery);

        auditLogService.logAction("FUEL_ORDER_CANCELLED", String.format("%s cancelled FD-%05d (%s, %.0fL). Reason: %s",
                auth.getName(), delivery.getId(), delivery.getFuelType(), delivery.getLitersOrdered(), delivery.getCancelReason()));
        return ResponseEntity.ok(delivery);
    }
}