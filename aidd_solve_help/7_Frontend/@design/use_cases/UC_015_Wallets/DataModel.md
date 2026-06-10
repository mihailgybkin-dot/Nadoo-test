# Физическая модель данных: UC_015 — Кошельки (2-я очередь)

## Контекст UC

**UC_015** — 2-я очередь (F-009). Потребуются сущности для баланса пользователя: **wallets** (user_id, balance, currency) и связь **transactions** с зачислением/списанием по кошельку. В 1-й очереди транзакции привязаны к сделкам (deal_id); для кошельков можно ввести wallet_transactions или расширить transactions полем wallet_id/user_balance_impact.

---

## Таблицы в scope (2-я очередь)

| Таблица | Назначение |
|---------|------------|
| wallets | user_id (FK), balance (NUMERIC), currency; один кошелёк на пользователя |
| transactions | Уже есть deal_id; при 2-й очереди — учёт зачисления на кошелёк пользователя (executor_id/landlord_id и сумма за вычетом комиссии) |
| wallet_transactions (опционально) | id, wallet_id, amount, type (credit/debit), reference_type (deal_id), created_at — детализация движений по кошельку |

---

## Минимальный вариант для 2-й очереди

- **wallets:** id, user_id (UNIQUE), balance, currency, updated_at.
- Баланс пересчитывается из транзакций по сделкам (начисления исполнителю/арендодателю за вычетом 10%) или ведётся через wallet_transactions.

Трассируемость: F-009, UC_007, UC_008, UC_009, info/3_ERD.md.
