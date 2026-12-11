"""Base adapter, host-pinned HTTP transport, media allowlist, and normalization helpers."""

from __future__ import annotations

import hashlib
import ipaddress
import json
import re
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
    ".fbsbx.com",
    ".instagram.com",
    ".giphy.com",
    ".tenor.com",
)
_ALLOWED_MEDIA_EXACT_HOSTS = {
    "cdninstagram.com",
    "fbcdn.net",
    "fbsbx.com",
    "instagram.com",
    "giphy.com",
    "media.giphy.com",
    "i.giphy.com",
    "tenor.com",
    "media.tenor.com",
}

_GIPHY_ID_RE = re.compile(
    r"(?:giphy\.com/(?:gifs|media|embed|stickers)/.*?([A-Za-z0-9]{8,24})(?:[/?#]|$)|media\d*\.giphy\.com/media/(?:v1\.[^/]+/)?([A-Za-z0-9]{8,24})/)",
    re.IGNORECASE,
)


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


def extract_giphy_id(raw: Optional[str]) -> Optional[str]:
    candidate = (raw or "").strip() if isinstance(raw, str) else ""
    if not candidate:
        return None
    if re.fullmatch(r"[A-Za-z0-9]{8,24}", candidate):
        return candidate
    m = _GIPHY_ID_RE.search(candidate)
    if not m:
        return None
    token = next((g for g in m.groups() if g), "")
    cleaned = token.rsplit("-", 1)[-1]
    return cleaned if (8 <= len(cleaned) <= 24 and cleaned.isalnum()) else None


def normalize_comment_media_url(raw_url: Optional[str]) -> str:
    sanitized = sanitize_media_url(raw_url)
    if not sanitized:
        return ""
    lower = sanitized.lower()
    if ("://giphy.com/" in lower or "://www.giphy.com/" in lower) and not lower.endswith((".gif", ".webp", ".mp4")):
        gid = extract_giphy_id(sanitized)
        if gid:
            return f"https://media.giphy.com/media/{gid}/giphy.gif"
    return sanitized


def extract_comment_avatar_url(comment: Dict[str, Any], author: Optional[Dict[str, Any]] = None) -> str:
    auth = author if isinstance(author, dict) else {}
    for raw in (
        comment.get("ownerProfilePicUrl"),
        comment.get("ownerProfilePicUrlHD"),
        comment.get("owner_profile_pic_url"),
        comment.get("ownerAvatarUrl"),
        comment.get("owner_avatar_url"),
        comment.get("authorAvatarUrl"),
        comment.get("author_avatar_url"),
        comment.get("profilePicUrl"),
        comment.get("profilePicUrlHD"),
        comment.get("profile_pic_url"),
        comment.get("avatarUrl"),
        comment.get("avatar_url"),
        auth.get("profilePicUrlHD"),
        auth.get("profilePicUrl"),
        auth.get("profile_pic_url_hd"),
        auth.get("profile_pic_url"),
        auth.get("avatarUrl"),
        auth.get("avatar_url"),
        auth.get("profile_picture"),
    ):
        clean = sanitize_media_url(raw)
        if clean:
            return clean
    return ""


def extract_comment_media(comment: Dict[str, Any]) -> Dict[str, Any]:
    remote_url = ""
    preview_url = ""
    media_type: Optional[str] = None
    width = max(0, int(comment.get("gifWidth") or comment.get("mediaWidth") or 0))
    height = max(0, int(comment.get("gifHeight") or comment.get("mediaHeight") or 0))
    title = str(comment.get("gifTitle") or comment.get("mediaTitle") or "").strip() or None
    giphy_id = next(
        (
            str(comment.get(k)).strip()
            for k in ("gif_media_id", "gifMediaId", "gifId", "gif_id", "giphyId", "giphy_id")
            if isinstance(comment.get(k), str) and str(comment.get(k)).strip()
        ),
        None,
    )

    def _accept_url(raw: Any, hint: Optional[str] = None) -> None:
        nonlocal remote_url, media_type, giphy_id
        if not isinstance(raw, str):
            return
        norm = normalize_comment_media_url(raw)
        if not norm:
            return
        if not remote_url:
            remote_url = norm
            if media_type is None:
                low = norm.lower()
                if hint:
                    media_type = hint
                elif "giphy.com" in low or "tenor.com" in low or ".gif" in low:
                    media_type = "gif"
                elif "fbsbx.com" in low:
                    media_type = "sticker"
                else:
                    media_type = "image"
        if not giphy_id and "giphy.com" in norm.lower():
            giphy_id = extract_giphy_id(norm)

    def _accept_preview(raw: Any) -> None:
        nonlocal preview_url
        if not isinstance(raw, str) or preview_url:
            return
        norm = normalize_comment_media_url(raw)
        if norm:
            preview_url = norm

    for k in ("gifUrl", "gif_url", "giphyUrl", "giphy_url", "stickerUrl", "sticker_url", "mediaUrl", "media_url", "attachmentUrl", "attachment_url"):
        val = comment.get(k)
        if isinstance(val, str) and val.strip():
            hint = "sticker" if "sticker" in k.lower() else ("gif" if "gif" in k.lower() else None)
            _accept_url(val, hint)
    for k in ("gifPreviewUrl", "gif_preview_url", "mediaPreviewUrl", "media_preview_url", "thumbnailUrl", "thumbnail_url"):
        _accept_preview(comment.get(k))

    def _inspect_obj(obj: Any, hint: Optional[str] = None) -> None:
        nonlocal giphy_id, title, width, height
        if not isinstance(obj, dict):
            return
        if not giphy_id:
            for gk in ("id", "gif_media_id", "gifId"):
                if isinstance(obj.get(gk), str) and obj.get(gk).strip():
                    giphy_id = obj.get(gk).strip()
                    break
        if not title:
            for tk in ("title", "alt_text", "accessibility_caption"):
                if isinstance(obj.get(tk), str) and obj.get(tk).strip():
                    title = obj.get(tk).strip()
                    break
        images = obj.get("images")
        if isinstance(images, dict):
            for variant in ("fixed_height", "fixed_width", "downsized", "original", "downsized_medium"):
                v_obj = images.get(variant)
                if isinstance(v_obj, dict):
                    u = v_obj.get("url") or v_obj.get("webp")
                    if isinstance(u, str) and u.strip():
                        _accept_url(u, hint or "gif")
                        if width <= 0:
                            width = max(0, int(v_obj.get("width") or 0))
                        if height <= 0:
                            height = max(0, int(v_obj.get("height") or 0))
                        break
            for still in ("fixed_height_still", "fixed_width_still", "downsized_still", "original_still", "480w_still"):
                s_obj = images.get(still)
                if isinstance(s_obj, dict):
                    _accept_preview(s_obj.get("url"))
        for k in ("gifUrl", "gif_url", "giphyUrl", "giphy_url", "url", "image_url", "display_url", "sticker_url", "media_url"):
            _accept_url(obj.get(k), hint)
        for k in ("preview_url", "previewUrl", "still_url", "thumbnail_url", "thumbnailUrl"):
            _accept_preview(obj.get(k))
        iv2 = obj.get("image_versions2")
        if isinstance(iv2, dict) and isinstance(iv2.get("candidates"), list) and iv2["candidates"]:
            first = iv2["candidates"][0]
            if isinstance(first, dict):
                _accept_url(first.get("url"), hint or "image")
                if width <= 0:
                    width = max(0, int(first.get("width") or 0))
                if height <= 0:
                    height = max(0, int(first.get("height") or 0))
        if width <= 0:
            width = max(0, int(obj.get("width") or 0))
        if height <= 0:
            height = max(0, int(obj.get("height") or 0))

    _inspect_obj(comment.get("giphy_media_info") or comment.get("giphyMediaInfo"), "gif")
    _inspect_obj(comment.get("giphy_media") or comment.get("giphyMedia"), "gif")
    _inspect_obj(comment.get("gif") or comment.get("gifInfo"), "gif")
    _inspect_obj(comment.get("sticker") or comment.get("sticker_info"), "sticker")
    _inspect_obj(comment.get("media") or comment.get("comment_media") or comment.get("media_info") or comment.get("attachment"), None)

    clean_gid = extract_giphy_id(giphy_id)
    explicit_gid = (
        giphy_id.strip()
        if isinstance(giphy_id, str) and re.fullmatch(r"[A-Za-z0-9_-]{1,32}", giphy_id.strip())
        else None
    )
    effective_gid = clean_gid or explicit_gid
    if not remote_url and clean_gid:
        remote_url = f"https://media.giphy.com/media/{clean_gid}/giphy.gif"
        media_type = "gif"
    if not preview_url:
        preview_url = f"https://media.giphy.com/media/{clean_gid}/200_s.gif" if clean_gid else remote_url

    media_key = None
    if effective_gid:
        media_key = f"gif_{effective_gid}"
    elif remote_url:
        media_key = f"{media_type or 'media'}_{hashlib.sha256(remote_url.encode('utf-8')).hexdigest()[:16]}"

    return {
        "media_key": media_key,
        "media_type": (media_type or "gif") if remote_url else None,
        "media_url": remote_url or None,
        "media_preview_url": preview_url or None,
        "media_width": width,
        "media_height": height,
        "media_title": title,
    }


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
