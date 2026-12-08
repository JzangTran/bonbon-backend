-- An order still on its way well past its expected time, with nothing done about it, goes to the administrators (owner 2026-12-09).
ALTER TABLE ordering.orders ADD COLUMN delivery_stuck_at timestamptz;
CREATE INDEX orders_delivery_stuck_idx ON ordering.orders (delivery_stuck_at) WHERE delivery_stuck_at IS NOT NULL AND status = 'OUT_FOR_DELIVERY';

-- Acting on an order (cancelling a stuck delivery for the customer) is separate from reading it.
INSERT INTO identity.role_permissions (role, permission) VALUES ('ADMIN', 'admin-order:write') ON CONFLICT DO NOTHING;
