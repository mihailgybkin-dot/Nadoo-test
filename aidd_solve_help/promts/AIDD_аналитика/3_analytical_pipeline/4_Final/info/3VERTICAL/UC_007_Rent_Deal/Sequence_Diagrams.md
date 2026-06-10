# Диаграмма последовательности: UC_007 — Оформление аренды

## Участники

| Участник | Тип | Роль |
|----------|-----|------|
| Арендатор | Actor | Инициатор, подписание договора, депозит |
| Арендодатель | Actor | Подписание договора, подтверждение возврата |
| Клиент | Object | Формы договора, депозита, завершения |
| API | Object | deals, deposits, rental_contracts, transactions |
| ЮKassa | Object | Заморозка и списание депозита |

---

## Диаграмма

```plantuml
@startuml
title UC_007: Оформление аренды
actor "Арендатор" as tenant
actor "Арендодатель" as landlord
participant "Клиент" as client
participant "API" as api
participant "ЮKassa" as pay

tenant -> client : Арендовать
client -> api : POST /deals { deal_type: rental, listing_id }
api -> api : Создать Сделка
api --> client : 201 deal_id
client -> api : GET /deals/{id}/contract-draft
api --> client : Бланк договора
tenant -> client : Подписать договор
client -> api : PUT /deals/{id}/contract { signature_tenant }
landlord -> client : Подписать договор
client -> api : PUT /deals/{id}/contract { signature_landlord }
api -> api : Создать rental_contracts
tenant -> client : Подтвердить депозит
client -> api : POST /deals/{id}/deposit { amount }
api -> pay : Заморозить сумму
pay --> api : hold_id
api -> api : Создать Депозит, started_at
api --> client : 200

landlord -> client : Подтвердить возврат
tenant -> client : Подтвердить возврат
client -> api : POST /deals/{id}/complete
api -> api : Комиссия 10% (BR-003), Транзакция
api -> pay : Списать, перевести арендодателю
pay --> api : ok
api -> api : status = Завершена
api --> client : 200
@enduml
```

---

## Таблица сообщений

| Шаг | Инициатор | Получатель | Действие |
|-----|-----------|------------|----------|
| 1 | Клиент | API | POST /deals |
| 2 | Клиент | API | GET /deals/{id}/contract-draft |
| 3 | Клиент | API | PUT /deals/{id}/contract (подписи) |
| 4 | Клиент | API | POST /deals/{id}/deposit |
| 5 | API | ЮKassa | Заморозка |
| 6 | Клиент | API | POST /deals/{id}/complete |
| 7 | API | ЮKassa | Списание, перевод (комиссия 10%) |

REQ-002, BR-002, BR-003.
