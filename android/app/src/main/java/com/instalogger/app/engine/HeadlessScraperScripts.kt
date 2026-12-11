package com.instalogger.app.engine

/**
 * JavaScript injection hooks and DOM extractors used by [HeadlessInstagramScraper].
 */
internal object HeadlessScraperScripts {
    fun buildProfileNetworkHookJs(targetUsername: String): String {
        val safeTarget = targetUsername.replace("'", "").lowercase()
        return """
            (function() {
                if (window.__igProfileHookInstalled) return;
                window.__igProfileHookInstalled = true;
                const TARGET = '$safeTarget';

                function scoreUser(o) {
                    let s = 0;
                    if (o.pk && /^\d+$/.test(String(o.pk))) s += 4;
                    if (o.follower_count !== undefined || (o.edge_followed_by && o.edge_followed_by.count !== undefined)) s += 5;
                    if (o.following_count !== undefined || (o.edge_follow && o.edge_follow.count !== undefined)) s += 3;
                    if (o.media_count !== undefined || (o.edge_owner_to_timeline_media && o.edge_owner_to_timeline_media.count !== undefined)) s += 2;
                    if (o.hd_profile_pic_url_info || o.profile_pic_url_hd || o.profile_pic_url) s += 2;
                    if (o.full_name !== undefined) s += 1;
                    return s;
                }

                function inspectJsonText(text, source) {
                    if (!text || text.length < 40) return;
                    try {
                        const cleaned = String(text).replace(/^\s*for\s*\(\s*;\s*;\s*\)\s*;\s*/, '').trim();
                        const root = JSON.parse(cleaned);
                        let best = null;
                        let bestScore = -1;
                        const hlFound = [];
                        const hlSeen = new Set();
                        function pushHl(node) {
                            if (!node || typeof node !== 'object') return;
                            const rawId = String(node.id || node.pk || '').trim();
                            if (!rawId) return;
                            if (rawId.indexOf('highlight:') !== 0 && node.reel_type !== 'highlight_reel') return;
                            if (hlSeen.has(rawId)) return;
                            hlSeen.add(rawId);
                            const cover = node.cover_media_cropped_thumbnail_url ||
                                (node.cover_media && node.cover_media.cropped_image_version && node.cover_media.cropped_image_version.url) ||
                                (node.cover_media && node.cover_media.thumbnail_src) ||
                                (node.cover_media_cropped_thumbnail && node.cover_media_cropped_thumbnail.url) || '';
                            hlFound.push({
                                id: rawId,
                                title: node.title || 'Highlight',
                                coverUrl: cover,
                                mediaCount: Number(node.media_count || 0) || 0
                            });
                        }
                        function walk(n) {
                            if (!n || typeof n !== 'object') return;
                            if (Array.isArray(n)) { n.forEach(walk); return; }
                            if (typeof n.username === 'string' && n.username.trim().toLowerCase() === TARGET) {
                                const sc = scoreUser(n);
                                if (sc > bestScore) { bestScore = sc; best = n; }
                            }
                            if (n.lox_highlights_connection && Array.isArray(n.lox_highlights_connection.edges)) {
                                n.lox_highlights_connection.edges.forEach(function(e) { if (e && e.node) pushHl(e.node); });
                            }
                            if (n.edge_highlight_reels && Array.isArray(n.edge_highlight_reels.edges)) {
                                n.edge_highlight_reels.edges.forEach(function(e) { if (e && e.node) pushHl(e.node); });
                            }
                            if (n.highlights && Array.isArray(n.highlights.edges)) {
                                n.highlights.edges.forEach(function(e) { if (e && e.node) pushHl(e.node); });
                            }
                            if (Array.isArray(n.tray)) {
                                n.tray.forEach(pushHl);
                            }
                            Object.keys(n).forEach(function(k) { walk(n[k]); });
                        }
                        walk(root);
                        if (hlFound.length > 0 && window.ProfileBridge && window.ProfileBridge.onHighlightsPayload) {
                            window.ProfileBridge.onHighlightsPayload(JSON.stringify({ items: hlFound }));
                        }
                        if (best && bestScore >= 4 && window.ProfileBridge) {
                            const pk = (best.pk && /^\d+$/.test(String(best.pk))) ? String(best.pk) : ((best.id && /^\d+$/.test(String(best.id))) ? String(best.id) : '');
                            const followers = Number(best.follower_count !== undefined ? best.follower_count : (best.edge_followed_by ? best.edge_followed_by.count : 0)) || 0;
                            const following = Number(best.following_count !== undefined ? best.following_count : (best.edge_follow ? best.edge_follow.count : 0)) || 0;
                            const mediaCount = Number(best.media_count !== undefined ? best.media_count : (best.edge_owner_to_timeline_media ? best.edge_owner_to_timeline_media.count : 0)) || 0;
                            const picUrl = (best.hd_profile_pic_url_info && best.hd_profile_pic_url_info.url) || best.profile_pic_url_hd || best.profile_pic_url || '';
                            const followedByViewer = !!(best.followed_by_viewer || (best.friendship_status && best.friendship_status.following));
                            window.ProfileBridge.onProfilePayload(JSON.stringify({
                                status: 'ok',
                                source: source,
                                username: TARGET,
                                pk: pk,
                                fullName: best.full_name || '',
                                biography: best.biography || '',
                                isPrivate: !!best.is_private,
                                followedByViewer: followedByViewer,
                                followers: followers,
                                following: following,
                                mediaCount: mediaCount,
                                picUrl: picUrl,
                                latestStorySec: Number(best.latest_reel_media || 0) || 0
                            }));
                        }
                    } catch (_) {}
                }

                window.__igInspectProfileJson = inspectJsonText;

                const origFetch = window.fetch;
                if (origFetch) {
                    window.fetch = function() {
                        const url = (arguments[0] && typeof arguments[0] === 'string') ? arguments[0] : (arguments[0] && arguments[0].url ? arguments[0].url : '');
                        return origFetch.apply(this, arguments).then(function(resp) {
                            try {
                                if (url.indexOf('graphql') !== -1 || url.indexOf('web_profile_info') !== -1 || url.indexOf('users/') !== -1 || url.indexOf('highlights') !== -1) {
                                    resp.clone().text().then(function(t) { inspectJsonText(t, 'fetch_json'); }).catch(function(){});
                                }
                            } catch (_) {}
                            return resp;
                        });
                    };
                }

                const origOpen = XMLHttpRequest.prototype.open;
                const origSend = XMLHttpRequest.prototype.send;
                XMLHttpRequest.prototype.open = function(method, url) {
                    this.__igProfUrl = String(url || '');
                    return origOpen.apply(this, arguments);
                };
                XMLHttpRequest.prototype.send = function() {
                    this.addEventListener('load', function() {
                        try {
                            const u = this.__igProfUrl || '';
                            if (u.indexOf('graphql') !== -1 || u.indexOf('web_profile_info') !== -1 || u.indexOf('users/') !== -1 || u.indexOf('highlights') !== -1) {
                                inspectJsonText(this.responseText || '', 'xhr_json');
                            }
                        } catch (_) {}
                    });
                    return origSend.apply(this, arguments);
                };
            })();
        """.trimIndent()
    }

    fun buildHighlightsNetworkHookJs(targetUsername: String): String {
        val safeTarget = targetUsername.replace("'", "").lowercase()
        return """
            (function() {
                if (window.__igHlHookInstalled) return;
                window.__igHlHookInstalled = true;
                const TARGET = '$safeTarget';

                function parsePayloads(raw) {
                    const cleaned = String(raw || '').replace(/^\s*for\s*\(\s*;\s*;\s*\)\s*;\s*/, '').trim();
                    if (!cleaned) return [];
                    try { return [JSON.parse(cleaned)]; } catch (_) {}
                    const out = [];
                    cleaned.split(/\r?\n/).forEach(function(line) {
                        const l = line.trim();
                        if (l.length > 2 && l[0] === '{') {
                            try { out.push(JSON.parse(l)); } catch (_) {}
                        }
                    });
                    return out;
                }

                function inspectHighlightText(text, source) {
                    if (!text || text.length < 30) return;
                    const hasHlSignal = text.indexOf('highlight:') !== -1 ||
                        text.indexOf('highlights_tray') !== -1 ||
                        text.indexOf('lox_highlights_connection') !== -1 ||
                        text.indexOf('edge_highlight_reels') !== -1 ||
                        text.indexOf('highlight_reel') !== -1;
                    if (!hasHlSignal) return;
                    const payloads = parsePayloads(text);
                    const found = [];
                    const seen = new Set();
                    let sawHighlightTrayField = false;

                    function pushNode(node) {
                        if (!node || typeof node !== 'object') return;
                        const rawId = String(node.id || node.pk || '').trim();
                        if (!rawId) return;
                        const isHl = rawId.indexOf('highlight:') === 0 || node.reel_type === 'highlight_reel' || /^\d{15,22}$/.test(rawId);
                        if (!isHl) return;
                        const normId = rawId.indexOf('highlight:') === 0 ? rawId : ('highlight:' + rawId);
                        if (seen.has(normId)) return;
                        seen.add(normId);
                        const cover = node.cover_media_cropped_thumbnail_url ||
                            (node.cover_media && node.cover_media.cropped_image_version && node.cover_media.cropped_image_version.url) ||
                            (node.cover_media && node.cover_media.full_image_version && node.cover_media.full_image_version.url) ||
                            (node.cover_media && node.cover_media.thumbnail_src) ||
                            (node.cover_media_cropped_thumbnail && node.cover_media_cropped_thumbnail.url) || '';
                        found.push({
                            id: normId,
                            title: node.title || 'Highlight',
                            coverUrl: cover,
                            mediaCount: Number(node.media_count || 0) || 0
                        });
                    }

                    function walk(n) {
                        if (!n || typeof n !== 'object') return;
                        if (Array.isArray(n)) { n.forEach(walk); return; }
                        const edgeKeys = ['lox_highlights_connection', 'edge_highlight_reels', 'highlights', 'xdt_api__v1__highlights__highlights_tray__connection'];
                        for (let i = 0; i < edgeKeys.length; i++) {
                            const conn = n[edgeKeys[i]];
                            if (conn && Array.isArray(conn.edges)) {
                                sawHighlightTrayField = true;
                                conn.edges.forEach(function(e) { if (e && e.node) pushNode(e.node); });
                            }
                        }
                        if (n.xdt_api__v1__highlights__highlights_tray && Array.isArray(n.xdt_api__v1__highlights__highlights_tray.tray)) {
                            sawHighlightTrayField = true;
                            n.xdt_api__v1__highlights__highlights_tray.tray.forEach(pushNode);
                        }
                        if (Array.isArray(n.tray)) {
                            n.tray.forEach(function(it) {
                                if (it && (String(it.id || '').indexOf('highlight:') === 0 || it.reel_type === 'highlight_reel')) {
                                    sawHighlightTrayField = true;
                                    pushNode(it);
                                }
                            });
                        }
                        Object.keys(n).forEach(function(k) { walk(n[k]); });
                    }

                    payloads.forEach(function(p) { try { walk(p); } catch (_) {} });
                    if ((found.length > 0 || sawHighlightTrayField) && window.HighlightsBridge) {
                        window.HighlightsBridge.onHighlightsPayload(JSON.stringify({
                            status: 'ok',
                            source: source,
                            items: found
                        }));
                    }
                }

                window.__igInspectHighlightJson = inspectHighlightText;

                const origFetch = window.fetch;
                if (origFetch) {
                    window.fetch = function() {
                        const url = (arguments[0] && typeof arguments[0] === 'string') ? arguments[0] : (arguments[0] && arguments[0].url ? arguments[0].url : '');
                        return origFetch.apply(this, arguments).then(function(resp) {
                            try {
                                if (url.indexOf('graphql') !== -1 || url.indexOf('highlights') !== -1 || url.indexOf('web_profile_info') !== -1) {
                                    resp.clone().text().then(function(t) { inspectHighlightText(t, 'network_json'); }).catch(function(){});
                                }
                            } catch (_) {}
                            return resp;
                        });
                    };
                }

                const origOpen = XMLHttpRequest.prototype.open;
                const origSend = XMLHttpRequest.prototype.send;
                XMLHttpRequest.prototype.open = function(method, url) {
                    this.__igHlUrl = String(url || '');
                    return origOpen.apply(this, arguments);
                };
                XMLHttpRequest.prototype.send = function() {
                    this.addEventListener('load', function() {
                        try {
                            const u = this.__igHlUrl || '';
                            if (u.indexOf('graphql') !== -1 || u.indexOf('highlights') !== -1 || u.indexOf('web_profile_info') !== -1) {
                                inspectHighlightText(this.responseText || '', 'network_json');
                            }
                        } catch (_) {}
                    });
                    return origSend.apply(this, arguments);
                };
            })();
        """.trimIndent()
    }

    fun buildHighlightsExtractJs(targetUsername: String): String {
        val safeTarget = targetUsername.replace("'", "").lowercase()
        return """
            (function() {
                try {
                    const href = window.location.href || '';
                    if (href.indexOf('/accounts/login') !== -1) {
                        if (window.HighlightsBridge) window.HighlightsBridge.onHighlightsPayload(JSON.stringify({ status: 'login_wall', items: [] }));
                        return;
                    }
                    const bodyText = (document.body && document.body.innerText) ? document.body.innerText : '';
                    if (/this account is private|bu hesab gizlidir|это закрытый аккаунт|follow to see their photos/i.test(bodyText)) {
                        if (window.HighlightsBridge) window.HighlightsBridge.onHighlightsPayload(JSON.stringify({ status: 'private', items: [] }));
                        return;
                    }
                    // Dismiss cookie consent or guest login modal overlays if present
                    try {
                        document.querySelectorAll('button, div[role="button"]').forEach(function(b) {
                            const txt = (b.innerText || b.getAttribute('aria-label') || '').trim().toLowerCase();
                            if (txt === 'allow all cookies' || txt === 'decline optional cookies' || txt === 'not now' || txt === 'close') {
                                b.click();
                            }
                        });
                    } catch (_) {}
                    if (typeof window.__igInspectHighlightJson === 'function') {
                        document.querySelectorAll('script[type="application/json"]').forEach(function(s) {
                            const t = s.textContent || '';
                            if (t.indexOf('highlight') !== -1) {
                                window.__igInspectHighlightJson(t, 'ssr_script');
                            }
                        });
                    }
                    // Also scan rendered highlight links in DOM
                    const domItems = [];
                    const seen = new Set();
                    document.querySelectorAll('a[href*="/stories/highlights/"]').forEach(function(a) {
                        const h = a.getAttribute('href') || '';
                        const m = h.match(/\/stories\/highlights\/(\d+)/);
                        if (!m) return;
                        const id = 'highlight:' + m[1];
                        if (seen.has(id)) return;
                        seen.add(id);
                        const img = a.querySelector('img');
                        const cover = img ? (img.currentSrc || img.src || '') : '';
                        const rawText = (a.innerText || (img && img.alt) || '').trim();
                        const title = rawText ? rawText.split(/\r?\n/)[0].trim().slice(0, 48) : 'Highlight';
                        domItems.push({ id: id, title: title || 'Highlight', coverUrl: cover, mediaCount: 0 });
                    });
                    if (domItems.length > 0 && window.HighlightsBridge) {
                        window.HighlightsBridge.onHighlightsPayload(JSON.stringify({ status: 'ok', source: 'dom_links', items: domItems }));
                    }
                } catch (_) {}
            })();
        """.trimIndent()
    }

    fun buildProfileExtractJs(targetUsername: String): String {
        val safeTarget = targetUsername.replace("'", "").lowercase()
        return """
            (function() {
                try {
                    const href = window.location.href || '';
                    if (href.indexOf('/accounts/login') !== -1) {
                        if (window.ProfileBridge) window.ProfileBridge.onProfilePayload(JSON.stringify({ status: 'login_wall' }));
                        return;
                    }
                    if (typeof window.__igInspectProfileJson === 'function') {
                        document.querySelectorAll('script[type="application/json"]').forEach(function(s) {
                            const t = s.textContent || '';
                            if (t.toLowerCase().indexOf('$safeTarget') !== -1) {
                                window.__igInspectProfileJson(t, 'ssr_script');
                            }
                        });
                    }
                } catch (_) {}
            })();
        """.trimIndent()
    }

    fun buildPostsNetworkHookJs(targetUsername: String): String {
        val safeTarget = targetUsername.replace("'", "").trim().trimStart('@').lowercase()
        return """
        (function() {
            if (window.__igPostsHookInstalled) return;
            window.__igPostsHookInstalled = true;
            const TARGET = '$safeTarget';

            function hasNonEmptyValue(v) {
                if (v === null || v === undefined || v === false || v === 0 || v === '') return false;
                if (Array.isArray(v)) return v.length > 0;
                if (typeof v === 'object') return Object.keys(v).length > 0;
                return true;
            }

            function isAdOrSponsored(n) {
                if (!n || typeof n !== 'object') return true;
                if (n.ad_id || n.fb_ad_id || n.ad_action || n.is_ad === true || n.is_sponsored === true ||
                    n.dr_ad_type || n.ad_link_type || n.sponsored_label || n.ad_header_style ||
                    n.ad_expiry_timestamp_in_millis || n.ad_cta || n.click_id ||
                    hasNonEmptyValue(n.injected) || hasNonEmptyValue(n.ad_metadata) || hasNonEmptyValue(n.ad_intent_data)) {
                    return true;
                }
                const pType = String(n.product_type || '').toLowerCase();
                if (pType === 'ad' || pType === 'sponsored') return true;
                const comm = String(n.commerciality_status || '').toLowerCase();
                if (comm === 'ads' || comm === 'sponsored') return true;
                const label = String(n.label || '').toLowerCase();
                if (label.indexOf('sponsored') !== -1 || label.indexOf('reklam') !== -1 || label.indexOf('реклама') !== -1) return true;
                return false;
            }

            function ownerMatchesTarget(n, requireExplicitOwner) {
                if (!TARGET) return true;
                const u = n.user || n.owner || null;
                const ownerName = u && u.username ? String(u.username).trim().toLowerCase() : '';
                if (ownerName) {
                    if (ownerName === TARGET) return true;
                    if (Array.isArray(n.coauthor_producers)) {
                        for (let i = 0; i < n.coauthor_producers.length; i++) {
                            const co = n.coauthor_producers[i];
                            if (co && co.username && String(co.username).trim().toLowerCase() === TARGET) return true;
                        }
                    }
                    return false;
                }
                return !requireExplicitOwner;
            }

            function parseJsonPayloads(raw) {
                const cleaned = String(raw || '').replace(/^\s*for\s*\(\s*;\s*;\s*\)\s*;\s*/, '').trim();
                if (!cleaned) return [];
                try { return [JSON.parse(cleaned)]; } catch (_) {}
                const out = [];
                const lines = cleaned.split(/\r?\n/);
                for (let i = 0; i < lines.length; i++) {
                    const line = lines[i].trim();
                    if (line.length < 2 || line[0] !== '{') continue;
                    try { out.push(JSON.parse(line)); } catch (_) {}
                }
                return out;
            }

            function extractPostsFromText(text, sourceHint) {
                if (!text || text.length < 60) return;
                if (text.indexOf('polaris_ordered_timeline_connection') === -1 &&
                    text.indexOf('user_timeline_graphql_connection') === -1 &&
                    text.indexOf('edge_owner_to_timeline_media') === -1 &&
                    text.indexOf('clips__user__connection') === -1 &&
                    text.indexOf('"code"') === -1 &&
                    text.indexOf('"shortcode"') === -1) return;
                const payloads = parseJsonPayloads(text);
                if (payloads.length === 0) return;
                const batch = [];
                const seen = new Set();
                let adSkipped = 0;
                let ownerSkipped = 0;
                function pushNode(n, requireExplicitOwner) {
                    if (!n || typeof n !== 'object') return;
                    if (isAdOrSponsored(n)) { adSkipped++; return; }
                    if (!ownerMatchesTarget(n, requireExplicitOwner)) { ownerSkipped++; return; }
                    const sc = n.code || n.shortcode || '';
                    if (!sc || seen.has(sc)) return;
                    seen.add(sc);
                    const isCar = n.media_type === 8 || String(n.__typename || '').indexOf('Carousel') !== -1 || String(n.__typename || '').indexOf('Sidecar') !== -1 || (Array.isArray(n.carousel_media) && n.carousel_media.length > 1);
                    const isVid = n.media_type === 2 || n.is_video === true || String(n.__typename || '').indexOf('Video') !== -1;
                    const img = n.display_uri || n.display_url || (n.image_versions2 && Array.isArray(n.image_versions2.candidates) && n.image_versions2.candidates[0] ? n.image_versions2.candidates[0].url : '') || '';
                    const vid = n.video_url || (Array.isArray(n.video_versions) && n.video_versions[0] ? n.video_versions[0].url : '') || '';
                    const cap = (n.caption && n.caption.text) ? n.caption.text : (n.edge_media_to_caption && n.edge_media_to_caption.edges && n.edge_media_to_caption.edges[0] && n.edge_media_to_caption.edges[0].node ? n.edge_media_to_caption.edges[0].node.text : '');
                    const likes = Number(n.like_count || (n.edge_media_preview_like && n.edge_media_preview_like.count) || 0);
                    const comments = Number(n.comment_count || (n.edge_media_to_comment && n.edge_media_to_comment.count) || 0);
                    const ts = Number(n.taken_at || n.taken_at_timestamp || 0);
                    batch.push({
                        shortcode: sc,
                        mediaType: isCar ? 'carousel' : (isVid ? 'video' : 'image'),
                        displayUrl: img,
                        videoUrl: vid,
                        caption: cap || '',
                        likes: likes,
                        comments: comments,
                        takenAt: ts
                    });
                }
                function walk(node) {
                    if (!node || typeof node !== 'object') return;
                    if (Array.isArray(node)) { node.forEach(walk); return; }
                    if (hasNonEmptyValue(node.ad) || hasNonEmptyValue(node.injected) || hasNonEmptyValue(node.explore_story) || node.ad_id) return;
                    const connKeys = [
                        'polaris_ordered_timeline_connection',
                        'xdt_api__v1__feed__user_timeline_graphql_connection',
                        'edge_owner_to_timeline_media',
                        'xdt_api__v1__clips__user__connection_v2'
                    ];
                    for (let ci = 0; ci < connKeys.length; ci++) {
                        const conn = node[connKeys[ci]];
                        if (conn && Array.isArray(conn.edges)) {
                            conn.edges.forEach(function(e) {
                                const candidate = e && e.node ? (e.node.media || e.node) : null;
                                if (candidate) pushNode(candidate, false);
                            });
                        }
                    }
                    if (Array.isArray(node.items)) {
                        node.items.forEach(function(it) {
                            const candidate = it && (it.media || it);
                            if (candidate && (candidate.code || candidate.shortcode)) pushNode(candidate, true);
                        });
                    }
                    Object.keys(node).forEach(function(k) {
                        if (k === 'ad' || k === 'ads' || k === 'injected' || k === 'feed_items' || k === 'xdt_api__v1__feed__timeline__connection') return;
                        walk(node[k]);
                    });
                }
                for (let pi = 0; pi < payloads.length; pi++) {
                    try { walk(payloads[pi]); } catch (_) {}
                }
                if (window.PaginatedPostsBridge) {
                    if (batch.length > 0 || adSkipped > 0 || ownerSkipped > 0) {
                        window.PaginatedPostsBridge.onDebugLog((sourceHint || 'json') + ': accepted=' + batch.length + ' adSkip=' + adSkipped + ' ownerSkip=' + ownerSkipped);
                    }
                    if (batch.length > 0) {
                        window.PaginatedPostsBridge.onPostBatch(JSON.stringify({ status: 'ok', items: batch }));
                    }
                }
            }

            window.__igExtractPostsFromText = extractPostsFromText;

            const origFetch = window.fetch;
            if (origFetch) {
                window.fetch = function() {
                    const url = (arguments[0] && typeof arguments[0] === 'string') ? arguments[0] : (arguments[0] && arguments[0].url ? arguments[0].url : '');
                    return origFetch.apply(this, arguments).then(function(resp) {
                        try {
                            if (url.indexOf('feed/timeline') === -1 && url.indexOf('reels_tray') === -1 &&
                                (url.indexOf('graphql') !== -1 || url.indexOf('feed/user') !== -1 || url.indexOf('clips/user') !== -1 || url.indexOf('web_profile_info') !== -1)) {
                                resp.clone().text().then(function(t) { extractPostsFromText(t, 'fetch'); }).catch(function(){});
                            }
                        } catch (_) {}
                        return resp;
                    });
                };
            }

            const origOpen = XMLHttpRequest.prototype.open;
            const origSend = XMLHttpRequest.prototype.send;
            XMLHttpRequest.prototype.open = function(method, url) {
                this.__igPostUrl = String(url || '');
                return origOpen.apply(this, arguments);
            };
            XMLHttpRequest.prototype.send = function() {
                this.addEventListener('load', function() {
                    try {
                        const u = this.__igPostUrl || '';
                        if (u.indexOf('feed/timeline') === -1 && u.indexOf('reels_tray') === -1 &&
                            (u.indexOf('graphql') !== -1 || u.indexOf('feed/user') !== -1 || u.indexOf('clips/user') !== -1 || u.indexOf('web_profile_info') !== -1)) {
                            extractPostsFromText(this.responseText || '', 'xhr');
                        }
                    } catch (_) {}
                });
                return origSend.apply(this, arguments);
            };
        })();
        """.trimIndent()
    }

    fun buildPostsScrollExtractJs(targetUsername: String): String {
        val safeTarget = targetUsername.replace("'", "").trim().trimStart('@').lowercase()
        return """
        (function() {
            try {
                const TARGET = '$safeTarget';
                const href = window.location.href || '';
                const path = (window.location.pathname || '').toLowerCase();
                if (href.indexOf('/accounts/login') !== -1) {
                    if (window.PaginatedPostsBridge) window.PaginatedPostsBridge.onPostBatch(JSON.stringify({ status: 'login_wall', items: [] }));
                    return;
                }
                if (TARGET && path.indexOf('/' + TARGET) !== 0) return;

                const bodyText = (document.body && document.body.innerText) ? document.body.innerText : '';
                if (/this account is private|bu hesab gizlidir|это закрытый аккаунт|follow to see their photos/i.test(bodyText)) {
                    if (window.PaginatedPostsBridge) {
                        window.PaginatedPostsBridge.onDebugLog('Detected private account gate in DOM');
                        window.PaginatedPostsBridge.onPostBatch(JSON.stringify({ status: 'private', items: [] }));
                    }
                    return;
                }
                if (/no posts yet|hələ paylaşım yoxdur|публикаций пока нет/i.test(bodyText)) {
                    if (window.PaginatedPostsBridge) {
                        window.PaginatedPostsBridge.onDebugLog('Detected empty profile (no posts yet)');
                        window.PaginatedPostsBridge.onPostBatch(JSON.stringify({ status: 'empty', items: [] }));
                    }
                    return;
                }

                // Scan embedded SSR JSON scripts once to capture preloaded initial posts
                if (!window.__igPostsSsrScanned && typeof window.__igExtractPostsFromText === 'function') {
                    window.__igPostsSsrScanned = true;
                    document.querySelectorAll('script[type="application/json"]').forEach(function(s) {
                        const txt = s.textContent || '';
                        if (txt.indexOf('polaris_ordered_timeline_connection') !== -1 ||
                            txt.indexOf('user_timeline_graphql_connection') !== -1 ||
                            txt.indexOf('edge_owner_to_timeline_media') !== -1 ||
                            txt.indexOf('clips__user__connection') !== -1) {
                            window.__igExtractPostsFromText(txt, 'ssr_script');
                        }
                    });
                }

                // Dismiss login modal overlay if it blocks scrolling on guest mode
                try {
                    const closeBtns = document.querySelectorAll('div[role="dialog"] button, svg[aria-label="Close"]');
                    closeBtns.forEach(function(el) {
                        const btn = el.closest('button') || el;
                        if (btn && btn.click) btn.click();
                    });
                } catch (_) {}

                const batch = [];
                const seen = new Set();
                const selector = 'main a[href*="/p/"], main a[href*="/reel/"], div[role="main"] a[href*="/p/"], div[role="main"] a[href*="/reel/"]';
                const anchors = document.querySelectorAll(selector);
                anchors.forEach(function(a) {
                    if (a.closest('aside, nav, header, footer, [role="dialog"]')) return;
                    const h = a.getAttribute('href') || '';
                    const userScoped = h.match(/^\/([A-Za-z0-9._]+)\/(p|reel)\/([A-Za-z0-9_-]+)/i);
                    if (userScoped && TARGET && userScoped[1].toLowerCase() !== TARGET) return;
                    const m = h.match(/\/(p|reel)\/([A-Za-z0-9_-]+)/);
                    if (!m) return;
                    // Only check single-card <article> or the link itself, never the whole profile <section>
                    const ownText = ((a.innerText || '') + ' ' + (a.getAttribute('aria-label') || '')).trim();
                    if (/\b(sponsored|reklam|реклама)\b/i.test(ownText)) return;
                    const singleArticle = a.closest('article');
                    if (singleArticle && singleArticle.querySelectorAll('a[href*="/p/"], a[href*="/reel/"]').length <= 2) {
                        const artText = singleArticle.innerText || '';
                        if (/\b(sponsored|reklam|реклама)\b/i.test(artText)) return;
                    }
                    const sc = m[2];
                    if (seen.has(sc)) return;
                    seen.add(sc);
                    const img = a.querySelector('img');
                    const src = img ? (img.currentSrc || img.src || '') : '';
                    const alt = img ? (img.alt || '') : '';
                    const isVid = h.indexOf('/reel/') !== -1 || a.querySelector('svg[aria-label*="Video"], svg[aria-label*="Reel"], svg[aria-label*="Clip"]') !== null;
                    const isCar = a.querySelector('svg[aria-label*="Carousel"]') !== null;
                    batch.push({
                        shortcode: sc,
                        mediaType: isCar ? 'carousel' : (isVid ? 'video' : 'image'),
                        displayUrl: src,
                        videoUrl: '',
                        caption: alt,
                        likes: 0,
                        comments: 0,
                        takenAt: 0
                    });
                });
                if (!window.__igDomDiagLogged && window.PaginatedPostsBridge) {
                    window.__igDomDiagLogged = true;
                    window.PaginatedPostsBridge.onDebugLog('dom_scan: path=' + path + ' anchors=' + anchors.length + ' accepted=' + batch.length);
                }
                if (batch.length > 0 && window.PaginatedPostsBridge) {
                    window.PaginatedPostsBridge.onPostBatch(JSON.stringify({ status: 'ok', items: batch }));
                }
                window.scrollTo(0, document.body.scrollHeight);
            } catch (_) {}
        })();
        """.trimIndent()
    }

    fun buildStoryNetworkHookJs(
        expectedUsername: String,
        expectedUserId: String,
        highlightId: String
    ): String {
        val safeUser = expectedUsername.replace("'", "").trim().trimStart('@').lowercase()
        val safeUid = expectedUserId.replace("'", "").trim()
        val isHighlight = highlightId.startsWith("highlight:")
        val hlNum = if (isHighlight) highlightId.removePrefix("highlight:").replace("'", "").trim() else ""
        return """
        (function() {
            if (window.__igStoryHookInstalled) return;
            window.__igStoryHookInstalled = true;
            const EXP_USER = '$safeUser';
            const EXP_UID = '$safeUid';
            const IS_HL = ${if (isHighlight) "true" else "false"};
            const HL_NUM = '$hlNum';

            function isAdItem(it) {
                if (!it || typeof it !== 'object') return true;
                return !!(it.ad_id || it.fb_ad_id || it.is_ad === true || it.is_sponsored === true || it.injected);
            }

            function matchesTargetReel(reelNode) {
                if (!reelNode || typeof reelNode !== 'object') return false;
                const rid = String(reelNode.id || reelNode.pk || '');
                if (IS_HL) {
                    if (HL_NUM && (rid === ('highlight:' + HL_NUM) || rid === HL_NUM || rid.indexOf(HL_NUM) !== -1)) return true;
                    if (reelNode.reel_type === 'highlight_reel' && (!HL_NUM || rid.indexOf(HL_NUM) !== -1)) return true;
                    return false;
                }
                // Active story mode: reject highlight reels and unrelated users
                if (rid.indexOf('highlight:') === 0 || reelNode.reel_type === 'highlight_reel') return false;
                const u = reelNode.user || reelNode.owner || null;
                const uname = (u && u.username) ? String(u.username).trim().toLowerCase() : '';
                const uid = String((u && (u.pk || u.id)) || rid || '');
                if (EXP_USER && uname) {
                    return uname === EXP_USER;
                }
                if (EXP_UID && uid) {
                    return uid === EXP_UID;
                }
                return false;
            }

            function itemMatchesTarget(it) {
                if (IS_HL) return true;
                const u = it.user || it.owner || null;
                const uname = (u && u.username) ? String(u.username).trim().toLowerCase() : '';
                const uid = String((u && (u.pk || u.id)) || '');
                if (EXP_USER && uname) return uname === EXP_USER;
                if (EXP_UID && uid) return uid === EXP_UID;
                return false;
            }

            function parsePayloads(raw) {
                const cleaned = String(raw || '').replace(/^\s*for\s*\(\s*;\s*;\s*\)\s*;\s*/, '').trim();
                if (!cleaned) return [];
                try { return [JSON.parse(cleaned)]; } catch (_) {}
                const out = [];
                cleaned.split(/\r?\n/).forEach(function(line) {
                    const l = line.trim();
                    if (l.length > 2 && l[0] === '{') {
                        try { out.push(JSON.parse(l)); } catch (_) {}
                    }
                });
                return out;
            }

            function extractItemsFromJsonText(text, endpoint) {
                if (!text || text.length < 40) return;
                if (endpoint && (endpoint.indexOf('feed/timeline') !== -1 || endpoint.indexOf('reels_tray') !== -1)) return;
                if (text.indexOf('video_versions') === -1 &&
                    text.indexOf('image_versions2') === -1 &&
                    text.indexOf('reels_media') === -1 &&
                    text.indexOf('display_url') === -1) return;
                try {
                    const payloads = parsePayloads(text);
                    if (!payloads.length) return;
                    const found = [];
                    const seen = new Set();
                    let skippedForeign = 0;

                    function pushItem(it) {
                        if (!it || typeof it !== 'object' || isAdItem(it)) return;
                        const pk = String(it.pk || it.id || '');
                        const vid = (Array.isArray(it.video_versions) && it.video_versions[0] && it.video_versions[0].url) ? it.video_versions[0].url
                            : (Array.isArray(it.video_resources) && it.video_resources[0] && it.video_resources[0].src) ? it.video_resources[0].src
                            : (it.video_url || '');
                        const img = (it.image_versions2 && Array.isArray(it.image_versions2.candidates) && it.image_versions2.candidates[0] && it.image_versions2.candidates[0].url) ? it.image_versions2.candidates[0].url
                            : (it.display_url || it.display_uri || '');
                        const isVid = !!vid || it.media_type === 2 || it.is_video === true;
                        const url = isVid && vid ? vid : img;
                        if (!url) return;
                        const key = pk || url;
                        if (seen.has(key)) return;
                        seen.add(key);
                        found.push({
                            id: pk || ('item_' + found.length),
                            type: isVid ? 'video' : 'image',
                            url: url,
                            takenAt: Number(it.taken_at || it.taken_at_timestamp || 0)
                        });
                    }

                    function walk(node) {
                        if (!node || typeof node !== 'object') return;
                        if (Array.isArray(node)) { node.forEach(walk); return; }
                        const conn = node.xdt_api__v1__feed__reels_media__connection;
                        if (conn && Array.isArray(conn.edges)) {
                            conn.edges.forEach(function(e) {
                                const n = e && e.node;
                                if (n && Array.isArray(n.items)) {
                                    if (matchesTargetReel(n)) {
                                        n.items.forEach(pushItem);
                                    } else {
                                        n.items.forEach(function(it) {
                                            if (it && typeof it === 'object' && itemMatchesTarget(it)) pushItem(it);
                                        });
                                    }
                                }
                            });
                        }
                        if (Array.isArray(node.items)) {
                            if (matchesTargetReel(node)) {
                                node.items.forEach(pushItem);
                            } else {
                                let anyMatched = false;
                                node.items.forEach(function(it) {
                                    if (it && typeof it === 'object' && itemMatchesTarget(it)) {
                                        anyMatched = true;
                                        pushItem(it);
                                    }
                                });
                                if (!anyMatched && node.items.length > 0) skippedForeign += node.items.length;
                            }
                        }
                        Object.keys(node).forEach(function(k) {
                            if (k === 'feed_items' || k === 'xdt_api__v1__feed__timeline__connection') return;
                            walk(node[k]);
                        });
                    }
                    payloads.forEach(function(p) { try { walk(p); } catch (_) {} });
                    if (found.length > 0 && window.StoryBridge) {
                        window.StoryBridge.onDebugLog('Intercepted ' + found.length + ' target item(s) (foreignSkip=' + skippedForeign + ') from ' + endpoint);
                        window.StoryBridge.onStoryPayload(JSON.stringify({ status: 'ok', source: 'network_json', items: found }));
                    } else if (skippedForeign > 0 && window.StoryBridge) {
                        window.StoryBridge.onDebugLog('Rejected ' + skippedForeign + ' unrelated story item(s) from ' + endpoint);
                    }
                } catch (_) {}
            }

            window.__igExtractStoryJson = extractItemsFromJsonText;

            const origFetch = window.fetch;
            if (origFetch) {
                window.fetch = function() {
                    const url = (arguments[0] && typeof arguments[0] === 'string') ? arguments[0] : (arguments[0] && arguments[0].url ? arguments[0].url : '');
                    return origFetch.apply(this, arguments).then(function(resp) {
                        try {
                            if (url.indexOf('reels_tray') === -1 && url.indexOf('feed/timeline') === -1 &&
                                (url.indexOf('graphql') !== -1 || url.indexOf('reels_media') !== -1 || url.indexOf('story') !== -1 || url.indexOf('stories') !== -1 || url.indexOf('highlight') !== -1)) {
                                resp.clone().text().then(function(t) { extractItemsFromJsonText(t, url.slice(0, 80)); }).catch(function(){});
                            }
                        } catch (_) {}
                        return resp;
                    });
                };
            }

            const origOpen = XMLHttpRequest.prototype.open;
            const origSend = XMLHttpRequest.prototype.send;
            XMLHttpRequest.prototype.open = function(method, url) {
                this.__igUrl = String(url || '');
                return origOpen.apply(this, arguments);
            };
            XMLHttpRequest.prototype.send = function() {
                this.addEventListener('load', function() {
                    try {
                        const u = this.__igUrl || '';
                        if (u.indexOf('reels_tray') === -1 && u.indexOf('feed/timeline') === -1 &&
                            (u.indexOf('graphql') !== -1 || u.indexOf('reels_media') !== -1 || u.indexOf('story') !== -1 || u.indexOf('stories') !== -1 || u.indexOf('highlight') !== -1)) {
                            extractItemsFromJsonText(this.responseText || '', u.slice(0, 80));
                        }
                    } catch (_) {}
                });
                return origSend.apply(this, arguments);
            };
        })();
        """.trimIndent()
    }

    fun buildStoryExtractJs(
        expectedUsername: String,
        expectedUserId: String,
        highlightId: String
    ): String {
        val safeUser = expectedUsername.replace("'", "").trim().trimStart('@').lowercase()
        val isHighlight = highlightId.startsWith("highlight:")
        val hlNum = if (isHighlight) highlightId.removePrefix("highlight:").replace("'", "").trim() else ""
        return """
        (function() {
            try {
                const EXP_USER = '$safeUser';
                const IS_HL = ${if (isHighlight) "true" else "false"};
                const HL_NUM = '$hlNum';
                const href = window.location.href || '';
                const path = (window.location.pathname || '').toLowerCase();
                if (href.indexOf('/accounts/login') !== -1) {
                    if (window.StoryBridge) window.StoryBridge.onStoryPayload(JSON.stringify({ status: 'login_wall', items: [] }));
                    return;
                }
                const bodyText = (document.body && document.body.innerText) ? document.body.innerText : '';
                if (/this account is private|bu hesab gizlidir|это закрытый аккаунт/i.test(bodyText)) {
                    if (window.StoryBridge) window.StoryBridge.onStoryPayload(JSON.stringify({ status: 'private', items: [] }));
                    return;
                }
                // Verify we are still on the target story/highlight URL; if redirected away -> no active story
                if (!IS_HL) {
                    if (path.indexOf('/stories/') !== 0 || (EXP_USER && path.indexOf('/stories/' + EXP_USER) !== 0)) {
                        if (window.StoryBridge) window.StoryBridge.onStoryPayload(JSON.stringify({ status: 'no_story', items: [] }));
                        return;
                    }
                } else if (HL_NUM && path.indexOf('/stories/highlights/' + HL_NUM) !== 0 && path.indexOf('/stories/') !== 0) {
                    return;
                }

                // Click "View story" / cookie consent buttons if Instagram shows an interstitial gate
                try {
                    const buttons = document.querySelectorAll('button, div[role="button"]');
                    for (let i = 0; i < buttons.length; i++) {
                        const txt = (buttons[i].innerText || '').trim().toLowerCase();
                        if (txt === 'view story' || txt === 'watch story' || txt === 'continue' ||
                            txt === 'allow all cookies' || txt === 'decline optional cookies' ||
                            txt.indexOf('view story') !== -1) {
                            buttons[i].click();
                            break;
                        }
                    }
                } catch (_) {}

                // 1. Scan embedded JSON scripts using the strict ownership-filtered extractor
                if (typeof window.__igExtractStoryJson === 'function') {
                    document.querySelectorAll('script[type="application/json"]').forEach(function(s) {
                        const txt = s.textContent || '';
                        if (txt.indexOf('reels_media') !== -1 || txt.indexOf('video_versions') !== -1 || txt.indexOf('image_versions2') !== -1) {
                            window.__igExtractStoryJson(txt, 'ssr_script');
                        }
                    });
                }

                // 2. Scan rendered <video> and story <img> elements ONLY while URL matches target story/highlight
                const seen = new Set();
                const domItems = [];
                document.querySelectorAll('video').forEach(function(v) {
                    const src = v.currentSrc || v.src || (v.querySelector('source') ? v.querySelector('source').src : '');
                    if (src && src.indexOf('http') === 0 && !seen.has(src)) {
                        seen.add(src);
                        domItems.push({ id: 'dom_v_' + domItems.length, type: 'video', url: src, takenAt: Math.floor(Date.now() / 1000) });
                    }
                });
                document.querySelectorAll('section img, main img').forEach(function(img) {
                    const src = img.currentSrc || img.src || '';
                    const rect = img.getBoundingClientRect();
                    if (!src || src.indexOf('http') !== 0) return;
                    if (src.indexOf('s150x150') !== -1 || src.indexOf('static.cdninstagram.com') !== -1) return;
                    if (rect.width < 180 || rect.height < 240) return;
                    if (!seen.has(src)) {
                        seen.add(src);
                        domItems.push({ id: 'dom_i_' + domItems.length, type: 'image', url: src, takenAt: Math.floor(Date.now() / 1000) });
                    }
                });
                if (domItems.length > 0 && window.StoryBridge) {
                    window.StoryBridge.onStoryPayload(JSON.stringify({ status: 'ok', source: 'dom_media', items: domItems }));
                }
            } catch (e) {
                if (window.StoryBridge) window.StoryBridge.onDebugLog('extract error: ' + String(e));
            }
        })();
        """.trimIndent()
    }

    fun buildExtractionJs(targetUsername: String): String {
        val safeTarget = targetUsername.replace("'", "").trim().trimStart('@').lowercase()
        return """
        (function() {
            try {
                const TARGET = '$safeTarget';
                const hrefNow = window.location.href || '';
                const pathNow = (window.location.pathname || '').toLowerCase();
                if (hrefNow.includes('/accounts/login')) {
                    if (window.AndroidBridge) {
                        window.AndroidBridge.onExtractionResult(JSON.stringify({ status: 'login_wall', items: [] }));
                    }
                    return;
                }
                if (TARGET && pathNow.indexOf('/' + TARGET) !== 0) {
                    if (window.AndroidBridge) {
                        window.AndroidBridge.onExtractionResult(JSON.stringify({ status: 'pending', items: [] }));
                    }
                    return;
                }
                const bodyText = (document.body && document.body.innerText) ? document.body.innerText : '';
                if (/this account is private/i.test(bodyText) || /bu hesab gizlidir/i.test(bodyText)) {
                    if (window.AndroidBridge) {
                        window.AndroidBridge.onExtractionResult(JSON.stringify({ status: 'private', items: [] }));
                    }
                    return;
                }
                if (/no posts yet|hələ paylaşım yoxdur|публикаций пока нет/i.test(bodyText)) {
                    if (window.AndroidBridge) {
                        window.AndroidBridge.onExtractionResult(JSON.stringify({ status: 'ok', items: [] }));
                    }
                    return;
                }
                const items = [];
                const seen = new Set();

                // 1. Parse embedded SSR Relay JSON scripts (polaris_ordered_timeline_connection)
                try {
                    const scripts = document.querySelectorAll('script[type="application/json"]');
                    function walkJson(node) {
                        if (!node || typeof node !== 'object') return;
                        if (Array.isArray(node)) { node.forEach(walkJson); return; }
                        if (node.ad || node.injected || node.ad_id) return;
                        const conn = node.polaris_ordered_timeline_connection || node.edge_owner_to_timeline_media;
                        if (conn && Array.isArray(conn.edges)) {
                            conn.edges.forEach(function(e) {
                                const n = e && e.node;
                                if (!n || n.ad_id || n.is_ad || n.injected || n.ad_action || String(n.product_type || '').toLowerCase() === 'ad') return;
                                const u = n.user || n.owner || null;
                                const ownerName = u && u.username ? String(u.username).trim().toLowerCase() : '';
                                if (ownerName && TARGET && ownerName !== TARGET) {
                                    const isCo = Array.isArray(n.coauthor_producers) && n.coauthor_producers.some(function(c) { return c && c.username && String(c.username).toLowerCase() === TARGET; });
                                    if (!isCo) return;
                                }
                                const sc = n.code || n.shortcode || '';
                                if (!sc || seen.has(sc)) return;
                                seen.add(sc);
                                const isVid = n.media_type === 2 || n.is_video === true || String(n.__typename || '').indexOf('Video') !== -1;
                                const cap = (n.caption && n.caption.text) ? n.caption.text : (n.accessibility_caption || '');
                                items.push({
                                    shortcode: sc,
                                    displayUrl: n.display_uri || n.display_url || '',
                                    caption: cap,
                                    isVideo: isVid
                                });
                            });
                        }
                        Object.keys(node).forEach(function(k) { walkJson(node[k]); });
                    }
                    scripts.forEach(function(s) {
                        const txt = s.textContent || '';
                        if (txt.indexOf('polaris_ordered_timeline_connection') !== -1 || txt.indexOf('edge_owner_to_timeline_media') !== -1) {
                            try { walkJson(JSON.parse(txt)); } catch (_) {}
                        }
                    });
                } catch (_) {}

                // 2. Also scan rendered DOM anchor links inside profile main container
                const links = document.querySelectorAll('main a[href*="/p/"], main a[href*="/reel/"], div[role="main"] a[href*="/p/"], div[role="main"] a[href*="/reel/"]');
                links.forEach(function(a) {
                    if (a.closest('aside, nav, header, footer, [role="dialog"]')) return;
                    const href = a.getAttribute('href') || '';
                    const userScoped = href.match(/^\/([A-Za-z0-9._]+)\/(p|reel)\/([A-Za-z0-9_-]+)/i);
                    if (userScoped && TARGET && userScoped[1].toLowerCase() !== TARGET) return;
                    const m = href.match(/\/(p|reel)\/([A-Za-z0-9_-]+)/);
                    if (!m) return;
                    const ownText = ((a.innerText || '') + ' ' + (a.getAttribute('aria-label') || '')).trim();
                    if (/\b(sponsored|reklam|реклама)\b/i.test(ownText)) return;
                    const singleArticle = a.closest('article');
                    if (singleArticle && singleArticle.querySelectorAll('a[href*="/p/"], a[href*="/reel/"]').length <= 2) {
                        const artText = singleArticle.innerText || '';
                        if (/\b(sponsored|reklam|реклама)\b/i.test(artText)) return;
                    }
                    const sc = m[2];
                    if (seen.has(sc)) return;
                    seen.add(sc);
                    const img = a.querySelector('img');
                    let src = '';
                    if (img) {
                        src = img.currentSrc || img.src || img.getAttribute('src') || '';
                        if (!src && img.srcset) {
                            const parts = img.srcset.split(',');
                            if (parts.length > 0) {
                                src = parts[parts.length - 1].trim().split(' ')[0];
                            }
                        }
                    }
                    const alt = img ? (img.alt || '') : '';
                    const isVideo = href.includes('/reel/') ||
                        a.querySelector('svg[aria-label*="Video"], svg[aria-label*="Reel"], svg[aria-label*="Clip"]') !== null;
                    items.push({
                        shortcode: sc,
                        displayUrl: src,
                        caption: alt,
                        isVideo: isVideo
                    });
                });
                const status = items.length > 0 ? 'ok' : 'pending';
                if (window.AndroidBridge) {
                    window.AndroidBridge.onExtractionResult(JSON.stringify({ status: status, items: items }));
                }
            } catch (e) {
                if (window.AndroidBridge) {
                    window.AndroidBridge.onExtractionResult(JSON.stringify({ status: 'error', error: String(e), items: [] }));
                }
            }
        })();
        """.trimIndent()
    }

    val COMMENTS_NETWORK_HOOK_JS = """
        (function() {
            if (window.__igCommentsHookInstalled) return;
            window.__igCommentsHookInstalled = true;

            function pushNode(out, seen, node, fallbackParentId) {
                if (!node || typeof node !== 'object') return;
                const id = String(node.pk || node.id || '');
                const txt = typeof node.text === 'string' ? node.text : '';
                const user = node.user || node.owner || null;
                const uname = user && user.username ? String(user.username) : '';
                if (!id || (!txt && !uname)) return;
                if (!seen.has(id)) {
                    seen.add(id);
                    const parentId = node.parent_comment_id
                        ? String(node.parent_comment_id)
                        : (fallbackParentId || '');
                    const likes = Number(
                        node.comment_like_count !== undefined
                            ? node.comment_like_count
                            : (node.edge_liked_by && node.edge_liked_by.count !== undefined ? node.edge_liked_by.count : 0)
                    ) || 0;
                    const replyCnt = Number(
                        node.child_comment_count !== undefined
                            ? node.child_comment_count
                            : (node.edge_threaded_comments && node.edge_threaded_comments.count !== undefined ? node.edge_threaded_comments.count : 0)
                    ) || 0;
                    const created = Number(node.created_at_utc || node.created_at || 0) || 0;
                    let gifId = node.gif_media_id ? String(node.gif_media_id) : '';
                    let mediaUrl = '';
                    let previewUrl = '';
                    let mediaType = '';
                    let mediaTitle = '';
                    let mediaW = 0;
                    let mediaH = 0;
                    const giphy = node.giphy_media_info || node.giphy_media || null;
                    if (giphy && typeof giphy === 'object') {
                        mediaType = 'gif';
                        if (!gifId && giphy.id) gifId = String(giphy.id);
                        mediaTitle = String(giphy.title || giphy.username || '');
                        const imgs = giphy.images || {};
                        const keys = ['fixed_height', 'fixed_width', 'downsized_medium', 'downsized', 'original', 'preview_gif'];
                        for (let i = 0; i < keys.length; i++) {
                            const v = imgs[keys[i]];
                            if (v && (v.url || v.webp)) {
                                mediaUrl = String(v.url || v.webp);
                                mediaW = Number(v.width || 0) || 0;
                                mediaH = Number(v.height || 0) || 0;
                                break;
                            }
                        }
                        const stillKeys = ['fixed_height_still', 'fixed_width_still', 'original_still', '480w_still'];
                        for (let i = 0; i < stillKeys.length; i++) {
                            const v = imgs[stillKeys[i]];
                            if (v && v.url) { previewUrl = String(v.url); break; }
                        }
                        if (!mediaUrl && (giphy.url || giphy.gif_url)) {
                            mediaUrl = String(giphy.url || giphy.gif_url);
                        }
                    }
                    if (gifId && !mediaUrl) {
                        mediaType = 'gif';
                        mediaUrl = 'https://media.giphy.com/media/' + gifId + '/giphy.gif';
                    }
                    if (gifId && !previewUrl) {
                        previewUrl = 'https://media.giphy.com/media/' + gifId + '/200_s.gif';
                    }
                    out.push({
                        id: id,
                        parentCommentId: parentId,
                        authorUsername: uname,
                        authorId: user ? String(user.pk || user.id || '') : '',
                        authorFullName: user && user.full_name ? String(user.full_name) : '',
                        authorAvatarUrl: user && user.profile_pic_url ? String(user.profile_pic_url) : '',
                        isVerified: !!(user && user.is_verified),
                        text: txt,
                        likeCount: likes,
                        replyCount: replyCnt,
                        createdAt: created,
                        hasGifOrMedia: !!(mediaUrl || node.giphy_media_info || node.gif_media_id),
                        gifId: gifId,
                        mediaAttachmentType: mediaType,
                        mediaAttachmentUrl: mediaUrl,
                        mediaPreviewUrl: previewUrl || mediaUrl,
                        mediaWidth: mediaW,
                        mediaHeight: mediaH,
                        mediaTitle: mediaTitle
                    });
                }
                // Extract inline preview_child_comments / child_comments / edge_threaded_comments
                const previewChildren = node.preview_child_comments || node.child_comments;
                if (Array.isArray(previewChildren)) {
                    previewChildren.forEach(function(ch) { pushNode(out, seen, ch, id); });
                }
                if (node.edge_threaded_comments && Array.isArray(node.edge_threaded_comments.edges)) {
                    node.edge_threaded_comments.edges.forEach(function(e) {
                        if (e && e.node) pushNode(out, seen, e.node, id);
                    });
                }
            }

            function parseCommentsJson(text, urlHint) {
                if (!text || text.length < 30) return;
                const cleaned = String(text).replace(/^\s*for\s*\(\s*;\s*;\s*\)\s*;\s*/, '').trim();
                if (cleaned.indexOf('comment_like_count') === -1 &&
                    cleaned.indexOf('child_comment_count') === -1 &&
                    cleaned.indexOf('child_comments') === -1 &&
                    cleaned.indexOf('edge_media_to_parent_comment') === -1 &&
                    cleaned.indexOf('edge_media_preview_comment') === -1 &&
                    cleaned.indexOf('edge_threaded_comments') === -1 &&
                    cleaned.indexOf('xdt_shortcode_media') === -1 &&
                    cleaned.indexOf('comments__connection') === -1) return;
                try {
                    const root = JSON.parse(cleaned);
                    const out = [];
                    const seen = new Set();
                    let urlParent = '';
                    const pm = String(urlHint || '').match(/comments\/(\d+)\/child_comments/);
                    if (pm) urlParent = pm[1];

                    function walk(n, inheritedParent) {
                        if (!n || typeof n !== 'object') return;
                        if (Array.isArray(n)) { n.forEach(function(x) { walk(x, inheritedParent); }); return; }

                        if (Array.isArray(n.comments)) {
                            n.comments.forEach(function(c) { pushNode(out, seen, c, inheritedParent); });
                        }
                        if (Array.isArray(n.child_comments)) {
                            const p = n.parent_comment && (n.parent_comment.pk || n.parent_comment.id)
                                ? String(n.parent_comment.pk || n.parent_comment.id)
                                : (n.pk || n.id ? String(n.pk || n.id) : (urlParent || inheritedParent));
                            n.child_comments.forEach(function(c) { pushNode(out, seen, c, p); });
                        }
                        const connKeys = [
                            'xdt_api__v1__media__media_id__comments__connection',
                            'xdt_api__v1__media__media_id__comments__parent_comment_id__child_comments__connection',
                            'edge_media_to_parent_comment',
                            'edge_media_to_comment',
                            'edge_media_preview_comment'
                        ];
                        connKeys.forEach(function(k) {
                            const c = n[k];
                            if (c && Array.isArray(c.edges)) {
                                c.edges.forEach(function(e) {
                                    if (e && e.node) pushNode(out, seen, e.node, inheritedParent);
                                });
                            }
                        });
                        Object.keys(n).forEach(function(k) { walk(n[k], inheritedParent); });
                    }
                    walk(root, urlParent);
                    if (out.length > 0 && window.CommentsBridge) {
                        window.__igCommentsFoundCount = (window.__igCommentsFoundCount || 0) + out.length;
                        if (window.CommentsBridge.onDiagnostic) {
                            window.CommentsBridge.onDiagnostic('hook_captured ' + out.length + ' from ' + String(urlHint || '').slice(0, 80));
                        }
                        window.CommentsBridge.onCommentBatch(JSON.stringify({ status: 'ok', items: out }));
                    }
                } catch (_) {}
            }

            const origFetch = window.fetch;
            if (origFetch) {
                window.fetch = function() {
                    const url = (arguments[0] && typeof arguments[0] === 'string') ? arguments[0] : (arguments[0] && arguments[0].url ? arguments[0].url : '');
                    return origFetch.apply(this, arguments).then(function(resp) {
                        try {
                            if (url.indexOf('graphql') !== -1 || url.indexOf('comments') !== -1 || url.indexOf('/api/v1/media/') !== -1) {
                                resp.clone().text().then(function(t) { parseCommentsJson(t, url); }).catch(function(){});
                            }
                        } catch (_) {}
                        return resp;
                    });
                };
            }

            const origOpen = XMLHttpRequest.prototype.open;
            const origSend = XMLHttpRequest.prototype.send;
            XMLHttpRequest.prototype.open = function(method, url) {
                this.__igUrl = String(url || '');
                return origOpen.apply(this, arguments);
            };
            XMLHttpRequest.prototype.send = function() {
                this.addEventListener('load', function() {
                    try {
                        const u = this.__igUrl || '';
                        if (u.indexOf('graphql') !== -1 || u.indexOf('comments') !== -1 || u.indexOf('/api/v1/media/') !== -1) {
                            parseCommentsJson(this.responseText || '', u);
                        }
                    } catch (_) {}
                });
                return origSend.apply(this, arguments);
            };
        })();
    """.trimIndent()

    val COMMENTS_SCROLL_AND_EXPAND_JS = """
        (function() {
            try {
                window.__igExpandTick = (window.__igExpandTick || 0) + 1;
                const href = window.location.href || '';
                if (href.indexOf('/accounts/login') !== -1) {
                    if (window.CommentsBridge) window.CommentsBridge.onCommentBatch(JSON.stringify({ status: 'login_wall', items: [] }));
                    return;
                }

                // Auto-dismiss cookie consent & guest login popups
                try {
                    const dismissBtns = document.querySelectorAll('button, div[role="button"]');
                    for (let i = 0; i < dismissBtns.length; i++) {
                        const b = dismissBtns[i];
                        if (b.__igDismissed) continue;
                        const txt = ((b.innerText || '') + ' ' + (b.getAttribute('aria-label') || '')).trim().toLowerCase();
                        const inDialog = !!b.closest('div[role="dialog"]');
                        if (txt === 'allow all cookies' || txt === 'only allow essential cookies' ||
                            txt === 'decline optional cookies' || txt === 'accept all' ||
                            (inDialog && (txt === 'not now' || txt === 'close' || txt === 'bağla' || txt === 'indi yox'))) {
                            b.__igDismissed = true;
                            b.click();
                            if (window.CommentsBridge && window.CommentsBridge.onDiagnostic) {
                                window.CommentsBridge.onDiagnostic('dismissed_modal: ' + txt.slice(0, 40));
                            }
                        }
                    }
                } catch (_) {}

                // Parse embedded SSR JSON scripts once
                if (!window.__igCommentsSsrScanned) {
                    window.__igCommentsSsrScanned = true;
                    document.querySelectorAll('script[type="application/json"]').forEach(function(s) {
                        const txt = s.textContent || '';
                        if (txt.indexOf('comments__connection') !== -1 ||
                            txt.indexOf('edge_media_to_parent_comment') !== -1 ||
                            txt.indexOf('edge_media_to_comment') !== -1 ||
                            txt.indexOf('edge_media_preview_comment') !== -1 ||
                            txt.indexOf('preview_comments') !== -1 ||
                            txt.indexOf('xdt_shortcode_media') !== -1 ||
                            txt.indexOf('shortcode_media') !== -1 ||
                            txt.indexOf('comment_like_count') !== -1) {
                            try {
                                const root = JSON.parse(txt);
                                const out = [];
                                const seen = new Set();
                                function addNode(node, parentId) {
                                    if (!node || typeof node !== 'object') return;
                                    const id = String(node.pk || node.id || '');
                                    const t = typeof node.text === 'string' ? node.text : '';
                                    const u = node.user || node.owner || null;
                                    const un = u && u.username ? String(u.username) : '';
                                    if (!id || (!t && !un) || seen.has(id)) return;
                                    seen.add(id);
                                    let gifId = node.gif_media_id ? String(node.gif_media_id) : '';
                                    let mediaUrl = '';
                                    let previewUrl = '';
                                    let mediaType = '';
                                    let mediaTitle = '';
                                    let mediaW = 0;
                                    let mediaH = 0;
                                    const giphy = node.giphy_media_info || node.giphy_media || null;
                                    if (giphy && typeof giphy === 'object') {
                                        mediaType = 'gif';
                                        if (!gifId && giphy.id) gifId = String(giphy.id);
                                        mediaTitle = String(giphy.title || giphy.username || '');
                                        const imgs = giphy.images || {};
                                        ['fixed_height', 'fixed_width', 'downsized_medium', 'downsized', 'original', 'preview_gif'].some(function(k) {
                                            const v = imgs[k];
                                            if (v && (v.url || v.webp)) {
                                                mediaUrl = String(v.url || v.webp);
                                                mediaW = Number(v.width || 0) || 0;
                                                mediaH = Number(v.height || 0) || 0;
                                                return true;
                                            }
                                            return false;
                                        });
                                        ['fixed_height_still', 'fixed_width_still', 'original_still'].some(function(k) {
                                            const v = imgs[k];
                                            if (v && v.url) { previewUrl = String(v.url); return true; }
                                            return false;
                                        });
                                    }
                                    if (gifId && !mediaUrl) {
                                        mediaType = 'gif';
                                        mediaUrl = 'https://media.giphy.com/media/' + gifId + '/giphy.gif';
                                    }
                                    if (gifId && !previewUrl) {
                                        previewUrl = 'https://media.giphy.com/media/' + gifId + '/200_s.gif';
                                    }
                                    out.push({
                                        id: id,
                                        parentCommentId: node.parent_comment_id ? String(node.parent_comment_id) : (parentId || ''),
                                        authorUsername: un,
                                        authorId: u ? String(u.pk || u.id || '') : '',
                                        authorFullName: u && u.full_name ? String(u.full_name) : '',
                                        authorAvatarUrl: u && u.profile_pic_url ? String(u.profile_pic_url) : '',
                                        isVerified: !!(u && u.is_verified),
                                        text: t,
                                        likeCount: Number(node.comment_like_count || (node.edge_liked_by && node.edge_liked_by.count) || 0) || 0,
                                        replyCount: Number(node.child_comment_count || (node.edge_threaded_comments && node.edge_threaded_comments.count) || 0) || 0,
                                        createdAt: Number(node.created_at_utc || node.created_at || 0) || 0,
                                        hasGifOrMedia: !!(mediaUrl || node.giphy_media_info || node.gif_media_id),
                                        gifId: gifId,
                                        mediaAttachmentType: mediaType,
                                        mediaAttachmentUrl: mediaUrl,
                                        mediaPreviewUrl: previewUrl || mediaUrl,
                                        mediaWidth: mediaW,
                                        mediaHeight: mediaH,
                                        mediaTitle: mediaTitle
                                    });
                                    (node.preview_child_comments || node.child_comments || []).forEach(function(ch) { addNode(ch, id); });
                                    if (node.edge_threaded_comments && Array.isArray(node.edge_threaded_comments.edges)) {
                                        node.edge_threaded_comments.edges.forEach(function(e) { if (e && e.node) addNode(e.node, id); });
                                    }
                                }
                                function walk(n) {
                                    if (!n || typeof n !== 'object') return;
                                    if (Array.isArray(n)) { n.forEach(walk); return; }
                                    ['xdt_api__v1__media__media_id__comments__connection', 'edge_media_to_parent_comment', 'edge_media_to_comment', 'edge_media_preview_comment'].forEach(function(k) {
                                        if (n[k] && Array.isArray(n[k].edges)) {
                                            n[k].edges.forEach(function(e) { if (e && e.node) addNode(e.node, ''); });
                                        }
                                    });
                                    ['comments', 'preview_comments'].forEach(function(k) {
                                        if (Array.isArray(n[k])) {
                                            n[k].forEach(function(c) { addNode(c, ''); });
                                        }
                                    });
                                    Object.keys(n).forEach(function(k) {
                                        if (k.toLowerCase().indexOf('comment') !== -1 && n[k] && typeof n[k] === 'object' && Array.isArray(n[k].edges)) {
                                            n[k].edges.forEach(function(e) { if (e && e.node) addNode(e.node, ''); });
                                        }
                                        walk(n[k]);
                                    });
                                }
                                walk(root);
                                if (out.length > 0 && window.CommentsBridge) {
                                    window.__igCommentsFoundCount = (window.__igCommentsFoundCount || 0) + out.length;
                                    if (window.CommentsBridge.onDiagnostic) {
                                        window.CommentsBridge.onDiagnostic('ssr_captured ' + out.length);
                                    }
                                    window.CommentsBridge.onCommentBatch(JSON.stringify({ status: 'ok', items: out }));
                                }
                            } catch (_) {}
                        }
                    });
                }

                // Click "Load more comments" or "View replies" buttons (up to 4 clicks per tick)
                let clicks = 0;
                const btns = document.querySelectorAll('button, div[role="button"], span[role="button"]');
                for (let i = 0; i < btns.length && clicks < 4; i++) {
                    const b = btns[i];
                    if (b.__igClicked) continue;
                    const label = ((b.innerText || '') + ' ' + (b.getAttribute('aria-label') || '')).trim().toLowerCase();
                    if (label.indexOf('view replies') !== -1 ||
                        (label.indexOf('view all') !== -1 && label.indexOf('repl') !== -1) ||
                        label.indexOf('load more comments') !== -1 ||
                        label.indexOf('view all comments') !== -1 ||
                        label.indexOf('cavabları göstər') !== -1 ||
                        label.indexOf('daha çox şərh') !== -1) {
                        b.__igClicked = true;
                        b.click();
                        clicks++;
                    }
                }

                // DOM fallback comment extractor if network/SSR hooks yielded nothing by tick 2+
                if ((window.__igCommentsFoundCount || 0) === 0 && window.__igExpandTick >= 2) {
                    const domItems = [];
                    const domSeen = new Set();
                    const reserved = new Set(['p', 'reel', 'reels', 'explore', 'accounts', 'direct', 'stories', 'tv', 'about', 'legal']);
                    const candidates = Array.from(document.querySelectorAll('article ul li, main ul li, div[role="presentation"] ul li, div[role="main"] ul li'));
                    // Modern Instagram desktop web also renders comments as div blocks containing a <time datetime> + profile link
                    document.querySelectorAll('article time[datetime], main time[datetime]').forEach(function(tEl) {
                        const container = tEl.closest('li') || (tEl.parentElement && tEl.parentElement.parentElement && tEl.parentElement.parentElement.parentElement);
                        if (container && candidates.indexOf(container) === -1 && container.tagName !== 'ARTICLE' && container.tagName !== 'MAIN') {
                            candidates.push(container);
                        }
                    });
                    candidates.forEach(function(li) {
                        try {
                            const timeEl = li.querySelector('time[datetime]');
                            const links = li.querySelectorAll('a[href^="/"]');
                            let author = '';
                            for (let j = 0; j < links.length; j++) {
                                const m = (links[j].getAttribute('href') || '').match(/^\/([A-Za-z0-9._]{2,32})\/?$/);
                                if (m && !reserved.has(m[1].toLowerCase())) {
                                    author = m[1];
                                    break;
                                }
                            }
                            if (!author) return;
                            const spans = Array.from(li.querySelectorAll('span[dir="auto"], span'));
                            let bestText = '';
                            for (let k = 0; k < spans.length; k++) {
                                const s = spans[k];
                                if (s.closest('a') || s.closest('button')) continue;
                                const t = (s.innerText || '').trim();
                                if (t.length > bestText.length && t.toLowerCase() !== author.toLowerCase() && !/^\d+[smhdw]$/.test(t) && !/^reply$/i.test(t) && !/^\d+\s+likes?$/i.test(t) && !/^see translation$/i.test(t)) {
                                    bestText = t;
                                }
                            }
                            const allImgs = Array.from(li.querySelectorAll('img[src]'));
                            let avatarUrl = '';
                            let mediaUrl = '';
                            let mediaType = '';
                            let mediaAlt = '';
                            for (let m = 0; m < allImgs.length; m++) {
                                const src = (allImgs[m].getAttribute('src') || '').trim();
                                if (!src || src.indexOf('http') !== 0) continue;
                                const lowSrc = src.toLowerCase();
                                const alt = (allImgs[m].getAttribute('alt') || '').trim();
                                const isGifHost = lowSrc.indexOf('giphy.com') !== -1 || lowSrc.indexOf('tenor.com') !== -1 || lowSrc.indexOf('fbsbx.com') !== -1 || lowSrc.indexOf('.gif') !== -1;
                                const isAvatarAlt = alt.toLowerCase().indexOf('profile picture') !== -1 || allImgs[m].closest('a[href="/' + author + '/"]');
                                if (isGifHost) {
                                    if (!mediaUrl) {
                                        mediaUrl = src;
                                        mediaType = lowSrc.indexOf('fbsbx.com') !== -1 ? 'sticker' : 'gif';
                                        mediaAlt = alt;
                                    }
                                } else if (!avatarUrl && (isAvatarAlt || m === 0)) {
                                    avatarUrl = src;
                                } else if (!mediaUrl && m > 0 && !isAvatarAlt) {
                                    const rect = allImgs[m].getBoundingClientRect ? allImgs[m].getBoundingClientRect() : null;
                                    if (!rect || rect.width >= 64) {
                                        mediaUrl = src;
                                        mediaType = 'image';
                                        mediaAlt = alt;
                                    }
                                }
                            }
                            if (!bestText && !mediaUrl) return;
                            const dtStr = timeEl ? (timeEl.getAttribute('datetime') || '') : '';
                            const ts = dtStr ? Math.floor(Date.parse(dtStr) / 1000) || 0 : 0;
                            const sig = author.toLowerCase() + '|' + (bestText || mediaUrl).slice(0, 64) + '|' + ts;
                            if (domSeen.has(sig)) return;
                            domSeen.add(sig);
                            let h = 2166136261;
                            for (let c = 0; c < sig.length; c++) {
                                h ^= sig.charCodeAt(c);
                                h = Math.imul(h, 16777619);
                            }
                            const synId = 'dom_' + (h >>> 0).toString(16);
                            domItems.push({
                                id: synId,
                                parentCommentId: '',
                                authorUsername: author,
                                authorId: '',
                                authorFullName: '',
                                authorAvatarUrl: avatarUrl,
                                isVerified: false,
                                text: bestText,
                                likeCount: 0,
                                replyCount: 0,
                                createdAt: ts,
                                hasGifOrMedia: !!mediaUrl,
                                gifId: '',
                                mediaAttachmentType: mediaType,
                                mediaAttachmentUrl: mediaUrl,
                                mediaPreviewUrl: mediaUrl,
                                mediaWidth: 0,
                                mediaHeight: 0,
                                mediaTitle: mediaAlt
                            });
                        } catch (_) {}
                    });
                    if (domItems.length > 0 && window.CommentsBridge) {
                        window.__igCommentsFoundCount = (window.__igCommentsFoundCount || 0) + domItems.length;
                        if (window.CommentsBridge.onDiagnostic) {
                            window.CommentsBridge.onDiagnostic('dom_fallback_captured ' + domItems.length);
                        }
                        window.CommentsBridge.onCommentBatch(JSON.stringify({ status: 'ok', items: domItems }));
                    }
                }

                // Scroll any scrollable comment containers + main window
                document.querySelectorAll('ul, div').forEach(function(el) {
                    if (el.scrollHeight > el.clientHeight + 60 && el.clientHeight > 180) {
                        el.scrollTop = el.scrollHeight;
                    }
                });
                window.scrollTo(0, document.body.scrollHeight);
            } catch (_) {}
        })();
    """.trimIndent()

    fun buildRepostsNetworkHookJs(): String {
        return """
            (function() {
                if (window.__igRepostHookInstalled) return;
                window.__igRepostHookInstalled = true;
                function extractRepostsFromPayload(text) {
                    if (!text || text.indexOf('{') === -1) return;
                    try {
                        var root = JSON.parse(text);
                        var out = [];
                        var seen = {};
                        function pushMedia(m, tsOverride) {
                            if (!m || typeof m !== 'object') return;
                            var sc = m.code || m.shortcode || '';
                            if (!sc || typeof sc !== 'string' || seen[sc]) return;
                            seen[sc] = true;
                            var owner = m.user || m.owner || {};
                            var isVid = !!(m.is_video || m.media_type === 2 || (Array.isArray(m.video_versions) && m.video_versions.length > 0));
                            var isCar = !!(m.media_type === 8 || (Array.isArray(m.carousel_media) && m.carousel_media.length > 0));
                            var thumb = m.display_url || m.thumbnail_src || '';
                            if (!thumb && m.image_versions2 && Array.isArray(m.image_versions2.candidates) && m.image_versions2.candidates.length > 0) {
                                thumb = m.image_versions2.candidates[0].url || '';
                            }
                            var vidUrl = m.video_url || '';
                            if (!vidUrl && Array.isArray(m.video_versions) && m.video_versions.length > 0) {
                                vidUrl = m.video_versions[0].url || '';
                            }
                            var cap = '';
                            if (m.caption && typeof m.caption === 'object' && m.caption.text) cap = String(m.caption.text);
                            else if (typeof m.caption === 'string') cap = m.caption;
                            else if (m.edge_media_to_caption && Array.isArray(m.edge_media_to_caption.edges) && m.edge_media_to_caption.edges[0]) {
                                cap = String(m.edge_media_to_caption.edges[0].node.text || '');
                            }
                            var likeCnt = Number(
                                m.like_count ||
                                (m.edge_media_preview_like && m.edge_media_preview_like.count) ||
                                (m.edge_liked_by && m.edge_liked_by.count) || 0
                            ) || 0;
                            var commentCnt = Number(
                                m.comment_count ||
                                (m.edge_media_to_comment && m.edge_media_to_comment.count) ||
                                (m.edge_media_to_parent_comment && m.edge_media_to_parent_comment.count) || 0
                            ) || 0;
                            var ts = Number(tsOverride || m.reposted_at || m.taken_at || m.taken_at_timestamp || 0) || 0;
                            out.push({
                                shortcode: sc,
                                mediaId: String(m.pk || m.id || ''),
                                authorUsername: String(owner.username || ''),
                                authorFullName: String(owner.full_name || ''),
                                authorAvatarUrl: String(owner.profile_pic_url || ''),
                                mediaType: isVid ? 'video' : (isCar ? 'carousel' : 'image'),
                                caption: cap,
                                thumbnailUrl: thumb,
                                videoUrl: vidUrl,
                                likeCount: likeCnt,
                                commentCount: commentCnt,
                                repostedAt: ts
                            });
                        }
                        var hasNextPage = false;
                        function walk(n, depth) {
                            if (!n || typeof n !== 'object' || depth > 14) return;
                            if (Array.isArray(n)) {
                                for (var i = 0; i < n.length; i++) walk(n[i], depth + 1);
                                return;
                            }
                            var keys = Object.keys(n);
                            for (var k = 0; k < keys.length; k++) {
                                var key = keys[k];
                                var low = key.toLowerCase();
                                var val = n[key];
                                if (low.indexOf('repost') !== -1 && val && typeof val === 'object') {
                                    if (val.page_info && val.page_info.has_next_page === true) {
                                        hasNextPage = true;
                                    }
                                    if (val.more_available === true) {
                                        hasNextPage = true;
                                    }
                                    if (Array.isArray(val.edges)) {
                                        val.edges.forEach(function(e) {
                                            if (e && e.node) {
                                                var node = e.node;
                                                pushMedia(node.media || node.reposted_media || node, node.created_at || node.reposted_at || 0);
                                            }
                                        });
                                    } else if (Array.isArray(val.items)) {
                                        val.items.forEach(function(it) {
                                            pushMedia(it.media || it.reposted_media || it, it.created_at || it.reposted_at || 0);
                                        });
                                    } else if (val.media || val.code || val.shortcode) {
                                        pushMedia(val.media || val, val.created_at || val.reposted_at || 0);
                                    }
                                }
                                walk(val, depth + 1);
                            }
                        }
                        walk(root, 0);
                        if (out.length > 0 && window.RepostsBridge) {
                            window.RepostsBridge.onRepostBatch(JSON.stringify({ status: 'ok', authoritative: !hasNextPage, hasNextPage: hasNextPage, items: out }));
                        }
                    } catch (_) {}
                }
                var origFetch = window.fetch;
                if (origFetch) {
                    window.fetch = function() {
                        return origFetch.apply(this, arguments).then(function(resp) {
                            try {
                                var url = String((arguments[0] && arguments[0].url) || arguments[0] || '');
                                if (url.indexOf('graphql') !== -1 || url.indexOf('repost') !== -1) {
                                    resp.clone().text().then(extractRepostsFromPayload).catch(function(){});
                                }
                            } catch (_) {}
                            return resp;
                        });
                    };
                }
                var origSend = XMLHttpRequest.prototype.send;
                XMLHttpRequest.prototype.send = function() {
                    this.addEventListener('load', function() {
                        try {
                            var url = String(this.responseURL || '');
                            if (url.indexOf('graphql') !== -1 || url.indexOf('repost') !== -1) {
                                extractRepostsFromPayload(this.responseText || '');
                            }
                        } catch (_) {}
                    });
                    return origSend.apply(this, arguments);
                };
            })();
        """.trimIndent()
    }

    fun buildRepostsDomExtractJs(username: String): String {
        return """
            (function() {
                try {
                    if (!window.RepostsBridge) return;
                    var path = String(window.location.pathname || '').toLowerCase();
                    if (path.indexOf('/accounts/login') !== -1) {
                        window.RepostsBridge.onRepostBatch(JSON.stringify({ status: 'login_wall' }));
                        return;
                    }
                    var bodyText = (document.body && document.body.innerText || '').toLowerCase();
                    if (bodyText.indexOf('this account is private') !== -1 ||
                        bodyText.indexOf('bu hesab gizlidir') !== -1 ||
                        bodyText.indexOf('это закрытый аккаунт') !== -1) {
                        window.RepostsBridge.onRepostBatch(JSON.stringify({ status: 'private' }));
                        return;
                    }

                    // Parse embedded JSON scripts for reposts connections
                    var out = [];
                    var seen = {};
                    function pushMedia(m, tsOverride) {
                        if (!m || typeof m !== 'object') return;
                        var sc = m.code || m.shortcode || '';
                        if (!sc || typeof sc !== 'string' || seen[sc]) return;
                        seen[sc] = true;
                        var owner = m.user || m.owner || {};
                        var isVid = !!(m.is_video || m.media_type === 2 || (Array.isArray(m.video_versions) && m.video_versions.length > 0));
                        var isCar = !!(m.media_type === 8 || (Array.isArray(m.carousel_media) && m.carousel_media.length > 0));
                        var thumb = m.display_url || m.thumbnail_src || '';
                        if (!thumb && m.image_versions2 && Array.isArray(m.image_versions2.candidates) && m.image_versions2.candidates[0]) {
                            thumb = m.image_versions2.candidates[0].url || '';
                        }
                        var vidUrl = m.video_url || '';
                        if (!vidUrl && Array.isArray(m.video_versions) && m.video_versions[0]) {
                            vidUrl = m.video_versions[0].url || '';
                        }
                        var cap = '';
                        if (m.caption && typeof m.caption === 'object' && m.caption.text) cap = String(m.caption.text);
                        else if (typeof m.caption === 'string') cap = m.caption;
                        var likeCnt = Number(
                            m.like_count ||
                            (m.edge_media_preview_like && m.edge_media_preview_like.count) ||
                            (m.edge_liked_by && m.edge_liked_by.count) || 0
                        ) || 0;
                        var commentCnt = Number(
                            m.comment_count ||
                            (m.edge_media_to_comment && m.edge_media_to_comment.count) ||
                            (m.edge_media_to_parent_comment && m.edge_media_to_parent_comment.count) || 0
                        ) || 0;
                        out.push({
                            shortcode: sc,
                            mediaId: String(m.pk || m.id || ''),
                            authorUsername: String(owner.username || ''),
                            authorFullName: String(owner.full_name || ''),
                            authorAvatarUrl: String(owner.profile_pic_url || ''),
                            mediaType: isVid ? 'video' : (isCar ? 'carousel' : 'image'),
                            caption: cap,
                            thumbnailUrl: thumb,
                            videoUrl: vidUrl,
                            likeCount: likeCnt,
                            commentCount: commentCnt,
                            repostedAt: Number(tsOverride || m.reposted_at || m.taken_at || 0) || 0
                        });
                    }
                    var hasNextPage = false;
                    document.querySelectorAll('script[type="application/json"]').forEach(function(scEl) {
                        var txt = scEl.textContent || '';
                        if (txt.toLowerCase().indexOf('repost') === -1) return;
                        try {
                            var obj = JSON.parse(txt);
                            (function walk(n, d) {
                                if (!n || typeof n !== 'object' || d > 12) return;
                                if (Array.isArray(n)) { n.forEach(function(x){ walk(x, d+1); }); return; }
                                Object.keys(n).forEach(function(k) {
                                    var v = n[k];
                                    if (k.toLowerCase().indexOf('repost') !== -1 && v && typeof v === 'object') {
                                        if (v.page_info && v.page_info.has_next_page === true) hasNextPage = true;
                                        if (v.more_available === true) hasNextPage = true;
                                        if (Array.isArray(v.edges)) v.edges.forEach(function(e){ if (e && e.node) pushMedia(e.node.media || e.node, e.node.created_at || 0); });
                                        if (Array.isArray(v.items)) v.items.forEach(function(it){ pushMedia(it.media || it, it.created_at || 0); });
                                    }
                                    walk(v, d+1);
                                });
                            })(obj, 0);
                        } catch (_) {}
                    });

                    // DOM anchor fallback ONLY when we are confirmed on the /reposts route
                    var onRepostsPath = path.indexOf('/reposts') !== -1;
                    var usedDomFallback = false;
                    if (onRepostsPath) {
                        var anchors = document.querySelectorAll('main a[href*="/p/"], main a[href*="/reel/"], article a[href*="/p/"], article a[href*="/reel/"]');
                        anchors.forEach(function(a) {
                            var href = a.getAttribute('href') || '';
                            var match = href.match(/\/(p|reel)\/([A-Za-z0-9_-]+)/);
                            if (!match) return;
                            var kind = match[1];
                            var sc = match[2];
                            if (seen[sc]) return;
                            seen[sc] = true;
                            usedDomFallback = true;
                            var img = a.querySelector('img');
                            var thumb = img ? (img.getAttribute('src') || '') : '';
                            var alt = img ? (img.getAttribute('alt') || '') : '';
                            var hasVideoSvg = !!a.querySelector('svg[aria-label*="Reel"], svg[aria-label*="Video"], svg[aria-label*="Clip"]');
                            out.push({
                                shortcode: sc,
                                mediaId: '',
                                authorUsername: '',
                                authorFullName: '',
                                authorAvatarUrl: '',
                                mediaType: (kind === 'reel' || hasVideoSvg) ? 'video' : 'image',
                                caption: alt,
                                thumbnailUrl: thumb,
                                videoUrl: '',
                                likeCount: 0,
                                commentCount: 0,
                                repostedAt: 0
                            });
                        });
                    }

                    if (out.length > 0) {
                        var canScrollMore = (document.documentElement.scrollHeight - window.scrollY - window.innerHeight) > 350;
                        window.RepostsBridge.onRepostBatch(JSON.stringify({
                            status: 'ok',
                            authoritative: onRepostsPath && !hasNextPage && !canScrollMore && !usedDomFallback,
                            hasNextPage: hasNextPage || canScrollMore,
                            items: out
                        }));
                    } else if (onRepostsPath && (
                        bodyText.indexOf('no reposts') !== -1 ||
                        bodyText.indexOf('repostlar yoxdur') !== -1 ||
                        bodyText.indexOf('henüz repost yok') !== -1 ||
                        bodyText.indexOf('нет репостов') !== -1 ||
                        bodyText.indexOf('sin repost') !== -1 ||
                        bodyText.indexOf('keine reposts') !== -1 ||
                        bodyText.indexOf('aucun repost') !== -1 ||
                        bodyText.indexOf('share posts you like') !== -1
                    )) {
                        window.RepostsBridge.onRepostBatch(JSON.stringify({ status: 'empty' }));
                    }

                    window.scrollBy(0, 700);
                } catch (_) {}
            })();
        """.trimIndent()
    }
}
