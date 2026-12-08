import React, { useEffect, useState, useCallback, useMemo } from 'react';
import { api } from '../../api/client';
import { NotificationRecord, Target } from '../../types';
import { useI18n, getLocaleTag } from '../../i18n';
import { Button } from '../common/Button';
import { EventIconBadge } from '../common/EventIconBadge';
import { ConfirmDialog } from '../common/ConfirmDialog';
import {
  resolveEventVisual,
  TONE_CLASSES,
  formatRelativeTime,
  formatDateBucketLabel,
  normalizeEpochMs,
} from '../../utils/eventVisuals';
import {
  Bell,
  Check,
  CheckCheck,
  Trash2,
  Settings,
  Search,
  RefreshCw,
  ArrowUpRight,
  User,
} from 'lucide-react';

interface NotificationsViewProps {
  targets?: Target[];
  onBack?: () => void;
  onOpenSettings: () => void;
  onOpenTarget?: (username: string, tab?: 'gallery' | 'comments' | 'reposts' | 'timeline') => void;
  onUnreadCountChanged?: (count: number) => void;
}

type NotifFilter = 'all' | 'unread' | 'activity' | 'profile' | 'privacy';

export const NotificationsView: React.FC<NotificationsViewProps> = ({
  targets = [],
  onOpenSettings,
  onOpenTarget,
  onUnreadCountChanged,
}) => {
  const { t, language } = useI18n();
  const locale = getLocaleTag(language);
  const [items, setItems] = useState<NotificationRecord[]>([]);
  const [filter, setFilter] = useState<NotifFilter>('all');
  const [searchQuery, setSearchQuery] = useState('');
  const [loading, setLoading] = useState(true);
  const [refreshing, setRefreshing] = useState(false);
  const [confirmClear, setConfirmClear] = useState(false);
  const [brokenAvatars, setBrokenAvatars] = useState<Record<string, boolean>>({});

  const load = useCallback(
    async (silent = false) => {
      if (!silent) setRefreshing(true);
      try {
        const res = await api.getNotifications();
        const list = res.notifications || [];
        setItems(list);
        onUnreadCountChanged?.(list.filter((n) => !n.is_read).length);
      } catch {
      } finally {
        setLoading(false);
        setRefreshing(false);
      }
    },
    [onUnreadCountChanged]
  );

  useEffect(() => {
    load(true);
  }, [load]);

  const targetByUsername = useMemo(() => {
    const map = new Map<string, Target>();
    for (const tgt of targets) {
      map.set((tgt.username || '').toLowerCase(), tgt);
    }
    return map;
  }, [targets]);

  const enriched = useMemo(() => {
    return items.map((item) => {
      const spec = resolveEventVisual(item.event_type, language, {
        hintText: `${item.title} ${item.body}`,
      });
      const tsMs = normalizeEpochMs(item.timestamp);
      return { item, spec, tsMs };
    });
  }, [items, language]);

  const counts = useMemo(() => {
    let unread = 0;
    let activity = 0;
    let profile = 0;
    let privacy = 0;
    let today = 0;
    const now = new Date();
    const startOfToday = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();

    for (const entry of enriched) {
      if (!entry.item.is_read) unread++;
      if (entry.tsMs >= startOfToday) today++;
      if (entry.spec.category === 'activity') activity++;
      else if (entry.spec.category === 'profile') profile++;
      else if (entry.spec.category === 'privacy') privacy++;
    }
    return { all: enriched.length, unread, activity, profile, privacy, today };
  }, [enriched]);

  const visible = useMemo(() => {
    const q = searchQuery.trim().toLowerCase();
    return enriched.filter(({ item, spec }) => {
      if (filter === 'unread' && item.is_read) return false;
      if (filter === 'activity' && spec.category !== 'activity') return false;
      if (filter === 'profile' && spec.category !== 'profile') return false;
      if (filter === 'privacy' && spec.category !== 'privacy') return false;
      if (q) {
        const hay = `${item.username} ${item.title} ${item.body} ${spec.badgeText}`.toLowerCase();
        if (!hay.includes(q)) return false;
      }
      return true;
    });
  }, [enriched, filter, searchQuery]);

  const grouped = useMemo(() => {
    const buckets: Array<{ key: string; label: string; entries: typeof visible }> = [];
    const map = new Map<string, { key: string; label: string; entries: typeof visible }>();
    for (const entry of visible) {
      const { key, label } = formatDateBucketLabel(entry.tsMs || entry.item.timestamp, language);
      let bucket = map.get(key);
      if (!bucket) {
        bucket = { key, label, entries: [] };
        map.set(key, bucket);
        buckets.push(bucket);
      }
      bucket.entries.push(entry);
    }
    return buckets;
  }, [visible, language]);

  const filterLabels: Record<NotifFilter, string> = {
    all: t.all,
    unread: t.notifications_unread,
    activity: language === 'az' ? 'Fəaliyyət' : language === 'ru' ? 'Активность' : language === 'tr' ? 'Etkinlik' : 'Activity',
    profile: language === 'az' ? 'Profil' : language === 'ru' ? 'Профиль' : language === 'tr' ? 'Profil' : 'Profile',
    privacy: language === 'az' ? 'Gizlilik' : language === 'ru' ? 'Приватность' : language === 'tr' ? 'Gizlilik' : 'Privacy',
  };

  const todayLabel =
    language === 'az' ? 'Bu gün' : language === 'ru' ? 'Сегодня' : language === 'tr' ? 'Bugün' : 'Today';
  const totalLabel =
    language === 'az' ? 'Cəmi bildiriş' : language === 'ru' ? 'Всего уведомлений' : language === 'tr' ? 'Toplam bildirim' : 'Total alerts';
  const searchPlaceholder =
    language === 'az' ? 'Bildiriş və ya @profil axtar' : language === 'ru' ? 'Поиск уведомлений или @профиля' : language === 'tr' ? 'Bildirim veya @profil ara' : 'Search alerts or @profile';

  const handleMarkRead = async (id: number) => {
    setItems((prev) => {
      const next = prev.map((it) => (it.id === id ? { ...it, is_read: true } : it));
      onUnreadCountChanged?.(next.filter((n) => !n.is_read).length);
      return next;
    });
    try {
      await api.markNotificationRead(id);
    } catch {
      load(true);
    }
  };

  const handleDelete = async (id: number) => {
    setItems((prev) => {
      const next = prev.filter((it) => it.id !== id);
      onUnreadCountChanged?.(next.filter((n) => !n.is_read).length);
      return next;
    });
    try {
      await api.deleteNotification(id);
    } catch {
      load(true);
    }
  };

  return (
    <div className="max-w-5xl mx-auto px-4 sm:px-6 lg:px-8 py-6 space-y-6 pb-20">
      {/* Page Header */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div className="space-y-1 min-w-0">
          <h1 className="text-2xl font-medium tracking-tight text-[var(--text-primary)]">
            {t.notifications_center}
          </h1>
          <p className="text-sm text-[var(--text-secondary)]">
            {language === 'az'
              ? 'Profillərdəki izləyici, hekayə, post və gizlilik dəyişikliklərinin xronoloji axını'
              : language === 'ru'
              ? 'Хронология изменений подписчиков, историй, постов и приватности'
              : language === 'tr'
              ? 'Takipçi, hikaye, gönderi ve gizlilik değişikliklerinin kronolojik akışı'
              : 'Chronological stream of follower, story, post, and privacy events'}
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2 shrink-0">
          <Button
            size="sm"
            variant="secondary"
            icon={<RefreshCw size={14} strokeWidth={1.6} className={refreshing ? 'animate-spin' : ''} />}
            onClick={() => load(false)}
            disabled={refreshing}
          >
            {t.check_now}
          </Button>
          <Button
            size="sm"
            variant="secondary"
            icon={<CheckCheck size={14} strokeWidth={1.6} />}
            disabled={counts.unread === 0}
            onClick={async () => {
              await api.markAllNotificationsRead();
              load(true);
            }}
          >
            {t.notifications_mark_all_read}
          </Button>
          <Button
            size="sm"
            variant="danger"
            icon={<Trash2 size={14} strokeWidth={1.6} />}
            disabled={items.length === 0}
            onClick={() => setConfirmClear(true)}
          >
            {t.clear}
          </Button>
          <button
            type="button"
            onClick={onOpenSettings}
            title={t.settings}
            aria-label={t.settings}
            className="w-8 h-8 rounded-lg bg-[var(--bg-surface)] border border-[var(--border-strong)] text-[var(--text-secondary)] hover:text-[var(--text-primary)] hover:bg-[var(--bg-subtle)] flex items-center justify-center transition-colors duration-150"
          >
            <Settings size={15} strokeWidth={1.6} />
          </button>
        </div>
      </div>

      {/* Compact Numeric Telemetry Strip */}
      <div className="grid grid-cols-3 gap-3">
        <div className="bg-[var(--bg-surface)] rounded-2xl px-4 py-3.5 border border-[var(--border-subtle)] shadow-[var(--shadow-card)]">
          <div className="text-xs text-[var(--text-muted)]">{t.notifications_unread}</div>
          <div className="mt-1 text-2xl font-medium tabular-nums text-[var(--accent)]">
            {counts.unread.toLocaleString()}
          </div>
        </div>
        <div className="bg-[var(--bg-surface)] rounded-2xl px-4 py-3.5 border border-[var(--border-subtle)] shadow-[var(--shadow-card)]">
          <div className="text-xs text-[var(--text-muted)]">{todayLabel}</div>
          <div className="mt-1 text-2xl font-medium tabular-nums text-[var(--text-primary)]">
            {counts.today.toLocaleString()}
          </div>
        </div>
        <div className="bg-[var(--bg-surface)] rounded-2xl px-4 py-3.5 border border-[var(--border-subtle)] shadow-[var(--shadow-card)]">
          <div className="text-xs text-[var(--text-muted)]">{totalLabel}</div>
          <div className="mt-1 text-2xl font-medium tabular-nums text-[var(--text-primary)]">
            {counts.all.toLocaleString()}
          </div>
        </div>
      </div>

      {/* Filter Bar + Search */}
      <div className="flex flex-col md:flex-row md:items-center justify-between gap-3">
        <div className="flex items-center gap-1.5 overflow-x-auto no-scrollbar pb-0.5">
          {(['all', 'unread', 'activity', 'profile', 'privacy'] as NotifFilter[]).map((key) => {
            const active = filter === key;
            const c = counts[key];
            return (
              <button
                key={key}
                type="button"
                onClick={() => setFilter(key)}
                className={`h-8 px-3 rounded-lg text-xs inline-flex items-center gap-1.5 shrink-0 border transition-[background-color,border-color,color] duration-150 ${
                  active
                    ? 'bg-[var(--bg-surface)] text-[var(--text-primary)] border-[var(--border-strong)] font-medium shadow-[var(--shadow-card)]'
                    : 'bg-transparent text-[var(--text-secondary)] border-transparent hover:bg-[var(--bg-subtle)]/70 hover:text-[var(--text-primary)]'
                }`}
              >
                <span>{filterLabels[key]}</span>
                <span
                  className={`font-mono text-[11px] tabular-nums ${
                    active ? 'text-[var(--accent)]' : 'text-[var(--text-muted)]'
                  }`}
                >
                  {c}
                </span>
              </button>
            );
          })}
        </div>

        <div className="relative w-full md:w-64 shrink-0">
          <Search
            size={14}
            strokeWidth={1.6}
            className="absolute left-3 top-1/2 -translate-y-1/2 text-[var(--text-muted)] pointer-events-none"
          />
          <input
            type="text"
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            placeholder={searchPlaceholder}
            className="w-full h-9 bg-[var(--bg-surface)] border border-[var(--border-subtle)] focus:border-[var(--accent)] rounded-lg pl-9 pr-3 text-xs text-[var(--text-primary)] placeholder:text-[var(--text-muted)] focus:outline-none transition-colors duration-150"
          />
        </div>
      </div>

      {/* Grouped Notification List */}
      {loading ? (
        <div className="space-y-3">
          {[0, 1, 2, 3].map((i) => (
            <div key={i} className="h-24 rounded-2xl border border-[var(--border-subtle)] skeleton-box" />
          ))}
        </div>
      ) : grouped.length === 0 ? (
        <div className="bg-[var(--bg-surface)] rounded-2xl py-16 px-6 text-center border border-[var(--border-subtle)] space-y-2.5">
          <div className="w-11 h-11 rounded-xl bg-[var(--bg-subtle)] border border-[var(--border-subtle)] flex items-center justify-center mx-auto">
            <Bell size={20} strokeWidth={1.5} className="text-[var(--text-muted)]" />
          </div>
          <p className="text-sm font-medium text-[var(--text-primary)]">{t.notifications_empty}</p>
          <p className="text-xs text-[var(--text-muted)] max-w-sm mx-auto">
            {searchQuery.trim()
              ? language === 'az'
                ? 'Axtarış meyarına uyğun bildiriş tapılmadı'
                : 'No alerts matched this filter'
              : language === 'az'
              ? 'İzlənilən profillərdə dəyişiklik aşkarlandıqda burada ikonlar və detallarla görünəcək'
              : 'Detected profile changes will appear here with event icons and details'}
          </p>
        </div>
      ) : (
        <div className="space-y-6">
          {grouped.map((bucket) => (
            <section key={bucket.key} className="space-y-2.5">
              <div className="flex items-center gap-3 px-1">
                <h2 className="text-xs font-medium text-[var(--text-muted)] shrink-0">
                  {bucket.label}
                </h2>
                <div className="h-px flex-1 bg-[var(--border-subtle)]" />
                <span className="font-mono text-[11px] tabular-nums text-[var(--text-muted)] shrink-0">
                  {bucket.entries.length}
                </span>
              </div>

              <div className="space-y-2">
                {bucket.entries.map(({ item: n, spec, tsMs }) => {
                  const tone = TONE_CLASSES[spec.tone];
                  const isUnread = !n.is_read;
                  const cleanUser = (n.username || '').replace(/^@/, '').trim();
                  const matchedTarget = cleanUser ? targetByUsername.get(cleanUser.toLowerCase()) : undefined;
                  const exactTime = tsMs
                    ? new Date(tsMs).toLocaleString(locale, {
                        day: '2-digit',
                        month: '2-digit',
                        year: 'numeric',
                        hour: '2-digit',
                        minute: '2-digit',
                      })
                    : n.timestamp;

                  return (
                    <article
                      key={n.id}
                      onClick={() => {
                        if (isUnread) handleMarkRead(n.id);
                        if (cleanUser && onOpenTarget) {
                          onOpenTarget(cleanUser, spec.profileTab);
                        }
                      }}
                      className={`cv-auto group relative rounded-2xl border overflow-hidden transition-[border-color,background-color] duration-150 cursor-pointer flex items-stretch ${
                        isUnread
                          ? `bg-[var(--bg-surface)] ${tone.borderUnread} hover:border-[var(--border-strong)]`
                          : 'bg-[var(--bg-surface)]/80 border-[var(--border-subtle)] hover:border-[var(--border-strong)]'
                      }`}
                    >
                      {/* Left Semantic Accent Bar */}
                      <div
                        className={`w-[3px] shrink-0 transition-opacity duration-150 ${tone.bar} ${
                          isUnread ? 'opacity-100' : 'opacity-25'
                        }`}
                      />

                      <div className="flex-1 min-w-0 p-4 flex items-start gap-3.5">
                        {/* Semantic Event Icon Tile */}
                        <EventIconBadge spec={spec} highlighted={isUnread} size="md" />

                        {/* Main Content Column */}
                        <div className="flex-1 min-w-0 space-y-1.5">
                          <div className="flex flex-wrap items-center gap-1.5">
                            {cleanUser && (
                              <span className="inline-flex items-center gap-1.5 px-2 py-0.5 rounded-md bg-[var(--bg-subtle)] border border-[var(--border-subtle)] text-xs font-medium text-[var(--text-primary)]">
                                {matchedTarget?.profile_pic_path && !brokenAvatars[matchedTarget.id] ? (
                                  <img
                                    src={
                                      matchedTarget.profile_pic_path.startsWith('/')
                                        ? matchedTarget.profile_pic_path
                                        : `/${matchedTarget.profile_pic_path}`
                                    }
                                    alt=""
                                    onError={() =>
                                      setBrokenAvatars((prev) =>
                                        prev[matchedTarget.id] ? prev : { ...prev, [matchedTarget.id]: true }
                                      )
                                    }
                                    className="w-3.5 h-3.5 rounded-full object-cover shrink-0"
                                  />
                                ) : (
                                  <User size={11} strokeWidth={1.6} className="text-[var(--text-muted)] shrink-0" />
                                )}
                                <span>@{cleanUser}</span>
                              </span>
                            )}

                            <span
                              className={`inline-flex items-center px-2 py-0.5 rounded-md text-[11px] font-medium border ${tone.badge}`}
                            >
                              {spec.badgeText}
                            </span>

                            {isUnread && (
                              <span
                                className="w-1.5 h-1.5 rounded-full bg-[var(--accent)] shrink-0"
                                title={t.notifications_unread}
                              />
                            )}

                            <span
                              title={exactTime}
                              className="ml-auto font-mono text-[11px] tabular-nums text-[var(--text-muted)] shrink-0"
                            >
                              {formatRelativeTime(tsMs || n.timestamp, language)}
                            </span>
                          </div>

                          <h3
                            className={`text-sm leading-snug ${
                              isUnread
                                ? 'font-medium text-[var(--text-primary)]'
                                : 'font-normal text-[var(--text-primary)]/85'
                            }`}
                          >
                            {n.title}
                          </h3>

                          {n.body && (
                            <p className="text-xs text-[var(--text-secondary)] leading-relaxed break-words">
                              {n.body}
                            </p>
                          )}

                          <div className="pt-0.5 flex items-center justify-between gap-2 text-[11px] text-[var(--text-muted)]">
                            <span className="font-mono tabular-nums">{exactTime}</span>
                            {cleanUser && onOpenTarget && (
                              <span className="inline-flex items-center gap-0.5 text-[var(--accent)] opacity-0 group-hover:opacity-100 transition-opacity duration-150">
                                <span>@{cleanUser}</span>
                                <ArrowUpRight size={12} strokeWidth={1.6} />
                              </span>
                            )}
                          </div>
                        </div>

                        {/* Action Column */}
                        <div
                          className="flex flex-col sm:flex-row items-center gap-1 shrink-0"
                          onClick={(e) => e.stopPropagation()}
                        >
                          <button
                            type="button"
                            disabled={!isUnread}
                            onClick={() => handleMarkRead(n.id)}
                            title={isUnread ? t.notifications_mark_all_read : ''}
                            aria-label="Mark read"
                            className={`w-8 h-8 rounded-lg border flex items-center justify-center transition-colors duration-150 ${
                              isUnread
                                ? 'bg-[var(--accent-soft)] border-[var(--accent)]/30 text-[var(--accent)] hover:bg-[var(--accent)] hover:text-white'
                                : 'bg-emerald-500/10 border-emerald-500/20 text-emerald-600 dark:text-[#4cc38a] cursor-default'
                            }`}
                          >
                            <Check size={14} strokeWidth={1.8} />
                          </button>
                          <button
                            type="button"
                            onClick={() => handleDelete(n.id)}
                            title={t.delete}
                            aria-label={t.delete}
                            className="w-8 h-8 rounded-lg border border-transparent text-[var(--text-muted)] hover:text-rose-500 hover:bg-rose-500/10 hover:border-rose-500/20 flex items-center justify-center transition-colors duration-150"
                          >
                            <Trash2 size={14} strokeWidth={1.6} />
                          </button>
                        </div>
                      </div>
                    </article>
                  );
                })}
              </div>
            </section>
          ))}
        </div>
      )}

      <ConfirmDialog
        isOpen={confirmClear}
        title={t.clear}
        description={
          language === 'az'
            ? 'Bütün bildiriş tarixçəsi silinəcək. Davam etmək istəyirsiniz?'
            : 'All notifications will be permanently cleared. Continue?'
        }
        confirmLabel={t.clear}
        cancelLabel={t.cancel}
        destructive
        onConfirm={async () => {
          setConfirmClear(false);
          await api.clearNotifications();
          load(true);
        }}
        onCancel={() => setConfirmClear(false)}
      />
    </div>
  );
};
