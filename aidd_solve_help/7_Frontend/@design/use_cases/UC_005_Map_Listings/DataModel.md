# Физическая модель данных: UC_005 — Просмотр карты и объявлений

## Контекст UC

**UC_005** — только чтение: **rental_listings** и **task_listings** по границам карты (latitude, longitude). Запросы по bbox (lat_min, lat_max, lon_min, lon_max).

---

## Таблицы в scope

| Таблица | Использование в UC_005 |
|---------|-------------------------|
| rental_listings | SELECT по latitude, longitude в границах; индексы для геопоиска |
| task_listings | SELECT по latitude, longitude в границах |

---

## Индексы для UC_005

| Индекс | Таблица | Поля | Назначение |
|--------|---------|------|------------|
| idx_rental_listings_geo | rental_listings | (latitude, longitude) | Поиск на карте |
| idx_task_listings_geo | task_listings | (latitude, longitude) | Поиск на карте |

---

## Запрос (концептуально)

```sql
SELECT id, title, latitude, longitude, price_per_period
FROM rental_listings
WHERE latitude BETWEEN :lat_min AND :lat_max
  AND longitude BETWEEN :lon_min AND :lon_max;
```

Аналогично для task_listings (description, reward_amount). Трассируемость: REQ-001, info/3_ERD.md.
