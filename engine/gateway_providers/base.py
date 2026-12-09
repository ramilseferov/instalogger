"""Base adapter, host-pinned HTTP transport, media allowlist, and normalization helpers."""

from __future__ import annotations

import hashlib
import ipaddress
import json
import shutil
import subprocess
import time
from dataclasses import dataclass, field
from datetime import datetime, timezone
from typing import Any, Dict, List, Optional, Set, Tuple
from urllib.parse import urlencode, urlparse

_HARD_QUOTA_KEYWORDS = (
    "monthly quota",
    "monthly limit",
    "quota exceeded",
    "quota exhausted",
    "out of credits",
    "no credits",
    "0 credits",
    "insufficient credits",
    "credit balance",
    "credits exhausted",
    "credits depleted",
    "payment required",
    "subscription expired",
    "billing limit",
    "billing cycle",
    "allowance exceeded",
    "allowance reached",
    "out of requests",
    "no requests left",
    "plan limit",
)

_TRANSIENT_BURST_KEYWORDS = (
    "rate limit",
    "rate_limit",
    "per second",
    "per 1 second",
    "per minute",
    "requests per",
    "req/s",
    "rpm",
    "too many requests",
    "slow down",
    "try again",
    "retry after",
    "retry-after",
    "burst",
    "concurrent",
    "concurrency",
    "throttl",
)

_SOFT_QUOTA_NOUNS = ("monthly", "quota", "credit", "billing", "allowance", "insufficient")
_SOFT_QUOTA_VERBS = ("exceed", "exhaust", "reach", "limit", "insufficient", "out of", "depleted", "zero")

_ALLOWED_MEDIA_HOST_SUFFIXES = (
    ".cdninstagram.com",
    ".fbcdn.net",
    ".instagram.com",
    ".giphy.com",
)
_ALLOWED_MEDIA_EXACT_HOSTS = {
    "cdninstagram.com",
    "fbcdn.net",
    "instagram.com",
    "giphy.com",
    "media.giphy.com",
    "i.giphy.com",
}


def validate_endpoint_url(raw_url: str) -> Tuple[bool, str]:
    """Validate HTTPS endpoint URL strictly against private/local SSRF targets."""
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
        if (
            ip.is_private
            or ip.is_loopback
            or ip.is_link_local
            or ip.is_multicast
            or ip.is_reserved
            or ip.is_unspecified
        ):
            return False, "Private or reserved IP endpoints are not permitted"
    except ValueError:
        pass

    return True, candidate


def is_allowed_media_url(raw_url: Optional[str]) -> bool:
    """Allow only HTTPS media URLs from trusted Instagram/FB CDN or Giphy hosts."""
    if not raw_url or not isinstance(raw_url, str):
        return False
    candidate = raw_url.strip()
    if not candidate.lower().startswith("https://"):
        return False
    try:
        parsed = urlparse(candidate)
    except Exception:
        return False
    if parsed.username or parsed.password:
        return False
    host = (parsed.hostname or "").strip().lower().strip("[]")
    if not host:
        return False
    if host in _ALLOWED_MEDIA_EXACT_HOSTS:
        return True
    return any(host.endswith(suffix) for suffix in _ALLOWED_MEDIA_HOST_SUFFIXES)


def sanitize_media_url(raw_url: Optional[str]) -> str:
    return raw_url.strip() if is_allowed_media_url(raw_url) else ""


def is_quota_error(http_code: int, raw_message: str = "") -> bool:
    """Return True only for genuine monthly/credit quota exhaustion, never transient burst 429s."""
    if http_code == 402:
        return True
    msg = (raw_message or "").strip().lower()
    if not msg:
        return False
    if any(kw in msg for kw in _HARD_QUOTA_KEYWORDS):
        return True
    if any(kw in msg for kw in _TRANSIENT_BURST_KEYWORDS):
        return False
    return any(n in msg for n in _SOFT_QUOTA_NOUNS) and any(v in msg for v in _SOFT_QUOTA_VERBS)


def parse_timestamp_sec(raw: Any) -> int:
    """Normalize epoch seconds, epoch milliseconds, or ISO-8601 strings to UTC epoch seconds."""
    if raw is None or raw == "":
        return 0
    if isinstance(raw, (int, float)):
        v = int(raw)
        return v // 1000 if v > 10_000_000_000 else max(0, v)
    s = str(raw).strip()
    if not s:
        return 0
    try:
        v = int(float(s))
        return v // 1000 if v > 10_000_000_000 else max(0, v)
    except ValueError:
        pass
    try:
        iso = s[:-1] + "+00:00" if s.endswith("Z") else s
        dt = datetime.fromisoformat(iso)
        if dt.tzinfo is None:
            dt = dt.replace(tzinfo=timezone.utc)
        return max(0, int(dt.timestamp()))
    except Exception:
        return 0


def deterministic_idempotency_key(*parts: Any) -> str:
    bucket = int(time.time() // 300)
    raw = "|".join([str(p) for p in parts] + [str(bucket)])
    return hashlib.sha256(raw.encode("utf-8")).hexdigest()[:32]


def parse_curl_headers_and_body(raw_stdout: str) -> Tuple[Dict[str, str], str]:
    """Split curl `-D -` header blocks from response body cleanly."""
    text = raw_stdout or ""
    sep_crlf = "\r\n\r\n"
    sep_lf = "\n\n"
    # Consume any leading 100-continue or proxy CONNECT header blocks
    headers: Dict[str, str] = {}
    body = text
    while True:
        idx_crlf = body.find(sep_crlf)
        idx_lf = body.find(sep_lf)
        if idx_crlf != -1 and (idx_lf == -1 or idx_crlf < idx_lf):
            head, rest = body[:idx_crlf], body[idx_crlf + 4 :]
        elif idx_lf != -1:
            head, rest = body[:idx_lf], body[idx_lf + 2 :]
        else:
            break
        first_line = head.splitlines()[0] if head.splitlines() else ""
        if not first_line.upper().startswith("HTTP/"):
            break
        parsed_h: Dict[str, str] = {}
        for line in head.splitlines()[1:]:
            if ":" in line:
                k, v = line.split(":", 1)
                parsed_h[k.strip().lower()] = v.strip()
        headers = parsed_h
        body = rest
        # Continue stripping if this was HTTP/1.1 200 Connection established or 100 Continue
        if "connection established" in first_line.lower() or " 100 " in first_line:
            continue
        break
    return headers, body


def _import_net_transport():
    try:
        from net_transport import (
            NetworkShieldBlockedError,
            build_requests_session,
            get_cli_proxy_args,
            redact_proxy_uri,
        )
        return NetworkShieldBlockedError, build_requests_session, get_cli_proxy_args, redact_proxy_uri
    except ImportError:
        from engine.net_transport import (  # type: ignore
            NetworkShieldBlockedError,
            build_requests_session,
            get_cli_proxy_args,
            redact_proxy_uri,
        )
        return NetworkShieldBlockedError, build_requests_session, get_cli_proxy_args, redact_proxy_uri


def host_pinned_http_request(
    method: str,
    url: str,
    auth_headers: Dict[str, str],
    query_params: Optional[Dict[str, Any]] = None,
    json_body: Optional[Dict[str, Any]] = None,
    extra_headers: Optional[Dict[str, str]] = None,
    timeout_sec: int = 60,
    expected_host: Optional[str] = None,
) -> Tuple[int, str, Dict[str, str], int, Optional[str]]:
    """
    Execute an HTTPS request with host-pinned credentials, redirects disabled (`--max-redirs 0`),
    stdin header passing (`-H @-`), and Network Shield kill-switch enforcement.
    """
    started = time.monotonic()
    ok_url, clean_url = validate_endpoint_url(url)
    if not ok_url:
        return 0, "", {}, 0, clean_url

    parsed = urlparse(clean_url)
    actual_host = (parsed.hostname or "").strip().lower()
    if expected_host and actual_host != expected_host.strip().lower():
        return 0, "", {}, 0, f"Host pin mismatch: refusing to send credentials to {actual_host}"

    full_url = clean_url
    if query_params:
        filtered = {k: v for k, v in query_params.items() if v is not None and v != ""}
        if filtered:
            sep = "&" if "?" in full_url else "?"
            full_url = f"{full_url}{sep}{urlencode(filtered)}"

    NetworkShieldBlockedError, build_requests_session, get_cli_proxy_args, redact_proxy_uri = _import_net_transport()

    merged_headers: Dict[str, str] = {
        "Accept": "application/json",
        "User-Agent": "InstaLogger-Gateway/3.0",
    }
    if json_body is not None:
        merged_headers["Content-Type"] = "application/json"
    if extra_headers:
        merged_headers.update(extra_headers)

    body_str = json.dumps(json_body, ensure_ascii=False) if json_body is not None else None
    curl_bin = shutil.which("curl")

    try:
        if curl_bin:
            proxy_args = get_cli_proxy_args("curl", category="gateway_and_updates")
            cmd: List[str] = [
                curl_bin,
                "-sS",
                "-D",
                "-",
                "--max-redirs",
                "0",
                "--connect-timeout",
                "20",
                "--max-time",
                str(max(15, int(timeout_sec))),
                *proxy_args,
                "-X",
                method.upper(),
                "-H",
                "@-",
            ]
            for hk, hv in merged_headers.items():
                cmd.extend(["-H", f"{hk}: {hv}"])
            if body_str is not None:
                cmd.extend(["--data-raw", body_str])
            cmd.extend(["-w", "\n__HTTP_CODE__:%{http_code}", full_url])

            stdin_headers = "".join(f"{k}: {v}\n" for k, v in auth_headers.items() if k and v)
            proc = subprocess.run(
                cmd,
                input=stdin_headers,
                capture_output=True,
                text=True,
                timeout=max(25, int(timeout_sec) + 15),
            )
            latency_ms = max(1, int((time.monotonic() - started) * 1000))
            if proc.returncode != 0 and not proc.stdout:
                err = redact_proxy_uri((proc.stderr or f"curl exit {proc.returncode}").strip())[:200]
                return 0, "", {}, latency_ms, err

            marker = "\n__HTTP_CODE__:"
            http_code = 0
            raw_out = proc.stdout or ""
            if marker in raw_out:
                raw_payload, code_part = raw_out.rsplit(marker, 1)
                code_str = code_part.strip()
                if code_str.isdigit():
                    http_code = int(code_str)
                raw_out = raw_payload
            resp_headers, resp_body = parse_curl_headers_and_body(raw_out)
            if 300 <= http_code <= 399:
                return http_code, "", resp_headers, latency_ms, "Redirects are blocked for credential safety"
            return http_code, resp_body, resp_headers, latency_ms, None
        else:
            sess = build_requests_session(category="gateway_and_updates", source_tag="relay_gateway")
            req_headers = dict(merged_headers)
            req_headers.update(auth_headers)
            resp = sess.request(
                method.upper(),
                full_url,
                headers=req_headers,
                data=body_str.encode("utf-8") if body_str is not None else None,
                timeout=(20, max(15, int(timeout_sec))),
                allow_redirects=False,
            )
            latency_ms = max(1, int((time.monotonic() - started) * 1000))
            resp_headers = {k.lower(): v for k, v in resp.headers.items()}
            if 300 <= resp.status_code <= 399:
                return resp.status_code, "", resp_headers, latency_ms, "Redirects are blocked for credential safety"
            return resp.status_code, resp.text or "", resp_headers, latency_ms, None
    except NetworkShieldBlockedError as exc:
        latency_ms = max(1, int((time.monotonic() - started) * 1000))
        return 0, "", {}, latency_ms, str(exc)[:180]
    except Exception as exc:
        latency_ms = max(1, int((time.monotonic() - started) * 1000))
        return 0, "", {}, latency_ms, redact_proxy_uri(f"{type(exc).__name__}: {str(exc)}")[:180]


def extract_error_message(parsed_json: Any, fallback: str = "", raw_body: str = "") -> str:
    primary = ""
    validation_detail = ""
    if isinstance(parsed_json, dict):
        for key in ("message", "error", "detail", "errorDescription"):
            val = parsed_json.get(key)
            if isinstance(val, str) and val.strip():
                primary = val.strip()
                break
            if isinstance(val, dict):
                for inner in ("message", "detail", "type"):
                    iv = val.get(inner)
                    if isinstance(iv, str) and iv.strip():
                        primary = iv.strip()
                        break
                if primary:
                    break
        errors_obj = parsed_json.get("errors")
        if isinstance(errors_obj, dict):
            for field_name, fv in errors_obj.items():
                if isinstance(fv, list) and fv and isinstance(fv[0], str) and fv[0].strip():
                    validation_detail = f"{field_name}: {fv[0].strip()}"
                    break
                if isinstance(fv, str) and fv.strip():
                    validation_detail = f"{field_name}: {fv.strip()}"
                    break
    if primary and validation_detail and validation_detail.lower() not in primary.lower():
        return f"{primary} ({validation_detail})"[:220]
    if primary:
        return primary[:220]
    if validation_detail:
        return validation_detail[:220]
    snippet = " ".join((raw_body or "").split())[:160]
    if snippet:
        return f"{fallback} — {snippet}"[:220] if fallback else snippet[:220]
    return fallback[:220]


def parse_retry_after_sec(headers: Optional[Dict[str, str]], default_sec: int = 15) -> int:
    if not headers:
        return default_sec
    raw = str(headers.get("retry-after") or "").strip()
    if raw.isdigit():
        return max(5, min(60, int(raw)))
    return default_sec


def classify_http_failure(
    http_code: int,
    parsed_json: Any,
    net_err: Optional[str],
    raw_body: str = "",
) -> Tuple[str, str]:
    if net_err:
        return "NETWORK_ERROR", net_err
    msg = extract_error_message(parsed_json, f"HTTP {http_code} from gateway", raw_body=raw_body)
    if http_code == 402 or (http_code in (400, 403, 429) and is_quota_error(http_code, msg)):
        return "QUOTA_EXCEEDED", msg
    if http_code in (401, 403):
        return "AUTH_ERROR", msg
    if http_code == 429:
        return "RATE_LIMITED", msg
    if http_code == 404:
        return "NOT_FOUND", msg
    return "API_ERROR", msg


@dataclass
class AdapterResponse:
    status: str  # SUCCESS | EMPTY | PARTIAL | NOT_FOUND | QUOTA_EXCEEDED | AUTH_ERROR | RATE_LIMITED | NETWORK_ERROR | API_ERROR | UNSUPPORTED
    data: Any = None
    http_code: int = 0
    latency_ms: int = 0
    error: Optional[str] = None
    credits_used: int = 0
    remote_remaining: Optional[int] = None
    remote_used: Optional[int] = None
    remote_limit: Optional[int] = None
    has_next_page: bool = False
    next_cursor: Optional[str] = None
    zero_credit: bool = False
    retry_after_sec: int = 0
    extra: Dict[str, Any] = field(default_factory=dict)


class BaseProviderAdapter:
    provider_id: str = "scraperapi"
    default_base_url: str = ""
    credits_unit: str = "calls"
    free_limit: int = 1_000
    supports_zero_credit_sync: bool = False
    capabilities: Set[str] = set()

    def resolve_base_url(self, slot: Dict[str, Any], global_base_url: str = "") -> str:
        raw = (slot.get("base_url") or "").strip().rstrip("/")
        if raw:
            ok, valid = validate_endpoint_url(raw)
            if ok:
                return valid
        if self.provider_id in ("scraperapi", "custom") and global_base_url:
            ok, valid = validate_endpoint_url(global_base_url)
            if ok:
                return valid
        return self.default_base_url

    def expected_host(self, base_url: str) -> str:
        return (urlparse(base_url).hostname or "").strip().lower()

    def supports(self, capability: str) -> bool:
        return capability in self.capabilities

    def _unsupported(self, op: str) -> AdapterResponse:
        return AdapterResponse(
            status="UNSUPPORTED",
            error=f"Provider {self.provider_id} does not support {op}",
        )

    def fetch_user_info(self, slot: Dict[str, Any], username: str, global_base_url: str = "") -> AdapterResponse:
        return self._unsupported("profiles")

    def fetch_posts(
        self,
        slot: Dict[str, Any],
        username: str,
        cursor: Optional[str] = None,
        limit: int = 24,
        global_base_url: str = "",
        newer_than: Optional[str] = None,
    ) -> AdapterResponse:
        return self._unsupported("posts")

    def fetch_reels(
        self,
        slot: Dict[str, Any],
        username: str,
        cursor: Optional[str] = None,
        limit: int = 24,
        global_base_url: str = "",
    ) -> AdapterResponse:
        return self._unsupported("reels")

    def fetch_stories(self, slot: Dict[str, Any], username: str, global_base_url: str = "") -> AdapterResponse:
        return self._unsupported("stories")

    def fetch_highlights(self, slot: Dict[str, Any], username: str, global_base_url: str = "") -> AdapterResponse:
        return self._unsupported("highlights")

    def fetch_highlight_stories(
        self, slot: Dict[str, Any], highlight_id: str, global_base_url: str = ""
    ) -> AdapterResponse:
        return self._unsupported("highlight_items")

    def fetch_comments(
        self,
        slot: Dict[str, Any],
        shortcode: str,
        cursor: Optional[str] = None,
        limit: int = 100,
        global_base_url: str = "",
    ) -> AdapterResponse:
        return self._unsupported("comments")

    def fetch_tagged_posts(
        self, slot: Dict[str, Any], username: str, limit: int = 24, global_base_url: str = ""
    ) -> AdapterResponse:
        return self._unsupported("tagged_posts")

    def fetch_post_details(
        self, slot: Dict[str, Any], shortcode: str, global_base_url: str = ""
    ) -> AdapterResponse:
        return self._unsupported("post_details")

    def fetch_followers(self, slot: Dict[str, Any], username: str, global_base_url: str = "") -> AdapterResponse:
        return self._unsupported("audience")

    def fetch_followings(self, slot: Dict[str, Any], username: str, global_base_url: str = "") -> AdapterResponse:
        return self._unsupported("audience")

    def fetch_likers(self, slot: Dict[str, Any], shortcode: str, global_base_url: str = "") -> AdapterResponse:
        return self._unsupported("audience")

    def sync_quota(self, slot: Dict[str, Any], global_base_url: str = "") -> AdapterResponse:
        return self._unsupported("sync_quota")

    def test_connection(
        self,
        slot: Dict[str, Any],
        probe_username: str = "instagram",
        live_probe: bool = False,
        global_base_url: str = "",
    ) -> AdapterResponse:
        if not live_probe and self.supports_zero_credit_sync:
            res = self.sync_quota(slot, global_base_url=global_base_url)
            res.zero_credit = True
            return res
        return self.fetch_user_info(slot, probe_username or "instagram", global_base_url=global_base_url)
