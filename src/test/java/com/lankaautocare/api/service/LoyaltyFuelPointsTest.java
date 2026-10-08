package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.CustomerProfile;
import com.lankaautocare.api.entity.FuelSale;
import com.lankaautocare.api.entity.LoyaltySettings;
import com.lankaautocare.api.entity.LoyaltyTransaction;
import com.lankaautocare.api.repository.CustomerProfileRepository;
import com.lankaautocare.api.repository.LoyaltyTransactionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LoyaltyFuelPointsTest {

    @Mock private CustomerProfileRepository customerProfileRepository;
    @Mock private LoyaltyTransactionRepository transactionRepository;
    @Mock private LoyaltySettingsService settingsService;
    @Mock private AuditLogService auditLogService;

    @InjectMocks private LoyaltyService service;

    private CustomerProfile customer;
    private FuelSale sale;
    private final LoyaltySettings settings = new LoyaltySettings();

    @BeforeEach
    void setUp() {
        customer = new CustomerProfile();
        customer.setCustomerID(3L);
        customer.setName("Nimal Perera");
        customer.setLoyaltyPoints(0);
        customer.setLifetimePoints(0);
        when(customerProfileRepository.findByIdForUpdate(3L)).thenReturn(Optional.of(customer));
        when(settingsService.get()).thenReturn(settings);
        when(transactionRepository.findFirstByFuelSaleIdAndType(any(), any())).thenReturn(Optional.empty());

        sale = new FuelSale();
        sale.setSaleId(40L);
        sale.setFuelType("Petrol 92");
        sale.setLitersPumped(12.7);
    }

    @Test
    void earnsWholePointsPerLitre() {
        settings.setFuelPointsPerLitre(2);
        assertEquals(25, service.awardFuelPoints(sale, customer));
        assertEquals(25, customer.getLoyaltyPoints());
        ArgumentCaptor<LoyaltyTransaction> tx = ArgumentCaptor.forClass(LoyaltyTransaction.class);
        verify(transactionRepository).save(tx.capture());
        assertEquals(LoyaltyTransaction.FUEL_EARNED, tx.getValue().getType());
        assertEquals(40L, tx.getValue().getFuelSaleId());
    }

    @Test
    void defaultRateIsOnePointPerLitre() {
        assertEquals(12, service.awardFuelPoints(sale, customer));
    }

    @Test
    void aSaleIsCreditedOnlyOnce() {
        when(transactionRepository.findFirstByFuelSaleIdAndType(40L, LoyaltyTransaction.FUEL_EARNED)).thenReturn(Optional.of(new LoyaltyTransaction()));
        assertEquals(0, service.awardFuelPoints(sale, customer));
        verify(transactionRepository, never()).save(any());
    }

    @Test
    void zeroRateTurnsFuelPointsOff() {
        settings.setFuelPointsPerLitre(0);
        assertEquals(0, service.awardFuelPoints(sale, customer));
    }

    @Test
    void voidTakesBackNoMoreThanTheBalance() {
        LoyaltyTransaction earned = new LoyaltyTransaction();
        earned.setCustomer(customer);
        earned.setPoints(12);
        when(transactionRepository.findFirstByFuelSaleIdAndType(40L, LoyaltyTransaction.FUEL_EARNED)).thenReturn(Optional.of(earned));
        customer.setLoyaltyPoints(5);
        customer.setLifetimePoints(12);

        service.reverseFuelPoints(sale);
        assertEquals(0, customer.getLoyaltyPoints());
        assertEquals(7, customer.getLifetimePoints());
    }
}
