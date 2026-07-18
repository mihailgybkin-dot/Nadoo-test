# Полный деплой API на VPS: bootstrap + Docker stack.
# Запуск с вашего ПК (нужен SSH-доступ к root@188.16.177.169):
#   cd landing\deploy\scripts
#   .\setup-vps.ps1
param(
  [switch] $BootstrapOnly,
  [switch] $SkipBootstrap
)

$ErrorActionPreference = 'Stop'
$Scripts = $PSScriptRoot

& (Join-Path $Scripts 'ensure-infra-env.ps1')

$params = @{}
if ($BootstrapOnly) { $params['BootstrapOnly'] = $true }
if ($SkipBootstrap) { $params['SkipBootstrap'] = $true }

& (Join-Path $Scripts 'deploy-stack-vps.ps1') @params
