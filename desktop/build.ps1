[CmdletBinding()]
param([switch]$Test)
$ErrorActionPreference = 'Stop'
$project = Split-Path $PSScriptRoot -Parent
$out = Join-Path $project 'build\desktop'
New-Item -Path $out -ItemType Directory -Force | Out-Null
$framework = Join-Path $env:SystemRoot 'Microsoft.NET\Framework64\v4.0.30319'
if (!(Test-Path -LiteralPath "$framework\csc.exe")) {
    $framework = Join-Path $env:SystemRoot 'Microsoft.NET\Framework\v4.0.30319'
}
function Invoke-ChargeTuneCompiler([string[]]$Options) {
    & "$framework\csc.exe" /nologo /codepage:65001 /optimize+ /platform:anycpu @Options
    if ($LASTEXITCODE -ne 0) { throw "C# compiler returned $LASTEXITCODE" }
}
Push-Location -LiteralPath $PSScriptRoot
try {
    $refs = @('/r:System.dll','/r:System.Core.dll','/r:System.Xaml.dll',"/lib:$framework\WPF",'/r:WindowsBase.dll','/r:PresentationCore.dll','/r:PresentationFramework.dll')
    Invoke-ChargeTuneCompiler ($refs + @('/target:exe',"/out:$out\Icon.exe",'tests\Icon.cs'))
    & "$out\Icon.exe" "$out\ChargeTune.ico"
    if ($LASTEXITCODE -ne 0) { throw 'Icon generation failed' }
    $files = @((Get-ChildItem -LiteralPath $PSScriptRoot -File -Filter '*.cs').FullName)
    $files += @((Get-ChildItem -LiteralPath "$PSScriptRoot\offline" -File -Filter '*.cs').FullName)
    $common = $refs + @('/resource:Live.xaml,ChargeTune.Live.xaml','/win32manifest:app.manifest',"/win32icon:$out\ChargeTune.ico")
    $bin = "$out\ChargeTune-1.6.0.exe"
    Invoke-ChargeTuneCompiler ($common + @('/target:winexe','/main:ChargeTune.Program',"/out:$bin") + $files)
    if ($Test) {
        $testDir = "$out\tests"
        New-Item -Path $testDir -ItemType Directory -Force | Out-Null
        Invoke-ChargeTuneCompiler @('/target:exe',"/out:$testDir\MockAdb.exe",'tests\MockAdb.cs')
        Invoke-ChargeTuneCompiler ($common + @('/target:exe','/main:ChargeTune.DesktopTest',"/out:$testDir\DesktopTest.exe",'tests\DesktopTest.cs') + $files)
        & "$testDir\DesktopTest.exe" "$testDir" "$bin"
        if ($LASTEXITCODE -ne 0) { throw "Desktop tests returned $LASTEXITCODE" }
    }
    Copy-Item -LiteralPath $bin -Destination $project -Force
    Get-FileHash -LiteralPath $bin -Algorithm SHA256
} finally {
    Pop-Location
}
