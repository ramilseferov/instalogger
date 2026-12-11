"""API.SH Instagram API provider adapter (GET, x-api-key, 1 credit/call, 0-credit /v1/account)."""

from __future__ import annotations

import json
from typing import Any, Dict, List, Optional, Tuple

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


def _header_int(headers: Dict[str, str], name: str) -> Optional[int]:
    raw = headers.get(name.lower())
    if raw is None:
        return None
    try:
        return max(0, int(float(str(raw).strip())))
    except Exception:
        return None


class ApiShAdapter(BaseProviderAdapter):
    provider_id = "apish"
    default_base_url = "https://api.api.sh"
    credits_unit = "credits"
    free_limit = 1_000
    supports_zero_credit_sync = True
    capabilities = {
        "profiles",
        "posts",
        "reels",
        "highlights",
        "highlight_items",
        "comments",
        "post_details",
    }

    def _get(
        self,
        slot: Dict[str, Any],
        path: str,
        params: Optional[Dict[str, Any]] = None,
        global_base_url: str = "",
        timeout_sec: int = 40,
        zero_credit: bool = False,
    ) -> TupleResult:
        base = self.resolve_base_url(slot, global_base_url)
        url = f"{base}/{path.lstrip('/')}"
        http_code, raw_body, headers, latency_ms, net_err = host_pinned_http_request(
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

        hdr_used = _header_int(headers, "x-credits-used")
        hdr_rem = _header_int(headers, "x-credits-remaining")
        if net_err is not None:
            return TupleResult(
                False,
                AdapterResponse(
                    status="NETWORK_ERROR",
                    http_code=0,
                    latency_ms=latency_ms,
                    error=net_err,
                    credits_used=0,
                    zero_credit=zero_credit,
                ),
                None,
                headers,
            )

        if not (200 <= http_code <= 299):
            st, msg = classify_http_failure(http_code, parsed, None)
            # 5xx or connection refused on API.SH costs 0 credits
            spent = 0 if (zero_credit or http_code >= 500 or http_code in (401, 402, 403, 429)) else (hdr_used or 0)
            return TupleResult(
                False,
                AdapterResponse(
                    status=st,
                    http_code=http_code,
                    latency_ms=latency_ms,
                    error=msg,
                    credits_used=spent,
                    remote_remaining=hdr_rem,
                    zero_credit=zero_credit,
                ),
                parsed,
                headers,
            )

        if parsed is None:
            return TupleResult(
                False,
                AdapterResponse(
                    status="API_ERROR",
                    http_code=http_code,
                    latency_ms=latency_ms,
                    error="Invalid JSON from API.SH",
                    credits_used=0 if zero_credit else (hdr_used or 1),
                    remote_remaining=hdr_rem,
                    zero_credit=zero_credit,
                ),
                None,
                headers,
            )

        spent = 0 if zero_credit else (hdr_used if hdr_used is not None else 1)
        return TupleResult(
            True,
            AdapterResponse(
                status="SUCCESS",
                http_code=http_code,
                latency_ms=latency_ms,
                credits_used=spent,
                remote_remaining=hdr_rem,
                zero_credit=zero_credit,
            ),
            parsed,
            headers,
        )

    def sync_quota(self, slot: Dict[str, Any], global_base_url: str = "") -> AdapterResponse:
        tr = self._get(slot, "/v1/account", params=None, global_base_url=global_base_url, zero_credit=True)
        if not tr.ok or not isinstance(tr.payload, dict):
            return tr.resp
        root = tr.payload
        credits_obj = root.get("credits") if isinstance(root.get("credits"), dict) else root
        rem = _safe_opt_int(
            credits_obj.get("remaining")
            if "remaining" in credits_obj
            else credits_obj.get("credits_remaining")
        )
        used = _safe_opt_int(
            credits_obj.get("used")
            if "used" in credits_obj
            else credits_obj.get("credits_used")
        )
        limit = _safe_opt_int(
            credits_obj.get("limit")
            if "limit" in credits_obj
            else credits_obj.get("monthly_limit") or credits_obj.get("quota")
        )
        if rem is None and limit is not None and used is not None:
            rem = max(0, limit - used)
        if used is None and limit is not None and rem is not None:
            used = max(0, limit - rem)
        tr.resp.remote_remaining = rem if rem is not None else tr.resp.remote_remaining
        tr.resp.remote_used = used
        tr.resp.remote_limit = limit
        tr.resp.data = {
            "remaining": tr.resp.remote_remaining,
            "used": used,
            "limit": limit,
            "plan": root.get("plan") or credits_obj.get("plan"),
        }
        return tr.resp

    def fetch_user_info(self, slot: Dict[str, Any], username: str, global_base_url: str = "") -> AdapterResponse:
        clean = username.strip().lstrip("@").lower()
        tr = self._get(
            slot,
            "/instagram/v1/user",
            params={"username": clean, "raw": "0"},
            global_base_url=global_base_url,
        )
        if not tr.ok or not isinstance(tr.payload, dict):
            return tr.resp

        u = _unwrap_dict(tr.payload, ("user", "data", "profile"))
        if not isinstance(u, dict):
            tr.resp.status = "NOT_FOUND"
            tr.resp.error = "User payload missing"
            return tr.resp

        uid = str(u.get("id") or u.get("pk") or u.get("user_id") or "")
        uname = str(u.get("username") or clean)
        full_name = str(u.get("full_name") or u.get("fullName") or "")
        bio = str(u.get("biography") or u.get("bio") or "")
        avatar = sanitize_media_url(
            u.get("profile_pic_url_hd")
            or u.get("profile_pic_url")
            or u.get("avatar_url")
            or u.get("avatarUrl")
            or ""
        )
        followers = int(u.get("follower_count") or u.get("followers_count") or u.get("followers") or (u.get("edge_followed_by") or {}).get("count") or 0)
        following = int(u.get("following_count") or u.get("followings_count") or u.get("following") or (u.get("edge_follow") or {}).get("count") or 0)
        posts_cnt = int(u.get("media_count") or u.get("posts_count") or u.get("posts") or (u.get("edge_owner_to_timeline_media") or {}).get("count") or 0)
        is_private = bool(u.get("is_private") if "is_private" in u else u.get("isPrivate", False))
        is_verified = bool(u.get("is_verified") if "is_verified" in u else u.get("isVerified", False))

        if not uid and not avatar and followers == 0 and posts_cnt == 0 and not full_name and not bio:
            tr.resp.status = "NOT_FOUND"
            tr.resp.error = "Empty profile returned"
            return tr.resp

        tr.resp.data = {
            "status": "ok",
            "data": {
                "user": {
                    "id": uid,
                    "pk": uid,
                    "username": uname,
                    "full_name": full_name,
                    "biography": bio,
                    "is_private": is_private,
                    "is_verified": is_verified,
                    "followed_by_viewer": False,
                    "edge_followed_by": {"count": followers},
                    "edge_follow": {"count": following},
                    "edge_owner_to_timeline_media": {"count": posts_cnt, "edges": []},
                    "profile_pic_url": avatar,
                    "profile_pic_url_hd": avatar,
                }
            },
        }
        return tr.resp

    def _normalize_media_list(self, payload: Any, username: str) -> Tuple[List[Dict[str, Any]], bool, Optional[str]]:
        container = payload.get("data") if isinstance(payload, dict) and isinstance(payload.get("data"), dict) else payload
        if isinstance(container, dict):
            arr = container.get("items") or container.get("posts") or container.get("reels") or container.get("edges") or []
            pag = container.get("pagination") if isinstance(container.get("pagination"), dict) else {}
            pi = container.get("page_info") if isinstance(container.get("page_info"), dict) else {}
            next_cursor = (
                container.get("next_cursor")
                or container.get("end_cursor")
                or pag.get("next_cursor")
                or pi.get("end_cursor")
                or container.get("cursor")
            )
            has_more = bool((container.get("has_more") or container.get("has_next_page") or next_cursor) and next_cursor)
        elif isinstance(container, list):
            arr = container
            next_cursor = None
            has_more = False
        else:
            arr = []
            next_cursor = None
            has_more = False

        edges: List[Dict[str, Any]] = []
        seen = set()
        for raw_item in arr:
            obj = raw_item.get("node") if isinstance(raw_item, dict) and isinstance(raw_item.get("node"), dict) else raw_item
            if not isinstance(obj, dict):
                continue
            code = str(obj.get("shortcode") or obj.get("code") or "").strip()
            if not code or code in seen:
                continue
            seen.add(code)
            raw_type = str(obj.get("media_type") or obj.get("type") or obj.get("__typename") or "").lower()
            is_video = bool(obj.get("is_video")) or "video" in raw_type or "reel" in raw_type or bool(obj.get("video_url"))
            video_url = sanitize_media_url(obj.get("video_url") or obj.get("videoUrl") or "")
            display_url = sanitize_media_url(
                obj.get("display_url")
                or obj.get("thumbnail_url")
                or obj.get("image_url")
                or obj.get("url")
                or video_url
                or ""
            )
            cap = obj.get("caption")
            caption_text = cap.get("text", "") if isinstance(cap, dict) else str(cap or "")
            taken_at = parse_timestamp_sec(
                obj.get("taken_at") or obj.get("taken_at_timestamp") or obj.get("timestamp") or obj.get("created_at")
            )
            likes = int(obj.get("like_count") or obj.get("likes") or obj.get("likes_count") or 0)
            comments = int(obj.get("comment_count") or obj.get("comments") or obj.get("comments_count") or 0)

            slides: List[Dict[str, Any]] = []
            children = obj.get("children") or obj.get("carousel_media") or []
            if isinstance(children, list):
                for idx, ch in enumerate(children):
                    if not isinstance(ch, dict):
                        continue
                    ch_vid = sanitize_media_url(ch.get("video_url") or ch.get("videoUrl") or "")
                    ch_img = sanitize_media_url(ch.get("display_url") or ch.get("image_url") or ch.get("url") or ch_vid)
                    ch_is_vid = bool(ch.get("is_video")) or bool(ch_vid)
                    cdn = ch_vid if ch_is_vid and ch_vid else ch_img
                    if cdn:
                        slides.append({
                            "position": idx,
                            "media_type": "video" if ch_is_vid else "image",
                            "cdn_url": cdn,
                        })

            node: Dict[str, Any] = {
                "id": str(obj.get("id") or obj.get("pk") or code),
                "shortcode": code,
                "code": code,
                "display_url": display_url,
                "is_video": is_video,
                "video_url": video_url or None,
                "edge_media_to_caption": {"edges": [{"node": {"text": caption_text}}]},
                "edge_media_preview_like": {"count": likes},
                "edge_media_to_comment": {"count": comments},
                "taken_at_timestamp": taken_at,
                "owner": {"username": username},
            }
            if slides:
                node["slides"] = slides
                node["edge_sidecar_to_children"] = {
                    "edges": [
                        {
                            "node": {
                                "is_video": s["media_type"] == "video",
                                "video_url": s["cdn_url"] if s["media_type"] == "video" else None,
                                "display_url": s["cdn_url"],
                            }
                        }
                        for s in slides
                    ]
                }
            edges.append({"node": node})

        return edges, has_more, (str(next_cursor) if next_cursor else None)

    def fetch_posts(
        self,
        slot: Dict[str, Any],
        username: str,
        cursor: Optional[str] = None,
        limit: int = 24,
        global_base_url: str = "",
        newer_than: Optional[str] = None,
    ) -> AdapterResponse:
        clean = username.strip().lstrip("@").lower()
        params: Dict[str, Any] = {"username": clean, "raw": "0"}
        if cursor:
            params["cursor"] = cursor
        tr = self._get(slot, "/instagram/v1/user/posts", params=params, global_base_url=global_base_url)
        if not tr.ok:
            return tr.resp
        edges, has_more, next_cur = self._normalize_media_list(tr.payload, clean)
        if next_cur and next_cur == cursor:
            next_cur = None
            has_more = False
        tr.resp.data = edges[:limit] if limit > 0 else edges
        tr.resp.has_next_page = has_more
        tr.resp.next_cursor = next_cur
        tr.resp.status = "EMPTY" if not edges else ("PARTIAL" if has_more else "SUCCESS")
        return tr.resp

    def fetch_reels(
        self,
        slot: Dict[str, Any],
        username: str,
        cursor: Optional[str] = None,
        limit: int = 24,
        global_base_url: str = "",
    ) -> AdapterResponse:
        clean = username.strip().lstrip("@").lower()
        params: Dict[str, Any] = {"username": clean, "raw": "0"}
        if cursor:
            params["cursor"] = cursor
        tr = self._get(slot, "/instagram/v1/user/reels", params=params, global_base_url=global_base_url)
        if not tr.ok:
            return tr.resp
        edges, has_more, next_cur = self._normalize_media_list(tr.payload, clean)
        if next_cur and next_cur == cursor:
            next_cur = None
            has_more = False
        tr.resp.data = edges[:limit] if limit > 0 else edges
        tr.resp.has_next_page = has_more
        tr.resp.next_cursor = next_cur
        tr.resp.status = "EMPTY" if not edges else ("PARTIAL" if has_more else "SUCCESS")
        return tr.resp

    def fetch_highlights(self, slot: Dict[str, Any], username: str, global_base_url: str = "") -> AdapterResponse:
        clean = username.strip().lstrip("@").lower()
        tr = self._get(
            slot,
            "/instagram/v1/user/highlights",
            params={"username": clean, "raw": "0"},
            global_base_url=global_base_url,
        )
        if not tr.ok:
            return tr.resp
        container = tr.payload.get("data") if isinstance(tr.payload, dict) and isinstance(tr.payload.get("data"), dict) else tr.payload
        arr = (
            container.get("highlights") or container.get("items") or container.get("tray") or []
            if isinstance(container, dict)
            else (container if isinstance(container, list) else [])
        )
        results: List[Dict[str, Any]] = []
        seen = set()
        for obj in arr:
            if not isinstance(obj, dict):
                continue
            raw_id = str(obj.get("id") or obj.get("highlight_id") or obj.get("pk") or "").strip()
            if not raw_id:
                continue
            full_id = raw_id if raw_id.startswith("highlight:") else f"highlight:{raw_id}"
            if full_id in seen:
                continue
            seen.add(full_id)
            results.append({
                "id": full_id,
                "title": str(obj.get("title") or "Highlight").strip() or "Highlight",
                "cover_url": sanitize_media_url(obj.get("cover_url") or obj.get("coverUrl") or obj.get("thumbnail_url") or ""),
                "media_count": int(obj.get("media_count") or obj.get("count") or 0),
            })
        tr.resp.data = results
        tr.resp.status = "EMPTY" if not results else "SUCCESS"
        return tr.resp

    def fetch_highlight_stories(
        self, slot: Dict[str, Any], highlight_id: str, global_base_url: str = ""
    ) -> AdapterResponse:
        numeric_id = str(highlight_id or "").strip().replace("highlight:", "")
        tr = self._get(
            slot,
            "/instagram/v1/highlight",
            params={"id": numeric_id, "raw": "0"},
            global_base_url=global_base_url,
        )
        if not tr.ok:
            return tr.resp
        container = tr.payload.get("data") if isinstance(tr.payload, dict) and isinstance(tr.payload.get("data"), dict) else tr.payload
        arr = (
            container.get("items") or container.get("stories") or []
            if isinstance(container, dict)
            else (container if isinstance(container, list) else [])
        )
        items: List[Dict[str, Any]] = []
        seen = set()
        for obj in arr:
            if not isinstance(obj, dict):
                continue
            sid = str(obj.get("id") or obj.get("pk") or "").strip()
            if not sid or sid in seen:
                continue
            seen.add(sid)
            is_video = bool(obj.get("is_video")) or str(obj.get("media_type") or "").lower() in ("video", "2") or bool(obj.get("video_url"))
            vid = sanitize_media_url(obj.get("video_url") or obj.get("videoUrl") or "")
            img = sanitize_media_url(obj.get("image_url") or obj.get("display_url") or obj.get("thumbnail_url") or obj.get("url") or "")
            primary = vid if (is_video and vid) else (img or vid)
            if not primary:
                continue
            items.append({
                "id": sid,
                "media_type": "video" if is_video else "image",
                "cdn_url": primary,
                "thumb_url": img or primary,
                "audio_url": None,
                "taken_at": parse_timestamp_sec(obj.get("taken_at") or obj.get("timestamp") or 0),
                "dimensions": {
                    "width": int(obj.get("width") or 0),
                    "height": int(obj.get("height") or 0),
                },
            })
        tr.resp.data = items
        tr.resp.status = "EMPTY" if not items else "SUCCESS"
        return tr.resp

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
            "raw": "0",
        }
        if cursor:
            params["cursor"] = cursor
        tr = self._get(slot, "/instagram/v1/comments", params=params, global_base_url=global_base_url)
        if not tr.ok:
            return tr.resp
        container = tr.payload.get("data") if isinstance(tr.payload, dict) and isinstance(tr.payload.get("data"), dict) else tr.payload
        arr = (
            container.get("comments") or container.get("items") or []
            if isinstance(container, dict)
            else (container if isinstance(container, list) else [])
        )
        pag = container.get("pagination") if isinstance(container, dict) and isinstance(container.get("pagination"), dict) else {}
        pi = container.get("page_info") if isinstance(container, dict) and isinstance(container.get("page_info"), dict) else {}
        next_cursor = (
            container.get("next_cursor")
            or container.get("end_cursor")
            or pag.get("next_cursor")
            or pi.get("end_cursor")
            or container.get("cursor")
            if isinstance(container, dict)
            else None
        )
        if next_cursor and str(next_cursor) == cursor:
            next_cursor = None
        has_more = bool(isinstance(container, dict) and (container.get("has_more") or container.get("has_next_page") or next_cursor) and next_cursor)
        items: List[Dict[str, Any]] = []
        seen = set()

        def _append_comment(c: Dict[str, Any], fallback_parent: Optional[str]) -> None:
            cid = str(c.get("id") or c.get("pk") or "").strip()
            if not cid or cid in seen:
                return
            seen.add(cid)
            author = c.get("user") or c.get("owner") or c.get("author") or {}
            if not isinstance(author, dict):
                author = {}
            uname = str(author.get("username") or c.get("ownerUsername") or c.get("username") or "instagram_user")
            media = extract_comment_media(c)
            avatar = extract_comment_avatar_url(c, author)
            parent_id = str(c.get("parent_comment_id") or c.get("parentCommentId") or "").strip() or fallback_parent
            items.append({
                "comment_id": cid,
                "parent_comment_id": parent_id,
                "author_username": uname,
                "author_id": str(author.get("id") or author.get("pk") or c.get("ownerId") or ""),
                "author_full_name": str(author.get("full_name") or author.get("fullName") or c.get("ownerFullName") or ""),
                "author_avatar_url": avatar or None,
                "is_verified": bool(author.get("is_verified") or author.get("isVerified") or c.get("ownerIsVerified", False)),
                "text": str(c.get("text") or ""),
                "created_at_sec": parse_timestamp_sec(c.get("created_at") or c.get("timestamp") or 0),
                "like_count": max(0, int(c.get("like_count") or c.get("likes") or c.get("likesCount") or 0)),
                "reply_count": max(0, int(c.get("reply_count") or c.get("replies_count") or c.get("repliesCount") or 0)),
                **media,
            })
            for rep in (c.get("replies") or c.get("preview_child_comments") or []):
                if isinstance(rep, dict):
                    _append_comment(rep, cid)

        for c in arr:
            if isinstance(c, dict):
                _append_comment(c, None)
        tr.resp.data = items[:limit] if limit > 0 else items
        tr.resp.has_next_page = has_more
        tr.resp.next_cursor = str(next_cursor) if next_cursor else None
        tr.resp.status = "EMPTY" if not items else ("PARTIAL" if has_more else "SUCCESS")
        return tr.resp

    def fetch_post_details(
        self, slot: Dict[str, Any], shortcode: str, global_base_url: str = ""
    ) -> AdapterResponse:
        clean = shortcode.strip().split("/")[0].split("?")[0]
        tr = self._get(
            slot,
            "/instagram/v1/post/details",
            params={"url": f"https://www.instagram.com/p/{clean}/", "raw": "0"},
            global_base_url=global_base_url,
        )
        if not tr.ok:
            return tr.resp
        tr.resp.data = tr.payload
        return tr.resp


class TupleResult:
    __slots__ = ("ok", "resp", "payload", "headers")

    def __init__(self, ok: bool, resp: AdapterResponse, payload: Any, headers: Dict[str, str]):
        self.ok = ok
        self.resp = resp
        self.payload = payload
        self.headers = headers


def _unwrap_dict(root: Dict[str, Any], keys: tuple) -> Optional[Dict[str, Any]]:
    cur: Any = root
    for _ in range(2):
        if not isinstance(cur, dict):
            return None
        matched = False
        for k in keys:
            if isinstance(cur.get(k), dict):
                cur = cur[k]
                matched = True
                break
        if not matched:
            break
    return cur if isinstance(cur, dict) else None


def _safe_opt_int(val: Any) -> Optional[int]:
    if val is None or val == "":
        return None
    try:
        return max(0, int(float(val)))
    except Exception:
        return None
