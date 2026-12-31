# 超级遥控（超级权限版）

手机遥控的超级权限版源码，与仓库根目录的普通版严格区分、互不参与更新：
普通版给无 root 的盒子用；本目录是独立应用（包名 `com.mibox.remote.super`），
只做超级权限模式，需要盒子已 root（root 桥或 su 授权），无 root 时界面锁定，
不会退化成普通模式。

> 本目录只放源码，**不提供安装包下载**，仓库内没有 APK、没有 Release。

## 功能

- 盒子端 8080 网页服务，手机扫码/局域网地址进网页遥控；开机弹窗显示连接二维码和地址
- 四分区触控板（点方向区=方向键、中心圈=确定）、两侧图标键、打字发送/发送+搜索
- 鼠标模式：相对移动（像笔记本触控板）、电视悬浮光标、WebSocket 长连接、点击/双击/长按拖动
- 静默安装/卸载、强杀、清缓存、应用管理、传文件到 Download、抓界面点字
- 安装后注入为默认输入法、无桌面图标、开机自启后台保活、设备管理器防卸载
- 输入法设置入口（状态/二维码/开机弹窗/光标大小/鼠标速度/日志/重启）、运行日志复制
- 壁纸同步背景、统一设备校验、安装包自动删除

当前源码版本 1.2.10。

## 构建

需要 JDK 17 与 Android SDK build-tools 28.0.3（脚本里 `JAVA_HOME`、`ANDROID_SDK`
可用环境变量覆盖）。签名密钥自备，仓库不含密钥与口令：

```bash
export KEYSTORE=/path/to/your.keystore
export KEY_ALIAS=your-alias
export KEY_PASS=your-password
./build.sh
```

说明：应用图标（mipmap PNG）为二进制文件，未入库；自行构建时请在
`res/mipmap-*/ic_launcher.png` 放入自己的图标，或去掉 Manifest 里的
`android:icon`。构建产物 APK 不在本仓库提供下载。
