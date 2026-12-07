# Registers watch.ps1 as a SYSTEM scheduled task, every minute (watch.ps1 checks twice per run).
# Run once, from an elevated PowerShell on the gaming PC:  powershell -File D:\gh-runner\register-watch.ps1
param([string]$Root = 'D:\gh-runner')
$ErrorActionPreference = 'Stop'
$script = Join-Path $Root 'watch.ps1'
if (-not (Test-Path $script)) { throw "missing $script" }
$action = New-ScheduledTaskAction -Execute 'powershell.exe' -Argument "-NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File `"$script`""
$trigger = New-ScheduledTaskTrigger -Once -At (Get-Date).AddMinutes(1) -RepetitionInterval (New-TimeSpan -Minutes 1)
$settings = New-ScheduledTaskSettingsSet -MultipleInstances IgnoreNew -ExecutionTimeLimit (New-TimeSpan -Minutes 5) -StartWhenAvailable
$principal = New-ScheduledTaskPrincipal -UserId 'SYSTEM' -LogonType ServiceAccount -RunLevel Highest
Register-ScheduledTask -TaskName 'rsmod-runner-watch' -Action $action -Trigger $trigger -Settings $settings -Principal $principal -Force | Out-Null
# The token file: SYSTEM + ghrunner only.
$token = Join-Path $Root 'watch.token'
if (Test-Path $token) {
    icacls $token /inheritance:r /grant:r 'SYSTEM:R' 'ghrunner:R' | Out-Null
}
Write-Output 'registered rsmod-runner-watch (every minute, SYSTEM)'
