# Запуск стека (Docker)

## Целевое окружение для проверки UI

- Открывайте приложение по адресу **`http://localhost:3000`** (сервис `frontend`: nginx + статика Vite build, прокси **`/v1/`** → `backend:8080`).
- Для приёмочных проверок и отладки фич **не используйте** `http://localhost:5173` (Vite dev), если сценарий — именно продакшен-сборка в Docker (другой nginx, другие лимиты тела запроса, другой способ проксирования API).

## Поднять UI на 3000

Из каталога `infra`:

```bash
docker compose up -d
```

Порт **3000** задан в `docker-compose.yml` (`frontend: "3000:80"`).

## Бэкенд и БД

Миграции Liquibase применяются при старте `backend`. После добавления колонок (например `media_urls` для объявлений аренды) нужен пересобранный образ backend и доступная БД; старые объявления без фото в БД не получат превью, пока не будут созданы заново с изображением или не появится отдельный сценарий загрузки файлов.

Лимит тела запроса: в `frontend/nginx/nginx.conf` в блоке **`http`** задано **`client_max_body_size 0`** (без лимита для Docker/nginx 1.29+). В `default.conf` то же для `server` и `location /v1/`. На Tomcat — **`max-http-post-size: 128MB`**. После правок nginx **обязательно** `docker compose build --no-cache frontend` и `up`.

## После изменений кода фронта или nginx

Пересоберите образ и перезапустите:

```bash
docker compose build --no-cache frontend
docker compose up -d
```

При изменениях бэкенда:

```bash
docker compose build --no-cache backend
docker compose up -d
```

Или оба сервиса:

```bash
docker compose build --no-cache frontend backend
docker compose up -d
```

Пока контейнеры не пересобраны, в браузере на `:3000` может отображаться **старая** сборка.
