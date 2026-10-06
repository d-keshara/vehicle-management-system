package com.lankaautocare.api.service.insight;

import com.lankaautocare.api.entity.FuelDelivery;
import com.lankaautocare.api.entity.FuelSale;
import com.lankaautocare.api.entity.FuelTank;
import com.lankaautocare.api.entity.SparePart;
import com.lankaautocare.api.entity.StockMovement;
import com.lankaautocare.api.entity.SupplyRequest;
import com.lankaautocare.api.repository.FuelDeliveryRepository;
import com.lankaautocare.api.repository.FuelSaleRepository;
import com.lankaautocare.api.repository.FuelTankRepository;
import com.lankaautocare.api.repository.SparePartRepository;
import com.lankaautocare.api.repository.StockMovementRepository;
import com.lankaautocare.api.repository.SupplyRequestRepository;
import com.lankaautocare.api.service.insight.StockForecastService.Forecast;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StockForecastServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 10, 4);

    private SparePartRepository parts;
    private StockMovementRepository movements;
    private SupplyRequestRepository orders;
    private FuelTankRepository tanks;
    private FuelSaleRepository sales;
    private FuelDeliveryRepository deliveries;
    private StockForecastService service;

    private final List<StockMovement> ledger = new ArrayList<>();
    private final List<SupplyRequest> openOrders = new ArrayList<>();
    private final List<SupplyRequest> receivedOrders = new ArrayList<>();
    private final List<StockMovement> purchases = new ArrayList<>();

    @BeforeEach
    void setUp() {
        parts = mock(SparePartRepository.class);
        movements = mock(StockMovementRepository.class);
        orders = mock(SupplyRequestRepository.class);
        tanks = mock(FuelTankRepository.class);
        sales = mock(FuelSaleRepository.class);
        deliveries = mock(FuelDeliveryRepository.class);

        service = new StockForecastService();
        ReflectionTestUtils.setField(service, "sparePartRepository", parts);
        ReflectionTestUtils.setField(service, "stockMovementRepository", movements);
        ReflectionTestUtils.setField(service, "supplyRequestRepository", orders);
        ReflectionTestUtils.setField(service, "fuelTankRepository", tanks);
        ReflectionTestUtils.setField(service, "fuelSaleRepository", sales);
        ReflectionTestUtils.setField(service, "fuelDeliveryRepository", deliveries);
        ReflectionTestUtils.setField(service, "windowDays", 30);
        ReflectionTestUtils.setField(service, "defaultPartsLeadDays", 5.0);
        ReflectionTestUtils.setField(service, "fuelLeadDays", 2.0);
        ReflectionTestUtils.setField(service, "safetyDays", 2.0);
        ReflectionTestUtils.setField(service, "clock",
                Clock.fixed(TODAY.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant(), ZoneId.systemDefault()));

        when(movements.findByCreatedAtAfter(any())).thenReturn(ledger);
        when(movements.findByType(StockMovement.PURCHASE)).thenReturn(purchases);
        when(orders.findByStatusIn(List.of("PENDING_DISPATCH", "DISPATCHED"))).thenReturn(openOrders);
        when(orders.findByStatusIn(List.of("RECEIVED"))).thenReturn(receivedOrders);
    }

    private static SparePart part(long id, String code, int stock) {
        SparePart p = new SparePart();
        p.setPartID(id);
        p.setPartCode(code);
        p.setName("Part " + code);
        p.setCurrentStock(stock);
        p.setActive(true);
        return p;
    }

    // `perDay` units used on each of the last `days` days.
    private void used(long partId, int perDay, int days) {
        for (int d = 0; d < days; d++) {
            StockMovement m = new StockMovement();
            m.setPartId(partId);
            m.setType(StockMovement.JOB_USAGE);
            m.setQuantityChange(-perDay);
            m.setCreatedAt(TODAY.minusDays(d).atTime(10, 0));
            ledger.add(m);
        }
    }

    private Forecast only(List<Forecast> list, String key) {
        return list.stream().filter(f -> f.key().equals(key)).findFirst().orElseThrow();
    }

    @Test
    void fastMovingPartWithLittleStockMustBeOrderedNow() {
        when(parts.findAll()).thenReturn(List.of(part(1, "BP-01", 12)));
        used(1, 2, 30); // 2 a day -> 6 days left; delivery 5 + safety 2 = 7

        Forecast f = only(service.parts(), "BP-01");
        assertEquals(2.0, f.dailyUsage(), 0.01);
        assertEquals(6.0, f.daysLeft(), 0.01);
        assertEquals(StockForecastService.ORDER_NOW, f.status());
        assertEquals(TODAY, f.orderBy(), "already past the last safe order day");
        assertEquals(TODAY.plusDays(6), f.runsOutOn());
        assertEquals("HIGH", f.confidence());
        assertEquals(Math.ceil(2 * (7 + 30) - 12.0), f.suggestedOrder());
    }

    @Test
    void partWithAWeeksSlackIsOrderSoonAndPlentyIsOk() {
        when(parts.findAll()).thenReturn(List.of(part(1, "SOON", 24), part(2, "PLENTY", 300)));
        used(1, 2, 30); // 12 days left: within 7 + 7
        used(2, 2, 30); // 150 days left

        List<Forecast> result = service.parts();
        assertEquals(StockForecastService.ORDER_SOON, only(result, "SOON").status());
        assertEquals(TODAY.plusDays(5), only(result, "SOON").orderBy());
        assertEquals(StockForecastService.OK, only(result, "PLENTY").status());
        assertEquals("SOON", result.get(0).key(), "most urgent first");
    }

    @Test
    void alreadyOrderedPartIsShownAsOnOrderNotOrderNow() {
        when(parts.findAll()).thenReturn(List.of(part(1, "BP-01", 4)));
        used(1, 2, 30);
        SupplyRequest po = new SupplyRequest();
        po.setPartCode("bp-01");
        po.setQuantityRequested(50);
        openOrders.add(po);

        Forecast f = only(service.parts(), "BP-01");
        assertEquals(StockForecastService.ON_ORDER, f.status());
        assertEquals(50, f.onOrder());
    }

    @Test
    void unusedPartHasNothingToForecastAndDiscontinuedIsLeftOut() {
        SparePart discontinued = part(2, "OLD", 1);
        discontinued.setActive(false);
        when(parts.findAll()).thenReturn(List.of(part(1, "IDLE", 5), discontinued));

        List<Forecast> result = service.parts();
        assertEquals(1, result.size());
        assertEquals(StockForecastService.NO_USAGE, result.get(0).status());
        assertNull(result.get(0).daysLeft());
    }

    @Test
    void newPartIsJudgedOnlyOnTheDaysItExisted() {
        when(parts.findAll()).thenReturn(List.of(part(1, "NEW", 20)));
        StockMovement added = new StockMovement();
        added.setPartId(1L);
        added.setType(StockMovement.INITIAL);
        added.setQuantityChange(30);
        added.setCreatedAt(TODAY.minusDays(4).atTime(9, 0));
        ledger.add(added);
        used(1, 2, 5); // 2 a day since it was added

        Forecast f = only(service.parts(), "NEW");
        assertEquals(2.0, f.dailyUsage(), 0.01, "the 25 days before it existed mustn't dilute the rate");
        assertEquals("LOW", f.confidence());
        assertEquals(5, f.daysOfHistory());
    }

    @Test
    void deliveryTimeIsLearnedFromPastOrders() {
        when(parts.findAll()).thenReturn(List.of(part(1, "BP-01", 100), part(2, "OTHER", 100)));
        used(1, 1, 30);
        used(2, 1, 30);
        receivedOrder(7, "BP-01", LocalDateTime.of(2026, 9, 1, 9, 0), LocalDateTime.of(2026, 9, 4, 9, 0));  // 3 days
        receivedOrder(8, "BP-01", LocalDateTime.of(2026, 9, 10, 9, 0), LocalDateTime.of(2026, 9, 13, 9, 0)); // 3 days

        List<Forecast> result = service.parts();
        assertEquals(3.0, only(result, "BP-01").leadTimeDays());
        assertTrue(only(result, "BP-01").leadTimeSource().contains("2 order"));
        assertEquals(3.0, only(result, "OTHER").leadTimeDays(), "a part never ordered uses the typical delivery time");
    }

    private void receivedOrder(long id, String code, LocalDateTime ordered, LocalDateTime received) {
        SupplyRequest po = new SupplyRequest();
        po.setId(id);
        po.setPartCode(code);
        po.setOrderDate(ordered);
        receivedOrders.add(po);
        StockMovement m = new StockMovement();
        m.setType(StockMovement.PURCHASE);
        m.setReference(String.format("PO-%05d", id));
        m.setCreatedAt(received);
        purchases.add(m);
    }

    @Test
    void fuelTankForecastIgnoresVoidedSalesAndCountsDeliveriesOnTheWay() {
        FuelTank petrol = new FuelTank();
        petrol.setFuelType("Petrol 92");
        petrol.setCurrentStock(1500.0);
        when(tanks.findAll()).thenReturn(List.of(petrol));

        List<FuelSale> history = new ArrayList<>();
        for (int d = 0; d < 30; d++) {
            history.add(sale("Petrol 92", 500, d, null));
            history.add(sale("Petrol 92", 400, d, "VOIDED"));
        }
        when(sales.findBySaleDateBetween(any(), any())).thenReturn(history);
        when(deliveries.findByFuelTypeAndStatusIn(eq("Petrol 92"), anyList())).thenReturn(List.of());

        Forecast f = service.fuel().get(0);
        assertEquals(500, f.dailyUsage(), 0.01);
        assertEquals(3.0, f.daysLeft(), 0.01);
        assertEquals(StockForecastService.ORDER_NOW, f.status());
        assertEquals(0, f.suggestedOrder() % 100, "fuel is suggested in 100 L steps");

        FuelDelivery coming = new FuelDelivery();
        coming.setLitersOrdered(6600.0);
        when(deliveries.findByFuelTypeAndStatusIn(eq("Petrol 92"), anyList())).thenReturn(List.of(coming));
        assertEquals(StockForecastService.ON_ORDER, service.fuel().get(0).status());
    }

    private static FuelSale sale(String fuel, double liters, int daysAgo, String status) {
        FuelSale s = new FuelSale();
        s.setFuelType(fuel);
        s.setLitersPumped(liters);
        s.setSaleDate(TODAY.minusDays(daysAgo).atTime(9, 0));
        s.setStatus(status);
        return s;
    }
}
