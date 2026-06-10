# Диаграмма последовательности: UC_015 — Кошельки (2-я очередь)

## Участники

| Участник | Тип | Роль |
|----------|-----|------|
| Пользователь | Actor | Просмотр баланса, запрос вывода |
| Клиент | Object | Интерфейс кошелька |
| API | Object | Баланс, история операций (на базе transactions и кошельков) |
| Платёжный шлюз | Object | Вывод средств (2-я очередь) |

---

## Диаграмма

```plantuml
@startuml
title UC_015: Кошельки (2-я очередь)
actor "Пользователь" as user
participant "Клиент" as client
participant "API" as api

user -> client : Открыть Кошелёк
client -> api : GET /users/me/wallet
api -> api : Агрегация баланса из wallet/transactions
api --> client : 200 { balance, currency }
client -> api : GET /users/me/wallet/transactions
api --> client : 200 [ история операций ]
client --> user : Баланс и история

user -> client : Запросить вывод (2-я очередь)
client -> api : POST /users/me/wallet/withdraw { amount }
api -> api : Проверка правил, создание заявки
api --> client : 202 заявка принята
@enduml
```

---

## Таблица сообщений

| Шаг | Инициатор | Получатель | Действие |
|-----|-----------|------------|----------|
| 1 | Клиент | API | GET /users/me/wallet |
| 2 | Клиент | API | GET /users/me/wallet/transactions |
| 3 | Клиент | API | POST /users/me/wallet/withdraw (2-я очередь) |

F-009, 2-я очередь.
