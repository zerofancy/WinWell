# WinWell

基于 **Kotlin + Compose Multiplatform 1.13 (Desktop) + Skiko + JNA** 的跨平台（Windows / Linux 桌面）随机换壁纸工具。

核心特性：
- **原图居中 + 两种背景效果**：按比例完整保留原图，非标比例（如竖图、超宽图）的留白由所选背景填充，并支持柔和投影、四周留白与微圆角。背景效果参考 [AWell](https://github.com/zerofancy/awell)：
  - **模糊铺底**（默认）：同图等比铺满 + 下采样高斯模糊 + 可调压暗遮罩。
  - **低多边形拼贴**：按照片主色生成低多边形三角网格色块，单色照片也有轻微明暗层次。
- **跨平台多显示器原生适配**：
  - **Windows**：原生 `IDesktopWallpaper` COM 接口，自动读取每块显示器真实物理分辨率（无视系统 DPI 缩放），支持多显示器独立/同步壁纸与原生淡入淡出动画。
  - **Linux 桌面**：自动识别桌面环境与显示器物理分辨率（`xrandr` / `kscreen-doctor` / `hyprctl` / `swaymsg`），支持 **KDE Plasma 5/6**（D-Bus 逐屏设置）、**GNOME / Ubuntu / Budgie / Cinnamon / MATE**（单屏 zoom / 多屏自动拼接 spanned 独立壁纸）、**XFCE**、**LXQt / LXDE**、**Hyprland / Sway / wlroots**（`swww` / `hyprpaper` / `swaymsg` / `swaybg`）以及通用 X11 窗口管理器（`feh` / `xwallpaper` / `nitrogen` / `hsetroot`）。
- **原生桌面集成**：
  - 配置与缓存遵循平台规范（Windows `%APPDATA%` / `%LOCALAPPDATA%`，Linux XDG `~/.config/winwell` 与 `~/.cache/winwell`）。
  - 支持原生文件夹选择器（Windows `IFileOpenDialog`，Linux `kdialog` / `zenity`）、文件管理器定位（`explorer.exe /select` / Freedesktop `FileManager1` / `xdg-open`）与开机自启（Windows 注册表 / Linux `~/.config/autostart/winwell.desktop`）。
- **洗牌队列（Shuffle Bag）**：一轮内不重复播放，支持上一张 / 下一张历史回溯、后台预渲染下一张与目录增删热监听。
- **实时预览 + 系统托盘常驻**：设置页拖动参数滑块实时预览合成效果；关闭窗口后自动最小化到系统托盘（Linux 优先使用原生 D-Bus `org.kde.StatusNotifierItem` 透明高清托盘图标，无 SNI 宿主时回退至 AWT 托盘；无系统托盘环境时自动保持窗口可见）。
- **AppCDS / AOT 启动加速**：发行包默认启用 Compose 1.13 `AppCdsAuto`（JDK 21 可用），并预留 `--aot-train` 入口以便搭配 JBR 25 切换至 `AotPrebuild`。

## 开发运行

需要 JDK 21+：

### Windows

```powershell
# 运行单元测试
.\gradlew.bat test

# 启动应用
.\gradlew.bat run

# 构建带 AppCDS 加速的发行版目录（位于 build/compose/binaries/main-release/app/WinWell）
.\gradlew.bat createReleaseDistributable

# 构建 Windows MSI 安装包
.\gradlew.bat packageReleaseMsi
```

### Linux 桌面

```bash
# 运行单元测试
./gradlew test

# 启动应用
./gradlew run

# 构建带 AppCDS 加速的发行版目录（位于 build/compose/binaries/main-release/app/winwell）
./gradlew createReleaseDistributable

# 构建 Debian / Ubuntu .deb 安装包（需安装 dpkg-deb / fakeroot）
./gradlew packageReleaseDeb

# 构建 Fedora / RHEL .rpm 安装包（需安装 rpmbuild）
./gradlew packageReleaseRpm
```

## 自动更新与版本发布（Updater Server）

本项目已通过官方 `kmp-updater-compose` SDK 接入更新服务 `https://zp.ntutn.top/`（软件内部名 `winwell`，包类型 `msi`）：
- 启动后静默检查更新，也可在设置窗口的「应用更新」卡片或系统托盘右键菜单中手动点击「检查更新」。
- 支持应用内流式下载与 SHA-256 / SHA-512 校验，下载完成后可在资源管理器中直接定位安装包。
- 版本号集中在 `gradle.properties` 中维护（`winwell.versionName` 与 `winwell.versionCode`，更新比较严格以 `versionCode` 数值为准）。

### 发布新版本

1. 在 `https://zp.ntutn.top/admin` 创建软件 `winwell` 并签发发布 Token（如需 R2 直传请勾选 R2 权限）。
2. 更新 `gradle.properties` 中的 `winwell.versionName` 与递增后的 `winwell.versionCode`。
3. 本地执行发布脚本（可在 `local.properties` 中替换 `winwell.updater.publishToken` 占位值，或通过环境变量 `PUBLISH_TOKEN` 传入；CI 可在仓库 Secrets 中配置 `PUBLISH_TOKEN` 后通过 `v*` 标签或手动触发 `.github/workflows/release.yml`）：

```powershell
# 方式一：已填写 local.properties 中的 winwell.updater.publishToken
.\scripts\publish-release.ps1 -Build -Notes "更新说明"

# 方式二：通过环境变量覆盖
$env:PUBLISH_TOKEN = "<your-publish-token>"
.\scripts\publish-release.ps1 -Build -Notes "更新说明"
```

## 切换为最快的 JBR 25 `AotPrebuild`

若本机安装了 **JetBrains Runtime (JBR) 25**，可在 `build.gradle.kts` 中将 `buildTypes.release.aot` 修改为：

```kotlin
buildTypes.release.aot {
    mode = AotMode.AotPrebuild
}
```
