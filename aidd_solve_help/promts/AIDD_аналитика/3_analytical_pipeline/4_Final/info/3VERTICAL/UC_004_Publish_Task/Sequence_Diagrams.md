# Диаграмма последовательности: UC_004 — Публикация объявления задания

## Участники

| Участник | Тип | Роль |
|----------|-----|------|
| Заказчик задания | Actor | Инициатор |
| Клиент | Object | Форма объявления |
| API | Object | Создание task_listings |

---

## Диаграмма

```plantuml
@startuml
title UC_004: Публикация объявления задания
actor "Заказчик задания" as customer
participant "Клиент" as client
participant "API" as api

customer -> client : Ввести описание, сумму, точку на карте
client -> api : POST /task-listings { description, latitude, longitude, reward_amount }
api -> api : INSERT task_listings (customer_id, ...)
api --> client : 201 { id, ... }
client --> customer : Объявление на карте
@enduml
```

---

## Таблица сообщений

| Шаг | Инициатор | Получатель | Действие |
|-----|-----------|------------|----------|
| 1 | Клиент | API | POST /task-listings |
| 2 | API | — | INSERT task_listings |

REQ-001, F-001.
