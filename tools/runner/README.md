# Gaming-PC CI runner (phase 1)

> **PARKED 2026-12-06 (Ryan): not installed, branch not merged.** The boot job needs ~5.5 GB
> available (measured peak 4.1-4.9 GB + margin, probe/mem); the PC has ~3 GB beside the homeserver.
> Revisit with 32 GB RAM. No PAT, no install, CI stays on GitHub (#159/#161 caps).

A self-hosted GitHub Actions runner on Ryan's gaming PC (the homeserver) that only ever uses spare
capacity. It takes batch-boot's `boot` job when it is idle and nobody is playing; everything else
(and everything when it is paused, offline or busy) stays on GitHub-hosted runners.

| File | Where it goes | What it does |
|---|---|---|
| `watch.ps1` | `D:\gh-runner\` | every 30 s as SYSTEM: pause/yield/resume, BelowNormal priority for runner processes |
| `register-watch.ps1` | `D:\gh-runner\` | registers the watcher task once |
| `job-started.ps1` | `D:\gh-runner\` | job-start hook: wipes the previous job's workdir |
| `runner.env` | `D:\gh-runner\.env` | runner env: caches on D:, the hook |
| `gradle.properties` | `D:\gh-cache\gradle\` | caps every Gradle build (1.5 GB, 2 workers, low priority, no daemon) |
| `laptop-pause.ps1` | laptop (this repo) | sets repo variable `RUNNER_PAUSE` while someone is on the game server |
| `pick.sh` | workflow (later) | the pick job: rsmod-pc or ubuntu-latest |

## Rules (Ryan, 2026-12-06)

- Never use resources while Ryan plays. The runner pauses when any of these is true:
  - a game or RuneLite process is running on the PC
  - someone is on the game server (the laptop sets `RUNNER_PAUSE=1`)
  - the PC has under 2 GB free RAM
- When paused and idle, the service stops. When paused and busy, the watcher does three things in this order:
  1. stops the service
  2. cancels the run
  3. reruns **all** of its jobs. Rerunning only the failed jobs would reuse the pick job's output and route the job back to the PC.
- It resumes after 10 minutes with no pause condition.
- One job at a time, at BelowNormal priority. Gradle plus the test JVM use about 3 GB in total.
- The homeserver must never be affected: no Docker or `.wslconfig` changes, and no WSL distro (a distro would share Docker's VM memory). The runner is Windows-native.
- Public repo, so jobs run on the PC only for push or dispatch from theryanct, never for pull_request. Each job starts from a wiped workdir.
- The access token is a fine-grained PAT for this repo only, with Actions read/write, Administration read and Variables read. Ryan stores it himself and never sends it to anyone.

## Install (Ryan, at the PC, only when he is not playing)

1. Install Git for Windows, Temurin JDK 21 and Python 3 if they are missing.
2. In an elevated PowerShell, run:
   ```
   net user ghrunner <a strong password> /add
   mkdir D:\gh-runner, D:\gh-cache\gradle, D:\gh-cache\game
   icacls D:\gh-runner /grant "ghrunner:(OI)(CI)M"
   icacls D:\gh-cache /grant "ghrunner:(OI)(CI)M"
   ```
3. In GitHub, go to theryanct/rsmod → Settings → Actions → Runners → New self-hosted runner → Windows x64. Download and unzip it into `D:\gh-runner`, then run:
   ```
   cd D:\gh-runner
   .\config.cmd --url https://github.com/theryanct/rsmod --token <token shown on that page> --name rsmod-pc --labels rsmod-pc --work D:\gh-runner\_work --runasservice --windowslogonaccount .\ghrunner --windowslogonpassword <password>
   ```
4. Copy these files from this folder (`tools/runner/`):
   - `watch.ps1`, `register-watch.ps1` and `job-started.ps1` into `D:\gh-runner\`
   - `runner.env` to `D:\gh-runner\.env`
   - `gradle.properties` into `D:\gh-cache\gradle\`

   Then restart the runner service: `Restart-Service "actions.runner.*rsmod-pc"`.
5. Create the token: github.com → Settings → Developer settings → Fine-grained tokens. Scope it to theryanct/rsmod only, with Actions read/write, Administration read and Variables read. Then:
   - Save it as `D:\gh-runner\watch.token` (just the token on one line).
   - On the laptop, run `gh secret set RUNNER_QUERY_TOKEN -R theryanct/rsmod` and paste it when prompted.
6. Register the watcher: `powershell -ExecutionPolicy Bypass -File D:\gh-runner\register-watch.ps1`. This also locks `watch.token` to SYSTEM and ghrunner.
7. On the laptop, run `powershell -File tools\runner\laptop-pause.ps1 -Register`.
8. Tell devops. Nothing is routed to the PC until the step 0 trial passes.

GitHub repo setting to check: Settings → Actions → General → Fork pull request workflows → "Require approval for all outside collaborators".

## Step 0 trial (devops, Ryan off, before any routing goes live)

Run it on a `ci/runner-trial` branch with a dispatch-only copy of batch-boot that has the pick job. Production workflows are untouched.

1. **Pick idle → PC.** Runner online, `RUNNER_PAUSE=0`. Dispatch: the pick log says `rsmod-pc online+idle`, and boot runs on rsmod-pc.
2. **Job works on Windows.** Boot passes on rsmod-pc: checkout, install, boot and gates, all in Git Bash. Note the wall time vs GitHub and the peak RAM; free RAM must stay at or above 2 GB throughout.
3. **Pause → GitHub.** Set `RUNNER_PAUSE=1` and dispatch. Pick says `RUNNER_PAUSE=1` and boot runs on ubuntu-latest.
4. **Yield while busy.** With `RUNNER_PAUSE=0`, dispatch. Once boot is running on rsmod-pc, set `RUNNER_PAUSE=1`. Within 60 s `watch.log` must show:
   - `stopped runner service (busy)`
   - `cancelled run <id>`
   - `rerun (all jobs)`

   The rerun's pick must choose ubuntu-latest and that run must go green. Nothing may queue waiting for the PC.
5. **Local pause.** Start RuneLite on the PC (or simulate it with a process named in `$GameProcesses`). The service stops within 60 s, and pick chooses GitHub.
6. **Resume.** Clear everything. After 10 minutes the service is back and pick says online+idle again.
7. **Priority and caps.** During step 2, check that the runner-owned `java` runs at BelowNormal and RuneLite's `java` does not. Gradle heap must be ≤1.5 GB.
8. **Clean workdir.** A second job shows the hook's "cleaned" line and no files from the first job.
9. **No PR routing.** A `pull_request` event (a dummy PR from a branch) picks ubuntu-latest.

When all 9 pass, wire `pick.sh` into batch-boot's `boot` job (`runs-on: ${{ fromJSON(needs.pick.outputs.runs_on) }}`) on a ci/ branch. After a week, compare the medians for branch push → green and cut → LIVE.
