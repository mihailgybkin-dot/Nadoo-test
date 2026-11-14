# Reverse tunnel: VPS :9443 -> this PC -> test.best2pay.net:443
# Uses OpenSSH (Posh-SSH remote forward often accepts TCP but drops Best2Pay TLS).
# Reconnects automatically. Keep this process running, or install the Windows
# scheduled task via install-paygine-tunnel-autostart.ps1.
$ErrorActionPreference = 'Stop'
& (Join-Path $PSScriptRoot 'start-paygine-tunnel-openssh.ps1')
