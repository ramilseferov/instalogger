import React, { useMemo, useState } from 'react';
import { RepostRecord } from '../../types';
import { useI18n } from '../../i18n';
import { Button } from '../common/Button';
import { RepostViewerModal } from './RepostViewerModal';
import {
  Repeat2,
  RefreshCw,
  Lock,
  Play,
  Archive,
  HardDrive,
  SlidersHorizontal,
  Film,
  Image as ImageIcon,
} from 'lucide-react';

interface RepostsGalleryProps {
  targetId: string;
  reposts: RepostRecord[];
  loading: boolean;
  syncing: boolean;
  isPrivate: boolean;
  followedByViewer: boolean;
  repostsEnabled: boolean;
  onSyncReposts: () => void;
  onOpenSettings: () => void;
  onReloadReposts: () => void;
}

type RepostFilter = 'all' | 'ready' | 'removed';

export const RepostsGallery: React.FC<RepostsGalleryProps> = ({
  targetId,
  reposts,
  loading,
  syncing,
  isPrivate,
  followedByViewer,
  repostsEnabled,
  onSyncReposts,
  onOpenSettings,
  onReloadReposts,
}) => {
  const { t } = useI18n();
  const [filter, setFilter] = useState<RepostFilter>('all');
  const [selectedRepost, setSelectedRepost] = useState<RepostRecord | null>(null);

  const counts = useMemo(() => {
    let ready = 0;
    let removed = 0;
    for (const r of reposts) {
      if (
        r.quick_source === 'own_archive' ||
        r.quick_source === 'cross_archive' ||
        r.quick_source === 'repost_cache' ||
        Boolean(r.cache_relative_path)
      ) {
        ready++;
      }
      if (r.is_vanished) removed++;
    }
    return { all: reposts.length, ready, removed };
  }, [reposts]);

  const filtered = useMemo(() => {
    if (filter === 'ready') {
      return reposts.filter(
        (r) =>
          r.quick_source === 'own_archive' ||
          r.quick_source === 'cross_archive' ||
          r.quick_source === 'repost_cache' ||
          Boolean(r.cache_relative_path)
      );
    }
    if (filter === 'removed') {
      return reposts.filter((r) => r.is_vanished);
    }
    return reposts;
  }, [reposts, filter]);

  const canSync = repostsEnabled && (!isPrivate || followedByViewer);

  if (!repostsEnabled) {
    return (
      <div className="py-12 px-6 text-center bg-[var(--bg-surface)] rounded-2xl border border-[var(--border-subtle)] space-y-3">
        <div className="w-11 h-11 rounded-2xl bg-[var(--bg-subtle)] text-[var(--text-muted)] flex items-center justify-center mx-auto">
          <Repeat2 size={20} strokeWidth={1.75} />
        </div>
        <p className="text-sm font-semibold text-[var(--text-primary)]">{t.reposts_disabled_title}</p>
        <p className="text-xs text-[var(--text-muted)] max-w-sm mx-auto leading-relaxed">
          {t.reposts_disabled_desc}
        </p>
        <Button
          type="button"
          size="sm"
          variant="secondary"
          icon={<SlidersHorizontal size={13} strokeWidth={1.75} />}
          onClick={onOpenSettings}
        >
          {t.settings}
        </Button>
      </div>
    );
  }

  if (loading && reposts.length === 0) {
    return (
      <div className="grid grid-cols-2 sm:grid-cols-3 gap-3">
        {[1, 2, 3, 4, 5, 6].map((idx) => (
          <div
            key={idx}
            className="aspect-[4/5] rounded-2xl bg-[var(--bg-surface)] border border-[var(--border-subtle)] animate-pulse"
          />
        ))}
      </div>
    );
  }

  return (
    <div className="space-y-4">
      {/* Filter Chips & Refresh */}
      <div className="flex flex-wrap items-center justify-between gap-2.5">
        <div className="flex flex-wrap items-center gap-1.5">
          {(
            [
              ['all', t.reposts_filter_all, counts.all],
              ['ready', t.reposts_filter_ready, counts.ready],
              ['removed', t.reposts_filter_removed, counts.removed],
            ] as const
          ).map(([key, label, count]) => {
            const active = filter === key;
            return (
              <button
                key={key}
                type="button"
                onClick={() => setFilter(key)}
                className={`h-8 px-3 rounded-xl text-xs inline-flex items-center gap-1.5 transition-colors duration-150 ${
                  active
                    ? 'bg-[var(--accent-soft)] border-[1.5px] border-[#0C7FF2] text-[#0C7FF2] dark:text-[#58A6FF] font-semibold'
                    : 'bg-[var(--bg-surface)] border border-[var(--border-subtle)] text-[var(--text-secondary)] hover:border-[var(--border-strong)] font-medium'
                }`}
              >
                <span>{label}</span>
                <span className="text-[11px] font-mono tabular-nums opacity-75">{count}</span>
              </button>
            );
          })}
        </div>

        {canSync && (
          <Button
            type="button"
            size="sm"
            variant="secondary"
            disabled={syncing}
            icon={<RefreshCw size={13} strokeWidth={1.75} className={syncing ? 'animate-spin' : ''} />}
            onClick={onSyncReposts}
          >
            {syncing ? t.reposts_syncing : t.reposts_sync_now}
          </Button>
        )}
      </div>

      {/* Private Notice Banner */}
      {isPrivate && !followedByViewer && (
        <div className="rounded-2xl p-4 bg-[var(--bg-surface)] border border-[var(--border-subtle)] flex items-start gap-3">
          <div className="w-9 h-9 rounded-xl bg-amber-500/12 text-amber-600 dark:text-amber-400 flex items-center justify-center shrink-0">
            <Lock size={16} strokeWidth={1.75} />
          </div>
          <div className="space-y-0.5">
            <p className="text-xs font-semibold text-[var(--text-primary)]">{t.reposts_private_title}</p>
            <p className="text-xs text-[var(--text-muted)] leading-relaxed">{t.reposts_private_desc}</p>
          </div>
        </div>
      )}

      {/* Empty State */}
      {filtered.length === 0 ? (
        !isPrivate || followedByViewer || reposts.length > 0 ? (
          <div className="py-12 px-6 text-center bg-[var(--bg-surface)] rounded-2xl border border-[var(--border-subtle)] space-y-2">
            <Repeat2 className="w-8 h-8 text-[var(--text-muted)] mx-auto" strokeWidth={1.5} />
            <p className="text-sm font-medium text-[var(--text-primary)]">{t.reposts_empty_title}</p>
            <p className="text-xs text-[var(--text-muted)] max-w-sm mx-auto leading-relaxed">
              {t.reposts_empty_desc}
            </p>
          </div>
        ) : null
      ) : (
        <div className="grid grid-cols-2 sm:grid-cols-3 gap-3">
          {filtered.map((item, idx) => {
            const isArchive =
              item.quick_source === 'own_archive' || item.quick_source === 'cross_archive';
            const isCached =
              item.quick_source === 'repost_cache' || Boolean(item.cache_relative_path);
            const isVideo = item.media_type === 'video';

            return (
              <button
                key={item.id}
                type="button"
                onClick={() => setSelectedRepost(item)}
                className={`group relative aspect-[4/5] rounded-2xl overflow-hidden bg-[var(--bg-surface)] border border-[var(--border-subtle)] hover:border-[#0C7FF2]/60 text-left transition-[transform,border-color,box-shadow] duration-200 active:scale-[0.98] animate-card-enter stagger-${Math.min(
                  (idx % 5) + 1,
                  5
                )}`}
              >
                {item.thumbnail_url ? (
                  <img
                    src={item.thumbnail_url}
                    alt={item.original_author_username}
                    loading="lazy"
                    className={`w-full h-full object-cover transition-transform duration-300 group-hover:scale-105 ${
                      item.is_vanished ? 'opacity-75 grayscale-[25%]' : ''
                    }`}
                  />
                ) : (
                  <div className="w-full h-full bg-[var(--bg-subtle)] flex items-center justify-center text-[var(--text-muted)]">
                    {isVideo ? <Film size={28} strokeWidth={1.5} /> : <ImageIcon size={28} strokeWidth={1.5} />}
                  </div>
                )}

                {/* Subtle top & bottom readability gradients */}
                <div className="absolute inset-0 bg-gradient-to-b from-black/50 via-transparent to-black/80 pointer-events-none" />

                {/* Top Left Status Pill */}
                <div className="absolute top-2.5 left-2.5 flex flex-wrap gap-1">
                  {item.is_vanished && (
                    <span className="inline-flex items-center px-2 py-0.5 rounded-full text-[10px] font-semibold bg-rose-600/90 text-white backdrop-blur-xs shadow-xs">
                      {t.reposts_badge_removed}
                    </span>
                  )}
                  {isArchive ? (
                    <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-[10px] font-semibold bg-emerald-600/90 text-white backdrop-blur-xs shadow-xs">
                      <Archive size={10} strokeWidth={2} />
                      {t.reposts_badge_in_archive}
                    </span>
                  ) : isCached ? (
                    <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-[10px] font-semibold bg-[#0C7FF2]/90 text-white backdrop-blur-xs shadow-xs">
                      <HardDrive size={10} strokeWidth={2} />
                      {t.reposts_badge_cached}
                    </span>
                  ) : null}
                </div>

                {/* Top Right Video Indicator */}
                {isVideo && (
                  <div className="absolute top-2.5 right-2.5 w-6 h-6 rounded-full bg-black/55 backdrop-blur-xs text-white flex items-center justify-center">
                    <Play size={11} fill="currentColor" strokeWidth={1.75} className="ml-0.5" />
                  </div>
                )}

                {/* Bottom Author & Caption */}
                <div className="absolute inset-x-0 bottom-0 p-2.5 space-y-0.5">
                  <div className="flex items-center gap-1 text-white text-xs font-semibold truncate">
                    <Repeat2 size={11} strokeWidth={2} className="shrink-0 text-white/80" />
                    <span className="truncate">@{item.original_author_username || 'instagram'}</span>
                  </div>
                  {item.caption && (
                    <p className="text-[11px] text-white/75 line-clamp-2 leading-snug">
                      {item.caption}
                    </p>
                  )}
                </div>
              </button>
            );
          })}
        </div>
      )}

      {selectedRepost && (
        <RepostViewerModal
          targetId={targetId}
          repost={selectedRepost}
          onClose={() => setSelectedRepost(null)}
          onCacheUpdated={onReloadReposts}
        />
      )}
    </div>
  );
};
