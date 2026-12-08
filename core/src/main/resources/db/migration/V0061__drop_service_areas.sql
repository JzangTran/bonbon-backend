-- Service areas are gone: a seller may open a shop anywhere, the administrator's review is the gate, and every shop's delivery
-- radius is held to the one platform-wide limit (merchant.max_delivery_radius_km).
DROP INDEX IF EXISTS marketplace.vendors_service_area_idx;
ALTER TABLE marketplace.vendors DROP COLUMN service_area_id;
DROP TABLE marketplace.service_areas;
