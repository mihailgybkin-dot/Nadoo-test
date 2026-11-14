# Local Register against real test.best2pay.net. Password is not printed.
$ErrorActionPreference = 'Stop'
$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..\..')).Path
$VpsEnv = Join-Path $RepoRoot 'aidd_solve_help\7_Frontend\infra\.env.vps'
$cfg = @{}
Get-Content -LiteralPath $VpsEnv -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim() }
}
$sector = $cfg['PAYGINE_SECTOR']
$pass = $cfg['PAYGINE_PASSWORD']
$cur = if ($cfg['PAYGINE_CURRENCY']) { $cfg['PAYGINE_CURRENCY'] } else { '643' }
$sha = [System.Security.Cryptography.SHA256]::Create()
try {
  $hash = $sha.ComputeHash([Text.Encoding]::UTF8.GetBytes(($sector + '100' + $cur + $pass)))
  $hex = -join ($hash | ForEach-Object { $_.ToString('x2') })
  $sig = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($hex))
} finally { $sha.Dispose() }
$form = @{
  sector = $sector
  amount = '100'
  currency = $cur
  description = 'NADOO'
  signature = $sig
}
try {
  $resp = Invoke-WebRequest -Uri 'https://test.best2pay.net/webapi/Register' -Method POST -ContentType 'application/x-www-form-urlencoded; charset=UTF-8' -Body $form -UseBasicParsing -TimeoutSec 25
  $xml = [string]$resp.Content
  Write-Host ('local_test_http={0}' -f [int]$resp.StatusCode)
} catch {
  Write-Host ('local_test_error={0}' -f $_.Exception.Message)
  $xml = [string]$_.ErrorDetails.Message
}
$preview = [regex]::Replace([string]$xml, '(?s)<signature>.*?</signature>', '[signature hidden]')
if ($preview.Length -gt 500) { $preview = $preview.Substring(0, 500) }
Write-Host $preview
