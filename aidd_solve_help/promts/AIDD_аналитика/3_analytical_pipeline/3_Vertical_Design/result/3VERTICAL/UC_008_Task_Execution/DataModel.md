# Физическая модель данных: UC_008 — Выполнение задания

## Контекст UC

**UC_008** — сделка типа «задание»: **deals** (deal_type=task), **deposits**, **transactions**. Без rental_contracts. Комиссия 10% (BR-003).

---

## Таблицы в scope

| Таблица | Использование в UC_008 |
|---------|-------------------------|
| deals | INSERT deal_type=task; UPDATE status, started_at, completed_at |
| deposits | INSERT при заморозке депозита исполнителем |
| transactions | INSERT при завершении (platform_commission 10%) |
| task_listings | Связь сделки с объявлением задания |
| users | Исполнитель, заказчик (через контекст сделки) |

---

## Ключевые поля

- **deals:** deal_type = 'task', status.
- **deposits:** deal_id, amount, frozen_at.
- **transactions:** deal_id, amount, platform_commission (10%), type.

Трассируемость: info/3_ERD.md, BR-002, BR-003, REQ-002.
