# Apply owner admin + full verification on VPS Postgres (immediate).
$ErrorActionPreference = 'Stop'
Import-Module Posh-SSH

$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..\..\..')).Path
$DeployEnv = Join-Path $RepoRoot 'landing\deploy\deploy.env'
$cfg = @{}
Get-Content $DeployEnv -Encoding UTF8 | ForEach-Object {
  $line = $_.Trim()
  if (-not $line -or $line.StartsWith('#')) { return }
  $i = $line.IndexOf('=')
  if ($i -lt 1) { return }
  $cfg[$line.Substring(0, $i).Trim()] = $line.Substring($i + 1).Trim()
}

$pw = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object System.Management.Automation.PSCredential($cfg['VPS_USER'], $pw)
$session = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -AcceptKey -ErrorAction Stop

$sql = @'
UPDATE users
SET role = 'ADMIN',
    verification_status = 'verified',
    verification_level = 3,
    email_verified = true,
    email_verified_at = COALESCE(email_verified_at, NOW()),
    account_type = 'legal_entity',
    pep_consent_at = COALESCE(pep_consent_at, NOW()),
    account_status = 'active'
WHERE LOWER(email) = LOWER('mihailgybkin@mail.ru');

INSERT INTO user_consents (id, user_id, document_type, document_version, accepted_at)
SELECT gen_random_uuid(), u.id, d.doc_type, '1.1', NOW()
FROM users u
CROSS JOIN (VALUES
    ('privacy_policy'),
    ('pd_consent'),
    ('public_offer'),
    ('listing_rules'),
    ('pep_consent'),
    ('marketing')
) AS d(doc_type)
WHERE LOWER(u.email) = LOWER('mihailgybkin@mail.ru')
  AND NOT EXISTS (
      SELECT 1 FROM user_consents c
      WHERE c.user_id = u.id AND c.document_type = d.doc_type
  );

INSERT INTO offers (id, user_id, signed_at, document_version)
SELECT gen_random_uuid(), u.id, NOW(), '1.1'
FROM users u
WHERE LOWER(u.email) = LOWER('mihailgybkin@mail.ru')
  AND NOT EXISTS (SELECT 1 FROM offers o WHERE o.user_id = u.id);

INSERT INTO subscriptions (id, user_id, status, amount_rub, period_start, period_end, created_at, yookassa_payment_id)
SELECT gen_random_uuid(), u.id, 'active', 299.00, NOW(), NOW() + INTERVAL '10 years', NOW(), 'bootstrap-owner'
FROM users u
WHERE LOWER(u.email) = LOWER('mihailgybkin@mail.ru')
  AND NOT EXISTS (
      SELECT 1 FROM subscriptions s
      WHERE s.user_id = u.id AND s.status = 'active'
        AND (s.period_end IS NULL OR s.period_end > NOW())
  );

SELECT email, role, verification_level, verification_status, email_verified, account_type
FROM users WHERE LOWER(email) = LOWER('mihailgybkin@mail.ru');
'@

$b64 = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($sql))
$cmd = "echo $b64 | base64 -d > /tmp/owner_admin.sql && docker exec -i infra-postgres-1 psql -U platform -d platform < /tmp/owner_admin.sql && rm -f /tmp/owner_admin.sql"
$result = Invoke-SSHCommand -SessionId $session.SessionId -Command $cmd -TimeOut 120
Write-Output "EXIT=$($result.ExitStatus)"
Write-Output ($result.Output -join "`n")
if ($result.Error) { Write-Output ("ERR: " + ($result.Error -join "`n")) }

Remove-SSHSession -SessionId $session.SessionId | Out-Null
if ($result.ExitStatus -ne 0) { exit $result.ExitStatus }
