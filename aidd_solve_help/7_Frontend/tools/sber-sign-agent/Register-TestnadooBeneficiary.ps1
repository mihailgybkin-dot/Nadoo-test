$ErrorActionPreference = 'Stop'
$body = '{"email":"testnadoo@mail.ru","password":"TestNadoo2026!"}'
$login = Invoke-RestMethod -Uri 'https://api.nadoo.ru/v1/auth/login-password' -Method Post -ContentType 'application/json' -Body $body -TimeoutSec 30
$h = @{ Authorization = "Bearer $($login.access_token)" }
$regObj = [ordered]@{
  inn = '987654321123'
  payout_type = 'card'
  payout_destination = '1111111111111111'
  email = 'testnadoo@mail.ru'
  first_name = 'Ivan'
  last_name = 'Testov'
  middle_name = 'Petrovich'
  phone = '+79035550102'
  account_number = '40702810538000118102'
  bank_bic = '044525225'
  bank_corr_account = '30101810400000000225'
  bank_name = 'PAO Sberbank'
}
$bytes = [Text.Encoding]::UTF8.GetBytes(($regObj | ConvertTo-Json))
try {
  $r2 = Invoke-RestMethod -Uri 'https://api.nadoo.ru/v1/wallet/beneficiary/register' -Method Post -Headers $h -ContentType 'application/json; charset=utf-8' -Body $bytes -TimeoutSec 90
  Write-Host 'REGISTER:' ($r2 | ConvertTo-Json -Compress)
} catch {
  Write-Host 'FAIL:' $_.Exception.Message
  if ($_.ErrorDetails) { Write-Host $_.ErrorDetails.Message }
}
Start-Sleep 5
$st = Invoke-RestMethod -Uri 'https://api.nadoo.ru/v1/wallet/beneficiary/status' -Headers $h -TimeoutSec 60
Write-Host 'STATUS:' ($st | ConvertTo-Json -Compress)
