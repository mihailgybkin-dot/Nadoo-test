# Тест: отправить код на указанный email через прод-релей.
param(
  [Parameter(Mandatory = $true)][string] $To
)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH

$DeployRoot = Split-Path $PSScriptRoot -Parent
$InfraEnv = Join-Path (Resolve-Path (Join-Path $DeployRoot '..\..\aidd_solve_help\7_Frontend\infra')).Path '.env.vps'

function Read-EnvFile($path) {
  $map = @{}
  Get-Content $path -Encoding UTF8 | ForEach-Object {
    $line = $_.Trim()
    if (-not $line -or $line.StartsWith('#')) { return }
    $i = $line.IndexOf('=')
    if ($i -lt 1) { return }
    $map[$line.Substring(0, $i).Trim()] = $line.Substring($i + 1).Trim().Trim('"').Trim("'")
  }
  $map
}

$cfg = Read-EnvFile (Join-Path $DeployRoot 'deploy.env')
$infra = Read-EnvFile $InfraEnv
$secret = $infra['EMAIL_RELAY_SECRET']
$code = Get-Random -Minimum 100000 -Maximum 999999

$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey

$toJson = $To.Replace('\', '\\').Replace('"', '\"')
$cmd = @"
curl -s -w '\nHTTP=%{http_code}\n' -X POST https://nadoo.ru/api/send-verification-email.php \
  -H 'Authorization: Bearer $secret' \
  -H 'Content-Type: application/json' \
  -d '{"to":"$toJson","code":"$code"}'
"@
$cmd = $cmd -replace "`r`n", "`n"
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 60
$r.Output | ForEach-Object { Write-Host $_ }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
Write-Host ("Test code for {0}: {1} (check inbox/spam)" -f $To, $code) -ForegroundColor Cyan
