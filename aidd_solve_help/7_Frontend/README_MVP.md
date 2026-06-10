# MVP — Платформа аренды и handyman-заданий

Монорепо: frontend (React + Vite), backend (Java 17 + Spring Boot 3), infra (Docker Compose).

## Структура

- **frontend/** — SPA на React 18, TypeScript, Vite. Маршруты по ISD: `/app`, `/app/auth/*`, `/app/map`, `/app/chats`, `/app/deals`, `/app/profile`, `/app/ceo/dashboard`, `/app/child-tasks` и др.
- **backend/** — REST API по OpenAPI (консолидация). Контекст `/v1`. JWT-аутентификация, PostgreSQL, Liquibase.
- **infra/** — `docker-compose.yml`: Postgres, Keycloak, backend, frontend.

## Запуск (инфраструктура)

Из корня `7_Frontend`:

```bash
cd infra
docker compose up -d
```

Переменные окружения (опционально): `POSTGRES_USER`, `POSTGRES_PASSWORD`, `POSTGRES_DB`, `CORS_ORIGINS`, `JWT_SECRET`, `KEYCLOAK_ISSUER_URI`, `VITE_API_BASE_URL`.

- Frontend: http://localhost:3000 (nginx проксирует `/v1/` на backend).
- Backend API: http://localhost:8080/v1/
- Postgres: localhost:5432
- Keycloak: http://localhost:8180

## Локальная разработка

### Backend

Требуется Java 17 и Maven. PostgreSQL должен быть запущен (например через `docker compose up -d postgres` из infra).

```bash
cd backend
# Установить DB_URL или в application.yml: jdbc:postgresql://localhost:5432/platform
mvn spring-boot:run
```

API будет доступен на http://localhost:8080/v1/

### Frontend

```bash
cd frontend
npm install
npm run dev
```

Откройте http://localhost:5173. Прокси в `vite.config.ts` направляет `/v1` на backend.

## Use cases (UC_001–UC_014)

- UC_001: Регистрация по телефону — POST /auth/register-request, POST /auth/register-confirm.
- UC_002: Верификация и оферта — POST /verification/submit, GET /offers/current, POST /offers/sign.
- UC_003/004: Публикация объявлений — POST /rental-listings, POST /task-listings (требуется подписанная оферта).
- UC_005: Карта и объявления — GET /rental-listings, GET /task-listings (bbox: lat_min, lat_max, lon_min, lon_max).
- UC_006: Чат — POST /chats (rental_listing_id или task_listing_id), GET/POST /chats/{id}/messages.
- UC_007/008: Сделки — POST /deals, GET /deals, /deals/{id}/deposit, /deals/{id}/complete и др.
- UC_009: Задание для ребёнка — POST /child-tasks, POST /child-tasks/{id}/response, POST /child-tasks/{id}/confirm.
- UC_010: Принудительное завершение — POST /deals/{id}/force-complete.
- UC_011: Дашборд CEO — GET /ceo/dashboard.
- UC_012: Договор и фото — GET /deals/{id}/contract-draft, PUT /deals/{id}/contract, POST /deals/{id}/damage-photos.
- UC_013: Уведомления — GET/PUT /users/me/notification-settings.
- UC_014: Профиль — GET/PATCH /users/me, GET /users/me/rental-listings, GET /users/me/task-listings.

Коммиты в репозиторий не создаются без явного запроса. После изменений рекомендуется запускать линтеры (frontend: `npm run lint`, backend: по конфигурации Maven/Checkstyle).
