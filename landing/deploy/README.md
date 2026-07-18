# Деплой лендинга nadoo.ru

## Быстрый старт

### 1. Собрать архив

```powershell
cd landing\deploy\scripts
.\package-landing.ps1
```

Архив: `landing/deploy/dist/nadoo-landing-YYYYMMDD-HHmm.zip` (~13 МБ).

Содержимое: `index.html`, CSS/JS, `assets/`, `legal/` (без `scripts/` и `deploy/`).

### 2a. REG.RU — виртуальный хостинг (FTP)

1. В панели REG.RU создайте сайт `nadoo.ru`, включите SSL.
2. Скопируйте `deploy.env.example` → `deploy.env`, заполните FTP-данные из панели.
3. Запустите:

```powershell
.\deploy-ftp.ps1
```

Файлы попадут в `FTP_REMOTE_DIR` (обычно `/www/nadoo.ru` или `public_html`).

### 2c. VPS — API (backend + PostgreSQL)

1. `deploy.env`: `VPS_HOST=188.16.177.169`, `VPS_USER=root`
2. С вашего ПК (OpenSSH, пароль root из VDSina):

```powershell
cd landing\deploy\scripts
.\setup-vps.ps1
```

Bootstrap: Docker, nginx, SSL для `api.nadoo.ru`. Prod-env: `infra/.env.vps` (автогенерация).
Проверка: `https://api.nadoo.ru/v1/actuator/health`

Повторный деплoy без bootstrap: `.\setup-vps.ps1 -SkipBootstrap`

### 2b. VPS (SSH) — лендинг

1. Установите nginx, получите сертификат: `certbot --nginx -d nadoo.ru -d www.nadoo.ru`
2. Скопируйте `deploy.env.example` → `deploy.env`, укажите `VPS_HOST`, `VPS_USER`, `VPS_LANDING_DIR`.
3. Запустите:

```powershell
.\deploy-vps.ps1
```

Скрипт загрузит архив, распакует в `/var/www/nadoo/landing`, при необходимости обновит nginx.

Конфиг nginx: `nginx/nadoo.ru.conf`.

### 3. Проверка

- https://nadoo.ru/
- https://nadoo.ru/legal/privacy.html
- Картинки в `/assets/`

---

## Файлы

| Файл | Назначение |
|------|------------|
| `scripts/package-landing.ps1` | Сборка zip |
| `scripts/deploy-ftp.ps1` | Загрузка по FTP/FTPS |
| `scripts/setup-vps.ps1` | Bootstrap + деплой API на VPS |
| `scripts/deploy-stack-vps.ps1` | Только загрузка и Docker (без bootstrap) |
| `scripts/bootstrap-vps.sh` | Настройка сервера (Docker, nginx, certbot) |
| `nginx/api.nadoo.ru.conf` | Nginx для api.nadoo.ru |
| `deploy.env.example` | Шаблон учётных данных деплоя |
| `nginx/nadoo.ru.conf` | Nginx для лендинга (+ закомментированы app/api) |
| `.env.production.example` | Шаблон `.env` для полного стека (Docker) |
| `PRODUCTION_CHECKLIST.md` | Чеклист продакшена |

**Не коммитьте** `deploy.env` и `dist/*.zip`.
