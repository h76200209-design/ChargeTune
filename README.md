# ChargeTune 下载

手机安装 **ChargeTune-1.6.1-Module.zip**，启用并重启。已装 1.6.0 也请覆盖安装模块，单独换 APK 会继续使用旧控制器。配套的 Bundle、Source 以及整个分支的 ZIP 均不可刷入。

**[下载手机单刷包](<https://github.com/h76200209-design/ChargeTune/raw/refs/heads/downloads/v1.6.1/ChargeTune-1.6.1-Module.zip>)** · [APK](<https://github.com/h76200209-design/ChargeTune/raw/refs/heads/downloads/v1.6.1/ChargeTune-1.6.1.apk>) · [Windows EXE](<https://github.com/h76200209-design/ChargeTune/raw/refs/heads/downloads/v1.6.1/ChargeTune-1.6.1.exe>) · [完整包](<https://github.com/h76200209-design/ChargeTune/raw/refs/heads/downloads/v1.6.1/ChargeTune-1.6.1-Bundle.zip>) · [源码 ZIP](<https://github.com/h76200209-design/ChargeTune/raw/refs/heads/downloads/v1.6.1/ChargeTune-1.6.1-Source.zip>) · [SHA-256](<https://github.com/h76200209-design/ChargeTune/raw/refs/heads/downloads/v1.6.1/SHA256SUMS.txt>)

本次为 MCA 快充增加了独立的电流请求。当快充列全部同值且手机开放兼容接口时，可以用功率页的滑块调节并分别回读单泵、多泵。70 W 是可设置的目标上限。电池侧功率另行采样，其他更低的系统限制仍然有效。详见[安装与回退](v1.6.1/ChargeTune-1.6.1.md)和[验证记录](v1.6.1/VALIDATION.md)。

## 1.6.1 功率页

以下为 Android 17 模拟器画面。前三张使用模拟驱动和电池数据验证界面与回读，未在实体手机上测量功率。

| 30 W 请求 | 70 W 遇到其他限流 | 解除本应用的限制 |
| --- | --- | --- |
| ![30 W](v1.6.1/vote30.png) | ![70 W](v1.6.1/vote70.png) | ![恢复](v1.6.1/released.png) |

[正式版未授权](v1.6.1/production.png) · [模块 WebUI](v1.6.1/quick-vote.png) · [1.6.1 源代码](https://github.com/h76200209-design/ChargeTune/tree/10fe40143e29888941af2c88d18204eb0291c1f0)

## 历史版本

[1.6.0 原版文件](v1.6.0) · [1.6.0 界面截图](captures/1.6.0) · [1.6.0 源代码](https://github.com/h76200209-design/ChargeTune/tree/f654a0055df3c836911ae4e22f6aba4565efe8f5)

每个版本的 SHA256SUMS.txt 覆盖手机模块、APK、EXE、完整包、源码 ZIP、使用说明和验证记录。APK 沿用项目开发证书，Windows EXE 未签名。
