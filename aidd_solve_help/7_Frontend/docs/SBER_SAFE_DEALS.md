# Sber «Безопасные сделки» (номинальный счёт) — интеграция NADOO

## Схема

По умолчанию используется **Бенефициар—Заказчик** (`SBER_SCHEME=customer`):

- деньги на номинальном счёте принадлежат **заказчику / арендатору** до раскрытия;
- задания: после приёмки — выплата исполнителю (+ FEE площадки);
- аренда: залог возвращается арендатору; при дефектах — **частичное раскрытие** (штраф арендодателю + остаток арендатору).

Номинальный счёт **жёстко привязан** к схеме. Если банк открыл счёт под «Бенефициар—Исполнитель», выставьте `SBER_SCHEME=executor` (другие пути API: `/deals`, `/secure-deals/...`).

Документация Сбера:

- [Обзор сервиса](https://developers.sber.ru/docs/ru/sber-api/scenarios/transfers/nominal-accounts/overview)
- [Тестовый стенд](https://developers.sber.ru/docs/ru/sber-api/scenarios/transfers/nominal-accounts/instructions-for-ift)
- [Правила подписи](https://developers.sber.ru/docs/ru/sber-api/scenarios/transfers/nominal-accounts/signing-rules)

## Архитектура в коде

| Слой | Классы |
|------|--------|
| OAuth | `SberOAuthTokenService` |
| Подпись content | `SberContentSigner` (CryptoPro command или PKCS#12) |
| HTTP | `SberApiHttpClient` (Bearer, X-IBM-Client-Id, X-Rq-Uid, lock по beneficiary) |
| API | `SberNominalAccountClient` |
| Оркестрация | `EscrowPaymentService`, `SberNominalEscrowProvider` |
| Бенефициар | `BeneficiaryService`, `UserBeneficiary` (+ поля Приложения 2) |
| Штрафы залога | `DepositPenaltyService`, `deposit_penalty_claims` |
| Сверка | `SberEscrowReconciliationJob` |

Кошелёк платформы (`frozenBalanceRub`) остаётся **зеркалом** для UI; истина по деньгам на номинальном счёте — банк.

## Переменные окружения

См. также `docs/PRODUCTION_ENV.md`.

| Переменная | Назначение |
|------------|------------|
| `SBER_CLIENT_ID` / `SBER_CLIENT_SECRET` | OAuth приложения Sber API |
| `SBER_ACCESS_TOKEN` / `SBER_REFRESH_TOKEN` | Токены из кабинета СберБизнес (bootstrap) |
| `SBER_NOMINAL_ACCOUNT_ID` | ID номинального счёта после signup |
| `SBER_API_URL` | Тест: `https://iftfintech.testsbi.sberbank.ru:9443` |
| `SBER_TOKEN_URL` | OAuth token endpoint |
| `SBER_SCHEME` | `customer` (по умолчанию) или `executor` |
| `SBER_CERT_PATH` / `SBER_CERT_PASSWORD` | PKCS#12 (не коммитить `*.p12`) |
| `SBER_SIGN_COMMAND` | Рекомендуется CryptoPro: `cryptcp -sign -thumbprint {thumbprint} -detached {content}` |
| `SBER_CERT_THUMBPRINT` | Отпечаток для команды подписи |
| `SBER_IP_ACCOUNT_NUMBER` / `SBER_IP_BANK_BIC` | Р/с площадки для FEE |
| `ESCROW_STUB_ENABLED` | `true` только для dev без банка |

Секреты и `.p12` **не коммитить** (см. корневой `.gitignore`: `*.p12`, `*.pfx`).

## Подпись POST

1. Собрать объект `content` (включая `{}`).
2. Сериализовать в **minified JSON** (без пробелов/табов/переносов), UTF-8.
3. Сформировать **detached** подпись → **BASE64**.
4. Отправить body: `{ "content": {...}, "signature": "..." }`.

## Приложение 2 (бенефициар)

Собирается в UI:

- `/app/wallet/beneficiary` (основные поля + корр. счёт и наименование банка);
- после верификации уровня 2 — CTA на `/app/verification`.

Поля: email, БИК, корр. счёт, счёт бенефициара, наименование банка (+ ФИО, ИНН).

## Штрафы / частичный залог

API:

- `POST /v1/deals/{id}/deposit-claims` — арендодатель создаёт претензию;
- `POST /v1/deals/deposit-claims/{claimId}/accept` — арендатор согласен;
- `POST /v1/deals/deposit-claims/{claimId}/dispute` — арендатор оспаривает;
- `POST /v1/admin/deals/deposit-claims/{claimId}/resolve` — админ утверждает сумму или `reject=true`.

Логика: удержание `approved` арендодателю + возврат `deposit - approved` арендатору; вызов `executePartial` в Сбере.

## Чек-лист теста (IFT)

### Ограничения тестового стенда (ответ поддержки Сбера)

- Стенд **Безопасных сделок изолирован** от других тестовых стендов.
- **Сквозной сценарий** «эквайринг → номинальный счёт → видно в тестовом СберБизнес» **недоступен**.
- Движение средств по номинальному счёту **не отображается** в тестовом СберБизнес — это норма для IFT, не баг интеграции.
- На IFT **не ориентируйтесь** на `identify` после YooKassa и на баланс в кабинете банка.

### Роли в схеме Бенефициар—Заказчик (подтверждено поддержкой Сбера)

| Роль в NADOO | Роль в API Сбера | Кто регистрирует `/wallet/beneficiary` |
|--------------|------------------|----------------------------------------|
| Арендатор / заказчик задания | **Бенефициар** (владелец средств на ном. счёте) | Да — до оплаты сделки |
| Арендодатель / исполнитель | **Получатель выплаты** (payee в confirmstep) | Да — реквизиты для выплаты |
| Площадка NADOO | Комиссия FEE на р/с ИП | Отдельно в env |

На IFT при создании бенефициара (арендатор) баланс автопополняется до 1 000 000 ₽. Смарт-контракт создаётся **после** активации бенефициара-арендатора.

### Порядок теста на IFT

1. Выпустить/установить тестовый ГОСТ-сертификат, настроить `SBER_SIGN_COMMAND` или PKCS#12; держать туннель sign-agent.
2. Получить access/refresh в тестовом СберБизнес → env (токены переживают рестарт — таблица `sber_oauth_token`).
3. (Опционально) `signup` → сохранить `SBER_NOMINAL_ACCOUNT_ID`.
4. **Сначала** арендатор/заказчик регистрирует бенефициара в UI → `activated`; арендодатель/исполнитель — тоже (для выплат).
5. **Потом** создавать сделку и оплату (YooKassa; на IFT identify может не сработать — это норма).
6. Задание: публикация → заморозка → приёмка → settle.
7. Аренда: бронь → залог → возврат 100% / частичное удержание.
8. Успех на IFT: **HTTP 2xx** от API Сбера, `external_deal_id` в `deal_escrow`, логи `X-Rq-Uid` — не остаток в СберБизнес.

## Демо для Сбера → промышленный стенд

Подтверждено поддержкой (июль 2026): схема **Бенефициар—Заказчик** подходит для NADOO.

Инструкция ПРОМ: https://developers.sber.ru/docs/ru/sber-api/scenarios/transfers/nominal-accounts/instructions-for-prom

### Обязательный порядок

1. **Завершить тестирование на IFT** (автопополнение бенефициара; без ожидания денег в тестовом СберБизнес).
2. **Демо реализации** с командой продукта Сбера (пререквизит ПРОМ).
3. Открыть **боевой номинальный счёт** дистанционно через менеджера (заявка в инструкции ПРОМ).
4. Разблокировать промышленный стенд в СберБизнес → TLS → токены ПРОМ.
5. УКЭП/УНЭП для подписи POST → whitelist: подпись → `prom_teh_safe_pay@sberbank.ru` → доп. соглашение с менеджером.
6. `POST /nominal-account/signup` на ПРОМ (customer) → новый `SBER_NOMINAL_ACCOUNT_ID`.
7. В `infra/.env` на VPS переключить URL/токены на ПРОМ (`SBER_API_URL=https://fintech.sberbank.ru:9443` и т.д.).

Контакты: `supportdbo2@sberbank.ru` (IFT/поддержка), `prom_teh_safe_pay@sberbank.ru` (ПРОМ / подпись).
