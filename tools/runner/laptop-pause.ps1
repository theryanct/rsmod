# LAPTOP side (where the game server runs). Every 30 s: RUNNER_PAUSE=1 while anyone is connected to
# the game server (43594 ESTABLISHED) or the server is restarting; back to 0 after $ClearMinutes clear.
# Uses the laptop's own `gh` login; writes the variable only when the value changes.
# Register: powershell -File tools\runner\laptop-pause.ps1 -Register
param(
    [string]$Repo = 'theryanct/rsmod',
    [int]$ClearMinutes = 10,
    [switch]$Register
)
$ErrorActionPreference = 'Stop'
$StateFile = Join-Path $env:USERPROFILE 'code\rsmod-runner-pause.json'

if ($Register) {
    $self = $MyInvocation.MyCommand.Path
    $action = New-ScheduledTaskAction -Execute 'powershell.exe' -Argument "-NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File `"$self`""
    $trigger = New-ScheduledTaskTrigger -Once -At (Get-Date).AddMinutes(1) -RepetitionInterval (New-TimeSpan -Minutes 1)
    $settings = New-ScheduledTaskSettingsSet -MultipleInstances IgnoreNew -ExecutionTimeLimit (New-TimeSpan -Minutes 3) -StartWhenAvailable
    Register-ScheduledTask -TaskName 'rsmod-runner-pause' -Action $action -Trigger $trigger -Settings $settings -Force | Out-Null
    Write-Output 'registered rsmod-runner-pause (every minute, as you)'
    return
}

function Test-Busy {
    $est = Get-NetTCPConnection -LocalPort 43594 -State Established -ErrorAction SilentlyContinue
    if ($est) { return $true }
    # A deploy/restart in progress (deploy-from-ci.sh countdown / stop request files).
    foreach ($f in @('rsmod-server.update', 'rsmod-server.stop')) {
        if (Test-Path (Join-Path $env:USERPROFILE "code\$f")) { return $true }
    }
    return $false
}

function Step {
    $state = [pscustomobject]@{ value = ''; lastBusy = (Get-Date).AddYears(-1).ToString('o') }
    if (Test-Path $StateFile) { $state = Get-Content $StateFile -Raw | ConvertFrom-Json }
    $want = $state.value
    if (Test-Busy) {
        $state.lastBusy = (Get-Date).ToString('o'); $want = '1'
    } elseif (((Get-Date) - [datetime]$state.lastBusy).TotalMinutes -ge $ClearMinutes) {
        $want = '0'
    }
    if ($want -ne $state.value) {
        gh variable set RUNNER_PAUSE --body $want -R $Repo | Out-Null
        if ($LASTEXITCODE -eq 0) { $state.value = $want }
    }
    $state | ConvertTo-Json | Set-Content $StateFile -Encoding utf8
}

Step
Start-Sleep -Seconds 30
Step
