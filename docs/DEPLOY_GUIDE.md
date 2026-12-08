# 📘 my_au_nas 终极傻瓜保姆级部署手册（中国大陆零梯子高速直连版）

> **适用版本**：`v2.6.0` 及以上  
> **阅读前提**：**不需要懂任何代码，不需要科学上网（全程中国大陆高速直连镜像），不需要自己编译程序。**  
> **预计耗时**：基础私有网盘 + 户外远程约 **20 分钟**；全套（含远程开机 + 远程控灯 + 全屋去广告）约 **45 分钟**。

---

## 🧭 第 0 章：动手前先花 2 分钟看懂全局（绝对不晕）

### 0.1 整套系统只有 3 个角色

```mermaid
flowchart LR
    Main["📱 角色1：你的主力手机 / 平板<br/>(平时带出门用，装 Client 客户端)"]
    Net["🌐 连接方式（全自动切换）<br/>在家连Wi-Fi：局域网直连（超快不花流量）<br/>出门用流量：Tailscale 免费加密隧道"]
    Old["📱 角色2：闲置安卓旧手机<br/>(放家里24小时插电连Wi-Fi当服务器)<br/>跑 Rust中枢(:5245) + OpenList网盘(:5244)<br/>装 Hub服务端App 负责蓝牙控灯"]
    PC["💻 角色3：家里电脑（可选）<br/>被旧手机远程唤醒/休眠"]
    LED["💡 家里蓝牙灯带（可选）<br/>被旧手机18ms远程开关调色"]
    Ad["🛡️ 全屋设备（可选）<br/>通过旧手机AdGuard自动去广告"]

    Main <--> Net <--> Old
    Old --> PC
    Old --> LED
    Old --> Ad
```

> [!TIP]
> **旧手机没 Root 能装吗？**
> **完全可以！** 私有网盘、极速相册备份、私密保险箱、户外 Tailscale 回家、远程开机/休眠电脑、户外控蓝牙灯带、离线下载、私人音乐库 **全部不需要 Root**！  
> 只有两项锦上添花的功能需要 Root：① 监听标准 53 端口的全屋去广告（免 Root 也能用 `:5353` 端口）；② 硬件级电池 45%~60% 停充防鼓包（免 Root 买个十几块钱的定时插座即可）。

### 0.2 纯小白 Termux 黑框操作扫盲卡（⚠️ 必看，省 80% 踩坑）
后面会在旧手机的 **Termux（一个黑色命令行软件）** 里粘贴几段命令，新手最容易卡在这 4 件小事：
1. **怎么粘贴命令？**  
   在手机上复制好教程里的代码 → 切回 Termux 黑框 → **用手指长按黑框空白处 1 秒** → 弹出菜单点 **`Paste`（粘贴）** → 按键盘右下角的 **回车/换行键** 执行。
2. **手机键盘没有 `Ctrl` 键和方向键怎么办？**  
   Termux 屏幕最下方、输入法上方自带一排灰色的虚拟快捷栏：`ESC`、`TAB`、`CTRL`、`ALT`、`-`、`↑`、`↓`。  
   教程里说「按 `Ctrl + O`」时，就是：**先点一下灰色的 `CTRL`（它会变亮），再点输入法里的字母 `o`**！
3. **为什么输密码时屏幕上什么都不显示（连星号 `*` 都没有）？**  
   Linux 命令行输密码默认完全隐藏（防偷窥），**不是键盘坏了也不是卡死了**！盲打完直接按回车就行。
4. **怎么看命令执行完了没有？**  
   屏幕最底下一行重新出现一个 **`~ $`** 符号并且在闪光标，就说明上一条命令彻底执行完了，可以敲下一条。

---

## 📦 全套软件「中国大陆零梯子高速下载总表」

> 所有软件均为开源/官方原版，下面全部提供 **中国大陆无需梯子、高速直连** 的获取方式。**先收藏这个表，后面每一章会告诉你什么时候下哪一个！**

| 序号 | 软件 / 文件名 | 装在哪台设备 | 用途 | 中国大陆高速直连方式 |
| :---: | :--- | :--- | :--- | :--- |
| 1 | **F-Droid 商店** | 旧手机 | 用来从清华大学镜像高速安装正版 Termux | 清华镜像：`https://mirrors.tuna.tsinghua.edu.cn/fdroid/FDroid.apk` |
| 2 | **Termux** + **Termux:Boot** | 旧手机 | 运行 NAS 服务端与开机自启 | 通过配好清华源的 F-Droid 秒下，或通过国内 GitHub 加速链接直下 |
| 3 | **Rust 中枢 (`grammer-hub-server`)** | 旧手机 Termux | 核心大脑（`:5245`） | 第 2 章用内置的**多线路自动测速命令**一键高速下载 |
| 4 | **OpenList 网盘** | 旧手机 Termux | 网盘文件与视频引擎（`:5244`） | 第 2 章用内置的**多线路自动测速命令**一键高速下载 |
| 5 | **`my_au_nas-client-v2.6.0.apk`** | **主力手机 / 平板** | 你平时操作用的客户端 App | 国内加速直链（把版本号按需替换）：<br>`https://gh-proxy.com/https://github.com/luojiayiainioooo/my_au_nas/releases/download/v2.6.0/my_au_nas-client-v2.6.0.apk` |
| 6 | **`my_au_nas-hub-v2.6.0.apk`** | **旧手机**（仅控蓝牙灯需要） | 旧手机蓝牙中继桥 | 国内加速直链：<br>`https://gh-proxy.com/https://github.com/luojiayiainioooo/my_au_nas/releases/download/v2.6.0/my_au_nas-hub-v2.6.0.apk` |
| 7 | **Tailscale Android APK** | **旧手机 + 主力手机** | 户外 4G/5G 免费加密回家 | 官方国内直连页：`https://pkgs.tailscale.com/stable/`（展开 `Android` 下 `universal` APK） |

> [!NOTE]
> **如果上面某一条 GitHub 加速前缀偶尔拥堵怎么办？**  
> 只需把链接最前面的 `https://gh-proxy.com/` 换成以下任意一条国内可用加速前缀即可，后面的原始 GitHub 链接原封不动：
> - 备用线路 1：`https://ghproxy.net/`
> - 备用线路 2：`https://github.akams.cn/`
> - 备用线路 3：`https://ghproxy.homeboyc.cn/`

---

## 第 1 章：给旧手机打好地基（精确到每个品牌按钮）

这一章全部在**闲置旧手机**（和路由器后台）操作。

### 1.1 查旧手机的局域网 IP 和 MAC 地址
1. 把旧手机连上你家的 Wi-Fi（建议连 5GHz Wi-Fi，传照片更快）。
2. 打开旧手机的 **设置 → WLAN / Wi-Fi** → 点当前已连上的 Wi-Fi 右边的 **叹号 `i` / 箭头 `>`**。
3. 往下滑，记下两串数字：
   - **IP 地址**：形如 `192.168.1.100`（后文教程统一用 `192.168.1.100` 代替，请换成你自己的！）
   - **MAC 地址**（注意：如果看到「隐私 / 使用随机 MAC」，**务必改成「使用设备 MAC」**，否则固定 IP 会失效！）

### 1.2 在路由器里给旧手机固定 IP（防止重启后变 IP 失联）
用电脑或手机浏览器打开家里路由器管理后台（看路由器背面贴纸的网址和密码，常见为 `192.168.1.1`、`192.168.31.1`、`192.168.3.1`、`tplogin.cn`）：
- **小米 / 红米路由器**：登录后点 **常用设置 → 局域网设置 → DHCP 静态 IP 分配 → 添加** → 选中你的旧手机 → 保存。
- **TP-Link 路由器**：登录后点 **应用管理 → IP 与 MAC 绑定 → 添加** → 勾选旧手机 → 保存。
- **华为 / 荣耀路由器**：登录后点 **更多功能 → 网络设置 → 局域网 → 静态 IP 地址分配 → 添加** → 选旧手机 → 保存。
- **电信 / 联通 / 移动光猫**：登录后找 **网络 → LAN 侧地址配置 / DHCP 静态地址分配**，填入旧手机 MAC 和期望的 IP。

### 1.3 关掉旧手机的杀后台与省电限制（分品牌保姆路径）
> [!IMPORTANT]
> 安卓系统默认会在锁屏几分钟后把后台程序「冻死」，导致网盘连不上、灯带控不了。待会儿装完 `Termux`、`Tailscale` 和 `my_au_nas-hub` 后，**请按你旧手机的品牌逐项设置**：

- **OPPO / 一加 / 真我 (ColorOS)**：
  1. 设置 → 电池 → 更多设置 → **关闭「睡眠待机优化」**。
  2. 设置 → 应用 → 应用管理 → 找到对应 App → 耗电管理 → 打开 **「允许完全后台行为」** + **「允许应用自启动」** + **「允许关联启动」**。
  3. 桌面底部上滑进最近任务 → 点 App 卡片右上角 `⋮` → 点 **「锁定」**（卡片右上角出现小锁图标）。
- **小米 / 红米 (MIUI / HyperOS)**：
  1. 设置 → 应用设置 → 应用管理 → 找到对应 App → 打开 **「自启动」** → 省电策略选 **「无限制」**。
  2. 最近任务界面 → 长按 App 卡片 → 点 **「小锁图标」** 加锁。
- **华为 / 荣耀 (HarmonyOS / EMUI)**：
  1. 设置 → 电池 → 应用启动管理 → 找到对应 App → **关闭「自动管理」** → 弹出的三个开关（允许自启动、允许关联启动、允许后台活动）**全部打开**。
  2. 最近任务界面 → 把 App 卡片**往下拉一下**出现小锁图标。
- **vivo / iQOO (OriginOS)**：
  1. 设置 → 电池 → 后台耗电管理 → 找到对应 App → 选 **「允许后台高耗电」**。
  2. i管家 → 应用管理 → 权限管理 → 自启动 → 打开对应 App。
  3. 最近任务界面 → 下拉 App 卡片加锁。

### 1.4 零梯子高速安装正版 Termux（两种方法任选其一）

> [!WARNING]
> **千万别在手机自带应用商店或 Google Play 下 Termux**，那是多年停更的废旧版本，装软件会报错！

#### ✅ 方法 A：通过清华大学 F-Droid 镜像安装（最稳、以后更新也飞快）
1. 用旧手机浏览器打开清华镜像直链，下载并安装 F-Droid 商店：  
   `https://mirrors.tuna.tsinghua.edu.cn/fdroid/FDroid.apk`
   > 手机弹窗提示「未知来源应用」或「高风险」，点 **继续安装 / 允许来自此来源的应用** 即可（F-Droid 是全球知名开源商店，绝对安全）。
2. 打开 **F-Droid** → 点右下角 **「设置 (Settings)」** → 点 **「存储库 (Repositories)」**。
3. 把里面原本的官方 `F-Droid` 开关**先关掉**（免得连海外超时）。
4. 点右上角 **`+` 号**（添加存储库），填入以下两项：
   - **存储库地址 (URL)**：`https://mirrors.tuna.tsinghua.edu.cn/fdroid/repo`
   - **指纹 (Fingerprint)**（如果界面有这栏就填，没有可不填）：  
     `43238D512C1E5EB2D6569F4A3AFBF5523418B82E0A3ED1552770ABB9A9C9CCAB`
   - 点 **「添加」**，然后返回首页**下拉刷新**，等待 10~20 秒加载完软件列表。
5. 点首页右下角放大镜搜索 **`Termux`**，安装这两个软件：
   - **`Termux`**（图标是一个黑框里面写着 `>_`）
   - **`Termux:Boot`**（开机自动启动 NAS 用，强烈建议一起装！）
6. 装完后，在旧手机桌面上**手动点开一次 `Termux:Boot`**（它会一闪而过，这是正常的，用来注册系统开机广播）。

#### ⚡ 方法 B：不想装 F-Droid？直接用国内加速链接下 Termux 安装包
直接用旧手机浏览器打开下面两个国内加速直链下载安装即可（如第一条慢，按总表换 `ghproxy.net` 前缀）：
- Termux 主程序（64位通用版）：  
  `https://gh-proxy.com/https://github.com/termux/termux-app/releases/download/v0.118.1/termux-app_v0.118.1+github-debug_arm64-v8a.apk`
- Termux:Boot（开机自启插件）：  
  `https://gh-proxy.com/https://github.com/termux/termux-boot/releases/download/v0.8.1/termux-boot-app_v0.8.1+github.debug.apk`

### 1.5 Termux 首次打开：5 步全自动初始化（一键换清华国内源！）
打开旧手机桌面上的 **Termux**，等它出现 `~ $` 光标后，**逐段复制粘贴**运行：

**第 1 步：一行命令直接切换清华大学 TUNA 国内源（不用在菜单里瞎摸！）**
```bash
sed -i 's@^\(deb.*stable main\)$@#\1\ndeb https://mirrors.tuna.tsinghua.edu.cn/termux/apt/termux-main stable main@' $PREFIX/etc/apt/sources.list
pkg update -y
```
> **成功标志**：刷屏下载 `mirrors.tuna.tsinghua.edu.cn` 的索引，几秒内结束并回到 `~ $`，没有任何 `Err:` 红字。

**第 2 步：升级基础系统并安装必备工具（全走清华高速源，约 30 秒）**
```bash
yes | pkg upgrade
pkg install -y curl wget tar nano openssh termux-api
```
> 期间如果卡住问 `Default=N` 之类的提示，按一下回车继续即可。

**第 3 步：授权 Termux 访问手机存储空间**
```bash
termux-setup-storage
```
> 手机会立刻弹出系统授权窗口「允许 Termux 访问此设备上的照片、媒体和文件吗？」，点 **「允许」**！

**第 4 步：锁定防休眠（防止旧手机熄屏后断网）**
```bash
termux-wake-lock
```
> 手机状态栏会出现一条 Termux 的通知，表示已锁定唤醒。

**第 5 步：测试国内网络是否通畅**
```bash
curl -sI --max-time 5 https://mirrors.tuna.tsinghua.edu.cn | head -n 1
```
> **成功标志**：显示 `HTTP/2 200` 或 `HTTP/1.1 200 OK`。

---

## 第 2 章：一键部署核心服务端（Rust 中枢 + OpenList 网盘 + 看门狗）

继续在旧手机的 **Termux** 里操作。

> **⚡ 懒人全自动入口（推荐，适配小米/HyperOS、OPPO/一加/ColorOS、vivo/OriginOS、华为/荣耀、三星 One UI 与原生 Android）**：
> 如果不想手动逐条敲命令，直接把下面这一行贴进 Termux 回车即可全自动完成（内置 4 路国内镜像、自动识别 Root/免 Root 与手机品牌保活清单）：
> ```bash
> curl -fsSL https://gh-proxy.com/https://raw.githubusercontent.com/luojiayiainioooo/my_au_nas/main/server/auto-setup-android.sh | bash
> ```
> 若想了解每一步细节或手动排障，继续看下方 2.1 逐步教程：

### 2.1 加载「国内多线路自动测速下载」神助手
为了保证你在国内**任何运营商（电信/联通/移动）**下都能飞速拉取 GitHub 文件不卡死，先复制下面这段函数贴进 Termux 回车（它会自动依次尝试 4 条国内线路，哪条通走哪条，还会校验文件是否损坏）：

```bash
cn_dl() {
    url="$1"
    out="$2"
    min_bytes="${3:-1024}"
    for prefix in "https://gh-proxy.com/" "https://ghproxy.net/" "https://github.akams.cn/" "https://ghproxy.homeboyc.cn/" ""; do
        echo ">>> 尝试线路: ${prefix:-直连} ..."
        if curl -fL --connect-timeout 8 --max-time 180 "${prefix}${url}" -o "${out}.tmp"; then
            sz=$(wc -c < "${out}.tmp" 2>/dev/null || echo 0)
            if [ "$sz" -ge "$min_bytes" ]; then
                mv "${out}.tmp" "$out"
                echo "✅ 下载成功！文件大小: ${sz} 字节 -> $out"
                return 0
            fi
        fi
        rm -f "${out}.tmp"
    done
    echo "❌ 所有线路均失败，请检查旧手机 Wi-Fi 是否联网！"
    return 1
}
```
> 贴完按回车，重新出现 `~ $` 就加载好了（本次 Termux 窗口内一直有效）。

### 2.2 创建网盘文件夹与服务目录
```bash
mkdir -p /storage/emulated/0/NAS
mkdir -p ~/nas-service/logs ~/.local/bin
```
- `/storage/emulated/0/NAS`：以后你存的所有照片、电影、备份文档都在手机存储的 `NAS` 文件夹里，用手机自带文件管理器也能直接看到！
- `~/nas-service`：放程序本体和数据库，不占用你的网盘目录。

### 2.3 高速下载纯静态 Rust 中枢 (`grammer-hub-server`)
直接复制粘贴（自动走国内高速线路，约 5~8MB，几秒下完）：
```bash
cn_dl "https://github.com/luojiayiainioooo/my_au_nas/releases/download/v2.6.0/my_au_nas-hub-server-aarch64-v2.6.0" ~/nas-service/grammer-hub-server 1000000
chmod +x ~/nas-service/grammer-hub-server
```
> **成功标志**：看到 `✅ 下载成功！文件大小: ... -> /data/data/com.termux/files/home/nas-service/grammer-hub-server`。

### 2.4 高速下载并初始化 OpenList 网盘服务 (`:5244`)
**① 下载并解压 OpenList（Android 64位原版）**：
```bash
cn_dl "https://github.com/OpenListTeam/OpenList/releases/latest/download/openlist-android-arm64.tar.gz" ~/openlist.tar.gz 5000000
tar -xzf ~/openlist.tar.gz -C ~/.local/bin/
chmod +x ~/.local/bin/openlist
rm -f ~/openlist.tar.gz
ls -lh ~/.local/bin/openlist
```
> **成功标志**：最后一行显示 `~/.local/bin/openlist` 且体积约几十 MB。

**② 设置你的网盘管理员密码**（把下面命令里的 **`MyNas123456`** 改成你自己记得住的密码！）：
```bash
~/.local/bin/openlist admin set MyNas123456 --data ~/nas-service/openlist-data
```
> **成功标志**：屏幕打印 `INFO ... Successfully updated password for user admin`（或类似成功提示）。  
> **记下来**：网盘用户名是 **`admin`**，密码就是你刚刚改的那个！

### 2.5 生成配置文件 `~/nas-service/nas.env`（含一键生成安全令牌）
直接运行下面这段命令，它会**自动帮你生成一个随机的 24 位高强度安全令牌**并写入配置文件，同时打印在屏幕上让你记下来：

```bash
MY_TOKEN=$(tr -dc 'A-Za-z0-9' </dev/urandom | head -c 24)
cat > ~/nas-service/nas.env << EOF
# 1. 控制令牌（客户端连接时必须填一模一样的！）
HUB_API_TOKEN=${MY_TOKEN}

# 2. 家里待唤醒电脑配置（如果暂时不控电脑，下面保持默认即可，第 5 章再改）
PC_LAN_IP=192.168.1.10
PC_MAC=AA:BB:CC:DD:EE:FF
PC_SSH_PORT=22
PC_SLEEP_USER=pc-sleep
UU_BUFFER_SEC=3
EOF
echo "=========================================="
echo "请务必抄下你的 Hub Token（等会客户端要填）："
echo "$MY_TOKEN"
echo "=========================================="
```
> **操作要求**：把屏幕上两条 `===` 中间那串 24 位随机字符**复制发到自己微信文件传输助手或备忘录**里，第 3 章要用到！

### 2.6 高速下载并启动看门狗自愈守护 + 开机自启
**① 下载看门狗并后台启动**（它会自动拉起 Rust 中枢和 OpenList，以后每 60 秒自动巡检，崩了自动秒拉）：
```bash
cn_dl "https://raw.githubusercontent.com/luojiayiainioooo/my_au_nas/main/server/termux/nas-watchdog.sh" ~/nas-service/nas-watchdog.sh 500
chmod +x ~/nas-service/nas-watchdog.sh
nohup ~/nas-service/nas-watchdog.sh >/dev/null 2>&1 &
sleep 3
```

**② 配置旧手机意外重启后自动启动（配合 Termux:Boot）**：
```bash
mkdir -p ~/.termux/boot
cat > ~/.termux/boot/start-nas.sh << 'EOF'
#!/data/data/com.termux/files/usr/bin/sh
termux-wake-lock
sleep 15
nohup /data/data/com.termux/files/home/nas-service/nas-watchdog.sh >/dev/null 2>&1 &
EOF
chmod +x ~/.termux/boot/start-nas.sh
```

### 2.7 ✅ 服务端启动验收（逐字对照！）
在 Termux 里敲下面两条命令：
```bash
curl -s http://127.0.0.1:5245/api/ping; echo ""
curl -sI http://127.0.0.1:5244 | head -n 1
```
**对照标准答案**：
- 第一行必须看到：`{"engine":"rust_static_aarch64","ok":true}`
- 第二行必须看到：`HTTP/1.1 200 OK`

> 如果第一行或第二行是空的，等 3 秒再敲一次；还是空的请直接跳到第 9 章排错字典第 1 条查看日志。

### 2.8 把手机 `/NAS` 文件夹挂载进 OpenList（⚠️ 必做！不做网盘里是空的！）
1. 用电脑或主力手机的浏览器，打开地址：`http://192.168.1.100:5244`（把 `192.168.1.100` 换成你旧手机的真实 IP）。
2. 页面打开后，滑到最底部点 **「登录」**。
3. 用户名填 `admin`，密码填第 2.4 步你设置的网盘密码 → 点登录。
4. 登录成功后，点页面最底部的 **「管理」**。
5. 点左侧菜单的 **「存储」**（手机浏览器点左上角 `☰` 展开菜单）→ 点蓝色的 **「添加」** 按钮。
6. **只改这 3 个格子，其他几十个选项全不要动**：
   - **驱动**：下拉选择 **`本机存储`**
   - **挂载路径**：填一个斜杠 **`/`**
   - **根文件夹路径**：原封不动复制粘贴 **`/storage/emulated/0/NAS`**
7. 拉到最下面点 **「添加」** 保存。看到列表里出现一行 `/` 且状态是绿色的 **`work`**，就 100% 搞定了！

---

## 第 3 章：给主力手机 / 平板安装客户端 App（5 分钟爽用）

这一章都在你的**主力手机或平板**上操作。

### 3.1 国内高速下载并安装客户端
1. 用主力手机浏览器打开国内高速直链（如果第一条慢，把 `gh-proxy.com` 换成 `ghproxy.net`）：  
   `https://gh-proxy.com/https://github.com/luojiayiainioooo/my_au_nas/releases/download/v2.6.0/my_au_nas-client-v2.6.0.apk`
2. 下载完点击安装（系统提示未知来源就点「允许/继续安装」）。
3. 打开桌面新出现的 **my_au_nas** App，弹出通知权限时点 **「允许」**（用来显示远程开机进度条和相册备份进度）。

### 3.2 逐格填写「设置」页（绝对不会填错）
点击底部导航栏最右边的 **「设置」**，照着下表一格一格填：

| 页面上的名称 | 填什么 | 注意事项 |
| :--- | :--- | :--- |
| **局域网地址 (LAN IP)** | 旧手机的局域网 IP（如 `192.168.1.100`） | **不要加 `http://`，不要加 `:5245`**，只填纯数字 IP！ |
| **Tailscale 远程地址** | 先留空（第 4 章配好再填 `100.x.x.x`） | — |
| **中枢端口 (Hub Port)** | `5245` | 保持默认不要改 |
| **网盘端口 (OpenList Port)** | `5244` | 保持默认不要改 |
| **控制令牌 (Hub Token)** | 粘贴第 2.5 步抄下来的 24 位随机字符 | 检查前后**不要多出空格**！ |
| **OpenList 用户名** | `admin` | 保持默认 |
| **OpenList 密码** | 第 2.4 步你设置的网盘密码 | — |

填完点击 **「保存配置」**！

### 3.3 ✅ 客户端局域网验收
1. 切回底部 **「仪表盘」**：顶部显示绿色的 **「局域网直连」**，能看到旧手机电量、温度、存储空间柱状图。
2. 切到 **「网盘」**：点右下角 **`+`** 上传几张手机照片试试 → 点开照片秒出高清图，左右滑动切图丝滑不卡，点右上角还能切换「按天分组时间线」和「一键全选当天」。
3. 点 **「相册自动备份」**：选定备份目录（如 `/备份/Photos`），以后手机拍的照片一键增量备份到家里旧手机！

---

## 第 4 章：户外 4G / 5G 远程回家（Tailscale 零梯子组网）

想在公司、地铁、出差时用手机流量直接看家里网盘、控灯、开机，3 分钟配好 **Tailscale**（个人永久免费，点对点加密，不暴露你家公网 IP）。

### 4.1 国内高速下载 Tailscale APK（旧手机 + 主力手机都要装！）
1. 用手机浏览器直接打开 Tailscale 官方分发页（国内通常可直接高速打开）：  
   `https://pkgs.tailscale.com/stable/`
2. 往下拉找到 **`Android`** 区域，点击展开。
3. 点击下载文件名里带 **`universal`** 的那个 `.apk`（例如 `tailscale-android-universal-1.xx.x.apk`）并安装。
   > 如果你的运营商偶尔打不开官方页，也可以用国内 GitHub 加速链接去下载 `https://gh-proxy.com/https://github.com/tailscale/tailscale-android/releases` 里的最新版 APK。

### 4.2 零门槛注册登录（⚠️ 国内避坑指南）
> [!TIP]
> **中国大陆网络强烈建议选择 `Sign in with Microsoft`（微软 Outlook / Hotmail 邮箱）或 `Sign in with GitHub` 登录！**  
> 微软账号国内全程无阻直连注册登录，完全不需要梯子，不要去折腾 Google 账号。

1. 在**旧手机**上打开 Tailscale → 点 `Get Started` → 选 `Sign in with Microsoft`（或 GitHub）登录 → 手机弹窗「Tailscale 想要建立 VPN 连接」，点 **「确定 / 允许」** → 把顶部开关打开变成绿色 `Active`。
2. 在**主力手机**上打开 Tailscale → 用**一模一样的同一个账号**登录 → 点允许建立 VPN → 打开开关变成绿色。
3. 记住第 1.3 步：给旧手机的 Tailscale 也开启「允许后台运行 + 无省电限制 + 多任务加锁」！

### 4.3 把旧手机的 `100.x.x.x` 填进客户端
1. 看**旧手机**的 Tailscale 界面最上面，设备名下面有一串 **`100.` 开头的 IP**（例如 `100.88.66.55`），点一下就会自动复制。
2. 打开**主力手机**的 `my_au_nas` App → **「设置」** → 把那串 `100.x.x.x` 填进 **「Tailscale 远程地址」** → 点击 **「保存配置」**。

### 4.4 ✅ 户外 4G / 5G 验收
1. 把**主力手机的 Wi-Fi 关掉**，只留 **4G/5G 移动流量**，确保主力手机顶部状态栏有 `VPN` 图标（Tailscale 开着）。
2. 打开 `my_au_nas` App → 等 1~2 秒，仪表盘自动切为 **「Tailscale 远程」** 蓝/绿灯 → 打开「网盘」随便看张图，秒开就彻底成功了！

> **如果主力手机同时用 Clash / Mihomo 等科学上网工具**：  
> 本 App 内置了第三方 VPN 避让，不会强行顶掉你的 Clash；在外面需要连回家时，切一下 Tailscale 开关即可，回家连上 Wi-Fi 后不用开 Tailscale 也会自动走局域网直连。

---

## 第 5 章：远程一键开机 / 休眠电脑（可选，精确到主板与网卡每一项）

不需要控电脑的话，直接跳到第 6 章！

### 5.1 电脑主板 BIOS 开启网络唤醒（Wake-on-LAN）
1. 电脑关机后按电源键，屏幕一亮立刻连续狂按 **`Del`** 或 **`F2`** 进主板 BIOS（按各品牌对应项开启，然后按 **`F10`** 回车保存重启）：

| 主板 / 电脑品牌 | BIOS 里的菜单路径与英文项名 | 应该改成什么 |
| :--- | :--- | :--- |
| **华硕 (ASUS)** | 按 F7 进高级模式 → `Advanced` → `APM Configuration` → `Power On By PCI-E` | **`Enabled`（开启）** |
| **微星 (MSI)** | `Settings` → `Advanced` → `Wake Up Event Setup` → `Resume By PCI-E Device` | **`Enabled`（开启）** |
| **技嘉 (GIGABYTE)** | `Settings` → `Platform Power` → `Wake on LAN`（同时把 `ErP` 设为 `Disabled`） | **`Enabled`（开启）** |
| **联想 / 戴尔 / 惠普** | `Power` / `Power Management` → `Wake on LAN` | **`LAN Only` / `Enabled`** |

> ⚠️ 顺手检查 BIOS 里有没有叫 **`ErP`** 或 **`Deep Sleep`** 的选项，有的话务必设为 **`Disabled`（关闭）**，否则关机后主板会彻底断掉网卡供电，谁也叫不醒。

### 5.2 Windows 10 / 11 网卡 3 步必改设置
1. **网卡电源管理**：
   - 右键左下角 Windows 图标 → 点 **「设备管理器」** → 点开 **「网络适配器」**。
   - 找到你的有线网卡（名字通常带 `PCIe GbE`、`Ethernet`、`Realtek` 或 `Intel(R) Ethernet`）→ 双击打开。
   - 切到 **「电源管理」** 标签页 → 勾选：
     - ☑️ **`允许此设备唤醒计算机`**
     - ☑️ **`只允许幻数据包唤醒计算机`**（勾选这项可防止半夜电脑自己莫名其妙亮屏）
2. **网卡高级选项**：
   - 切到旁边的 **「高级」** 标签页，在列表里往下找，把下面这几项（有哪项改哪项）全部在右边改成 **`开启 (Enabled)`**：
     - **`关机网络唤醒`**（`Shutdown Wake-On-Lan`）
     - **`魔术封包唤醒`**（`Wake on Magic Packet`）
     - **`绿节能以太网 / EEE`**（如果有，建议改成 **`关闭 (Disabled)`**）
   - 点 **「确定」** 保存。
3. **关闭 Windows 快速启动**（⚠️ 90% 的唤醒失败都是忘了这一步！）：
   - 按 `Win + S` 搜索 **`控制面板`** 并打开 → **硬件和声音** → **电源选项** → 点左侧 **「选择电源按钮的功能」**。
   - 点上方蓝字 **「更改当前不可用的设置」**。
   - **取消勾选 ⬜「启用快速启动（推荐）」** → 点最下方 **「保存修改」**。

### 5.3 精准查出电脑的 IP 和 MAC（别抄错成虚拟网卡！）
1. 在电脑上按 `Win + R` → 输入 `cmd` 回车打开黑框 → 输入：
   ```cmd
   ipconfig /all
   ```
2. 往上翻，找到你正在上网的那一块 **`以太网适配器 以太网`**（如果你是用网线）或 **`无线局域网适配器 WLAN`**（如果是 Wi-Fi，注意看里面必须有 **`默认网关 . . . : 192.168.x.1`** 才是真网卡，跳过带 `VMware`、`Tailscale`、`Bluetooth` 的假网卡！）。
3. 抄下这两行：
   - **IPv4 地址**：例如 `192.168.1.20`（建议和第 1.2 步一样，去路由器里把电脑也绑定静态 IP）
   - **物理地址**：例如 `AA-BB-CC-DD-EE-FF`（把短横杠 `-` 换成冒号 `:` 就是 `AA:BB:CC:DD:EE:FF`）

### 5.4 把电脑 IP 和 MAC 写入旧手机的 `nas.env`
回到**旧手机 Termux**，用 `nano` 打开配置文件：
```bash
nano ~/nas-service/nas.env
```
用 Termux 下方的方向键移动光标，把 `PC_LAN_IP` 和 `PC_MAC` 改成你刚刚抄下的电脑真实值：
```ini
PC_LAN_IP=192.168.1.20
PC_MAC=AA:BB:CC:DD:EE:FF
```
改完后保存退出（还记得第 0.2 步的按键吗？）：
1. 点灰色 **`CTRL`** → 点 **`o`** → 按 **回车**（保存）
2. 点灰色 **`CTRL`** → 点 **`x`**（退出）

> **免重启即刻生效！** Rust 中枢每次唤醒都会实时读这个文件。

### 5.5 ✅ 远程开机实测验收
1. 让电脑点 **开始菜单 → 电源 → 睡眠**（等机箱风扇彻底停转）。
2. 主力手机关掉 Wi-Fi、开 **4G/5G 流量 + Tailscale**，打开 `my_au_nas` App。
3. 在仪表盘点 **「唤醒电脑」** → 通知栏和页面进度条依次走过：`唤醒包已送达 → 主板已通电 → Windows 已就绪` → 电脑自动亮机！
   > 想让电脑开机就绪后自动弹出网易 UU 远程 / 向日葵？去客户端「设置」页开启 **「就绪自动拉起远控 App」** 选好你的远控软件即可。

---

## 第 6 章：户外 18ms 远程控制家里蓝牙灯带（可选）

实现效果：**主力手机不用开蓝牙、不用给蓝牙权限**，在外面走流量也能像在家里一样 18ms 秒切灯光开关、颜色、亮度和呼吸灯。

1. **在旧手机上安装 Hub 服务端 App**：
   - 用**旧手机**浏览器打开国内高速直链下载安装（注意是 **`hub`** 结尾的包！）：  
     `https://gh-proxy.com/https://github.com/luojiayiainioooo/my_au_nas/releases/download/v2.6.0/my_au_nas-hub-v2.6.0.apk`
2. **给旧手机 Hub App 授权与防冻结**：
   - 打开旧手机上的 **my_au_nas Hub** App，弹出「附近设备 / 蓝牙权限」和「通知权限」全部点 **允许**。
   - 确保**旧手机的蓝牙开关始终打开**。
   - 按第 1.3 步的方法，把 Hub App 也设为 **「允许后台运行 + 无省电限制 + 多任务加锁」**。
3. **绑定你的 BLE 蓝牙灯带**：
   - **方法 A（推荐，直接用主力手机远程绑）**：打开主力手机客户端 → 仪表盘找到 **「家庭灯光控制」** 卡片 → 点右上角扫描图标 → 选中扫描出来的灯带（如 `ELK-BLEDDM` 等常见 BLE 灯带）点绑定。
   - **方法 B（在旧手机本地绑）**：直接在旧手机 Hub App 界面点「扫描灯带」并绑定。
4. **✅ 验收**：关掉主力手机自己的蓝牙，切到 4G/5G + Tailscale，狂点「家庭灯光控制」的开关和 7 色圆点，家里灯带应毫秒级响应！

---

## 第 7 章：全屋 Wi-Fi 去广告 AdGuard Home（可选，含国内高速规则源）

实现效果：家里所有手机、平板、电视连上 Wi-Fi，自动拦截绝大多数 App 开屏广告、网页横幅和隐私追踪。

### 7.1 客户端一键安装启动
1. 打开主力手机 `my_au_nas` 客户端 → 进入 **「套件」** 页面。
2. 找到 **AdGuard Home** → 点 **「一键安装」**（等待几十秒下完）→ 点 **「启动」**。

### 7.2 浏览器 5 步完成初始化向导
1. 用电脑或手机浏览器打开：`http://192.168.1.100:3000`（旧手机 IP + `:3000`）。
2. 点 **「开始配置」**。
3. **关键一步（端口设置）**：
   - 网页管理界面端口：保持 **`3000`**。
   - DNS 服务器端口：
     - 旧手机 **已 Root**：填标准端口 **`53`**。
     - 旧手机 **未 Root**：填 **`5353`**（Android 限制非 Root 不能用 1024 以下端口）。
4. 设置你的 AdGuard 后台管理员用户名和密码 → 下一步 → 完成配置并登录。
5. **添加中国大陆高速广告拦截规则（绝不超时！）**：
   - 进后台点上方 **「过滤器」→「DNS 封锁清单」→「添加黑名单」→「添加自定义列表」**。
   - 推荐添加以下两条国内高速直连规则：
     - 名称：`anti-AD 国内主规则`  
       URL：`https://anti-ad.net/easylist.txt`
     - 名称：`anti-AD CDN 备用规则`（如果上面那条更新失败就用这条）  
       URL：`https://cdn.jsdelivr.net/gh/privacy-protection-tools/anti-AD@master/anti-ad-easylist.txt`
   - 点 **「检查更新」**，看到拦截规则数涨到 **几万 ~ 二十多万条** 就成功了！

### 7.3 让全家设备生效（附 IPv6 避坑指南）
- **已 Root（监听 `:53`）**：进家里路由器后台 → **DHCP 服务器设置** → 把 **「主 DNS」** 改为旧手机 IP（`192.168.1.100`），**「备用 DNS」** 留空或填 `223.5.5.5` → 保存 → 手机断开 Wi-Fi 重连即可！
- **未 Root（监听 `:5353`）**：如果路由器支持 DNS 端口转发（OpenWrt / 梅林 / 爱快），把 53 转发到 `192.168.1.100:5353`；普通路由器则可直接用于客户端内单独测试。

> [!WARNING]
> **90% 人踩过的终极坑：IPv6 DNS 绕过！**  
> 很多家庭宽带光猫会偷偷给手机下发一个 IPv6 DNS（通常是 `fe80::1`），手机优先走 IPv6 就把你的 AdGuard 绕过去了！  
> **怎么验？** 在电脑黑框敲：`nslookup doubleclick.net 192.168.1.100`，如果返回 `0.0.0.0` 说明 AdGuard 本身工作完美；但手机看还是有广告，就进光猫/路由器后台，**关闭 IPv6 DHCPv6 DNS 分配**（或者把 IPv6 DNS 也关掉），广告立刻清零！

---

## 第 8 章：进阶套件与旧手机 24 小时保养

- **📥 离线下载（aria2 + yt-dlp）**：在客户端「网盘」点离线下载，粘贴直链、磁力链接或 B 站 / YouTube 链接，旧手机自己慢慢下进 `/NAS/Downloads`，主力手机锁屏出门也不受影响。
- **🎵 私人无损音乐库（Navidrome）**：在「套件」页一键装 Navidrome（`:4533`），把 FLAC/MP3 放进 `/NAS/Music`，全家手机都能用音流 / Symfonium 在线串流听歌。
- **🔋 旧手机 24 小时插电防鼓包**：
  - **已 Root 旧手机**：在客户端仪表盘开启 **「智能电池保护（45% 充 / 60% 停）」**，直接调用内核节点断充，电池常年保持最健康状态。
  - **未 Root 旧手机**：某宝花 15 块钱买个机械/智能定时插座，设置每天「充 2 小时、断 6 小时」循环即可彻底告别鼓包。

---

## 🚑 第 9 章：小白排错速查字典（遇到任何红字对照查！）

| 序号 | 遇到的报错 / 现象 | 原因 | 1 分钟傻瓜解决办法 |
| :---: | :--- | :--- | :--- |
| **1** | 敲 `curl http://127.0.0.1:5245/api/ping` 没反应或报错 | Rust 中枢没启动，或下到了损坏的文件 | 在 Termux 敲：<br>`ls -lh ~/nas-service/grammer-hub-server`<br>`tail -n 20 ~/nas-service/logs/home-hub.log`<br>如果文件小于 1MB 说明下错了，重跑第 2.3 步的 `cn_dl`。 |
| **2** | 浏览器打不开 `http://旧手机IP:5244` | OpenList 没跑起来，或旧手机 IP 变了 | 在 Termux 敲 `tail -n 20 ~/nas-service/logs/openlist.log` 看报错，并核对旧手机当前 Wi-Fi IP。 |
| **3** | 客户端提示 **「控制令牌 (Hub Token) 校验失败」** | 客户端填的 Token 和旧手机 `nas.env` 不一致 | 在 Termux 敲 `grep HUB_API_TOKEN ~/nas-service/nas.env`，把等号后面的整串原封不动复制进客户端「设置」（去掉首尾空格）。 |
| **4** | 仪表盘绿灯正常，但点 **「网盘」一片空白** | 忘了做第 2.8 步挂载本机存储 | 浏览器进 `http://旧手机IP:5244` → 管理 → 存储，确认挂载了「本机存储」，挂载路径 `/`，根路径 `/storage/emulated/0/NAS` 且状态为 `work`。 |
| **5** | 客户端一直转圈提示 **「连接终端失败」** | 1. 两个手机不在同一个 Wi-Fi<br>2. 旧手机 IP 填了 `http://`<br>3. 看门狗没跑 | 检查局域网地址格里**只能有纯数字 IP**（如 `192.168.1.100`）；在 Termux 敲 `ps aux \| grep grammer` 确认进程活着。 |
| **6** | 在家能连，**户外开流量连不上** | Tailscale 没登录同账号或旧手机 Tailscale 被杀 | 检查**两台手机**的 Tailscale 都显示绿色在线，且客户端里填的是旧手机的 `100.x.x.x` IP。 |
| **7** | 户外能看网盘、能控灯，**点「唤醒电脑」没反应或超时** | 1. `nas.env` 没填对 `PC_MAC`<br>2. BIOS/网卡没开 WoL<br>3. 没关 Windows 快速启动 | 1. 在 Termux 敲 `grep PC_ ~/nas-service/nas.env` 核对 IP 和 MAC<br>2. 回去逐项核对第 5.1 和 5.2 步（特别是关闭 `ErP` 和取消「启用快速启动」）。 |
| **8** | 远程控灯刚开能用，**过十几分钟就超时失败** | 旧手机系统（如 ColorOS/MIUI）冻结了 Hub App | 按第 1.3 步给旧手机上的 `my_au_nas-hub` 开「允许后台运行 + 无省电限制 + 多任务加锁」。 |
| **9** | `cn_dl` 下载提示所有线路失败 | 旧手机没联网，或临时公共代理波动 | 先敲 `ping -c 2 baidu.com` 确认旧手机有网；如果只是 GitHub 代理波动，直接在电脑浏览器下好文件，用微信/数据线拷到旧手机 `Download` 文件夹，再在 Termux 用 `cp /storage/emulated/0/Download/文件名 目标路径` 拷进去即可！ |
| **10** | Termux 装软件时卡住不动 | 没切清华源，还在连海外官方源 | 重新复制执行第 1.5 步第 1 条 `sed` 换源命令，再敲 `pkg update -y`。 |

---

> 🤖 **终极懒人外挂**：如果你电脑上已经装了 AI 助手（如 Antigravity、Claude Code、Cursor 等），直接把旧手机用数据线连上电脑，把仓库里的 `AGENT_DEPLOY.md` 提示词复制发给 AI，它就能全自动帮你敲完上面所有命令！
