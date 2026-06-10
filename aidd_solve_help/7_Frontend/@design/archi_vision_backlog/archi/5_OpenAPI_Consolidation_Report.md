# Отчёт по OpenAPI 3.0 спецификации

## 1. Краткий анализ артефактов

Использованы артефакты: Use_Case_Registry (info/9_), Use_Cases_Document (result/), Business_Rules_Catalog (info/2_), Ubiquitous_Language (info/1_), ERD и Domain Model (info/3_, 6_), C4 (info/5_), Sequence_Diagrams (result/). Из них извлечены сущности (Пользователь, Объявление аренды/задания, Сделка, Депозит, Транзакция, Чат сделки), сценарии (UC-001 – UC-011, UC-014) и бизнес-правила (BR-001 – BR-005). Спецификация покрывает регистрацию по телефону, верификацию/оферту, объявления с геопоиском, чат, сделки с депозитом и комиссией 10%, дашборд CEO.

---

## 2. Расположение спецификации

Полная OpenAPI 3.0 спецификация в формате YAML: **result/OpenAPI_Spec.yaml**.

---

## 3. Валидационный отчёт

| Требование | Статус |
|------------|--------|
| Секции openapi, info, servers, paths, components, security, tags | Реализовано |
| info: title, description, version, contact, license | Реализовано |
| servers: dev, test, production | Реализовано |
| Endpoints по UC: регистрация (UC-001), верификация/оферта (UC-002), объявления (UC-003, UC-004), карта (UC-005), чат (UC-006), сделки (UC-007, UC-008), личный кабинет (UC-014), дашборд CEO (UC-011) | Покрыто |
| Схемы: User, RentalListing, TaskListing, DealChat, ChatMessage, Deal, RegisterRequest, Error | Реализовано |
| Ответы 200/201, 400, 401, 403, 404, 500 | Реализовано |
| securitySchemes: Bearer JWT | Реализовано |
| Терминология из UL (Платформа, Сделка, Оферта, Комиссия платформы, Депозит) | В описаниях |
| BR-001 (оферта), BR-002 (сделки через платформу), BR-003 (комиссия 10%), BR-004 (чат для верифицированных), BR-005 (телефон) | Отражено в описаниях и тегах |
| Валидация в Swagger Editor | Рекомендуется выполнить вручную |

---

## 4. Матрица трассируемости

| Endpoint | Use Case | Доменная сущность |
|----------|----------|-------------------|
| POST /auth/register-request, POST /auth/register-confirm | UC-001 | Пользователь |
| (Верификация/оферта — отдельный контур, можно добавить POST /verification, POST /offers/sign) | UC-002 | Пользователь, Оферта |
| POST /rental-listings, GET /rental-listings, GET /rental-listings/{id} | UC-003, UC-005 | Объявление аренды |
| POST /task-listings, GET /task-listings, GET /task-listings/{id} | UC-004, UC-005 | Объявление задания |
| POST /chats, GET/POST /chats/{id}/messages | UC-006 | Чат сделки, Сообщение чата |
| POST /deals, POST /deals/{id}/deposit, POST /deals/{id}/complete | UC-007, UC-008 | Сделка, Депозит, Транзакция |
| GET /users/me | UC-014 | Пользователь, Личный кабинет |
| GET /ceo/dashboard | UC-011 | Дашборд CEO (агрегаты по Пользователь, Сделка, Транзакция) |

---

## 5. Рекомендации по дальнейшему развитию API

- **Верификация и оферта (UC-002):** Добавить `POST /verification/submit` (загрузка документа), `GET /offers/current`, `POST /offers/sign` для явного отражения BR-001 и BR-004.
- **Договор аренды (UC-007):** Добавить `GET /deals/{id}/contract-draft`, `PUT /deals/{id}/contract` (подписи арендатора/арендодателя).
- **Задание для ребёнка (UC-009):** Добавить ресурсы `POST /child-tasks`, `PUT /child-tasks/{id}/complete`, `POST /child-tasks/{id}/confirm` с учётом исключения по оферте (BR-001).
- **Принудительное завершение (UC-010):** Добавить `POST /deals/{id}/force-complete` с ролевым доступом (поддержка/платформа).
- **Версионирование:** Сохранять формат `/v1` и при несовместимых изменениях вводить `/v2`.
- **Пагинация и фильтры:** Для GET /rental-listings и GET /task-listings добавить параметры limit, offset и при необходимости фильтры по цене/сумме.
- **Валидация:** Прогнать OpenAPI_Spec.yaml в Swagger Editor и исправить предупреждения; при необходимости вынести общие схемы ошибок в components/responses.

---

**Конец документа**
