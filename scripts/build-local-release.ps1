param([string]$Version = '0.6.2-selection-context')
$ErrorActionPreference = 'Stop'
Push-Location (Split-Path $PSScriptRoot -Parent)
try {
    $env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
    & .\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleRelease :app:lintRelease --console=plain
    if ($LASTEXITCODE -ne 0) { throw 'Gradle verification failed' }
    if (!(Test-Path secrets.properties) -or !(Test-Path hermes-local.keystore)) {
        throw 'Local signing key and secrets.properties are required; never commit them.'
    }
    $sdk = ((Get-Content local.properties | Where-Object { $_ -like 'sdk.dir=*' }) -replace '^sdk.dir=', '')
    $buildTools = Join-Path $sdk 'build-tools/36.0.0'
    New-Item -ItemType Directory -Path dist -Force | Out-Null
    $aligned = Join-Path dist "hermes-assistant-$Version-aligned.apk"
    $apk = Join-Path dist "hermes-assistant-$Version-release.apk"
    & "$buildTools/zipalign.exe" -P 16 -f 4 app/build/outputs/apk/release/app-release-unsigned.apk $aligned
    if ($LASTEXITCODE -ne 0) { throw 'APK alignment failed' }
    $signing = ConvertFrom-StringData (Get-Content secrets.properties -Raw)
    $env:HERMES_APK_STORE_PASSWORD = $signing.storePassword
    try {
        & "$buildTools/apksigner.bat" sign --ks hermes-local.keystore --ks-key-alias $signing.keyAlias --ks-pass env:HERMES_APK_STORE_PASSWORD --key-pass env:HERMES_APK_STORE_PASSWORD --v4-signing-enabled false --out $apk $aligned
        if ($LASTEXITCODE -ne 0) { throw 'APK signing failed' }
    } finally { Remove-Item Env:\HERMES_APK_STORE_PASSWORD -ErrorAction SilentlyContinue }
    & "$buildTools/apksigner.bat" verify --verbose $apk
    if ($LASTEXITCODE -ne 0) { throw 'APK signature verification failed' }
    & "$buildTools/zipalign.exe" -c -P 16 4 $apk
    if ($LASTEXITCODE -ne 0) { throw 'Signed APK alignment verification failed' }
    $hash = (Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash.ToLower()
    Set-Content -LiteralPath "$apk.sha256" -Value ($hash + '  ' + [IO.Path]::GetFileName($apk)) -Encoding ascii
    Remove-Item -LiteralPath $aligned
    Write-Output (Resolve-Path $apk)
} finally { Pop-Location }
