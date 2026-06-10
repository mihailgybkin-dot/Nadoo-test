# Диаграмма последовательности: UC_010 — Принудительное/офлайн завершение

## Участники

| Участник | Тип | Роль |
|----------|-----|------|
| Поддержка / Система | Actor | Инициатор принудительного завершения |
| API | Object | Проверка прав, обновление сделки, депозит/транзакции |
| ЮKassa | Object | Списание/возврат по правилам |

---

## Диаграмма

```plantuml
@startuml
title UC_010: Принудительное завершение сделки
actor "Поддержка" as support
participant "API" as api
participant "ЮKassa" as pay

support -> api : POST /deals/{id}/force-complete { reason }
api -> api : Проверить роль (support/admin)
api -> api : Проверить статус сделки = active
alt Списание и выплата
  api -> pay : Списать/перевести по правилам
  pay --> api : ok
  api -> api : INSERT transactions, комиссия 10% при выплате
else Отмена
  api -> pay : Возврат депозита
  api -> api : status = cancelled
end
api -> api : UPDATE deals.status = completed | cancelled
api --> support : 200
@enduml
```

---

## Таблица сообщений

| Шаг | Инициатор | Получатель | Действие |
|-----|-----------|------------|----------|
| 1 | Поддержка | API | POST /deals/{id}/force-complete |
| 2 | API | — | Проверка прав, правил |
| 3 | API | ЮKassa | Списание/возврат |
| 4 | API | — | UPDATE deals, INSERT transactions при необходимости |

F-011, extend UC_007, UC_008.
