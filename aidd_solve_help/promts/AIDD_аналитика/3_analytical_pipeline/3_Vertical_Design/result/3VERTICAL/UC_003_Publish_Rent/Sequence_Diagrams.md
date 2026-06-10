# Диаграмма последовательности: UC_003 — Публикация объявления аренды

## Участники

| Участник | Тип | Роль |
|----------|-----|------|
| Арендодатель | Actor | Инициатор |
| Клиент | Object | Форма объявления |
| API | Object | Создание rental_listings |

---

## Диаграмма

```plantuml
@startuml
title UC_003: Публикация объявления аренды
actor "Арендодатель" as owner
participant "Клиент" as client
participant "API" as api

owner -> client : Ввести заголовок, цену, точку на карте
client -> api : POST /rental-listings { title, latitude, longitude, price_per_period }
api -> api : Проверить верификацию и оферту
api -> api : INSERT rental_listings (owner_id, ...)
api --> client : 201 { id, ... }
client --> owner : Объявление на карте
@enduml
```

---

## Таблица сообщений

| Шаг | Инициатор | Получатель | Действие |
|-----|-----------|------------|----------|
| 1 | Клиент | API | POST /rental-listings |
| 2 | API | — | INSERT rental_listings |

Трассируемость: REQ-001, F-001.
