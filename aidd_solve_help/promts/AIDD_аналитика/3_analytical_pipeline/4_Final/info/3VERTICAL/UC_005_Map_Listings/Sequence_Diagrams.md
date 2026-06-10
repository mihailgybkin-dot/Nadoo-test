# Диаграмма последовательности: UC_005 — Просмотр карты и объявлений

## Участники

| Участник | Тип | Роль |
|----------|-----|------|
| Пользователь | Actor | Просмотр карты |
| Клиент | Object | Карта, список объявлений |
| API | Object | GET rental-listings, GET task-listings по границам |

---

## Диаграмма

```plantuml
@startuml
title UC_005: Просмотр карты и объявлений
actor "Пользователь" as user
participant "Клиент" as client
participant "API" as api

user -> client : Открыть карту, выбрать тип (аренда/задания)
client -> api : GET /rental-listings?lat_min=&lat_max=&lon_min=&lon_max=
api --> client : 200 [ { id, title, latitude, longitude, price_per_period }, ... ]
client --> user : Точки на карте

user -> client : Выбрать точку
client -> api : GET /rental-listings/{id}
api --> client : 200 карточка объявления
client --> user : Карточка с кнопкой «Написать»
@enduml
```

---

## Таблица сообщений

| Шаг | Инициатор | Получатель | Действие |
|-----|-----------|------------|----------|
| 1 | Клиент | API | GET /rental-listings (или /task-listings) с query bbox |
| 2 | Клиент | API | GET /rental-listings/{id} или GET /task-listings/{id} |

REQ-001, F-002.
