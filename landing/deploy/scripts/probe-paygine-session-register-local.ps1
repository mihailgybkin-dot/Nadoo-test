# Check if Referer/cookies from the Best2Pay homepage unlock /webapi after Anna's change.
$ErrorActionPreference = 'Continue'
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
$session = New-Object Microsoft.PowerShell.Commands.WebRequestSession
$ua = @{ 'User-Agent' = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/128.0.0.0 Safari/537.36' }
try {
  $home = Invoke-WebRequest -Uri 'https://test.best2pay.net/' -WebSession $session -Headers $ua -UseBasicParsing -TimeoutSec 15
  Write-Host ('home http={0} cookies={1}' -f [int]$home.StatusCode, $session.Cookies.Count)
} catch {
  Write-Host ('home err={0}' -f $_.Exception.Message)
}
$form = @{
  sector = $sector
  amount = '100'
  currency = $cur
  description = 'NADOO'
  fiscal_positions = '1;100;6;NADOO'
  signature = $sig
}
function Try-Reg([string]$label, $extraHeaders) {
  try {
    $resp = Invoke-WebRequest -Uri 'https://test.best2pay.net/webapi/Register' -Method POST `
      -ContentType 'application/x-www-form-urlencoded; charset=UTF-8' -Body $form `
      -WebSession $session -Headers $extraHeaders -UseBasicParsing -TimeoutSec 20
    $kind = if ($resp.Content -match '<id>') { 'xml-id' } else { 'other' }
    Write-Host ('{0} http={1} kind={2}' -f $label, [int]$resp.StatusCode, $kind)
  } catch {
    $code = $null
    try { $code = [int]$_.Exception.Response.StatusCode } catch {}
    Write-Host ('{0} err http={1} msg={2}' -f $label, $code, $_.Exception.Message)
  }
}
Try-Reg 'reg_session' $ua
$uaRef = $ua.Clone()
$uaRef['Referer'] = 'https://test.best2pay.net/'
$uaRef['Origin'] = 'https://test.best2pay.net'
Try-Reg 'reg_referer' $uaRef

$id = '14206898'
$caseSigSha = [System.Security.Cryptography.SHA256]::Create()
try {
  $h = $caseSigSha.ComputeHash([Text.Encoding]::UTF8.GetBytes(($sector + $id + '150' + $pass)))
  $hex2 = -join ($h | ForEach-Object { $_.ToString('x2') })
  $caseSig = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($hex2))
} finally { $caseSigSha.Dispose() }
$caseForm = @{ sector = $sector; id = $id; case_id = '150'; signature = $caseSig }
try {
  $resp = Invoke-WebRequest -Uri 'https://test.best2pay.net/webapi/test/SBPTestCase' -Method POST `
    -ContentType 'application/x-www-form-urlencoded; charset=UTF-8' -Body $caseForm `
    -WebSession $session -Headers $uaRef -UseBasicParsing -TimeoutSec 20
  Write-Host ('case http={0} preview={1}' -f [int]$resp.StatusCode, (($resp.Content -replace '\s+',' ').Substring(0, [Math]::Min(180, $resp.Content.Length))))
} catch {
  $code = $null
  $body = ''
  try { $code = [int]$_.Exception.Response.StatusCode } catch {}
  try {
    $sr = New-Object IO.StreamReader($_.Exception.Response.GetResponseStream())
    $body = $sr.ReadToEnd()
  } catch {}
  $p = [regex]::Replace([string]$body, '\s+', ' ')
  if ($p.Length -gt 180) { $p = $p.Substring(0, 180) }
  Write-Host ('case err http={0} preview={1}' -f $code, $p)
}
