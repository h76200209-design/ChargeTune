# ChargeTune 1.6.1

在手机上查看电池侧功率、调节充电上限、预约下一次充电和管理温度自定义档。配套的 Windows 客户端可离线编辑 DTBO，也可以通过 ADB 操作手机上的同一模块。

[安装、机型支持和回退说明](ChargeTune-1.6.1.md) · [Windows 客户端](desktop/README.md) · [本版审查与测试](VALIDATION.md)

**[下载手机单刷包](<https://github.com/h76200209-design/ChargeTune/raw/refs/heads/downloads/v1.6.1/ChargeTune-1.6.1-Module.zip>)** · [APK](<https://github.com/h76200209-design/ChargeTune/raw/refs/heads/downloads/v1.6.1/ChargeTune-1.6.1.apk>) · [Windows EXE](<https://github.com/h76200209-design/ChargeTune/raw/refs/heads/downloads/v1.6.1/ChargeTune-1.6.1.exe>) · [完整包](<https://github.com/h76200209-design/ChargeTune/raw/refs/heads/downloads/v1.6.1/ChargeTune-1.6.1-Bundle.zip>) · [源码 ZIP](<https://github.com/h76200209-design/ChargeTune/raw/refs/heads/downloads/v1.6.1/ChargeTune-1.6.1-Source.zip>) · [SHA-256](<https://github.com/h76200209-design/ChargeTune/raw/refs/heads/downloads/v1.6.1/SHA256SUMS.txt>) · [历史版本与截图](https://github.com/h76200209-design/ChargeTune/tree/downloads)

## 先选对文件

| 文件 | 用途 |
| --- | --- |
| `ChargeTune-1.6.1-Module.zip` | 手机在 Root 管理器的模块页安装这个 ZIP，启用后重启。首次启动会尝试为主用户安装或升级 APK。 |
| `ChargeTune-1.6.1.apk` | 单独补装应用。应用和管理器 WebUI 都可以操作同一个后台服务。 |
| `ChargeTune-1.6.1.exe` | Windows 桌面工具。离线查看镜像不需要手机。 |
| `ChargeTune-1.6.1-Bundle.zip` | 可解压的配套文件和校验清单。 |

**GitHub 的 Source code 压缩包是开发用工程。请勿直接当作手机模块刷入。** 安装模块时不会自动修改充电目标、温控或分区。调节需 root 及本机兼容的驱动。

- 从 1.6.0 或 1.5.x 升级请覆盖安装模块并重启。MCA 实时目标与预约最高 70 W，驱动上限按本机档位、原始限流和温控分别处理。功率页现在是首页，充电时点快捷值或拖动滑块松手即可写入并回读。未充电时可设置一次性预约。功率请求和电池侧读数分开显示。
- 小米 13 Pro、MIX 4、REDMI K90、REDMI K90 Ultra、一加 Ace 6 至尊版和真我 GT7 Pro 均有对应的镜像识别与编辑逻辑。实时调节另行检测 OPlus、高通和 MCA 接口。MCA 从本机设备树选档，缺表或快充列同值时尝试独立快充投票、可用的高通限流或直接电流接口。投票分别核对单泵和多泵的有效限值，只改变 ChargeTune 自己的快充请求。机型和固定表摘要不参与实时写入授权。
- 温度联动统一为「自定义」。兼容的小米系设备另有「小米专属 · 定制温控」。切换定制时自定义档暂停，恢复官方后按原参数继续。高温触发最大可设 52 °C，默认 43 °C。这一范围不代表推荐工作温度。
- 在「功率 → 循环与容量」查看可用接口。改写前备份，恢复真实循环时读取最新独立计数。没有独立计数时不提供循环改写。
- 新版默认冰川青，保留浅色、深色和已有主题。点功率页右上角四格图标可拖动首页卡片，点「完成」保存。设置里可以单独切换液态玻璃和简化动效。界面只在前台绘制曲线，温度联动和预约由模块在手机本地执行。

## 目录

| 路径 | 内容 |
| --- | --- |
| `app/src/main` | Kotlin、Compose、设备识别、镜像编辑、恢复记录和受限的模块客户端 |
| `app/src/test` | 单元测试及可选镜像对照 |
| `module` | 安装、自动安装 APK、控制器、后台调节、温控挂载和 WebUI |
| `module-tests` | 普通文件驱动模拟、浏览器交互及隔离 Android 模拟器测试 |
| `desktop` | C# / WPF、ADB 接口、离线编辑器和测试 |
| `tools/package_module.py` | 白名单打包，校验包名、签名、版本、组件、CRC 和落盘文件 |

## 构建

Android 使用 JDK 21、Android SDK 37.2 和对应 Build Tools，通过 `ANDROID_HOME` 或本地 `local.properties` 指定 SDK。工程自带 Gradle Wrapper，首次构建需要取得依赖。以下命令在项目根目录运行。

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleRelease
.\desktop\build.ps1 -Test
```

Android 输出位于 `app/build/outputs/apk/release/app-release.apk`，目标为 Android 13 及以上 ARM64。桌面端使用 Windows .NET Framework 4.8。构建脚本不会修改手机。

### 原生依赖与本地打包

仓库原有 `app/src/main/jniLibs/arm64-v8a/libchargetune.so` 是预编译的旧版引擎。项目未包含它的 Rust 源码。小米预设生成器使用苏疫杆菌的 Eclipse v6.2。该组件也只有预编译文件，未随这次源码提交重新分发。项目不包含个人签名材料、手机备份、厂商温控模板、样本镜像或五个参考模块。

如已持有对应组件，可以传入原始生成器、含 `functions/Eclipse` 的原模块，或含 `lib/Eclipse` 的本版单刷 ZIP。打包器只读取指定条目，不执行外部安装脚本。生成器 SHA-256 为 `d38020534be59e2c8ba641bf7911ed72209909db212532699b48e72319379aad`。

```powershell
python -B tools/package_module.py --local --engine "C:\inputs\Eclipse-v6.2.zip"
python -B tools/package_module.py --local --engine "C:\inputs\Eclipse-v6.2.zip" --check
```

本地生成的可刷 ZIP 位于 `build/local/`。使用 Python 3.10 及以上。自编译 APK 使用开发者自己环境中的签名，不能覆盖由其他证书签名的同名应用。正式打包路径另行核对固定的发布摘要和证书。不要上传私钥或通过卸载来处理签名冲突，以免丢失应用备份。

## 验证

```powershell
python -B module-tests/backend.py
python -B module-tests/companion.py
node module-tests/webui.cjs
```

Windows 的 shell 测试使用 Git for Windows 自带的 dash 或 bash。WebUI 测试需要可用的 playwright-core 和 Chromium。Android 模拟器测试限定为名为 tune、序号 emulator-5582 的独立测试环境。`android_companion.py` 会在空白模拟器中安装并移除自己的测试包，要求已在根目录准备好相应发布文件。`android_worker.py` 仅对临时目录中的普通文件执行后台测试，均不应在真实手机上运行。

- 可选的设备样本用 `CHARGETUNE_SAMPLES` 指定目录，K90 原始样本用 `CHARGETUNE_LEGACY` 指定。`CHARGETUNE_K90_STOCK` 和 `CHARGETUNE_K90_4070` 可单独指定对应文件。实际文件名见测试代码。完整的桌面样本测试另运行 `.\desktop\offline\tests\run.ps1`。
- Linux 上配有 qemu-aarch64 时，可用 `python -B module-tests/native_profiles.py --engine /path/to/Eclipse` 在模拟挂载环境测试原生组件。Windows 可附加 `--wsl 发行版名` 使用已有 Linux 工具链。
- 充电协议、硬件驱动与厂商服务差异需要实机验证。测试不保证可达到指定瓦数，也不保证任意修改后的镜像可启动。
