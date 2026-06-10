# Проектирование физической модели данных (срез UC_001)
# UC_001 — Зарегистрировать пользователя

**Входные артефакты:** ERD_logic, Domain Model, Use Case UC_001  
**Целевая СУБД:** PostgreSQL  
**Дата создания:** 17 февраля 2026

---

## 1. Концептуальная часть

### 1.1. Обзор физической модели (срез UC_001)

Данный срез охватывает только сущности, необходимые для сценария регистрации. Регистрация выполняется в Keycloak; в БД магазина сущность **User** создаётся при первом входе (логине) для синхронизации профиля. Поэтому для UC_001 в БД магазина релевантна только таблица **users** (отображение логической сущности User): создание/обновление записи по keycloakId после успешной аутентификации в Keycloak. Физическая модель среза — одна таблица `users`.

### 1.2. Трассируемость к входным артефактам

| Логическая сущность | Физическая таблица | Обоснование |
|---------------------|--------------------|-------------|
| User | users | Одна таблица для профиля пользователя магазина; ключ из Keycloak (keycloak_id) |

| Сущность | Атрибут | Таблица | Поле | Тип данных | Ограничения |
|----------|---------|---------|------|------------|-------------|
| User | id | users | id | UUID | PK, DEFAULT gen_random_uuid() |
| User | keycloakId | users | keycloak_id | VARCHAR(255) | UNIQUE, NOT NULL |
| User | email | users | email | VARCHAR(255) | NOT NULL |
| User | firstName | users | first_name | VARCHAR(100) | |
| User | lastName | users | last_name | VARCHAR(100) | |
| User | phone | users | phone | VARCHAR(50) | |
| User | createdAt | users | created_at | TIMESTAMPTZ | NOT NULL, DEFAULT now() |
| User | updatedAt | users | updated_at | TIMESTAMPTZ | NOT NULL, DEFAULT now() |

---

## 2. Физическая ER-диаграмма (срез)

### 2.1. Диаграмма

Для UC_001 в срезе участвует одна таблица **users**. Связи с Address, CartItem, Order описываются в срезах UC_005, UC_007, UC_009.

```plantuml
@startuml ERD_UC001
entity "users" as users {
  * id : UUID <<PK>>
  --
  keycloak_id : VARCHAR(255) <<UK>>
  email : VARCHAR(255)
  first_name : VARCHAR(100)
  last_name : VARCHAR(100)
  phone : VARCHAR(50)
  created_at : TIMESTAMPTZ
  updated_at : TIMESTAMPTZ
}
@enduml
```

### 2.2. Описание таблиц

| Имя таблицы | Назначение | Первичный ключ | Связанные таблицы | Особенности |
|-------------|------------|----------------|-------------------|-------------|
| users | Профиль пользователя магазина; синхронизация с Keycloak по keycloak_id | id (UUID) | address, cart_item, order (в других UC) | keycloak_id UNIQUE, NOT NULL |

---

## 3. Спецификация DBML (срез)

```dbml
// Срез UC_001 — таблица users (профиль пользователя)
Project UC_001_DataModel {
  database_type: 'PostgreSQL'
  Note: 'Срез для регистрации/профиля пользователя'
}

Table users {
  id uuid [pk, default: `gen_random_uuid()`]
  keycloak_id varchar(255) [unique, not null]
  email varchar(255) [not null]
  first_name varchar(100)
  last_name varchar(100)
  phone varchar(50)
  created_at timestamptz [not null, default: `now()`]
  updated_at timestamptz [not null, default: `now()`]
}
```

---

## 4. SQL-скрипт (срез)

```sql
-- 001_create_users_uc001.sql
-- Срез UC_001: таблица users

CREATE TABLE IF NOT EXISTS users (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  keycloak_id VARCHAR(255) NOT NULL UNIQUE,
  email VARCHAR(255) NOT NULL,
  first_name VARCHAR(100),
  last_name VARCHAR(100),
  phone VARCHAR(50),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX idx_users_keycloak_id ON users (keycloak_id);
CREATE INDEX idx_users_email ON users (email);
```

---

## 5. Трассируемость

- **UC_001:** регистрация в Keycloak; запись User в БД магазина создаётся при первом входе (логине), поэтому срез UC_001 задаёт структуру таблицы `users` для последующего использования в UC_002, UC_004 и др.
- **REQ-001, BR-001:** учёт пользователей и роли (роль в Keycloak, не в этой таблице).

---

**Конец документа**
