#!/usr/bin/env python3
"""XuanShi ADB Installer for Windows.

One job only: connect a USB or wireless ADB device and install an APK with the
bundled official Android platform-tools adb.exe. No MTK, Fastboot or root code
is needed or included.
"""

from __future__ import annotations

import os
import queue
import shutil
import subprocess
import sys
import threading
import tkinter as tk
from tkinter import filedialog, messagebox, ttk


APP_VERSION = "1.0.0"
CREATE_NO_WINDOW = getattr(subprocess, "CREATE_NO_WINDOW", 0)


def resource(*parts: str) -> str:
    base = getattr(sys, "_MEIPASS", os.path.dirname(os.path.abspath(__file__)))
    return os.path.join(base, *parts)


def adb_path() -> str:
    bundled = resource("platform-tools", "adb.exe")
    if os.path.isfile(bundled):
        return bundled
    return shutil.which("adb") or "adb.exe"


class AdbInstaller(tk.Tk):
    BG = "#0d1320"
    CARD = "#171f31"
    FIELD = "#0f1727"
    TEXT = "#e7eef9"
    MUTED = "#8fa0b8"
    CYAN = "#28d7f2"
    MINT = "#46e5a2"
    AMBER = "#f6bb55"

    def __init__(self) -> None:
        super().__init__()
        self.title(f"玄石 ADB 安装器 v{APP_VERSION}")
        self.geometry("820x610")
        self.minsize(720, 540)
        self.configure(bg=self.BG)
        self.events: queue.Queue = queue.Queue()
        self.busy = False
        self._after_done: str | None = None
        self.adb = adb_path()
        self.adb_cwd = os.path.dirname(self.adb) if os.path.dirname(self.adb) else None
        self._style()
        self._ui()
        self.after(80, self._poll)
        self.log("玄石 ADB 安装器已启动。仅用于通过 USB/无线 ADB 安装 APK，不需要 Root。")
        self.log(f"ADB：{self.adb}")
        self.after(200, self.refresh_devices)

    def _style(self) -> None:
        style = ttk.Style(self)
        try:
            style.theme_use("clam")
        except tk.TclError:
            pass
        style.configure("TFrame", background=self.CARD)
        style.configure("TLabel", background=self.CARD, foreground=self.TEXT,
                        font=("Microsoft YaHei UI", 10))
        style.configure("Muted.TLabel", background=self.CARD, foreground=self.MUTED,
                        font=("Microsoft YaHei UI", 9))
        style.configure("TButton", background="#263650", foreground=self.TEXT,
                        padding=(12, 8), font=("Microsoft YaHei UI", 10))
        style.map("TButton", background=[("active", "#354b6c")])
        style.configure("Accent.TButton", background="#127f66", foreground="#ffffff",
                        font=("Microsoft YaHei UI", 11, "bold"))
        style.map("Accent.TButton", background=[("active", "#189b7c")])
        style.configure("TCombobox", fieldbackground=self.FIELD, foreground=self.TEXT, padding=5)
        style.configure("TEntry", fieldbackground=self.FIELD, foreground=self.TEXT, padding=6)

    def _ui(self) -> None:
        top = tk.Frame(self, bg=self.BG)
        top.pack(fill="x", padx=20, pady=(18, 10))
        tk.Label(top, text="玄石 ADB 安装器", bg=self.BG, fg=self.CYAN,
                 font=("Microsoft YaHei UI", 22, "bold")).pack(side="left")
        tk.Label(top, text="USB / 无线 ADB  ·  仅安装 APK", bg=self.BG, fg=self.MUTED,
                 font=("Microsoft YaHei UI", 10)).pack(side="left", padx=14, pady=(10, 0))
        tk.Label(top, text=f"v{APP_VERSION} · 无需 Root", bg=self.BG, fg=self.MINT,
                 font=("Microsoft YaHei UI", 9, "bold")).pack(side="right", pady=(10, 0))

        card = ttk.Frame(self, padding=18)
        card.pack(fill="x", padx=20, pady=(0, 12))

        ttk.Label(card, text="① 选择通过 USB 调试或无线 ADB 已连接的设备", font=("Microsoft YaHei UI", 11, "bold")).pack(anchor="w")
        row = ttk.Frame(card)
        row.pack(fill="x", pady=(9, 0))
        ttk.Label(row, text="设备").pack(side="left")
        self.device = tk.StringVar()
        self.combo = ttk.Combobox(row, textvariable=self.device, state="readonly", width=46)
        self.combo.pack(side="left", padx=10)
        ttk.Button(row, text="刷新设备", command=self.refresh_devices).pack(side="left")

        row = ttk.Frame(card)
        row.pack(fill="x", pady=(14, 0))
        ttk.Label(row, text="无线地址").pack(side="left")
        self.wireless = ttk.Entry(row, width=34)
        self.wireless.insert(0, "192.168.1.100:5555")
        self.wireless.pack(side="left", padx=10)
        ttk.Button(row, text="连接无线 ADB", command=self.connect_wireless).pack(side="left")
        ttk.Label(row, style="Muted.TLabel", text="支持 IP 或 IP:端口").pack(side="left", padx=10)

        ttk.Label(card, style="Muted.TLabel", justify="left", wraplength=740, text=(
            "USB：目标手机打开开发者选项 → USB 调试，插线后在手机屏幕允许本电脑的调试公钥，再点“刷新设备”。\n"
            "无线：填写目标“无线调试”显示的 IP:端口，点“连接无线 ADB”，成功后设备会出现在上方列表。"
        )).pack(anchor="w", pady=(14, 0))

        card2 = ttk.Frame(self, padding=18)
        card2.pack(fill="x", padx=20, pady=(0, 12))
        ttk.Label(card2, text="② 选择 APK 并安装", font=("Microsoft YaHei UI", 11, "bold")).pack(anchor="w")
        ttk.Button(card2, text="选择 APK 文件并安装", style="Accent.TButton",
                   command=self.install_apk).pack(anchor="w", pady=(12, 0))
        self.status = tk.StringVar(value="就绪")
        tk.Label(card2, textvariable=self.status, bg=self.CARD, fg=self.MINT,
                 font=("Microsoft YaHei UI", 10, "bold")).pack(anchor="w", pady=(12, 0))
        ttk.Label(card2, style="Muted.TLabel", wraplength=740, justify="left", text=(
            "使用 adb install -r -t -d：保留数据重装，允许测试包与版本降级。安装仍可能被目标系统的签名、"
            "空间、ABI 或安全策略拒绝；日志会显示 adb 的原始结果。"
        )).pack(anchor="w", pady=(8, 0))

        log_box = tk.Frame(self, bg=self.BG)
        log_box.pack(fill="both", expand=True, padx=20, pady=(0, 16))
        tk.Label(log_box, text="日志", bg=self.BG, fg=self.MUTED,
                 font=("Microsoft YaHei UI", 9, "bold")).pack(anchor="w")
        self.log_text = tk.Text(log_box, height=11, bg="#080c14", fg="#cbd8ea", relief="flat",
                                insertbackground=self.TEXT, font=("Consolas", 9), wrap="word")
        self.log_text.pack(fill="both", expand=True, pady=(4, 0))
        self.log_text.configure(state="disabled")

    def log(self, text: str) -> None:
        self.log_text.configure(state="normal")
        self.log_text.insert("end", text.rstrip() + "\n")
        self.log_text.see("end")
        self.log_text.configure(state="disabled")

    def _poll(self) -> None:
        try:
            while True:
                kind, payload = self.events.get_nowait()
                if kind == "log":
                    self.log(payload)
                elif kind == "devices":
                    self._set_devices(payload)
                elif kind == "status":
                    self.status.set(payload)
                elif kind == "done":
                    self.busy = False
                    if self._after_done == "refresh":
                        self._after_done = None
                        self.after(120, self.refresh_devices)
        except queue.Empty:
            pass
        self.after(80, self._poll)

    def _run(self, args: list[str], title: str, after: str | None = None, timeout: int = 600) -> None:
        if self.busy:
            messagebox.showinfo("正在执行", "上一个 ADB 命令尚未完成，请稍候。")
            return
        self.busy = True
        self._after_done = after
        cmd = [self.adb] + args
        self.log(f"\n$ adb {' '.join(args)}")
        self.status.set(f"{title}…")

        def worker() -> None:
            try:
                proc = subprocess.run(cmd, cwd=self.adb_cwd, capture_output=True, text=True,
                                      encoding="utf-8", errors="replace", timeout=timeout,
                                      creationflags=CREATE_NO_WINDOW)
                out = ((proc.stdout or "") + (proc.stderr or "")).strip()
                if out:
                    self.events.put(("log", out))
                self.events.put(("log", f"[{title}] exit={proc.returncode}"))
                self.events.put(("status", f"{title}完成" if proc.returncode == 0 else f"{title}失败，查看日志"))
            except FileNotFoundError:
                self.events.put(("log", f"找不到 adb：{self.adb}"))
                self.events.put(("status", "未找到 ADB"))
            except subprocess.TimeoutExpired:
                self.events.put(("log", f"[{title}] 超时"))
                self.events.put(("status", f"{title}超时"))
            except Exception as exc:  # noqa: BLE001
                self.events.put(("log", f"[{title}] 错误：{exc}"))
                self.events.put(("status", f"{title}错误"))
            finally:
                self.events.put(("done", ""))

        threading.Thread(target=worker, daemon=True).start()

    def refresh_devices(self) -> None:
        self._run(["devices", "-l"], "刷新设备")

    def _set_devices(self, out: str) -> None:
        serials = []
        for line in out.splitlines():
            parts = line.split()
            if len(parts) >= 2 and parts[1] in {"device", "unauthorized", "offline"}:
                serials.append(parts[0])
            if len(parts) >= 2 and parts[1] == "unauthorized":
                self.log("设备未授权：请在目标手机屏幕允许 USB 调试公钥。")
        self.combo["values"] = serials
        if serials and self.device.get() not in serials:
            self.device.set(serials[0])
        if not serials:
            self.device.set("")

    def connect_wireless(self) -> None:
        address = self.wireless.get().strip()
        if not address:
            messagebox.showwarning("缺少地址", "请输入目标 IP 或 IP:端口。")
            return
        if ":" not in address:
            address += ":5555"
        self._run(["connect", address], "连接无线 ADB", after="refresh")

    def install_apk(self) -> None:
        serial = self.device.get().strip()
        if not serial:
            messagebox.showwarning("没有设备", "请先连接并刷新 ADB 设备。")
            return
        path = filedialog.askopenfilename(
            title="选择要安装的 APK",
            filetypes=[("Android APK", "*.apk"), ("所有文件", "*.*")],
        )
        if not path:
            return
        if not os.path.isfile(path):
            messagebox.showerror("文件不存在", path)
            return
        self._run(["-s", serial, "install", "-r", "-t", "-d", path], "安装 APK", after="refresh", timeout=900)


if __name__ == "__main__":
    AdbInstaller().mainloop()
