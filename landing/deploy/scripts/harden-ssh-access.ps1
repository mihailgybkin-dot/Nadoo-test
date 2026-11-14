# Enables SSH keys, rotates root and nadoo passwords, disables SSH password login.
# Does not print passwords.
$ErrorActionPreference = 'Stop'
Import-Module Posh-SSH -ErrorAction Stop

$DeployRoot = Split-Path $PSScriptRoot -Parent
$EnvFile = Join-Path $DeployRoot 'deploy.env'
$KeyDir = Join-Path $DeployRoot 'keys'
$KeyPath = Join-Path $KeyDir 'nadoo_deploy'
$PubPath = "$KeyPath.pub"

function Read-EnvFile([string]$path) {
  $map = @{}
  Get-Content -LiteralPath $path -Encoding UTF8 | ForEach-Object {
    if ($_ -match '^([^#=]+)=(.*)$') {
      $map[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'")
    }
  }
  $map
}

function New-Secret {
  $bytes = New-Object byte[] 24
  $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
  try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
  ([Convert]::ToBase64String($bytes)).TrimEnd('=').Replace('+', 'A').Replace('/', 'b')
}

$cfg = Read-EnvFile $EnvFile
if (-not $cfg['VPS_HOST'] -or -not $cfg['VPS_PASSWORD']) { throw 'deploy.env missing VPS_HOST or VPS_PASSWORD' }
if (Test-Path -LiteralPath $KeyPath) {
  $sshCheck = Join-Path $env:SystemRoot 'System32\OpenSSH\ssh.exe'
  $probe = & $sshCheck -i $KeyPath -o BatchMode=yes -o StrictHostKeyChecking=accept-new -o ConnectTimeout=15 "root@$($cfg['VPS_HOST'])" 'sshd -T | grep ^passwordauthentication'
  if ($probe -match 'passwordauthentication no') {
    throw 'SSH password login is already disabled. Refusing to rotate passwords again.'
  }
}
$hostIp = $cfg['VPS_HOST']
$oldPass = $cfg['VPS_PASSWORD']

New-Item -ItemType Directory -Force -Path $KeyDir | Out-Null
if (-not (Test-Path -LiteralPath $KeyPath)) {
  $sshKeygen = Join-Path $env:SystemRoot 'System32\OpenSSH\ssh-keygen.exe'
  if (-not (Test-Path $sshKeygen)) { throw 'ssh-keygen not found' }
  $psi = New-Object System.Diagnostics.ProcessStartInfo
  $psi.FileName = $sshKeygen
  $psi.Arguments = "-q -t ed25519 -f `"$KeyPath`" -N `"`" -C nadoo-deploy"
  $psi.UseShellExecute = $false
  $p = [Diagnostics.Process]::Start($psi)
  $p.WaitForExit()
  if ($p.ExitCode -ne 0) { throw "ssh-keygen exit $($p.ExitCode)" }
  if (-not (Test-Path -LiteralPath $KeyPath)) { throw 'ssh-keygen failed' }
}
$pub = (Get-Content -LiteralPath $PubPath -Raw).Trim()

$rootPass = New-Secret
$adminPass = New-Secret
$pwFile = Join-Path $env:TEMP 'nadoo-ssh-pw.txt'
$pubFile = Join-Path $env:TEMP 'nadoo-ssh.pub'
$installLocal = Join-Path $PSScriptRoot 'harden-ssh-install.sh'
$lockLocal = Join-Path $PSScriptRoot 'harden-ssh-lock.sh'
[IO.File]::WriteAllText($pwFile, "root:$rootPass`nnadoo:$adminPass`n")
[IO.File]::WriteAllText($pubFile, $pub + "`n")

$sec = ConvertTo-SecureString $oldPass -AsPlainText -Force
$cred = New-Object PSCredential('root', $sec)
$s = New-SSHSession -ComputerName $hostIp -Credential $cred -AcceptKey -ConnectionTimeout 30
if (-not $s) { throw 'SSH with current root password failed' }
$sf = New-SFTPSession -ComputerName $hostIp -Credential $cred -AcceptKey -ConnectionTimeout 30
try {
  foreach ($item in @($pubFile, $pwFile, $installLocal, $lockLocal)) {
    Set-SFTPItem -SessionId $sf.SessionId -Path $item -Destination /root/ -Force
  }
} finally {
  Remove-SFTPSession -SessionId $sf.SessionId | Out-Null
  Remove-Item -LiteralPath $pwFile, $pubFile -Force -ErrorAction SilentlyContinue
}

$r = Invoke-SSHCommand -SessionId $s.SessionId -Command 'sed -i "s/\r$//" /root/harden-ssh-install.sh /root/harden-ssh-lock.sh && bash /root/harden-ssh-install.sh && rm -f /root/harden-ssh-install.sh' -TimeOut 60
if ($r.Output -notcontains 'INSTALL_OK') {
  if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ } }
  Remove-SSHSession -SessionId $s.SessionId | Out-Null
  throw 'Key install was not confirmed'
}
Write-Host 'Key installed, passwords rotated'

$lines = Get-Content -LiteralPath $EnvFile -Encoding UTF8
$out = New-Object System.Collections.Generic.List[string]
$seen = @{}
foreach ($line in $lines) {
  if ($line -match '^VPS_PASSWORD=') { $out.Add("VPS_PASSWORD=$rootPass"); $seen['VPS_PASSWORD'] = $true; continue }
  if ($line -match '^VPS_ADMIN_USER=') { $out.Add('VPS_ADMIN_USER=nadoo'); $seen['VPS_ADMIN_USER'] = $true; continue }
  if ($line -match '^VPS_ADMIN_PASSWORD=') { $out.Add("VPS_ADMIN_PASSWORD=$adminPass"); $seen['VPS_ADMIN_PASSWORD'] = $true; continue }
  if ($line -match '^VPS_SSH_KEY=') { $out.Add('VPS_SSH_KEY=keys/nadoo_deploy'); $seen['VPS_SSH_KEY'] = $true; continue }
  $out.Add($line)
}
if (-not $seen['VPS_PASSWORD']) { $out.Add("VPS_PASSWORD=$rootPass") }
if (-not $seen['VPS_ADMIN_USER']) { $out.Add('VPS_ADMIN_USER=nadoo') }
if (-not $seen['VPS_ADMIN_PASSWORD']) { $out.Add("VPS_ADMIN_PASSWORD=$adminPass") }
if (-not $seen['VPS_SSH_KEY']) { $out.Add('VPS_SSH_KEY=keys/nadoo_deploy') }
[IO.File]::WriteAllLines($EnvFile, $out)
Write-Host 'deploy.env updated'

$ssh = Join-Path $env:SystemRoot 'System32\OpenSSH\ssh.exe'
if (-not (Test-Path $ssh)) { $ssh = 'ssh' }
function Test-KeyLogin([string]$user) {
  & $ssh -i $KeyPath -o BatchMode=yes -o StrictHostKeyChecking=accept-new -o ConnectTimeout=15 "${user}@${hostIp}" 'echo KEY_OK' | Out-Null
  return ($LASTEXITCODE -eq 0)
}
if (-not (Test-KeyLogin 'root')) {
  Remove-SSHSession -SessionId $s.SessionId | Out-Null
  throw 'root key login failed, password login left enabled'
}
if (-not (Test-KeyLogin 'nadoo')) {
  Remove-SSHSession -SessionId $s.SessionId | Out-Null
  throw 'nadoo key login failed, password login left enabled'
}
Write-Host 'Key login ok for root and nadoo'

$sec2 = ConvertTo-SecureString $rootPass -AsPlainText -Force
$cred2 = New-Object PSCredential('root', $sec2)
$s2 = New-SSHSession -ComputerName $hostIp -Credential $cred2 -KeyFile $KeyPath -AcceptKey -ConnectionTimeout 20
if (-not $s2) { throw 'Posh-SSH rejected the key, password login not disabled' }
Remove-SSHSession -SessionId $s2.SessionId | Out-Null
Write-Host 'Posh-SSH key login ok'

$r2 = Invoke-SSHCommand -SessionId $s.SessionId -Command 'bash /root/harden-ssh-lock.sh && rm -f /root/harden-ssh-lock.sh' -TimeOut 30
$r2.Output | ForEach-Object {
  if ($_ -match 'passwordauthentication|permitrootlogin|pubkeyauthentication|LOCK_OK') { Write-Host $_ }
}
if ($r2.Output -notcontains 'LOCK_OK') {
  if ($r2.Error) { $r2.Error | ForEach-Object { Write-Host $_ } }
  Invoke-SSHCommand -SessionId $s.SessionId -Command 'rm -f /etc/ssh/sshd_config.d/00-nadoo-hardening.conf; systemctl reload ssh 2>/dev/null || systemctl reload sshd' -TimeOut 20 | Out-Null
  Remove-SSHSession -SessionId $s.SessionId | Out-Null
  throw 'sshd reload failed, password ban rolled back'
}
Remove-SSHSession -SessionId $s.SessionId | Out-Null

if (-not (Test-KeyLogin 'root')) {
  throw 'Key login failed after password ban. Use VNC and remove /etc/ssh/sshd_config.d/00-nadoo-hardening.conf'
}
Write-Host 'Password SSH disabled, key still works'
