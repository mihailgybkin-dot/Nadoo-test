# Физическая модель данных: UC_007 — Оформление аренды

## Контекст UC

**UC_007** затрагивает полный цикл сделки аренды: **deals** (deal_type=rental), **deposits**, **rental_contracts**, **transactions**. Комиссия 10% (BR-003). Сделки только через платформу (BR-002).

---

## Таблицы в scope

| Таблица | Использование в UC_007 |
|---------|-------------------------|
| deals | INSERT (deal_type=rental), UPDATE status, started_at, completed_at |
| deposits | INSERT при заморозке; связь 1:1 с deal |
| rental_contracts | INSERT (deal_id, tenant_id, landlord_id, signed_at) |
| transactions | INSERT при завершении (amount, platform_commission = 10%, type) |
| rental_listings | Связь сделки с объявлением |
| users | tenant_id, landlord_id в rental_contracts |

---

## Ключевые поля и правила

- **deals:** deal_type = 'rental', status (draft | active | completed).
- **deposits:** amount, status, frozen_at; deal_id FK.
- **rental_contracts:** deal_id, tenant_id, landlord_id, signed_at.
- **transactions:** deal_id, amount, platform_commission (10% от amount по BR-003), type (payout, commission).

---

## DBML (фрагмент)

```dbml
Table deals { id uuid [pk], deal_type varchar(20), status varchar(20), started_at timestamptz, completed_at timestamptz }
Table deposits { id uuid [pk], deal_id uuid [ref: - deals.id], amount numeric(12,2), status varchar(20), frozen_at timestamptz }
Table rental_contracts { id uuid [pk], deal_id uuid [ref: - deals.id], tenant_id uuid [ref: > users.id], landlord_id uuid [ref: > users.id], signed_at timestamptz }
Table transactions { id uuid [pk], deal_id uuid [ref: > deals.id], amount numeric(12,2), platform_commission numeric(12,2), type varchar(30), created_at timestamptz }
```

Трассируемость: info/3_ERD.md, BR-002, BR-003, REQ-002.
