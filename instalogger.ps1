<#
InstaLogger Windows Controller & Terminal Companion
#>

param (
    [Parameter(Position=0)]
    [string]$Command = "help",
    [Parameter(ValueFromRemainingArguments=$true)]
    [string[]]$RestArgs
)

$ErrorActionPreference = "Stop"
$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $ScriptDir

$PidFile = Join-Path $ScriptDir "run\instalogger.pid"
$LogFile = Join-Path $ScriptDir "logs\instalogger.log"
$ErrLogFile = Join-Path $ScriptDir "logs\instalogger.err.log"
$JsonlLogFile = Join-Path $ScriptDir "logs\dev_logs.jsonl"
$BinRelease = Join-Path $ScriptDir "backend\target\release\instalogger_backend.exe"
$BinDebug = Join-Path $ScriptDir "backend\target\debug\instalogger_backend.exe"
$ApiBase = if ($env:INSTALOGGER_API) { $env:INSTALOGGER_API.TrimEnd('/') } else { "http://127.0.0.1:3000/api" }

New-Item -ItemType Directory -Force -Path (Join-Path $ScriptDir "data") | Out-Null
New-Item -ItemType Directory -Force -Path (Join-Path $ScriptDir "archives") | Out-Null
New-Item -ItemType Directory -Force -Path (Join-Path $ScriptDir "sessions") | Out-Null
New-Item -ItemType Directory -Force -Path (Join-Path $ScriptDir "logs") | Out-Null
New-Item -ItemType Directory -Force -Path (Join-Path $ScriptDir "run") | Out-Null

function Get-InstaBinary {
    if (Test-Path $BinRelease) { return $BinRelease }
    if (Test-Path $BinDebug) { return $BinDebug }
    return $null
}

$script:AuthToken = $env:INSTALOGGER_TOKEN

function Invoke-InstaApi {
    param(
        [string]$Method,
        [string]$Path,
        [object]$Body = $null,
        [int]$TimeoutSec = 60
    )
    if (-not $script:AuthToken -and $env:INSTALOGGER_PIN) {
        try {
            $unlock = Invoke-RestMethod -Method Post -Uri "$ApiBase/auth/unlock" -ContentType "application/json" -Body (@{ pin = $env:INSTALOGGER_PIN } | ConvertTo-Json) -TimeoutSec 10
            if ($unlock.token) { $script:AuthToken = $unlock.token }
        } catch {}
    }

    $headers = @{ "Accept" = "application/json" }
    if ($script:AuthToken) { $headers["x-auth-token"] = $script:AuthToken }

    $params = @{
        Method = $Method
        Uri = "$ApiBase$Path"
        Headers = $headers
        TimeoutSec = $TimeoutSec
    }
    if ($null -ne $Body) {
        $params["ContentType"] = "application/json"
        $params["Body"] = ($Body | ConvertTo-Json -Depth 8)
    }
    return Invoke-RestMethod @params
}

function Resolve-TargetId([string]$Key) {
    $clean = $Key.TrimStart('@').ToLower()
    $res = Invoke-InstaApi -Method Get -Path "/targets"
    foreach ($t in $res.targets) {
        if ($t.id -eq $Key -or $t.username.ToLower() -eq $clean) {
            return $t.id
        }
    }
    return $Key
}

function Start-InstaLogger {
    Write-Host "[*] Checking InstaLogger daemon status..." -ForegroundColor Cyan
    if (Test-Path $PidFile) {
        $existingPid = Get-Content $PidFile -ErrorAction SilentlyContinue
        if ($existingPid -and (Get-Process -Id $existingPid -ErrorAction SilentlyContinue)) {
            Write-Host "[!] InstaLogger is already running (PID: $existingPid)." -ForegroundColor Yellow
            return
        } else {
            Remove-Item $PidFile -Force -ErrorAction SilentlyContinue
        }
    }

    $bin = Get-InstaBinary
    $mainRs = Join-Path $ScriptDir "backend\src\main.rs"
    $needsBuild = (-not $bin) -or ((Test-Path $mainRs) -and ((Get-Item $mainRs).LastWriteTime -gt (Get-Item $bin).LastWriteTime))
    if ($needsBuild) {
        Write-Host "[!] Compiling Rust backend..." -ForegroundColor Yellow
        Push-Location (Join-Path $ScriptDir "backend")
        cargo build --release
        Pop-Location
        $bin = Get-InstaBinary
    }

    Write-Host "[+] Starting InstaLogger daemon in background..." -ForegroundColor Green
    # Use separate files for stdout and stderr to avoid Windows Start-Process same-file sharing violation
    $process = Start-Process -FilePath $bin -WorkingDirectory $ScriptDir -RedirectStandardOutput $LogFile -RedirectStandardError $ErrLogFile -PassThru
    $process.Id | Out-File -FilePath $PidFile -Encoding ascii

    $ready = $false
    for ($i = 0; $i -lt 20; $i++) {
        if ($process.HasExited) {
            Write-Host "[-] Daemon exited prematurely! Recent error log:" -ForegroundColor Red
            if (Test-Path $ErrLogFile) { Get-Content $ErrLogFile -Tail 25 }
            Remove-Item $PidFile -Force -ErrorAction SilentlyContinue
            return
        }
        try {
            $null = Invoke-RestMethod -Uri "$ApiBase/health" -TimeoutSec 1
            $ready = $true
            break
        } catch {
            Start-Sleep -Milliseconds 500
        }
    }

    if ($ready) {
        Write-Host "[OK] InstaLogger is healthy (PID: $($process.Id))." -ForegroundColor Green
    } else {
        Write-Host "[OK] InstaLogger started (PID: $($process.Id)); API still warming up." -ForegroundColor Yellow
    }
    Write-Host "[*] Web dashboard: $($ApiBase -replace '/api$', '')" -ForegroundColor Cyan
    Write-Host "[*] Logs: $LogFile (stderr: $ErrLogFile)" -ForegroundColor Gray
}

function Stop-InstaLogger {
    Write-Host "[*] Stopping InstaLogger daemon..." -ForegroundColor Cyan
    if (-not (Test-Path $PidFile)) {
        Write-Host "[-] InstaLogger is not running." -ForegroundColor Yellow
        return
    }
    $targetPid = Get-Content $PidFile -ErrorAction SilentlyContinue
    if ($targetPid) {
        try {
            Stop-Process -Id $targetPid -Force -ErrorAction SilentlyContinue
            Write-Host "[OK] Process $targetPid stopped." -ForegroundColor Green
        } catch {}
    }
    Remove-Item $PidFile -Force -ErrorAction SilentlyContinue
}

function Get-InstaStatus {
    if (Test-Path $PidFile) {
        $p = Get-Content $PidFile -ErrorAction SilentlyContinue
        if ($p -and (Get-Process -Id $p -ErrorAction SilentlyContinue)) {
            Write-Host "[OK] InstaLogger is Running (PID: $p)" -ForegroundColor Green
            try {
                $health = Invoke-RestMethod -Uri "$ApiBase/health" -TimeoutSec 2
                Write-Host "[*] Health: $($health | ConvertTo-Json -Compress)" -ForegroundColor Gray
            } catch {
                Write-Host "[!] Web API starting or unreachable..." -ForegroundColor Yellow
            }
            return
        }
    }
    Write-Host "[-] InstaLogger is Stopped." -ForegroundColor Yellow
}

function Show-InstaLogs {
    $file = if ($RestArgs -contains "--err") { $ErrLogFile } elseif ($RestArgs -contains "--jsonl") { $JsonlLogFile } else { $LogFile }
    $noFollow = $RestArgs -contains "--no-follow"
    if (Test-Path $file) {
        if ($noFollow) {
            Get-Content $file -Tail 80
        } else {
            Get-Content $file -Tail 80 -Wait
        }
    } else {
        Write-Host "[-] Log file not found at $file" -ForegroundColor Yellow
    }
}

function Show-Usage {
    Write-Host @"
InstaLogger Windows Controller
  .\instalogger.ps1 start | stop | restart | status
  .\instalogger.ps1 logs [--no-follow] [--err] [--jsonl]
  .\instalogger.ps1 targets
  .\instalogger.ps1 add <username> [--turbo]
  .\instalogger.ps1 remove <id|username>
  .\instalogger.ps1 check <id|username>
  .\instalogger.ps1 sync <id|username>
  .\instalogger.ps1 followers <id|username> [--sync]
  .\instalogger.ps1 comments <id|username> <shortcode> [--sync] [--limit N]
  .\instalogger.ps1 dev-logs [--level D|I|W|E] [--set-limit N] [--clear]
  .\instalogger.ps1 storage [--clean-logs | --prune-orphans | --clean-comment-cache]
  .\instalogger.ps1 gateway [--set-key | --clear-key | --mode off|fallback|priority | --plan free|pro|ultra|mega | --url <https://...> | --reset-usage | --test]
  .\instalogger.ps1 settings | downloads | notifications | providers | doctor
"@ -ForegroundColor Cyan
}

switch ($Command.ToLower()) {
    "start"   { Start-InstaLogger }
    "stop"    { Stop-InstaLogger }
    "restart" { Stop-InstaLogger; Start-Sleep -Seconds 1; Start-InstaLogger }
    "status"  { Get-InstaStatus }
    "logs"    { Show-InstaLogs }
    "targets" {
        $res = Invoke-InstaApi -Method Get -Path "/targets"
        $res.targets | Select-Object id, username, status, is_private, followers_count, media_count, turbo_mode | Format-Table -AutoSize
    }
    "add" {
        if (-not $RestArgs -or $RestArgs.Count -lt 1) { Write-Host "Usage: .\instalogger.ps1 add <username> [--turbo]"; exit 1 }
        $turbo = $RestArgs -contains "--turbo"
        $res = Invoke-InstaApi -Method Post -Path "/targets" -Body @{ username = $RestArgs[0].TrimStart('@'); turbo_mode = $turbo }
        $res | ConvertTo-Json -Depth 6
    }
    "remove" {
        $tid = Resolve-TargetId $RestArgs[0]
        (Invoke-InstaApi -Method Delete -Path "/targets/$tid") | ConvertTo-Json -Depth 6
    }
    "check" {
        $tid = Resolve-TargetId $RestArgs[0]
        (Invoke-InstaApi -Method Post -Path "/targets/$tid/check-now") | ConvertTo-Json -Depth 6
    }
    "sync" {
        $tid = Resolve-TargetId $RestArgs[0]
        (Invoke-InstaApi -Method Post -Path "/targets/$tid/sync-media" -TimeoutSec 180) | ConvertTo-Json -Depth 6
    }
    "followers" {
        $tid = Resolve-TargetId $RestArgs[0]
        if ($RestArgs -contains "--sync") {
            (Invoke-InstaApi -Method Post -Path "/targets/$tid/sync-relationships" -TimeoutSec 180) | ConvertTo-Json -Depth 4
        }
        (Invoke-InstaApi -Method Get -Path "/targets/$tid/relationships") | ConvertTo-Json -Depth 4
    }
    "comments" {
        $tid = Resolve-TargetId $RestArgs[0]
        $sc = $RestArgs[1]
        if ($RestArgs -contains "--sync") {
            (Invoke-InstaApi -Method Post -Path "/targets/$tid/posts/$sc/comments/sync" -TimeoutSec 180) | ConvertTo-Json -Depth 6
        } else {
            (Invoke-InstaApi -Method Get -Path "/targets/$tid/posts/$sc/comments") | ConvertTo-Json -Depth 6
        }
    }
    "dev-logs" {
        if ($RestArgs -contains "--clear") {
            (Invoke-InstaApi -Method Delete -Path "/dev-logs") | ConvertTo-Json
        } elseif ($RestArgs -contains "--set-limit") {
            $idx = [Array]::IndexOf($RestArgs, "--set-limit")
            $lim = [int]$RestArgs[$idx + 1]
            (Invoke-InstaApi -Method Post -Path "/dev-logs/config" -Body @{ max_entries = $lim }) | ConvertTo-Json
        } else {
            $res = Invoke-InstaApi -Method Get -Path "/dev-logs"
            Write-Host "DevLogs: $($res.count) entries (limit=$($res.config.max_entries), min_level=$($res.config.min_level))" -ForegroundColor Cyan
            $res.logs | Select-Object -Last 60 | ForEach-Object { Write-Host "$($_.timestamp) [$($_.level)] [$($_.tag)] $($_.message)" }
        }
    }
    "storage" {
        if ($RestArgs -contains "--clean-logs") {
            (Invoke-InstaApi -Method Post -Path "/storage/cleanup" -Body @{ scope = "logs" }) | ConvertTo-Json
        } elseif ($RestArgs -contains "--prune-orphans") {
            (Invoke-InstaApi -Method Post -Path "/storage/cleanup" -Body @{ scope = "orphans" }) | ConvertTo-Json
        } elseif ($RestArgs -contains "--clean-comment-cache") {
            (Invoke-InstaApi -Method Post -Path "/storage/cleanup" -Body @{ scope = "comment_media_cache" }) | ConvertTo-Json
        } else {
            (Invoke-InstaApi -Method Get -Path "/storage") | ConvertTo-Json -Depth 6
        }
    }
    "gateway" {
        $payload = @{}
        if ($RestArgs -contains "--set-key") {
            $sec = Read-Host "Cloud API Gateway key" -AsSecureString
            $bstr = [System.Runtime.InteropServices.Marshal]::SecureStringToBSTR($sec)
            try {
                $plainKey = [System.Runtime.InteropServices.Marshal]::PtrToStringAuto($bstr).Trim()
            } finally {
                [System.Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr)
            }
            if ([string]::IsNullOrWhiteSpace($plainKey)) {
                Write-Host "[-] Empty API key provided." -ForegroundColor Red
                exit 1
            }
            $payload["api_key"] = $plainKey
        }
        if ($RestArgs -contains "--clear-key") { $payload["clear_api_key"] = $true }
        if ($RestArgs -contains "--mode") {
            $idx = [Array]::IndexOf($RestArgs, "--mode")
            if ($idx + 1 -lt $RestArgs.Count) { $payload["mode"] = $RestArgs[$idx + 1].ToLower() }
        }
        if ($RestArgs -contains "--plan") {
            $idx = [Array]::IndexOf($RestArgs, "--plan")
            if ($idx + 1 -lt $RestArgs.Count) { $payload["plan"] = $RestArgs[$idx + 1].ToLower() }
        }
        if ($RestArgs -contains "--url") {
            $idx = [Array]::IndexOf($RestArgs, "--url")
            if ($idx + 1 -lt $RestArgs.Count) { $payload["base_url"] = $RestArgs[$idx + 1] }
        }
        if ($RestArgs -contains "--reset-usage") { $payload["reset_usage"] = $true }

        $feats = @{}
        for ($i = 0; $i -lt $RestArgs.Count; $i++) {
            if (($RestArgs[$i] -eq "--enable" -or $RestArgs[$i] -eq "--disable") -and ($i + 1 -lt $RestArgs.Count)) {
                $scope = $RestArgs[$i + 1].ToLower()
                $feats[$scope] = ($RestArgs[$i] -eq "--enable")
            }
        }
        if ($feats.Count -gt 0) { $payload["features"] = $feats }

        if ($payload.Count -gt 0) {
            $upd = Invoke-InstaApi -Method Post -Path "/gateway" -Body $payload
            if (-not ($RestArgs -contains "--test")) {
                $upd.gateway | ConvertTo-Json -Depth 6
                break
            }
        }
        if ($RestArgs -contains "--test") {
            $probe = "instagram"
            if ($RestArgs -contains "--probe") {
                $idx = [Array]::IndexOf($RestArgs, "--probe")
                if ($idx + 1 -lt $RestArgs.Count) { $probe = $RestArgs[$idx + 1].TrimStart('@') }
            }
            $res = Invoke-InstaApi -Method Post -Path "/gateway/test" -Body @{ probe_username = $probe } -TimeoutSec 45
            $res | ConvertTo-Json -Depth 6
            break
        }
        (Invoke-InstaApi -Method Get -Path "/gateway").gateway | ConvertTo-Json -Depth 6
    }
    "settings"      { (Invoke-InstaApi -Method Get -Path "/settings") | ConvertTo-Json -Depth 6 }
    "downloads"     { (Invoke-InstaApi -Method Get -Path "/downloads") | ConvertTo-Json -Depth 6 }
    "notifications" { (Invoke-InstaApi -Method Get -Path "/notifications") | ConvertTo-Json -Depth 6 }
    "providers"     { (Invoke-InstaApi -Method Get -Path "/providers/health") | ConvertTo-Json -Depth 6 }
    "doctor" {
        Write-Host "InstaLogger Windows Diagnostics" -ForegroundColor Cyan
        Write-Host "Binary : $(Get-InstaBinary)"
        Write-Host "API    : $ApiBase"
        Get-InstaStatus
    }
    default { Show-Usage }
}
