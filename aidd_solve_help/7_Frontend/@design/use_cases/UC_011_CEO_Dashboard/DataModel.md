# Физическая модель данных: UC_011 — Просмотр дашборда CEO

## Контекст UC

**UC_011** — только чтение и агрегация. Никаких INSERT/UPDATE. Источники данных для метрик: **users**, **rental_listings**, **task_listings**, **deals**, **transactions**.

---

## Таблицы в scope (только SELECT/агрегация)

| Таблица | Метрика |
|---------|---------|
| users | users_count = COUNT(*) |
| rental_listings | rental_listings_count = COUNT(*) |
| task_listings | task_listings_count = COUNT(*) |
| deals | completed_deals_count = COUNT(*) WHERE status = 'completed' |
| transactions | total_turnover = SUM(amount), total_platform_commission = SUM(platform_commission) (REQ-003) |

---

## Индексы для производительности

- deals(status) — фильтр по завершённым.
- transactions(created_at) — период для оборота и комиссии.

Трассируемость: REQ-003, F-014, info/3_ERD.md.
