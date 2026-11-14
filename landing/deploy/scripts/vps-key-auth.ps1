# Общий путь к ключу деплоя. Пароль SSH на сервере выключен.
$global:NadooDeployKey = Join-Path (Split-Path $PSScriptRoot -Parent) 'keys\nadoo_deploy'
if (-not (Test-Path -LiteralPath $global:NadooDeployKey)) {
  throw "Нет SSH-ключа: $global:NadooDeployKey"
}
