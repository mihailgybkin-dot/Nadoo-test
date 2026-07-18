#Requires -Version 5.1
$ErrorActionPreference = "Continue"
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
Start-Sleep -Seconds 15
# РђРіРµРЅС‚ РІ С„РѕРЅРµ
Start-Process -FilePath "powershell.exe" -ArgumentList @(
  "-NoProfile", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Minimized",
  "-File", (Join-Path $here "Start-SberSignAgent.ps1")
) -WindowStyle Minimized
Start-Sleep -Seconds 5
# РўСѓРЅРЅРµР»СЊ (РґРµСЂР¶РёС‚СЃСЏ РѕС‚РєСЂС‹С‚С‹Рј)
Start-Process -FilePath "powershell.exe" -ArgumentList @(
  "-NoProfile", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Minimized",
  "-File", (Join-Path $here "Open-SberSignTunnel.ps1")
) -WindowStyle Minimized
