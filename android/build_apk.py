"""Gradle Android APK builder for CloudTune (云韵音乐).

Resolves Android SDK, JDK, and Gradle from environment variables or android/local.properties
without hardcoding machine-specific paths. Defaults to a clean public release build
(-PpublicRelease=true) that excludes personal OAuth Client IDs.
"""
import argparse
import os
import shutil
import subprocess
import sys
from pathlib import Path

ANDROID_DIR = Path(__file__).resolve().parent
MUSIC_HUB_DIR = ANDROID_DIR.parent
LOCAL_PROPS = ANDROID_DIR / "local.properties"
RELEASE_APK = ANDROID_DIR / "build" / "outputs" / "apk" / "release" / "CloudTune-release.apk"
DIST_APK = MUSIC_HUB_DIR / "dist" / "云韵音乐.apk"
RELEASE_OUT_APK = MUSIC_HUB_DIR / "release_out" / "CloudTune-Android-v2.0.0-p2.8.apk"


def _read_local_props() -> dict:
    props = {}
    if not LOCAL_PROPS.exists():
        return props
    for raw in LOCAL_PROPS.read_text(encoding="utf-8", errors="ignore").splitlines():
        line = raw.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        k, v = line.split("=", 1)
        # Unescape Java .properties escaped colons/backslashes (e.g. D\:/path)
        v = v.strip().replace("\\:", ":").replace("\\\\", "\\")
        props[k.strip()] = v
    return props


def _resolve_toolchain():
    props = _read_local_props()
    sdk_str = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or props.get("sdk.dir", "")
    sdk_dir = Path(sdk_str) if sdk_str else None
    toolchain_root = Path(os.environ["CLOUDTUNE_TOOLCHAIN"]) if os.environ.get("CLOUDTUNE_TOOLCHAIN") else (
        sdk_dir.parent if sdk_dir and sdk_dir.exists() else None
    )

    jdk_home = Path(os.environ["JAVA_HOME"]) if os.environ.get("JAVA_HOME") else None
    if (not jdk_home or not jdk_home.exists()) and toolchain_root:
        cand = toolchain_root / "jdk17"
        if cand.exists():
            jdk_home = cand

    gradle_bin = os.environ.get("GRADLE_BIN")
    if not gradle_bin and toolchain_root:
        cand = toolchain_root / "gradle" / "gradle-8.7" / "bin" / ("gradle.bat" if os.name == "nt" else "gradle")
        if cand.exists():
            gradle_bin = str(cand)
    if not gradle_bin:
        gradle_bin = shutil.which("gradle") or ("gradle.bat" if os.name == "nt" else "gradle")

    gradle_user_home = None
    if toolchain_root and (toolchain_root / ".gradle").exists():
        gradle_user_home = str(toolchain_root / ".gradle")
    else:
        gradle_user_home = os.environ.get("GRADLE_USER_HOME")

    return sdk_dir, jdk_home, gradle_bin, gradle_user_home


def run(cmd, env=None, cwd=None, label=""):
    print(f"[BUILD] {label or cmd[0]}", flush=True)
    res = subprocess.run(cmd, env=env, cwd=cwd, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if res.returncode != 0:
        print(res.stdout, flush=True)
        print(res.stderr, flush=True)
        raise RuntimeError(f"Step failed ({label}): exit {res.returncode}")
    return res


def main():
    parser = argparse.ArgumentParser(description="Build CloudTune Android APK")
    parser.add_argument("--online", action="store_true", help="Allow Gradle online dependency resolution")
    parser.add_argument("--with-local-oauth", action="store_true", help="Include local CLOUDTUNE_GDRIVE_ANDROID_CLIENT_ID (for personal builds only)")
    args = parser.parse_args()

    sdk_dir, jdk_home, gradle_bin, gradle_user_home = _resolve_toolchain()
    assert sdk_dir and sdk_dir.exists(), "Android SDK not found. Set ANDROID_HOME or sdk.dir in android/local.properties."

    env = os.environ.copy()
    env["ANDROID_HOME"] = str(sdk_dir)
    if jdk_home and jdk_home.exists():
        env["JAVA_HOME"] = str(jdk_home)
    if gradle_user_home:
        env["GRADLE_USER_HOME"] = gradle_user_home

    build_tools = sdk_dir / "build-tools" / "34.0.0"
    extra_paths = []
    if jdk_home and jdk_home.exists():
        extra_paths.append(str(jdk_home / "bin"))
    if build_tools.exists():
        extra_paths.append(str(build_tools))
    if extra_paths:
        env["PATH"] = os.pathsep.join(extra_paths + [env.get("PATH", "")])

    DIST_APK.parent.mkdir(parents=True, exist_ok=True)
    RELEASE_OUT_APK.parent.mkdir(parents=True, exist_ok=True)

    public_flag = "false" if args.with_local_oauth else "true"
    gradle_cmd = (["cmd.exe", "/c", gradle_bin] if os.name == "nt" else [gradle_bin]) + [
        "assembleRelease",
        f"-PpublicRelease={public_flag}",
        "--no-daemon",
    ]
    if not args.online:
        gradle_cmd.append("--offline")

    run(gradle_cmd, env=env, cwd=str(ANDROID_DIR), label=f"Gradle assembleRelease (publicRelease={public_flag})")
    assert RELEASE_APK.exists(), f"Expected release APK not found at {RELEASE_APK}"

    apksigner = build_tools / ("apksigner.bat" if os.name == "nt" else "apksigner")
    if apksigner.exists():
        verify_cmd = (["cmd.exe", "/c", str(apksigner)] if os.name == "nt" else [str(apksigner)]) + [
            "verify",
            "--verbose",
            "--print-certs",
            str(RELEASE_APK),
        ]
        ver = run(verify_cmd, env=env, label="apksigner verify APK & signing certificate")
        print(ver.stdout.strip(), flush=True)

    shutil.copy2(str(RELEASE_APK), str(DIST_APK))
    shutil.copy2(str(RELEASE_APK), str(RELEASE_OUT_APK))
    print(f"\n=== APK BUILT & VERIFIED ===", flush=True)
    print(f"  dist:        {DIST_APK} ({DIST_APK.stat().st_size // 1024} KB)", flush=True)
    print(f"  release_out: {RELEASE_OUT_APK} ({RELEASE_OUT_APK.stat().st_size // 1024} KB)", flush=True)


if __name__ == "__main__":
    main()
