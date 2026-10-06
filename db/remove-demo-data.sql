-- Takes out everything db/demo-data.sql added, using the IDs it recorded in
-- demo_seed_rows. Rows that existed before the demo data are never touched.
--   mysql -u root -p autocare_db < db/remove-demo-data.sql
CREATE TABLE IF NOT EXISTS demo_seed_rows (table_name VARCHAR(40) NOT NULL, row_id BIGINT NOT NULL, PRIMARY KEY (table_name, row_id));
START TRANSACTION;
-- BODY --
DELETE s FROM fuel_sale s JOIN demo_seed_rows d ON d.table_name = 'fuel_sale' AND d.row_id = s.sale_id;
DELETE h FROM shift_handover h JOIN demo_seed_rows d ON d.table_name = 'shift_handover' AND d.row_id = h.id;
DELETE m FROM stock_movement m JOIN demo_seed_rows d ON d.table_name = 'stock_movement' AND d.row_id = m.movement_id;
DELETE r FROM supply_request r JOIN demo_seed_rows d ON d.table_name = 'supply_request' AND d.row_id = r.id;
DELETE p FROM spare_part p JOIN demo_seed_rows d ON d.table_name = 'spare_part' AND d.row_id = p.partid;
DELETE FROM demo_seed_rows;
-- END --
COMMIT;
DROP TABLE demo_seed_rows;
