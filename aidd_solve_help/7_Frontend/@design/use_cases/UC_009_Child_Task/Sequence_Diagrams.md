# Диаграмма последовательности: UC_009 — Задание для ребёнка

## Участники

| Участник | Тип | Роль |
|----------|-----|------|
| Родитель | Actor | Создание задания, подтверждение выполнения |
| Ребёнок | Actor | Выполнение (голос/текст) |
| Клиент | Object | Интерфейс |
| API | Object | child_tasks, transactions |

---

## Диаграмма

```plantuml
@startuml
title UC_009: Задание для ребёнка
actor "Родитель" as parent
actor "Ребёнок" as child
participant "Клиент" as client
participant "API" as api

parent -> client : Создать задание для ребёнка
client -> api : POST /child-tasks { description, reward_amount, child_id }
api -> api : INSERT child_tasks (родитель, ребёнок; оферта не проверяется BR-001)
api --> client : 201 task_id
api -> child : Уведомление о задании

child -> client : Выполнить, отправить ответ (голос/текст)
client -> api : POST /child-tasks/{id}/response { body | voice_url }
api -> api : Обновить child_tasks (ответ, статус)
api --> client : 200

parent -> client : Подтвердить выполнение
client -> api : POST /child-tasks/{id}/confirm
api -> api : Комиссия 10%, Транзакция, начисление ребёнку (BR-003)
api --> client : 200
@enduml
```

---

## Таблица сообщений

| Шаг | Инициатор | Получатель | Действие |
|-----|-----------|------------|----------|
| 1 | Клиент | API | POST /child-tasks |
| 2 | Клиент | API | POST /child-tasks/{id}/response |
| 3 | Клиент | API | POST /child-tasks/{id}/confirm |

F-008, BR-001 (искл.), BR-003.
