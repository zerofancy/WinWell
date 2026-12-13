# WinWell

基于 **Kotlin + Compose Multiplatform 1.13 (Desktop) + Skiko + JNA** 的 Windows 随机换壁纸工具。

核心特性：
- **原图居中 + 模糊放大铺底**：按比例完整保留原图，非标比例（如竖图、超宽图）自动使用下采样高斯模糊 + 可调压暗遮罩铺底，并支持柔和投影、四周留白与微圆角。
- **Windows 原生 `IDesktopWallpaper` COM 接口**：自动读取每块显示器真实物理分辨率（无视系统 DPI 缩放），支持多显示器独立/同步壁纸与原生淡入淡出动画。
- **洗牌队列（Shuffle Bag）**：一轮内不重复播放，支持上一张 / 下一张历史回溯、后台预渲染下一张与目录增删热监听。
- **实时预览 + 系统托盘常驻**：设置页拖动参数滑块实时预览合成效果；关闭窗口后自动最小化到系统托盘。
- **AppCDS / AOT 启动加速**：发行包默认启用 Compose 1.13 `AppCdsAuto`（JDK 21 可用），并预留 `--aot-train` 入口以便搭配 JBR 25 切换至 `AotPrebuild`。

## 开发运行

需要 JDK 21+：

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

## 切换为最快的 JBR 25 `AotPrebuild`

若本机安装了 **JetBrains Runtime (JBR) 25**，可在 `build.gradle.kts` 中将 `buildTypes.release.aot` 修改为：

```kotlin
buildTypes.release.aot {
    mode = AotMode.AotPrebuild
}
```
