# Offline build: aapt2 + javac + d8 + zipalign + apksigner. No Gradle, no network, no third-party libs.
# Usage: powershell -NoProfile -ExecutionPolicy Bypass -File build.ps1 [-KeystoreProps <file.properties>]
param(
    [string]$KeystoreProps = ''
)

$ErrorActionPreference = 'Stop'

$root       = $PSScriptRoot
# Toolchain comes from the environment when it actually contains build-tools; otherwise the
# author's local layout is used. A stale ANDROID_HOME must not break the build.
$jdk        = if ($env:JAVA_HOME) { $env:JAVA_HOME } else { 'E:\EAgent\Tool\jdk17' }
$sdkCandidates = @($env:ANDROID_SDK_ROOT, $env:ANDROID_HOME, 'E:\EAgent\Tool\AndroidSdk')
$sdk = $null
foreach ($c in $sdkCandidates) {
    if ($c -and (Test-Path (Join-Path $c 'build-tools\34.0.0'))) { $sdk = $c; break }
}
if (-not $sdk) { $sdk = 'E:\EAgent\Tool\AndroidSdk' }
$bt         = Join-Path $sdk 'build-tools\34.0.0'
$androidJar = Join-Path $sdk 'platforms\android-34\android.jar'
$build      = Join-Path $root 'build'
$keys       = Join-Path $root 'keys'
$res        = Join-Path $root 'app\src\main\res'
$minApi     = 27

foreach ($p in @($jdk, $bt, $androidJar)) {
    if (-not (Test-Path $p)) { throw "missing path: $p" }
}
$env:JAVA_HOME = $jdk
$env:PATH = "$jdk\bin;$bt;$env:PATH"

New-Item -ItemType Directory -Force -Path $build, $keys | Out-Null
New-Item -ItemType Directory -Force -Path "$build\classes", "$build\dex" | Out-Null

# ---------- 1. signing key ----------
$externalStore = $null
if ($KeystoreProps -ne '' -and (Test-Path -LiteralPath $KeystoreProps)) {
    $props = @{}
    foreach ($line in Get-Content -LiteralPath $KeystoreProps) {
        $t = $line.Trim()
        if ($t -eq '' -or $t.StartsWith('#')) { continue }
        $kv = $t -split '=', 2
        if ($kv.Count -eq 2) { $props[$kv[0].Trim()] = $kv[1].Trim() }
    }
    if ($props['storeFile']) {
        $storeFile = $props['storeFile']
        if ([System.IO.Path]::IsPathRooted($storeFile)) { $externalStore = $storeFile }
        else { $externalStore = Join-Path ([System.IO.Path]::GetDirectoryName($KeystoreProps)) $storeFile }
        if (-not (Test-Path -LiteralPath $externalStore)) { throw "keystore not found: $externalStore" }
        $store     = $externalStore
        $storePass = $props['storePassword']
        $apkAlias  = $props['keyAlias']
        if ($props['keyPassword']) { $keyPass = $props['keyPassword'] } else { $keyPass = $props['storePassword'] }
        Write-Host "[keys] external keystore, alias=$apkAlias"
    }
}

if (-not $externalStore) {
    $store     = Join-Path $keys 'netmusic.jks'
    $storePass = 'netmusiclocal'
    $apkAlias  = 'apk'
    $keyPass   = $storePass
    if (-not (Test-Path -LiteralPath $store)) {
        # keytool prints success on stderr; relax temporarily so Stop does not abort
        $prevEap = $ErrorActionPreference
        $ErrorActionPreference = 'SilentlyContinue'
        & keytool -genkeypair -keystore $store -storetype PKCS12 -storepass $storePass `
            -alias apk -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=NetMusic" 2>&1 | Out-Null
        $genExit = $LASTEXITCODE
        $ErrorActionPreference = $prevEap
        if ($genExit -ne 0) { throw 'keytool -genkeypair failed' }
        Write-Host "[keys] generated local $store"
    }
}

# ---------- 2. resources ----------
Remove-Item -Recurse -Force "$build\res.zip", "$build\classes", "$build\dex" -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path "$build\classes", "$build\dex" | Out-Null

$resZip = Join-Path $build 'res.zip'
$hasRes = (Test-Path $res) -and ((Get-ChildItem $res -Recurse -File -ErrorAction SilentlyContinue | Measure-Object).Count -gt 0)
if ($hasRes) {
    & "$bt\aapt2.exe" compile --dir $res -o $resZip
    if ($LASTEXITCODE -ne 0) { throw 'aapt2 compile failed' }
}

$unsigned = Join-Path $build 'base-unsigned.apk'
Remove-Item -Force $unsigned -ErrorAction SilentlyContinue
# The native play-state container needs its .so extracted at install time.
$manifestSrc = "$root\app\src\main\AndroidManifest.xml"
$manifestText = [IO.File]::ReadAllText($manifestSrc)
$manifestText = $manifestText.Replace('android:allowBackup="false"', 'android:allowBackup="false"' + "`r`n        android:extractNativeLibs=`"true`"")
$manifestBuild = Join-Path $build 'AndroidManifest.xml'
[IO.File]::WriteAllText($manifestBuild, $manifestText, (New-Object System.Text.UTF8Encoding($false)))
$linkArgs = @('link', '-o', $unsigned, '-I', $androidJar, '--manifest', $manifestBuild,
    '--min-sdk-version', "$minApi", '--target-sdk-version', '34',
    '--java', "$build\gen")
Remove-Item -Recurse -Force "$build\gen" -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path "$build\gen" | Out-Null
if ($hasRes) { $linkArgs += $resZip }
& "$bt\aapt2.exe" @linkArgs
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link failed' }

# ---------- 3. java ----------
$sources = @()
$sources += Get-ChildItem "$root\app\src\main\java" -Recurse -Filter *.java | ForEach-Object { $_.FullName }
$sources += Get-ChildItem "$build\gen" -Recurse -Filter *.java -ErrorAction SilentlyContinue | ForEach-Object { $_.FullName }
if (-not $sources) { throw 'no java sources' }
$prevEap = $ErrorActionPreference
$ErrorActionPreference = 'SilentlyContinue'
# The JVM on this machine dies at random with EXCEPTION_ACCESS_VIOLATION inside javac and d8
# (suspected bad RAM: the box also bugchecked with 0x50). A crashed run leaves no classes, so the
# compile step is retried with a clean output directory instead of failing the whole build.
$javacExit = 1
for ($try = 1; $try -le 3 -and $javacExit -ne 0; $try++) {
    if ($try -gt 1) { Write-Host "[warn] javac crashed, retry $try/3" }
    Remove-Item -Recurse -Force "$build\classes" -ErrorAction SilentlyContinue
    New-Item -ItemType Directory -Force -Path "$build\classes" | Out-Null
    $javacOut = & javac -J-Xshare:off -encoding UTF-8 -source 11 -target 11 -classpath $androidJar -d "$build\classes" @sources 2>&1
    $javacOut | ForEach-Object { Write-Host $_ }
    $javacExit = $LASTEXITCODE
    # Only a JVM crash is worth retrying. A real compile error must fail here, not after three tries.
    if ($javacExit -ne 0 -and ($javacOut -join "`n") -notmatch 'EXCEPTION_ACCESS_VIOLATION|A fatal error has been detected|InternalError') {
        throw 'javac failed (compile error, not a crash)'
    }
}
$ErrorActionPreference = $prevEap
if ($javacExit -ne 0) { throw 'javac failed' }

# ---------- 4. dex ----------
$classesJar = Join-Path $build 'classes.jar'
Remove-Item -Force $classesJar -ErrorAction SilentlyContinue
& jar cf $classesJar -C "$build\classes" .
if ($LASTEXITCODE -ne 0) { throw 'jar failed' }
$dexExit = 1
for ($try = 1; $try -le 3 -and $dexExit -ne 0; $try++) {
    if ($try -gt 1) { Write-Host "[warn] d8 crashed, retry $try/3" }
    Remove-Item -Recurse -Force "$build\dex" -ErrorAction SilentlyContinue
    New-Item -ItemType Directory -Force -Path "$build\dex" | Out-Null
    $d8Out = & "$bt\d8.bat" -JXshare:off --lib $androidJar --min-api $minApi --release --output "$build\dex" $classesJar 2>&1
    $d8Out | ForEach-Object { Write-Host $_ }
    $dexExit = $LASTEXITCODE
    if ($dexExit -ne 0 -and ($d8Out -join "`n") -notmatch 'EXCEPTION_ACCESS_VIOLATION|A fatal error has been detected|InternalError') {
        throw 'd8 failed (real error, not a crash)'
    }
}
if ($dexExit -ne 0) { throw 'd8 failed' }

$dex = Join-Path $build 'dex\classes.dex'
if (-not (Test-Path $dex)) { throw 'classes.dex not produced' }

Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open($unsigned, 'Update')
try {
    [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $dex, 'classes.dex') | Out-Null
    $jni = Join-Path $root 'app\src\main\jniLibs'
    if (Test-Path $jni) {
        foreach ($abiDir in Get-ChildItem $jni -Directory) {
            foreach ($so in Get-ChildItem $abiDir.FullName -File -Filter *.so) {
                $entry = "lib/$($abiDir.Name)/$($so.Name)"
                [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $so.FullName, $entry) | Out-Null
                Write-Host "[libs] $entry"
            }
        }
    }
} finally {
    $zip.Dispose()
}

# ---------- 5. align + sign ----------
$aligned = Join-Path $build 'base-aligned.apk'
& "$bt\zipalign.exe" -f -p 4 $unsigned $aligned
if ($LASTEXITCODE -ne 0) { throw 'zipalign failed' }

$apkName = 'NetMusic.apk'
$final = Join-Path $build $apkName
Remove-Item -Force $final -ErrorAction SilentlyContinue
& "$bt\apksigner.bat" sign --ks $store --ks-key-alias $apkAlias `
    --ks-pass "pass:$storePass" --key-pass "pass:$keyPass" `
    --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true `
    --out $final $aligned
if ($LASTEXITCODE -ne 0) { throw 'apksigner failed' }

& "$bt\apksigner.bat" verify --print-certs $final | Select-Object -First 3

$size = (Get-Item $final).Length
$sha  = (Get-FileHash -Algorithm SHA256 $final).Hash.ToLowerInvariant()

Write-Host ""
Write-Host "[ok] APK   : $final"
Write-Host ("[ok] size   : {0:N1} KB" -f ($size / 1024))
Write-Host "[ok] sha256 : $sha"
Write-Host "[ok] keystore: $store (alias $apkAlias)"
