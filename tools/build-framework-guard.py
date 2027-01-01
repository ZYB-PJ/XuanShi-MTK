#!/usr/bin/env python3
"""Build the XuanShi Framework Guard Magisk module ZIP.

The APK is built by Gradle in :frameworkguard:assembleRelease. This script packages
it as a Magisk system app module. The resulting ZIP is also copied into the ADB
guard module sources so the boot-resident ADB guard can stage it once.
"""

from __future__ import annotations

import hashlib
import pathlib
import sys
import zipfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
SOURCE = ROOT / "tools" / "framework-guard-module"
APK = ROOT / "frameworkguard" / "build" / "outputs" / "apk" / "release" / "frameworkguard-release.apk"
OUTPUTS = (
    ROOT / "dist" / "XuanShi-FrameworkGuard-v1.1.1.zip",
    ROOT / "tools" / "adb-guard-module" / "frameworkguard-module.zip",
)
FIXED_TIME = (2027, 1, 1, 0, 0, 0)


def entry(info: zipfile.ZipInfo, data: bytes, mode: int, z: zipfile.ZipFile) -> None:
    info.create_system = 3
    info.compress_type = zipfile.ZIP_DEFLATED
    info.external_attr = (mode << 16)
    z.writestr(info, data, compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)


def main() -> int:
    if not APK.is_file():
        raise SystemExit(f"missing frameworkguard APK: {APK}; run :frameworkguard:assembleRelease first")
    import io

    out = io.BytesIO()
    with zipfile.ZipFile(out, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        for name, mode in (("module.prop", 0o100644), ("customize.sh", 0o100755),
                           ("action.sh", 0o100755), ("README.md", 0o100644)):
            data = (SOURCE / name).read_bytes()
            if b"\r\n" in data:
                raise SystemExit(f"CRLF found in {name}")
            entry(zipfile.ZipInfo(name, date_time=FIXED_TIME), data, mode, z)
        entry(
            zipfile.ZipInfo("system/priv-app/XuanShiFrameworkGuard/XuanShiFrameworkGuard.apk",
                            date_time=FIXED_TIME),
            APK.read_bytes(), 0o100644, z,
        )
    data = out.getvalue()
    for output in OUTPUTS:
        output.parent.mkdir(parents=True, exist_ok=True)
        output.write_bytes(data)
        print(f"{output.relative_to(ROOT)}: {len(data)} bytes")
    print("sha256:", hashlib.sha256(data).hexdigest().upper())
    return 0


if __name__ == "__main__":
    sys.exit(main())
