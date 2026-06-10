# C4 Диаграммы компонентов — Платформа аренды и handyman-заданий

## Информация о документе

- **Проект:** Платформа аренды и handyman-заданий
- **Версия:** 1.0
- **Дата:** 2026-03-15
- **Автор:** Системный аналитик

---

# 1. Введение

Диаграммы компонентов C4 (третий уровень модели C4) показывают внутреннюю структуру контейнеров системы: из каких компонентов состоит каждый контейнер, какие у них обязанности, технологии и связи. Уровень абстракции — детализированный, архитектурно-ориентированный; целевая аудитория — архитекторы ПО, ведущие разработчики и команда разработки. Документ используется при детальном проектировании, код-ревью, онбординге и рефакторинге. В общей архитектурной документации данный артефакт располагается после контекстной и контейнерной диаграмм и перед уровнем кода. Целевая аудитория — архитекторы и разработчики, принимающие решения по внутренней структуре сервисов.

---

# 2. Архитектурная диаграмма компонентов

```plantuml
@startuml
skinparam backgroundColor #FEFEFE
skinparam defaultFontSize 11
title C4 Component Diagram - API Backend

package "API \nприложение (Backend)" as api {
  [Auth Controller] as auth_controller
  [User/Profile Controller] as user_controller
  [Listings Controller] as listings_controller
  [Chat Controller] as chat_controller
  [Deals Controller] as deals_controller
  [CEO Dashboard Controller] as ceo_controller
  [Auth Service] as auth_service
  [Listings Service] as listings_service
  [Deals Service] as deals_service
  [User Repository] as user_repository
  [Listings Repository] as listings_repository
  [Deals Repository] as deals_repository
}

database "PostgreSQL\nБаза данных" as postgres

rectangle "Сервис SMS" as sms
rectangle "ЮKassa" as payment

auth_controller --> auth_service : Вызов\nin-process
auth_service --> user_repository : JPA
auth_service --> sms : HTTP/REST
user_controller --> user_repository : JPA
listings_controller --> listings_service : Вызов
listings_service --> listings_repository : JPA
chat_controller --> deals_service : in-process
deals_controller --> deals_service : Вызов
deals_service --> deals_repository : JPA
deals_service --> payment : HTTP/REST
ceo_controller --> deals_repository : JPA
user_repository --> postgres : JDBC
listings_repository --> postgres : JDBC
deals_repository --> postgres : JDBC

@enduml
```

**Описание диаграммы.** Детализирован контейнер «API приложение»: выделены компоненты уровня представления (REST-контроллеры по доменным областям — Auth, User, Listings, Chat, Deals, CEO), уровня приложения (Auth Service, Listings Service, Deals Service) и уровня данных (User Repository, Listings Repository, Deals Repository). Контроллеры делегируют вызовы сервисам; сервисы используют репозитории для доступа к БД. Внешние системы — Сервис SMS (для кодов регистрации) и ЮKassa (депозиты и выплаты). Компоненты сгруппированы в границах контейнера API и БД. Связи: компонент–компонент (in-process, JPA), компонент–БД (JDBC), компонент–внешняя система (HTTP/REST).

**Легенда обозначений:**

| Обозначение | Описание |
|-------------|----------|
| Прямоугольник с границей контейнера | Компонент внутри контейнера |
| Двойная рамка (DB) | База данных |
| Внешняя система | Прямоугольник «система» |
| Стрелка с подписью | Направление вызова/потока данных и протокол |

---

# 3. Описание компонентов системы

| Наименование компонента | Тип и технология | Ответственность и функции | Архитектурный слой | Ключевые интерфейсы |
|-------------------------|------------------|---------------------------|--------------------|----------------------|
| Auth Controller | REST Controller (Spring MVC) | Приём запросов регистрации (register-request, register-confirm), валидация входа, возврат JWT | Presentation | POST /auth/register-request, POST /auth/register-confirm |
| User/Profile Controller | REST Controller | GET /users/me — профиль и статус верификации | Presentation | GET /users/me |
| Listings Controller | REST Controller | CRUD объявлений аренды и заданий, поиск по границам карты | Presentation | GET/POST /rental-listings, GET/POST /task-listings |
| Chat Controller | REST Controller | Создание чата по объявлению, отправка и получение сообщений | Presentation | POST /chats, GET/POST /chats/{id}/messages |
| Deals Controller | REST Controller | Создание сделки, внесение депозита, завершение сделки | Presentation | POST /deals, POST /deals/{id}/deposit, POST /deals/{id}/complete |
| CEO Dashboard Controller | REST Controller | Агрегированные метрики (пользователи, объявления, сделки, оборот, комиссия) | Presentation | GET /ceo/dashboard |
| Auth Service | Application Service | Логика регистрации: валидация телефона, выдача кода, проверка кода, создание пользователя | Business | — |
| Listings Service | Application Service | Публикация объявлений, геопоиск (lat/lon), проверка верификации/оферты | Business | — |
| Deals Service | Application Service | Создание сделки, заморозка депозита (ЮKassa), расчёт комиссии 10%, завершение и выплаты | Business | — |
| User Repository | JPA Repository | Доступ к таблицам users, offers | Data | User, Offer |
| Listings Repository | JPA Repository | Доступ к rental_listings, task_listings (в т.ч. по координатам) | Data | RentalListing, TaskListing |
| Deals Repository | JPA Repository | Доступ к deals, deposits, transactions | Data | Deal, Deposit, Transaction |

Группировка: слой представления (контроллеры) обрабатывает HTTP и делегирует в слой приложения (сервисы); слой данных (репозитории) инкапсулирует доступ к PostgreSQL. Внешние вызовы (SMS, ЮKassa) выполняются из сервисов.

---

# 4. Матрица взаимодействий

| Источник | Назначение | Тип взаимодействия | Протокол/способ | Описание | Частота/условия |
|----------|------------|--------------------|-----------------|----------|-----------------|
| Auth Controller | Auth Service | Синхронный вызов | in-process | Передача номера телефона или кода для регистрации | По запросу пользователя |
| Auth Service | User Repository | Синхронный вызов | JPA | Сохранение/поиск пользователя | При регистрации |
| Auth Service | Сервис SMS | Синхронный вызов | HTTP/REST | Отправка кода подтверждения | При register-request |
| Listings Controller | Listings Service | Синхронный вызов | in-process | Создание объявления или поиск по границам карты | По запросу |
| Listings Service | Listings Repository | Синхронный вызов | JPA | Запись/чтение объявлений | При публикации и при открытии карты |
| Deals Controller | Deals Service | Синхронный вызов | in-process | Создание сделки, депозит, завершение | По действиям пользователя |
| Deals Service | Deals Repository | Синхронный вызов | JPA | Запись сделок, депозитов, транзакций | При каждом шаге сделки |
| Deals Service | ЮKassa | Синхронный вызов | HTTP/REST | Заморозка и списание средств | При депозите и complete |
| CEO Dashboard Controller | Deals/Listings/User Repository | Синхронный вызов | JPA | Агрегации для метрик | При открытии дашборда |
| User/Listings/Deals Repository | PostgreSQL | Синхронный вызов | JDBC | Выполнение SQL | По каждому запросу к БД |

Паттерны: синхронный вызов по цепочке Controller → Service → Repository; вызов внешних систем только из сервисов; один контейнер БД для всех репозиториев.

---

# 5. Архитектурные паттерны

Применяются слоистая архитектура (Presentation → Business → Data), паттерн MVC (Controller — точка входа, Service — логика, Repository — персистентность) и интеграция с внешними системами через адаптеры в сервисном слое.

| Паттерн | Применение в системе | Участвующие компоненты | Преимущества | Ограничения |
|---------|----------------------|-------------------------|--------------|-------------|
| Layered Architecture | Разделение на контроллеры, сервисы, репозитории | Все компоненты API приложения | Чёткие границы, тестируемость, замена слоёв | Задержки при глубокой вложенности вызовов |
| MVC (Controller–Service–Repository) | Обработка запросов и бизнес-логики | Controllers, Auth/Listings/Deals Service, Repositories | Понятное разделение ответственности | Риск «раздувания» сервисов при росте логики |
| Repository | Доступ к данным | User/Listings/Deals Repository, PostgreSQL | Скрытие деталей БД, единый интерфейс доступа | Дополнительный слой при простых запросах |

---

# 6. Технологический стек

| Архитектурный слой | Технология/Фреймворк | Версия | Назначение | Связанные компоненты | Обоснование выбора |
|--------------------|----------------------|--------|------------|----------------------|--------------------|
| Presentation | Spring Web / REST | 3.x | HTTP API, валидация входных данных | Все контроллеры | Стандарт для Java-бэкенда, интеграция с OpenAPI |
| Business | Spring Service | 3.x | Транзакции, оркестрация | Auth, Listings, Deals Service | Единая модель транзакций и внедрения зависимостей |
| Data | Spring Data JPA | 3.x | ORM, репозитории | Все Repositories | Сокращение кода доступа к БД, поддержка PostgreSQL |
| База данных | PostgreSQL | 15+ | Хранение сущностей и транзакций | Repositories | Соответствие DataModel_Physical, UUID, JSONB при необходимости |
| Безопасность | Spring Security, JWT | — | Аутентификация по токену | Auth Controller, все защищённые endpoints | Соответствие OpenAPI (Bearer JWT) |
| Интеграция | REST Client (WebClient/Feign) | — | Вызов SMS и ЮKassa | Auth Service, Deals Service | Синхронная интеграция по HTTP |

---

# 7. Валидация и соответствие принципам

| Принцип/Правило | Статус соответствия | Описание проверки | Выявленные нарушения | Рекомендации |
|-----------------|---------------------|-------------------|------------------------|--------------|
| Single Responsibility | Соответствует | Каждый компонент имеет одну зону ответственности | Нет | Дробить сервисы при появлении новых доменных областей |
| Dependency Inversion | Соответствует | Сервисы зависят от абстракций репозиториев | Нет | Сохранять интерфейсы репозиториев при смене реализации |
| Отсутствие циклических зависимостей | Соответствует | Граф направлен от контроллеров к сервисам и репозиториям | Нет | Не вводить обратные вызовы между слоями |
| Слоистая архитектура | Соответствует | Вызовы только вниз по слоям | Нет | Не вызывать репозитории из контроллеров |

Сводный отчёт: архитектура компонентов соответствует принципам SOLID и слоистой модели; технологический стек согласован с артефактами info (DataModel_Physical, OpenAPI_Spec).

---

# 8. Рекомендации по реализации

| Этап разработки | Компоненты | Рекомендации | Риски | Критерии готовности |
|-----------------|------------|--------------|-------|---------------------|
| Инфраструктура и Auth | Auth Controller, Auth Service, User Repository, интеграция SMS | Настроить JWT, хранение кодов, таймауты | Недоступность SMS | UC-001 выполняется по сценарию |
| Объявления и карта | Listings Controller/Service/Repository | Геопоиск по lat_min/max, lon_min/max; индексы по координатам | Производительность | UC-003, UC-004, UC-005 покрыты API |
| Чаты | Chat Controller | Чаты по rental_listing_id или task_listing_id; проверка верификации (BR-004) | — | UC-006 выполним |
| Сделки и платежи | Deals Controller/Service, интеграция ЮKassa | Депозит = заморозка; при complete — расчёт комиссии 10%, списание, выплата | Ошибки платёжного шлюза | UC-007, UC-008 проходят с депозитом и комиссией |
| CEO и профиль | CEO Dashboard Controller, User Controller | Агрегации только чтение; роль CEO для дашборда | — | UC-011, UC-014 доступны по правам |

Стратегия интеграции: сначала Auth и User, затем Listings и геопоиск, затем Chat и Deals с ЮKassa; в конце — CEO Dashboard и верификация/оферта (UC-002).

---

*Конец документа*
