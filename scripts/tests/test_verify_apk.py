"""Offline tests with invented public metadata only. No key or APK needed."""
import importlib.util
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location("verify_apk", Path(__file__).resolve().parents[1] / "verify-apk.py")
v = importlib.util.module_from_spec(spec)
spec.loader.exec_module(v)

class DistributionChecks(unittest.TestCase):
    cert = "ab" * 32
    signer = "Signer #1 certificate SHA-256 digest: " + cert + "\n"
    badging = "package: name='com.umv.app.stable' versionCode='3' versionName='0.3.0'\n"

    def identity(self, **changes):
        args = dict(badging=self.badging, signers=self.signer, channel="stable", pin=self.cert, tag="v0.3.0")
        args.update(changes)
        return v.validate_identity(**args)

    def test_package_signer_and_exact_tag(self):
        self.assertEqual(self.identity()["version_code"], 3)
        for invalid in (
            {"badging": self.badging.replace(".stable", ".qa")}, {"pin": None}, {"pin": "cc" * 32},
            {"signers": self.signer + self.signer}, {"tag": "v0.2.0"},
            {"badging": self.badging + "application-debuggable\n"},
        ):
            with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                self.identity(**invalid)

    def test_upgrade_lineage(self):
        current = self.identity()
        old = dict(current, schema=1, channel="stable", version_code=2)
        v.require_upgrade(old, current)
        for wrong in ({"schema": 9}, {"channel":"qa"}, {"version_code":True}, {"version_code": 3},
                      {"version_code": 4}, {"cert_sha256":"12"*32}, {"application_id": "com.umv.app"}):
            with self.subTest(wrong=wrong), self.assertRaises(ValueError):
                v.require_upgrade(dict(old, **wrong), current)

    def test_permission_allowlist_rejects_even_unfamiliar_permissions(self):
        package = "com.umv.app.qa"
        raw = "\n".join(f"uses-permission: name='{p}'" for p in sorted(v.PLATFORM_PERMISSIONS))
        self.assertEqual(set(v.validate_permissions(raw, package)), v.PLATFORM_PERMISSIONS)
        v.validate_permissions(raw + f"\nuses-permission: name='{package}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION'", package)
        for unexpected in ("android.permission.READ_MEDIA_VIDEO", "android.permission.REQUEST_INSTALL_PACKAGES",
                           "android.permission.CAMERA", "com.umv.app.stable.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"):
            with self.subTest(permission=unexpected), self.assertRaises(ValueError):
                v.validate_permissions(raw + f"\nuses-permission: name='{unexpected}'", package)
        for required in v.PLATFORM_PERMISSIONS:
            with self.subTest(missing=required), self.assertRaises(ValueError):
                v.validate_permissions("\n".join(line for line in raw.splitlines() if required not in line), package)
        with self.assertRaises(ValueError):
            v.validate_permissions("", package)

if __name__ == "__main__":
    unittest.main()
