# 编译 com.mibox.remote 为可安装 APK（不依赖 gradle）
$ErrorActionPreference = 'Stop'

$proj = 'C:\Users\HUAWEI\Doubao\chats\2026-11-25\new-chat\mibox-remote-tv'
$app  = Join-Path $proj 'app'
$bt   = 'D:\mibox-build\bt34\android-14'
$jar  = 'D:\mibox-build\android.jar'
$jdk  = 'D:\DevTools\DevEco Studio\jbr\bin'
$env:JAVA_HOME = 'D:\DevTools\DevEco Studio\jbr'
$env:PATH = "$jdk;$env:PATH"
$out  = Join-Path $proj 'build'

Remove-Item -LiteralPath $out -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path $out, "$out\gen", "$out\classes", "$out\dex" | Out-Null

# 1) 资源编译
& "$bt\aapt2.exe" compile --dir "$app\res" -o "$out\res.zip"
if ($LASTEXITCODE -ne 0) { throw 'aapt2 compile 失败' }

# 2) 链接 + 生成 R.java（assets 一并打入）
& "$bt\aapt2.exe" link -o "$out\base.apk" -I $jar `
    --manifest "$app\AndroidManifest.xml" `
    -R "$out\res.zip" `
    -A "$app\assets" `
    --java "$out\gen" `
    --auto-add-overlay `
    --min-sdk-version 19 --target-sdk-version 22
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link 失败' }

# 3) 编译 Java
$srcs = @()
$srcs += Get-ChildItem -LiteralPath "$app\src" -Recurse -Filter *.java | ForEach-Object { $_.FullName }
$srcs += Get-ChildItem -LiteralPath "$out\gen" -Recurse -Filter *.java | ForEach-Object { $_.FullName }
& "$jdk\javac.exe" -nowarn -encoding UTF-8 -source 8 -target 8 -bootclasspath $jar -d "$out\classes" $srcs 2>&1 | ForEach-Object { $_ }
if ($LASTEXITCODE -ne 0) { throw 'javac 失败' }

# 4) dex
$classFiles = Get-ChildItem -LiteralPath "$out\classes" -Recurse -Filter *.class | ForEach-Object { $_.FullName }
& "$jdk\java.exe" -cp "$bt\lib\d8.jar" com.android.tools.r8.D8 `
    --min-api 19 --lib $jar --output "$out\dex" $classFiles
if ($LASTEXITCODE -ne 0) { throw 'd8 失败' }

# 5) 把 classes.dex 塞进 apk
Add-Type -AssemblyName System.IO.Compression.FileSystem
$apk = "$out\app-unaligned.apk"
Copy-Item -LiteralPath "$out\base.apk" -Destination $apk -Force
$zip = [System.IO.Compression.ZipFile]::Open($apk, 'Update')
$entry = $zip.CreateEntry('classes.dex', [System.IO.Compression.CompressionLevel]::NoCompression)
$es = $entry.Open()
$bytes = [IO.File]::ReadAllBytes("$out\dex\classes.dex")
$es.Write($bytes, 0, $bytes.Length)
$es.Close()
$zip.Dispose()

# 6) 对齐 + 签名
$ks = "$proj\debug.keystore"
if (-not (Test-Path $ks)) {
    & "$jdk\keytool.exe" -genkeypair -v -keystore $ks -storepass mibox123 -keypass mibox123 `
        -alias mibox -keyalg RSA -keysize 2048 -validity 10000 `
        -dname "CN=MiBox Remote, OU=Home, O=Home, L=ES, S=HB, C=CN" | Out-Null
}
& "$bt\zipalign.exe" -f -p 4 $apk "$out\app-aligned.apk"
if ($LASTEXITCODE -ne 0) { throw 'zipalign 失败' }

& "$bt\apksigner.bat" sign --ks $ks --ks-pass pass:mibox123 --key-pass pass:mibox123 `
    --v1-signing-enabled true --v2-signing-enabled true `
    --out "$out\MiBoxRemote.apk" "$out\app-aligned.apk"
if ($LASTEXITCODE -ne 0) { throw 'apksigner 失败' }

& "$bt\apksigner.bat" verify --print-certs "$out\MiBoxRemote.apk" | Select-Object -First 3
"signed ok: $out\MiBoxRemote.apk  " + (Get-Item "$out\MiBoxRemote.apk").Length + " bytes"
