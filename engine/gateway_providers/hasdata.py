"""HasData Instagram API provider adapter (GET, x-api-key, 10 credits on HTTP 200, GIF comments & carousels)."""

from __future__ import annotations

import hashlib
import json
from typing import Any, Dict, List, Optional, Tuple

from .base import (
    AdapterResponse,
    BaseProviderAdapter,
    classify_http_failure,
    extract_comment_avatar_url,
    extract_comment_media,
    host_pinned_http_request,
    parse_retry_after_sec,
    parse_timestamp_sec,
    sanitize_media_url,
)


class HasDataAdapter(BaseProviderAdapter):
    provider_id = "hasdata"
    default_base_url = "https://api.hasdata.com"
    credits_unit = "credits"
    free_limit = 1_000
    supports_zero_credit_sync = False
    capabilities = {"comments", "profiles", "posts", "reels"}

    def _get(
        self,
        slot: Dict[str, Any],
        path: str,
        params: Dict[str, Any],
        global_base_url: str = "",
        timeout_sec: int = 45,
    ) -> Tuple[bool, AdapterResponse, Any]:
        base = self.resolve_base_url(slot, global_base_url)
        url = f"{base}/{path.lstrip('/')}"
        code, raw_body, headers, latency_ms, net_err = host_pinned_http_request(
            "GET",
            url,
            auth_headers={"x-api-key": slot["api_key"]},
            query_params=params,
            timeout_sec=timeout_sec,
            expected_host=self.expected_host(base),
        )
        parsed: Any = None
        if raw_body.strip().startswith(("{", "[")):
            try:
                parsed = json.loads(raw_body)
            except Exception:
                parsed = None

        if net_err or not (200 <= code <= 299):
            st, msg = classify_http_failure(code, parsed, net_err, raw_body=raw_body)
            # HasData charges 0 credits on failed requests
            return (
                False,
                AdapterResponse(
                    status=st,
                    http_code=code,
                    latency_ms=latency_ms,
                    error=msg,
                    credits_used=0,
                    retry_after_sec=parse_retry_after_sec(headers) if st == "RATE_LIMITED" else 0,
                ),
                parsed,
            )

        if not isinstance(parsed, dict):
            return (
                False,
                AdapterResponse(
                    status="API_ERROR",
                    http_code=code,
                    latency_ms=latency_ms,
                    error="Invalid JSON from HasData",
                    credits_used=0,
                ),
                None,
            )

        return (
            True,
            AdapterResponse(status="SUCCESS", http_code=code, latency_ms=latency_ms, credits_used=10),
            parsed,
        )

    def fetch_user_info(self, slot: Dict[str, Any], username: str, global_base_url: str = "") -> AdapterResponse:
        clean = username.strip().lstrip("@").lower()
        ok, resp, payload = self._get(
            slot, "/scrape/instagram/profile", {"handle": clean}, global_base_url=global_base_url
        )
        if not ok:
            return resp
        u = payload.get("profile") or payload.get("user") or payload.get("data") or payload
        if not isinstance(u, dict):
            resp.status = "NOT_FOUND"
            return resp
        uid = str(u.get("id") or u.get("pk") or "")
        avatar = sanitize_media_url(u.get("profilePicUrlHd") or u.get("profilePicUrl") or u.get("avatarUrl") or "")
        followers = int(u.get("followersCount") or u.get("followers") or 0)
        following = int(u.get("followsCount") or u.get("followingCount") or u.get("following") or 0)
        posts_cnt = int(u.get("postsCount") or u.get("mediaCount") or 0)
        resp.data = {
            "status": "ok",
            "data": {
                "user": {
                    "id": uid,
                    "pk": uid,
                    "username": str(u.get("username") or clean),
                    "full_name": str(u.get("fullName") or u.get("full_name") or ""),
                    "biography": str(u.get("biography") or u.get("bio") or ""),
                    "is_private": bool(u.get("isPrivate") or u.get("private", False)),
                    "is_verified": bool(u.get("isVerified") or u.get("verified", False)),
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

    def _fetch_media(
        self,
        slot: Dict[str, Any],
        path: str,
        username: str,
        cursor: Optional[str],
        limit: int,
        global_base_url: str,
    ) -> AdapterResponse:
        clean = username.strip().lstrip("@").lower()
        params: Dict[str, Any] = {"handle": clean}
        if cursor:
            params["nextPageToken"] = cursor
        ok, resp, payload = self._get(slot, path, params, global_base_url=global_base_url)
        if not ok:
            return resp
        arr = payload.get("posts") or payload.get("reels") or payload.get("items") or payload.get("data") or []
        next_tok = payload.get("nextPageToken") or (payload.get("pagination") or {}).get("nextPageToken")
        if next_tok and str(next_tok) == cursor:
            next_tok = None
        edges: List[Dict[str, Any]] = []
        seen = set()
        for obj in (arr if isinstance(arr, list) else []):
            if not isinstance(obj, dict):
                continue
            code = str(obj.get("shortCode") or obj.get("shortcode") or obj.get("code") or "").strip()
            if not code or code in seen:
                continue
            seen.add(code)
            vid = sanitize_media_url(obj.get("videoUrl") or "")
            img = sanitize_media_url(obj.get("displayUrl") or obj.get("thumbnailUrl") or obj.get("imageUrl") or vid)
            is_vid = bool(vid) or "video" in str(obj.get("type") or "").lower()
            slides: List[Dict[str, Any]] = []
            for idx, ch in enumerate(obj.get("childPosts") or []):
                if not isinstance(ch, dict):
                    continue
                ch_vid = sanitize_media_url(ch.get("videoUrl") or "")
                ch_img = sanitize_media_url(ch.get("displayUrl") or ch.get("imageUrl") or ch_vid)
                ch_is_vid = bool(ch_vid)
                cdn = ch_vid if ch_is_vid else ch_img
                if cdn:
                    slides.append({"position": idx, "media_type": "video" if ch_is_vid else "image", "cdn_url": cdn})
            node: Dict[str, Any] = {
                "id": str(obj.get("id") or code),
                "shortcode": code,
                "code": code,
                "display_url": img,
                "is_video": is_vid,
                "video_url": vid or None,
                "edge_media_to_caption": {"edges": [{"node": {"text": str(obj.get("caption") or "")}}]},
                "edge_media_preview_like": {"count": int(obj.get("likesCount") or 0)},
                "edge_media_to_comment": {"count": int(obj.get("commentsCount") or 0)},
                "taken_at_timestamp": parse_timestamp_sec(obj.get("timestamp") or obj.get("takenAt") or 0),
                "owner": {"username": clean},
            }
            if slides:
                node["slides"] = slides
            edges.append({"node": node})
        resp.data = edges[:limit] if limit > 0 else edges
        resp.has_next_page = bool(next_tok)
        resp.next_cursor = str(next_tok) if next_tok else None
        resp.status = "EMPTY" if not edges else ("PARTIAL" if next_tok else "SUCCESS")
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
        return self._fetch_media(slot, "/scrape/instagram/posts", username, cursor, limit, global_base_url)

    def fetch_reels(
        self,
        slot: Dict[str, Any],
        username: str,
        cursor: Optional[str] = None,
        limit: int = 24,
        global_base_url: str = "",
    ) -> AdapterResponse:
        return self._fetch_media(slot, "/scrape/instagram/reels", username, cursor, limit, global_base_url)

    def fetch_comments(
        self,
        slot: Dict[str, Any],
        shortcode: str,
        cursor: Optional[str] = None,
        limit: int = 100,
        global_base_url: str = "",
    ) -> AdapterResponse:
        clean = shortcode.strip().split("/")[0].split("?")[0]
        params: Dict[str, Any] = {
            "url": f"https://www.instagram.com/p/{clean}/",
            "includeMusic": "false",
        }
        if cursor:
            params["nextPageToken"] = cursor
        ok, resp, payload = self._get(slot, "/scrape/instagram/comments", params, global_base_url=global_base_url)
        if not ok:
            return resp

        arr = payload.get("comments") or payload.get("items") or []
        next_tok = payload.get("nextPageToken") or (payload.get("pagination") or {}).get("nextPageToken")
        if next_tok and str(next_tok) == cursor:
            next_tok = None

        # Extract carousel slides from first-page post object if provided
        post_slides: List[Dict[str, Any]] = []
        post_obj = payload.get("post") if isinstance(payload.get("post"), dict) else None
        if post_obj and isinstance(post_obj.get("childPosts"), list):
            for idx, ch in enumerate(post_obj["childPosts"]):
                if not isinstance(ch, dict):
                    continue
                ch_vid = sanitize_media_url(ch.get("videoUrl") or "")
                ch_img = sanitize_media_url(ch.get("displayUrl") or ch.get("imageUrl") or ch_vid)
                cdn = ch_vid if ch_vid else ch_img
                if cdn:
                    post_slides.append({
                        "position": idx,
                        "media_type": "video" if ch_vid else "image",
                        "cdn_url": cdn,
                    })

        items: List[Dict[str, Any]] = []
        seen = set()

        def _append_comment(c: Dict[str, Any], fallback_parent: Optional[str]) -> None:
            cid = str(c.get("id") or c.get("pk") or "").strip()
            if not cid or cid in seen:
                return
            seen.add(cid)
            owner = c.get("owner") if isinstance(c.get("owner"), dict) else (
                c.get("user") if isinstance(c.get("user"), dict) else {}
            )
            media = extract_comment_media(c)
            avatar = extract_comment_avatar_url(c, owner)
            parent_id = str(c.get("parentCommentId") or c.get("parent_comment_id") or "").strip() or fallback_parent
            items.append({
                "comment_id": cid,
                "parent_comment_id": parent_id,
                "author_username": str(c.get("ownerUsername") or owner.get("username") or c.get("username") or "instagram_user"),
                "author_id": str(c.get("ownerId") or owner.get("id") or owner.get("pk") or ""),
                "author_full_name": str(c.get("ownerFullName") or owner.get("full_name") or owner.get("fullName") or ""),
                "author_avatar_url": avatar or None,
                "is_verified": bool(c.get("ownerIsVerified") or owner.get("is_verified") or owner.get("isVerified") or False),
                "text": str(c.get("text") or ""),
                "created_at_sec": parse_timestamp_sec(c.get("timestamp") or c.get("createdAt") or 0),
                "like_count": max(0, int(c.get("likesCount") or c.get("likeCount") or 0)),
                "reply_count": max(0, int(c.get("repliesCount") or c.get("replyCount") or 0)),
                **media,
            })
            for rep in (c.get("replies") or []):
                if isinstance(rep, dict):
                    _append_comment(rep, cid)

        for c in (arr if isinstance(arr, list) else []):
            if isinstance(c, dict):
                _append_comment(c, None)

        resp.data = items[:limit] if limit > 0 else items
        resp.has_next_page = bool(next_tok)
        resp.next_cursor = str(next_tok) if next_tok else None
        if post_slides:
            resp.extra["post_slides"] = post_slides
        resp.status = "EMPTY" if not items else ("PARTIAL" if next_tok else "SUCCESS")
        return resp
