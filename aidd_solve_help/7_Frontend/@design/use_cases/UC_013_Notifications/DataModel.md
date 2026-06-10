# Физическая модель данных: UC_013 — Уведомления

## Контекст UC

**UC_013** может потребовать хранение настроек уведомлений и привязки к Telegram. Опционально: **user_notification_settings** (user_id, channel: push | telegram, telegram_chat_id), **notification_log** (user_id, event_type, sent_at, channel) для аудита.

---

## Таблицы в scope (опционально)

| Таблица | Назначение |
|---------|------------|
| users | user_id получателя |
| user_notification_settings | Канал (push/telegram), telegram_chat_id для доставки |
| notification_log | Лог отправленных уведомлений (аудит) |

---

## Минимальный scope

Без новых таблиц: получатель и событие берутся из доменной модели (child_tasks.child_id, deal_chats и т.д.); telegram_chat_id может храниться в users или в отдельной таблице настроек. Трассируемость: Т17, UC_009.
