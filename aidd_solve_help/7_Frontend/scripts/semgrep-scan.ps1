<#
.SYNOPSIS
    Runs Semgrep SAST over the Nadoo backend and frontend.

.DESCRIPTION
    Semgrep is installed once into a local virtualenv (<repo>/.semgrep-venv):
        py -3 -m venv .semgrep-venv
        .semgrep-venv\Scripts\python.exe -m pip install semgrep

    Registry rulesets are pinned by name (see Get-SemgrepArgs); project-specific
    rules live in aidd_solve_help/7_Frontend/semgrep.yml and exclusions in
    aidd_solve_help/7_Frontend/.semgrepignore.

    Results: security_gate/semgrep/<scope>.json and <scope>.sarif.

.PARAMETER Scope
    all (default), backend or frontend.

.PARAMETER FailOn
    none (default) or error - exit 1 when a finding of that severity or higher
    is reported. Enable it once the baseline findings are triaged.

.EXAMPLE
    pwsh -File scripts/semgrep-scan.ps1

.EXAMPLE
    pwsh -File scripts/semgrep-scan.ps1 -Scope backend -FailOn error
#>
[CmdletBinding()]
param(
    [ValidateSet('all', 'backend', 'frontend')]
    [string]$Scope = 'all',

    [ValidateSet('none', 'error')]
    [string]$FailOn = 'none'
)

$ErrorActionPreference = 'Stop'

$projectRoot = Split-Path $PSScriptRoot -Parent
$repoRoot = Split-Path (Split-Path $projectRoot -Parent) -Parent
$reportsDir = Join-Path $repoRoot 'security_gate\semgrep'
New-Item -ItemType Directory -Force -Path $reportsDir | Out-Null

function Resolve-Semgrep {
    if ($env:SEMGREP_BIN -and (Test-Path $env:SEMGREP_BIN)) { return $env:SEMGREP_BIN }
    $venvBin = Join-Path $repoRoot '.semgrep-venv\Scripts\semgrep.exe'
    if (Test-Path $venvBin) { return $venvBin }
    $cmd = Get-Command semgrep -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    throw 'Semgrep not found. Create .semgrep-venv (py -3 -m venv .semgrep-venv; pip install semgrep) or set SEMGREP_BIN.'
}

function Get-SemgrepArgs([string]$OutputFile) {
    $rules = @(
        'p/java', 'p/typescript', 'p/javascript', 'p/react',
        'p/owasp-top-ten', 'p/secrets'
    )
    $args = @('scan', '--metrics=off', '--quiet', '--disable-version-check')
    foreach ($rule in $rules) { $args += @('--config', $rule) }
    $args += @('--config', (Join-Path $projectRoot 'semgrep.yml'))
    $format = if ($OutputFile -like '*.sarif') { '--sarif' } else { '--json' }
    $args += @($format, '--output', $OutputFile, '.')
    return $args
}

$semgrep = Resolve-Semgrep
$env:SEMGREP_SEND_METRICS = 'off'

$scopes = if ($Scope -eq 'all') { @('backend', 'frontend') } else { @($Scope) }
$totals = @{ error = 0; warning = 0; info = 0 }

foreach ($name in $scopes) {
    $target = Join-Path $projectRoot $name
    $json = Join-Path $reportsDir "$name.json"
    $sarif = Join-Path $reportsDir "$name.sarif"
    Write-Host "Semgrep: scanning $name ..." -ForegroundColor Cyan

    Push-Location $target
    try {
        & $semgrep @(Get-SemgrepArgs $json) | Out-Host
        & $semgrep @(Get-SemgrepArgs $sarif) | Out-Host
    } finally {
        Pop-Location
    }

    if (!(Test-Path $json)) { throw "Semgrep produced no JSON report for $name" }
    $report = Get-Content -Raw $json | ConvertFrom-Json
    foreach ($finding in @($report.results)) {
        $severity = "$($finding.extra.severity)".ToLowerInvariant()
        if ($totals.ContainsKey($severity)) { $totals[$severity]++ }
    }
    Write-Host ("  {0}: {1} finding(s)" -f $name, @($report.results).Count) -ForegroundColor Yellow
}

Write-Host ''
Write-Host ('Totals: ERROR={0} WARNING={1} INFO={2}' -f $totals.error, $totals.warning, $totals.info)
Write-Host "Reports: $reportsDir"

if ($FailOn -eq 'error' -and $totals.error -gt 0) {
    Write-Host "Gate failed: $($totals.error) ERROR-severity finding(s)." -ForegroundColor Red
    exit 1
}
exit 0
