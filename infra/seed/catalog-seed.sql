-- Demo data for catalog_db. Safe to run repeatedly (fixed ids + ON CONFLICT DO NOTHING).
--
--   docker compose exec -T postgres psql -U quickbite -d catalog_db < infra/seed/catalog-seed.sql
--
-- The owner_id below is a made-up user id: there is no cross-database foreign key to auth-service.
-- To edit these restaurants through the API, register a RESTAURANT_OWNER and create your own restaurants instead
-- (or change owner_id here to your user's id).

INSERT INTO restaurants (id, owner_id, name, cuisine, address, latitude, longitude, is_open, rating_avg, rating_count, version, created_at, updated_at) VALUES
 ('a0000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-0000000000aa', 'Napoli Corner',   'italian', '12 Lake Road, Indore',    22.7196, 75.8577, TRUE,  4.50, 120, 0, now(), now()),
 ('a0000000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-0000000000aa', 'Spice Route',     'indian',  '4 Palasia Square, Indore', 22.7244, 75.8839, TRUE,  4.20, 310, 0, now(), now()),
 ('a0000000-0000-0000-0000-000000000003', '00000000-0000-0000-0000-0000000000aa', 'Dragon Bowl',     'chinese', '88 MG Road, Indore',       22.7185, 75.8680, TRUE,  3.90,  75, 0, now(), now()),
 ('a0000000-0000-0000-0000-000000000004', '00000000-0000-0000-0000-0000000000aa', 'Green Leaf Cafe', 'cafe',    '7 Vijay Nagar, Indore',    22.7533, 75.8937, FALSE, 4.70,  42, 0, now(), now())
ON CONFLICT (id) DO NOTHING;

INSERT INTO menu_items (id, restaurant_id, name, description, price, category, is_available, version, created_at, updated_at) VALUES
 ('b0000000-0000-0000-0000-000000000101', 'a0000000-0000-0000-0000-000000000001', 'Margherita Pizza',  'Tomato, mozzarella, basil',        249.00, 'pizza',   TRUE, 0, now(), now()),
 ('b0000000-0000-0000-0000-000000000102', 'a0000000-0000-0000-0000-000000000001', 'Penne Arrabbiata',  'Spicy tomato sauce',               219.00, 'pasta',   TRUE, 0, now(), now()),
 ('b0000000-0000-0000-0000-000000000103', 'a0000000-0000-0000-0000-000000000001', 'Tiramisu',          'Coffee and mascarpone dessert',    159.00, 'dessert', TRUE, 0, now(), now()),
 ('b0000000-0000-0000-0000-000000000201', 'a0000000-0000-0000-0000-000000000002', 'Butter Chicken',    'Creamy tomato gravy',              329.00, 'main',    TRUE, 0, now(), now()),
 ('b0000000-0000-0000-0000-000000000202', 'a0000000-0000-0000-0000-000000000002', 'Paneer Tikka',      'Charred cottage cheese',           279.00, 'starter', TRUE, 0, now(), now()),
 ('b0000000-0000-0000-0000-000000000203', 'a0000000-0000-0000-0000-000000000002', 'Garlic Naan',       'Tandoor-baked bread',               59.00, 'bread',   TRUE, 0, now(), now()),
 ('b0000000-0000-0000-0000-000000000301', 'a0000000-0000-0000-0000-000000000003', 'Veg Hakka Noodles', 'Wok-tossed noodles',               189.00, 'main',    TRUE, 0, now(), now()),
 ('b0000000-0000-0000-0000-000000000302', 'a0000000-0000-0000-0000-000000000003', 'Manchow Soup',      'Hot and tangy soup',               129.00, 'starter', TRUE, 0, now(), now()),
 ('b0000000-0000-0000-0000-000000000401', 'a0000000-0000-0000-0000-000000000004', 'Cold Coffee',       'Iced coffee with ice cream',        149.00, 'drink',  TRUE, 0, now(), now())
ON CONFLICT (id) DO NOTHING;

INSERT INTO inventory (item_id, available_qty, reserved_qty, version, updated_at) VALUES
 ('b0000000-0000-0000-0000-000000000101', 50, 0, 0, now()),
 ('b0000000-0000-0000-0000-000000000102', 40, 0, 0, now()),
 ('b0000000-0000-0000-0000-000000000103', 25, 0, 0, now()),
 ('b0000000-0000-0000-0000-000000000201', 60, 0, 0, now()),
 ('b0000000-0000-0000-0000-000000000202', 30, 0, 0, now()),
 ('b0000000-0000-0000-0000-000000000203', 200, 0, 0, now()),
 ('b0000000-0000-0000-0000-000000000301', 35, 0, 0, now()),
 ('b0000000-0000-0000-0000-000000000302', 45, 0, 0, now()),
 ('b0000000-0000-0000-0000-000000000401', 10, 0, 0, now())
ON CONFLICT (item_id) DO NOTHING;
