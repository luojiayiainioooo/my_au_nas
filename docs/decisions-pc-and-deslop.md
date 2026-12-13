# 架构与审美决策记录（PC 原生 C 重构 & 双端 UI 去 AI 味）

日期：2026-12-13

## 已确定决策

1. **PC 端 AI 脚本 5 合 1 原生 Win32 C 重构**
   - **结论**：将 `ai-notify.ps1`、`ai-remote-control.ps1`、`ai-watcher.ps1`、`codex-notify-bridge.ps1`、`install-ai-hooks.ps1`（共 1,254 行）合并为单个纯原生 Win32 C 文件 `pc-tools/ai-agent-hub.c`（目标 ≤ 480 行），使用本机 MinGW-GCC 编译为无窗口单 `.exe`（`-mwindows -O2 -s`），彻底删除旧 5 个 `.ps1` 脚本；`mount-nas.ps1` 与 `unmount-nas.ps1` 保持独立。
   - **理由**：旧双 PowerShell 进程实测吃掉 `192.1 MB WorkingSet (162.56 MB Private)` + 2s 轮询；纯原生 C + `ReadDirectoryChangesW` + WinHTTP + COM `IUIAutomation` 可将内存压至 `< 2.5 MB`（~80–100x 缩减）、响应延迟压至 `< 15ms`（~100x 提速）且原生零黑框。Git 仅提交 `.c` 源码，本地 1 秒 `gcc` 编译。

2. **双端 UI 去 AI 味范围与基调**
   - **结论**：K80U 客户端（Dashboard + Settings + LiquidGlassComponents）彻底回归 Apple iOS Grouped List 扁平单层卡片 + 单一 `#0A84FF` 强调色 + 清光全部 emoji 与自吹文案；OPPO 时钟默认数字改为纯净象牙白 `#F5F5F7` + 底栏世界时钟合并为单行无边框极简文字。
   - **理由**：解决此前多处渐变/玻璃描边堆叠、emoji 泛滥与荧光青绿数字带来的“AI 生成感”。

3. **K80U 首页移除 AI 动态占位大卡片**
   - **结论**：直接从 `DashboardScreen.kt` 移除「AI 助手实时动态」大卡片，仅在设置页保留 `AiPushService` 常驻开关。
   - **理由**：AI 通知已全量迁移至 K80U 原生系统通知栏并采用“点完即焚”，首页卡片长期空置属于典型视觉噪音。

4. **全项目统一苹果非线性动效**
   - **结论**：统一采用 Apple 强减速非线性曲线 `CubicBezierEasing(0.23f, 1f, 0.32f, 1f)` 与临界阻尼弹簧 `spring(dampingRatio = 0.86f, stiffness = 420f)`，写入 `DESIGN.md` 永久约束。
   - **理由**：用户明确要求动画具备苹果非线性物理质感，同时拒绝线性生硬与廉价回弹。
