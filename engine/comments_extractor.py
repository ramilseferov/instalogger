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
import time
from dataclasses import dataclass, field
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple
from urllib.parse import urlsplit, urlunsplit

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


def _bootstrap_guest_session(session: Any) -> Optional[str]:
    """Fetch anonymous Instagram guest cookies (csrftoken, mid, ig_did) + dynamic X-FB-LSD token."""
    lsd_token: Optional[str] = None
    try:
        resp = session.get(
            "https://www.instagram.com/",
            headers={
                "User-Agent": DESKTOP_CHROME_UA,
                "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                "Accept-Language": "en-US,en;q=0.9",
                "Sec-Fetch-Dest": "document",
                "Sec-Fetch-Mode": "navigate",
                "Sec-Fetch-Site": "none",
            },
            timeout=15,
        )
        html = resp.text or ""
        csrf = session.cookies.get("csrftoken")
        if not csrf:
            m_csrf = re.search(r'"csrf_token"\s*:\s*"([^"]+)"', html)
            if m_csrf:
                csrf = m_csrf.group(1)
                session.cookies.set("csrftoken", csrf, domain=".instagram.com")
        if csrf:
            session.headers["X-CSRFToken"] = str(csrf)

        m_lsd = (
            re.search(r'"LSD"\s*,\s*\[\]\s*,\s*\{"token"\s*:\s*"([^"]+)"', html)
            or re.search(r'"lsd"\s*:\s*"([^"]+)"', html)
            or re.search(r'name="lsd"\s+value="([^"]+)"', html)
        )
        if m_lsd:
            lsd_token = m_lsd.group(1)
            session.headers["X-FB-LSD"] = lsd_token
    except Exception:
        pass
    return lsd_token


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


def extract_comments_sync(
    shortcode: str,
    cookies: Optional[Dict[str, str]] = None,
    max_comments: int = 200,
) -> List[CommentRecord]:
    """
    Zero-dependency multi-tier Instagram comments extractor (works BOTH authenticated AND sessionless):
    Tier 1: REST v1 comments + child_comments (authenticated OR guest cookies)
    Tier 2: Public Polaris GraphQL POST (/graphql/query with X-FB-LSD)
    Tier 3: Paginated Public GraphQL GET (query_hash + child replies)
    Tier 4: Public JSON (/p/<code>/?__a=1&__d=dis) & Embed Captioned (/p/<code>/embed/captioned/)
    Tier 5: Desktop SSR HTML (/p/<code>/) Relay script parser
    """
    import requests

    clean_code = shortcode.strip().split("/")[0].split("?")[0]
    if not clean_code:
        return []
    media_id = shortcode_to_media_id(clean_code) or ""
    has_session = bool(cookies and cookies.get("sessionid"))

    session = requests.Session()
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
    if not has_session or not session.cookies.get("csrftoken"):
        lsd_token = _bootstrap_guest_session(session)

    records: List[CommentRecord] = []
    seen_ids: set = set()
    saw_explicit_end = False

    def add_record(rec: Optional[CommentRecord]) -> bool:
        if not rec or not rec.comment_id or rec.comment_id in seen_ids or len(records) >= max_comments:
            return False
        seen_ids.add(rec.comment_id)
        records.append(rec)
        return True

    # Tier 1: REST v1 comments + child_comments (runs both with session AND with guest cookies)
    if media_id:
        min_id: Optional[str] = None
        parents_needing_replies: List[str] = []
        max_pages = 12 if has_session else 5
        for _ in range(max_pages):
            if len(records) >= max_comments:
                break
            url = f"https://www.instagram.com/api/v1/media/{media_id}/comments/?can_support_threading=true&permalink_enabled=false"
            if min_id:
                url += f"&min_id={requests.utils.quote(min_id, safe='')}"
            try:
                resp = session.get(url, timeout=15)
                if resp.status_code != 200 or not resp.text.lstrip().startswith("{"):
                    break
                payload = resp.json()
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
                if has_more is False or not next_min or next_min == min_id:
                    saw_explicit_end = True
                    break
                min_id = str(next_min)
                time.sleep(0.25)
            except Exception:
                break

        # Child replies pagination via REST v1
        for parent_cid in parents_needing_replies[:25]:
            if len(records) >= max_comments:
                break
            child_cursor: Optional[str] = None
            for _ in range(4):
                if len(records) >= max_comments:
                    break
                child_url = f"https://www.instagram.com/api/v1/media/{media_id}/comments/{parent_cid}/child_comments/"
                if child_cursor:
                    child_url += f"?max_id={requests.utils.quote(child_cursor, safe='')}"
                try:
                    cresp = session.get(child_url, timeout=12)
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
                    if not next_c or next_c == child_cursor:
                        break
                    child_cursor = str(next_c)
                    time.sleep(0.2)
                except Exception:
                    break

    if records:
        return records

    # Tier 2: Public Polaris GraphQL POST (/graphql/query with X-FB-LSD)
    if lsd_token:
        doc_candidates: List[Tuple[str, Dict[str, Any]]] = [
            ("8845758582119845", {"shortcode": clean_code, "fetch_tagged_user_count": None, "hoisted_comment_id": None, "hoisted_reply_id": None}),
        ]
        if media_id:
            doc_candidates.append(("7666785636679494", {"media_id": media_id, "first": min(50, max_comments), "sort_order": "popular"}))
            doc_candidates.append(("7845112025596672", {"media_id": media_id, "first": min(50, max_comments)}))

        for doc_id, vars_obj in doc_candidates:
            if records:
                break
            try:
                post_headers = dict(session.headers)
                post_headers["Content-Type"] = "application/x-www-form-urlencoded"
                post_headers["X-FB-LSD"] = lsd_token
                form_data = {
                    "av": "0",
                    "lsd": lsd_token,
                    "doc_id": doc_id,
                    "variables": json.dumps(vars_obj, separators=(",", ":")),
                }
                resp = session.post("https://www.instagram.com/graphql/query", data=form_data, headers=post_headers, timeout=15)
                if resp.status_code == 200 and resp.text.lstrip().startswith("{"):
                    _walk_and_collect_comments(
                        resp.json(),
                        shortcode=clean_code,
                        media_id=media_id,
                        records=records,
                        seen_ids=seen_ids,
                        max_comments=max_comments,
                        collection_status="complete" if has_session else "partial",
                    )
            except Exception:
                continue

    if records:
        return records

    # Tier 3: Paginated Public GraphQL GET (query_hash) + child replies query_hash
    gql_hashes = [
        "bc3296d1ce80a24b1b6e40b1e72903f5",  # edge_media_to_parent_comment (paginated)
        "9f8827793ef34641b2fb195d4d41151c",  # shortcode_media full
        "2b0673e0dc4580674a88d426fe00ea90",  # shortcode_media alt
    ]
    for qhash in gql_hashes:
        if records:
            break
        after_cursor: Optional[str] = None
        parent_ids_for_replies: List[str] = []
        for _ in range(6):
            if len(records) >= max_comments:
                break
            var_dict: Dict[str, Any] = {"shortcode": clean_code, "first": min(50, max_comments)}
            if after_cursor:
                var_dict["after"] = after_cursor
            gql_url = (
                f"https://www.instagram.com/graphql/query/?query_hash={qhash}"
                f"&variables={requests.utils.quote(json.dumps(var_dict, separators=(',', ':')), safe='')}"
            )
            try:
                resp = session.get(gql_url, timeout=15)
                if resp.status_code != 200 or not resp.text.lstrip().startswith("{"):
                    break
                data = resp.json()
                sm = (data.get("data") or {}).get("shortcode_media") or {}
                conn = sm.get("edge_media_to_parent_comment") or sm.get("edge_media_to_comment") or {}
                edges = conn.get("edges") or []
                if not edges:
                    # Try generic walker in case structure differs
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
                if not page_info.get("has_next_page") or not page_info.get("end_cursor"):
                    saw_explicit_end = True
                    break
                after_cursor = str(page_info["end_cursor"])
                time.sleep(0.25)
            except Exception:
                break

        # Fetch missing threaded child replies via public GraphQL child query_hash
        for parent_cid in parent_ids_for_replies[:15]:
            if len(records) >= max_comments:
                break
            try:
                c_vars = json.dumps({"comment_id": parent_cid, "first": 24}, separators=(",", ":"))
                c_url = (
                    "https://www.instagram.com/graphql/query/?query_hash=51fdd02b67508306ad4484ff574a0b62"
                    f"&variables={requests.utils.quote(c_vars, safe='')}"
                )
                cresp = session.get(c_url, timeout=12)
                if cresp.status_code == 200 and cresp.text.lstrip().startswith("{"):
                    c_edges = (
                        (cresp.json().get("data") or {})
                        .get("comment", {})
                        .get("edge_threaded_comments", {})
                        .get("edges", [])
                    )
                    for ce in c_edges:
                        cnode = ce.get("node") if isinstance(ce, dict) else None
                        if isinstance(cnode, dict):
                            add_record(
                                _parse_comment_dict(
                                    cnode, shortcode=clean_code, media_id=media_id, fallback_parent_id=parent_cid, collection_status="complete"
                                )
                            )
            except Exception:
                continue

    if records:
        if not saw_explicit_end and not has_session:
            for r in records:
                r.collection_status = "partial"
        return records

    # Tier 4A: Public JSON /p/<code>/?__a=1&__d=dis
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
    except Exception:
        pass

    if records:
        return records

    # Tier 4B: Public Embed Captioned (/p/<code>/embed/captioned/)
    try:
        embed_headers = {
            "User-Agent": DESKTOP_CHROME_UA,
            "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            "Accept-Language": "en-US,en;q=0.9",
        }
        resp = session.get(f"https://www.instagram.com/p/{clean_code}/embed/captioned/", headers=embed_headers, timeout=15)
        if resp.status_code == 200 and resp.text:
            html = resp.text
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
    except Exception:
        pass

    if records:
        return records

    # Tier 5: Desktop SSR HTML (/p/<code>/) Relay JSON scripts
    try:
        doc_headers = {
            "User-Agent": DESKTOP_CHROME_UA,
            "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            "Accept-Language": "en-US,en;q=0.9",
            "Sec-Fetch-Dest": "document",
            "Sec-Fetch-Mode": "navigate",
            "Sec-Fetch-Site": "none",
        }
        resp = session.get(f"https://www.instagram.com/p/{clean_code}/", headers=doc_headers, timeout=15)
        if resp.status_code == 200 and resp.text:
            for script_body in re.findall(r'<script[^>]*type="application/json"[^>]*>(.*?)</script>', resp.text, re.S):
                if (
                    "comments__connection" not in script_body
                    and "edge_media_to_parent_comment" not in script_body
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
    except Exception:
        pass

    return records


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
