# Физическая модель данных: UC_006 — Общение в чате по объявлению

## Контекст UC

**UC_006** использует **deal_chats** (чат по объявлению аренды или задания) и **chat_messages**. Доступ только для верифицированных (BR-004).

---

## Таблицы в scope

| Таблица | Использование в UC_006 |
|---------|-------------------------|
| users | Проверка verification_status; sender_id в сообщениях |
| offers | Проверка подписанной оферты для доступа |
| rental_listings, task_listings | Связь чата с объявлением (rental_listing_id или task_listing_id) |
| deal_chats | INSERT при первом открытии чата; SELECT по listing_id |
| chat_messages | INSERT при отправке; SELECT по chat_id |

---

## Спецификация (фрагмент)

**deal_chats:** id, rental_listing_id (FK), task_listing_id (FK), created_at. Один из listing_id NOT NULL.

**chat_messages:** id, chat_id (FK → deal_chats), sender_id (FK → users), body (TEXT), sent_at.

---

## DBML (фрагмент)

```dbml
Table deal_chats {
  id uuid [pk]
  rental_listing_id uuid [ref: > rental_listings.id]
  task_listing_id uuid [ref: > task_listings.id]
  created_at timestamptz [not null]
}
Table chat_messages {
  id uuid [pk]
  chat_id uuid [not null, ref: > deal_chats.id]
  sender_id uuid [not null, ref: > users.id]
  body text [not null]
  sent_at timestamptz [not null]
}
Ref: deal_chats.id < chat_messages.chat_id
```

BR-004, info/3_ERD.md.
