#Requires -Version 5.1
<#
.SYNOPSIS
  Локальный HTTP-агент подписи Sber Safe Deals через CryptoPro + Рутокен.

.DESCRIPTION
  Слушает http://127.0.0.1:18080
  POST /sign  Header: X-Sign-Secret: <secret>
              Body: raw UTF-8 content (minified JSON)  OR  {"content":"..."}
  GET  /health

  Backend на VPS ходит сюда через reverse-SSH туннель (см. Open-SberSignTunnel.ps1).
#>
param(
    [string]$Thumbprint = "92A98E4BD775345076ADBDB219DD5E5A4BBB0CFF",
    [string]$ListenUrl = "http://127.0.0.1:18080/",
    [string]$Secret = "",
    [string]$Csptest = "C:\Program Files\Crypto Pro\CSP\csptest.exe",
    [string]$Pin = ""
)

$ErrorActionPreference = "Stop"

if (-not (Test-Path $Csptest)) {
    throw "csptest not found: $Csptest"
}
if (-not $Secret) {
    $Secret = $env:SBER_SIGN_SECRET
}
if (-not $Secret) {
    $secretFile = Join-Path $PSScriptRoot ".sign-secret"
    if (Test-Path $secretFile) {
        $Secret = (Get-Content $secretFile -Raw -Encoding UTF8).Trim()
        Write-Host "Using secret from $secretFile"
    }
}
if (-not $Secret) {
    throw "Set -Secret, env SBER_SIGN_SECRET, or create tools/sber-sign-agent/.sign-secret"
}

$workRoot = Join-Path $env:TEMP "nadoo-sber-sign-agent"
New-Item -ItemType Directory -Force -Path $workRoot | Out-Null

function Sign-Content([string]$content) {
    if ([string]::IsNullOrWhiteSpace($content)) {
        throw "empty content"
    }
    # Temp-папку может почистить Windows — пересоздаём перед каждой подписью.
    New-Item -ItemType Directory -Force -Path $workRoot | Out-Null
    $id = [guid]::NewGuid().ToString("N")
    $inFile = Join-Path $workRoot "c-$id.json"
    $outFile = Join-Path $workRoot "c-$id.sgn"
    $utf8 = New-Object System.Text.UTF8Encoding $false
    [IO.File]::WriteAllText($inFile, $content, $utf8)
    try {
        $args = @(
            "-sfsign", "-sign", "-detached", "-add", "-base64",
            "-my", $Thumbprint,
            "-in", $inFile,
            "-out", $outFile
        )
        if ($Pin) {
            $args += @("-password", $Pin)
        }
        $p = Start-Process -FilePath $Csptest -ArgumentList $args -Wait -PassThru -NoNewWindow `
            -RedirectStandardOutput (Join-Path $workRoot "out-$id.txt") `
            -RedirectStandardError (Join-Path $workRoot "err-$id.txt")
        if ($p.ExitCode -ne 0 -or -not (Test-Path $outFile)) {
            $err = ""
            if (Test-Path (Join-Path $workRoot "out-$id.txt")) {
                $err += Get-Content (Join-Path $workRoot "out-$id.txt") -Raw
            }
            if (Test-Path (Join-Path $workRoot "err-$id.txt")) {
                $err += Get-Content (Join-Path $workRoot "err-$id.txt") -Raw
            }
            throw "csptest exit=$($p.ExitCode): $err"
        }
        $sig = (Get-Content $outFile -Raw) `
            -replace '-----BEGIN[^-]+-----', '' `
            -replace '-----END[^-]+-----', '' `
            -replace '\s', ''
        if ($sig.Length -lt 40) {
            throw "signature too short"
        }
        return $sig
    }
    finally {
        Remove-Item $inFile, $outFile -Force -ErrorAction SilentlyContinue
        Remove-Item (Join-Path $workRoot "out-$id.txt"), (Join-Path $workRoot "err-$id.txt") -Force -ErrorAction SilentlyContinue
    }
}

$listener = New-Object System.Net.HttpListener
$listener.Prefixes.Add($ListenUrl)
$listener.Start()
Write-Host "Sber sign agent listening on $ListenUrl"
Write-Host "Thumbprint=$Thumbprint"
Write-Host "POST /sign with header X-Sign-Secret"
Write-Host "Keep Rutoken plugged in. Ctrl+C to stop."

try {
    while ($listener.IsListening) {
        $ctx = $listener.GetContext()
        $req = $ctx.Request
        $res = $ctx.Response
        try {
            $path = $req.Url.AbsolutePath.TrimEnd('/')
            if ($req.HttpMethod -eq "GET" -and ($path -eq "" -or $path -eq "/health")) {
                $body = [Text.Encoding]::UTF8.GetBytes('{"ok":true,"service":"sber-sign-agent"}')
                $res.StatusCode = 200
                $res.ContentType = "application/json; charset=utf-8"
                $res.OutputStream.Write($body, 0, $body.Length)
                continue
            }
            if ($req.HttpMethod -ne "POST" -or $path -ne "/sign") {
                $res.StatusCode = 404
                $b = [Text.Encoding]::UTF8.GetBytes('{"ok":false,"error":"not_found"}')
                $res.OutputStream.Write($b, 0, $b.Length)
                continue
            }
            $gotSecret = $req.Headers["X-Sign-Secret"]
            if ($gotSecret -ne $Secret) {
                $res.StatusCode = 401
                $b = [Text.Encoding]::UTF8.GetBytes('{"ok":false,"error":"unauthorized"}')
                $res.OutputStream.Write($b, 0, $b.Length)
                continue
            }
            $reader = New-Object IO.StreamReader($req.InputStream, [Text.Encoding]::UTF8)
            $raw = $reader.ReadToEnd()
            $reader.Close()
            $content = $raw
            if ($raw.TrimStart().StartsWith("{")) {
                try {
                    $j = $raw | ConvertFrom-Json
                    if ($j.content) { $content = [string]$j.content }
                } catch { }
            }
            $sig = Sign-Content $content
            $out = '{"ok":true,"signature":"' + $sig + '"}'
            $bytes = [Text.Encoding]::UTF8.GetBytes($out)
            $res.StatusCode = 200
            $res.ContentType = "application/json; charset=utf-8"
            $res.OutputStream.Write($bytes, 0, $bytes.Length)
            Write-Host ("[{0}] signed len={1} sig_len={2}" -f (Get-Date -Format "HH:mm:ss"), $content.Length, $sig.Length)
        }
        catch {
            $msg = $_.Exception.Message -replace '"', "'"
            $errBody = [Text.Encoding]::UTF8.GetBytes(('{"ok":false,"error":"' + $msg + '"}'))
            $res.StatusCode = 500
            $res.ContentType = "application/json; charset=utf-8"
            $res.OutputStream.Write($errBody, 0, $errBody.Length)
            Write-Host ("[{0}] ERROR {1}" -f (Get-Date -Format "HH:mm:ss"), $msg)
        }
        finally {
            $res.OutputStream.Close()
        }
    }
}
finally {
    $listener.Stop()
}
