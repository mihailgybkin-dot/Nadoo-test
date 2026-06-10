# Generate legal PDFs via Word (Windows). Reads UTF-8 docs.json
$ErrorActionPreference = 'Stop'
$here = $PSScriptRoot
$root = Split-Path (Split-Path $here -Parent) -Parent
$outPdf = Join-Path $root 'legal\generated\pdf'
$outPublic = Join-Path $root 'frontend\public\legal'
New-Item -ItemType Directory -Force -Path $outPdf, $outPublic | Out-Null

$jsonPath = Join-Path $here 'docs.json'
$docs = Get-Content -LiteralPath $jsonPath -Encoding UTF8 | ConvertFrom-Json

$word = New-Object -ComObject Word.Application
$word.Visible = $false
try {
  foreach ($doc in $docs) {
    $pdfPath = Join-Path $outPdf $doc.file
    $publicPath = Join-Path $outPublic $doc.file
    $docObj = $word.Documents.Add()
    $sel = $word.Selection
    $sel.Font.Size = 14
    $sel.Font.Bold = 1
    $sel.TypeText([string]$doc.title)
    $sel.TypeParagraph()
    $sel.Font.Bold = 0
    $sel.Font.Size = 11
    foreach ($para in $doc.body) {
      $sel.TypeText([string]$para)
      $sel.TypeParagraph()
    }
    $path = [string]$pdfPath
    $docObj.SaveAs2($path, 17)
    $docObj.Close($false)
    Copy-Item -LiteralPath $pdfPath -Destination $publicPath -Force
    Write-Host ('OK ' + $doc.file)
  }
}
finally {
  $word.Quit()
  [System.Runtime.Interopservices.Marshal]::ReleaseComObject($word) | Out-Null
}
Write-Host ('Done: ' + $docs.Count + ' files -> ' + $outPublic)
