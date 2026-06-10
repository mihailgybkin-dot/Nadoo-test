# Диаграмма последовательности: UC_012 — Фото повреждений и договор аренды

## Участники

| Участник | Тип | Роль |
|----------|-----|------|
| Арендатор/Арендодатель | Actor | Загрузка фото, подписание договора |
| Клиент | Object | Формы фото и договора |
| API | Object | Хранение фото, бланк договора (в рамках deals/rental_contracts) |

---

## Диаграмма

```plantuml
@startuml
title UC_012: Фото повреждений и договор аренды (в рамках UC_007)
actor "Пользователь" as user
participant "Клиент" as client
participant "API" as api

user -> client : Открыть сделку аренды
client -> api : GET /deals/{id}/contract-draft
api --> client : Бланк договора
user -> client : Загрузить фото (состояние/повреждения)
client -> api : POST /deals/{id}/damage-photos (multipart)
api -> api : Сохранить файлы, привязать к сделке
api --> client : 201
user -> client : Подписать договор
client -> api : PUT /deals/{id}/contract { signature }
api --> client : 200
@enduml
```

---

## Таблица сообщений

| Шаг | Инициатор | Получатель | Действие |
|-----|-----------|------------|----------|
| 1 | Клиент | API | GET /deals/{id}/contract-draft |
| 2 | Клиент | API | POST /deals/{id}/damage-photos |
| 3 | Клиент | API | PUT /deals/{id}/contract |

F-006, UC_007.
