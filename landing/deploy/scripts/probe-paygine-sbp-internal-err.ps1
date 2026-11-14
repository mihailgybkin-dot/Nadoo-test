# ASCII-only probe: SDPayInSBP then case_id POST. Password not printed.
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

function Get-Sha256HexB64([string]$s) {
  $sha = [System.Security.Cryptography.SHA256]::Create()
  try {
    $hash = $sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($s))
    $hex = -join ($hash | ForEach-Object { $_.ToString('x2') })
    return [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($hex))
  } finally { $sha.Dispose() }
}
function Has-Err([string]$body) {
  return ($body -match '(?i)internal error|Forbidden|title>.*Error|title>.{0,20}Error') -or ($body.Length -lt 5000 -and $body -match '(?i)<title>')
}
function Has-Pay([string]$body) {
  return $body -match 'data-sbp|nspk|QRC'
}

$sd = 'probe-internal-err'
$regSig = Get-Sha256HexB64 ($sector + '100' + $cur + $pass)
$reg = Invoke-WebRequest -Uri 'https://test.best2pay.net/webapi/Register' -Method POST `
  -ContentType 'application/x-www-form-urlencoded; charset=UTF-8' `
  -Body @{
    sector = $sector; amount = '100'; currency = $cur; description = 'NADOO'
    fiscal_positions = '1;100;6;NADOO'; sd_ref = $sd; signature = $regSig
  } -UseBasicParsing -TimeoutSec 25
if ($reg.Content -notmatch '<id>(\d+)</id>') { throw 'no id' }
$id = $Matches[1]
Write-Host ("order={0}" -f $id)

$paySig = Get-Sha256HexB64 ($sector + $id + $sd + $pass)
$q = 'sector={0}&id={1}&sd_ref={2}&signature={3}' -f `
  [uri]::EscapeDataString($sector), [uri]::EscapeDataString($id), `
  [uri]::EscapeDataString($sd), [uri]::EscapeDataString($paySig)
$sbpUrl = 'https://test.best2pay.net/webapi/b2puser/sd-services/SDPayInSBP?' + $q
$page = Invoke-WebRequest -Uri $sbpUrl -UseBasicParsing -TimeoutSec 25
Write-Host ("get1 len={0} pay={1} err={2}" -f $page.Content.Length, (Has-Pay $page.Content), (Has-Err $page.Content))

$form = @{ sector = $sector; id = $id; sd_ref = $sd; case_id = '150'; signature = $paySig }
$r2 = Invoke-WebRequest -Uri 'https://test.best2pay.net/webapi/b2puser/sd-services/SDPayInSBP' -Method POST `
  -ContentType 'application/x-www-form-urlencoded; charset=UTF-8' -Body $form -UseBasicParsing -TimeoutSec 25
Write-Host ("post_case len={0} pay={1} err={2}" -f $r2.Content.Length, (Has-Pay $r2.Content), (Has-Err $r2.Content))
$preview = [regex]::Replace($r2.Content, '\s+', ' ')
if ($preview.Length -gt 200) { $preview = $preview.Substring(0, 200) }
Write-Host ("post_preview={0}" -f $preview)

$page2 = Invoke-WebRequest -Uri $sbpUrl -UseBasicParsing -TimeoutSec 25
Write-Host ("get2 len={0} pay={1} err={2}" -f $page2.Content.Length, (Has-Pay $page2.Content), (Has-Err $page2.Content))
