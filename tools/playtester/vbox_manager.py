#!/usr/bin/env python3
"""Headless Oracle VirtualBox manager for MediaCraft's isolated AI playtester VM.

Provisions and controls a dedicated Ubuntu 24.04 headless Linux VM ("MediaCraft-Playtester")
with Xvfb, Mesa llvmpipe software OpenGL, OpenAL, and Temurin JDK 25 so Minecraft runs
completely off-screen without opening windows or interrupting the Windows host.

Uses Python standard library only.
NEVER touches any other VirtualBox VM.
"""

from __future__ import annotations

import argparse
import io
import json
import math
import os
import re
import shutil
import struct
import subprocess
import sys
import tarfile
import time
import urllib.request
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parents[2]
ARTIFACTS_DIR = Path(__file__).resolve().parent / "artifacts"
VM_CACHE_DIR = ARTIFACTS_DIR / "vm_cache"

VM_NAME = "MediaCraft-Playtester"
VM_USER = "playtester"
SSH_PORT = 2222
PLAYTEST_PORT = 25599
VM_RAM_MB = 6144
VM_CPUS = 4
VM_DISK_MB = 16384

UBUNTU_OVA_URL = "https://cloud-images.ubuntu.com/noble/current/noble-server-cloudimg-amd64.ova"
JDK25_URL = "https://api.adoptium.net/v3/binary/latest/25/ga/linux/x64/jdk/hotspot/normal/eclipse"

OVA_PATH = VM_CACHE_DIR / "ubuntu-24.04-cloudimg.ova"
CIDATA_ISO_PATH = VM_CACHE_DIR / "cidata.iso"
SSH_KEY_PATH = VM_CACHE_DIR / "vm_key"
SSH_PUB_PATH = VM_CACHE_DIR / "vm_key.pub"

REMOTE_REPO = f"/home/{VM_USER}/mediacraft"
REMOTE_LOG = f"/home/{VM_USER}/playtest_client.log"
REMOTE_PROVISION_MARKER = f"/home/{VM_USER}/.playtester_provisioned"


def find_vboxmanage() -> str:
    candidates = [
        Path(r"C:\Program Files\Oracle\VirtualBox\VBoxManage.exe"),
    ]
    env_dir = os.environ.get("VBOX_MSI_INSTALL_PATH")
    if env_dir:
        candidates.insert(0, Path(env_dir) / "VBoxManage.exe")
    for c in candidates:
        if c.is_file():
            return str(c)
    on_path = shutil.which("VBoxManage") or shutil.which("VBoxManage.exe")
    if on_path:
        return on_path
    raise FileNotFoundError("Oracle VirtualBox VBoxManage executable not found.")


def run_vbox(*args: str, check: bool = True, capture: bool = True) -> subprocess.CompletedProcess[str]:
    cmd = [find_vboxmanage(), *args]
    return subprocess.run(
        cmd,
        check=check,
        text=True,
        stdout=subprocess.PIPE if capture else None,
        stderr=subprocess.PIPE if capture else None,
    )


def vm_exists(name: str = VM_NAME) -> bool:
    res = run_vbox("list", "vms", check=False)
    if res.returncode != 0:
        return False
    return f'"{name}"' in (res.stdout or "")


def vm_state(name: str = VM_NAME) -> str:
    if not vm_exists(name):
        return "missing"
    res = run_vbox("showvminfo", name, "--machinereadable", check=False)
    if res.returncode != 0:
        return "unknown"
    m = re.search(r'^VMState="([^"]+)"', res.stdout or "", flags=re.MULTILINE)
    return m.group(1) if m else "unknown"


def _both_u32(v: int) -> bytes:
    return struct.pack("<I", v) + struct.pack(">I", v)


def _both_u16(v: int) -> bytes:
    return struct.pack("<H", v) + struct.pack(">H", v)


def _strA(s: str, length: int) -> bytes:
    raw = s.encode("ascii", errors="replace")[:length]
    return raw.ljust(length, b" ")


def _rr_px(mode: int, nlink: int, uid: int = 0, gid: int = 0, ino: int = 1) -> bytes:
    # Rock Ridge PX entry (44 bytes, SUSPv1.12 / RRIPv1.12)
    return (
        b"PX"
        + bytes([44, 1])
        + _both_u32(mode)
        + _both_u32(nlink)
        + _both_u32(uid)
        + _both_u32(gid)
        + _both_u32(ino)
    )


def _rr_nm(name: bytes) -> bytes:
    # Rock Ridge NM entry (flags=0, exact POSIX filename)
    length = 5 + len(name)
    return b"NM" + bytes([length, 1, 0]) + name


def _dir_record(
    extent: int,
    data_len: int,
    flags: int,
    ident: bytes,
    sys_use: bytes = b"",
) -> bytes:
    now_bytes = bytes([126, 12, 19, 0, 0, 0, 0])
    pad = b"\x00" if (len(ident) % 2 == 0) else b""
    body = (
        struct.pack("B", 0)  # ext attr len
        + _both_u32(extent)
        + _both_u32(data_len)
        + now_bytes
        + bytes([flags, 0, 0])
        + _both_u16(1)
        + bytes([len(ident)])
        + ident
        + pad
        + sys_use
    )
    total = 1 + len(body)
    if total % 2 == 1:
        body += b"\x00"
        total += 1
    return bytes([total]) + body


def build_cidata_iso(out_path: Path, meta_data: bytes, user_data: bytes) -> None:
    """Build a valid ISO9660 + Rock Ridge NoCloud seed ISO (pure Python)."""
    sector_size = 2048
    meta_sectors = max(1, math.ceil(len(meta_data) / sector_size))
    user_sectors = max(1, math.ceil(len(user_data) / sector_size))

    pvd_sector = 16
    term_sector = 17
    lpath_sector = 18
    mpath_sector = 19
    root_sector = 20
    meta_sector = 21
    user_sector = meta_sector + meta_sectors
    total_sectors = max(160, user_sector + user_sectors)

    # Rock Ridge SUSP SP entry (on "." entry of root dir)
    sp_entry = b"SP\x07\x01\xbe\xef\x00"
    dot_rec = _dir_record(root_sector, sector_size, 0x02, b"\x00", sp_entry + _rr_px(0o040755, 2, ino=1))
    dotdot_rec = _dir_record(root_sector, sector_size, 0x02, b"\x01", _rr_px(0o040755, 2, ino=1))
    meta_rec = _dir_record(
        meta_sector,
        len(meta_data),
        0x00,
        b"META_DAT.;1",
        _rr_px(0o100644, 1, ino=2) + _rr_nm(b"meta-data"),
    )
    user_rec = _dir_record(
        user_sector,
        len(user_data),
        0x00,
        b"USER_DAT.;1",
        _rr_px(0o100644, 1, ino=3) + _rr_nm(b"user-data"),
    )
    root_dir_bytes = (dot_rec + dotdot_rec + meta_rec + user_rec).ljust(sector_size, b"\x00")
    # Compact root directory record inside PVD (34 bytes, no SUSP)
    pvd_root_rec = _dir_record(root_sector, sector_size, 0x02, b"\x00")
    assert len(pvd_root_rec) == 34, f"Unexpected PVD root record len: {len(pvd_root_rec)}"

    l_path = struct.pack("<BBIH", 1, 0, root_sector, 1) + b"\x00\x00"
    m_path = struct.pack(">BBIH", 1, 0, root_sector, 1) + b"\x00\x00"
    path_table_size = len(l_path)

    ts = b"2026121900000000\x00"
    zeros_ts = b"0000000000000000\x00"

    pvd = bytearray(sector_size)
    pvd[0:1] = b"\x01"
    pvd[1:6] = b"CD001"
    pvd[6:7] = b"\x01"
    pvd[8:40] = _strA("LINUX", 32)
    pvd[40:72] = _strA("CIDATA", 32)
    pvd[80:88] = _both_u32(total_sectors)
    pvd[120:124] = _both_u16(1)
    pvd[124:128] = _both_u16(1)
    pvd[128:132] = _both_u16(sector_size)
    pvd[132:140] = _both_u32(path_table_size)
    pvd[140:144] = struct.pack("<I", lpath_sector)
    pvd[144:148] = struct.pack("<I", 0)
    pvd[148:152] = struct.pack(">I", mpath_sector)
    pvd[152:156] = struct.pack(">I", 0)
    pvd[156:190] = pvd_root_rec
    pvd[190:318] = _strA("CIDATA", 128)
    pvd[318:446] = _strA("MEDIACRAFT", 128)
    pvd[446:574] = _strA("MEDIACRAFT", 128)
    pvd[574:702] = _strA("MEDIACRAFT", 128)
    pvd[813:830] = ts
    pvd[830:847] = ts
    pvd[847:864] = zeros_ts
    pvd[864:881] = ts
    pvd[881:882] = b"\x01"

    term = bytearray(sector_size)
    term[0:1] = b"\xff"
    term[1:6] = b"CD001"
    term[6:7] = b"\x01"

    out_path.parent.mkdir(parents=True, exist_ok=True)
    with open(out_path, "wb") as fp:
        fp.write(b"\x00" * (pvd_sector * sector_size))
        fp.write(pvd)
        fp.write(term)
        fp.write(l_path.ljust(sector_size, b"\x00"))
        fp.write(m_path.ljust(sector_size, b"\x00"))
        fp.write(root_dir_bytes)
        fp.write(meta_data.ljust(meta_sectors * sector_size, b"\x00"))
        fp.write(user_data.ljust(user_sectors * sector_size, b"\x00"))
        written_sectors = user_sector + user_sectors
        if total_sectors > written_sectors:
            fp.write(b"\x00" * ((total_sectors - written_sectors) * sector_size))

    # Self-verify using Windows built-in bsdtar (reads ISO9660 + Rock Ridge)
    check = subprocess.run(["tar", "-tf", str(out_path)], capture_output=True, text=True)
    if check.returncode == 0:
        entries = {line.strip().lstrip("./").lower() for line in (check.stdout or "").splitlines() if line.strip()}
        if not any("meta-data" in e or "meta_dat" in e for e in entries) or not any("user-data" in e or "user_dat" in e for e in entries):
            raise RuntimeError(f"cidata.iso verification failed; entries={sorted(entries)}")


def ensure_ssh_keypair() -> tuple[Path, Path]:
    VM_CACHE_DIR.mkdir(parents=True, exist_ok=True)
    if not SSH_KEY_PATH.is_file() or not SSH_PUB_PATH.is_file():
        subprocess.run(
            ["ssh-keygen", "-t", "ed25519", "-N", "", "-C", "mediacraft-playtester", "-f", str(SSH_KEY_PATH)],
            check=True,
            capture_output=True,
            text=True,
        )
    return SSH_KEY_PATH, SSH_PUB_PATH


def make_user_data(pubkey: str) -> bytes:
    script = f"""#cloud-config
hostname: mediacraft-playtester
manage_etc_hosts: true
disable_root: true
ssh_pwauth: false
users:
  - name: {VM_USER}
    sudo: ALL=(ALL) NOPASSWD:ALL
    groups: [sudo, video]
    shell: /bin/bash
    lock_passwd: true
    ssh_authorized_keys:
      - {pubkey.strip()}
runcmd:
  - |
    set -eu
    exec > /var/log/playtester-provision.log 2>&1
    echo "[provision] Starting apt packages..."
    export DEBIAN_FRONTEND=noninteractive
    apt-get update -y
    apt-get install -y --no-install-recommends \\
      xvfb xauth mesa-utils libgl1-mesa-dri libglx-mesa0 libegl1 libgbm1 \\
      libx11-6 libxext6 libxrender1 libxtst6 libxi6 libxrandr2 libxcursor1 libxxf86vm1 \\
      libopenal1 libpulse0 unzip curl rsync ca-certificates tar gzip
    echo "[provision] Installing Temurin JDK 25..."
    if [ ! -x /opt/jdk-25/bin/java ]; then
      mkdir -p /opt/jdk-25
      curl -fSL "{JDK25_URL}" -o /tmp/jdk25.tar.gz
      tar -xzf /tmp/jdk25.tar.gz -C /opt/jdk-25 --strip-components=1
      rm -f /tmp/jdk25.tar.gz
    fi
    ln -sf /opt/jdk-25/bin/java /usr/local/bin/java
    ln -sf /opt/jdk-25/bin/javac /usr/local/bin/javac
    printf 'export JAVA_HOME=/opt/jdk-25\\nexport PATH="/opt/jdk-25/bin:$PATH"\\n' > /etc/profile.d/jdk25.sh
    mkdir -p /home/{VM_USER}/mediacraft /home/{VM_USER}/playtest_out
    chown -R {VM_USER}:{VM_USER} /home/{VM_USER}
    touch {REMOTE_PROVISION_MARKER}
    chown {VM_USER}:{VM_USER} {REMOTE_PROVISION_MARKER}
    echo "[provision] DONE"
"""
    return script.encode("utf-8")


def ssh_cmd(remote_cmd: str, timeout: int = 60, stdin_bytes: bytes | None = None, check: bool = True) -> subprocess.CompletedProcess[bytes]:
    ensure_ssh_keypair()
    null_dev = "NUL" if os.name == "nt" else "/dev/null"
    cmd = [
        "ssh",
        "-i", str(SSH_KEY_PATH),
        "-p", str(SSH_PORT),
        "-o", "StrictHostKeyChecking=no",
        "-o", f"UserKnownHostsFile={null_dev}",
        "-o", "LogLevel=ERROR",
        "-o", "BatchMode=yes",
        "-o", "ConnectTimeout=5",
        f"{VM_USER}@127.0.0.1",
        remote_cmd,
    ]
    return subprocess.run(
        cmd,
        input=stdin_bytes,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        timeout=timeout,
        check=check,
    )


def wait_for_ssh(timeout_s: int = 180) -> None:
    deadline = time.time() + timeout_s
    last_log_t = 0.0
    while time.time() < deadline:
        err_msg = ""
        try:
            r = ssh_cmd("echo SSH_OK", timeout=10, check=False)
            if r.returncode == 0 and b"SSH_OK" in (r.stdout or b""):
                return
            err_msg = (r.stderr or b"").decode("utf-8", errors="replace").strip().replace("\n", " | ")
        except subprocess.TimeoutExpired:
            err_msg = "ssh connect timeout"
        if time.time() - last_log_t >= 25.0:
            print(f"[ssh] waiting: {err_msg or 'no response'}", flush=True)
            last_log_t = time.time()
        time.sleep(3)
    raise TimeoutError(f"Timed out after {timeout_s}s waiting for SSH on 127.0.0.1:{SSH_PORT}")


def download_file(url: str, dst: Path) -> None:
    dst.parent.mkdir(parents=True, exist_ok=True)
    tmp = dst.with_suffix(dst.suffix + ".part")
    req = urllib.request.Request(url, headers={"User-Agent": "MediaCraft-Playtester/1.0"})
    with urllib.request.urlopen(req, timeout=60) as resp, open(tmp, "wb") as out:
        total = int(resp.headers.get("Content-Length") or 0)
        done = 0
        last_pct = -5
        while True:
            chunk = resp.read(1024 * 1024)
            if not chunk:
                break
            out.write(chunk)
            done += len(chunk)
            if total > 0:
                pct = int(done * 100 / total)
                if pct >= last_pct + 10:
                    print(f"[download] {pct}% ({done // (1024*1024)} / {total // (1024*1024)} MB)", flush=True)
                    last_pct = pct
    tmp.replace(dst)


def find_primary_disk_slot(name: str = VM_NAME) -> tuple[str, int, int, str]:
    info = run_vbox("showvminfo", name, "--machinereadable").stdout or ""
    # Find non-emptydrive .vmdk / .vdi attached to any controller
    for line in info.splitlines():
        m = re.match(r'^"([^"]+)-(\d+)-(\d+)"="(.+\.(?:vmdk|vdi))"$', line, flags=re.IGNORECASE)
        if m:
            return m.group(1), int(m.group(2)), int(m.group(3)), m.group(4).replace("\\\\", "\\")
    raise RuntimeError(f"Could not find primary disk slot for VM '{name}'.")


def find_ide_controller(name: str = VM_NAME) -> str:
    info = run_vbox("showvminfo", name, "--machinereadable").stdout or ""
    names: dict[str, str] = {}
    types: dict[str, str] = {}
    for line in info.splitlines():
        mn = re.match(r'^storagecontrollername(\d+)="([^"]+)"$', line)
        if mn:
            names[mn.group(1)] = mn.group(2)
        mt = re.match(r'^storagecontrollertype(\d+)="([^"]+)"$', line)
        if mt:
            types[mt.group(1)] = mt.group(2)
    for idx, ctype in types.items():
        if ctype.lower() in ("piix3", "piix4", "ich6") and idx in names:
            return names[idx]
    for idx, cname in names.items():
        if "ide" in cname.lower():
            return cname
    run_vbox("storagectl", name, "--name", "CIDATA_IDE", "--add", "ide")
    return "CIDATA_IDE"


def attach_cidata_iso(name: str = VM_NAME, iso_path: Path = CIDATA_ISO_PATH) -> None:
    ide_ctrl = find_ide_controller(name)
    run_vbox(
        "storageattach", name,
        "--storagectl", ide_ctrl,
        "--port", "0", "--device", "0",
        "--type", "dvddrive",
        "--medium", str(iso_path),
    )


def configure_nat_and_hw(name: str = VM_NAME) -> None:
    run_vbox(
        "modifyvm", name,
        "--memory", str(VM_RAM_MB),
        "--cpus", str(VM_CPUS),
        "--vram", "16",
        "--graphicscontroller", "vmsvga",
        "--boot1", "disk",
        "--boot2", "none",
        "--boot3", "none",
        "--boot4", "none",
        "--paravirtprovider", "none",
        "--pae", "on",
        "--ioapic", "on",
        "--hpet", "on",
        "--audio-enabled", "off",
        "--uart1", "off",
        "--uart2", "off",
        "--clipboard-mode", "disabled",
        "--drag-and-drop", "disabled",
        "--nic1", "nat",
    )
    for rule_name in ("ssh", "playtest"):
        run_vbox("modifyvm", name, "--natpf1", "delete", rule_name, check=False)
    run_vbox("modifyvm", name, "--natpf1", f"ssh,tcp,127.0.0.1,{SSH_PORT},,22")
    run_vbox("modifyvm", name, "--natpf1", f"playtest,tcp,127.0.0.1,{PLAYTEST_PORT},,{PLAYTEST_PORT}")


def start_vm(wait_ssh: bool = True, timeout_s: int = 180) -> dict[str, Any]:
    state = vm_state()
    if state == "missing":
        raise RuntimeError(f"VM '{VM_NAME}' does not exist yet. Run provision first.")
    if state != "running":
        run_vbox("startvm", VM_NAME, "--type", "headless")
    if wait_ssh:
        wait_for_ssh(timeout_s=timeout_s)
    return {"ok": True, "vm": VM_NAME, "state": vm_state()}


def stop_client(port: int = PLAYTEST_PORT) -> dict[str, Any]:
    import urllib.request as _ur
    try:
        req = _ur.Request(
            f"http://127.0.0.1:{port}/action",
            data=b'{"type":"shutdown"}',
            method="POST",
            headers={"Content-Type": "application/json"},
        )
        with _ur.urlopen(req, timeout=5) as r:
            _ = r.read()
    except Exception:
        pass
    time.sleep(2.5)
    if vm_state() == "running":
        try:
            ssh_cmd(
                "pkill -f 'runPlaytestClient' || true; "
                "pkill -f 'net.fabricmc' || true; "
                "pkill -f 'Xvfb' || true",
                timeout=15,
                check=False,
            )
        except Exception:
            pass
    return {"ok": True, "vm": VM_NAME}


def stop_vm(poweroff: bool = False) -> dict[str, Any]:
    state = vm_state()
    if state == "missing":
        return {"ok": True, "vm": VM_NAME, "state": "missing"}
    if state == "running":
        stop_client()
        if poweroff:
            run_vbox("controlvm", VM_NAME, "acpipowerbutton", check=False)
            deadline = time.time() + 45
            while time.time() < deadline and vm_state() == "running":
                time.sleep(2)
            if vm_state() == "running":
                run_vbox("controlvm", VM_NAME, "poweroff", check=False)
        else:
            run_vbox("controlvm", VM_NAME, "savestate", check=False)
    return {"ok": True, "vm": VM_NAME, "state": vm_state()}


def provision(keep_ova: bool = False) -> dict[str, Any]:
    VM_CACHE_DIR.mkdir(parents=True, exist_ok=True)
    _, pub_path = ensure_ssh_keypair()
    pubkey = pub_path.read_text(encoding="utf-8").strip()

    meta_data = b"instance-id: mediacraft-playtester-003\nlocal-hostname: mediacraft-playtester\n"
    user_data = make_user_data(pubkey)
    build_cidata_iso(CIDATA_ISO_PATH, meta_data, user_data)
    print(f"[provision] Built and verified {CIDATA_ISO_PATH}", flush=True)

    if not vm_exists(VM_NAME):
        if not OVA_PATH.is_file() or OVA_PATH.stat().st_size < 100_000_000:
            print(f"[provision] Downloading Ubuntu 24.04 Cloud OVA...", flush=True)
            download_file(UBUNTU_OVA_URL, OVA_PATH)
        print(f"[provision] Importing OVA as '{VM_NAME}'...", flush=True)
        run_vbox("import", str(OVA_PATH), "--vsys", "0", "--vmname", VM_NAME)

        ctrl, port, dev, disk_path = find_primary_disk_slot(VM_NAME)
        print(f"[provision] Primary disk at {ctrl} ({port},{dev}): {disk_path}", flush=True)
        if disk_path.lower().endswith(".vmdk"):
            vdi_path = str(Path(disk_path).with_suffix(".vdi"))
            if not Path(vdi_path).is_file():
                print(f"[provision] Converting VMDK -> dynamic {VM_DISK_MB}MB VDI...", flush=True)
                run_vbox("clonemedium", "disk", disk_path, vdi_path, "--format", "VDI")
            run_vbox("modifymedium", "disk", vdi_path, "--resize", str(VM_DISK_MB))
            run_vbox("storageattach", VM_NAME, "--storagectl", ctrl, "--port", str(port), "--device", str(dev), "--type", "hdd", "--medium", vdi_path)
            run_vbox("closemedium", "disk", disk_path, "--delete", check=False)

        # Attach cloud-init NoCloud ISO on existing (or newly created) IDE controller
        attach_cidata_iso(VM_NAME, CIDATA_ISO_PATH)
        configure_nat_and_hw(VM_NAME)
    else:
        print(f"[provision] VM '{VM_NAME}' already exists; ensuring config & running state.", flush=True)
        if vm_state() in ("poweroff", "aborted"):
            attach_cidata_iso(VM_NAME, CIDATA_ISO_PATH)
            configure_nat_and_hw(VM_NAME)

    if vm_state() != "running":
        print(f"[provision] Starting '{VM_NAME}' headlessly (zero desktop windows)...", flush=True)
        run_vbox("startvm", VM_NAME, "--type", "headless")

    print("[provision] Waiting for SSH (cloud-init first boot takes ~1-3 min)...", flush=True)
    wait_for_ssh(timeout_s=300)

    print("[provision] Waiting for packages + Temurin JDK 25 setup...", flush=True)
    deadline = time.time() + 720
    last_log_t = 0.0
    while time.time() < deadline:
        res = ssh_cmd(f"test -f {REMOTE_PROVISION_MARKER} && echo READY || echo BUSY", timeout=20, check=False)
        if b"READY" in (res.stdout or b""):
            break
        if time.time() - last_log_t >= 20.0:
            tail = ssh_cmd("tail -n 3 /var/log/playtester-provision.log 2>/dev/null || cloud-init status 2>/dev/null || true", timeout=15, check=False)
            msg = (tail.stdout or b"").decode("utf-8", errors="replace").strip().replace("\n", " | ")
            print(f"[provision] still working: {msg or 'waiting...'}", flush=True)
            last_log_t = time.time()
        time.sleep(5)
    else:
        tail = ssh_cmd("tail -n 40 /var/log/playtester-provision.log 2>/dev/null || true", timeout=15, check=False)
        raise TimeoutError("Provisioning timed out:\n" + (tail.stdout or b"").decode("utf-8", errors="replace"))

    ver = ssh_cmd("/opt/jdk-25/bin/java -version 2>&1", timeout=20).stdout.decode("utf-8", errors="replace").strip()
    glx = ssh_cmd(
        "xvfb-run -a env LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe MESA_GL_VERSION_OVERRIDE=4.5 glxinfo -B 2>&1 | head -n 15",
        timeout=30,
    ).stdout.decode("utf-8", errors="replace").strip()

    if not keep_ova and OVA_PATH.is_file():
        try:
            OVA_PATH.unlink()
            print("[provision] Cleaned up cached OVA to save disk space.", flush=True)
        except OSError:
            pass

    return {
        "ok": True,
        "vm": VM_NAME,
        "state": vm_state(),
        "javaVersion": ver,
        "glxInfo": glx,
    }


def sync_repo() -> dict[str, Any]:
    buf = io.BytesIO()
    include_roots = [
        "build.gradle",
        "settings.gradle",
        "gradle.properties",
        "gradlew",
        "LICENSE",
        "gradle",
        "src",
        "packaging",
        "tools/playtester",
    ]
    exclude_parts = {"artifacts", "__pycache__", ".git", ".gradle", "build", "run", ".idea"}
    file_count = 0
    with tarfile.open(fileobj=buf, mode="w:gz") as tf:
        for rel in include_roots:
            p = REPO_ROOT / rel
            if not p.exists():
                continue
            if p.is_file():
                data = p.read_bytes()
                if rel == "gradlew":
                    data = data.replace(b"\r\n", b"\n")
                info = tarfile.TarInfo(name=rel.replace("\\", "/"))
                info.size = len(data)
                info.mode = 0o755 if rel == "gradlew" else 0o644
                tf.addfile(info, io.BytesIO(data))
                file_count += 1
            else:
                for sub in p.rglob("*"):
                    if not sub.is_file():
                        continue
                    rel_sub = sub.relative_to(REPO_ROOT)
                    if any(part in exclude_parts for part in rel_sub.parts):
                        continue
                    data = sub.read_bytes()
                    if sub.suffix in (".sh", ".py", ".gradle", ".properties"):
                        data = data.replace(b"\r\n", b"\n")
                    info = tarfile.TarInfo(name=rel_sub.as_posix())
                    info.size = len(data)
                    info.mode = 0o755 if sub.suffix in (".sh", ".py") else 0o644
                    tf.addfile(info, io.BytesIO(data))
                    file_count += 1

    payload = buf.getvalue()
    remote = (
        f"mkdir -p {REMOTE_REPO} && "
        f"rm -rf {REMOTE_REPO}/src {REMOTE_REPO}/packaging {REMOTE_REPO}/tools/playtester && "
        f"tar -xzf - -C {REMOTE_REPO} && "
        f"chmod +x {REMOTE_REPO}/gradlew"
    )
    res = ssh_cmd(remote, timeout=120, stdin_bytes=payload, check=False)
    if res.returncode != 0:
        raise RuntimeError(f"sync failed: {res.stderr.decode('utf-8', errors='replace')}")
    return {"ok": True, "filesSynced": file_count, "bytes": len(payload)}


def start_client(port: int = PLAYTEST_PORT, timeout_s: int = 420) -> dict[str, Any]:
    import urllib.request as _ur

    # Fast reuse if already healthy
    try:
        with _ur.urlopen(f"http://127.0.0.1:{port}/health", timeout=2) as r:
            health = json.loads(r.read().decode("utf-8"))
            if health.get("ok"):
                return {"ok": True, "alreadyRunning": True, "backend": "vbox", "vm": VM_NAME, "health": health}
    except Exception:
        pass

    if not vm_exists(VM_NAME):
        raise RuntimeError(f"VM '{VM_NAME}' not provisioned yet. Run `vm-provision` first.")
    start_vm(wait_ssh=True)
    sync_info = sync_repo()
    stop_client(port=port)

    launch_script = (
        f"cd {REMOTE_REPO} && "
        f"setsid -f xvfb-run -a -s '-screen 0 1280x720x24' "
        f"env JAVA_HOME=/opt/jdk-25 PATH=/opt/jdk-25/bin:$PATH "
        f"LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe "
        f"MESA_GL_VERSION_OVERRIDE=4.5 MESA_GLSL_VERSION_OVERRIDE=450 "
        f"ALSOFT_DRIVERS=null SDL_AUDIODRIVER=dummy "
        f"./gradlew runPlaytestClient --no-daemon "
        f"-Dmediacraft.playtest.port={port} -Dmediacraft.playtest.bind=0.0.0.0 "
        f"> {REMOTE_LOG} 2>&1 < /dev/null; echo LAUNCHED"
    )
    ssh_cmd(launch_script, timeout=30)

    deadline = time.time() + timeout_s
    while time.time() < deadline:
        try:
            with _ur.urlopen(f"http://127.0.0.1:{port}/health", timeout=2) as r:
                health = json.loads(r.read().decode("utf-8"))
                if health.get("ok"):
                    return {
                        "ok": True,
                        "backend": "vbox",
                        "vm": VM_NAME,
                        "port": port,
                        "synced": sync_info,
                        "health": health,
                    }
        except Exception:
            pass
        # Check if gradle/java exited unexpectedly
        if int(time.time()) % 10 == 0:
            chk = ssh_cmd("pgrep -f 'runPlaytestClient|xvfb-run|net.fabricmc' >/dev/null && echo ALIVE || echo DEAD", timeout=10, check=False)
            if b"DEAD" in (chk.stdout or b""):
                tail = ssh_cmd(f"tail -c 3500 {REMOTE_LOG} 2>/dev/null || true", timeout=10, check=False)
                return {
                    "ok": False,
                    "backend": "vbox",
                    "error": "Playtest client exited early inside VM.",
                    "logTail": (tail.stdout or b"").decode("utf-8", errors="replace"),
                }
        time.sleep(2.0)

    tail = ssh_cmd(f"tail -c 3000 {REMOTE_LOG} 2>/dev/null || true", timeout=10, check=False)
    return {
        "ok": False,
        "backend": "vbox",
        "error": f"Timed out after {timeout_s}s waiting for playtest bridge in VM.",
        "logTail": (tail.stdout or b"").decode("utf-8", errors="replace"),
    }


def pull_dir(remote_dir: str, local_dir: Path) -> int:
    local_dir.mkdir(parents=True, exist_ok=True)
    res = ssh_cmd(f"tar -czf - -C '{remote_dir}' .", timeout=120, check=False)
    if res.returncode != 0:
        raise RuntimeError(f"pull_dir failed: {res.stderr.decode('utf-8', errors='replace')}")
    count = 0
    with tarfile.open(fileobj=io.BytesIO(res.stdout), mode="r:gz") as tf:
        for member in tf.getmembers():
            if not member.isfile():
                continue
            name = member.name.lstrip("./")
            target = (local_dir / name).resolve()
            if local_dir.resolve() not in target.parents and target != local_dir.resolve():
                continue
            target.parent.mkdir(parents=True, exist_ok=True)
            extracted = tf.extractfile(member)
            if extracted is not None:
                target.write_bytes(extracted.read())
                count += 1
    return count


def pull_file(remote_file: str, local_file: Path) -> None:
    local_file.parent.mkdir(parents=True, exist_ok=True)
    res = ssh_cmd(f"cat '{remote_file}'", timeout=60, check=False)
    if res.returncode != 0:
        raise RuntimeError(f"pull_file failed: {res.stderr.decode('utf-8', errors='replace')}")
    local_file.write_bytes(res.stdout)


def status(port: int = PLAYTEST_PORT) -> dict[str, Any]:
    import urllib.request as _ur

    st = vm_state()
    ssh_ok = False
    if st == "running":
        try:
            r = ssh_cmd("echo SSH_OK", timeout=6, check=False)
            ssh_ok = r.returncode == 0 and b"SSH_OK" in (r.stdout or b"")
        except Exception:
            ssh_ok = False
    bridge_ok = False
    health: dict[str, Any] = {}
    if st == "running":
        try:
            with _ur.urlopen(f"http://127.0.0.1:{port}/health", timeout=2) as r:
                health = json.loads(r.read().decode("utf-8"))
                bridge_ok = bool(health.get("ok"))
        except Exception:
            pass
    return {
        "ok": True,
        "vm": VM_NAME,
        "vmState": st,
        "sshOk": ssh_ok,
        "bridgeOk": bridge_ok,
        "health": health,
    }


def main() -> int:
    parser = argparse.ArgumentParser(description="MediaCraft headless VirtualBox VM manager")
    sub = parser.add_subparsers(dest="command", required=True)

    p_prov = sub.add_parser("provision")
    p_prov.add_argument("--keep-ova", action="store_true")

    sub.add_parser("start-vm")

    p_stop = sub.add_parser("stop-vm")
    p_stop.add_argument("--poweroff", action="store_true")

    p_stat = sub.add_parser("status")
    p_stat.add_argument("--port", type=int, default=PLAYTEST_PORT)

    sub.add_parser("sync")

    p_sc = sub.add_parser("start-client")
    p_sc.add_argument("--port", type=int, default=PLAYTEST_PORT)
    p_sc.add_argument("--timeout", type=int, default=420)

    p_stc = sub.add_parser("stop-client")
    p_stc.add_argument("--port", type=int, default=PLAYTEST_PORT)

    p_pd = sub.add_parser("pull-dir")
    p_pd.add_argument("remote_dir")
    p_pd.add_argument("local_dir")

    p_pf = sub.add_parser("pull-file")
    p_pf.add_argument("remote_file")
    p_pf.add_argument("local_file")

    args = parser.parse_args()
    if args.command == "provision":
        out = provision(keep_ova=args.keep_ova)
    elif args.command == "start-vm":
        out = start_vm()
    elif args.command == "stop-vm":
        out = stop_vm(poweroff=args.poweroff)
    elif args.command == "status":
        out = status(port=args.port)
    elif args.command == "sync":
        out = sync_repo()
    elif args.command == "start-client":
        out = start_client(port=args.port, timeout_s=args.timeout)
    elif args.command == "stop-client":
        out = stop_client(port=args.port)
    elif args.command == "pull-dir":
        n = pull_dir(args.remote_dir, Path(args.local_dir))
        out = {"ok": True, "filesPulled": n}
    elif args.command == "pull-file":
        pull_file(args.remote_file, Path(args.local_file))
        out = {"ok": True, "localFile": args.local_file}
    else:
        return 1

    print(json.dumps(out, indent=2))
    return 0 if out.get("ok") else 1


if __name__ == "__main__":
    sys.exit(main())
