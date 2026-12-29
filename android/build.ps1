# 编译安卓客户端壳 APK（不依赖 gradle：aapt2 → javac → d8 → zipalign → apksigner）
#
# 需要自己准备：
#   · Android SDK build-tools（里面有 aapt2.exe / zipalign.exe / apksigner.bat，以及 lib\d8.jar）
#   · 一份 android.jar（platforms\android-33 之类都行，本工程按 minSdk 19 编译）
#   · JDK 8 以上（javac / java / keytool）
#
# 三个工具路径默认读环境变量，没有就改下面的默认值。
$ErrorActionPreference = 'Stop'

$proj = $PSScriptRoot
$app  = Join-Path $proj 'app'
$bt   = if ($env:ANDROID_BT)  { $env:ANDROID_BT }  else { 'C:\android-sdk\build-tools\34.0.0' }
$jar  = if ($env:ANDROID_JAR) { $env:ANDROID_JAR } else { 'C:\android-sdk\platforms\android-33\android.jar' }
$jdk  = if ($env:JAVA_BIN)    { $env:JAVA_BIN }    else { 'C:\Program Files\Java\jdk1.8.0_202\bin' }
$env:JAVA_HOME = Split-Path $jdk -Parent
$env:PATH = "$jdk;$env:PATH"
$out  = Join-Path $proj 'build'

# 自签名口令，随便改；第一次构建会自动生成 debug.keystore
$ksPass = 'changeit'

if (-not (Test-Path $jar)) { throw "找不到 android.jar：$jar（可设环境变量 ANDROID_JAR）" }
if (-not (Test-Path "$bt\aapt2.exe")) { throw "找不到 aapt2：$bt（可设环境变量 ANDROID_BT）" }

# 应用图标：仓库里只放一张根目录 assets/icon.png，这里按密度自动生成 mipmap 图
Add-Type -AssemblyName System.Drawing
$iconSrc = Join-Path (Split-Path $proj -Parent) 'assets\icon.png'
$dens = [ordered]@{ mdpi = 48; hdpi = 72; xhdpi = 96; xxhdpi = 144; xxxhdpi = 192 }
foreach ($k in $dens.Keys) {
    $dst = Join-Path $app "res\mipmap-$k\ic_launcher.png"
    if (Test-Path $dst) { continue }
    if (-not (Test-Path $iconSrc)) { throw "缺图标：$iconSrc（放一张 512×512 PNG，或自己往 app\res\mipmap-*\ 里放 ic_launcher.png）" }
    New-Item -ItemType Directory -Force -Path (Split-Path $dst -Parent) | Out-Null
    $src = [System.Drawing.Image]::FromFile((Resolve-Path $iconSrc))
    $sz = $dens[$k]
    $bmp = New-Object System.Drawing.Bitmap($sz, $sz)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
    $g.DrawImage($src, 0, 0, $sz, $sz)
    $g.Dispose(); $src.Dispose()
    $bmp.Save($dst, [System.Drawing.Imaging.ImageFormat]::Png)
    $bmp.Dispose()
    "icon: mipmap-$k ($sz px)"
}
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

# 6) 对齐 + 签名（第一次会自动生成一个自签名 keystore）
$ks = Join-Path $proj 'debug.keystore'
if (-not (Test-Path $ks)) {
    & "$jdk\keytool.exe" -genkeypair -v -keystore $ks -storepass $ksPass -keypass $ksPass `
        -alias mibox -keyalg RSA -keysize 2048 -validity 10000 `
        -dname "CN=MobileRemote-Client, OU=Home, O=Home, C=CN" | Out-Null
}
& "$bt\zipalign.exe" -f -p 4 $apk "$out\app-aligned.apk"
if ($LASTEXITCODE -ne 0) { throw 'zipalign 失败' }

& "$bt\apksigner.bat" sign --ks $ks --ks-pass "pass:$ksPass" --key-pass "pass:$ksPass" `
    --v1-signing-enabled true --v2-signing-enabled true `
    --out "$out\MobileRemote-android.apk" "$out\app-aligned.apk"
if ($LASTEXITCODE -ne 0) { throw 'apksigner 失败' }

& "$bt\apksigner.bat" verify --print-certs "$out\MobileRemote-android.apk" | Select-Object -First 3
"signed ok: $out\MobileRemote-android.apk  " + (Get-Item "$out\MobileRemote-android.apk").Length + " bytes"
