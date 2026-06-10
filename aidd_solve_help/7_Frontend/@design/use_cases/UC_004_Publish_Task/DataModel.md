# Физическая модель данных: UC_004 — Публикация объявления задания

## Контекст UC

**UC_004** создаёт сущность **Объявление задания** (task_listings) с геопривязкой.

---

## Таблицы в scope

| Таблица | Использование |
|---------|----------------|
| users | customer_id (текущий пользователь) |
| task_listings | INSERT (customer_id, description, latitude, longitude, reward_amount, created_at) |

---

## Спецификация task_listings (фрагмент)

| Поле | Тип | Ограничения |
|------|-----|-------------|
| id | UUID | PK |
| customer_id | UUID | FK → users, NOT NULL |
| description | TEXT | NOT NULL |
| latitude | NUMERIC(10,7) | NOT NULL |
| longitude | NUMERIC(10,7) | NOT NULL |
| reward_amount | NUMERIC(12,2) | NOT NULL |
| created_at | TIMESTAMPTZ | DEFAULT now() |

---

## DBML (фрагмент)

```dbml
Table task_listings {
  id uuid [pk]
  customer_id uuid [not null, ref: > users.id]
  description text [not null]
  latitude numeric(10, 7) [not null]
  longitude numeric(10, 7) [not null]
  reward_amount numeric(12, 2) [not null]
  created_at timestamptz [not null, default: `now()`]
}
Ref: users.id < task_listings.customer_id
```

REQ-001, info/3_ERD.md.
