# Диаграмма последовательности: UC_011 — Просмотр дашборда CEO

## Участники

| Участник | Тип | Роль |
|----------|-----|------|
| CEO | Actor | Просмотр метрик |
| Веб-приложение | Object | Интерфейс дашборда |
| API | Object | Агрегация данных (users, listings, deals, transactions) |

---

## Диаграмма

```plantuml
@startuml
title UC_011: Просмотр дашборда CEO
actor "CEO" as ceo
participant "Веб" as web
participant "API" as api

ceo -> web : Открыть Дашборд
web -> api : GET /ceo/dashboard
api -> api : Проверить роль CEO
api -> api : Агрегация: COUNT users, rental_listings, task_listings, deals (completed), SUM transactions
api --> web : 200 { users_count, rental_listings_count, task_listings_count, completed_deals_count, total_turnover, total_platform_commission }
web --> ceo : Метрики на дашборде
@enduml
```

---

## Таблица сообщений

| Шаг | Инициатор | Получатель | Действие |
|-----|-----------|------------|----------|
| 1 | Веб | API | GET /ceo/dashboard |
| 2 | API | — | Агрегация из users, rental_listings, task_listings, deals, transactions |

REQ-003, F-014.
