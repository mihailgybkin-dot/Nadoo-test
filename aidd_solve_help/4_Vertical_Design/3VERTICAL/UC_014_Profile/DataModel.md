# Физическая модель данных: UC_014 — Личный кабинет

## Контекст UC

**UC_014** — чтение и ограниченное обновление **users** (профиль); чтение **rental_listings** (WHERE owner_id = :current_user), **task_listings** (WHERE customer_id = :current_user). Новых таблиц не вводится.

---

## Таблицы в scope

| Таблица | Использование в UC_014 |
|---------|-------------------------|
| users | SELECT по id (текущий пользователь); PATCH разрешённых полей (если есть) |
| rental_listings | SELECT WHERE owner_id = :user_id |
| task_listings | SELECT WHERE customer_id = :user_id |

---

## Индексы

- rental_listings(owner_id), task_listings(customer_id) — для быстрой выборки «мои объявления».

Трассируемость: F-001, info/3_ERD.md.
