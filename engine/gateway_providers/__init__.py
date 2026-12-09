"""Multi-provider registry and capability-aware priority ordering."""

from __future__ import annotations

from typing import Dict, List, Optional

from .apify import ApifyAdapter
from .apish import ApiShAdapter
from .base import AdapterResponse, BaseProviderAdapter, is_allowed_media_url, validate_endpoint_url
from .extracto import ExtractoAdapter
from .hasdata import HasDataAdapter
from .scraperapi import ScraperApiAdapter

_ADAPTERS: Dict[str, BaseProviderAdapter] = {
    "apish": ApiShAdapter(),
    "extracto": ExtractoAdapter(),
    "hasdata": HasDataAdapter(),
    "apify": ApifyAdapter(),
    "scraperapi": ScraperApiAdapter(),
    "custom": ScraperApiAdapter(),
}

# Optimal automatic provider order per capability (speed + credit efficiency)
CAPABILITY_ROUTING_ORDER: Dict[str, List[str]] = {
    "profiles": ["apish", "scraperapi", "custom", "hasdata", "extracto", "apify"],
    "posts": ["apish", "scraperapi", "custom", "hasdata", "extracto", "apify"],
    "reels": ["apish", "scraperapi", "custom", "hasdata", "apify"],
    "highlights": ["apish", "scraperapi", "custom"],
    "highlight_items": ["apish", "scraperapi", "custom"],
    "stories": ["extracto", "scraperapi", "custom"],
    "comments": ["apish", "extracto", "hasdata", "scraperapi", "custom", "apify"],
    "tagged_posts": ["scraperapi", "custom", "apify"],
    "audience": ["scraperapi", "custom"],
    "post_details": ["apish", "scraperapi", "custom"],
}

PROVIDER_DEFAULTS: Dict[str, Dict[str, object]] = {
    "apish": {"limit": 1_000, "unit": "credits", "base_url": "https://api.api.sh", "zero_sync": True},
    "extracto": {"limit": 2_500, "unit": "credits", "base_url": "https://extracto.cloud/api/v1", "zero_sync": True},
    "hasdata": {"limit": 1_000, "unit": "credits", "base_url": "https://api.hasdata.com", "zero_sync": False},
    "apify": {"limit": 500, "unit": "usd_cents", "base_url": "https://api.apify.com/v2", "zero_sync": True},
    "scraperapi": {
        "limit": 1_000,
        "unit": "calls",
        "base_url": "https://scraperapi.to/scrape/instagram-scraper",
        "zero_sync": False,
    },
    "custom": {
        "limit": 1_000,
        "unit": "calls",
        "base_url": "https://scraperapi.to/scrape/instagram-scraper",
        "zero_sync": False,
    },
}


def normalize_provider(raw: Optional[str]) -> str:
    norm = str(raw or "").strip().lower()
    if norm in ("apish", "api.sh", "api_sh"):
        return "apish"
    if norm in ("extracto", "extracto.cloud"):
        return "extracto"
    if norm in ("hasdata", "hasdata.com"):
        return "hasdata"
    if norm in ("apify", "apify.com"):
        return "apify"
    if norm == "custom":
        return "custom"
    return "scraperapi"


def detect_provider_from_key(raw_key: str) -> Optional[str]:
    clean = (raw_key or "").strip()
    if clean.startswith(("ash_live_", "ash_")):
        return "apish"
    if clean.startswith("ext_"):
        return "extracto"
    if clean.startswith("apify_api_"):
        return "apify"
    return None


def get_adapter(provider: str) -> BaseProviderAdapter:
    return _ADAPTERS.get(normalize_provider(provider), _ADAPTERS["scraperapi"])


__all__ = [
    "AdapterResponse",
    "BaseProviderAdapter",
    "CAPABILITY_ROUTING_ORDER",
    "PROVIDER_DEFAULTS",
    "detect_provider_from_key",
    "get_adapter",
    "is_allowed_media_url",
    "normalize_provider",
    "validate_endpoint_url",
]
