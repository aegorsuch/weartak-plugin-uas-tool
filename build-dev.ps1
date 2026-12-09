[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$signingFile = Join-Path $env:LOCALAPPDATA 'WearTAK\DevSigning\signing.clixml'
if (-not (Test-Path -LiteralPath $signingFile -PathType Leaf)) {
    throw 'WearTAK Dev signing metadata was not found in LocalAppData.'
}

$signing = Import-Clixml -LiteralPath $signingFile
if (-not ($signing.Password -is [System.Security.SecureString])) {
    throw 'WearTAK Dev signing metadata does not contain a protected password.'
}
if (-not (Test-Path -LiteralPath $signing.Keystore -PathType Leaf)) {
    throw 'WearTAK Dev keystore was not found.'
}
$expectedFingerprint = 'a3ed63aa088d53fcd0b5e3f2dabeda4cf06775bbaa0b5d29e4d4a286a16d4830'
if ($signing.CertificateSha256 -notmatch '^[0-9a-fA-F]{64}$' -or
    $signing.CertificateSha256.ToLowerInvariant() -ne $expectedFingerprint) {
    throw 'WearTAK Dev signing metadata does not match the verified Dev certificate.'
}

if (-not $env:ANDROID_HOME) {
    $sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk'
    if (Test-Path -LiteralPath $sdk -PathType Container) {
        $env:ANDROID_HOME = $sdk
    }
}
if (-not $env:ANDROID_HOME) {
    throw 'Set ANDROID_HOME to a valid Android SDK directory.'
}
if (-not $env:ANDROID_SDK_ROOT) {
    $env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
}

Push-Location $PSScriptRoot
try {
    & .\gradlew.bat testDebugUnitTest assembleDebug
    if ($LASTEXITCODE -ne 0) {
        throw "Gradle failed with exit code $LASTEXITCODE."
    }
}
finally {
    Pop-Location
}

$buildTools = Join-Path $env:ANDROID_HOME 'build-tools\35.0.0'
$apksigner = Join-Path $buildTools 'apksigner.bat'
$aapt = Join-Path $buildTools 'aapt.exe'
$zipalign = Join-Path $buildTools 'zipalign.exe'
foreach ($tool in @($apksigner, $aapt, $zipalign)) {
    if (-not (Test-Path -LiteralPath $tool -PathType Leaf)) {
        throw 'Android SDK build-tools 35.0.0 are required for Dev APK signing and verification.'
    }
}

$unsignedApk = Join-Path $PSScriptRoot 'app\build\outputs\apk\debug\app-debug.apk'
$devApk = Join-Path $PSScriptRoot 'app\build\outputs\apk\debug\app-debug-dev.apk'
if (-not (Test-Path -LiteralPath $unsignedApk -PathType Leaf)) {
    throw 'Gradle did not produce the debug APK.'
}

$credential = [System.Management.Automation.PSCredential]::new($signing.Alias, $signing.Password)
$password = $credential.GetNetworkCredential().Password
try {
    $env:WEARTAK_DEBUG_STORE_PASSWORD = $password
    $env:WEARTAK_DEBUG_KEY_PASSWORD = $password
    & $apksigner sign `
        --ks $signing.Keystore `
        --ks-key-alias $signing.Alias `
        --ks-pass env:WEARTAK_DEBUG_STORE_PASSWORD `
        --key-pass env:WEARTAK_DEBUG_KEY_PASSWORD `
        --out $devApk `
        $unsignedApk
    if ($LASTEXITCODE -ne 0) {
        throw 'apksigner failed to sign the Dev APK.'
    }
}
finally {
    Remove-Item Env:WEARTAK_DEBUG_STORE_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item Env:WEARTAK_DEBUG_KEY_PASSWORD -ErrorAction SilentlyContinue
    $password = $null
}

$signerOutput = & $apksigner verify --print-certs $devApk
if ($LASTEXITCODE -ne 0) {
    throw 'apksigner could not verify the Dev APK.'
}
$signerMatch = $signerOutput | Select-String -Pattern 'certificate SHA-256 digest:\s*([0-9a-fA-F]{64})'
if (-not $signerMatch -or
    $signerMatch.Matches[0].Groups[1].Value.ToLowerInvariant() -ne $expectedFingerprint) {
    throw 'Dev APK signer does not match the verified WearTAK Dev certificate.'
}

& $zipalign -c 4 $devApk
if ($LASTEXITCODE -ne 0) {
    throw 'Dev APK is not correctly zip-aligned.'
}

$manifestOutput = & $aapt dump xmltree $devApk AndroidManifest.xml
if ($LASTEXITCODE -ne 0) {
    throw 'Could not inspect the Dev APK manifest.'
}
$manifestText = $manifestOutput -join "`n"
if ($manifestText -notmatch 'package="com\.weartak\.plugin\.uastool\.dev"') {
    throw 'Dev APK has an unexpected application ID.'
}
$serviceBlock = ($manifestText -split '(?m)(?=^\s*E: )') |
    Where-Object { $_ -match 'com\.weartak\.plugin\.template\.service\.WearTakPluginTemplateService' } |
    Select-Object -First 1
if (-not $serviceBlock -or
    $serviceBlock -notmatch 'android:permission[^\r\n]*com\.weartak\.wearos\.dev\.permission\.BIND_PLUGIN') {
    throw 'Dev APK service does not require the WearTAK Dev bind permission.'
}
$permissionDeclarations = [regex]::Matches(
    $manifestText,
    '(?ms)^\s*E: permission \([^\r\n]*\).*?(?=^\s*E: |\z)'
)
foreach ($declaration in $permissionDeclarations) {
    if ($declaration.Value -match 'com\.weartak\.(?:wearos\.dev|plugin)\.permission\.BIND_PLUGIN') {
        throw 'Dev APK must not declare the host or production bind permission.'
    }
}

Write-Output "Verified Dev APK: $devApk"
Write-Output "Verified Dev APK signer SHA-256: $expectedFingerprint"
