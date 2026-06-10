# Физическая модель данных: UC_002 — Верификация и оферта

## Контекст UC

**UC_002** затрагивает сущности **Пользователь** (обновление verification_status) и **Оферта** (создание записи подписания).

---

## Таблицы в scope

| Таблица | Назначение в UC_002 |
|---------|----------------------|
| users | UPDATE verification_status = 'verified' после успешной верификации |
| offers | INSERT при подписании оферты (user_id, signed_at, document_version) |

---

## Спецификация (фрагмент)

**users:** id, phone, verification_status (not_verified | verified), registered_at.

**offers:** id (PK), user_id (FK → users), signed_at (TIMESTAMPTZ), document_version (VARCHAR).

---

## DBML (фрагмент)

```dbml
Table users {
  id uuid [pk]
  phone varchar(20) [not null, unique]
  verification_status varchar(20) [not null]
  registered_at timestamptz [not null]
}

Table offers {
  id uuid [pk]
  user_id uuid [not null, ref: > users.id]
  signed_at timestamptz [not null]
  document_version varchar(50)
}
Ref: users.id < offers.user_id
```

---

## Трассируемость

info/3_ERD.md (Пользователь, Оферта), BR-001, BR-004.
