param([string]$Samples = $env:CHARGETUNE_SAMPLES, [string]$Originals = $env:CHARGETUNE_LEGACY)
if (!$Samples) { $Samples = Join-Path $PSScriptRoot '../../../samples' }
if (!$Originals) { $Originals = Join-Path $Samples 'k90' }
$ErrorActionPreference = "Stop"
Push-Location (Resolve-Path (Join-Path $PSScriptRoot '../../..'))
try {
    $compiler = Join-Path $env:WINDIR 'Microsoft.NET\Framework64\v4.0.30319\csc.exe'
    New-Item -ItemType Directory -Path build/offlinetest -Force | Out-Null
    $inputs = (Get-ChildItem -Path 'desktop/offline/Dtbo*.cs').FullName
    & $compiler /nologo /codepage:65001 /optimize+ /out:build/offlinetest/Check.exe @inputs "$PSScriptRoot\EngineTests.cs"
    if ($LASTEXITCODE) { throw "Failed to compile tests" }
    & .\build\offlinetest\Check.exe $Samples
    if ($LASTEXITCODE) { throw "Offline engine test failed" }
    & $compiler /nologo /codepage:65001 /optimize+ /out:build/offlinetest/Mca.exe @inputs "$PSScriptRoot\McaTests.cs"
    if ($LASTEXITCODE) { throw "Failed to compile MCA tests" }
    & .\build\offlinetest\Mca.exe $Samples $Originals
    if ($LASTEXITCODE) { throw "MCA engine test failed" }
    $fx = Split-Path -Parent $compiler
    $refs = @("/r:$fx\WPF\PresentationFramework.dll","/r:$fx\WPF\PresentationCore.dll","/r:$fx\WPF\WindowsBase.dll","/r:$fx\System.Xaml.dll")
    & $compiler /nologo /codepage:65001 /optimize+ /out:build/offlinetest/Render.exe @refs @inputs "$PSScriptRoot\..\OfflineView.cs" "$PSScriptRoot\RenderTests.cs"
    if ($LASTEXITCODE) { throw "Failed to compile render tests" }
    & .\build\offlinetest\Render.exe $Samples
    if ($LASTEXITCODE) { throw "Offline WPF test failed" }
}
finally { Pop-Location }
