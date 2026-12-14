# my_au_nas v3.1 全内置学习办公与影音娱乐决策记录

> 记录时间：2026-12-13  
> 对齐方式：`/grill` 强度 4（深度全维度对齐）  
> 目标端：`my_au_nas` Android 客户端（Redmi K80 Ultra，`io.github.auconputer.app`）

## 核心决策清单

| 编号 | 决策主题 | 最终决议 | 架构与体验约束 |
| :--- | :--- | :--- | :--- |
| D1 | 覆盖范围与演进目标 | **全 7 类场景一体化内置**（PDF、Markdown、Office、HTML、EPUB & ZIP/CBZ、视频外挂字幕/手势/PiP、音乐内嵌封面/LRC 歌词/迷你条） | 彻底消灭应用内跳外部浏览器或外部 App，所有新能力严格 **0 新增第三方依赖**（复用离线 Media3 1.5.1、Coil、OkHttp、JDK `ZipFile`、`PdfRenderer` 与安全沙盒 `WebView`）。 |
| D2 | 交付节奏 | **Phase 1 → Phase 2 → Phase 3** 三阶段顺序交付 | 每阶段独立完成离线 `assembleClientRelease` 构建、ADB 直装 K80U 与 `/prove-it` 真机实测通过后再推进下一阶段；K80U 连接 ADB 时不再反复上传 APK 到云盘。 |
| D3 | HTML / EPUB / 内网微服 WebView 安全边界 | **默认离线沙盒 + 按需外网图片开关** | 禁止 `file://`、`allowContentAccess`、`allowUniversalAccessFromFileURLs`；自定义虚拟域拦截；HTML 阅读器默认阻断所有外网请求，仅当用户手动开启顶栏「允许外网图片」时放行 `<img>` 静态图片；内网微服内置页限制为受信任配置主机。 |
| D4 | 后台播放交互与系统集成 | **Dock 上方极薄液态玻璃迷你播条 + 澎湃 OS 超级岛/灵动岛标准 `MediaSession` 媒体胶囊 + 视频系统 PiP** | 后台仅听音频/网课时自动浮现迷你播条（支持右滑关闭、点击展开沉浸页），并完整向 `MediaSession` 与通知样式同步标题、歌手、专辑、内嵌封面 `artworkData`、`durationMs` 及实时 `PlaybackState` 动作。 |
| D5 | 进度、书签与离线缓存策略 | **纯 K80U 本机存储 + 2 GB 自动 LRU 缓存 + 离线常驻保护** | 零服务端改造；记录最近打开 50 条、收藏夹、PDF 页码/书签、EPUB 章节、视频续播进度；自动缓存上限 2 GB 按 LRU 淘汰，标记「离线常驻」的文件受白名单保护不被淘汰，并在设置页提供容量查看与一键清理。 |
| D6 | 视觉与动效红线 | 严格遵循 `DESIGN.md` | 全线采用 Apple iOS 26 AGSL 液态玻璃、48dp 屏幕同心圆角（Dock 32dp / 卡片弹窗 28dp / 按钮 22dp）、舒展弹簧 `iosBouncySpring(195f, 0.76f)`、原生 `PredictiveBackHandler`、零 Emoji / 零光球 / 保留文件页原生文件夹图标。 |
