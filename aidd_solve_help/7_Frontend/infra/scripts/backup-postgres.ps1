# Бэкап PostgreSQL (локальный docker-compose или внешний хост).
# Пример: .\backup-postgres.ps1
# Восстановление: psql -h localhost -p 5433 -U platform -d platform -f backup_YYYYMMDD.sql

param(
  [string]$Host = 'localhost',
  [int]$Port = 5433,
  [string]$User = 'platform',
  [string]$Database = 'platform',
  [string]$OutDir = (Join-Path $PSScriptRoot '..\backups')
)

$ErrorActionPreference = 'Stop'
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
$stamp = Get-Date -Format 'yyyyMMdd_HHmmss'
$outFile = Join-Path $OutDir "nadoo_${Database}_${stamp}.sql"

$env:PGPASSWORD = $env:POSTGRES_PASSWORD
if (-not $env:PGPASSWORD) { $env:PGPASSWORD = 'platform' }

Write-Host "Backup -> $outFile"
& pg_dump -h $Host -p $Port -U $User -d $Database -F p -f $outFile
if ($LASTEXITCODE -ne 0) { throw "pg_dump failed" }
Write-Host "Done."
