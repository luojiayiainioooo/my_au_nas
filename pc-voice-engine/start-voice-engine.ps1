param(
    [switch]$PreloadGenie,
    [switch]$EnablePcAsr
)
$ErrorActionPreference = "Stop"
$Root = $PSScriptRoot
$env:VOICE_ENGINE_ROOT = $Root
$env:HF_HOME = "$Root\.cache\hf"
$env:TORCH_HOME = "$Root\.cache\torch"
$env:PIP_CACHE_DIR = "$Root\.cache\pip"
$env:VOICE_ENGINE_PORT = "5247"

New-Item -ItemType Directory -Force -Path $env:HF_HOME, $env:TORCH_HOME, $env:PIP_CACHE_DIR, "$Root\weights", "$Root\models" | Out-Null

# 可选：若通过 USB 连接服务端手机且配置了 ADB_DEVICE_SERIAL，自动建立反代隧道
if ($env:ADB_DEVICE_SERIAL) {
    try {
        $prev = $ErrorActionPreference
        $ErrorActionPreference = "SilentlyContinue"
        adb -s $env:ADB_DEVICE_SERIAL reverse tcp:5247 tcp:5247 2>&1 | Out-Null
        $ErrorActionPreference = $prev
    } catch {}
}

# 清理旧的语音引擎及 Rust 网关进程，避免重复占内存
Get-CimInstance Win32_Process | Where-Object {
    $_.ProcessId -ne $PID -and (
        $_.CommandLine -match '(genie_worker|xasr_ws_server|server)\.py' -or
        $_.Name -ieq 'firefly-gateway.exe'
    )
} | ForEach-Object {
    Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue
}
Start-Sleep -Milliseconds 400

$Py = if (Test-Path "$Root\.venv\Scripts\python.exe") { "$Root\.venv\Scripts\python.exe" } else { "python" }

# 1) 远场唤醒与 3D-Speaker 声纹锁已迁至 OPPO Hub 端侧，默认不再启动 PC 端 xasr_ws_server.py（省 ~664MB RAM）
if ($EnablePcAsr -and (Test-Path "$Root\xasr_ws_server.py")) {
    Start-Process -FilePath $Py -ArgumentList "$Root\xasr_ws_server.py" -WorkingDirectory $Root -WindowStyle Hidden
    Write-Host "[Firefly Voice Engine] Started optional PC X-ASR WS (:5246) in hidden background"
}

# 2) Genie 流萤原声 (:9881) 默认按需热拉起 + 空闲 3 分钟自动退出清零内存/显存；传 -PreloadGenie 可立即预热
$GeniePy = "$Root\.venv_genie\Scripts\python.exe"
if ($PreloadGenie -and (Test-Path $GeniePy) -and (Test-Path "$Root\models\firefly_onnx\vits_fp32.onnx")) {
    Start-Process -FilePath $GeniePy -ArgumentList "$Root\genie_worker.py" -WorkingDirectory $Root -WindowStyle Hidden
    Write-Host "[Firefly Voice Engine] Preloading RTX 5060 CUDA/FP16 Genie Firefly (:9881) in hidden background"
}

# 3) 优先使用极轻量 Rust 原生网关 firefly-gateway.exe (:5247，仅 ~5MB RAM)，不存在时回退 server.py
$RustGw = "$Root\firefly-gateway.exe"
if (Test-Path $RustGw) {
    Start-Process -FilePath $RustGw -WorkingDirectory $Root -WindowStyle Hidden
    Write-Host "[Firefly Voice Engine] Started Rust gateway firefly-gateway.exe (:5247) in hidden background"
} else {
    Start-Process -FilePath $Py -ArgumentList "$Root\server.py" -WorkingDirectory $Root -WindowStyle Hidden
    Write-Host "[Firefly Voice Engine] Started fallback Python gateway server.py (:5247) in hidden background"
}
