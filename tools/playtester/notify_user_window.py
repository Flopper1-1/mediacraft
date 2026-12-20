#!/usr/bin/env python3
"""Native Windows completion & user-input dialog for the MediaCraft AI Playtester."""

from __future__ import annotations

import argparse
import json
import os
import sys
import tkinter as tk
from pathlib import Path
from tkinter import scrolledtext

try:
    import winsound
except ImportError:
    winsound = None


def build_ui(
    root: tk.Tk,
    title: str,
    status: str,
    summary_text: str,
    screenshots_dir: str | None,
    result_holder: dict[str, str],
) -> None:
    root.title(title)
    root.geometry("780x580")
    root.minsize(640, 460)
    bg = "#141820"
    card = "#1D2330"
    fg = "#EEF2F7"
    muted = "#9AA6B8"
    root.configure(bg=bg)

    if status == "passed":
        banner_bg, banner_fg, banner_txt = "#1E4631", "#A8F5C8", "PLAYTEST COMPLETE — READY FOR PRE-RELEASE"
    elif status == "issues_remaining":
        banner_bg, banner_fg, banner_txt = "#533519", "#FFD299", "PLAYTEST COMPLETE — REVIEW REMAINING ISSUES"
    else:
        banner_bg, banner_fg, banner_txt = "#1E3354", "#A6D4FF", "MEDIACRAFT PLAYTESTER — INPUT NEEDED"

    banner = tk.Frame(root, bg=banner_bg, padx=16, pady=12)
    banner.pack(fill=tk.X)
    tk.Label(
        banner,
        text=banner_txt,
        bg=banner_bg,
        fg=banner_fg,
        font=("Segoe UI", 12, "bold"),
        anchor="w",
    ).pack(fill=tk.X)

    # Summary area
    body = tk.Frame(root, bg=bg, padx=16, pady=10)
    body.pack(fill=tk.BOTH, expand=True)

    header_row = tk.Frame(body, bg=bg)
    header_row.pack(fill=tk.X, pady=(0, 6))
    tk.Label(
        header_row,
        text="Playtest & Auto-Fix Summary",
        bg=bg,
        fg=fg,
        font=("Segoe UI", 10, "bold"),
    ).pack(side=tk.LEFT)

    if screenshots_dir and Path(screenshots_dir).is_dir():
        def open_shots() -> None:
            try:
                if os.name == "nt":
                    os.startfile(screenshots_dir)
            except Exception:
                pass

        tk.Button(
            header_row,
            text="Open Screenshots Folder",
            command=open_shots,
            bg="#2E374A",
            fg=fg,
            activebackground="#3D4963",
            activeforeground=fg,
            relief=tk.FLAT,
            padx=10,
            pady=4,
            font=("Segoe UI", 9),
        ).pack(side=tk.RIGHT)

    summary_box = scrolledtext.ScrolledText(
        body,
        wrap=tk.WORD,
        bg=card,
        fg=fg,
        insertbackground=fg,
        font=("Consolas", 9),
        relief=tk.FLAT,
        padx=10,
        pady=8,
    )
    summary_box.pack(fill=tk.BOTH, expand=True)
    summary_box.insert("1.0", summary_text)
    summary_box.configure(state=tk.DISABLED)

    # User input box
    tk.Label(
        body,
        text="Optional instructions / feedback for Gemini (or notes for the next pre-release):",
        bg=bg,
        fg=muted,
        font=("Segoe UI", 9),
        anchor="w",
    ).pack(fill=tk.X, pady=(10, 4))

    input_box = tk.Text(
        body,
        height=4,
        wrap=tk.WORD,
        bg=card,
        fg=fg,
        insertbackground=fg,
        font=("Segoe UI", 10),
        relief=tk.FLAT,
        padx=8,
        pady=6,
    )
    input_box.pack(fill=tk.X)

    def choose(action: str) -> None:
        result_holder["action"] = action
        result_holder["user_input"] = input_box.get("1.0", tk.END).strip()
        root.destroy()

    # Action buttons
    btn_row = tk.Frame(root, bg=bg, padx=16, pady=12)
    btn_row.pack(fill=tk.X)

    tk.Button(
        btn_row,
        text="Upload as New Pre-Release",
        command=lambda: choose("upload_prerelease"),
        bg="#26734D",
        fg="#FFFFFF",
        activebackground="#2F8F5F",
        activeforeground="#FFFFFF",
        relief=tk.FLAT,
        padx=14,
        pady=8,
        font=("Segoe UI", 9, "bold"),
    ).pack(side=tk.LEFT, padx=(0, 8))

    tk.Button(
        btn_row,
        text="Send Instructions to AI",
        command=lambda: choose("prompt_ai"),
        bg="#2A5B9E",
        fg="#FFFFFF",
        activebackground="#3672C4",
        activeforeground="#FFFFFF",
        relief=tk.FLAT,
        padx=14,
        pady=8,
        font=("Segoe UI", 9, "bold"),
    ).pack(side=tk.LEFT, padx=(0, 8))

    tk.Button(
        btn_row,
        text="Run Another Playtest",
        command=lambda: choose("retest"),
        bg="#3D465A",
        fg=fg,
        activebackground="#4E5973",
        activeforeground=fg,
        relief=tk.FLAT,
        padx=12,
        pady=8,
        font=("Segoe UI", 9),
    ).pack(side=tk.LEFT, padx=(0, 8))

    tk.Button(
        btn_row,
        text="Close / Done",
        command=lambda: choose("close"),
        bg="#2C3240",
        fg=muted,
        activebackground="#3B4254",
        activeforeground=fg,
        relief=tk.FLAT,
        padx=12,
        pady=8,
        font=("Segoe UI", 9),
    ).pack(side=tk.RIGHT)

    root.protocol("WM_DELETE_WINDOW", lambda: choose("close"))


def main() -> int:
    parser = argparse.ArgumentParser(description="MediaCraft playtest completion dialog")
    parser.add_argument("--title", default="MediaCraft Playtester")
    parser.add_argument("--status", choices=["passed", "issues_remaining", "ready"], default="ready")
    parser.add_argument("--summary-file")
    parser.add_argument("--screenshots-dir")
    parser.add_argument("--result-file")
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args()

    summary_text = "No summary file provided."
    if args.summary_file and Path(args.summary_file).is_file():
        summary_text = Path(args.summary_file).read_text(encoding="utf-8", errors="replace")

    result_holder: dict[str, str] = {"action": "close", "user_input": ""}

    root = tk.Tk()
    if args.self_test:
        root.withdraw()
        build_ui(root, args.title, args.status, summary_text, args.screenshots_dir, result_holder)
        root.update_idletasks()
        root.destroy()
        print(json.dumps({"ok": True, "selfTest": True}))
        return 0

    build_ui(root, args.title, args.status, summary_text, args.screenshots_dir, result_holder)
    root.update_idletasks()
    sw, sh = root.winfo_screenwidth(), root.winfo_screenheight()
    w, h = root.winfo_width(), root.winfo_height()
    root.geometry(f"+{(sw - w) // 2}+{(sh - h) // 2}")
    root.attributes("-topmost", True)
    root.after(400, lambda: root.attributes("-topmost", False))
    root.lift()
    root.focus_force()
    if winsound is not None:
        try:
            winsound.MessageBeep(winsound.MB_ICONASTERISK)
        except Exception:
            pass
    root.mainloop()

    payload = json.dumps(result_holder, indent=2)
    if args.result_file:
        Path(args.result_file).write_text(payload, encoding="utf-8")
    print(payload)
    return 0


if __name__ == "__main__":
    sys.exit(main())
