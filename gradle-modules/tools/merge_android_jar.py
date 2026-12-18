"""Merge the AOSP platform ABI classes + framework-res resources into the SDK android.jar.

AGP/javac resolve android.* from the compileSdk android.jar only, so hidden platform
classes (e.g. android.widget.TextClock.ClockEventDelegate), hidden aconfig flag classes
and private framework resources are invisible unless they are part of that jar. This
script rebuilds platforms/android-37/android.jar as:

    framework-jarjar-turbine.jar  (relocated platform ABI, hidden classes at real names)
  + SDK android.jar classes       (public extras not present in the ABI jar)
  + framework-res.apk resources   (resources.arsc + res/**, private resources)

The full framework.jar (real method bodies) is intentionally NOT merged: Android
Studio's MockableJarTransform rewrites every class with ASM COMPUTE_FRAMES and crashes
with a NullPointerException on some real framework bytecode. The turbine ABI jar has
signatures only, which is also exactly what Soong uses for compilation.

The original android.jar is kept as android.jar.gradle-backup.

Paths are resolved automatically from this script's own location and the project's
local.properties, so it works on any machine (Windows or Linux).
"""

import os
import shutil
import sys
import zipfile


def detect_repo_root() -> str:
    """Return the repository root (parent of gradle-modules)."""
    here = os.path.dirname(os.path.abspath(__file__))  # .../gradle-modules/tools
    return os.path.dirname(os.path.dirname(here))       # repo root


def detect_sdk_dir(repo_root: str) -> str:
    """Read sdk.dir from <repo>/local.properties if present."""
    lp = os.path.join(repo_root, "local.properties")
    if os.path.exists(lp):
        with open(lp, "r", encoding="utf-8", errors="replace") as f:
            for line in f:
                line = line.strip()
                if line.startswith("sdk.dir"):
                    value = line.split("=", 1)[1].strip()
                    # Escape backslashes for Windows-style paths e.g. D:\Android\Sdk
                    return value.replace("\\", "/")
    return os.environ.get("ANDROID_SDK_ROOT", "")


def main() -> None:
    repo_root = detect_repo_root()
    sdk_dir = detect_sdk_dir(repo_root)
    if not sdk_dir:
        print("Could not determine SDK dir (no local.properties sdk.dir / ANDROID_SDK_ROOT).", file=sys.stderr)
        sys.exit(1)

    # compileSdk = 37 -> AGP resolves the compile bootclasspath to platforms/android-37.0
    SDK_JAR = os.path.join(sdk_dir, "platforms", "android-37.0", "android.jar")
    FRAMEWORK_TURBINE = os.path.join(
        repo_root, "gradle-modules", "prebuilts", "platform", "framework-jarjar-turbine.jar"
    )
    FRAMEWORK_RES = os.path.join(
        repo_root, "gradle-modules", "prebuilts", "platform", "framework-res.apk"
    )
    BACKUP = SDK_JAR + ".gradle-backup"

    for path, label in ((SDK_JAR, "SDK android.jar"), (FRAMEWORK_TURBINE, "framework turbine jar"),
                        (FRAMEWORK_RES, "framework-res.apk")):
        if not os.path.exists(path):
            print(f"Missing {label}: {path}", file=sys.stderr)
            sys.exit(1)

    if not os.path.exists(BACKUP):
        shutil.copy2(SDK_JAR, BACKUP)
        print("backup created:", BACKUP)
    tmp = SDK_JAR + ".tmp"
    seen = set()
    with zipfile.ZipFile(tmp, "w", zipfile.ZIP_DEFLATED) as out:
        # 1. relocated platform ABI jar (hidden aconfig classes at their real packages)
        with zipfile.ZipFile(FRAMEWORK_TURBINE) as tz:
            for item in tz.infolist():
                name = item.filename
                if name.startswith("META-INF/") or name.endswith("/") or name in seen:
                    continue
                seen.add(name)
                out.writestr(item, tz.read(name))
        # 2. SDK android.jar classes not already present
        with zipfile.ZipFile(BACKUP) as sz:
            for item in sz.infolist():
                name = item.filename
                if name.startswith("META-INF/") or name.endswith("/"):
                    continue
                if name in ("resources.arsc", "AndroidManifest.xml") or name.startswith("res/"):
                    continue
                if name in seen:
                    continue
                seen.add(name)
                out.writestr(item, sz.read(name))
        # 3. framework-res resources
        with zipfile.ZipFile(FRAMEWORK_RES) as rz:
            for item in rz.infolist():
                name = item.filename
                if name.startswith("META-INF/") or name.endswith("/"):
                    continue
                if not (name == "resources.arsc" or name == "AndroidManifest.xml" or name.startswith("res/")):
                    continue
                if name in seen:
                    continue
                seen.add(name)
                out.writestr(item, rz.read(name))
    shutil.move(tmp, SDK_JAR)
    print("merged android.jar written:", os.path.getsize(SDK_JAR), "bytes")
    print("SDK_JAR:", SDK_JAR)


if __name__ == "__main__":
    main()
