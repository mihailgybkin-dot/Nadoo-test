# Apply Paygine / Best2Pay test-sector env on VPS (password from local .env.txt).
# Does not switch ESCROW_PROVIDER (live deals stay on Sber).
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH -ErrorAction Stop

$DeployRoot = Split-Path $PSScriptRoot -Parent
$RepoRoot = (Resolve-Path (Join-Path $DeployRoot '..\..')).Path
$InfraDir = Join-Path $RepoRoot 'aidd_solve_help\7_Frontend\infra'
$VpsEnv = Join-Path $InfraDir '.env.vps'
$ComposeFile = Join-Path $InfraDir 'docker-compose.yml'
$SecretFile = Get-ChildItem -LiteralPath $RepoRoot -Filter '.env.txt' -Recurse -ErrorAction SilentlyContinue |
  Where-Object { $_.DirectoryName -like '*Paygine*' } |
  Select-Object -First 1 -ExpandProperty FullName
if (-not $SecretFile -or -not (Test-Path -LiteralPath $SecretFile)) {
  throw 'Paygine .env.txt not found'
}

$pass = $null
Get-Content -LiteralPath $SecretFile -Encoding UTF8 | ForEach-Object {
  $t = $_.Trim()
  if ($t -match 'UUID') { return }
  if ($t -match '-\s*([A-Za-z0-9]+)\s*$') { $pass = $Matches[1].Trim() }
}
if (-not $pass) { throw 'Paygine signature password not found in .env.txt' }

$lines = @(Get-Content -LiteralPath $VpsEnv -Encoding UTF8)
$out = New-Object System.Collections.Generic.List[string]
$hasPassLine = $false
foreach ($ln in $lines) {
  if ($ln -match '^\s*PAYGINE_PASSWORD=') {
    [void]$out.Add(('PAYGINE_PASSWORD={0}' -f $pass))
    $hasPassLine = $true
  } else {
    [void]$out.Add($ln)
  }
}
if (-not $hasPassLine) {
  $tmp = New-Object System.Collections.Generic.List[string]
  $inserted = $false
  foreach ($ln in $out) {
    [void]$tmp.Add($ln)
    if (-not $inserted -and $ln -match '^PAYGINE_SECTOR=') {
      [void]$tmp.Add(('PAYGINE_PASSWORD={0}' -f $pass))
      $inserted = $true
    }
  }
  if (-not $inserted) { [void]$tmp.Add(('PAYGINE_PASSWORD={0}' -f $pass)) }
  $out = $tmp
}
$utf8 = New-Object System.Text.UTF8Encoding $false
[IO.File]::WriteAllLines($VpsEnv, $out.ToArray(), $utf8)
Write-Host 'Local .env.vps PAYGINE_PASSWORD set (not printed)'

function Get-B2pSign([string]$concat) {
  $sha = [System.Security.Cryptography.SHA256]::Create()
  try {
    $hash = $sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($concat))
    $hex = -join ($hash | ForEach-Object { $_.ToString('x2') })
    return [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($hex))
  } finally { $sha.Dispose() }
}

$sig = Get-B2pSign ('9778' + '100' + '643' + $pass)
$form = @{
  sector = '9778'
  amount = '100'
  currency = '643'
  description = 'NADOO test Register'
  reference = 'nadoo-smoke-1'
  fiscal_positions = '1;100;6;NADOO test Register'
  signature = $sig
}
try {
  $resp = Invoke-WebRequest -Uri 'https://test.best2pay.net/webapi/Register' -Method POST -ContentType 'application/x-www-form-urlencoded; charset=UTF-8' -Body $form -UseBasicParsing -TimeoutSec 30
  $xml = [string]$resp.Content
  Write-Host ('Register HTTP {0}' -f [int]$resp.StatusCode)
} catch {
  Write-Host ('Register error: {0}' -f $_.Exception.Message)
  $xml = [string]$_.ErrorDetails.Message
}
$preview = [regex]::Replace([string]$xml, '(?s)<signature>.*?</signature>', '[signature hidden]')
if ($preview.Length -gt 700) { $preview = $preview.Substring(0, 700) }
Write-Host $preview

$cfg = @{}
Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim() }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$hostIp = $cfg['VPS_HOST']

$tmpEnv = Join-Path $env:TEMP 'nadoo-vps.env'
$tmpCompose = Join-Path $env:TEMP 'nadoo-docker-compose.yml'
Copy-Item -Force $VpsEnv $tmpEnv
Copy-Item -Force $ComposeFile $tmpCompose
$s = New-SSHSession -ComputerName $hostIp -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey -ConnectionTimeout 30
Invoke-SSHCommand -SessionId $s.SessionId -Command 'rm -f /root/nadoo-vps.env /root/nadoo-docker-compose.yml' -TimeOut 30 | Out-Null
$sf = New-SFTPSession -ComputerName $hostIp -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey -ConnectionTimeout 60
try {
  Set-SFTPItem -SessionId $sf.SessionId -Path $tmpEnv -Destination /root/
  Set-SFTPItem -SessionId $sf.SessionId -Path $tmpCompose -Destination /root/
} finally {
  Remove-SFTPSession -SessionId $sf.SessionId | Out-Null
  Remove-Item -Force $tmpEnv, $tmpCompose -ErrorAction SilentlyContinue
}
$cmd = @'
set -e
cp /root/nadoo-vps.env /opt/nadoo/infra/.env
cp /root/nadoo-docker-compose.yml /opt/nadoo/infra/docker-compose.yml
rm -f /root/nadoo-vps.env
grep -E "^PAYGINE_" /opt/nadoo/infra/.env | sed "s/PASSWORD=.*/PASSWORD=***/"
'@
$cmd = $cmd -replace "`r`n", "`n" -replace "`r", "`n"
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 60
$r.Output | ForEach-Object { Write-Host $_ }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow } }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
if ($r.ExitStatus -ne 0) { throw ("Remote Paygine env apply failed: {0}" -f $r.ExitStatus) }
Write-Host 'Paygine test env applied on VPS (provider unchanged)'
