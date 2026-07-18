try {
  $h = Invoke-WebRequest -Uri 'https://api.nadoo.ru/v1/actuator/health' -UseBasicParsing -TimeoutSec 25
  Write-Host "health: $($h.StatusCode) $($h.Content)"
} catch {
  Write-Host "health error: $($_.Exception.Message)"
}
try {
  $w = Invoke-WebRequest -Uri 'https://api.nadoo.ru/v1/payments/yookassa-webhook' -Method POST -Body '{"event":"payment.canceled"}' -ContentType 'application/json' -UseBasicParsing -TimeoutSec 25
  Write-Host "webhook: $($w.StatusCode)"
} catch {
  $code = $_.Exception.Response.StatusCode.value__
  Write-Host "webhook: HTTP $code $($_.Exception.Message)"
}
