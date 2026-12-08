import json
import os
import re
import time
from pathlib import Path
from typing import Callable, Dict, List, Optional, Tuple

CACHE_TTL_SECONDS = 86400

DEFAULT_DOC_IDS: Dict[str, List[str]] = {
    "profile_posts_conn": [
        "29059488230420563",
        "7950326061742207",
        "9310670392322965",
    ],
    "profile_posts": [
        "29367295022924226",
        "8526372674115715",
    ],
    "post_root": [
        "29317772057850588",
        "30469030499366397",
        "9496392173716084",
        "8845758582119845",
        "10015901848480474",
        "24852649951017035",
    ],
    "post_comments": [
        "7666785636679494",
        "7845112025596672",
    ],
}

QUERY_KEY_MAP: Tuple[Tuple[str, str], ...] = (
    ("PolarisProfilePostsTabContentQuery_connection", "profile_posts_conn"),
    ("PolarisProfilePostsQuery", "profile_posts"),
    ("PolarisPostRootQuery", "post_root"),
    ("PolarisPostActionLoadPostQueryShortcodeQuery", "post_root"),
    ("PolarisPostActionLoadPostQueryQuery", "post_root"),
    ("PolarisPostCommentsQuery", "post_comments"),
    ("PolarisMediaCommentsQuery", "post_comments"),
)


def _cache_path() -> Path:
    custom = os.environ.get("INSTALOGGER_DOC_ID_CACHE", "").strip()
    if custom:
        return Path(custom)
    return Path("data") / "ig_doc_ids_cache.json"


def load_cached_doc_ids() -> Dict[str, List[str]]:
    path = _cache_path()
    try:
        if not path.exists():
            return {}
        raw = json.loads(path.read_text(encoding="utf-8"))
        if not isinstance(raw, dict):
            return {}
        updated_at = float(raw.get("updated_at") or 0)
        if time.time() - updated_at > CACHE_TTL_SECONDS:
            return {}
        entries = raw.get("doc_ids")
        if not isinstance(entries, dict):
            return {}
        out: Dict[str, List[str]] = {}
        for k, vals in entries.items():
            if isinstance(vals, list):
                cleaned = [str(v) for v in vals if isinstance(v, (str, int)) and str(v).isdigit()]
                if cleaned:
                    out[str(k)] = cleaned
        return out
    except Exception:
        return {}


def save_cached_doc_ids(entries: Dict[str, List[str]]) -> None:
    if not entries:
        return
    path = _cache_path()
    try:
        path.parent.mkdir(parents=True, exist_ok=True)
        existing = load_cached_doc_ids()
        for k, vals in entries.items():
            merged: List[str] = []
            for v in vals + existing.get(k, []):
                sv = str(v).strip()
                if sv.isdigit() and sv not in merged:
                    merged.append(sv)
            if merged:
                existing[k] = merged[:8]
        payload = {"updated_at": int(time.time()), "doc_ids": existing}
        path.write_text(json.dumps(payload, indent=2), encoding="utf-8")
    except Exception:
        pass


def get_doc_ids(kind: str, extra: Optional[List[str]] = None) -> List[str]:
    cached = load_cached_doc_ids().get(kind, [])
    defaults = DEFAULT_DOC_IDS.get(kind, [])
    ordered: List[str] = []
    for candidate in list(extra or []) + cached + defaults:
        s = str(candidate or "").strip()
        if s.isdigit() and len(s) >= 14 and s not in ordered:
            ordered.append(s)
    return ordered


def extract_doc_ids_from_text(text: str) -> Dict[str, List[str]]:
    if not text:
        return {}
    found: Dict[str, List[str]] = {}
    for op_name, bucket in QUERY_KEY_MAP:
        for m in re.finditer(re.escape(op_name), text):
            ctx = text[max(0, m.start() - 120): m.end() + 220]
            for id_m in re.finditer(r'"(?:queryID|queryId|doc_id|id)"\s*:\s*"(\d{14,20})"', ctx):
                val = id_m.group(1)
                found.setdefault(bucket, [])
                if val not in found[bucket]:
                    found[bucket].append(val)
            if not found.get(bucket):
                for id_m in re.finditer(r'"(\d{15,20})"', ctx):
                    val = id_m.group(1)
                    found.setdefault(bucket, [])
                    if val not in found[bucket]:
                        found[bucket].append(val)
    return found


def harvest_doc_ids_from_ssr(
    html: str,
    fetch_text: Callable[[str], Optional[str]],
    *,
    target_buckets: Optional[Tuple[str, ...]] = None,
    max_bundles: int = 18,
) -> Dict[str, List[str]]:
    if not html:
        return {}
    needed = set(target_buckets or ("profile_posts_conn", "post_root"))
    harvested = extract_doc_ids_from_text(html)
    if needed.issubset(harvested.keys()):
        save_cached_doc_ids(harvested)
        return harvested

    js_urls = list(
        dict.fromkeys(
            re.findall(
                r"https://static\.cdninstagram\.com/rsrc\.php/[^\"\\<> ]+?\.js",
                html.replace("\\/", "/"),
            )
        )
    )
    prioritized = [u for u in js_urls if "/l/en_US/" in u or "Polaris" in u]
    checked = 0
    for url in prioritized:
        if checked >= max_bundles or needed.issubset(harvested.keys()):
            break
        checked += 1
        body = fetch_text(url)
        if not body:
            continue
        partial = extract_doc_ids_from_text(body)
        for k, vals in partial.items():
            harvested.setdefault(k, [])
            for v in vals:
                if v not in harvested[k]:
                    harvested[k].append(v)

    if harvested:
        save_cached_doc_ids(harvested)
    return harvested
