# PhoneHUD：闲置手机变身车载 HUD

> 3.5.7 正式版 · 把吃灰的 Android 手机变成一块车载抬头显示：车速、导航、红绿灯读秒、前方路况，一屏显示。

[![Release](https://img.shields.io/badge/release-3.5.7-3AE2FF)](https://github.com/ml3595541/phonehud/releases/tag/v3.5.7)
[![Android](https://img.shields.io/badge/Android-7.0%2B-3DDC84)](https://developer.android.com/)
[![License](https://img.shields.io/badge/license-MIT-blue)](LICENSE)

![PhoneHUD 界面](docs/images/hero.png)

完整更新记录：[CHANGELOG.md](CHANGELOG.md)

## 本次 3.5.7 更新

- 修复 Android 12+ 上 OBD 连接 SecurityException（取消无权限的 cancelDiscovery）；
- HUD 蓝牙源同样修复；
- HUD 与 CarBridge 统一为 3.5.7；
- 实时转速改为实际 RPM，单位 RPM；
- 转速条按 50%/75% 分绿/黄/红，光斑同步变色；
- 光斑缩小；最大转速在 OBD 页设置并转发给 HUD；
- 转速光斑正下方显示实时转速，个位数+小数，单位 ×1000 RPM；
- HUD 与 CarBridge 统一为 3.5.5；
- 转速条加粗、加刻度、当前 RPM 加粗光斑；
- 演示车道每 3 秒循环 1–4 车道和转弯/靠左/靠右；
- HUD 与 CarBridge 统一为 3.5.4；
- 演示模式增加红绿灯、多车道演示；
- 演示时双击速度区域切换巡航/导航；
- HUD 与 CarBridge 统一为 3.5.3；
- 演示模式填满全部 OBD UI：平均油耗、电压、水温、转速、车速；
- 顶部数据栏和转速表演示时不再显示空值；
- HUD 与 CarBridge 统一为 3.5.2；
- HUD 顶部改为“平均油耗 / 时间 / 电压 / 水温”渐变数据栏；
- 分隔符 `/`、统一字号、底部对齐；
- 流光车速条改为 0–8000 RPM 转速表；
- OBD 平均油耗、车速、电压、水温转发给 HUD；
- 车机端新增 OBD 数据页，支持经典蓝牙 ELM327；
- 读取车速、转速、水温、油温、燃油液位、燃油率、瞬时油耗和电压；
- 手机端与车机端统一为 3.5.1；
- 包含 Android 12 蓝牙权限修复、本机广播车速修复、红绿灯不强制切巡航；
- 修复本机广播模式车速恒为 0；
- 红绿灯帧不再强制切换巡航界面；
- 修复 Android 12 上 CarBridge 蓝牙服务缺少权限时的崩溃风险；
- 等待数据页也显示车速，车机速度优先，暂缺时用 GPS；
- 红灯归零后直接转绿灯，不再先显示黄灯；
- 本机广播补解析昼夜 `10019`，无数据时按本地时间自动切换；
- 设置页面顶部新增“崩溃 / 闪退日志”按钮，直接查看/分享日志；
- 修复等待数据页与巡航页来回跳：`60021` 只有在确认巡航后才切换；
- 修复 `drawLights` 红绿灯列表并发越界导致的闪退；
- 设置新增“崩溃 / 闪退日志”和“分享日志”；
- 车机连接后速度只用车机数据，未连接才用 GPS；
- 用时改用单调时钟，不再受系统校时影响；
- 优化本地 TCP 超长行和异常 `lightsData` 解析。

PhoneHUD 由两个 App 组成：

- **PhoneHUD**：装在闲置手机上，负责全屏 HUD 渲染；
- **CarBridge**：装在车机/车机安卓盒子上，负责采集高德车机版广播，通过 **WiFi + 蓝牙** 发给手机。

不依赖车机协议破解，不上传数据，所有通信都在本地局域网/蓝牙内完成。

---

## 为什么做这个

很多车机屏幕位置低、反光严重，看导航要低头；而旧手机放在中控台上，正好可以当一块高亮 HUD。

PhoneHUD 的目标不是“再做一个导航”，而是把车机高德里**已经有的信息**，以适合前挡风反射的方式重新排版：

- 左边大车速，超速变红；
- 高德 55 个车道图标矢量重绘；
- 速度条蓝色/红色流光，只流到当前车速；
- 右边大箭头、距离、路名；
- 红绿灯读秒用高德分相位胶囊卡片；
- 前方路况按实际顺序显示；
- 巡航时自动隐藏导航信息，只保留居中车速。

---

## 功能

### 导航 HUD

- 车速、限速、超速红色提醒；
- 转向箭头、距离、当前/下一段路名；
- 剩余里程、预计用时；
- 出口/匝道信息；
- 1.5 km 内才提示转弯，远处显示直行；
- 掉头、靠左、靠右、进入/驶出匝道独立图形。

### 红绿灯读秒

- 解析高德 `KEY_TYPE=60073`；
- 红/绿/黄分相位胶囊卡片；
- 方向箭头在上、大号倒计时在下；
- 绿灯最后 5 秒闪烁、黄灯常闪、红灯最后 5 秒闪烁；
- 5 秒无更新自动隐藏。

| 状态 | 预览 |
|---|---|
| 红/绿/黄 | ![红绿灯状态](docs/images/traffic-light-states.png) |
| 单相位 | ![单相位](docs/images/traffic-light-single.png) |

> 巡航红绿灯需要车机高德广播 `lightsData`。原版车机高德通常只在导航时发单灯，巡航多灯需要车机端补丁或支持该广播的版本；HUD 已支持解析，但无法凭空产生数据。

### 车道级引导

- 解析高德 `KEY_TYPE=13012` 的 `EXTRA_DRIVE_WAY`；
- 右侧显示全部车道箭头，推荐车道高亮/闪烁；
- 有车道引导时隐藏右侧剩余里程和预计用时；
- 距离、转向、路名、下一段改为底部单排；
- 前方路况改为底部单排；
- 没有车道数据时恢复单箭头。

![车道级引导](docs/images/lane-guidance.png)

### 前方路况

- 解析高德 `KEY_TYPE=13011` 的 `EXTRA_TMC_SEGMENT`；
- 跳过 `tmc_status=10`（已驶过）和 `finish_distance`；
- 按路线实际顺序绘制，不再按颜色分组。

### 巡航模式

车机 `ICON/NEW_ICON = 0` 时自动进入巡航：

- 隐藏箭头、距离、转向文字、剩余里程、预计用时、路况条；
- 车速居中；
- 保留限速、里程/用时、红绿灯读秒；
- 导航时自动恢复完整布局。

### 自动连接与双通道

- 手机默认「自动（WiFi + 蓝牙）」；
- 车机默认自动搜索手机 IP，无需手填；
- WiFi 稳定时优先 WiFi，断开后自动切蓝牙；
- 手机端 WiFi 高功率锁，减少延迟。

### 开机自启动

- 手机 HUD 设置里有「开机自动启动 HUD」；
- 车机桥接插件打开 App 默认自动启动桥接；首页可关闭「打开 App 自动启动桥接」和「开机自动启动桥接」。

### 镜像 / 常亮 / 暗色

- 双击屏幕切换镜像，适配前挡风反射；
- 长按打开设置；
- 保持屏幕常亮、沉浸式全屏；
- 深色底 + 青色高亮，夜间不刺眼。

---

## 工作原理

```text
┌──────────────────────────────┐
│  车机 Android / 车机盒子      │
│  高德车机版                  │
│    │ AUTONAVI_STANDARD_...   │
│    ▼                         │
│  CarBridge                   │
│    ├─ 蓝牙 SPP Server        │
│    └─ WiFi TCP Client        │
└──────────────┬───────────────┘
               │ 本地 WiFi / 蓝牙
┌──────────────▼───────────────┐
│  闲置 Android 手机            │
│  PhoneHUD                    │
│    ├─ WiFi TCP Server:19800  │
│    ├─ 蓝牙 SPP Client        │
│    └─ Canvas HUD             │
└──────────────────────────────┘
```

WiFi 采用 `gps流转/LaneNav` 的结构：

- **手机开热点，手机做 TCP 服务端**；
- 车机 CarBridge 作为客户端，主动连手机；
- 默认手机热点网关 `192.168.43.1:19800`；
- 手机端不会主动重连车机，避免“已连接/等待”反复跳。

蓝牙与 WiFi 可同时使用：HUD 的「自动（WiFi + 蓝牙）」模式会同时建立两条通道，哪条有数据用哪条。

---

## 配套猴哥魔改高德

Release 里附带最新魔改包：

- `高德车机版9.5红绿灯巡航v3版.apk`

说明：

- 基于猴哥 9.5 魔改包；
- 补了 `CameraLightInfoWrapper` 的 `lightsData` 广播；
- 修正 `a=waitNum / b=dir / c=status / d=countdown` 字段映射；
- 新增 `IntervalCameraData → interval_camera` TCP 镜像；
- 支持同一路口多方向红绿灯；
- 签名与猴哥原包不同，安装前需卸载原包；
- 仅用于个人测试，升级/登录风险自行评估。

## 快速开始

### 1. 安装

从 [Releases](https://github.com/ml3595541/phonehud/releases/tag/v3.5.7) 下载：

- [PhoneHUD-3.5.7.apk](https://github.com/ml3595541/phonehud/releases/download/v3.5.7/PhoneHUD-3.5.7.apk) → 手机
- [CarBridge-3.5.7.apk](https://github.com/ml3595541/phonehud/releases/download/v3.5.7/CarBridge-3.5.7.apk) → 车机
- [正式版打包下载](https://github.com/ml3595541/phonehud/releases/download/v3.5.7/PhoneHUD-3.5.7-official.zip)（两个 APK + 使用说明 + 热点模块）
- [高德车机版9.5红绿灯巡航v3版](https://github.com/ml3595541/phonehud/releases/download/v3.0.0/Amap-9.5-CruiseLights-v3.apk)（巡航红绿灯多方向，需卸载原猴哥包）
- [热点模块 PhoneHUD-Hotspot-WorkingCycle](https://github.com/ml3595541/phonehud/releases/download/v3.5.7/PhoneHUD-Hotspot-WorkingCycle.zip)（Magisk，开机自动热点；SSID `SnownyCC`，密码 `28542874`）

或：

```bash
adb install -r 正式版/手机端HUD-3.3.2.apk
adb install -r 正式版/车机桥接插件-3.0.3.apk
```

### 2. 手机开热点

推荐手机开热点，车机连手机热点。

手机 HUD 设置里选：

```text
自动（WiFi + 蓝牙）
```

长按「WiFi 车机」可查看手机当前 IP。

### 3. 车机填手机 IP

CarBridge → 「设置手机热点 IP / 端口」：

```text
手机 IP：192.168.43.1（以 HUD 显示为准）
端口：19800
```

启动 CarBridge。

### 4. 蓝牙（可选）

手机与车机先配对蓝牙；HUD 设置里长按「蓝牙车机」选择车机。

自动模式会同时使用 WiFi 和蓝牙，不需要手动切换。

### 5. 权限

- 手机：定位（GPS 车速）、蓝牙、附近设备、通知（可选）；
- 车机：蓝牙、通知、悬浮窗/后台运行、电池优化白名单。

---

## 从源码构建

不需要 Gradle，使用 Android SDK 的 `aapt2 + javac + d8 + apksigner`。

环境：

- JDK 8+
- Android SDK Platform 33
- Android SDK Build-Tools 35.0.0

```bash
export ANDROID_SDK=/path/to/android-sdk

cd App
./build.sh
# out/PhoneHUD-<version>.apk

cd ../CarBridge
./build.sh
# out/CarBridge-<version>.apk
```

构建脚本会自动生成测试签名（`sign/*.p12`），**不要把这个私钥提交到仓库**。

---

## 目录结构

```text
.
├── App/                 # 手机 HUD
│   ├── src/
│   ├── res/
│   ├── AndroidManifest.xml
│   └── build.sh
├── CarBridge/           # 车机桥
│   ├── src/
│   ├── res/
│   ├── AndroidManifest.xml
│   └── build.sh
├── UI设计/               # 设计稿、预览图、可交互 HTML
├── docs/images/         # README 图片
├── 正式版/              # 正式版 APK + 使用说明和介绍.txt
├── release/             # GitHub Release 用 APK
└── versions/            # 本地历史版本（不提交）
```

---

## 数据协议

CarBridge 监听高德车机版标准广播：

```text
Action: AUTONAVI_STANDARD_BROADCAST_SEND
```

只转发 HUD 需要的帧：

| KEY_TYPE | 内容 |
|---|---|
| `10001` | 导航/巡航信息 |
| `60073` | 红绿灯读秒 |
| `13011` | TMC 分段路况 |

手机与车机之间使用一行一条 JSON：

```json
{"t":1760000000000,"key":10001,"extras":{"ICON":"4","NEW_ICON":"4","CUR_ROAD_NAME":"..."}}
```

---

## 已知限制

- **巡航红绿灯**：原版车机高德通常不广播巡航 `lightsData`；需要车机端补丁或支持该广播的版本。HUD 已能解析，但没有数据时不会显示。
- **限速**：车机广播没有 `LIMITED_SPEED` 时，HUD 隐藏限速牌，不猜数字。
- **车机版本差异**：不同高德车机版的 `ICON/NEW_ICON`、红绿灯状态码可能不同；设置页保留了调试字段。
- **无根/无改包**：PhoneHUD 不修改高德，不读取高德私有数据库；只接收公开广播。
- **测试环境**：主要在 Xiaomi 15 Pro + 安卓车机盒子验证。

---

## 隐私与法律

- 所有数据只在手机、车机、局域网/蓝牙之间传输，不上传服务器；
- 本项目不包含高德地图 APK、反编译产物或签名密钥；
- 高德地图是易图通/高德的商标，本项目与高德官方无关；
- 请自行确认所在地区对 HUD、车机改装和导航数据使用的规定。

---

## License

[MIT](LICENSE)

---

## Star History

如果这个项目对你有用，点个 Star 支持一下。
