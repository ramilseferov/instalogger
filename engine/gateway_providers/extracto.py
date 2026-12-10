"""Extracto Cloud API provider adapter (async queue/poll, active 24h stories, GIF comments, 0-credit /limits)."""

from __future__ import annotations

import hashlib
import json
import time
from typing import Any, Dict, List, Optional, Tuple

from .base import (
    AdapterResponse,
    BaseProviderAdapter,
    classify_http_failure,
    deterministic_idempotency_key,
    host_pinned_http_request,
    parse_retry_after_sec,
    parse_timestamp_sec,
    sanitize_media_url,
)


class ExtractoAdapter(BaseProviderAdapter):
    provider_id = "extracto"
    default_base_url = "https://extracto.cloud/api/v1"
    credits_unit = "credits"
    free_limit = 2_500
    supports_zero_credit_sync = True
    capabilities = {"stories", "profiles", "posts", "comments"}

    def _request(
        self,
        slot: Dict[str, Any],
        method: str,
        path: str,
        params: Optional[Dict[str, Any]] = None,
        json_body: Optional[Dict[str, Any]] = None,
        extra_headers: Optional[Dict[str, str]] = None,
        global_base_url: str = "",
        timeout_sec: int = 45,
    ) -> Tuple[int, Any, Dict[str, str], str, int, Optional[str]]:
        base = self.resolve_base_url(slot, global_base_url)
        url = f"{base}/{path.lstrip('/')}"
        http_code, raw_body, headers, latency_ms, net_err = host_pinned_http_request(
            method,
            url,
            auth_headers={"X-API-KEY": slot["api_key"]},
            query_params=params,
            json_body=json_body,
            extra_headers=extra_headers,
            timeout_sec=timeout_sec,
            expected_host=self.expected_host(base),
        )
        parsed: Any = None
        if raw_body.strip().startswith(("{", "[")):
            try:
                parsed = json.loads(raw_body)
            except Exception:
                parsed = None
        return http_code, parsed, headers, raw_body, latency_ms, net_err

    def _run_parser(
        self,
        slot: Dict[str, Any],
        tool: str,
        payload: Dict[str, Any],
        global_base_url: str = "",
        max_wait_sec: float = 90.0,
        max_items: int = 100,
    ) -> AdapterResponse:
        started = time.monotonic()
        wrapped_body = {"input": payload}
        idem_key = deterministic_idempotency_key("extracto", tool, json.dumps(wrapped_body, sort_keys=True))
        code, parsed, headers, raw_body, latency_ms, net_err = self._request(
            slot,
            "POST",
            f"/parsers/{tool}/queue",
            json_body=wrapped_body,
            extra_headers={"Idempotency-Key": idem_key},
            global_base_url=global_base_url,
            timeout_sec=40,
        )
        if net_err or not (200 <= code <= 299) or not isinstance(parsed, dict):
            st, msg = classify_http_failure(code, parsed, net_err, raw_body=raw_body)
            return AdapterResponse(
                status=st,
                http_code=code,
                latency_ms=latency_ms,
                error=msg,
                retry_after_sec=parse_retry_after_sec(headers) if st == "RATE_LIMITED" else 0,
            )

        meta = parsed.get("meta") if isinstance(parsed.get("meta"), dict) else {}
        credits_used = _opt_int(meta.get("credits_used") or parsed.get("credits_used")) or 0
        credits_rem = _opt_int(meta.get("credits_remaining") or parsed.get("credits_remaining"))

        # Handle immediate synchronous result if returned directly
        direct_items = parsed.get("results") or parsed.get("data")
        if isinstance(direct_items, list):
            return AdapterResponse(
                status="SUCCESS",
                data=direct_items,
                http_code=code,
                latency_ms=latency_ms,
                credits_used=max(1, credits_used) if direct_items else credits_used,
                remote_remaining=credits_rem,
            )

        run_obj = parsed.get("run") if isinstance(parsed.get("run"), dict) else parsed
        run_id = str(run_obj.get("id") or run_obj.get("run_id") or "").strip()
        if not run_id:
            return AdapterResponse(
                status="API_ERROR",
                http_code=code,
                latency_ms=latency_ms,
                error="Extracto queue response missing run.id",
            )

        # Bounded polling: 1.5s -> 4.0s backoff up to max_wait_sec
        backoff = 1.5
        deadline = started + max_wait_sec
        final_status = str(run_obj.get("status") or "queued").lower()
        run_error_detail = ""
        terminal_success = ("ok", "partial", "completed", "succeeded", "done", "ready", "finished")
        terminal_failure = ("failed", "error", "cancelled", "canceled")
        terminal_all = terminal_success + terminal_failure
        while final_status not in terminal_all:
            if time.monotonic() >= deadline:
                return AdapterResponse(
                    status="NETWORK_ERROR",
                    http_code=408,
                    latency_ms=int((time.monotonic() - started) * 1000),
                    error=f"Extracto run {run_id} timed out after {int(max_wait_sec)}s (last status='{final_status}')",
                )
            time.sleep(min(backoff, max(0.2, deadline - time.monotonic())))
            backoff = min(4.0, backoff * 1.35)
            p_code, p_json, p_headers, p_raw, _, p_err = self._request(
                slot,
                "GET",
                f"/parser-runs/{run_id}",
                params={"include_result": "0"},
                global_base_url=global_base_url,
                timeout_sec=25,
            )
            if p_err or not (200 <= p_code <= 299) or not isinstance(p_json, dict):
                st, msg = classify_http_failure(p_code, p_json, p_err, raw_body=p_raw)
                return AdapterResponse(
                    status=st,
                    http_code=p_code,
                    latency_ms=int((time.monotonic() - started) * 1000),
                    error=msg,
                    retry_after_sec=parse_retry_after_sec(p_headers) if st == "RATE_LIMITED" else 0,
                )
            r_obj = p_json.get("run") if isinstance(p_json.get("run"), dict) else p_json
            final_status = str(r_obj.get("status") or "").lower()
            run_error_detail = str(
                r_obj.get("error") or r_obj.get("error_message") or r_obj.get("message") or p_json.get("message") or ""
            ).strip()
            p_meta = p_json.get("meta") if isinstance(p_json.get("meta"), dict) else {}
            if _opt_int(p_meta.get("credits_used") or r_obj.get("credits_used")) is not None:
                credits_used = _opt_int(p_meta.get("credits_used") or r_obj.get("credits_used")) or credits_used
            if _opt_int(p_meta.get("credits_remaining") or r_obj.get("credits_remaining")) is not None:
                credits_rem = _opt_int(p_meta.get("credits_remaining") or r_obj.get("credits_remaining"))

        if final_status in terminal_failure:
            detail_suffix = f": {run_error_detail}" if run_error_detail else ""
            return AdapterResponse(
                status="API_ERROR",
                http_code=500,
                latency_ms=int((time.monotonic() - started) * 1000),
                error=f"Extracto run {run_id} ended with status '{final_status}'{detail_suffix}",
                credits_used=credits_used,
                remote_remaining=credits_rem,
            )

        accumulated: List[Any] = []
        seen_cursors = set()
        cursor: Optional[str] = None
        last_code = 200
        partial_results = final_status == "partial"
        max_result_pages = 250 if max_items <= 0 else max(1, min((max_items + 99) // 100 + 2, 250))

        for _ in range(max_result_pages):
            res_params: Dict[str, Any] = {"limit": "100"}
            if cursor:
                res_params["cursor"] = cursor
            res_code, res_json, res_headers, res_raw, _, res_err = self._request(
                slot,
                "GET",
                f"/parser-runs/{run_id}/results",
                params=res_params,
                global_base_url=global_base_url,
                timeout_sec=35,
            )
            if res_err or not (200 <= res_code <= 299):
                if accumulated:
                    partial_results = True
                    break
                total_ms = max(1, int((time.monotonic() - started) * 1000))
                st, msg = classify_http_failure(res_code, res_json, res_err, raw_body=res_raw)
                return AdapterResponse(
                    status=st,
                    http_code=res_code,
                    latency_ms=total_ms,
                    error=msg,
                    retry_after_sec=parse_retry_after_sec(res_headers) if st == "RATE_LIMITED" else 0,
                )

            last_code = res_code
            next_cursor: Optional[str] = None
            if isinstance(res_json, list):
                page_items = res_json
            elif isinstance(res_json, dict):
                page_items = res_json.get("results") or res_json.get("items") or res_json.get("data") or []
                if not isinstance(page_items, list):
                    page_items = []
                r_meta = res_json.get("meta") if isinstance(res_json.get("meta"), dict) else {}
                r_pag = res_json.get("pagination") if isinstance(res_json.get("pagination"), dict) else {}
                cu = _opt_int(r_meta.get("credits_used"))
                cr = _opt_int(r_meta.get("credits_remaining"))
                if cu is not None:
                    credits_used = max(credits_used, cu)
                if cr is not None:
                    credits_rem = cr
                raw_next = (
                    res_json.get("next_cursor")
                    or res_json.get("nextCursor")
                    or r_pag.get("next_cursor")
                    or r_pag.get("nextCursor")
                    or r_meta.get("next_cursor")
                    or r_meta.get("nextCursor")
                )
                next_cursor = str(raw_next).strip() if raw_next else None
            else:
                page_items = []

            for item in page_items:
                accumulated.append(item)
                if max_items > 0 and len(accumulated) >= max_items:
                    break

            if max_items > 0 and len(accumulated) >= max_items:
                break
            if not page_items or not next_cursor or next_cursor in seen_cursors:
                break
            seen_cursors.add(next_cursor)
            cursor = next_cursor

        total_ms = max(1, int((time.monotonic() - started) * 1000))
        return AdapterResponse(
            status="PARTIAL" if (partial_results and accumulated) else "SUCCESS",
            data=accumulated,
            http_code=last_code,
            latency_ms=total_ms,
            credits_used=credits_used if credits_used > 0 else (1 if accumulated else 0),
            remote_remaining=credits_rem,
        )

    def sync_quota(self, slot: Dict[str, Any], global_base_url: str = "") -> AdapterResponse:
        code, parsed, headers, raw_body, latency_ms, net_err = self._request(
            slot, "GET", "/limits", global_base_url=global_base_url, timeout_sec=20
        )
        if net_err or not (200 <= code <= 299) or not isinstance(parsed, dict):
            st, msg = classify_http_failure(code, parsed, net_err, raw_body=raw_body)
            return AdapterResponse(
                status=st,
                http_code=code,
                latency_ms=latency_ms,
                error=msg,
                zero_credit=True,
                retry_after_sec=parse_retry_after_sec(headers) if st == "RATE_LIMITED" else 0,
            )

        data = parsed.get("data") if isinstance(parsed.get("data"), dict) else parsed
        credits_obj = data.get("credits") if isinstance(data.get("credits"), dict) else data
        rem = _opt_int(credits_obj.get("remaining") or credits_obj.get("credits_remaining"))
        used = _opt_int(credits_obj.get("used") or credits_obj.get("credits_used"))
        limit = _opt_int(credits_obj.get("limit") or credits_obj.get("monthly_limit") or credits_obj.get("total"))
        if rem is None and limit is not None and used is not None:
            rem = max(0, limit - used)
        if used is None and limit is not None and rem is not None:
            used = max(0, limit - rem)
        return AdapterResponse(
            status="SUCCESS",
            data={"remaining": rem, "used": used, "limit": limit},
            http_code=code,
            latency_ms=latency_ms,
            credits_used=0,
            remote_remaining=rem,
            remote_used=used,
            remote_limit=limit,
            zero_credit=True,
        )

    def fetch_stories(self, slot: Dict[str, Any], username: str, global_base_url: str = "") -> AdapterResponse:
        clean = username.strip().lstrip("@").lower()
        res = self._run_parser(slot, "instagram-stories", {"usernames": [clean]}, global_base_url=global_base_url)
        if res.status != "SUCCESS":
            return res

        items: List[Dict[str, Any]] = []
        seen = set()
        raw_list = res.data if isinstance(res.data, list) else []
        for entry in raw_list:
            sub_items = entry.get("stories") or entry.get("items") if isinstance(entry, dict) else None
            candidates = sub_items if isinstance(sub_items, list) else [entry]
            for obj in candidates:
                if not isinstance(obj, dict):
                    continue
                sid = str(obj.get("id") or obj.get("storyId") or obj.get("pk") or "").strip()
                if not sid or sid in seen:
                    continue
                seen.add(sid)
                vid = sanitize_media_url(obj.get("videoUrl") or obj.get("video_url") or "")
                img = sanitize_media_url(
                    obj.get("imageUrl")
                    or obj.get("image_url")
                    or obj.get("displayUrl")
                    or obj.get("thumbnailUrl")
                    or obj.get("url")
                    or ""
                )
                is_vid = bool(vid) or "video" in str(obj.get("mediaType") or obj.get("type") or "").lower()
                primary = vid if (is_vid and vid) else (img or vid)
                if not primary:
                    continue
                items.append({
                    "id": sid,
                    "media_type": "video" if is_vid else "image",
                    "cdn_url": primary,
                    "thumb_url": img or primary,
                    "audio_url": sanitize_media_url(obj.get("audioUrl") or "") or None,
                    "taken_at": parse_timestamp_sec(obj.get("takenAt") or obj.get("taken_at") or obj.get("timestamp") or 0),
                    "dimensions": {
                        "width": int(obj.get("width") or 0),
                        "height": int(obj.get("height") or 0),
                    },
                })
        res.data = items
        res.status = "EMPTY" if not items else "SUCCESS"
        return res

    def fetch_user_info(self, slot: Dict[str, Any], username: str, global_base_url: str = "") -> AdapterResponse:
        clean = username.strip().lstrip("@").lower()
        res = self._run_parser(slot, "instagram-profile", {"usernames": [clean]}, global_base_url=global_base_url)
        if res.status != "SUCCESS":
            return res
        arr = res.data if isinstance(res.data, list) else []
        u = arr[0] if arr and isinstance(arr[0], dict) else None
        if not u:
            res.status = "NOT_FOUND"
            res.data = None
            return res
        uid = str(u.get("id") or u.get("userId") or u.get("pk") or "")
        avatar = sanitize_media_url(u.get("profilePicUrlHd") or u.get("profilePicUrl") or u.get("avatarUrl") or "")
        followers = int(u.get("followersCount") or u.get("followers") or 0)
        following = int(u.get("followsCount") or u.get("followingCount") or u.get("following") or 0)
        posts_cnt = int(u.get("postsCount") or u.get("mediaCount") or 0)
        res.data = {
            "status": "ok",
            "data": {
                "user": {
                    "id": uid,
                    "pk": uid,
                    "username": str(u.get("username") or clean),
                    "full_name": str(u.get("fullName") or u.get("full_name") or ""),
                    "biography": str(u.get("biography") or u.get("bio") or ""),
                    "is_private": bool(u.get("private") or u.get("isPrivate") or u.get("is_private", False)),
                    "is_verified": bool(u.get("verified") or u.get("isVerified") or u.get("is_verified", False)),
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

    def fetch_posts(
        self,
        slot: Dict[str, Any],
        username: str,
        cursor: Optional[str] = None,
        limit: int = 0,
        global_base_url: str = "",
        newer_than: Optional[str] = None,
    ) -> AdapterResponse:
        clean = username.strip().lstrip("@").lower()
        base_limit = 500 if (not limit or int(limit) <= 0) else max(1, min(int(limit), 2000))
        known_rem = _opt_int(slot.get("remote_remaining"))
        safe_limit = max(1, known_rem - 2) if (known_rem is not None and 0 < known_rem < base_limit) else base_limit
        wait_sec = 240.0 if safe_limit >= 200 else (150.0 if safe_limit >= 50 else 90.0)
        res = self._run_parser(
            slot,
            "instagram-posts",
            {
                "directUrls": [f"https://www.instagram.com/{clean}/"],
                "resultsType": "posts",
                "resultsLimit": safe_limit,
                "addParentData": False,
            },
            global_base_url=global_base_url,
            max_wait_sec=wait_sec,
            max_items=safe_limit,
        )
        if res.status not in ("SUCCESS", "PARTIAL"):
            if res.status == "QUOTA_EXCEEDED" and known_rem is not None and known_rem > 5:
                res.status = "API_ERROR"
            return res
        was_partial = res.status == "PARTIAL"
        edges: List[Dict[str, Any]] = []
        seen = set()
        for obj in (res.data if isinstance(res.data, list) else []):
            if not isinstance(obj, dict):
                continue
            code = str(obj.get("shortCode") or obj.get("shortcode") or obj.get("code") or "").strip()
            if not code or code in seen:
                continue
            seen.add(code)
            vid = sanitize_media_url(obj.get("videoUrl") or obj.get("video_url") or "")
            img = sanitize_media_url(obj.get("displayUrl") or obj.get("thumbnailUrl") or obj.get("url") or vid)
            is_vid = bool(vid) or "video" in str(obj.get("type") or "").lower()
            edges.append({
                "node": {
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
            })
        res.data = edges
        res.status = "EMPTY" if not edges else ("PARTIAL" if was_partial else "SUCCESS")
        return res

    def fetch_comments(
        self,
        slot: Dict[str, Any],
        shortcode: str,
        cursor: Optional[str] = None,
        limit: int = 0,
        global_base_url: str = "",
    ) -> AdapterResponse:
        clean = shortcode.strip().split("/")[0].split("?")[0]
        base_max = 0 if (not limit or int(limit) <= 0 or int(limit) >= 10_000) else max(1, min(int(limit), 10_000))
        known_rem = _opt_int(slot.get("remote_remaining"))
        if known_rem is not None and known_rem > 0 and (base_max == 0 or base_max > known_rem):
            req_max = max(1, known_rem - 2)
        else:
            req_max = base_max
        wait_sec = 240.0 if (req_max == 0 or req_max >= 500) else (150.0 if req_max >= 150 else 90.0)
        max_items = 25_000 if req_max == 0 else req_max
        res = self._run_parser(
            slot,
            "instagram-comments-scraper",
            {"shortcodes": [clean], "maxCommentsPerPost": req_max},
            global_base_url=global_base_url,
            max_wait_sec=wait_sec,
            max_items=max_items,
        )
        if res.status not in ("SUCCESS", "PARTIAL"):
            if res.status == "QUOTA_EXCEEDED" and known_rem is not None and known_rem > 5:
                res.status = "API_ERROR"
            return res
        was_partial = res.status == "PARTIAL"

        items: List[Dict[str, Any]] = []
        seen = set()

        def _append_comment(c: Dict[str, Any], fallback_parent: Optional[str]) -> None:
            cid = str(c.get("id") or c.get("commentId") or c.get("pk") or "").strip()
            if not cid or cid in seen:
                return
            seen.add(cid)
            gif_url = sanitize_media_url(c.get("gifUrl") or c.get("gif_url") or "")
            gif_id = str(c.get("gifId") or c.get("gif_id") or "").strip()
            media_key = None
            if gif_url:
                media_key = f"gif_{gif_id}" if gif_id else f"gif_{hashlib.sha256(gif_url.encode('utf-8')).hexdigest()[:16]}"
            parent_id = str(c.get("parentCommentId") or c.get("parent_comment_id") or "").strip() or fallback_parent
            items.append({
                "comment_id": cid,
                "parent_comment_id": parent_id,
                "author_username": str(c.get("ownerUsername") or c.get("username") or "instagram_user"),
                "author_id": str(c.get("ownerId") or c.get("userId") or ""),
                "author_full_name": str(c.get("ownerFullName") or c.get("fullName") or ""),
                "is_verified": bool(c.get("ownerIsVerified") or c.get("isVerified", False)),
                "text": str(c.get("text") or ""),
                "created_at_sec": parse_timestamp_sec(c.get("timestamp") or c.get("createdAt") or 0),
                "like_count": int(c.get("likesCount") or c.get("likeCount") or 0),
                "reply_count": int(c.get("repliesCount") or 0),
                "media_key": media_key,
                "media_type": "gif" if gif_url else None,
                "media_url": gif_url or None,
                "media_preview_url": gif_url or None,
                "media_width": int(c.get("gifWidth") or 0),
                "media_height": int(c.get("gifHeight") or 0),
                "media_title": str(c.get("gifTitle") or "") or None,
            })
            for rep in (c.get("replies") or []):
                if isinstance(rep, dict):
                    _append_comment(rep, cid)

        for c in (res.data if isinstance(res.data, list) else []):
            if isinstance(c, dict):
                _append_comment(c, None)

        res.data = items
        res.status = "EMPTY" if not items else ("PARTIAL" if was_partial else "SUCCESS")
        return res


def _opt_int(val: Any) -> Optional[int]:
    if val is None or val == "":
        return None
    try:
        return max(0, int(float(val)))
    except Exception:
        return None
