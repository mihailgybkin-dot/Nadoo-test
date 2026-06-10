# Физическая модель данных: UC_009 — Задание для ребёнка

## Контекст UC

**UC_009** использует **child_tasks** (родитель, ребёнок, описание, сумма вознаграждения, статус, ответ). Оферта не требуется (BR-001). При подтверждении — **transactions** с комиссией 10% (BR-003).

---

## Таблицы в scope

| Таблица | Использование в UC_009 |
|---------|-------------------------|
| child_tasks | INSERT (parent_id, child_id, description, reward_amount, status); UPDATE при ответе и подтверждении |
| users | parent_id, child_id (роли Родитель, Ребёнок) |
| transactions | INSERT при подтверждении (platform_commission 10%, начисление ребёнку) |

---

## Спецификация child_tasks (фрагмент)

| Поле | Тип | Описание |
|------|-----|----------|
| id | UUID | PK |
| parent_id | UUID | FK → users |
| child_id | UUID | FK → users |
| description | TEXT | Описание задания |
| reward_amount | NUMERIC(12,2) | Вознаграждение |
| status | VARCHAR(20) | draft | pending_response | completed |
| response_body | TEXT | Ответ текстом (опционально) |
| response_voice_url | VARCHAR(500) | Голосовое сообщение (Опросник в.47) |

Трассируемость: info/3_ERD.md, BR-001 (искл.), BR-003, F-008.
