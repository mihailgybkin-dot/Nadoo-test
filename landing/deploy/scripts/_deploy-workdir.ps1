# Временные файлы деплоя — на диске проекта (D:\...\NADOO\.deploy-cache), не в %TEMP% на C:.

function Get-NadooDeployWorkDir {
    param([string]$DeployRoot)
    $repoRoot = (Resolve-Path (Join-Path $DeployRoot '..\..')).Path
    $work = Join-Path $repoRoot '.deploy-cache'
    New-Item -ItemType Directory -Force -Path $work | Out-Null
    return $work
}

function Clear-NadooDeployWorkDir {
    param([string]$DeployRoot)
    $work = Get-NadooDeployWorkDir -DeployRoot $DeployRoot
    Get-ChildItem -LiteralPath $work -Force -ErrorAction SilentlyContinue | Remove-Item -Recurse -Force -ErrorAction SilentlyContinue
}
