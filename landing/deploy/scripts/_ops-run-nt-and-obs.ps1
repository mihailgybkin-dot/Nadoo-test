# NADOO: deploy observability, run load tests on VPS, collect reports.
# Usage: powershell -ExecutionPolicy Bypass -File landing/deploy/scripts/_ops-run-nt-and-obs.ps1
param(
  [switch]$SkipBackendDeploy,
  [switch]$SkipStress
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH -ErrorAction Stop

$DeployRoot = Split-Path $PSScriptRoot -Parent
$RepoRoot = (Resolve-Path (Join-Path $DeployRoot '..\..')).Path
$ProjectRoot = $RepoRoot
$InfraDir = Join-Path $RepoRoot 'aidd_solve_help\7_Frontend\infra'
$ObsDir = Join-Path $InfraDir 'observability'
$LoadDir = Join-Path $InfraDir 'load-tests'
$ReportsDir = Join-Path $env:TEMP 'nadoo-ops-reports'
New-Item -ItemType Directory -Force -Path $ReportsDir | Out-Null

$cfg = @{}
Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$VpsHost = $cfg['VPS_HOST']

function Invoke-Vps([string]$Command, [int]$Timeout = 120) {
  $s = $script:Session
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command $Command -TimeOut $Timeout
  return $r
}

function Write-Step([string]$Msg) {
  Write-Host "`n========== $Msg ==========" -ForegroundColor Cyan
}

$script:Session = New-SSHSession -ComputerName $VpsHost -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
$recon = @{}
$reconLines = @()

Write-Step 'Recon'
$r = Invoke-Vps 'curl -sf https://api.nadoo.ru/v1/actuator/health; echo; free -h | head -2; nproc'
$reconLines += $r.Output
$recon.health = ($r.Output -join ' ')

# Backup .env rate limits
Write-Step 'Backup .env'
Invoke-Vps 'cp /opt/nadoo/infra/.env /opt/nadoo/infra/.env.backup-nt-$(date +%Y%m%d%H%M)' | Out-Null
$r = Invoke-Vps 'grep -E "^RATE_LIMIT|^#.*RATE" /opt/nadoo/infra/.env 2>/dev/null; echo "---defaults: auth=30 upload=20 webhook=120---"'
$recon.rate_before = ($r.Output -join "`n")

Write-Step 'Temporary rate limits for NT'
Invoke-Vps @'
grep -v "^RATE_LIMIT_" /opt/nadoo/infra/.env > /tmp/nadoo-env.tmp && mv /tmp/nadoo-env.tmp /opt/nadoo/infra/.env
cat >> /opt/nadoo/infra/.env << 'EOF'
RATE_LIMIT_AUTH_PER_MIN=100000
RATE_LIMIT_UPLOAD_PER_MIN=100000
RATE_LIMIT_WEBHOOK_PER_MIN=100000
EOF
'@ | Out-Null

if (-not $SkipBackendDeploy) {
  Write-Step 'Deploy backend (prometheus permit + rate limits)'
  Remove-SSHSession -SessionId $script:Session.SessionId | Out-Null
  & (Join-Path $PSScriptRoot 'quick-deploy-backend.ps1')
  if ($LASTEXITCODE -ne 0 -and $LASTEXITCODE -ne $null) {
    Write-Host "quick-deploy exit code: $LASTEXITCODE (continuing if health OK)" -ForegroundColor Yellow
  }
  $script:Session = New-SSHSession -ComputerName $VpsHost -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
  Invoke-Vps 'cd /opt/nadoo/infra && docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --force-recreate backend' -Timeout 300 | Out-Null
  Start-Sleep -Seconds 30
}

# Upload observability + load tests
Write-Step 'Upload observability and k6 scripts'
$zipObs = Join-Path $env:TEMP 'nadoo-obs-load.zip'
if (Test-Path $zipObs) { Remove-Item -Force $zipObs }
$stage = Join-Path $env:TEMP "nadoo-obs-stage-$([guid]::NewGuid().ToString('n').Substring(0,6))"
New-Item -ItemType Directory -Force -Path $stage | Out-Null
Copy-Item -Recurse -Force $ObsDir (Join-Path $stage 'observability')
Copy-Item -Recurse -Force $LoadDir (Join-Path $stage 'load-tests')
Compress-Archive -Path (Join-Path $stage '*') -DestinationPath $zipObs -Force
Remove-Item -Recurse -Force $stage

$sf = New-SFTPSession -ComputerName $VpsHost -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
Set-SFTPItem -SessionId $sf.SessionId -Path $zipObs -Destination /root/ -Force
Remove-SFTPSession -SessionId $sf.SessionId | Out-Null
Invoke-Vps 'rm -rf /opt/nadoo/observability /opt/nadoo/load-tests; unzip -o /root/nadoo-obs-load.zip -d /opt/nadoo; test $? -le 1' -Timeout 60 | Out-Null

# Grafana password on server only
$grafanaPass = -join ((48..57) + (65..90) + (97..122) | Get-Random -Count 24 | ForEach-Object { [char]$_ })
Invoke-Vps "echo 'GRAFANA_ADMIN_PASSWORD=$grafanaPass' > /opt/nadoo/observability/.env.observability" | Out-Null
$recon.grafana_note = 'Password stored in /opt/nadoo/observability/.env.observability on VPS (not in repo)'

Write-Step 'Start observability stack'
Invoke-Vps 'cd /opt/nadoo/observability && docker compose -f docker-compose.observability.yml --env-file .env.observability up -d' -Timeout 180 | Out-Null
Start-Sleep -Seconds 15
$r = Invoke-Vps 'curl -sf http://127.0.0.1:9090/-/healthy; echo; curl -sf -o /dev/null -w "prom:%{http_code}" http://127.0.0.1:8080/v1/actuator/prometheus; echo' -Timeout 60
$recon.prometheus = ($r.Output -join ' ')

Write-Step 'Install k6'
Invoke-Vps @'
if ! command -v k6 >/dev/null 2>&1; then
  apt-get update -qq && apt-get install -y -qq gnupg ca-certificates curl
  install -m 0755 -d /etc/apt/keyrings
  curl -fsSL https://dl.k6.io/key.gpg -o /etc/apt/keyrings/k6-archive-keyring.gpg
  chmod a+r /etc/apt/keyrings/k6-archive-keyring.gpg
  echo "deb [signed-by=/etc/apt/keyrings/k6-archive-keyring.gpg] https://dl.k6.io/deb stable main" > /etc/apt/sources.list.d/k6.list
  apt-get update -qq && apt-get install -y -qq k6
fi
k6 version
'@ -Timeout 600 | Out-Null

Write-Step 'k6 smoke'
$r = Invoke-Vps 'cd /opt/nadoo/load-tests && k6 run --summary-export=/tmp/k6-smoke-summary.json smoke.js 2>&1 | tail -30' -Timeout 180
$recon.smoke = ($r.Output -join "`n")

Write-Step 'k6 500 VU (8 min)'
$r = Invoke-Vps 'cd /opt/nadoo/load-tests && k6 run --summary-export=/tmp/k6-500vu-summary.json --out json=/tmp/k6-500vu.json catalog-read-500vu.js 2>&1 | tee /tmp/k6-500vu.log | tail -40' -Timeout 900
$recon.k6_500_tail = ($r.Output -join "`n")

if (-not $SkipStress) {
  Write-Step 'k6 stress ramp (~45 min)'
  $r = Invoke-Vps 'cd /opt/nadoo/load-tests && k6 run --summary-export=/tmp/k6-stress-summary.json --out json=/tmp/k6-stress.json stress-ramp.js 2>&1 | tee /tmp/k6-stress.log | tail -50' -Timeout 7200
  $recon.k6_stress_tail = ($r.Output -join "`n")
}

Write-Step 'Grafana metrics snapshot'
$r = Invoke-Vps 'curl -sf "http://127.0.0.1:9090/api/v1/query?query=sum(rate(http_server_requests_seconds_count%5B1m%5D))" | head -c 800' -Timeout 30
$recon.prom_query = ($r.Output -join '')

Write-Step 'Restore .env rate limits'
Invoke-Vps 'if [ -f /opt/nadoo/infra/.env.backup-nt-* ]; then latest=$(ls -t /opt/nadoo/infra/.env.backup-nt-* | head -1); cp "$latest" /opt/nadoo/infra/.env; fi' | Out-Null
Invoke-Vps 'cd /opt/nadoo/infra && docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --force-recreate backend' -Timeout 300 | Out-Null
$r = Invoke-Vps 'grep -E "^RATE_LIMIT" /opt/nadoo/infra/.env 2>/dev/null || echo "restored: no RATE_LIMIT lines (defaults 30/20/120)"'
$recon.rate_after = ($r.Output -join "`n")

Write-Step 'Download k6 artifacts'
$sf = New-SFTPSession -ComputerName $VpsHost -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
$remoteFiles = @(
  '/tmp/k6-500vu-summary.json',
  '/tmp/k6-500vu.log',
  '/tmp/k6-stress-summary.json',
  '/tmp/k6-stress.log'
)
foreach ($rf in $remoteFiles) {
  $base = Split-Path $rf -Leaf
  $local = Join-Path $ReportsDir $base
  try {
    Get-SFTPItem -SessionId $sf.SessionId -Path $rf -Destination $ReportsDir -Force
  } catch {
    Write-Host "Skip download $rf : $_" -ForegroundColor Yellow
  }
}
Remove-SFTPSession -SessionId $sf.SessionId | Out-Null
Remove-SSHSession -SessionId $script:Session.SessionId | Out-Null

# Parse summaries and write reports
function Read-K6Summary([string]$Path) {
  if (-not (Test-Path $Path)) { return $null }
  $j = Get-Content $Path -Raw | ConvertFrom-Json
  $m = $j.metrics
  return [ordered]@{
    http_reqs = if ($m.http_reqs) { $m.http_reqs.values.count } else { $null }
    rps = if ($m.http_reqs) { [math]::Round($m.http_reqs.values.rate, 2) } else { $null }
    p95_ms = if ($m.http_req_duration) { [math]::Round($m.http_req_duration.values.'p(95)', 1) } else { $null }
    p99_ms = if ($m.http_req_duration) { [math]::Round($m.http_req_duration.values.'p(99)', 1) } else { $null }
    error_pct = if ($m.http_req_failed) { [math]::Round(100 * $m.http_req_failed.values.rate, 3) } else { $null }
    vus_max = if ($m.vus_max) { $m.vus_max.values.max } else { $null }
    duration_ms = $j.root_group -and $j.state.testRunDurationMs
  }
}

$s500 = Read-K6Summary (Join-Path $ReportsDir 'k6-500vu-summary.json')
$sStress = Read-K6Summary (Join-Path $ReportsDir 'k6-stress-summary.json')

$degradationNote = 'See k6-stress.log for steps where error_rate grew or p95 exceeded 3000ms'
if ($sStress) {
  $degradationNote = "Stress max VU: $($sStress.vus_max); error $($sStress.error_pct)% p95 $($sStress.p95_ms)ms RPS $($sStress.rps)"
}

$now = Get-Date -Format 'yyyy-MM-dd HH:mm'
$rateBefore = ($recon.rate_before -replace "`r?`n", '; ')
$rateAfter = ($recon.rate_after -replace "`r?`n", '; ')

$summaryLines = @(
  'NADOO Capacity Summary',
  "Date: $now",
  'Environment: https://api.nadoo.ru / https://app.nadoo.ru',
  "VPS: $VpsHost, 2 CPU, ~3.3 GB RAM",
  '',
  '=== 500 simultaneous users (catalog read) ===',
  "RPS: $($s500.rps)",
  "p95 latency: $($s500.p95_ms) ms",
  "p99 latency: $($s500.p99_ms) ms",
  "Error rate: $($s500.error_pct) %",
  "Total HTTP requests: $($s500.http_reqs)",
  '',
  '=== System limit (stress ramp) ===',
  $degradationNote,
  '',
  '=== Rate limits ===',
  "Before: $rateBefore",
  "After restore: $rateAfter",
  '',
  '=== Observability ===',
  "Grafana: ssh -L 3001:127.0.0.1:3001 root@$VpsHost then http://localhost:3001",
  'Password: /opt/nadoo/observability/.env.observability on VPS',
  '',
  'Recommendation: see 500 VU row; scale before marketing spikes.'
)
$summaryLines -join "`n" | Set-Content -Path (Join-Path $ProjectRoot 'NADOO_CAPACITY_SUMMARY.txt') -Encoding UTF8

$loadLines = @(
  '# NADOO Load Test Report',
  '',
  "**Date:** $now",
  '**Target:** https://api.nadoo.ru, https://app.nadoo.ru',
  "**Runner:** k6 on VPS ($VpsHost)",
  '**VPS:** 2 vCPU, 3.3 GiB RAM',
  '',
  '## Methodology',
  '- k6 on VPS, public read API only',
  '- Auth/write skipped on prod',
  '- Rate limits raised temporarily, restored after tests',
  '',
  '## Rate limits before',
  '```',
  $recon.rate_before,
  '```',
  '## Rate limits after restore',
  '```',
  $recon.rate_after,
  '```',
  '',
  '## 500 odnovremennyh polzovateley',
  "- Virtual users max: 500",
  "- RPS: $($s500.rps)",
  "- p95: $($s500.p95_ms) ms",
  "- p99: $($s500.p99_ms) ms",
  "- Error rate: $($s500.error_pct) %",
  "- Total requests: $($s500.http_reqs)",
  '',
  '## Predel sistemy (stress)',
  $degradationNote,
  "- Max VU: $($sStress.vus_max)",
  "- Peak RPS: $($sStress.rps)",
  "- p95 end: $($sStress.p95_ms) ms",
  "- Error rate: $($sStress.error_pct) %",
  '',
  '## Smoke tail',
  '```',
  $recon.smoke,
  '```'
)
$loadLines -join "`n" | Set-Content -Path (Join-Path $ProjectRoot 'NADOO_LOAD_TEST_REPORT.md') -Encoding UTF8

$obsLines = @(
  '# NADOO Observability Report',
  '',
  "**Date:** $now",
  "**Server:** $VpsHost",
  '',
  '## Stack on VPS: /opt/nadoo/observability/',
  '- Prometheus: 127.0.0.1:9090',
  '- Grafana: 127.0.0.1:3001',
  '- Scrape: http://backend:8080/v1/actuator/prometheus',
  '',
  "## SSH tunnel: ssh -L 3001:127.0.0.1:3001 -L 9090:127.0.0.1:9090 root@$VpsHost",
  'Login: admin, password in /opt/nadoo/observability/.env.observability',
  '',
  '## Prometheus check',
  '```',
  $recon.prometheus,
  '```'
)
$obsLines -join "`n" | Set-Content -Path (Join-Path $ProjectRoot 'NADOO_OBSERVABILITY_REPORT.md') -Encoding UTF8

$s500Json = if ($s500) { ($s500 | ConvertTo-Json -Compress) } else { '{}' }
$sStressJson = if ($sStress) { ($sStress | ConvertTo-Json -Compress) } else { '{}' }
@("<!DOCTYPE html><html><head><meta charset=utf-8><title>500 VU</title></head><body><h1>500 VU</h1><pre>$s500Json</pre></body></html>") | Set-Content -Path (Join-Path $ProjectRoot 'NADOO_LOAD_TEST_500VU.html') -Encoding UTF8
@("<!DOCTYPE html><html><head><meta charset=utf-8><title>Stress</title></head><body><h1>Stress</h1><pre>$sStressJson</pre></body></html>") | Set-Content -Path (Join-Path $ProjectRoot 'NADOO_LOAD_TEST_STRESS.html') -Encoding UTF8

Copy-Item -Force (Join-Path $ReportsDir 'k6-500vu-summary.json') (Join-Path $ProjectRoot 'NADOO_LOAD_TEST_500VU.json') -ErrorAction SilentlyContinue
Copy-Item -Force (Join-Path $ReportsDir 'k6-stress-summary.json') (Join-Path $ProjectRoot 'NADOO_LOAD_TEST_STRESS.json') -ErrorAction SilentlyContinue

Write-Host "`nDONE. Reports in $ProjectRoot" -ForegroundColor Green
Write-Host "500 VU: RPS=$($s500.rps) p95=$($s500.p95_ms)ms errors=$($s500.error_pct)%"
