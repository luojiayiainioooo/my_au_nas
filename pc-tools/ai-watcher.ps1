param(
    [int]$PollSeconds = 3,
    [switch]$Once
)

$ErrorActionPreference = 'SilentlyContinue'
$ProgressPreference = 'SilentlyContinue'

function Test-ProcessAlive {
    param([int]$ProcessId)
    try {
        Get-Process -Id $ProcessId -ErrorAction Stop | Out-Null
        return $true
    } catch {
        return $false
    }
}

$myPid = $PID
$tempDir = $env:TEMP
if (-not $tempDir) { $tempDir = [System.IO.Path]::GetTempPath() }
$lockFile = Join-Path $tempDir 'my_au_nas_ai_watcher.pid'
$ownLock = $false

if (Test-Path -LiteralPath $lockFile) {
    try {
        $oldText = [System.IO.File]::ReadAllText($lockFile).Trim()
        if ($oldText) {
            $oldPid = [int]$oldText
            if ($oldPid -ne $myPid -and (Test-ProcessAlive -ProcessId $oldPid)) {
                exit 0
            }
        }
    } catch {}
}

try {
    [System.IO.File]::WriteAllText($lockFile, [string]$myPid, [System.Text.Encoding]::ASCII)
    $ownLock = $true
} catch {
    exit 0
}

$script:LastReported = @{}

$scriptDir = $PSScriptRoot
if (-not $scriptDir) {
    try { $scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path } catch {}
}
$script:NotifyPath = Join-Path $scriptDir 'ai-notify.ps1'

$approvalPattern = 'ask_question|permission|RequestFeedback|approval|requires?_?approval|waiting[_ ]?for[_ ]?user|confirm|approve|input_required|user_input'
$dshPendingPattern = 'confirm|approval|approve|permission|ask_question|RequestFeedback|waiting|pending|input_required|user_input|requires?_?action'
$completedPattern = '"stop_reason"\s*:\s*"end_turn"|"finish_reason"\s*:\s*"stop"|"done"\s*:\s*true|"completed"\s*:\s*true|"type"\s*:\s*"result"|"status"\s*:\s*"completed"|"status"\s*:\s*"done"|"is_final"\s*:\s*true|"final"\s*:\s*true|"role"\s*:\s*"assistant"|"type"\s*:\s*"assistant"|"success"\s*:\s*true'

function Read-Tail {
    param(
        [string]$Path,
        [int]$MaxBytes = 4096
    )
    try {
        $fs = [System.IO.File]::Open($Path, [System.IO.FileMode]::Open, [System.IO.FileAccess]::Read, [System.IO.FileShare]::ReadWrite)
        try {
            $length = $fs.Length
            if ($length -le 0) { return '' }
            $start = [Math]::Max(0, $length - $MaxBytes)
            [void]$fs.Seek($start, [System.IO.SeekOrigin]::Begin)
            $count = [int]($length - $start)
            $buffer = New-Object byte[] $count
            $read = $fs.Read($buffer, 0, $count)
            return [System.Text.Encoding]::UTF8.GetString($buffer, 0, $read)
        } finally {
            $fs.Dispose()
        }
    } catch {
        return ''
    }
}

function Get-FileSignature {
    param($File)
    return ('{0}|{1}' -f $File.LastWriteTimeUtc.Ticks, $File.Length)
}

function Test-ShouldReport {
    param(
        [string]$Key,
        [string]$Signature
    )
    if ($script:LastReported.ContainsKey($Key) -and $script:LastReported[$Key] -eq $Signature) {
        return $false
    }
    if ($script:LastReported.Count -gt 4096) {
        $script:LastReported.Clear()
    }
    $script:LastReported[$Key] = $Signature
    return $true
}

function Send-Notify {
    param(
        [string]$Source,
        [string]$Kind,
        [string]$Path
    )
    if (-not (Test-Path -LiteralPath $script:NotifyPath)) { return }
    try {
        & $script:NotifyPath -Source $Source -Kind $Kind -ErrorAction SilentlyContinue | Out-Null
    } catch {}
}

function Test-DshFile {
    param($File)
    try {
        $ext = $File.Extension
        if ($ext -in @('.log', '.jsonl', '.json', '.state', '.txt', '.status', '.out', '.err')) {
            return $true
        }
        if ($File.Name -match '^(log|state|status|session|transcript|activity|event)') {
            return $true
        }
    } catch {}
    return $false
}

function Invoke-Scan {
    $nowUtc = [DateTime]::UtcNow
    $recentCutoff = $nowUtc.AddMinutes(-2)
    $completedDelaySeconds = 4

    $antigravityBrain = Join-Path $env:USERPROFILE '.gemini\antigravity\brain'
    if (Test-Path -LiteralPath $antigravityBrain) {
        try {
            $agPattern = Join-Path $antigravityBrain '*\.system_generated\logs\transcript.jsonl'
            $agFiles = Get-ChildItem -Path $agPattern -File -ErrorAction SilentlyContinue
            foreach ($file in $agFiles) {
                try {
                    if ($file.LastWriteTimeUtc -lt $recentCutoff) { continue }
                    $sig = Get-FileSignature -File $file
                    $tail = Read-Tail -Path $file.FullName -MaxBytes 4096
                    if (-not $tail) { continue }

                    if ($tail -match $approvalPattern) {
                        $key = "antigravity|approval|$($file.FullName)"
                        if (Test-ShouldReport -Key $key -Signature $sig) {
                            Send-Notify -Source 'antigravity' -Kind 'approval' -Path $file.FullName
                        }
                        continue
                    }

                    $idleSeconds = ($nowUtc - $file.LastWriteTimeUtc).TotalSeconds
                    if ($idleSeconds -gt $completedDelaySeconds -and ($tail -match $completedPattern)) {
                        $key = "antigravity|completed|$($file.FullName)"
                        if (Test-ShouldReport -Key $key -Signature $sig) {
                            Send-Notify -Source 'antigravity' -Kind 'completed' -Path $file.FullName
                        }
                    }
                } catch {}
            }
        } catch {}
    }

    $dshRoot = Join-Path $env:USERPROFILE '.dsh'
    if (Test-Path -LiteralPath $dshRoot) {
        try {
            $dshFiles = Get-ChildItem -Path $dshRoot -Recurse -File -ErrorAction SilentlyContinue
            foreach ($file in $dshFiles) {
                try {
                    if ($file.LastWriteTimeUtc -lt $recentCutoff) { continue }
                    if (-not (Test-DshFile -File $file)) { continue }

                    $sig = Get-FileSignature -File $file
                    $tail = Read-Tail -Path $file.FullName -MaxBytes 4096
                    if (-not $tail) { continue }

                    if ($tail -match $dshPendingPattern) {
                        $key = "dsh|approval|$($file.FullName)"
                        if (Test-ShouldReport -Key $key -Signature $sig) {
                            Send-Notify -Source 'dsh' -Kind 'approval' -Path $file.FullName
                        }
                        continue
                    }

                    $idleSeconds = ($nowUtc - $file.LastWriteTimeUtc).TotalSeconds
                    if ($idleSeconds -gt $completedDelaySeconds -and ($tail -match $completedPattern)) {
                        $key = "dsh|completed|$($file.FullName)"
                        if (Test-ShouldReport -Key $key -Signature $sig) {
                            Send-Notify -Source 'dsh' -Kind 'completed' -Path $file.FullName
                        }
                    }
                } catch {}
            }
        } catch {}
    }
}

try {
    $poll = $PollSeconds
    if ($poll -lt 1) { $poll = 1 }

    do {
        Invoke-Scan
        if ($Once) { break }
        Start-Sleep -Seconds $poll
    } while ($true)
} finally {
    if ($ownLock) {
        try {
            $currentLock = [System.IO.File]::ReadAllText($lockFile).Trim()
            if ($currentLock -eq [string]$myPid) {
                Remove-Item -LiteralPath $lockFile -Force -ErrorAction SilentlyContinue
            }
        } catch {}
    }
}
