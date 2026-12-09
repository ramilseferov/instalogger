"""
InstaLogger Post & Reel Comments Extractor, Tree Query Engine, and Multi-Format Exporter.

Supports:
- Sessionless & Authenticated multi-tier extraction:
  Tier 1: REST v1 comments + child_comments (authenticated OR guest cookies)
  Tier 2: Public Polaris GraphQL POST (/graphql/query with X-FB-LSD + doc_id)
  Tier 3: Paginated Public GraphQL GET (query_hash + child replies pagination)
  Tier 4: Public JSON (/p/<code>/?__a=1&__d=dis) & Embed Captioned (/p/<code>/embed/captioned/)
  Tier 5: Desktop SSR HTML Relay JSON parser
- Full GIF / Sticker / Media attachment metadata extraction with canonical dedup keys
- Structured tree model keyed by comment_id with explicit collection_status ("complete" | "partial")
- Tree-aware search, sorting, filtering, and export to JSON, CSV, TXT, and Markdown
"""

from __future__ import annotations

import asyncio
import csv
import hashlib
import io
import json
import os
import re
import sys
import time
from dataclasses import dataclass, field
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple
from urllib.parse import urlsplit, urlunsplit

try:
    from engine.relay_gateway import get_relay_gateway
except ImportError:
    from relay_gateway import get_relay_gateway

def emit_engine_log(level: str, tag: str, message: str) -> None:
    try:
        payload = json.dumps(
            {"level": str(level or "I").upper()[:1], "tag": str(tag or "CommentsPy"), "message": str(message)},
            ensure_ascii=False,
        )
        sys.stderr.write(f"[ENGINE_LOG] {payload}\n")
        sys.stderr.flush()
    except Exception:
        pass

IG_SHORTCODE_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
DESKTOP_CHROME_UA = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
)


def shortcode_to_media_id(shortcode: str) -> Optional[str]:
    clean = shortcode.strip().split("/")[0].split("?")[0]
    if not clean:
        return None
    base = clean[:11] if 11 < len(clean) <= 28 else clean
    media_id = 0
    for ch in base:
        idx = IG_SHORTCODE_ALPHABET.find(ch)
        if idx < 0:
            return None
        media_id = (media_id * 64) + idx
    return str(media_id) if media_id > 0 else None


def normalize_media_url_for_dedup(url: str) -> str:
    """Strip volatile CDN query params so rotating tokens resolve to the exact same cache key."""
    clean = (url or "").strip()
    if not clean:
        return ""
    try:
        parts = urlsplit(clean)
        host = (parts.netloc or "").lower()
        path = parts.path or ""
        # Canonicalize Giphy media URLs by Giphy ID
        m = re.search(r"/media/(?:[^/]+/)?([A-Za-z0-9_-]{6,32})/", path)
        if "giphy.com" in host and m:
            return f"giphy:{m.group(1)}"
        return urlunsplit((parts.scheme.lower() or "https", host, path, "", ""))
    except Exception:
        return clean.split("?")[0].split("#")[0]


def compute_media_dedup_key(gif_id: Optional[str], media_url: Optional[str]) -> Optional[str]:
    clean_gid = re.sub(r"[^A-Za-z0-9_-]", "", (gif_id or "").strip())
    if clean_gid:
        return f"giphy_{clean_gid}"
    norm = normalize_media_url_for_dedup(media_url or "")
    if not norm:
        return None
    if norm.startswith("giphy:"):
        return f"giphy_{norm.split(':', 1)[1]}"
    digest = hashlib.sha256(norm.encode("utf-8")).hexdigest()[:24]
    return f"url_{digest}"


def extract_comment_media_metadata(node: Dict[str, Any]) -> Dict[str, Any]:
    """Extract canonical GIF / sticker / media attachment metadata from an IG comment node."""
    if not isinstance(node, dict):
        return {}

    gif_id = str(node.get("gif_media_id") or "").strip()
    giphy = node.get("giphy_media_info")
    if not isinstance(giphy, dict):
        giphy = node.get("giphy_media") if isinstance(node.get("giphy_media"), dict) else None

    media_url = ""
    preview_url = ""
    media_type = ""
    media_title = ""
    width = 0
    height = 0

    if isinstance(giphy, dict):
        media_type = "gif"
        gif_id = str(giphy.get("id") or gif_id or "").strip()
        media_title = str(giphy.get("title") or giphy.get("username") or "").strip()
        images = giphy.get("images") if isinstance(giphy.get("images"), dict) else {}

        # Prefer animated fixed_height / fixed_width / original
        for key in ("fixed_height", "fixed_width", "downsized_medium", "downsized", "original", "preview_gif"):
            variant = images.get(key)
            if isinstance(variant, dict):
                cand = str(variant.get("url") or variant.get("webp") or "").strip()
                if cand.startswith("http"):
                    media_url = cand
                    try:
                        width = int(variant.get("width") or 0)
                        height = int(variant.get("height") or 0)
                    except Exception:
                        pass
                    break
        # Static preview thumbnail
        for key in ("fixed_height_still", "fixed_width_still", "original_still", "480w_still"):
            variant = images.get(key)
            if isinstance(variant, dict):
                cand = str(variant.get("url") or "").strip()
                if cand.startswith("http"):
                    preview_url = cand
                    break

        if not media_url:
            direct = str(giphy.get("url") or giphy.get("gif_url") or "").strip()
            if direct.startswith("http") and ("giphy" in direct or direct.endswith((".gif", ".webp"))):
                media_url = direct

    if gif_id and not media_url:
        media_type = "gif"
        media_url = f"https://media.giphy.com/media/{gif_id}/giphy.gif"
    if gif_id and not preview_url:
        preview_url = f"https://media.giphy.com/media/{gif_id}/200_s.gif"

    # Generic image/sticker attachment fallback (comment_media / media_info / sticker)
    if not media_url:
        for field_name in ("comment_media", "media_info", "sticker", "attachment"):
            att = node.get(field_name)
            if not isinstance(att, dict):
                continue
            cand = str(att.get("url") or att.get("image_url") or att.get("display_url") or "").strip()
            if not cand:
                cands = (att.get("image_versions2") or {}).get("candidates") or []
                if isinstance(cands, list) and cands and isinstance(cands[0], dict):
                    cand = str(cands[0].get("url") or "").strip()
                    try:
                        width = int(cands[0].get("width") or 0)
                        height = int(cands[0].get("height") or 0)
                    except Exception:
                        pass
            if cand.startswith("http"):
                media_url = cand
                preview_url = preview_url or cand
                media_type = "gif" if ".gif" in cand.lower() else ("sticker" if field_name == "sticker" else "image")
                media_title = media_title or str(att.get("title") or att.get("accessibility_caption") or "").strip()
                break

    if not media_url:
        return {}

    dedup_key = compute_media_dedup_key(gif_id, media_url)
    return {
        "media_key": dedup_key,
        "media_type": media_type or "gif",
        "media_url": media_url,
        "media_preview_url": preview_url or media_url,
        "media_width": max(0, width),
        "media_height": max(0, height),
        "media_title": media_title[:160] if media_title else None,
    }


@dataclass
class CommentRecord:
    comment_id: str
    shortcode: str
    media_id: str = ""
    parent_comment_id: Optional[str] = None
    author_username: str = "instagram_user"
    author_id: str = ""
    author_full_name: str = ""
    is_verified: bool = False
    text: str = ""
    created_at: str = ""
    like_count: int = 0
    reply_count: int = 0
    collection_status: str = "complete"
    media_key: Optional[str] = None
    media_type: Optional[str] = None
    media_url: Optional[str] = None
    media_preview_url: Optional[str] = None
    media_width: int = 0
    media_height: int = 0
    media_title: Optional[str] = None


@dataclass
class CommentThread:
    comment: CommentRecord
    replies: List[CommentRecord] = field(default_factory=list)


def _iso_from_ts(ts: Any) -> str:
    if isinstance(ts, str) and ts:
        return ts
    if isinstance(ts, datetime):
        dt = ts if ts.tzinfo else ts.replace(tzinfo=timezone.utc)
        return dt.astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    try:
        val = float(ts)
        if val > 10_000_000_000:
            val /= 1000.0
        return datetime.fromtimestamp(val, tz=timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    except Exception:
        return datetime.now(tz=timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def build_comment_tree(records: List[CommentRecord]) -> List[CommentThread]:
    by_id: Dict[str, CommentRecord] = {r.comment_id: r for r in records if r.comment_id}
    children_map: Dict[str, List[CommentRecord]] = {}
    roots: List[CommentRecord] = []

    for rec in by_id.values():
        pid = rec.parent_comment_id
        if pid and pid != rec.comment_id and pid in by_id:
            children_map.setdefault(pid, []).append(rec)
        else:
            roots.append(rec)

    threads: List[CommentThread] = []
    for root in roots:
        collected: List[CommentRecord] = []
        queue = [root.comment_id]
        visited = {root.comment_id}
        while queue:
            cur = queue.pop(0)
            for child in children_map.get(cur, []):
                if child.comment_id not in visited:
                    visited.add(child.comment_id)
                    collected.append(child)
                    queue.append(child.comment_id)
        collected.sort(key=lambda r: r.created_at)
        threads.append(CommentThread(comment=root, replies=collected))
    return threads


def query_comment_tree(
    records: List[CommentRecord],
    *,
    search: str = "",
    sort_by: str = "most_liked",
    author: Optional[str] = None,
    min_likes: int = 0,
    with_replies_only: bool = False,
    verified_only: bool = False,
) -> List[CommentThread]:
    q = search.strip().lower()
    author_q = (author or "").strip().lstrip("@").lower()
    raw_tree = build_comment_tree(records)

    def matches(rec: CommentRecord) -> bool:
        if min_likes > 0 and rec.like_count < min_likes:
            return False
        if verified_only and not rec.is_verified:
            return False
        if author_q and rec.author_username.lower() != author_q:
            return False
        if q:
            clean_q = q.lstrip("@")
            haystack = f"{rec.text} {rec.author_username} {rec.author_full_name} {rec.comment_id} {rec.media_title or ''}".lower()
            if q not in haystack and clean_q not in rec.author_username.lower():
                return False
        return True

    has_constraint = bool(q or author_q or min_likes > 0 or verified_only)
    filtered: List[CommentThread] = []

    for node in raw_tree:
        if with_replies_only and not node.replies and node.comment.reply_count <= 0:
            continue
        parent_hit = matches(node.comment)
        reply_hits = [r for r in node.replies if matches(r)]
        if has_constraint and not parent_hit and not reply_hits:
            continue
        kept_replies = (
            node.replies
            if (not has_constraint or (parent_hit and not author_q and min_likes == 0 and not verified_only))
            else reply_hits
        )
        filtered.append(CommentThread(comment=node.comment, replies=kept_replies))

    if sort_by == "newest":
        filtered.sort(key=lambda t: t.comment.created_at, reverse=True)
    elif sort_by == "oldest":
        filtered.sort(key=lambda t: t.comment.created_at)
    elif sort_by == "most_replies":
        filtered.sort(key=lambda t: (max(t.comment.reply_count, len(t.replies)), t.comment.like_count), reverse=True)
    elif sort_by == "author_az":
        filtered.sort(key=lambda t: t.comment.author_username.lower())
    else:
        filtered.sort(key=lambda t: (t.comment.like_count, t.comment.created_at), reverse=True)
    return filtered


def _comment_media_dict(rec: CommentRecord) -> Optional[Dict[str, Any]]:
    if not rec.media_url and not rec.media_key:
        return None
    return {
        "media_key": rec.media_key,
        "media_type": rec.media_type or "gif",
        "media_url": rec.media_url,
        "media_preview_url": rec.media_preview_url,
        "media_width": rec.media_width,
        "media_height": rec.media_height,
        "media_title": rec.media_title,
    }


def export_comments(
    threads: List[CommentThread],
    *,
    shortcode: str,
    target_username: str = "",
    fmt: str = "json",
    collection_status: str = "complete",
) -> str:
    fmt = fmt.lower().strip()
    media_id = shortcode_to_media_id(shortcode) or ""
    total_replies = sum(len(t.replies) for t in threads)
    total_count = len(threads) + total_replies

    if fmt == "json":
        payload = {
            "media_id": media_id,
            "shortcode": shortcode,
            "target_username": target_username,
            "exported_at": _iso_from_ts(datetime.now(tz=timezone.utc)),
            "collection_status": collection_status,
            "stats": {
                "total_comments": total_count,
                "top_level_comments": len(threads),
                "replies": total_replies,
            },
            "comments": [
                {
                    "media_id": t.comment.media_id or media_id,
                    "shortcode": t.comment.shortcode,
                    "comment_id": t.comment.comment_id,
                    "parent_comment_id": t.comment.parent_comment_id,
                    "author_username": t.comment.author_username,
                    "author_id": t.comment.author_id,
                    "is_verified": t.comment.is_verified,
                    "text": t.comment.text,
                    "created_at": t.comment.created_at,
                    "like_count": t.comment.like_count,
                    "reply_count": max(t.comment.reply_count, len(t.replies)),
                    "collection_status": t.comment.collection_status,
                    "media_attachment": _comment_media_dict(t.comment),
                    "replies": [
                        {
                            "comment_id": r.comment_id,
                            "parent_comment_id": r.parent_comment_id or t.comment.comment_id,
                            "author_username": r.author_username,
                            "author_id": r.author_id,
                            "text": r.text,
                            "created_at": r.created_at,
                            "like_count": r.like_count,
                            "media_attachment": _comment_media_dict(r),
                        }
                        for r in t.replies
                    ],
                }
                for t in threads
            ],
        }
        return json.dumps(payload, ensure_ascii=False, indent=2)

    if fmt == "csv":
        buf = io.StringIO()
        writer = csv.writer(buf)
        writer.writerow([
            "comment_id", "parent_comment_id", "depth", "author_username",
            "author_id", "is_verified", "created_at", "like_count",
            "reply_count", "collection_status", "media_key", "media_type", "media_url", "text",
        ])
        for t in threads:
            c = t.comment
            writer.writerow([
                c.comment_id, c.parent_comment_id or "", 0, c.author_username,
                c.author_id, c.is_verified, c.created_at, c.like_count,
                max(c.reply_count, len(t.replies)), c.collection_status,
                c.media_key or "", c.media_type or "", c.media_url or "", c.text,
            ])
            for r in t.replies:
                writer.writerow([
                    r.comment_id, r.parent_comment_id or c.comment_id, 1, r.author_username,
                    r.author_id, r.is_verified, r.created_at, r.like_count,
                    0, r.collection_status,
                    r.media_key or "", r.media_type or "", r.media_url or "", r.text,
                ])
        return "\ufeff" + buf.getvalue()

    if fmt == "md" or fmt == "markdown":
        lines = [
            f"# Instagram Comments — @{target_username or 'unknown'} (`{shortcode}`)",
            "",
            f"- **Total:** {total_count} (Top-level: {len(threads)}, Replies: {total_replies})",
            f"- **Status:** `{collection_status}`",
            "",
            "---",
            "",
        ]
        for t in threads:
            c = t.comment
            lines.append(f"### @{c.author_username}")
            lines.append(f"*{c.created_at} · {c.like_count} likes · ID `{c.comment_id}`*")
            lines.append("")
            if c.text:
                lines.append(c.text)
            if c.media_url:
                lines.append(f"![{c.media_type or 'gif'}]({c.media_url})")
            lines.append("")
            for r in t.replies:
                lines.append(f"> **@{r.author_username}** · *{r.created_at} · {r.like_count} likes*")
                for part in (r.text.splitlines() if r.text else []):
                    lines.append(f"> {part}")
                if r.media_url:
                    lines.append(f"> [{(r.media_type or 'GIF').upper()}]({r.media_url})")
                lines.append("")
            lines.append("---")
            lines.append("")
        return "\n".join(lines)

    # Default: TXT tree view
    lines = [
        f"InstaLogger Comments — @{target_username or 'unknown'} ({shortcode})",
        f"Summary: total={total_count}, top_level={len(threads)}, replies={total_replies}, status={collection_status}",
        "=" * 64,
        "",
    ]
    for t in threads:
        c = t.comment
        lines.append(f"@{c.author_username} | {c.created_at} | likes: {c.like_count}")
        if c.text:
            lines.append(f"  {c.text}")
        if c.media_url:
            lines.append(f"  [{(c.media_type or 'GIF').upper()}] {c.media_url}")
        for idx, r in enumerate(t.replies):
            branch = "└─" if idx == len(t.replies) - 1 else "├─"
            pad = "     " if idx == len(t.replies) - 1 else "  │  "
            lines.append(f"  {branch} @{r.author_username} ({r.created_at}, likes: {r.like_count})")
            if r.text:
                lines.append(f"{pad}{r.text}")
            if r.media_url:
                lines.append(f"{pad}[{(r.media_type or 'GIF').upper()}] {r.media_url}")
        lines.append("")
    return "\n".join(lines)


async def fetch_comments_via_aiograpi(
    shortcode: str,
    *,
    amount: int = 200,
    session_file: Optional[str] = None,
) -> Dict[str, Any]:
    """
    Uses subzeroid/aiograpi if installed in the environment:
    - Authenticated session -> media_comments()
    - Public/unauthenticated -> media_comments_public_gql()
    """
    try:
        from aiograpi import Client  # type: ignore
    except ImportError as exc:
        return {"ok": False, "error": f"aiograpi not installed: {exc}", "comments": [], "collection_status": "partial"}

    client = Client()
    has_session = False
    if session_file and os.path.exists(session_file):
        client.load_settings(Path(session_file))
        has_session = True

    media_id = shortcode_to_media_id(shortcode) or ""
    raw_items = []
    status = "complete"
    try:
        if has_session and media_id:
            raw_items = await client.media_comments(media_id, amount=amount)
        else:
            raw_items = await client.media_comments_public_gql(shortcode, amount=amount)
            status = "partial"
    except Exception as exc:
        return {"ok": False, "error": str(exc), "comments": [], "collection_status": "partial"}

    records: List[CommentRecord] = []
    for item in raw_items or []:
        user = getattr(item, "user", None)
        records.append(
            CommentRecord(
                comment_id=str(getattr(item, "pk", "")),
                shortcode=shortcode,
                media_id=media_id,
                parent_comment_id=None,
                author_username=str(getattr(user, "username", "instagram_user") if user else "instagram_user"),
                author_id=str(getattr(user, "pk", "") if user else ""),
                author_full_name=str(getattr(user, "full_name", "") if user else ""),
                is_verified=bool(getattr(user, "is_verified", False) if user else False),
                text=str(getattr(item, "text", "")),
                created_at=_iso_from_ts(getattr(item, "created_at_utc", None)),
                like_count=int(getattr(item, "like_count", 0) or 0),
                reply_count=int(getattr(item, "child_comment_count", 0) or 0),
                collection_status=status,
            )
        )
    return {"ok": True, "comments": records, "collection_status": status}


def _extract_lsd_from_html(html: str) -> Optional[str]:
    if not html:
        return None
    m_lsd = (
        re.search(r'"LSD"\s*,\s*\[\]\s*,\s*\{"token"\s*:\s*"([^"]+)"', html)
        or re.search(r'"lsd"\s*:\s*"([^"]+)"', html)
        or re.search(r'name="lsd"\s+value="([^"]+)"', html)
    )
    return m_lsd.group(1).strip() if m_lsd and m_lsd.group(1).strip() else None


def _extract_polaris_doc_ids_from_html(html: str) -> List[str]:
    if not html:
        return []
    found: List[str] = []
    patterns = [
        r'"(?:PolarisPostCommentsQuery|PolarisPostRootQuery|PolarisPostActionLoadPostQueryQuery|PolarisMediaCommentsQuery)[^"]*"[^\d]{0,120}"(?:queryID|id|doc_id)"\s*:\s*"(\d{14,20})"',
        r'"(?:queryID|doc_id)"\s*:\s*"(\d{14,20})"[^\}]{0,120}"(?:PolarisPostComments|PolarisPostRoot|PolarisMediaComments)',
    ]
    for pat in patterns:
        for m in re.finditer(pat, html):
            val = m.group(1).strip()
            if val and val not in found:
                found.append(val)
    return found


def _guest_doc_headers(referer: Optional[str] = None) -> Dict[str, str]:
    hdrs = {
        "User-Agent": DESKTOP_CHROME_UA,
        "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8",
        "Accept-Language": "en-US,en;q=0.9",
        "Sec-Ch-Ua": '"Google Chrome";v="131", "Chromium";v="131", "Not_A Brand";v="24"',
        "Sec-Ch-Ua-Mobile": "?0",
        "Sec-Ch-Ua-Platform": '"Windows"',
        "Sec-Fetch-Dest": "document",
        "Sec-Fetch-Mode": "navigate",
        "Sec-Fetch-Site": "same-origin" if referer else "none",
        "Sec-Fetch-User": "?1",
        "Upgrade-Insecure-Requests": "1",
    }
    if referer:
        hdrs["Referer"] = referer
    return hdrs


def _curl_http2_request(
    url: str,
    *,
    method: str = "GET",
    headers: Optional[Dict[str, str]] = None,
    form_data: Optional[Dict[str, str]] = None,
    cookies: Optional[Dict[str, str]] = None,
    timeout: int = 16,
) -> Tuple[int, str, Dict[str, str]]:
    """Native curl HTTP/2 request helper (bypasses Python requests TLS JA3 login walls)."""
    import shutil as _shutil
    import subprocess as _subprocess
    import tempfile as _tempfile
    import urllib.parse as _urlparse

    if not _shutil.which("curl"):
        return (0, "", {})

    cookie_jar = None
    try:
        try:
            from net_transport import get_cli_proxy_args
        except ImportError:
            from engine.net_transport import get_cli_proxy_args  # type: ignore
        px_args = get_cli_proxy_args("curl", category="instagram_api", is_authenticated=False)
        fd, cookie_jar = _tempfile.mkstemp(prefix="ig_cg_", suffix=".txt")
        os.close(fd)

        cmd: List[str] = [
            "curl",
            "-sS",
            "--http2",
            "--compressed",
            "--max-time",
            str(timeout),
            "-c",
            cookie_jar,
            "-w",
            "\n__HTTP_CODE__:%{http_code}",
            *px_args,
        ]
        if method.upper() == "POST":
            cmd.extend(["-X", "POST"])
        req_headers = dict(headers or {})
        if cookies and cookies.get("csrftoken") and "X-CSRFToken" not in req_headers:
            req_headers["X-CSRFToken"] = str(cookies["csrftoken"])
        for k, v in req_headers.items():
            if v is not None:
                cmd.extend(["-H", f"{k}: {v}"])
        if cookies:
            cookie_hdr = "; ".join(f"{k}={v}" for k, v in cookies.items() if v)
            if cookie_hdr:
                cmd.extend(["-H", f"Cookie: {cookie_hdr}"])
        if form_data:
            encoded = _urlparse.urlencode(form_data)
            cmd.extend(["--data-raw", encoded])
        cmd.append(url)

        proc = _subprocess.run(cmd, capture_output=True, text=True, timeout=timeout + 4)
        out = proc.stdout or ""
        status_code = 0
        marker = "\n__HTTP_CODE__:"
        if marker in out:
            body, code_str = out.rsplit(marker, 1)
            try:
                status_code = int(code_str.strip())
            except Exception:
                status_code = 0
        else:
            body = out

        jar_cookies: Dict[str, str] = {}
        if cookie_jar and os.path.exists(cookie_jar):
            try:
                with open(cookie_jar, "r", encoding="utf-8", errors="ignore") as cf:
                    for line in cf:
                        if not line or line.startswith("#"):
                            continue
                        parts = line.rstrip("\r\n").split("\t")
                        if len(parts) >= 7:
                            jar_cookies[parts[5]] = parts[6]
            except Exception:
                pass
        return (status_code, body, jar_cookies)
    except Exception:
        return (0, "", {})
    finally:
        if cookie_jar and os.path.exists(cookie_jar):
            try:
                os.remove(cookie_jar)
            except OSError:
                pass


def _bootstrap_guest_session(
    session: Any,
    shortcode: Optional[str] = None,
) -> Tuple[Optional[str], List[str]]:
    """Fetch anonymous Instagram guest cookies (csrftoken, mid, ig_did) + dynamic X-FB-LSD & Polaris doc_ids."""
    lsd_token: Optional[str] = None
    doc_ids: List[str] = []
    seed_urls: List[str] = []
    if shortcode:
        seed_urls.append(f"https://www.instagram.com/p/{shortcode}/")
    seed_urls.extend(["https://www.instagram.com/", "https://www.instagram.com/explore/"])

    def _harvest_from_html(html: str, extra_cookies: Optional[Dict[str, str]] = None) -> None:
        nonlocal lsd_token
        for ck, cv in (extra_cookies or {}).items():
            if cv and not session.cookies.get(ck):
                session.cookies.set(ck, str(cv), domain=".instagram.com")

        csrf = session.cookies.get("csrftoken")
        if not csrf:
            m_csrf = re.search(r'"csrf_token"\s*:\s*"([^"]+)"', html)
            if m_csrf:
                csrf = m_csrf.group(1)
                session.cookies.set("csrftoken", csrf, domain=".instagram.com")
        if csrf:
            session.headers["X-CSRFToken"] = str(csrf)

        if not session.cookies.get("ig_did"):
            m_did = re.search(r'"device_id"\s*:\s*"([^"]+)"', html)
            if m_did:
                session.cookies.set("ig_did", m_did.group(1), domain=".instagram.com")

        if not session.cookies.get("mid"):
            m_mid = re.search(r'"mid"\s*:\s*"([^"]+)"', html)
            if m_mid:
                session.cookies.set("mid", m_mid.group(1), domain=".instagram.com")

        found_lsd = _extract_lsd_from_html(html)
        if found_lsd:
            lsd_token = found_lsd
            session.headers["X-FB-LSD"] = lsd_token

        for did in _extract_polaris_doc_ids_from_html(html):
            if did not in doc_ids:
                doc_ids.append(did)

    # First try native curl HTTP/2 on the post page (avoids JA3 login-wall redirects on Termux/Linux)
    for seed_url in seed_urls[:2]:
        code, html, jar_cookies = _curl_http2_request(
            seed_url,
            method="GET",
            headers=_guest_doc_headers(),
            timeout=14,
        )
        if code == 200 and html:
            _harvest_from_html(html, jar_cookies)
            if session.cookies.get("csrftoken") and lsd_token:
                break

    if not (session.cookies.get("csrftoken") and lsd_token):
        for seed_url in seed_urls:
            try:
                resp = session.get(seed_url, headers=_guest_doc_headers(), timeout=15)
                html = resp.text or ""
                _harvest_from_html(html)
                if session.cookies.get("csrftoken") and lsd_token:
                    break
            except Exception as exc:
                emit_engine_log("W", "CommentsPy", f"Guest bootstrap failed on {seed_url}: {exc}")

    emit_engine_log(
        "I",
        "CommentsPy",
        f"Guest bootstrap done: cookies={list(session.cookies.keys())}, has_lsd={bool(lsd_token)}, doc_ids={len(doc_ids)}",
    )
    return lsd_token, doc_ids


def _parse_comment_dict(
    node: Dict[str, Any],
    *,
    shortcode: str,
    media_id: str,
    fallback_parent_id: Optional[str] = None,
    collection_status: str = "complete",
) -> Optional[CommentRecord]:
    if not isinstance(node, dict):
        return None
    cid = str(node.get("pk") or node.get("id") or "").strip()
    if not cid:
        return None
    text = str(node.get("text") or "").strip()
    u = node.get("user") or node.get("owner") or {}
    if not isinstance(u, dict):
        u = {}
    username = str(u.get("username") or "").strip()
    media_meta = extract_comment_media_metadata(node)
    if not text and not username and not media_meta:
        return None

    parent_id = str(node.get("parent_comment_id") or "").strip() or fallback_parent_id
    likes = node.get("comment_like_count")
    if likes is None and isinstance(node.get("edge_liked_by"), dict):
        likes = node["edge_liked_by"].get("count")
    replies = node.get("child_comment_count")
    if replies is None and isinstance(node.get("edge_threaded_comments"), dict):
        replies = node["edge_threaded_comments"].get("count")

    return CommentRecord(
        comment_id=cid,
        shortcode=shortcode,
        media_id=media_id,
        parent_comment_id=parent_id,
        author_username=username or "instagram_user",
        author_id=str(u.get("pk") or u.get("id") or ""),
        author_full_name=str(u.get("full_name") or ""),
        is_verified=bool(u.get("is_verified", False)),
        text=text,
        created_at=_iso_from_ts(node.get("created_at_utc") or node.get("created_at")),
        like_count=int(likes or 0),
        reply_count=int(replies or 0),
        collection_status=collection_status,
        media_key=media_meta.get("media_key"),
        media_type=media_meta.get("media_type"),
        media_url=media_meta.get("media_url"),
        media_preview_url=media_meta.get("media_preview_url"),
        media_width=int(media_meta.get("media_width") or 0),
        media_height=int(media_meta.get("media_height") or 0),
        media_title=media_meta.get("media_title"),
    )


def _walk_and_collect_comments(
    obj: Any,
    *,
    shortcode: str,
    media_id: str,
    records: List[CommentRecord],
    seen_ids: set,
    max_comments: int,
    collection_status: str = "complete",
    fallback_parent_id: Optional[str] = None,
) -> None:
    if len(records) >= max_comments:
        return
    if isinstance(obj, list):
        for item in obj:
            _walk_and_collect_comments(
                item,
                shortcode=shortcode,
                media_id=media_id,
                records=records,
                seen_ids=seen_ids,
                max_comments=max_comments,
                collection_status=collection_status,
                fallback_parent_id=fallback_parent_id,
            )
        return
    if not isinstance(obj, dict):
        return

    def add_node(node: Dict[str, Any], parent_id: Optional[str]) -> None:
        if len(records) >= max_comments:
            return
        rec = _parse_comment_dict(
            node,
            shortcode=shortcode,
            media_id=media_id,
            fallback_parent_id=parent_id,
            collection_status=collection_status,
        )
        if rec and rec.comment_id not in seen_ids:
            seen_ids.add(rec.comment_id)
            records.append(rec)
        # Inline child replies
        for child_key in ("preview_child_comments", "child_comments"):
            children = node.get(child_key)
            if isinstance(children, list):
                for ch in children:
                    if isinstance(ch, dict):
                        add_node(ch, rec.comment_id if rec else parent_id)
        threaded = node.get("edge_threaded_comments")
        if isinstance(threaded, dict) and isinstance(threaded.get("edges"), list):
            for edge in threaded["edges"]:
                cnode = edge.get("node") if isinstance(edge, dict) else None
                if isinstance(cnode, dict):
                    add_node(cnode, rec.comment_id if rec else parent_id)

    for list_key in ("comments", "preview_comments", "child_comments"):
        arr = obj.get(list_key)
        if isinstance(arr, list):
            for item in arr:
                if isinstance(item, dict):
                    add_node(item, fallback_parent_id)

    for conn_key in (
        "xdt_api__v1__media__media_id__comments__connection",
        "xdt_api__v1__media__media_id__comments__parent_comment_id__child_comments__connection",
        "edge_media_to_parent_comment",
        "edge_media_to_comment",
        "edge_media_preview_comment",
    ):
        conn = obj.get(conn_key)
        if isinstance(conn, dict) and isinstance(conn.get("edges"), list):
            for edge in conn["edges"]:
                cnode = edge.get("node") if isinstance(edge, dict) else None
                if isinstance(cnode, dict):
                    add_node(cnode, fallback_parent_id)

    for v in obj.values():
        if isinstance(v, (dict, list)):
            _walk_and_collect_comments(
                v,
                shortcode=shortcode,
                media_id=media_id,
                records=records,
                seen_ids=seen_ids,
                max_comments=max_comments,
                collection_status=collection_status,
                fallback_parent_id=fallback_parent_id,
            )


def _is_graphql_rate_limited(status_code: int, body_text: str) -> bool:
    if status_code == 429:
        return True
    low = (body_text or "").lower()
    if '"code":1675004' in low or '"code": 1675004' in low or "rate limit exceeded" in low:
        return True
    if status_code == 401 and ("please wait a few minutes" in low or '"require_login":true' in low):
        return True
    return False


def _extract_comments_page_info(obj: Any) -> Tuple[bool, Optional[str]]:
    primary_keys = (
        "xdt_api__v1__media__media_id__comments__connection",
        "edge_media_to_parent_comment",
        "edge_media_to_comment",
    )

    def _inspect_conn(conn: Dict[str, Any]) -> Tuple[bool, Optional[str]]:
        pi = conn.get("page_info") or conn.get("pageInfo")
        has_next = False
        end_cursor: Optional[str] = None
        if isinstance(pi, dict):
            has_next = bool(pi.get("has_next_page") or pi.get("hasNextPage"))
            raw_c = pi.get("end_cursor") or pi.get("endCursor")
            if isinstance(raw_c, str) and raw_c.strip():
                end_cursor = raw_c.strip()
        if not has_next:
            has_next = bool(conn.get("has_more_comments") or conn.get("has_more_headload_comments"))
        if not end_cursor:
            raw_c = conn.get("next_min_id") or conn.get("next_max_id")
            if isinstance(raw_c, str) and raw_c.strip():
                end_cursor = raw_c.strip()
        return (bool(has_next and end_cursor), end_cursor if has_next else None)

    def _walk(node: Any) -> Tuple[bool, Optional[str]]:
        if isinstance(node, dict):
            for k in primary_keys:
                sub = node.get(k)
                if isinstance(sub, dict):
                    hn, cur = _inspect_conn(sub)
                    if hn and cur:
                        return True, cur
            for k, v in node.items():
                if isinstance(v, dict) and "comment" in k.lower() and "child" not in k.lower() and "threaded" not in k.lower():
                    hn, cur = _inspect_conn(v)
                    if hn and cur:
                        return True, cur
            for v in node.values():
                hn, cur = _walk(v)
                if hn and cur:
                    return True, cur
        elif isinstance(node, list):
            for item in node:
                hn, cur = _walk(item)
                if hn and cur:
                    return True, cur
        return False, None

    return _walk(obj)


def _run_polaris_graphql_tier(
    session: Any,
    *,
    clean_code: str,
    media_id: str,
    lsd_token: str,
    extra_doc_ids: List[str],
    records: List[CommentRecord],
    seen_ids: set,
    max_comments: int,
    has_session: bool,
    diagnostics: List[str],
    label: str = "T2_gql_post",
) -> Tuple[bool, bool, bool]:
    try:
        from doc_id_registry import get_doc_ids
    except ImportError:
        from engine.doc_id_registry import get_doc_ids  # type: ignore

    root_vars = {
        "shortcode": clean_code,
        "__relay_internal__pv__PolarisFeedShareMenurelayprovider": False,
        "__relay_internal__pv__PolarisIsLoggedInrelayprovider": bool(has_session),
    }
    shortcode_vars = {
        "shortcode": clean_code,
        "fetch_tagged_user_count": None,
        "hoisted_comment_id": None,
        "hoisted_reply_id": None,
    }
    doc_candidates: List[Tuple[str, str, Dict[str, Any]]] = []
    if media_id:
        for doc_id in get_doc_ids("post_comments", extra_doc_ids):
            doc_candidates.append(
                (doc_id, "PolarisPostCommentsQuery", {"media_id": media_id, "first": min(50, max_comments), "sort_order": "popular"})
            )
    for doc_id in get_doc_ids("post_root", extra_doc_ids):
        if doc_id == "29317772057850588":
            doc_candidates.append((doc_id, "PolarisPostRootQuery", root_vars))
        elif doc_id == "30469030499366397":
            doc_candidates.append((doc_id, "PolarisPostActionLoadPostQueryShortcodeQuery", shortcode_vars))
        else:
            doc_candidates.append((doc_id, "PolarisPostActionLoadPostQueryQuery", shortcode_vars))

    tried = set()
    rate_limited = False
    saw_explicit_end = False
    max_gql_pages = max(1, min((max_comments + 11) // 12, 200))
    session_cookies_dict = {k: str(v) for k, v in session.cookies.items()}
    for doc_id, friendly_name, base_vars in doc_candidates:
        if saw_explicit_end or len(records) >= max_comments or rate_limited:
            break
        key = (doc_id, json.dumps(base_vars, sort_keys=True))
        if key in tried:
            continue
        tried.add(key)

        after_cursor: Optional[str] = None
        seen_cursors = set()
        doc_pages = 0
        doc_added = 0

        while doc_pages < max_gql_pages and len(records) < max_comments and not rate_limited:
            doc_pages += 1
            vars_obj = dict(base_vars)
            if after_cursor:
                vars_obj["after"] = after_cursor
            try:
                post_headers = dict(session.headers)
                post_headers.update({
                    "Content-Type": "application/x-www-form-urlencoded",
                    "X-FB-LSD": lsd_token,
                    "X-FB-Friendly-Name": friendly_name,
                    "X-BLOKS-VERSION-ID": "5f56efad68e1edec7801f630b5c122704ec5378adbee6609a448f105f34a9c73",
                    "Sec-Ch-Ua": '"Google Chrome";v="131", "Chromium";v="131", "Not_A Brand";v="24"',
                    "Sec-Ch-Ua-Mobile": "?0",
                    "Sec-Ch-Ua-Platform": '"Windows"',
                })
                if session_cookies_dict.get("csrftoken"):
                    post_headers["X-CSRFToken"] = session_cookies_dict["csrftoken"]
                form_data = {
                    "av": "0",
                    "__d": "www",
                    "__user": "0",
                    "__a": "1",
                    "lsd": lsd_token,
                    "fb_api_caller_class": "RelayModern",
                    "fb_api_req_friendly_name": friendly_name,
                    "doc_id": doc_id,
                    "variables": json.dumps(vars_obj, separators=(",", ":")),
                    "server_timestamps": "true",
                }
                status_code = 0
                raw_text = ""
                if not has_session:
                    status_code, raw_text, new_cookies = _curl_http2_request(
                        "https://www.instagram.com/graphql/query",
                        method="POST",
                        headers=post_headers,
                        form_data=form_data,
                        cookies=session_cookies_dict,
                        timeout=15,
                    )
                    if new_cookies:
                        session_cookies_dict.update(new_cookies)
                if status_code == 0 or (status_code != 200 and has_session):
                    resp = session.post(
                        "https://www.instagram.com/graphql/query",
                        data=form_data,
                        headers=post_headers,
                        timeout=15,
                    )
                    status_code = resp.status_code
                    raw_text = resp.text or ""
                body_text = re.sub(r"^\s*for\s*\(\s*;\s*;\s*\)\s*;\s*", "", raw_text).lstrip()
                if _is_graphql_rate_limited(status_code, body_text):
                    rate_limited = True
                    diagnostics.append(f"{label}({doc_id}):rate_limited_{status_code}")
                    try:
                        from net_transport import emit_rate_limit_signal
                    except ImportError:
                        from engine.net_transport import emit_rate_limit_signal  # type: ignore
                    emit_rate_limit_signal(f"comments_gql:http_{status_code}")
                    break
                if status_code == 200 and body_text.startswith("{"):
                    parsed_json = json.loads(body_text)
                    if isinstance(parsed_json, dict) and parsed_json.get("error"):
                        if doc_pages == 1:
                            diagnostics.append(f"{label}({doc_id}):err_{parsed_json.get('error')}")
                        break
                    before = len(records)
                    _walk_and_collect_comments(
                        parsed_json,
                        shortcode=clean_code,
                        media_id=media_id,
                        records=records,
                        seen_ids=seen_ids,
                        max_comments=max_comments,
                        collection_status="complete" if has_session else "partial",
                    )
                    delta = len(records) - before
                    doc_added += delta
                    has_next, end_cursor = _extract_comments_page_info(parsed_json)
                    if delta > 0 and has_next and end_cursor and end_cursor not in seen_cursors:
                        seen_cursors.add(end_cursor)
                        after_cursor = end_cursor
                        time.sleep(0.25)
                        continue
                    if not has_next and friendly_name == "PolarisPostCommentsQuery" and doc_added > 0:
                        saw_explicit_end = True
                    if doc_pages == 1 and doc_added == 0:
                        diagnostics.append(f"{label}({doc_id}):200_empty")
                    break
                else:
                    if doc_pages == 1:
                        diagnostics.append(f"{label}({doc_id}):http_{status_code}")
                    break
            except Exception as exc:
                if doc_pages == 1:
                    diagnostics.append(f"{label}({doc_id}):err_{type(exc).__name__}")
                emit_engine_log("D", "CommentsPy", f"{clean_code} {label}({doc_id}) error: {exc}")
                break

        if doc_added > 0:
            diagnostics.append(f"{label}({doc_id}):ok({doc_added},p={doc_pages})")
            emit_engine_log("I", "CommentsPy", f"{clean_code} {label}({doc_id}) OK: {doc_added} comments across {doc_pages} page(s)")
    return (len(records) > 0, rate_limited, saw_explicit_end)


def _run_playwright_fallback(
    *,
    clean_code: str,
    media_id: str,
    cookies: Optional[Dict[str, str]],
    records: List[CommentRecord],
    seen_ids: set,
    max_comments: int,
    diagnostics: List[str],
) -> bool:
    """Optional headless Chromium fallback using Playwright if installed in the Python environment."""
    try:
        from playwright.sync_api import sync_playwright  # type: ignore
    except Exception:
        diagnostics.append("T6_playwright:not_installed")
        return False

    try:
        with sync_playwright() as pw:
            browser = pw.chromium.launch(headless=True)
            context = browser.new_context(
                user_agent=DESKTOP_CHROME_UA,
                viewport={"width": 1366, "height": 900},
                locale="en-US",
            )
            if cookies:
                pw_cookies = [
                    {"name": k, "value": str(v), "domain": ".instagram.com", "path": "/"}
                    for k, v in cookies.items()
                    if v
                ]
                if pw_cookies:
                    context.add_cookies(pw_cookies)

            page = context.new_page()

            def on_response(response: Any) -> None:
                try:
                    u = response.url or ""
                    if "graphql" in u or "/comments" in u or "/api/v1/media/" in u:
                        txt = response.text()
                        cleaned = re.sub(r"^\s*for\s*\(\s*;\s*;\s*\)\s*;\s*", "", txt or "").lstrip()
                        if cleaned.startswith("{"):
                            _walk_and_collect_comments(
                                json.loads(cleaned),
                                shortcode=clean_code,
                                media_id=media_id,
                                records=records,
                                seen_ids=seen_ids,
                                max_comments=max_comments,
                                collection_status="partial",
                            )
                except Exception:
                    pass

            page.on("response", on_response)
            page.goto(f"https://www.instagram.com/p/{clean_code}/", wait_until="domcontentloaded", timeout=22000)
            page.wait_for_timeout(3500)
            if "/accounts/login" in (page.url or ""):
                diagnostics.append("T6_playwright:login_redirect")
                browser.close()
                return False

            # Also inspect embedded SSR JSON scripts
            if not records:
                html = page.content() or ""
                for script_body in re.findall(r'<script[^>]*type="application/json"[^>]*>(.*?)</script>', html, re.S):
                    if "comment" not in script_body:
                        continue
                    try:
                        _walk_and_collect_comments(
                            json.loads(script_body),
                            shortcode=clean_code,
                            media_id=media_id,
                            records=records,
                            seen_ids=seen_ids,
                            max_comments=max_comments,
                            collection_status="partial",
                        )
                    except Exception:
                        continue

            browser.close()
        if records:
            diagnostics.append(f"T6_playwright:ok({len(records)})")
            emit_engine_log("I", "CommentsPy", f"{clean_code} T6_playwright OK: {len(records)} comments")
            return True
        diagnostics.append("T6_playwright:empty")
        return False
    except Exception as exc:
        diagnostics.append(f"T6_playwright:err_{type(exc).__name__}")
        emit_engine_log("W", "CommentsPy", f"{clean_code} T6_playwright error: {exc}")
        return False


def extract_comments_with_meta(
    shortcode: str,
    cookies: Optional[Dict[str, str]] = None,
    max_comments: int = 200,
) -> Dict[str, Any]:
    """
    Multi-tier Instagram comments extractor returning records + source + full tier diagnostics:
    Tier 1: REST v1 comments + child_comments (authenticated OR guest cookies)
    Tier 2: Public Polaris GraphQL POST (/graphql/query with RelayModern + X-FB-LSD + harvested doc_ids)
    Tier 3: Paginated Public GraphQL GET (query_hash + child replies)
    Tier 4: Public JSON (/p/<code>/?__a=1&__d=dis) & Embed Captioned (/p/<code>/embed/captioned/)
    Tier 5: Desktop SSR HTML (/p/<code>/) Relay script parser + opportunistic Polaris retry
    Tier 6: Optional Playwright headless Chromium interceptor (if installed)
    """
    import requests

    clean_code = shortcode.strip().split("/")[0].split("?")[0]
    if not clean_code:
        return {"comments": [], "source": "none", "diagnostics": ["empty_shortcode"], "error_message": "Empty shortcode"}

    max_comments = 20000 if (not max_comments or int(max_comments) <= 0) else max(1, min(int(max_comments), 50000))

    media_id = shortcode_to_media_id(clean_code) or ""
    _sid = str((cookies or {}).get("sessionid") or "").strip()
    has_session = len(_sid) >= 8 and _sid.lower() not in ("deleted", "null", "none", "undefined")
    diagnostics: List[str] = []
    source = "none"
    saw_rate_limit = False

    try:
        from net_transport import NetworkShieldBlockedError, build_requests_session
    except ImportError:
        from engine.net_transport import NetworkShieldBlockedError, build_requests_session  # type: ignore

    try:
        session = build_requests_session(
            category="instagram_api",
            is_authenticated=has_session,
            source_tag="comments",
        )
    except NetworkShieldBlockedError as e:
        return {
            "comments": [],
            "source": "blocked",
            "diagnostics": ["network_shield_blocked"],
            "error_message": str(e),
        }
    session.headers.update({
        "User-Agent": DESKTOP_CHROME_UA,
        "Accept": "*/*",
        "Accept-Language": "en-US,en;q=0.9",
        "Origin": "https://www.instagram.com",
        "Referer": f"https://www.instagram.com/p/{clean_code}/",
        "X-Ig-App-Id": "936619743392459",
        "X-ASBD-ID": "129477",
        "X-IG-WWW-Claim": "0",
        "X-Requested-With": "XMLHttpRequest",
        "Sec-Fetch-Dest": "empty",
        "Sec-Fetch-Mode": "cors",
        "Sec-Fetch-Site": "same-origin",
    })
    if cookies:
        for k, v in cookies.items():
            session.cookies.set(k, str(v), domain=".instagram.com")
        if cookies.get("csrftoken"):
            session.headers["X-CSRFToken"] = str(cookies["csrftoken"])

    lsd_token: Optional[str] = None
    harvested_doc_ids: List[str] = []
    if not has_session or not session.cookies.get("csrftoken"):
        lsd_token, harvested_doc_ids = _bootstrap_guest_session(session, shortcode=clean_code)
        diagnostics.append(f"guest(cookies={len(session.cookies)},lsd={bool(lsd_token)},docs={len(harvested_doc_ids)})")

    emit_engine_log(
        "I",
        "CommentsPy",
        f"extract_comments({clean_code}, media_id={media_id}) start (has_session={has_session}, limit={max_comments})",
    )

    records: List[CommentRecord] = []
    seen_ids: set = set()
    saw_explicit_end = False

    def add_record(rec: Optional[CommentRecord]) -> bool:
        if not rec or not rec.comment_id or rec.comment_id in seen_ids or len(records) >= max_comments:
            return False
        seen_ids.add(rec.comment_id)
        records.append(rec)
        return True

    def _apply_gateway_comments(tier_label: str, allow_partial_return: bool = False) -> Optional[Dict[str, Any]]:
        nonlocal source, saw_explicit_end, saw_rate_limit
        gw = get_relay_gateway()
        st, gw_items, gw_meta = gw.fetch_comments(clean_code, limit=max_comments)
        diagnostics.append(f"{tier_label}:{st}({len(gw_items)})")
        if st == "RATE_LIMITED":
            saw_rate_limit = True
            return None
        if st not in ("SUCCESS", "EMPTY", "PARTIAL"):
            return None
        prov_lbl = gw_meta.get("provider") or "cloud_gateway"
        source = f"cloud_gateway:{prov_lbl}" if source == "none" else f"{source}+cloud_gateway:{prov_lbl}"
        if not gw_meta.get("has_next_page") and st != "PARTIAL":
            saw_explicit_end = True
        col_status = "partial" if (gw_meta.get("has_next_page") or st == "PARTIAL") else "complete"
        for item in gw_items:
            add_record(
                CommentRecord(
                    comment_id=str(item.get("comment_id") or ""),
                    shortcode=clean_code,
                    media_id=media_id,
                    parent_comment_id=item.get("parent_comment_id"),
                    author_username=str(item.get("author_username") or "instagram_user"),
                    author_id=str(item.get("author_id") or ""),
                    author_full_name=str(item.get("author_full_name") or ""),
                    is_verified=bool(item.get("is_verified", False)),
                    text=str(item.get("text") or ""),
                    created_at=_iso_from_ts(item.get("created_at_sec") or 0),
                    like_count=int(item.get("like_count") or 0),
                    reply_count=int(item.get("reply_count") or 0),
                    collection_status=col_status,
                    media_key=item.get("media_key"),
                    media_type=item.get("media_type"),
                    media_url=item.get("media_url"),
                    media_preview_url=item.get("media_preview_url"),
                    media_width=int(item.get("media_width") or 0),
                    media_height=int(item.get("media_height") or 0),
                    media_title=item.get("media_title"),
                )
            )
        if allow_partial_return or st in ("SUCCESS", "EMPTY") or len(records) >= max_comments:
            emit_engine_log("I", "CommentsPy", f"{clean_code} DONE via {prov_lbl}: {len(records)} comments ({st})")
            return {"comments": records, "source": source, "diagnostics": diagnostics, "error_message": None}
        return None

    gw = get_relay_gateway()
    if gw.should_try_first("comments", has_session):
        gw_out = _apply_gateway_comments("T0_gateway", allow_partial_return=False)
        if gw_out is not None:
            return gw_out

    if media_id and len(records) < max_comments:
        min_id: Optional[str] = None
        seen_rest_cursors = set()
        parents_needing_replies: List[str] = []
        max_pages = max(1, min((max_comments + 14) // 15, 400 if has_session else 120))
        t1_last_code = 0
        for _ in range(max_pages):
            if len(records) >= max_comments:
                break
            url = f"https://www.instagram.com/api/v1/media/{media_id}/comments/?can_support_threading=true&permalink_enabled=false"
            if min_id:
                url += f"&min_id={requests.utils.quote(min_id, safe='')}"
            try:
                if not has_session:
                    c_dict = {k: str(v) for k, v in session.cookies.items() if v}
                    st_code, raw_txt, new_ck = _curl_http2_request(
                        url,
                        method="GET",
                        headers=dict(session.headers),
                        cookies=c_dict,
                        timeout=15,
                    )
                    for ck, cv in new_ck.items():
                        if cv:
                            session.cookies.set(ck, str(cv), domain=".instagram.com")
                else:
                    resp = session.get(url, timeout=15)
                    st_code = resp.status_code
                    raw_txt = resp.text or ""
                t1_last_code = st_code
                if _is_graphql_rate_limited(st_code, raw_txt):
                    saw_rate_limit = True
                    break
                if st_code != 200 or not raw_txt.lstrip().startswith("{"):
                    break
                payload = json.loads(raw_txt)
                comments_arr = payload.get("comments") or []
                if not comments_arr:
                    saw_explicit_end = True
                    break
                for c in comments_arr:
                    if len(records) >= max_comments:
                        break
                    rec = _parse_comment_dict(
                        c, shortcode=clean_code, media_id=media_id, fallback_parent_id=None, collection_status="complete"
                    )
                    if rec:
                        add_record(rec)
                        inline_count = 0
                        for child in (c.get("preview_child_comments") or []):
                            crec = _parse_comment_dict(
                                child, shortcode=clean_code, media_id=media_id, fallback_parent_id=rec.comment_id, collection_status="complete"
                            )
                            if add_record(crec):
                                inline_count += 1
                        if rec.reply_count > inline_count:
                            parents_needing_replies.append(rec.comment_id)
                next_min = payload.get("next_min_id") or payload.get("next_max_id")
                has_more = payload.get("has_more_comments")
                if has_more is False or not next_min or str(next_min) in seen_rest_cursors:
                    if has_more is False or not next_min:
                        saw_explicit_end = True
                    break
                seen_rest_cursors.add(str(next_min))
                min_id = str(next_min)
                time.sleep(0.25)
            except Exception as exc:
                emit_engine_log("W", "CommentsPy", f"{clean_code} T1_rest error: {exc}")
                break

        for parent_cid in list(dict.fromkeys(parents_needing_replies)):
            if len(records) >= max_comments or saw_rate_limit:
                break
            child_cursor: Optional[str] = None
            seen_child_cursors = set()
            for _ in range(50):
                if len(records) >= max_comments:
                    break
                child_url = f"https://www.instagram.com/api/v1/media/{media_id}/comments/{parent_cid}/child_comments/"
                if child_cursor:
                    child_url += f"?max_id={requests.utils.quote(child_cursor, safe='')}"
                try:
                    cresp = session.get(child_url, timeout=12)
                    if cresp.status_code == 429:
                        saw_rate_limit = True
                        break
                    if cresp.status_code != 200 or not cresp.text.lstrip().startswith("{"):
                        break
                    cpayload = cresp.json()
                    child_arr = cpayload.get("child_comments") or []
                    if not child_arr:
                        break
                    for ch in child_arr:
                        add_record(
                            _parse_comment_dict(
                                ch, shortcode=clean_code, media_id=media_id, fallback_parent_id=parent_cid, collection_status="complete"
                            )
                        )
                    next_c = cpayload.get("next_max_child_cursor") or cpayload.get("next_min_child_cursor")
                    if not next_c or str(next_c) in seen_child_cursors:
                        break
                    seen_child_cursors.add(str(next_c))
                    child_cursor = str(next_c)
                    time.sleep(0.2)
                except Exception:
                    break
        diagnostics.append(f"T1_rest:{'ok(' + str(len(records)) + ')' if records else 'http_' + str(t1_last_code)}")

    if records and (saw_explicit_end or len(records) >= max_comments):
        source = "rest_v1" if source == "none" else f"{source}+rest_v1"
        emit_engine_log("I", "CommentsPy", f"{clean_code} DONE via {source}: {len(records)} comments")
        return {"comments": records, "source": source, "diagnostics": diagnostics, "error_message": None}

    if lsd_token and not saw_rate_limit and (not records or (not saw_explicit_end and len(records) < max_comments)):
        ok_t2, rl_t2, end_t2 = _run_polaris_graphql_tier(
            session,
            clean_code=clean_code,
            media_id=media_id,
            lsd_token=lsd_token,
            extra_doc_ids=harvested_doc_ids,
            records=records,
            seen_ids=seen_ids,
            max_comments=max_comments,
            has_session=has_session,
            diagnostics=diagnostics,
            label="T2_gql_post",
        )
        saw_rate_limit = saw_rate_limit or rl_t2
        saw_explicit_end = saw_explicit_end or end_t2
        if ok_t2:
            source = "graphql_post" if source == "none" else f"{source}+graphql_post"
            if saw_explicit_end or len(records) >= max_comments:
                return {"comments": records, "source": source, "diagnostics": diagnostics, "error_message": None}
    elif not records:
        diagnostics.append("T2_gql_post:skipped_no_lsd")

    gql_hashes = [
        "bc3296d1ce80a24b1b6e40b1e72903f5",
        "9f8827793ef34641b2fb195d4d41151c",
        "2b0673e0dc4580674a88d426fe00ea90",
    ]
    t3_last_code = 0
    max_t3_pages = max(1, min((max_comments + 23) // 24, 200))
    if not saw_rate_limit and (not records or (not saw_explicit_end and len(records) < max_comments)):
        for qhash in gql_hashes:
            if saw_explicit_end or len(records) >= max_comments or saw_rate_limit:
                break
            after_cursor: Optional[str] = None
            seen_t3_cursors = set()
            parent_ids_for_replies: List[str] = []
            for _ in range(max_t3_pages):
                if len(records) >= max_comments or saw_rate_limit:
                    break
                var_dict: Dict[str, Any] = {"shortcode": clean_code, "first": min(50, max_comments)}
                if after_cursor:
                    var_dict["after"] = after_cursor
                gql_url = (
                    f"https://www.instagram.com/graphql/query/?query_hash={qhash}"
                    f"&variables={requests.utils.quote(json.dumps(var_dict, separators=(',', ':')), safe='')}"
                )
                try:
                    if not has_session:
                        c_dict = {k: str(v) for k, v in session.cookies.items() if v}
                        st_code, raw_txt, new_ck = _curl_http2_request(
                            gql_url,
                            method="GET",
                            headers=dict(session.headers),
                            cookies=c_dict,
                            timeout=15,
                        )
                        for ck, cv in new_ck.items():
                            if cv:
                                session.cookies.set(ck, str(cv), domain=".instagram.com")
                    else:
                        resp = session.get(gql_url, timeout=15)
                        st_code = resp.status_code
                        raw_txt = resp.text or ""
                    t3_last_code = st_code
                    if _is_graphql_rate_limited(st_code, raw_txt):
                        saw_rate_limit = True
                        break
                    if st_code != 200 or not raw_txt.lstrip().startswith("{"):
                        break
                    data = json.loads(raw_txt)
                    sm = (data.get("data") or {}).get("shortcode_media") or {}
                    conn = sm.get("edge_media_to_parent_comment") or sm.get("edge_media_to_comment") or {}
                    edges = conn.get("edges") or []
                    if not edges:
                        before = len(records)
                        _walk_and_collect_comments(
                            data,
                            shortcode=clean_code,
                            media_id=media_id,
                            records=records,
                            seen_ids=seen_ids,
                            max_comments=max_comments,
                            collection_status="partial",
                        )
                        if len(records) == before:
                            break
                        break
                    for edge in edges:
                        node = edge.get("node") if isinstance(edge, dict) else None
                        if not isinstance(node, dict):
                            continue
                        rec = _parse_comment_dict(
                            node, shortcode=clean_code, media_id=media_id, fallback_parent_id=None, collection_status="complete"
                        )
                        if rec:
                            add_record(rec)
                            threaded = node.get("edge_threaded_comments") or {}
                            inline_edges = threaded.get("edges") or []
                            for ce in inline_edges:
                                cnode = ce.get("node") if isinstance(ce, dict) else None
                                if isinstance(cnode, dict):
                                    add_record(
                                        _parse_comment_dict(
                                            cnode, shortcode=clean_code, media_id=media_id, fallback_parent_id=rec.comment_id, collection_status="complete"
                                        )
                                    )
                            if rec.reply_count > len(inline_edges):
                                parent_ids_for_replies.append(rec.comment_id)
                    page_info = conn.get("page_info") or {}
                    end_cur = str(page_info.get("end_cursor") or "").strip()
                    if not page_info.get("has_next_page") or not end_cur or end_cur in seen_t3_cursors:
                        if not page_info.get("has_next_page") or not end_cur:
                            saw_explicit_end = True
                        break
                    seen_t3_cursors.add(end_cur)
                    after_cursor = end_cur
                    time.sleep(0.25)
                except Exception as exc:
                    emit_engine_log("D", "CommentsPy", f"{clean_code} T3_gql_get({qhash}) error: {exc}")
                    break

            for parent_cid in list(dict.fromkeys(parent_ids_for_replies)):
                if len(records) >= max_comments or saw_rate_limit:
                    break
                child_after: Optional[str] = None
                seen_child_after = set()
                for _ in range(30):
                    if len(records) >= max_comments or saw_rate_limit:
                        break
                    try:
                        c_var_obj: Dict[str, Any] = {"comment_id": parent_cid, "first": 24}
                        if child_after:
                            c_var_obj["after"] = child_after
                        c_vars = json.dumps(c_var_obj, separators=(",", ":"))
                        c_url = (
                            "https://www.instagram.com/graphql/query/?query_hash=51fdd02b67508306ad4484ff574a0b62"
                            f"&variables={requests.utils.quote(c_vars, safe='')}"
                        )
                        cresp = session.get(c_url, timeout=12)
                        if cresp.status_code == 429:
                            saw_rate_limit = True
                            break
                        if cresp.status_code != 200 or not cresp.text.lstrip().startswith("{"):
                            break
                        child_conn = (cresp.json().get("data") or {}).get("comment", {}).get("edge_threaded_comments", {})
                        c_edges = child_conn.get("edges", [])
                        for ce in c_edges:
                            cnode = ce.get("node") if isinstance(ce, dict) else None
                            if isinstance(cnode, dict):
                                add_record(
                                    _parse_comment_dict(
                                        cnode, shortcode=clean_code, media_id=media_id, fallback_parent_id=parent_cid, collection_status="complete"
                                    )
                                )
                        c_pi = child_conn.get("page_info") or {}
                        c_cur = str(c_pi.get("end_cursor") or "").strip()
                        if not c_pi.get("has_next_page") or not c_cur or c_cur in seen_child_after:
                            break
                        seen_child_after.add(c_cur)
                        child_after = c_cur
                        time.sleep(0.2)
                    except Exception:
                        break

    diagnostics.append(f"T3_gql_get:{'ok(' + str(len(records)) + ')' if records else 'http_' + str(t3_last_code)}")
    if records and (saw_explicit_end or len(records) >= max_comments):
        if not saw_explicit_end and not has_session:
            for r in records:
                r.collection_status = "partial"
        source = "graphql_get" if source == "none" else f"{source}+graphql_get"
        emit_engine_log("I", "CommentsPy", f"{clean_code} DONE via {source}: {len(records)} comments")
        return {"comments": records, "source": source, "diagnostics": diagnostics, "error_message": None}

    if not records:
        try:
            resp = session.get(f"https://www.instagram.com/p/{clean_code}/?__a=1&__d=dis", timeout=15)
            if resp.status_code == 200 and resp.text.lstrip().startswith("{"):
                _walk_and_collect_comments(
                    resp.json(),
                    shortcode=clean_code,
                    media_id=media_id,
                    records=records,
                    seen_ids=seen_ids,
                    max_comments=max_comments,
                    collection_status="partial",
                )
                if records:
                    source = "public_json"
                diagnostics.append(f"T4A_json:{'ok(' + str(len(records)) + ')' if records else '200_empty'}")
            else:
                diagnostics.append(f"T4A_json:http_{resp.status_code}")
        except Exception as exc:
            diagnostics.append(f"T4A_json:err_{type(exc).__name__}")

    if records and len(records) >= max_comments:
        return {"comments": records, "source": source, "diagnostics": diagnostics, "error_message": None}

    # Tier 4B: Public Embed Captioned (/p/<code>/embed/captioned/) with curl HTTP/2 fallback
    def _curl_fetch_comment_html(target_url: str) -> Optional[str]:
        import shutil as _shutil
        import subprocess as _subprocess
        if not _shutil.which("curl"):
            return None
        try:
            try:
                from net_transport import get_cli_proxy_args
            except ImportError:
                from engine.net_transport import get_cli_proxy_args  # type: ignore
            px_args = get_cli_proxy_args("curl", category="instagram_api", is_authenticated=False)
            cmd = [
                "curl", "-sSL", "--http2", "--compressed", "--max-time", "15",
                *px_args,
                "-H", "User-Agent: Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
                "-H", "Accept: text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                "-H", "Accept-Language: en-US,en;q=0.9",
                "-H", "Referer: https://www.instagram.com/",
                target_url,
            ]
            proc = _subprocess.run(cmd, capture_output=True, text=True, timeout=18)
            if proc.returncode == 0 and proc.stdout and len(proc.stdout) > 500:
                return proc.stdout
        except Exception:
            return None
        return None

    if not records:
        try:
            embed_url = f"https://www.instagram.com/p/{clean_code}/embed/captioned/"
            html = None
            http_code_4b = 0
            try:
                resp = session.get(
                    embed_url,
                    headers=_guest_doc_headers(referer="https://www.instagram.com/"),
                    timeout=15,
                )
                http_code_4b = resp.status_code
                if resp.status_code == 200 and resp.text and "/accounts/login" not in (resp.url or ""):
                    html = resp.text
            except Exception as exc:
                emit_engine_log("D", "CommentsPy", f"{clean_code} T4B requests err: {exc}")
            if not html:
                html = _curl_fetch_comment_html(embed_url)
            if html:
                for m in re.finditer(r'window\.__additionalDataLoaded\([^,]+,\s*(\{.*?\})\s*\);', html, re.S):
                    try:
                        _walk_and_collect_comments(
                            json.loads(m.group(1)),
                            shortcode=clean_code,
                            media_id=media_id,
                            records=records,
                            seen_ids=seen_ids,
                            max_comments=max_comments,
                            collection_status="partial",
                        )
                    except Exception:
                        continue
                if not records:
                    for ctx_m in re.finditer(r'"contextJSON"\s*:\s*"((?:\\.|[^"\\])*)"', html):
                        try:
                            unescaped = json.loads(f'"{ctx_m.group(1)}"')
                            _walk_and_collect_comments(
                                json.loads(unescaped),
                                shortcode=clean_code,
                                media_id=media_id,
                                records=records,
                                seen_ids=seen_ids,
                                max_comments=max_comments,
                                collection_status="partial",
                            )
                        except Exception:
                            continue
                if not records:
                    m_gql = re.search(r'"gql_data"\s*:\s*(\{.*?"shortcode_media".*?\})\s*,\s*"[a-z_]+"', html, re.S)
                    if m_gql:
                        try:
                            _walk_and_collect_comments(
                                json.loads(m_gql.group(1)),
                                shortcode=clean_code,
                                media_id=media_id,
                                records=records,
                                seen_ids=seen_ids,
                                max_comments=max_comments,
                                collection_status="partial",
                            )
                        except Exception:
                            pass
                if not records:
                    import html as _html_mod
                    for idx_c, cm in enumerate(
                        re.finditer(
                            r'class="[^"]*CaptionComment[^"]*"[^>]*>.*?class="[^"]*CaptionUsername[^"]*"[^>]*>([^<]+)<.*?</span>\s*([^<]+)',
                            html,
                            re.S,
                        )
                    ):
                        u_name = _html_mod.unescape(cm.group(1)).strip().lstrip("@")
                        c_text = _html_mod.unescape(cm.group(2)).strip()
                        if u_name and c_text:
                            add_record(
                                CommentRecord(
                                    comment_id=f"embed_{clean_code}_{idx_c}_{abs(hash((u_name, c_text))) % 1000000}",
                                    shortcode=clean_code,
                                    media_id=media_id,
                                    parent_comment_id=None,
                                    author_username=u_name,
                                    author_id="",
                                    author_full_name="",
                                    is_verified=False,
                                    text=c_text,
                                    created_at=_iso_from_ts(datetime.now(tz=timezone.utc)),
                                    like_count=0,
                                    reply_count=0,
                                    collection_status="partial",
                                )
                            )
                if records:
                    source = "embed_captioned"
                diagnostics.append(f"T4B_embed:{'ok(' + str(len(records)) + ')' if records else '200_empty'}")
            else:
                diagnostics.append(f"T4B_embed:http_{http_code_4b}")
        except Exception as exc:
            diagnostics.append(f"T4B_embed:err_{type(exc).__name__}")

    if records and len(records) >= max_comments:
        return {"comments": records, "source": source, "diagnostics": diagnostics, "error_message": None}

    if not records:
        try:
            ssr_url = f"https://www.instagram.com/p/{clean_code}/"
            html = None
            http_code_5 = 0
            saw_login_redir = False
            try:
                resp = session.get(
                    ssr_url,
                    headers=_guest_doc_headers(referer="https://www.instagram.com/"),
                    timeout=15,
                )
                http_code_5 = resp.status_code
                if "/accounts/login" in (resp.url or ""):
                    saw_login_redir = True
                elif resp.status_code == 200 and resp.text:
                    html = resp.text
            except Exception as exc:
                emit_engine_log("D", "CommentsPy", f"{clean_code} T5 requests err: {exc}")
            if not html:
                curl_ssr = _curl_fetch_comment_html(ssr_url)
                if curl_ssr and "accounts/login" not in curl_ssr[:1500]:
                    html = curl_ssr
            if html:
                fresh_lsd = _extract_lsd_from_html(html)
                fresh_docs = _extract_polaris_doc_ids_from_html(html)
                for script_body in re.findall(r'<script[^>]*type="application/json"[^>]*>(.*?)</script>', html, re.S):
                    if (
                        "comments__connection" not in script_body
                        and "edge_media_to_parent_comment" not in script_body
                        and "edge_media_preview_comment" not in script_body
                        and "xdt_shortcode_media" not in script_body
                        and "comment_like_count" not in script_body
                    ):
                        continue
                    try:
                        _walk_and_collect_comments(
                            json.loads(script_body),
                            shortcode=clean_code,
                            media_id=media_id,
                            records=records,
                            seen_ids=seen_ids,
                            max_comments=max_comments,
                            collection_status="partial",
                        )
                    except Exception:
                        continue
                if records:
                    source = "desktop_ssr"
                    diagnostics.append(f"T5_ssr:ok({len(records)})")
                else:
                    if "PolarisErrorRoot" in html or "httpErrorPage" in html:
                        saw_rate_limit = True
                        diagnostics.append("T5_ssr:ip_guest_gate")
                    else:
                        diagnostics.append(f"T5_ssr:200_empty(len={len(html)})")
                    if not saw_rate_limit and fresh_lsd and (fresh_lsd != lsd_token or fresh_docs):
                        ok_retry, rl_retry, end_retry = _run_polaris_graphql_tier(
                            session,
                            clean_code=clean_code,
                            media_id=media_id,
                            lsd_token=fresh_lsd,
                            extra_doc_ids=fresh_docs,
                            records=records,
                            seen_ids=seen_ids,
                            max_comments=max_comments,
                            has_session=has_session,
                            diagnostics=diagnostics,
                            label="T5_retry_gql",
                        )
                        saw_rate_limit = saw_rate_limit or rl_retry
                        saw_explicit_end = saw_explicit_end or end_retry
                        if ok_retry:
                            source = "graphql_post" if source == "none" else f"{source}+graphql_post"
            elif saw_login_redir:
                diagnostics.append("T5_ssr:login_redirect")
                emit_engine_log("W", "CommentsPy", f"{clean_code} T5_ssr redirected to /accounts/login")
            else:
                diagnostics.append(f"T5_ssr:http_{http_code_5}")
        except Exception as exc:
            diagnostics.append(f"T5_ssr:err_{type(exc).__name__}")

    if records and (saw_explicit_end or len(records) >= max_comments):
        emit_engine_log("I", "CommentsPy", f"{clean_code} DONE via {source}: {len(records)} comments")
        return {"comments": records, "source": source, "diagnostics": diagnostics, "error_message": None}

    if (not records or (not saw_explicit_end and len(records) < min(max_comments, 25))) and _run_playwright_fallback(
        clean_code=clean_code,
        media_id=media_id,
        cookies=cookies if has_session else None,
        records=records,
        seen_ids=seen_ids,
        max_comments=max_comments,
        diagnostics=diagnostics,
    ):
        source = "playwright" if source == "none" else f"{source}+playwright"
        if len(records) >= max_comments:
            return {"comments": records, "source": source, "diagnostics": diagnostics, "error_message": None}

    if (
        (not records or (not saw_explicit_end and len(records) < min(max_comments, 25)))
        and "cloud_gateway" not in source
        and not gw.should_try_first("comments", has_session)
        and gw.should_try_as_fallback("comments")
    ):
        gw_out = _apply_gateway_comments("T7_gateway", allow_partial_return=True)
        if gw_out is not None:
            return gw_out

    if records:
        emit_engine_log("I", "CommentsPy", f"{clean_code} DONE via {source}: {len(records)} comments")
        return {"comments": records, "source": source, "diagnostics": diagnostics, "error_message": None}

    diag_str = " | ".join(diagnostics)
    error_message: Optional[str] = None
    if not records and not saw_explicit_end:
        if saw_rate_limit:
            error_message = f"Instagram rate limit (HTTP 429) prevented loading comments. [{diag_str}]"
        elif not has_session:
            error_message = f"Instagram blocked anonymous/guest comment access for /p/{clean_code}/ (all tiers returned 0 comments). Try adding a session cookie or retrying later. [{diag_str}]"
        else:
            error_message = f"All comment extraction tiers returned 0 comments for /p/{clean_code}/. [{diag_str}]"
        emit_engine_log("W", "CommentsPy", error_message)
    else:
        emit_engine_log("I", "CommentsPy", f"{clean_code} DONE: 0 comments (explicit_end={saw_explicit_end}) [{diag_str}]")

    return {
        "comments": records,
        "source": source,
        "diagnostics": diagnostics,
        "error_message": error_message,
    }


def extract_comments_sync(
    shortcode: str,
    cookies: Optional[Dict[str, str]] = None,
    max_comments: int = 200,
) -> List[CommentRecord]:
    """Backward-compatible wrapper returning only the extracted CommentRecord list."""
    return extract_comments_with_meta(shortcode=shortcode, cookies=cookies, max_comments=max_comments)["comments"]


if __name__ == "__main__":
    import argparse

    parser = argparse.ArgumentParser(description="InstaLogger Comments Archiver & Tree Exporter")
    parser.add_argument("shortcode", help="Instagram post or reel shortcode")
    parser.add_argument("--amount", type=int, default=200)
    parser.add_argument("--format", choices=["json", "csv", "txt", "md"], default="json")
    parser.add_argument("--sort", choices=["most_liked", "newest", "oldest", "most_replies", "author_az"], default="most_liked")
    parser.add_argument("--search", default="")
    parser.add_argument("--session", default=None)
    parser.add_argument("--out", default=None)
    args = parser.parse_args()

    res = asyncio.run(fetch_comments_via_aiograpi(args.shortcode, amount=args.amount, session_file=args.session))
    if not res["ok"]:
        raise SystemExit(res["error"])
    threads = query_comment_tree(res["comments"], search=args.search, sort_by=args.sort)
    rendered = export_comments(threads, shortcode=args.shortcode, fmt=args.format, collection_status=res["collection_status"])
    if args.out:
        Path(args.out).write_text(rendered, encoding="utf-8")
    else:
        print(rendered)
