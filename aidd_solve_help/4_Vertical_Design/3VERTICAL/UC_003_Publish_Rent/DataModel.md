# Физическая модель данных: UC_003 — Публикация объявления аренды

## Контекст UC

**UC_003** создаёт сущность **Объявление аренды** (rental_listings) с геопривязкой. Связь с users (owner_id).

---

## Таблицы в scope

| Таблица | Использование в UC_003 |
|---------|-------------------------|
| users | Чтение owner_id (текущий пользователь) |
| rental_listings | INSERT (owner_id, title, latitude, longitude, price_per_period, created_at) |

---

## Спецификация rental_listings (фрагмент)

| Поле | Тип | Ограничения |
|------|-----|-------------|
| id | UUID | PK |
| owner_id | UUID | FK → users, NOT NULL |
| title | VARCHAR(500) | NOT NULL |
| latitude | NUMERIC(10,7) | NOT NULL |
| longitude | NUMERIC(10,7) | NOT NULL |
| price_per_period | NUMERIC(12,2) | NOT NULL |
| created_at | TIMESTAMPTZ | DEFAULT now() |

---

## DBML (фрагмент)

```dbml
Table rental_listings {
  id uuid [pk]
  owner_id uuid [not null, ref: > users.id]
  title varchar(500) [not null]
  latitude numeric(10, 7) [not null]
  longitude numeric(10, 7) [not null]
  price_per_period numeric(12, 2) [not null]
  created_at timestamptz [not null, default: `now()`]
}
Ref: users.id < rental_listings.owner_id
```

Трассируемость: info/3_ERD.md, REQ-001.
