# Диаграмма последовательности: UC_002 — Верификация и оферта

## Участники

| Участник | Тип | Роль |
|----------|-----|------|
| Пользователь | Actor | Инициатор |
| Клиент | Object | Интерфейс |
| API | Object | Верификация, сохранение оферты |
| Сервис верификации | Object | Проверка документа |

---

## Диаграмма

```plantuml
@startuml
title UC_002: Верификация и оферта
actor "Пользователь" as user
participant "Клиент" as client
participant "API" as api

user -> client : Загрузить документ
client -> api : POST /verification/submit { document }
api -> api : Проверить документ
api --> client : 200 verification_ok
client --> user : Текст оферты

user -> client : Подписать оферту
client -> api : POST /offers/sign { version }
api -> api : Обновить users.verification_status, создать Оферта
api --> client : 200
client --> user : Доступ к чату и сделкам разрешён
@enduml
```

---

## Таблица сообщений

| Шаг | Инициатор | Получатель | Действие |
|-----|-----------|------------|----------|
| 1 | Клиент | API | POST /verification/submit |
| 2 | API | — | Проверка документа, обновление статуса |
| 3 | Клиент | API | POST /offers/sign |
| 4 | API | — | Создать запись Оферта |

---

## Трассируемость

BR-001, BR-004, F-004.
