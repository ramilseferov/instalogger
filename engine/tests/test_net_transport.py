import os
import sys
import unittest
from unittest.mock import patch

ENGINE_DIR = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
if ENGINE_DIR not in sys.path:
    sys.path.insert(0, ENGINE_DIR)

import net_transport


class TestNetTransport(unittest.TestCase):
    def test_normalize_upgrades_socks5_to_socks5h(self):
        self.assertEqual(
            net_transport.normalize_proxy_uri("socks5://user:pass@127.0.0.1:9050"),
            "socks5h://user:pass@127.0.0.1:9050",
        )
        self.assertEqual(
            net_transport.normalize_proxy_uri("http://10.0.0.1:8080"),
            "http://10.0.0.1:8080",
        )

    def test_redact_proxy_uri_masks_credentials(self):
        cleaned = net_transport.redact_proxy_uri(
            "failed via socks5h://alice:topsecret@198.51.100.1:1080 and http://bob:pw@2.2.2.2:8080"
        )
        self.assertNotIn("alice", cleaned)
        self.assertNotIn("topsecret", cleaned)
        self.assertNotIn("bob", cleaned)
        self.assertNotIn("pw", cleaned)
        self.assertIn("socks5h://[REDACTED]@198.51.100.1:1080", cleaned)
        self.assertIn("http://[REDACTED]@2.2.2.2:8080", cleaned)

    def test_is_local_host_and_url(self):
        self.assertTrue(net_transport.is_local_host("127.0.0.1"))
        self.assertTrue(net_transport.is_local_host("localhost"))
        self.assertTrue(net_transport.is_local_host("::1"))
        self.assertTrue(net_transport.is_local_host("192.168.0.15"))
        self.assertTrue(net_transport.is_local_url("http://127.0.0.1:8787/api/targets"))
        self.assertFalse(net_transport.is_local_host("www.instagram.com"))
        self.assertFalse(net_transport.is_local_url("https://i.instagram.com/api/v1/users/"))

    def test_direct_mode_returns_none(self):
        env = {"INSTALOGGER_PROXY_MODE": "direct", "INSTALOGGER_PROXY_URL": ""}
        with patch.dict(os.environ, env, clear=False):
            self.assertIsNone(net_transport.resolve_proxy_uri("instagram_api"))
            self.assertEqual(net_transport.get_cli_proxy_args("yt-dlp", "media_download"), [])

    def test_kill_switch_blocks_on_sentinel_or_missing_route(self):
        env = {
            "INSTALOGGER_PROXY_MODE": "tor",
            "INSTALOGGER_PROXY_URL": "__BLOCKED__",
            "INSTALOGGER_PROXY_KILLSWITCH": "1",
            "INSTALOGGER_PROXY_SCOPE_API": "1",
        }
        with patch.dict(os.environ, env, clear=False):
            with self.assertRaises(net_transport.NetworkShieldBlockedError):
                net_transport.resolve_proxy_uri("instagram_api")

        env_empty = {
            "INSTALOGGER_PROXY_MODE": "proxy",
            "INSTALOGGER_PROXY_URL": "",
            "INSTALOGGER_PROXY_KILLSWITCH": "1",
            "INSTALOGGER_PROXY_SCOPE_API": "1",
        }
        with patch.dict(os.environ, env_empty, clear=False):
            with self.assertRaises(net_transport.NetworkShieldBlockedError):
                net_transport.resolve_proxy_uri("instagram_api")

    def test_sticky_session_bypasses_tor_for_authenticated_requests(self):
        env = {
            "INSTALOGGER_PROXY_MODE": "tor",
            "INSTALOGGER_PROXY_URL": "socks5h://127.0.0.1:9050",
            "INSTALOGGER_PROXY_KILLSWITCH": "1",
            "INSTALOGGER_PROXY_STICKY_SESSION": "1",
            "INSTALOGGER_PROXY_SCOPE_API": "1",
        }
        with patch.dict(os.environ, env, clear=False):
            # Anonymous request goes through Tor
            self.assertEqual(
                net_transport.resolve_proxy_uri("instagram_api", is_authenticated=False),
                "socks5h://127.0.0.1:9050",
            )
            # Authenticated session request bypasses Tor to avoid checkpoint bans
            self.assertIsNone(
                net_transport.resolve_proxy_uri("instagram_api", is_authenticated=True)
            )

    def test_media_scope_defaults_to_direct_unless_enabled(self):
        env_off = {
            "INSTALOGGER_PROXY_MODE": "tor",
            "INSTALOGGER_PROXY_URL": "socks5h://127.0.0.1:9050",
            "INSTALOGGER_PROXY_SCOPE_MEDIA": "0",
        }
        with patch.dict(os.environ, env_off, clear=False):
            self.assertIsNone(net_transport.resolve_proxy_uri("media_download"))
            self.assertEqual(net_transport.get_cli_proxy_args("yt-dlp", "media_download"), [])

        env_on = {
            "INSTALOGGER_PROXY_MODE": "tor",
            "INSTALOGGER_PROXY_URL": "socks5://127.0.0.1:9050",
            "INSTALOGGER_PROXY_SCOPE_MEDIA": "1",
        }
        with patch.dict(os.environ, env_on, clear=False):
            self.assertEqual(
                net_transport.get_cli_proxy_args("yt-dlp", "media_download"),
                ["--proxy", "socks5h://127.0.0.1:9050"],
            )
            self.assertEqual(
                net_transport.get_cli_proxy_args("curl", "media_download"),
                ["--socks5-hostname", "127.0.0.1:9050"],
            )

    def test_apply_shield_to_session_disables_trust_env_and_applies_proxy(self):
        class FakeSession:
            def __init__(self):
                self.trust_env = True
                self.proxies = {}
                self.hooks = {"response": []}

        env = {
            "INSTALOGGER_PROXY_MODE": "proxy",
            "INSTALOGGER_PROXY_URL": "socks5://usr:pw@198.51.100.5:1080",
            "INSTALOGGER_PROXY_SCOPE_API": "1",
        }
        with patch.dict(os.environ, env, clear=False):
            sess = FakeSession()
            net_transport.apply_shield_to_session(sess, "instagram_api")
            self.assertFalse(sess.trust_env)
            self.assertEqual(sess.proxies.get("https"), "socks5h://usr:pw@198.51.100.5:1080")
            self.assertIn("127.0.0.1", sess.proxies.get("no_proxy", ""))
            self.assertEqual(len(sess.hooks["response"]), 1)
            # Re-applying shield on a reused Session must replace rather than accumulate hooks
            net_transport.apply_shield_to_session(sess, "instagram_api")
            net_transport.apply_shield_to_session(sess, "instagram_api")
            self.assertEqual(len(sess.hooks["response"]), 1)


if __name__ == "__main__":
    unittest.main()
