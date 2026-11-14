# Чеклист деплоя Nadoo на nadoo.ru (REG.RU)

## A. Только лендинг (виртуальный хостинг или VPS)

- [ ] DNS: `A` `@` → IP сервера, `A` `www` → тот же IP
- [ ] SSL: Let's Encrypt в панели REG.RU или `certbot --nginx`
- [ ] Собрать архив: `landing/deploy/scripts/package-landing.ps1`
- [ ] Загрузить содержимое архива в корень сайта (`public_html` или `/var/www/nadoo/landing`)
- [ ] Проверить: `https://nadoo.ru/`, `https://nadoo.ru/legal/privacy.html`
- [ ] Проверить картинки в `/assets/`

### FTP (REG.RU shared)

```powershell
cd landing\deploy\scripts
copy deploy.env.example deploy.env
# заполнить FTP_HOST, FTP_USER, FTP_PASSWORD, FTP_REMOTE_DIR
.\deploy-ftp.ps1
```

### VPS

```powershell
cd landing\deploy\scripts
copy deploy.env.example deploy.env
# заполнить VPS_HOST, VPS_USER, VPS_LANDING_DIR
.\deploy-vps.ps1
```

---

## B. Лендинг + приложение (VPS REG.RU)

### Сервер

- [ ] VPS Ubuntu 22.04+, 4 GB RAM рекомендуется
- [ ] Docker + Docker Compose установлены
- [ ] Nginx установлен, конфиг: `landing/deploy/nginx/nadoo.ru.conf`
- [ ] Firewall: 80, 443, 22 (SSH)

### DNS

| Запись | Тип | Значение |
|--------|-----|----------|
| `@` | A | IP VPS / edge |
| `www` | A | тот же IP |
| `api` | A | тот же IP |
| `app` | A | тот же IP |

**SPF (обязательно, одна TXT на `@`, без второго `v=spf1` и без `include:_spf.hosting.reg.ru`):**

```text
v=spf1 a ip4:138.16.177.169 ~all
```

DKIM: TXT `nadoo._domainkey` — публичный ключ OpenDKIM с VPS (`/etc/opendkim/keys/nadoo.ru/nadoo.txt`).
DMARC: TXT `_dmarc` со значением `v=DMARC1; p=none; rua=mailto:noreply@nadoo.ru`.
Почту наружу отправляет Postfix на VPS (`SMTP_HOST=nadoo.ru`). Входящие MX можно оставить как есть.

### Переменные `.env` (infra)

Скопируйте `landing/deploy/.env.production.example` → `aidd_solve_help/7_Frontend/infra/.env`

| Переменная | Обязательно | Пример |
|------------|-------------|--------|
| `SPRING_PROFILES_ACTIVE` | да | `prod` |
| `JWT_SECRET` | да | случайная строка ≥32 байт |
| `SPRING_DATASOURCE_*` | да | PostgreSQL |
| `FRONTEND_URL` | да | `https://nadoo.ru` |
| `BASE_URL` | да | `https://api.nadoo.ru` |
| `CORS_ORIGINS` | да | `https://nadoo.ru,https://app.nadoo.ru` |
| `YUKASSA_*` | да для платежей | из кабинета ЮKassa |
| `SMS_*` | опционально (SMS отключён) | `AUTH_SMS_ENABLED=false` |
| `SMTP_*` | да для email-регистрации | Postfix VPS, `noreply@nadoo.ru`, `EMAIL_RELAY_URL=false` |
| `TWO_GIS_API_KEY` | рекомендуется | свой ключ 2GIS |

### Запуск Docker

```bash
cd /opt/nadoo/aidd_solve_help/7_Frontend/infra
# или с Windows одной командой:
# cd landing\deploy\scripts && .\setup-vps.ps1
docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --build
```

### ЮKassa

- [ ] Webhook: `POST https://api.nadoo.ru/v1/payments/yookassa/webhook`
- [ ] Тестовый платёж кошелька

### После деплоя

- [ ] `https://nadoo.ru` — лендинг
- [ ] `https://api.nadoo.ru/v1/actuator/health` — `UP`
- [ ] Email-релей: `curl -sf https://nadoo.ru/api/send-verification-email.php`
- [ ] Регистрация по email (код с noreply@nadoo.ru)
- [ ] Gmail / iCloud отклоняются с понятной ошибкой
- [ ] Юридические документы открываются
- [ ] Бэкап БД: `infra/scripts/backup-postgres.ps1`

---

## C. Оператор (152-ФЗ) — уже на лендинге

- [ ] Реквизиты ИП в футере актуальны
- [ ] Политика ПДн доступна по ссылке
- [ ] Уведомление Роскомнадзора (если требуется) — см. `legal/source/config.yaml`
