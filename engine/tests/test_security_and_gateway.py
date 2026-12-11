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
        self.assertTrue(is_quota_exceeded_error(429, "Insufficient credits remaining"))
        self.assertFalse(is_quota_exceeded_error(429, "Too many requests per second"))
        self.assertFalse(is_quota_exceeded_error(429, "Rate limit exceeded. Upgrade your plan for higher RPM."))
        self.assertFalse(is_quota_exceeded_error(429, "Concurrency limit reached"))
        self.assertFalse(is_quota_exceeded_error(429, "Burst limit exceeded"))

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


class MultiProviderGatewayTests(unittest.TestCase):
    def _make_temp_db(self, slots, mode="priority"):
        import json
        import sqlite3
        import tempfile

        tf = tempfile.NamedTemporaryFile(suffix=".db", delete=False)
        tf.close()
        conn = sqlite3.connect(tf.name)
        conn.execute("CREATE TABLE system_settings (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
        conn.execute(
            "CREATE TABLE relay_cache (cache_key TEXT PRIMARY KEY, provider TEXT NOT NULL, payload_json TEXT NOT NULL, expires_at INTEGER NOT NULL)"
        )
        conn.execute("INSERT INTO system_settings VALUES ('relay_api_mode', ?)", (mode,))
        conn.execute("INSERT INTO system_settings VALUES ('relay_api_keys_json', ?)", (json.dumps(slots),))
        conn.commit()
        conn.close()
        self.addCleanup(lambda: os.path.exists(tf.name) and os.unlink(tf.name))
        return tf.name

    def test_provider_prefix_detection_and_media_allowlist(self):
        from engine.gateway_providers import detect_provider_from_key, normalize_provider
        from engine.gateway_providers.base import is_allowed_media_url as gw_allowed_media

        self.assertEqual(detect_provider_from_key("ash_live_abc123"), "apish")
        self.assertEqual(detect_provider_from_key("ext_987654321"), "extracto")
        self.assertEqual(detect_provider_from_key("apify_api_xyz123"), "apify")
        self.assertIsNone(detect_provider_from_key("random_key_123"))
        self.assertEqual(normalize_provider("api.sh"), "apish")
        self.assertEqual(normalize_provider("Extracto.Cloud"), "extracto")

        self.assertTrue(gw_allowed_media("https://media.giphy.com/media/abc/giphy.gif"))
        self.assertTrue(gw_allowed_media("https://scontent.cdninstagram.com/v/p.jpg"))
        self.assertFalse(gw_allowed_media("http://media.giphy.com/media/abc/giphy.gif"))
        self.assertFalse(gw_allowed_media("https://evil.example/gif.gif"))

    def test_host_pinning_refuses_mismatched_host(self):
        from engine.gateway_providers.base import host_pinned_http_request

        code, body, hdrs, _lat, err = host_pinned_http_request(
            "GET",
            "https://attacker.example/v1/account",
            auth_headers={"x-api-key": "ash_live_secret"},
            expected_host="api.api.sh",
        )
        self.assertEqual(code, 0)
        self.assertEqual(body, "")
        self.assertIn("Host pin mismatch", err or "")

    def test_apish_adapter_user_posts_sync_and_5xx_zero_credit(self):
        import json
        from engine.gateway_providers.apish import ApiShAdapter

        adapter = ApiShAdapter()
        slot = {"id": "k1", "api_key": "ash_live_test", "provider": "apish", "plan": "free"}

        with mock.patch("engine.gateway_providers.apish.host_pinned_http_request") as m_req:
            # 0-credit /v1/account
            m_req.return_value = (
                200,
                json.dumps({"credits": {"remaining": 842, "used": 158, "limit": 1000}}),
                {},
                45,
                None,
            )
            sync_res = adapter.sync_quota(slot)
            self.assertEqual(sync_res.status, "SUCCESS")
            self.assertTrue(sync_res.zero_credit)
            self.assertEqual(sync_res.credits_used, 0)
            self.assertEqual(sync_res.remote_remaining, 842)
            self.assertEqual(sync_res.remote_limit, 1000)

            # User info with credit headers
            m_req.return_value = (
                200,
                json.dumps({
                    "user": {
                        "id": "42",
                        "username": "nasa",
                        "full_name": "NASA",
                        "biography": "Space",
                        "follower_count": 9000,
                        "following_count": 10,
                        "media_count": 500,
                        "profile_pic_url_hd": "https://scontent.cdninstagram.com/nasa.jpg",
                    }
                }),
                {"x-credits-used": "1", "x-credits-remaining": "841"},
                70,
                None,
            )
            u_res = adapter.fetch_user_info(slot, "nasa")
            self.assertEqual(u_res.status, "SUCCESS")
            self.assertEqual(u_res.credits_used, 1)
            self.assertEqual(u_res.remote_remaining, 841)
            self.assertEqual(u_res.data["data"]["user"]["edge_followed_by"]["count"], 9000)

            # Posts with carousel slides + untrusted URL filtered
            m_req.return_value = (
                200,
                json.dumps({
                    "items": [{
                        "shortcode": "ABC123",
                        "display_url": "https://scontent.cdninstagram.com/cover.jpg",
                        "caption": "Hello",
                        "like_count": 120,
                        "taken_at": 1700000000,
                        "children": [
                            {"display_url": "https://scontent.cdninstagram.com/s1.jpg"},
                            {"display_url": "https://evil.example/bad.jpg"},
                        ],
                    }],
                    "next_cursor": "cur_2",
                    "has_more": True,
                }),
                {"x-credits-used": "1", "x-credits-remaining": "840"},
                80,
                None,
            )
            p_res = adapter.fetch_posts(slot, "nasa")
            self.assertEqual(p_res.status, "PARTIAL")
            self.assertTrue(p_res.has_next_page)
            self.assertEqual(p_res.next_cursor, "cur_2")
            self.assertEqual(len(p_res.data[0]["node"]["slides"]), 1)

            # 5xx charges 0 credits
            m_req.return_value = (503, json.dumps({"error": "upstream down"}), {}, 50, None)
            err_res = adapter.fetch_user_info(slot, "nasa")
            self.assertEqual(err_res.status, "API_ERROR")
            self.assertEqual(err_res.credits_used, 0)

    def test_extracto_adapter_async_stories_gif_comments_and_limits(self):
        import json
        from engine.gateway_providers.extracto import ExtractoAdapter

        adapter = ExtractoAdapter()
        slot = {"id": "k_ext", "api_key": "ext_test123", "provider": "extracto", "plan": "free"}

        with mock.patch("engine.gateway_providers.extracto.host_pinned_http_request") as m_req, \
             mock.patch("engine.gateway_providers.extracto.time.sleep", return_value=None):
            # 0-credit /limits
            m_req.return_value = (
                200,
                json.dumps({"data": {"credits": {"remaining": 2400, "used": 100, "limit": 2500}}}),
                {},
                30,
                None,
            )
            lim = adapter.sync_quota(slot)
            self.assertEqual(lim.status, "SUCCESS")
            self.assertEqual(lim.remote_remaining, 2400)
            self.assertTrue(lim.zero_credit)

            # Queue -> Poll ("ok" official terminal status) -> Results for active 24h stories
            m_req.side_effect = [
                (200, json.dumps({"run": {"id": "run_1", "status": "queued"}}), {}, 40, None),
                (200, json.dumps({"run": {"id": "run_1", "status": "ok"}}), {}, 35, None),
                (
                    200,
                    json.dumps({
                        "meta": {"credits_used": 2, "credits_remaining": 2398},
                        "results": [{
                            "id": "st_99",
                            "videoUrl": "https://video.xx.fbcdn.net/story.mp4",
                            "imageUrl": "https://scontent.cdninstagram.com/story.jpg",
                            "takenAt": "2026-03-10T12:00:00Z",
                        }],
                    }),
                    {},
                    45,
                    None,
                ),
            ]
            st_res = adapter.fetch_stories(slot, "nasa")
            self.assertEqual(st_res.status, "SUCCESS")
            self.assertEqual(st_res.credits_used, 2)
            self.assertEqual(st_res.remote_remaining, 2398)
            self.assertEqual(len(st_res.data), 1)
            self.assertEqual(st_res.data[0]["media_type"], "video")
            # Verify queue request wrapped payload inside {"input": {...}}
            queue_call = m_req.call_args_list[1]
            self.assertIn("input", queue_call.kwargs.get("json_body") or {})
            self.assertEqual(queue_call.kwargs["json_body"]["input"]["usernames"], ["nasa"])

            # Direct results GIF comment normalization
            m_req.side_effect = None
            m_req.return_value = (
                200,
                json.dumps({
                    "results": [{
                        "id": "c_1",
                        "ownerUsername": "alice",
                        "text": "nice!",
                        "gifUrl": "https://media.giphy.com/media/123/giphy.gif",
                        "gifId": "123",
                        "likesCount": 4,
                    }]
                }),
                {},
                50,
                None,
            )
            c_res = adapter.fetch_comments(slot, "ABC123")
            self.assertEqual(c_res.status, "SUCCESS")
            self.assertEqual(c_res.data[0]["media_type"], "gif")
            self.assertEqual(c_res.data[0]["media_key"], "gif_123")

            low_credit_slot = {
                "id": "k_ext_low",
                "api_key": "ext_test123",
                "provider": "extracto",
                "plan": "free",
                "remote_remaining": 120,
            }
            m_req.reset_mock()
            m_req.return_value = (402, json.dumps({"error": "Not enough credits."}), {}, 40, None)
            p_res = adapter.fetch_posts(low_credit_slot, "nasa", limit=250)
            self.assertEqual(p_res.status, "API_ERROR")
            sent_body = m_req.call_args.kwargs["json_body"]["input"]
            self.assertEqual(sent_body["resultsLimit"], 118)

            zero_credit_slot = {
                "id": "k_ext_zero",
                "api_key": "ext_test123",
                "provider": "extracto",
                "plan": "free",
                "remote_remaining": 2,
            }
            p_zero = adapter.fetch_posts(zero_credit_slot, "nasa", limit=25)
            self.assertEqual(p_zero.status, "QUOTA_EXCEEDED")

    def test_hasdata_adapter_credits_gif_and_carousel_slides(self):
        import json
        from engine.gateway_providers.hasdata import HasDataAdapter

        adapter = HasDataAdapter()
        slot = {"id": "k_hd", "api_key": "hd_secret", "provider": "hasdata", "plan": "free"}

        with mock.patch("engine.gateway_providers.hasdata.host_pinned_http_request") as m_req:
            m_req.return_value = (
                200,
                json.dumps({
                    "post": {
                        "childPosts": [
                            {"displayUrl": "https://scontent.cdninstagram.com/slide1.jpg"},
                            {"videoUrl": "https://video.xx.fbcdn.net/slide2.mp4"},
                        ]
                    },
                    "comments": [{
                        "id": "hc_1",
                        "ownerUsername": "bob",
                        "text": "",
                        "giphyUrl": "https://i.giphy.com/media/xyz/200.gif",
                        "likesCount": 7,
                    }],
                    "nextPageToken": "tok_next",
                }),
                {},
                90,
                None,
            )
            res = adapter.fetch_comments(slot, "POST99")
            self.assertEqual(res.status, "PARTIAL")
            self.assertEqual(res.credits_used, 10)
            self.assertEqual(res.next_cursor, "tok_next")
            self.assertEqual(res.data[0]["media_type"], "gif")
            self.assertEqual(len(res.extra.get("post_slides") or []), 2)

            # Error charges 0 credits & profile call uses `handle` query param (not `username`)
            m_req.return_value = (500, json.dumps({"error": "fail"}), {}, 40, None)
            err = adapter.fetch_user_info(slot, "nasa")
            self.assertEqual(err.credits_used, 0)
            called_params = m_req.call_args.kwargs.get("query_params") or {}
            self.assertEqual(called_params.get("handle"), "nasa")
            self.assertNotIn("username", called_params)

    def test_apify_adapter_limits_hidden_likes_and_partial_comments(self):
        import json
        from engine.gateway_providers.apify import ApifyAdapter

        adapter = ApifyAdapter()
        slot = {"id": "k_ap", "api_key": "apify_api_secret", "provider": "apify", "plan": "free"}

        with mock.patch("engine.gateway_providers.apify.host_pinned_http_request") as m_req:
            m_req.return_value = (
                200,
                json.dumps({"data": {"limits": {"maxMonthlyUsageUsd": 5.0}, "current": {"monthlyUsageUsd": 1.25}}}),
                {},
                60,
                None,
            )
            lim = adapter.sync_quota(slot)
            self.assertEqual(lim.status, "SUCCESS")
            self.assertEqual(lim.remote_limit, 500)
            self.assertEqual(lim.remote_used, 125)
            self.assertEqual(lim.remote_remaining, 375)

            # -1 hidden likes clamped to 0
            m_req.return_value = (
                200,
                json.dumps([{
                    "shortCode": "TAG1",
                    "displayUrl": "https://scontent.cdninstagram.com/tag1.jpg",
                    "likesCount": -1,
                    "commentsCount": 2,
                    "timestamp": "2026-03-01T00:00:00Z",
                }]),
                {},
                120,
                None,
            )
            t_res = adapter.fetch_tagged_posts(slot, "nasa")
            self.assertEqual(t_res.status, "SUCCESS")
            self.assertEqual(t_res.data[0]["node"]["edge_media_preview_like"]["count"], 0)

            # 15 comments returned when limit=50 marks PARTIAL, extracts avatars, normalized GIFs, and nested replies
            m_req.return_value = (
                200,
                json.dumps([
                    {
                        "id": "cm_0",
                        "ownerUsername": "u0",
                        "ownerProfilePicUrl": "https://scontent.cdninstagram.com/avatar_u0.jpg",
                        "text": "check this gif",
                        "gifUrl": "https://giphy.com/gifs/happy-dance-3o7abKhOpu0NwenH3O",
                        "replies": [
                            {
                                "id": "cm_0_r1",
                                "ownerUsername": "u_reply",
                                "ownerProfilePicUrl": "https://scontent.cdninstagram.com/avatar_r1.jpg",
                                "text": "nested reply!",
                                "stickerUrl": "https://lookaside.fbsbx.com/sticker/999.webp",
                            }
                        ],
                    }
                ] + [{"id": f"cm_{i}", "ownerUsername": "u", "text": "hi"} for i in range(1, 15)]),
                {},
                110,
                None,
            )
            c_res = adapter.fetch_comments(slot, "TAG1", limit=50)
            self.assertEqual(c_res.status, "PARTIAL")
            self.assertTrue(c_res.has_next_page)
            called_url = m_req.call_args.kwargs.get("url") or (m_req.call_args.args[1] if len(m_req.call_args.args) > 1 else "")
            self.assertIn("instagram-comment-scraper", called_url)
            self.assertTrue(m_req.call_args.kwargs["json_body"]["includeNestedComments"])
            self.assertEqual(c_res.data[0]["author_avatar_url"], "https://scontent.cdninstagram.com/avatar_u0.jpg")
            self.assertEqual(
                c_res.data[0]["media_url"],
                "https://media.giphy.com/media/3o7abKhOpu0NwenH3O/giphy.gif",
            )
            nested = next((x for x in c_res.data if x.get("comment_id") == "cm_0_r1"), None)
            self.assertIsNotNone(nested)
            self.assertEqual(nested["parent_comment_id"], "cm_0")
            self.assertEqual(nested["author_avatar_url"], "https://scontent.cdninstagram.com/avatar_r1.jpg")
            self.assertEqual(nested["media_type"], "sticker")

    def test_smart_router_capability_order_priority_failover_and_cache(self):
        import json
        from engine.relay_gateway import RelayGatewayClient, _select_candidate_keys, load_gateway_config

        db_path = self._make_temp_db([
            {"id": "k_scr", "label": "Scraper", "api_key": "scr_1111", "provider": "scraperapi", "plan": "free"},
            {"id": "k_ext", "label": "Extracto", "api_key": "ext_2222", "provider": "extracto", "plan": "free"},
            {"id": "k_ash", "label": "ApiSH", "api_key": "ash_live_3333", "provider": "apish", "plan": "free"},
        ])
        cfg = load_gateway_config(db_path)

        # Profiles should prefer apish before scraperapi and extracto
        prof_cands = [k["id"] for k in _select_candidate_keys(cfg, capability="profiles")]
        self.assertEqual(prof_cands[0], "k_ash")

        # Stories should prefer extracto before scraperapi (apish excluded because it lacks active stories)
        story_cands = [k["id"] for k in _select_candidate_keys(cfg, capability="stories")]
        self.assertEqual(story_cands, ["k_ext", "k_scr"])

        # Manual priority override should push scraperapi ahead of apish
        cfg["keys"][0]["priority"] = 50
        prof_override = [k["id"] for k in _select_candidate_keys(cfg, capability="profiles")]
        self.assertEqual(prof_override[0], "k_scr")

        # Cross-provider failover: apish returns 402 -> automatically falls back to scraperapi, then caches result
        client = RelayGatewayClient(db_path=db_path)
        with mock.patch("engine.gateway_providers.apish.host_pinned_http_request") as m_ash, \
             mock.patch("engine.gateway_providers.scraperapi.host_pinned_http_request") as m_scr, \
             mock.patch("engine.relay_gateway._pace_key", return_value=None):
            m_ash.return_value = (402, json.dumps({"error": "Payment required / quota exceeded"}), {}, 30, None)
            m_scr.return_value = (
                200,
                json.dumps({
                    "data": {
                        "id": "77",
                        "username": "nasa",
                        "full_name": "NASA",
                        "follower_count": 500,
                        "following_count": 5,
                        "media_count": 20,
                        "profile_pic_url": "https://scontent.cdninstagram.com/nasa.jpg",
                    }
                }),
                {},
                55,
                None,
            )
            st, data, meta = client.fetch_user_info("nasa")
            self.assertEqual(st, "SUCCESS")
            self.assertEqual(meta["provider"], "scraperapi")
            self.assertEqual(data["data"]["user"]["username"], "nasa")

            # Second call hits SQLite relay_cache without invoking HTTP again
            m_scr.reset_mock()
            st2, data2, meta2 = client.fetch_user_info("nasa")
            self.assertEqual(st2, "SUCCESS")
            self.assertTrue(meta2.get("cached"))
            self.assertEqual(m_scr.call_count, 0)

    def test_unsupported_capability_returns_unsupported_not_rate_limited(self):
        from engine.relay_gateway import RelayGatewayClient

        db_path = self._make_temp_db([
            {"id": "k_ext", "label": "ExtractoOnly", "api_key": "ext_2222", "provider": "extracto", "plan": "custom", "monthly_limit": 15000},
        ])
        client = RelayGatewayClient(db_path=db_path)
        st, data, meta = client.fetch_highlights("nasa")
        self.assertEqual(st, "UNSUPPORTED")
        self.assertEqual(data, [])
        self.assertIn("supports 'highlights'", meta.get("error", ""))

    def test_extracto_results_cursor_pagination_and_unlimited_comments(self):
        import json
        from engine.gateway_providers.extracto import ExtractoAdapter

        adapter = ExtractoAdapter()
        slot = {"id": "k_ext", "api_key": "ext_secret", "provider": "extracto", "plan": "custom"}

        with mock.patch("engine.gateway_providers.extracto.host_pinned_http_request") as m_req, \
             mock.patch("engine.gateway_providers.extracto.time.sleep", return_value=None):
            m_req.side_effect = [
                (200, json.dumps({"run": {"id": "run_99", "status": "queued"}}), {}, 40, None),
                (200, json.dumps({"run": {"id": "run_99", "status": "completed", "credits_used": 3}}), {}, 30, None),
                (
                    200,
                    json.dumps({
                        "results": [
                            {
                                "id": f"c_{i}",
                                "ownerUsername": f"u_{i}",
                                "text": f"msg {i}",
                                "replies": [{"id": f"r_{i}", "ownerUsername": "rep", "text": "reply"}] if i == 0 else [],
                            }
                            for i in range(12)
                        ],
                        "next_cursor": "cur_page_2",
                    }),
                    {},
                    45,
                    None,
                ),
                (
                    200,
                    json.dumps({
                        "results": [{"id": f"c_{i}", "ownerUsername": f"u_{i}", "text": f"msg {i}"} for i in range(12, 20)],
                        "next_cursor": None,
                    }),
                    {},
                    40,
                    None,
                ),
            ]
            res = adapter.fetch_comments(slot, "DEMO_CODE", limit=0)
            self.assertEqual(res.status, "SUCCESS")
            self.assertEqual(len(res.data), 21)
            queue_body = m_req.call_args_list[0].kwargs.get("json_body") or {}
            self.assertEqual(queue_body["input"]["maxCommentsPerPost"], 0)
            second_res_params = m_req.call_args_list[3].kwargs.get("query_params") or {}
            self.assertEqual(second_res_params.get("cursor"), "cur_page_2")

    def test_gateway_paginates_comments_and_posts_across_cursors(self):
        import json
        from engine.relay_gateway import RelayGatewayClient

        db_path = self._make_temp_db([
            {"id": "k_scr", "label": "Scraper", "api_key": "scr_1111", "provider": "scraperapi", "plan": "free"},
        ])
        client = RelayGatewayClient(db_path=db_path)

        with mock.patch("engine.gateway_providers.scraperapi.host_pinned_http_request") as m_scr, \
             mock.patch("engine.relay_gateway._pace_key", return_value=None):
            m_scr.side_effect = [
                (
                    200,
                    json.dumps({
                        "result": {
                            "items": [{"id": f"cm_{i}", "text": f"hi {i}", "user": {"username": "alice"}} for i in range(12)],
                            "pageInfo": {"hasNextPage": True, "endCursor": "cursor_2"},
                        }
                    }),
                    {},
                    40,
                    None,
                ),
                (
                    200,
                    json.dumps({
                        "result": {
                            "items": [{"id": f"cm_{i}", "text": f"hi {i}", "user": {"username": "bob"}} for i in range(12, 22)],
                            "pageInfo": {"hasNextPage": False},
                        }
                    }),
                    {},
                    40,
                    None,
                ),
            ]
            st, items, meta = client.fetch_comments("POST_PAG", limit=0)
            self.assertEqual(st, "SUCCESS")
            self.assertEqual(len(items), 22)
            self.assertFalse(meta.get("has_next_page"))
            second_payload = m_scr.call_args_list[1].kwargs.get("json_body") or {}
            self.assertEqual(second_payload.get("endCursor"), "cursor_2")

            m_scr.reset_mock()
            m_scr.side_effect = [
                (
                    200,
                    json.dumps({
                        "result": {
                            "items": [{"id": f"p_{i}", "shortcode": f"SC_{i}", "type": "image", "url": "https://scontent.cdninstagram.com/a.jpg"} for i in range(12)],
                            "pageInfo": {"hasNextPage": True, "endCursor": "posts_p2"},
                        }
                    }),
                    {},
                    40,
                    None,
                ),
                (
                    200,
                    json.dumps({
                        "result": {
                            "items": [{"id": f"p_{i}", "shortcode": f"SC_{i}", "type": "image", "url": "https://scontent.cdninstagram.com/a.jpg"} for i in range(12, 25)],
                            "pageInfo": {"hasNextPage": False},
                        }
                    }),
                    {},
                    40,
                    None,
                ),
            ]
            pst, pitems, pmeta = client.fetch_posts("sample_creator", limit=0)
            self.assertEqual(pst, "SUCCESS")
            self.assertEqual(len(pitems), 25)
            self.assertFalse(pmeta.get("has_next_page"))
            second_post_payload = m_scr.call_args_list[1].kwargs.get("json_body") or {}
            self.assertEqual(second_post_payload.get("endCursor"), "posts_p2")

    def test_per_key_scopes_renewal_schedule_archive_and_standby_hotswap(self):
        import time
        from engine.relay_gateway import (
            _compute_next_reset_at_ms,
            _normalize_key_slot,
            _select_candidate_keys,
            _slot_supports_capability,
            load_gateway_config,
        )

        now_ms = int(time.time() * 1000)

        # 1. Renewal schedule calculations
        self.assertEqual(_compute_next_reset_at_ms("manual", from_ms=now_ms), 0)
        self.assertEqual(
            _compute_next_reset_at_ms("every_n_days", interval_days=14, from_ms=now_ms),
            now_ms + 14 * 86_400_000,
        )
        self.assertGreater(_compute_next_reset_at_ms("monthly", day_of_month=10, from_ms=now_ms), now_ms)

        # 2. Per-key capability scopes + alias mapping
        scoped = _normalize_key_slot(
            {
                "id": "k_scoped",
                "api_key": "ash_live_scope1",
                "provider": "apish",
                "enabled_capabilities": ["highlights", "posts"],
            },
            0,
            "2026-06",
            today_now="2026-06-01",
            now_ms=now_ms,
        )
        self.assertTrue(_slot_supports_capability(scoped, "highlights"))
        self.assertTrue(_slot_supports_capability(scoped, "highlight_items"))
        self.assertTrue(_slot_supports_capability(scoped, "posts"))
        self.assertTrue(_slot_supports_capability(scoped, "post_details"))
        self.assertFalse(_slot_supports_capability(scoped, "comments"))
        self.assertFalse(_slot_supports_capability(scoped, "profiles"))

        # 3. Exhausted key past next_reset_at automatically resets and reactivates
        due_slot = _normalize_key_slot(
            {
                "id": "k_due",
                "api_key": "ext_due123",
                "provider": "extracto",
                "monthly_used": 2500,
                "monthly_limit": 2500,
                "status": "quota_exceeded",
                "reset_period": "every_n_days",
                "reset_interval_days": 30,
                "next_reset_at": now_ms - 5_000,
                "auto_reactivate_on_reset": True,
            },
            0,
            "2026-06",
            today_now="2026-06-01",
            now_ms=now_ms,
        )
        self.assertEqual(due_slot["monthly_used"], 0)
        self.assertEqual(due_slot["status"], "active")
        self.assertGreater(due_slot["next_reset_at"], now_ms)

        # 4. Archived key with due scheduled timer restores automatically
        sched_arch = _normalize_key_slot(
            {
                "id": "k_arch_timer",
                "api_key": "ash_live_arch1",
                "provider": "apish",
                "status": "archived",
                "reset_period": "manual",
                "auto_unarchive_at": now_ms - 1_000,
            },
            0,
            "2026-06",
            today_now="2026-06-01",
            now_ms=now_ms,
        )
        self.assertEqual(sched_arch["status"], "active")
        self.assertEqual(sched_arch["auto_unarchive_at"], 0)

        # 5. Standby Hot-Swap promotes archived standby key when active pool is exhausted
        db_path = self._make_temp_db([
            {
                "id": "k_active_full",
                "label": "Exhausted Active",
                "api_key": "ash_live_full1",
                "provider": "apish",
                "monthly_used": 1000,
                "monthly_limit": 1000,
                "status": "quota_exceeded",
                "reset_period": "manual",
            },
            {
                "id": "k_standby",
                "label": "Standby Reserve",
                "api_key": "ash_live_reserve2",
                "provider": "apish",
                "monthly_used": 0,
                "monthly_limit": 1000,
                "status": "archived",
                "reset_period": "manual",
                "auto_unarchive_when_pool_exhausted": True,
            },
        ])
        cfg = load_gateway_config(db_path)
        self.assertEqual(cfg["archived_key_count"], 1)
        self.assertEqual(cfg["standby_hot_swap_count"], 1)
        promoted = _select_candidate_keys(
            cfg,
            capability="profiles",
            db_path=db_path,
            allow_standby_promotion=True,
        )
        self.assertEqual([k["id"] for k in promoted], ["k_standby"])
        self.assertEqual(promoted[0]["status"], "active")
        # Reloading from DB confirms promotion was persisted
        cfg_after = load_gateway_config(db_path)
        self.assertEqual(cfg_after["archived_key_count"], 0)
        self.assertEqual(cfg_after["active_key_count"], 1)


if __name__ == "__main__":
    unittest.main()


