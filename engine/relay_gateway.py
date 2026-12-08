"""
Provider-agnostic Multi-Key Cloud API Gateway client for InstaLogger Python engine.
Supports up to 10 API keys with automatic quota/auth deactivation and seamless rotation.
Uses `curl` with stdin header injection (`-H @-`) so the Bearer credential never appears
in process arguments and TLS/HTTP2 fingerprints pass edge protections reliably on Termux/Linux.
"""

from __future__ import annotations

import ipaddress
import json
import os
import secrets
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
MAX_KEYS = 10
BURST_COOLDOWN_SEC = 15

PLANS: Dict[str, Dict[str, Any]] = {
    "free": {"limit": 1_000, "min_interval": 0.65, "max_rps": 2},
    "pro": {"limit": 50_000, "min_interval": 0.25, "max_rps": 5},
    "ultra": {"limit": 250_000, "min_interval": 0.12, "max_rps": 10},
    "mega": {"limit": 1_000_000, "min_interval": 0.06, "max_rps": 20},
}

_QUOTA_KEYWORDS = (
    "quota",
    "limit exceeded",
    "limit reached",
    "monthly limit",
    "credit",
    "insufficient",
    "exhausted",
    "plan limit",
    "upgrade your plan",
    "out of requests",
    "no requests left",
    "subscription expired",
    "payment required",
)

_PACE_LOCK = threading.Lock()
_LAST_CALL_MONO = 0.0
_THROTTLE_LOCK = threading.Lock()
_THROTTLE_TIMESTAMPS: Dict[str, float] = {}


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


def _emit_throttled_log(key: str, window_sec: float, level: str, message: str) -> None:
    now = time.monotonic()
    with _THROTTLE_LOCK:
        last = _THROTTLE_TIMESTAMPS.get(key, 0.0)
        if now - last < window_sec:
            return
        _THROTTLE_TIMESTAMPS[key] = now
    _emit_log(level, message)


def _clear_throttle(key: str) -> None:
    with _THROTTLE_LOCK:
        _THROTTLE_TIMESTAMPS.pop(key, None)


def current_year_month() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m")


def mask_api_key(raw: str) -> str:
    clean = (raw or "").strip()
    if not clean:
        return ""
    if len(clean) <= 4:
        return "••••"
    return "••••" + clean[-4:]


def is_quota_exceeded_error(http_code: int, raw_message: str = "") -> bool:
    """Detect monthly/credit quota exhaustion vs transient burst rate limiting."""
    if http_code == 402:
        return True
    msg = (raw_message or "").strip().lower()
    if not msg:
        return False
    return any(kw in msg for kw in _QUOTA_KEYWORDS)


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


def _normalize_plan(raw: Optional[str]) -> str:
    p = (raw or "free").strip().lower()
    return p if p in PLANS else "free"


def _normalize_key_slot(raw: Dict[str, Any], index: int, month_now: str) -> Optional[Dict[str, Any]]:
    if not isinstance(raw, dict):
        return None
    api_key = str(raw.get("api_key") or "").strip()
    if not api_key:
        return None
    plan = _normalize_plan(raw.get("plan"))
    monthly_limit = int(raw.get("monthly_limit") or PLANS[plan]["limit"])
    if monthly_limit <= 0:
        monthly_limit = PLANS[plan]["limit"]
    stored_month = str(raw.get("usage_month") or month_now).strip()
    status = str(raw.get("status") or "active").strip().lower()
    if status not in ("active", "quota_exceeded", "invalid_key", "paused"):
        status = "active"
    try:
        used = max(0, int(raw.get("monthly_used") or 0))
    except Exception:
        used = 0
    if stored_month != month_now:
        used = 0
        if status == "quota_exceeded":
            status = "active"
    if status == "active" and monthly_limit > 0 and used >= monthly_limit:
        status = "quota_exceeded"
    try:
        cooldown_until = int(raw.get("cooldown_until") or 0)
    except Exception:
        cooldown_until = 0
    key_id = str(raw.get("id") or "").strip() or f"key_{index + 1}_{secrets.token_hex(3)}"
    label = str(raw.get("label") or f"Key #{index + 1}").strip()[:40] or f"Key #{index + 1}"
    return {
        "id": key_id,
        "label": label,
        "api_key": api_key,
        "plan": plan,
        "monthly_limit": monthly_limit,
        "monthly_used": used,
        "usage_month": month_now,
        "status": status,
        "cooldown_until": cooldown_until,
        "last_status": str(raw.get("last_status") or "idle"),
        "last_error": str(raw.get("last_error") or "")[:240],
        "last_latency_ms": max(0, int(raw.get("last_latency_ms") or 0)),
    }


def _resolve_effective_mode(global_mode: str, policy_override: Optional[str] = None) -> str:
    raw = (
        policy_override
        if policy_override is not None and str(policy_override).strip() != ""
        else os.environ.get("INSTALOGGER_TARGET_GATEWAY_POLICY", "")
    )
    norm = str(raw or "").strip().lower()
    if norm in ("off", "fallback", "priority"):
        return norm
    return global_mode


def _persist_pool_slots(
    slots: List[Dict[str, Any]],
    last_status: str,
    last_latency_ms: int,
    last_error: str,
    db_path: str = DEFAULT_DB_PATH,
    updated_slot: Optional[Dict[str, Any]] = None,
    usage_delta: int = 0,
) -> None:
    conn = _open_db(db_path)
    if conn is None:
        return
    try:
        conn.isolation_level = None
        month_now = current_year_month()
        conn.execute("BEGIN IMMEDIATE")
        try:
            merged_slots: List[Dict[str, Any]] = list(slots[:MAX_KEYS])
            if updated_slot is not None:
                row = conn.execute(
                    "SELECT value FROM system_settings WHERE key = 'relay_api_keys_json'"
                ).fetchone()
                persisted_slots: List[Dict[str, Any]] = []
                if row and row[0]:
                    try:
                        parsed = json.loads(row[0])
                        if isinstance(parsed, list):
                            for idx, item in enumerate(parsed[:MAX_KEYS]):
                                norm = _normalize_key_slot(item, idx, month_now)
                                if norm:
                                    persisted_slots.append(norm)
                    except Exception:
                        persisted_slots = []
                if persisted_slots:
                    merged_slots = persisted_slots
                target_id = updated_slot.get("id")
                found_idx = next((i for i, s in enumerate(merged_slots) if s.get("id") == target_id), None)
                if found_idx is not None:
                    cur = dict(merged_slots[found_idx])
                    if usage_delta > 0:
                        cur["monthly_used"] = max(0, int(cur.get("monthly_used") or 0)) + usage_delta
                    if updated_slot.get("status") == "quota_exceeded":
                        cur["status"] = "quota_exceeded"
                        cur["monthly_used"] = max(
                            int(cur.get("monthly_used") or 0),
                            int(cur.get("monthly_limit") or 0),
                        )
                    elif updated_slot.get("status") in ("invalid_key", "paused"):
                        cur["status"] = updated_slot["status"]
                    elif cur.get("status") != "paused":
                        cur["status"] = (
                            "quota_exceeded"
                            if (int(cur.get("monthly_limit") or 0) > 0 and int(cur.get("monthly_used") or 0) >= int(cur.get("monthly_limit") or 0))
                            else "active"
                        )
                    cur["usage_month"] = month_now
                    cur["cooldown_until"] = int(updated_slot.get("cooldown_until") or 0)
                    cur["last_status"] = str(updated_slot.get("last_status") or last_status)
                    cur["last_error"] = str(updated_slot.get("last_error") or "")[:240]
                    cur["last_latency_ms"] = max(0, int(updated_slot.get("last_latency_ms") or last_latency_ms))
                    merged_slots[found_idx] = cur
                    # Sync caller's local copy
                    updated_slot["monthly_used"] = cur["monthly_used"]
                    updated_slot["status"] = cur["status"]

            total_used = sum(int(k.get("monthly_used") or 0) for k in merged_slots)
            payload_json = json.dumps(merged_slots[:MAX_KEYS], ensure_ascii=False)
            primary_key = merged_slots[0]["api_key"] if merged_slots else ""
            for k, v in [
                ("relay_api_keys_json", payload_json),
                ("relay_api_key", primary_key),
                ("relay_api_usage_month", month_now),
                ("relay_api_monthly_used", str(max(0, total_used))),
                ("relay_last_status", last_status),
                ("relay_last_latency_ms", str(max(0, int(last_latency_ms)))),
                ("relay_last_error", (last_error or "")[:240]),
                ("relay_last_checked_at", datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")),
            ]:
                conn.execute(
                    "INSERT INTO system_settings (key, value) VALUES (?1, ?2) "
                    "ON CONFLICT(key) DO UPDATE SET value = excluded.value",
                    (k, v),
                )
            conn.execute("COMMIT")
        except Exception:
            try:
                conn.execute("ROLLBACK")
            except Exception:
                pass
    except Exception:
        pass
    finally:
        conn.close()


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

    month_now = current_year_month()
    mode = (settings.get("relay_api_mode") or "fallback").strip().lower()
    if mode not in ("off", "fallback", "priority"):
        mode = "fallback"

    default_plan = _normalize_plan(settings.get("relay_api_plan"))

    raw_url = (settings.get("relay_api_base_url") or DEFAULT_BASE_URL).strip().rstrip("/")
    ok_url, clean_url = validate_base_url(raw_url)
    base_url = clean_url if ok_url else DEFAULT_BASE_URL

    slots: List[Dict[str, Any]] = []
    raw_pool_json = (settings.get("relay_api_keys_json") or "").strip()
    if raw_pool_json:
        try:
            parsed = json.loads(raw_pool_json)
            if isinstance(parsed, list):
                for idx, item in enumerate(parsed[:MAX_KEYS]):
                    norm = _normalize_key_slot(item, idx, month_now)
                    if norm:
                        slots.append(norm)
        except Exception:
            slots = []

    # One-time migration from legacy single key or environment variable
    if not slots:
        legacy_key = (settings.get("relay_api_key") or os.environ.get("INSTALOGGER_RELAY_API_KEY") or "").strip()
        if legacy_key:
            stored_month = (settings.get("relay_api_usage_month") or "").strip()
            try:
                legacy_used = int(settings.get("relay_api_monthly_used") or "0") if stored_month == month_now else 0
            except ValueError:
                legacy_used = 0
            norm = _normalize_key_slot(
                {
                    "id": "key_primary",
                    "label": "Primary Key",
                    "api_key": legacy_key,
                    "plan": default_plan,
                    "monthly_limit": PLANS[default_plan]["limit"],
                    "monthly_used": max(0, legacy_used),
                    "usage_month": month_now,
                    "status": "active",
                },
                0,
                month_now,
            )
            if norm:
                slots.append(norm)

    now_sec = int(time.time())
    active_slots = [
        k for k in slots
        if k["status"] == "active"
        and (k["monthly_limit"] <= 0 or k["monthly_used"] < k["monthly_limit"])
    ]
    usable_slots = [k for k in active_slots if k["cooldown_until"] <= now_sec]
    exhausted_count = sum(1 for k in slots if k["status"] == "quota_exceeded")
    invalid_count = sum(1 for k in slots if k["status"] == "invalid_key")
    paused_count = sum(1 for k in slots if k["status"] == "paused")

    total_used = sum(k["monthly_used"] for k in slots)
    total_limit = sum(k["monthly_limit"] for k in slots) if slots else PLANS[default_plan]["limit"]
    min_interval = min((PLANS[k["plan"]]["min_interval"] for k in active_slots), default=PLANS[default_plan]["min_interval"])

    primary_key = active_slots[0]["api_key"] if active_slots else (slots[0]["api_key"] if slots else "")

    return {
        "api_key": primary_key,
        "has_key": bool(slots),
        "has_active_key": bool(active_slots),
        "has_usable_key": bool(usable_slots),
        "key_masked": mask_api_key(primary_key),
        "keys": slots,
        "active_key_count": len(active_slots),
        "exhausted_key_count": exhausted_count,
        "invalid_key_count": invalid_count,
        "paused_key_count": paused_count,
        "mode": mode,
        "plan": default_plan,
        "base_url": base_url,
        "monthly_used": max(0, total_used),
        "monthly_limit": max(1, total_limit),
        "usage_month": month_now,
        "min_interval": min_interval,
        "features": {
            "stories": _bool_setting(settings.get("relay_feat_stories"), True),
            "comments": _bool_setting(settings.get("relay_feat_comments"), True),
            "profiles": _bool_setting(settings.get("relay_feat_profiles"), True),
            "posts": _bool_setting(settings.get("relay_feat_posts"), True),
            "audience": _bool_setting(settings.get("relay_feat_audience"), True),
        },
        "last_status": settings.get("relay_last_status") or "idle",
        "last_error": settings.get("relay_last_error") or "",
        "last_latency_ms": int(settings.get("relay_last_latency_ms") or "0") if str(settings.get("relay_last_latency_ms") or "0").isdigit() else 0,
    }


def _select_candidate_keys(cfg: Dict[str, Any], preferred_key_id: Optional[str] = None) -> List[Dict[str, Any]]:
    slots = list(cfg.get("keys") or [])
    if preferred_key_id:
        return [k for k in slots if k["id"] == preferred_key_id]
    now_sec = int(time.time())
    candidates = [
        k for k in slots
        if k["status"] == "active"
        and (k["monthly_limit"] <= 0 or k["monthly_used"] < k["monthly_limit"])
        and k["cooldown_until"] <= now_sec
    ]
    candidates.sort(key=lambda k: (k["monthly_used"] / max(1, k["monthly_limit"]), k["monthly_used"]))
    return candidates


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
    """Thread-safe Multi-Key Cloud API Gateway client shared across Python workers."""

    def __init__(self, db_path: str = DEFAULT_DB_PATH):
        self.db_path = db_path

    def config(self) -> Dict[str, Any]:
        return load_gateway_config(self.db_path)

    def _feature_enabled(self, cfg: Dict[str, Any], feature: Optional[str]) -> bool:
        if not feature:
            return True
        feats = cfg.get("features") or {}
        if feature in feats:
            return bool(feats[feature])
        if feature in ("highlights", "stories_and_highlights"):
            return bool(feats.get("stories", True))
        if feature in ("reels", "tagged_posts"):
            return bool(feats.get("posts", feats.get("profiles", True)))
        return True

    def get_configured_host(self) -> Optional[str]:
        cfg = self.config()
        try:
            host = (urlparse(cfg.get("base_url") or "").hostname or "").strip().lower()
            return host or None
        except Exception:
            return None

    def is_operational(self, feature: Optional[str] = None, policy_override: Optional[str] = None) -> bool:
        cfg = self.config()
        effective_mode = _resolve_effective_mode(cfg["mode"], policy_override)
        if not cfg["has_active_key"] or effective_mode == "off":
            return False
        if not self._feature_enabled(cfg, feature):
            return False
        return True

    def should_try_first(self, feature: str, has_session: bool, policy_override: Optional[str] = None) -> bool:
        cfg = self.config()
        effective_mode = _resolve_effective_mode(cfg["mode"], policy_override)
        if not cfg["has_active_key"] or effective_mode == "off":
            return False
        if not self._feature_enabled(cfg, feature):
            return False
        if effective_mode == "priority":
            return True
        if effective_mode == "fallback" and not has_session:
            # Sessionless stories, highlights, and comments are login-walled natively -> gateway first
            return feature in ("stories", "highlights", "stories_and_highlights", "comments")
        return False

    def should_try_as_fallback(self, feature: str, policy_override: Optional[str] = None) -> bool:
        cfg = self.config()
        effective_mode = _resolve_effective_mode(cfg["mode"], policy_override)
        if not cfg["has_active_key"] or effective_mode != "fallback":
            return False
        return self._feature_enabled(cfg, feature)

    def _single_http_post(self, url: str, api_key: str, body_str: str) -> Tuple[int, str, int, Optional[str]]:
        started = time.monotonic()
        try:
            from net_transport import (
                NetworkShieldBlockedError,
                build_requests_session,
                get_cli_proxy_args,
                redact_proxy_uri,
            )
        except ImportError:
            from engine.net_transport import (  # type: ignore
                NetworkShieldBlockedError,
                build_requests_session,
                get_cli_proxy_args,
                redact_proxy_uri,
            )

        curl_bin = shutil.which("curl")
        try:
            if curl_bin:
                proxy_args = get_cli_proxy_args("curl", category="gateway_and_updates")
                # Pass Authorization header via stdin (`-H @-`) so the token never shows in process args
                cmd = [
                    curl_bin,
                    "-sS",
                    "--connect-timeout", "20",
                    "--max-time", "120",
                    *proxy_args,
                    "-X", "POST",
                    "-H", "@-",
                    "-H", "Content-Type: application/json",
                    "-H", "Accept: application/json",
                    "-H", "User-Agent: InstaLogger-Relay/2.0",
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
                    err = redact_proxy_uri((proc.stderr or f"curl exit {proc.returncode}").strip())[:180]
                    return 0, "", latency_ms, err
                out_lines = proc.stdout.rsplit("\n", 1)
                if len(out_lines) == 2 and out_lines[1].strip().isdigit():
                    return int(out_lines[1].strip()), out_lines[0], latency_ms, None
                return (200 if proc.returncode == 0 else 0), proc.stdout, latency_ms, None
            else:
                sess = build_requests_session(category="gateway_and_updates", source_tag="relay_gateway")
                resp = sess.post(
                    url,
                    headers={
                        "Authorization": f"Bearer {api_key}",
                        "Content-Type": "application/json",
                        "Accept": "application/json",
                        "User-Agent": "InstaLogger-Relay/2.0",
                    },
                    data=body_str.encode("utf-8"),
                    timeout=(20, 120),
                    allow_redirects=False,
                )
                latency_ms = max(1, int((time.monotonic() - started) * 1000))
                return resp.status_code, resp.text or "", latency_ms, None
        except NetworkShieldBlockedError as exc:
            latency_ms = max(1, int((time.monotonic() - started) * 1000))
            return 0, "", latency_ms, str(exc)[:160]
        except Exception as exc:
            latency_ms = max(1, int((time.monotonic() - started) * 1000))
            return 0, "", latency_ms, redact_proxy_uri(f"{type(exc).__name__}: {str(exc)}")[:160]

    def _post(
        self,
        endpoint: str,
        payload: Dict[str, Any],
        preferred_key_id: Optional[str] = None,
    ) -> Dict[str, Any]:
        cfg = self.config()
        all_slots: List[Dict[str, Any]] = list(cfg.get("keys") or [])
        if not all_slots:
            return {"status": "AUTH_ERROR", "http_code": 0, "latency_ms": 0, "error": "No API keys configured", "root": None}

        ok_url, base_url = validate_base_url(cfg["base_url"])
        if not ok_url:
            _persist_pool_slots(all_slots, "error", 0, base_url, db_path=self.db_path)
            return {"status": "API_ERROR", "http_code": 0, "latency_ms": 0, "error": base_url, "root": None}

        candidates = _select_candidate_keys(cfg, preferred_key_id=preferred_key_id)
        if not candidates:
            msg = (
                f"All API keys exhausted or inactive "
                f"(exhausted={cfg['exhausted_key_count']}, invalid={cfg['invalid_key_count']}, paused={cfg['paused_key_count']})"
            )
            _emit_throttled_log("gateway_pool_exhausted", 600.0, "W", msg)
            _persist_pool_slots(all_slots, "rate_limited", 0, msg, db_path=self.db_path)
            return {"status": "RATE_LIMITED", "http_code": 429, "latency_ms": 0, "error": msg, "root": None}

        url = f"{base_url}/{endpoint.lstrip('/')}"
        body_str = json.dumps(payload, ensure_ascii=False)
        slot_by_id = {s["id"]: s for s in all_slots}

        last_failure: Dict[str, Any] = {
            "status": "RATE_LIMITED",
            "http_code": 429,
            "latency_ms": 0,
            "error": "No active API keys available",
            "root": None,
        }

        for cand in candidates:
            slot = slot_by_id.get(cand["id"], cand)
            _pace(float(PLANS[slot["plan"]]["min_interval"]))
            http_code, raw_body, latency_ms, net_err = self._single_http_post(url, slot["api_key"], body_str)

            if net_err is not None:
                slot["last_status"] = "network_error"
                slot["last_error"] = net_err
                slot["last_latency_ms"] = latency_ms
                _persist_pool_slots(all_slots, "network_error", latency_ms, net_err, db_path=self.db_path, updated_slot=slot, usage_delta=0)
                _emit_log("W", f"Gateway /{endpoint} [{slot['label']}] network error: {net_err}")
                return {"status": "NETWORK_ERROR", "http_code": 0, "latency_ms": latency_ms, "error": net_err, "root": None}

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

            body_err_text = _err_from_body("")

            # 1) Quota exhaustion -> auto-deactivate this key slot & rotate to next key
            if http_code == 402 or is_quota_exceeded_error(http_code, body_err_text):
                msg = body_err_text or f"HTTP {http_code} monthly quota reached"
                slot["status"] = "quota_exceeded"
                slot["monthly_used"] = max(slot["monthly_used"], slot["monthly_limit"])
                slot["last_status"] = "quota_exceeded"
                slot["last_error"] = msg
                slot["last_latency_ms"] = latency_ms
                _persist_pool_slots(all_slots, "quota_exceeded", latency_ms, msg, db_path=self.db_path, updated_slot=slot, usage_delta=0)
                _emit_log("W", f"Gateway key '{slot['label']}' reached limit — auto-deactivated ({msg})")
                last_failure = {"status": "RATE_LIMITED", "http_code": http_code, "latency_ms": latency_ms, "error": msg, "root": None}
                continue

            # 2) Auth error -> auto-deactivate invalid key & rotate to next key
            if http_code in (401, 403):
                msg = body_err_text or f"HTTP {http_code} authentication rejected"
                slot["status"] = "invalid_key"
                slot["last_status"] = "auth_error"
                slot["last_error"] = msg
                slot["last_latency_ms"] = latency_ms
                _persist_pool_slots(all_slots, "auth_error", latency_ms, msg, db_path=self.db_path, updated_slot=slot, usage_delta=0)
                _emit_log("W", f"Gateway key '{slot['label']}' rejected (HTTP {http_code}) — auto-deactivated")
                last_failure = {"status": "AUTH_ERROR", "http_code": http_code, "latency_ms": latency_ms, "error": msg, "root": None}
                continue

            # 3) Transient burst HTTP 429 -> 60s cooldown on this key & rotate to next key
            if http_code == 429:
                msg = body_err_text or "HTTP 429 burst rate limit"
                slot["cooldown_until"] = int(time.time()) + BURST_COOLDOWN_SEC
                slot["last_status"] = "rate_limited"
                slot["last_error"] = msg
                slot["last_latency_ms"] = latency_ms
                _persist_pool_slots(all_slots, "rate_limited", latency_ms, msg, db_path=self.db_path, updated_slot=slot, usage_delta=0)
                _emit_log("W", f"Gateway key '{slot['label']}' burst-limited (60s cooldown), rotating")
                last_failure = {"status": "RATE_LIMITED", "http_code": http_code, "latency_ms": latency_ms, "error": msg, "root": None}
                continue

            # 4) Other HTTP / payload errors
            if not (200 <= http_code <= 299):
                msg = body_err_text or f"HTTP {http_code} from gateway"
                slot["monthly_used"] += 1
                slot["last_status"] = "error"
                slot["last_error"] = msg
                slot["last_latency_ms"] = latency_ms
                if slot["monthly_limit"] > 0 and slot["monthly_used"] >= slot["monthly_limit"]:
                    slot["status"] = "quota_exceeded"
                _persist_pool_slots(all_slots, "error", latency_ms, msg, db_path=self.db_path, updated_slot=slot, usage_delta=1)
                _emit_log("W", f"Gateway /{endpoint} [{slot['label']}] HTTP {http_code} ({latency_ms}ms)")
                return {"status": "API_ERROR", "http_code": http_code, "latency_ms": latency_ms, "error": msg, "root": None}

            if parsed_json is None:
                msg = "Invalid JSON response from gateway"
                slot["monthly_used"] += 1
                slot["last_status"] = "error"
                slot["last_error"] = msg
                slot["last_latency_ms"] = latency_ms
                _persist_pool_slots(all_slots, "error", latency_ms, msg, db_path=self.db_path, updated_slot=slot, usage_delta=1)
                return {"status": "API_ERROR", "http_code": http_code, "latency_ms": latency_ms, "error": msg, "root": None}

            if parsed_json.get("error"):
                msg = body_err_text or "Gateway returned error payload"
                if is_quota_exceeded_error(http_code, msg):
                    slot["status"] = "quota_exceeded"
                    slot["monthly_used"] = max(slot["monthly_used"], slot["monthly_limit"])
                    slot["last_status"] = "quota_exceeded"
                    slot["last_error"] = msg
                    slot["last_latency_ms"] = latency_ms
                    _persist_pool_slots(all_slots, "quota_exceeded", latency_ms, msg, db_path=self.db_path, updated_slot=slot, usage_delta=0)
                    _emit_log("W", f"Gateway key '{slot['label']}' quota error in payload — auto-deactivated")
                    last_failure = {"status": "RATE_LIMITED", "http_code": http_code, "latency_ms": latency_ms, "error": msg, "root": None}
                    continue
                slot["monthly_used"] += 1
                slot["last_status"] = "error"
                slot["last_error"] = msg
                slot["last_latency_ms"] = latency_ms
                _persist_pool_slots(all_slots, "error", latency_ms, msg, db_path=self.db_path, updated_slot=slot, usage_delta=1)
                return {"status": "API_ERROR", "http_code": http_code, "latency_ms": latency_ms, "error": msg, "root": None}

            # 5) Success!
            slot["monthly_used"] += 1
            slot["cooldown_until"] = 0
            slot["last_status"] = "ok"
            slot["last_error"] = ""
            slot["last_latency_ms"] = latency_ms
            if slot["status"] != "paused":
                slot["status"] = "quota_exceeded" if (slot["monthly_limit"] > 0 and slot["monthly_used"] >= slot["monthly_limit"]) else "active"
            _clear_throttle("gateway_pool_exhausted")
            _persist_pool_slots(all_slots, "ok", latency_ms, "", db_path=self.db_path, updated_slot=slot, usage_delta=1)
            _emit_log("D", f"Gateway /{endpoint} [{slot['label']}] OK ({latency_ms}ms)")
            return {"status": "SUCCESS", "http_code": http_code, "latency_ms": latency_ms, "error": None, "root": parsed_json, "key_id": slot["id"]}

        return last_failure

    # --- 11 Normalized Endpoint Methods ---

    def fetch_user_info(
        self,
        username: str,
        preferred_key_id: Optional[str] = None,
    ) -> Tuple[str, Optional[Dict[str, Any]], Dict[str, Any]]:
        clean = username.strip().lstrip("@").lower()
        res = self._post("userInfo", {"username": clean}, preferred_key_id=preferred_key_id)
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

    def test_connection(
        self,
        probe_username: str = "instagram",
        key_id: Optional[str] = None,
    ) -> Dict[str, Any]:
        cfg = self.config()
        if not cfg["has_key"]:
            return {
                "ok": False,
                "status": "AUTH_ERROR",
                "http_code": 0,
                "latency_ms": 0,
                "message": "No API keys configured",
                "sample_username": None,
            }
        status, data, meta = self.fetch_user_info(probe_username or "instagram", preferred_key_id=key_id)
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
