-- One-time migration: store fuel-module money as exact DECIMAL(12,2).
--
-- The Java entities now use BigDecimal, and brand-new columns are created as
-- DECIMAL by Hibernate automatically. But spring.jpa.hibernate.ddl-auto=update
-- never changes the type of a column that already exists, so these stay
-- DOUBLE until this script is run. The app works either way; this makes the
-- stored values exact. MySQL rounds each existing value to 2 decimals.
--
-- Run once against autocare_db, with the backend stopped, after starting the
-- new backend at least once (so the new columns already exist).
-- Back up first:  mysqldump -u root -p autocare_db > autocare_db_backup.sql

ALTER TABLE fuel_tank
    MODIFY price_per_liter DECIMAL(12,2) NOT NULL;

ALTER TABLE fuel_sale
    MODIFY total_cost DECIMAL(12,2) NOT NULL;

ALTER TABLE shift_handover
    MODIFY expected_cash DECIMAL(12,2) NOT NULL,
    MODIFY declared_cash DECIMAL(12,2) NOT NULL,
    MODIFY variance      DECIMAL(12,2) NOT NULL;

ALTER TABLE fuel_delivery
    MODIFY agreed_price_per_liter  DECIMAL(12,2) NOT NULL,
    MODIFY ordered_price_per_liter DECIMAL(12,2) NULL,
    MODIFY total_expected_value    DECIMAL(12,2) NOT NULL;
