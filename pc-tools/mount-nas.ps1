<#
.SYNOPSIS
  将家中 OPPO Find N 轻 NAS (423GB) 挂载为 Windows 本地盘符 Z:
  自动择优：在家优先走局域网 WiFi 直连，在外自动切换 Tailscale；所有缓存严格落在 D 盘。
#>
param(
    [string]$DriveLetter = "Z:",
    [ValidateSet("Auto", "LAN", "Tailscale")]
    [string]$Route = "Auto",
    [switch]$Silent
)

if (Test-Path "$DriveLetter\") {
    if (-not $Silent) { Write-Host "✅ $DriveLetter 盘已处于挂载状态。" -ForegroundColor Green }
    exit 0
}

$ErrorActionPreference = "Stop"
$RootDir = Split-Path -Parent $PSScriptRoot
$CredFile = Join-Path $RootDir ".local\credentials.txt"
$CacheDir = Join-Path $RootDir ".cache\rclone-vfs"

if (-not (Test-Path $CredFile)) {
    Write-Error "未找到本机凭据文件: $CredFile"
}

$cfg = @{}
Get-Content $CredFile -Encoding UTF8 | ForEach-Object {
    if ($_ -match '^\s*([^#=]+?)=(.*)$') {
        $cfg[$matches[1].Trim()] = $matches[2].Trim()
    }
}

$lanIp = $cfg["OPPO_LAN_IP"]
$tsIp  = $cfg["OPPO_TAILSCALE_IP"]
$user  = $cfg["OPPO_TERMUX_USER"]
$port  = $cfg["SFTP_PORT"]
$key   = $cfg["SFTP_KEY"]

function Test-PortFast($hostIp, $portNum) {
    try {
        $tcp = New-Object System.Net.Sockets.TcpClient
        $addr = [System.Net.IPAddress]::Parse($hostIp)
        $ar = $tcp.BeginConnect($addr, [int]$portNum, $null, $null)
        if ($ar.AsyncWaitHandle.WaitOne(1500, $false)) {
            $tcp.EndConnect($ar)
            if ($tcp.Connected) { $tcp.Close(); return $true }
        }
        $tcp.Close()
    } catch {}
    return $false
}

$targetIp = ""
$maxTries = if ($Silent) { 10 } else { 1 }
for ($i = 1; $i -le $maxTries; $i++) {
    if ($Route -eq "LAN") {
        $targetIp = $lanIp
    } elseif ($Route -eq "Tailscale") {
        $targetIp = $tsIp
    } else {
        if (Test-PortFast $lanIp $port) {
            $targetIp = $lanIp
            if (-not $Silent) { Write-Host "✅ 已识别处于家庭局域网，采用 LAN 直连满速通道 ($targetIp)" -ForegroundColor Green }
        } elseif (Test-PortFast $tsIp $port) {
            $targetIp = $tsIp
            if (-not $Silent) { Write-Host "🌐 已自动切换至 Tailscale 加密内网通道 ($targetIp)" -ForegroundColor Cyan }
        }
    }
    if ($targetIp) { break }
    if ($i -lt $maxTries) { Start-Sleep -Seconds 3 }
}
if (-not $targetIp) {
    if (-not $Silent) { Write-Error "无法连通my_au_nas的 SFTP 端口 ($port)，请检查手机 WiFi 或 Tailscale 状态。" }
    exit 1
}

$rclone = Get-Command rclone -ErrorAction SilentlyContinue
if ($rclone) {
    $knownHosts = Join-Path $env:USERPROFILE ".ssh\known_hosts"
    if (-not (Test-Path $knownHosts)) {
        Write-Error "未找到 SSH 主机指纹文件 $knownHosts。请先运行一次: ssh-keyscan -p $port $targetIp >> `"$knownHosts`" 核验并固定服务端指纹。"
        exit 1
    }
    New-Item -ItemType Directory -Force -Path $CacheDir | Out-Null
    $argsList = @(
        "mount", ":sftp:/storage/emulated/0/NAS", $DriveLetter,
        "--sftp-host", $targetIp,
        "--sftp-port", $port,
        "--sftp-user", $user,
        "--sftp-key-file", $key,
        "--sftp-known-hosts-file", $knownHosts,
        "--vfs-cache-mode", "full",
        "--vfs-cache-max-size", "4G",
        "--dir-cache-time", "10s",
        "--attr-timeout", "5s",
        "--cache-dir", $CacheDir,
        "--volname", "my_au_nas",
        "--no-modtime"
    )
    Start-Process -FilePath $rclone.Source -ArgumentList $argsList -WindowStyle Hidden
    Start-Sleep -Seconds 2
    if (Test-Path "$DriveLetter\") {
        if (-not $Silent) {
            Write-Host "🎉 挂载成功！可在「此电脑」中直接访问 $DriveLetter 盘" -ForegroundColor Green
            Start-Process explorer.exe "$DriveLetter\"
        }
    } else {
        Write-Warning "Rclone 进程已启动，若盘符未出现请确认已安装 WinFsp (winget install WinFsp.WinFsp)。"
    }
} else {
    Write-Host "`n[提示] 本机尚未安装 Rclone+WinFsp 本地盘符驱动。你现在可直接通过以下方式使用：" -ForegroundColor Yellow
    Write-Host "  1. 网页现代网盘 (推荐免装软件): http://${targetIp}:5244" -ForegroundColor Green
    Write-Host "  2. 家庭终端实时控制面板:        http://${targetIp}:5245" -ForegroundColor Green
    Write-Host "  3. WebDAV 挂载 (RaiDrive等):    http://${targetIp}:5244/dav  (账号: admin)" -ForegroundColor Cyan
    Write-Host "  4. SFTP 高速传输 (WinSCP等):    sftp://${user}@${targetIp}:${port}  (密钥: $key)" -ForegroundColor Cyan
    Write-Host "`n如需在 Windows「此电脑」挂载为本地 Z: 盘，执行一次以下命令后重跑本脚本即可："
    Write-Host "  winget install Rclone.Rclone WinFsp.WinFsp" -ForegroundColor White
}
