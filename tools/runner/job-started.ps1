# ACTIONS_RUNNER_HOOK_JOB_STARTED (set in the runner's .env): every job starts from a clean workdir.
# Public repo: nothing a previous job left (checkout, build outputs, temp files) survives into the
# next one. Kept: the persistent caches under D:\gh-cache (Gradle, game cache) and _tool (JDKs from
# setup-java), which only hold downloaded, checksummed tools.
$ErrorActionPreference = 'Continue'
$work = 'D:\gh-runner\_work'
if (Test-Path $work) {
    Get-ChildItem $work -Force | Where-Object { $_.Name -notin @('_tool', '_actions') } | ForEach-Object {
        Remove-Item $_.FullName -Recurse -Force -ErrorAction SilentlyContinue
    }
}
Write-Output "job-started hook: cleaned $work (kept _tool, _actions)"
