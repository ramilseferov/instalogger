"""
Provider-agnostic Cloud API Gateway client for InstaLogger Python engine.
Uses `curl` with stdin header injection (`-H @-`) so the Bearer credential never appears
in process arguments and TLS/HTTP2 fingerprints pass edge protections reliably on Termux/Linux.
"""

from __future__ import annotations

import ipaddress
import json
import os
import shutil
import sqlite3
import subprocess
import sys
import threading
import time
from datetime import datetime, timezone
from typing import Any, Dict, List, Optional, Tuple
from urllib.parse import urlparse

DEFAULT_BASE_URL = "https://scraperapi.to/scrape/instagram-scraper"
DEFAULT_DB_PATH = os.environ.get("INSTALOGGER_DB_PATH", "data/instalogger.db")

PLANS: Dict[str, Dict[str, Any]] = {
    "free": {"limit": 1_000, "min_interval": 0.65, "max_rps": 2},
    "pro": {"limit": 50_000, "min_interval": 0.25, "max_rps": 5},
    "ultra": {"limit": 250_000, "min_interval": 0.12, "max_rps": 10},
    "mega": {"limit": 1_000_000, "min_interval": 0.06, "max_rps": 20},
}

_PACE_LOCK = threading.Lock()
_LAST_CALL_MONO = 0.0


def _emit_log(level: str, message: str) -> None:
    try:
        payload = json.dumps(
            {"level": str(level or "I").upper()[:1], "tag": "RelayGatewayPy", "message": str(message)},
            ensure_ascii=False,
        )
        sys.stderr.write(f"[ENGINE_LOG] {payload}\n")
        sys.stderr.flush()
    except Exception:
        pass


def current_year_month() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m")


def mask_api_key(raw: str) -> str:
    clean = (raw or "").strip()
    if not clean:
        return ""
    if len(clean) <= 4:
        return "••••"
    return "••••" + clean[-4:]


def validate_base_url(raw_url: str) -> Tuple[bool, str]:
    """Validate HTTPS endpoint URL strictly against SSRF and local/private targets."""
    candidate = (raw_url or "").strip().rstrip("/")
    if not candidate:
        return False, "Endpoint URL cannot be empty"
    try:
        parsed = urlparse(candidate)
    except Exception:
        return False, "Invalid endpoint URL format"

    if parsed.scheme.lower() != "https":
        return False, "Endpoint URL must use HTTPS"
    if parsed.username or parsed.password:
        return False, "Credentials in URL are not allowed"

    host = (parsed.hostname or "").strip().lower().strip("[]")
    if not host or "." not in host:
        return False, "Invalid public host"
    if host == "localhost" or host.endswith((".localhost", ".local", ".internal")):
        return False, "Local/internal hosts are not permitted"

    try:
        ip = ipaddress.ip_address(host)
        if ip.is_private or ip.is_loopback or ip.is_link_local or ip.is_multicast or ip.is_reserved or ip.is_unspecified:
            return False, "Private or reserved IP endpoints are not permitted"
    except ValueError:
        pass

    return True, candidate


def _bool_setting(raw: Optional[str], default: bool = True) -> bool:
    if raw is None or str(raw).strip() == "":
        return default
    return str(raw).strip().lower() not in ("0", "false", "no", "off")


def _open_db(db_path: str = DEFAULT_DB_PATH) -> Optional[sqlite3.Connection]:
    if not db_path or not os.path.exists(db_path):
        return None
    try:
        conn = sqlite3.connect(db_path, timeout=5.0)
        conn.execute("PRAGMA busy_timeout = 5000")
        return conn
    except Exception:
        return None


def load_gateway_config(db_path: str = DEFAULT_DB_PATH) -> Dict[str, Any]:
    settings: Dict[str, str] = {}
    conn = _open_db(db_path)
    if conn is not None:
        try:
            cur = conn.execute(
                "SELECT key, value FROM system_settings WHERE key LIKE 'relay_%'"
            )
            for k, v in cur.fetchall():
                settings[str(k)] = str(v or "")
        except Exception:
            pass
        finally:
            conn.close()

    api_key = (settings.get("relay_api_key") or os.environ.get("INSTALOGGER_RELAY_API_KEY") or "").strip()
    mode = (settings.get("relay_api_mode") or "fallback").strip().lower()
    if mode not in ("off", "fallback", "priority"):
        mode = "fallback"

    plan = (settings.get("relay_api_plan") or "free").strip().lower()
    if plan not in PLANS:
        plan = "free"

    raw_url = (settings.get("relay_api_base_url") or DEFAULT_BASE_URL).strip().rstrip("/")
    ok_url, clean_url = validate_base_url(raw_url)
    base_url = clean_url if ok_url else DEFAULT_BASE_URL

    month_now = current_year_month()
    stored_month = (settings.get("relay_api_usage_month") or "").strip()
    try:
        monthly_used = int(settings.get("relay_api_monthly_used") or "0") if stored_month == month_now else 0
    except ValueError:
        monthly_used = 0
    monthly_limit = PLANS[plan]["limit"]

    return {
        "api_key": api_key,
        "has_key": bool(api_key),
        "key_masked": mask_api_key(api_key),
        "mode": mode,
        "plan": plan,
        "base_url": base_url,
        "monthly_used": max(0, monthly_used),
        "monthly_limit": monthly_limit,
        "usage_month": month_now,
        "min_interval": PLANS[plan]["min_interval"],
        "features": {
            "stories": _bool_setting(settings.get("relay_feat_stories"), True),
            "comments": _bool_setting(settings.get("relay_feat_comments"), True),
            "profiles": _bool_setting(settings.get("relay_feat_profiles"), True),
            "audience": _bool_setting(settings.get("relay_feat_audience"), True),
        },
        "last_status": settings.get("relay_last_status") or "idle",
        "last_error": settings.get("relay_last_error") or "",
        "last_latency_ms": int(settings.get("relay_last_latency_ms") or "0") if str(settings.get("relay_last_latency_ms") or "0").isdigit() else 0,
    }


def _record_usage(
    status: str,
    latency_ms: int,
    error_msg: str = "",
    increment: bool = True,
    db_path: str = DEFAULT_DB_PATH,
) -> None:
    conn = _open_db(db_path)
    if conn is None:
        return
    try:
        month_now = current_year_month()
        with conn:
            if increment:
                cur = conn.execute(
                    "SELECT key, value FROM system_settings WHERE key IN ('relay_api_usage_month', 'relay_api_monthly_used')"
                )
                rows = dict(cur.fetchall())
                prev_month = str(rows.get("relay_api_usage_month") or "")
                try:
                    prev_used = int(rows.get("relay_api_monthly_used") or "0") if prev_month == month_now else 0
                except ValueError:
                    prev_used = 0
                next_used = prev_used + 1
                conn.execute(
                    "INSERT INTO system_settings (key, value) VALUES ('relay_api_usage_month', ?1) "
                    "ON CONFLICT(key) DO UPDATE SET value = excluded.value",
                    (month_now,),
                )
                conn.execute(
                    "INSERT INTO system_settings (key, value) VALUES ('relay_api_monthly_used', ?1) "
                    "ON CONFLICT(key) DO UPDATE SET value = excluded.value",
                    (str(next_used),),
                )
            for k, v in [
                ("relay_last_status", status),
                ("relay_last_latency_ms", str(max(0, int(latency_ms)))),
                ("relay_last_error", (error_msg or "")[:240]),
                ("relay_last_checked_at", datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")),
            ]:
                conn.execute(
                    "INSERT INTO system_settings (key, value) VALUES (?1, ?2) "
                    "ON CONFLICT(key) DO UPDATE SET value = excluded.value",
                    (k, v),
                )
    except Exception:
        pass
    finally:
        conn.close()


def _pace(min_interval: float) -> None:
    global _LAST_CALL_MONO
    with _PACE_LOCK:
        now = time.monotonic()
        wait = (_LAST_CALL_MONO + min_interval) - now
        if wait > 0:
            time.sleep(min(wait, 3.0))
        _LAST_CALL_MONO = time.monotonic()


def _normalize_epoch_sec(raw: Any) -> int:
    try:
        v = int(float(raw))
        return v // 1000 if v > 10_000_000_000 else v
    except Exception:
        return 0


def _unwrap_result(root: Any) -> Optional[Dict[str, Any]]:
    if not isinstance(root, dict):
        return None
    if isinstance(root.get("result"), dict):
        return root["result"]
    if isinstance(root.get("data"), dict):
        return root["data"]
    return root


def _has_next_page(container: Optional[Dict[str, Any]]) -> bool:
    if not isinstance(container, dict):
        return False
    pi = container.get("pageInfo") or container.get("page_info")
    if isinstance(pi, dict):
        return bool(pi.get("hasNextPage") or pi.get("has_next_page"))
    return bool(container.get("hasNextPage") or container.get("has_next_page") or container.get("more_available"))


class RelayGatewayClient:
    """Thread-safe Cloud API Gateway client shared across Python workers."""

    def __init__(self, db_path: str = DEFAULT_DB_PATH):
        self.db_path = db_path

    def config(self) -> Dict[str, Any]:
        return load_gateway_config(self.db_path)

    def is_operational(self, feature: Optional[str] = None) -> bool:
        cfg = self.config()
        if not cfg["has_key"] or cfg["mode"] == "off":
            return False
        if cfg["monthly_limit"] > 0 and cfg["monthly_used"] >= cfg["monthly_limit"]:
            return False
        if feature and not cfg["features"].get(feature, True):
            return False
        return True

    def should_try_first(self, feature: str, has_session: bool) -> bool:
        cfg = self.config()
        if not cfg["has_key"] or cfg["mode"] == "off":
            return False
        if cfg["monthly_limit"] > 0 and cfg["monthly_used"] >= cfg["monthly_limit"]:
            return False
        if not cfg["features"].get(feature, True):
            return False
        if cfg["mode"] == "priority":
            return True
        return cfg["mode"] == "fallback" and not has_session

    def should_try_as_fallback(self, feature: str) -> bool:
        cfg = self.config()
        if not cfg["has_key"] or cfg["mode"] != "fallback":
            return False
        if cfg["monthly_limit"] > 0 and cfg["monthly_used"] >= cfg["monthly_limit"]:
            return False
        return bool(cfg["features"].get(feature, True))

    def _post(self, endpoint: str, payload: Dict[str, Any]) -> Dict[str, Any]:
        cfg = self.config()
        api_key = cfg["api_key"]
        if not api_key:
            return {"status": "AUTH_ERROR", "http_code": 0, "latency_ms": 0, "error": "API key not configured", "root": None}

        ok_url, base_url = validate_base_url(cfg["base_url"])
        if not ok_url:
            _record_usage("error", 0, base_url, increment=False, db_path=self.db_path)
            return {"status": "API_ERROR", "http_code": 0, "latency_ms": 0, "error": base_url, "root": None}

        if cfg["monthly_limit"] > 0 and cfg["monthly_used"] >= cfg["monthly_limit"]:
            msg = f"Monthly budget reached ({cfg['monthly_used']}/{cfg['monthly_limit']})"
            _record_usage("rate_limited", 0, msg, increment=False, db_path=self.db_path)
            return {"status": "RATE_LIMITED", "http_code": 429, "latency_ms": 0, "error": msg, "root": None}

        _pace(float(cfg["min_interval"]))
        url = f"{base_url}/{endpoint.lstrip('/')}"
        body_str = json.dumps(payload, ensure_ascii=False)
        started = time.monotonic()

        http_code = 0
        raw_body = ""
        curl_bin = shutil.which("curl")
        try:
            if curl_bin:
                # Pass Authorization header via stdin (`-H @-`) so the token never shows in process args
                cmd = [
                    curl_bin,
                    "-sS",
                    "--connect-timeout", "20",
                    "--max-time", "120",
                    "-X", "POST",
                    "-H", "@-",
                    "-H", "Content-Type: application/json",
                    "-H", "Accept: application/json",
                    "-H", "User-Agent: InstaLogger-Relay/1.0",
                    "--data-raw", body_str,
                    "-w", "\n%{http_code}",
                    url,
                ]
                proc = subprocess.run(
                    cmd,
                    input=f"Authorization: Bearer {api_key}\n",
                    capture_output=True,
                    text=True,
                    timeout=130,
                )
                latency_ms = max(1, int((time.monotonic() - started) * 1000))
                if proc.returncode != 0 and not proc.stdout:
                    err = (proc.stderr or f"curl exit {proc.returncode}").strip()[:180]
                    _record_usage("network_error", latency_ms, err, increment=False, db_path=self.db_path)
                    _emit_log("W", f"Gateway /{endpoint} network error: {err}")
                    return {"status": "NETWORK_ERROR", "http_code": 0, "latency_ms": latency_ms, "error": err, "root": None}
                out_lines = proc.stdout.rsplit("\n", 1)
                if len(out_lines) == 2 and out_lines[1].strip().isdigit():
                    raw_body = out_lines[0]
                    http_code = int(out_lines[1].strip())
                else:
                    raw_body = proc.stdout
                    http_code = 200 if proc.returncode == 0 else 0
            else:
                import requests
                resp = requests.post(
                    url,
                    headers={
                        "Authorization": f"Bearer {api_key}",
                        "Content-Type": "application/json",
                        "Accept": "application/json",
                        "User-Agent": "InstaLogger-Relay/1.0",
                    },
                    data=body_str.encode("utf-8"),
                    timeout=(20, 120),
                    allow_redirects=False,
                )
                latency_ms = max(1, int((time.monotonic() - started) * 1000))
                http_code = resp.status_code
                raw_body = resp.text or ""
        except Exception as exc:
            latency_ms = max(1, int((time.monotonic() - started) * 1000))
            err = f"{type(exc).__name__}: {str(exc)[:140]}"
            _record_usage("network_error", latency_ms, err, increment=False, db_path=self.db_path)
            _emit_log("W", f"Gateway /{endpoint} exception: {err}")
            return {"status": "NETWORK_ERROR", "http_code": 0, "latency_ms": latency_ms, "error": err, "root": None}

        parsed_json: Optional[Dict[str, Any]] = None
        if raw_body.strip().startswith("{"):
            try:
                parsed_json = json.loads(raw_body)
            except Exception:
                parsed_json = None

        def _err_from_body(default_msg: str) -> str:
            if isinstance(parsed_json, dict):
                for key in ("message", "error", "detail"):
                    v = parsed_json.get(key)
                    if isinstance(v, str) and v.strip():
                        return v.strip()[:200]
                    if isinstance(v, dict) and isinstance(v.get("message"), str):
                        return v["message"].strip()[:200]
            return default_msg

        if http_code in (401, 403):
            msg = _err_from_body(f"HTTP {http_code} authentication rejected")
            _record_usage("auth_error", latency_ms, msg, increment=True, db_path=self.db_path)
            _emit_log("W", f"Gateway /{endpoint} auth error HTTP {http_code} ({latency_ms}ms)")
            return {"status": "AUTH_ERROR", "http_code": http_code, "latency_ms": latency_ms, "error": msg, "root": None}

        if http_code == 429:
            msg = _err_from_body("HTTP 429 rate limited")
            _record_usage("rate_limited", latency_ms, msg, increment=True, db_path=self.db_path)
            _emit_log("W", f"Gateway /{endpoint} rate limited ({latency_ms}ms)")
            return {"status": "RATE_LIMITED", "http_code": http_code, "latency_ms": latency_ms, "error": msg, "root": None}

        if not (200 <= http_code <= 299):
            msg = _err_from_body(f"HTTP {http_code} from gateway")
            _record_usage("error", latency_ms, msg, increment=True, db_path=self.db_path)
            _emit_log("W", f"Gateway /{endpoint} HTTP {http_code} ({latency_ms}ms)")
            return {"status": "API_ERROR", "http_code": http_code, "latency_ms": latency_ms, "error": msg, "root": None}

        if parsed_json is None:
            msg = "Invalid JSON response from gateway"
            _record_usage("error", latency_ms, msg, increment=True, db_path=self.db_path)
            return {"status": "API_ERROR", "http_code": http_code, "latency_ms": latency_ms, "error": msg, "root": None}

        if parsed_json.get("error"):
            msg = _err_from_body("Gateway returned error payload")
            _record_usage("error", latency_ms, msg, increment=True, db_path=self.db_path)
            return {"status": "API_ERROR", "http_code": http_code, "latency_ms": latency_ms, "error": msg, "root": None}

        _record_usage("ok", latency_ms, "", increment=True, db_path=self.db_path)
        _emit_log("D", f"Gateway /{endpoint} OK ({latency_ms}ms)")
        return {"status": "SUCCESS", "http_code": http_code, "latency_ms": latency_ms, "error": None, "root": parsed_json}

    # --- 11 Normalized Endpoint Methods ---

    def fetch_user_info(self, username: str) -> Tuple[str, Optional[Dict[str, Any]], Dict[str, Any]]:
        clean = username.strip().lstrip("@").lower()
        res = self._post("userInfo", {"username": clean})
        if res["status"] != "SUCCESS":
            return res["status"], None, res
        container = _unwrap_result(res["root"])
        u = (container or {}).get("user") or (container or {}).get("owner") or (container or {}).get("profile") or container
        if not isinstance(u, dict):
            return "API_ERROR", None, res

        uid = str(u.get("userId") or u.get("id") or u.get("pk") or "")
        uname = str(u.get("username") or clean)
        full_name = str(u.get("fullName") or u.get("full_name") or "")
        bio = str(u.get("biography") or u.get("bio") or "")
        avatar = str(
            u.get("avatarUrl")
            or u.get("profilePicUrlHd")
            or u.get("profile_pic_url_hd")
            or u.get("profilePicUrl")
            or u.get("profile_pic_url")
            or ""
        )
        followers = int(u.get("followersCount") or u.get("followerCount") or u.get("follower_count") or (u.get("edge_followed_by") or {}).get("count") or 0)
        following = int(u.get("followingsCount") or u.get("followingCount") or u.get("following_count") or (u.get("edge_follow") or {}).get("count") or 0)
        posts_cnt = int(u.get("postsCount") or u.get("mediaCount") or u.get("media_count") or (u.get("edge_owner_to_timeline_media") or {}).get("count") or 0)
        is_private = bool(u.get("isPrivate") if "isPrivate" in u else u.get("is_private", False))

        if not uid and not avatar and followers == 0 and posts_cnt == 0 and not full_name and not bio:
            return "API_ERROR", None, res

        # Return exact shape expected by InstagramClient.fetch_web_profile / parse_profile_metadata
        user_obj = {
            "id": uid,
            "pk": uid,
            "username": uname,
            "full_name": full_name,
            "biography": bio,
            "is_private": is_private,
            "followed_by_viewer": False,
            "edge_followed_by": {"count": followers},
            "edge_follow": {"count": following},
            "edge_owner_to_timeline_media": {"count": posts_cnt, "edges": []},
            "profile_pic_url": avatar,
            "profile_pic_url_hd": avatar,
        }
        return "SUCCESS", {"status": "ok", "data": {"user": user_obj}}, res

    def _parse_stories(self, res: Dict[str, Any]) -> Tuple[str, List[Dict[str, Any]], Dict[str, Any]]:
        if res["status"] != "SUCCESS":
            return res["status"], [], res
        container = _unwrap_result(res["root"])
        if not isinstance(container, dict):
            return "API_ERROR", [], res
        arr = container.get("items")
        if arr is None:
            arr = container.get("stories")
        if arr is None:
            arr = container.get("reels")
        if not isinstance(arr, list):
            return "API_ERROR", [], res

        items: List[Dict[str, Any]] = []
        seen = set()
        for obj in arr:
            if not isinstance(obj, dict):
                continue
            sid = str(obj.get("id") or obj.get("pk") or "").strip()
            if not sid or sid in seen:
                continue
            seen.add(sid)
            raw_type = str(obj.get("type") or obj.get("mediaType") or "").lower()
            is_video = "video" in raw_type or obj.get("media_type") == 2 or bool(obj.get("hasAudio")) or bool(obj.get("videoUrl"))
            versions = obj.get("versions") if isinstance(obj.get("versions"), list) else []
            first_ver = next((v.get("url") for v in versions if isinstance(v, dict) and v.get("url")), None)
            primary_url = str(
                obj.get("url")
                or (obj.get("videoUrl") or obj.get("video_url") if is_video else None)
                or first_ver
                or obj.get("thumbnailUrl")
                or obj.get("displayUrl")
                or ""
            )
            if not primary_url:
                continue
            thumb_url = str(obj.get("thumbnailUrl") or obj.get("thumbnail_url") or obj.get("displayUrl") or primary_url)
            audio_obj = obj.get("audio") if isinstance(obj.get("audio"), dict) else {}
            audio_url = str(audio_obj.get("url") or obj.get("audioUrl") or "")
            taken_at = _normalize_epoch_sec(obj.get("takenAt") or obj.get("taken_at") or obj.get("timestamp") or 0)
            items.append({
                "id": sid,
                "media_type": "video" if is_video else "image",
                "cdn_url": primary_url,
                "thumb_url": thumb_url,
                "audio_url": audio_url or None,
                "taken_at": taken_at,
                "dimensions": {
                    "width": int(obj.get("width") or 0),
                    "height": int(obj.get("height") or 0),
                },
            })

        more = _has_next_page(container)
        status = "EMPTY" if not items else ("PARTIAL" if more else "SUCCESS")
        return status, items, {**res, "has_next_page": more}

    def fetch_stories(self, username: str) -> Tuple[str, List[Dict[str, Any]], Dict[str, Any]]:
        clean = username.strip().lstrip("@").lower()
        return self._parse_stories(self._post("stories", {"username": clean}))

    def fetch_highlights(self, username: str) -> Tuple[str, List[Dict[str, Any]], Dict[str, Any]]:
        clean = username.strip().lstrip("@").lower()
        res = self._post("highlights", {"username": clean})
        if res["status"] != "SUCCESS":
            return res["status"], [], res
        container = _unwrap_result(res["root"])
        if not isinstance(container, dict):
            return "API_ERROR", [], res
        arr = container.get("items")
        if arr is None:
            arr = container.get("highlights")
        if arr is None:
            arr = container.get("tray")
        if not isinstance(arr, list):
            return "API_ERROR", [], res

        results: List[Dict[str, Any]] = []
        seen = set()
        for obj in arr:
            if not isinstance(obj, dict):
                continue
            raw_id = str(obj.get("highlightId") or obj.get("id") or obj.get("pk") or "").strip()
            if not raw_id:
                continue
            full_id = raw_id if raw_id.startswith("highlight:") else f"highlight:{raw_id}"
            if full_id in seen:
                continue
            seen.add(full_id)
            title = str(obj.get("title") or "Highlight").strip() or "Highlight"
            cover = str(obj.get("coverUrl") or obj.get("cover_url") or obj.get("thumbnailUrl") or obj.get("url") or "")
            count = int(obj.get("mediaCount") or obj.get("media_count") or obj.get("itemsCount") or 0)
            results.append({
                "id": full_id,
                "title": title,
                "cover_url": cover,
                "media_count": count,
            })

        more = _has_next_page(container)
        status = "EMPTY" if not results else ("PARTIAL" if more else "SUCCESS")
        return status, results, {**res, "has_next_page": more}

    def fetch_highlight_stories(self, highlight_id: str) -> Tuple[str, List[Dict[str, Any]], Dict[str, Any]]:
        raw = str(highlight_id or "").strip()
        full_id = raw if raw.startswith("highlight:") else f"highlight:{raw}"
        return self._parse_stories(self._post("highlightStories", {"highlightId": full_id}))

    def _fetch_media_edges(self, endpoint: str, username: str) -> Tuple[str, List[Dict[str, Any]], Dict[str, Any]]:
        clean = username.strip().lstrip("@").lower()
        res = self._post(endpoint, {"username": clean})
        if res["status"] != "SUCCESS":
            return res["status"], [], res
        container = _unwrap_result(res["root"])
        if not isinstance(container, dict):
            return "API_ERROR", [], res
        arr = container.get("items")
        if arr is None:
            arr = container.get("posts")
        if arr is None:
            arr = container.get("reels")
        if not isinstance(arr, list):
            return "API_ERROR", [], res

        edges: List[Dict[str, Any]] = []
        seen = set()
        for obj in arr:
            if not isinstance(obj, dict):
                continue
            code = str(obj.get("shortcode") or obj.get("code") or "").strip()
            if not code or code in seen:
                continue
            seen.add(code)
            raw_type = str(obj.get("type") or obj.get("mediaType") or "").lower()
            is_video = "video" in raw_type or "reel" in raw_type or bool(obj.get("videoUrl"))
            video_url = str(obj.get("videoUrl") or obj.get("video_url") or (obj.get("url") if is_video else "") or "")
            display_url = str(obj.get("thumbnailUrl") or obj.get("displayUrl") or obj.get("display_url") or obj.get("url") or video_url or "")
            cap_val = obj.get("caption")
            caption_text = cap_val.get("text", "") if isinstance(cap_val, dict) else str(cap_val or "")
            taken_at = _normalize_epoch_sec(obj.get("takenAt") or obj.get("taken_at") or obj.get("timestamp") or 0)
            likes = int(obj.get("likesCount") or obj.get("likeCount") or obj.get("like_count") or 0)
            comments = int(obj.get("commentsCount") or obj.get("commentCount") or obj.get("comment_count") or 0)
            node = {
                "id": str(obj.get("id") or obj.get("pk") or code),
                "shortcode": code,
                "code": code,
                "display_url": display_url,
                "is_video": is_video,
                "video_url": video_url if is_video and video_url else None,
                "edge_media_to_caption": {"edges": [{"node": {"text": caption_text}}]},
                "edge_media_preview_like": {"count": likes},
                "edge_media_to_comment": {"count": comments},
                "taken_at_timestamp": taken_at,
                "owner": {"username": clean},
            }
            edges.append({"node": node})

        more = _has_next_page(container)
        status = "EMPTY" if not edges else ("PARTIAL" if more else "SUCCESS")
        return status, edges, {**res, "has_next_page": more}

    def fetch_posts(self, username: str) -> Tuple[str, List[Dict[str, Any]], Dict[str, Any]]:
        return self._fetch_media_edges("posts", username)

    def fetch_reels(self, username: str) -> Tuple[str, List[Dict[str, Any]], Dict[str, Any]]:
        return self._fetch_media_edges("reels", username)

    def fetch_tagged_posts(self, username: str) -> Tuple[str, List[Dict[str, Any]], Dict[str, Any]]:
        return self._fetch_media_edges("taggedPosts", username)

    def _fetch_users(self, endpoint: str, payload: Dict[str, Any]) -> Tuple[str, List[Dict[str, Any]], Dict[str, Any]]:
        res = self._post(endpoint, payload)
        if res["status"] != "SUCCESS":
            return res["status"], [], res
        container = _unwrap_result(res["root"])
        if not isinstance(container, dict):
            return "API_ERROR", [], res
        arr = container.get("items")
        if arr is None:
            arr = container.get("users") or container.get("followers") or container.get("followings")
        if not isinstance(arr, list):
            return "API_ERROR", [], res

        users: List[Dict[str, Any]] = []
        seen = set()
        for u in arr:
            if not isinstance(u, dict):
                continue
            uname = str(u.get("username") or "").strip()
            if not uname or uname.lower() in seen:
                continue
            seen.add(uname.lower())
            users.append({
                "id": str(u.get("userId") or u.get("id") or u.get("pk") or uname),
                "username": uname,
                "full_name": str(u.get("fullName") or u.get("full_name") or ""),
                "profile_pic_url": str(u.get("avatarUrl") or u.get("profilePicUrl") or u.get("profile_pic_url") or ""),
                "is_private": bool(u.get("isPrivate") if "isPrivate" in u else u.get("is_private", False)),
            })
        more = _has_next_page(container)
        status = "EMPTY" if not users else ("PARTIAL" if more else "SUCCESS")
        return status, users, {**res, "has_next_page": more}

    def fetch_followers(self, username: str) -> Tuple[str, List[Dict[str, Any]], Dict[str, Any]]:
        return self._fetch_users("followers", {"username": username.strip().lstrip("@").lower()})

    def fetch_followings(self, username: str) -> Tuple[str, List[Dict[str, Any]], Dict[str, Any]]:
        return self._fetch_users("followings", {"username": username.strip().lstrip("@").lower()})

    def fetch_likers(self, shortcode: str) -> Tuple[str, List[Dict[str, Any]], Dict[str, Any]]:
        return self._fetch_users("likers", {"shortcode": shortcode.strip()})

    def fetch_comments(self, shortcode: str) -> Tuple[str, List[Dict[str, Any]], Dict[str, Any]]:
        clean = shortcode.strip().split("/")[0].split("?")[0]
        res = self._post("comments", {"shortcode": clean})
        if res["status"] != "SUCCESS":
            return res["status"], [], res
        container = _unwrap_result(res["root"])
        if not isinstance(container, dict):
            return "API_ERROR", [], res
        arr = container.get("items")
        if arr is None:
            arr = container.get("comments")
        if not isinstance(arr, list):
            return "API_ERROR", [], res

        items: List[Dict[str, Any]] = []
        seen = set()
        for c in arr:
            if not isinstance(c, dict):
                continue
            cid = str(c.get("id") or c.get("pk") or "").strip()
            if not cid or cid in seen:
                continue
            seen.add(cid)
            author = c.get("owner") or c.get("user") or c.get("author") or {}
            if not isinstance(author, dict):
                author = {}
            uname = str(author.get("username") or c.get("username") or c.get("authorUsername") or "instagram_user")
            created_sec = _normalize_epoch_sec(c.get("createdAt") or c.get("created_at") or c.get("takenAt") or 0)
            items.append({
                "comment_id": cid,
                "parent_comment_id": str(c.get("parentCommentId") or c.get("parent_comment_id") or "") or None,
                "author_username": uname,
                "author_id": str(author.get("userId") or author.get("id") or author.get("pk") or ""),
                "author_full_name": str(author.get("fullName") or author.get("full_name") or ""),
                "is_verified": bool(author.get("isVerified") or author.get("is_verified", False)),
                "text": str(c.get("text") or c.get("comment") or ""),
                "created_at_sec": created_sec,
                "like_count": int(c.get("likesCount") or c.get("likeCount") or c.get("comment_like_count") or 0),
                "reply_count": int(c.get("repliesCount") or c.get("replyCount") or c.get("child_comment_count") or 0),
            })

        more = _has_next_page(container)
        status = "EMPTY" if not items else ("PARTIAL" if more else "SUCCESS")
        return status, items, {**res, "has_next_page": more}

    def test_connection(self, probe_username: str = "instagram") -> Dict[str, Any]:
        cfg = self.config()
        if not cfg["has_key"]:
            return {
                "ok": False,
                "status": "AUTH_ERROR",
                "http_code": 0,
                "latency_ms": 0,
                "message": "API key is not configured",
                "sample_username": None,
            }
        status, data, meta = self.fetch_user_info(probe_username or "instagram")
        ok = status == "SUCCESS" and bool(data)
        user = ((data or {}).get("data") or {}).get("user") if ok else None
        uname = user.get("username") if isinstance(user, dict) else None
        msg = (
            f"Connected (@{uname})"
            if ok
            else (meta.get("error") or f"Connection check failed ({status})")
        )
        return {
            "ok": ok,
            "status": status,
            "http_code": int(meta.get("http_code") or 0),
            "latency_ms": int(meta.get("latency_ms") or 0),
            "message": msg,
            "sample_username": uname,
        }


_DEFAULT_GATEWAY: Optional[RelayGatewayClient] = None


def get_relay_gateway(db_path: str = DEFAULT_DB_PATH) -> RelayGatewayClient:
    global _DEFAULT_GATEWAY
    if _DEFAULT_GATEWAY is None or _DEFAULT_GATEWAY.db_path != db_path:
        _DEFAULT_GATEWAY = RelayGatewayClient(db_path=db_path)
    return _DEFAULT_GATEWAY
