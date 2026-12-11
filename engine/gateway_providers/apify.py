"""Apify Instagram Scraper Actor adapter (Bearer auth, 0-credit /users/me/limits, mentions, incremental posts)."""

from __future__ import annotations

import json
from typing import Any, Dict, List, Optional

from .base import (
    AdapterResponse,
    BaseProviderAdapter,
    classify_http_failure,
    extract_comment_avatar_url,
    extract_comment_media,
    host_pinned_http_request,
    parse_timestamp_sec,
    sanitize_media_url,
)


class ApifyAdapter(BaseProviderAdapter):
    provider_id = "apify"
    default_base_url = "https://api.apify.com/v2"
    credits_unit = "usd_cents"
    free_limit = 500  # $5.00/mo free credits
    supports_zero_credit_sync = True
    capabilities = {"profiles", "posts", "reels", "tagged_posts", "comments"}

    def _run_actor(
        self,
        slot: Dict[str, Any],
        actor_input: Dict[str, Any],
        global_base_url: str = "",
        timeout_sec: int = 70,
        actor_id: str = "apify~instagram-scraper",
    ) -> AdapterResponse:
        base = self.resolve_base_url(slot, global_base_url)
        url = f"{base}/acts/{actor_id}/run-sync-get-dataset-items"
        actor_timeout = max(30, min(int(timeout_sec) - 10, 150))
        code, raw_body, _headers, latency_ms, net_err = host_pinned_http_request(
            "POST",
            url,
            auth_headers={"Authorization": f"Bearer {slot['api_key']}"},
            query_params={"timeout": str(actor_timeout), "memory": "512"},
            json_body=actor_input,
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
            st, msg = classify_http_failure(code, parsed, net_err)
            return AdapterResponse(status=st, http_code=code, latency_ms=latency_ms, error=msg)

        items = parsed if isinstance(parsed, list) else (parsed.get("items") if isinstance(parsed, dict) else [])
        if not isinstance(items, list):
            items = []
        # Approximate PPE cost ($2.70 / 1000 results = 0.27 cents per item -> round up min 1 cent if non-empty)
        est_cents = max(1, int(round(len(items) * 0.27))) if items else 0
        return AdapterResponse(
            status="SUCCESS",
            data=items,
            http_code=code,
            latency_ms=latency_ms,
            credits_used=est_cents,
        )

    def sync_quota(self, slot: Dict[str, Any], global_base_url: str = "") -> AdapterResponse:
        base = self.resolve_base_url(slot, global_base_url)
        url = f"{base}/users/me/limits"
        code, raw_body, _headers, latency_ms, net_err = host_pinned_http_request(
            "GET",
            url,
            auth_headers={"Authorization": f"Bearer {slot['api_key']}"},
            timeout_sec=20,
            expected_host=self.expected_host(base),
        )
        parsed: Any = None
        if raw_body.strip().startswith("{"):
            try:
                parsed = json.loads(raw_body)
            except Exception:
                parsed = None

        if net_err or not (200 <= code <= 299) or not isinstance(parsed, dict):
            st, msg = classify_http_failure(code, parsed, net_err)
            return AdapterResponse(status=st, http_code=code, latency_ms=latency_ms, error=msg, zero_credit=True)

        data = parsed.get("data") if isinstance(parsed.get("data"), dict) else parsed
        limits = data.get("limits") if isinstance(data.get("limits"), dict) else {}
        current = data.get("current") if isinstance(data.get("current"), dict) else {}
        max_usd = _opt_float(limits.get("maxMonthlyUsageUsd"))
        used_usd = _opt_float(current.get("monthlyUsageUsd"))
        limit_cents = int(round(max_usd * 100)) if max_usd is not None else None
        used_cents = int(round(used_usd * 100)) if used_usd is not None else None
        rem_cents = (
            max(0, limit_cents - used_cents)
            if (limit_cents is not None and used_cents is not None)
            else None
        )
        return AdapterResponse(
            status="SUCCESS",
            data={"remaining": rem_cents, "used": used_cents, "limit": limit_cents},
            http_code=code,
            latency_ms=latency_ms,
            credits_used=0,
            remote_remaining=rem_cents,
            remote_used=used_cents,
            remote_limit=limit_cents,
            zero_credit=True,
        )

    def fetch_user_info(self, slot: Dict[str, Any], username: str, global_base_url: str = "") -> AdapterResponse:
        clean = username.strip().lstrip("@").lower()
        res = self._run_actor(
            slot,
            {
                "directUrls": [f"https://www.instagram.com/{clean}/"],
                "resultsType": "details",
                "resultsLimit": 1,
                "addProfileStatistics": True,
            },
            global_base_url=global_base_url,
        )
        if res.status != "SUCCESS":
            return res
        u = res.data[0] if (isinstance(res.data, list) and res.data and isinstance(res.data[0], dict)) else None
        if not u:
            res.status = "NOT_FOUND"
            res.data = None
            return res
        uid = str(u.get("id") or u.get("fbid") or "")
        avatar = sanitize_media_url(u.get("profilePicUrlHD") or u.get("profilePicUrl") or "")
        followers = int(u.get("followersCount") or 0)
        following = int(u.get("followsCount") or 0)
        posts_cnt = int(u.get("postsCount") or 0)
        res.data = {
            "status": "ok",
            "data": {
                "user": {
                    "id": uid,
                    "pk": uid,
                    "username": str(u.get("username") or clean),
                    "full_name": str(u.get("fullName") or ""),
                    "biography": str(u.get("biography") or ""),
                    "is_private": bool(u.get("private") or u.get("isPrivate", False)),
                    "is_verified": bool(u.get("verified") or u.get("isVerified", False)),
                    "followed_by_viewer": False,
                    "edge_followed_by": {"count": followers},
                    "edge_follow": {"count": following},
                    "edge_owner_to_timeline_media": {"count": posts_cnt, "edges": []},
                    "profile_pic_url": avatar,
                    "profile_pic_url_hd": avatar,
                }
            },
        }
        return res

    def _fetch_media(
        self,
        slot: Dict[str, Any],
        username: str,
        results_type: str,
        limit: int,
        global_base_url: str,
        newer_than: Optional[str] = None,
    ) -> AdapterResponse:
        clean = username.strip().lstrip("@").lower()
        safe_limit = 500 if (not limit or int(limit) <= 0) else max(1, min(int(limit), 2000))
        timeout_sec = 160 if safe_limit >= 200 else 100
        body: Dict[str, Any] = {
            "directUrls": [f"https://www.instagram.com/{clean}/"],
            "resultsType": results_type,
            "resultsLimit": safe_limit,
        }
        if newer_than:
            body["onlyPostsNewerThan"] = newer_than
        res = self._run_actor(slot, body, global_base_url=global_base_url, timeout_sec=timeout_sec)
        if res.status != "SUCCESS":
            return res

        edges: List[Dict[str, Any]] = []
        seen = set()
        for obj in (res.data if isinstance(res.data, list) else []):
            if not isinstance(obj, dict):
                continue
            code = str(obj.get("shortCode") or obj.get("shortcode") or obj.get("code") or "").strip()
            if not code or code in seen:
                continue
            seen.add(code)
            vid = sanitize_media_url(obj.get("videoUrl") or "")
            img = sanitize_media_url(obj.get("displayUrl") or obj.get("thumbnailUrl") or vid)
            is_vid = bool(vid) or "video" in str(obj.get("type") or "").lower()
            raw_likes = int(obj.get("likesCount") or 0)
            likes = max(0, raw_likes)  # Apify uses -1 when likes are hidden
            slides: List[Dict[str, Any]] = []
            for idx, ch in enumerate(obj.get("childPosts") or []):
                if not isinstance(ch, dict):
                    continue
                ch_vid = sanitize_media_url(ch.get("videoUrl") or "")
                ch_img = sanitize_media_url(ch.get("displayUrl") or ch_vid)
                cdn = ch_vid if ch_vid else ch_img
                if cdn:
                    slides.append({"position": idx, "media_type": "video" if ch_vid else "image", "cdn_url": cdn})
            node: Dict[str, Any] = {
                "id": str(obj.get("id") or code),
                "shortcode": code,
                "code": code,
                "display_url": img,
                "is_video": is_vid,
                "video_url": vid or None,
                "edge_media_to_caption": {"edges": [{"node": {"text": str(obj.get("caption") or "")}}]},
                "edge_media_preview_like": {"count": likes},
                "edge_media_to_comment": {"count": int(obj.get("commentsCount") or 0)},
                "taken_at_timestamp": parse_timestamp_sec(obj.get("timestamp") or 0),
                "owner": {"username": str(obj.get("ownerUsername") or clean)},
            }
            if slides:
                node["slides"] = slides
            edges.append({"node": node})
        res.data = edges
        res.status = "EMPTY" if not edges else "SUCCESS"
        return res

    def fetch_posts(
        self,
        slot: Dict[str, Any],
        username: str,
        cursor: Optional[str] = None,
        limit: int = 24,
        global_base_url: str = "",
        newer_than: Optional[str] = None,
    ) -> AdapterResponse:
        return self._fetch_media(slot, username, "posts", limit, global_base_url, newer_than=newer_than)

    def fetch_reels(
        self,
        slot: Dict[str, Any],
        username: str,
        cursor: Optional[str] = None,
        limit: int = 24,
        global_base_url: str = "",
    ) -> AdapterResponse:
        return self._fetch_media(slot, username, "reels", limit, global_base_url)

    def fetch_tagged_posts(
        self, slot: Dict[str, Any], username: str, limit: int = 24, global_base_url: str = ""
    ) -> AdapterResponse:
        return self._fetch_media(slot, username, "mentions", limit, global_base_url)

    def fetch_comments(
        self,
        slot: Dict[str, Any],
        shortcode: str,
        cursor: Optional[str] = None,
        limit: int = 50,
        global_base_url: str = "",
    ) -> AdapterResponse:
        clean = shortcode.strip().split("/")[0].split("?")[0]
        safe_limit = 2000 if (not limit or int(limit) <= 0) else max(1, min(int(limit), 5000))
        timeout_sec = 160 if safe_limit >= 200 else 100
        post_url = f"https://www.instagram.com/p/{clean}/"
        res = self._run_actor(
            slot,
            {
                "directUrls": [post_url],
                "resultsLimit": safe_limit,
                "includeNestedComments": True,
            },
            global_base_url=global_base_url,
            timeout_sec=timeout_sec,
            actor_id="apify~instagram-comment-scraper",
        )
        if res.status in ("NOT_FOUND", "API_ERROR"):
            res = self._run_actor(
                slot,
                {
                    "directUrls": [post_url],
                    "resultsType": "comments",
                    "resultsLimit": safe_limit,
                },
                global_base_url=global_base_url,
                timeout_sec=timeout_sec,
                actor_id="apify~instagram-scraper",
            )
        if res.status != "SUCCESS":
            return res

        items: List[Dict[str, Any]] = []
        seen = set()
        top_level_count = 0

        def _append_comment(c: Dict[str, Any], fallback_parent: Optional[str]) -> None:
            nonlocal top_level_count
            cid = str(c.get("id") or c.get("pk") or c.get("commentId") or "").strip()
            if not cid or cid in seen:
                return
            seen.add(cid)
            owner = c.get("owner") if isinstance(c.get("owner"), dict) else (
                c.get("user") if isinstance(c.get("user"), dict) else {}
            )
            parent_id = str(c.get("parentCommentId") or c.get("parent_comment_id") or "").strip() or fallback_parent
            if not parent_id:
                top_level_count += 1
            media = extract_comment_media(c)
            avatar = extract_comment_avatar_url(c, owner)
            replies_raw = c.get("replies") or c.get("childComments") or []
            reply_cnt = max(
                int(c.get("repliesCount") or c.get("replyCount") or 0),
                len(replies_raw) if isinstance(replies_raw, list) else 0,
            )
            items.append({
                "comment_id": cid,
                "parent_comment_id": parent_id,
                "author_username": str(c.get("ownerUsername") or owner.get("username") or c.get("username") or "instagram_user"),
                "author_id": str(c.get("ownerId") or owner.get("id") or owner.get("pk") or ""),
                "author_full_name": str(c.get("ownerFullName") or owner.get("full_name") or owner.get("fullName") or ""),
                "author_avatar_url": avatar or None,
                "is_verified": bool(c.get("ownerIsVerified") or owner.get("is_verified") or owner.get("isVerified", False)),
                "text": str(c.get("text") or ""),
                "created_at_sec": parse_timestamp_sec(c.get("timestamp") or c.get("createdAt") or 0),
                "like_count": max(0, int(c.get("likesCount") or c.get("likeCount") or 0)),
                "reply_count": max(0, reply_cnt),
                **media,
            })
            if isinstance(replies_raw, list):
                for rep in replies_raw:
                    if isinstance(rep, dict):
                        _append_comment(rep, cid)

        for c in (res.data if isinstance(res.data, list) else []):
            if isinstance(c, dict):
                _append_comment(c, None)

        # Apify free tier caps top-level comments at ~15 per post; mark PARTIAL if likely truncated
        likely_truncated = (top_level_count == 15 or len(items) == 15) and safe_limit > 15
        res.data = items
        res.has_next_page = likely_truncated
        res.status = "EMPTY" if not items else ("PARTIAL" if likely_truncated else "SUCCESS")
        return res


def _opt_float(val: Any) -> Optional[float]:
    if val is None or val == "":
        return None
    try:
        return max(0.0, float(val))
    except Exception:
        return None
