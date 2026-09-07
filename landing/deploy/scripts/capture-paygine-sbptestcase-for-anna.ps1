# Capture sanitized SBPTestCase request/response for Paygine support. Password is not printed.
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
if ([string]::IsNullOrWhiteSpace($sector) -or [string]::IsNullOrWhiteSpace($pass)) {
  throw 'PAYGINE_SECTOR / PAYGINE_PASSWORD missing'
}

function Get-Sha256HexB64([string]$s) {
  $sha = [System.Security.Cryptography.SHA256]::Create()
  try {
    $hash = $sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($s))
    $hex = -join ($hash | ForEach-Object { $_.ToString('x2') })
    return [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($hex))
  } finally { $sha.Dispose() }
}

function Invoke-RawHttp {
  param(
    [string]$Method,
    [string]$Url,
    [string]$Body
  )
  $uri = [Uri]$Url
  $req = [System.Net.HttpWebRequest]::Create($uri)
  $req.Method = $Method
  $req.AllowAutoRedirect = $false
  $req.Timeout = 25000
  $req.ReadWriteTimeout = 25000
  $req.UserAgent = 'Mozilla/5.0 (compatible; NADOO/1.0)'
  $req.Accept = 'application/xml, text/xml, text/html, */*'
  $req.KeepAlive = $false
  if ($Method -eq 'POST' -and $Body) {
    $bytes = [Text.Encoding]::UTF8.GetBytes($Body)
    $req.ContentType = 'application/x-www-form-urlencoded; charset=UTF-8'
    $req.ContentLength = $bytes.Length
    $stream = $req.GetRequestStream()
    $stream.Write($bytes, 0, $bytes.Length)
    $stream.Close()
  }
  $status = 0
  $headers = @{}
  $content = ''
  try {
    $resp = $req.GetResponse()
    $status = [int]$resp.StatusCode
    foreach ($h in $resp.Headers.AllKeys) { $headers[$h] = $resp.Headers[$h] }
    $sr = New-Object IO.StreamReader($resp.GetResponseStream())
    $content = $sr.ReadToEnd()
    $sr.Close(); $resp.Close()
  } catch [System.Net.WebException] {
    $ex = $_.Exception
    if ($ex.Response) {
      $resp = $ex.Response
      try { $status = [int]$resp.StatusCode } catch { $status = 0 }
      try {
        foreach ($h in $resp.Headers.AllKeys) { $headers[$h] = $resp.Headers[$h] }
      } catch {}
      try {
        $sr = New-Object IO.StreamReader($resp.GetResponseStream())
        $content = $sr.ReadToEnd()
        $sr.Close()
      } catch {}
    } else {
      $content = $ex.Message
    }
  }
  return [pscustomobject]@{ Status = $status; Headers = $headers; Body = $content }
}

$ts = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
$sdRef = 'nadoo-anna-log'
$regSig = Get-Sha256HexB64 ($sector + '100' + $cur + $pass)
$regBody = "sector=$sector&amount=100&currency=$cur&description=NADOO&fiscal_positions=1;100;6;NADOO&sd_ref=$sdRef&signature=$([uri]::EscapeDataString($regSig))"
$pcIp = ''
try { $pcIp = (Invoke-WebRequest -Uri 'https://api.ipify.org' -UseBasicParsing -TimeoutSec 8).Content } catch { $pcIp = 'unknown' }
$reg = Invoke-RawHttp -Method POST -Url 'https://test.best2pay.net/webapi/Register' -Body $regBody
$id = $null
if ($reg.Body -match '<id>(\d+)</id>') { $id = $Matches[1] }
$state = ''
if ($reg.Body -match '<state>([^<]+)</state>') { $state = $Matches[1] }

$sbpHttp = 0
$sbpLen = 0
$sbpTitle = ''
if ($id) {
  $paySig = Get-Sha256HexB64 ($sector + $id + $sdRef + $pass)
  $sbpUrl = 'https://test.best2pay.net/webapi/b2puser/sd-services/SDPayInSBP?sector={0}&id={1}&sd_ref={2}&mode=1&signature={3}' -f `
    [uri]::EscapeDataString($sector), [uri]::EscapeDataString($id), [uri]::EscapeDataString($sdRef), [uri]::EscapeDataString($paySig)
  $page = Invoke-RawHttp -Method GET -Url $sbpUrl
  $sbpHttp = $page.Status
  $sbpLen = if ($page.Body) { $page.Body.Length } else { 0 }
  if ($page.Body -match '(?is)<title>(.*?)</title>') { $sbpTitle = ($Matches[1] -replace '\s+', ' ').Trim() }
}

# Working recipe (07.09.2026): root path /test/SBPTestCase, param order_id, signature sector+case_id+order_id
$caseSig = if ($id) { Get-Sha256HexB64 ($sector + '150' + $id + $pass) } else { '' }
$caseBody = "sector=$sector&order_id=$id&case_id=150&mode=1&signature=$([uri]::EscapeDataString($caseSig))"
$post = Invoke-RawHttp -Method POST -Url 'https://test.best2pay.net/test/SBPTestCase' -Body $caseBody
Start-Sleep -Seconds 4
$ordSig = if ($id) { Get-Sha256HexB64 ($sector + $id + $pass) } else { '' }
$get = Invoke-RawHttp -Method POST -Url 'https://test.best2pay.net/webapi/Order' -Body "sector=$sector&id=$id&signature=$([uri]::EscapeDataString($ordSig))"
$get.Body = [regex]::Replace([string]$get.Body, '(?s)<signature>.*?</signature>', '[sig]')

function Fmt-Headers($h) {
  if (-not $h) { return '' }
  ($h.GetEnumerator() | ForEach-Object { '  {0}: {1}' -f $_.Key, $_.Value }) -join "`n"
}

$regPreview = [regex]::Replace([string]$reg.Body, '(?s)<signature>.*?</signature>', '[sig]')
if ($regPreview.Length -gt 500) { $regPreview = $regPreview.Substring(0, 500) }
$paySigOut = if ($id) { Get-Sha256HexB64 ($sector + $id + $sdRef + $pass) } else { '' }

$lines = @"
CAPTURE_UTC=$ts
SOURCE_IP=$pcIp
SECTOR=$sector
PASSWORD=***not sent***
REGISTER_SIGN_ALG=Base64(UTF8(lowercase-hex(SHA256(sector+amount+currency+password))))
SDPAYINSBP_SIGN_ALG=Base64(UTF8(lowercase-hex(SHA256(sector+id+sd_ref+password))))
SBPTESTCASE_SIGN_ALG=Base64(UTF8(lowercase-hex(SHA256(sector+case_id+order_id+password))))

=== 1. POST /webapi/Register ===
POST /webapi/Register HTTP/1.1
Host: test.best2pay.net
Content-Type: application/x-www-form-urlencoded; charset=UTF-8
User-Agent: Mozilla/5.0 (compatible; NADOO/1.0)

sector=$sector
amount=100
currency=$cur
description=NADOO
fiscal_positions=1;100;6;NADOO
sd_ref=$sdRef
signature=$regSig

REGISTER_HTTP=$($reg.Status)
REGISTER_STATE=$state
ORDER_ID=$id
REGISTER_BODY=$regPreview

=== 2. GET /webapi/b2puser/sd-services/SDPayInSBP ===
GET /webapi/b2puser/sd-services/SDPayInSBP?sector=$sector&id=$id&sd_ref=$sdRef&mode=1&signature=$paySigOut
Host: test.best2pay.net

SDPAYINSBP_HTTP=$sbpHttp
SDPAYINSBP_BYTES=$sbpLen
SDPAYINSBP_TITLE=$sbpTitle

=== 3. POST /test/SBPTestCase ===
POST /test/SBPTestCase HTTP/1.1
Host: test.best2pay.net
Content-Type: application/x-www-form-urlencoded; charset=UTF-8
Accept: application/xml, text/xml, text/html, */*
User-Agent: Mozilla/5.0 (compatible; NADOO/1.0)
Connection: close

sector=$sector
order_id=$id
case_id=150
mode=1
signature=$caseSig

HTTP_STATUS=$($post.Status)
RESPONSE_HEADERS:
$(Fmt-Headers $post.Headers)
RESPONSE_BODY:
$($post.Body)

=== 4. POST /webapi/Order (state after test case) ===
HTTP_STATUS=$($get.Status)
RESPONSE_BODY:
$($get.Body)
"@
Write-Host $lines
