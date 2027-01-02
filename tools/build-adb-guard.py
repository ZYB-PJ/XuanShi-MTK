#!/usr/bin/env python3
"""Build the deterministic XuanShi ADB guard module ZIP.

The same ZIP is shipped as the APK asset installed by Magisk and embedded
inside the Magisk-patched boot ramdisk for direct boot-time loading.
"""

from __future__ import annotations

import hashlib
import pathlib
import sys
import zipfile


ROOT = pathlib.Path(__file__).resolve().parent.parent
SOURCE = ROOT / "tools" / "adb-guard-module"
OUTPUTS = (
    ROOT / "app" / "src" / "main" / "assets" / "adb" / "xuanshi_adb_guard.zip",
    ROOT / "dist" / "XuanShi-ADB-Guard-v3.2.0.zip",
)
ENTRIES = (
    "module.prop",
    "boot_payload.sh",
    "post-fs-data.sh",
    "service.sh",
    "customize.sh",
    "README.md",
    "frameworkguard-module.zip",
    "lsposed-downloader.dex",
    "install-agent.dex",
)
EXECUTABLE = {"boot_payload.sh", "post-fs-data.sh", "service.sh", "customize.sh"}
BINARY = {"frameworkguard-module.zip", "lsposed-downloader.dex", "install-agent.dex"}
FIXED_TIME = (2027, 1, 1, 0, 0, 0)


def build_with_zipfile() -> bytes:
    """Robust deterministic builder; local members are written in ENTRIES order."""
    import io

    out = io.BytesIO()
    with zipfile.ZipFile(out, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        for name in ENTRIES:
            if not (SOURCE / name).is_file():
                raise SystemExit(f"missing module source: {SOURCE / name}")
            data = (SOURCE / name).read_bytes()
            if name not in BINARY and b"\r\n" in data:
                raise SystemExit(f"CRLF found in {name}; Android shell scripts must use LF")
            if name not in BINARY and name.endswith(".sh") and not data.startswith(b"#!/"):
                raise SystemExit(f"missing shebang in {name}")
            info = zipfile.ZipInfo(name, date_time=FIXED_TIME)
            info.create_system = 3
            info.compress_type = zipfile.ZIP_DEFLATED
            info.external_attr = ((0o100755 if name in EXECUTABLE else 0o100644) << 16)
            z.writestr(info, data, compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)
    return out.getvalue()


def main() -> int:
    data = build_with_zipfile()
    for output in OUTPUTS:
        output.parent.mkdir(parents=True, exist_ok=True)
        output.write_bytes(data)
        print(f"{output.relative_to(ROOT)}: {len(data)} bytes")
    print("sha256:", hashlib.sha256(data).hexdigest().upper())
    print("entries:", ", ".join(ENTRIES))
    return 0


if __name__ == "__main__":
    sys.exit(main())
