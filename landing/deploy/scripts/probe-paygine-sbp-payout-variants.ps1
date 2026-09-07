# Probe SDPayOutSBPPrecheck signature variants + PAN-only SDPayOut on an existing piggy (deal sd_ref).
# Uses infra/.env.vps. Password never printed. Requires local reachability to test.best2pay.net.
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
$bank = if ($cfg['PAYGINE_SBP_BANK_ID']) { $cfg['PAYGINE_SBP_BANK_ID'] } else { '1crt88888881' }
$phone = if ($cfg['PAYGINE_TEST_SBP_PHONE']) { $cfg['PAYGINE_TEST_SBP_PHONE'] } else { '70115110123' }
$sdRef = if ($env:PAYGINE_PROBE_SD_REF) { $env:PAYGINE_PROBE_SD_REF } else { 'b404eb76-78e2-4b0f-96cc-5bbc8a757735' }

function Sig([string]$s) {
  $sha = [System.Security.Cryptography.SHA256]::Create()
  $hex = -join ($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($s)) | ForEach-Object { $_.ToString('x2') })
  [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($hex))
}
function Http([string]$Method, [string]$Url, [string]$Body) {
  $req = [System.Net.HttpWebRequest]::Create([Uri]$Url)
  $req.Method = $Method; $req.AllowAutoRedirect = $false; $req.Timeout = 25000; $req.KeepAlive = $false
  $req.UserAgent = 'NADOO-probe/1.0'
  if ($Method -eq 'POST' -and $Body) {
    $b = [Text.Encoding]::UTF8.GetBytes($Body)
    $req.ContentType = 'application/x-www-form-urlencoded; charset=UTF-8'
    $req.ContentLength = $b.Length
    $s = $req.GetRequestStream(); $s.Write($b, 0, $b.Length); $s.Close()
  }
  try { $r = $req.GetResponse() } catch [System.Net.WebException] {
    $r = $_.Exception.Response
    if (-not $r) { return [pscustomobject]@{ Status = 0; Body = $_.Exception.Message } }
  }
  $st = [int]$r.StatusCode
  $body = (New-Object IO.StreamReader($r.GetResponseStream())).ReadToEnd(); $r.Close()
  [pscustomobject]@{ Status = $st; Body = $body }
}
function Preview([string]$t, [int]$n = 280) {
  $p = [regex]::Replace($t, '(?s)<signature>.*?</signature>', '[sig]')
  $p = ($p -replace '\s+', ' ')
  if ($p.Length -gt $n) { $p.Substring(0, $n) } else { $p }
}

Write-Output "SD_REF=$sdRef PHONE=$phone BANK=$bank"
$bal = Http 'POST' 'https://test.best2pay.net/webapi/b2puser/sd-services/SDGetBalance' ("sector=$sector&sd_ref=$([uri]::EscapeDataString($sdRef))&signature=$([uri]::EscapeDataString((Sig ($sector + $sdRef + $pass))))")
Write-Output "BALANCE: $($bal.Status) $(Preview $bal.Body)"

# Register payout order 1 RUB (or use available balance snippet)
$amountKop = '100'
$desc = 'NADOO'
$regSig = Sig ($sector + $amountKop + $cur + $pass)
$regBody = "sector=$sector&amount=$amountKop&currency=$cur&description=$desc&fiscal_positions=1;$amountKop;6;NADOO&sd_ref=$([uri]::EscapeDataString($sdRef))&signature=$([uri]::EscapeDataString($regSig))"
$reg = Http 'POST' 'https://test.best2pay.net/webapi/Register' $regBody
$id = ''
if ($reg.Body -match '<id>(\d+)</id>') { $id = $Matches[1] } elseif ($reg.Body -match '^\s*(\d+)\s*$') { $id = $Matches[1] }
Write-Output "REGISTER_PAYOUT: $($reg.Status) id=$id $(Preview $reg.Body 160)"
if (-not $id) { exit 1 }

$variants = @(
  @{ n = 'phone+bank+amt+cur (current code)'; sig = (Sig ($sector + $id + $phone + $bank + $amountKop + $cur + $pass)) },
  @{ n = 'empty token + phone+bank+amt+cur'; sig = (Sig ($sector + $id + '' + $phone + $bank + $amountKop + $cur + $pass)) },
  @{ n = 'token+phone+bank+amt+fee+cur (empty tok/fee)'; sig = (Sig ($sector + $id + '' + $phone + $bank + $amountKop + '' + $cur + $pass)) },
  @{ n = 'id+sd_ref+phone+bank+amt+cur'; sig = (Sig ($sector + $id + $sdRef + $phone + $bank + $amountKop + $cur + $pass)) },
  @{ n = 'sd_ref+phone+bank+amt+cur'; sig = (Sig ($sector + $sdRef + $phone + $bank + $amountKop + $cur + $pass)) },
  @{ n = 'phone+bank+amt only'; sig = (Sig ($sector + $id + $phone + $bank + $amountKop + $pass)) }
)
foreach ($v in $variants) {
  $body = "sector=$sector&id=$id&sd_ref=$([uri]::EscapeDataString($sdRef))&phone=$phone&bank_id=$([uri]::EscapeDataString($bank))&amount=$amountKop&currency=$cur&description=NADOO&signature=$([uri]::EscapeDataString($v.sig))"
  $r = Http 'POST' 'https://test.best2pay.net/webapi/b2puser/sd-services/SDPayOutSBPPrecheck' $body
  Write-Output ("PRECHECK [{0}] -> {1} {2}" -f $v.n, $r.Status, (Preview $r.Body 220))
  if ($r.Body -match 'precheck_id') { Write-Output 'ACCEPTED_PRECHECK'; break }
}

# PAN-only SDPayOut (no token) — test MIR 0007
$pan = '2200019999000007'
$uk = 'nprobe' + (Get-Random -Maximum 99999)
$reg2Sig = Sig ($sector + $amountKop + $cur + $pass)
$reg2 = Http 'POST' 'https://test.best2pay.net/webapi/Register' "sector=$sector&amount=$amountKop&currency=$cur&description=NADOO&fiscal_positions=1;$amountKop;6;NADOO&sd_ref=$([uri]::EscapeDataString($sdRef))&signature=$([uri]::EscapeDataString($reg2Sig))"
$id2 = ''
if ($reg2.Body -match '<id>(\d+)</id>') { $id2 = $Matches[1] } elseif ($reg2.Body -match '^\s*(\d+)\s*$') { $id2 = $Matches[1] }
Write-Output "REGISTER_CARD_OUT: id=$id2"
if ($id2) {
  $outSig = Sig ($sector + $id2 + $pan + $amountKop + $cur + $sdRef + $uk + $pass)
  $outBody = "sector=$sector&id=$id2&pan=$pan&amount=$amountKop&currency=$cur&sd_ref=$([uri]::EscapeDataString($sdRef))&unique_key=$uk&signature=$([uri]::EscapeDataString($outSig))"
  $out = Http 'POST' 'https://test.best2pay.net/webapi/b2puser/sd-services/SDPayOut' $outBody
  Write-Output "SDPayOut PAN-only: $($out.Status) $(Preview $out.Body 300)"
}
