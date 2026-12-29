# 仪式感 2.1.0 · 在小米手环 9 Pro 上记录

[Android 手机 APK](https://github.com/LvQingRui/Ritual/releases/download/v2.1.0/ritual-2.1.0.apk) · [小米手环 9 Pro RPK](https://github.com/LvQingRui/Ritual/releases/download/v2.1.0/ritual-2.1.0.rpk) · [手环安装指南](https://github.com/LvQingRui/Ritual/blob/main/docs/band-compatibility.md)

只用手机时下载 APK 即可。手环同步需要小米运动健康。

此版本仅供存档，建议[下载最新版](https://github.com/LvQingRui/Ritual/releases/latest)。请勿卸载当前应用来降级。

## 版本亮点

首次提供手环快应用。在手环上点一下，即可记下排尿、排便或洗澡的时间。手机端仍可独立使用。

- **按点击时间入账**　即使第二天才连上手机，记录也会回到原来那一天。同一类型 5 秒内防连点，不同类型可连续记录。
- **离线补传**　断开连接后，手环最多暂存 64 条，实际容量受固件限制。手机保存成功并发回确认后，手环才移除对应记录。重复发送的同一条记录只计一次。
- **连接与核对**　手机新增「手环与设备」，可以授权、测试通信、手动同步，查看今日同步条数和最近同步时间。手环记录默认关闭。

**首次连接**　先备份并覆盖安装手机 APK，手环单独安装 RPK。确认小米运动健康已连接手环，再到「首页 → 齿轮 → 手环与设备」启用手环记录并检查连接。

安装入口取决于固件和安装渠道。模拟器已验证记录和补传流程，实体 9 Pro 的安装与蓝牙通信仍待验证。锁屏后未及时同步时，可重新打开两端应用补传。

## 安装包校验

Android 8.0 及以上 · `cn.shibaba.diary` · versionCode 4

```text
94474ee81f3baa572508fe30b93d5089cd01e136d3816b57fe441bf31618d6c1  ritual-2.1.0.apk
e04e5d85267232d16ac3c2762e34644b794a037a11aca9f34e79bea6749f81e6  ritual-2.1.0.rpk
```

本标签保留了 Android 主程序的 Kotlin 文件、手环端源码、Room 数据库结构和模拟器截图，缺少完整构建工程。安装请下载上方的原签名文件。

[全部更新记录](https://github.com/LvQingRui/Ritual/blob/main/CHANGELOG.md) · [备份与升级](https://github.com/LvQingRui/Ritual/blob/main/README.md#从旧版升级) · [上一版 2.0.0](https://github.com/LvQingRui/Ritual/releases/tag/v2.0.0)

## 界面预览

| 手环首页 | 离线记录 | 手机端设置 |
| --- | --- | --- |
| ![手环首页](docs/wearable/formal-home.png) | ![离线记录](docs/wearable/formal-urine.png) | ![手机端设置](docs/wearable/debug-settings.png) |

截图使用模拟数据。
