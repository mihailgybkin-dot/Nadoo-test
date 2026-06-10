# Проектирование физической модели данных

> **Входные артефакты:** info/3_ERD.md, info/4_UML_Class_Diagram.md, info/6_Domain_Model_Document.md, info/2_Business_Rules_Catalog.md  
> **Целевая СУБД:** PostgreSQL  
> **Дата создания:** 15.03.2026  

---

## 1. Концептуальная часть

### 1.1 Обзор физической модели

Физическая модель данных реализует хранение сущностей платформы аренды и handyman-заданий: пользователи (с верификацией и офертой), объявления аренды и заданий с геопривязкой, чаты по объявлениям, сделки с депозитами и транзакциями (включая комиссию 10%), договоры аренды, задания для детей. Модель предназначена для развёртывания в PostgreSQL и обеспечивает поддержку бизнес-правил BR-001 – BR-005 и требований REQ-001 – REQ-003.

**Целевая СУБД:** PostgreSQL — обоснование: типы JSONB для гибких атрибутов, UUID, полнотекстовый поиск, соответствие C4 (контейнер «База данных»).

**Принципы:** суррогатные первичные ключи (UUID); внешние ключи с каскадным удалением только где допустимо; индексы по FK и полям поиска (карта, даты).

### 1.2 Трассируемость к входным артефактам

| Логическая сущность | Физическая таблица | Обоснование преобразования |
|--------------------|--------------------|----------------------------|
| Пользователь | users | snake_case, мн.ч. |
| Оферта | offers | Одна запись на подписание версии |
| Объявление_аренды | rental_listings | Доменное имя |
| Объявление_задания | task_listings | Доменное имя |
| Сделка | deals | Корень агрегата сделки |
| Депозит | deposits | 1:1 со сделкой |
| Транзакция | transactions | Финансовые операции |
| Договор_аренды | rental_contracts | Для аренды |
| Чат_сделки | deal_chats | Чат по объявлению |
| Сообщение_чата | chat_messages | Сообщения в чате |
| Задание_для_ребёнка | child_tasks | Задания родитель–ребёнок |

| Сущность | Атрибут | Таблица | Поле | Тип данных | Ограничения |
|----------|---------|---------|------|------------|-------------|
| Пользователь | id | users | id | UUID | PK, DEFAULT gen_random_uuid() |
| Пользователь | телефон | users | phone | VARCHAR(20) | NOT NULL, UNIQUE |
| Пользователь | статус_верификации | users | verification_status | VARCHAR(20) | NOT NULL, CHECK |
| Пользователь | дата_регистрации | users | registered_at | TIMESTAMPTZ | NOT NULL, DEFAULT now() |
| Оферта | id | offers | id | UUID | PK |
| Оферта | пользователь_id | offers | user_id | UUID | FK, NOT NULL |
| Оферта | дата_подписания | offers | signed_at | TIMESTAMPTZ | NOT NULL |
| Объявление_аренды | id | rental_listings | id | UUID | PK |
| Объявление_аренды | арендодатель_id | rental_listings | owner_id | UUID | FK → users |
| Объявление_аренды | широта, долгота | rental_listings | latitude, longitude | NUMERIC(10,7) | NOT NULL |
| Сделка | id | deals | id | UUID | PK |
| Сделка | тип_сделки | deals | deal_type | VARCHAR(20) | NOT NULL, CHECK (rental/task/child_task) |
| Депозит | сумма | deposits | amount | NUMERIC(12,2) | NOT NULL |
| Транзакция | комиссия_платформы | transactions | platform_commission | NUMERIC(12,2) | NOT NULL (BR-003) |

| Логическая связь | Физическая связь FK |
|------------------|---------------------|
| Пользователь подписывает Оферта | offers.user_id → users.id |
| Пользователь создаёт Объявление_аренды | rental_listings.owner_id → users.id |
| Сделка имеет Депозит | deposits.deal_id → deals.id |
| Сделка порождает Транзакция | transactions.deal_id → deals.id |

---

## 2. Физическая ER-диаграмма

### 2.1 Описание

Модель содержит таблицы: **users** (телефон, verification_status, registered_at); **offers** (user_id, signed_at, document_version); **rental_listings** (owner_id, title, latitude, longitude, price_per_period, created_at); **task_listings** (customer_id, description, latitude, longitude, reward_amount, created_at); **deals** (deal_type, status, started_at, completed_at); **deposits** (deal_id, amount, status, frozen_at); **transactions** (deal_id, amount, platform_commission, type, created_at); **rental_contracts** (deal_id, tenant_id, landlord_id, signed_at); **deal_chats** (rental_listing_id, task_listing_id, created_at); **chat_messages** (chat_id, sender_id, body, sent_at); **child_tasks** (parent_id, child_id, description, reward_amount, status). Связи: users 1:M offers, users 1:M rental_listings, users 1:M task_listings; deals 1:1 deposits, deals 1:M transactions; rental_listings/task_listings 1:M deal_chats; deal_chats 1:M chat_messages.

### 2.2 Описание таблиц

| Имя таблицы | Назначение | Первичный ключ | Связанные таблицы | Особенности |
|-------------|------------|----------------|-------------------|-------------|
| users | Учётные записи, верификация | id (UUID) | offers, rental_listings, task_listings, chat_messages, rental_contracts, child_tasks | UNIQUE(phone) |
| offers | Подписанные оферты (BR-001) | id (UUID) | users | user_id FK |
| rental_listings | Объявления аренды с геопривязкой | id (UUID) | users, deal_chats, deals | Геопоиск (latitude, longitude) |
| task_listings | Объявления заданий | id (UUID) | users, deal_chats, deals | Геопоиск |
| deals | Сделки аренды/задания (BR-002) | id (UUID) | deposits, transactions, rental_contracts | deal_type, status |
| deposits | Депозиты по сделкам | id (UUID) | deals | 1:1 с deal |
| transactions | Платежи, комиссия 10% (BR-003) | id (UUID) | deals | platform_commission |
| rental_contracts | Договоры аренды | id (UUID) | deals, users | tenant_id, landlord_id |
| deal_chats | Чаты по объявлению (BR-004) | id (UUID) | rental_listings, task_listings, chat_messages | Один из listing_id NOT NULL |
| chat_messages | Сообщения в чате | id (UUID) | deal_chats, users | sender_id |
| child_tasks | Задания для ребёнка (BR-001 исключение) | id (UUID) | users (parent, child) | Без оферты |

---

## 3. Спецификация DBML

### 3.1 Полный DBML-код

```dbml
Project PlatformRentalTasks {
  database_type: 'PostgreSQL'
  Note: 'Платформа аренды и handyman-заданий. Пользователи, объявления, сделки, депозиты, комиссия 10%.'
}

Table users {
  id uuid [pk, default: `gen_random_uuid()`]
  phone varchar(20) [not null, unique, note: 'Номер телефона для входа (BR-005)']
  verification_status varchar(20) [not null, note: 'not_verified | verified']
  registered_at timestamptz [not null, default: `now()`]
  Note: 'Пользователи платформы. Верификация и оферта для аренды/заданий (BR-001, BR-004).'
}

Table offers {
  id uuid [pk, default: `gen_random_uuid()`]
  user_id uuid [not null, ref: > users.id]
  signed_at timestamptz [not null]
  document_version varchar(50) [note: 'Версия оферты']
  Note: 'Подписанные оферты. Обязательны для аренды/заданий, кроме родитель/ребёнок (BR-001).'
}

Table rental_listings {
  id uuid [pk, default: `gen_random_uuid()`]
  owner_id uuid [not null, ref: > users.id]
  title varchar(500) [not null]
  latitude numeric(10, 7) [not null]
  longitude numeric(10, 7) [not null]
  price_per_period numeric(12, 2) [not null]
  created_at timestamptz [not null, default: `now()`]
  Note: 'Объявления аренды с геопривязкой (REQ-001).'
}

Table task_listings {
  id uuid [pk, default: `gen_random_uuid()`]
  customer_id uuid [not null, ref: > users.id]
  description text [not null]
  latitude numeric(10, 7) [not null]
  longitude numeric(10, 7) [not null]
  reward_amount numeric(12, 2) [not null]
  created_at timestamptz [not null, default: `now()`]
  Note: 'Объявления заданий с геопривязкой.'
}

Table deals {
  id uuid [pk, default: `gen_random_uuid()`]
  deal_type varchar(20) [not null, note: 'rental | task | child_task']
  status varchar(20) [not null, note: 'draft | active | completed | cancelled']
  started_at timestamptz
  completed_at timestamptz
  Note: 'Сделки только через платформу (BR-002). Комиссия 10% (BR-003).'
}

Table deposits {
  id uuid [pk, default: `gen_random_uuid()`]
  deal_id uuid [not null, ref: - deals.id]
  amount numeric(12, 2) [not null]
  status varchar(20) [not null]
  frozen_at timestamptz [not null]
  Note: 'Депозит по сделке. 1:1 с deal.'
}

Table transactions {
  id uuid [pk, default: `gen_random_uuid()`]
  deal_id uuid [not null, ref: > deals.id]
  amount numeric(12, 2) [not null]
  platform_commission numeric(12, 2) [not null, note: '10% (BR-003)']
  type varchar(30) [not null, note: 'deposit | payout | commission']
  created_at timestamptz [not null, default: `now()`]
  Note: 'Транзакции по сделке. Комиссия платформы 10%.'
}

Table rental_contracts {
  id uuid [pk, default: `gen_random_uuid()`]
  deal_id uuid [not null, ref: - deals.id]
  tenant_id uuid [not null, ref: > users.id]
  landlord_id uuid [not null, ref: > users.id]
  signed_at timestamptz [not null]
  Note: 'Договор аренды, подписанный в приложении.'
}

Table deal_chats {
  id uuid [pk, default: `gen_random_uuid()`]
  rental_listing_id uuid [ref: > rental_listings.id]
  task_listing_id uuid [ref: > task_listings.id]
  created_at timestamptz [not null, default: `now()`]
  Note: 'Чат по объявлению. Только для верифицированных (BR-004). Один из listing_id задан.'
}

Table chat_messages {
  id uuid [pk, default: `gen_random_uuid()`]
  chat_id uuid [not null, ref: > deal_chats.id]
  sender_id uuid [not null, ref: > users.id]
  body text [not null]
  sent_at timestamptz [not null, default: `now()`]
  Note: 'Сообщения в чате сделки.'
}

Table child_tasks {
  id uuid [pk, default: `gen_random_uuid()`]
  parent_id uuid [not null, ref: > users.id]
  child_id uuid [not null, ref: > users.id]
  description text [not null]
  reward_amount numeric(12, 2) [not null]
  status varchar(20) [not null]
  Note: 'Задание для ребёнка. Оферта не требуется (BR-001).'
}

Ref: users.id < offers.user_id
Ref: users.id < rental_listings.owner_id
Ref: users.id < task_listings.customer_id
Ref: deals.id < deposits.deal_id
Ref: deals.id < transactions.deal_id
Ref: deals.id < rental_contracts.deal_id
Ref: rental_listings.id < deal_chats.rental_listing_id
Ref: task_listings.id < deal_chats.task_listing_id
Ref: deal_chats.id < chat_messages.chat_id
Ref: users.id < chat_messages.sender_id
Ref: users.id < rental_contracts.tenant_id
Ref: users.id < rental_contracts.landlord_id
Ref: users.id < child_tasks.parent_id
Ref: users.id < child_tasks.child_id
```

### 3.2 Структура DBML

| Секция DBML | Описание | Количество элементов | Особенности |
|-------------|----------|----------------------|-------------|
| Project | Метаданные проекта | 1 | database_type PostgreSQL |
| Tables | users, offers, rental_listings, task_listings, deals, deposits, transactions, rental_contracts, deal_chats, chat_messages, child_tasks | 11 | PK UUID, default gen_random_uuid() |
| Ref | Связи FK | 15 | Идентифицирующие и неидентифицирующие |
| Indexes | (см. раздел 5) | — | В SQL-скриптах |

---

## 4. Физическая спецификация

### 4.1 Детализация полей (ключевые таблицы)

| Таблица | Поле | Тип данных | Ограничения | Описание | Бизнес-правила |
|---------|------|------------|-------------|----------|----------------|
| users | id | UUID | PK, DEFAULT gen_random_uuid() | Идентификатор | — |
| users | phone | VARCHAR(20) | NOT NULL, UNIQUE | Номер телефона | BR-005 |
| users | verification_status | VARCHAR(20) | NOT NULL, CHECK IN ('not_verified','verified') | Статус верификации | BR-004 |
| deals | deal_type | VARCHAR(20) | NOT NULL, CHECK IN ('rental','task','child_task') | Тип сделки | BR-002 |
| transactions | platform_commission | NUMERIC(12,2) | NOT NULL | Комиссия 10% | BR-003 |

### 4.2 Спецификация связей

| Родительская таблица | Дочерняя таблица | Тип связи | FK поля | Действия каскада | Бизнес-обоснование |
|----------------------|------------------|-----------|---------|------------------|--------------------|
| users | offers | 1:M | offers.user_id | ON DELETE CASCADE | Удаление пользователя — удаление его оферт |
| users | rental_listings | 1:M | rental_listings.owner_id | ON DELETE RESTRICT | Не удалять при наличии объявлений |
| deals | deposits | 1:1 | deposits.deal_id | ON DELETE CASCADE | Депозит принадлежит сделке |
| deals | transactions | 1:M | transactions.deal_id | ON DELETE RESTRICT | Сохраняем историю транзакций |

---

## 5. Оптимизация и индексы

### 5.1 Стратегия индексирования

Индексы по первичным ключам создаются автоматически. Дополнительно: уникальный индекс на users(phone); составные индексы для геопоиска по rental_listings(latitude, longitude) и task_listings(latitude, longitude); индексы по FK (deal_id, user_id, chat_id) для частых JOIN и фильтров; индекс по deals(status), transactions(created_at) для дашборда CEO.

### 5.2 Спецификация индексов

| Имя индекса | Таблица | Поля | Тип | Назначение |
|-------------|---------|------|-----|------------|
| idx_rental_listings_geo | rental_listings | (latitude, longitude) | btree | Поиск на карте (REQ-001) |
| idx_task_listings_geo | task_listings | (latitude, longitude) | btree | Поиск на карте |
| idx_deals_status | deals | status | btree | Фильтр по статусу, дашборд |
| idx_transactions_created_at | transactions | created_at | btree | Отчётность, дашборд CEO |
| idx_chat_messages_chat_id | chat_messages | chat_id | btree | Загрузка сообщений чата |

---

## 6. SQL-скрипты развёртывания

### 6.1 Основные скрипты

**001_create_tables.sql** (фрагмент):

```sql
-- Платформа аренды и handyman-заданий. PostgreSQL.
CREATE TABLE users (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  phone VARCHAR(20) NOT NULL UNIQUE,
  verification_status VARCHAR(20) NOT NULL CHECK (verification_status IN ('not_verified', 'verified')),
  registered_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE offers (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  signed_at TIMESTAMPTZ NOT NULL,
  document_version VARCHAR(50)
);

CREATE TABLE rental_listings (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  owner_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
  title VARCHAR(500) NOT NULL,
  latitude NUMERIC(10,7) NOT NULL,
  longitude NUMERIC(10,7) NOT NULL,
  price_per_period NUMERIC(12,2) NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE task_listings (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  customer_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
  description TEXT NOT NULL,
  latitude NUMERIC(10,7) NOT NULL,
  longitude NUMERIC(10,7) NOT NULL,
  reward_amount NUMERIC(12,2) NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE deals (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  deal_type VARCHAR(20) NOT NULL CHECK (deal_type IN ('rental', 'task', 'child_task')),
  status VARCHAR(20) NOT NULL,
  started_at TIMESTAMPTZ,
  completed_at TIMESTAMPTZ
);

CREATE TABLE deposits (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  deal_id UUID NOT NULL REFERENCES deals(id) ON DELETE CASCADE,
  amount NUMERIC(12,2) NOT NULL,
  status VARCHAR(20) NOT NULL,
  frozen_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE transactions (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  deal_id UUID NOT NULL REFERENCES deals(id) ON DELETE RESTRICT,
  amount NUMERIC(12,2) NOT NULL,
  platform_commission NUMERIC(12,2) NOT NULL,
  type VARCHAR(30) NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE rental_contracts (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  deal_id UUID NOT NULL REFERENCES deals(id),
  tenant_id UUID NOT NULL REFERENCES users(id),
  landlord_id UUID NOT NULL REFERENCES users(id),
  signed_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE deal_chats (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  rental_listing_id UUID REFERENCES rental_listings(id),
  task_listing_id UUID REFERENCES task_listings(id),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE chat_messages (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  chat_id UUID NOT NULL REFERENCES deal_chats(id) ON DELETE CASCADE,
  sender_id UUID NOT NULL REFERENCES users(id),
  body TEXT NOT NULL,
  sent_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE child_tasks (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  parent_id UUID NOT NULL REFERENCES users(id),
  child_id UUID NOT NULL REFERENCES users(id),
  description TEXT NOT NULL,
  reward_amount NUMERIC(12,2) NOT NULL,
  status VARCHAR(20) NOT NULL
);
```

**003_create_indexes.sql**:

```sql
CREATE INDEX idx_rental_listings_geo ON rental_listings (latitude, longitude);
CREATE INDEX idx_task_listings_geo ON task_listings (latitude, longitude);
CREATE INDEX idx_deals_status ON deals (status);
CREATE INDEX idx_transactions_created_at ON transactions (created_at);
CREATE INDEX idx_chat_messages_chat_id ON chat_messages (chat_id);
```

---

## 7. Валидация

- [x] Все сущности ERD отражены в таблицах
- [x] Типы данных и ограничения соответствуют BR (BR-003 комиссия, BR-005 телефон)
- [x] DBML структура описана
- [x] SQL-скрипты приведены (фрагменты для развёртывания)
- [ ] Проверка DBML в dbdiagram.io рекомендуется
- [ ] Выполнение SQL на тестовой БД рекомендуется

---

**Конец документа**
