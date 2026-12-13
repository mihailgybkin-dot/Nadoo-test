# Запуск стека (Docker)

## Локальный SonarQube Community Build

Из каталога `infra` запустите `docker compose --profile quality up -d sonarqube`.
Откройте [SonarQube](http://127.0.0.1:9000), когда
[`api/system/status`](http://127.0.0.1:9000/api/system/status) вернёт `UP`.
При первом входе задайте собственный пароль администратора.

Встроенная H2 подходит для локальной оценки. Данные хранятся в томе
`sonar_data`. Для остановки используйте `docker compose stop sonarqube`.
Запуск сервера сам по себе не анализирует исходный код.

### Размер файлов и отчёты SARIF

Для обоих проектов нужны Node.js и переменная окружения `SONAR_TOKEN`.
Из каталога `backend` выполните `mvn -Pquality verify sonar:sonar`,
из `frontend` после установки зависимостей — `npm run quality`.
В профиле Maven `quality` ошибки тестов не прерывают публикацию.

Скрипт `tools/file-size-quality.mjs` отмечает файлы с более чем 1000
непустыми строками. Порог задаётся константой `limit`. Для локального
отчёта без отправки запустите `node ../tools/file-size-quality.mjs`
из каталога соответствующего компонента.

* Backend — `backend/target/quality/file-size.sarif`.
* Frontend — `frontend/.sonar/quality/file-size.sarif`.

Скрипт преобразует собственный SARIF 2.1.0 в соседний `file-size.json`
для импорта в SonarQube как замечаний по поддерживаемости.
При повторном запуске оба файла обновляются.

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
