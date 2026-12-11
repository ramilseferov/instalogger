"""
Multi-Provider Cloud API Gateway router for InstaLogger Python engine.
Supports up to 20 API keys across API.SH, Extracto, HasData, Apify, and legacy ScraperAPI / Custom endpoints
with capability-aware provider routing, automatic failover, SQLite TTL caching, and 0-credit balance sync.
"""

from __future__ import annotations

import json
import os
import secrets
import sqlite3
import sys
import threading
import time
from datetime import datetime, timedelta, timezone
from typing import Any, Callable, Dict, List, Optional, Tuple
from urllib.parse import urlparse

try:
    from gateway_providers import (
        AdapterResponse,
        CAPABILITY_ROUTING_ORDER,
        PROVIDER_DEFAULTS,
        detect_provider_from_key,
        get_adapter,
        is_allowed_media_url,
        normalize_provider,
        validate_endpoint_url,
    )
    from gateway_providers.base import is_quota_error
except ImportError:
    from engine.gateway_providers import (  # type: ignore
        AdapterResponse,
        CAPABILITY_ROUTING_ORDER,
        PROVIDER_DEFAULTS,
        detect_provider_from_key,
        get_adapter,
        is_allowed_media_url,
        normalize_provider,
        validate_endpoint_url,
    )
    from engine.gateway_providers.base import is_quota_error  # type: ignore

DEFAULT_BASE_URL = "https://scraperapi.to/scrape/instagram-scraper"
DEFAULT_DB_PATH = os.environ.get("INSTALOGGER_DB_PATH", "data/instalogger.db")
MAX_KEYS = 20
BURST_COOLDOWN_SEC = 15

CACHE_TTL_SECONDS: Dict[str, int] = {
    "profiles": 60,
    "stories": 60,
    "posts": 180,
    "reels": 180,
    "tagged_posts": 180,
    "highlights": 300,
    "highlight_items": 300,
    "comments": 300,
    "post_details": 300,
}

PLANS: Dict[str, Dict[str, Any]] = {
    "free": {"limit": 1_000, "min_interval": 0.65, "max_rps": 2},
    "pro": {"limit": 50_000, "min_interval": 0.25, "max_rps": 5},
    "ultra": {"limit": 250_000, "min_interval": 0.12, "max_rps": 10},
    "mega": {"limit": 1_000_000, "min_interval": 0.06, "max_rps": 20},
    "custom": {"limit": 1_000, "min_interval": 0.45, "max_rps": 3},
}

_PACE_LOCK = threading.Lock()
_LAST_CALL_MONO = 0.0
_PER_KEY_LAST_MONO: Dict[str, float] = {}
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


def current_year_month_day() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%d")


def mask_api_key(raw: str) -> str:
    clean = (raw or "").strip()
    if not clean:
        return ""
    if len(clean) <= 4:
        return "••••"
    return "••••" + clean[-4:]


def is_quota_exceeded_error(http_code: int, raw_message: str = "") -> bool:
    return is_quota_error(http_code, raw_message)


def validate_base_url(raw_url: str) -> Tuple[bool, str]:
    return validate_endpoint_url(raw_url)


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


def _provider_default_limit(provider: str, plan: str) -> int:
    norm_p = normalize_provider(provider)
    if plan == "free":
        return int(PROVIDER_DEFAULTS.get(norm_p, {}).get("limit", 1_000))
    return PLANS[plan]["limit"]


VALID_RESET_PERIODS = ("monthly", "every_n_days", "weekly", "daily", "manual")
ALL_CAPABILITY_SCOPES = (
    "profiles",
    "posts",
    "reels",
    "stories",
    "highlights",
    "comments",
    "tagged_posts",
    "audience",
)


def _canonical_scope_for_capability(capability: str) -> str:
    norm = str(capability or "").strip().lower()
    if norm == "highlight_items":
        return "highlights"
    if norm == "post_details":
        return "posts"
    return norm


def _normalize_reset_period(raw: Any) -> str:
    norm = str(raw or "monthly").strip().lower()
    return norm if norm in VALID_RESET_PERIODS else "monthly"


def _normalize_enabled_capabilities(raw: Any, provider: str) -> Optional[List[str]]:
    if raw is None:
        return None
    if not isinstance(raw, (list, tuple, set)):
        return None
    adapter = get_adapter(provider)
    out: List[str] = []
    seen = set()
    for item in raw:
        canon = _canonical_scope_for_capability(str(item or ""))
        if canon in ALL_CAPABILITY_SCOPES and canon not in seen and adapter.supports(canon):
            seen.add(canon)
            out.append(canon)
    return out


def _compute_next_reset_at_ms(
    reset_period: str,
    interval_days: int = 30,
    day_of_month: int = 1,
    from_ms: Optional[int] = None,
) -> int:
    period = _normalize_reset_period(reset_period)
    if period == "manual":
        return 0
    base_ms = int(from_ms if from_ms is not None and from_ms > 0 else time.time() * 1000)
    dt = datetime.fromtimestamp(base_ms / 1000.0, tz=timezone.utc)
    if period == "daily":
        nxt = (dt + timedelta(days=1)).replace(hour=0, minute=0, second=0, microsecond=0)
        return int(nxt.timestamp() * 1000)
    if period == "weekly":
        days_ahead = 7 - dt.weekday()
        nxt = (dt + timedelta(days=days_ahead)).replace(hour=0, minute=0, second=0, microsecond=0)
        return int(nxt.timestamp() * 1000)
    if period == "every_n_days":
        days = max(1, min(365, int(interval_days or 30)))
        return base_ms + days * 86_400_000
    # monthly
    dom = max(1, min(28, int(day_of_month or 1)))
    cand = dt.replace(day=dom, hour=0, minute=0, second=0, microsecond=0)
    if cand <= dt:
        if dt.month == 12:
            cand = cand.replace(year=dt.year + 1, month=1, day=dom)
        else:
            cand = cand.replace(month=dt.month + 1, day=dom)
    return int(cand.timestamp() * 1000)


def _slot_supports_capability(slot: Dict[str, Any], capability: Optional[str]) -> bool:
    if not capability:
        return True
    adapter = get_adapter(slot.get("provider", "scraperapi"))
    if not adapter.supports(capability):
        return False
    enabled = slot.get("enabled_capabilities")
    if enabled is None:
        return True
    canon = _canonical_scope_for_capability(capability)
    return canon in enabled


def _is_slot_standby_promotable(slot: Dict[str, Any], now_sec: int, capability: Optional[str] = None) -> bool:
    if slot.get("status") != "archived":
        return False
    if not bool(slot.get("auto_unarchive_when_pool_exhausted")):
        return False
    mlim = int(slot.get("monthly_limit") or 0)
    mused = int(slot.get("monthly_used") or 0)
    if mlim > 0 and mused >= mlim:
        return False
    dlim = int(slot.get("daily_limit") or 0)
    dused = int(slot.get("daily_used") or 0)
    if dlim > 0 and dused >= dlim:
        return False
    if int(slot.get("cooldown_until") or 0) > now_sec:
        return False
    return _slot_supports_capability(slot, capability)


def _normalize_key_slot(
    raw: Dict[str, Any],
    index: int,
    month_now: str,
    today_now: Optional[str] = None,
    now_ms: Optional[int] = None,
) -> Optional[Dict[str, Any]]:
    if not isinstance(raw, dict):
        return None
    today_str = today_now or current_year_month_day()
    cur_ms = int(now_ms if now_ms is not None else time.time() * 1000)
    api_key = str(raw.get("api_key") or "").strip()
    if not api_key:
        return None
    raw_prov = raw.get("provider")
    provider = (
        normalize_provider(raw_prov)
        if raw_prov and str(raw_prov).strip()
        else (detect_provider_from_key(api_key) or "scraperapi")
    )
    plan = _normalize_plan(raw.get("plan"))
    default_limit = _provider_default_limit(provider, plan)
    try:
        monthly_limit = int(raw.get("monthly_limit") or default_limit)
    except Exception:
        monthly_limit = default_limit
    if monthly_limit <= 0:
        monthly_limit = default_limit

    stored_month = str(raw.get("usage_month") or month_now).strip()
    status = str(raw.get("status") or "active").strip().lower()
    if status not in ("active", "quota_exceeded", "invalid_key", "paused", "archived"):
        status = "active"
    try:
        used = max(0, int(raw.get("monthly_used") or 0))
    except Exception:
        used = 0

    try:
        daily_limit = max(0, min(1_000_000, int(raw.get("daily_limit") or 0)))
    except Exception:
        daily_limit = 0
    stored_date = str(raw.get("usage_date") or today_str).strip()
    try:
        daily_used = max(0, int(raw.get("daily_used") or 0))
    except Exception:
        daily_used = 0
    if stored_date != today_str:
        daily_used = 0

    try:
        cooldown_until = int(raw.get("cooldown_until") or 0)
    except Exception:
        cooldown_until = 0
    try:
        priority = max(0, min(100, int(raw.get("priority") or 0)))
    except Exception:
        priority = 0

    # Renewal schedule & archive automation metadata
    reset_period = _normalize_reset_period(raw.get("reset_period", raw.get("resetPeriod", "monthly")))
    try:
        reset_interval_days = max(1, min(365, int(raw.get("reset_interval_days", raw.get("resetIntervalDays", 30)) or 30)))
    except Exception:
        reset_interval_days = 30
    try:
        reset_day_of_month = max(1, min(28, int(raw.get("reset_day_of_month", raw.get("resetDayOfMonth", 1)) or 1)))
    except Exception:
        reset_day_of_month = 1
    try:
        next_reset_at = max(0, int(raw.get("next_reset_at", raw.get("nextResetAtMs", 0)) or 0))
    except Exception:
        next_reset_at = 0

    auto_reactivate_on_reset = _bool_setting(
        str(raw["auto_reactivate_on_reset"]) if "auto_reactivate_on_reset" in raw else (
            str(raw["autoReactivateOnReset"]) if "autoReactivateOnReset" in raw else None
        ),
        True,
    )
    auto_archive_on_exhausted = _bool_setting(
        str(raw["auto_archive_on_exhausted"]) if "auto_archive_on_exhausted" in raw else (
            str(raw["autoArchiveOnExhausted"]) if "autoArchiveOnExhausted" in raw else None
        ),
        False,
    )
    auto_unarchive_on_reset = _bool_setting(
        str(raw["auto_unarchive_on_reset"]) if "auto_unarchive_on_reset" in raw else (
            str(raw["autoUnarchiveOnReset"]) if "autoUnarchiveOnReset" in raw else None
        ),
        True,
    )
    try:
        auto_unarchive_at = max(0, int(raw.get("auto_unarchive_at", raw.get("autoUnarchiveAtMs", 0)) or 0))
    except Exception:
        auto_unarchive_at = 0
    auto_unarchive_when_pool_exhausted = _bool_setting(
        str(raw["auto_unarchive_when_pool_exhausted"]) if "auto_unarchive_when_pool_exhausted" in raw else (
            str(raw["autoUnarchiveWhenPoolExhausted"]) if "autoUnarchiveWhenPoolExhausted" in raw else None
        ),
        False,
    )

    raw_enabled = raw.get("enabled_capabilities") if "enabled_capabilities" in raw else raw.get("enabledCapabilities")
    enabled_capabilities = _normalize_enabled_capabilities(raw_enabled, provider)

    rem_raw = raw.get("remote_remaining")
    try:
        remote_remaining = max(0, int(rem_raw)) if rem_raw is not None and rem_raw != "" else None
    except Exception:
        remote_remaining = None
    remote_synced_at = str(raw.get("remote_synced_at") or "").strip() or None
    last_error = str(raw.get("last_error") or "")[:240]

    # Evaluate renewal schedule
    renewal_due = False
    if reset_period != "manual":
        if next_reset_at > 0:
            if cur_ms >= next_reset_at:
                renewal_due = True
        else:
            if reset_period == "monthly" and stored_month != month_now:
                renewal_due = True
            next_reset_at = _compute_next_reset_at_ms(reset_period, reset_interval_days, reset_day_of_month, cur_ms)
    else:
        next_reset_at = 0

    if renewal_due:
        used = 0
        daily_used = 0
        cooldown_until = 0
        remote_remaining = None
        last_error = ""
        next_reset_at = _compute_next_reset_at_ms(reset_period, reset_interval_days, reset_day_of_month, cur_ms)
        if status == "quota_exceeded" and auto_reactivate_on_reset:
            status = "active"
        elif status == "archived" and auto_unarchive_on_reset:
            status = "active"
            auto_unarchive_at = 0

    # Evaluate scheduled auto-unarchive timestamp
    if status == "archived" and auto_unarchive_at > 0 and cur_ms >= auto_unarchive_at:
        auto_unarchive_at = 0
        status = "quota_exceeded" if (monthly_limit > 0 and used >= monthly_limit) else "active"

    # Evaluate quota exhaustion
    if status == "active" and monthly_limit > 0 and used >= monthly_limit:
        status = "archived" if auto_archive_on_exhausted else "quota_exceeded"

    custom_base = str(raw.get("base_url") or "").strip().rstrip("/") or None
    if custom_base:
        ok_u, clean_u = validate_base_url(custom_base)
        custom_base = clean_u if ok_u else None

    credits_unit = str(raw.get("credits_unit") or "").strip() or str(
        PROVIDER_DEFAULTS.get(provider, {}).get("unit", "calls")
    )
    key_id = str(raw.get("id") or "").strip() or f"key_{index + 1}_{secrets.token_hex(3)}"
    label = str(raw.get("label") or f"{provider.upper()} #{index + 1}").strip()[:40] or f"Key #{index + 1}"

    return {
        "id": key_id,
        "label": label,
        "api_key": api_key,
        "provider": provider,
        "base_url": custom_base,
        "plan": plan,
        "credits_unit": credits_unit,
        "monthly_limit": monthly_limit,
        "monthly_used": used,
        "usage_month": month_now,
        "daily_limit": daily_limit,
        "daily_used": daily_used,
        "usage_date": today_str,
        "status": status,
        "cooldown_until": cooldown_until,
        "last_status": str(raw.get("last_status") or "idle"),
        "last_error": last_error,
        "last_latency_ms": max(0, int(raw.get("last_latency_ms") or 0)),
        "remote_remaining": remote_remaining,
        "remote_synced_at": remote_synced_at,
        "priority": priority,
        "enabled_capabilities": enabled_capabilities,
        "reset_period": reset_period,
        "reset_interval_days": reset_interval_days,
        "reset_day_of_month": reset_day_of_month,
        "next_reset_at": next_reset_at,
        "auto_reactivate_on_reset": auto_reactivate_on_reset,
        "auto_archive_on_exhausted": auto_archive_on_exhausted,
        "auto_unarchive_on_reset": auto_unarchive_on_reset,
        "auto_unarchive_at": auto_unarchive_at,
        "auto_unarchive_when_pool_exhausted": auto_unarchive_when_pool_exhausted,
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
        today_now = current_year_month_day()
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
                                norm = _normalize_key_slot(item, idx, month_now, today_now)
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
                        cur["monthly_used"] = max(0, int(cur.get("monthly_used") or 0)) + int(usage_delta)
                        cur["daily_used"] = max(0, int(cur.get("daily_used") or 0)) + int(usage_delta)
                    cur["usage_date"] = today_now
                    if updated_slot.get("remote_remaining") is not None:
                        cur["remote_remaining"] = max(0, int(updated_slot["remote_remaining"]))
                        cur["remote_synced_at"] = updated_slot.get("remote_synced_at") or datetime.now(
                            timezone.utc
                        ).strftime("%Y-%m-%dT%H:%M:%SZ")
                        # If remote limit & remaining are known, keep monthly_used aligned
                        if updated_slot.get("monthly_limit") and int(updated_slot["monthly_limit"]) > 0:
                            cur["monthly_limit"] = int(updated_slot["monthly_limit"])
                        if cur["monthly_limit"] > 0 and cur["remote_remaining"] <= cur["monthly_limit"]:
                            cur["monthly_used"] = max(0, cur["monthly_limit"] - cur["remote_remaining"])

                    exhausted_status = "archived" if cur.get("auto_archive_on_exhausted") else "quota_exceeded"
                    if updated_slot.get("status") == "quota_exceeded" or (
                        cur.get("remote_remaining") is not None and cur["remote_remaining"] <= 0
                    ):
                        cur["status"] = exhausted_status
                        cur["monthly_used"] = max(
                            int(cur.get("monthly_used") or 0),
                            int(cur.get("monthly_limit") or 0),
                        )
                    elif updated_slot.get("status") in ("invalid_key", "paused", "archived"):
                        cur["status"] = updated_slot["status"]
                    elif updated_slot.get("status") == "active" and cur.get("status") == "archived":
                        cur["status"] = "active"
                        cur["auto_unarchive_at"] = 0
                    elif cur.get("status") not in ("paused", "archived"):
                        cur["status"] = (
                            exhausted_status
                            if (
                                int(cur.get("monthly_limit") or 0) > 0
                                and int(cur.get("monthly_used") or 0) >= int(cur.get("monthly_limit") or 0)
                            )
                            else "active"
                        )
                    cur["usage_month"] = month_now
                    cur["cooldown_until"] = int(updated_slot.get("cooldown_until") or 0)
                    cur["last_status"] = str(updated_slot.get("last_status") or last_status)
                    cur["last_error"] = str(updated_slot.get("last_error") or "")[:240]
                    cur["last_latency_ms"] = max(0, int(updated_slot.get("last_latency_ms") or last_latency_ms))
                    merged_slots[found_idx] = cur
                    updated_slot["monthly_used"] = cur["monthly_used"]
                    updated_slot["daily_used"] = cur["daily_used"]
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
            cur = conn.execute("SELECT key, value FROM system_settings WHERE key LIKE 'relay_%'")
            for k, v in cur.fetchall():
                settings[str(k)] = str(v or "")
        except Exception:
            pass
        finally:
            conn.close()

    month_now = current_year_month()
    today_now = current_year_month_day()
    mode = (settings.get("relay_api_mode") or "fallback").strip().lower()
    if mode not in ("off", "fallback", "priority"):
        mode = "fallback"

    default_plan = _normalize_plan(settings.get("relay_api_plan"))
    raw_url = (settings.get("relay_api_base_url") or "").strip().rstrip("/")
    ok_url, clean_url = validate_base_url(raw_url) if raw_url else (False, "")
    base_url = clean_url if ok_url else DEFAULT_BASE_URL

    slots: List[Dict[str, Any]] = []
    lifecycle_changed = False
    now_ms = int(time.time() * 1000)
    raw_pool_json = (settings.get("relay_api_keys_json") or "").strip()
    if raw_pool_json:
        try:
            parsed = json.loads(raw_pool_json)
            if isinstance(parsed, list):
                for idx, item in enumerate(parsed[:MAX_KEYS]):
                    norm = _normalize_key_slot(item, idx, month_now, today_now, now_ms=now_ms)
                    if norm:
                        if isinstance(item, dict) and (
                            item.get("status") != norm.get("status")
                            or int(item.get("monthly_used") or 0) != int(norm.get("monthly_used") or 0)
                            or int(item.get("next_reset_at") or 0) != int(norm.get("next_reset_at") or 0)
                            or int(item.get("auto_unarchive_at") or 0) != int(norm.get("auto_unarchive_at") or 0)
                        ):
                            lifecycle_changed = True
                        slots.append(norm)
        except Exception:
            slots = []
    if lifecycle_changed and slots:
        _persist_pool_slots(
            slots,
            settings.get("relay_last_status") or "idle",
            int(settings.get("relay_last_latency_ms") or "0") if str(settings.get("relay_last_latency_ms") or "0").isdigit() else 0,
            settings.get("relay_last_error") or "",
            db_path=db_path,
        )

    if not slots:
        legacy_key = (settings.get("relay_api_key") or os.environ.get("INSTALOGGER_RELAY_API_KEY") or "").strip()
        if legacy_key:
            stored_month = (settings.get("relay_api_usage_month") or "").strip()
            try:
                legacy_used = int(settings.get("relay_api_monthly_used") or "0") if stored_month == month_now else 0
            except ValueError:
                legacy_used = 0
            prov = detect_provider_from_key(legacy_key) or "scraperapi"
            norm = _normalize_key_slot(
                {
                    "id": "key_primary",
                    "label": "Primary Key",
                    "api_key": legacy_key,
                    "provider": prov,
                    "plan": default_plan,
                    "monthly_limit": _provider_default_limit(prov, default_plan),
                    "monthly_used": max(0, legacy_used),
                    "usage_month": month_now,
                    "daily_limit": 0,
                    "daily_used": 0,
                    "usage_date": today_now,
                    "status": "active",
                },
                0,
                month_now,
                today_now,
            )
            if norm:
                slots.append(norm)

    now_sec = int(time.time())
    active_slots = [
        k
        for k in slots
        if k["status"] == "active"
        and (k["monthly_limit"] <= 0 or k["monthly_used"] < k["monthly_limit"])
        and (int(k.get("daily_limit") or 0) <= 0 or int(k.get("daily_used") or 0) < int(k.get("daily_limit") or 0))
    ]
    usable_slots = [k for k in active_slots if k["cooldown_until"] <= now_sec]
    promotable_standby = [k for k in slots if _is_slot_standby_promotable(k, now_sec)]
    exhausted_count = sum(1 for k in slots if k["status"] == "quota_exceeded")
    invalid_count = sum(1 for k in slots if k["status"] == "invalid_key")
    paused_count = sum(1 for k in slots if k["status"] == "paused")
    archived_count = sum(1 for k in slots if k["status"] == "archived")

    non_archived = [k for k in slots if k["status"] != "archived"]
    total_used = sum(k["monthly_used"] for k in slots)
    if non_archived:
        total_limit = sum(k["monthly_limit"] for k in non_archived)
    elif slots:
        total_limit = sum(k["monthly_limit"] for k in slots)
    else:
        total_limit = PLANS[default_plan]["limit"]
    min_interval = min((PLANS[k["plan"]]["min_interval"] for k in active_slots), default=PLANS[default_plan]["min_interval"])
    primary_key = active_slots[0]["api_key"] if active_slots else (slots[0]["api_key"] if slots else "")

    return {
        "api_key": primary_key,
        "has_key": bool(slots),
        "has_active_key": bool(active_slots or promotable_standby),
        "has_usable_key": bool(usable_slots or promotable_standby),
        "key_masked": mask_api_key(primary_key),
        "keys": slots,
        "active_key_count": len(active_slots),
        "exhausted_key_count": exhausted_count,
        "invalid_key_count": invalid_count,
        "paused_key_count": paused_count,
        "archived_key_count": archived_count,
        "standby_hot_swap_count": len(promotable_standby),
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
        "last_latency_ms": (
            int(settings.get("relay_last_latency_ms") or "0")
            if str(settings.get("relay_last_latency_ms") or "0").isdigit()
            else 0
        ),
    }


def _select_candidate_keys(
    cfg: Dict[str, Any],
    capability: Optional[str] = None,
    preferred_key_id: Optional[str] = None,
    db_path: Optional[str] = None,
    allow_standby_promotion: bool = False,
) -> List[Dict[str, Any]]:
    slots = list(cfg.get("keys") or [])
    if preferred_key_id:
        matched = [k for k in slots if k["id"] == preferred_key_id]
        if capability:
            matched = [k for k in matched if get_adapter(k["provider"]).supports(capability)]
        return matched

    now_sec = int(time.time())
    candidates = [
        k
        for k in slots
        if k["status"] == "active"
        and (k["monthly_limit"] <= 0 or k["monthly_used"] < k["monthly_limit"])
        and (int(k.get("daily_limit") or 0) <= 0 or int(k.get("daily_used") or 0) < int(k.get("daily_limit") or 0))
        and k["cooldown_until"] <= now_sec
        and _slot_supports_capability(k, capability)
    ]
    order = CAPABILITY_ROUTING_ORDER.get(capability or "", [])

    def _sort_key(k: Dict[str, Any]) -> Tuple[int, int, int, float, int]:
        prio = int(k.get("priority") or 0)
        prov = normalize_provider(k.get("provider"))
        rank = order.index(prov) if prov in order else 99
        usage_ratio = k["monthly_used"] / max(1, k["monthly_limit"])
        # Manual priority (>0) precedes auto-ranked keys (prio==0)
        if prio > 0:
            return (0, -prio, rank, usage_ratio, k["monthly_used"])
        return (1, 0, rank, usage_ratio, k["monthly_used"])

    if candidates:
        candidates.sort(key=_sort_key)
        return candidates

    # Standby Hot-Swap: if no active key can handle this capability, check archived keys
    # configured with auto_unarchive_when_pool_exhausted.
    standby = [k for k in slots if _is_slot_standby_promotable(k, now_sec, capability)]
    if not standby:
        return []
    standby.sort(key=_sort_key)
    promoted = standby[0]
    if allow_standby_promotion:
        promoted["status"] = "active"
        promoted["auto_unarchive_at"] = 0
        promoted["last_error"] = ""
        if db_path:
            _persist_pool_slots(
                slots,
                "ok",
                0,
                "",
                db_path=db_path,
                updated_slot=promoted,
                usage_delta=0,
            )
        _emit_log(
            "I",
            f"Standby Hot-Swap promoted archived key [{promoted['provider']}:{promoted['label']}] for capability '{capability or 'any'}'",
        )
    return [promoted]


def _pace(min_interval: float) -> None:
    global _LAST_CALL_MONO
    with _PACE_LOCK:
        now = time.monotonic()
        wait = (_LAST_CALL_MONO + min_interval) - now
        if wait > 0:
            time.sleep(min(wait, 3.0))
        _LAST_CALL_MONO = time.monotonic()


def _pace_key(key_id: str, min_interval: float) -> None:
    """Per-key request pacer to avoid bursting concurrent requests on a single provider key."""
    if min_interval <= 0:
        return
    with _PACE_LOCK:
        now = time.monotonic()
        last = _PER_KEY_LAST_MONO.get(key_id, 0.0)
        wait = (last + min_interval) - now
        if wait > 0:
            time.sleep(min(wait, 3.0))
        _PER_KEY_LAST_MONO[key_id] = time.monotonic()


def _cache_get(db_path: str, cache_key: str) -> Optional[Dict[str, Any]]:
    conn = _open_db(db_path)
    if conn is None:
        return None
    try:
        now_sec = int(time.time())
        row = conn.execute(
            "SELECT provider, payload_json, expires_at FROM relay_cache WHERE cache_key = ?1 LIMIT 1",
            (cache_key,),
        ).fetchone()
        if not row:
            return None
        provider, payload_json, expires_at = row
        if int(expires_at or 0) <= now_sec:
            conn.execute("DELETE FROM relay_cache WHERE cache_key = ?1", (cache_key,))
            conn.commit()
            return None
        parsed = json.loads(payload_json)
        if isinstance(parsed, dict):
            parsed.setdefault("meta", {})["cached"] = True
            parsed["meta"]["provider"] = provider
            return parsed
        return None
    except Exception:
        return None
    finally:
        conn.close()


def _cache_put(db_path: str, cache_key: str, provider: str, entry: Dict[str, Any], ttl_sec: int) -> None:
    if ttl_sec <= 0:
        return
    conn = _open_db(db_path)
    if conn is None:
        return
    try:
        conn.execute(
            "CREATE TABLE IF NOT EXISTS relay_cache ("
            "cache_key TEXT PRIMARY KEY, provider TEXT NOT NULL, payload_json TEXT NOT NULL, expires_at INTEGER NOT NULL)"
        )
        now_sec = int(time.time())
        expires_at = now_sec + int(ttl_sec)
        conn.execute(
            "INSERT INTO relay_cache (cache_key, provider, payload_json, expires_at) VALUES (?1, ?2, ?3, ?4) "
            "ON CONFLICT(cache_key) DO UPDATE SET provider = excluded.provider, payload_json = excluded.payload_json, expires_at = excluded.expires_at",
            (cache_key, provider, json.dumps(entry, ensure_ascii=False), expires_at),
        )
        conn.execute("DELETE FROM relay_cache WHERE expires_at <= ?1", (now_sec,))
        conn.commit()
    except Exception:
        pass
    finally:
        conn.close()


class RelayGatewayClient:
    """Thread-safe Multi-Provider Cloud API Gateway router shared across Python workers."""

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
        if feature in ("highlights", "highlight_items", "stories_and_highlights"):
            return bool(feats.get("stories", True))
        if feature in ("reels", "tagged_posts", "post_details"):
            return bool(feats.get("posts", feats.get("profiles", True)))
        return True

    def _capability_for_feature(self, feature: Optional[str]) -> Optional[str]:
        if not feature:
            return None
        if feature == "stories_and_highlights":
            return None  # either stories or highlights
        return feature

    def has_capability(self, capability: str) -> bool:
        cfg = self.config()
        return bool(_select_candidate_keys(cfg, capability=capability))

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
        cap = self._capability_for_feature(feature)
        if cap and not _select_candidate_keys(cfg, capability=cap):
            return False
        return True

    def should_try_first(self, feature: str, has_session: bool, policy_override: Optional[str] = None) -> bool:
        cfg = self.config()
        effective_mode = _resolve_effective_mode(cfg["mode"], policy_override)
        if not cfg["has_active_key"] or effective_mode == "off":
            return False
        if not self._feature_enabled(cfg, feature):
            return False
        cap = self._capability_for_feature(feature)
        if cap and not _select_candidate_keys(cfg, capability=cap):
            return False
        if effective_mode == "priority":
            return True
        if effective_mode == "fallback" and not has_session:
            return feature in ("stories", "highlights", "highlight_items", "stories_and_highlights", "comments")
        return False

    def should_try_as_fallback(self, feature: str, policy_override: Optional[str] = None) -> bool:
        cfg = self.config()
        effective_mode = _resolve_effective_mode(cfg["mode"], policy_override)
        if not cfg["has_active_key"] or effective_mode != "fallback":
            return False
        if not self._feature_enabled(cfg, feature):
            return False
        cap = self._capability_for_feature(feature)
        if cap and not _select_candidate_keys(cfg, capability=cap):
            return False
        return True

    def _execute_routed(
        self,
        capability: str,
        cache_key: Optional[str],
        invoke: Callable[[Any, Dict[str, Any], str], AdapterResponse],
        empty_data: Any,
        preferred_key_id: Optional[str] = None,
        bypass_cache: bool = False,
        required_provider: Optional[str] = None,
    ) -> Tuple[str, Any, Dict[str, Any]]:
        if cache_key and not bypass_cache and not preferred_key_id:
            cached = _cache_get(self.db_path, cache_key)
            if cached is not None:
                return str(cached.get("status") or "SUCCESS"), cached.get("data", empty_data), cached.get("meta") or {}

        cfg = self.config()
        all_slots: List[Dict[str, Any]] = list(cfg.get("keys") or [])
        if not all_slots:
            return "AUTH_ERROR", empty_data, {"status": "AUTH_ERROR", "http_code": 0, "latency_ms": 0, "error": "No API keys configured"}

        candidates = _select_candidate_keys(
            cfg,
            capability=capability,
            preferred_key_id=preferred_key_id,
            db_path=self.db_path,
            allow_standby_promotion=True,
        )
        if required_provider:
            candidates = [c for c in candidates if c.get("provider") == required_provider]
        if not candidates:
            now_epoch = int(time.time())
            capable_slots = [
                s for s in all_slots if _slot_supports_capability(s, capability)
            ]
            cooling_capable = [
                s for s in capable_slots
                if s.get("status") == "active"
                and int(s.get("monthly_used") or 0) < int(s.get("monthly_limit") or 1)
                and (int(s.get("daily_limit") or 0) <= 0 or int(s.get("daily_used") or 0) < int(s.get("daily_limit") or 0))
                and int(s.get("cooldown_until") or 0) > now_epoch
            ]
            daily_limited_capable = [
                s for s in capable_slots
                if s.get("status") == "active"
                and int(s.get("monthly_used") or 0) < int(s.get("monthly_limit") or 1)
                and int(s.get("daily_limit") or 0) > 0
                and int(s.get("daily_used") or 0) >= int(s.get("daily_limit") or 0)
            ]
            exhausted_capable = [
                s for s in capable_slots
                if s.get("status") == "quota_exceeded"
                or (int(s.get("monthly_limit") or 0) > 0 and int(s.get("monthly_used") or 0) >= int(s.get("monthly_limit") or 0))
            ]
            active_providers = sorted({
                str(s.get("provider") or "scraperapi")
                for s in all_slots
                if s.get("status") == "active"
                and int(s.get("monthly_used") or 0) < int(s.get("monthly_limit") or 1)
                and (int(s.get("daily_limit") or 0) <= 0 or int(s.get("daily_used") or 0) < int(s.get("daily_limit") or 0))
            })
            if not capable_slots:
                status_out = "UNSUPPORTED"
                http_out = 0
                msg = f"No configured provider supports '{capability}' (active={active_providers})"
                _emit_log("D", f"Gateway skip {capability}: {msg}")
            elif cooling_capable:
                status_out = "RATE_LIMITED"
                http_out = 429
                msg = f"Capable keys for '{capability}' are cooling down after burst 429 ({len(cooling_capable)} cooling)"
                _emit_throttled_log(f"gateway_no_keys_{capability}", 300.0, "W", msg)
            elif daily_limited_capable and len(daily_limited_capable) + len(exhausted_capable) == len(capable_slots):
                status_out = "RATE_LIMITED"
                http_out = 429
                msg = f"Daily request cap reached for '{capability}' keys ({len(daily_limited_capable)} daily-capped)"
                _emit_throttled_log(f"gateway_no_keys_{capability}", 300.0, "W", msg)
            elif len(exhausted_capable) == len(capable_slots):
                status_out = "QUOTA_EXCEEDED"
                http_out = 402
                msg = f"All '{capability}'-capable API keys exhausted ({len(exhausted_capable)}/{len(capable_slots)})"
                _emit_throttled_log(f"gateway_no_keys_{capability}", 300.0, "W", msg)
            elif active_providers:
                status_out = "UNSUPPORTED"
                http_out = 0
                msg = f"Active keys ({active_providers}) do not support '{capability}'"
                _emit_log("D", f"Gateway skip {capability}: {msg}")
            else:
                status_out = "AUTH_ERROR"
                http_out = 401
                msg = f"No active API keys supporting '{capability}'"
                _emit_throttled_log(f"gateway_no_keys_{capability}", 300.0, "W", msg)
            return status_out, empty_data, {"status": status_out, "http_code": http_out, "latency_ms": 0, "error": msg}

        slot_by_id = {s["id"]: s for s in all_slots}
        global_base_url = cfg.get("base_url") or DEFAULT_BASE_URL
        last_meta: Dict[str, Any] = {
            "status": "API_ERROR",
            "http_code": 0,
            "latency_ms": 0,
            "error": "No active keys succeeded",
        }

        for idx, cand in enumerate(candidates):
            slot = slot_by_id.get(cand["id"], cand)
            adapter = get_adapter(slot["provider"])
            has_next = idx + 1 < len(candidates)
            next_desc = (
                f"failing over to [{candidates[idx + 1]['provider']}:{candidates[idx + 1]['label']}]"
                if has_next
                else "no capable keys left"
            )
            plan_info = PLANS.get(slot.get("plan") or "free", PLANS["free"])
            min_interval = max(
                float(plan_info["min_interval"]),
                0.90 if slot.get("provider") == "extracto" else 0.60,
            )
            _pace_key(str(slot["id"]), min_interval)
            resp = invoke(adapter, slot, global_base_url)

            if resp.remote_remaining is not None:
                slot["remote_remaining"] = resp.remote_remaining
                slot["remote_synced_at"] = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
            if resp.remote_limit is not None and resp.remote_limit > 0:
                slot["monthly_limit"] = resp.remote_limit

            meta: Dict[str, Any] = {
                "status": resp.status,
                "http_code": resp.http_code,
                "latency_ms": resp.latency_ms,
                "error": resp.error,
                "key_id": slot["id"],
                "provider": slot["provider"],
                "credits_used": resp.credits_used,
                "remote_remaining": resp.remote_remaining,
                "has_next_page": resp.has_next_page,
                "next_cursor": resp.next_cursor,
                "zero_credit": resp.zero_credit,
                "extra": resp.extra,
            }

            if resp.status == "QUOTA_EXCEEDED":
                slot["status"] = "archived" if slot.get("auto_archive_on_exhausted") else "quota_exceeded"
                slot["monthly_used"] = max(slot["monthly_used"], slot["monthly_limit"])
                slot["last_status"] = "quota_exceeded"
                slot["last_error"] = resp.error or "Monthly quota reached"
                slot["last_latency_ms"] = resp.latency_ms
                _persist_pool_slots(
                    all_slots, "quota_exceeded", resp.latency_ms, slot["last_error"],
                    db_path=self.db_path, updated_slot=slot, usage_delta=0,
                )
                _emit_log(
                    "W",
                    f"Gateway [{slot['provider']}:{slot['label']}] {capability} -> QUOTA_EXCEEDED "
                    f"(HTTP {resp.http_code}, {resp.latency_ms}ms): {slot['last_error']} | {next_desc}",
                )
                last_meta = meta
                continue

            if resp.status == "AUTH_ERROR":
                slot["status"] = "invalid_key"
                slot["last_status"] = "auth_error"
                slot["last_error"] = resp.error or f"HTTP {resp.http_code} auth rejected"
                slot["last_latency_ms"] = resp.latency_ms
                _persist_pool_slots(
                    all_slots, "auth_error", resp.latency_ms, slot["last_error"],
                    db_path=self.db_path, updated_slot=slot, usage_delta=0,
                )
                _emit_log(
                    "W",
                    f"Gateway [{slot['provider']}:{slot['label']}] {capability} -> AUTH_ERROR "
                    f"(HTTP {resp.http_code}, {resp.latency_ms}ms): {slot['last_error']} | {next_desc}",
                )
                last_meta = meta
                continue

            if resp.status == "RATE_LIMITED":
                cool_sec = resp.retry_after_sec if resp.retry_after_sec > 0 else BURST_COOLDOWN_SEC
                slot["cooldown_until"] = int(time.time()) + cool_sec
                slot["last_status"] = "rate_limited"
                slot["last_error"] = resp.error or "HTTP 429 rate limited"
                slot["last_latency_ms"] = resp.latency_ms
                _persist_pool_slots(
                    all_slots, "rate_limited", resp.latency_ms, slot["last_error"],
                    db_path=self.db_path, updated_slot=slot, usage_delta=0,
                )
                _emit_log(
                    "W",
                    f"Gateway [{slot['provider']}:{slot['label']}] {capability} -> RATE_LIMITED "
                    f"(HTTP {resp.http_code}, {resp.latency_ms}ms, cooldown={cool_sec}s): {slot['last_error']} | {next_desc}",
                )
                last_meta = meta
                continue

            if resp.status in ("NETWORK_ERROR", "API_ERROR", "UNSUPPORTED"):
                if resp.status != "UNSUPPORTED":
                    slot["last_status"] = "network_error" if resp.status == "NETWORK_ERROR" else "error"
                    slot["last_error"] = resp.error or resp.status
                    slot["last_latency_ms"] = resp.latency_ms
                    _persist_pool_slots(
                        all_slots, slot["last_status"], resp.latency_ms, slot["last_error"],
                        db_path=self.db_path, updated_slot=slot, usage_delta=resp.credits_used,
                    )
                _emit_log(
                    "D" if resp.status == "UNSUPPORTED" else "W",
                    f"Gateway [{slot['provider']}:{slot['label']}] {capability} -> {resp.status} "
                    f"(HTTP {resp.http_code}, {resp.latency_ms}ms): {resp.error or resp.status} | {next_desc}",
                )
                last_meta = meta
                if has_next:
                    continue
                return resp.status, empty_data, meta

            # SUCCESS / EMPTY / PARTIAL / NOT_FOUND
            slot["cooldown_until"] = 0
            slot["last_status"] = "ok"
            slot["last_error"] = ""
            slot["last_latency_ms"] = resp.latency_ms
            _clear_throttle(f"gateway_no_keys_{capability}")
            _persist_pool_slots(
                all_slots, "ok", resp.latency_ms, "",
                db_path=self.db_path, updated_slot=slot, usage_delta=resp.credits_used,
            )
            rem_val = slot.get("remote_remaining")
            if rem_val is None:
                rem_val = max(0, int(slot.get("monthly_limit") or 0) - int(slot.get("monthly_used") or 0))
            _emit_log(
                "I",
                f"Gateway [{slot['provider']}:{slot['label']}] {capability} -> {resp.status} "
                f"(HTTP {resp.http_code}, {resp.latency_ms}ms, cr={resp.credits_used}, "
                f"used={slot.get('monthly_used')}/{slot.get('monthly_limit')}, rem={rem_val})",
            )

            data_out = resp.data if resp.data is not None else empty_data
            if cache_key and not preferred_key_id and resp.status in ("SUCCESS", "EMPTY", "PARTIAL"):
                ttl = CACHE_TTL_SECONDS.get(capability, 60)
                _cache_put(
                    self.db_path,
                    cache_key,
                    slot["provider"],
                    {"status": resp.status, "data": data_out, "meta": meta},
                    ttl,
                )
            return resp.status, data_out, meta

        return str(last_meta.get("status") or "QUOTA_EXCEEDED"), empty_data, last_meta

    # --- Normalized Public Operations (100% Backward Compatible) ---

    def fetch_user_info(
        self,
        username: str,
        preferred_key_id: Optional[str] = None,
        bypass_cache: bool = False,
    ) -> Tuple[str, Optional[Dict[str, Any]], Dict[str, Any]]:
        clean = username.strip().lstrip("@").lower()
        return self._execute_routed(
            capability="profiles",
            cache_key=f"profiles:{clean}",
            invoke=lambda ad, sl, gurl: ad.fetch_user_info(sl, clean, global_base_url=gurl),
            empty_data=None,
            preferred_key_id=preferred_key_id,
            bypass_cache=bypass_cache,
        )

    def fetch_stories(self, username: str, bypass_cache: bool = False) -> Tuple[str, List[Dict[str, Any]], Dict[str, Any]]:
        clean = username.strip().lstrip("@").lower()
        return self._execute_routed(
            capability="stories",
            cache_key=f"stories:{clean}",
            invoke=lambda ad, sl, gurl: ad.fetch_stories(sl, clean, global_base_url=gurl),
            empty_data=[],
            bypass_cache=bypass_cache,
        )

    def fetch_highlights(self, username: str, bypass_cache: bool = False) -> Tuple[str, List[Dict[str, Any]], Dict[str, Any]]:
        clean = username.strip().lstrip("@").lower()
        return self._execute_routed(
            capability="highlights",
            cache_key=f"highlights:{clean}",
            invoke=lambda ad, sl, gurl: ad.fetch_highlights(sl, clean, global_base_url=gurl),
            empty_data=[],
            bypass_cache=bypass_cache,
        )

    def fetch_highlight_stories(self, highlight_id: str, bypass_cache: bool = False) -> Tuple[str, List[Dict[str, Any]], Dict[str, Any]]:
        raw = str(highlight_id or "").strip()
        full_id = raw if raw.startswith("highlight:") else f"highlight:{raw}"
        return self._execute_routed(
            capability="highlight_items",
            cache_key=f"highlight_items:{full_id}",
            invoke=lambda ad, sl, gurl: ad.fetch_highlight_stories(sl, full_id, global_base_url=gurl),
            empty_data=[],
            bypass_cache=bypass_cache,
        )

    def _execute_paginated(
        self,
        capability: str,
        cache_key: Optional[str],
        max_items: int,
        max_pages: int,
        item_key: Callable[[Any], str],
        invoke_page: Callable[[Any, Dict[str, Any], str, Optional[str], int], AdapterResponse],
        bypass_cache: bool = False,
    ) -> Tuple[str, List[Any], Dict[str, Any]]:
        if cache_key and not bypass_cache:
            cached = _cache_get(self.db_path, cache_key)
            if cached is not None:
                return str(cached.get("status") or "SUCCESS"), cached.get("data", []), cached.get("meta") or {}

        collected: List[Any] = []
        seen_keys = set()
        seen_cursors = set()
        cursor: Optional[str] = None
        pinned_provider: Optional[str] = None
        total_latency = 0
        total_credits = 0
        last_meta: Dict[str, Any] = {}
        has_more = False
        interrupted = False

        for page in range(max_pages):
            remaining = max(1, max_items - len(collected))
            st, page_items, meta = self._execute_routed(
                capability=capability,
                cache_key=None,
                invoke=lambda ad, sl, gurl, cur=cursor, rem=remaining: invoke_page(ad, sl, gurl, cur, rem),
                empty_data=[],
                bypass_cache=True,
                required_provider=pinned_provider,
            )
            total_latency += int(meta.get("latency_ms") or 0)
            total_credits += int(meta.get("credits_used") or 0)
            if page == 0 and not pinned_provider:
                pinned_provider = meta.get("provider")
            last_meta = dict(meta)

            if st not in ("SUCCESS", "PARTIAL"):
                if not collected:
                    if cache_key and st == "EMPTY":
                        ttl = CACHE_TTL_SECONDS.get(capability, 60)
                        _cache_put(
                            self.db_path,
                            cache_key,
                            str(pinned_provider or "gateway"),
                            {"status": st, "data": [], "meta": meta},
                            ttl,
                        )
                    return st, [], meta
                if st != "EMPTY":
                    interrupted = True
                else:
                    has_more = False
                break

            added = 0
            for item in (page_items if isinstance(page_items, list) else []):
                k = item_key(item)
                if not k or k in seen_keys:
                    continue
                seen_keys.add(k)
                collected.append(item)
                added += 1
                if len(collected) >= max_items:
                    break

            next_cur = str(meta.get("next_cursor") or "").strip() or None
            has_more = bool(meta.get("has_next_page"))
            if len(collected) >= max_items:
                break
            if not has_more or not next_cur:
                if st == "PARTIAL":
                    interrupted = True
                break
            if added == 0 or next_cur in seen_cursors:
                has_more = False
                break
            seen_cursors.add(next_cur)
            cursor = next_cur
            if page + 1 >= max_pages:
                interrupted = True

        final_has_more = bool(has_more and len(collected) < max_items)
        final_status = "EMPTY" if not collected else ("PARTIAL" if (interrupted or final_has_more) else "SUCCESS")
        final_meta = dict(last_meta)
        final_meta.update({
            "status": final_status,
            "latency_ms": total_latency,
            "credits_used": total_credits,
            "has_next_page": final_has_more,
            "next_cursor": cursor,
            "provider": pinned_provider or last_meta.get("provider"),
        })
        if cache_key and final_status in ("SUCCESS", "EMPTY", "PARTIAL"):
            ttl = CACHE_TTL_SECONDS.get(capability, 60)
            _cache_put(
                self.db_path,
                cache_key,
                str(final_meta.get("provider") or "gateway"),
                {"status": final_status, "data": collected, "meta": final_meta},
                ttl,
            )
        return final_status, collected, final_meta

    def fetch_posts(
        self,
        username: str,
        cursor: Optional[str] = None,
        limit: int = 0,
        bypass_cache: bool = False,
        newer_than: Optional[str] = None,
    ) -> Tuple[str, List[Dict[str, Any]], Dict[str, Any]]:
        clean = username.strip().lstrip("@").lower()
        effective_limit = 5000 if (not limit or int(limit) <= 0) else max(1, min(int(limit), 5000))
        if cursor or newer_than:
            return self._execute_routed(
                capability="posts",
                cache_key=None,
                invoke=lambda ad, sl, gurl: ad.fetch_posts(
                    sl, clean, cursor=cursor, limit=effective_limit, global_base_url=gurl, newer_than=newer_than
                ),
                empty_data=[],
                bypass_cache=bypass_cache,
            )
        return self._execute_paginated(
            capability="posts",
            cache_key=f"posts:{clean}:{effective_limit}",
            max_items=effective_limit,
            max_pages=max(1, min((effective_limit + 11) // 12 + 2, 120)),
            item_key=lambda e: str((e.get("node") or {}).get("shortcode") or (e.get("node") or {}).get("code") or "") if isinstance(e, dict) else "",
            invoke_page=lambda ad, sl, gurl, cur, rem: ad.fetch_posts(
                sl, clean, cursor=cur, limit=rem, global_base_url=gurl, newer_than=newer_than
            ),
            bypass_cache=bypass_cache,
        )

    def fetch_reels(
        self,
        username: str,
        cursor: Optional[str] = None,
        limit: int = 0,
        bypass_cache: bool = False,
    ) -> Tuple[str, List[Dict[str, Any]], Dict[str, Any]]:
        clean = username.strip().lstrip("@").lower()
        effective_limit = 5000 if (not limit or int(limit) <= 0) else max(1, min(int(limit), 5000))
        if cursor:
            return self._execute_routed(
                capability="reels",
                cache_key=None,
                invoke=lambda ad, sl, gurl: ad.fetch_reels(sl, clean, cursor=cursor, limit=effective_limit, global_base_url=gurl),
                empty_data=[],
                bypass_cache=bypass_cache,
            )
        return self._execute_paginated(
            capability="reels",
            cache_key=f"reels:{clean}:{effective_limit}",
            max_items=effective_limit,
            max_pages=max(1, min((effective_limit + 11) // 12 + 2, 120)),
            item_key=lambda e: str((e.get("node") or {}).get("shortcode") or (e.get("node") or {}).get("code") or "") if isinstance(e, dict) else "",
            invoke_page=lambda ad, sl, gurl, cur, rem: ad.fetch_reels(sl, clean, cursor=cur, limit=rem, global_base_url=gurl),
            bypass_cache=bypass_cache,
        )

    def fetch_tagged_posts(self, username: str, limit: int = 24) -> Tuple[str, List[Dict[str, Any]], Dict[str, Any]]:
        clean = username.strip().lstrip("@").lower()
        return self._execute_routed(
            capability="tagged_posts",
            cache_key=f"tagged:{clean}:{limit}",
            invoke=lambda ad, sl, gurl: ad.fetch_tagged_posts(sl, clean, limit=limit, global_base_url=gurl),
            empty_data=[],
        )

    def fetch_followers(self, username: str) -> Tuple[str, List[Dict[str, Any]], Dict[str, Any]]:
        clean = username.strip().lstrip("@").lower()
        return self._execute_routed(
            capability="audience",
            cache_key=None,
            invoke=lambda ad, sl, gurl: ad.fetch_followers(sl, clean, global_base_url=gurl),
            empty_data=[],
        )

    def fetch_followings(self, username: str) -> Tuple[str, List[Dict[str, Any]], Dict[str, Any]]:
        clean = username.strip().lstrip("@").lower()
        return self._execute_routed(
            capability="audience",
            cache_key=None,
            invoke=lambda ad, sl, gurl: ad.fetch_followings(sl, clean, global_base_url=gurl),
            empty_data=[],
        )

    def fetch_likers(self, shortcode: str) -> Tuple[str, List[Dict[str, Any]], Dict[str, Any]]:
        clean = shortcode.strip()
        return self._execute_routed(
            capability="audience",
            cache_key=None,
            invoke=lambda ad, sl, gurl: ad.fetch_likers(sl, clean, global_base_url=gurl),
            empty_data=[],
        )

    def fetch_comments(
        self,
        shortcode: str,
        cursor: Optional[str] = None,
        limit: int = 0,
        bypass_cache: bool = False,
    ) -> Tuple[str, List[Dict[str, Any]], Dict[str, Any]]:
        clean = shortcode.strip().split("/")[0].split("?")[0]
        effective_limit = 20000 if (not limit or int(limit) <= 0) else max(1, min(int(limit), 50000))
        if cursor:
            return self._execute_routed(
                capability="comments",
                cache_key=None,
                invoke=lambda ad, sl, gurl: ad.fetch_comments(sl, clean, cursor=cursor, limit=effective_limit, global_base_url=gurl),
                empty_data=[],
                bypass_cache=bypass_cache,
            )
        return self._execute_paginated(
            capability="comments",
            cache_key=f"comments:{clean}:{effective_limit}",
            max_items=effective_limit,
            max_pages=max(1, min((effective_limit + 11) // 12 + 2, 250)),
            item_key=lambda c: str(c.get("comment_id") or c.get("id") or "") if isinstance(c, dict) else "",
            invoke_page=lambda ad, sl, gurl, cur, rem: ad.fetch_comments(sl, clean, cursor=cur, limit=rem, global_base_url=gurl),
            bypass_cache=bypass_cache,
        )

    def sync_quotas(self, key_id: Optional[str] = None) -> Dict[str, Any]:
        """0-credit live quota sync across API.SH, Extracto, and Apify keys."""
        cfg = self.config()
        all_slots: List[Dict[str, Any]] = list(cfg.get("keys") or [])
        global_base_url = cfg.get("base_url") or DEFAULT_BASE_URL
        targets = [s for s in all_slots if key_id is None or s["id"] == key_id]
        results: List[Dict[str, Any]] = []
        synced = 0

        for slot in targets:
            adapter = get_adapter(slot["provider"])
            if not adapter.supports_zero_credit_sync:
                results.append({
                    "key_id": slot["id"],
                    "provider": slot["provider"],
                    "ok": False,
                    "skipped": True,
                    "remaining": slot.get("remote_remaining"),
                    "used": slot.get("monthly_used"),
                    "limit": slot.get("monthly_limit"),
                    "message": "Local counter only (no 0-credit balance endpoint)",
                })
                continue

            resp = adapter.sync_quota(slot, global_base_url=global_base_url)
            if resp.status == "SUCCESS":
                synced += 1
                if resp.remote_remaining is not None:
                    slot["remote_remaining"] = resp.remote_remaining
                    slot["remote_synced_at"] = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
                if resp.remote_limit is not None and resp.remote_limit > 0:
                    slot["monthly_limit"] = resp.remote_limit
                if resp.remote_used is not None:
                    slot["monthly_used"] = resp.remote_used
                slot["last_status"] = "ok"
                slot["last_error"] = ""
                slot["last_latency_ms"] = resp.latency_ms
                _persist_pool_slots(all_slots, "ok", resp.latency_ms, "", db_path=self.db_path, updated_slot=slot, usage_delta=0)
                results.append({
                    "key_id": slot["id"],
                    "provider": slot["provider"],
                    "ok": True,
                    "skipped": False,
                    "remaining": resp.remote_remaining,
                    "used": resp.remote_used,
                    "limit": resp.remote_limit,
                    "message": "Synced (0 credits)",
                })
            else:
                if resp.status == "AUTH_ERROR":
                    slot["status"] = "invalid_key"
                slot["last_status"] = "auth_error" if resp.status == "AUTH_ERROR" else "error"
                slot["last_error"] = resp.error or resp.status
                slot["last_latency_ms"] = resp.latency_ms
                _persist_pool_slots(
                    all_slots, slot["last_status"], resp.latency_ms, slot["last_error"],
                    db_path=self.db_path, updated_slot=slot, usage_delta=0,
                )
                results.append({
                    "key_id": slot["id"],
                    "provider": slot["provider"],
                    "ok": False,
                    "skipped": False,
                    "remaining": None,
                    "used": None,
                    "limit": None,
                    "message": resp.error or resp.status,
                })

        return {"ok": True, "synced": synced, "results": results}

    def test_connection(
        self,
        probe_username: str = "instagram",
        key_id: Optional[str] = None,
        live_probe: bool = False,
    ) -> Dict[str, Any]:
        cfg = self.config()
        all_slots: List[Dict[str, Any]] = list(cfg.get("keys") or [])
        if not all_slots:
            return {
                "ok": False,
                "status": "AUTH_ERROR",
                "http_code": 0,
                "latency_ms": 0,
                "message": "No API keys configured",
                "sample_username": None,
                "provider": None,
                "zero_credit": False,
                "remote_remaining": None,
            }

        target_slot = next((s for s in all_slots if s["id"] == key_id), None) if key_id else None
        if target_slot is None:
            cands = _select_candidate_keys(cfg)
            target_slot = cands[0] if cands else all_slots[0]

        adapter = get_adapter(target_slot["provider"])
        global_base_url = cfg.get("base_url") or DEFAULT_BASE_URL

        if not live_probe and adapter.supports_zero_credit_sync:
            resp = adapter.sync_quota(target_slot, global_base_url=global_base_url)
            ok = resp.status == "SUCCESS"
            if ok:
                if resp.remote_remaining is not None:
                    target_slot["remote_remaining"] = resp.remote_remaining
                    target_slot["remote_synced_at"] = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
                if resp.remote_limit is not None and resp.remote_limit > 0:
                    target_slot["monthly_limit"] = resp.remote_limit
                target_slot["last_status"] = "ok"
                target_slot["last_error"] = ""
                target_slot["last_latency_ms"] = resp.latency_ms
                _persist_pool_slots(
                    all_slots, "ok", resp.latency_ms, "", db_path=self.db_path, updated_slot=target_slot, usage_delta=0
                )
            else:
                if resp.status == "AUTH_ERROR":
                    target_slot["status"] = "invalid_key"
                target_slot["last_status"] = "error"
                target_slot["last_error"] = resp.error or resp.status
                target_slot["last_latency_ms"] = resp.latency_ms
                _persist_pool_slots(
                    all_slots, "error", resp.latency_ms, target_slot["last_error"],
                    db_path=self.db_path, updated_slot=target_slot, usage_delta=0,
                )
            rem_txt = f" · {resp.remote_remaining} remaining" if resp.remote_remaining is not None else ""
            return {
                "ok": ok,
                "status": resp.status,
                "http_code": int(resp.http_code or 0),
                "latency_ms": int(resp.latency_ms or 0),
                "message": (
                    f"{target_slot['provider'].upper()} verified (0 credits{rem_txt})"
                    if ok
                    else (resp.error or f"Verification failed ({resp.status})")
                ),
                "sample_username": None,
                "provider": target_slot["provider"],
                "zero_credit": True,
                "remote_remaining": resp.remote_remaining,
            }

        status, data, meta = self.fetch_user_info(
            probe_username or "instagram",
            preferred_key_id=target_slot["id"],
            bypass_cache=True,
        )
        ok = status == "SUCCESS" and bool(data)
        user = ((data or {}).get("data") or {}).get("user") if ok else None
        uname = user.get("username") if isinstance(user, dict) else None
        msg = (
            f"Connected via {target_slot['provider'].upper()} (@{uname})"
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
            "provider": target_slot["provider"],
            "zero_credit": False,
            "remote_remaining": meta.get("remote_remaining"),
        }


_DEFAULT_GATEWAY: Optional[RelayGatewayClient] = None


def get_relay_gateway(db_path: str = DEFAULT_DB_PATH) -> RelayGatewayClient:
    global _DEFAULT_GATEWAY
    if _DEFAULT_GATEWAY is None or _DEFAULT_GATEWAY.db_path != db_path:
        _DEFAULT_GATEWAY = RelayGatewayClient(db_path=db_path)
    return _DEFAULT_GATEWAY
