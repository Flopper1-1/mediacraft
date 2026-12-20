# Standalone MediaCraft Live Playtest Runner
# Defaults to running Minecraft headlessly inside Oracle VirtualBox VM "MediaCraft-Playtester"
# so zero windows interrupt the Windows host. Opens the native completion window when done.

param(
    [ValidateSet("vbox", "host")]
    [string]$Backend = "vbox",
    [int]$Port = 25599,
    [int]$TimeoutSeconds = 420,
    [switch]$NoWindow,
    [switch]$KeepVmRunning
)

$ErrorActionPreference = "Continue"
$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$RepoRoot = Resolve-Path (Join-Path $ScriptDir "..\..")
$Ctl = Join-Path $ScriptDir "playtest_ctl.py"
$Notify = Join-Path $ScriptDir "notify_user_window.py"
$Artifacts = Join-Path $ScriptDir "artifacts"
New-Item -ItemType Directory -Force -Path $Artifacts | Out-Null

$Stamp = Get-Date -Format "yyyyMMdd_HHmmss"
$OutDir = Join-Path $Artifacts "run_$Stamp"
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null

function Send-AntigravityPrompt {
    param([string]$Title, [string]$PromptText)
    if (-not $env:ANTIGRAVITY_LS_ADDRESS -or -not $env:ANTIGRAVITY_CSRF_TOKEN) {
        Write-Host "[Info] Antigravity ConversationService env vars not set; prompt saved to file instead."
        return $null
    }
    $url = "http://$($env:ANTIGRAVITY_LS_ADDRESS)/product.v1.ConversationService/CreateConversation"
    $payload = @{
        title = $Title
        model = "inherit"
        tags = @("mediacraft-playtest")
        prompt = @(@{ text = $PromptText })
    } | ConvertTo-Json -Depth 6
    try {
        $resp = Invoke-RestMethod -Method Post -Uri $url -Headers @{
            "Content-Type" = "application/json"
            "Connect-Protocol-Version" = "1"
            "x-antigravity-csrf-token" = $env:ANTIGRAVITY_CSRF_TOKEN
        } -Body $payload
        Write-Host "[Antigravity] Started conversation: $($resp.conversation.id)"
        return $resp.conversation.id
    } catch {
        Write-Warning "[Antigravity] Could not call ConversationService: $_"
        return $null
    }
}

Write-Host "=== Starting MediaCraft Playtest Client (backend=$Backend, port=$Port) ==="
python $Ctl --backend $Backend --port $Port start --timeout $TimeoutSeconds
if ($LASTEXITCODE -ne 0) {
    Write-Error "Failed to start playtest client."
    exit 1
}

try {
    Write-Host "=== Creating clean Creative test world ==="
    python $Ctl --backend $Backend --port $Port create-world --name "playtest_$Stamp"
    if ($LASTEXITCODE -ne 0) {
        throw "Failed to create test world."
    }

    Write-Host "=== Running automated MediaCraft playtest suite ==="
    python $Ctl --backend $Backend --port $Port run-suite --out-dir $OutDir
    $suiteCode = $LASTEXITCODE
} finally {
    Write-Host "=== Stopping Playtest Client ==="
    python $Ctl --backend $Backend --port $Port stop | Out-Null
    if ($Backend -eq "vbox" -and -not $KeepVmRunning) {
        Write-Host "=== Saving VirtualBox VM state to release RAM ==="
        python $Ctl vm-stop | Out-Null
    }
}

$ReportMd = Join-Path $OutDir "report.md"
$Status = if ($suiteCode -eq 0) { "passed" } else { "issues_remaining" }

if ($Status -eq "issues_remaining" -and (Test-Path $ReportMd)) {
    $reportContent = Get-Content $ReportMd -Raw
    $fixPrompt = "A live playtest of MediaCraft in `$RepoRoot` (backend=$Backend) found issues. Review the screenshots in `$OutDir`, fix every bug/UI issue/error below, add unit tests, run `.\gradlew.bat compilePlaytestJava test build --no-daemon` with JDK 25, and report back when ready to re-test:`n`n$reportContent"
    $fixPromptPath = Join-Path $OutDir "auto_fix_prompt.md"
    Set-Content -Path $fixPromptPath -Value $fixPrompt -Encoding UTF8
    Send-AntigravityPrompt -Title "MediaCraft Playtest Auto-Fix ($Stamp)" -PromptText $fixPrompt | Out-Null
}

if (-not $NoWindow) {
    $resultJson = python $Notify `
        --title "MediaCraft Playtester Complete" `
        --status $Status `
        --summary-file $ReportMd `
        --screenshots-dir $OutDir
    if ($resultJson) {
        $choice = $resultJson | ConvertFrom-Json
        if ($choice.action -eq "upload_prerelease") {
            $relPrompt = "Upload the latest MediaCraft build in `$RepoRoot` as a new GitHub pre-release (bump `-pre.X`, run clean test build with JDK 25, OPSEC check, commit/push/tag as Flopper1-1, run `gh release create --prerelease`). User note: $($choice.user_input)"
            Send-AntigravityPrompt -Title "MediaCraft New Pre-Release ($Stamp)" -PromptText $relPrompt | Out-Null
        } elseif ($choice.action -eq "prompt_ai" -and $choice.user_input) {
            Send-AntigravityPrompt -Title "MediaCraft Follow-Up ($Stamp)" -PromptText "In `$RepoRoot`: $($choice.user_input)" | Out-Null
        } elseif ($choice.action -eq "retest") {
            & $MyInvocation.MyCommand.Path -Backend $Backend -Port $Port -TimeoutSeconds $TimeoutSeconds
        }
    }
}
