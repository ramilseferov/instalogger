import json
import logging
import os
import random
import re
import shutil
import subprocess
import time
import sys
from typing import Any, Dict, List, Optional, Tuple
import requests
import instaloader

try:
    from engine.relay_gateway import get_relay_gateway
except ImportError:
    from relay_gateway import get_relay_gateway

logger = logging.getLogger("instagram_client")


def emit_engine_log(level: str, tag: str, message: str) -> None:
    """Emit structured [ENGINE_LOG] JSON line to stderr so Rust daemon streams it to DevLogs."""
    try:
        payload = json.dumps(
            {"level": str(level or "I").upper()[:1], "tag": str(tag or "InstagramClient"), "message": str(message)},
            ensure_ascii=False,
        )
        sys.stderr.write(f"[ENGINE_LOG] {payload}\n")
        sys.stderr.flush()
    except Exception:
        pass


DESKTOP_UA = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
    "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
)
MOBILE_SAFARI_UA = (
    "Mozilla/5.0 (iPhone; CPU iPhone OS 17_6 like Mac OS X) "
    "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.6 Mobile/15E148 Safari/604.1"
)
IG_ANDROID_APP_UA = (
    "Instagram 350.0.0.0.0 Android (34/14; 420dpi; 1080x2400; "
    "Google; Pixel 8; shiba; zuma; en_US; 634000000)"
)
APP_ID = "936619743392459"
ASBD_ID = "129477"

AD_KEYS = (
    "ad_id", "fb_ad_id", "ad_action", "is_ad", "injected", "dr_ad_type",
    "ad_link_type", "ad_metadata", "sponsored_label", "is_sponsored",
    "ad_header_style", "ad_expiry_timestamp_in_millis", "ad_cta",
    "click_id", "ad_intent_data",
)


def _has_non_empty_value(val: Any) -> bool:
    if val is None or val is False or val == 0 or val == "":
        return False
    if isinstance(val, (dict, list)):
        return len(val) > 0
    return True


def is_sponsored_or_foreign_node(node: Dict[str, Any], target_username: Optional[str] = None) -> bool:
    if not isinstance(node, dict):
        return True
    for k in AD_KEYS:
        if k in node and _has_non_empty_value(node[k]):
            return True
    p_type = str(node.get("product_type") or "").lower()
    if p_type in ("ad", "sponsored"):
        return True
    comm = str(node.get("commerciality_status") or "").lower()
    if comm in ("ads", "sponsored"):
        return True
    label = str(node.get("label") or "").lower()
    if any(w in label for w in ("sponsored", "reklam", "реклама")):
        return True

    clean_target = (target_username or "").strip().lstrip("@").lower()
    if clean_target:
        owner_obj = node.get("user") or node.get("owner") or {}
        owner_name = str(owner_obj.get("username") or "").strip().lower() if isinstance(owner_obj, dict) else ""
        if owner_name and owner_name != clean_target:
            coauthors = node.get("coauthor_producers") or []
            is_co = any(
                isinstance(c, dict) and str(c.get("username") or "").strip().lower() == clean_target
                for c in coauthors
            )
            if not is_co:
                return True
    return False


def _parse_formatted_number(raw: str) -> int:
    s = (raw or "").strip().upper().replace("\u00a0", " ")
    if not s:
        return 0
    try:
        # Handle localized suffixes (EN: K/M/B, TR/AZ: BİN/MN/MLN, RU: ТЫС/МЛН)
        clean = s.replace(" ", "").rstrip(".")
        for suffix, mult in (
            ("MLN", 1_000_000),
            ("МЛН", 1_000_000),
            ("MN", 1_000_000),
            ("BİN", 1_000),
            ("BIN", 1_000),
            ("ТЫС", 1_000),
            ("M", 1_000_000),
            ("K", 1_000),
            ("B", 1_000_000_000),
        ):
            if clean.endswith(suffix):
                num_part = clean[: -len(suffix)].replace(",", ".")
                # If multiple dots (e.g. 1.234.5), keep last as decimal
                if num_part.count(".") > 1:
                    parts = num_part.split(".")
                    num_part = "".join(parts[:-1]) + "." + parts[-1]
                return int(float(num_part) * mult)
        return int(re.sub(r"[^\d]", "", clean) or "0")
    except Exception:
        return 0


def _extract_meta_content(html: str, attr_names: Tuple[str, ...]) -> Optional[str]:
    """Match <meta> content regardless of whether content= appears before or after name=/property=."""
    import html as _html
    names_pat = "|".join(re.escape(n) for n in attr_names)
    p1 = re.search(
        rf'<meta[^>]+(?:name|property)=["\'](?:{names_pat})["\'][^>]+content=["\']([^"\']+)["\']',
        html,
        re.I,
    )
    if p1:
        return _html.unescape(p1.group(1))
    p2 = re.search(
        rf'<meta[^>]+content=["\']([^"\']+)["\'][^>]+(?:name|property)=["\'](?:{names_pat})["\']',
        html,
        re.I,
    )
    if p2:
        return _html.unescape(p2.group(1))
    return None


def parse_cookie_text(content: str) -> Dict[str, str]:
    """Parse JSON dict or raw semicolon-separated HTTP Cookie header."""
    text = (content or "").strip()
    if not text:
        return {}
    if text.startswith("{"):
        try:
            data = json.loads(text)
            if isinstance(data, dict):
                return {str(k).strip(): str(v).strip() for k, v in data.items() if str(k).strip() and str(v).strip()}
        except Exception:
            pass
    cookies: Dict[str, str] = {}
    for pair in text.replace("\n", ";").split(";"):
        pair = pair.strip()
        if "=" not in pair:
            continue
        k, v = pair.split("=", 1)
        k = k.strip()
        v = v.strip()
        if k and v and k.lower() not in ("path", "domain", "expires", "max-age", "secure", "httponly", "samesite"):
            cookies[k] = v
    return cookies


def parse_profile_and_posts_from_ssr_html(html: str, username: str, limit: int = 24) -> Optional[Dict[str, Any]]:
    """Extract structured user profile, page_info, and organic posts from Instagram Desktop SSR HTML."""
    clean_target = username.strip().lstrip("@").lower()
    best_user: Optional[Dict[str, Any]] = None
    best_score = -1
    max_media_count = 0
    max_followers = 0
    max_following = 0
    page_info: Dict[str, Any] = {"has_next_page": False, "end_cursor": None}
    posts_edges: List[Dict[str, Any]] = []
    seen_codes = set()

    def score_user(obj: Dict[str, Any]) -> int:
        s = 0
        if obj.get("pk") or (obj.get("id") and str(obj.get("id")).isdigit()):
            s += 4
        if "follower_count" in obj or "edge_followed_by" in obj:
            s += 4
        if "following_count" in obj or "edge_follow" in obj:
            s += 2
        if "full_name" in obj:
            s += 2
        if "biography" in obj:
            s += 2
        if any(k in obj for k in ("hd_profile_pic_url_info", "profile_pic_url_hd", "profile_pic_url")):
            s += 2
        if "media_count" in obj or "edge_owner_to_timeline_media" in obj:
            s += 2
        return s

    def walk(elem: Any):
        nonlocal best_user, best_score, max_media_count, max_followers, max_following
        if isinstance(elem, dict):
            if _has_non_empty_value(elem.get("ad_id")) or _has_non_empty_value(elem.get("injected")) or _has_non_empty_value(elem.get("explore_story")):
                return
            u_name = str(elem.get("username") or "").strip().lower()
            if u_name == clean_target:
                mc = int(elem.get("media_count") or (elem.get("edge_owner_to_timeline_media") or {}).get("count") or 0)
                fc = int(elem.get("follower_count") or (elem.get("edge_followed_by") or {}).get("count") or 0)
                fg = int(elem.get("following_count") or (elem.get("edge_follow") or {}).get("count") or 0)
                if mc > max_media_count:
                    max_media_count = mc
                if fc > max_followers:
                    max_followers = fc
                if fg > max_following:
                    max_following = fg
                sc = score_user(elem)
                if sc > best_score:
                    best_score = sc
                    best_user = elem

            for conn_key in (
                "polaris_ordered_timeline_connection",
                "xdt_api__v1__feed__user_timeline_graphql_connection",
                "edge_owner_to_timeline_media",
                "xdt_api__v1__clips__user__connection_v2",
            ):
                conn = elem.get(conn_key)
                if isinstance(conn, dict) and isinstance(conn.get("edges"), list):
                    pi = conn.get("page_info")
                    if isinstance(pi, dict) and pi.get("end_cursor") and not page_info.get("end_cursor"):
                        page_info["has_next_page"] = bool(pi.get("has_next_page", True))
                        page_info["end_cursor"] = str(pi.get("end_cursor"))
                    if conn.get("count") and int(conn.get("count") or 0) > max_media_count:
                        max_media_count = int(conn.get("count") or 0)
                    for edge in conn["edges"]:
                        if len(posts_edges) >= limit:
                            break
                        raw_node = edge.get("node") if isinstance(edge, dict) else None
                        node = raw_node.get("media") if isinstance(raw_node, dict) and isinstance(raw_node.get("media"), dict) else raw_node
                        if not isinstance(node, dict) or is_sponsored_or_foreign_node(node, clean_target):
                            continue
                        code = str(node.get("code") or node.get("shortcode") or "").strip()
                        if not code or code in seen_codes:
                            continue
                        seen_codes.add(code)
                        posts_edges.append({"node": node})

            for v in elem.values():
                walk(v)
        elif isinstance(elem, list):
            for child in elem:
                walk(child)

    for match in re.finditer(r'<script[^>]*type="application/json"[^>]*>(.*?)</script>', html, re.DOTALL):
        raw = match.group(1)
        if clean_target not in raw.lower() and "timeline" not in raw:
            continue
        try:
            walk(json.loads(raw))
        except Exception:
            continue

    # Extract og:description counts as fallback for media_count / followers / following when SSR omits them
    og_desc_val = _extract_meta_content(html, ("og:description", "description"))
    og_counts = None
    if og_desc_val:
        m = re.search(
            r"([\d,.\s]+(?:[KkMmBb]|Mn|Mln|Bin|BİN|тыс\.?|млн\.?)?)\s+"
            r"(?:Followers|Takipçi|Подписчик\w*|İzləyici\w*)[^,;·•|–-]*[,;·•|–-]\s*"
            r"([\d,.\s]+(?:[KkMmBb]|Mn|Mln|Bin|BİN|тыс\.?|млн\.?)?)\s+"
            r"(?:Following|Takip|Подписк\w*|İzlənilən\w*)[^,;·•|–-]*[,;·•|–-]\s*"
            r"([\d,.\s]+(?:[KkMmBb]|Mn|Mln|Bin|BİN|тыс\.?|млн\.?)?)\s+"
            r"(?:Posts|Gönderi|Публикац\w*|Paylaşım\w*)",
            og_desc_val,
            re.I,
        )
        if m:
            og_counts = (
                _parse_formatted_number(m.group(1)),
                _parse_formatted_number(m.group(2)),
                _parse_formatted_number(m.group(3)),
            )

    if best_user is not None:
        uid = str(best_user.get("pk") or best_user.get("id") or "")
        followers = max(
            max_followers,
            int(best_user.get("follower_count") or (best_user.get("edge_followed_by") or {}).get("count") or 0),
            og_counts[0] if og_counts else 0,
        )
        following = max(
            max_following,
            int(best_user.get("following_count") or (best_user.get("edge_follow") or {}).get("count") or 0),
            og_counts[1] if og_counts else 0,
        )
        media_count = max(
            max_media_count,
            int(best_user.get("media_count") or (best_user.get("edge_owner_to_timeline_media") or {}).get("count") or 0),
            og_counts[2] if og_counts else 0,
        )
        pic_url = (
            (best_user.get("hd_profile_pic_url_info") or {}).get("url")
            or best_user.get("profile_pic_url_hd")
            or best_user.get("profile_pic_url")
            or ""
        )
        latest_reel = int(best_user.get("latest_reel_media") or 0)
        return {
            "id": uid or f"usr_{clean_target}",
            "username": str(best_user.get("username") or clean_target),
            "full_name": str(best_user.get("full_name") or ""),
            "biography": str(best_user.get("biography") or ""),
            "is_private": bool(best_user.get("is_private", False)),
            "followed_by_viewer": bool(best_user.get("followed_by_viewer", False)),
            "edge_followed_by": {"count": followers},
            "edge_follow": {"count": following},
            "edge_owner_to_timeline_media": {
                "count": media_count,
                "edges": posts_edges,
                "page_info": page_info,
            },
            "profile_pic_url_hd": pic_url,
            "latest_reel_media": latest_reel,
        }

    # Meta og:description fallback for public SSR pages without full Relay JSON
    og_title_val = _extract_meta_content(html, ("og:title",))
    og_img_val = _extract_meta_content(html, ("og:image",))
    if og_counts:
        pk_match = re.search(r'"(?:pk|profile_id|owner_id)"\s*:\s*"?(\d{4,})"?', html)
        uid = pk_match.group(1) if pk_match else f"usr_{clean_target}"
        full_name = og_title_val.split("(")[0].strip() if og_title_val else ""
        return {
            "id": uid,
            "username": clean_target,
            "full_name": full_name,
            "biography": "",
            "is_private": '"is_private":true' in html,
            "followed_by_viewer": False,
            "edge_followed_by": {"count": og_counts[0]},
            "edge_follow": {"count": og_counts[1]},
            "edge_owner_to_timeline_media": {
                "count": og_counts[2],
                "edges": posts_edges,
                "page_info": page_info,
            },
            "profile_pic_url_hd": og_img_val or "",
            "latest_reel_media": 0,
        }
    return None


def parse_highlights_from_ssr_html(html: str) -> List[Dict[str, Any]]:
    """Extract highlight trays from Instagram Desktop SSR HTML (Polaris & legacy schemas)."""
    results: List[Dict[str, Any]] = []
    seen_ids = set()

    def push_node(node: Any):
        if not isinstance(node, dict):
            return
        raw_id = str(node.get("id") or node.get("pk") or "").strip()
        if not raw_id:
            return
        norm_id = raw_id if raw_id.startswith("highlight:") else f"highlight:{raw_id}"
        if norm_id in seen_ids:
            return
        seen_ids.add(norm_id)
        cover_media = node.get("cover_media") if isinstance(node.get("cover_media"), dict) else {}
        cover = (
            node.get("cover_media_cropped_thumbnail_url")
            or cover_media.get("thumbnail_src")
            or (cover_media.get("cropped_image_version") or {}).get("url")
            or (cover_media.get("full_image_version") or {}).get("url")
            or (node.get("cover_media_cropped_thumbnail") or {}).get("url")
            or ""
        )
        results.append({
            "id": norm_id,
            "title": str(node.get("title") or "Highlight").strip() or "Highlight",
            "cover_url": str(cover),
            "media_count": int(node.get("media_count") or 0),
        })

    def walk(elem: Any):
        if isinstance(elem, dict):
            for key in (
                "lox_highlights_connection",
                "edge_highlight_reels",
                "xdt_api__v1__highlights__highlights_tray__connection",
                "highlights",
            ):
                conn = elem.get(key)
                if isinstance(conn, dict) and isinstance(conn.get("edges"), list):
                    for edge in conn["edges"]:
                        node = edge.get("node") if isinstance(edge, dict) else None
                        push_node(node)
            tray_wrap = elem.get("xdt_api__v1__highlights__highlights_tray")
            if isinstance(tray_wrap, dict) and isinstance(tray_wrap.get("tray"), list):
                for node in tray_wrap["tray"]:
                    push_node(node)
            if isinstance(elem.get("tray"), list):
                for node in elem["tray"]:
                    if isinstance(node, dict) and (
                        str(node.get("id") or "").startswith("highlight:")
                        or node.get("reel_type") == "highlight_reel"
                    ):
                        push_node(node)
            for v in elem.values():
                walk(v)
        elif isinstance(elem, list):
            for child in elem:
                walk(child)

    for match in re.finditer(r'<script[^>]*type="application/json"[^>]*>(.*?)</script>', html, re.DOTALL):
        raw = match.group(1)
        if not any(k in raw for k in ("lox_highlights_connection", "edge_highlight_reels", "highlights_tray", "highlight:")):
            continue
        try:
            walk(json.loads(raw))
        except Exception:
            continue
    return results


def parse_single_story_node(obj: Dict[str, Any]) -> Optional[Dict[str, Any]]:
    """Normalize a story or highlight item across Mobile v1, Web SSR, and GraphQL schemas."""
    if not isinstance(obj, dict):
        return None
    item_id = str(obj.get("pk") or obj.get("id") or "").strip()
    if not item_id:
        return None

    vids = obj.get("video_versions") or []
    vid_resources = obj.get("video_resources") or []
    vid_url = (
        (vids[0].get("url") if vids and isinstance(vids[0], dict) else "")
        or (vid_resources[0].get("src") if vid_resources and isinstance(vid_resources[0], dict) else "")
        or str(obj.get("video_url") or "")
    )
    imgs = (obj.get("image_versions2") or {}).get("candidates") or []
    img_url = (
        (imgs[0].get("url") if imgs and isinstance(imgs[0], dict) else "")
        or str(obj.get("display_url") or "")
        or str(obj.get("display_uri") or "")
    )

    is_video = bool(vid_url) or bool(obj.get("is_video", False)) or obj.get("media_type") == 2
    cdn_url = vid_url if (is_video and vid_url) else img_url
    if not cdn_url:
        return None

    taken_at = int(obj.get("taken_at") or obj.get("taken_at_timestamp") or int(time.time()))
    return {
        "id": item_id,
        "media_type": "video" if is_video else "image",
        "cdn_url": cdn_url,
        "thumb_url": img_url or cdn_url,
        "taken_at": taken_at,
        "dimensions": obj.get("dimensions") or {},
    }


def parse_reels_media_json(data: Dict[str, Any], reel_key: Optional[str] = None) -> List[Dict[str, Any]]:
    """Extract normalized story items from all Instagram reels_media / story JSON formats."""
    if not isinstance(data, dict):
        return []
    results: List[Dict[str, Any]] = []
    seen = set()

    def collect(items: Any):
        if not isinstance(items, list):
            return
        for raw in items:
            parsed = parse_single_story_node(raw)
            if parsed and parsed["id"] not in seen:
                seen.add(parsed["id"])
                results.append(parsed)

    # Format A: { "reels": { "<key>": { "items": [...] } } }
    reels_obj = data.get("reels")
    if isinstance(reels_obj, dict) and reels_obj:
        target_reel = reels_obj.get(reel_key) if reel_key else None
        if not isinstance(target_reel, dict):
            target_reel = next(iter(reels_obj.values()), None)
        if isinstance(target_reel, dict):
            collect(target_reel.get("items"))
        if results:
            return results

    # Format B: { "reels_media": [ { "items": [...] } ] }
    reels_media = data.get("reels_media") or (data.get("data") or {}).get("reels_media")
    if isinstance(reels_media, list):
        for reel in reels_media:
            if isinstance(reel, dict):
                collect(reel.get("items"))
        if results:
            return results

    # Format C: { "reel": { "items": [...] } }
    reel_single = data.get("reel")
    if isinstance(reel_single, dict):
        collect(reel_single.get("items"))

    return results


def parse_stories_from_ssr_html(html: str) -> List[Dict[str, Any]]:
    """Extract active/highlight story items from Desktop SSR HTML across Polaris and legacy schemas."""
    results: List[Dict[str, Any]] = []
    seen = set()

    def collect_items(items: Any):
        if not isinstance(items, list):
            return
        for item in items:
            parsed = parse_single_story_node(item)
            if parsed and parsed["id"] not in seen:
                seen.add(parsed["id"])
                results.append(parsed)

    def walk(elem: Any):
        if isinstance(elem, dict):
            conn = elem.get("xdt_api__v1__feed__reels_media__connection")
            if isinstance(conn, dict) and isinstance(conn.get("edges"), list):
                for edge in conn["edges"]:
                    node = edge.get("node") if isinstance(edge, dict) else None
                    if isinstance(node, dict):
                        collect_items(node.get("items"))
            rm_wrap = elem.get("xdt_api__v1__feed__reels_media")
            if isinstance(rm_wrap, dict) and isinstance(rm_wrap.get("reels_media"), list):
                for reel in rm_wrap["reels_media"]:
                    if isinstance(reel, dict):
                        collect_items(reel.get("items"))
            if isinstance(elem.get("reels_media"), list):
                for reel in elem["reels_media"]:
                    if isinstance(reel, dict):
                        collect_items(reel.get("items"))
            if isinstance(elem.get("reels"), dict):
                for reel in elem["reels"].values():
                    if isinstance(reel, dict):
                        collect_items(reel.get("items"))
            if isinstance(elem.get("reel"), dict):
                collect_items(elem["reel"].get("items"))
            for v in elem.values():
                walk(v)
        elif isinstance(elem, list):
            for child in elem:
                walk(child)

    for match in re.finditer(r'<script[^>]*type="application/json"[^>]*>(.*?)</script>', html, re.DOTALL):
        raw = match.group(1)
        if not any(k in raw for k in ("xdt_api__v1__feed__reels_media__connection", "xdt_api__v1__feed__reels_media", "reels_media")):
            continue
        try:
            walk(json.loads(raw))
        except Exception:
            continue
    return results


class InstagramClient:
    def __init__(self, session_path: Optional[str] = None):
        self.session_path = session_path
        self.has_session = False
        self._last_ssr_lsd: Optional[str] = None
        self._last_ssr_csrf: Optional[str] = None
        self._last_ssr_html: str = ""
        self.session = requests.Session()
        self.session.headers.update({
            "User-Agent": DESKTOP_UA,
            "Accept": "*/*",
            "Accept-Language": "en-US,en;q=0.9",
            "Origin": "https://www.instagram.com",
            "Sec-Fetch-Dest": "empty",
            "Sec-Fetch-Mode": "cors",
            "Sec-Fetch-Site": "same-origin",
            "X-Ig-App-Id": APP_ID,
            "X-Asbd-Id": ASBD_ID,
            "X-Ig-Www-Claim": "0",
            "X-Requested-With": "XMLHttpRequest",
        })
        self.il = instaloader.Instaloader(
            download_pictures=False,
            download_videos=False,
            download_video_thumbnails=False,
            download_geotags=False,
            download_comments=False,
            save_metadata=False,
            compress_json=False,
        )
        self._load_session()
        try:
            from net_transport import apply_shield_to_session
        except ImportError:
            from engine.net_transport import apply_shield_to_session  # type: ignore
        apply_shield_to_session(
            self.session,
            category="instagram_api",
            is_authenticated=self.has_session,
            source_tag="ig_client",
        )
        if hasattr(self.il, "context") and hasattr(self.il.context, "_session"):
            apply_shield_to_session(
                self.il.context._session,
                category="instagram_api",
                is_authenticated=self.has_session,
                source_tag="instaloader_ctx",
            )

    def _apply_cookies(self, cookies: Dict[str, str]):
        if not cookies:
            return
        for k, v in cookies.items():
            self.session.cookies.set(k, str(v), domain=".instagram.com")
            self.il.context._session.cookies.set(k, str(v), domain=".instagram.com")
        csrf = cookies.get("csrftoken")
        if csrf:
            self.session.headers["X-CSRFToken"] = csrf
            self.il.context._session.headers["X-CSRFToken"] = csrf
        sid = str(cookies.get("sessionid") or "").strip()
        if len(sid) >= 8 and sid.lower() not in ("deleted", "null", "none", "undefined"):
            self.has_session = True

    def _load_session(self):
        if not self.session_path or not os.path.exists(self.session_path):
            return
        try:
            with open(self.session_path, "rb") as fb:
                raw_bytes = fb.read()
            try:
                content = raw_bytes.decode("utf-8").strip()
            except UnicodeDecodeError:
                content = ""

            if content:
                cookies = parse_cookie_text(content)
                if cookies:
                    self._apply_cookies(cookies)
                    return

            # Binary Instaloader pickle session fallback
            self.il.load_session_from_file(None, filename=self.session_path)
            loaded = dict(self.il.context._session.cookies.items())
            self._apply_cookies(loaded)
        except Exception as e:
            logger.warning(f"Failed to load session cookies from {self.session_path}: {e}")

    def _ensure_guest_cookies(self):
        if self.session.cookies.get("csrftoken"):
            return
        try:
            try:
                from net_transport import build_requests_session
            except ImportError:
                from engine.net_transport import build_requests_session  # type: ignore
            guest_sess = build_requests_session(
                category="instagram_api",
                is_authenticated=False,
                source_tag="ig_guest",
            )
            resp = guest_sess.get(
                "https://www.instagram.com/",
                headers={
                    "User-Agent": DESKTOP_UA,
                    "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                    "Accept-Language": "en-US,en;q=0.9",
                },
                timeout=12,
            )
            guest = dict(resp.cookies.items())
            if "csrftoken" not in guest:
                m = re.search(r'"csrf_token"\s*:\s*"([^"]+)"', resp.text)
                if m:
                    guest["csrftoken"] = m.group(1)
            for k, v in guest.items():
                self.session.cookies.set(k, v, domain=".instagram.com")
            if guest.get("csrftoken"):
                self.session.headers["X-CSRFToken"] = guest["csrftoken"]
        except Exception as e:
            logger.debug(f"Guest cookie handshake failed: {e}")

    def _curl_request(
        self,
        url: str,
        *,
        method: str = "GET",
        headers: Optional[Dict[str, str]] = None,
        form_data: Optional[Dict[str, str]] = None,
        cookies: Optional[Dict[str, str]] = None,
        timeout: int = 15,
        follow_redirects: bool = False,
        is_authenticated: bool = False,
    ) -> Tuple[int, str, str, Dict[str, str], Optional[str]]:
        if not shutil.which("curl"):
            return (0, "", "", {}, "curl_not_found")
        import tempfile
        import urllib.parse

        cookie_jar = None
        try:
            try:
                from net_transport import get_cli_proxy_args, emit_rate_limit_signal
            except ImportError:
                from engine.net_transport import get_cli_proxy_args, emit_rate_limit_signal  # type: ignore
            proxy_args = get_cli_proxy_args("curl", category="instagram_api", is_authenticated=is_authenticated)
            fd, cookie_jar = tempfile.mkstemp(prefix="ig_cl_", suffix=".txt")
            os.close(fd)
            marker = "\n__IG_CURL_META__:"
            cmd = [
                "curl",
                "-sS",
                "--http2",
                "--compressed",
                "--max-time",
                str(timeout),
                "-c",
                cookie_jar,
                *proxy_args,
            ]
            if method.upper() == "POST":
                cmd.extend(["-X", "POST"])
            if follow_redirects:
                cmd.append("-L")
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
                cmd.extend(["--data-raw", urllib.parse.urlencode(form_data)])
            cmd.extend(["-w", f"{marker}%{{http_code}}|%{{redirect_url}}|%{{url_effective}}", url])
            proc = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout + 4)
            if proc.returncode != 0:
                err_txt = (proc.stderr or "").strip()[:180] or f"curl_exit_{proc.returncode}"
                return (0, "", "", {}, err_txt)
            raw = proc.stdout or ""
            status_code = 0
            redir_url = ""
            eff_url = url
            if marker in raw:
                body, meta = raw.rsplit(marker, 1)
                parts = meta.strip().split("|")
                try:
                    status_code = int(parts[0])
                except Exception:
                    status_code = 0
                if len(parts) > 1:
                    redir_url = parts[1]
                if len(parts) > 2 and parts[2]:
                    eff_url = parts[2]
            else:
                body = raw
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
            if status_code == 429:
                emit_rate_limit_signal("ig_curl:http_429")
            return (status_code, body, redir_url or eff_url, jar_cookies, None)
        except Exception as e:
            return (0, "", "", {}, str(e)[:180])
        finally:
            if cookie_jar and os.path.exists(cookie_jar):
                try:
                    os.remove(cookie_jar)
                except OSError:
                    pass

    def _curl_get(
        self,
        url: str,
        headers: Optional[Dict[str, str]] = None,
        timeout: int = 15,
        follow_redirects: bool = False,
        is_authenticated: bool = False,
    ) -> Tuple[int, str, str, Optional[str]]:
        code, body, target, jar_cookies, err = self._curl_request(
            url,
            method="GET",
            headers=headers,
            timeout=timeout,
            follow_redirects=follow_redirects,
            is_authenticated=is_authenticated,
        )
        for ck, cv in jar_cookies.items():
            if cv and not self.session.cookies.get(ck):
                self.session.cookies.set(ck, str(cv), domain=".instagram.com")
        if jar_cookies.get("csrftoken"):
            self._last_ssr_csrf = jar_cookies["csrftoken"]
            self.session.headers["X-CSRFToken"] = jar_cookies["csrftoken"]
        return (code, body, target, err)

    def _capture_ssr_tokens(self, html: str) -> None:
        if not html:
            return
        self._last_ssr_html = html
        m_lsd = re.search(r'"LSD",\[\],\{"token":"([^"]+)"', html) or re.search(r'"lsd"\s*:\s*"([^"]+)"', html)
        if m_lsd:
            self._last_ssr_lsd = m_lsd.group(1)
        m_csrf = re.search(r'"csrf_token"\s*:\s*"([^"]+)"', html)
        if m_csrf:
            self._last_ssr_csrf = m_csrf.group(1)
            if not self.session.cookies.get("csrftoken"):
                self.session.cookies.set("csrftoken", m_csrf.group(1), domain=".instagram.com")
                self.session.headers["X-CSRFToken"] = m_csrf.group(1)
        for key, pat in (("ig_did", r'"device_id"\s*:\s*"([^"]+)"'), ("mid", r'"mid"\s*:\s*"([^"]+)"')):
            if not self.session.cookies.get(key):
                m = re.search(pat, html)
                if m:
                    self.session.cookies.set(key, m.group(1), domain=".instagram.com")

    def _fetch_via_curl_html(self, url: str, timeout: int = 15, ua: Optional[str] = None, follow_redirects: bool = False) -> Optional[str]:
        """Fallback HTTP/2 GET via native curl to bypass Python TLS-fingerprint login redirects."""
        headers = {
            "User-Agent": ua or DESKTOP_UA,
            "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8",
            "Accept-Language": "en-US,en;q=0.9",
            "Sec-Fetch-Dest": "document",
            "Sec-Fetch-Mode": "navigate",
            "Sec-Fetch-Site": "none",
            "Upgrade-Insecure-Requests": "1",
        }
        code, body, target, err = self._curl_get(url, headers=headers, timeout=timeout, follow_redirects=follow_redirects)
        if err:
            emit_engine_log("D", "InstagramClient", f"curl GET {url} error: {err}")
            return None
        if code == 200 and body and len(body) > 400 and "/accounts/login" not in target:
            return body
        emit_engine_log("D", "InstagramClient", f"curl GET {url} -> HTTP {code} (len={len(body)}, target={target[:80]})")
        return None

    def _fetch_embed_profile(self, username: str) -> Optional[Dict[str, Any]]:
        """Sessionless fallback using Instagram's public /embed/ profile endpoint (curl HTTP/2 + requests)."""
        url = f"https://www.instagram.com/{username}/embed/"
        headers = {
            "User-Agent": DESKTOP_UA,
            "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            "Accept-Language": "en-US,en;q=0.9",
            "Referer": "https://www.google.com/",
        }
        html = self._fetch_via_curl_html(url, timeout=15, follow_redirects=True)
        if not html:
            try:
                try:
                    from net_transport import build_requests_session
                except ImportError:
                    from engine.net_transport import build_requests_session  # type: ignore
                embed_sess = build_requests_session(
                    category="instagram_api",
                    is_authenticated=False,
                    source_tag="ig_embed",
                )
                resp = embed_sess.get(url, headers=headers, timeout=15, allow_redirects=True)
                if resp.status_code == 200 and len(resp.text) > 500:
                    html = resp.text
                else:
                    emit_engine_log("D", "InstagramClient", f"embed requests @{username} -> HTTP {resp.status_code}")
            except Exception as e:
                emit_engine_log("D", "InstagramClient", f"embed requests @{username} error: {e}")

        if not html:
            return None

        # First try structured SSR parser (some embed responses embed Relay JSON)
        parsed = parse_profile_and_posts_from_ssr_html(html, username)
        if parsed:
            return {"status": "ok", "data": {"user": parsed}}

        # Parse embedded profile JSON / HTML markers from /embed/
        clean_target = username.strip().lstrip("@").lower()
        if clean_target not in html.lower():
            return None

        followers = 0
        following = 0
        media_count = 0
        full_name = ""
        bio = ""
        pic_url = ""
        uid = ""
        is_private = False
        posts_edges: List[Dict[str, Any]] = []

        # Extract JSON context embedded inside window.__additionalDataLoaded or contextJSON
        ctx_match = re.search(r'"contextJSON"\s*:\s*"((?:\\.|[^"\\])*)"', html)
        if ctx_match:
            try:
                unescaped = json.loads(f'"{ctx_match.group(1)}"')
                ctx = json.loads(unescaped)
                ctx_data = ctx.get("context") if isinstance(ctx, dict) else None
                if isinstance(ctx_data, dict):
                    owner = ctx_data.get("owner") or ctx_data
                    if isinstance(owner, dict):
                        u_name = str(owner.get("username") or "").strip().lower()
                        if not u_name or u_name == clean_target:
                            uid = str(owner.get("id") or owner.get("pk") or "")
                            full_name = str(owner.get("full_name") or "")
                            bio = str(owner.get("biography") or "")
                            pic_url = str(owner.get("profile_pic_url") or "")
                            is_private = bool(owner.get("is_private", False))
                            followers = int(owner.get("followers_count") or owner.get("follower_count") or 0)
                            following = int(owner.get("following_count") or 0)
                            media_count = int(owner.get("media_count") or 0)
                    graphql_media = ctx_data.get("graphql_media") or []
                    if isinstance(graphql_media, list):
                        for item in graphql_media:
                            node = item.get("shortcode_media") if isinstance(item, dict) else None
                            if isinstance(node, dict) and node.get("shortcode"):
                                posts_edges.append({"node": node})
            except Exception as e:
                logger.debug(f"Embed contextJSON parse error for @{username}: {e}")

        if not followers:
            m_f = re.search(r'"followers_count"\s*:\s*(\d+)', html)
            if m_f:
                followers = int(m_f.group(1))
        if not media_count:
            m_p = re.search(r'"media_count"\s*:\s*(\d+)', html)
            if m_p:
                media_count = int(m_p.group(1))
        if not full_name:
            m_fn = re.search(r'"full_name"\s*:\s*"([^"]+)"', html)
            if m_fn:
                try:
                    full_name = json.loads(f'"{m_fn.group(1)}"')
                except Exception:
                    full_name = m_fn.group(1)
        if not pic_url:
            m_pic = re.search(r'<img[^>]+class="[^"]*Avatar[^"]*"[^>]+src="([^"]+)"', html, re.I)
            if m_pic:
                pic_url = m_pic.group(1).replace("&amp;", "&")
        if not uid:
            m_id = re.search(r'"(?:owner_id|profile_id|pk)"\s*:\s*"?(\d{4,})"?', html)
            if m_id:
                uid = m_id.group(1)

        if uid or followers > 0 or media_count > 0 or pic_url or posts_edges:
            return {
                "status": "ok",
                "data": {
                    "user": {
                        "id": uid or f"usr_{clean_target}",
                        "username": clean_target,
                        "full_name": full_name,
                        "biography": bio,
                        "is_private": is_private,
                        "followed_by_viewer": False,
                        "edge_followed_by": {"count": followers},
                        "edge_follow": {"count": following},
                        "edge_owner_to_timeline_media": {
                            "count": media_count,
                            "edges": posts_edges,
                        },
                        "profile_pic_url_hd": pic_url,
                        "latest_reel_media": 0,
                    }
                },
            }
        return None

    def _fetch_ssr_profile(self, username: str, authenticated: bool = False) -> Optional[Dict[str, Any]]:
        url = f"https://www.instagram.com/{username}/"
        if not authenticated:
            for ua in (DESKTOP_UA, MOBILE_SAFARI_UA):
                curl_html = self._fetch_via_curl_html(url, timeout=15, ua=ua, follow_redirects=False)
                if curl_html:
                    self._capture_ssr_tokens(curl_html)
                    user = parse_profile_and_posts_from_ssr_html(curl_html, username)
                    if user:
                        return {"status": "ok", "data": {"user": user}}

        headers = {
            "User-Agent": DESKTOP_UA,
            "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            "Accept-Language": "en-US,en;q=0.9",
            "Sec-Fetch-Dest": "document",
            "Sec-Fetch-Mode": "navigate",
            "Sec-Fetch-Site": "none",
        }
        try:
            if authenticated and self.has_session:
                resp = self.session.get(url, headers=headers, timeout=15, allow_redirects=False)
            else:
                try:
                    from net_transport import build_requests_session
                except ImportError:
                    from engine.net_transport import build_requests_session  # type: ignore
                ssr_sess = build_requests_session(
                    category="instagram_api",
                    is_authenticated=False,
                    source_tag="ig_ssr",
                )
                resp = ssr_sess.get(url, headers=headers, timeout=15, allow_redirects=False)
            if resp.status_code == 200:
                self._capture_ssr_tokens(resp.text)
                user = parse_profile_and_posts_from_ssr_html(resp.text, username)
                if user:
                    return {"status": "ok", "data": {"user": user}}
                emit_engine_log("D", "InstagramClient", f"SSR @{username} (auth={authenticated}) returned 200 but no user JSON/meta")
            else:
                loc = resp.headers.get("Location", "")[:80]
                emit_engine_log("D", "InstagramClient", f"SSR @{username} (auth={authenticated}) -> HTTP {resp.status_code} {loc}")
        except Exception as e:
            emit_engine_log("D", "InstagramClient", f"SSR @{username} (auth={authenticated}) error: {e}")

        return None

    def _fetch_mobile_usernameinfo(self, username: str) -> Optional[Dict[str, Any]]:
        if not self.has_session:
            return None
        url = f"https://i.instagram.com/api/v1/users/{username}/usernameinfo/"
        headers = dict(self.session.headers)
        headers["User-Agent"] = IG_ANDROID_APP_UA
        headers["Referer"] = f"https://www.instagram.com/{username}/"
        try:
            resp = self.session.get(url, headers=headers, timeout=15)
            if resp.status_code != 200 or not resp.text.lstrip().startswith("{"):
                return None
            user = resp.json().get("user")
            if not isinstance(user, dict):
                return None
            if str(user.get("username") or "").lower() != username.lower():
                return None
            pic = (user.get("hd_profile_pic_url_info") or {}).get("url") or user.get("profile_pic_url") or ""
            return {
                "status": "ok",
                "data": {
                    "user": {
                        "id": str(user.get("pk") or user.get("id") or ""),
                        "username": user.get("username") or username,
                        "full_name": user.get("full_name") or "",
                        "biography": user.get("biography") or "",
                        "is_private": bool(user.get("is_private", False)),
                        "followed_by_viewer": bool(user.get("friendship_status", {}).get("following", False)),
                        "edge_followed_by": {"count": int(user.get("follower_count") or 0)},
                        "edge_follow": {"count": int(user.get("following_count") or 0)},
                        "edge_owner_to_timeline_media": {"count": int(user.get("media_count") or 0), "edges": []},
                        "profile_pic_url_hd": pic,
                        "latest_reel_media": int(user.get("latest_reel_media") or 0),
                    }
                },
            }
        except Exception as e:
            logger.debug(f"Mobile usernameinfo failed for @{username}: {e}")
        return None

    def fetch_via_graphql_hash(self, username: str) -> Optional[Dict[str, Any]]:
        url = f"https://www.instagram.com/graphql/query/?query_hash=69cba40317214236af40e7efa697781d&variables={json.dumps({'user_name': username})}"
        self.session.headers["Referer"] = f"https://www.instagram.com/{username}/"
        try:
            resp = self.session.get(url, timeout=15)
            if resp.status_code == 200 and resp.text.lstrip().startswith("{"):
                data = resp.json()
                if data.get("data", {}).get("user"):
                    return {"status": "ok", "data": data.get("data", {})}
        except Exception as e:
            logger.debug(f"GraphQL hash query failed for @{username}: {e}")
        return None

    def _fetch_polaris_posts_paginated(
        self,
        clean_user: str,
        initial_cursor: Optional[str],
        target_limit: int,
        seen_codes: set,
        add_node,
    ) -> bool:
        try:
            from doc_id_registry import get_doc_ids, harvest_doc_ids_from_ssr
        except ImportError:
            from engine.doc_id_registry import get_doc_ids, harvest_doc_ids_from_ssr  # type: ignore

        lsd = self._last_ssr_lsd or ""
        csrf = self._last_ssr_csrf or self.session.cookies.get("csrftoken") or ""
        if not lsd or not csrf:
            html = self._fetch_via_curl_html(f"https://www.instagram.com/{clean_user}/", timeout=14)
            if html:
                self._capture_ssr_tokens(html)
                lsd = self._last_ssr_lsd or lsd
                csrf = self._last_ssr_csrf or self.session.cookies.get("csrftoken") or csrf
        if not lsd:
            return False

        cookies = {k: str(v) for k, v in self.session.cookies.items() if v}
        if csrf:
            cookies["csrftoken"] = csrf

        base_headers = {
            "User-Agent": DESKTOP_UA,
            "Accept": "*/*",
            "Accept-Language": "en-US,en;q=0.9",
            "Content-Type": "application/x-www-form-urlencoded",
            "Origin": "https://www.instagram.com",
            "Referer": f"https://www.instagram.com/{clean_user}/",
            "X-IG-App-ID": APP_ID,
            "X-ASBD-ID": ASBD_ID,
            "X-FB-LSD": lsd,
            "X-IG-WWW-Claim": "0",
            "Sec-Fetch-Dest": "empty",
            "Sec-Fetch-Mode": "cors",
            "Sec-Fetch-Site": "same-origin",
        }
        if csrf:
            base_headers["X-CSRFToken"] = csrf

        doc_ids = get_doc_ids("profile_posts_conn")
        refreshed_docs = False
        cursor = initial_cursor
        got_any = False

        for _page in range(30):
            if len(seen_codes) >= target_limit:
                break
            page_ok = False
            rate_limited = False
            next_cursor: Optional[str] = None
            has_next = False
            tried_ids = list(doc_ids)

            idx = 0
            while idx < len(tried_ids):
                doc_id = tried_ids[idx]
                idx += 1
                vars_obj: Dict[str, Any] = {
                    "after": cursor,
                    "before": None,
                    "data": {
                        "count": 12,
                        "include_reel_media_seen_timestamp": True,
                        "include_relationship_info": True,
                        "latest_besties_reel_media": True,
                        "latest_reel_media": True,
                    },
                    "first": 12,
                    "last": None,
                    "username": clean_user,
                    "__relay_internal__pv__PolarisIsLoggedInrelayprovider": bool(self.has_session),
                }
                form_data = {
                    "av": "0",
                    "__d": "www",
                    "__user": "0",
                    "__a": "1",
                    "lsd": lsd,
                    "fb_api_caller_class": "RelayModern",
                    "fb_api_req_friendly_name": "PolarisProfilePostsTabContentQuery_connection",
                    "doc_id": doc_id,
                    "variables": json.dumps(vars_obj, separators=(",", ":")),
                    "server_timestamps": "true",
                }
                hdrs = dict(base_headers)
                hdrs["X-FB-Friendly-Name"] = "PolarisProfilePostsTabContentQuery_connection"
                code, body, _, new_cookies, _ = self._curl_request(
                    "https://www.instagram.com/graphql/query",
                    method="POST",
                    headers=hdrs,
                    form_data=form_data,
                    cookies=cookies,
                    timeout=15,
                    is_authenticated=self.has_session,
                )
                if new_cookies:
                    cookies.update(new_cookies)
                    if new_cookies.get("csrftoken"):
                        base_headers["X-CSRFToken"] = new_cookies["csrftoken"]

                cleaned = re.sub(r"^\s*for\s*\(\s*;\s*;\s*\)\s*;\s*", "", body or "").lstrip()
                if code in (401, 429) or '"code":1675004' in cleaned or "rate limit exceeded" in cleaned.lower():
                    rate_limited = True
                    try:
                        from net_transport import emit_rate_limit_signal
                    except ImportError:
                        from engine.net_transport import emit_rate_limit_signal  # type: ignore
                    emit_rate_limit_signal(f"posts_gql:http_{code}")
                    break

                if code == 400 and '"code":1675002' in cleaned and not refreshed_docs and self._last_ssr_html:
                    refreshed_docs = True
                    harvested = harvest_doc_ids_from_ssr(
                        self._last_ssr_html,
                        lambda u: self._fetch_via_curl_html(u, timeout=10),
                        target_buckets=("profile_posts_conn",),
                    )
                    for fresh_id in harvested.get("profile_posts_conn", []):
                        if fresh_id not in tried_ids:
                            tried_ids.append(fresh_id)
                    continue

                if code != 200 or not cleaned.startswith("{"):
                    continue
                try:
                    payload = json.loads(cleaned)
                except Exception:
                    continue
                conn = (
                    (payload.get("data") or {}).get("xdt_api__v1__feed__user_timeline_graphql_connection")
                    or (payload.get("data") or {}).get("polaris_ordered_timeline_connection")
                    or {}
                )
                gql_edges = conn.get("edges") or []
                if not gql_edges:
                    continue
                page_ok = True
                got_any = True
                for edge in gql_edges:
                    if len(seen_codes) >= target_limit:
                        break
                    node = edge.get("node") if isinstance(edge, dict) else None
                    if isinstance(node, dict):
                        add_node(node)
                pi = conn.get("page_info") or {}
                has_next = bool(pi.get("has_next_page", False))
                next_cursor = pi.get("end_cursor")
                doc_ids = [doc_id] + [d for d in doc_ids if d != doc_id]
                break

            if rate_limited or not page_ok or not has_next or not next_cursor or next_cursor == cursor:
                break
            cursor = str(next_cursor)
            time.sleep(0.35)

        return got_any

    def _http_get_json_smart(self, url: str, headers: Dict[str, str], timeout: int = 15) -> Optional[Dict[str, Any]]:
        if not self.has_session:
            cookies = {k: str(v) for k, v in self.session.cookies.items() if v}
            code, body, _, new_cookies, _ = self._curl_request(
                url,
                method="GET",
                headers=headers,
                cookies=cookies,
                timeout=timeout,
                is_authenticated=False,
            )
            for ck, cv in new_cookies.items():
                if cv:
                    self.session.cookies.set(ck, str(cv), domain=".instagram.com")
            if code == 200 and body.lstrip().startswith("{"):
                try:
                    return json.loads(body)
                except Exception:
                    return None
            return None
        resp = self.session.get(url, headers=headers, timeout=timeout)
        if resp.status_code == 200 and resp.text.lstrip().startswith("{"):
            return resp.json()
        return None

    def fetch_user_posts(
        self,
        username: str,
        user_id: Optional[str] = None,
        limit: int = 50,
        initial_end_cursor: Optional[str] = None,
        already_seen: Optional[set] = None,
    ) -> List[Dict[str, Any]]:
        clean_user = username.strip().lstrip("@").lower()
        target_limit = 5000 if limit <= 0 else max(1, min(limit, 5000))
        edges: List[Dict[str, Any]] = []
        seen_codes = set(already_seen or set())

        def add_node(node: Dict[str, Any]) -> bool:
            if not isinstance(node, dict) or is_sponsored_or_foreign_node(node, clean_user):
                return False
            code = str(node.get("code") or node.get("shortcode") or "").strip()
            if not code or code in seen_codes:
                return False
            seen_codes.add(code)
            edges.append({"node": node})
            return True

        self._ensure_guest_cookies()

        gw = get_relay_gateway()
        if gw.should_try_first("posts", self.has_session):
            st, gw_edges, gw_meta = gw.fetch_posts(clean_user, limit=target_limit)
            if st in ("SUCCESS", "PARTIAL"):
                for e in gw_edges:
                    if len(seen_codes) >= target_limit:
                        break
                    add_node(e.get("node") or {})
                if len(seen_codes) < target_limit and not edges:
                    r_st, r_edges, _ = gw.fetch_reels(clean_user, limit=target_limit)
                    if r_st in ("SUCCESS", "PARTIAL"):
                        for e in r_edges:
                            if len(seen_codes) >= target_limit:
                                break
                            add_node(e.get("node") or {})
                if edges and (st == "SUCCESS" or not gw_meta.get("has_next_page") or len(seen_codes) >= target_limit):
                    return edges
            elif st == "EMPTY":
                return []

        if len(seen_codes) < target_limit and (initial_end_cursor or not seen_codes):
            self._fetch_polaris_posts_paginated(
                clean_user,
                initial_end_cursor,
                target_limit,
                seen_codes,
                add_node,
            )

        if len(seen_codes) < target_limit and (self.has_session or (user_id and str(user_id).isdigit())):
            next_max_id: Optional[str] = None
            max_pages = max(1, min((target_limit + 32) // 33, 160))
            for _page in range(max_pages):
                if len(seen_codes) >= target_limit:
                    break
                cursor_q = f"&max_id={requests.utils.quote(next_max_id, safe='')}" if next_max_id else ""
                candidates: List[tuple[str, str]] = []
                if user_id and str(user_id).isdigit():
                    if self.has_session:
                        candidates.append((f"https://i.instagram.com/api/v1/feed/user/{user_id}/?count=33{cursor_q}", IG_ANDROID_APP_UA))
                    candidates.append((f"https://www.instagram.com/api/v1/feed/user/{user_id}/?count=33{cursor_q}", DESKTOP_UA))
                candidates.append((f"https://www.instagram.com/api/v1/feed/user/{clean_user}/username/?count=33{cursor_q}", DESKTOP_UA))

                page_more = False
                page_next_cursor: Optional[str] = None
                page_ok = False
                for url, ua in candidates:
                    try:
                        headers = dict(self.session.headers)
                        headers["User-Agent"] = ua
                        headers["Referer"] = f"https://www.instagram.com/{clean_user}/"
                        payload = self._http_get_json_smart(url, headers, timeout=15)
                        if not isinstance(payload, dict):
                            continue
                        items = payload.get("items") or []
                        if not items:
                            continue
                        page_ok = True
                        for node in items:
                            if len(seen_codes) >= target_limit:
                                break
                            add_node(node)
                        page_more = bool(payload.get("more_available", False))
                        page_next_cursor = payload.get("next_max_id")
                        break
                    except Exception as e:
                        logger.debug(f"v1 feed pagination failed ({url}): {e}")

                if not page_ok or not page_more or not page_next_cursor or page_next_cursor == next_max_id:
                    break
                next_max_id = str(page_next_cursor)
                time.sleep(0.25)

        if len(seen_codes) < target_limit and user_id and str(user_id).isdigit() and initial_end_cursor:
            cursor: Optional[str] = initial_end_cursor
            for _page in range(max(25, min((target_limit + 49) // 50, 120))):
                if len(seen_codes) >= target_limit or not cursor:
                    break
                gql_ok = False
                next_cursor: Optional[str] = None
                has_next = False
                for qhash in (
                    "69cba40317214236af40e7efa697781d",
                    "003056d32c2554def87228bc3fd9668a",
                    "e769aa130647d2354c40ea6a439bfc08",
                ):
                    try:
                        variables = json.dumps({"id": str(user_id), "first": 50, "after": cursor})
                        url = f"https://www.instagram.com/graphql/query/?query_hash={qhash}&variables={requests.utils.quote(variables, safe='')}"
                        headers = dict(self.session.headers)
                        headers["Referer"] = f"https://www.instagram.com/{clean_user}/"
                        payload = self._http_get_json_smart(url, headers, timeout=15)
                        if not isinstance(payload, dict):
                            continue
                        tl = (
                            payload
                            .get("data", {})
                            .get("user", {})
                            .get("edge_owner_to_timeline_media", {})
                        )
                        gql_edges = tl.get("edges") or []
                        if not gql_edges:
                            continue
                        gql_ok = True
                        for edge in gql_edges:
                            if len(seen_codes) >= target_limit:
                                break
                            node = edge.get("node") if isinstance(edge, dict) else None
                            if node:
                                add_node(node)
                        pi = tl.get("page_info") or {}
                        has_next = bool(pi.get("has_next_page", False))
                        next_cursor = pi.get("end_cursor")
                        break
                    except Exception as e:
                        logger.debug(f"GraphQL pagination ({qhash[:8]}) failed: {e}")

                if not gql_ok or not has_next or not next_cursor or next_cursor == cursor:
                    break
                cursor = str(next_cursor)
                time.sleep(0.3)

        if len(seen_codes) < target_limit and not self.has_session:
            reels_html = self._fetch_via_curl_html(
                f"https://www.instagram.com/{clean_user}/reels/",
                timeout=14,
            )
            if reels_html:
                parsed_reels = parse_profile_and_posts_from_ssr_html(reels_html, clean_user, limit=target_limit)
                if parsed_reels:
                    for e in (parsed_reels.get("edge_owner_to_timeline_media") or {}).get("edges") or []:
                        if len(seen_codes) >= target_limit:
                            break
                        add_node(e.get("node") or {})

            if len(seen_codes) < target_limit:
                embed_res = self._fetch_embed_profile(clean_user)
                if embed_res:
                    em_edges = (
                        ((embed_res.get("data") or {}).get("user") or {})
                        .get("edge_owner_to_timeline_media", {})
                        .get("edges")
                        or []
                    )
                    for e in em_edges:
                        if len(seen_codes) >= target_limit:
                            break
                        add_node(e.get("node") or {})

        # Stage 3: Instaloader cursor pagination fallback when still below target_limit
        if len(seen_codes) < target_limit and self.has_session:
            try:
                profile = instaloader.Profile.from_username(self.il.context, clean_user)
                for post in profile.get_posts():
                    if len(seen_codes) >= target_limit:
                        break
                    code = post.shortcode
                    if not code or code in seen_codes:
                        continue
                    seen_codes.add(code)
                    edges.append({
                        "node": {
                            "id": str(post.mediaid),
                            "shortcode": code,
                            "display_url": post.url,
                            "is_video": post.is_video,
                            "video_url": post.video_url if post.is_video else None,
                            "edge_media_to_caption": {"edges": [{"node": {"text": post.caption or ""}}]},
                            "edge_media_preview_like": {"count": post.likes or 0},
                            "edge_media_to_comment": {"count": post.comments or 0},
                            "taken_at_timestamp": int(post.date_utc.timestamp()),
                        }
                    })
            except Exception as e:
                logger.debug(f"Instaloader paginated posts fallback failed for @{clean_user}: {e}")

        needs_gw_posts_fallback = (not edges) or (not self.has_session and len(seen_codes) < target_limit)
        if needs_gw_posts_fallback and not gw.should_try_first("posts", self.has_session) and gw.should_try_as_fallback("posts"):
            st, gw_edges, _ = gw.fetch_posts(clean_user, limit=target_limit)
            if st in ("SUCCESS", "PARTIAL"):
                for e in gw_edges:
                    if len(seen_codes) >= target_limit:
                        break
                    add_node(e.get("node") or {})
                if not edges and len(seen_codes) < target_limit:
                    r_st, r_edges, _ = gw.fetch_reels(clean_user, limit=target_limit)
                    if r_st in ("SUCCESS", "PARTIAL"):
                        for e in r_edges:
                            if len(seen_codes) >= target_limit:
                                break
                            add_node(e.get("node") or {})

        return edges

    def _fetch_web_profile_info_curl(self, username: str) -> Optional[Dict[str, Any]]:
        """Native curl HTTP/2 GET against web_profile_info (bypasses Python JA3 TLS blocking & PySocks absence)."""
        for base in (
            f"https://www.instagram.com/api/v1/users/web_profile_info/?username={username}",
            f"https://i.instagram.com/api/v1/users/web_profile_info/?username={username}",
        ):
            headers = {
                "User-Agent": DESKTOP_UA if "www." in base else IG_ANDROID_APP_UA,
                "Accept": "*/*",
                "Accept-Language": "en-US,en;q=0.9",
                "Origin": "https://www.instagram.com",
                "Referer": f"https://www.instagram.com/{username}/",
                "X-Ig-App-Id": APP_ID,
                "X-Asbd-Id": ASBD_ID,
                "X-Requested-With": "XMLHttpRequest",
            }
            code, body, _, err = self._curl_get(base, headers=headers, timeout=15, follow_redirects=False)
            if err:
                emit_engine_log("D", "InstagramClient", f"curl web_profile_info @{username} err: {err}")
                continue
            if code == 200 and body.lstrip().startswith("{"):
                try:
                    data = json.loads(body)
                    user = (data.get("data") or {}).get("user")
                    if user and str(user.get("username") or "").lower() == username.lower():
                        return {"status": "ok", "data": {"user": user}}
                except Exception:
                    pass
            else:
                emit_engine_log("D", "InstagramClient", f"curl web_profile_info @{username} -> HTTP {code}")
        return None

    def fetch_web_profile(self, username: str) -> Dict[str, Any]:
        """Multi-tier profile fetch: Cloud Gateway -> Zero-login SSR -> Public /embed/ -> Mobile API -> Web API (requests+curl) -> Auth SSR -> GraphQL -> Instaloader."""
        clean_user = username.strip().lstrip("@").lower()
        gw = get_relay_gateway()
        diag: List[str] = []

        def _done(tier_name: str, res: Dict[str, Any]) -> Dict[str, Any]:
            u = (res.get("data") or {}).get("user") or {}
            fc = (u.get("edge_followed_by") or {}).get("count", 0)
            fg = (u.get("edge_follow") or {}).get("count", 0)
            mc = (u.get("edge_owner_to_timeline_media") or {}).get("count", 0)
            emit_engine_log(
                "I",
                "InstagramClient",
                f"@{clean_user} OK via {tier_name} (followers={fc}, following={fg}, posts={mc}, session={self.has_session})",
            )
            return res

        if gw.should_try_first("profiles", self.has_session):
            st, gw_prof, gw_err = gw.fetch_user_info(clean_user)
            if st == "SUCCESS" and gw_prof:
                return _done("T0_gateway", gw_prof)
            diag.append(f"T0_gw:{st}({gw_err or ''})")

        # Tier 1: Zero-login Desktop/Mobile SSR HTML (curl HTTP/2 + requests)
        ssr_res = self._fetch_ssr_profile(clean_user, authenticated=False)
        if ssr_res:
            return _done("T1_ssr", ssr_res)
        diag.append("T1_ssr:miss")

        # Tier 1b: Public /embed/ fallback right after SSR for sessionless speed (parity with Android)
        if not self.has_session:
            embed_res = self._fetch_embed_profile(clean_user)
            if embed_res:
                return _done("T1b_embed", embed_res)
            diag.append("T1b_embed:miss")

        # Tier 2: Authenticated Mobile API usernameinfo
        if self.has_session:
            mobile_res = self._fetch_mobile_usernameinfo(clean_user)
            if mobile_res:
                return _done("T2_mobile", mobile_res)
            diag.append("T2_mobile:miss")

        # Tier 3: Web Profile Info API (requests + native curl HTTP/2 fallback)
        self._ensure_guest_cookies()
        url = f"https://www.instagram.com/api/v1/users/web_profile_info/?username={clean_user}"
        self.session.headers["Referer"] = f"https://www.instagram.com/{clean_user}/"
        try:
            resp = self.session.get(url, timeout=15)
            if resp.status_code == 200 and resp.text.lstrip().startswith("{"):
                data = resp.json()
                user = data.get("data", {}).get("user")
                if user and str(user.get("username") or "").lower() == clean_user:
                    return _done("T3_web_api", {"status": "ok", "data": {"user": user}})
            diag.append(f"T3_web_api:http_{resp.status_code}")
        except Exception as e:
            diag.append(f"T3_web_api:err_{type(e).__name__}")

        curl_api = self._fetch_web_profile_info_curl(clean_user)
        if curl_api:
            return _done("T3b_curl_api", curl_api)
        diag.append("T3b_curl_api:miss")

        # Tier 4: Authenticated Desktop SSR HTML
        if self.has_session:
            auth_ssr = self._fetch_ssr_profile(clean_user, authenticated=True)
            if auth_ssr:
                return _done("T4_auth_ssr", auth_ssr)
            diag.append("T4_auth_ssr:miss")

        # Tier 5: Legacy GraphQL query hash
        hash_res = self.fetch_via_graphql_hash(clean_user)
        if hash_res:
            return _done("T5_graphql", hash_res)
        diag.append("T5_graphql:miss")

        # Tier 5.5: Public /embed/ fallback for authenticated sessions too
        if self.has_session:
            embed_res = self._fetch_embed_profile(clean_user)
            if embed_res:
                return _done("T5b_embed", embed_res)
            diag.append("T5b_embed:miss")

        # Tier 6: Instaloader fallback (with loaded session cookies)
        try:
            profile = instaloader.Profile.from_username(self.il.context, clean_user)
            media_count = profile.mediacount if profile.mediacount is not None else 0
            followers = profile.followers if profile.followers is not None else 0
            followees = profile.followees if profile.followees is not None else 0

            posts_edges = []
            if not profile.is_private or getattr(profile, "followed_by_viewer", False):
                try:
                    for idx, post in enumerate(profile.get_posts()):
                        if idx >= 50:
                            break
                        posts_edges.append({
                            "node": {
                                "id": str(post.mediaid),
                                "shortcode": post.shortcode,
                                "display_url": post.url,
                                "is_video": post.is_video,
                                "video_url": post.video_url if post.is_video else None,
                                "edge_media_to_caption": {"edges": [{"node": {"text": post.caption or ""}}]},
                                "edge_media_preview_like": {"count": post.likes or 0},
                                "edge_media_to_comment": {"count": post.comments or 0},
                                "taken_at_timestamp": int(post.date_utc.timestamp()),
                            }
                        })
                except Exception as post_err:
                    logger.debug(f"Instaloader posts extraction error for @{clean_user}: {post_err}")

            return _done(
                "T6_instaloader",
                {
                    "status": "ok",
                    "data": {
                        "user": {
                            "id": str(profile.userid),
                            "username": profile.username,
                            "full_name": profile.full_name or "",
                            "biography": profile.biography or "",
                            "is_private": bool(profile.is_private),
                            "followed_by_viewer": bool(getattr(profile, "followed_by_viewer", False)),
                            "edge_followed_by": {"count": followers},
                            "edge_follow": {"count": followees},
                            "edge_owner_to_timeline_media": {"count": media_count, "edges": posts_edges},
                            "profile_pic_url_hd": profile.profile_pic_url or "",
                        }
                    },
                },
            )
        except Exception as e:
            diag.append(f"T6_instaloader:{str(e)[:80]}")
            if not gw.should_try_first("profiles", self.has_session) and gw.should_try_as_fallback("profiles"):
                st, gw_prof, gw_err = gw.fetch_user_info(clean_user)
                if st == "SUCCESS" and gw_prof:
                    return _done("T7_gateway_fallback", gw_prof)
                diag.append(f"T7_gw:{st}({gw_err or ''})")
            msg = str(e)
            if "Redirected to login" in msg and not self.has_session:
                msg = "Instagram requires an active session cookie on this network. Add your session cookie in Settings or enable Cloud API / Network Shield."
            diag_line = " | ".join(diag)
            emit_engine_log("W", "InstagramClient", f"@{clean_user} FAILED all tiers (session={self.has_session}): {msg} [{diag_line}]")
            return {"status": "error", "message": msg, "diagnostics": diag}

    def fetch_active_user_stories(
        self,
        user_id: Optional[str],
        username: str,
    ) -> List[Dict[str, Any]]:
        """Multi-tier active 24h story extraction: Mobile/Web v1 REST -> Desktop SSR -> GraphQL -> Instaloader."""
        self.last_stories_authoritative = False
        clean_user = username.strip().lstrip("@").lower()
        uid = str(user_id).strip() if user_id and str(user_id).isdigit() else None
        gw = get_relay_gateway()

        # Tier 0: Cloud API Gateway (enables reliable sessionless story notifications)
        if gw.should_try_first("stories", self.has_session):
            st, gw_items, _ = gw.fetch_stories(clean_user)
            if st in ("SUCCESS", "EMPTY", "PARTIAL"):
                self.last_stories_authoritative = st in ("SUCCESS", "EMPTY")
                return gw_items

        # Tier 1: Mobile & Web v1 REST APIs (also attempts guest-bootstrapped web REST when sessionless)
        if uid:
            self._ensure_guest_cookies()
            referer = f"https://www.instagram.com/stories/{clean_user}/"
            candidates = (
                [
                    (f"https://i.instagram.com/api/v1/feed/reels_media/?reel_ids={uid}", IG_ANDROID_APP_UA),
                    (f"https://i.instagram.com/api/v1/feed/user/{uid}/story/", IG_ANDROID_APP_UA),
                    (f"https://www.instagram.com/api/v1/feed/reels_media/?reel_ids={uid}", DESKTOP_UA),
                    (f"https://www.instagram.com/api/v1/feed/user/{uid}/story/", DESKTOP_UA),
                ]
                if self.has_session
                else [
                    (f"https://www.instagram.com/api/v1/feed/reels_media/?reel_ids={uid}", DESKTOP_UA),
                    (f"https://www.instagram.com/api/v1/feed/user/{uid}/story/", DESKTOP_UA),
                ]
            )
            for url, ua in candidates:
                try:
                    headers = dict(self.session.headers)
                    headers["User-Agent"] = ua
                    headers["Referer"] = referer
                    resp = self.session.get(url, headers=headers, timeout=15)
                    if resp.status_code == 200 and resp.text.lstrip().startswith("{"):
                        payload = resp.json()
                        items = parse_reels_media_json(payload, reel_key=uid)
                        if items:
                            self.last_stories_authoritative = self.has_session
                            return items
                        if self.has_session and isinstance(payload, dict) and payload.get("status") == "ok":
                            reels_map = payload.get("reels") if isinstance(payload.get("reels"), dict) else {}
                            explicit_reel = reels_map.get(uid) or payload.get("reel")
                            if isinstance(explicit_reel, dict):
                                explicit_items = explicit_reel.get("items")
                                latest_rm = explicit_reel.get("latest_reel_media")
                                if isinstance(explicit_items, list) and len(explicit_items) == 0 and (latest_rm == 0 or latest_rm is None):
                                    self.last_stories_authoritative = True
                except Exception as e:
                    logger.debug(f"v1 active stories failed ({url}): {e}")

        # Tier 2: Desktop SSR on /stories/<username>/ with full Chrome headers + cookies
        try:
            self._ensure_guest_cookies()
            ssr_url = f"https://www.instagram.com/stories/{clean_user}/"
            doc_headers = {
                "User-Agent": DESKTOP_UA,
                "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8",
                "Accept-Language": "en-US,en;q=0.9",
                "Sec-Ch-Ua": '"Google Chrome";v="131", "Chromium";v="131", "Not_A Brand";v="24"',
                "Sec-Ch-Ua-Mobile": "?0",
                "Sec-Ch-Ua-Platform": '"Windows"',
                "Sec-Fetch-Dest": "document",
                "Sec-Fetch-Mode": "navigate",
                "Sec-Fetch-Site": "same-origin",
                "Sec-Fetch-User": "?1",
                "Upgrade-Insecure-Requests": "1",
                "Referer": f"https://www.instagram.com/{clean_user}/",
            }
            resp = self.session.get(ssr_url, headers=doc_headers, timeout=15)
            if resp.status_code == 200 and resp.text:
                items = parse_stories_from_ssr_html(resp.text)
                if items:
                    return items
        except Exception as e:
            logger.debug(f"SSR active stories failed for @{clean_user}: {e}")

        # Tier 3: GraphQL reels_media query_hash
        if uid and self.has_session:
            try:
                gql_vars = json.dumps({"reel_ids": [uid], "precomposed_overlay": False})
                url = f"https://www.instagram.com/graphql/query/?query_hash=452461bc5c9e67e8280862c4335b390c&variables={requests.utils.quote(gql_vars, safe='')}"
                headers = dict(self.session.headers)
                headers["Referer"] = f"https://www.instagram.com/stories/{clean_user}/"
                resp = self.session.get(url, headers=headers, timeout=15)
                if resp.status_code == 200 and resp.text.lstrip().startswith("{"):
                    items = parse_reels_media_json(resp.json(), reel_key=uid)
                    if items:
                        return items
            except Exception as e:
                logger.debug(f"GraphQL active stories failed for @{clean_user}: {e}")

        # Tier 4: Instaloader stories fallback (authenticated)
        if uid and self.has_session:
            try:
                results = []
                for story in self.il.get_stories(userids=[int(uid)]):
                    for item in story.get_items():
                        cdn_url = item.video_url if (item.is_video and item.video_url) else item.url
                        if cdn_url:
                            results.append({
                                "id": str(item.mediaid),
                                "media_type": "video" if item.is_video else "image",
                                "cdn_url": cdn_url,
                                "thumb_url": item.url or cdn_url,
                                "taken_at": int(item.date_utc.timestamp()),
                                "dimensions": {},
                            })
                if results:
                    return results
            except Exception as e:
                logger.debug(f"Instaloader active stories failed for @{clean_user}: {e}")

        if not gw.should_try_first("stories", self.has_session) and gw.should_try_as_fallback("stories"):
            st, gw_items, _ = gw.fetch_stories(clean_user)
            if st in ("SUCCESS", "EMPTY", "PARTIAL"):
                self.last_stories_authoritative = st in ("SUCCESS", "EMPTY")
                return gw_items

        return []

    def fetch_user_highlights(
        self,
        user_id: str,
        username: Optional[str] = None,
        is_private: bool = False,
    ) -> List[Dict[str, Any]]:
        """Multi-tier highlight trays: Public SSR -> Mobile/Web v1 REST -> Auth SSR -> GraphQL -> Instaloader."""
        self.last_highlights_authoritative = False
        clean_user = (username or "").strip().lstrip("@").lower()
        uid = str(user_id).strip() if user_id and str(user_id).isdigit() else None
        gw = get_relay_gateway()

        if not is_private and clean_user and gw.should_try_first("stories", self.has_session):
            st, gw_hl, _ = gw.fetch_highlights(clean_user)
            if st in ("SUCCESS", "EMPTY", "PARTIAL"):
                self.last_highlights_authoritative = st in ("SUCCESS", "EMPTY")
                return gw_hl

        doc_headers = {
            "User-Agent": DESKTOP_UA,
            "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8",
            "Accept-Language": "en-US,en;q=0.9",
            "Sec-Ch-Ua": '"Google Chrome";v="131", "Chromium";v="131", "Not_A Brand";v="24"',
            "Sec-Ch-Ua-Mobile": "?0",
            "Sec-Ch-Ua-Platform": '"Windows"',
            "Sec-Fetch-Dest": "document",
            "Sec-Fetch-Mode": "navigate",
            "Sec-Fetch-Site": "none",
            "Sec-Fetch-User": "?1",
            "Upgrade-Insecure-Requests": "1",
        }

        # Tier 1: Zero-Login Desktop SSR HTML with guest cookies
        if not is_private and clean_user:
            try:
                self._ensure_guest_cookies()
                resp = self.session.get(f"https://www.instagram.com/{clean_user}/", headers=doc_headers, timeout=15)
                if resp.status_code == 200 and resp.text:
                    ssr_trays = parse_highlights_from_ssr_html(resp.text)
                    if ssr_trays:
                        self.last_highlights_authoritative = True
                        return ssr_trays
            except Exception as e:
                logger.debug(f"Zero-login SSR highlights failed for @{clean_user}: {e}")

        # Tier 2: Authenticated Mobile & Web v1 REST highlights_tray
        if uid and self.has_session:
            referer = f"https://www.instagram.com/{clean_user}/" if clean_user else "https://www.instagram.com/"
            for tray_url, ua in (
                (f"https://i.instagram.com/api/v1/highlights/{uid}/highlights_tray/", IG_ANDROID_APP_UA),
                (f"https://www.instagram.com/api/v1/highlights/{uid}/highlights_tray/", DESKTOP_UA),
            ):
                try:
                    headers = dict(self.session.headers)
                    headers["User-Agent"] = ua
                    headers["Referer"] = referer
                    resp = self.session.get(tray_url, headers=headers, timeout=15)
                    if resp.status_code == 200 and resp.text.lstrip().startswith("{"):
                        tray = resp.json().get("tray")
                        if isinstance(tray, list):
                            self.last_highlights_authoritative = True
                            results = []
                            for obj in tray:
                                cover_media = obj.get("cover_media") or {}
                                cover = (
                                    (cover_media.get("cropped_image_version") or {}).get("url")
                                    or (cover_media.get("full_image_version") or {}).get("url")
                                    or ""
                                )
                                results.append({
                                    "id": str(obj.get("id")),
                                    "title": str(obj.get("title") or "Highlight").strip() or "Highlight",
                                    "cover_url": cover,
                                    "media_count": int(obj.get("media_count") or 0),
                                })
                            return results
                except Exception as e:
                    logger.debug(f"v1 highlights_tray failed ({tray_url}): {e}")

        # Tier 3: Authenticated SSR HTML
        if self.has_session and clean_user:
            try:
                resp = self.session.get(f"https://www.instagram.com/{clean_user}/", headers=doc_headers, timeout=15)
                if resp.status_code == 200 and resp.text:
                    ssr_trays = parse_highlights_from_ssr_html(resp.text)
                    if ssr_trays:
                        return ssr_trays
            except Exception as e:
                logger.debug(f"Authenticated SSR highlights failed for @{clean_user}: {e}")

        # Tier 4: Legacy GraphQL query_hash
        if uid:
            url = f"https://www.instagram.com/graphql/query/?query_hash=d4d88dc1500312af6f937f7b804c68c3&variables={requests.utils.quote(json.dumps({'user_id': uid, 'include_highlight_reels': True}), safe='')}"
            self.session.headers["Referer"] = "https://www.instagram.com/"
            try:
                resp = self.session.get(url, timeout=15)
                if resp.status_code == 200 and resp.text.lstrip().startswith("{"):
                    edges = resp.json().get("data", {}).get("user", {}).get("edge_highlight_reels", {}).get("edges", [])
                    results = []
                    for edge in edges:
                        node = edge.get("node", {})
                        results.append({
                            "id": str(node.get("id")),
                            "title": str(node.get("title") or "Highlight").strip() or "Highlight",
                            "cover_url": (node.get("cover_media") or {}).get("thumbnail_src") or "",
                            "media_count": int(node.get("media_count") or 0),
                        })
                    if results:
                        return results
            except Exception as e:
                logger.debug(f"Highlights GraphQL failed for {uid}: {e}")

        # Tier 5: Instaloader highlights fallback (authenticated)
        if uid and self.has_session:
            try:
                profile = instaloader.Profile.from_id(self.il.context, int(uid))
                results = []
                for highlight in self.il.get_highlights(user=profile):
                    results.append({
                        "id": f"highlight:{highlight.unique_id}",
                        "title": highlight.title or "Highlight",
                        "cover_url": highlight.cover_url or "",
                        "media_count": highlight.itemcount,
                    })
                return results
            except Exception as e:
                logger.debug(f"Instaloader highlight fallback error for {uid}: {e}")

        if not is_private and clean_user and not gw.should_try_first("stories", self.has_session) and gw.should_try_as_fallback("stories"):
            st, gw_hl, _ = gw.fetch_highlights(clean_user)
            if st in ("SUCCESS", "EMPTY", "PARTIAL"):
                self.last_highlights_authoritative = st in ("SUCCESS", "EMPTY")
                return gw_hl

        return []

    def fetch_highlight_stories(self, highlight_id: str) -> List[Dict[str, Any]]:
        """Multi-tier highlight story extraction: Mobile/Web v1 REST -> Desktop SSR -> GraphQL -> Instaloader."""
        numeric_id = str(highlight_id).replace("highlight:", "").strip()
        if not numeric_id:
            return []
        clean_id = f"highlight:{numeric_id}"
        encoded_id = requests.utils.quote(clean_id, safe="")
        referer = f"https://www.instagram.com/stories/highlights/{numeric_id}/"
        gw = get_relay_gateway()

        if gw.should_try_first("stories", self.has_session):
            st, gw_items, _ = gw.fetch_highlight_stories(clean_id)
            if st in ("SUCCESS", "EMPTY", "PARTIAL"):
                return gw_items

        # Tier 1: Mobile & Web v1 reels_media
        self._ensure_guest_cookies()
        v1_candidates = (
            [
                (f"https://i.instagram.com/api/v1/feed/reels_media/?reel_ids={encoded_id}", IG_ANDROID_APP_UA),
                (f"https://www.instagram.com/api/v1/feed/reels_media/?reel_ids={encoded_id}", DESKTOP_UA),
            ]
            if self.has_session
            else [(f"https://www.instagram.com/api/v1/feed/reels_media/?reel_ids={encoded_id}", DESKTOP_UA)]
        )
        for v1_url, ua in v1_candidates:
            try:
                headers = dict(self.session.headers)
                headers["User-Agent"] = ua
                headers["Referer"] = referer
                resp = self.session.get(v1_url, headers=headers, timeout=15)
                if resp.status_code == 200 and resp.text.lstrip().startswith("{"):
                    stories = parse_reels_media_json(resp.json(), reel_key=clean_id)
                    if stories:
                        return stories
            except Exception as e:
                logger.debug(f"v1 reels_media failed ({v1_url}): {e}")

        # Tier 2: Desktop SSR on /stories/highlights/<numeric_id>/ with full Chrome headers + cookies
        try:
            doc_headers = {
                "User-Agent": DESKTOP_UA,
                "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8",
                "Accept-Language": "en-US,en;q=0.9",
                "Sec-Ch-Ua": '"Google Chrome";v="131", "Chromium";v="131", "Not_A Brand";v="24"',
                "Sec-Ch-Ua-Mobile": "?0",
                "Sec-Ch-Ua-Platform": '"Windows"',
                "Sec-Fetch-Dest": "document",
                "Sec-Fetch-Mode": "navigate",
                "Sec-Fetch-Site": "same-origin",
                "Sec-Fetch-User": "?1",
                "Upgrade-Insecure-Requests": "1",
                "Referer": "https://www.instagram.com/",
            }
            resp = self.session.get(referer, headers=doc_headers, timeout=15)
            if resp.status_code == 200 and resp.text:
                stories = parse_stories_from_ssr_html(resp.text)
                if stories:
                    return stories
        except Exception as e:
            logger.debug(f"SSR highlight stories failed for {clean_id}: {e}")

        # Tier 3: Legacy GraphQL query_hash
        url = f"https://www.instagram.com/graphql/query/?query_hash=452461bc5c9e67e8280862c4335b390c&variables={requests.utils.quote(json.dumps({'highlight_reel_ids': [clean_id]}), safe='')}"
        self.session.headers["Referer"] = referer
        try:
            resp = self.session.get(url, timeout=15)
            if resp.status_code == 200 and resp.text.lstrip().startswith("{"):
                stories = parse_reels_media_json(resp.json(), reel_key=clean_id)
                if stories:
                    return stories
        except Exception as e:
            logger.debug(f"Highlight stories GraphQL failed for {clean_id}: {e}")

        if not gw.should_try_first("stories", self.has_session) and gw.should_try_as_fallback("stories"):
            st, gw_items, _ = gw.fetch_highlight_stories(clean_id)
            if st in ("SUCCESS", "PARTIAL"):
                return gw_items

        return []

    def _fetch_friendship_list(
        self,
        user_id: str,
        kind: str,
        username: Optional[str] = None,
        limit: int = 500,
    ) -> List[Dict[str, Any]]:
        """Paginated multi-tier followers/following list fetcher (Mobile v1 -> Web v1 -> GraphQL -> Instaloader)."""
        uid = str(user_id or "").strip()
        clean_user = (username or "").strip().lstrip("@").lower()
        target_limit = max(1, min(limit, 1000))
        gw = get_relay_gateway()
        if clean_user and gw.should_try_first("audience", self.has_session):
            st, gw_users, _ = (
                gw.fetch_followers(clean_user) if kind == "followers" else gw.fetch_followings(clean_user)
            )
            if st in ("SUCCESS", "EMPTY", "PARTIAL"):
                return gw_users[:target_limit]
        if not uid.isdigit():
            return []
        results: List[Dict[str, Any]] = []
        seen = set()

        def add_user(u: Dict[str, Any]):
            uname = str(u.get("username") or "").strip()
            if not uname:
                return
            key = uname.lower()
            if key in seen:
                return
            seen.add(key)
            results.append({
                "id": str(u.get("pk") or u.get("id") or ""),
                "username": uname,
                "full_name": str(u.get("full_name") or ""),
                "profile_pic_url": str(u.get("profile_pic_url") or ""),
                "is_private": bool(u.get("is_private", False)),
            })

        self._ensure_guest_cookies()
        referer = f"https://www.instagram.com/{clean_user}/{kind}/" if clean_user else "https://www.instagram.com/"

        # Tier 1: Mobile + Web v1 friendships API with next_max_id pagination
        if self.has_session:
            next_max_id: Optional[str] = None
            max_pages = max(1, min((target_limit + 49) // 50, 20))
            for _ in range(max_pages):
                if len(results) >= target_limit:
                    break
                page_size = min(100, target_limit - len(results))
                max_q = f"&max_id={requests.utils.quote(next_max_id, safe='')}" if next_max_id else ""
                search_q = "&search_surface=follow_list_page" if kind == "followers" else ""
                candidates = [
                    (f"https://i.instagram.com/api/v1/friendships/{uid}/{kind}/?count={page_size}{max_q}", IG_ANDROID_APP_UA),
                    (f"https://www.instagram.com/api/v1/friendships/{uid}/{kind}/?count={page_size}{search_q}{max_q}", DESKTOP_UA),
                ]
                page_ok = False
                page_next: Optional[str] = None
                before_len = len(results)
                for url, ua in candidates:
                    try:
                        headers = dict(self.session.headers)
                        headers["User-Agent"] = ua
                        headers["Referer"] = referer
                        resp = self.session.get(url, headers=headers, timeout=15)
                        if resp.status_code != 200 or not resp.text.lstrip().startswith("{"):
                            continue
                        payload = resp.json()
                        users = payload.get("users")
                        if not isinstance(users, list):
                            continue
                        page_ok = True
                        for u in users:
                            if len(results) >= target_limit:
                                break
                            if isinstance(u, dict):
                                add_user(u)
                        page_next = payload.get("next_max_id")
                        break
                    except Exception as e:
                        logger.debug(f"v1 friendships {kind} failed ({url}): {e}")

                if not page_ok or not page_next or str(page_next) == str(next_max_id) or len(results) == before_len:
                    break
                next_max_id = str(page_next)
                time.sleep(0.25)

        if results:
            return results

        # Tier 2: GraphQL pagination fallback
        qhash = "5aedd8a53048e9663c401fa0098046e7" if kind == "followers" else "d04b0a864b4b54837c0d870b0e77e076"
        edge_key = "edge_followed_by" if kind == "followers" else "edge_follow"
        cursor: Optional[str] = None
        for _ in range(12):
            if len(results) >= target_limit:
                break
            vars_obj: Dict[str, Any] = {"id": uid, "first": min(50, target_limit - len(results))}
            if cursor:
                vars_obj["after"] = cursor
            url = f"https://www.instagram.com/graphql/query/?query_hash={qhash}&variables={requests.utils.quote(json.dumps(vars_obj), safe='')}"
            try:
                headers = dict(self.session.headers)
                headers["Referer"] = referer
                resp = self.session.get(url, headers=headers, timeout=15)
                if resp.status_code != 200 or not resp.text.lstrip().startswith("{"):
                    break
                edge = (resp.json().get("data") or {}).get("user", {}).get(edge_key) or {}
                edges = edge.get("edges") or []
                if not edges:
                    break
                for item in edges:
                    node = item.get("node") if isinstance(item, dict) else None
                    if isinstance(node, dict):
                        add_user(node)
                pi = edge.get("page_info") or {}
                if not pi.get("has_next_page") or not pi.get("end_cursor"):
                    break
                cursor = str(pi.get("end_cursor"))
                time.sleep(0.25)
            except Exception as e:
                logger.debug(f"GraphQL {kind} query failed: {e}")
                break

        if results:
            return results

        # Tier 3: Instaloader fallback (authenticated)
        if self.has_session:
            try:
                profile = instaloader.Profile.from_id(self.il.context, int(uid))
                iterator = profile.get_followers() if kind == "followers" else profile.get_followees()
                for p in iterator:
                    if len(results) >= target_limit:
                        break
                    add_user({
                        "id": str(p.userid),
                        "username": p.username,
                        "full_name": p.full_name or "",
                        "profile_pic_url": p.profile_pic_url or "",
                        "is_private": bool(p.is_private),
                    })
            except Exception as e:
                logger.debug(f"Instaloader {kind} fallback failed: {e}")

        if not results and clean_user and not gw.should_try_first("audience", self.has_session) and gw.should_try_as_fallback("audience"):
            st, gw_users, _ = (
                gw.fetch_followers(clean_user) if kind == "followers" else gw.fetch_followings(clean_user)
            )
            if st in ("SUCCESS", "PARTIAL"):
                return gw_users[:target_limit]

        return results

    def fetch_followers_list(self, user_id: str, username: Optional[str] = None, limit: int = 500) -> List[Dict[str, Any]]:
        return self._fetch_friendship_list(user_id, "followers", username=username, limit=limit)

    def fetch_following_list(self, user_id: str, username: Optional[str] = None, limit: int = 500) -> List[Dict[str, Any]]:
        return self._fetch_friendship_list(user_id, "following", username=username, limit=limit)
