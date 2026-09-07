# Diagnostic: full Anna flow on test.best2pay.net — Register -> SDPayInSBP -> /test/SBPTestCase (root path, NOT /webapi)
# -> Order status. Tries several signature layouts for SBPTestCase and stops at the first accepted one.
# Reads PAYGINE_SECTOR / PAYGINE_PASSWORD from infra/.env.vps. Password is never printed.
[Console]::OutputEncoding = [Text.Encoding]::UTF8
$ErrorActionPreference = 'Continue'
$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..\..')).Path
$VpsEnv = Join-Path $RepoRoot 'aidd_solve_help\7_Frontend\infra\.env.vps'
$cfg = @{}
Get-Content -LiteralPath $VpsEnv -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim() }
}
$sector = $cfg['PAYGINE_SECTOR']; $pass = $cfg['PAYGINE_PASSWORD']
$cur = if ($cfg['PAYGINE_CURRENCY']) { $cfg['PAYGINE_CURRENCY'] } else { '643' }
if ([string]::IsNullOrWhiteSpace($sector) -or [string]::IsNullOrWhiteSpace($pass)) { throw 'PAYGINE_SECTOR / PAYGINE_PASSWORD missing' }
$Base = if ($env:PAYGINE_PROBE_BASE) { $env:PAYGINE_PROBE_BASE } else { 'https://test.best2pay.net' }

function Sig([string]$s) {
  $sha = [System.Security.Cryptography.SHA256]::Create()
  $hex = -join ($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($s)) | ForEach-Object { $_.ToString('x2') })
  [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($hex))
}
function SigMd5([string]$s) {
  $md = [System.Security.Cryptography.MD5]::Create()
  $hex = -join ($md.ComputeHash([Text.Encoding]::UTF8.GetBytes($s)) | ForEach-Object { $_.ToString('x2') })
  [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($hex))
}
function Http([string]$Method, [string]$Url, [string]$Body) {
  $req = [System.Net.HttpWebRequest]::Create([Uri]$Url)
  $req.Method = $Method; $req.AllowAutoRedirect = $false; $req.Timeout = 25000; $req.KeepAlive = $false
  $req.UserAgent = 'Mozilla/5.0 (compatible; NADOO/1.0)'
  if ($Method -eq 'POST' -and $Body) {
    $b = [Text.Encoding]::UTF8.GetBytes($Body); $req.ContentType = 'application/x-www-form-urlencoded; charset=UTF-8'; $req.ContentLength = $b.Length
    $s = $req.GetRequestStream(); $s.Write($b, 0, $b.Length); $s.Close()
  }
  try { $r = $req.GetResponse() } catch [System.Net.WebException] { $r = $_.Exception.Response; if (-not $r) { return [pscustomobject]@{ Status = 0; Body = $_.Exception.Message } } }
  $st = [int]$r.StatusCode
  $body = (New-Object IO.StreamReader($r.GetResponseStream())).ReadToEnd(); $r.Close()
  [pscustomobject]@{ Status = $st; Body = $body }
}
function Preview([string]$s, [int]$n = 220) { $p = ($s -replace '\s+', ' '); if ($p.Length -gt $n) { $p.Substring(0, $n) } else { $p } }

$sdRef = 'nadoo-probe'
$regSig = Sig ($sector + '100' + $cur + $pass)
$reg = Http 'POST' "$Base/webapi/Register" "sector=$sector&amount=100&currency=$cur&description=NADOO&fiscal_positions=1;100;6;NADOO&sd_ref=$sdRef&mode=1&signature=$([uri]::EscapeDataString($regSig))"
Write-Output "REGISTER: $($reg.Status) $(Preview $reg.Body)"
$id = ''
if ($reg.Body -match '<id>(\d+)</id>') { $id = $Matches[1] } elseif ($reg.Body -match '^\s*(\d+)\s*$') { $id = $Matches[1] }
Write-Output "ORDER_ID=$id"
if (-not $id) { exit 1 }

# Step 2: open SDPayInSBP page (mode=1 in query, not in signature)
$paySig = Sig ($sector + $id + $sdRef + $pass)
$sbpUrl = "$Base/webapi/b2puser/sd-services/SDPayInSBP?sector=$sector&id=$id&sd_ref=$sdRef&mode=1&signature=$([uri]::EscapeDataString($paySig))"
$page = Http 'GET' $sbpUrl
$title = ''
if ($page.Body -match '(?is)<title>(.*?)</title>') { $title = ($Matches[1] -replace '\s+', ' ').Trim() }
Write-Output "SDPAYINSBP: $($page.Status) len=$($page.Body.Length) title='$title' $(if ($page.Body -notmatch '(?i)<html') { Preview $page.Body })"
$opId = ''
if ($page.Body -match 'sbpOperationId:\s*(\d+)') { $opId = $Matches[1] }
Write-Output "SBP_OPERATION_ID=$opId"
$stUrl = ''
if ($page.Body -match '"(\\/SbpPaymentStatus\?[^"]+)"') { $stUrl = $Matches[1] -replace '\\/', '/' -replace '\\u0026', '&' }
if ($stUrl) { $st = Http 'GET' ($Base + $stUrl); Write-Output "SbpPaymentStatus(before): $($st.Status) $(Preview $st.Body 300)" }

# Step 3pre: order_id / qrc_id are signature-bearing params (their presence flips 109) -> try them signed
$qrc = ''
$ordPre = Http 'POST' "$Base/webapi/Order" "sector=$sector&id=$id&signature=$([uri]::EscapeDataString((Sig ($sector + $id + $pass))))"
if ($ordPre.Body -match '<name>qrcId</name>\s*<value>([^<]+)</value>') { $qrc = $Matches[1] }
$preTries = @(
  @("sector=$sector&order_id=$id&case_id=150&mode=1", (Sig ($sector + '150' + $id + $pass)), 'order_id, sig sector+case_id+order_id'),
  @("sector=$sector&order_id=$id&case_id=150&mode=1", (Sig ($sector + $id + $pass)), 'order_id, sig sector+order_id'),
  @("sector=$sector&order_id=$id&case_id=150&mode=1", (Sig ($id + '150' + $pass)), 'order_id, sig order_id+case_id'),
  @("sector=$sector&order_id=$id&case_id=150&mode=1", (Sig ($sector + $id + '150' + '1' + $pass)), 'order_id, sig sector+order_id+case_id+mode'),
  @("sector=$sector&order_id=$id&case_id=150&mode=1", (Sig ($sector + '1' + $id + '150' + $pass)), 'order_id, sig sector+mode+order_id+case_id'),
  @("sector=$sector&order_id=$id&case_id=150&mode=1", (SigMd5 ($sector + $id + '150' + $pass)), 'order_id, md5 sector+order_id+case_id'),
  @("sector=$sector&qrc_id=$qrc&case_id=150&mode=1", (Sig ($sector + '150' + $qrc + $pass)), 'qrc_id, sig sector+case_id+qrc_id'),
  @("sector=$sector&qrc_id=$qrc&case_id=150&mode=1", (Sig ($sector + $qrc + $pass)), 'qrc_id, sig sector+qrc_id'),
  @("sector=$sector&id=$id&order_id=$id&case_id=150&mode=1", (Sig ($sector + $id + '150' + $pass)), 'id+order_id, sig sector+order_id+case_id'),
  @("sector=$sector&id=$id&order_id=$id&case_id=150&mode=1", (Sig ($sector + $id + $id + '150' + $pass)), 'id+order_id, sig sector+id+order_id+case_id')
)
$preOk = $false
foreach ($t in $preTries) {
  $r = Http 'POST' "$Base/test/SBPTestCase" ($t[0] + "&signature=$([uri]::EscapeDataString($t[1]))")
  Write-Output ("SBPTestCase [{0}] -> {1} {2}" -f $t[2], $r.Status, (Preview $r.Body 300))
  if ($r.Body -notmatch '<code>10[19]</code>') { Write-Output ("ACCEPTED: " + $t[2]); $preOk = $true; break }
}
if ($preOk) {
  Start-Sleep -Seconds 3
  $ordAfter = Http 'POST' "$Base/webapi/Order" "sector=$sector&id=$id&signature=$([uri]::EscapeDataString((Sig ($sector + $id + $pass))))"
  Write-Output "ORDER after test case: $(Preview ([regex]::Replace($ordAfter.Body, '(?s)<signature>.*?</signature>', '[sig]')) 1500)"
  exit 0
}
if ($env:PAYGINE_PROBE_SHORT) { exit 0 }

# Step 3a: operation-id based variants on /test/SBPTestCase
if ($opId) {
  $opTries = @(
    @("sector=$sector&id=$opId&case_id=150&mode=1", (Sig ($sector + '150' + $pass)), 'id=opId, sig sector+case_id'),
    @("sector=$sector&id=$opId&case_id=150&mode=1", (Sig ($sector + $opId + '150' + $pass)), 'id=opId, sig sector+id+case_id'),
    @("sector=$sector&id=$id&operation=$opId&case_id=150&mode=1", (Sig ($sector + '150' + $pass)), 'id+operation, sig sector+case_id'),
    @("sector=$sector&id=$id&operation=$opId&case_id=150&mode=1", (Sig ($sector + $id + $opId + '150' + $pass)), 'id+operation, sig sector+id+operation+case_id'),
    @("sector=$sector&id=$id&operation_id=$opId&case_id=150&mode=1", (Sig ($sector + '150' + $pass)), 'id+operation_id, sig sector+case_id'),
    @("sector=$sector&operation=$opId&case_id=150&mode=1", (Sig ($sector + $opId + '150' + $pass)), 'operation only, sig sector+operation+case_id')
  )
  foreach ($t in $opTries) {
    $r = Http 'POST' "$Base/test/SBPTestCase" ($t[0] + "&signature=$([uri]::EscapeDataString($t[1]))")
    Write-Output ("SBPTestCase [{0}] -> {1} {2}" -f $t[2], $r.Status, (Preview $r.Body 200))
    if ($r.Body -notmatch '<code>10[19]</code>') { Write-Output 'ACCEPTED (operation variant)'; break }
  }
  if ($stUrl) { $st = Http 'GET' ($Base + $stUrl); Write-Output "SbpPaymentStatus(after): $($st.Status) $(Preview $st.Body 300)" }
}

# Step 3: /test/SBPTestCase signature variants
$variants = [ordered]@{
  'sha256 sector+case_id'             = (Sig ($sector + '150' + $pass))   # accepted by Paygine (2026-09-07)
  'sha256 sector+id+case_id'          = (Sig ($sector + $id + '150' + $pass))
  'sha256 sector+id'                  = (Sig ($sector + $id + $pass))
  'md5 sector+id+case_id'             = (SigMd5 ($sector + $id + '150' + $pass))
}
$accepted = ''
foreach ($k in $variants.Keys) {
  $body = "sector=$sector&id=$id&case_id=150&mode=1&signature=$([uri]::EscapeDataString($variants[$k]))"
  $r = Http 'POST' "$Base/test/SBPTestCase" $body
  Write-Output ("SBPTestCase [{0}] -> {1} {2}" -f $k, $r.Status, (Preview $r.Body))
  # code 109 = invalid signature (matched by code, not by Cyrillic text, so the file encoding does not matter)
  if ($r.Body -notmatch '<code>109</code>') { $accepted = $k; break }
}
Write-Output "ACCEPTED_SIGNATURE_LAYOUT=$accepted"

# Step 3b: signature sector+case_id is accepted but order lookup fails (code 101) -> find the order parameter name
$qrcId = ''; $uuid = ''; $reference = ''
$ord0 = Http 'POST' "$Base/webapi/Order" "sector=$sector&id=$id&signature=$([uri]::EscapeDataString((Sig ($sector + $id + $pass))))"
if ($ord0.Body -match '<name>qrcId</name>\s*<value>([^<]+)</value>') { $qrcId = $Matches[1] }
if ($ord0.Body -match '<name>uuid</name>\s*<value>([^<]+)</value>') { $uuid = $Matches[1] }
if ($ord0.Body -match '<reference>([^<]+)</reference>') { $reference = $Matches[1] }
Write-Output "qrcId=$qrcId uuid=$uuid reference=$reference"
$sigCase = Sig ($sector + '150' + $pass)
$paramTries = @(
  "sector=$sector&order_id=$id&case_id=150&mode=1",
  "sector=$sector&orderId=$id&case_id=150&mode=1",
  "sector=$sector&order=$id&case_id=150&mode=1",
  "sector=$sector&reference=$reference&case_id=150&mode=1",
  "sector=$sector&id=$id&reference=$reference&case_id=150&mode=1",
  "sector=$sector&qrcId=$qrcId&case_id=150&mode=1",
  "sector=$sector&qrc_id=$qrcId&case_id=150&mode=1",
  "sector=$sector&id=$qrcId&case_id=150&mode=1",
  "sector=$sector&uuid=$uuid&case_id=150&mode=1",
  "sector=$sector&id=$uuid&case_id=150&mode=1",
  "sector=$sector&operation=$id&case_id=150&mode=1",
  "sector=$sector&id=$id&case_id=150",
  "sector=$sector&id=$id&case=150&mode=1",
  "sector=$sector&id=$id&caseId=150&mode=1"
)
foreach ($p in $paramTries) {
  $r = Http 'POST' "$Base/test/SBPTestCase" ($p + "&signature=$([uri]::EscapeDataString($sigCase))")
  Write-Output ("SBPTestCase {0} -> {1} {2}" -f $p, $r.Status, (Preview $r.Body 200))
  if ($r.Body -notmatch '<code>10[19]</code>') { break }
}

# Step 4: order status
Start-Sleep -Seconds 3
$ordSig = Sig ($sector + $id + $pass)
$ord = Http 'POST' "$Base/webapi/Order" "sector=$sector&id=$id&signature=$([uri]::EscapeDataString($ordSig))"
Write-Output "ORDER: $($ord.Status) $(Preview ([regex]::Replace($ord.Body, '(?s)<signature>.*?</signature>', '[sig]')) 900)"
