# npm install затирает правку Capacitor: выбор фото на Samsung ронял процесс.
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$file = Join-Path $root 'node_modules\@capacitor\android\capacitor\src\main\java\com\getcapacitor\BridgeWebChromeClient.java'
if (-not (Test-Path $file)) {
  Write-Host 'patch-capacitor-webview: BridgeWebChromeClient.java not found, skip'
  exit 0
}
$text = [IO.File]::ReadAllText($file)
$orig = $text
$nl = if ($text.Contains("`r`n")) { "`r`n" } else { "`n" }
$videoOld = "if (activityResult.getResultCode() == Activity.RESULT_OK) {$nl                    result = new Uri[] { activityResult.getData().getData() };"
$videoNew = "if (activityResult.getResultCode() == Activity.RESULT_OK && activityResult.getData() != null) {$nl                    result = new Uri[] { activityResult.getData().getData() };"
$text = $text.Replace($videoOld, $videoNew)
$typeOld = 'if (fileChooserParams.getAcceptTypes().length > 1 || intent.getType().startsWith(".")) {'
$typeNew = "String intentType = intent.getType();${nl}        if (fileChooserParams.getAcceptTypes().length > 1 || (intentType != null && intentType.startsWith(`".`"))) {"
$text = $text.Replace($typeOld, $typeNew)
$text = $text.Replace(
  'if (intent.getType().startsWith(".")) {',
  'if (intentType != null && intentType.startsWith(".")) {'
)
$text = $text.Replace(
  'if (activityResult.getResultCode() == Activity.RESULT_OK && resultIntent.getClipData() != null) {',
  'if (activityResult.getResultCode() == Activity.RESULT_OK && resultIntent != null && resultIntent.getClipData() != null) {'
)
$text = $text.Replace(
  "} catch (ActivityNotFoundException e) {${nl}            filePathCallback.onReceiveValue(null);${nl}        }",
  "} catch (RuntimeException e) {${nl}            try {${nl}                filePathCallback.onReceiveValue(null);${nl}            } catch (RuntimeException ignored) {${nl}            }${nl}        }"
)
$text = $text.Replace("import android.content.ActivityNotFoundException;${nl}", '')
if ($text -eq $orig) {
  Write-Host 'patch-capacitor-webview: already applied'
  exit 0
}
$utf8 = New-Object System.Text.UTF8Encoding $false
[IO.File]::WriteAllText($file, $text, $utf8)
Write-Host 'patch-capacitor-webview: applied'
