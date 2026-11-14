# After SDPayInSBP session: try case_id on allowed endpoints. Password is not printed.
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
function Show-Preview([string]$body) {
  $p = [regex]::Replace([string]$body, '(?s)<signature>.*?</signature>', '[sig]')
  $p = [regex]::Replace($p, '\s+', ' ')
  if ($p.Length -gt 220) { $p = $p.Substring(0, 220) }
  return $p
}

$regSig = Get-Sha256HexB64 ($sector + '100' + $cur + $pass)
$reg = Invoke-WebRequest -Uri 'https://test.best2pay.net/webapi/Register' -Method POST -ContentType 'application/x-www-form-urlencoded; charset=UTF-8' -Body @{
  sector=$sector; amount='100'; currency=$cur; description='NADOO'; fiscal_positions='1;100;6;NADOO'; sd_ref='probe-sbp-2'; signature=$regSig
} -UseBasicParsing -TimeoutSec 25
if ($reg.Content -notmatch '<id>(\d+)</id>') { throw 'no id' }
$id = $Matches[1]
Write-Host "order_id=$id"

$paySig = Get-Sha256HexB64 ($sector + $id + 'probe-sbp-2' + $pass)
$sbpUrl = "https://test.best2pay.net/webapi/b2puser/sd-services/SDPayInSBP?sector=$sector&id=$id&sd_ref=probe-sbp-2&signature=$([uri]::EscapeDataString($paySig))"
$page = Invoke-WebRequest -Uri $sbpUrl -Method GET -UseBasicParsing -TimeoutSec 25
Write-Host ("sbp_len={0}" -f $page.Content.Length)

$ordSig = Get-Sha256HexB64 ($sector + $id + $pass)
$order = Invoke-WebRequest -Uri 'https://test.best2pay.net/webapi/Order' -Method POST -ContentType 'application/x-www-form-urlencoded; charset=UTF-8' -Body @{
  sector=$sector; id=$id; signature=$ordSig
} -UseBasicParsing -TimeoutSec 25
Write-Host ("order_preview={0}" -f (Show-Preview $order.Content))

$attempts = @(
  @{ name='SDPayInSBP+case POST sign id+sd'; path='/webapi/b2puser/sd-services/SDPayInSBP'; sign=($sector+$id+'probe-sbp-2'+$pass); form=@{ sector=$sector; id=$id; sd_ref='probe-sbp-2'; case_id='150' } },
  @{ name='SDPayInSBP+case POST sign id+case'; path='/webapi/b2puser/sd-services/SDPayInSBP'; sign=($sector+$id+'150'+$pass); form=@{ sector=$sector; id=$id; sd_ref='probe-sbp-2'; case_id='150' } },
  @{ name='SDPayInSBP+case POST sign id+sd+case'; path='/webapi/b2puser/sd-services/SDPayInSBP'; sign=($sector+$id+'probe-sbp-2'+'150'+$pass); form=@{ sector=$sector; id=$id; sd_ref='probe-sbp-2'; case_id='150' } },
  @{ name='QRLink+case'; path='/webapi/b2puser/sd-services/SDPayInSBPQRLink'; sign=($sector+$id+'probe-sbp-2'+$pass); form=@{ sector=$sector; id=$id; sd_ref='probe-sbp-2'; case_id='150' } },
  @{ name='Purchase+case'; path='/webapi/Purchase'; sign=($sector+$id+'150'+$pass); form=@{ sector=$sector; id=$id; case_id='150' } },
  @{ name='Complete+case'; path='/webapi/Complete'; sign=($sector+$id+'150'+$pass); form=@{ sector=$sector; id=$id; case_id='150' } }
)

foreach ($a in $attempts) {
  $form = @{}
  foreach ($k in $a.form.Keys) { $form[$k] = $a.form[$k] }
  $form['signature'] = Get-Sha256HexB64 $a.sign
  try {
    $resp = Invoke-WebRequest -Uri ('https://test.best2pay.net' + $a.path) -Method POST -ContentType 'application/x-www-form-urlencoded; charset=UTF-8' -Body $form -UseBasicParsing -TimeoutSec 25
    Write-Host ("OK {0} http={1} preview={2}" -f $a.name, [int]$resp.StatusCode, (Show-Preview $resp.Content))
  } catch {
    $code = $null; $body = ''
    if ($_.Exception.Response) {
      $code = [int]$_.Exception.Response.StatusCode
      try { $body = (New-Object IO.StreamReader($_.Exception.Response.GetResponseStream())).ReadToEnd() } catch {}
    }
    Write-Host ("ERR {0} http={1} preview={2}" -f $a.name, $code, (Show-Preview $body))
  }
}

$order2 = Invoke-WebRequest -Uri 'https://test.best2pay.net/webapi/Order' -Method POST -ContentType 'application/x-www-form-urlencoded; charset=UTF-8' -Body @{
  sector=$sector; id=$id; signature=$ordSig
} -UseBasicParsing -TimeoutSec 25
Write-Host ("order_after={0}" -f (Show-Preview $order2.Content))
