-- Полная очистка данных по объявлениям заданий (task_listings) и связанной истории:
-- чаты откликов, сообщения, сделки по заданиям, уведомления по заданиям.
-- Пользователей (users), аренду (rental_*), детские задания (child_tasks) не трогает.
--
-- Пример (Docker, порт 5433 как в docker-compose):
--   Get-Content infra/scripts/clear-task-listings-history.sql | docker exec -i <postgres_container> psql -U platform -d platform
-- или:
--   psql -h localhost -p 5433 -U platform -d platform -f infra/scripts/clear-task-listings-history.sql

BEGIN;

-- Зависимости сделок по заданиям
DELETE FROM damage_photos
WHERE deal_id IN (SELECT id FROM deals WHERE task_listing_id IS NOT NULL);

DELETE FROM deposits
WHERE deal_id IN (SELECT id FROM deals WHERE task_listing_id IS NOT NULL);

DELETE FROM transactions
WHERE deal_id IN (SELECT id FROM deals WHERE task_listing_id IS NOT NULL);

-- Сообщения в чатах откликов на задания
DELETE FROM chat_messages
WHERE chat_id IN (SELECT id FROM deal_chats WHERE task_listing_id IS NOT NULL);

-- Сделки по заданиям
DELETE FROM deals WHERE task_listing_id IS NOT NULL;

-- Чаты по заданиям (отклики / переписка)
DELETE FROM deal_chats WHERE task_listing_id IS NOT NULL;

-- Уведомления, созданные только для сценариев заданий
DELETE FROM app_notifications WHERE type IN ('task_response', 'task_payout_released');

-- Сами объявления заданий
DELETE FROM task_listings;

COMMIT;
