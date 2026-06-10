# Физическая модель данных: UC_001 — Регистрация по телефону

## Контекст UC

**UC_001** — Регистрация по телефону. Затрагивает только сущность **Пользователь** (BR-005).

---

## 1. Обзор

Для UC_001 достаточно таблицы **users**: создание записи при успешном вводе кода. Остальные сущности (оферта, объявления, сделки) не участвуют.

---

## 2. Таблицы в scope UC_001

| Таблица | Назначение | Используется в UC_001 |
|---------|------------|------------------------|
| users | Учётные записи | INSERT при регистрации; поля phone, verification_status='not_verified', registered_at |

---

## 3. Спецификация таблицы users (фрагмент)

| Поле | Тип | Ограничения | Описание |
|------|-----|-------------|----------|
| id | UUID | PK, DEFAULT gen_random_uuid() | Идентификатор |
| phone | VARCHAR(20) | NOT NULL, UNIQUE | Номер телефона (BR-005) |
| verification_status | VARCHAR(20) | NOT NULL, DEFAULT 'not_verified' | Статус верификации |
| registered_at | TIMESTAMPTZ | NOT NULL, DEFAULT now() | Дата регистрации |

---

## 4. DBML (фрагмент)

```dbml
Table users {
  id uuid [pk, default: `gen_random_uuid()`]
  phone varchar(20) [not null, unique]
  verification_status varchar(20) [not null]
  registered_at timestamptz [not null, default: `now()`]
}
```

---

## 5. Трассируемость

- Источник: info/3_ERD.md (Пользователь), BR-005.
