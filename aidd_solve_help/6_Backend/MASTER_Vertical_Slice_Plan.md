# MASTER Vertical Slice — План генерации

## Метаданные

| Параметр | Значение |
|----------|----------|
| Проект | Платформа аренды и handyman-заданий |
| Этап | 3_Vertical_Design |
| Дата | 15.03.2026 |
| Источник | master.txt, Use_Case_Registry (info/9_) |

---

## 1. Порядок выполнения

Для этапа 3_Vertical_Design создаются артефакты **для каждой функции** из Use_Case_Registry по одному полному вертикальному циклу. Работа ведётся **по одной функции за раз**.

---

## 2. Структура результата

- В **result/3VERTICAL/** для каждой функции создана своя папка: **UC_XXX_Краткое_название**.
- Внутри папки одной функции — один полный набор вертикальных артефактов (Use Case, Sequence Diagrams, Data Model, OpenAPI для данной функции).
- Артефакты другой функции в эту папку не помещаются.

### Созданные папки (по реестру)

| № | Папка | UC_ID | Название функции |
|---|-------|-------|------------------|
| 1 | UC_001_Registration | UC_001 | Регистрация по телефону |
| 2 | UC_002_Verification | UC_002 | Верификация и оферта |
| 3 | UC_003_Publish_Rent | UC_003 | Публикация объявления аренды |
| 4 | UC_004_Publish_Task | UC_004 | Публикация объявления задания |
| 5 | UC_005_Map_Listings | UC_005 | Просмотр карты и объявлений |
| 6 | UC_006_Chat | UC_006 | Общение в чате по объявлению |
| 7 | UC_007_Rent_Deal | UC_007 | Оформление аренды |
| 8 | UC_008_Task_Execution | UC_008 | Выполнение задания |
| 9 | UC_009_Child_Task | UC_009 | Задание для ребёнка |
| 10 | UC_010_Force_Complete | UC_010 | Принудительное/офлайн завершение |
| 11 | UC_011_CEO_Dashboard | UC_011 | Дашборд CEO |
| 12 | UC_012_Photo_Contract | UC_012 | Фото повреждений и договор аренды |
| 13 | UC_013_Notifications | UC_013 | Уведомления |
| 14 | UC_014_Profile | UC_014 | Личный кабинет |
| 15 | UC_015_Wallets | UC_015 | Кошельки (2-я очередь) |

---

## 3. Общие артефакты (системный уровень)

На системном уровне в **result/** размещены:

| Артефакт | Файл/папка | Описание |
|----------|------------|----------|
| Use Cases Document | result/Use_Cases_Document.md | Детальные сценарии по реестру UC |
| Sequence Diagrams | result/Sequence_Diagrams.md | Диаграммы последовательности ключевых потоков |
| Data Model | result/DataModel_Physical.md | Физическая модель данных (ERD, DBML, SQL) |
| OpenAPI | result/OpenAPI_Spec.yaml | OpenAPI 3.0 спецификация API |

---

## 4. Входные данные

- **info/:** 1_Ubiquitous_Language_Dictionary, 2_Business_Rules_Catalog, 3_ERD, 4_UML_Class_Diagram, 5_C4_Level1_Level2, 6_Domain_Model_Document, 7_NFR_Specification, 8_USER_PERSONAS, 9_Use_Case_Registry, Vision, Requirements_Matrix, Check_list, Опросник.
- **Задачи и структуры:** artifacts/1_MASTER_Vertical_Slice (pr_), artifacts/2_Use_Case (pr_, str_, meth_), artifacts/3_Sequence_Diagrams (pr_, str_, meth_), artifacts/4_DataModel (pr_, str_, meth_*), artifacts/5_OpenAPI (pr_).

---

## 5. Правила

- Один вертикальный цикл = одна функция (один UC).
- Артефакты каждой функции хранятся только в своей папке UC_XXX_Название/.
- Термины и данные — только из info/; трассируемость к источникам обязательна.
- Структура вывода — строго по str_*.txt; методология — по meth_*.txt.

---

**Конец документа**
