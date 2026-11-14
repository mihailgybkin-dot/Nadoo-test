# Inspect and fix CORS_ORIGINS inside running backend container.
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH

$DeployRoot = Split-Path $PSScriptRoot -Parent
$cfg = @{}
Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey -ConnectionTimeout 60

$remote = @'
cd /opt/nadoo/infra
echo '=== .env CORS ==='
grep '^CORS_ORIGINS=' .env || true
echo '=== container CORS ==='
docker compose -f docker-compose.yml -f docker-compose.prod.yml exec -T backend printenv CORS_ORIGINS || true
echo '=== recreate with --env-file ==='
docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --force-recreate --no-deps backend
sleep 8
docker compose -f docker-compose.yml -f docker-compose.prod.yml exec -T backend printenv CORS_ORIGINS || true
i=1
while [ "$i" -le 40 ]; do
  if docker compose -f docker-compose.yml -f docker-compose.prod.yml exec -T backend wget -q -O - http://localhost:8080/v1/actuator/health 2>/dev/null | grep -q UP; then
    echo HEALTH_OK
    exit 0
  fi
  i=$((i+1))
  sleep 3
done
echo HEALTH_TIMEOUT
exit 1
'@
$remote = $remote -replace "`r`n", "`n"

$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $remote -TimeOut 300
Write-Host $r.Output
if ($r.Error) { Write-Host $r.Error }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
if ($r.ExitStatus -ne 0) { throw "fix failed $($r.ExitStatus)" }
