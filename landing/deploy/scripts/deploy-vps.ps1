# Деплой лендинга на VPS по SSH (scp + опционально nginx reload).
param(
  [string] $EnvFile,
  [string] $ArchivePath,
  [switch] $SkipNginxReload
)

$ErrorActionPreference = 'Stop'
$DeployRoot = Split-Path $PSScriptRoot -Parent
if (-not $EnvFile) { $EnvFile = Join-Path $DeployRoot 'deploy.env' }
if (-not (Test-Path $EnvFile)) {
  throw "Create $EnvFile from deploy.env.example"
}

function Read-EnvFile($path) {
  $map = @{}
  Get-Content $path | ForEach-Object {
    $line = $_.Trim()
    if (-not $line -or $line.StartsWith('#')) { return }
    $i = $line.IndexOf('=')
    if ($i -lt 1) { return }
    $k = $line.Substring(0, $i).Trim()
    $v = $line.Substring($i + 1).Trim()
    $map[$k] = $v
  }
  return $map
}

$cfg = Read-EnvFile $EnvFile
foreach ($key in @('VPS_HOST', 'VPS_USER', 'VPS_LANDING_DIR')) {
  if (-not $cfg[$key]) { throw "Missing $key in $EnvFile" }
}

$port = if ($cfg['VPS_PORT']) { $cfg['VPS_PORT'] } else { '22' }
$remoteDir = $cfg['VPS_LANDING_DIR'].TrimEnd('/')

if (-not $ArchivePath) {
  & (Join-Path $PSScriptRoot 'package-landing.ps1') | Out-Null
  $dist = Join-Path $DeployRoot 'dist'
  $ArchivePath = Get-ChildItem $dist -Filter 'nadoo-landing-*.zip' | Sort-Object LastWriteTime -Descending | Select-Object -First 1 -ExpandProperty FullName
}
if (-not $ArchivePath -or -not (Test-Path $ArchivePath)) {
  throw 'Archive not found. Run package-landing.ps1 first.'
}

$scp = (Get-Command scp.exe -ErrorAction SilentlyContinue).Source
$ssh = (Get-Command ssh.exe -ErrorAction SilentlyContinue).Source
if (-not $scp -or -not $ssh) { throw 'OpenSSH (scp/ssh) required. Enable in Windows Optional Features.' }

$sshKey = $cfg['VPS_SSH_KEY']
if ($sshKey -and -not [IO.Path]::IsPathRooted($sshKey)) { $sshKey = Join-Path $DeployRoot $sshKey }
$sshArgs = @('-p', $port, '-o', 'StrictHostKeyChecking=accept-new', '-o', 'BatchMode=yes')
$scpArgs = @('-P', $port, '-o', 'StrictHostKeyChecking=accept-new', '-o', 'BatchMode=yes')
if ($sshKey -and (Test-Path -LiteralPath $sshKey)) {
  $sshArgs += @('-i', $sshKey)
  $scpArgs += @('-i', $sshKey)
}

$remoteZip = "/tmp/nadoo-landing.zip"
$target = "$($cfg['VPS_USER'])@$($cfg['VPS_HOST'])"

Write-Host "Upload archive -> $target:$remoteZip" -ForegroundColor Cyan
& $scp @scpArgs $ArchivePath "${target}:$remoteZip"
if ($LASTEXITCODE -ne 0) { throw "scp failed: $LASTEXITCODE" }

$remoteScript = @"
set -e
sudo mkdir -p '$remoteDir'
sudo rm -rf '$remoteDir'/*
sudo unzip -o '$remoteZip' -d '$remoteDir'
sudo chown -R www-data:www-data '$remoteDir' 2>/dev/null || sudo chown -R nginx:nginx '$remoteDir' 2>/dev/null || true
rm -f '$remoteZip'
echo 'Landing files:'
ls -la '$remoteDir' | head
"@

Write-Host 'Extract on server...' -ForegroundColor Cyan
& $ssh @sshArgs $target $remoteScript
if ($LASTEXITCODE -ne 0) { throw "ssh extract failed: $LASTEXITCODE" }

if (-not $SkipNginxReload) {
  $nginxConf = Join-Path $DeployRoot 'nginx\nadoo.ru.conf'
  if (Test-Path $nginxConf) {
    Write-Host 'Upload nginx config...' -ForegroundColor Cyan
    & $scp @scpArgs $nginxConf "${target}:/tmp/nadoo.ru.conf"
    $nginxScript = @'
if command -v nginx >/dev/null 2>&1; then
  sudo cp /tmp/nadoo.ru.conf /etc/nginx/sites-available/nadoo.ru
  sudo ln -sf /etc/nginx/sites-available/nadoo.ru /etc/nginx/sites-enabled/nadoo.ru
  sudo nginx -t && sudo systemctl reload nginx
  echo 'nginx reloaded'
else
  echo 'nginx not installed — skip reload'
fi
'@
    & $ssh @sshArgs $target $nginxScript
  }
}

Write-Host "VPS deploy done. Check: https://$($cfg['DOMAIN'] -replace '^$','nadoo.ru')/" -ForegroundColor Green
