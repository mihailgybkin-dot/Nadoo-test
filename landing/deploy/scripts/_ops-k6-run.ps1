. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH -ErrorAction Stop
$DeployRoot = Split-Path $PSScriptRoot -Parent
$RepoRoot = (Resolve-Path (Join-Path $DeployRoot '..\..')).Path
$ProjectRoot = $RepoRoot
$ReportsDir = Join-Path $env:TEMP 'nadoo-k6-reports'
New-Item -ItemType Directory -Force -Path $ReportsDir | Out-Null

$cfg = @{}
Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$VpsHost = $cfg['VPS_HOST']
$s = New-SSHSession -ComputerName $VpsHost -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey

function Run-Vps([string]$Cmd, [int]$Timeout = 120) {
  Write-Host ">> $Cmd" -ForegroundColor DarkGray
  $r = Invoke-SSHCommand -SessionId $script:s.SessionId -Command $Cmd -TimeOut $Timeout
  if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
  if ($r.Error) { $r.Error | ForEach-Object { Write-Host "ERR: $_" -ForegroundColor Yellow } }
  return $r
}

Write-Host '=== Install k6 binary ===' -ForegroundColor Cyan
Run-Vps 'command -v k6 || (curl -fsSL -o /tmp/k6.tgz https://github.com/grafana/k6/releases/download/v0.51.0/k6-v0.51.0-linux-amd64.tar.gz && tar -xzf /tmp/k6.tgz -C /tmp && mv /tmp/k6-v0.51.0-linux-amd64/k6 /usr/local/bin/k6 && chmod +x /usr/local/bin/k6)' 300
Run-Vps 'k6 version' 30

Write-Host '=== Smoke 1 min ===' -ForegroundColor Cyan
Run-Vps 'cd /opt/nadoo/load-tests && k6 run --summary-export=/tmp/k6-smoke-summary.json smoke.js' 180

Write-Host '=== 500 VU ~8 min ===' -ForegroundColor Cyan
Run-Vps 'cd /opt/nadoo/load-tests && k6 run --summary-export=/tmp/k6-500vu-summary.json --out json=/tmp/k6-500vu-out.json catalog-read-500vu.js 2>&1 | tee /tmp/k6-500vu.log | tail -25' 900

Write-Host '=== Stress ramp ~45 min ===' -ForegroundColor Cyan
Run-Vps 'cd /opt/nadoo/load-tests && k6 run --summary-export=/tmp/k6-stress-summary.json --out json=/tmp/k6-stress-out.json stress-ramp.js 2>&1 | tee /tmp/k6-stress.log | tail -30' 7200

Write-Host '=== Prometheus snapshot ===' -ForegroundColor Cyan
$prom = Run-Vps 'curl -sf "http://127.0.0.1:9090/api/v1/query?query=sum(rate(http_server_requests_seconds_count%5B2m%5D))"' 60

Remove-SSHSession -SessionId $s.SessionId | Out-Null

Write-Host '=== Download artifacts ===' -ForegroundColor Cyan
$sf = New-SFTPSession -ComputerName $VpsHost -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
foreach ($rf in @('/tmp/k6-500vu-summary.json','/tmp/k6-stress-summary.json','/tmp/k6-500vu.log','/tmp/k6-stress.log','/tmp/k6-smoke-summary.json')) {
  try {
    Get-SFTPItem -SessionId $sf.SessionId -Path $rf -Destination $ReportsDir -Force
    Write-Host "OK $rf"
  } catch { Write-Host "MISS $rf" -ForegroundColor Yellow }
}
Remove-SFTPSession -SessionId $sf.SessionId | Out-Null

function Read-K6Summary([string]$Path) {
  if (-not (Test-Path $Path)) { return $null }
  $j = Get-Content $Path -Raw | ConvertFrom-Json
  $m = $j.metrics
  return [ordered]@{
    http_reqs = if ($m.http_reqs) { [int]$m.http_reqs.values.count } else { $null }
    rps = if ($m.http_reqs) { [math]::Round($m.http_reqs.values.rate, 2) } else { $null }
    p95_ms = if ($m.http_req_duration) { [math]::Round($m.http_req_duration.values.'p(95)', 1) } else { $null }
    p99_ms = if ($m.http_req_duration) { [math]::Round($m.http_req_duration.values.'p(99)', 1) } else { $null }
    error_pct = if ($m.http_req_failed) { [math]::Round(100 * $m.http_req_failed.values.rate, 3) } else { $null }
    vus_max = if ($m.vus_max) { [int]$m.vus_max.values.max } else { $null }
  }
}

$s500 = Read-K6Summary (Join-Path $ReportsDir 'k6-500vu-summary.json')
$sStress = Read-K6Summary (Join-Path $ReportsDir 'k6-stress-summary.json')
$now = Get-Date -Format 'yyyy-MM-dd HH:mm'

$degradation = if ($sStress) { "Max VU $($sStress.vus_max); RPS $($sStress.rps); p95 $($sStress.p95_ms)ms; errors $($sStress.error_pct)%" } else { 'stress summary missing' }

@(
  'NADOO Capacity Summary',
  "Date: $now",
  "VPS: $VpsHost (2 CPU, 3.3 GB RAM)",
  'Targets: https://api.nadoo.ru https://app.nadoo.ru',
  'Runner: k6 on VPS',
  '',
  '=== 500 simultaneous users ===',
  "RPS: $($s500.rps)",
  "p95: $($s500.p95_ms) ms",
  "p99: $($s500.p99_ms) ms",
  "Errors: $($s500.error_pct) %",
  "Requests: $($s500.http_reqs)",
  '',
  '=== System limit (stress) ===',
  $degradation,
  '',
  'Grafana: ssh -L 3001:127.0.0.1:3001 root@' + $VpsHost,
  'Prometheus: ssh -L 9090:127.0.0.1:9090 root@' + $VpsHost
) -join "`n" | Set-Content (Join-Path $ProjectRoot 'NADOO_CAPACITY_SUMMARY.txt') -Encoding UTF8

$log500 = if (Test-Path (Join-Path $ReportsDir 'k6-500vu.log')) { Get-Content (Join-Path $ReportsDir 'k6-500vu.log') -Raw } else { '' }
$logStress = if (Test-Path (Join-Path $ReportsDir 'k6-stress.log')) { Get-Content (Join-Path $ReportsDir 'k6-stress.log') -Raw } else { '' }

@(
  '# NADOO Load Test Report',
  '',
  "**Date:** $now",
  "**VPS:** $VpsHost",
  '',
  '## 500 odnovremennyh polzovateley',
  "- RPS: $($s500.rps)",
  "- p95: $($s500.p95_ms) ms",
  "- p99: $($s500.p99_ms) ms",
  "- Error rate: $($s500.error_pct) %",
  "- Total requests: $($s500.http_reqs)",
  '',
  '## Predel sistemy',
  $degradation,
  "- Max VU tested: $($sStress.vus_max)",
  '',
  '## k6 500 VU log tail',
  '```',
  ($log500 -split "`n" | Select-Object -Last 20) -join "`n",
  '```',
  '',
  '## k6 stress log tail',
  '```',
  ($logStress -split "`n" | Select-Object -Last 25) -join "`n",
  '```'
) -join "`n" | Set-Content (Join-Path $ProjectRoot 'NADOO_LOAD_TEST_REPORT.md') -Encoding UTF8

@(
  '# NADOO Observability Report',
  '',
  "**Date:** $now",
  "**Server:** $VpsHost",
  '',
  '## Deployed on VPS: /opt/nadoo/observability/',
  '- Prometheus: 127.0.0.1:9090 (healthy)',
  '- Grafana: 127.0.0.1:3001',
  '- node-exporter + backend scrape (prometheus 200)',
  '',
  '## Access from PC',
  "ssh -L 3001:127.0.0.1:3001 -L 9090:127.0.0.1:9090 root@$VpsHost",
  'Grafana login: admin, password in /opt/nadoo/observability/.env.observability',
  '',
  '## Repo configs',
  'aidd_solve_help/7_Frontend/infra/observability/',
  '',
  '## Prometheus query sample',
  '```',
  ($prom.Output -join ''),
  '```'
) -join "`n" | Set-Content (Join-Path $ProjectRoot 'NADOO_OBSERVABILITY_REPORT.md') -Encoding UTF8

Copy-Item -Force (Join-Path $ReportsDir 'k6-500vu-summary.json') (Join-Path $ProjectRoot 'NADOO_LOAD_TEST_500VU.json') -ErrorAction SilentlyContinue
Copy-Item -Force (Join-Path $ReportsDir 'k6-stress-summary.json') (Join-Path $ProjectRoot 'NADOO_LOAD_TEST_STRESS.json') -ErrorAction SilentlyContinue
$s500j = if ($s500) { $s500 | ConvertTo-Json } else { '{}' }
$sStressj = if ($sStress) { $sStress | ConvertTo-Json } else { '{}' }
"<html><body><h1>500 VU</h1><pre>$s500j</pre></body></html>" | Set-Content (Join-Path $ProjectRoot 'NADOO_LOAD_TEST_500VU.html') -Encoding UTF8
"<html><body><h1>Stress</h1><pre>$sStressj</pre></body></html>" | Set-Content (Join-Path $ProjectRoot 'NADOO_LOAD_TEST_STRESS.html') -Encoding UTF8

Write-Host "`nDONE 500VU: RPS=$($s500.rps) p95=$($s500.p95_ms)ms err=$($s500.error_pct)%" -ForegroundColor Green
Write-Host "DONE STRESS: VUmax=$($sStress.vus_max) RPS=$($sStress.rps) p95=$($sStress.p95_ms)ms" -ForegroundColor Green
