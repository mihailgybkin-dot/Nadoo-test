# Nadoo — статус проверок безопасности

13 декабря 2026 года

**Статический анализ и анализ зависимостей выполнены по каталогу
`aidd_solve_help/7_Frontend`.** Semgrep вернул 16 срабатываний
(3 уровня `ERROR`, 13 уровня `WARNING`), SCA-инструменты — уязвимости
в 24 Maven-пакетах backend и в 6 npm-пакетах frontend, а также
в корневом `package-lock.json` Capacitor-оболочки.
По этому отчёту нельзя установить число подтверждённых уязвимостей
или сделать вывод о безопасности всего проекта: срабатывания требуют
ручной проверки, а динамическое тестирование не проводилось.

| Проверка | Область | Статус |
| --- | --- | --- |
| SAST | Backend, включая Java и Dockerfile | Срабатывания получены, см. раздел Semgrep |
| SAST | TypeScript и JavaScript во frontend | [Отчёт получен](semgrep/frontend.json), 16 срабатываний |
| SCA | Зависимости Maven в backend | [Отчёт Trivy получен](sca/trivy-backend.json) |
| SCA | Зависимости npm во frontend | [Отчёт Trivy](sca/trivy-frontend.json) и [npm audit](sca/npm-audit-frontend.json) |
| Публикация | SonarQube, проект `nadoo-security-gate` | 149 уязвимостей загружены из SARIF |

## Методика и охват

### Semgrep

Semgrep 1.189.0, движок OSS, метрики отключены. Набор правил:
`p/typescript`, `p/javascript`, `p/react`, `p/owasp-top-ten`, `p/secrets`
и локальный `aidd_solve_help/7_Frontend/semgrep.yml`.
Исключения — `.semgrepignore` проекта (node_modules, dist, target,
сборочные каталоги Android/iOS).

Просканировано 1558 путей: 982 в `frontend` (239 файлов TS/TSX/JS),
354 в `backend` (255 Java), 34 в `android`, 30 в `legal`.
Записи `errors` в JSON — 17: 15 синтаксических ошибок в OpenAPI/YAML
в `@design` (не исходный код), по одному частичному разбору
`android/gradlew` и `frontend/Dockerfile` (многострочные `ARG ...=\n`).

Отдельно: в `time.fixpoint_timeouts` зафиксировано 116 прерываний
анализа потока данных по таймауту на 60 файлах (33 backend, 27 frontend).
Часть правил в этих файлах могла не отработать полностью, поэтому
отсутствие срабатывания в перечисленных файлах не доказывает
отсутствия дефекта.

### SCA

Trivy 0.77.0, сканер `vuln`, режим `fs`.
Цели: `backend/pom.xml`, `frontend/package-lock.json`,
корневой `package-lock.json` (Capacitor-оболочка).
Дополнительно выполнен `npm audit` для `frontend` и корня.

Trivy и `npm audit` считают по-разному: `npm audit` включает
dev-зависимости и перечисляет advisories, Trivy — пакеты, версии
и исправленные версии. Расхождения в числах ниже объясняются этим,
а не разными состояниями lock-файлов.

Maven-сборка локально не запускалась (в окружении нет `mvn`);
версии взяты из `pom.xml` через парсер Trivy.

## Результаты Semgrep

Уровень `ERROR` относится к замечанию правила, а не к сбою сканера.
Номера строк соответствуют проверенной версии исходников,
ревизия Git в отчёте не зафиксирована.

### ERROR

| Место | Правило | Содержание | CWE | Уверенность |
| --- | --- | --- | --- | --- |
| `frontend/Dockerfile:33` | missing-user | В финальном образе nginx нет `USER`; процесс может работать от root. Фактические права не проверялись | CWE-250 | MEDIUM |
| `backend/Dockerfile:28` | missing-user-entrypoint | `ENTRYPOINT` запускает JVM без указания непривилегированного пользователя | CWE-269 | MEDIUM |
| `legal/source/extract_docx_texts.py:19` | use-defused-xml-parse | `xml.etree.ElementTree` разбирает `word/document.xml`. Скрипт локальный, входные файлы не из сети | CWE-611 | MEDIUM |

### WARNING

| Место | Правило | Содержание | CWE | Уверенность |
| --- | --- | --- | --- | --- |
| `.github/workflows/ci.yml:16, 17, 31, 32, 43, 44, 55` | github-actions-mutable-action-tag | Actions подключены по плавающему тегу (`@v4`, `@v5`), а не по SHA | CWE-1357, CWE-353 | HIGH |
| `frontend/nginx/default.conf:49` | possible-nginx-h2c-smuggling | Проксирование `Upgrade`/`Connection` в `/v1/rooms` допускает h2c-upgrade | CWE-444 | MEDIUM |
| `frontend/nginx/default.conf:52, 67` | request-host-used | `proxy_set_header Host $host` передаёт значение заголовка от клиента | CWE-290 | MEDIUM |
| `android/app/src/main/AndroidManifest.xml:21` | exported_activity | `MainActivity` с `exported="true"` — это launcher-активность, экспорт ожидаем | CWE-926 | MEDIUM |
| `backend/.../paygine/PaygineHttps.java:84` | unencrypted-socket | `new Socket()` используется как транспорт; TLS накладывается выше (строка 90) | CWE-319 | HIGH |
| `backend/.../sber/SberSslContextFactory.java:56` | weak-ssl-context | `SSLContext.getInstance("TLS")` без явной версии протокола | CWE-326 | HIGH |

Замечания по `PaygineHttps` и `SberSslContextFactory` перенесены
из предыдущей версии отчёта; в текущем прогоне они воспроизвелись
с теми же строками. Ручная проверка подтверждает, что в
`PaygineHttps` сокет оборачивается в `SSLSocket` с
`setEndpointIdentificationAlgorithm("HTTPS")` (строки 90–95),
то есть правило указывает на промежуточный объект, а не на
передачу данных открытым текстом. По `SberSslContextFactory`
фактическая версия согласованного протокола по отчёту не определяется.

## Результаты SCA

### Backend, Maven

Trivy по `backend/pom.xml`: 110 записей, 24 пакета, 109 уникальных CVE.
Распределение: `CRITICAL` — 13, `HIGH` — 40, `MEDIUM` — 43, `LOW` — 14.
Записей без доступной исправленной версии — 0.

| Пакет | Версия | Записей | Примечание |
| --- | --- | --- | --- |
| `org.apache.tomcat.embed:tomcat-embed-core` | 10.1.20 | 38 | Подтягивается через Spring Boot 3.2.5; в CRITICAL — CVE-2025-24813 (частичный PUT) |
| `org.springframework:spring-webmvc` | 6.1.6 | 15 | В CRITICAL — CVE-2026-47884 (RCE в `XsltView`) и path traversal CVE-2024-38816/38819 |
| `com.fasterxml.jackson.core:jackson-databind` | 2.15.4 | 12 | В HIGH — CVE-2026-54512/54513 (обход `PolymorphicTypeValidator`) |
| `ch.qos.logback:logback-core` | 1.4.14 | 6 | — |
| `org.bouncycastle:bcprov-jdk18on` | 1.78.1 | 5 | Задан явно в `pom.xml`; в CRITICAL — CVE-2025-14813, CVE-2026-8763 |
| `org.springframework.security:spring-security-web` | 6.2.4 | 3 | В CRITICAL — CVE-2024-38821 (обход авторизации для статики) |

Остальные пакеты: `spring-web`, `spring-expression`, `spring-core`,
`spring-context`, `spring-websocket`, `spring-data-commons`,
`spring-security-core`, `spring-security-crypto`, `spring-boot`,
`spring-boot-starter-actuator`, `log4j-api`, `postgresql`,
`nimbus-jose-jwt`, `commons-lang3`, `json-smart`, `micrometer-core`,
`bcpkix-jdk18on`. Крупная часть исправляется обновлением
родительского `spring-boot-starter-parent` (сейчас 3.2.5)
и версии BouncyCastle.

### Frontend, npm

Trivy по `frontend/package-lock.json`: 12 записей, 6 пакетов,
11 уникальных CVE. Распределение: `CRITICAL` — 1, `HIGH` — 3, `MEDIUM` — 8.

| Пакет | Версия | Severity | Исправлено в | CVE |
| --- | --- | --- | --- | --- |
| `cross-spawn` | 7.0.6 | CRITICAL | 7.1.1 | CVE-2026-137199 (инъекция команд в Windows) |
| `cross-spawn` | 7.0.6 | HIGH | 7.1.0 | CVE-2026-137198 (инъекция аргументов) |
| `react-router` | 6.30.3 | HIGH | 7.18.3 | CVE-2026-139998 (ReDoS при сопоставлении маршрутов) |
| `react-router` | 6.30.3 | MEDIUM | 6.30.4 / 7.14.1 | CVE-2026-40181 (open redirect) |
| `react-router` | 6.30.3 | MEDIUM | 7.18.0 | CVE-2026-53666, CVE-2026-53669 |
| `react-router-dom` | 6.30.3 | MEDIUM | 6.30.6 | CVE-2026-53668 (XSS через open redirect) |
| `@remix-run/router` | 1.23.2 | MEDIUM | 1.23.3 | CVE-2026-40181 |
| `uuid` | 9.0.1 | MEDIUM | 11.1.1 | CVE-2026-41907 |
| `fflate` | 0.6.10 | MEDIUM | 0.6.11 | CVE-2026-45820 |

`npm audit` для `frontend` показывает 30 записей
(`critical` 1, `high` 10, `moderate` 16, `low` 3), включая
dev-зависимости: `vite` 5.4.21, `postcss` 8.5.8,
`typescript-eslint`, `@sonar/scan`, `@react-three/drei`.
`cross-spawn` и `react-router` присутствуют в обоих отчётах.
Прямые зависимости с замечаниями: `react-router-dom`,
`postcss`, `vite`, `typescript-eslint`, `@react-three/drei`,
`@sonar/scan`.

### Корневой lock-файл Capacitor-оболочки

Trivy по `aidd_solve_help/7_Frontend/package-lock.json`: 2 записи,
обе `CRITICAL` — `@capacitor/android` и `@capacitor/ios` 6.2.1,
CVE-2026-103922 (загрузка удалённого контента в origin приложения
через внутренний HTTP-прокси). Исправлено в 6.2.2 и старше
в пределах мажорных версий 7.x/8.x.
`npm audit` по тому же каталогу: 10 записей
(`critical` 4, `high` 3, `moderate` 3), включая `tar`, `@capacitor/cli`,
`@xmldom/xmldom`, `brace-expansion`, `cross-spawn`.

## Публикация в SonarQube

Результаты опубликованы в локальном SonarQube
(http://127.0.0.1:9000, версия 26.12.0) как отдельный проект
[nadoo-security-gate](http://127.0.0.1:9000/dashboard?id=nadoo-security-gate).
Проекты `nadoo-backend` и `nadoo-frontend` не изменялись: в них
остаЁтся только штатный анализ поддерживаемости и надёжности.

Загружено 149 уязвимостей. Источник каждой виден в правиле:
`external_Trivy:*` — 124, `external_Semgrep OSS:*` — 6,
штатные правила SonarQube (`javascript:*`, `java:*`, `docker:*`,
`typescript:*`) — 19.
Итоговые счётчики проекта: `vulnerabilities` — 149, `bugs` — 33,
`code_smells` — 104, 667 файлов.

Все 124 записи Trivy и 6 записей Semgrep сопоставились с файлами
и были приняты импортёром.

Распределение уязвимостей по компонентам:
`backend/pom.xml` — 110, `frontend/package-lock.json` — 12,
корневой `package-lock.json` — 2, `frontend/Dockerfile` — 4,
`android/.../AndroidManifest.xml` — 2, прочие файлы — 19.
В сумму входят 19 находок штатных анализаторов SonarQube,
поэтому она не совпадает с 130 внешними записями напрямую один к одному.

Важно: в SonarQube Community Build нет штатного SCA.
Поэтому результаты Trivy и `npm audit` доставлены как внешние SARIF.
SonarQube не пересчитывает эти данные и не подтверждает их —
это витрина, а не независимая проверка.
Внешние замечания привязаны к началу файла (`pom.xml`, `package-lock.json`),
поскольку Trivy не указывает строку уязвимой зависимости.

## Источники и полнота

### Semgrep

- [semgrep/frontend.json](semgrep/frontend.json) — 16 срабатываний.
  SHA-256 — `027EDEF38579A88F80FE2168B42F2D31AC5C97B1A5DBD96F80B1BBF02C8E56F4`.
- [semgrep/frontend.sarif](semgrep/frontend.sarif) — 1 255 568 байт.
  SHA-256 — `9974F9F31E9F808D284DA0D3C8150D60CB04C87BC390E796B5D14652501DCC18`.
- [semgrep/backend.json](semgrep/backend.json) — предыдущий прогон по backend.
  SHA-256 — `6E9C4288CD1D0C7A8DD558575BB45B0508E1F1DC66A791FBAF9F0A2FB957B89B`.
- `semgrep/backend.sarif` — 0 байт, результатов не содержит.

### SCA

- [sca/trivy-backend.json](sca/trivy-backend.json) — 110 записей.
  SHA-256 — `B61FDFFB60822F3C6F342244A098DEF57A15E5D4027351B71684DB44E26BF609`.
- [sca/trivy-frontend.json](sca/trivy-frontend.json) — 12 записей.
  SHA-256 — `E311ED96D1923D06275D60521F9D52A4795154BF951596F3C5DBDDC52F72FA8C`.
- [sca/trivy-root-lockfile.json](sca/trivy-root-lockfile.json) — 2 записи.
  SHA-256 — `EBC3D806E6C8CE9C77CBE8108E561FE56E162AE6C42774202C03AC57A67686B5`.
- [sca/npm-audit-frontend.json](sca/npm-audit-frontend.json) — 30 записей.
  SHA-256 — `207F6F4120471DEBF6527D37ABD67B1F3EEB398E5B5E4A232CA9435EA2B2C386`.
- [sca/npm-audit-root.json](sca/npm-audit-root.json) — 10 записей.
  SHA-256 — `885D593CDC56B8B3BDFAFC9FA71F6E007F4829CD3E65428334191DD7E43F706A`.

Уровни и уверенность взяты из JSON. Это не оценки CVSS.
SCA-записи описывают метаданные уязвимостей, а не подтверждённую
эксплуатируемость в этом приложении: часть пакетов (dev-зависимости,
средства сборки) в production-артефакт не попадает.
При повторных запусках отчёты перезаписываются, поэтому указанные
хэши относятся именно к этой ревизии отчёта.

### Пакеты, опубликованные в SonarQube

- [sonar/sast-all.sarif](sonar/sast-all.sarif) — 6 записей SAST
  после фильтрации по индексируемым файлам.
  SHA-256 — `6FA47BCACF411D7F240D48896AD193EB6184283406B537D2D9C73E52B7910653`.
- [sonar/sca-all.sarif](sonar/sca-all.sarif) — 124 записи SCA
  (`backend/pom.xml`, `frontend/package-lock.json`, корневой `package-lock.json`).
  SHA-256 — `A08479B3A20A2822281AFE0E688FC37AB5FFBA20D6A95EB1129C0016E2AA956B`.

## Как интерпретировать существующие отчёты

В проектах [backend](http://127.0.0.1:9000/dashboard?id=nadoo-backend)
и [frontend](http://127.0.0.1:9000/dashboard?id=nadoo-frontend) SonarQube
применялись правила поддерживаемости и надёжности. Нулевой счётчик
Security не подтверждает отсутствие уязвимостей.

Все 19 ранее импортированных в SonarQube замечаний из SARIF касаются размера файлов
(7 в backend и 12 во frontend). Они не являются результатами SAST или SCA.
Успешное прохождение 15 отдельных регрессионных тестов подтверждает только
проверенные сценарии расчётов, разбора ответов и длительности аренды.
