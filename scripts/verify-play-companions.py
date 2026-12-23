#!/usr/bin/env python3
"""Inspect Play base APKs offline and optionally check the phone version against live Play production."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from zipfile import BadZipFile, ZipFile

PACKAGE = "com.solutions5060.aria"
ANDROID = "{http://schemas.android.com/apk/res/android}"
DATA = "com.google.android.gms.wearable."
PHONE_PATHS = ("/aria/setup-request", "/aria/pair-result")
WATCH_PATHS = ("/aria/setup-request-result", "/aria/pair")


def sdk_tools(sdk):
    versions = [p for p in (sdk / "build-tools").glob("*") if re.fullmatch(r"\d+\.\d+\.\d+", p.name)]
    if not versions:
        raise ValueError("Install Android SDK Build Tools or use --sdk.")
    build = max(versions, key=lambda p: tuple(map(int, p.name.split("."))))
    return build / "apksigner", build / "aapt2", sdk / "cmdline-tools/latest/bin/apkanalyzer"


def run(tool, *args):
    if not tool.is_file():
        raise ValueError(f"Install the Android SDK tool {tool.name}.")
    result = subprocess.run([str(tool), *args], capture_output=True, timeout=60, text=True)
    if result.returncode:
        raise ValueError(f"{tool.name} failed. Check the signed APK and SDK installation.")
    return result.stdout


def signers(output):
    # A common distribution source stamp does not establish the app signing identity.
    certs = set()
    for line in output.splitlines():
        if line.lstrip().lower().startswith("source stamp") or "signer" not in line.lower():
            continue
        match = re.search(r"\bcertificate SHA-256 digest:\s*([0-9a-fA-F]{64})\s*$", line)
        if match:
            certs.add(match[1].lower())
    if not certs:
        raise ValueError("apksigner did not report a signing certificate.")
    return certs


def handles(service, event, path):
    for f in service.findall("intent-filter"):
        if not any(a.get(ANDROID + "name") == DATA + event for a in f.findall("action")):
            continue
        for d in f.findall("data"):
            if d.get(ANDROID + "scheme") != "wear" or d.get(ANDROID + "host") != "*":
                continue
            prefix = d.get(ANDROID + "pathPrefix")
            if d.get(ANDROID + "path") == path or (prefix and path.startswith(prefix)):
                return True
    return False


def manifest_issues(root, watch):
    app = root.find("application")
    if root.get("package") != PACKAGE or root.get("split") or app is None:
        raise ValueError(f"Expected a base APK for {PACKAGE}.")
    issues = []
    if app.get(ANDROID + "enabled", "true") != "true":
        issues.append("App is disabled or its enabled state is unknown")
    feature = any(f.get(ANDROID + "name") == "android.hardware.type.watch" and
                  f.get(ANDROID + "required", "true") == "true" for f in root.findall("uses-feature"))
    if watch != feature:
        issues.append("Unexpected device type")
    if watch and not any(m.get(ANDROID + "name") == "com.google.android.wearable.standalone" and
                         m.get(ANDROID + "value") == "false" for m in app.findall("meta-data")):
        issues.append("Missing non-standalone declaration")
    service_name = PACKAGE + (".wear.service.WearListenerService" if watch else ".watch.PhoneWearListenerService")
    service = next((s for s in app.findall("service") if s.get(ANDROID + "name") == service_name), None)
    if (service is None or service.get(ANDROID + "enabled", "true") != "true"
            or service.get(ANDROID + "exported") != "true"):
        issues.append("Missing or disabled exported Wear listener")
        return issues
    paths = WATCH_PATHS if watch else PHONE_PATHS
    for path in paths:
        if not handles(service, "MESSAGE_RECEIVED", path):
            issues.append(f"Missing message filter for {path}")
    if watch and not handles(service, "DATA_CHANGED", "/aria/pairing"):
        issues.append("Missing pairing state filter")
    return issues


def advertises(resources, capability):
    in_array = False
    for line in resources.splitlines():
        entry = line.strip()
        if entry.startswith(("resource ", "type ")):
            in_array = entry.endswith(" array/android_wear_capabilities")
        elif in_array and f'"{capability}"' in entry:
            return True
    return False


def missing_literals(apk, required):
    # These short ASCII strings use a single-byte string length. Avoid matching
    # /aria/pair as a substring of /aria/pair-result or /aria/pairing.
    missing = set(required)
    with ZipFile(apk) as package:
        for name in package.namelist():
            if re.fullmatch(r"classes(?:\d+)?\.dex", name):
                dex = package.read(name)
                missing = {s for s in missing if bytes([len(s)]) + s.encode("ascii") + b"\0" not in dex}
    return sorted(missing)


def inspect(apk, tools, watch):
    signer, aapt, analyzer = tools
    path = str(apk.resolve(strict=True))
    fingerprints = signers(run(signer, "verify", "--print-certs", path))
    root = ET.fromstring(run(analyzer, "manifest", "print", path))
    errors = manifest_issues(root, watch)
    version = int(root.get(ANDROID + "versionCode", "0"))
    if version < 1:
        raise ValueError("Missing version code.")
    own, peer = ("aria_wear_app", "aria_phone_app") if watch else ("aria_phone_app", "aria_wear_app")
    if not advertises(run(aapt, "dump", "resources", path), own):
        errors.append(f"Missing advertised capability {own}")
    for token in missing_literals(path, (*PHONE_PATHS, *WATCH_PATHS, peer)):
        errors.append(f"Missing setup string {token}")
    return {"versionCode": version, "issues": errors}, fingerprints


def compare(phone, watch, tools):
    android, a = inspect(phone, tools, False)
    wear, b = inspect(watch, tools, True)
    return {
        "package": PACKAGE, "phone": android, "watch": wear, "sameSigningCertificates": a == b,
        "passed": a == b and not android["issues"] and not wear["issues"],
        "scope": "Verify public availability, pairing, sign-in, push and call audio separately.",
    }


def published_phones():
    """Read the production release summary. The edit API also includes rejected builds."""
    status = Path(__file__).resolve().with_name("play-upload.sh")
    response = subprocess.run(
        ["bash", str(status), "--release-status", "--track", "production"],
        env={**os.environ, "ARIA_PLAY_PACKAGE": PACKAGE},
        check=True, capture_output=True, text=True, timeout=60,
    )
    codes = set()
    states = {"DRAFT", "NOT_SENT_FOR_REVIEW", "IN_REVIEW", "APPROVED_NOT_PUBLISHED", "NOT_APPROVED", "PUBLISHED"}
    for line in response.stdout.splitlines():
        row = line.split("\t")
        if len(row) not in (4, 5) or row[0] != "production" or row[3] not in states:
            raise ValueError("Invalid phone production release summary.")
        if row[3] == "PUBLISHED":
            for code in row[2].split(","):
                if not re.fullmatch(r"[1-9][0-9]{0,9}", code) or int(code) > 2_100_000_000:
                    raise ValueError("Invalid published phone version code.")
                codes.add(int(code))
    if not codes:
        raise ValueError("Play lists no published phone build on production.")
    return sorted(codes)


def require_public_phone(report):
    codes = published_phones()
    report["publishedPhoneCodes"] = codes
    report["scope"] = "Check rollout, other live versions, paired setup, sign-in, push and call audio separately."
    version = report["phone"]["versionCode"]
    if version not in codes:
        report["phone"]["issues"].append(
            f"Phone {version} is not published on production. Check the live phone APKs {codes} before Wear review."
        )
        report["passed"] = False


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("phone", type=Path, help="Base APK of the publicly available Android phone app")
    parser.add_argument("watch", type=Path, help="Base APK of the candidate Wear OS app")
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    parser.add_argument("--sdk", type=Path, default=sdk)
    parser.add_argument(
        "--require-published-phone", action="store_true",
        help="Read Play production status and require the phone APK version to be published.",
    )
    args = parser.parse_args()
    if not args.sdk:
        parser.error("Set ANDROID_HOME or use --sdk.")
    try:
        report = compare(args.phone, args.watch, sdk_tools(args.sdk))
        if args.require_published_phone:
            require_public_phone(report)
    except (BadZipFile, OSError, ValueError, ET.ParseError, subprocess.SubprocessError) as exc:
        print(f"Could not verify the APKs. {exc}", file=sys.stderr)
        return 2
    print(json.dumps(report, indent=2))
    return 0 if report["passed"] else 1


if __name__ == "__main__":
    sys.exit(main())
