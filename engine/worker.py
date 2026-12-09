#!/usr/bin/env python3
import argparse
from concurrent.futures import ThreadPoolExecutor, as_completed
import hashlib
import io
import json
import os
import re
import sys
import tempfile
import threading
import time
import urllib.parse
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Dict, List, Optional
import requests

sys.path.insert(0, os.path.abspath(os.path.join(os.path.dirname(__file__), "..")))

try:
    import instaloader  # type: ignore
except ImportError:
    instaloader = None  # type: ignore

try:
    from engine.instagram_client import InstagramClient, parse_cookie_text
    from engine.providers import PythonProviderOrchestrator
    from engine.providers.base import is_allowed_media_url
    from engine.relay_gateway import get_relay_gateway
except ImportError:
    from instagram_client import InstagramClient, parse_cookie_text
    from providers import PythonProviderOrchestrator
    from providers.base import is_allowed_media_url
    from relay_gateway import get_relay_gateway


def emit_engine_log(level: str, tag: str, message: str) -> None:
    try:
        payload = json.dumps(
            {"level": str(level or "I").upper()[:1], "tag": str(tag or "PyWorker"), "message": str(message)},
            ensure_ascii=False,
        )
        sys.stderr.write(f"[ENGINE_LOG] {payload}\n")
        sys.stderr.flush()
    except Exception:
        pass


def build_netscape_cookie_tempfile(session_path: Optional[str]) -> Optional[Path]:
    """Convert raw/JSON session cookie file into a temporary Netscape cookies.txt for yt-dlp."""
    if not session_path or not os.path.exists(session_path):
        return None
    try:
        with open(session_path, "r", encoding="utf-8") as f:
            content = f.read().strip()
        if content.startswith("# Netscape HTTP Cookie File"):
            return Path(session_path)
        cookies = parse_cookie_text(content)
        if not cookies:
            return None
        fd, tmp_name = tempfile.mkstemp(prefix="ig_cookies_", suffix=".txt")
        with os.fdopen(fd, "w", encoding="utf-8") as out:
            out.write("# Netscape HTTP Cookie File\n")
            for k, v in cookies.items():
                out.write(f".instagram.com\tTRUE\t/\tTRUE\t2147483647\t{k}\t{v}\n")
        return Path(tmp_name)
    except Exception:
        return None


def sanitize_identifier(val: Any) -> str:
    """Sanitize identifiers to prevent directory traversal attacks."""
    s = str(val or "")
    sanitized = "".join(c for c in s if c.isalnum() or c in "._-")
    return sanitized.strip("._-") or "unknown"


def extract_avatar_asset_key(url: str) -> str:
    """Extract asset path from CDN URL stripping query parameters."""
    if not url:
        return ""
    try:
        parsed = urllib.parse.urlparse(url)
        return parsed.path
    except Exception:
        return url.split("?")[0]


AVATAR_DHASH_THRESHOLD = 8


def compute_avatar_dhash(img_bytes: bytes) -> Optional[str]:
    """Compute a 64-bit perceptual difference hash (dHash) over a 9x8 grayscale thumbnail."""
    if not img_bytes:
        return None
    try:
        from PIL import Image
        with Image.open(io.BytesIO(img_bytes)) as img:
            gray = img.convert("L").resize((9, 8), Image.Resampling.LANCZOS)
            get_flat = getattr(gray, "get_flattened_data", None)
            pixels = list(get_flat()) if callable(get_flat) else list(gray.getdata())
        bits = 0
        for row in range(8):
            offset = row * 9
            for col in range(8):
                bits = (bits << 1) | (1 if pixels[offset + col] > pixels[offset + col + 1] else 0)
        return f"dhash:{bits:016x}"
    except Exception:
        return None


def dhash_hamming_distance(h1: Optional[str], h2: Optional[str]) -> Optional[int]:
    if not h1 or not h2:
        return None
    if not h1.startswith("dhash:") or not h2.startswith("dhash:"):
        return None
    try:
        v1 = int(h1.split(":", 1)[1], 16)
        v2 = int(h2.split(":", 1)[1], 16)
        return (v1 ^ v2).bit_count()
    except Exception:
        return None


def get_archives_root() -> str:
    env_root = os.environ.get("INSTALOGGER_ARCHIVES_DIR", "").strip()
    if env_root:
        return env_root
    cwd = os.getcwd()
    home = os.environ.get("HOME", "").strip()
    if home and (
        cwd.startswith("/storage/")
        or cwd.startswith("/sdcard/")
        or cwd.startswith("/mnt/sdcard/")
        or cwd.startswith("/mnt/runtime/")
    ):
        return os.path.join(home, ".instalogger", "vault", "archives")
    return "archives"


def ensure_private_dir(path: str) -> None:
    os.makedirs(path, exist_ok=True)
    try:
        os.chmod(path, 0o700)
    except OSError:
        pass
    nomedia = os.path.join(path, ".nomedia")
    if not os.path.exists(nomedia):
        try:
            with open(nomedia, "wb"):
                pass
        except OSError:
            pass


def resolve_archive_fs_path(logical_path: str) -> str:
    clean = (logical_path or "").strip().lstrip("/")
    if clean.startswith("archives/"):
        clean = clean[len("archives/"):]
    return os.path.join(get_archives_root(), clean)


def sync_profile_avatar(profile: Dict[str, Any], session: Optional[requests.Session] = None) -> Optional[str]:
    """Download avatar and preserve historical copies only when visually changed (dHash deduplication)."""
    url = profile.get("profile_pic_url")
    target_id = profile.get("id")
    if not url or not target_id:
        return None

    safe_target_id = sanitize_identifier(target_id)
    archives_root = get_archives_root()
    ensure_private_dir(archives_root)
    profile_dir = os.path.join(archives_root, safe_target_id, "profile")
    ensure_private_dir(os.path.join(archives_root, safe_target_id))
    ensure_private_dir(profile_dir)
    key_file = os.path.join(profile_dir, ".avatar_key")
    current_path = os.path.join(profile_dir, "avatar_current.jpg")
    asset_key = extract_avatar_asset_key(url)

    stored_asset_key = ""
    stored_hash = ""
    stored_rel = ""
    stored_sha = ""
    if os.path.exists(key_file):
        try:
            with open(key_file, "r", encoding="utf-8") as kf:
                parts = kf.read().strip().split("||")
                if len(parts) >= 3:
                    stored_asset_key = parts[0]
                    stored_hash = parts[1]
                    stored_rel = parts[2]
                    stored_sha = parts[3] if len(parts) >= 4 else ""
                    if stored_asset_key == asset_key and os.path.exists(resolve_archive_fs_path(stored_rel)):
                        profile["avatar_hash"] = stored_hash
                        return stored_rel
        except Exception:
            pass

    # Compute baseline dHash from existing avatar_current.jpg if stored hash is legacy sha256
    baseline_dhash = stored_hash if stored_hash.startswith("dhash:") else None
    if baseline_dhash is None and os.path.exists(current_path):
        try:
            with open(current_path, "rb") as ef:
                baseline_dhash = compute_avatar_dhash(ef.read())
        except Exception:
            baseline_dhash = None

    # Validate avatar CDN URL strictly and download WITHOUT Instagram session cookies
    extra_host = get_relay_gateway().get_configured_host()
    if not is_allowed_media_url(url, extra_host=extra_host):
        emit_engine_log("W", "Avatar", f"Avatar sync skipped: disallowed URL host ({url[:80]})")
    else:
        img_bytes: Optional[bytes] = None
        try:
            try:
                from net_transport import build_requests_session
            except ImportError:
                from engine.net_transport import build_requests_session  # type: ignore
            avatar_sess = build_requests_session(category="media_download", is_authenticated=False, source_tag="avatar")
            r = avatar_sess.get(
                url,
                headers={
                    "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
                    "Accept": "image/avif,image/webp,image/*,*/*;q=0.8",
                    "Referer": "https://www.instagram.com/",
                },
                timeout=15,
                allow_redirects=True,
            )
            if r.status_code == 200 and len(r.content) > 128:
                if not is_allowed_media_url(r.url, extra_host=extra_host):
                    raise ValueError("Avatar redirect target disallowed")
                img_bytes = r.content
            else:
                emit_engine_log("W", "Avatar", f"Avatar HTTP {r.status_code} via requests, trying curl fallback")
        except Exception as e:
            emit_engine_log("W", "Avatar", f"Avatar requests fetch failed ({e}), trying curl fallback")

        if img_bytes is None:
            try:
                import shutil as _shutil
                import subprocess as _subprocess
                if _shutil.which("curl"):
                    try:
                        from net_transport import get_cli_proxy_args
                    except ImportError:
                        from engine.net_transport import get_cli_proxy_args  # type: ignore
                    px_args = get_cli_proxy_args("curl", category="media_download", is_authenticated=False)
                    cmd = [
                        "curl", "-sSL", "--http2", "--max-time", "15",
                        *px_args,
                        "-H", "User-Agent: Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
                        "-H", "Accept: image/avif,image/webp,image/*,*/*;q=0.8",
                        "-H", "Referer: https://www.instagram.com/",
                        url,
                    ]
                    proc = _subprocess.run(cmd, capture_output=True, timeout=18)
                    if proc.returncode == 0 and proc.stdout and len(proc.stdout) > 128:
                        img_bytes = proc.stdout
            except Exception as e:
                emit_engine_log("W", "Avatar", f"Avatar curl fallback failed: {e}")

        if img_bytes:
            try:
                raw_sha = hashlib.sha256(img_bytes).hexdigest()
                cand_dhash = compute_avatar_dhash(img_bytes)
                effective_hash = cand_dhash or raw_sha

                # 1. Exact SHA-256 match against previous avatar
                same_bytes = bool(stored_sha and raw_sha == stored_sha) or (stored_hash == raw_sha)
                # 2. Perceptual visual match (CDN URL rotation / JPEG re-encoding immunity)
                dist = dhash_hamming_distance(baseline_dhash, cand_dhash)
                same_visual = dist is not None and dist <= AVATAR_DHASH_THRESHOLD

                if (same_bytes or same_visual) and stored_rel and os.path.exists(resolve_archive_fs_path(stored_rel)):
                    stable_hash = baseline_dhash or effective_hash
                    profile["avatar_hash"] = stable_hash
                    try:
                        with open(key_file, "w", encoding="utf-8") as kf:
                            kf.write(f"{asset_key}||{stable_hash}||{stored_rel}||{raw_sha}")
                    except Exception:
                        pass
                    return stored_rel

                # Visually distinct new avatar -> persist historical copy
                now_str = datetime.now(timezone.utc).strftime("%Y-%m-%d_%H-%M-%S")
                history_filename = f"avatar_{now_str}.jpg"
                history_path = os.path.join(profile_dir, history_filename)

                with open(history_path, "wb") as f:
                    f.write(img_bytes)
                with open(current_path, "wb") as f:
                    f.write(img_bytes)

                profile["avatar_hash"] = effective_hash
                rel_path = f"archives/{safe_target_id}/profile/{history_filename}"
                with open(key_file, "w", encoding="utf-8") as kf:
                    kf.write(f"{asset_key}||{effective_hash}||{rel_path}||{raw_sha}")
                emit_engine_log("I", "Avatar", f"Archived avatar {rel_path} ({len(img_bytes)} bytes)")
                return rel_path
            except Exception as e:
                emit_engine_log("W", "Avatar", f"Avatar save error: {e}")

    if stored_rel and os.path.exists(resolve_archive_fs_path(stored_rel)):
        if baseline_dhash or stored_hash:
            profile["avatar_hash"] = baseline_dhash or stored_hash
        return stored_rel
    if os.path.exists(current_path):
        if baseline_dhash:
            profile["avatar_hash"] = baseline_dhash
        return f"archives/{safe_target_id}/profile/avatar_current.jpg"
    return None


def parse_profile_metadata(user_data: Dict[str, Any]) -> Dict[str, Any]:
    """Extract normalized profile fields from Instagram user object."""
    media_edge = user_data.get("edge_owner_to_timeline_media") or {}
    media_count = media_edge.get("count") if media_edge.get("count") is not None else user_data.get("media_count", 0)
    followed_by = user_data.get("edge_followed_by") or {}
    followers_count = followed_by.get("count") if followed_by.get("count") is not None else user_data.get("follower_count", 0)
    follow = user_data.get("edge_follow") or {}
    following_count = follow.get("count") if follow.get("count") is not None else user_data.get("following_count", 0)
    profile_pic = (
        (user_data.get("hd_profile_pic_url_info") or {}).get("url")
        or user_data.get("profile_pic_url_hd")
        or user_data.get("profile_pic_url")
        or ""
    )
    latest_reel_sec = int(user_data.get("latest_reel_media") or 0)
    latest_story_at = latest_reel_sec * 1000 if latest_reel_sec > 0 and latest_reel_sec < 10_000_000_000 else latest_reel_sec

    prof = {
        "id": str(user_data.get("pk") or user_data.get("id") or ""),
        "username": str(user_data.get("username", "")),
        "full_name": str(user_data.get("full_name", "")),
        "biography": str(user_data.get("biography", "")),
        "is_private": bool(user_data.get("is_private", False)),
        "followed_by_viewer": bool(user_data.get("followed_by_viewer", False)),
        "media_count": int(media_count or 0),
        "followers_count": int(followers_count or 0),
        "following_count": int(following_count or 0),
        "latest_story_at": int(latest_story_at),
        "profile_pic_url": str(profile_pic),
    }

    raw_state = f"{prof['username']}|{prof['full_name']}|{prof['biography']}|{prof['is_private']}|{prof['followers_count']}|{prof['following_count']}|{prof['media_count']}"
    prof["profile_hash"] = hashlib.sha256(raw_state.encode("utf-8")).hexdigest()
    return prof


def parse_posts_blitz(node: Dict[str, Any]) -> Dict[str, Any]:
    """Extract normalized media metadata and signed CDN URL from a post/reel node."""
    shortcode = str(node.get("shortcode") or node.get("code") or node.get("id") or "")
    vids = node.get("video_versions") or []
    imgs = (node.get("image_versions2") or {}).get("candidates") or []
    is_video = bool(node.get("is_video", False)) or node.get("media_type") == 2 or bool(vids)
    media_type = "reel" if is_video else "post"

    video_url = node.get("video_url") or (vids[0].get("url") if vids and isinstance(vids[0], dict) else "")
    display_url = (
        node.get("display_url")
        or node.get("display_uri")
        or node.get("thumbnail_src")
        or (imgs[0].get("url") if imgs and isinstance(imgs[0], dict) else "")
        or ""
    )
    cdn_url = video_url if (is_video and video_url) else display_url

    caption = ""
    cap_obj = node.get("caption")
    if isinstance(cap_obj, dict) and cap_obj.get("text"):
        caption = str(cap_obj.get("text") or "")
    else:
        caption_edges = (node.get("edge_media_to_caption") or {}).get("edges", [])
        if caption_edges and isinstance(caption_edges, list):
            caption = str(caption_edges[0].get("node", {}).get("text", "") or "")

    timestamp = int(node.get("taken_at_timestamp") or node.get("taken_at") or int(time.time()))

    # Extract all carousel slides when present (carousel_media or edge_sidecar_to_children)
    slides: List[Dict[str, Any]] = []
    carousel_raw = node.get("carousel_media") or []
    sidecar_edges = (node.get("edge_sidecar_to_children") or {}).get("edges") or []
    if isinstance(carousel_raw, list) and len(carousel_raw) > 1:
        for idx, cm in enumerate(carousel_raw):
            if not isinstance(cm, dict):
                continue
            cm_vids = cm.get("video_versions") or []
            cm_imgs = (cm.get("image_versions2") or {}).get("candidates") or []
            cm_is_vid = bool(cm_vids) or cm.get("media_type") == 2
            cm_url = (cm_vids[0].get("url") if cm_vids and isinstance(cm_vids[0], dict) else "") or (
                cm_imgs[0].get("url") if cm_imgs and isinstance(cm_imgs[0], dict) else ""
            )
            if cm_url:
                slides.append({
                    "position": idx,
                    "media_type": "video" if cm_is_vid else "image",
                    "cdn_url": cm_url,
                })
    elif isinstance(sidecar_edges, list) and len(sidecar_edges) > 1:
        for idx, edge in enumerate(sidecar_edges):
            sn = edge.get("node") if isinstance(edge, dict) else None
            if not isinstance(sn, dict):
                continue
            sn_is_vid = bool(sn.get("is_video", False))
            sn_url = (sn.get("video_url") if sn_is_vid else None) or sn.get("display_url") or sn.get("display_uri") or ""
            if sn_url:
                slides.append({
                    "position": idx,
                    "media_type": "video" if sn_is_vid else "image",
                    "cdn_url": sn_url,
                })

    return {
        "id": f"{media_type}_{shortcode}",
        "shortcode": shortcode,
        "media_type": media_type,
        "cdn_url": cdn_url,
        "caption": caption,
        "posted_at": timestamp,
        "slides": slides,
        "dimensions": {
            "height": (node.get("dimensions") or {}).get("height", 0),
            "width": (node.get("dimensions") or {}).get("width", 0),
        },
    }


def action_check_profile(target: str, session_path: Optional[str]):
    client = InstagramClient(session_path)
    res = client.fetch_web_profile(target)
    if res.get("status") != "ok":
        print(json.dumps(res))
        return

    user_data = res.get("data", {}).get("user")
    if not user_data:
        print(json.dumps({"status": "error", "message": "User data not found in response"}))
        return

    profile = parse_profile_metadata(user_data)
    avatar_rel = sync_profile_avatar(profile, client.session)
    profile["profile_pic_path"] = avatar_rel
    print(json.dumps({"status": "ok", "profile": profile}))


def action_archive_blitz(target: str, output_dir: str, session_path: Optional[str], limit: int = 24):
    """Phase 1 Blitz: Quickly extract all media metadata & CDN URLs without waiting for downloads."""
    client = InstagramClient(session_path)
    res = client.fetch_web_profile(target)
    if res.get("status") != "ok":
        print(json.dumps(res))
        return

    user_data = res.get("data", {}).get("user", {})
    profile = parse_profile_metadata(user_data)
    avatar_rel = sync_profile_avatar(profile, client.session)
    profile["profile_pic_path"] = avatar_rel

    effective_limit = 5000 if limit <= 0 else max(1, min(limit, 5000))
    timeline_obj = user_data.get("edge_owner_to_timeline_media") or {}
    media_edges = list(timeline_obj.get("edges") or [])
    initial_end_cursor = (timeline_obj.get("page_info") or {}).get("end_cursor")
    expected_posts = int(profile.get("media_count") or 0)
    desired_posts = min(effective_limit, expected_posts) if expected_posts > 0 else effective_limit

    if (not media_edges or len(media_edges) < desired_posts) and (
        not profile.get("is_private") or profile.get("followed_by_viewer")
    ):
        already_codes = {
            str((e.get("node") or {}).get("shortcode") or (e.get("node") or {}).get("code") or "").strip()
            for e in media_edges
            if isinstance(e, dict)
        }
        already_codes.discard("")
        extra_edges = client.fetch_user_posts(
            profile["username"],
            profile.get("id"),
            limit=desired_posts,
            initial_end_cursor=initial_end_cursor,
            already_seen=already_codes,
        )
        if extra_edges:
            media_edges = media_edges + list(extra_edges)

    items = []
    seen_shortcodes = set()

    for edge in media_edges:
        if len(items) >= effective_limit:
            break
        node = edge.get("node", {})
        item = parse_posts_blitz(node)
        if not item["shortcode"] or item["shortcode"] in seen_shortcodes:
            continue
        seen_shortcodes.add(item["shortcode"])
        item["target_id"] = profile["id"]
        item["relative_file_path"] = f"archives/{profile['id']}/{item['media_type']}s/{item['shortcode']}.{'mp4' if item['media_type'] == 'reel' else 'jpg'}"
        items.append(item)

    post_items_count = len(seen_shortcodes)
    posts_authoritative = bool(
        expected_posts > 0
        and effective_limit >= expected_posts
        and post_items_count >= expected_posts
    )

    # Extract active 24h stories and highlights when profile is public or followed by viewer
    stories_authoritative = False
    highlights_authoritative = False
    if not profile.get("is_private") or profile.get("followed_by_viewer"):
        try:
            active_stories = client.fetch_active_user_stories(profile["id"], profile["username"])
            # Never treat partial Desktop SSR or unverified fetches as authoritative for vanish detection
            stories_authoritative = bool(getattr(client, "last_stories_authoritative", False))
            for story in active_stories:
                story_id = sanitize_identifier(story.get("id") or str(int(time.time())))
                ext = "mp4" if story.get("media_type") == "video" else "jpg"
                items.append({
                    "id": f"story_{story_id}",
                    "shortcode": story_id,
                    "media_type": "story",
                    "highlight_title": None,
                    "cdn_url": story.get("cdn_url") or "",
                    "caption": f"Story: @{profile['username']}",
                    "posted_at": story.get("taken_at") or int(time.time()),
                    "target_id": profile["id"],
                    "relative_file_path": f"archives/{profile['id']}/stories/{story_id}.{ext}",
                    "dimensions": story.get("dimensions", {}),
                })
        except Exception as e:
            sys.stderr.write(f"Active story blitz error: {e}\n")

        try:
            hl_trays = client.fetch_user_highlights(
                profile["id"],
                username=profile["username"],
                is_private=bool(profile.get("is_private", False)),
            )
            highlights_authoritative = bool(getattr(client, "last_highlights_authoritative", False))
            for tray in hl_trays:
                tray_title_raw = str(tray.get("title") or "Highlight").strip() or "Highlight"
                tray_title = sanitize_identifier(tray_title_raw)
                stories = client.fetch_highlight_stories(tray["id"])
                for story in stories:
                    story_id = sanitize_identifier(story.get("id") or str(int(time.time())))
                    ext = "mp4" if story.get("media_type") == "video" else "jpg"
                    items.append({
                        "id": f"highlight_{story_id}",
                        "shortcode": story_id,
                        "media_type": "highlight",
                        "highlight_title": tray_title_raw,
                        "cdn_url": story.get("cdn_url") or "",
                        "caption": f"Highlight: {tray_title_raw}",
                        "posted_at": story.get("taken_at") or int(time.time()),
                        "target_id": profile["id"],
                        "relative_file_path": f"archives/{profile['id']}/highlights/{tray_title}/{story_id}.{ext}",
                        "dimensions": story.get("dimensions", {}),
                    })
        except Exception as e:
            sys.stderr.write(f"Highlight blitz error: {e}\n")

    print(json.dumps({
        "status": "ok",
        "profile": profile,
        "items": items,
        "count": len(items),
        "posts_authoritative": posts_authoritative,
        "stories_authoritative": stories_authoritative,
        "highlights_authoritative": highlights_authoritative,
    }))


def _hydrate_one_item(
    orchestrator: PythonProviderOrchestrator,
    target_id: str,
    output_dir: str,
    item: Dict[str, Any],
    cookie_path: Optional[Path],
    sha_index: Dict[str, str],
    sha_lock: threading.Lock,
) -> Dict[str, Any]:
    t0 = time.monotonic()
    cdn_url = item.get("cdn_url") or ""
    shortcode = item.get("shortcode") or item.get("id") or "item"
    media_type = item.get("media_type") or "post"
    item_id = item.get("id") or f"{media_type}_{shortcode}"
    rel_path = item.get("relative_file_path", "")
    sub_rel = re.sub(r"^/?archives/[^/]+/", "", rel_path).lstrip("/\\")
    base_out = Path(output_dir).resolve()
    dest_path = (base_out / sub_rel).resolve()
    try:
        dest_path.relative_to(base_out)
    except ValueError:
        return {
            "ok": False,
            "id": item_id,
            "shortcode": shortcode,
            "media_type": media_type,
            "provider": "path_rejected",
            "actual_path": rel_path,
            "file_size": 0,
            "speed_bps": 0,
            "error": "Destination path escapes output directory",
        }
    ensure_private_dir(str(dest_path.parent))

    # Check if either target path or alternate extension already exists
    existing_file: Optional[Path] = None
    for cand in (dest_path, dest_path.with_suffix(".mp4"), dest_path.with_suffix(".jpg")):
        if cand.exists() and cand.stat().st_size > 0:
            existing_file = cand
            break

    provider_used = "cached"
    asset_records: List[Dict[str, Any]] = []
    ok = True
    actual_file: Optional[Path] = existing_file

    if existing_file is None:
        with sha_lock:
            local_sha = dict(sha_index)
        ok, provider_used, asset_records = orchestrator.hydrate_item(
            shortcode=shortcode,
            media_type_hint=media_type,
            dest_path=dest_path,
            cdn_url=cdn_url,
            cookie_file=cookie_path,
            sha_index=local_sha,
        )
        if ok:
            with sha_lock:
                sha_index.update(local_sha)
            if asset_records:
                actual_file = Path(asset_records[0]["file_path"])
        else:
            actual_file = None

    file_size = actual_file.stat().st_size if (actual_file and actual_file.exists()) else 0
    elapsed = max(time.monotonic() - t0, 0.01)
    speed_bps = int(file_size / elapsed) if (file_size > 0 and provider_used != "cached") else 0

    actual_rel = rel_path
    if actual_file and actual_file.exists():
        try:
            rel_from_vault = os.path.relpath(str(actual_file), get_archives_root()).replace("\\", "/")
            if not rel_from_vault.startswith(".."):
                actual_rel = f"archives/{rel_from_vault}"
            else:
                actual_rel = os.path.relpath(str(actual_file), os.getcwd()).replace("\\", "/")
        except Exception:
            actual_rel = rel_path

    # Save sidecar caption & metadata
    if ok and actual_file:
        base_no_ext = os.path.splitext(str(actual_file))[0]
        caption = item.get("caption", "")
        if caption:
            try:
                with open(f"{base_no_ext}_caption.txt", "w", encoding="utf-8") as f_cap:
                    f_cap.write(caption)
            except Exception:
                pass
        enriched_meta = dict(item)
        enriched_meta["provider"] = provider_used
        enriched_meta["relative_file_path"] = actual_rel
        if asset_records:
            enriched_meta["assets"] = asset_records
        try:
            with open(f"{base_no_ext}_meta.json", "w", encoding="utf-8") as f_meta:
                json.dump(enriched_meta, f_meta, indent=2, ensure_ascii=False)
        except Exception:
            pass

    return {
        "ok": ok,
        "id": item_id,
        "shortcode": shortcode,
        "media_type": media_type,
        "provider": provider_used,
        "actual_path": actual_rel,
        "file_size": file_size,
        "speed_bps": speed_bps,
        "error": None if ok else provider_used,
    }


def action_hydrate_single(
    target_id: str,
    item_id: str,
    shortcode: str,
    media_type: str,
    cdn_url: str,
    rel_path: str,
    output_dir: str,
    caption: str = "",
    cookie_file: Optional[str] = None,
    quality: str = "BEST",
    yt_dlp_enabled: bool = True,
):
    """Hydrate a single media item cleanly (used by Rust parallel DownloadManager)."""
    tmp_cookie = build_netscape_cookie_tempfile(cookie_file)
    try:
        orchestrator = PythonProviderOrchestrator(
            yt_dlp_enabled=yt_dlp_enabled,
            quality_preset=quality,
        )
        sha_index_file = Path(output_dir) / ".sha256_index.json"
        sha_index: Dict[str, str] = {}
        if sha_index_file.exists():
            try:
                sha_index = json.loads(sha_index_file.read_text(encoding="utf-8"))
            except Exception:
                sha_index = {}

        res = _hydrate_one_item(
            orchestrator=orchestrator,
            target_id=target_id,
            output_dir=output_dir,
            item={
                "id": item_id,
                "shortcode": shortcode,
                "media_type": media_type,
                "cdn_url": cdn_url,
                "relative_file_path": rel_path,
                "caption": caption,
            },
            cookie_path=tmp_cookie,
            sha_index=sha_index,
            sha_lock=threading.Lock(),
        )
        try:
            sha_index_file.parent.mkdir(parents=True, exist_ok=True)
            sha_index_file.write_text(json.dumps(sha_index, indent=2), encoding="utf-8")
        except Exception:
            pass
        print(json.dumps({"status": "ok" if res["ok"] else "error", **res}), flush=True)
    finally:
        if tmp_cookie and cookie_file and str(tmp_cookie) != str(cookie_file):
            try:
                tmp_cookie.unlink(missing_ok=True)
            except Exception:
                pass


def action_hydrate_assets(
    target_id: str,
    input_json: str,
    output_dir: str,
    cookie_file: Optional[str] = None,
    workers: int = 4,
    quality: str = "BEST",
    yt_dlp_enabled: bool = True,
):
    """Phase 2 Hydration: Parallel Multi-Provider download (yt-dlp + gallery-dl + HTTP) with SHA-256 deduplication."""
    if not os.path.exists(input_json):
        print(json.dumps({"status": "error", "message": f"Input file not found: {input_json}"}))
        return

    with open(input_json, "r", encoding="utf-8") as f:
        data = json.load(f)

    items = data.get("items", [])
    total = len(items)
    downloaded = 0
    total_bytes = 0
    max_workers = max(1, min(int(workers or 4), 10))

    tmp_cookie = build_netscape_cookie_tempfile(cookie_file)
    try:
        orchestrator = PythonProviderOrchestrator(
            yt_dlp_enabled=yt_dlp_enabled,
            quality_preset=quality,
        )
        sha_index_file = Path(output_dir) / ".sha256_index.json"
        sha_index: Dict[str, str] = {}
        if sha_index_file.exists():
            try:
                sha_index = json.loads(sha_index_file.read_text(encoding="utf-8"))
            except Exception:
                sha_index = {}
        sha_lock = threading.Lock()
        completed_count = 0

        with ThreadPoolExecutor(max_workers=max_workers) as pool:
            futures = [
                pool.submit(
                    _hydrate_one_item,
                    orchestrator,
                    target_id,
                    output_dir,
                    item,
                    tmp_cookie,
                    sha_index,
                    sha_lock,
                )
                for item in items
            ]
            for fut in as_completed(futures):
                completed_count += 1
                res = fut.result()
                if res["ok"]:
                    downloaded += 1
                    total_bytes += res["file_size"]
                    print(json.dumps({
                        "status": "progress",
                        "current": completed_count,
                        "total": total,
                        "id": res["id"],
                        "shortcode": res["shortcode"],
                        "media_type": res["media_type"],
                        "provider": res["provider"],
                        "actual_path": res["actual_path"],
                        "file_size": res["file_size"],
                        "speed_bps": res["speed_bps"],
                    }), flush=True)
                else:
                    print(json.dumps({
                        "status": "warning",
                        "current": completed_count,
                        "total": total,
                        "id": res["id"],
                        "shortcode": res["shortcode"],
                        "message": f"Hydration failed for {res['shortcode']}: {res['error']}",
                    }), flush=True)

        try:
            sha_index_file.parent.mkdir(parents=True, exist_ok=True)
            sha_index_file.write_text(json.dumps(sha_index, indent=2), encoding="utf-8")
        except Exception:
            pass

        print(json.dumps({
            "status": "completed",
            "total_items": total,
            "downloaded_items": downloaded,
            "bytes_downloaded": total_bytes,
        }), flush=True)
    finally:
        if tmp_cookie and cookie_file and str(tmp_cookie) != str(cookie_file):
            try:
                tmp_cookie.unlink(missing_ok=True)
            except Exception:
                pass


def action_fetch_relationships(
    target: str,
    target_id: Optional[str],
    session_path: Optional[str],
    limit: int = 500,
):
    """Fetch paginated followers and following lists for a target profile."""
    client = InstagramClient(session_path)
    uid = str(target_id or "").strip()
    if not uid.isdigit():
        res = client.fetch_web_profile(target)
        if res.get("status") == "ok":
            uid = str((res.get("data") or {}).get("user", {}).get("id") or "")
    if not uid.isdigit():
        print(json.dumps({
            "status": "error",
            "message": "Numeric user ID could not be resolved",
            "followers": [],
            "following": [],
            "has_session": client.has_session,
        }))
        return

    followers = client.fetch_followers_list(uid, username=target, limit=limit)
    following = client.fetch_following_list(uid, username=target, limit=limit)
    print(json.dumps({
        "status": "ok",
        "target_id": uid,
        "has_session": client.has_session,
        "followers": followers,
        "following": following,
    }))


def action_fetch_comments(
    shortcode: str,
    session_path: Optional[str],
    limit: int = 200,
):
    """Extract threaded comments for a post/reel via comments_extractor with full diagnostics."""
    try:
        try:
            from engine.comments_extractor import extract_comments_with_meta
        except ImportError:
            from comments_extractor import extract_comments_with_meta
        cookies: Dict[str, str] = {}
        if session_path and os.path.exists(session_path):
            with open(session_path, "r", encoding="utf-8", errors="ignore") as f:
                cookies = parse_cookie_text(f.read())
        emit_engine_log(
            "I",
            "PyWorker",
            f"action_fetch_comments({shortcode}) limit={limit} has_session={bool(cookies.get('sessionid'))}",
        )
        res = extract_comments_with_meta(shortcode=shortcode, cookies=cookies, max_comments=limit)
        records = res.get("comments") or []
        out = [
            {
                "id": r.comment_id,
                "post_id": r.shortcode,
                "parent_comment_id": r.parent_comment_id,
                "author_username": r.author_username,
                "author_full_name": r.author_full_name,
                "is_verified": bool(r.is_verified),
                "text": r.text,
                "like_count": int(r.like_count),
                "reply_count": int(r.reply_count),
                "created_at": r.created_at,
                "collection_status": r.collection_status,
                "media_key": r.media_key,
                "media_type": r.media_type,
                "media_url": r.media_url,
                "media_preview_url": r.media_preview_url,
                "media_width": int(r.media_width or 0),
                "media_height": int(r.media_height or 0),
                "media_title": r.media_title,
            }
            for r in records
        ]
        print(json.dumps({
            "status": "ok",
            "shortcode": shortcode,
            "comments": out,
            "count": len(out),
            "source": res.get("source", "none"),
            "diagnostics": res.get("diagnostics", []),
            "error_message": res.get("error_message"),
        }))
    except Exception as e:
        emit_engine_log("E", "PyWorker", f"action_fetch_comments({shortcode}) crashed: {e}")
        print(json.dumps({
            "status": "error",
            "message": str(e),
            "comments": [],
            "count": 0,
            "source": "error",
            "diagnostics": [],
            "error_message": str(e),
        }))


def action_check_highlights(target: str, output_dir: str, session_path: Optional[str]):
    """Traverse and extract highlight collections using multi-tier InstagramClient (gateway + SSR + REST + GraphQL + Instaloader)."""
    client = InstagramClient(session_path)
    try:
        prof_res = client.fetch_web_profile(target)
        if prof_res.get("status") != "ok":
            print(json.dumps({"status": "error", "message": prof_res.get("message") or "Profile lookup failed"}))
            return
        user_data = (prof_res.get("data") or {}).get("user") or {}
        profile = parse_profile_metadata(user_data)
        uid = profile.get("id") or ""
        clean_user = profile.get("username") or target.strip().lstrip("@").lower()
        safe_uid = sanitize_identifier(uid or clean_user)

        trays = client.fetch_user_highlights(
            uid,
            username=clean_user,
            is_private=bool(profile.get("is_private", False)),
        )
        highlights_data = []
        for tray in trays:
            raw_title = str(tray.get("title") or "Highlight").strip() or "Highlight"
            safe_title = sanitize_identifier(raw_title)
            stories = client.fetch_highlight_stories(str(tray.get("id") or ""))
            items = []
            for st in stories:
                st_id = sanitize_identifier(st.get("id") or str(int(time.time())))
                is_vid = st.get("media_type") == "video"
                taken_at = int(st.get("taken_at") or int(time.time()))
                dt_str = datetime.fromtimestamp(taken_at, tz=timezone.utc).strftime("%Y-%m-%d_%H-%M-%S")
                items.append({
                    "id": f"highlight_{st_id}",
                    "shortcode": st_id,
                    "media_type": "highlight",
                    "highlight_title": raw_title,
                    "cdn_url": st.get("cdn_url") or "",
                    "posted_at": taken_at,
                    "relative_file_path": f"archives/{safe_uid}/highlights/{safe_title}/{dt_str}_{st_id}.{'mp4' if is_vid else 'jpg'}",
                })
            highlights_data.append({
                "id": tray.get("id"),
                "title": raw_title,
                "cover_url": tray.get("cover_url") or "",
                "count": len(items),
                "items": items,
            })

        print(json.dumps({
            "status": "ok",
            "highlights": highlights_data,
            "total_highlights": len(highlights_data),
        }))
    except Exception as e:
        print(json.dumps({"status": "error", "message": f"Failed to fetch highlights: {e}"}))


def _extract_reposts_from_obj(obj, target_username: str, out: list, seen: set, meta_flags: Optional[dict] = None):
    """Recursively collect media/repost nodes from Instagram JSON payloads without downloading media."""
    if isinstance(obj, list):
        for item in obj:
            _extract_reposts_from_obj(item, target_username, out, seen, meta_flags)
        return
    if not isinstance(obj, dict):
        return

    if meta_flags is not None:
        page_info = obj.get("page_info")
        if isinstance(page_info, dict) and "has_next_page" in page_info:
            if page_info.get("has_next_page") is True:
                meta_flags["has_more_pages"] = True
            elif page_info.get("has_next_page") is False:
                meta_flags["saw_explicit_end"] = True
        if "more_available" in obj:
            if obj.get("more_available") is True:
                meta_flags["has_more_pages"] = True
            elif obj.get("more_available") is False:
                meta_flags["saw_explicit_end"] = True

    node = obj.get("media") if isinstance(obj.get("media"), dict) else obj.get("node") if isinstance(obj.get("node"), dict) else obj
    if isinstance(node, dict):
        code = node.get("code") or node.get("shortcode")
        if isinstance(code, str) and 5 <= len(code) <= 32 and code not in seen:
            has_media_signals = any(
                k in node
                for k in ("image_versions2", "display_url", "thumbnail_src", "media_type", "video_versions", "product_type", "__typename")
            )
            if has_media_signals:
                seen.add(code)
                user_obj = node.get("user") or node.get("owner") or {}
                author_user = str(user_obj.get("username") or "").strip().lower()
                author_name = str(user_obj.get("full_name") or "").strip()

                media_type_raw = node.get("media_type")
                typename = str(node.get("__typename") or "").lower()
                product_type = str(node.get("product_type") or "").lower()
                if product_type == "clips" or "reel" in typename or "clip" in product_type:
                    mtype = "reel"
                elif media_type_raw == 2 or node.get("is_video") or "video" in typename:
                    mtype = "video"
                elif media_type_raw == 8 or "sidecar" in typename or node.get("carousel_media"):
                    mtype = "carousel"
                else:
                    mtype = "image"

                thumb = str(node.get("display_url") or node.get("thumbnail_src") or "").strip()
                if not thumb:
                    candidates = (node.get("image_versions2") or {}).get("candidates") or []
                    if isinstance(candidates, list) and candidates:
                        thumb = str(candidates[0].get("url") or "").strip()

                caption_text = ""
                cap = node.get("caption")
                if isinstance(cap, dict):
                    caption_text = str(cap.get("text") or "").strip()
                elif isinstance(cap, str):
                    caption_text = cap.strip()
                elif isinstance(node.get("edge_media_to_caption"), dict):
                    edges = node["edge_media_to_caption"].get("edges") or []
                    if edges and isinstance(edges[0], dict):
                        caption_text = str((edges[0].get("node") or {}).get("text") or "").strip()

                ts = node.get("taken_at") or node.get("taken_at_timestamp") or obj.get("reposted_at") or int(time.time())
                try:
                    ts_int = int(ts)
                except Exception:
                    ts_int = int(time.time())

                like_count = node.get("like_count")
                if like_count is None and isinstance(node.get("edge_media_preview_like"), dict):
                    like_count = node["edge_media_preview_like"].get("count")
                if like_count is None and isinstance(node.get("edge_liked_by"), dict):
                    like_count = node["edge_liked_by"].get("count")
                try:
                    like_count_int = max(0, int(like_count or 0))
                except Exception:
                    like_count_int = 0

                comment_count = node.get("comment_count")
                if comment_count is None and isinstance(node.get("edge_media_to_comment"), dict):
                    comment_count = node["edge_media_to_comment"].get("count")
                try:
                    comment_count_int = max(0, int(comment_count or 0))
                except Exception:
                    comment_count_int = 0

                media_id = str(node.get("pk") or node.get("id") or code)
                out.append({
                    "original_shortcode": code,
                    "original_media_id": media_id,
                    "original_author_username": author_user,
                    "original_author_full_name": author_name,
                    "media_type": mtype,
                    "caption": caption_text[:2000],
                    "thumbnail_url": thumb,
                    "reposted_at": ts_int,
                    "is_own_post": bool(author_user and author_user == target_username.lower()),
                    "like_count": like_count_int,
                    "comment_count": comment_count_int,
                })

    for val in obj.values():
        if isinstance(val, (dict, list)):
            _extract_reposts_from_obj(val, target_username, out, seen, meta_flags)


def action_fetch_reposts(target: str, session_path: Optional[str], limit: int = 60):
    """Metadata-only indexer for https://www.instagram.com/<target>/reposts/ (ZERO media downloads)."""
    import re
    import urllib.request

    clean_target = target.strip().lstrip("@").lower()
    cookies = {}
    if session_path and os.path.exists(session_path):
        try:
            with open(session_path, "r", encoding="utf-8", errors="ignore") as f:
                cookies = parse_cookie_text(f.read())
        except Exception:
            cookies = {}

    cookie_header = "; ".join(f"{k}={v}" for k, v in cookies.items() if k and v)
    ua = (
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        if not cookie_header
        else "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    )
    headers = {
        "User-Agent": ua,
        "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
        "Accept-Language": "en-US,en;q=0.9",
        "X-IG-App-ID": "936619743392459",
    }
    if cookie_header:
        headers["Cookie"] = cookie_header
    if cookies.get("csrftoken"):
        headers["X-CSRFToken"] = cookies["csrftoken"]

    items = []
    seen = set()
    authoritative = False
    is_private = False
    has_more_pages = False
    confirmed_empty = False
    meta_flags = {"has_more_pages": False, "saw_explicit_end": False}

    try:
        try:
            from net_transport import build_requests_session
        except ImportError:
            from engine.net_transport import build_requests_session  # type: ignore
        url = f"https://www.instagram.com/{clean_target}/reposts/"
        repost_sess = build_requests_session(
            category="instagram_api",
            is_authenticated=bool(cookies.get("sessionid")),
            source_tag="reposts",
        )
        resp = repost_sess.get(url, headers=headers, timeout=18, allow_redirects=True)
        final_url = str(resp.url or url).lower()
        html = resp.text or ""

        lower_html = html.lower()
        is_login_wall = (
            "/accounts/login" in final_url
            or "login_and_signup_page" in lower_html
            or ("\"viewer\":null" in lower_html and "log in to instagram" in lower_html)
        )
        if "this account is private" in lower_html or '"is_private":true' in lower_html:
            if '"followed_by_viewer":true' not in lower_html:
                is_private = True

        # Extract embedded JSON script payloads (Relay/GraphQL/SSR)
        used_structured_json = False
        for script_body in re.findall(r'<script[^>]*type="application/json"[^>]*>(.*?)</script>', html, re.S):
            if "repost" not in script_body.lower() and "shortcode" not in script_body.lower() and '"code":' not in script_body:
                continue
            try:
                parsed = json.loads(script_body)
                before_len = len(items)
                _extract_reposts_from_obj(parsed, clean_target, items, seen, meta_flags)
                if len(items) > before_len:
                    used_structured_json = True
            except Exception:
                continue

        # Lightweight anchor fallback for /p/CODE or /reel/CODE when JSON is omitted
        used_anchor_fallback = False
        if not items and not is_private and not is_login_wall:
            for kind, code in re.findall(r'/(p|reel|tv)/([A-Za-z0-9_-]{6,20})/?', html):
                if code in seen:
                    continue
                seen.add(code)
                used_anchor_fallback = True
                items.append({
                    "original_shortcode": code,
                    "original_media_id": code,
                    "original_author_username": "",
                    "original_author_full_name": "",
                    "media_type": "reel" if kind == "reel" else "image",
                    "caption": "",
                    "thumbnail_url": "",
                    "reposted_at": int(time.time()),
                    "is_own_post": False,
                    "like_count": 0,
                    "comment_count": 0,
                })
                if len(items) >= limit:
                    break

        empty_markers = (
            "no reposts yet",
            "no reposts",
            "henüz yeniden paylaşım yok",
            "hələ repost yoxdur",
            "нет репостов",
            "aún no hay publicaciones compartidas",
            "noch keine reposts",
            "aucune republication",
            "暂无转发",
        )
        confirmed_empty = (not is_private and not is_login_wall and len(items) == 0 and any(m in lower_html for m in empty_markers))
        has_more_pages = bool(meta_flags["has_more_pages"] or len(items) >= limit or used_anchor_fallback)

        # CRITICAL: Single SSR HTML responses frequently omit reposts or return only page 1.
        # Only mark authoritative when we either saw an explicit empty-reposts banner OR
        # parsed structured JSON that explicitly signaled page_info.has_next_page == False / more_available == False.
        if not is_private and not is_login_wall and not has_more_pages:
            if confirmed_empty or (used_structured_json and meta_flags["saw_explicit_end"] and len(items) > 0):
                authoritative = True

        print(json.dumps({
            "status": "ok",
            "target": clean_target,
            "is_private": is_private,
            "authoritative": authoritative,
            "has_more_pages": has_more_pages,
            "confirmed_empty": confirmed_empty,
            "items": items[:limit],
            "count": min(len(items), limit),
        }))
    except Exception as e:
        print(json.dumps({
            "status": "error",
            "target": clean_target,
            "is_private": is_private,
            "authoritative": False,
            "has_more_pages": True,
            "confirmed_empty": False,
            "items": [],
            "count": 0,
            "message": str(e),
        }))


def action_resolve_repost_media(
    shortcode: str,
    media_type: str,
    session_path: Optional[str],
    cache_dir: str,
    should_cache: bool,
    quality: str = "BEST",
):
    """On-demand resolver for a single repost (invoked ONLY when user taps to open)."""
    import urllib.request

    safe_code = "".join(c for c in shortcode if c.isalnum() or c in ("-", "_"))
    if not safe_code:
        print(json.dumps({"status": "error", "error": "Invalid shortcode"}))
        return

    media_url = ""
    resolved_type = media_type or "image"
    author_username = ""
    caption = ""
    thumb_url = ""

    # 1. Try Instaloader shortcode lookup for clean CDN URL + author metadata
    if instaloader is not None:
        try:
            client = InstagramClient(session_path)
            post = instaloader.Post.from_shortcode(client.il.context, safe_code)
            author_username = str(post.owner_username or "").strip().lower()
            caption = str(post.caption or "").strip()[:2000]
            thumb_url = str(post.url or "").strip()
            if post.is_video and post.video_url:
                media_url = str(post.video_url)
                resolved_type = "reel" if media_type == "reel" else "video"
            else:
                media_url = str(post.url or "")
                resolved_type = "image"
        except Exception:
            pass

    # 2. If caching enabled, download into private repost cache
    ensure_private_dir(cache_dir)
    is_vid = resolved_type in ("video", "reel")
    ext = "mp4" if is_vid else "jpg"
    local_path = os.path.join(cache_dir, f"{safe_code}.{ext}")
    rel_cache_path = f"archives/_repost_cache/{safe_code}.{ext}"
    file_size = 0
    extra_host = get_relay_gateway().get_configured_host()

    if should_cache:
        if os.path.exists(local_path) and os.path.getsize(local_path) > 1024:
            file_size = os.path.getsize(local_path)
        elif media_url and is_allowed_media_url(media_url, extra_host=extra_host):
            try:
                try:
                    from net_transport import build_requests_session
                except ImportError:
                    from engine.net_transport import build_requests_session  # type: ignore
                dl_sess = build_requests_session(category="media_download", is_authenticated=False, source_tag="repost_media")
                resp = dl_sess.get(
                    media_url,
                    headers={"User-Agent": "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0.0.0 Mobile Safari/537.36"},
                    timeout=30,
                    allow_redirects=True,
                )
                final_url = str(resp.url or media_url)
                if not is_allowed_media_url(final_url, extra_host=extra_host):
                    raise ValueError("Disallowed repost media redirect host")
                data_bytes = resp.content[: 250 * 1024 * 1024]
                with open(local_path, "wb") as out_f:
                    out_f.write(data_bytes)
                if os.path.exists(local_path) and os.path.getsize(local_path) > 512:
                    file_size = os.path.getsize(local_path)
                else:
                    try:
                        os.remove(local_path)
                    except OSError:
                        pass
            except Exception:
                pass

        # yt-dlp fallback for videos/reels when direct CDN URL wasn't obtained
        if file_size == 0 and is_vid:
            tmp_cookie = build_netscape_cookie_tempfile(session_path)
            try:
                import subprocess
                try:
                    from net_transport import get_cli_proxy_args
                except ImportError:
                    from engine.net_transport import get_cli_proxy_args  # type: ignore
                post_url = f"https://www.instagram.com/reel/{safe_code}/" if resolved_type == "reel" else f"https://www.instagram.com/p/{safe_code}/"
                cmd = ["yt-dlp", "-f", "best[ext=mp4]/best", "-o", local_path, "--no-playlist", "--quiet"]
                proxy_args = get_cli_proxy_args("yt-dlp", category="media_download", is_authenticated=bool(tmp_cookie))
                if proxy_args:
                    cmd.extend(proxy_args)
                if tmp_cookie:
                    cmd.extend(["--cookies", str(tmp_cookie)])
                cmd.append(post_url)
                res = subprocess.run(cmd, timeout=45, capture_output=True)
                if res.returncode == 0 and os.path.exists(local_path) and os.path.getsize(local_path) > 1024:
                    file_size = os.path.getsize(local_path)
            except Exception:
                pass
            finally:
                if tmp_cookie and session_path and str(tmp_cookie) != str(session_path):
                    try:
                        tmp_cookie.unlink(missing_ok=True)
                    except Exception:
                        pass

    if file_size > 0:
        print(json.dumps({
            "status": "ok",
            "cached": True,
            "relative_cache_path": rel_cache_path,
            "media_url": media_url,
            "media_type": resolved_type,
            "file_size_bytes": file_size,
            "author_username": author_username,
            "caption": caption,
            "thumbnail_url": thumb_url,
        }))
    elif media_url:
        print(json.dumps({
            "status": "ok",
            "cached": False,
            "relative_cache_path": None,
            "media_url": media_url,
            "media_type": resolved_type,
            "file_size_bytes": 0,
            "author_username": author_username,
            "caption": caption,
            "thumbnail_url": thumb_url,
        }))
    else:
        print(json.dumps({
            "status": "error",
            "cached": False,
            "error": "Could not resolve repost media from Instagram",
        }))


def action_test_relay_gateway(
    probe_username: str = "instagram",
    key_id: Optional[str] = None,
    live_probe: bool = False,
):
    gw = get_relay_gateway()
    report = gw.test_connection(
        probe_username=probe_username or "instagram",
        key_id=key_id,
        live_probe=live_probe,
    )
    print(json.dumps(report, ensure_ascii=False))


def action_sync_gateway_quotas(key_id: Optional[str] = None):
    gw = get_relay_gateway()
    report = gw.sync_quotas(key_id=key_id)
    print(json.dumps(report, ensure_ascii=False))


def _extract_about_fields_from_payload(raw_text: str) -> Dict[str, Optional[str]]:
    import re
    joined: Optional[str] = None
    country: Optional[str] = None
    if not raw_text:
        return {"joined_date": None, "country": None}

    normalized = raw_text.replace('\\"', '"').replace("\\u0026", "&")
    # Decode escaped unicode sequences safely for localized labels
    try:
        decoded = re.sub(r"\\u([0-9a-fA-F]{4})", lambda m: chr(int(m.group(1), 16)), normalized)
    except Exception:
        decoded = normalized

    joined_patterns = [
        r'"Date joined"\s*,\s*"([^"]{3,64})"',
        r'"Date joined"[^"]{0,120}"subtitle"\s*:\s*"([^"]{3,64})"',
        r'"Date joined"[^"]{0,160}"text"\s*:\s*"([^"]{3,64})"',
        r'"date_joined"\s*:\s*"([^"]{3,64})"',
        r'"Qoşulma tarixi"\s*,\s*"([^"]{3,64})"',
        r'"Katılma tarihi"\s*,\s*"([^"]{3,64})"',
        r'"Дата регистрации"\s*,\s*"([^"]{3,64})"',
    ]
    country_patterns = [
        r'"Account based in"\s*,\s*"([^"]{2,64})"',
        r'"Account based in"[^"]{0,120}"subtitle"\s*:\s*"([^"]{2,64})"',
        r'"Account based in"[^"]{0,160}"text"\s*:\s*"([^"]{2,64})"',
        r'"country_name"\s*:\s*"([^"]{2,64})"',
        r'"Hesabın yerləşdiyi ölkə"\s*,\s*"([^"]{2,64})"',
        r'"Hesabın bulunduğu yer"\s*,\s*"([^"]{2,64})"',
        r'"Страна или регион аккаунта"\s*,\s*"([^"]{2,64})"',
    ]
    invalid_vals = {"not shared", "unavailable", "unknown", "none", "null", "true", "false"}
    for pat in joined_patterns:
        m = re.search(pat, decoded, re.IGNORECASE)
        if m:
            cand = m.group(1).strip()
            if cand and cand.lower() not in invalid_vals:
                joined = cand
                break
    for pat in country_patterns:
        m = re.search(pat, decoded, re.IGNORECASE)
        if m:
            cand = m.group(1).strip()
            if cand and cand.lower() not in invalid_vals and not cand.startswith("http"):
                country = cand
                break
    return {"joined_date": joined, "country": country}


def action_fetch_account_about(
    target_username: str,
    target_id: Optional[str] = None,
    session_path: Optional[str] = None,
):
    clean_user = (target_username or "").strip().lstrip("@")
    client = InstagramClient(session_path=session_path)
    has_session = bool(getattr(client, "has_session", False) or (session_path and os.path.exists(session_path)))
    numeric_uid = (target_id or "").strip()
    is_verified = False

    if not numeric_uid.isdigit() or True:
        try:
            user_data = client.fetch_user_profile(clean_user)
            if isinstance(user_data, dict):
                uid_cand = str(user_data.get("pk") or user_data.get("id") or "").strip()
                if uid_cand.isdigit():
                    numeric_uid = uid_cand
                is_verified = bool(user_data.get("is_verified", False))
        except Exception as e:
            emit_engine_log("D", "AccountAbout", f"profile lookup for @{clean_user}: {e}")

    joined_date: Optional[str] = None
    country: Optional[str] = None
    source = "none"

    if numeric_uid.isdigit():
        bloks_params = json.dumps(
            {"referer_type": "ProfileUsername", "target_user_id": numeric_uid},
            separators=(",", ":"),
        )
        form_data = {
            "params": bloks_params,
            "bk_client_context": json.dumps(
                {"bloks_version": "5f56efad68e1edec7801f630b5c122704ec5378adbee6609a448f105f34a9c73", "styles_id": "instagram"},
                separators=(",", ":"),
            ),
            "bloks_versioning_id": "5f56efad68e1edec7801f630b5c122704ec5378adbee6609a448f105f34a9c73",
        }
        endpoints = [
            "https://www.instagram.com/api/v1/bloks/apps/com.instagram.interactions.about_this_account/",
            "https://i.instagram.com/api/v1/bloks/apps/com.instagram.interactions.about_this_account/",
        ]
        sess = getattr(client, "session", None)
        csrf = ""
        if sess is not None:
            try:
                csrf = sess.cookies.get("csrftoken") or ""
            except Exception:
                csrf = ""
        for url in endpoints:
            if joined_date and country:
                break
            if sess is None:
                break
            try:
                headers = {
                    "X-IG-App-ID": "936619743392459",
                    "X-Requested-With": "XMLHttpRequest",
                    "Referer": f"https://www.instagram.com/{clean_user}/",
                    "Origin": "https://www.instagram.com",
                    "Accept": "*/*",
                }
                if csrf:
                    headers["X-CSRFToken"] = csrf
                resp = sess.post(url, data=form_data, headers=headers, timeout=15)
                if resp.status_code == 200 and resp.text:
                    parsed = _extract_about_fields_from_payload(resp.text)
                    if parsed["joined_date"] and not joined_date:
                        joined_date = parsed["joined_date"]
                        source = "bloks"
                    if parsed["country"] and not country:
                        country = parsed["country"]
                        source = "bloks"
            except Exception as e:
                emit_engine_log("D", "AccountAbout", f"Bloks fetch failed ({url}): {e}")

    print(
        json.dumps(
            {
                "status": "ok",
                "target_id": numeric_uid or None,
                "joined_date": joined_date,
                "country": country,
                "is_verified": is_verified,
                "requires_session": (not has_session) and (joined_date is None and country is None),
                "source": source,
            },
            ensure_ascii=False,
        )
    )


def main():
    parser = argparse.ArgumentParser(description="Instalogger Python Scraping & Archival Worker")
    subparsers = parser.add_subparsers(dest="action", required=True)

    p_check = subparsers.add_parser("check_profile")
    p_check.add_argument("--target", required=True, help="Target username")
    p_check.add_argument("--session", default=None, help="Session file path")

    default_archives = get_archives_root()
    p_blitz = subparsers.add_parser("archive_blitz")
    p_blitz.add_argument("--target", required=True, help="Target username")
    p_blitz.add_argument("--output-dir", default=default_archives, help="Storage output directory")
    p_blitz.add_argument("--session", default=None, help="Session file path")
    p_blitz.add_argument("--limit", type=int, default=24, help="Max posts limit (0=unlimited)")

    p_hydrate = subparsers.add_parser("hydrate_assets")
    p_hydrate.add_argument("--target-id", required=True, help="Target numeric Instagram user ID")
    p_hydrate.add_argument("--input-json", required=True, help="Path to JSON file containing blitz items")
    p_hydrate.add_argument("--output-dir", required=True, help="Target archives root directory")
    p_hydrate.add_argument("--cookies", default=None, help="Optional cookies file path")
    p_hydrate.add_argument("--workers", type=int, default=4, help="Parallel download workers")
    p_hydrate.add_argument("--quality", default="BEST", help="Video quality preset")
    p_hydrate.add_argument("--yt-dlp-enabled", default="true", help="Enable yt-dlp engine")

    p_single = subparsers.add_parser("hydrate_single")
    p_single.add_argument("--target-id", required=True)
    p_single.add_argument("--item-id", required=True)
    p_single.add_argument("--shortcode", required=True)
    p_single.add_argument("--media-type", required=True)
    p_single.add_argument("--cdn-url", default="")
    p_single.add_argument("--rel-path", required=True)
    p_single.add_argument("--output-dir", required=True)
    p_single.add_argument("--caption", default="")
    p_single.add_argument("--cookies", default=None)
    p_single.add_argument("--quality", default="BEST")
    p_single.add_argument("--yt-dlp-enabled", default="true")

    p_hl = subparsers.add_parser("check_highlights")
    p_hl.add_argument("--target", required=True, help="Target username")
    p_hl.add_argument("--output-dir", default=default_archives, help="Storage output directory")
    p_hl.add_argument("--session", default=None, help="Session file path")

    p_rel = subparsers.add_parser("fetch_relationships")
    p_rel.add_argument("--target", required=True, help="Target username")
    p_rel.add_argument("--target-id", default=None, help="Numeric Instagram user ID")
    p_rel.add_argument("--session", default=None, help="Session file path")
    p_rel.add_argument("--limit", type=int, default=500, help="Max users per list")

    p_com = subparsers.add_parser("fetch_comments")
    p_com.add_argument("--shortcode", required=True, help="Post/Reel shortcode")
    p_com.add_argument("--session", default=None, help="Session file path")
    p_com.add_argument("--limit", type=int, default=200, help="Max comments")

    p_rep = subparsers.add_parser("fetch_reposts")
    p_rep.add_argument("--target", required=True, help="Target username")
    p_rep.add_argument("--session", default=None, help="Session file path")
    p_rep.add_argument("--limit", type=int, default=60, help="Max reposts")

    p_rep_res = subparsers.add_parser("resolve_repost_media")
    p_rep_res.add_argument("--shortcode", required=True, help="Original post/reel shortcode")
    p_rep_res.add_argument("--media-type", default="image", help="Media type hint")
    p_rep_res.add_argument("--session", default=None, help="Session file path")
    p_rep_res.add_argument("--cache-dir", default=os.path.join(default_archives, "_repost_cache"), help="Repost cache directory")
    p_rep_res.add_argument("--should-cache", default="true", help="Whether to save into repost cache")
    p_rep_res.add_argument("--quality", default="BEST", help="Video quality preset")

    p_gw_test = subparsers.add_parser("test_relay_gateway")
    p_gw_test.add_argument("--probe", default="instagram", help="Public username for connectivity probe")
    p_gw_test.add_argument("--key-id", default=None, help="Optional specific key slot ID to test")
    p_gw_test.add_argument("--live-probe", action="store_true", help="Force live profile probe even on 0-credit providers")

    p_gw_sync = subparsers.add_parser("sync_gateway_quotas")
    p_gw_sync.add_argument("--key-id", default=None, help="Optional specific key slot ID to sync")

    p_about = subparsers.add_parser("fetch_account_about")
    p_about.add_argument("--target", required=True, help="Target username")
    p_about.add_argument("--target-id", default=None, help="Numeric Instagram user ID")
    p_about.add_argument("--session", default=None, help="Session file path")

    parser.add_argument(
        "--gateway-policy",
        default=None,
        help="Optional per-target API gateway policy override (global|fallback|priority|off)",
    )
    args = parser.parse_args()
    if getattr(args, "gateway_policy", None):
        os.environ["INSTALOGGER_TARGET_GATEWAY_POLICY"] = str(args.gateway_policy).strip().lower()

    if args.action == "check_profile":
        action_check_profile(args.target, args.session)
    elif args.action == "archive_blitz":
        action_archive_blitz(args.target, args.output_dir, args.session, args.limit)
    elif args.action == "hydrate_assets":
        action_hydrate_assets(
            args.target_id,
            args.input_json,
            args.output_dir,
            args.cookies,
            args.workers,
            args.quality,
            str(args.yt_dlp_enabled).lower() != "false",
        )
    elif args.action == "hydrate_single":
        action_hydrate_single(
            target_id=args.target_id,
            item_id=args.item_id,
            shortcode=args.shortcode,
            media_type=args.media_type,
            cdn_url=args.cdn_url,
            rel_path=args.rel_path,
            output_dir=args.output_dir,
            caption=args.caption,
            cookie_file=args.cookies,
            quality=args.quality,
            yt_dlp_enabled=str(args.yt_dlp_enabled).lower() != "false",
        )
    elif args.action == "check_highlights":
        action_check_highlights(args.target, args.output_dir, args.session)
    elif args.action == "fetch_relationships":
        action_fetch_relationships(args.target, args.target_id, args.session, args.limit)
    elif args.action == "fetch_comments":
        action_fetch_comments(args.shortcode, args.session, args.limit)
    elif args.action == "fetch_reposts":
        action_fetch_reposts(args.target, args.session, args.limit)
    elif args.action == "resolve_repost_media":
        action_resolve_repost_media(
            shortcode=args.shortcode,
            media_type=args.media_type,
            session_path=args.session,
            cache_dir=args.cache_dir,
            should_cache=str(args.should_cache).lower() != "false",
            quality=args.quality,
        )
    elif args.action == "test_relay_gateway":
        action_test_relay_gateway(args.probe, args.key_id, bool(getattr(args, "live_probe", False)))
    elif args.action == "sync_gateway_quotas":
        action_sync_gateway_quotas(args.key_id)
    elif args.action == "fetch_account_about":
        action_fetch_account_about(args.target, args.target_id, args.session)


if __name__ == "__main__":
    main()
