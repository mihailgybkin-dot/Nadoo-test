#Requires -Version 5.1
<#
  Ставит автозапуск Sber sign-agent + reverse-SSH туннеля при входе в Windows.
  Рутокен должен быть вставлен; PIN при необходимости — в Scheduled Task отдельно.
#>
$ErrorActionPreference = 'Stop'
$AgentDir = $PSScriptRoot
$AgentPs1 = Join-Path $AgentDir 'Start-SberSignAgent.ps1'
$TunnelPs1 = Join-Path $AgentDir 'Open-SberSignTunnel.ps1'
$Wrapper = Join-Path $AgentDir 'Run-SberSignStack.ps1'

$wrapperBody = @'
#Requires -Version 5.1
$ErrorActionPreference = "Continue"
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
Start-Sleep -Seconds 15
# Агент в фоне
Start-Process -FilePath "powershell.exe" -ArgumentList @(
  "-NoProfile", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Minimized",
  "-File", (Join-Path $here "Start-SberSignAgent.ps1")
) -WindowStyle Minimized
Start-Sleep -Seconds 5
# Туннель (держится открытым)
Start-Process -FilePath "powershell.exe" -ArgumentList @(
  "-NoProfile", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Minimized",
  "-File", (Join-Path $here "Open-SberSignTunnel.ps1")
) -WindowStyle Minimized
'@
Set-Content -Path $Wrapper -Value $wrapperBody -Encoding UTF8

$taskName = 'NadooSberSignStack'
Unregister-ScheduledTask -TaskName $taskName -Confirm:$false -ErrorAction SilentlyContinue

$action = New-ScheduledTaskAction -Execute 'powershell.exe' `
  -Argument "-NoProfile -ExecutionPolicy Bypass -WindowStyle Minimized -File `"$Wrapper`""
$trigger = New-ScheduledTaskTrigger -AtLogOn
$settings = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries `
  -StartWhenAvailable -RestartCount 3 -RestartInterval (New-TimeSpan -Minutes 1)
$principal = New-ScheduledTaskPrincipal -UserId $env:USERNAME -LogonType Interactive -RunLevel Highest

Register-ScheduledTask -TaskName $taskName -Action $action -Trigger $trigger `
  -Settings $settings -Principal $principal -Force | Out-Null

Write-Host "OK: Scheduled Task '$taskName' at logon -> $Wrapper" -ForegroundColor Green
Write-Host "Also starting agent + tunnel now..."
& $Wrapper
