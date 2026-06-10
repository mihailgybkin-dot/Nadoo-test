# Диаграмма последовательности: UC_014 — Личный кабинет

## Участники

| Участник | Тип | Роль |
|----------|-----|------|
| Пользователь | Actor | Просмотр и редактирование профиля |
| Клиент | Object | Интерфейс личного кабинета |
| API | Object | users, rental_listings, task_listings по user_id |

---

## Диаграмма

```plantuml
@startuml
title UC_014: Личный кабинет
actor "Пользователь" as user
participant "Клиент" as client
participant "API" as api

user -> client : Открыть Личный кабинет
client -> api : GET /users/me
api --> client : 200 { id, phone, verification_status, registered_at }
client -> api : GET /rental-listings?owner_id=me (или /users/me/listings)
api --> client : 200 [ объявления аренды ]
client -> api : GET /task-listings?customer_id=me
api --> client : 200 [ объявления заданий ]
client --> user : Профиль и список объявлений

user -> client : Редактировать данные (если разрешено)
client -> api : PATCH /users/me { ... }
api --> client : 200
client --> user : Изменения сохранены
@enduml
```

---

## Таблица сообщений

| Шаг | Инициатор | Получатель | Действие |
|-----|-----------|------------|----------|
| 1 | Клиент | API | GET /users/me |
| 2 | Клиент | API | GET объявлений пользователя (rental-listings, task-listings по текущему user) |
| 3 | Клиент | API | PATCH /users/me (при редактировании) |

F-001.
