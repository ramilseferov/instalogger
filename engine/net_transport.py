"""
InstaLogger Network Shield — Centralized Python Transport Layer.

Routes all Python HTTP sessions (`requests`, `instaloader`), CLI subprocesses
(`yt-dlp`, `gallery-dl`, `curl`), and Relay Gateway calls according to the
Network Shield environment variables injected by the Rust daemon:

  - INSTALOGGER_PROXY_MODE          : direct | tor | proxy | smart
  - INSTALOGGER_PROXY_URL           : socks5h://... | http://... | "" | __BLOCKED__
  - INSTALOGGER_PROXY_KILLSWITCH    : 1 | 0
  - INSTALOGGER_PROXY_STICKY_SESSION: 1 | 0
  - INSTALOGGER_PROXY_SCOPE_API     : 1 | 0
  - INSTALOGGER_PROXY_SCOPE_MEDIA   : 1 | 0
  - INSTALOGGER_PROXY_SCOPE_GATEWAY : 1 | 0

Guarantees:
  * Zero DNS leaks: `socks5://` is automatically upgraded to `socks5h://`
    (and `curl` receives `--socks5-hostname`).
  * Fail-closed Kill-Switch: raises `NetworkShieldBlockedError` when the Shield
    is active and no healthy route is available.
  * Local/LAN addresses (`127.0.0.1`, `localhost`, `10.*`, `192.168.*`, etc.)
    always bypass the proxy.
  * Automatic credential redaction (`://user:pass@` -> `://[REDACTED]@`).
"""
from __future__ import annotations

import ipaddress
import os
import re
import sys
import urllib.parse
from typing import Any, Dict, List, Optional


_PROXY_AUTH_RE = re.compile(
    r"(?i)((?:socks5h?|socks4a?|https?)://)([^/\s@\"']+)@"
)

_LOCAL_NO_PROXY = "127.0.0.1,localhost,::1,10.0.0.0/8,192.168.0.0/16,172.16.0.0/12"


class NetworkShieldBlockedError(RuntimeError):
    """Raised when the Network Shield Kill-Switch blocks an unprotected request."""


def redact_proxy_uri(raw: Optional[str]) -> str:
    if not raw:
        return ""
    return _PROXY_AUTH_RE.sub(r"\1[REDACTED]@", raw)


def is_local_url(url: Optional[str]) -> bool:
    if not url:
        return False
    try:
        parsed = urllib.parse.urlparse(url.strip())
        host = (parsed.hostname or "").strip().lower().strip("[]")
    except Exception:
        return False
    return is_local_host(host)


def is_local_host(host: Optional[str]) -> bool:
    if not host:
        return False
    clean = host.strip().lower().strip("[]")
    if clean in ("localhost", "127.0.0.1", "::1") or clean.endswith((".local", ".localhost")):
        return True
    try:
        ip = ipaddress.ip_address(clean)
        return ip.is_loopback or ip.is_private or ip.is_link_local
    except ValueError:
        return False


def normalize_proxy_uri(uri: str) -> str:
    """Upgrade socks5:// -> socks5h:// to enforce remote DNS resolution."""
    clean = (uri or "").strip()
    if clean.lower().startswith("socks5://"):
        return "socks5h://" + clean[len("socks5://"):]
    return clean


def _env_bool(key: str, default: bool) -> bool:
    raw = os.environ.get(key)
    if raw is None or raw.strip() == "":
        return default
    return raw.strip().lower() in ("1", "true", "yes", "on")


def _category_routed(category: str) -> bool:
    cat = (category or "instagram_api").strip().lower()
    if cat in ("direct_local", "local"):
        return False
    if cat in ("media_download", "media"):
        return _env_bool("INSTALOGGER_PROXY_SCOPE_MEDIA", False)
    if cat in ("gateway_and_updates", "gateway"):
        return _env_bool("INSTALOGGER_PROXY_SCOPE_GATEWAY", False)
    return _env_bool("INSTALOGGER_PROXY_SCOPE_API", True)


def emit_net_log(level: str, message: str, tag: str = "NetTransport") -> None:
    """Emit structured [ENGINE_LOG] to stderr so the Rust daemon streams it to DevLogs."""
    try:
        import json as _json
        payload = _json.dumps(
            {
                "level": str(level or "I").upper()[:1],
                "tag": tag,
                "message": redact_proxy_uri(str(message)),
            },
            ensure_ascii=False,
        )
        sys.stderr.write(f"[ENGINE_LOG] {payload}\n")
        sys.stderr.flush()
    except Exception:
        pass


_PYSOCKS_WARNED = False


def is_pysocks_available() -> bool:
    try:
        import socks  # type: ignore  # noqa: F401
        return True
    except Exception:
        return False


def resolve_proxy_uri(
    category: str = "instagram_api",
    is_authenticated: bool = False,
) -> Optional[str]:
    """
    Resolve the effective proxy URI for the given traffic category.

    Returns:
      - `None` when traffic should go direct.
      - Normalized proxy URI (`socks5h://...` or `http(s)://...`) when proxied.

    Raises:
      - `NetworkShieldBlockedError` when Kill-Switch blocks traffic.
    """
    mode = os.environ.get("INSTALOGGER_PROXY_MODE", "direct").strip().lower()
    if mode == "direct" or not _category_routed(category):
        return None

    # Sticky Session Protection: avoid sending logged-in Instagram sessions over rotating Tor exits
    sticky = _env_bool("INSTALOGGER_PROXY_STICKY_SESSION", True)
    if is_authenticated and sticky and mode == "tor":
        return None

    raw_url = os.environ.get("INSTALOGGER_PROXY_URL", "").strip()
    kill_switch = _env_bool("INSTALOGGER_PROXY_KILLSWITCH", True)

    if raw_url == "__BLOCKED__":
        msg = f"Network Shield Kill-Switch blocked {category} request (no healthy {mode} route)"
        emit_net_log("W", msg, tag="NetworkShield")
        raise NetworkShieldBlockedError(msg)

    if not raw_url:
        if kill_switch:
            msg = f"Network Shield Kill-Switch blocked {category} request ({mode} route not ready)"
            emit_net_log("W", msg, tag="NetworkShield")
            raise NetworkShieldBlockedError(msg)
        return None

    return normalize_proxy_uri(raw_url)


def emit_rate_limit_signal(source: str) -> None:
    """Notify the parent Rust WorkerBridge that Instagram rate-limited the active exit."""
    try:
        emit_net_log("W", f"Instagram rate-limit detected ({source}) — signaling Shield rotation", tag="NetworkShield")
        sys.stderr.write(f"[SHIELD_RATE_LIMIT] {source}\n")
        sys.stderr.flush()
    except Exception:
        pass


def _make_rate_limit_hook(source: str):
    def _hook(resp: Any, *args, **kwargs):
        try:
            if resp.status_code == 429:
                emit_rate_limit_signal(f"{source}:http_429")
            elif resp.status_code in (400, 401, 403):
                ct = (resp.headers.get("content-type") or "").lower()
                if "json" in ct or "text" in ct:
                    snippet = (resp.text or "")[:512].lower()
                    if "is_from_rle" in snippet or "please wait a few minutes" in snippet:
                        emit_rate_limit_signal(f"{source}:ig_rle")
        except Exception:
            pass
        return resp

    setattr(_hook, "_instalogger_shield_hook", True)
    return _hook


def apply_shield_to_session(
    session: Any,
    category: str = "instagram_api",
    is_authenticated: bool = False,
    source_tag: str = "python",
) -> Any:
    """Configure an existing `requests.Session` to obey Network Shield routing & Kill-Switch."""
    global _PYSOCKS_WARNED
    # Disable ambient OS env proxies so InstaLogger remains strictly app-scoped
    session.trust_env = False
    proxy_uri = resolve_proxy_uri(category=category, is_authenticated=is_authenticated)
    if proxy_uri:
        if proxy_uri.lower().startswith("socks") and not is_pysocks_available() and not _PYSOCKS_WARNED:
            _PYSOCKS_WARNED = True
            emit_net_log(
                "W",
                "Python `PySocks` package not installed (`pip install pysocks`) — SOCKS5/Tor requests will use native curl HTTP/2 fallback",
                tag="NetTransport",
            )
        session.proxies = {
            "http": proxy_uri,
            "https": proxy_uri,
            "no_proxy": _LOCAL_NO_PROXY,
        }
    else:
        session.proxies = {}

    new_hook = _make_rate_limit_hook(source_tag)
    hooks = session.hooks.get("response")
    if isinstance(hooks, list):
        kept = [h for h in hooks if not getattr(h, "_instalogger_shield_hook", False)]
        kept.append(new_hook)
        session.hooks["response"] = kept
    else:
        session.hooks["response"] = [new_hook]
    return session


def build_requests_session(
    category: str = "instagram_api",
    is_authenticated: bool = False,
    source_tag: str = "python",
) -> Any:
    """Create a new `requests.Session` configured with Network Shield routing."""
    import requests  # lazy import so non-requests environments can import net_transport safely

    session = requests.Session()
    return apply_shield_to_session(
        session,
        category=category,
        is_authenticated=is_authenticated,
        source_tag=source_tag,
    )


def get_cli_proxy_args(
    tool: str,
    category: str = "media_download",
    is_authenticated: bool = False,
) -> List[str]:
    """
    Build CLI proxy arguments for `yt-dlp`, `gallery-dl`, or `curl`.
    Enforces remote DNS (`socks5h://` / `--socks5-hostname`) and Kill-Switch.
    """
    proxy_uri = resolve_proxy_uri(category=category, is_authenticated=is_authenticated)
    if not proxy_uri:
        return []

    t = (tool or "").strip().lower()
    if t == "curl":
        if proxy_uri.lower().startswith("socks5h://"):
            parsed = urllib.parse.urlparse(proxy_uri)
            host_port = f"{parsed.hostname}:{parsed.port or 1080}"
            args = ["--socks5-hostname", host_port]
            if parsed.username:
                cred = f"{parsed.username}:{parsed.password or ''}"
                args.extend(["--proxy-user", cred])
            return args
        return ["--proxy", proxy_uri]

    # yt-dlp and gallery-dl both support `--proxy socks5h://...` and `--proxy http://...`
    return ["--proxy", proxy_uri]
