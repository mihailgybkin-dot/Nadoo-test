-- Привязка демо-сделок и семейных задач к аккаунту +71234322323
-- Требуется: сначала выполнить seed-demo-data.sql, пользователь с этим номером должен существовать в users (регистрация в приложении).
--
-- Результат для +71234322323:
--   • Аренда 1 (перфоратор): вы арендатор, активна — можно инициировать возврат с фото.
--   • Аренда 2 (палатка): вы арендодатель, статус «возврат запрошен» + демо-фото — можно сразу «Принять возврат и завершить».
--   • Задание 1: вы заказчик — кнопка «Завершить сделку».
--   • Задание 2: вы исполнитель — кнопка «Завершить сделку».
--   • Детские задачи: вы родитель у демо-ребёнка +79991110010.
--
-- Запуск (из каталога infra при поднятом Postgres):
--   Get-Content scripts/assign-demo-to-user-71234322323.sql | docker exec -i <postgres_container> psql -U platform -d platform

-- Колонки из Liquibase 006 (если БД поднята со старым снимком без миграций)
ALTER TABLE deals ADD COLUMN IF NOT EXISTS pickup_photo_urls JSONB;
ALTER TABLE deals ADD COLUMN IF NOT EXISTS return_photo_urls JSONB;
ALTER TABLE deals ADD COLUMN IF NOT EXISTS return_note TEXT;
ALTER TABLE deals ADD COLUMN IF NOT EXISTS return_requested_at TIMESTAMPTZ;

DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM users WHERE phone = '+71234322323') THEN
    RAISE EXCEPTION 'Пользователь с телефоном +71234322323 не найден. Зарегистрируйтесь в приложении, затем выполните скрипт снова.';
  END IF;
END $$;

-- Объявления: перфоратор — демо-арендодатель +79991110001; палатка — целевой пользователь (вы арендодатель по сделке 2)
UPDATE rental_listings
SET owner_id = '11111111-1111-1111-1111-111111111101'
WHERE id = 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1';

UPDATE rental_listings
SET owner_id = (SELECT id FROM users WHERE phone = '+71234322323' LIMIT 1)
WHERE id = 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa2';

UPDATE task_listings
SET customer_id = (SELECT id FROM users WHERE phone = '+71234322323' LIMIT 1)
WHERE id = 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb1';

UPDATE task_listings
SET customer_id = '11111111-1111-1111-1111-111111111107'
WHERE id = 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2';

-- Сделка 1: арендатор — целевой пользователь, арендодатель — демо +79991110001
UPDATE deals
SET
  tenant_id = (SELECT id FROM users WHERE phone = '+71234322323' LIMIT 1),
  landlord_id = '11111111-1111-1111-1111-111111111101',
  status = 'active',
  completed_at = NULL,
  pickup_photo_urls = NULL,
  return_photo_urls = NULL,
  return_note = NULL,
  return_requested_at = NULL
WHERE id = 'cccccccc-cccc-cccc-cccc-ccccccccccc1';

-- Сделка 2: арендодатель — целевой пользователь; демо-состояние «ожидает приёмки возврата»
UPDATE deals
SET
  tenant_id = '11111111-1111-1111-1111-111111111104',
  landlord_id = (SELECT id FROM users WHERE phone = '+71234322323' LIMIT 1),
  status = 'return_requested',
  completed_at = NULL,
  return_requested_at = now(),
  pickup_photo_urls = '["https://picsum.photos/seed/sh-pickup/400/300"]'::jsonb,
  return_photo_urls = '["https://picsum.photos/seed/sh-return/400/300"]'::jsonb,
  return_note = 'Демо: проверка кнопки «Принять возврат»'
WHERE id = 'cccccccc-cccc-cccc-cccc-ccccccccccc2';

-- Задание 1: заказчик — целевой пользователь
UPDATE deals
SET
  customer_id = (SELECT id FROM users WHERE phone = '+71234322323' LIMIT 1),
  executor_id = '11111111-1111-1111-1111-111111111106',
  status = 'active',
  completed_at = NULL
WHERE id = 'cccccccc-cccc-cccc-cccc-ccccccccccc3';

-- Задание 2: исполнитель — целевой пользователь
UPDATE deals
SET
  customer_id = '11111111-1111-1111-1111-111111111107',
  executor_id = (SELECT id FROM users WHERE phone = '+71234322323' LIMIT 1),
  status = 'active',
  completed_at = NULL
WHERE id = 'cccccccc-cccc-cccc-cccc-ccccccccccc4';

-- Семейный кабинет: ребёнок привязан к этому родителю; задачи ребёнка — от имени этого родителя
UPDATE users
SET parent_id = (SELECT id FROM users WHERE phone = '+71234322323' LIMIT 1)
WHERE id = '22222222-2222-2222-2222-222222222201';

UPDATE child_tasks
SET
  parent_id = (SELECT id FROM users WHERE phone = '+71234322323' LIMIT 1),
  child_id = '22222222-2222-2222-2222-222222222201'
WHERE id IN (
  'dddddddd-dddd-dddd-dddd-dddddddddd01',
  'dddddddd-dddd-dddd-dddd-dddddddddd02'
);

-- ══════════════════════════════════════════════════════════
-- Новые задания: пользователь (+71234322323) — исполнитель
-- ══════════════════════════════════════════════════════════
ALTER TABLE deals ADD COLUMN IF NOT EXISTS pickup_photo_urls JSONB;
ALTER TABLE deals ADD COLUMN IF NOT EXISTS return_photo_urls JSONB;
ALTER TABLE deals ADD COLUMN IF NOT EXISTS return_note TEXT;
ALTER TABLE deals ADD COLUMN IF NOT EXISTS return_requested_at TIMESTAMPTZ;

-- Объявления заданий (заказчик — демо-пользователь 09)
INSERT INTO task_listings (id, customer_id, description, latitude, longitude, reward_amount, created_at, child_friendly, min_age)
VALUES
  ('eeeeeeee-eeee-eeee-eeee-eeeeeeeeee01',
   '11111111-1111-1111-1111-111111111109',
   'Название: Вынести мусор до контейнера\nКатегория: other\nКогда: Сегодня',
   55.754000, 37.576000, 300.00, now(), false, NULL),
  ('eeeeeeee-eeee-eeee-eeee-eeeeeeeeee02',
   '11111111-1111-1111-1111-111111111109',
   'Название: Починить розетку в комнате\nКатегория: repair\nКогда: Сегодня',
   55.755000, 37.577000, 800.00, now(), false, NULL)
ON CONFLICT (id) DO NOTHING;

-- Сделки: пользователь — исполнитель
INSERT INTO deals (id, deal_type, status, task_listing_id, customer_id, executor_id, started_at)
VALUES
  ('ffffffff-ffff-ffff-ffff-fffffffffff1', 'task', 'active',
   'eeeeeeee-eeee-eeee-eeee-eeeeeeeeee01',
   '11111111-1111-1111-1111-111111111109',
   (SELECT id FROM users WHERE phone = '+71234322323' LIMIT 1),
   now()),
  ('ffffffff-ffff-ffff-ffff-fffffffffff2', 'task', 'active',
   'eeeeeeee-eeee-eeee-eeee-eeeeeeeeee02',
   '11111111-1111-1111-1111-111111111109',
   (SELECT id FROM users WHERE phone = '+71234322323' LIMIT 1),
   now())
ON CONFLICT (id) DO NOTHING;

-- ══════════════════════════════════════════════════════════
-- Новые аренды: 2 — пользователь арендодатель, 1 — арендатор
-- ══════════════════════════════════════════════════════════
-- Объявления аренды (2 — владелец наш пользователь)
INSERT INTO rental_listings (id, owner_id, title, latitude, longitude, price_per_period, created_at)
VALUES
  ('aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaab1',
   (SELECT id FROM users WHERE phone = '+71234322323' LIMIT 1),
   'Велосипед горный Trek', 55.756000, 37.578000, 400.00, now()),
  ('aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaab2',
   (SELECT id FROM users WHERE phone = '+71234322323' LIMIT 1),
   'Шуруповёрт Makita 18V', 55.757000, 37.579000, 250.00, now()),
  ('aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaab3',
   '11111111-1111-1111-1111-111111111101',
   'Тепловая пушка 3 кВт', 55.758000, 37.580000, 350.00, now())
ON CONFLICT (id) DO NOTHING;

-- Сделки аренды
INSERT INTO deals (id, deal_type, status, rental_listing_id, tenant_id, landlord_id, started_at)
VALUES
  ('ffffffff-ffff-ffff-ffff-fffffffffff3', 'rental', 'active',
   'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaab1',
   '11111111-1111-1111-1111-111111111102',
   (SELECT id FROM users WHERE phone = '+71234322323' LIMIT 1),
   now()),
  ('ffffffff-ffff-ffff-ffff-fffffffffff4', 'rental', 'active',
   'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaab2',
   '11111111-1111-1111-1111-111111111104',
   (SELECT id FROM users WHERE phone = '+71234322323' LIMIT 1),
   now()),
  ('ffffffff-ffff-ffff-ffff-fffffffffff5', 'rental', 'active',
   'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaab3',
   (SELECT id FROM users WHERE phone = '+71234322323' LIMIT 1),
   '11111111-1111-1111-1111-111111111101',
   now())
ON CONFLICT (id) DO NOTHING;
