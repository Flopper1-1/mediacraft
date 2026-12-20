# MediaCraft Autonomous AI Playtester

Dev-only live Minecraft `26.3` Fabric playtest bridge + headless **Oracle VirtualBox VM** runner + CLI + autonomous fix-and-verify workflow.

> **Zero host disruption:** By default (`--backend vbox`), Minecraft runs completely headlessly inside a dedicated Ubuntu 24.04 VirtualBox VM (`MediaCraft-Playtester`) using `Xvfb` + Mesa `llvmpipe` software OpenGL. No Minecraft windows open or alt-tab your desktop! Only the final completion dialog (`notify_user_window.py`) opens on Windows when testing finishes.
>
> **Zero release leakage:** The bridge lives in `src/playtest/` (`mediacraft-playtest`) and is **only** loaded by `gradlew runPlaytestClient`. It is never bundled into `build/libs/mediacraft-*.jar` or `.mrpack`.

## Components
- **`src/playtest/`**: HTTP+JSON Fabric client mod (`127.0.0.1:25599` on host, NAT loopback-forwarded from the VM) providing:
  - `/health`, `/state`, `/logs` (Log4j2 `WARN`/`ERROR`/`FATAL` capture)
  - `/world/create` (fresh Creative sunlit arena with cardinal panorama pillars)
  - `/command`, `/action` (clicks, `editBoxIndex` typing, synced sneak + item/block interactions, camera angles, clean shutdown)
  - `/screenshot` (live PNG capture)
  - `/suite/run` (full automated E2E MediaCraft check suite + UI overlap/overflow/bounds auditor)
- **`tools/playtester/vbox_manager.py`**: Zero-interaction VirtualBox provisioner & controller (Ubuntu 24.04 cloud image + pure-Python Rock Ridge `cidata.iso` + Xvfb + Mesa + Temurin JDK 25). Never touches any other VM.
- **`tools/playtester/playtest_ctl.py`**: Stdlib-only Python CLI (`--backend vbox` default, or `--backend host`).
- **`tools/playtester/playtest_workflow.py`**: Antigravity `run_workflow` script that runs **Headless VM Playtest -> Auto-Fix -> Re-Playtest -> Save VM State -> Windows Completion Window -> Optional Pre-Release**.
- **`tools/playtester/notify_user_window.py`**: Native Windows `tkinter` completion & input window (`Upload as New Pre-Release`, `Send Instructions to AI`, `Run Another Playtest`, `Close`).
- **`tools/playtester/run_playtester.ps1`**: Standalone PowerShell launcher.

## Quick Usage
### 1. Provision the Headless VirtualBox VM (One-Time)
```powershell
python tools/playtester/playtest_ctl.py vm-provision
```

### 2. Full Autonomous AI Loop (Recommended)
Run `tools/playtester/playtest_workflow.py` using Antigravity's `run_workflow` tool with `{"backend": "vbox", "max_fix_rounds": 2, "open_window": true}`.

### 3. Direct Sub-Agent / CLI Control
```powershell
python tools/playtester/playtest_ctl.py vm-status
python tools/playtester/playtest_ctl.py --backend vbox start --timeout 420
python tools/playtester/playtest_ctl.py --backend vbox create-world
python tools/playtester/playtest_ctl.py --backend vbox run-suite
python tools/playtester/playtest_ctl.py --backend vbox stop
python tools/playtester/playtest_ctl.py vm-stop
```
