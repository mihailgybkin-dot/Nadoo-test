# Чек-лист деплоя Sber Safe Deals на app.nadoo.ru

## Перед деплоем

1. Перенести `SBBAPI_*.p12` **вне git** на сервер (например `/etc/nadoo/certs/`).
   - Этот `.p12` из кабинета Sber API — **TLS client (mTLS)**, обычно **RSA**.
2. Подпись POST (ГОСТ УКЭП) — один из вариантов:
   - **A (ИП / неэкспортируемый Рутокен):** `tools/sber-sign-agent` на Windows + reverse-SSH,
     `SBER_SIGN_URL=http://host.docker.internal:18080/sign`, `SBER_SIGN_SECRET=...`
   - **B:** CryptoPro `cryptcp` на сервере (`SBER_SIGN_COMMAND`) + экспортируемый ГОСТ
   - **C:** ГОСТ PKCS#12 на сервере (если УЦ разрешил экспорт)
3. Установить **сертификаты Минцифры** (Russian Trusted Root/Sub) в truststore JVM / рядом с `/certs/`.
4. Заполнить секреты на VPS (не в репозитории):
   - `SBER_CLIENT_ID`, `SBER_CLIENT_SECRET` (IFT: `26690`)
   - `SBER_ACCESS_TOKEN`, `SBER_REFRESH_TOKEN`
   - `SBER_NOMINAL_ACCOUNT_ID`
   - `SBER_CERT_PATH`, `SBER_CERT_PASSWORD` (TLS `.p12`)
   - `SBER_SIGN_URL` + `SBER_SIGN_SECRET` **или** `SBER_SIGN_COMMAND` + thumbprint
   - `SBER_SCHEME=customer`
   - `ESCROW_STUB_ENABLED=false`
   - IFT URLs: `https://iftfintech.testsbi.sberbank.ru:9443`
5. ЮKassa настроена для приёма платежей на номинальный счёт (договор эквайринга).

## Деплой

```powershell
cd aidd_solve_help/7_Frontend/infra
docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --build
```

## Подпись с Рутокена на ПК

```powershell
cd aidd_solve_help\7_Frontend\tools\sber-sign-agent
$env:SBER_SIGN_SECRET="ваш-секрет"
.\Start-SberSignAgent.ps1
# второе окно:
.\Open-SberSignTunnel.ps1
```

## После деплоя — проверка на app.nadoo.ru

1. `GET https://api.nadoo.ru/v1/escrow/status` — `sber_api_configured=true`, `sber_signing_configured=true`.
2. Логи: `Sber SSLContext ready (mTLS=true)` — канал к IFT ок.
3. Верификация → «Сведения бенефициара» → `/app/wallet/beneficiary`.
4. Задание: создать → заморозка → принять → выплата.
5. Аренда: залог → возврат / претензия → частичное удержание.
6. В логах backend искать `X-Rq-Uid` / `signed via HTTP agent`.

## Документация

- `docs/SBER_SAFE_DEALS.md`
- `docs/PRODUCTION_ENV.md`
- `tools/sber-sign-agent/README.md`
- `landing/legal/deposit.html`
