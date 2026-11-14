# Confirm payout Register is in the live jar; health + tunnel. No secrets printed.
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH -ErrorAction Stop
$DeployRoot = Split-Path $PSScriptRoot -Parent
$cfg = @{}
Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim() }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey -ConnectionTimeout 25
$cmd = @'
set +e
echo "=== source refund path ==="
grep -c payerPanForRefund /opt/nadoo/backend/src/main/java/com/solvehelp/platform/payment/PaygineKubyshkaEscrowProvider.java
grep -c "not SBP" /opt/nadoo/backend/src/main/java/com/solvehelp/platform/payment/PaygineKubyshkaEscrowProvider.java
echo "=== jar ==="
docker cp infra-backend-1:/app/app.jar /tmp/nadoo-app.jar
python3 - <<'PY'
import zipfile
z = zipfile.ZipFile("/tmp/nadoo-app.jar")
esc = z.read("BOOT-INF/classes/com/solvehelp/platform/payment/PaygineKubyshkaEscrowProvider.class")
cli = z.read("BOOT-INF/classes/com/solvehelp/platform/payment/paygine/PaygineKubyshkaClient.class")
print("has_registerPayoutOrderId", b"registerPayoutOrderId" in cli)
print("has_payerPanForRefund", b"payerPanForRefund" in esc)
print("has_not_SBP", b"not SBP" in esc)
PY
echo "=== frontend bundle has empty-rejection guard? ==="
docker exec infra-frontend-1 sh -c "grep -l isEmptyPromiseRejection /usr/share/nginx/html/assets/*.js | head -3"
echo "=== live health ==="
curl -sS -o /tmp/h.json -w "api_health=%{http_code}\n" --connect-timeout 10 https://api.nadoo.ru/v1/actuator/health
cat /tmp/h.json; echo
curl -sS -o /dev/null -w "app=%{http_code}\n" --connect-timeout 10 https://app.nadoo.ru/
echo "=== tunnel 9443 ==="
ss -lntp | grep 9443 || echo NO_LISTEN_9443
docker exec infra-backend-1 sh -c "wget -q -T 4 -O /dev/null http://host.docker.internal:9443/; echo wget_hdi_exit=\$?"
echo "=== container ==="
docker inspect infra-backend-1 --format "started={{.State.StartedAt}}"
'@
$cmd = $cmd -replace "`r", ""
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 60
if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ } }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
if ($r.ExitStatus -ne 0) { throw "probe exit $($r.ExitStatus)" }
