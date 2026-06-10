# Android (Capacitor)

Сборка веб-приложения из `frontend/`, затем нативный проект в `android/`.

## Требования

- Node.js 20+
- JDK 17 (для Gradle)
- **Android SDK** (Android Studio): задайте либо переменную окружения `ANDROID_HOME`, либо файл `android/local.properties`:
  - скопируйте `android/local.properties.example` в `android/local.properties`
  - укажите `sdk.dir` (см. комментарий в примере)

## Сборка debug APK

Из каталога `7_Frontend`:

```powershell
npm install
npm run web:build
npx cap sync android
cd android
.\gradlew.bat assembleDebug
```

APK: `android\app\build\outputs\apk\debug\app-debug.apk`

## Запуск на эмуляторе (Android Studio / CLI)

**Вариант A — Android Studio:** File → Open → папка `7_Frontend/android` → выберите эмулятор в списке устройств → зелёная кнопка **Run**.

**Вариант B — скрипт (без интерактива `cap run`):**

```powershell
cd 7_Frontend
.\run-android-emulator.ps1
```

По умолчанию поднимается AVD `Medium_Phone_API_36.1` (если уже есть `device` в `adb devices`, эмулятор не стартует повторно). Нужны `ANDROID_HOME` или SDK в `%LOCALAPPDATA%\Android\Sdk` и файл `android/local.properties` с `sdk.dir` (см. `local.properties.example`).

Первая установка: задача Gradle `:app:mergeExtDexDebug` на слабом ПК может идти **15–30+ минут** — это нормально.

`npx cap run android` в этой среде открывает **выбор устройства в консоли**; для автоматизации используйте `run-android-emulator.ps1` или только `gradlew installDebug`.

## Первый раз: добавить платформу Android

Если папки `android/` ещё нет:

```powershell
cd 7_Frontend
npm install
npm run web:build
npx cap add android
npx cap sync android
```

## API с телефона / эмулятора

Веб-View Capacitor по умолчанию с **http**-схемой (`capacitor.config.json` → `androidScheme: http`), чтобы запросы на **`http://IP:8080`** не блокировались как mixed content (в отличие от схемы https).

- **Эмулятор:** в собранном APK без `VITE_API_BASE_URL` в коде используется **`http://10.0.2.2:8080`** (хост с Docker/бэкендом на порту 8080).
- **Реальный телефон (Wi‑Fi):** при **`.\build-android.ps1`** (и при ручной сборке после `.\scripts\ensure-capacitor-api-url.ps1`) если в **`infra/.env`** не задан `VITE_API_BASE_URL`, скрипт **сам подставляет** `http://<ваш_LAN_IP>:8080` (интерфейс в той же сети, что и телефон). При необходимости задайте URL вручную в `infra/.env` — он имеет приоритет.
- **USB + adb reverse** (без правки IP в сборке):  
  `adb reverse tcp:8080 tcp:8080`  
  и соберите с `VITE_API_BASE_URL=http://127.0.0.1:8080` (или через тот же `infra/.env`).

Ручная сборка без скрипта:

```powershell
cd frontend
$env:VITE_API_BASE_URL="http://ВАШ_IP:8080"
npm run build
cd ..
npx cap sync android
```

**Docker (браузер):** для образа `frontend` обычно оставляют **`VITE_API_BASE_URL` пустым** — тогда запросы идут на **`/v1/...`** того же хоста, что и UI (nginx в контейнере проксирует на backend).

Карты: при сборке задайте `VITE_YANDEX_MAPS_API_KEY`, `VITE_2GIS_MAPS_API_KEY` при необходимости.
