"""Antigravity run_workflow script: Autonomous MediaCraft Playtest -> Auto-Fix -> Verify -> User Window.

Defaults to running Minecraft completely headlessly inside the Oracle VirtualBox VM
("MediaCraft-Playtester") so zero windows open or interrupt the Windows host.

Run via Antigravity's `run_workflow` tool with:
  ScriptPath: <repo>/tools/playtester/playtest_workflow.py
  Args: {"backend": "vbox", "max_fix_rounds": 2, "open_window": true}
"""

import json
import subprocess
from pathlib import Path

_default_repo = (
    str(WORKSPACES[0]) if "WORKSPACES" in globals() and WORKSPACES
    else (str(Path(__file__).resolve().parents[2]) if "__file__" in globals() else str(Path.cwd()))
)
repo_dir = Path(args.get("repo_dir", _default_repo) if "args" in globals() and args else _default_repo)
backend = str(args.get("backend", "vbox")) if "args" in globals() and args else "vbox"
max_fix_rounds = int(args.get("max_fix_rounds", 2)) if "args" in globals() and args else 2
open_window = bool(args.get("open_window", True)) if "args" in globals() and args else True
start_timeout = 420 if backend == "vbox" else 180

ctl = repo_dir / "tools" / "playtester" / "playtest_ctl.py"
notify_script = repo_dir / "tools" / "playtester" / "notify_user_window.py"
artifacts_dir = repo_dir / "tools" / "playtester" / "artifacts"
artifacts_dir.mkdir(parents=True, exist_ok=True)

REPORT_SCHEMA = {
    "type": "object",
    "properties": {
        "passed": {"type": "boolean"},
        "summary": {"type": "string"},
        "screenshots_dir": {"type": "string"},
        "bugs": {
            "type": "array",
            "items": {
                "type": "object",
                "properties": {
                    "id": {"type": "string"},
                    "severity": {"type": "string"},
                    "category": {"type": "string"},
                    "title": {"type": "string"},
                    "details": {"type": "string"},
                    "repro": {"type": "string"},
                    "screenshot": {"type": "string"},
                    "suggested_fix": {"type": "string"},
                },
                "required": ["id", "severity", "category", "title", "details"],
            },
        },
    },
    "required": ["passed", "summary", "screenshots_dir", "bugs"],
}

FIX_SCHEMA = {
    "type": "object",
    "properties": {
        "fixed": {"type": "array", "items": {"type": "string"}},
        "skipped": {"type": "array", "items": {"type": "string"}},
        "build_ok": {"type": "boolean"},
        "notes": {"type": "string"},
    },
    "required": ["fixed", "skipped", "build_ok", "notes"],
}

history_lines = ["# MediaCraft Autonomous Playtest Session", f"- Backend: `{backend}`", ""]
last_report = None

try:
    for rnd in range(1, max_fix_rounds + 2):
        phase(f"Playtest Round {rnd} ({backend})")
        env_note = (
            "Minecraft runs COMPLETELY HEADLESSLY inside the Oracle VirtualBox Linux VM (`MediaCraft-Playtester`) via Xvfb + Mesa llvmpipe. "
            "Do NOT launch Minecraft directly on Windows! All screenshots are automatically pulled back to Windows by `run-suite`."
            if backend == "vbox"
            else "Minecraft runs directly on the local host via the dev-only Playtest Bridge."
        )
        playtest_prompt = f"""
You are the MediaCraft Live Playtester Sub-Agent (Round {rnd}).
Repository: {repo_dir}
Backend: {backend}
Environment: {env_note}

Your job:
1. Run `python "{ctl}" --backend {backend} start --timeout {start_timeout}` to sync the latest code and boot the real Minecraft 26.3 Fabric client.
2. Run `python "{ctl}" --backend {backend} create-world --name playtest_round_{rnd}` to enter a clean Creative sunlit arena.
3. Run `python "{ctl}" --backend {backend} run-suite` to exercise EVERY major MediaCraft feature (Portable Music Player, Jukebox, Photo Camera, Video Camera Config & Watch tabs, Headphones, Standard & 360° Panorama Security Cameras, 2x2 Monitor Wall, Wired Server Cluster, Password-Locked Settings, Private Library & Public Mode, WAP) and audit all UI widgets & runtime ERROR logs.
4. Use `read_file` to visually inspect EVERY PNG screenshot saved in the run's Windows output directory! Look VERY closely for:
   - overlapping, clipped, or misaligned UI text/buttons (for example `VideoCameraScreen` status text overlapping buttons),
   - 360° panorama camera stitching/seam/distortion/horizon issues in `06_camera_360_panorama.png`,
   - monitor rendering / live camera feed issues in `07a_monitor_screen.png` and `07b_monitor_3d_world.png`,
   - server unlocked/locked/library UI & security gating in `08_server_unlocked.png`, `09_server_locked_gate.png`, `10_server_library.png`,
   - jukebox, photo camera, music player, security camera, and WAP layouts, missing textures, broken models, wrong labels, or missing features.
5. Check `python "{ctl}" --backend {backend} logs` for any unexpected warnings/errors.
6. Always run `python "{ctl}" --backend {backend} stop` before calling `finish` so Minecraft shuts down cleanly (leave the VM running between rounds if another round might follow).
7. Return a concise, honest JSON report matching the schema. Set `passed: true` ONLY when there are zero real mod bugs, zero UI overlap/layout bugs, and zero ERROR/FATAL logs.
"""
        report = await agent(playtest_prompt, schema=REPORT_SCHEMA, role=f"Playtester Round {rnd}")
        last_report = report
        log(f"Round {rnd}: passed={report['passed']}, bugs={len(report['bugs'])}")

        history_lines.append(f"## Playtest Round {rnd} — {'PASSED' if report['passed'] else 'ISSUES FOUND'}")
        history_lines.append(report["summary"])
        if report["bugs"]:
            history_lines.append("")
            for b in report["bugs"]:
                history_lines.append(f"- **[{b['severity']}] {b['id']} ({b['category']}):** {b['title']} — {b['details']}")
        history_lines.append("")

        if report["passed"] or not report["bugs"]:
            break

        if rnd <= max_fix_rounds:
            phase(f"Auto-Fix Round {rnd}")
            bugs_json = json.dumps(report["bugs"], indent=2)
            fix_prompt = f"""
You are the MediaCraft Bug-Fixer Sub-Agent (Round {rnd}).
Repository: {repo_dir}

A live playtest of MediaCraft on Minecraft 26.3 Fabric (inside the headless VirtualBox VM) found these bugs/UI issues/glitches:
```json
{bugs_json}
```

Fix EVERY confirmed mod issue cleanly inside `{repo_dir}`:
1. Investigate the exact files responsible and apply minimal, rock-solid fixes. (Do NOT touch branch `mc-26.4` or any VirtualBox VM other than `MediaCraft-Playtester`.)
2. Add or update JUnit tests covering the fixed behavior where applicable.
3. Run `.\\gradlew.bat compilePlaytestJava test build --no-daemon` (using JDK 25) and confirm `BUILD SUCCESSFUL` with zero test failures. Verify zero `playtest` classes leaked into `build/libs/mediacraft-*.jar`.
4. Do NOT publish releases or push git tags yet (the playtest loop will re-verify in the VirtualBox VM first).
5. Return what you fixed, anything skipped, and `build_ok`.
"""
            fix_res = await agent(fix_prompt, schema=FIX_SCHEMA, role=f"Bug Fixer Round {rnd}")
            log(f"Fix Round {rnd}: fixed={len(fix_res['fixed'])}, build_ok={fix_res['build_ok']}")
            history_lines.append(f"### Auto-Fix Round {rnd}")
            history_lines.append(fix_res["notes"])
            history_lines.append("")
finally:
    if backend == "vbox":
        phase("Save VM State")
        subprocess.run(["python", str(ctl), "vm-stop"], check=False)

phase("User Review & Next Step")
summary_file = artifacts_dir / "latest_workflow_summary.md"
summary_file.write_text("\n".join(history_lines), encoding="utf-8")

user_choice = {"action": "close", "user_input": ""}
if open_window and last_report is not None:
    status = "passed" if (last_report["passed"] and not last_report["bugs"]) else "issues_remaining"
    proc = subprocess.run(
        [
            "python",
            str(notify_script),
            "--title",
            "MediaCraft Playtester Complete",
            "--status",
            status,
            "--summary-file",
            str(summary_file),
            "--screenshots-dir",
            last_report.get("screenshots_dir", str(artifacts_dir)),
        ],
        capture_output=True,
        text=True,
    )
    if proc.returncode == 0 and proc.stdout.strip():
        try:
            user_choice = json.loads(proc.stdout.strip())
        except Exception:
            pass

action = user_choice.get("action", "close")
user_input = user_choice.get("user_input", "")
log(f"User selected: {action}")

if action == "upload_prerelease":
    phase("Publish New Pre-Release")
    rel_out = await agent(
        f"""
Bump MediaCraft's pre-release version in `{repo_dir}` (e.g. increment `-pre.X`), run `.\\gradlew.bat clean test build --no-daemon` with JDK 25,
verify zero playtest classes leaked into the release JAR and zero PII leaked, commit & push `main` as
`Flopper1-1 <125165393+Flopper1-1@users.noreply.github.com>` with UTC timestamp, tag, and publish a new GitHub pre-release via `gh release create --prerelease`.
Additional user notes: {user_input or '(none)'}
""",
        schema={"type": "string"},
        role="Pre-Release Publisher",
    )
    log(rel_out)
elif action == "prompt_ai" and user_input:
    phase("Follow-Up User Instructions")
    follow_out = await agent(
        f"In `{repo_dir}`, carry out these follow-up user instructions:\n\n{user_input}",
        schema={"type": "string"},
        role="Follow-Up Assistant",
    )
    log(follow_out)
