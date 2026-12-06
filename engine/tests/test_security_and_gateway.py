import importlib.util
import os
import sys
import unittest
from pathlib import Path
from unittest import mock

ROOT = Path(__file__).resolve().parents[2]
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

_base_spec = importlib.util.spec_from_file_location("providers_base_standalone", ROOT / "engine" / "providers" / "base.py")
_base_mod = importlib.util.module_from_spec(_base_spec)
assert _base_spec and _base_spec.loader
sys.modules[_base_spec.name] = _base_mod
_base_spec.loader.exec_module(_base_mod)
is_allowed_media_url = _base_mod.is_allowed_media_url
sanitize_log = _base_mod.sanitize_log

from engine.relay_gateway import (
    _resolve_effective_mode,
    is_quota_exceeded_error,
    validate_base_url,
)
try:
    from engine.instagram_client import InstagramClient, parse_cookie_text
    _HAS_IG_CLIENT = True
except ImportError:
    InstagramClient = None
    parse_cookie_text = None
    _HAS_IG_CLIENT = False


class SecurityAndGatewayTests(unittest.TestCase):
    def test_is_allowed_media_url(self):
        self.assertTrue(is_allowed_media_url("https://scontent.cdninstagram.com/v/photo.jpg"))
        self.assertTrue(is_allowed_media_url("https://video.xx.fbcdn.net/v/clip.mp4"))
        self.assertTrue(is_allowed_media_url("https://cdn.my-gateway.example/file.jpg", extra_host="my-gateway.example"))

        # Reject insecure, internal, credentialed, or untrusted URLs
        self.assertFalse(is_allowed_media_url("http://scontent.cdninstagram.com/v/photo.jpg"))
        self.assertFalse(is_allowed_media_url("https://localhost/media.jpg"))
        self.assertFalse(is_allowed_media_url("https://127.0.0.1/media.jpg"))
        self.assertFalse(is_allowed_media_url("https://169.254.169.254/latest/meta-data/"))
        self.assertFalse(is_allowed_media_url("https://10.0.0.5/media.jpg"))
        self.assertFalse(is_allowed_media_url("https://user:pass@scontent.cdninstagram.com/photo.jpg"))
        self.assertFalse(is_allowed_media_url("https://attacker.example/photo.jpg"))
        self.assertFalse(is_allowed_media_url("https://127.0.0.1/media.jpg", extra_host="127.0.0.1"))

    def test_validate_base_url(self):
        ok, cleaned = validate_base_url("https://api.example.com/v1/")
        self.assertTrue(ok)
        self.assertEqual(cleaned, "https://api.example.com/v1")

        for bad in (
            "",
            "http://api.example.com/v1",
            "https://localhost/v1",
            "https://127.0.0.1/v1",
            "https://169.254.169.254/v1",
            "https://192.168.1.10/v1",
            "https://user:pass@api.example.com/v1",
            "https://internal.local/v1",
        ):
            ok, _ = validate_base_url(bad)
            self.assertFalse(ok, f"Expected URL to be rejected: {bad}")

    def test_resolve_effective_mode_policy_overrides(self):
        with mock.patch.dict(os.environ, {}, clear=False):
            os.environ.pop("INSTALOGGER_TARGET_GATEWAY_POLICY", None)
            self.assertEqual(_resolve_effective_mode("fallback", None), "fallback")
            self.assertEqual(_resolve_effective_mode("fallback", "global"), "fallback")
            self.assertEqual(_resolve_effective_mode("fallback", "off"), "off")
            self.assertEqual(_resolve_effective_mode("fallback", "priority"), "priority")
            self.assertEqual(_resolve_effective_mode("priority", "fallback"), "fallback")

        with mock.patch.dict(os.environ, {"INSTALOGGER_TARGET_GATEWAY_POLICY": "off"}, clear=False):
            self.assertEqual(_resolve_effective_mode("priority", None), "off")

        with mock.patch.dict(os.environ, {"INSTALOGGER_TARGET_GATEWAY_POLICY": "priority"}, clear=False):
            self.assertEqual(_resolve_effective_mode("fallback", None), "priority")

    def test_is_quota_exceeded_error(self):
        self.assertTrue(is_quota_exceeded_error(402, ""))
        self.assertTrue(is_quota_exceeded_error(429, "Monthly quota limit exceeded"))
        self.assertFalse(is_quota_exceeded_error(429, "Too many requests per second"))

    def test_sanitize_log_redacts_secrets(self):
        raw = "Cookie: sessionid=abcdef123456; csrftoken=xyz999 https://cdn.instagram.com/x?token=secret&oe=123"
        out = sanitize_log(raw)
        self.assertNotIn("abcdef123456", out)
        self.assertNotIn("xyz999", out)
        self.assertNotIn("secret", out)

    @unittest.skipUnless(_HAS_IG_CLIENT, "requests/instaloader not installed in host Python")
    def test_session_cookie_validation(self):
        parsed = parse_cookie_text("sessionid=deleted; csrftoken=abc12345")
        self.assertEqual(parsed.get("sessionid"), "deleted")

        client = InstagramClient(session_path=None)
        client._apply_cookies({"sessionid": "deleted", "csrftoken": "abc12345"})
        self.assertFalse(client.has_session)

        client._apply_cookies({"sessionid": "null"})
        self.assertFalse(client.has_session)

        client._apply_cookies({"sessionid": "short"})
        self.assertFalse(client.has_session)

        client._apply_cookies({"sessionid": "1234567890%3Avalidtoken"})
        self.assertTrue(client.has_session)


if __name__ == "__main__":
    unittest.main()
