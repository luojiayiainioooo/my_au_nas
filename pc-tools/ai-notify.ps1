param(
    [string]$Source = 'custom',
    [string]$Kind = 'completed',
    [string]$Title = '',
    [string]$Summary = '',
    [string]$Detail = '',
    [string]$Project = '',
    [string]$DedupeKey = '',
    [switch]$ReadStdinJson
)

function Get-JsonProp {
    param(
        $Object,
        [string[]]$Names
    )

    if ($null -eq $Object) { return $null }

    foreach ($name in $Names) {
        $prop = $Object.PSObject.Properties[$name]
        if ($null -ne $prop) {
            $value = $prop.Value
            if ($null -ne $value -and -not [string]::IsNullOrWhiteSpace([string]$value)) {
                return $value
            }
        }
    }

    return $null
}

$parsed = $null
$isRedirected = $false
try { $isRedirected = [Console]::IsInputRedirected } catch { }

if ($ReadStdinJson -or ($isRedirected -and [string]::IsNullOrWhiteSpace($Title))) {
    try {
        $stdinText = [Console]::In.ReadToEnd()
        if (-not [string]::IsNullOrWhiteSpace($stdinText)) {
            $parsed = $stdinText | ConvertFrom-Json -ErrorAction Stop
        }
    } catch {
        $parsed = $null
    }
}

if ($null -ne $parsed) {
    $explicitKind = [string](Get-JsonProp -Object $parsed -Names @('kind'))
    if ($explicitKind -match 'approval|approve|pending|waiting|permission|confirm') {
        $Kind = 'approval'
    } elseif ($explicitKind -match 'completed|complete|done|success|stop') {
        $Kind = 'completed'
    } else {
        $eventValue = [string](Get-JsonProp -Object $parsed -Names @(
            'hook_event_name',
            'hookEventName',
            'event_name',
            'eventName',
            'event',
            'type',
            'action',
            'notification_type',
            'status'
        ))

        if ($eventValue -match 'approval|approve|permission|confirm|waiting|wait|prompt|ask|notification|idle') {
            $Kind = 'approval'
        } elseif ($eventValue -match 'stop|sessionend|session_end|completed|complete|done|success|agent-turn-complete|turn-complete|task-complete') {
            $Kind = 'completed'
        }
    }

    $requiresApproval = Get-JsonProp -Object $parsed -Names @('requires_approval', 'requiresApproval', 'needs_approval', 'needsApproval')
    if ($requiresApproval -eq $true -or ([string]$requiresApproval -match '^(true|yes|1)$')) {
        $Kind = 'approval'
    }

    $jsonTitle = [string](Get-JsonProp -Object $parsed -Names @('title', 'notification_title', 'subject'))
    $jsonSummary = [string](Get-JsonProp -Object $parsed -Names @(
        'summary',
        'message',
        'notification',
        'text',
        'last_assistant_message',
        'last-assistant-message',
        'lastAssistantMessage'
    ))
    $jsonDetail = [string](Get-JsonProp -Object $parsed -Names @('detail', 'body', 'content', 'transcript_path', 'transcriptPath'))
    $jsonProject = [string](Get-JsonProp -Object $parsed -Names @(
        'project',
        'project_path',
        'projectPath',
        'cwd',
        'working_directory',
        'workingDirectory'
    ))
    $jsonDedupe = [string](Get-JsonProp -Object $parsed -Names @('dedupe_key', 'dedupeKey', 'id', 'session_id', 'sessionId'))

    if ([string]::IsNullOrWhiteSpace($Summary)) { $Summary = $jsonSummary }
    if ([string]::IsNullOrWhiteSpace($Detail)) { $Detail = $jsonDetail }
    if ([string]::IsNullOrWhiteSpace($Project)) { $Project = $jsonProject }
    if ([string]::IsNullOrWhiteSpace($DedupeKey)) { $DedupeKey = $jsonDedupe }

    if ([string]::IsNullOrWhiteSpace($Title)) {
        if (-not [string]::IsNullOrWhiteSpace($jsonTitle)) {
            $Title = $jsonTitle
        } elseif (-not [string]::IsNullOrWhiteSpace($Summary)) {
            $firstLine = ($Summary -split "`r`n|`n|`r")[0].Trim()
            if ($firstLine.Length -gt 80) {
                $Title = $firstLine.Substring(0, 80) + '...'
            } else {
                $Title = $firstLine
            }
        }
    }
}

if ([string]::IsNullOrWhiteSpace($Title)) {
    $Title = "$Source $Kind"
}

$scriptDir = $PSScriptRoot
if ([string]::IsNullOrWhiteSpace($scriptDir)) {
    $scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
}
$rootDir = Split-Path -Parent $scriptDir
$credPath = Join-Path $rootDir '.local\credentials.txt'

$cred = @{}
if (Test-Path -LiteralPath $credPath) {
    try {
        foreach ($line in (Get-Content -LiteralPath $credPath -Encoding UTF8 -ErrorAction SilentlyContinue)) {
            $trimmed = $line.Trim()
            if ([string]::IsNullOrWhiteSpace($trimmed) -or $trimmed.StartsWith('#')) { continue }

            $eq = $trimmed.IndexOf('=')
            if ($eq -lt 1) { continue }

            $key = $trimmed.Substring(0, $eq).Trim()
            $value = $trimmed.Substring($eq + 1).Trim()

            if (($value.StartsWith('"') -and $value.EndsWith('"')) -or ($value.StartsWith("'") -and $value.EndsWith("'"))) {
                if ($value.Length -ge 2) {
                    $value = $value.Substring(1, $value.Length - 2)
                }
            }

            if (-not [string]::IsNullOrWhiteSpace($key)) {
                $cred[$key] = $value
            }
        }
    } catch { }
}

$hostName = $env:MY_AU_NAS_HOST
if ([string]::IsNullOrWhiteSpace($hostName)) { $hostName = [string]$cred['OPPO_LAN_IP'] }

$portText = $env:MY_AU_NAS_PORT
if ([string]::IsNullOrWhiteSpace($portText)) { $portText = [string]$cred['HUB_PORT'] }
if ([string]::IsNullOrWhiteSpace($portText)) { $portText = '5245' }

$token = $env:MY_AU_NAS_TOKEN
if ([string]::IsNullOrWhiteSpace($token)) { $token = [string]$cred['HUB_API_TOKEN'] }

if ([string]::IsNullOrWhiteSpace($hostName) -or [string]::IsNullOrWhiteSpace($token)) {
    exit 0
}

$hostName = $hostName.Trim()
if ($hostName -match '^https?://') {
    $hostName = $hostName -replace '^https?://', ''
}
$hostName = $hostName.TrimEnd('/')

$port = 5245
try {
    $parsedPort = 0
    if ([int]::TryParse($portText.Trim(), [ref]$parsedPort) -and $parsedPort -gt 0 -and $parsedPort -le 65535) {
        $port = $parsedPort
    }
} catch { }

$payload = [ordered]@{
    source     = $Source
    kind       = $Kind
    title      = $Title
    summary    = $Summary
    detail     = $Detail
    project    = $Project
    dedupe_key = $DedupeKey
    timestamp  = (Get-Date).ToUniversalTime().ToString('o')
}

try {
    $jsonBody = $payload | ConvertTo-Json -Compress -Depth 5
} catch {
    exit 0
}

$uri = "http://${hostName}:${port}/api/ai/notify"
$bytes = [System.Text.Encoding]::UTF8.GetBytes($jsonBody)

$req = $null
$stream = $null
$resp = $null

try {
    $req = [System.Net.HttpWebRequest]::Create($uri)
    $req.Method = 'POST'
    $req.ContentType = 'application/json; charset=utf-8'
    $req.Headers.Add('X-Hub-Token', $token)
    $req.Timeout = 2000
    $req.ReadWriteTimeout = 2000
    $req.ContentLength = $bytes.Length

    $stream = $req.GetRequestStream()
    $stream.Write($bytes, 0, $bytes.Length)
    $stream.Dispose()
    $stream = $null

    $resp = $req.GetResponse()
} catch {
} finally {
    if ($null -ne $stream) {
        try { $stream.Dispose() } catch { }
    }
    if ($null -ne $resp) {
        try { $resp.Dispose() } catch { }
    }
}

exit 0