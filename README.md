# 屎粑粑 1.1.0 · 排尿记录、大小便联记与备份恢复

[Android 手机 APK](https://github.com/LvQingRui/Ritual/releases/download/v1.1.0/shibaba-1.1.0.apk)

此版本仅供存档，建议[下载最新版](https://github.com/LvQingRui/Ritual/releases/latest)。请勿卸载当前应用来降级。

## 版本亮点

新增独立的排尿记录。大小便同时发生时可以一次记下两条、一起撤销，也可以分别记录，在今日时间轴核对。

- **区分空白和零次**　可以明确确认某天某类记录为 0 次。计算日均时，只计入有记录或确认过零次的日期。
- **排尿统计**　增加可调整的夜间时段、首次与末次排尿、日间与全天间隔、工作日与周末对比，以及星期和小时热力图。
- **备份和恢复**　新增完整 JSON 备份，CSV 扩展为八列。支持导入 1.0.0 的五列 CSV，先预览，再去重合并。
- **桌面小组件**　提供两种尺寸，可直接记录排便和排尿。开启隐私模式可隐藏次数和时间。

**从 1.0.0 升级**　先用首页右上角的下载按钮导出 CSV，再覆盖安装。旧记录自动归为排便。升级后可从「记录 → 齿轮 → 备份到本机」保存完整 JSON。

## 安装包校验

Android 8.0 及以上 · `cn.shibaba.diary` · versionCode 2

```text
549c0e4fc69b8739b79779760fd7420ffd10b8c9823b51bf44a949d438fb9567  shibaba-1.1.0.apk
```

本标签收录版本说明、Room 数据库结构和模拟器截图，未留存完整工程。安装请下载上方的原签名文件。

[全部更新记录](https://github.com/LvQingRui/Ritual/blob/main/CHANGELOG.md) · [备份与升级](https://github.com/LvQingRui/Ritual/blob/main/README.md#从旧版升级) · [上一版 1.0.0](https://github.com/LvQingRui/Ritual/releases/tag/v1.0.0)

## 界面预览

| 首页 | 时间轴 | 时段热力图 |
| --- | --- | --- |
| ![首页](docs/screens/home.png) | ![时间轴](docs/screens/timeline.png) | ![时段热力图](docs/screens/heatmap.png) |

截图使用模拟数据。
