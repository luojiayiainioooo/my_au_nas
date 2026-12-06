# PC 可选神经语音加速引擎 (`pc-voice-engine/`)

> 本模块为**完全可选项**：即使电脑彻底关机或未部署本模块，闲置手机中枢端 (`hub`) 依然支持 24×7 端侧离线流式唤醒、3D-Speaker 本人声纹锁、蓝牙灯带控制、云端大模型对话、WOL 远程开机与本机中文语音播报。

部署本模块后，电脑开机且未在玩大型 3A 游戏时，中枢回复将自动升级为 **PC 本地神经流式语音播报**。

## 核心架构

1. **极轻量无黑框 Rust 网关（`gateway-rs/` → `firefly-gateway.exe`，`:5247`）**
   - 启用 `#![windows_subsystem = "windows"]`，后台静默运行零黑框，常驻仅约 **6 MB 内存、0 MB 显存**；
   - 每 4 秒异步检测显存占用与常见 3A 游戏进程，打游戏时自动零显存避让；
   - 按需热拉起 `genie_worker.py` 并提供零拷贝流式 PCM 转发（`/api/tts_stream`）与唤醒预热接口（`/api/tts/warmup`）。
2. **按需 CUDA/FP16 流式 TTS 工作进程（`genie_worker.py`，`:9881`）**
   - 默认采用 `VITS CUDA FP16 + T2S 多核 CPU` 混合加速，兼顾 5–13 字短首包极速出声与低显存占用；
   - 空闲 **3 分钟（`GENIE_IDLE_UNLOAD_SEC=180`）自动优雅退出**，100% 归还全部内存与显存。

## 快速编译与启动（Windows）

```powershell
# 1. 编译无黑框 Rust 网关
cd gateway-rs
cargo build --release
Copy-Item target\release\firefly-gateway.exe ..\firefly-gateway.exe -Force

# 2. 准备虚拟环境 .venv_genie 与 ONNX 语音权重（放置于 models/firefly_onnx/ 与 weights/）
# 3. 静默后台启动（无黑框）
wscript.exe .\launch-silent.vbs
```
