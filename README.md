# 手机遥控 (MobileRemote)

> 把手机变成电视 / 电视盒子的遥控器。同一 WiFi 下自动发现盒子，手机上打字、传文件、装应用、抓界面地址，比遥控器按方向键快得多。

这个仓库同时放三样东西：**安装包**、**应用介绍与用法**、**全部源码（MIT 开源）**。

源码已全部开源（`box/` 盒子端、`android/` 安卓壳、`harmony/` 鸿蒙壳），采用 MIT 协议，见 [LICENSE](LICENSE)：可以随便读、改、自己编译、商用、二次分发，只要保留版权声明与许可声明；仓库里不含任何证书、私钥和开发者账号信息，安装包请用你自己的签名重打。

| 装在哪 | 文件 | 大小 | 说明 |
| --- | --- | --- | --- |
| 电视 / 电视盒子 | `手机遥控-盒子端-1.9.apk` | 357 KB | 盒子端。装完开机自启，在盒子内部跑 8080 服务；1.9 起自带「手机遥控输入法」，手机打字直接进电视输入框 |
| 安卓手机 / 平板 | `手机遥控-安卓端-1.0.apk` | 105 KB | 安卓客户端。打开自动扫描盒子 |
| 鸿蒙手机 | `手机遥控-鸿蒙端-1.0.hap` | 208 KB | 鸿蒙客户端。需用侧载工具安装 |

**下载**：仓库根目录点了就能下，或用直链（前面加 gh-proxy 前缀，国内可直连）：

- 鸿蒙：`https://gh-proxy.com/https://raw.githubusercontent.com/zyz520184/MobileRemote/main/手机遥控-鸿蒙端-1.0.hap`
- 安卓：`https://gh-proxy.com/https://raw.githubusercontent.com/zyz520184/MobileRemote/main/手机遥控-安卓端-1.0.apk`
- 盒子端：`https://gh-proxy.com/https://raw.githubusercontent.com/zyz520184/MobileRemote/main/手机遥控-盒子端-1.9.apk`

国内直连 GitHub 慢的话，在地址前加 `https://gh-proxy.com/` 即可。

## 它怎么工作

盒子端 APK 装在电视盒子上，启动后在**盒子内部**开一个网页服务（默认 8080 端口），电视首页显示地址和二维码。手机端只是个壳：连上盒子后加载的就是盒子里的那张网页，所以功能升级只改盒子端，手机端不用跟着重装。

没有客户端也能用：电视上打开二级页「手机连接」，手机浏览器扫二维码直接进。

整条链路纯局域网，不经过任何云端服务器，也不上传任何数据。

## 功能

- **触控板遥控**：中间一整块触控区滑动移动焦点，轻点确定，长按菜单；四周放常用键（返回 / 主页 / 音量 / 菜单 / 电源 / 鼠标切换）。触控板与常用键合成一个大方块，一行排开。
- **鼠标模式**：电视界面上的控件点不动时，用方向键在可点元素之间几何跳转，白框落位后点一次就打开。
- **打字**：手机键盘直接输入到电视输入框，搜片名、输地址不用再一个个按方向键。
- **手机输入法**：盒子端自带一个系统输入法。电视上点任意输入框，屏幕底部只出现一条小胶囊（在手机上输入 · IP:8080），不弹九宫格；手机网页打字、删字、回车直接作用到电视输入框。对「用系统输入框」的应用生效（HGTV 搜索框、系统设置、ES 等）；自带自绘键盘的应用（如 MyDouyin TV）不请求系统输入法，/ime 会自动退回原有写入通道，不会静默失败。
- **传文件**：手机选文件传到盒子 `Download` 目录（集成在遥控的「上翻」位）。装不装、装哪个由你在电视上决定，客户端不自动安装、不强制替换。
- **抓界面**：一键读取当前前台的应用包名 / Activity / 地址（集成在「下翻」位），找影视源、排查界面很方便。
- **开应用 / 装卸**：自动读盒子已安装的应用，点一下就在电视上打开；也能就地卸载（开应用与装卸并排对齐）。
- **后台常驻**：开机自启 + 独立守护进程 + 无障碍服务 + WakeLock/WifiLock，退到后台、息屏都不断连。
- **运行日志**：盒子端按天记日志，只保留最近 7 天，页面上一点就能复制发出去排障。
- **通用，不绑任何 App**：不依赖某个影视软件，换任何盒子、任何电视桌面都能用。

## 快速开始

1. **装盒子端**：把 `手机遥控-盒子端-1.9.apk` 传到盒子 `Download`（U 盘、手机传文件、adb push 都行），在电视上用文件管理器安装并打开一次；再到系统设置里开启本应用的**无障碍服务**（遥控、打字、开应用都靠它）。
2. **装手机端**：手机和盒子连同一个 WiFi。安卓装 APK；鸿蒙用侧载工具装 HAP。
3. **连接**：打开客户端会自动扫描同网段的盒子，点扫到的设备即连。扫不到就展开「手动输入」，填电视首页显示的地址（形如 `192.168.1.100:8080`）。

连接后电视首页会显示当前连接的手机；规格上最多 2 台，连第 3 台会自动顶掉最旧的那台。

## 鸿蒙 HAP 安装说明

HAP 不能双击直接安装，**必须借助侧载工具**：

- **轻启 · 安装器**：手机上直接把 HAP 装进系统
- **小白调试助手**：手机端侧载工具，同样可以装 HAP
- **HAP STORE / hokit** 等同类侧载工具
- 电脑侧：`hdc install 手机遥控-鸿蒙端-1.0.hap`

发布版 HAP 用的是**华为 AGC 发布证书 + 发布 Profile**（不是调试签名、不带 device-ids 白名单），任何鸿蒙设备都能装。自己改代码重打包时，请用你自己的开发者证书签名，仓库里不含任何证书文件。

## 源码结构

```
box/         盒子端（电视上跑的那个），普通 Java 工程，不用 gradle
  app/AndroidManifest.xml       清单：包名、四个组件、权限
  app/assets/page.html          手机连上后看到的那张网页（UI 全在这里）
  app/assets/bg.jpg             背景图（可换成自己的）
  app/assets/qr.png             盒子首页二维码中间的小图标
  app/src/com/mibox/remote/tv/
      HttpService.java          8080 HTTP 服务：路由、页面、传文件、装卸、日志接口
      KeyService.java           无障碍服务：按键、点元素、写文字、抓界面
      Log.java                  运行日志：按天一个文件、留 7 天、总量上限 4 MB
      RemoteIme.java            输入法服务：电视不画键盘，只在底部留一条提示，文字由手机网页提交
      GuardService.java         守护进程（:guard 进程，防被系统清掉）
      MainActivity.java         电视上的主界面（地址、二维码、清空名额）
      Adb.java                  盒子内部 adb 客户端（可选，见下）
      SelfFix.java Net.java Inject.java KeepAlive.java BootReceiver.java
  app/res/xml/method.xml        输入法声明（subtype / 设置入口）
  build.ps1                     一键打包（aapt2 + javac + d8 + zipalign + apksigner）

android/     安卓手机端：只有一个 WebView 壳
  app/src/com/mibox/remote/client/MainActivity.java   扫描 + 手动输入 + 加载盒子页面
  app/assets/setup.html                               连接页（扫到的设备列表）
  build.ps1

harmony/     鸿蒙手机端：ArkTS + Web 组件，同一套逻辑
  entry/src/main/ets/pages/Index.ets                  连接页（自动扫描 + 手动输入）
  AppScope/app.json5                                  bundleName / 版本号
```

`box/app/assets/adbkey` **不在仓库里**：那是盒子自己的 ADB 私钥（PKCS#8），属于凭据。需要盒子端启用 ADB 相关能力时，自己用 `adb keygen box/app/assets/adbkey` 生成一个；不放也不影响遥控、打字、传文件这些主要功能（相关功能会自动关闭）。

### 素材说明

仓库里带齐了能跑起来的最小素材，都允许你换成自己的：

| 文件 | 用途 |
| --- | --- |
| `assets/icon.png` | 应用图标源图（512×512）。`build.ps1` 会用它自动生成 5 个密度的 `ic_launcher.png` |
| `box/app/assets/bg.jpg` | 电视大屏背景，换成自己喜欢的图即可；删掉就是纯黑背景 |
| `box/app/assets/qr.png` | 二维码中间的小图标，可删 |
| `box/app/assets/qrcode.min.js` | 生成二维码用的第三方库，来自 [davidshimjs/qrcodejs](https://github.com/davidshimjs/qrcodejs)（MIT），原样保留 |
| `harmony/**/media/*.png` | 鸿蒙应用图标（`app_icon` / `icon` / `startIcon`），同一张图即可 |

## 自行编译

三端都不依赖 Android Studio / gradle / DevEco 的图形界面，命令行脚本即可。

**盒子端 / 安卓端**（Windows PowerShell 7）：

```powershell
# 需要：Android SDK build-tools（aapt2 / zipalign / apksigner / lib\d8.jar）、一份 android.jar、JDK 8+
$env:ANDROID_BT  = 'C:\android-sdk\build-tools\34.0.0'
$env:ANDROID_JAR = 'C:\android-sdk\platforms\android-33\android.jar'
$env:JAVA_BIN    = 'C:\Program Files\Java\jdk1.8.0_202\bin'

cd box;     .\build.ps1     # 产出 box/build/MobileRemote-box.apk
cd ..\android; .\build.ps1  # 产出 android/build/MobileRemote-android.apk
```

两个脚本都会在首次构建时自动生成一个自签名 `debug.keystore`（口令见脚本里的 `$ksPass`，默认 `changeit`），**换掉它、用你自己的签名再分发**。

**鸿蒙端**（装了 DevEco Studio 的机器）：

```powershell
$env:DEVECO_SDK_HOME = '你的 DevEco Studio\sdk'
$env:JAVA_HOME       = '你的 DevEco Studio\jbr'
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
cd harmony
& '…\DevEco Studio\tools\node\node.exe' '…\DevEco Studio\tools\hvigor\bin\hvigorw.js' `
    --mode module -p product=default assembleHap --no-daemon
# 未签名包在 entry\build\default\outputs\default\entry-default-unsigned.hap
```

`build-profile.json5` 里的 `signingConfigs` 故意留空：签名要用你自己的 AGC 证书 + Profile，通过 DevEco 的自动签名或 `hap-sign-tool.jar sign-app` 完成。

## 改端口和包名

- **端口**：盒子端 `HttpService.PORT`（默认 8080）；安卓壳 `MainActivity.PORT`；鸿蒙壳 `Index.ets` 里的 `const PORT`。三处一起改，客户端扫描也只探这个端口。
- **包名**：盒子端现为 `com.mibox.remote.tv`（1.5 起改用，1.4 及以前是 `com.xiaomi.voicecontrol`）。小米盒子固件的存活白名单里认的是旧包名，用新包名时记得在系统里给应用加电池优化 / 自启动白名单，否则退到后台容易被清。改名要同步改 `AndroidManifest.xml`、`app/src` 下的包路径和 `build.ps1`。
- 客户端包名 `com.mibox.remote.client`（安卓与鸿蒙一致），可自由改。

## 运行日志（排障用）

盒子端会自己记日志，位置 `/data/data/<包名>/files/logs/box-yyyyMMdd.log`，**只保留最近 7 天**，总量超过 4 MB 时从最旧的开始删。

三个入口：

- 手机页面最下面的「运行日志」卡片：点「看日志」，再点「复制」，整段直接发给开发者
- 电脑浏览器：`http://盒子IP:8080/logs`（可刷新、可清空）
- 纯文本：`http://盒子IP:8080/logs.txt?n=800`

记的内容是启动、端口绑定、无障碍连断、按键/打字/传文件/装卸载、异常堆栈这类关键节点，不记任何文件内容。手机端（安卓 / 鸿蒙壳）不写日志——它只是个 WebView，故障基本都发生在盒子和网络那一侧，盒子日志足够定位。

## 常见问题

**电视首页什么都不显示？**
确认盒子端 APK 已打开过一次，并且在系统设置里开启无障碍服务；部分固件需要把应用加入电池优化白名单。

**连上一会儿就断 / 自己退出？**
看「运行日志」里有没有 `a11y 无障碍服务被销毁`、`svc 监听失败` 之类；确认守护进程还在（通知栏「手机遥控守护中」）。盒子重启后会自动拉起。

**点「确定」没反应？**
页面右上角切到「鼠标」模式，让白框落到目标上再点；或先点目标位置、再点一次确认。

**能装别的 APK 吗？**
可以。传文件只负责把安装包放到盒子 `Download`，装什么、装不装由你在电视上决定；不自动安装，也不会删自己的备份包。

**手机端能远程投屏 / 看画面吗？**
不能。这个项目只做遥控与文件投送，不抓画面、不传屏幕内容。

## 版本

| 版本 | 日期 | 说明 |
| --- | --- | --- |
| 盒子端 1.9 | 2026-12-30 | 新增系统输入法（电视端只在底部留一条「在手机上输入」提示，手机网页打字直接进电视输入框）；修复「开应用 / 装卸应用」列表把页面撑高、上下模块错位，改为固定高度内滚动；`/status` 增 `ime=`，新增 `/ime` 接口 |
| 盒子端 1.4 | 2026-12-29 | 新增运行日志（按天落盘、保留 7 天、可一键复制）；日志接口 `/logs`、`/logs.txt`、`/logs.clear` |
| 盒子端 1.3 | 2026-12-28 | 触控板 + 鼠标模式，单击确定走智能兜底，手势误触修复，开应用/装卸对齐，后台保活 |
| 客户端 1.0（安卓 / 鸿蒙） | 2026-12-28 | 首个发布版：自动扫描 + 手动输入，鸿蒙为 AGC 发布证书签名 |

## 说明

- **个人自用项目，不是官方产品**，与小米、华为官方无关，不含任何官方代码或资源。
- **发布渠道只有本仓库根目录的那三个文件**（`手机遥控-盒子端-*` / `手机遥控-安卓端-*` / `手机遥控-鸿蒙端-*`）及其直链。我不会在别的地方另发安装包；其他渠道出现的同名包都不是我发的，别装。
- 源码以 MIT 协议开源，随便改随便用；**发布版安装包请用你自己的签名重打**。
- 仓库不含任何私钥、证书、开发者账号信息。

