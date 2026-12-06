import React, { useEffect, useState, useCallback, useMemo } from 'react';
import { api } from '../../api/client';
import { ProviderHealth, StorageCleanupScope, StorageOverview } from '../../types';
import { useI18n } from '../../i18n';
import { Card } from '../common/Card';
import { Button } from '../common/Button';
import { HardDrive, Trash2, Download, RefreshCw, Activity, ShieldCheck } from 'lucide-react';

interface StorageManagerViewProps {
  onBack?: () => void;
}

function fmtBytes(bytes: number): string {
  if (!bytes || bytes <= 0) return '0 B';
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  if (bytes < 1024 * 1024 * 1024) return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
  return `${(bytes / (1024 * 1024 * 1024)).toFixed(2)} GB`;
}

export const StorageManagerView: React.FC<StorageManagerViewProps> = () => {
  const { t, language } = useI18n();
  const isAz = language === 'az';
  const [storage, setStorage] = useState<StorageOverview | null>(null);
  const [providers, setProviders] = useState<ProviderHealth[]>([]);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const [s, p] = await Promise.all([api.getStorageOverview(), api.getProviderHealth()]);
      setStorage(s);
      setProviders(p);
    } catch {
      // ignore transient error
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    load();
  }, [load]);

  const runCleanup = async (scope: StorageCleanupScope, targetId?: string) => {
    setBusy(true);
    try {
      await api.cleanupStorage(scope, targetId);
      await load();
    } finally {
      setBusy(false);
    }
  };

  const segments = useMemo(() => {
    if (!storage || storage.total_bytes <= 0) return [];
    const total = storage.total_bytes;
    const raw = [
      { key: 'archives', label: t.archived, bytes: storage.archives_bytes, color: 'bg-[var(--accent)]' },
      { key: 'cache', label: isAz ? 'GIF keş' : 'GIF cache', bytes: storage.comment_cache_bytes || 0, color: 'bg-sky-500' },
      { key: 'db', label: 'SQLite DB', bytes: storage.db_bytes, color: 'bg-emerald-500' },
      { key: 'logs', label: t.dev_logs, bytes: storage.logs_bytes, color: 'bg-amber-500' },
      { key: 'orphans', label: t.storage_orphans, bytes: storage.orphan_bytes, color: 'bg-rose-500' },
    ];
    return raw
      .filter((s) => s.bytes > 0)
      .map((s) => ({
        ...s,
        pct: Math.max(1.5, (s.bytes / total) * 100),
      }));
  }, [storage, t, isAz]);

  const maxTargetBytes = useMemo(() => {
    if (!storage || storage.targets.length === 0) return 1;
    return Math.max(1, ...storage.targets.map((x) => x.total_bytes || 0));
  }, [storage]);

  return (
    <div className="max-w-5xl mx-auto px-4 sm:px-6 lg:px-8 pt-6 pb-20 space-y-6">
      {/* Page Header */}
      <div className="flex flex-col sm:flex-row sm:items-end justify-between gap-4 pb-5 border-b border-[var(--border-subtle)]">
        <div className="min-w-0">
          <h1 className="text-xl font-semibold tracking-tight text-[var(--text-primary)] truncate">
            {t.storage_title}
          </h1>
          <p className="text-xs text-[var(--text-muted)] mt-1 truncate">{t.storage_subtitle}</p>
        </div>

        <Button
          size="sm"
          variant="secondary"
          icon={<RefreshCw size={14} strokeWidth={1.6} className={loading ? 'animate-spin' : ''} />}
          onClick={load}
          disabled={loading}
        >
          {t.check_now}
        </Button>
      </div>

      {loading || !storage ? (
        <div className="space-y-3">
          {[0, 1, 2].map((i) => (
            <div key={i} className="h-24 rounded-2xl border border-[var(--border-subtle)] skeleton-box" />
          ))}
        </div>
      ) : (
        <>
          {/* Private Archive Vault Isolation Status */}
          <div className="rounded-2xl bg-emerald-500/8 border border-emerald-500/20 px-4 py-3 flex items-center justify-between gap-3">
            <div className="flex items-center gap-2.5 min-w-0">
              <ShieldCheck size={16} strokeWidth={1.6} className="text-emerald-600 dark:text-emerald-400 shrink-0" />
              <div className="min-w-0">
                <div className="text-xs font-semibold text-emerald-700 dark:text-emerald-400">
                  {isAz
                    ? storage.vault_isolated
                      ? 'Gizli Arxiv Anbarı aktivdir'
                      : 'Arxivlər .nomedia ilə qorunur'
                    : storage.vault_isolated
                    ? 'Private Archive Vault active'
                    : 'Archives protected with .nomedia'}
                </div>
                <p className="text-[11px] text-[var(--text-secondary)]">
                  {isAz
                    ? 'Media faylları cihaz qalereyasından və fayl menecerlərindən təcrid olunub; yalnız panel üzərindən açılır.'
                    : 'Media files are isolated from device Gallery and file managers, accessible only through the authenticated panel.'}
                </p>
              </div>
            </div>
            <span className="text-[10px] font-mono px-2 py-0.5 rounded-md bg-emerald-500/15 text-emerald-700 dark:text-emerald-400 shrink-0">
              {storage.vault_nomedia ? '.nomedia' : '0700'}
            </span>
          </div>

          {/* Summary Metrics */}
          <div className="grid grid-cols-2 sm:grid-cols-5 gap-3">
            <div className="bg-[var(--bg-surface)] rounded-2xl px-4 py-3.5 border border-[var(--border-subtle)] shadow-[var(--shadow-card)]">
              <div className="text-xs text-[var(--text-muted)]">{t.storage_total}</div>
              <div className="mt-1 text-xl font-medium text-[var(--accent)] tabular-nums">
                {fmtBytes(storage.total_bytes)}
              </div>
            </div>
            <div className="bg-[var(--bg-surface)] rounded-2xl px-4 py-3.5 border border-[var(--border-subtle)] shadow-[var(--shadow-card)]">
              <div className="text-xs text-[var(--text-muted)]">{t.archived}</div>
              <div className="mt-1 text-xl font-medium text-[var(--text-primary)] tabular-nums">
                {fmtBytes(storage.archives_bytes)}
              </div>
            </div>
            <div className="bg-[var(--bg-surface)] rounded-2xl px-4 py-3.5 border border-[var(--border-subtle)] shadow-[var(--shadow-card)]">
              <div className="text-xs text-[var(--text-muted)]">{isAz ? 'GIF keş' : 'GIF cache'}</div>
              <div className="mt-1 text-xl font-medium text-[var(--text-primary)] tabular-nums">
                {fmtBytes(storage.comment_cache_bytes || 0)}
              </div>
            </div>
            <div className="bg-[var(--bg-surface)] rounded-2xl px-4 py-3.5 border border-[var(--border-subtle)] shadow-[var(--shadow-card)]">
              <div className="text-xs text-[var(--text-muted)]">SQLite DB</div>
              <div className="mt-1 text-xl font-medium text-[var(--text-primary)] tabular-nums">
                {fmtBytes(storage.db_bytes)}
              </div>
            </div>
            <div className="bg-[var(--bg-surface)] rounded-2xl px-4 py-3.5 border border-[var(--border-subtle)] shadow-[var(--shadow-card)] col-span-2 sm:col-span-1">
              <div className="text-xs text-[var(--text-muted)]">{t.dev_logs}</div>
              <div className="mt-1 text-xl font-medium text-[var(--text-primary)] tabular-nums">
                {fmtBytes(storage.logs_bytes)}
              </div>
            </div>
          </div>

          {/* Stacked Proportion Bar + Maintenance Controls */}
          <Card className="space-y-4">
            {segments.length > 0 && (
              <div className="space-y-2.5">
                <div className="h-2.5 w-full rounded-full bg-[var(--bg-subtle)] overflow-hidden flex gap-0.5">
                  {segments.map((seg) => (
                    <div
                      key={seg.key}
                      className={`h-full ${seg.color} first:rounded-l-full last:rounded-r-full transition-[width] duration-300`}
                      style={{ width: `${seg.pct}%` }}
                      title={`${seg.label}: ${fmtBytes(seg.bytes)}`}
                    />
                  ))}
                </div>
                <div className="flex flex-wrap items-center gap-x-4 gap-y-1.5 text-[11px] text-[var(--text-secondary)]">
                  {segments.map((seg) => (
                    <span key={seg.key} className="inline-flex items-center gap-1.5 tabular-nums">
                      <span className={`w-2 h-2 rounded-full ${seg.color}`} />
                      <span>{seg.label}</span>
                      <span className="font-mono text-[var(--text-muted)]">{fmtBytes(seg.bytes)}</span>
                    </span>
                  ))}
                </div>
              </div>
            )}

            <div className="flex flex-wrap items-center justify-between gap-3 pt-3 border-t border-[var(--border-subtle)]">
              <div className="flex items-center gap-2.5">
                <HardDrive size={16} strokeWidth={1.6} className="text-[var(--text-secondary)]" />
                <div className="text-xs text-[var(--text-secondary)]">
                  {t.storage_orphans}:{' '}
                  <span className="font-mono font-semibold text-[var(--text-primary)]">
                    {storage.orphan_dirs}
                  </span>{' '}
                  <span className="tabular-nums text-[var(--text-muted)]">({fmtBytes(storage.orphan_bytes)})</span>
                </div>
              </div>
              <div className="flex flex-wrap items-center gap-2">
                <Button
                  size="sm"
                  variant="secondary"
                  disabled={busy || (storage.comment_cache_bytes || 0) === 0}
                  onClick={() => runCleanup('comment_media_cache')}
                >
                  {isAz ? 'GIF keşi təmizlə' : 'Clear GIF cache'}
                </Button>
                <Button size="sm" variant="secondary" disabled={busy} onClick={() => runCleanup('logs')}>
                  {t.storage_clear_logs}
                </Button>
                <Button
                  size="sm"
                  variant="danger"
                  disabled={busy || storage.orphan_dirs === 0}
                  onClick={() => runCleanup('orphans')}
                >
                  {t.storage_prune_orphans}
                </Button>
              </div>
            </div>
          </Card>

          {/* Per-Profile Breakdown */}
          <section className="space-y-3">
            <div className="flex items-center justify-between px-0.5">
              <h2 className="text-xs font-medium text-[var(--text-muted)]">
                {t.storage_per_profile} ({storage.targets.length})
              </h2>
            </div>
            <div className="space-y-3">
              {storage.targets.map((item) => {
                const sharePct =
                  item.total_bytes > 0 ? Math.max(2, Math.round((item.total_bytes / maxTargetBytes) * 100)) : 0;
                const granularActions: Array<{
                  scope: StorageCleanupScope;
                  label: string;
                  meta: string;
                  disabled: boolean;
                }> = [
                  {
                    scope: 'target_posts',
                    label: t.instagram_posts,
                    meta: fmtBytes(item.posts_bytes),
                    disabled: item.posts_bytes === 0,
                  },
                  {
                    scope: 'target_reels',
                    label: 'Reels',
                    meta: fmtBytes(item.reels_bytes),
                    disabled: item.reels_bytes === 0,
                  },
                  {
                    scope: 'target_stories',
                    label: t.stories,
                    meta: fmtBytes(item.stories_bytes),
                    disabled: item.stories_bytes === 0,
                  },
                  {
                    scope: 'target_highlights',
                    label: t.highlights,
                    meta: fmtBytes(item.highlights_bytes),
                    disabled: item.highlights_bytes === 0,
                  },
                  {
                    scope: 'target_avatars',
                    label: isAz ? 'Avatarlar' : 'Avatars',
                    meta: fmtBytes(item.avatars_bytes),
                    disabled: item.avatars_bytes === 0,
                  },
                  {
                    scope: 'target_comments',
                    label: t.comments_title || (isAz ? 'Rəylər' : 'Comments'),
                    meta: `${item.comments_count || 0}`,
                    disabled: (item.comments_count || 0) === 0,
                  },
                  {
                    scope: 'target_reposts',
                    label: isAz ? 'Repostlar' : 'Reposts',
                    meta: `${item.reposts_count || 0}`,
                    disabled: (item.reposts_count || 0) === 0,
                  },
                  {
                    scope: 'target_followers',
                    label: isAz ? 'İzləyicilər' : 'Followers',
                    meta: item.relationships_count != null ? `${item.relationships_count}` : t.clear,
                    disabled: item.relationships_count != null && item.relationships_count === 0,
                  },
                ];

                return (
                  <Card key={item.target_id} className="space-y-3 cv-auto">
                    <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
                      <div className="space-y-1.5 min-w-0 flex-1">
                        <div className="flex items-center gap-2 flex-wrap">
                          <span className="text-sm font-semibold text-[var(--text-primary)]">@{item.username}</span>
                          <span className="text-xs font-mono tabular-nums text-[var(--accent)]">
                            {fmtBytes(item.total_bytes)}
                          </span>
                          <span className="text-[11px] text-[var(--text-muted)] tabular-nums">
                            ({item.file_count} {t.files_count})
                          </span>
                        </div>
                        <div className="h-1.5 max-w-md rounded-full bg-[var(--bg-subtle)] overflow-hidden">
                          <div
                            className="h-full rounded-full bg-[var(--accent)] transition-[width] duration-300"
                            style={{ width: `${sharePct}%` }}
                          />
                        </div>
                      </div>
                      <div className="flex items-center gap-2 shrink-0">
                        <a
                          href={`/api/storage/export/${encodeURIComponent(item.target_id)}`}
                          download
                          className="inline-flex items-center gap-1.5 h-8 px-3 rounded-lg bg-[var(--bg-subtle)] border border-[var(--border-subtle)] hover:border-[var(--border-strong)] text-xs font-medium text-[var(--text-primary)] transition-colors"
                        >
                          <Download size={13} strokeWidth={1.6} /> ZIP
                        </a>
                        <Button
                          size="sm"
                          variant="danger"
                          icon={<Trash2 size={13} strokeWidth={1.6} />}
                          disabled={busy || item.total_bytes === 0}
                          onClick={() => runCleanup('target_media', item.target_id)}
                        >
                          {t.clear}
                        </Button>
                      </div>
                    </div>

                    <div className="flex flex-wrap gap-1.5 pt-2.5 border-t border-[var(--border-subtle)]">
                      {granularActions.map((act) => (
                        <button
                          key={act.scope}
                          type="button"
                          disabled={busy || act.disabled}
                          onClick={() => runCleanup(act.scope, item.target_id)}
                          title={`${t.clear} ${act.label}`}
                          className="inline-flex items-center gap-1.5 h-7 px-2.5 rounded-lg bg-[var(--bg-subtle)] hover:bg-rose-500/10 hover:text-rose-600 dark:hover:text-rose-400 border border-[var(--border-subtle)] hover:border-rose-500/25 text-[11px] text-[var(--text-secondary)] disabled:opacity-40 disabled:pointer-events-none transition-colors tabular-nums"
                        >
                          <span>{act.label}:</span>
                          <span className="font-mono font-medium">{act.meta}</span>
                          {!act.disabled && <Trash2 size={10} strokeWidth={1.6} className="opacity-70" />}
                        </button>
                      ))}
                    </div>
                  </Card>
                );
              })}
            </div>
          </section>

          {/* Provider Health */}
          <section className="space-y-3">
            <div className="flex items-center justify-between px-0.5">
              <h2 className="text-xs font-medium text-[var(--text-muted)]">{t.provider_health_title}</h2>
              <Button
                size="sm"
                variant="secondary"
                onClick={async () => {
                  await api.resetProviderHealth();
                  load();
                }}
              >
                {t.clear}
              </Button>
            </div>
            <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
              {providers.map((p) => (
                <Card key={p.provider_id} className="space-y-2">
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-xs font-semibold text-[var(--text-primary)] flex items-center gap-1.5 truncate">
                      <Activity size={14} strokeWidth={1.6} className="text-[var(--accent)] shrink-0" />
                      <span className="truncate">{p.provider_id}</span>
                    </span>
                    <span
                      className={`text-[10px] font-medium px-2 py-0.5 rounded-md shrink-0 ${
                        p.status === 'healthy'
                          ? 'bg-emerald-500/12 text-emerald-700 dark:text-emerald-400'
                          : p.status === 'cooldown'
                          ? 'bg-rose-500/12 text-rose-600 dark:text-rose-400'
                          : 'bg-amber-500/12 text-amber-700 dark:text-amber-300'
                      }`}
                    >
                      {p.status}
                    </span>
                  </div>
                  <div className="flex items-center justify-between text-[11px] font-mono text-[var(--text-muted)] tabular-nums">
                    <span>OK: {p.success_count}</span>
                    <span>ERR: {p.failure_count}</span>
                  </div>
                  {p.last_error && (
                    <p className="text-[10px] text-rose-500 truncate" title={p.last_error}>
                      {p.last_error}
                    </p>
                  )}
                </Card>
              ))}
            </div>
          </section>
        </>
      )}
    </div>
  );
};
