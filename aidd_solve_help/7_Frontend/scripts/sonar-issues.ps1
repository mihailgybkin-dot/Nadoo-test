param([switch]$Refresh)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
if (!$env:SONAR_TOKEN) { $env:SONAR_TOKEN = [Environment]::GetEnvironmentVariable('SONAR_TOKEN', 'User') }
if (!$env:SONAR_TOKEN) { throw 'Set SONAR_TOKEN first.' }

function Get-NadooSonarData([string]$Path) {
    Invoke-RestMethod -Uri "http://127.0.0.1:9000/api/$Path" -MaximumRedirection 0 -Headers @{
        Authorization = "Bearer $env:SONAR_TOKEN"
    }
}

foreach ($component in 'backend', 'frontend') {
    $key = "nadoo-$component"
    Push-Location (Join-Path $root $component)
    try {
        if ($Refresh) {
            if ($component -eq 'backend') {
                $maven = (Get-Command mvn.cmd -ErrorAction SilentlyContinue).Source
                if (!$maven) {
                    $maven = (Get-ChildItem "$env:USERPROFILE/.m2/wrapper/dists/apache-maven-3.9.11" -Recurse -Filter mvn.cmd |
                        Select-Object -First 1).FullName
                }
                if (!$maven) { throw 'Add Maven to PATH.' }
                & $maven -Pquality verify sonar:sonar | Out-Host
            } else {
                & npm.cmd run quality | Out-Host
            }
            if ($LASTEXITCODE -ne 0) { throw "Analysis failed for $key" }
        }
        $file = if ($component -eq 'backend') { 'target/sonar/report-task.txt' } else { '.scannerwork/report-task.txt' }
        if (Test-Path $file) {
            $id = (Get-Content $file | Where-Object { $_ -match '^ceTaskId=' }) -replace '^ceTaskId=', ''
            if ($id -notmatch '^[a-zA-Z0-9_-]+$') { throw "Invalid task ID for $key" }
            $deadline = (Get-Date).AddMinutes(5)
            do {
                $task = (Get-NadooSonarData "ce/task?id=$id").task
                if ($task.status -eq 'SUCCESS') { break }
                if ($task.status -notin 'PENDING','IN_PROGRESS' -or (Get-Date) -gt $deadline) {
                    throw "$key task $id - $($task.status)"
                }
                Start-Sleep -Seconds 3
            } while ($true)
        } elseif ($Refresh) { throw "Missing $file" }
        foreach ($scope in 'Overall Code', 'New Code') {
            $query = "issues/search?components=$key&resolved=false&facets=impactSoftwareQualities&ps=1"
            if ($scope -eq 'New Code') { $query += '&inNewCodePeriod=true' }
            $counts = (Get-NadooSonarData $query).facets.values
            [pscustomobject]@{
                Project = $key
                Scope = $scope
                Reliability = ($counts | Where-Object val -eq 'RELIABILITY').count
                Maintainability = ($counts | Where-Object val -eq 'MAINTAINABILITY').count
            }
        }
    } finally { Pop-Location }
}
