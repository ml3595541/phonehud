# 手机端HUD · Android App 2.1.24

按 `../UI设计/` 的 2400×1080 设计稿实现的横屏手机抬头显示 App。

## 当前状态（2026-12-10）

- 主用：**同机车机版广播**；车机版在另一台车机上时，用 **CarBridge + 蓝牙/WiFi**（见 `../CarBridge/`）；
- 备用：**高德 LinkSDK**（原版高德，免改包、免 root）；
- 演示数据用于没有导航时预览；
- 车机版广播的限速只在收到 `LIMITED_SPEED` 时显示，收不到就整个限速牌隐藏，不猜数字；
- 分段拥堵/事故：车机版广播的 13011/事件字段还在采集，目前没有接入，HUD 不再显示“未提供”空框。

## 已实现

- 全屏横屏、常亮、亮度拉满、沉浸式
- 左侧车速：车机广播 `CUR_SPEED` 优先，其次 Link 速度，最后 GPS；超速数字变红
- 限速：车机广播 `LIMITED_SPEED`，收不到不显示
- 右侧导航：左转/右转/靠左/靠右/掉头/直行/进入匝道/出口（按车机 NEW_ICON 新码表）、前方距离、路名、下一条路、剩余里程/ETA
- 转弯提示距离：距下一个转弯/掉头 **>1.5 km 时显示直行**，进入 1.5 km 内才显示真实转向，避免几公里外就画转弯
- 前方路况：解析 `KEY_TYPE=13011` 的 `EXTRA_TMC_SEGMENT`，恢复路况条，15 秒无更新隐藏
- WiFi：按 gps流转/LaneNav 结构，手机做 TCP 服务端监听 19800，车机主动连手机热点；蓝牙+WiFi 自动模式同时使用
- 红绿灯读秒：解析车机广播 `KEY_TYPE=60073`，按高德分相位胶囊卡片显示左/直/右，箭头在上、大号读秒在下，5 秒无更新自动隐藏
- 剩余里程/预计用时：右下分两行大字显示，全白
- 长路名自动换两排，不压转向箭头
- 左下里程/用时大字号，无路牌时自动左移补位
- 双击镜像；长按设置
- 导航来源：演示 / 同机车机版广播 / 蓝牙车机 / WiFi 车机 / 高德 LinkSDK / 不接入

## 导航数据

- `CarBroadcastSource.java`
  - 监听 `AUTONAVI_STANDARD_BROADCAST_SEND`
  - 解析 `KEY_TYPE=10001`：`ICON/NEW_ICON`、`CUR_ROAD_NAME`、`NEXT_ROAD_NAME`、
    `NEXT_NEXT_ROAD_NAME`、`SEG_REMAIN_DIS`、`NEXT_SEG_REMAIN_DIS`、`ROUTE_REMAIN_DIS`、
    `ROUTE_REMAIN_TIME`、`LIMITED_SPEED`、`CUR_SPEED`、`CAMERA_DIST`、`TRAFFIC_LIGHT_NUM`
  - 所有 `KEY_TYPE`（含 13011 TMC、13012 车道、60073 红绿灯）都会采集到
    `getExternalFilesDir("capture")/car-*.jsonl`
  - 设置里「导出车机广播采集」可保存/分享采集文件
- `BluetoothNavSource.java`
  - 连接车机端 `CarBridge` 的蓝牙 SPP 服务（UUID `00001101-0000-1000-8000-00805F9B34FB`）
  - 读取 JSON 行，解析 `key=10001` 的 `extras`，写入车速/限速/转向/距离/路名/ETA
  - 设置里「选择车机蓝牙」从已配对设备中选车机
- `WifiNavSource.java`
  - 按 gps流转/LaneNav 结构：手机是 TCP 服务端，监听 `19800`
  - 车机 CarBridge 作为客户端主动连手机热点
  - 每个连接独立读线程，旧连接不会卡住新车机重连
  - 解析逻辑和蓝牙共用 `BridgeFrameParser`
- `AmapLinkSource.java`
  - 绑定 `com.amap.bundle.wearable.connect.glass.AmapLinkService`
  - `ILinkSdkControl` 1=authenticate / 2=execute / 3=register / 4=unregister
  - 解析 `bizType=113` 的 `type4` 导航帧、`type2` 路线、`type14` 车道；限速字段没有就隐藏

## 构建

```sh
./build.sh
# 输出：out/PhoneHUD-2.1.24.apk
# 自动归档：../versions/PhoneHUD-2.1.24-<时间>.apk
```

`out/` 旧版本保留，只增不删。SDK 通过 `ANDROID_SDK` 指定。
签名：`sign/hud.p12` 由 `build.sh` 本地生成，已加入 `.gitignore`，不要提交。

## 安装

```sh
adb install -r out/PhoneHUD-2.1.24.apk
```

或拷贝到手机点击安装，首次允许精确位置。

## 目录

```
App/
├── AndroidManifest.xml
├── build.sh
├── res/
├── src/com/dsh/phonehud/
│   ├── MainActivity.java
│   ├── HudView.java
│   ├── HudState.java
│   ├── NavSource.java
│   ├── MockNavSource.java
│   ├── GpsSpeedSource.java
│   ├── CarBroadcastSource.java
│   ├── BluetoothNavSource.java
│   ├── WifiNavSource.java
│   ├── WifiDiscovery.java
│   ├── BridgeFrameParser.java
│   └── AmapLinkSource.java
└── out/
```

## 已知限制

- 车机版 10001 不保证每帧都带 `LIMITED_SPEED`：建议先开 HUD，再开始导航；
- 分段拥堵/事故事件尚未解析；采集文件可用于后续补；
- LinkSDK 不提供限速、分段拥堵、事故；
- 蓝牙方案要求车机蓝牙支持 SPP；WiFi 方案要求手机/车机同一网络；详见 `../CarBridge/README.md`；
- 路况条在无数据时隐藏。
