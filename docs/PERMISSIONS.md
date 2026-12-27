# 权限与隐私说明（PERMISSIONS）

[安全审查](SECURITY-REVIEW.md) · [双端架构](ARCHITECTURE.md)

## 零遥测承诺

项目不接入广告或行为分析 SDK，不主动向开发者服务器上传使用统计、崩溃报告、文件、设备标识或凭据。**零遥测不等于离线**：配对、文件传输、检查更新、DDNS 等功能会访问相应目标，详见文末。

以下是双端按功能划分的权限清单和拒绝时的处理原则，不意味着每个版本都声明或同时请求这些权限。普通权限随安装授予，特殊访问由系统设置管理，SAF 属于用户选择授权。发布时应分别对照两个 APK 的合并 Manifest、依赖新增权限和系统授权页面；此处未逐项比对发布包。

## 1. Client 与 Hub 共有能力

| Android 权限 / 授权 | 何时需要 | 拒绝或不可用时 |
| --- | --- | --- |
| `INTERNET`、`ACCESS_NETWORK_STATE` | 连接、监听、网络切换 | 无联网能力则停止远程服务；网络状态不可用时不推断连通 |
| `ACCESS_WIFI_STATE`、`NEARBY_WIFI_DEVICES`（按系统与功能） | Wi-Fi 信息或附近设备发现 | 改为手填地址，不能保证自动发现 |
| `POST_NOTIFICATIONS` | 传输、前台服务与异常通知 | 通知展示受限，改在应用内查看；不等于授予后台运行权 |
| `FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_DATA_SYNC` | 长时间传输或同步 | 不启动受限服务，改为前台操作，可能中断 |
| `WAKE_LOCK` | 传输或持续服务时保持唤醒 | 熄屏后可能延迟或暂停 |
| SAF 文件、目录 URI 授权 | 选取文件、导出备份、指定共享目录 | 只访问已授权路径；撤销后需重新选择 |
| `READ_MEDIA_IMAGES`、`READ_MEDIA_VIDEO`、`READ_MEDIA_AUDIO`、`READ_MEDIA_VISUAL_USER_SELECTED` | 按需读取媒体或选中的照片视频 | 仅处理用户选中的项目或改用系统选择器 |
| `READ_EXTERNAL_STORAGE`、`WRITE_EXTERNAL_STORAGE`（旧系统） | 兼容旧版共享存储 | 退回应用私有目录或 SAF，不绕过分区存储 |
| `BLUETOOTH_SCAN`、`BLUETOOTH_CONNECT`、`BLUETOOTH_ADVERTISE` | 分别用于扫描、连接和广播 | 关闭相应 BLE 操作；文件服务可走网络 |
| `BLUETOOTH`、`BLUETOOTH_ADMIN`、`ACCESS_COARSE_LOCATION` / `ACCESS_FINE_LOCATION`（旧版扫描兼容） | 系统把发现设备与位置权限关联时 | 停止受限发现，不以定位替代配对 |

## 2. 双端专有与可选能力

| 端 / 权限 | 使用场景 | 拒绝后的降级 |
| --- | --- | --- |
| Client · `CAMERA` | 扫码配对 | 手填或粘贴导入 |
| Client · `USE_BIOMETRIC` / `USE_FINGERPRINT` | 应用锁解锁 | 使用已配置的备用验证；无备用方式则保持锁定 |
| Client · `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | 后台媒体播放 | 限前台播放 |
| Client · `REQUEST_INSTALL_PACKAGES`（如提供应用内安装） | 用户明确选择安装更新 | 手动下载并经系统安装，不静默安装 |
| Hub · `MANAGE_EXTERNAL_STORAGE`（特殊访问） | 需要直接管理共享存储时 | 限已授权目录；无法访问 NAS 根时不启动相应存储 |
| Hub · `FOREGROUND_SERVICE_CONNECTED_DEVICE`、`FOREGROUND_SERVICE_SPECIAL_USE`（按构建声明） | BLE 桥或特定常驻服务 | 停止相关后台能力，不用其他类型绕开限制 |
| Hub · `RECEIVE_BOOT_COMPLETED` | 重启恢复 | 手动启动；Termux 模式另需 Termux:Boot |
| Hub · `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | 主动申请退出电池优化 | 保留系统限制，后台可能被回收 |
| Hub / Client · `SYSTEM_ALERT_WINDOW` | 需要跨应用悬浮显示时 | 只在应用内展示 |
| Hub · `com.termux.permission.RUN_COMMAND`（兼容模式） | 按需调用外部 Termux | 在 Termux 内手动运行或改用内置模式 |

## 3. Termux 与可选 Root 权限

Termux 的存储授权与 Hub APK 独立。拒绝后安装器在共享目录不可写时退出；无需为此授予 Root。以下是不同组件的系统级行为，不是安装普通 APK 就会启用的权限。

| 组件 / 操作 | 影响 | 不启用时 |
| --- | --- | --- |
| 电池守护读写充电节点 | 按电量和温度调节普通开关，异常时限频尝试软复位 | 由系统管理充电 |
| 电池守护的 `device_config`、`settings`、`deviceidle`、`appops` | 可改变系统进程限制、Wi-Fi 休眠、多个应用的保活和悬浮窗授权；部分设置可能持久化 | 保留系统默认策略，按需手工设置 |
| 守护的启动补救 | 可能写入 Termux 的 `allow-external-apps=true`，请求启动看门狗和 BLE 服务 | 手动启动；不需要此能力时不要安装该 Root 守护 |
| 完整安装器 / 看门狗的 `ip6tables` | 可选整机 IPv6 入站过滤，与电池守护独立 | 改用路由器防火墙 |
| 可选 DNS 服务的低端口绑定 | 提供 53 端口 DNS | 使用现有 DNS |

## 4. 数据去向

| 数据 | 位置和接收方 |
| --- | --- |
| 令牌、HMAC、管理员密码 | Hub 私有配置及授权客户端；配对、鉴权和显式导出会传递相关材料，不要公开 JSON |
| 文件与媒体 | 存储在用户指定目录，按访问、分享、备份或下载指令传输给对应端 |
| 电池状态与日志 | 本机 JSON 和日志；电池状态文件权限 644，不含凭据；异常经回环提交给 Hub，由所配置的通知路径处理 |
| 软件安装与更新 | 软件源、GitHub 及其下载基础设施会接收请求与网络地址 |
| 动态域名、下载与可选套件 | 仅启用时访问对应服务；DDNS 服务商会收到待更新的域名、地址和授权信息 |
| 行为统计 / 自动崩溃上报 | 不收集，不向开发者发送 |
