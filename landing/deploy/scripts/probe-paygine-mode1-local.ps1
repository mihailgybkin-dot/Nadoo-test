# Probe mode=1 on SDPayInSBP and SBPTestCase with signature variants. Password is not printed.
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
function Invoke-RawHttp {
  param([string]$Method, [string]$Url, [string]$Body)
  $req = [System.Net.HttpWebRequest]::Create([Uri]$Url)
  $req.Method = $Method
  $req.AllowAutoRedirect = $false
  $req.Timeout = 20000
  $req.UserAgent = 'Mozilla/5.0 (compatible; NADOO/1.0)'
  $req.Accept = 'application/xml, text/xml, text/html, */*'
  $req.KeepAlive = $false
  if ($Method -eq 'POST' -and $Body) {
    $bytes = [Text.Encoding]::UTF8.GetBytes($Body)
    $req.ContentType = 'application/x-www-form-urlencoded; charset=UTF-8'
    $req.ContentLength = $bytes.Length
    $st = $req.GetRequestStream(); $st.Write($bytes, 0, $bytes.Length); $st.Close()
  }
  $status = 0; $content = ''
  try {
    $resp = $req.GetResponse(); $status = [int]$resp.StatusCode
    $sr = New-Object IO.StreamReader($resp.GetResponseStream()); $content = $sr.ReadToEnd(); $sr.Close(); $resp.Close()
  } catch [System.Net.WebException] {
    if ($_.Exception.Response) {
      try { $status = [int]$_.Exception.Response.StatusCode } catch {}
      try {
        $sr = New-Object IO.StreamReader($_.Exception.Response.GetResponseStream())
        $content = $sr.ReadToEnd(); $sr.Close()
      } catch {}
    } else { $content = $_.Exception.Message }
  }
  return [pscustomobject]@{ Status = $status; Body = $content }
}
function Show-Kind([string]$body) {
  if ($body -match '(?i)invalid signature|109') { return 'bad-sig' }
  if ($body -match '(?i)403 Forbidden|<h1>Forbidden') { return '403' }
  if ($body -match '(?i)data-sbp|nspk|qrc') { return 'sbp-html' }
  if ($body -match '<error') { return 'xml-error' }
  if ($body -match '<operation|<order') { return 'xml-ok' }
  $p = [regex]::Replace([string]$body, '\s+', ' ')
  if ($p.Length -gt 90) { $p = $p.Substring(0, 90) }
  return $p
}

$regSig = Get-Sha256HexB64 ($sector + '100' + $cur + $pass)
$regBody = 'sector=' + $sector + '&amount=100&currency=' + $cur + '&description=NADOO&fiscal_positions=1;100;6;NADOO&sd_ref=nadoo-mode1&signature=' + [uri]::EscapeDataString($regSig)
$reg = Invoke-RawHttp -Method POST -Url 'https://test.best2pay.net/webapi/Register' -Body $regBody
$id = $null
if ($reg.Body -match '<id>(\d+)</id>') { $id = $Matches[1] }
Write-Host ('register http={0} id={1}' -f $reg.Status, $id)
if (-not $id) { Write-Host (Show-Kind $reg.Body); throw 'no order' }

$sd = 'nadoo-mode1'
function Get-SbpUrl([string]$sig) {
  return ('https://test.best2pay.net/webapi/b2puser/sd-services/SDPayInSBP?sector={0}&id={1}&sd_ref={2}&mode=1&signature={3}' -f `
    [uri]::EscapeDataString($sector), [uri]::EscapeDataString($id), [uri]::EscapeDataString($sd), [uri]::EscapeDataString($sig))
}

$r = Invoke-RawHttp -Method GET -Url (Get-SbpUrl (Get-Sha256HexB64 ($sector + $id + $sd + $pass)))
Write-Host ('sbp unsigned-mode http={0} kind={1} len={2}' -f $r.Status, (Show-Kind $r.Body), $r.Body.Length)
$r = Invoke-RawHttp -Method GET -Url (Get-SbpUrl (Get-Sha256HexB64 ($sector + $id + $sd + '1' + $pass)))
Write-Host ('sbp sig-end-mode http={0} kind={1} len={2}' -f $r.Status, (Show-Kind $r.Body), $r.Body.Length)
$r = Invoke-RawHttp -Method GET -Url (Get-SbpUrl (Get-Sha256HexB64 ($sector + $id + '1' + $sd + $pass)))
Write-Host ('sbp sig-mid-mode http={0} kind={1} len={2}' -f $r.Status, (Show-Kind $r.Body), $r.Body.Length)

function Get-CaseBody([string]$sig) {
  return ('sector={0}&id={1}&case_id=150&mode=1&signature={2}' -f $sector, $id, [uri]::EscapeDataString($sig))
}
$r = Invoke-RawHttp -Method POST -Url 'https://test.best2pay.net/webapi/test/SBPTestCase' -Body (Get-CaseBody (Get-Sha256HexB64 ($sector + $id + '150' + $pass)))
Write-Host ('case unsigned-mode http={0} kind={1}' -f $r.Status, (Show-Kind $r.Body))
$r = Invoke-RawHttp -Method POST -Url 'https://test.best2pay.net/webapi/test/SBPTestCase' -Body (Get-CaseBody (Get-Sha256HexB64 ($sector + $id + '150' + '1' + $pass)))
Write-Host ('case sig-end-mode http={0} kind={1}' -f $r.Status, (Show-Kind $r.Body))
$r = Invoke-RawHttp -Method POST -Url 'https://test.best2pay.net/webapi/test/SBPTestCase' -Body (Get-CaseBody (Get-Sha256HexB64 ($sector + $id + '1' + '150' + $pass)))
Write-Host ('case sig-mid-mode http={0} kind={1}' -f $r.Status, (Show-Kind $r.Body))
