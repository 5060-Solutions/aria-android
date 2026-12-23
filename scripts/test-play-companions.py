"""Offline tests for the Play base APK check. Requires only Python's standard library."""
import importlib.util
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile

spec = importlib.util.spec_from_file_location("companion", Path(__file__).with_name("verify-play-companions.py"))
check = importlib.util.module_from_spec(spec)
spec.loader.exec_module(check)


def manifest(watch=False):
    feature = '<uses-feature android:name="android.hardware.type.watch"/>' if watch else ""
    meta = '<meta-data android:name="com.google.android.wearable.standalone" android:value="false"/>' if watch else ""
    service = ".wear.service.WearListenerService" if watch else ".watch.PhoneWearListenerService"

    def intent(path, event="MESSAGE_RECEIVED"):
        key = "pathPrefix" if path.endswith("/") else "path"
        return f"""<intent-filter><action android:name="com.google.android.gms.wearable.{event}"/>
            <data android:host="*" android:scheme="wear" android:{key}="{path}"/></intent-filter>"""

    filters = (intent("/aria/setup-request-result") + intent("/aria/pair") + intent("/aria/pairing", "DATA_CHANGED")
               if watch else intent("/aria/"))
    return check.ET.fromstring(f"""<manifest xmlns:android="http://schemas.android.com/apk/res/android"
        package="com.solutions5060.aria" android:versionCode="50">{feature}<application>
        {meta}<service android:name="com.solutions5060.aria{service}" android:exported="true">
        {filters}</service></application></manifest>""")


class CompanionCheck(unittest.TestCase):
    def test_roles_and_filters(self):
        self.assertEqual([], check.manifest_issues(manifest(), False))
        self.assertEqual([], check.manifest_issues(manifest(True), True))
        self.assertTrue(check.manifest_issues(manifest(), True))
        self.assertTrue(check.manifest_issues(manifest(True), False))

    def test_disabled_listener_and_wrong_data_path(self):
        phone = manifest()
        phone.find("application/service").set(check.ANDROID + "enabled", "false")
        self.assertTrue(check.manifest_issues(phone, False))
        watch = manifest(True)
        watch.find(".//intent-filter/data").set(check.ANDROID + "path", "/aria/setup-request")
        self.assertEqual(["Missing message filter for /aria/setup-request-result"], check.manifest_issues(watch, True))
        watch = manifest(True)
        watch.findall(".//intent-filter/action")[-1].set(check.ANDROID + "name", check.DATA + "MESSAGE_RECEIVED")
        self.assertEqual(["Missing pairing state filter"], check.manifest_issues(watch, True))

    def test_non_standalone_required(self):
        watch = manifest(True)
        watch.find("application/meta-data").set(check.ANDROID + "value", "true")
        self.assertTrue(check.manifest_issues(watch, True))

    def test_wrong_package_or_non_base_split(self):
        for key, value in [("package", "com.example.other"), ("split", "config.en")]:
            phone = manifest()
            phone.set(key, value)
            with self.assertRaises(ValueError):
                check.manifest_issues(phone, False)

    def test_matching_stamp_is_insufficient(self):
        stamp = "Source Stamp Signer: certificate SHA-256 digest: " + "1" * 64
        with self.assertRaises(ValueError):
            check.signers(stamp)
        app = "V3.0 Signer: certificate SHA-256 digest: " + "a" * 64
        hybrid = "V3.2 Hybrid Classical Signer: (minSdkVersion=37) certificate SHA-256 digest: " + "B" * 64
        certs = check.signers("\n".join([stamp, app, hybrid]))
        self.assertEqual({"a" * 64, "b" * 64}, certs)
        with patch.object(check, "inspect", side_effect=[({"issues": []}, certs), ({"issues": []}, {"c" * 64})]):
            self.assertFalse(check.compare(None, None, None)["passed"])

    def test_capability_must_belong_to_the_right_array(self):
        output = """    resource 0x7f030000 array/android_wear_capabilities
          () (array) size=1
            ["aria_phone_app"]
        resource 0x7f030002 array/other
            ["aria_wear_app"]"""
        self.assertTrue(check.advertises(output, "aria_phone_app"))
        self.assertFalse(check.advertises(output, "aria_wear_app"))

    def test_dex_requires_complete_paths_including_multidex(self):
        def string(text):
            return bytes([len(text)]) + text.encode("ascii") + b"\0"
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "sample.apk"
            with ZipFile(path, "w") as apk:
                apk.writestr("classes.dex", string("/aria/pair-result") + string("/aria/pairing"))
                apk.writestr("classes2.dex", string("/aria/setup-request-result"))
                apk.writestr("assets/example.dex", string("/aria/pair"))
            self.assertEqual(["/aria/pair", "/aria/setup-request"],
                             check.missing_literals(path, check.PHONE_PATHS + check.WATCH_PATHS))

    def test_checks_the_live_phone_not_a_rejected_or_pending_replacement(self):
        rows = (
            "production\tCandidate\t46\tNOT_APPROVED\n"
            "production\tWaiting\t49\tAPPROVED_NOT_PUBLISHED\tApproved. Publication is pending.\n"
            "production\tLive\t7\tPUBLISHED\n"
        )
        with patch.object(check.subprocess, "run") as cli:
            cli.return_value.stdout = rows
            self.assertEqual([7], check.published_phones())
            args = cli.call_args.args[0]
            self.assertEqual(["--release-status", "--track", "production"], args[-3:])
            self.assertTrue(cli.call_args.kwargs["check"])
            self.assertEqual(check.PACKAGE, cli.call_args.kwargs["env"]["ARIA_PLAY_PACKAGE"])

    def test_an_unpublished_build_cannot_pass_the_production_check(self):
        report = {"phone": {"versionCode": 46, "issues": []}, "passed": True}
        with patch.object(check, "published_phones", return_value=[7]):
            check.require_public_phone(report)
        self.assertFalse(report["passed"])
        self.assertIn("46", report["phone"]["issues"][0])
        self.assertEqual([7], report["publishedPhoneCodes"])

    def test_rollout_lists_all_live_codes_without_clearing_package_failures(self):
        with patch.object(check.subprocess, "run") as cli:
            cli.return_value.stdout = "production\tPartial\t48,7\tPUBLISHED\n"
            report = {"phone": {"versionCode": 48, "issues": []}, "passed": True}
            check.require_public_phone(report)
            self.assertTrue(report["passed"])
            self.assertEqual([7, 48], report["publishedPhoneCodes"])
            report["passed"] = False
            check.require_public_phone(report)
            self.assertFalse(report["passed"])

    def test_no_public_companion_or_incomplete_status_cannot_pass(self):
        for row in (
            "", "No releases listed for production.", "production\tOnly\t46\tIN_REVIEW",
            "internal\tPrivate\t48\tPUBLISHED", "production\tBroken\t\tPUBLISHED",
            "production\tBroken\t48,X\tPUBLISHED", "production\tBroken\t48\tUNSPECIFIED",
            "production\tBroken\t48\tPUBLISHED\nbad",
        ):
            with self.subTest(row=row), patch.object(check.subprocess, "run") as cli:
                cli.return_value.stdout = row
                with self.assertRaises(ValueError):
                    check.published_phones()

    def test_play_lookup_is_opt_in_and_mismatches_fail_the_command(self):
        args = ["verify", "phone.apk", "watch.apk", "--sdk", "sdk"]
        for flags, expected in [([], 0), (["--require-published-phone"], 1)]:
            report = {"phone": {"versionCode": 46, "issues": []}, "passed": True}
            with (
                self.subTest(flags=flags),
                patch.object(check.sys, "argv", args + flags),
                patch.object(check, "sdk_tools"),
                patch.object(check, "compare", return_value=report),
                patch.object(check, "published_phones", return_value=[7]) as status,
                patch("builtins.print"),
            ):
                self.assertEqual(expected, check.main())
                self.assertEqual(bool(flags), status.called)
                self.assertEqual(bool(flags), "publishedPhoneCodes" in report)

    def test_failed_status_request_cannot_fall_back_to_offline_success(self):
        args = ["verify", "p.apk", "w.apk", "--sdk", "sdk", "--require-published-phone"]
        with (
            patch.object(check.sys, "argv", args),
            patch.object(check, "sdk_tools"),
            patch.object(check, "compare", return_value={"passed": True}),
            patch.object(check.subprocess, "run", side_effect=check.subprocess.TimeoutExpired("status", 60)),
            patch("builtins.print"),
        ):
            self.assertEqual(2, check.main())

    def test_select_latest_installed_stable_tools_numerically(self):
        with tempfile.TemporaryDirectory() as tmp:
            sdk = Path(tmp)
            for version in ("37.0.0-rc1", "36.9.0", "36.10.0"):
                (sdk / "build-tools" / version).mkdir(parents=True)
            self.assertEqual("36.10.0", check.sdk_tools(sdk)[0].parent.name)


if __name__ == "__main__":
    unittest.main()
