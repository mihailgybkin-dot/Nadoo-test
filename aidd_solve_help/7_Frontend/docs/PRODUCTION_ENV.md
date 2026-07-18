# NADOO — production: переменные окружения и подключение сервисов

## Обязательные (production)

| Переменная | Описание |
|------------|----------|
| `SPRING_PROFILES_ACTIVE` | `prod` |
| `JWT_SECRET` | Секрет JWT, ≥32 байт (256 бит) |
| `SPRING_DATASOURCE_URL` | `jdbc:postgresql://HOST:5432/platform` |
| `SPRING_DATASOURCE_USERNAME` | Пользователь БД |
| `SPRING_DATASOURCE_PASSWORD` | Пароль БД |
| `CORS_ORIGINS` | Разрешённые origin (через запятую), напр. `https://nadoo.ru,https://app.nadoo.ru` |
| `FRONTEND_URL` | URL фронта для OAuth redirect, напр. `https://nadoo.ru` |
| `BASE_URL` | Публичный URL API, напр. `https://api.nadoo.ru` |

## ЮKassa (подключить самостоятельно)

1. Заполните в `.env` / секретах деплоя:
   - `YUKASSA_SHOP_ID`
   - `YUKASSA_SECRET_KEY`
   - `YUKASSA_WEBHOOK_SECRET`
2. В кабинете ЮKassa зарегистрируйте webhook: `POST https://<API>/v1/payments/yookassa/webhook`
3. Убедитесь, что `app.payment.stub-enabled=false` (в prod по умолчанию)
4. Проверьте пополнение кошелька и подписку через UI

## Сбер «Безопасные сделки» (номинальный счёт)

Подробно: [`docs/SBER_SAFE_DEALS.md`](./SBER_SAFE_DEALS.md).

| Переменная | Описание |
|------------|----------|
| `ESCROW_ENABLED` | `true` |
| `ESCROW_PROVIDER` | `sber` |
| `ESCROW_STUB_ENABLED` | `false` в prod |
| `SBER_SCHEME` | `customer` (Бенефициар—Заказчик) или `executor` |
| `SBER_API_URL` | Пром: `https://fintech.sberbank.ru:9443` |
| `SBER_TOKEN_URL` | OAuth token URL стенда |
| `SBER_CLIENT_ID` / `SBER_CLIENT_SECRET` | Из кабинета Sber API |
| `SBER_ACCESS_TOKEN` / `SBER_REFRESH_TOKEN` | Токены СберБизнес |
| `SBER_NOMINAL_ACCOUNT_ID` | ID номинального счёта |
| `SBER_IP_ACCOUNT_NUMBER` / `SBER_IP_BANK_BIC` | Р/с площадки для FEE |
| `SBER_CERT_PATH` / `SBER_CERT_PASSWORD` | PKCS#12 (вне репозитория) |
| `SBER_SIGN_COMMAND` | CryptoPro detached sign (рекомендуется для ГОСТ) |
| `SBER_CERT_THUMBPRINT` | Отпечаток сертификата |

Webhook (если банк шлёт колбэки): `POST https://<API>/v1/payments/sber-escrow-webhook`

## SMS (временно отключена регистрация по телефону)

- `AUTH_SMS_ENABLED=false` — старые эндпоинты `/auth/register-request` и `/auth/login-request` возвращают 503
- Чтобы вернуть SMS: `AUTH_SMS_ENABLED=true` и `SMS_ENABLED=true` + ключи SMS.ru

## Email / регистрация (обязательно в prod)

Регистрация и вход — по email с кодом из письма от **noreply@nadoo.ru**.

1. **HTTPS-релей на REG.RU** (рекомендуется на VPS с заблокированным SMTP):
   - `EMAIL_RELAY_URL=https://nadoo.ru/api/send-verification-email.php`
   - `EMAIL_RELAY_SECRET` — тот же секрет, что в `email-config.php` на хостинге
   - Деплой релея: `landing/deploy/scripts/deploy-email-relay.ps1`
   - Проверка: `landing/deploy/scripts/test-email-relay.ps1`
2. Запасной вариант — прямой SMTP (`SMTP_HOST`, `SMTP_USER`, `SMTP_PASSWORD`, `SMTP_FROM=noreply@nadoo.ru`)
3. В dev — `StubEmailSender`, код в ответе API при `app.dev.expose-codes=true` (`dev_code`)
4. Запрещены домены Gmail и Apple (iCloud) при регистрации

## Наблюдаемость (опционально)

| Переменная | Описание |
|------------|----------|
| `VITE_SENTRY_DSN` | Sentry DSN для фронта |
| `VITE_ANALYTICS_PROVIDER` | `appmetrica` / `firebase` |
| `VITE_ANALYTICS_KEY` | Ключ аналитики |

## Мобильное приложение (Capacitor)

| Переменная | Описание |
|------------|----------|
| `VITE_API_BASE_URL` | `https://api.<домен>` при production-сборке APK/IPA |
| FCM / APNs | Настроить в Firebase / Apple Developer, добавить конфиги в Android/iOS |

Dev-сборка: `capacitor.config.dev.json`, `scripts/ensure-capacitor-api-url.ps1`

## Docker

```bash
cd infra
cp .env.example .env   # заполнить секреты
docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --build
```

## Бэкапы

```powershell
cd infra/scripts
.\backup-postgres.ps1
```

Восстановление: `psql ... -f backups/nadoo_platform_YYYYMMDD.sql`

Uploads: volume `uploads_data` — для prod рекомендуется S3/MinIO с приватным доступом (путь `UPLOAD_DIR`).

## Мониторинг

- Health: `GET /v1/actuator/health`
- Prometheus (prod): `GET /v1/actuator/prometheus`

## 2GIS

Демо-ключ оставлен по умолчанию; замените `TWO_GIS_API_KEY` / `VITE_2GIS_MAPS_API_KEY` при переходе на платный тариф.
