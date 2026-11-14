# Probe SBPTestCase variants against test.best2pay.net. Password is not printed.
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
$ua = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36'
$outDir = Join-Path $env:TEMP 'nadoo-sbp-probe'
New-Item -ItemType Directory -Force -Path $outDir | Out-Null

function Get-Sha256HexB64([string]$s) {
  $sha = [System.Security.Cryptography.SHA256]::Create()
  try {
    $hash = $sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($s))
    $hex = -join ($hash | ForEach-Object { $_.ToString('x2') })
    return [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($hex))
  } finally { $sha.Dispose() }
}
function Get-Md5HexB64([string]$s) {
  $md5 = [System.Security.Cryptography.MD5]::Create()
  try {
    $hash = $md5.ComputeHash([Text.Encoding]::UTF8.GetBytes($s))
    $hex = -join ($hash | ForEach-Object { $_.ToString('x2') })
    return [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($hex))
  } finally { $md5.Dispose() }
}
function Get-Kind([string]$body) {
  if ([string]::IsNullOrWhiteSpace($body)) { return 'empty' }
  $t = $body.TrimStart()
  if ($t.StartsWith('<?xml') -or $t.StartsWith('<order') -or $t.StartsWith('<error') -or $t.StartsWith('<operation')) { return 'xml' }
  if ($t -match '(?i)<html|<!doctype') { return 'html' }
  if ($t.Length -lt 80 -and $t -match '^\d+$') { return 'plain-id' }
  return 'other'
}
function Show-Preview([string]$body) {
  $p = [regex]::Replace([string]$body, '(?s)<signature>.*?</signature>', '[sig]')
  $p = [regex]::Replace($p, '\s+', ' ')
  if ($p.Length -gt 180) { $p = $p.Substring(0, 180) }
  return $p
}
function Invoke-Paygine {
  param(
    [string]$Method,
    [string]$Url,
    [hashtable]$Form,
    [string]$Referer,
    [Microsoft.PowerShell.Commands.WebRequestSession]$Session
  )
  $headers = @{ 'User-Agent' = $ua; 'Accept' = 'application/xml, text/xml, text/html, */*' }
  if ($Referer) { $headers['Referer'] = $Referer }
  $params = @{
    Uri = $Url
    Method = $Method
    Headers = $headers
    UseBasicParsing = $true
    TimeoutSec = 25
    WebSession = $Session
  }
  if ($Method -eq 'POST' -and $Form) {
    $params.ContentType = 'application/x-www-form-urlencoded; charset=UTF-8'
    $params.Body = $Form
  }
  return Invoke-WebRequest @params
}

$session = New-Object Microsoft.PowerShell.Commands.WebRequestSession
$regSig = Get-Sha256HexB64 ($sector + '100' + $cur + $pass)
$regForm = @{
  sector = $sector
  amount = '100'
  currency = $cur
  description = 'NADOO'
  fiscal_positions = '1;100;6;NADOO'
  sd_ref = 'probe-sbp-test'
  signature = $regSig
}
$reg = Invoke-Paygine -Method POST -Url 'https://test.best2pay.net/webapi/Register' -Form $regForm -Session $session
Write-Host ('register_http={0} kind={1}' -f [int]$reg.StatusCode, (Get-Kind $reg.Content))
$id = $null
if ($reg.Content -match '<id>(\d+)</id>') { $id = $Matches[1] }
if (-not $id) {
  Write-Host (Show-Preview $reg.Content)
  throw 'no order id'
}
Write-Host ('order_id={0}' -f $id)

$paySig = Get-Sha256HexB64 ($sector + $id + 'probe-sbp-test' + $pass)
$sbpUrl = 'https://test.best2pay.net/webapi/b2puser/sd-services/SDPayInSBP?sector={0}&id={1}&sd_ref={2}&signature={3}' -f `
  [uri]::EscapeDataString($sector), [uri]::EscapeDataString($id), [uri]::EscapeDataString('probe-sbp-test'), [uri]::EscapeDataString($paySig)
Write-Host 'GET SDPayInSBP...'
try {
  $page = Invoke-Paygine -Method GET -Url $sbpUrl -Session $session -Referer 'https://test.best2pay.net/'
  Write-Host ('sbp_http={0} kind={1} len={2}' -f [int]$page.StatusCode, (Get-Kind $page.Content), $page.Content.Length)
  $htmlPath = Join-Path $outDir 'sdpayinsbp.html'
  [IO.File]::WriteAllText($htmlPath, $page.Content)
  $hits = [regex]::Matches($page.Content, '(?i)(test/SBP|SBPTestCase|case_id|webapi/test|1crt88888881|nspk|qrc|qr-code)')
  $hitVals = @($hits | ForEach-Object { $_.Value } | Select-Object -Unique)
  Write-Host ('sbp_hits={0}' -f ($hitVals -join ','))
  $links = [regex]::Matches($page.Content, '(?i)(?:href|action|src)=["]([^"]+)["]')
  $interesting = $links | ForEach-Object { $_.Groups[1].Value } | Where-Object { $_ -match '(?i)test|sbp|case|webapi' } | Select-Object -Unique
  foreach ($l in $interesting) { Write-Host ('sbp_link={0}' -f $l) }
} catch {
  Write-Host ('sbp_err={0}' -f $_.Exception.Message)
}

$paths = @(
  '/webapi/test/SBPTestCase',
  '/webapi/test.SBPTestCase',
  '/webapi/Test/SBPTestCase',
  '/webapi/SBPTestCase',
  '/webapi/sbp/SBPTestCase',
  '/webapi/Custom/SBPTestCase',
  '/webapi/Custom/test/SBPTestCase',
  '/webapi/b2puser/sd-services/test/SBPTestCase',
  '/webapi/b2puser/sd-services/SBPTestCase',
  '/webapi/sd/test/SBPTestCase',
  '/webapi/sd/SBPTestCase',
  '/gateweb/test/SBPTestCase'
)
$sha = Get-Sha256HexB64 ($sector + $id + '150' + $pass)
$md5 = Get-Md5HexB64 ($sector + $id + '150' + $pass)
$shaWithSd = Get-Sha256HexB64 ($sector + $id + 'probe-sbp-test' + '150' + $pass)

$sigSets = @(
  @{ name = 'sha256'; sig = $sha; extra = @{} },
  @{ name = 'md5'; sig = $md5; extra = @{} },
  @{ name = 'sha256-sdref'; sig = $shaWithSd; extra = @{ sd_ref = 'probe-sbp-test' } }
)

foreach ($path in $paths) {
  foreach ($set in $sigSets) {
    $form = @{ sector = $sector; id = $id; case_id = '150'; signature = $set.sig }
    foreach ($k in $set.extra.Keys) { $form[$k] = $set.extra[$k] }
    foreach ($method in @('POST','GET')) {
      try {
        if ($method -eq 'POST') {
          $resp = Invoke-Paygine -Method POST -Url ('https://test.best2pay.net' + $path) -Form $form -Session $session -Referer $sbpUrl
        } else {
          $q = ($form.GetEnumerator() | ForEach-Object { '{0}={1}' -f [uri]::EscapeDataString($_.Key), [uri]::EscapeDataString([string]$_.Value) }) -join '&'
          $resp = Invoke-Paygine -Method GET -Url ('https://test.best2pay.net' + $path + '?' + $q) -Session $session -Referer $sbpUrl
        }
        $kind = Get-Kind $resp.Content
        Write-Host ('OK {0} {1} {2} http={3} kind={4} preview={5}' -f $method, $path, $set.name, [int]$resp.StatusCode, $kind, (Show-Preview $resp.Content))
      } catch {
        $ex = $_.Exception
        $code = $null
        $body = ''
        if ($ex.Response) {
          $code = [int]$ex.Response.StatusCode
          try {
            $sr = New-Object IO.StreamReader($ex.Response.GetResponseStream())
            $body = $sr.ReadToEnd()
          } catch {}
        }
        $kind = Get-Kind $body
        $msg = $ex.Message
        if ($msg.Length -gt 70) { $msg = $msg.Substring(0, 70) }
        Write-Host ('ERR {0} {1} {2} http={3} kind={4} msg={5} preview={6}' -f $method, $path, $set.name, $code, $kind, $msg, (Show-Preview $body))
      }
    }
  }
}

$sbpWithCase = $sbpUrl + '&case_id=150'
try {
  $resp = Invoke-Paygine -Method GET -Url $sbpWithCase -Session $session -Referer $sbpUrl
  Write-Host ('OK GET SDPayInSBP+case_id http={0} kind={1} preview={2}' -f [int]$resp.StatusCode, (Get-Kind $resp.Content), (Show-Preview $resp.Content))
} catch {
  Write-Host ('ERR GET SDPayInSBP+case_id {0}' -f $_.Exception.Message)
}

Write-Host ('html_saved={0}' -f (Join-Path $outDir 'sdpayinsbp.html'))
