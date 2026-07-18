#Requires -Version 5.1
<#
.SYNOPSIS
  Reverse-SSH туннель: VPS:18080 -> этот ПК:18080 (sign-agent).
  Использует OpenSSH + SSH_ASKPASS (нужен bind 0.0.0.0 для Docker).
#>
param(
    [string]$VpsHost = "",
    [string]$VpsUser = "root",
    [string]$VpsPassword = "",
    [int]$LocalPort = 18080,
    [int]$RemotePort = 18080
)

$ErrorActionPreference = "Stop"

$candidates = @(
    "D:\МИША\1ПРОЕКТ NADOO\landing\deploy\deploy.env",
    (Join-Path $PSScriptRoot "..\..\..\..\landing\deploy\deploy.env")
)
foreach ($c in $candidates) {
    if (Test-Path $c) {
        Get-Content $c -Encoding UTF8 | ForEach-Object {
            if (-not $VpsHost -and $_ -match '^VPS_HOST=(.*)$') { $VpsHost = $matches[1].Trim().Trim('"').Trim("'") }
            if ($_ -match '^VPS_USER=(.*)$') { $VpsUser = $matches[1].Trim().Trim('"').Trim("'") }
            if (-not $VpsPassword -and $_ -match '^VPS_PASSWORD=(.*)$') { $VpsPassword = $matches[1].Trim().Trim('"').Trim("'") }
        }
        break
    }
}
if (-not $VpsHost) { throw "Set -VpsHost or fill landing/deploy/deploy.env" }
if (-not $VpsPassword) { throw "VPS_PASSWORD missing in deploy.env" }

$ssh = (Get-Command ssh.exe -ErrorAction Stop).Source
$askDir = Join-Path $env:TEMP "nadoo-sber-askpass"
New-Item -ItemType Directory -Force -Path $askDir | Out-Null
$askCmd = Join-Path $askDir "askpass.cmd"
$askPs1 = Join-Path $askDir "askpass.ps1"
# password only in temp files for this process
$utf8 = New-Object System.Text.UTF8Encoding $false
[IO.File]::WriteAllText($askPs1, "Write-Output @'`n$VpsPassword`n'@", $utf8)
[IO.File]::WriteAllText($askCmd, "@echo off`r`npowershell -NoProfile -ExecutionPolicy Bypass -File `"$askPs1`"`r`n", $utf8)

Write-Host "Opening reverse tunnel: $VpsUser@$VpsHost :$RemotePort -> 127.0.0.1:$LocalPort"
Write-Host "OpenSSH bind 0.0.0.0 (Docker host.docker.internal). Keep window open."

$env:SSH_ASKPASS = $askCmd
$env:SSH_ASKPASS_REQUIRE = "force"
$env:DISPLAY = "unused"

try {
    & $ssh -N `
        -o "StrictHostKeyChecking=accept-new" `
        -o "ServerAliveInterval=30" `
        -o "ExitOnForwardFailure=yes" `
        -o "PreferredAuthentications=password" `
        -o "PubkeyAuthentication=no" `
        -o "NumberOfPasswordPrompts=1" `
        -R "0.0.0.0:${RemotePort}:127.0.0.1:${LocalPort}" `
        "${VpsUser}@${VpsHost}"
    $code = $LASTEXITCODE
} finally {
    Remove-Item $askCmd, $askPs1 -Force -ErrorAction SilentlyContinue
}
exit $code
