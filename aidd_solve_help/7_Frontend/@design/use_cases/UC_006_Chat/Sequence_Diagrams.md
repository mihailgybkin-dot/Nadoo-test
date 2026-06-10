# Диаграмма последовательности: UC_006 — Общение в чате по объявлению

## Участники

| Участник | Тип | Роль |
|----------|-----|------|
| Пользователь | Actor | Отправитель/получатель |
| Клиент | Object | Интерфейс чата |
| API | Object | deal_chats, chat_messages |

---

## Диаграмма

```plantuml
@startuml
title UC_006: Общение в чате по объявлению
actor "Пользователь" as user
participant "Клиент" as client
participant "API" as api

user -> client : Открыть чат по объявлению
client -> api : POST /chats { rental_listing_id | task_listing_id }
api -> api : Проверить верификацию (BR-004)
api -> api : Создать/получить deal_chats
api --> client : 200 { chat_id }
client -> api : GET /chats/{chat_id}/messages
api --> client : 200 [ messages ]

user -> client : Ввести текст, отправить
client -> api : POST /chats/{chat_id}/messages { body }
api -> api : INSERT chat_messages
api --> client : 201 сообщение
client --> user : Сообщение в чате
@enduml
```

---

## Таблица сообщений

| Шаг | Инициатор | Получатель | Действие |
|-----|-----------|------------|----------|
| 1 | Клиент | API | POST /chats (создать/получить чат) |
| 2 | Клиент | API | GET /chats/{id}/messages |
| 3 | Клиент | API | POST /chats/{id}/messages |

BR-004, F-003.
