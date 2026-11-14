# Установка через VNC, когда SSH с ПК не подключается
#
# 1. VDSina → Мои серверы → ваш сервер → вкладка «Доступ» → VNC
# 2. Войдите как root или nadoo. Пароли лежат в landing/deploy/deploy.env (VPS_PASSWORD и VPS_ADMIN_PASSWORD).
#    По SSH снова можно войти паролем из VPS_PASSWORD, логин root. Ключ landing/deploy/keys/nadoo_deploy тоже подходит.
# 3. Сначала проверьте сеть и SSH (вставьте блок ниже):

```bash
ip addr show
ping -c 2 8.8.8.8
systemctl enable ssh && systemctl start ssh
ufw allow 22/tcp 2>/dev/null; ufw allow 80/tcp 2>/dev/null; ufw allow 443/tcp 2>/dev/null
```

# 4. Если ping 8.8.8.8 не работает — перезагрузите сервер в панели VDSina или напишите в поддержку.
#
# 5. Вариант A — git (нужен Deploy Token GitLab):
#    GitLab → Settings → Access Tokens → read_repository
#
```bash
export GITLAB_TOKEN=ВАШ_ТОКЕН
curl -fsSL https://gitlab.com/mihailgybkin/nadoo/-/raw/main/landing/deploy/scripts/install-vps-vnc.sh | bash
```
#
# 6. Вариант B — с ПК после того как SSH заработает:
```powershell
cd landing\deploy\scripts
.\setup-vps.ps1
```
#
# Проверка: https://api.nadoo.ru/v1/actuator/health
