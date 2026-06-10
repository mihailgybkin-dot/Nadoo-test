# Диаграмма последовательности: UC_008 — Выполнение задания

## Участники

| Участник | Тип | Роль |
|----------|-----|------|
| Исполнитель | Actor | Депозит, отметка выполнения |
| Заказчик задания | Actor | Подтверждение выполнения |
| Клиент | Object | Интерфейс |
| API | Object | deals, deposits, transactions |
| ЮKassa | Object | Платежи |

---

## Диаграмма

```plantuml
@startuml
title UC_008: Выполнение задания
actor "Исполнитель" as exec
actor "Заказчик" as customer
participant "Клиент" as client
participant "API" as api
participant "ЮKassa" as pay

exec -> client : Выполнить задание
client -> api : POST /deals { deal_type: task, listing_id }
api -> api : Создать Сделка
api --> client : 201 deal_id
exec -> client : Подтвердить депозит
client -> api : POST /deals/{id}/deposit
api -> pay : Заморозить
pay --> api : ok
api -> api : Создать Депозит
api --> client : 200

exec -> client : Отметить Выполнено
client -> api : PUT /deals/{id}/status completed
customer -> client : Подтвердить выполнение
client -> api : POST /deals/{id}/confirm-completion
api -> api : Комиссия 10%, Транзакция (BR-003)
api -> pay : Списать, перевести исполнителю
pay --> api : ok
api --> client : 200
@enduml
```

---

## Таблица сообщений

| Шаг | Инициатор | Получатель | Действие |
|-----|-----------|------------|----------|
| 1 | Клиент | API | POST /deals (deal_type=task) |
| 2 | Клиент | API | POST /deals/{id}/deposit |
| 3 | Клиент | API | PUT /deals/{id}/status, POST confirm-completion |
| 4 | API | ЮKassa | Списание, перевод (комиссия 10%) |

REQ-002, BR-002, BR-003.
