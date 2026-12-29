# 仪式感 · 小米手环 9 Pro

**安装请先看[手机和手环操作指南](../docs/band-compatibility.md)**，其中包含官方入口、开发者账号、社区工具及排障。从 GitHub Releases 下载 [Android APK](https://github.com/LvQingRui/Ritual/releases/download/v2.1.1/ritual-2.1.1.apk) 和 [Vela RPK](https://github.com/LvQingRui/Ritual/releases/download/v2.1.1/ritual-2.1.1.rpk)。安装手机端请先备份，在原 2.0.0 或 2.1.0 上选更新。手环端上线、固件兼容性与实际双向通信需要另行验证。

| 首屏 | 离线保存 | 手动重试 |
| --- | --- | --- |
| ![Vela 模拟器首页](../docs/wearable/formal-home.png) | ![点击时刻与同步状态](../docs/wearable/formal-urine.png) | ![在已有 12 条待传时检查连接](../docs/wearable/final-retry.png) |

页面使用 336 × 480 的矩形设计稿。手环图标来自 Android 项目的原创角色。排尿按钮略高，点击后原位短暂显示结果，另两项仍可点击。以上截图来自 2.1.0 的 Vela 模拟器。2.1.1 调整了连接中、未找到应用和未确认等提示。

## 通信与数据

- 本项目依据[小米 Vela 公开文档](https://iot.mi.com/vela/quickapp/zh/guide/)、[interconnect 接口及附录](https://iot.mi.com/vela/quickapp/zh/features/network/interconnect.html)、[本地存储](https://iot.mi.com/vela/quickapp/zh/features/data/storage.html)和[签名 FAQ](https://iot.mi.com/vela/quickapp/zh/guide/other/faq.html)。开发时已下载官方 PDF v1.4 和[配套 Demo](https://cdn.cnbj3-fusion.fds.api.mi-img.com/quickapp-vela/interconnect_dev_test_demo.zip)，核对手环 UX、手机消息和权限示例、服务监听和 AAR。示例 APK 和示例证书均未用于发布。
- 手环用 `@system.interconnect` 单例，优先通过 `diagnosis` 判断连接，结合连接事件、有效消息和回执更新状态。手机使用 XMS 1.4 的 NodeApi、AuthApi、MessageApi 和 ServiceApi，经小米运动健康服务转发。只请求 `DEVICE_MANAGER`。PDF 与实物有差异，AAR 中 `sendMessage` 返回 `Task<Void>`，`removeListener` 仅传节点 ID。APK 没有联网、蓝牙扫描或定位权限。SDK 清单新增对 `com.mi.health` 和 `com.xiaomi.wearable` 的包可见性。
- 手机开关默认关闭。启用后按实际节点授权，接收时检查节点、来源、版本、类型、编号、毫秒时间和时区。只在主动启用或检查时请求授权。在应用进程启动、手机界面回到前台、服务或设备重连时检查。临时断开或发现列表为空后，依次等待 0.8、2.5、8、25、60 秒，最多再检查 5 次。服务或设备回连可以提前结束等待。注册收件监听成功后立即请求补传，连接状态订阅和安装查询并行运行。手机只存上次授权的节点 ID 用于重连，关闭开关时移除该 ID 和监听。不会定时扫描。
- 手机新增可选「后台接收」。启用后启动非导出的 connectedDevice 前台服务，在原有 XMS 监听基础上响应系统蓝牙开启和连接事件。Android 12 起请求 BLUETOOTH_CONNECT，旧版使用 BLUETOOTH。Android 13 起另请求通知权限以展示状态和停止按钮，未授权通知时仍能从设置关闭。无开机自启或唤醒锁。需要重新授权或服务不可用时停止持续监听，处理完可在设置中重新开启。[权限与使用步骤](../docs/band-compatibility.md#只有打开手机上的仪式感才同步)
- 页面中的「已连接」表示对应端的连接或监听就绪。「测试通信」发送带随机编号的 PING，收到匹配 PONG 才显示双向正常，不创建日记。「同步数据」发送 SYNC_REQUEST，请手环补传。手环快应用应保持打开。手机未开启接收或被强行停止时，手环应保留未确认记录。
- 手环把点击瞬间的 Unix 毫秒、当时的 UTC 偏移及随机编号写入本地队列。写成功后尝试短振动及发送。相同类型 5 秒内防连点，类型间互不影响。队列以单个 JSON 字符串串行持久化，最多 64 条，设备实际空间可能更小。存储异常或队列已满会提示未记录，旧数据不自动丢弃。手环另保留三类最近点击时间用于重开后防连点。
- 依据[小米启动时延建议](https://iot.mi.com/vela/quickapp/zh/guide/best-practice/start.html)，在前台优先等待 diagnosis（成功值 0），接口缺失、超时或失败后才有限次复查 getReadyState（成功值 1）。最多五次快照检查，间隔 350、850、1800、3600 毫秒。onopen 或有效消息可提前完成连接检查。退出页面取消定时器。
- 进入页面、重连、手动重试或收到补传请求时，每批最多并发等待三条回执，任意一条完成后可继续发送下一条。新点击在积压中优先。每次等待 2 秒，后面没有排队项时可用原编号再发一次。迟到、乱序和重复回执不会删掉其他记录。失败或负回执保留原编号和时间。只有匹配编号的成功回执才能出队。关闭页面后不持续重试。若回执方向长期不可用，请先核实手机时间轴并保留队列，避免反复点击或重装丢数据。
- 手环发送对象，XMS 手机端按 UTF-8 JSON 字节解析，拒绝大于 1024 字节、重复键、非整数数值、错误来源和结构不符的消息。偏移范围为 UTC−12 至 UTC+14，精度为整分钟。允许最多提前 120 秒的时钟偏差。编号内的 13 位时间必须与原时间一致，不接受明显未校准的时钟。支持 URINE、STOOL 和 SHOWER，BOTH 只预留。
- 手机用独立的 `DiaryStore.receiveWearable` 入口，在同一 Room 事务内保存原时间和偏移、取消该类当日零次确认、写入去重表。沿用原数据流和组件刷新入口。与手机快捷按钮的 5 秒防重分开。相同编号重投不会加次数，内容冲突会拒绝。编辑以手机为准，删除后旧消息只返回已删除，不会恢复。用户显式从备份恢复仍遵循原合并规则。
- 去重表保留编号及消息的摘要、首次入库时间，不复制日记正文。最近同步和今日同步按手机首次收到并写入的时间计算，包括以后被删除的记录。重复消息、手动导入和通信测试不计。手环回执的今日次数则按事件发生地当天、同类记录总数计算，包含手机记录。跨日补传、已删除和隐藏时不提供该数字。
- JSON 与 CSV 继续保存日记 UID、毫秒及偏移，设备授权、开关、同步统计和去重表不随备份迁移。换机、清除存储、重装前先在旧手机完成补传。手机数据库和手环队列均使用各自的本地存储，未额外加密。小米运动健康参加转发，不能据此保证其自身全程离线。调试日志可能包含手环存储内容，请勿公开。

### 版本 1 报文

下列事件是格式示例，运行时由手环生成。完整字段及校验逻辑见 [records.js](src/common/records.js) 和 [WearableProtocol.kt](../app/src/main/java/cn/shibaba/diary/WearableProtocol.kt)。

```json
{"version":1,"type":"CREATE_RECORD","eventId":"band_1798530100571_f1c9aefd90624c9c","kind":"URINE","timestamp":1798530100571,"offsetSeconds":28800,"source":"MI_BAND_9_PRO"}
```

```json
{"version":1,"type":"RECORD_ACK","eventId":"band_1798530100571_f1c9aefd90624c9c","success":true,"todayCount":1}
```

手机提交后才发送成功回执。已删除的事件回 `success:true, deleted:true`。隐藏、校验错误、编号冲突、写入异常分别回 `success:false` 和 HIDDEN、INVALID、CONFLICT、STORAGE。未知版本、无法安全识别编号或错误节点的消息直接忽略。手环看到「手机已隐藏」时，若希望补传，在手机重新显示该类后再点手环「同步」。

## 在 Mac 重新编译

使用 JDK 17、Android Platform 35、Build Tools 34.0.0、Node 20.10 以上及 npm。本次实测 Node 24.14.0 和 [AIoT-toolkit](https://iot.mi.com/vela/quickapp/zh/tools/toolkit/start.html) 2.0.5。无需单独安装 AIoT-IDE、开发者账号或服务器。第一次安装依赖需要网络。以下命令从项目根目录运行。

```sh
export JAVA_HOME="$(/usr/libexec/java_home -v 17)"
export ANDROID_HOME="$HOME/Library/Android/sdk"
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
./scripts/fetch-xms.sh
./gradlew :app:assembleDebug :app:assembleRelease :app:assembleDebugAndroidTest
cd wearable
npm ci --ignore-scripts --no-audit --no-fund
npm test
npm run build
npm run release
cd ..
node scripts/verify-wearable.mjs app/build/outputs/apk/debug/app-debug.apk wearable/dist/cn.shibaba.diary.debug.debug.2.1.1.rpk
node scripts/verify-wearable.mjs app/build/outputs/apk/release/app-release.apk wearable/dist/cn.shibaba.diary.release.2.1.1.rpk
```

后续只改手环时，在 `wearable` 目录执行 `npm run release` 即可。构建产物在 `dist`。正式包使用 `cn.shibaba.diary`，调试包使用 `cn.shibaba.diary.debug`，文件名中的第二个 debug 表示构建模式。两种构建各自与相应 APK 配套，不能混用。

[打包脚本](scripts/pack.mjs)固定工具版本并使用小米签名回调。它调用本地 [JDK 签名程序](scripts/LocalSigner.java)，只传递公开证书、待签数据和签名结果。正式版从本机原有 PKCS12 读取，调试版读取本机 Android 调试密钥库，默认凭据常量取自本项目的 AGP 8.7.3 缓存。两者均不导出私钥或另存密码。请先构建手机项目以准备该缓存。勿直接使用默认的 aiot build 签名，勿运行初始化脚本替换签名。若更改 AGP 版本，需要同步更新打包脚本的 builder 路径。重新出包时间会影响 RPK 的文件摘要。

小米 AAR 由 [fetch-xms.sh](../scripts/fetch-xms.sh) 从 Demo 精确提取并检查 SHA-256。它和本地签名、构建包都由 Git 忽略。若下载内容发生变化，先人工核对新版官方接口及依赖。配套核验脚本检查 APK 有效性、包名版本、RPK ZIP、主签名块的证书和签名，真机安装仍由设备验证。

## 2.1.1 验收记录

[手机升级、锁屏持续接收及跨版本实测结果](../README.md#211-验证结果)。手环端新增连接回调迟到、无回调、断线恢复、有界重试、三条并发和乱序确认等测试，29 项均通过。实际编译的调试与正式 RPK 页面均在 Node 中以模拟接口验证，未测实体手环的延迟。

## 2.1.0 历史验收记录

全部使用模拟事件，无实体手机或手环参与。手机测试与手环测试分别运行。跨端测试把两端业务代码接在一起，传输由测试脚本代替小米运动健康。

| 场景 | 已验证的结果 | 真机待测 |
| --- | --- | --- |
| 1–3 三类点击 | 先对单按钮排尿页面做 Node 模拟发送，再扩展三按钮。官方 Vela 5.0 模拟器 336 × 480 实点成功。三类 JS 报文分别经 Android 15 测试 APK、真实 Room 和回执返回 JS，队列清空 | 固件、实际按钮、触感和跨设备收发 |
| 4 防连点 | Vela 模拟器重复点排尿，待传数不变。不同类型立即生效 | 佩戴时误触 |
| 5 同编号十次 | Android 并发 10 次、跨端脚本各类型 10 次均只入库 1 条 | 真实断连和 ACK 丢失 |
| 6–7 离线与重连 | Vela 关闭重开及升级后保留队列。Node 模拟重连、手动重试、迟到 ACK、满队列与存储失败。正式包覆盖后保留 12 条，再点四次后共 15 条 | 真机存储上限、开关蓝牙与运动健康重启 |
| 8 跨午夜 | 23:59 记录、次日 00:05 接收，保留原日期，手机同步数按接收日统计 | 实际时区与校时 |
| 9–10 后台、熄屏锁屏 | Android 15 测试框架保持进程，验证前台、退到桌面及熄屏且滑动锁屏时模拟接收。首次模拟器未启用锁屏，开启后复测通过 | 真实 XMS 投递、密码锁屏、深度休眠及厂商限制 |
| 11 重启 | 重启 Android 模拟器后再投递相同 3 个编号，仍为 3 条 | 真机冷启动及重连 |
| 12 删除 | Room 关闭重开、修改、删除后重投，未恢复。测试备份导入、隐藏及事务失败回滚 | 手环补传旧消息 |
| 13 页面和组件 | 模拟器上核对[首页](../docs/wearable/debug-home.png)、[时间轴](../docs/wearable/timeline.png)、[日历](../docs/wearable/debug-calendar.png)、[统计](../docs/wearable/debug-stats.png)、[设置](../docs/wearable/debug-settings.png)、[组件之前](../docs/wearable/widget-before.png)与[之后](../docs/wearable/widget-after.png)，各类由 0 到 1。未安装运动健康时[如实显示缺少服务](../docs/wearable/no-service.png) | 个人手机桌面 |
| 14 升级 | Room 1、2、3 到 4 的测试通过。正式 2.0.0 直接覆盖到 2.1.0，含一组配对的 5 条、8 个字段完全一致。APK 与 1.0.0、1.1.0、2.0.0 正式证书相同 | 个人手机先备份再覆盖 |

本次 14 个 Node 测试、Debug 和 Release 各 39 个 JVM 测试、23 个 Android 15 常规设备测试、两次独立的重启前后专项运行、两种 Android Lint 均通过。小米官方 Vela 5.0 模拟器的这个镜像提示找不到 `system.interconnect`，振动服务也不可用。测试使用的模拟器曾在切换调试和正式应用时出现原生调试器初始化异常，改用干净镜像后正式包完成验证。不能将模拟器结果推断为 9 Pro 固件支持。

### 重跑模拟测试

```sh
./gradlew :app:test :app:lintDebug :app:lintRelease
cd wearable && npm test && cd ..
```

仅在**专用空白 Android 模拟器**中运行以下步骤。将名称和序列号替换为真实测试 AVD，名称需以 ritual 开头。最后一项会在调试库留下 3 条模拟记录，暂时熄屏并重启测试 AVD。需要无密码滑动锁屏，模拟器已禁用时可在测试系统设置里开启。模拟器不应含个人数据。

```sh
export ANDROID_SERIAL=emulator-5576
export RITUAL_TEST_AVD=ritual-band
adb emu avd name
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e notClass cn.shibaba.diary.WearableEmulatorScenario cn.shibaba.diary.debug.test/androidx.test.runner.AndroidJUnitRunner
node wearable/scripts/check-android.mjs
./scripts/verify-wearable-emulator.sh --temporary-avd
```

真实手环请按[安装和通信检查](../docs/band-compatibility.md)完成前台、锁屏、重连、积压补传与强行停止后的验证。不要上传私密日志、个人日记、签名文件或设备凭据。
