# Reverse tunnel via OpenSSH: VPS 172.17.0.1:9443 -> this PC -> test.best2pay.net:443
# Prefer this when Posh-SSH ForwardedPortRemote accepts TCP but does not forward TLS.
$ErrorActionPreference = 'Stop'

$mutex = New-Object System.Threading.Mutex($false, 'Global\NadooPaygineTestTunnel')
$owned = $false
try {
  $owned = $mutex.WaitOne(0)
} catch [System.Threading.AbandonedMutexException] {
  $owned = $true
}
if (-not $owned) {
  Write-Host "Stopping previous Paygine tunnel holder..."
  $self = $PID
  Get-CimInstance Win32_Process | Where-Object {
    $_.ProcessId -ne $self -and $_.CommandLine -and (
      $_.CommandLine -match 'start-paygine-test-tunnel-vps\.ps1' -or
      $_.CommandLine -match 'start-paygine-tunnel-openssh\.ps1' -or
      ($_.CommandLine -match 'ssh\.exe' -and $_.CommandLine -match '9443:test\.best2pay\.net')
    )
  } | ForEach-Object {
    try { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue } catch {}
  }
  Start-Sleep -Seconds 2
  try {
    $owned = $mutex.WaitOne(5000)
  } catch [System.Threading.AbandonedMutexException] {
    $owned = $true
  }
  if (-not $owned) {
    throw 'Could not acquire Paygine tunnel mutex'
  }
}

$DeployRoot = Split-Path $PSScriptRoot -Parent
$cfg = @{}
Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim() }
}
if (-not $cfg['VPS_HOST']) {
  throw 'Missing VPS_HOST in deploy.env'
}
. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
$user = if ($cfg['VPS_USER']) { $cfg['VPS_USER'] } else { 'root' }
$port = if ($cfg['VPS_PORT']) { $cfg['VPS_PORT'] } else { '22' }

Import-Module Posh-SSH -ErrorAction Stop
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($user, $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey -ConnectionTimeout 40
$prep = @'
set +e
if ! grep -q "^GatewayPorts" /etc/ssh/sshd_config; then
  echo "GatewayPorts clientspecified" >> /etc/ssh/sshd_config
  systemctl reload ssh 2>/dev/null || systemctl reload sshd 2>/dev/null || true
fi
ufw allow from 172.16.0.0/12 to any port 9443 proto tcp >/dev/null 2>&1 || true
ENV=/opt/nadoo/infra/.env
if [ -f "$ENV" ]; then
  grep -q "^PAYGINE_CONNECT_HOST=" "$ENV" || echo "PAYGINE_CONNECT_HOST=host.docker.internal" >> "$ENV"
  grep -q "^PAYGINE_CONNECT_PORT=" "$ENV" || echo "PAYGINE_CONNECT_PORT=9443" >> "$ENV"
  sed -i "s/^PAYGINE_CONNECT_HOST=.*/PAYGINE_CONNECT_HOST=host.docker.internal/" "$ENV"
  sed -i "s/^PAYGINE_CONNECT_PORT=.*/PAYGINE_CONNECT_PORT=9443/" "$ENV"
fi
ss -lntp 2>/dev/null | grep -q ":9443" && fuser -k 9443/tcp >/dev/null 2>&1 || true
echo DOCKER_IP=$(ip -4 addr show docker0 | awk "/inet / {print \$2}" | cut -d/ -f1)
'@
$prep = $prep -replace "`r", ""
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $prep -TimeOut 30
$r.Output | ForEach-Object { Write-Host $_ }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
$dockerIp = ($r.Output | Where-Object { $_ -match '^DOCKER_IP=' }) -replace '^DOCKER_IP=', ''
if (-not $dockerIp) { $dockerIp = '172.17.0.1' }
$dockerIp = $dockerIp.Trim()

$ssh = Join-Path $env:SystemRoot 'System32\OpenSSH\ssh.exe'
if (-not (Test-Path $ssh)) { $ssh = 'ssh.exe' }

$backoff = 5
try {
  while ($true) {
    try {
      Write-Host ("{0:HH:mm:ss} OpenSSH connecting {1} ..." -f (Get-Date), $cfg['VPS_HOST'])
      $sshArgs = @(
        '-N',
        '-i', $global:NadooDeployKey,
        '-o', 'BatchMode=yes',
        '-o', 'IPQoS=none',
        '-o', 'StrictHostKeyChecking=accept-new',
        '-o', 'ServerAliveInterval=30',
        '-o', 'ServerAliveCountMax=3',
        '-o', 'ExitOnForwardFailure=yes',
        '-p', "$port",
        '-R', "${dockerIp}:9443:test.best2pay.net:443",
        "${user}@$($cfg['VPS_HOST'])"
      )
      # Windows PowerShell 5.1 Start-Process re-splits an argument array on spaces.
      $argLine = ($sshArgs | ForEach-Object {
        if ($_ -match '[\s"]') { '"' + ($_ -replace '"', '\"') + '"' } else { $_ }
      }) -join ' '
      Write-Host ("{0:HH:mm:ss} Paygine tunnel up: VPS {1}:9443 -> test.best2pay.net:443 (OpenSSH)" -f (Get-Date), $dockerIp)
      $p = Start-Process -FilePath $ssh -ArgumentList $argLine -PassThru -WindowStyle Hidden -Wait
      Write-Host ("{0:HH:mm:ss} ssh exited code={1}, reconnecting" -f (Get-Date), $p.ExitCode)
      $backoff = 5
    } catch {
      Write-Host ("{0:HH:mm:ss} tunnel error: {1}" -f (Get-Date), $_.Exception.Message)
    }
    Start-Sleep -Seconds $backoff
    if ($backoff -lt 60) { $backoff = [Math]::Min(60, $backoff * 2) }
  }
} finally {
  # tunnel loop ended
}
