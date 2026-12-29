# 小米手环 9 Pro 安装与通信指南

**先看手机上有没有安装入口。** 打开「小米运动健康 → 我的 → 关于」，查找「Debug → 第三方应用」。有这个入口时优先走下方的小米渠道。没有入口时，可向小米申请测试条件，或者评估下方的社区工具。手机 APK 可独立使用，手环功能需要同时满足 RPK 能安装、能启动、小米运动健康能转发消息三个条件。尚未用实体手环验证这三步。

## 只有打开手机上的仪式感才同步

**先更新手机，手环有积压时先不要动 RPK。** 2.1.1 的手机端能接收 2.1.0 手环包。先备份手机数据，保留现有应用，覆盖安装 [手机端 2.1.1](https://github.com/LvQingRui/Ritual/releases/download/v2.1.1/ritual-2.1.1.apk)。手机和手环都打开一次，确认旧队列补传完毕，再按下方 AstroBox 步骤覆盖安装[手环端 2.1.1](https://github.com/LvQingRui/Ritual/releases/download/v2.1.1/ritual-2.1.1.rpk)。不要卸载有待传记录的手环应用。

1. 断开 AstroBox 并退出，回到小米运动健康，确认能同步手环步数。手机打开「仪式感 → 右上角齿轮 → 手环与设备」，开启「启用手环记录」，点「检查连接」并完成小米的设备授权。
2. 开启下方的 **「后台接收」**。Android 12 及以上需要允许「附近的设备」。Android 13 及以上建议允许通知，方便确认「仪式感 · 手环后台接收」是否在运行。通知不显示记录内容。关闭通知权限后仍可在仪式感里关闭持续监听。
3. 先保持手机应用在前台，点「测试通信」确认手环能回复。再按 Home 回桌面，锁屏一分钟，打开手环「仪式感」点一次。**先观察手环是否自己显示已同步，再打开手机核对时间轴。** 手机应用一打开就会主动请求补传，先打开它就无法区分后台投递和前台补传。
4. 如果仍需打开手机才同步，检查通知是否消失、是否显示等待连接，以及小米运动健康能否同步。系统电池管理会限制后台进程，必要时在手机系统的应用设置里分别允许仪式感和小米运动健康后台运行。厂商菜单不同，先保留默认省电策略测试。
5. 「后台接收」可在应用或通知中关闭。关闭持续监听后，只要原进程还在，仍有机会收到消息。若希望停止所有接收，关闭「启用手环记录」。需要重新授权或找不到所需服务时，持续监听会暂停，处理后可重新开启。重启手机、强行停止应用后请先手动打开一次仪式感。

此模式默认关闭。开启后使用 Android 的[已连接设备前台服务](https://developer.android.com/develop/background-work/services/fgs/service-types#connected-device)，可能增加耗电。附近设备权限用于监听蓝牙连接变化和运行该服务，应用不会扫描周围设备。消息仍由小米运动健康转发。手环或手机退出、系统回收进程、蓝牙断线都可能延迟同步。

## 先核对设备和版本

1. 手环进入「设置 → 关于」，或在小米运动健康进入「设备 → 关于」，记下**具体型号和系统版本**。再记下小米运动健康版本、所在地区、手机品牌和 Android 版本。排查问题用这些信息即可，请勿分享设备序列号、蓝牙地址、日志、账号或密钥。[小米手环 9 Pro 官方 FAQ](https://www.mi.com/uk/support/faq/details/KA-512990/)
2. 小米把 **9 Pro** 列为 Vela 矩形屏设备，分辨率 336 × 480。普通 9 的胶囊屏是 192 × 490。选择设备时一定带上 Pro。[小米多屏适配表](https://iot.mi.com/vela/quickapp/zh/guide/multi-screens/)
3. [AstroBox 的设备表](https://github.com/AstralSightStudios/AstroBox-Repo/blob/main/devices_v2.json)列有 M2401B1 与 M2402B1，后者标为国际版，也能在[小米全球合规清单](https://www.mi.com/global/support/terms/declaration/)查到。两种型号都能被工具识别，具体固件能否运行快应用仍要实测。[社区有 9 Pro 安装后启动闪退的报告](https://www.reddit.com/r/miband/comments/1ujiira/xiaomi_band_9_pro_crashing_after_opening_custom/)，评论提到了国际版限制。这是个案，无法据此断定所有国际版或所有国行的行为。

**版本边界**　小米公开资料未列出 9 Pro 各地区固件、Vela API 等级、小米运动健康版本和第三方消息支持之间的完整对应表。本项目没有指定未经验证的最低固件或运动健康版本。保留现有固件、账号地区及绑定关系，不做降级、刷机、重置或跨区操作。

## 准备手机

1. 在原「仪式感」的「设置 → 本机数据 → 备份到本机」保存 JSON，按[项目升级说明](../README.md)覆盖安装正式 APK，核对原有记录。**保留旧应用和数据。**
2. 将配套的正式 `.rpk` 复制到 Android 的「下载」目录。两端使用 `cn.shibaba.diary` 和同一证书。调试版只能搭配同一调试证书和 `cn.shibaba.diary.debug`。安装工具若要求换包名或重新签名，请取消。[小米 interconnect 签名要求](https://iot.mi.com/vela/quickapp/zh/features/network/interconnect.html)
3. 打开蓝牙。在小米运动健康的「设备」页确认 **9 Pro 已连接且普通同步成功**。已绑定的设备无需重新添加。第一次配对时登录小米账号，点右上角「＋ → 添加设备」，核对设备并在手环确认。按系统提示给小米运动健康相应的蓝牙或附近设备权限。[官方配对说明](https://www.mi.com/uk/support/faq/details/KA-512990/)
4. 如锁屏后经常断开，按小米运动健康「设备 → 通知与来电 → 后台运行权限」中的机型指引，检查允许自启动、后台电量限制、最近任务锁定等设置。菜单名随版本而异。放宽电量限制可能增加耗电，建议先测默认设置。[小米后台权限说明](https://www.mi.com/global/support/faq/details/KA-515548/)

## 安装方式一 · 小米提供的测试渠道

本地编译和签名无需小米开发者账号。官方真机测试涉及合作权限，小米普通账号或开发者账号均不能保证取得 Debug 入口。

1. 已取得测试用小米运动健康并确认支持当前 9 Pro 时，进入「我的 → 关于 → Debug → 第三方应用」。
2. 点「Click to input package name」，填入 `cn.shibaba.diary`，选择「Install third app」，从「下载」选中配套的正式 RPK。
3. 等待手机安装提示，在手环应用列表打开「仪式感」。这条路径无需额外安装工具。升级手环包之前，先确认旧包待同步数为零。卸载或清除快应用可能丢失本地待同步记录。

如果没有入口，[小米 Vela FAQ](https://iot.mi.com/vela/quickapp/zh/guide/other/faq.html)提供的对接邮箱是 `changjian@xiaomi.com`，可询问当前型号和固件能否申请真机测试。[正式发布](https://iot.mi.com/vela/quickapp/zh/guide/publish/)另需联系 `zhangyuanpu@xiaomi.com`。小米的 [AIoT-IDE 真机调试](https://iot.mi.com/vela/quickapp/zh/tools/devicedebug/start.html)文档仅列 Xiaomi Watch S4 和特定合作方，不能据此直接向 9 Pro 推包。ADB 只用于 Android 手机。

## 安装方式二 · 可选的社区工具

**风险先看**　AstroBox、表盘自定义工具均由第三方提供。连接可能暂时中断小米运动健康的同步，并涉及蓝牙权限、账号授权或设备凭据。仅在接受这些风险且能恢复与原手机连接时使用。先同步健康数据，不向网页、聊天或他人提供登录凭据、AuthKey 或完整日志。任何步骤若提示清除设备、改固件、解除绑定或关闭系统安全防护，请停止。

以 AstroBox V2 的 Android 版为例。维护方[列出 9 Pro](https://abox.run/docs/usage/connection)及[本地安装方式](https://abox.run/docs/usage/resource)。以下是依据其文档整理的路径，未在这台手环试装。

1. 先核对 [AstroBox 系统要求和来源](https://abox.run/docs/usage/install)。如已通过信任的方式在 AstroBox 导入自己的设备，点底部设备卡片，切换到对应的 9 Pro。工具说明要求手环进入「设置 → 系统操作／我的设备 → 连接新手机」后在工具内连接并核对配对提示。账号导入及手动凭据方式的风险由使用者评估，「仪式感」不需要这些凭据。
2. 连接后点底部设备卡片右侧的「队列 → 右上角 ＋ → 快应用」，选择「下载」中的正式 `.rpk`。关闭了自动安装时，再点队列上方的开始按钮。只选择快应用任务，避免碰到其他类型的资源。
3. 安装结束后断开第三方工具并退出，回到原手机的**小米运动健康**确认 9 Pro 已重新连接、同步正常。再打开手环「仪式感」。安装工具不能替代本应用使用的小米消息服务。

另一种选择是米坛[表盘自定义工具](https://wiki.bandbbs.cn/Guides/watchface_custom_tool/watchface_custom_tool-install.html)，设备表中也列出 9 Pro。它支持选择本地 RPK，可能涉及设备凭据和试用或捐赠条件。请先查看[米坛限制和注意事项](https://wiki.bandbbs.cn/Guides/watchface_custom_tool/watchface_custom_tool-question.html)。只需选择一种安装渠道。

## 确认手机真的收到了

1. 先让两端保持前台。手机进「仪式感 → 首页右上角齿轮 → 手环与设备」，开启手环记录，经提示同意设备管理授权。确认排尿类型已显示，点「检查连接」，再点「测试通信」。测试通信只检查双向消息，不新增记录。
2. 记下手机今天的排尿次数，手环点一次「尿了！」并记下当时时间。打开手机首页、日历和统计，确认相应时间只新增一条。放了桌面组件时也核对组件。通过手环录入的这条是真实记录，测试完可在手机删除。
3. 手环显示「已同步」需要手机回执。若手机有记录而手环仍显示待同步，重开手环应用并点底部「同步」，也可在手机点「同步数据」请求补传。**不要重复点击记录按钮**。重试原事件会沿用同一编号，重新点记录可能生成另一条。
4. 另测离线。暂时关闭手机蓝牙，在手环记一次并等本地保存，再退出重开快应用。确认待同步数保留。恢复蓝牙，等待小米运动健康重连，再打开快应用。核对手机记录使用点击时刻，跨午夜时查看前一天的日历。

## 连接和后台排查

| 现象 | 检查与恢复 |
| --- | --- |
| 小米运动健康已连，仪式感找不到设备 | 先确认没有其他工具占用连接。官方 Demo 的 SDK 1.4 优先查找 `com.mi.health` 的穿戴服务，找不到时再查 `com.xiaomi.wearable`。若两者并存，确认哪个客户端实际绑定着手环。服务可用性还取决于对应版本和地区。 |
| 设备已连，消息测试超时 | 确认手环「仪式感」正在前台、手机同意了设备管理授权、两包同名同签，且安装工具未改包。小米运动健康的同步成功只能说明设备链路可用。 |
| 熄屏、锁屏或手机应用在后台 | 两端进程及监听仍存活时才有机会立即收发。[Android 休眠机制](https://developer.android.com/training/monitoring-device-state/doze-standby)和厂商省电策略可能延迟处理。用手机亮屏前台作为对照，逐项验证。 |
| 蓝牙断开或小米运动健康重启 | 先等小米运动健康恢复普通同步。再打开两端「仪式感」，检查连接并补传。 |
| 手机进程被回收或手机重启 | [Android 可回收缓存进程](https://developer.android.com/guide/components/activities/process-lifecycle)。SDK 1.4 文档提供进程内消息监听，未承诺收到消息就能冷启动应用。解锁并重新打开手机应用，再打开手环应用。 |
| 手动强行停止手机应用 | 先手动重新打开被停止的应用，再重连补传。[Android 停止状态说明](https://developer.android.com/about/versions/15/behavior-changes-all) |
| 只有某种记录积压 | 手机设置若隐藏了该类型，重新显示后再补传。检查手环日期、时间和时区是否正确。保留未确认队列。 |
| 手环显示「队列已满」或「存储失败」 | 此次点击没有确认保存。先记下点击时刻，再重连补传，核对手机已有记录后在日历补录缺少的那一条。保留手环上的旧队列。 |

## 开发核查依据

- [APILevel 说明](https://iot.mi.com/vela/quickapp/zh/guide/version/)规定未另标版本的接口默认属于等级 1。本项目声明 `minAPILevel: 1`，与小米 interconnect Demo 一致。该声明只是应用的最低要求。[设备信息](https://iot.mi.com/vela/quickapp/zh/features/basic/device.html)中 `getInfo()` 的 `APILevel` 字段从等级 2 起提供，不能由手环系统版本号直接推算。
- [interconnect](https://iot.mi.com/vela/quickapp/zh/features/network/interconnect.html) 和 [storage](https://iot.mi.com/vela/quickapp/zh/features/data/storage.html) 定义了双向通信与本地字符串读写，未提供每个 9 Pro 固件上的成功保证或统一可用存储容量。官方附录的《小米穿戴第三方 APP 能力开放接口文档》v1.4 第 1–4、6 节分别描述设备发现、授权、连接状态、应用消息和服务监听。消息使用 `DEVICE_MANAGER`，与通知镜像分开。
- [振动支持表](https://iot.mi.com/vela/quickapp/zh/features/system/vibrator.html)明确列出 9 Pro 支持 `vibrate({mode: 'short'})`，未支持精细控制和系统振动模式查询。[网络状态接口](https://iot.mi.com/vela/quickapp/zh/features/system/network.html)也未支持此型号。通信判断应使用 interconnect 的连接状态和应用回执。
- [Vela 后台运行](https://iot.mi.com/vela/quickapp/zh/guide/framework/other/background-running.html)列出的音频、上传下载和定位场景不含 interconnect。手环快应用退出后不能保证持续同步，恢复连接后应重新打开快应用核对积压。
