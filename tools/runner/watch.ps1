# Gaming-PC runner watcher (runs as SYSTEM every minute via register-watch.ps1; checks twice per run).
# The PC is Ryan's: the runner gives way whenever he plays or the homeserver needs the memory.
#
# Pause when ANY of:
#   - repo variable RUNNER_PAUSE = 1 (set by the laptop while someone is on the game server)
#   - a game / RuneLite process runs on this PC ($GameProcesses)
#   - free RAM < $MinFreeMB
# Paused + runner idle  -> stop the runner service (offline: the pick job routes to GitHub).
# Paused + runner busy  -> stop the service, cancel that run, then rerun ALL its jobs (a "failed
#                          jobs" rerun would reuse the pick job's output and land here again); the
#                          fresh pick sees the runner offline and uses GitHub.
# Clear for $ClearMinutes -> start the service again.
# Always: runner-owned processes (user ghrunner) run at BelowNormal priority.
#
# The token (fine-grained PAT, this repo only: Actions read/write, Administration read, Variables
# read) is read from $TokenFile, which only SYSTEM and ghrunner can read. It is never logged.
param(
    [string]$Repo = 'theryanct/rsmod',
    [string]$RunnerName = 'rsmod-pc',
    [string]$RunnerUser = 'ghrunner',
    [string]$Root = 'D:\gh-runner',
    [int]$MinFreeMB = 2048,
    [int]$ClearMinutes = 10,
    [string[]]$GameProcesses = @('RuneLite', 'JagexLauncher', 'osclient', 'steam', 'EpicGamesLauncher')
)
$ErrorActionPreference = 'Stop'
$TokenFile = Join-Path $Root 'watch.token'
$StateFile = Join-Path $Root 'watch.state.json'
$LogFile = Join-Path $Root 'watch.log'

function Write-Log([string]$msg) {
    $line = '{0:yyyy-MM-dd HH:mm:ss} {1}' -f (Get-Date), $msg
    Add-Content -Path $LogFile -Value $line -Encoding utf8
    if ((Get-Item $LogFile).Length -gt 1MB) {
        Get-Content $LogFile -Tail 2000 | Set-Content "$LogFile.tmp" -Encoding utf8
        Move-Item "$LogFile.tmp" $LogFile -Force
    }
}

function Invoke-Gh([string]$method, [string]$path) {
    $token = (Get-Content $TokenFile -Raw).Trim()
    $headers = @{ Authorization = "Bearer $token"; Accept = 'application/vnd.github+json'; 'X-GitHub-Api-Version' = '2022-11-28' }
    Invoke-RestMethod -Method $method -Uri "https://api.github.com$path" -Headers $headers -TimeoutSec 20
}

function Get-RunnerService {
    Get-Service | Where-Object { $_.Name -like "actions.runner.*.$RunnerName" } | Select-Object -First 1
}

function Get-PauseReasons {
    $reasons = @()
    try {
        $v = Invoke-Gh GET "/repos/$Repo/actions/variables/RUNNER_PAUSE"
        if ($v.value -eq '1') { $reasons += 'RUNNER_PAUSE=1 (game server in use)' }
    } catch {
        # Unknown = paused: never compete with a player because the API was unreachable.
        $reasons += "RUNNER_PAUSE unreadable ($($_.Exception.Message))"
    }
    $games = Get-Process -Name $GameProcesses -ErrorAction SilentlyContinue
    if ($games) { $reasons += 'game running: ' + (($games.ProcessName | Sort-Object -Unique) -join ',') }
    $freeMB = [int]((Get-CimInstance Win32_OperatingSystem).FreePhysicalMemory / 1024)
    if ($freeMB -lt $MinFreeMB) { $reasons += "free RAM $freeMB MB < $MinFreeMB" }
    return , $reasons
}

function Set-RunnerPriority {
    $procs = Get-CimInstance Win32_Process | Where-Object {
        $_.Name -match '^(Runner\.(Worker|Listener)|java|javaw|gradle.*|bash|python.*)\.exe$'
    }
    foreach ($p in $procs) {
        $owner = Invoke-CimMethod -InputObject $p -MethodName GetOwner -ErrorAction SilentlyContinue
        if ($owner.User -ne $RunnerUser) { continue } # never touch Ryan's own java (RuneLite) etc.
        try {
            $gp = Get-Process -Id $p.ProcessId -ErrorAction Stop
            if ($gp.PriorityClass -ne 'BelowNormal' -and $gp.PriorityClass -ne 'Idle') { $gp.PriorityClass = 'BelowNormal' }
        } catch { }
    }
}

function Yield-Busy($svc) {
    # The run this runner is working on.
    $runs = Invoke-Gh GET "/repos/$Repo/actions/runs?status=in_progress&per_page=50"
    $target = $null
    foreach ($run in $runs.workflow_runs) {
        $jobs = Invoke-Gh GET "/repos/$Repo/actions/runs/$($run.id)/jobs?filter=latest&per_page=100"
        if ($jobs.jobs | Where-Object { $_.runner_name -eq $RunnerName -and $_.status -eq 'in_progress' }) { $target = $run; break }
    }
    # Offline first, so the fresh pick job of the rerun cannot choose this runner.
    Stop-Service $svc.Name -Force
    Write-Log "stopped runner service (busy)"
    if ($null -eq $target) { Write-Log 'busy but no in-progress run found; service stopped only'; return }
    Invoke-Gh POST "/repos/$Repo/actions/runs/$($target.id)/cancel" | Out-Null
    Write-Log "cancelled run $($target.id) ($($target.name) $($target.head_branch))"
    for ($i = 0; $i -lt 40; $i++) {
        Start-Sleep -Seconds 5
        if ((Invoke-Gh GET "/repos/$Repo/actions/runs/$($target.id)").status -eq 'completed') { break }
    }
    # ALL jobs: the pick job must run again and see the runner offline.
    Invoke-Gh POST "/repos/$Repo/actions/runs/$($target.id)/rerun" | Out-Null
    Write-Log "rerun (all jobs) of run $($target.id) requested -> GitHub-hosted"
}

function Step {
    $state = @{ lastPause = (Get-Date).ToString('o') }
    if (Test-Path $StateFile) { $state = Get-Content $StateFile -Raw | ConvertFrom-Json }
    $svc = Get-RunnerService
    if ($null -eq $svc) { Write-Log 'no runner service found'; return }
    Set-RunnerPriority
    $reasons = Get-PauseReasons
    if ($reasons.Count -gt 0) {
        $state = @{ lastPause = (Get-Date).ToString('o') }
        if ($svc.Status -eq 'Running') {
            $busy = $false
            try {
                $runners = Invoke-Gh GET "/repos/$Repo/actions/runners"
                $me = $runners.runners | Where-Object { $_.name -eq $RunnerName }
                $busy = [bool]$me.busy
            } catch { $busy = $false }
            Write-Log ("pause: " + ($reasons -join '; ') + " (busy=$busy)")
            if ($busy) { Yield-Busy $svc } else { Stop-Service $svc.Name -Force; Write-Log 'stopped runner service (idle)' }
        }
    } elseif ($svc.Status -ne 'Running') {
        $since = ((Get-Date) - [datetime]$state.lastPause).TotalMinutes
        if ($since -ge $ClearMinutes) {
            Start-Service $svc.Name
            Write-Log ("resumed runner service after {0:N0} min clear" -f $since)
        }
    }
    $state | ConvertTo-Json | Set-Content $StateFile -Encoding utf8
}

try { Step } catch { Write-Log "error: $($_.Exception.Message)" }
Start-Sleep -Seconds 30
try { Step } catch { Write-Log "error: $($_.Exception.Message)" }
