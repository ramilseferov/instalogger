"""Legacy ScraperAPI / Custom HTTPS POST JSON adapter preserving 100% backward compatibility."""

from __future__ import annotations

import json
from typing import Any, Dict, List, Optional, Tuple

from .base import (
    AdapterResponse,
    BaseProviderAdapter,
    classify_http_failure,
    extract_error_message,
    host_pinned_http_request,
    is_quota_error,
    parse_timestamp_sec,
    sanitize_media_url,
)

DEFAULT_SCRAPERAPI_BASE_URL = "https://scraperapi.to/scrape/instagram-scraper"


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


def _extract_next_cursor(container: Optional[Dict[str, Any]], prev_cursor: Optional[str] = None) -> Optional[str]:
    if not isinstance(container, dict):
        return None
    for sub in (container.get("pageInfo"), container.get("page_info"), container.get("pagination"), container):
        if not isinstance(sub, dict):
            continue
        for key in ("endCursor", "end_cursor", "nextCursor", "next_cursor", "nextPageToken", "next_max_id", "cursor"):
            val = sub.get(key)
            if isinstance(val, str) and val.strip():
                cand = val.strip()
                if cand != prev_cursor:
                    return cand
    return None


class ScraperApiAdapter(BaseProviderAdapter):
    provider_id = "scraperapi"
    default_base_url = DEFAULT_SCRAPERAPI_BASE_URL
    credits_unit = "calls"
    free_limit = 1_000
    supports_zero_credit_sync = False
    capabilities = {
        "profiles",
        "posts",
        "reels",
        "stories",
        "highlights",
        "highlight_items",
        "comments",
        "tagged_posts",
        "audience",
    }

    def _post(
        self,
        slot: Dict[str, Any],
        endpoint: str,
        payload: Dict[str, Any],
        global_base_url: str = "",
    ) -> Tuple[bool, AdapterResponse, Optional[Dict[str, Any]]]:
        base = self.resolve_base_url(slot, global_base_url)
        url = f"{base}/{endpoint.lstrip('/')}"
        code, raw_body, _headers, latency_ms, net_err = host_pinned_http_request(
            "POST",
            url,
            auth_headers={"Authorization": f"Bearer {slot['api_key']}"},
            json_body=payload,
            timeout_sec=120,
            expected_host=self.expected_host(base),
        )
        parsed: Optional[Dict[str, Any]] = None
        if raw_body.strip().startswith("{"):
            try:
                cand = json.loads(raw_body)
                if isinstance(cand, dict):
                    parsed = cand
            except Exception:
                parsed = None

        if net_err is not None:
            return False, AdapterResponse(status="NETWORK_ERROR", http_code=0, latency_ms=latency_ms, error=net_err), None

        if not (200 <= code <= 299):
            st, msg = classify_http_failure(code, parsed, None)
            spent = 0 if st in ("QUOTA_EXCEEDED", "AUTH_ERROR", "RATE_LIMITED") else 1
            return False, AdapterResponse(status=st, http_code=code, latency_ms=latency_ms, error=msg, credits_used=spent), parsed

        if parsed is None:
            return (
                False,
                AdapterResponse(
                    status="API_ERROR",
                    http_code=code,
                    latency_ms=latency_ms,
                    error="Invalid JSON response from gateway",
                    credits_used=1,
                ),
                None,
            )

        if parsed.get("error"):
            msg = extract_error_message(parsed, "Gateway returned error payload")
            if is_quota_error(code, msg):
                return False, AdapterResponse(status="QUOTA_EXCEEDED", http_code=code, latency_ms=latency_ms, error=msg, credits_used=0), parsed
            return False, AdapterResponse(status="API_ERROR", http_code=code, latency_ms=latency_ms, error=msg, credits_used=1), parsed

        return True, AdapterResponse(status="SUCCESS", http_code=code, latency_ms=latency_ms, credits_used=1), parsed

    def fetch_user_info(self, slot: Dict[str, Any], username: str, global_base_url: str = "") -> AdapterResponse:
        clean = username.strip().lstrip("@").lower()
        ok, resp, root = self._post(slot, "userInfo", {"username": clean}, global_base_url=global_base_url)
        if not ok:
            return resp
        container = _unwrap_result(root)
        u = (container or {}).get("user") or (container or {}).get("owner") or (container or {}).get("profile") or container
        if not isinstance(u, dict):
            resp.status = "API_ERROR"
            return resp
        uid = str(u.get("userId") or u.get("id") or u.get("pk") or "")
        uname = str(u.get("username") or clean)
        full_name = str(u.get("fullName") or u.get("full_name") or "")
        bio = str(u.get("biography") or u.get("bio") or "")
        avatar = sanitize_media_url(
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
            resp.status = "API_ERROR"
            return resp
        resp.data = {
            "status": "ok",
            "data": {
                "user": {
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
            },
        }
        return resp

    def _parse_stories(self, ok: bool, resp: AdapterResponse, root: Optional[Dict[str, Any]]) -> AdapterResponse:
        if not ok:
            return resp
        container = _unwrap_result(root)
        if not isinstance(container, dict):
            resp.status = "API_ERROR"
            return resp
        arr = container.get("items")
        if arr is None:
            arr = container.get("stories")
        if arr is None:
            arr = container.get("reels")
        if not isinstance(arr, list):
            resp.status = "API_ERROR"
            return resp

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
            primary_url = sanitize_media_url(
                obj.get("url")
                or (obj.get("videoUrl") or obj.get("video_url") if is_video else None)
                or first_ver
                or obj.get("thumbnailUrl")
                or obj.get("displayUrl")
                or ""
            )
            if not primary_url:
                continue
            thumb_url = sanitize_media_url(obj.get("thumbnailUrl") or obj.get("thumbnail_url") or obj.get("displayUrl") or "") or primary_url
            audio_obj = obj.get("audio") if isinstance(obj.get("audio"), dict) else {}
            audio_url = sanitize_media_url(audio_obj.get("url") or obj.get("audioUrl") or "")
            items.append({
                "id": sid,
                "media_type": "video" if is_video else "image",
                "cdn_url": primary_url,
                "thumb_url": thumb_url,
                "audio_url": audio_url or None,
                "taken_at": parse_timestamp_sec(obj.get("takenAt") or obj.get("taken_at") or obj.get("timestamp") or 0),
                "dimensions": {
                    "width": int(obj.get("width") or 0),
                    "height": int(obj.get("height") or 0),
                },
            })
        next_cur = _extract_next_cursor(container, prev_cursor=cursor)
        more = (_has_next_page(container) or bool(next_cur)) and bool(next_cur)
        resp.data = items
        resp.has_next_page = more
        resp.next_cursor = next_cur
        resp.status = "EMPTY" if not items else ("PARTIAL" if more else "SUCCESS")
        return resp

    def fetch_stories(self, slot: Dict[str, Any], username: str, global_base_url: str = "") -> AdapterResponse:
        clean = username.strip().lstrip("@").lower()
        return self._parse_stories(*self._post(slot, "stories", {"username": clean}, global_base_url=global_base_url))

    def fetch_highlights(self, slot: Dict[str, Any], username: str, global_base_url: str = "") -> AdapterResponse:
        clean = username.strip().lstrip("@").lower()
        ok, resp, root = self._post(slot, "highlights", {"username": clean}, global_base_url=global_base_url)
        if not ok:
            return resp
        container = _unwrap_result(root)
        if not isinstance(container, dict):
            resp.status = "API_ERROR"
            return resp
        arr = container.get("items")
        if arr is None:
            arr = container.get("highlights") or container.get("tray")
        if not isinstance(arr, list):
            resp.status = "API_ERROR"
            return resp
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
            results.append({
                "id": full_id,
                "title": str(obj.get("title") or "Highlight").strip() or "Highlight",
                "cover_url": sanitize_media_url(obj.get("coverUrl") or obj.get("cover_url") or obj.get("thumbnailUrl") or obj.get("url") or ""),
                "media_count": int(obj.get("mediaCount") or obj.get("media_count") or obj.get("itemsCount") or 0),
            })
        more = _has_next_page(container)
        resp.data = results
        resp.has_next_page = more
        resp.status = "EMPTY" if not results else ("PARTIAL" if more else "SUCCESS")
        return resp

    def fetch_highlight_stories(
        self, slot: Dict[str, Any], highlight_id: str, global_base_url: str = ""
    ) -> AdapterResponse:
        raw = str(highlight_id or "").strip()
        full_id = raw if raw.startswith("highlight:") else f"highlight:{raw}"
        return self._parse_stories(*self._post(slot, "highlightStories", {"highlightId": full_id}, global_base_url=global_base_url))

    def _fetch_media_edges(
        self,
        slot: Dict[str, Any],
        endpoint: str,
        username: str,
        cursor: Optional[str] = None,
        global_base_url: str = "",
    ) -> AdapterResponse:
        clean = username.strip().lstrip("@").lower()
        payload: Dict[str, Any] = {"username": clean}
        if cursor:
            payload["endCursor"] = cursor
        ok, resp, root = self._post(slot, endpoint, payload, global_base_url=global_base_url)
        if not ok:
            return resp
        container = _unwrap_result(root)
        if not isinstance(container, dict):
            resp.status = "API_ERROR"
            return resp
        arr = container.get("items")
        if arr is None:
            arr = container.get("posts") or container.get("reels")
        if not isinstance(arr, list):
            resp.status = "API_ERROR"
            return resp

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
            video_url = sanitize_media_url(obj.get("videoUrl") or obj.get("video_url") or (obj.get("url") if is_video else "") or "")
            display_url = sanitize_media_url(obj.get("thumbnailUrl") or obj.get("displayUrl") or obj.get("display_url") or obj.get("url") or video_url or "")
            cap_val = obj.get("caption")
            caption_text = cap_val.get("text", "") if isinstance(cap_val, dict) else str(cap_val or "")
            edges.append({
                "node": {
                    "id": str(obj.get("id") or obj.get("pk") or code),
                    "shortcode": code,
                    "code": code,
                    "display_url": display_url,
                    "is_video": is_video,
                    "video_url": video_url or None,
                    "edge_media_to_caption": {"edges": [{"node": {"text": caption_text}}]},
                    "edge_media_preview_like": {"count": int(obj.get("likesCount") or obj.get("likeCount") or obj.get("like_count") or 0)},
                    "edge_media_to_comment": {"count": int(obj.get("commentsCount") or obj.get("commentCount") or obj.get("comment_count") or 0)},
                    "taken_at_timestamp": parse_timestamp_sec(obj.get("takenAt") or obj.get("taken_at") or obj.get("timestamp") or 0),
                    "owner": {"username": clean},
                }
            })
        next_cur = _extract_next_cursor(container, prev_cursor=cursor)
        more = (_has_next_page(container) or bool(next_cur)) and bool(next_cur)
        resp.data = edges
        resp.has_next_page = more
        resp.next_cursor = next_cur
        resp.status = "EMPTY" if not edges else ("PARTIAL" if more else "SUCCESS")
        return resp

    def fetch_posts(
        self,
        slot: Dict[str, Any],
        username: str,
        cursor: Optional[str] = None,
        limit: int = 24,
        global_base_url: str = "",
        newer_than: Optional[str] = None,
    ) -> AdapterResponse:
        return self._fetch_media_edges(slot, "posts", username, cursor=cursor, global_base_url=global_base_url)

    def fetch_reels(
        self,
        slot: Dict[str, Any],
        username: str,
        cursor: Optional[str] = None,
        limit: int = 24,
        global_base_url: str = "",
    ) -> AdapterResponse:
        return self._fetch_media_edges(slot, "reels", username, cursor=cursor, global_base_url=global_base_url)

    def fetch_tagged_posts(
        self, slot: Dict[str, Any], username: str, cursor: Optional[str] = None, limit: int = 24, global_base_url: str = ""
    ) -> AdapterResponse:
        return self._fetch_media_edges(slot, "taggedPosts", username, cursor=cursor, global_base_url=global_base_url)

    def _fetch_users(
        self, slot: Dict[str, Any], endpoint: str, payload: Dict[str, Any], global_base_url: str = ""
    ) -> AdapterResponse:
        ok, resp, root = self._post(slot, endpoint, payload, global_base_url=global_base_url)
        if not ok:
            return resp
        container = _unwrap_result(root)
        if not isinstance(container, dict):
            resp.status = "API_ERROR"
            return resp
        arr = container.get("items") or container.get("users") or container.get("followers") or container.get("followings")
        if not isinstance(arr, list):
            resp.status = "API_ERROR"
            return resp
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
                "profile_pic_url": sanitize_media_url(u.get("avatarUrl") or u.get("profilePicUrl") or u.get("profile_pic_url") or ""),
                "is_private": bool(u.get("isPrivate") if "isPrivate" in u else u.get("is_private", False)),
            })
        more = _has_next_page(container)
        resp.data = users
        resp.has_next_page = more
        resp.status = "EMPTY" if not users else ("PARTIAL" if more else "SUCCESS")
        return resp

    def fetch_followers(self, slot: Dict[str, Any], username: str, global_base_url: str = "") -> AdapterResponse:
        return self._fetch_users(slot, "followers", {"username": username.strip().lstrip("@").lower()}, global_base_url=global_base_url)

    def fetch_followings(self, slot: Dict[str, Any], username: str, global_base_url: str = "") -> AdapterResponse:
        return self._fetch_users(slot, "followings", {"username": username.strip().lstrip("@").lower()}, global_base_url=global_base_url)

    def fetch_likers(self, slot: Dict[str, Any], shortcode: str, global_base_url: str = "") -> AdapterResponse:
        return self._fetch_users(slot, "likers", {"shortcode": shortcode.strip()}, global_base_url=global_base_url)

    def fetch_comments(
        self,
        slot: Dict[str, Any],
        shortcode: str,
        cursor: Optional[str] = None,
        limit: int = 100,
        global_base_url: str = "",
    ) -> AdapterResponse:
        clean = shortcode.strip().split("/")[0].split("?")[0]
        payload: Dict[str, Any] = {"shortcode": clean}
        if cursor:
            payload["endCursor"] = cursor
        ok, resp, root = self._post(slot, "comments", payload, global_base_url=global_base_url)
        if not ok:
            return resp
        container = _unwrap_result(root)
        if not isinstance(container, dict):
            resp.status = "API_ERROR"
            return resp
        arr = container.get("items")
        if arr is None:
            arr = container.get("comments")
        if not isinstance(arr, list):
            resp.status = "API_ERROR"
            return resp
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
            items.append({
                "comment_id": cid,
                "parent_comment_id": str(c.get("parentCommentId") or c.get("parent_comment_id") or "") or None,
                "author_username": uname,
                "author_id": str(author.get("userId") or author.get("id") or author.get("pk") or ""),
                "author_full_name": str(author.get("fullName") or author.get("full_name") or ""),
                "is_verified": bool(author.get("isVerified") or author.get("is_verified", False)),
                "text": str(c.get("text") or c.get("comment") or ""),
                "created_at_sec": parse_timestamp_sec(c.get("createdAt") or c.get("created_at") or c.get("takenAt") or 0),
                "like_count": int(c.get("likesCount") or c.get("likeCount") or c.get("comment_like_count") or 0),
                "reply_count": int(c.get("repliesCount") or c.get("replyCount") or c.get("child_comment_count") or 0),
            })
        next_cur = _extract_next_cursor(container, prev_cursor=cursor)
        more = (_has_next_page(container) or bool(next_cur)) and bool(next_cur)
        resp.data = items
        resp.has_next_page = more
        resp.next_cursor = next_cur
        resp.status = "EMPTY" if not items else ("PARTIAL" if more else "SUCCESS")
        return resp
