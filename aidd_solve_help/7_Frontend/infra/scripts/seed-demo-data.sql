-- Демо-данные в репозитории очищены: таблицы пользователей и связанных сущностей
-- должны заполняться вручную или вашими скриптами после регистрации пользователей в приложении.
--
-- Ранее здесь были INSERT в users, rental_listings, task_listings, deals, child_tasks.
-- Скопируйте этот файл и добавьте свои INSERT при необходимости.
--
-- Запуск (пример):
--   Get-Content scripts/seed-demo-data.sql | docker exec -i infra-postgres-1 psql -U platform -d platform

SELECT 1 AS seed_placeholder;
