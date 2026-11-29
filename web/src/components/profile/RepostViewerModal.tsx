import React, { useEffect, useState, useCallback } from 'react';
import { RepostOpenResult, RepostRecord } from '../../types';
import { api } from '../../api/client';
import { useI18n } from '../../i18n';
import {
  X,
  ExternalLink,
  RefreshCw,
  Archive,
  HardDrive,
  Globe,
  AlertTriangle,
  Repeat2,
  Clock,
  Sparkles,
} from 'lucide-react';
import { Button } from '../common/Button';

interface RepostViewerModalProps {
  targetId: string;
  repost: RepostRecord;
  onClose: () => void;
  onCacheUpdated?: () => void;
}

export const RepostViewerModal: React.FC<RepostViewerModalProps> = ({
  targetId,
  repost,
  onClose,
  onCacheUpdated,
}) => {
  const { language, t } = useI18n();
  const [loading, setLoading] = useState(true);
  const [result, setResult] = useState<RepostOpenResult | null>(null);
  const [error, setError] = useState<string | null>(null);

  const loadRepost = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await api.openRepost(targetId, repost.id);
      setResult(res);
      if (res.cached_now) {
        onCacheUpdated?.();
      }
      if (res.source === 'error') {
        setError(res.error || t.reposts_load_failed);
      }
    } catch (e: any) {
      setError(e?.message || t.reposts_load_failed);
    } finally {
      setLoading(false);
    }
  }, [targetId, repost.id, onCacheUpdated, t.reposts_load_failed]);

  useEffect(() => {
    loadRepost();
  }, [loadRepost]);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [onClose]);

  const locale = language === 'az' ? 'az-AZ' : language === 'ru' ? 'ru-RU' : 'en-US';
  const formatDate = (val?: number | string | null) => {
    if (val === null || val === undefined || val === '') return '';
    try {
      const date =
        typeof val === 'number'
          ? new Date(val < 1e12 ? val * 1000 : val)
          : /^\d+$/.test(val)
          ? new Date(Number(val) < 1e12 ? Number(val) * 1000 : Number(val))
          : new Date(val);
      return date.toLocaleString(locale, {
        day: '2-digit',
        month: '2-digit',
        year: 'numeric',
        hour: '2-digit',
        minute: '2-digit',
      });
    } catch {
      return String(val);
    }
  };

  const sourceBadge = () => {
    if (!result) return null;
    switch (result.source) {
      case 'own_archive':
        return (
          <span className="inline-flex items-center gap-1.5 text-[11px] font-medium px-2.5 py-1 rounded-full bg-emerald-500/15 text-emerald-700 dark:text-emerald-400 border border-emerald-500/25">
            <Archive size={12} strokeWidth={1.75} />
            {t.reposts_source_own_archive}
          </span>
        );
      case 'cross_archive': {
        const owner = result.owner_username || repost.archive_owner_username || repost.original_author_username;
        return (
          <span className="inline-flex items-center gap-1.5 text-[11px] font-medium px-2.5 py-1 rounded-full bg-emerald-500/15 text-emerald-700 dark:text-emerald-400 border border-emerald-500/25">
            <Archive size={12} strokeWidth={1.75} />
            @{owner} {t.reposts_source_cross_archive}
          </span>
        );
      }
      case 'repost_cache':
        return (
          <span className="inline-flex items-center gap-1.5 text-[11px] font-medium px-2.5 py-1 rounded-full bg-[#0C7FF2]/15 text-[#0C7FF2] dark:text-[#58A6FF] border border-[#0C7FF2]/25">
            <HardDrive size={12} strokeWidth={1.75} />
            {t.reposts_source_repost_cache}
          </span>
        );
      case 'online_cached_now':
        return (
          <span className="inline-flex items-center gap-1.5 text-[11px] font-medium px-2.5 py-1 rounded-full bg-indigo-500/15 text-indigo-600 dark:text-indigo-400 border border-indigo-500/25">
            <Sparkles size={12} strokeWidth={1.75} />
            {t.reposts_source_cached_now}
          </span>
        );
      case 'online_stream':
        return (
          <span className="inline-flex items-center gap-1.5 text-[11px] font-medium px-2.5 py-1 rounded-full bg-[var(--bg-subtle)] text-[var(--text-secondary)] border border-[var(--border-subtle)]">
            <Globe size={12} strokeWidth={1.75} />
            {t.reposts_source_online_stream}
          </span>
        );
      default:
        return null;
    }
  };

  const mediaUrl = result?.media_url || '';
  const isVideo =
    (result?.media_type || repost.media_type) === 'video' ||
    /\.mp4(\?|$)/i.test(mediaUrl);

  const igUrl = `https://www.instagram.com/p/${encodeURIComponent(repost.original_shortcode)}/`;

  return (
    <div
      className="fixed inset-0 z-50 bg-black/75 backdrop-blur-md flex items-center justify-center p-3 sm:p-6 animate-fade-in"
      onClick={onClose}
    >
      <div
        className="w-full max-w-2xl max-h-[92vh] bg-[var(--bg-surface)] border border-[var(--border-subtle)] rounded-2xl overflow-hidden flex flex-col shadow-2xl"
        onClick={(e) => e.stopPropagation()}
      >
        {/* Header */}
        <div className="px-4 py-3 border-b border-[var(--border-subtle)] flex items-center justify-between gap-3">
          <div className="flex items-center gap-2.5 min-w-0">
            <div className="w-8 h-8 rounded-full bg-[var(--accent-soft)] text-[#0C7FF2] dark:text-[#58A6FF] flex items-center justify-center shrink-0">
              <Repeat2 size={16} strokeWidth={1.75} />
            </div>
            <div className="min-w-0">
              <div className="flex items-center gap-2 flex-wrap">
                <span className="text-sm font-semibold text-[var(--text-primary)] truncate">
                  @{repost.original_author_username || 'instagram'}
                </span>
                {repost.is_vanished && (
                  <span className="text-[10px] font-semibold px-2 py-0.5 rounded-full bg-rose-500/15 text-rose-600 dark:text-rose-400 border border-rose-500/25">
                    {t.reposts_badge_removed}
                  </span>
                )}
              </div>
              {repost.original_author_full_name && (
                <p className="text-[11px] text-[var(--text-muted)] truncate">
                  {repost.original_author_full_name}
                </p>
              )}
            </div>
          </div>

          <button
            type="button"
            onClick={onClose}
            className="w-8 h-8 rounded-xl bg-[var(--bg-subtle)] hover:bg-[var(--border-subtle)] text-[var(--text-secondary)] flex items-center justify-center shrink-0 transition-colors"
            aria-label="Close"
          >
            <X size={16} strokeWidth={1.75} />
          </button>
        </div>

        {/* Media Body */}
        <div className="flex-1 overflow-y-auto">
          <div className="bg-black/95 min-h-[260px] max-h-[58vh] flex items-center justify-center relative">
            {loading ? (
              <div className="py-16 flex flex-col items-center gap-3 text-white/80">
                <RefreshCw size={24} strokeWidth={1.75} className="animate-spin text-[#58A6FF]" />
                <span className="text-xs font-medium">{t.reposts_loading_media}</span>
              </div>
            ) : result?.source === 'removed_before_open' ? (
              <div className="py-12 px-6 max-w-md text-center space-y-3">
                {repost.thumbnail_url && (
                  <img
                    src={repost.thumbnail_url}
                    alt=""
                    className="w-24 h-24 rounded-2xl object-cover mx-auto opacity-60 border border-white/15"
                  />
                )}
                <div className="w-11 h-11 rounded-2xl bg-rose-500/15 text-rose-400 flex items-center justify-center mx-auto">
                  <AlertTriangle size={20} strokeWidth={1.75} />
                </div>
                <p className="text-sm font-semibold text-white">
                  {t.reposts_removed_before_open_title}
                </p>
                <p className="text-xs text-white/70 leading-relaxed">
                  {t.reposts_removed_before_open_desc}
                </p>
              </div>
            ) : error ? (
              <div className="py-12 px-6 max-w-md text-center space-y-3">
                <div className="w-11 h-11 rounded-2xl bg-amber-500/15 text-amber-400 flex items-center justify-center mx-auto">
                  <AlertTriangle size={20} strokeWidth={1.75} />
                </div>
                <p className="text-sm font-medium text-white">{t.reposts_load_failed}</p>
                <p className="text-xs text-white/65">{error}</p>
                <Button type="button" size="sm" variant="secondary" onClick={loadRepost}>
                  {t.reposts_retry}
                </Button>
              </div>
            ) : mediaUrl ? (
              isVideo ? (
                <video
                  src={mediaUrl}
                  poster={repost.thumbnail_url || undefined}
                  controls
                  autoPlay
                  playsInline
                  className="max-h-[58vh] w-full object-contain"
                />
              ) : (
                <img
                  src={mediaUrl}
                  alt={repost.caption || repost.original_shortcode}
                  className="max-h-[58vh] w-full object-contain"
                />
              )
            ) : repost.thumbnail_url ? (
              <img
                src={repost.thumbnail_url}
                alt={repost.original_shortcode}
                className="max-h-[58vh] w-full object-contain"
              />
            ) : null}
          </div>

          {/* Metadata Footer */}
          <div className="p-4 space-y-3">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex flex-wrap items-center gap-2">
                {sourceBadge()}
                <span className="text-[11px] font-mono text-[var(--text-muted)] bg-[var(--bg-subtle)] px-2 py-0.5 rounded-md border border-[var(--border-subtle)]">
                  /p/{repost.original_shortcode}
                </span>
              </div>

              <a
                href={igUrl}
                target="_blank"
                rel="noreferrer"
                className="inline-flex items-center gap-1.5 text-xs font-medium text-[#0C7FF2] dark:text-[#58A6FF] hover:underline"
              >
                <ExternalLink size={13} strokeWidth={1.75} />
                {t.reposts_open_instagram}
              </a>
            </div>

            {repost.caption && (
              <p className="text-xs text-[var(--text-secondary)] whitespace-pre-line leading-relaxed bg-[var(--bg-subtle)] p-3 rounded-xl border border-[var(--border-subtle)] max-h-36 overflow-y-auto">
                {repost.caption}
              </p>
            )}

            <div className="flex flex-wrap items-center gap-4 text-[11px] text-[var(--text-muted)]">
              <span className="inline-flex items-center gap-1">
                <Clock size={12} strokeWidth={1.75} />
                {formatDate(repost.first_seen_at)}
              </span>
              {repost.is_vanished && repost.vanished_at && (
                <span className="inline-flex items-center gap-1 text-rose-600 dark:text-rose-400">
                  {t.reposts_badge_removed}: {formatDate(repost.vanished_at)}
                </span>
              )}
            </div>
          </div>
        </div>
      </div>
    </div>
  );
};
