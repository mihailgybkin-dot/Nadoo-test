# Публикация в RuStore

## Сборка release

```powershell
cd aidd_solve_help\7_Frontend
.\build-android-release.ps1        # APK
.\build-android-release.ps1 -Aab   # AAB (рекомендуется для RuStore)
```

Первый запуск создаёт `android/nadoo-release.keystore` и `android/keystore.properties` (из `keystore.properties.example`).

Артефакты:
- APK: `android/app/build/outputs/apk/release/app-release.apk`
- AAB: `android/app/build/outputs/bundle/release/app-release.aab`

## Переменные окружения (infra/.env)

| Переменная | Назначение |
|------------|------------|
| `VITE_API_BASE_URL` | `https://api.nadoo.ru` для prod APK |
| `VITE_2GIS_MAPS_API_KEY` | Ключ 2GIS для карты в приложении |
| `TWO_GIS_API_KEY` | Тот же ключ для бэкенд-геокодера |

## Карты

Используются **2GIS MapGL** с тёмным стилем (`MAP2GIS_REMOTE_STYLE_ID`).

Геокодирование: прокси бэкенда → 2GIS Catalog API.

В Capacitor WebView origin = `https://localhost`. В кабинете [platform.2gis.ru](https://platform.2gis.ru/) для ключа MapGL JS API добавьте домены:
- `localhost`
- `https://localhost`
- `app.nadoo.ru` (веб)

Без этого карта покажет локальный fallback (приложение при этом не падает).

## Capacitor-плагины (обязательно в корне `7_Frontend/package.json`)

В APK должны быть нативные модули: `@capacitor/preferences`, `@capacitor/app`. Геолокация идёт через WebView, не через `@capacitor/geolocation`: этот плагин кидает SecurityException, и Capacitor закрывает процесс.
`@capacitor/push-notifications` не подключать. Он зовёт Firebase, файла `google-services.json` нет, и после входа приложение аварийно закрывается. Пуши только через RuStore (`RuStorePushClient`).
Их ставит `npm install` в корне + `npx cap sync android` (это делает `build-android-release.ps1`).
Если Preferences не синхронизирован — на старте был crash «plugin is not implemented on android» (отклонение RuStore).

## 3D-модели в мобильной сборке

GLB (~1.7 GB) **не входят в AAB** — в Capacitor грузятся с `https://app.nadoo.ru/models/…`.

Перед публикацией в RuStore залейте модели на VPS (один раз):

```powershell
# из корня репозитория, после настройки deploy.env
scp -r aidd_solve_help/7_Frontend/frontend/public/models root@<VPS>:/opt/nadoo/frontend/public/
# на VPS пересоберите frontend-контейнер или скопируйте в volume nginx html
```

Проверка: `curl -I https://app.nadoo.ru/models/heroes/fox.glb` → HTTP 200.

## Данные для карточки в RuStore

Готовые тексты и скриншоты: **`RUSTORE_STORE_LISTING.md`**

Скриншоты: `rustore/screenshots/` (генерация: `cd frontend && npm run capture:rustore`)

- **Название:** Nadoo
- **Package:** `com.solvehelp.nadoo`
- **Версия:** 1.0.4 (versionCode 5)
- **Категория:** Утилиты / Сервисы
- **Политика конфиденциальности:** https://nadoo.ru/legal/privacy.html
- **Пользовательское соглашение:** https://nadoo.ru/legal/user-agreement.html
- **Иконка:** N+ с лендинга (адаптивная иконка Android)

## Деплой бэкенда и веб-приложения на VPS

```powershell
cd landing\deploy
# deploy.env должен содержать VPS_HOST, VPS_USER, VPS_PASSWORD
.\scripts\deploy-full-stack-vps.ps1
```

В `infra/.env` на сервере задайте `TWO_GIS_API_KEY` и `VITE_2GIS_MAPS_API_KEY`.
