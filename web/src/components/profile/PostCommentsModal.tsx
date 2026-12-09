import React, { useEffect, useState, useMemo, useCallback } from 'react';
import { api } from '../../api/client';
import { PostComment } from '../../types';
import { useI18n } from '../../i18n';
import { Button } from '../common/Button';
import { X, RefreshCw, Search, Heart, Download, MessageSquare, BadgeCheck, Maximize2, AlertTriangle } from 'lucide-react';

interface PostCommentsModalProps {
  isOpen: boolean;
  targetId: string;
  shortcode: string;
  onClose: () => void;
}

const SYNC_LIMITS = [200, 500, 1000, 2500, 0];

export const PostCommentsModal: React.FC<PostCommentsModalProps> = ({
  isOpen,
  targetId,
  shortcode,
  onClose,
}) => {
  const { t } = useI18n();
  const [comments, setComments] = useState<PostComment[]>([]);
  const [loading, setLoading] = useState(false);
  const [syncing, setSyncing] = useState(false);
  const [syncLimit, setSyncLimit] = useState<number>(0);
  const [syncMeta, setSyncMeta] = useState<{
    source?: string | null;
    diagnostics?: string[];
    deletedDetected?: number;
  } | null>(null);
  const [query, setQuery] = useState('');
  const [sortBy, setSortBy] = useState<'likes' | 'newest'>('likes');
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [activeGif, setActiveGif] = useState<PostComment | null>(null);

  const getCommentMediaSrc = useCallback((c: PostComment): string | null => {
    if (c.media_key) return `/api/comment-media/${encodeURIComponent(c.media_key)}`;
    return c.media_url || c.media_preview_url || null;
  }, []);

  const getCommentDownloadHref = useCallback((c: PostComment): string | null => {
    if (c.media_key) return `/api/comment-media/${encodeURIComponent(c.media_key)}/download`;
    return c.media_url || null;
  }, []);

  const loadComments = useCallback(async () => {
    setLoading(true);
    setErrorMsg(null);
    try {
      const list = await api.getPostComments(targetId, shortcode);
      setComments(list);
    } catch (e: any) {
      setErrorMsg(e?.message || t.toast_check_failed);
    } finally {
      setLoading(false);
    }
  }, [targetId, shortcode, t.toast_check_failed]);

  const handleSync = async () => {
    if (syncing) return;
    setSyncing(true);
    setErrorMsg(null);
    try {
      const res = await api.syncPostCommentsDetailed(targetId, shortcode, syncLimit);
      setComments(res.comments);
      setSyncMeta({
        source: res.source,
        diagnostics: res.diagnostics,
        deletedDetected: res.deleted_detected,
      });
      if (res.error_message) {
        setErrorMsg(res.error_message);
      }
    } catch (e: any) {
      setErrorMsg(e?.message || t.toast_check_failed);
    } finally {
      setSyncing(false);
    }
  };

  useEffect(() => {
    if (!isOpen) return;
    setSyncMeta(null);
    loadComments();
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        if (activeGif) setActiveGif(null);
        else onClose();
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [isOpen, loadComments, onClose, activeGif]);

  const threads = useMemo(() => {
    const q = query.trim().toLowerCase();
    const filtered = q
      ? comments.filter(
          (c) =>
            c.author_username.toLowerCase().includes(q) ||
            c.text.toLowerCase().includes(q)
        )
      : comments;

    const repliesByParent: Record<string, PostComment[]> = {};
    const roots: PostComment[] = [];
    const byId = new Set(filtered.map((c) => c.id));
    for (const c of filtered) {
      if (c.parent_comment_id && byId.has(c.parent_comment_id)) {
        if (!repliesByParent[c.parent_comment_id]) repliesByParent[c.parent_comment_id] = [];
        repliesByParent[c.parent_comment_id].push(c);
      } else {
        roots.push(c);
      }
    }
    roots.sort((a, b) =>
      sortBy === 'likes'
        ? b.like_count - a.like_count
        : (b.created_at || '').localeCompare(a.created_at || '')
    );
    return roots.map((r) => ({ comment: r, replies: repliesByParent[r.id] || [] }));
  }, [comments, query, sortBy]);

  if (!isOpen) return null;

  return (
    <div
      role="dialog"
      aria-modal="true"
      onClick={onClose}
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/75 backdrop-blur-sm p-4 animate-backdrop"
    >
      <div
        onClick={(e) => e.stopPropagation()}
        className="w-full max-w-2xl h-[84vh] bg-[var(--bg-surface)] border border-[var(--border-strong)] rounded-2xl shadow-2xl flex flex-col overflow-hidden animate-panel"
      >
        <div className="px-5 py-4 border-b border-[var(--border-subtle)] flex items-center justify-between gap-3">
          <div className="flex items-center gap-2.5 min-w-0">
            <MessageSquare size={17} strokeWidth={1.75} className="text-[#0C7FF2] shrink-0" />
            <div className="min-w-0">
              <h2 className="text-sm font-semibold text-[var(--text-primary)] truncate">
                {t.comments_title} ({comments.length})
              </h2>
              <p className="text-xs font-mono text-[var(--text-muted)] truncate">
                /p/{shortcode}
                {syncMeta?.source ? ` · ${syncMeta.source}` : ''}
                {syncMeta?.deletedDetected ? ` · ${syncMeta.deletedDetected} deleted` : ''}
              </p>
            </div>
          </div>
          <div className="flex items-center gap-2 shrink-0">
            <select
              value={syncLimit}
              onChange={(e) => setSyncLimit(Number(e.target.value))}
              aria-label="Comment sync limit"
              className="h-8 px-2 rounded-lg bg-[var(--bg-subtle)] border border-[var(--border-subtle)] text-xs font-mono text-[var(--text-secondary)] focus:outline-none"
            >
              {SYNC_LIMITS.map((n) => (
                <option key={n} value={n}>
                  {n === 0 ? 'MAX' : `max ${n}`}
                </option>
              ))}
            </select>
            <Button
              type="button"
              size="sm"
              variant="secondary"
              icon={<RefreshCw size={13} strokeWidth={1.75} className={syncing ? 'animate-spin' : ''} />}
              onClick={handleSync}
              disabled={syncing}
            >
              {syncing ? t.checking : t.check_now}
            </Button>
            <button
              type="button"
              onClick={onClose}
              className="w-8 h-8 rounded-lg flex items-center justify-center text-[var(--text-muted)] hover:text-[var(--text-primary)] hover:bg-[var(--bg-subtle)]"
            >
              <X size={18} strokeWidth={1.75} />
            </button>
          </div>
        </div>

        <div className="px-5 pt-3.5 pb-2 space-y-2.5 border-b border-[var(--border-subtle)]">
          <div className="flex flex-wrap items-center gap-2">
            <div className="relative flex-1 min-w-[180px]">
              <Search size={14} className="absolute left-3 top-1/2 -translate-y-1/2 text-[var(--text-muted)]" />
              <input
                type="text"
                value={query}
                onChange={(e) => setQuery(e.target.value)}
                placeholder={t.comments_search}
                className="w-full h-9 bg-[var(--bg-subtle)] border border-[var(--border-subtle)] focus:border-[#0C7FF2] rounded-xl pl-9 pr-3 text-xs text-[var(--text-primary)] focus:outline-none"
              />
            </div>
            <button
              type="button"
              onClick={() => setSortBy(sortBy === 'likes' ? 'newest' : 'likes')}
              className="h-9 px-3 rounded-xl bg-[var(--bg-subtle)] border border-[var(--border-subtle)] text-xs font-medium text-[var(--text-secondary)]"
            >
              {sortBy === 'likes' ? t.comments_sort_likes : t.comments_sort_newest}
            </button>
          </div>

          {comments.length > 0 && (
            <div className="flex flex-wrap items-center gap-1.5">
              {(['json', 'csv', 'txt', 'md'] as const).map((fmt) => (
                <a
                  key={fmt}
                  href={`/api/targets/${encodeURIComponent(targetId)}/posts/${encodeURIComponent(shortcode)}/comments/export?format=${fmt}`}
                  download
                  className="inline-flex items-center gap-1 h-7 px-2.5 rounded-lg bg-[var(--bg-subtle)] border border-[var(--border-subtle)] hover:border-[var(--border-strong)] text-[11px] font-medium text-[var(--text-secondary)]"
                >
                  <Download size={11} /> {fmt.toUpperCase()}
                </a>
              ))}
            </div>
          )}

          {errorMsg && (
            <div className="rounded-xl px-3 py-2.5 bg-amber-500/10 border border-amber-500/25 text-xs text-amber-700 dark:text-amber-300 space-y-1">
              <div className="flex items-start gap-2">
                <AlertTriangle size={14} className="shrink-0 mt-0.5" />
                <span className="leading-relaxed">{errorMsg}</span>
              </div>
              {syncMeta?.diagnostics && syncMeta.diagnostics.length > 0 && (
                <div className="pl-5 text-[10px] font-mono opacity-80 break-all">
                  {syncMeta.diagnostics.slice(-4).join(' | ')}
                </div>
              )}
            </div>
          )}
        </div>

        <div className="flex-1 overflow-y-auto px-5 py-4 space-y-2.5">
          {loading || syncing ? (
            <div className="space-y-2">
              {[0, 1, 2].map((i) => (
                <div key={i} className="h-16 rounded-xl border border-[var(--border-subtle)] skeleton-box" />
              ))}
            </div>
          ) : threads.length === 0 ? (
            <div className="py-12 text-center space-y-3">
              <p className="text-sm font-medium text-[var(--text-primary)]">{t.comments_empty}</p>
              <Button type="button" size="sm" variant="primary" onClick={handleSync}>
                {t.comments_fetch_now}
              </Button>
            </div>
          ) : (
            threads.map(({ comment, replies }) => (
              <div
                key={comment.id}
                className={`rounded-xl p-3 border space-y-2 ${
                  comment.is_deleted
                    ? 'bg-rose-500/5 border-rose-500/25 opacity-85'
                    : 'bg-[var(--bg-subtle)]/70 border-[var(--border-subtle)]'
                }`}
              >
                <div className="flex items-center justify-between gap-2 text-xs">
                  <div className="flex items-center gap-1.5 font-semibold text-[var(--text-primary)]">
                    <span>@{comment.author_username}</span>
                    {comment.is_verified && <BadgeCheck size={13} className="text-[#0C7FF2]" />}
                    {comment.is_deleted && (
                      <span className="px-1.5 py-0.5 rounded bg-rose-500/15 text-rose-600 dark:text-rose-400 text-[10px] font-semibold">
                        DELETED
                      </span>
                    )}
                  </div>
                  <span className="inline-flex items-center gap-1 text-[11px] tabular-nums text-[var(--text-muted)]">
                    <Heart size={11} /> {comment.like_count}
                  </span>
                </div>
                {comment.text && (
                  <p
                    className={`text-xs whitespace-pre-wrap leading-relaxed ${
                      comment.is_deleted
                        ? 'text-[var(--text-muted)] line-through'
                        : 'text-[var(--text-secondary)]'
                    }`}
                  >
                    {comment.text}
                  </p>
                )}
                {getCommentMediaSrc(comment) && (
                  <button
                    type="button"
                    onClick={() => setActiveGif(comment)}
                    className="group relative inline-block overflow-hidden rounded-xl border border-[var(--border-subtle)] bg-black/20 hover:border-[#0C7FF2]/60 transition"
                  >
                    <img
                      src={getCommentMediaSrc(comment) || ''}
                      onError={(e) => {
                        const fallback = comment.media_url || comment.media_preview_url;
                        if (fallback && e.currentTarget.src !== fallback) {
                          e.currentTarget.src = fallback;
                        }
                      }}
                      alt={comment.media_title || 'Comment GIF'}
                      loading="lazy"
                      className="max-h-36 max-w-[196px] object-cover block"
                    />
                    <span className="absolute top-1.5 left-1.5 px-1.5 py-0.5 rounded-full bg-black/65 text-[9px] font-bold text-white uppercase">
                      {comment.media_type || 'GIF'}
                    </span>
                    <span className="absolute top-1.5 right-1.5 w-5 h-5 rounded-full bg-black/60 text-white flex items-center justify-center opacity-80 group-hover:opacity-100">
                      <Maximize2 size={10} />
                    </span>
                  </button>
                )}
                {replies.length > 0 && (
                  <div className="pl-3 border-l-2 border-[var(--border-strong)] space-y-2 pt-1">
                    {replies.map((r) => (
                      <div key={r.id} className="text-xs space-y-1">
                        <div className="flex flex-wrap items-center gap-1">
                          <span className="font-semibold text-[var(--text-primary)]">@{r.author_username}</span>
                          {r.is_deleted && (
                            <span className="px-1 py-0.5 rounded bg-rose-500/15 text-rose-600 dark:text-rose-400 text-[9px] font-semibold">
                              DELETED
                            </span>
                          )}
                          {r.text && (
                            <span className={r.is_deleted ? 'text-[var(--text-muted)] line-through' : 'text-[var(--text-secondary)]'}>
                              {r.text}
                            </span>
                          )}
                        </div>
                        {getCommentMediaSrc(r) && (
                          <button
                            type="button"
                            onClick={() => setActiveGif(r)}
                            className="group relative inline-block overflow-hidden rounded-lg border border-[var(--border-subtle)] bg-black/20 hover:border-[#0C7FF2]/60 transition"
                          >
                            <img
                              src={getCommentMediaSrc(r) || ''}
                              onError={(e) => {
                                const fallback = r.media_url || r.media_preview_url;
                                if (fallback && e.currentTarget.src !== fallback) {
                                  e.currentTarget.src = fallback;
                                }
                              }}
                              alt={r.media_title || 'Reply GIF'}
                              loading="lazy"
                              className="max-h-28 max-w-[160px] object-cover block"
                            />
                            <span className="absolute top-1 left-1 px-1.5 py-0.5 rounded-full bg-black/65 text-[9px] font-bold text-white uppercase">
                              {r.media_type || 'GIF'}
                            </span>
                          </button>
                        )}
                      </div>
                    ))}
                  </div>
                )}
              </div>
            ))
          )}
        </div>
      </div>

      {activeGif && getCommentMediaSrc(activeGif) && (
        <div
          role="dialog"
          aria-modal="true"
          onClick={() => setActiveGif(null)}
          className="fixed inset-0 z-[60] flex items-center justify-center bg-black/85 backdrop-blur-md p-4"
        >
          <div
            onClick={(e) => e.stopPropagation()}
            className="w-full max-w-lg rounded-2xl bg-[#11151E] border border-white/15 shadow-2xl overflow-hidden flex flex-col"
          >
            <div className="px-4 py-3 border-b border-white/10 flex items-center justify-between gap-2">
              <div className="min-w-0 flex items-center gap-2">
                <span className="px-2 py-0.5 rounded-full bg-[#0C7FF2]/20 text-[#58A6FF] text-[10px] font-bold uppercase">
                  {activeGif.media_type || 'GIF'}
                </span>
                <span className="text-xs font-semibold text-white truncate">
                  @{activeGif.author_username}
                </span>
                {activeGif.media_width && activeGif.media_height ? (
                  <span className="text-[11px] text-white/50">
                    {activeGif.media_width}×{activeGif.media_height}
                  </span>
                ) : null}
              </div>
              <button
                type="button"
                onClick={() => setActiveGif(null)}
                className="w-8 h-8 rounded-full flex items-center justify-center text-white/70 hover:text-white hover:bg-white/10"
              >
                <X size={16} />
              </button>
            </div>
            <div className="p-4 flex items-center justify-center bg-black/40 min-h-[220px] max-h-[65vh]">
              <img
                src={getCommentMediaSrc(activeGif) || ''}
                onError={(e) => {
                  const fallback = activeGif.media_url || activeGif.media_preview_url;
                  if (fallback && e.currentTarget.src !== fallback) {
                    e.currentTarget.src = fallback;
                  }
                }}
                alt={activeGif.media_title || 'Comment GIF'}
                className="max-h-[58vh] max-w-full rounded-xl object-contain"
              />
            </div>
            <div className="px-4 py-3 border-t border-white/10 flex items-center justify-between gap-3">
              <p className="text-[11px] text-white/55 truncate">
                {activeGif.media_title || 'Cloud cached · single deduplicated copy'}
              </p>
              {getCommentDownloadHref(activeGif) && (
                <a
                  href={getCommentDownloadHref(activeGif) || '#'}
                  download
                  className="inline-flex items-center gap-1.5 h-9 px-3.5 rounded-xl bg-[#0C7FF2] hover:bg-[#0B6ED4] text-xs font-semibold text-white shrink-0"
                >
                  <Download size={14} /> Download
                </a>
              )}
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
