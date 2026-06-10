# Очистка Docker с сохранением проекта infra (запущенные контейнеры и их образы).
# Запуск из этой папки: .\cleanup-docker.ps1
# Только просмотр: .\cleanup-docker.ps1 -WhatIf

param([switch]$WhatIf)

$ErrorActionPreference = "Stop"
$ProjectPath = $PSScriptRoot

function Step($msg) { Write-Host "`n=== $msg ===" -ForegroundColor Cyan }

Step "До очистки"
$freeBefore = [math]::Round((Get-PSDrive C).Free / 1GB, 2)
Write-Host "C: свободно $freeBefore GB"
docker system df

$keep = [System.Collections.Generic.HashSet[string]]::new()
docker ps -q | ForEach-Object {
    $img = docker inspect $_ --format '{{.Image}}' 2>$null
    if ($img) { [void]$keep.Add($img.Trim()) }
}
Push-Location $ProjectPath
try {
    docker compose images -q 2>$null | ForEach-Object { if ($_) { [void]$keep.Add($_.Trim()) } }
} finally { Pop-Location }

Step "Удаляем неиспользуемые образы (не из keep)"
docker images --format "{{.ID}}|{{.Repository}}:{{.Tag}}" | ForEach-Object {
    $id, $name = $_ -split '\|', 2
    if ($keep.Contains($id)) { Write-Host "KEEP: $name"; return }
    $used = docker ps -a --filter "ancestor=$id" -q
    if ($used) { Write-Host "KEEP (контейнеры): $name"; return }
    if ($WhatIf) { Write-Host "WOULD REMOVE: $name"; return }
    Write-Host "REMOVE: $name"
    docker rmi -f $id 2>$null
}

if ($WhatIf) {
    Write-Host "`n[WhatIf] builder prune не выполнен." -ForegroundColor Yellow
    exit 0
}

Step "Build cache"
docker builder prune -a -f

Step "Остальное"
docker container prune -f
docker image prune -f
docker volume prune -f
docker network prune -f

Step "После"
$freeAfter = [math]::Round((Get-PSDrive C).Free / 1GB, 2)
Write-Host "C: свободно $freeAfter GB (было $freeBefore GB)"
docker system df
Write-Host "`nЧтобы вернуть место на диске C, закройте Docker Desktop, выполните wsl --shutdown,"
Write-Host "затем от администратора: diskpart compact для docker_data.vhdx"
Write-Host "или Docker Desktop -> Settings -> Resources -> Reclaim disk space."
