param(
    [string]$Toolchain = (Join-Path $env:TEMP 'SideKeyShot-toolchain'),
    [string]$Output = (Join-Path $PSScriptRoot 'SideKeyShot.apk')
)

$ErrorActionPreference = 'Stop'
$buildTools = Join-Path $Toolchain 'android-15'
$androidJar = Join-Path $Toolchain 'android-35\android.jar'
$key = Join-Path $Toolchain 'sidekeyshot-debug.jks'

foreach ($dependency in @($androidJar, (Join-Path $buildTools 'aapt2.exe'), (Join-Path $buildTools 'd8.bat'))) {
    if (!(Test-Path -LiteralPath $dependency -PathType Leaf)) { throw "Required build dependency is missing: $dependency" }
}

function Invoke-BuildTool($Tool, $Arguments) {
    & $Tool @Arguments
    if ($LASTEXITCODE -ne 0) { throw "Build tool failed ($LASTEXITCODE): $Tool" }
}

$stage = [IO.Directory]::CreateTempSubdirectory('SideKeyShot-build-').FullName
Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'app') -Destination $stage -Recurse
$app = Join-Path $stage 'app'
$classes = New-Item -ItemType Directory -Path (Join-Path $stage 'classes')
$code = @(Get-ChildItem -LiteralPath (Join-Path $app 'src') -Filter '*.java' -File -Recurse | ForEach-Object FullName)
$classJar = Join-Path $stage 'classes.jar'
$resources = Join-Path $stage 'res.zip'
$unsigned = Join-Path $stage 'unsigned.apk'
$aligned = Join-Path $stage 'aligned.apk'
$signed = Join-Path $stage 'signed.apk'
$bootClasses = (Join-Path $buildTools 'core-lambda-stubs.jar') + [IO.Path]::PathSeparator + $androidJar

Invoke-BuildTool 'javac' (@('-encoding', 'UTF-8', '-source', '8', '-target', '8', '-bootclasspath', $bootClasses,
    '-d', $classes.FullName) + $code)
[IO.Compression.ZipFile]::CreateFromDirectory($classes.FullName, $classJar)
Invoke-BuildTool (Join-Path $buildTools 'd8.bat') @('--release', '--min-api', '30', '--lib', $androidJar,
    '--output', $stage, $classJar)
Invoke-BuildTool (Join-Path $buildTools 'aapt2.exe') @('compile', '--dir', (Join-Path $app 'res'), '-o', $resources)
Invoke-BuildTool (Join-Path $buildTools 'aapt2.exe') @('link', '-I', $androidJar, '--manifest',
    (Join-Path $app 'AndroidManifest.xml'), '--version-code', '2', '--version-name', '2.0', '-o', $unsigned, $resources)

$package = [IO.Compression.ZipFile]::Open($unsigned, [IO.Compression.ZipArchiveMode]::Update)
try {
    $stored = [IO.Compression.CompressionLevel]::NoCompression
    [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile($package, (Join-Path $stage 'classes.dex'), 'classes.dex', $stored)
} finally {
    $package.Dispose()
}

if (!(Test-Path -LiteralPath $key)) {
    Invoke-BuildTool 'keytool' @('-genkeypair', '-keystore', $key, '-storetype', 'PKCS12', '-storepass', 'android',
        '-alias', 'sidekeyshotdebug', '-keyalg', 'RSA', '-keysize', '2048', '-validity', '3650',
        '-dname', 'CN=SideKeyShot Debug,O=Local Development')
}
Invoke-BuildTool (Join-Path $buildTools 'zipalign.exe') @('-f', '4', $unsigned, $aligned)
Invoke-BuildTool (Join-Path $buildTools 'apksigner.bat') @('sign', '--ks', $key, '--ks-pass', 'pass:android',
    '--ks-key-alias', 'sidekeyshotdebug', '--v4-signing-enabled', 'false', '--out', $signed, $aligned)
Invoke-BuildTool (Join-Path $buildTools 'apksigner.bat') @('verify', '--verbose', $signed)
Copy-Item -LiteralPath $signed -Destination $Output -Force
Write-Output "APK: $Output"
