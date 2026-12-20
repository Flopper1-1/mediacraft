#!/usr/bin/env python3
"""CLI controller for the MediaCraft dev-only Fabric Playtest Bridge (127.0.0.1:25599).

Supports two backends:
  - vbox (default): runs Minecraft headlessly inside Oracle VirtualBox VM
                    "MediaCraft-Playtester" (Xvfb + Mesa llvmpipe) so zero windows
                    ever open or interrupt the Windows host.
  - host:           runs Minecraft directly on the local machine.

Uses Python standard library only so any AI sub-agent or developer can drive a live
Minecraft 26.3 client, audit UI layouts, capture screenshots, run the full E2E suite,
and inspect runtime error logs cleanly.
"""

from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

SCRIPT_DIR = Path(__file__).resolve().parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

import vbox_manager

REPO_ROOT = Path(__file__).resolve().parents[2]
ARTIFACTS_DIR = SCRIPT_DIR / "artifacts"
PID_FILE = ARTIFACTS_DIR / "client.pid"
STDOUT_LOG = ARTIFACTS_DIR / "client_stdout.log"


def discover_jdk25() -> Path | None:
    env_home = os.environ.get("JAVA_HOME")
    if env_home:
        p = Path(env_home)
        if (p / "bin" / "java.exe").is_file() or (p / "bin" / "java").is_file():
            try:
                out = subprocess.check_output(
                    [str(p / "bin" / ("java.exe" if os.name == "nt" else "java")), "-version"],
                    stderr=subprocess.STDOUT,
                    text=True,
                )
                if '"25' in out or "version \"25" in out:
                    return p
            except Exception:
                pass
    jdks_dir = Path.home() / ".jdks"
    if jdks_dir.is_dir():
        candidates = sorted(
            [d for d in jdks_dir.iterdir() if d.is_dir() and "25" in d.name],
            reverse=True,
        )
        for c in candidates:
            if (c / "bin" / "java.exe").is_file() or (c / "bin" / "java").is_file():
                return c
    return None


def http_json(port: int, method: str, path: str, body: dict[str, Any] | None = None, timeout: float = 90.0) -> dict[str, Any]:
    url = f"http://127.0.0.1:{port}{path}"
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(
        url,
        data=data,
        method=method,
        headers={"Content-Type": "application/json"} if data is not None else {},
    )
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", errors="replace")
        try:
            return json.loads(raw)
        except Exception:
            return {"ok": False, "error": f"HTTP {e.code}: {raw}"}
    except Exception as e:
        return {"ok": False, "error": str(e)}


def write_markdown_report(report: dict[str, Any], out_dir: Path) -> Path:
    md_path = out_dir / "report.md"
    lines = [
        "# MediaCraft Live Playtest Report",
        "",
        f"- **Timestamp:** `{report.get('timestamp', '')}`",
        f"- **Overall Status:** `{'PASSED' if report.get('overallPassed') else 'ISSUES FOUND'}`",
        f"- **Checks Passed / Failed:** `{report.get('passedCount', 0)}` / `{report.get('failedCount', 0)}`",
        f"- **UI Layout Issues:** `{report.get('uiIssueCount', 0)}`",
        f"- **ERROR/FATAL Logs:** `{report.get('errorLogCount', 0)}`",
        f"- **Screenshots Dir:** `{report.get('outDir', str(out_dir))}`",
        "",
        "## Check Results",
        "",
    ]
    for c in report.get("checks", []):
        status = "PASS" if c.get("passed") else "FAIL"
        lines.append(f"### [{status}] `{c.get('name')}`")
        lines.append(f"{c.get('details', '')}")
        if c.get("screenshot"):
            lines.append(f"- Screenshot: `{c.get('screenshot')}`")
        issues = c.get("uiIssues") or []
        if issues:
            lines.append(f"- UI Issues ({len(issues)}):")
            for iss in issues:
                lines.append(f"  - **{iss.get('type')}**: {iss.get('message')}")
        lines.append("")
    err_logs = (report.get("logs") or {}).get("errors") or []
    if err_logs:
        lines.append("## Runtime ERROR/FATAL Logs")
        lines.append("")
        for e in err_logs[:25]:
            lines.append(f"- `{e.get('level')}` **{e.get('logger')}**: {e.get('message')}")
            if e.get("throwable"):
                lines.append(f"  ```\n  {e.get('throwable')}\n  ```")
        lines.append("")
    md_path.write_text("\n".join(lines), encoding="utf-8")
    return md_path


def cmd_start(args: argparse.Namespace) -> int:
    ARTIFACTS_DIR.mkdir(parents=True, exist_ok=True)
    if args.backend == "vbox":
        timeout_s = args.timeout if args.timeout is not None else 420
        if not vbox_manager.vm_exists():
            print("[playtest_ctl] VM missing; provisioning headless MediaCraft-Playtester VM...", flush=True)
            vbox_manager.provision()
        res = vbox_manager.start_client(port=args.port, timeout_s=timeout_s)
        print(json.dumps(res, indent=2))
        return 0 if res.get("ok") else 1

    # Host backend
    timeout_s = args.timeout if args.timeout is not None else 180
    health = http_json(args.port, "GET", "/health", timeout=2.0)
    if health.get("ok"):
        print(json.dumps({"ok": True, "alreadyRunning": True, "backend": "host", "health": health}, indent=2))
        return 0

    jdk = discover_jdk25()
    env = os.environ.copy()
    if jdk is not None:
        env["JAVA_HOME"] = str(jdk)
        env["PATH"] = str(jdk / "bin") + os.pathsep + env.get("PATH", "")

    gradlew = str(REPO_ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew"))
    cmd = [gradlew, "runPlaytestClient", "--no-daemon", f"-Dmediacraft.playtest.port={args.port}"]

    log_fp = open(STDOUT_LOG, "w", encoding="utf-8")
    creationflags = 0
    if os.name == "nt":
        creationflags = subprocess.CREATE_NEW_PROCESS_GROUP | subprocess.DETACHED_PROCESS
    proc = subprocess.Popen(
        cmd,
        cwd=str(REPO_ROOT),
        env=env,
        stdout=log_fp,
        stderr=subprocess.STDOUT,
        creationflags=creationflags,
    )
    PID_FILE.write_text(str(proc.pid), encoding="utf-8")

    deadline = time.time() + timeout_s
    while time.time() < deadline:
        if proc.poll() is not None:
            tail = STDOUT_LOG.read_text(encoding="utf-8", errors="replace")[-3000:]
            print(json.dumps({"ok": False, "error": f"Client exited early (code {proc.returncode})", "logTail": tail}, indent=2))
            return 1
        health = http_json(args.port, "GET", "/health", timeout=2.0)
        if health.get("ok"):
            print(json.dumps({"ok": True, "backend": "host", "pid": proc.pid, "port": args.port, "health": health}, indent=2))
            return 0
        time.sleep(1.5)

    tail = STDOUT_LOG.read_text(encoding="utf-8", errors="replace")[-2000:]
    print(json.dumps({"ok": False, "error": f"Timed out after {timeout_s}s waiting for playtest bridge", "logTail": tail}, indent=2))
    return 1


def cmd_stop(args: argparse.Namespace) -> int:
    if args.backend == "vbox":
        res = vbox_manager.stop_client(port=args.port)
        print(json.dumps(res, indent=2))
        return 0

    res = http_json(args.port, "POST", "/action", {"type": "shutdown"}, timeout=5.0)
    time.sleep(3.0)
    pid = None
    if PID_FILE.is_file():
        try:
            pid = int(PID_FILE.read_text(encoding="utf-8").strip())
        except Exception:
            pid = None
    still_up = http_json(args.port, "GET", "/health", timeout=1.5).get("ok", False)
    if still_up and pid is not None:
        if os.name == "nt":
            subprocess.run(["taskkill", "/F", "/T", "/PID", str(pid)], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        else:
            try:
                os.kill(pid, 9)
            except OSError:
                pass
        time.sleep(1.0)
    if PID_FILE.is_file():
        try:
            PID_FILE.unlink()
        except OSError:
            pass
    print(json.dumps({"ok": True, "shutdownResponse": res, "pid": pid}, indent=2))
    return 0


def _rewrite_guest_paths(report: dict[str, Any], remote_dir: str, local_dir: Path) -> None:
    remote_prefix = remote_dir.rstrip("/")
    report["outDir"] = str(local_dir.resolve())
    for c in report.get("checks", []):
        shot = c.get("screenshot") or ""
        if shot.startswith(remote_prefix):
            rel = shot[len(remote_prefix):].lstrip("/\\")
            c["screenshot"] = str((local_dir / rel).resolve())


def main() -> int:
    parser = argparse.ArgumentParser(description="MediaCraft live playtest controller")
    parser.add_argument("--backend", choices=("vbox", "host"), default="vbox")
    parser.add_argument("--port", type=int, default=25599)
    sub = parser.add_subparsers(dest="command", required=True)

    # VM management commands
    p_vmp = sub.add_parser("vm-provision")
    p_vmp.add_argument("--keep-ova", action="store_true")
    sub.add_parser("vm-start")
    p_vmstop = sub.add_parser("vm-stop")
    p_vmstop.add_argument("--poweroff", action="store_true")
    sub.add_parser("vm-status")

    p_start = sub.add_parser("start")
    p_start.add_argument("--timeout", type=int, default=None)

    sub.add_parser("stop")
    sub.add_parser("status")
    sub.add_parser("state")
    sub.add_parser("audit-ui")

    p_logs = sub.add_parser("logs")
    p_logs.add_argument("--clear", action="store_true")

    p_world = sub.add_parser("create-world")
    p_world.add_argument("--name", default="playtest_auto")

    p_shot = sub.add_parser("screenshot")
    p_shot.add_argument("out_path")

    p_cmd = sub.add_parser("cmd")
    p_cmd.add_argument("mc_command", nargs=argparse.REMAINDER)

    p_click = sub.add_parser("click")
    p_click.add_argument("--label")
    p_click.add_argument("--exact", action="store_true")
    p_click.add_argument("--index", type=int)
    p_click.add_argument("--xy", nargs=2, type=float)

    p_type = sub.add_parser("type")
    p_type.add_argument("--index", type=int)
    p_type.add_argument("--edit-box-index", type=int)
    p_type.add_argument("--hint")
    p_type.add_argument("text")

    p_act = sub.add_parser("action")
    p_act.add_argument("json_body")

    p_suite = sub.add_parser("run-suite")
    p_suite.add_argument("--out-dir")

    args = parser.parse_args()

    if args.command == "vm-provision":
        out = vbox_manager.provision(keep_ova=args.keep_ova)
        print(json.dumps(out, indent=2))
        return 0 if out.get("ok") else 1
    if args.command == "vm-start":
        out = vbox_manager.start_vm(wait_ssh=True)
        print(json.dumps(out, indent=2))
        return 0 if out.get("ok") else 1
    if args.command == "vm-stop":
        out = vbox_manager.stop_vm(poweroff=args.poweroff)
        print(json.dumps(out, indent=2))
        return 0 if out.get("ok") else 1
    if args.command == "vm-status":
        out = vbox_manager.status(port=args.port)
        print(json.dumps(out, indent=2))
        return 0 if out.get("ok") else 1

    if args.command == "start":
        return cmd_start(args)
    if args.command == "stop":
        return cmd_stop(args)
    if args.command == "status":
        res = http_json(args.port, "GET", "/health", timeout=5.0)
        print(json.dumps(res, indent=2))
        return 0 if res.get("ok") else 1
    if args.command == "state":
        res = http_json(args.port, "GET", "/state", timeout=15.0)
        print(json.dumps(res, indent=2))
        return 0 if res.get("ok") else 1
    if args.command == "audit-ui":
        res = http_json(args.port, "GET", "/state", timeout=15.0)
        print(json.dumps(res.get("screen", res), indent=2))
        return 0 if res.get("ok") else 1
    if args.command == "logs":
        q = "?clear=true" if args.clear else ""
        res = http_json(args.port, "GET", f"/logs{q}", timeout=10.0)
        print(json.dumps(res, indent=2))
        return 0 if res.get("ok") else 1
    if args.command == "create-world":
        res = http_json(args.port, "POST", "/world/create", {"name": args.name}, timeout=150.0)
        print(json.dumps(res, indent=2))
        return 0 if res.get("ok") else 1
    if args.command == "screenshot":
        local_path = Path(args.out_path).resolve()
        if args.backend == "vbox":
            remote_path = f"/tmp/mc_shot_{int(time.time() * 1000)}.png"
            res = http_json(args.port, "POST", "/screenshot", {"path": remote_path}, timeout=60.0)
            if res.get("ok"):
                vbox_manager.pull_file(remote_path, local_path)
                res["path"] = str(local_path)
            print(json.dumps(res, indent=2))
            return 0 if res.get("ok") else 1
        res = http_json(args.port, "POST", "/screenshot", {"path": str(local_path)}, timeout=45.0)
        print(json.dumps(res, indent=2))
        return 0 if res.get("ok") else 1
    if args.command == "cmd":
        mc_cmd = " ".join(args.mc_command).strip()
        res = http_json(args.port, "POST", "/command", {"command": mc_cmd}, timeout=30.0)
        print(json.dumps(res, indent=2))
        return 0 if res.get("ok") else 1
    if args.command == "click":
        body: dict[str, Any] = {"type": "click_widget"}
        if args.label is not None:
            body["label"] = args.label
            body["exact"] = bool(args.exact)
        if args.index is not None:
            body["index"] = args.index
        if args.xy is not None:
            body["x"], body["y"] = args.xy[0], args.xy[1]
        res = http_json(args.port, "POST", "/action", body, timeout=30.0)
        print(json.dumps(res, indent=2))
        return 0 if res.get("ok") else 1
    if args.command == "type":
        body = {"type": "type_text", "text": args.text}
        if args.index is not None:
            body["index"] = args.index
        if args.edit_box_index is not None:
            body["editBoxIndex"] = args.edit_box_index
        if args.hint is not None:
            body["hint"] = args.hint
        res = http_json(args.port, "POST", "/action", body, timeout=30.0)
        print(json.dumps(res, indent=2))
        return 0 if res.get("ok") else 1
    if args.command == "action":
        body = json.loads(args.json_body)
        res = http_json(args.port, "POST", "/action", body, timeout=30.0)
        print(json.dumps(res, indent=2))
        return 0 if res.get("ok") else 1
    if args.command == "run-suite":
        stamp = time.strftime("%Y%m%d_%H%M%S")
        if args.out_dir:
            out_dir = Path(args.out_dir).resolve()
            run_name = out_dir.name
        else:
            run_name = f"run_{stamp}"
            out_dir = (ARTIFACTS_DIR / run_name).resolve()
        out_dir.mkdir(parents=True, exist_ok=True)

        if args.backend == "vbox":
            remote_dir = f"/home/{vbox_manager.VM_USER}/playtest_out/{run_name}"
            res = http_json(args.port, "POST", "/suite/run", {"outDir": remote_dir}, timeout=360.0)
            if "checks" in res:
                vbox_manager.pull_dir(remote_dir, out_dir)
                _rewrite_guest_paths(res, remote_dir, out_dir)
                (out_dir / "suite_report.json").write_text(json.dumps(res, indent=2), encoding="utf-8")
                md_path = write_markdown_report(res, out_dir)
                res["reportMarkdown"] = str(md_path)
            print(json.dumps(res, indent=2))
            return 0 if res.get("overallPassed") else 2

        res = http_json(args.port, "POST", "/suite/run", {"outDir": str(out_dir)}, timeout=240.0)
        if "checks" in res:
            md_path = write_markdown_report(res, out_dir)
            res["reportMarkdown"] = str(md_path)
        print(json.dumps(res, indent=2))
        return 0 if res.get("overallPassed") else 2
    return 1


if __name__ == "__main__":
    sys.exit(main())
