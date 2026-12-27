<#
.SYNOPSIS
Build the portable Windows application and a ZIP with its own Java runtime.
.EXAMPLE
./tools/package-windows.ps1 -Distribution C:\build\install\OpenWaterballoonDrop -OutputDirectory C:\build\windows
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory)] [string] $Distribution,
    [Parameter(Mandatory)] [string] $OutputDirectory,
    [string] $Icon = (Join-Path $PSScriptRoot "water.ico")
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

if ($env:OS -ne 'Windows_NT' -or !$env:JAVA_HOME) {
    throw 'Run on Windows with JAVA_HOME pointing to a full JDK 17 or 21.'
}
$jpackage = Join-Path $env:JAVA_HOME 'bin\jpackage.exe'
if (!(Test-Path -LiteralPath $jpackage -PathType Leaf)) {
    throw "Missing jpackage at $jpackage. Use a full Windows JDK."
}

$name = 'OpenWaterballoonDrop'
$source = (Resolve-Path -LiteralPath $Distribution).ProviderPath
$lib = Join-Path $source 'lib'
$output = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutputDirectory)
$image = Join-Path $output $name
$archive = Join-Path $output "$name-Windows.zip"
if ((Test-Path -LiteralPath $image) -or (Test-Path -LiteralPath $archive)) {
    throw "Choose a fresh output directory. A previous $name image or ZIP exists in $output."
}
if ($image.StartsWith("$lib\", [StringComparison]::OrdinalIgnoreCase)) {
    throw 'Choose an output directory outside the distribution lib folder.'
}

$docs = 'NOTICE', 'LICENSE', 'LICENSE-ADDENDUM.md', 'README.md', 'PLAY.txt', 'CHANGELOG.md'
foreach ($file in $docs + @('lib\desktop.jar', 'lib\core.jar', 'lib\jlayer-1.0.1.jar')) {
    if (!(Test-Path -LiteralPath (Join-Path $source $file) -PathType Leaf)) {
        throw "Missing $file. Pass the OpenWaterballoonDrop folder produced by :desktop:installDist."
    }
}
# Everything under --input is copied. Reject stray data and game files.
foreach ($item in Get-ChildItem -LiteralPath $lib -Force) {
    if ($item.PSIsContainer -or $item.Extension -ne '.jar') {
        throw "Unexpected entry in the library folder: $($item.Name)"
    }
}

# jpackage uses jlink internally. jdk.charsets provides Director's MacRoman encoding.
$options = @(
    '--type', 'app-image',
    '--name', $name,
    '--app-version', '0.4.0',
    '--vendor', 'Andrei Kiralv',
    '--input', $lib,
    '--dest', $output,
    '--main-jar', 'desktop.jar',
    '--main-class', 'com.openwbd3.desktop.DesktopAppKt',
    '--add-modules', 'java.desktop,jdk.charsets,jdk.accessibility,jdk.localedata'
)
if ($Icon) {
    $options += '--icon', (Resolve-Path -LiteralPath $Icon).ProviderPath
}
[IO.Directory]::CreateDirectory($output) | Out-Null
& $jpackage @options
if ($LASTEXITCODE -ne 0) { throw "jpackage exited with code $LASTEXITCODE." }

foreach ($file in $docs) {
    Copy-Item -LiteralPath (Join-Path $source $file) -Destination $image
}
# Ship the reference material from the distribution, without copying unrelated files.
foreach ($file in 'docs\desktop.png', 'docs\android.png', 'docs\first-game.md', 'docs\formats.md',
    'docs\mechanics.md', 'docs\porting-analysis.md', 'docs\enhancements.md', 'data\known-files.json') {
    $dest = Join-Path $image $file
    [IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($dest)) | Out-Null
    Copy-Item -LiteralPath (Join-Path $source $file) -Destination $dest
}
$screenshots = Join-Path $image 'docs\screenshots'
[IO.Directory]::CreateDirectory($screenshots) | Out-Null
foreach ($shot in Get-ChildItem -LiteralPath (Join-Path $source 'docs\screenshots') -File -Filter '*.png') {
    Copy-Item -LiteralPath $shot.FullName -Destination $screenshots
}
$notices = Join-Path $image 'third-party'
[IO.Directory]::CreateDirectory($notices) | Out-Null
foreach ($file in 'JLayer.txt', 'LGPL-2.txt', 'JetBrains.txt') {
    $notice = Join-Path $source "third-party\$file"
    if (!(Test-Path -LiteralPath $notice)) {
        $notice = Join-Path $PSScriptRoot "..\android\desktop\src\dist\third-party\$file"
    }
    Copy-Item -LiteralPath $notice -Destination $notices
}
$sources = Join-Path $source 'third-party\jlayer-1.0.1-sources.jar'
if (!(Test-Path -LiteralPath $sources -PathType Leaf)) { throw "Missing JLayer sources in $source." }
Copy-Item -LiteralPath $sources -Destination $notices
@'
This ZIP contains a Java runtime built with jlink from the JDK identified in
runtime/release. Its licenses, notices, and exceptions are in runtime/legal.
Keep the runtime and its notices together when moving the application.

OpenJDK source distributions are available from the corresponding JDK vendor.
Microsoft Build of OpenJDK  https://github.com/microsoft/openjdk
Eclipse Temurin             https://adoptium.net/temurin/releases/
'@ | Set-Content -LiteralPath (Join-Path $notices 'Java-runtime.txt') -Encoding ascii

foreach ($file in "$name.exe", 'app\desktop.jar', 'app\jlayer-1.0.1.jar', 'runtime\release', 'runtime\legal\java.base\LICENSE') {
    if (!(Test-Path -LiteralPath (Join-Path $image $file) -PathType Leaf)) {
        throw "Incomplete Windows image. Missing $file."
    }
}
Add-Type -AssemblyName System.IO.Compression.FileSystem
[IO.Compression.ZipFile]::CreateFromDirectory($image, $archive, [IO.Compression.CompressionLevel]::Optimal, $true)
Get-FileHash -LiteralPath $archive -Algorithm SHA256
