$ErrorActionPreference = 'Stop'
$login = Invoke-RestMethod -Uri 'https://api.nadoo.ru/v1/auth/login-password' -Method Post -ContentType 'application/json' -Body '{"email":"testnadoo@mail.ru","password":"TestNadoo2026!"}' -TimeoutSec 30
$h = @{ Authorization = "Bearer $($login.access_token)" }
$listings = Invoke-RestMethod -Uri 'https://api.nadoo.ru/v1/rental-listings' -Headers $h -TimeoutSec 30
$arr = @()
if ($listings -is [System.Array]) { $arr = $listings }
elseif ($listings.items) { $arr = $listings.items }
elseif ($listings.content) { $arr = $listings.content }
Write-Host ("listings_count=" + $arr.Count)
$open = $arr | Where-Object { $_.listing_status -eq 'open' -or $_.status -eq 'open' } | Select-Object -First 1
if (-not $open) { $open = $arr | Select-Object -First 1 }
if (-not $open) { throw 'no rental listings' }
$id = $open.id
Write-Host "using listing $id title=$($open.title)"
$dealBody = @{ deal_type = 'rental'; listing_id = $id; rental_period_mode = 'daily' } | ConvertTo-Json
try {
  $deal = Invoke-RestMethod -Uri 'https://api.nadoo.ru/v1/deals' -Method Post -Headers $h -ContentType 'application/json' -Body $dealBody -TimeoutSec 90
  Write-Host 'DEAL:' ($deal | ConvertTo-Json -Compress -Depth 6)
  $dealId = $deal.id
  if ($dealId) {
    $pay = Invoke-RestMethod -Uri "https://api.nadoo.ru/v1/deals/$dealId/escrow/pay" -Method Post -Headers $h -ContentType 'application/json' -Body '{}' -TimeoutSec 90
    Write-Host 'PAY:' ($pay | ConvertTo-Json -Compress -Depth 6)
  }
} catch {
  Write-Host 'FAIL:' $_.Exception.Message
  if ($_.ErrorDetails) { Write-Host $_.ErrorDetails.Message }
}
