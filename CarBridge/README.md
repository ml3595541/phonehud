# 车机桥接插件 · CarBridge 2.1.23

车机端 App：监听高德车机版的 `AUTONAVI_STANDARD_BROADCAST_SEND` 广播，把每条广播序列化成 JSON，
通过**蓝牙 SPP** 或 **WiFi TCP** 发给手机 HUD（`com.dsh.phonehud` 2.1.23+）。

```
高德车机版 --广播--> CarBridge --蓝牙 SPP--> 手机 HUD
                              \--WiFi TCP--> 手机 HUD
```

不需要 root，不需要改高德，不需要联网。

## 安装环境

- 车机 Android 4.4+（minSdk 19），Java 应用，不区分 32/64 位；
- 车机蓝牙支持 **SPP/RFCOMM**（大部分 Android 车机都支持；只支持蓝牙通话的车型可能不行）；
- 手机和车机先在系统蓝牙里配对。

APK：

```
out/CarBridge-2.1.23.apk
../versions/CarBridge-2.1.23-<时间>.apk
```

## 权限页

首次打开会看到「权限与保活」列表，每项显示状态，点右侧按钮去获取：

| 权限 | 用途 | 获取方式 |
| --- | --- | --- |
| 蓝牙权限 | 监听 SPP、连接手机 | 系统弹窗；Android 12+ 需要 |
| 通知权限 | 常驻通知/前台服务 | Android 13+ 弹窗；拒绝后可在系统通知设置里开 |
| 电池优化白名单 | 防系统杀后台 | 跳系统「忽略电池优化」 |
| 自启动/后台运行 | 部分车机需手动允许 | 打开本应用系统设置页 |

建议全部变成「已授权/已加入」。

## 保活机制

- 前台服务 + 常驻通知（低优先级、ongoing）；
- `START_STICKY`；
- 开机广播 `BOOT_COMPLETED` 自动拉起；
- 两分钟一次的 AlarmManager 兜底，服务被杀后最多两分钟拉一次；
- `onTaskRemoved` 也会重新排闹钟；
- 持有 partial wake lock（12 小时超时，服务停止时释放），避免车机深度休眠把蓝牙线程挂起；
- 权限页里的电池白名单/自启动需要用户手动允许，系统才真的不杀。

## 使用

1. 车机安装 `CarBridge-1.0.0.apk`，打开；
2. 允许蓝牙权限，点「启动桥接」；
3. 界面会显示车机蓝牙名/MAC、手机热点 IP、端口 19800；
   - 先把权限页四项都处理成已授权/已加入；
4. 手机系统蓝牙里配对这台车机；
5. 手机装 HUD 2.1.23：
   - 蓝牙：导航来源选「蓝牙车机」→「选择车机蓝牙」；
   - WiFi：导航来源选「自动（WiFi + 蓝牙）」或「WiFi 车机」；CarBridge 里填手机热点 IP 和 19800；
6. 车机高德车机版开始导航，HUD 会显示车速/限速/转向/距离/路名/ETA。

## WiFi 通道

- 手机 HUD 监听 `19800`，CarBridge 作为客户端主动连手机热点；
- 推荐手机开热点，车机连手机热点；
- 在 CarBridge 里填手机热点 IP + 19800（默认 `192.168.43.1:19800`）；
- 手机 HUD 里不再需要填车机 IP，也不做车机扫描；
- 协议和蓝牙完全一样，一行一条 JSON；
- 如果连不上：确认同一网段、车机没开 AP 隔离/防火墙、端口没被占用。

建议顺序：**先启动 CarBridge 和 HUD，再在车机高德开始导航**，避免错过带限速的第一帧。

## 协议

- 蓝牙 SPP UUID：`00001101-0000-1000-8000-00805F9B34FB`
- 蓝牙：CarBridge 是 SPP 服务端，手机是客户端；
- WiFi：手机 HUD 是 TCP 服务端 `19800`，CarBridge 是客户端；
- 每条广播一行 JSON：

```json
{"t":1700000000000,"key":10001,"extras":{"ICON":"3","SEG_REMAIN_DIS":"34","CUR_SPEED":"60","LIMITED_SPEED":"80"}}
```

- `key` 就是 `KEY_TYPE`；
- 蓝牙发送所有类型；WiFi 只发送 HUD 需要的 `10001 / 60073 / 13011`；
- 单行超过 16 KB 的帧会被丢弃。

## 文件

```
CarBridge/
├── AndroidManifest.xml
├── build.sh
├── res/values/strings.xml
├── src/com/dsh/carbridge/
│   ├── MainActivity.java   状态页、权限、启动/停止
│   ├── BridgeService.java  前台服务 + 广播接收
│   ├── BluetoothServer.java SPP 服务端
│   └── WifiClient.java      TCP 客户端（连手机 19800）
└── out/CarBridge-2.1.23.apk
```

## 排查

| 现象 | 处理 |
| --- | --- |
| 车机状态「SPP 不可用」 | 车机蓝牙栈不支持 SPP，换 WiFi 方案或换车机 |
| 手机搜不到/连不上 | 先在系统蓝牙里配对；HUD 里重新「选择车机蓝牙」 |
| WiFi 连不上 | 确认同一网段、IP/端口正确、车机防火墙/AP 隔离；换个热点试 |
| 自动扫描扫不到 | 确认同一 WiFi/热点、AP 隔离关闭、CarBridge 已启动；仍不行就手动填 IP |
| 车机状态一直「等待手机连接」 | CarBridge 在前台吗？手机是否连了别的 SPP 设备？ |
| 车机重启后没自动跑 | 检查「自启动/后台运行」和电池白名单；部分车机需要在系统设置里单独允许 |
| HUD「等待车机蓝牙…」 | 检查手机蓝牙权限、配对、CarBridge 是否在跑 |
| 有转向没限速 | 车机版当前帧没发 `LIMITED_SPEED`，HUD 会隐藏限速牌，不猜数字 |

## 已知限制

- 只支持 SPP；车机不支持 SPP 就不能用；
- Android 8+ 后台限制：CarBridge 用前台服务，尽量保持通知常驻；
- 开机自启需要系统允许，部分车机默认禁止第三方自启；
- 蓝牙断开后两端都会自动重连，但车机高德广播不会补发历史帧。
