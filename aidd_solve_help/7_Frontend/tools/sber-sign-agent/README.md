# Sign-agent: Рутокен на Windows-ПК → подпись для backend на VPS (IFT / Client ID 26690)

## Зачем
УКЭП ИП неэкспортируемая. Подпись делается на вашем ПК с воткнутым Рутокеном.
Backend на VPS вызывает агент по HTTP через reverse-SSH туннель.

## 1. Запуск агента (окно 1)
Вставьте Рутокен, затем:

```powershell
cd aidd_solve_help\7_Frontend\tools\sber-sign-agent
# секрет уже в .sign-secret (совпадает с SBER_SIGN_SECRET на VPS)
.\Start-SberSignAgent.ps1 -Pin "ВАШ_PIN_ЕСЛИ_НУЖЕН"
```

Проверка:
```powershell
Invoke-RestMethod http://127.0.0.1:18080/health
```

## 2. Туннель на VPS (окно 2)
```powershell
.\Open-SberSignTunnel.ps1
```
(нужен SSH к VPS; окно не закрывать. На сервере нужен `GatewayPorts clientspecified`.)

## 3. Env на VPS (уже в `.env.vps` / деплое)
```env
SBER_API_URL=https://iftfintech.testsbi.sberbank.ru:9443
SBER_CLIENT_ID=26690
SBER_SCHEME=customer
SBER_CERT_THUMBPRINT=92A98E4BD775345076ADBDB219DD5E5A4BBB0CFF
SBER_SIGN_URL=http://172.17.0.1:18080/sign
SBER_SIGN_SECRET=<тот же, что в .sign-secret>
```
На VPS порт `18080` должен быть доступен из Docker (`ufw allow 18080/tcp` или INPUT accept с `docker0`).

## Важно
- ПК включён, агент и туннель запущены, Рутокен вставлен — иначе POST в Сбер падают.
- Клиентам NADOO флешка не нужна.
- Схема для IFT/отладки; для боя — выделенный мини-ПК 24/7.
