#requires -Version 5.1
[CmdletBinding()]
param(
    [switch]$Uninstall,
    [switch]$NoWatcher,
    [switch]$NoAutoStart,
    [switch]$AutoStart
)

$ErrorActionPreference = 'Continue'

$HomeDir = $env:USERPROFILE
if (-not $HomeDir) { $HomeDir = [Environment]::GetFolderPath('UserProfile') }

$ClaudeDir = Join-Path $HomeDir '.claude'
$ClaudeSettings = Join-Path $ClaudeDir 'settings.json'
$CodexDir = Join-Path $HomeDir '.codex'
$CodexConfig = Join-Path $CodexDir 'config.toml'
$AiNotify = Join-Path $PSScriptRoot 'ai-notify.ps1'
$AiWatcher = Join-Path $PSScriptRoot 'ai-watcher.ps1'

$sysRoot = $env:SystemRoot
if (-not $sysRoot) { $sysRoot = 'C:\Windows' }
$PowerShellExe = Join-Path $sysRoot 'System32\WindowsPowerShell\v1.0\powershell.exe'
if (-not (Test-Path -LiteralPath $PowerShellExe)) {
    try { $PowerShellExe = (Get-Process -Id $PID).Path } catch { $PowerShellExe = 'powershell.exe' }
}

function Write-Info {
    param([string]$Message)
    Write-Host "[信息] $Message" -ForegroundColor Cyan
}

function Write-Ok {
    param([string]$Message)
    Write-Host "[成功] $Message" -ForegroundColor Green
}

function Write-Warn {
    param([string]$Message)
    Write-Host "[警告] $Message" -ForegroundColor Yellow
}

function Write-Err {
    param([string]$Message)
    Write-Host "[错误] $Message" -ForegroundColor Red
}

function Backup-File {
    param([string]$Path)
    if (Test-Path -LiteralPath $Path) {
        $stamp = Get-Date -Format 'yyyyMMdd_HHmmss_fff'
        $bak = "$Path.bak.$stamp"
        Copy-Item -LiteralPath $Path -Destination $bak -Force
        return $bak
    }
    return $null
}

function Write-Utf8NoBom {
    param([string]$Path, [string]$Text)
    $dir = Split-Path -Parent $Path
    if ($dir -and -not (Test-Path -LiteralPath $dir)) {
        New-Item -ItemType Directory -Path $dir -Force | Out-Null
    }
    $enc = New-Object System.Text.UTF8Encoding($false)
    [System.IO.File]::WriteAllText($Path, $Text, $enc)
}

function Read-JsonObject {
    param([string]$Path)
    if (-not (Test-Path -LiteralPath $Path)) {
        return [pscustomobject]@{}
    }
    $raw = Get-Content -LiteralPath $Path -Raw -ErrorAction Stop
    if ([string]::IsNullOrWhiteSpace($raw)) {
        return [pscustomobject]@{}
    }
    return ($raw | ConvertFrom-Json -ErrorAction Stop)
}

function Get-WatcherProcesses {
    try {
        return Get-CimInstance Win32_Process -Filter "Name = 'powershell.exe' OR Name = 'pwsh.exe'" |
            Where-Object { $_.CommandLine -and $_.CommandLine -like '*ai-watcher.ps1*' }
    } catch {
        return @()
    }
}

function Start-WatcherHidden {
    if (-not (Test-Path -LiteralPath $AiWatcher)) {
        Write-Warn "未找到 $AiWatcher，跳过启动 AiWatcher。"
        return
    }
    $procs = @(Get-WatcherProcesses)
    if ($procs.Count -gt 0) {
        Write-Info "AiWatcher 已在运行（PID：$($procs.ProcessId -join ',')），幂等跳过启动。"
        return
    }
    try {
        $wsh = New-Object -ComObject WScript.Shell
        $cmd = "`"$PowerShellExe`" -NoProfile -ExecutionPolicy Bypass -File `"$AiWatcher`""
        $wsh.Run($cmd, 0, $false) | Out-Null
        Write-Ok "已通过 WScript.Shell 隐藏窗口启动 AiWatcher。"
    } catch {
        Write-Err "启动 AiWatcher 失败：$($_.Exception.Message)"
    }
}

function Register-AutoStart {
    $runKey = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Run'
    $runName = 'AiWatcher'
    $runValue = "`"$PowerShellExe`" -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File `"$AiWatcher`""
    if (-not (Test-Path -LiteralPath $runKey)) {
        New-Item -Path $runKey -Force | Out-Null
    }
    Set-ItemProperty -Path $runKey -Name $runName -Value $runValue -ErrorAction Stop
    Write-Ok "已注册当前用户登录自启 AiWatcher。"
}

function Remove-AutoStart {
    $runKey = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Run'
    $runName = 'AiWatcher'
    if (-not (Test-Path -LiteralPath $runKey)) {
        Write-Info '未发现登录自启注册表项。'
        return
    }
    $props = Get-ItemProperty -Path $runKey -ErrorAction SilentlyContinue
    if ($props -and $props.PSObject.Properties[$runName]) {
        try {
            Remove-ItemProperty -Path $runKey -Name $runName -ErrorAction Stop
            Write-Ok '已删除登录自启注册项。'
        } catch {
            Write-Warn "删除登录自启失败：$($_.Exception.Message)"
        }
    } else {
        Write-Info '未发现登录自启注册项。'
    }
}

function Stop-Watcher {
    $procs = @(Get-WatcherProcesses)
    if ($procs.Count -gt 0) {
        foreach ($p in $procs) {
            try {
                Stop-Process -Id $p.ProcessId -Force -ErrorAction Stop
            } catch {
                Write-Warn "停止进程 $($p.ProcessId) 失败：$($_.Exception.Message)"
            }
        }
        Write-Ok "已停止 AiWatcher 进程。"
    } else {
        Write-Info '未发现运行中的 AiWatcher 进程。'
    }
}

function Ask-YesNo {
    param([string]$Prompt)
    try {
        $ans = Read-Host "$Prompt（Y/N，默认 N）"
        return ($ans -match '^[Yy]')
    } catch {
        return $false
    }
}

function Install-ClaudeHooks {
    Write-Info '配置 Claude Code 通知钩子...'
    if (-not (Test-Path -LiteralPath $AiNotify)) {
        Write-Warn "未找到 $AiNotify，跳过 Claude Code 配置。"
        return
    }
    if (-not (Test-Path -LiteralPath $ClaudeDir)) {
        New-Item -ItemType Directory -Path $ClaudeDir -Force | Out-Null
    }

    try {
        $settings = Read-JsonObject $ClaudeSettings
    } catch {
        Write-Err "读取 Claude settings.json 失败，跳过：$($_.Exception.Message)"
        return
    }
    if ($null -eq $settings) { $settings = [pscustomobject]@{} }
    if ($settings -is [array]) {
        Write-Err 'Claude settings.json 顶层不是对象，跳过。'
        return
    }

    $bak = Backup-File $ClaudeSettings
    if ($bak) {
        Write-Info "已备份 Claude 配置：$bak"
    } else {
        Write-Info 'Claude settings.json 不存在，将新建。'
    }

    $hooksProp = $settings.PSObject.Properties['hooks']
    if ($null -eq $hooksProp -or $null -eq $hooksProp.Value) {
        $settings | Add-Member -NotePropertyName 'hooks' -NotePropertyValue ([pscustomobject]@{}) -Force
    }
    $hooks = $settings.hooks
    if ($hooks -isnot [System.Management.Automation.PSCustomObject]) {
        Write-Warn 'Claude settings.json 中 hooks 不是对象，非破坏性跳过。'
        return
    }

    $command = "`"$PowerShellExe`" -NoProfile -ExecutionPolicy Bypass -File `"$AiNotify`" -Source claude_code -ReadStdinJson"
    $changed = $false

    foreach ($eventName in @('Stop', 'Notification')) {
        $eventProp = $hooks.PSObject.Properties[$eventName]
        if ($null -eq $eventProp -or $null -eq $eventProp.Value) {
            $hooks | Add-Member -NotePropertyName $eventName -NotePropertyValue @() -Force
        }

        $entries = @($hooks.$eventName)
        $already = $false
        foreach ($entry in $entries) {
            foreach ($hook in @($entry.hooks)) {
                if ($hook.command -and $hook.command -like '*ai-notify.ps1*') {
                    $already = $true
                    break
                }
            }
            if ($already) { break }
        }

        if ($already) {
            Write-Info "$eventName 已包含 ai-notify 钩子，幂等跳过。"
            continue
        }

        $newHook = [pscustomobject]@{
            hooks = @(
                [pscustomobject]@{
                    type = 'command'
                    command = $command
                }
            )
        }
        $hooks.$eventName = @($entries) + $newHook
        $changed = $true
        Write-Ok "已添加 Claude Code $eventName 钩子。"
    }

    if ($changed) {
        $json = $settings | ConvertTo-Json -Depth 100
        Write-Utf8NoBom $ClaudeSettings $json
        Write-Ok 'Claude Code 配置已更新。'
    } else {
        Write-Info 'Claude Code 无需修改。'
    }
}

function Install-CodexNotify {
    Write-Info '配置 Codex 通知...'
    if (-not (Test-Path -LiteralPath $AiNotify)) {
        Write-Warn "未找到 $AiNotify，跳过 Codex 配置。"
        return
    }
    if (-not (Test-Path -LiteralPath $CodexDir)) {
        New-Item -ItemType Directory -Path $CodexDir -Force | Out-Null
    }

    $content = ''
    if (Test-Path -LiteralPath $CodexConfig) {
        try {
            $content = Get-Content -LiteralPath $CodexConfig -Raw -ErrorAction Stop
            if ($null -eq $content) { $content = '' }
        } catch {
            Write-Err "读取 Codex config.toml 失败，跳过：$($_.Exception.Message)"
            return
        }
    }

    $lines = @($content -split "`r?`n")
    $notifyLines = @($lines | Where-Object { $_ -match '^\s*notify\s*=' })
    if ($notifyLines.Count -gt 0) {
        $hasAiNotify = @($notifyLines | Where-Object { $_ -like '*ai-notify.ps1*' }).Count -gt 0
        if ($hasAiNotify) {
            Write-Info 'Codex 已配置 ai-notify，幂等跳过。'
        } else {
            Write-Warn "Codex 已存在自定义 notify 配置，非破坏性未覆盖：$($notifyLines[0])"
        }
        return
    }

    $bak = Backup-File $CodexConfig
    if ($bak) {
        Write-Info "已备份 Codex 配置：$bak"
    } else {
        Write-Info 'Codex config.toml 不存在，将新建。'
    }

    $tomlPath = $AiNotify.Replace('\', '/')
    $tomlPath = $tomlPath.Replace('"', '\"')
    $notify = 'notify = ["powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", "' + $tomlPath + '", "-Source", "codex"]'

    $newContent = $content
    if ($newContent.Length -gt 0 -and -not $newContent.EndsWith("`n")) {
        $newContent += [Environment]::NewLine
    }
    $newContent += $notify + [Environment]::NewLine
    Write-Utf8NoBom $CodexConfig $newContent
    Write-Ok 'Codex 已追加 notify 配置。'
}

function Uninstall-ClaudeHooks {
    if (-not (Test-Path -LiteralPath $ClaudeSettings)) {
        Write-Info '未找到 Claude settings.json，跳过 Claude 卸载。'
        return
    }
    try {
        $settings = Read-JsonObject $ClaudeSettings
    } catch {
        Write-Warn "读取 Claude settings.json 失败，跳过 Claude 卸载：$($_.Exception.Message)"
        return
    }
    if ($null -eq $settings) { return }
    $hooks = $settings.hooks
    if ($null -eq $hooks -or $hooks -isnot [System.Management.Automation.PSCustomObject]) {
        Write-Info 'Claude 配置中没有 hooks 对象，跳过。'
        return
    }

    $changed = $false
    foreach ($eventName in @('Stop', 'Notification')) {
        $eventValue = $hooks.$eventName
        if ($null -eq $eventValue) { continue }

        $entries = @($eventValue)
        $newEntries = @()
        foreach ($entry in $entries) {
            if ($null -eq $entry -or -not $entry.PSObject.Properties['hooks']) {
                $newEntries += $entry
                continue
            }

            $subHooks = @($entry.hooks)
            $ours = @($subHooks | Where-Object { $_.command -and $_.command -like '*ai-notify.ps1*' })
            if ($ours.Count -eq 0) {
                $newEntries += $entry
                continue
            }

            $changed = $true
            $keep = @($subHooks | Where-Object { -not ($_.command -and $_.command -like '*ai-notify.ps1*') })
            if ($keep.Count -gt 0) {
                $entry.hooks = $keep
                $newEntries += $entry
            }
        }

        if ($newEntries.Count -ne $entries.Count) { $changed = $true }
        $hooks.$eventName = $newEntries
    }

    if ($changed) {
        $bak = Backup-File $ClaudeSettings
        if ($bak) { Write-Info "已备份 Claude 配置：$bak" }
        $json = $settings | ConvertTo-Json -Depth 100
        Write-Utf8NoBom $ClaudeSettings $json
        Write-Ok '已移除 Claude Code 中的 ai-notify 钩子。'
    } else {
        Write-Info 'Claude Code 中未发现需要移除的 ai-notify 钩子。'
    }
}

function Uninstall-CodexNotify {
    if (-not (Test-Path -LiteralPath $CodexConfig)) {
        Write-Info '未找到 Codex config.toml，跳过 Codex 卸载。'
        return
    }
    try {
        $content = Get-Content -LiteralPath $CodexConfig -Raw -ErrorAction Stop
    } catch {
        Write-Warn "读取 Codex config.toml 失败，跳过 Codex 卸载：$($_.Exception.Message)"
        return
    }
    if ($null -eq $content) { $content = '' }

    $lines = @($content -split "`r?`n")
    $filtered = @($lines | Where-Object {
        -not ($_ -match '^\s*notify\s*=' -and $_ -like '*ai-notify.ps1*')
    })

    if ($filtered.Count -eq $lines.Count) {
        Write-Info 'Codex 中未发现 ai-notify 通知配置。'
        return
    }

    $bak = Backup-File $CodexConfig
    if ($bak) { Write-Info "已备份 Codex 配置：$bak" }
    $newContent = ($filtered -join "`r`n")
    Write-Utf8NoBom $CodexConfig $newContent
    Write-Ok '已移除 Codex 中的 ai-notify 通知配置。'
}

function Send-TestNotification {
    if (-not (Test-Path -LiteralPath $AiNotify)) {
        Write-Warn '未找到 ai-notify.ps1，无法发送测试通知。'
        return
    }

    Write-Info '正在发送测试通知，验证 OPPO NAS 连通性...'
    $testMessage = "AI 助手通知安装完成测试 $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')"
    $payload = @{
        hook_event_name = 'Notification'
        source = 'install_test'
        message = $testMessage
        timestamp = (Get-Date).ToString('s')
    } | ConvertTo-Json -Compress

    $output = ''
    $code = $null
    $success = $false
    try {
        $output = $payload | & $PowerShellExe -NoProfile -ExecutionPolicy Bypass -File $AiNotify -Source install_test -ReadStdinJson 2>&1
        $code = $LASTEXITCODE
        if ($code -eq 0) { $success = $true }
    } catch {
        $code = -1
        $output = $_.Exception.Message
    }

    if ($success) {
        Write-Ok '测试通知发送成功，OPPO NAS 链路连通正常。'
    } else {
        Write-Err "测试通知发送失败（退出码：$code）。请检查 OPPO NAS 地址与 ai-notify.ps1 配置。"
        if ($output) {
            Write-Host '--- ai-notify 输出 ---' -ForegroundColor DarkGray
            Write-Host (($output | Out-String).Trim()) -ForegroundColor DarkGray
        }
    }
}

function Uninstall-All {
    Write-Info '开始卸载 AI 通知集成...'
    Remove-AutoStart
    Stop-Watcher
    Uninstall-ClaudeHooks
    Uninstall-CodexNotify
    Write-Ok '卸载完成。原有配置备份保留，可手动还原。'
}

if ($Uninstall) {
    Uninstall-All
    exit 0
}

Write-Info '开始配置本机四大 AI 助手通知接入...'
if (-not (Test-Path -LiteralPath $AiNotify)) {
    Write-Err "未找到 $AiNotify，请确认脚本与 ai-notify.ps1 位于同一目录。"
    exit 1
}

Install-ClaudeHooks
Install-CodexNotify

if ($NoWatcher) {
    Write-Info '已跳过启动 AiWatcher（-NoWatcher）。'
} else {
    Start-WatcherHidden
}

if (Test-Path -LiteralPath $AiWatcher) {
    $runKey = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Run'
    $runName = 'AiWatcher'
    $existingRun = $null
    if (Test-Path -LiteralPath $runKey) {
        $props = Get-ItemProperty -Path $runKey -ErrorAction SilentlyContinue
        if ($props -and $props.PSObject.Properties[$runName]) {
            $existingRun = $props.$runName
        }
    }

    if ($existingRun -and $existingRun -like '*ai-watcher.ps1*') {
        Write-Info '检测到 AiWatcher 已注册登录自启，幂等跳过。'
    } elseif ($NoAutoStart) {
        Write-Info '已跳过注册登录自启（-NoAutoStart）。'
    } elseif ($AutoStart -or (Ask-YesNo '是否注册当前用户登录自启 AiWatcher？')) {
        try { Register-AutoStart } catch { Write-Warn "注册登录自启失败：$($_.Exception.Message)" }
    } else {
        Write-Info '未注册登录自启；可稍后带 -AutoStart 重新运行。'
    }
} else {
    Write-Warn '未找到 ai-watcher.ps1，跳过登录自启注册。'
}

Send-TestNotification
Write-Ok '全部配置流程结束。'
