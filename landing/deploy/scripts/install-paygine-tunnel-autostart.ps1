# Install a Windows scheduled task that keeps the Paygine test tunnel up
# whenever this PC is on (logon + startup, auto-restart on failure).
$ErrorActionPreference = 'Stop'
$Script = Join-Path $PSScriptRoot 'start-paygine-test-tunnel-vps.ps1'
if (-not (Test-Path -LiteralPath $Script)) {
  throw "Missing $Script"
}
$taskName = 'NADOO Paygine Tunnel'
$arg = "-NoProfile -WindowStyle Hidden -ExecutionPolicy Bypass -File `"$Script`""
$action = New-ScheduledTaskAction -Execute 'powershell.exe' -Argument $arg
$logon = New-ScheduledTaskTrigger -AtLogOn -User $env:USERNAME
$settings = New-ScheduledTaskSettingsSet `
  -AllowStartIfOnBatteries `
  -DontStopIfGoingOnBatteries `
  -StartWhenAvailable `
  -RestartCount 999 `
  -RestartInterval (New-TimeSpan -Minutes 1) `
  -ExecutionTimeLimit ([TimeSpan]::Zero) `
  -MultipleInstances IgnoreNew
Unregister-ScheduledTask -TaskName $taskName -Confirm:$false -ErrorAction SilentlyContinue
Register-ScheduledTask -TaskName $taskName -Action $action -Trigger $logon `
  -Settings $settings -User $env:USERNAME `
  -Description 'Reverse SSH VPS :9443 to test.best2pay.net for NADOO Paygine test' | Out-Null
Start-ScheduledTask -TaskName $taskName
Write-Host "Scheduled task '$taskName' installed and started (at logon)."
Write-Host "Tunnel also reconnects by itself if SSH drops. Keep this PC on."
