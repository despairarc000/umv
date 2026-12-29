#!/usr/bin/env python3
"""Verify UMV distribution APKs and emit a portable, non-secret release receipt."""
import argparse
import hashlib
import json
import re
import subprocess
import zipfile
from pathlib import Path

PACKAGES = {"qa": "com.umv.app.qa", "stable": "com.umv.app.stable"}
ABIS = {"arm64-v8a", "armeabi-v7a", "x86_64"}
PLATFORM_PERMISSIONS = {
    "android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.POST_NOTIFICATIONS", "android.permission.RECEIVE_BOOT_COMPLETED",
}


def validate_permissions(raw, package):
    permissions = set()
    for line in raw.splitlines():
        if line.startswith("uses-permission"):
            m = re.fullmatch(r"uses-permission(?:-sdk-\d+)?: name='([^']+)'(?: .*)?", line.strip())
            if not m:
                raise ValueError("Unrecognized permission declaration: " + line)
            permissions.add(m[1])
    unexpected = permissions - PLATFORM_PERMISSIONS - {package + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"}
    if unexpected:
        raise ValueError("Unexpected APK permissions: " + ", ".join(sorted(unexpected)))
    missing = PLATFORM_PERMISSIONS - permissions
    if missing:
        raise ValueError("Missing tracker permissions: " + ", ".join(sorted(missing)))
    return sorted(permissions)


def normalize_fingerprint(value):
    value = value.replace(":", "").strip().lower()
    if not re.fullmatch(r"[0-9a-f]{64}", value):
        raise ValueError("Invalid SHA-256 certificate fingerprint")
    return value


def validate_identity(badging, signers, channel, pin=None, tag=None):
    package = re.search(r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", badging, re.M)
    if not package or package[1] != PACKAGES[channel] or int(package[2]) < 1:
        raise ValueError("Unexpected APK package or version code")
    certs = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([\da-fA-F:]+)\s*$", signers, re.M)
    if len(certs) != 1:
        raise ValueError("Expected exactly one certificate in a verified APK")
    cert = normalize_fingerprint(certs[0])
    if channel == "stable":
        if not pin or normalize_fingerprint(pin) != cert:
            raise ValueError("Stable signer does not match the owner-pinned certificate")
        if not re.fullmatch(r"v[0-9]+\.[0-9]+\.[0-9]+", tag or "") or tag != "v" + package[3]:
            raise ValueError("Stable release tag must equal v<APK versionName>")
        if re.search(r"^application-debuggable(?:\s|$)", badging, re.M):
            raise ValueError("Never release a debuggable APK as stable")
    elif not package[3].endswith("-qa"):
        raise ValueError("QA versionName must identify the QA channel")
    return {"application_id": package[1], "version_code": int(package[2]),
            "version_name": package[3], "cert_sha256": cert}


def require_upgrade(previous, candidate):
    if (previous.get("schema") != 1 or previous.get("channel") != "stable" or
        previous.get("application_id") != candidate["application_id"] or
        normalize_fingerprint(previous.get("cert_sha256") or "") != candidate["cert_sha256"] or
        type(previous.get("version_code")) is not int or previous["version_code"] <= 0 or
        candidate["version_code"] <= previous["version_code"]):
        raise ValueError("Stable update must keep the same ID and signer, with a strictly higher version code")


def verify(args):
    def run(tool, *params):
        return subprocess.check_output([str(args.build_tools / tool), *map(str, params)], text=True)
    if not re.fullmatch(r"[a-fA-F0-9]{40}", args.commit):
        raise ValueError("Supply a full source commit ID")
    run("zipalign", "-c", "4", args.apk)
    # verify uses the APK's declared min SDK, rather than hiding older-OS failures.
    signers = run("apksigner", "verify", "--verbose", "--print-certs", args.apk)
    result = validate_identity(run("aapt", "dump", "badging", args.apk), signers,
                               args.channel, args.certificate, args.tag)
    result["permissions"] = validate_permissions(run("aapt", "dump", "permissions", args.apk),
                                                 result["application_id"])
    with zipfile.ZipFile(args.apk) as archive:
        native = [n for n in archive.namelist() if re.fullmatch(r"lib/[^/]+/libumv_core\.so", n)]
        if sorted(native) != sorted(f"lib/{abi}/libumv_core.so" for abi in ABIS):
            raise ValueError("APK must contain exactly one libumv_core.so for each supported ABI")
    if args.previous_receipts is not None:
        if not args.previous_receipts.is_dir():
            raise ValueError("Previous stable receipts directory not found")
        for path in sorted(args.previous_receipts.glob("*.json")):
            require_upgrade(json.loads(path.read_text()), result)
    result.update(schema=1, channel=args.channel, source_commit=args.commit.lower(),
                  abis=sorted(ABIS), apk_bytes=args.apk.stat().st_size,
                  apk_sha256=hashlib.sha256(args.apk.read_bytes()).hexdigest(),
                  note=("Owner-signed stable channel. Same ID/signer and a higher version are required."
                        if args.channel == "stable" else
                        "Disposable QA channel. A new CI debug signer may not update an older QA install."))
    args.output.write_text(json.dumps(result, sort_keys=True, indent=2) + "\n")


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--apk", required=True, type=Path)
    cli.add_argument("--build-tools", required=True, type=Path)
    cli.add_argument("--commit", required=True)
    cli.add_argument("--channel", required=True, choices=PACKAGES)
    cli.add_argument("--output", required=True, type=Path)
    cli.add_argument("--certificate", help="Expected public certificate SHA-256 for stable")
    cli.add_argument("--tag", help="Exact release tag, such as v0.3.0")
    cli.add_argument("--previous-receipts", type=Path)
    try:
        verify(cli.parse_args())
    except (ValueError, KeyError, TypeError, OSError, subprocess.CalledProcessError, zipfile.BadZipFile) as error:
        raise SystemExit(str(error))
