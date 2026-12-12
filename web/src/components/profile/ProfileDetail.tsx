import React, { useState, useEffect, useCallback, useMemo } from 'react';
import {
  Target,
  ChangeLog,
  ArchivedMedia,
  DownloadItem,
  TargetPoolConfig,
  TargetPoolOverrideMode,
  RepostRecord,
  PostComment,
} from '../../types';
import { api } from '../../api/client';
import { Card } from '../common/Card';
import { StatusBadge } from '../common/StatusBadge';
import { Button } from '../common/Button';
import { SegmentedControl } from '../common/SegmentedControl';
import { ConfirmDialog } from '../common/ConfirmDialog';
import { SkeletonTimeline } from '../common/Skeleton';
import { TimelineView } from './TimelineView';
import { MediaGallery } from './MediaGallery';
import { AvatarHistoryModal } from './AvatarHistoryModal';
import { FollowersModal } from './FollowersModal';
import { FollowerGrowthChart } from './FollowerGrowthChart';
import { ActivityHeatmap } from './ActivityHeatmap';
import { HighlightCirclesRow } from './HighlightCirclesRow';
import { InstagramStoryViewerModal } from './InstagramStoryViewerModal';
import { RepostsGallery } from './RepostsGallery';
import { CommentsAnalyzerSection } from './CommentsAnalyzerSection';
import { AccountCardModal } from './AccountCardModal';
import { useWebSocket } from '../../hooks/useWebSocket';
import { useI18n } from '../../i18n';
import {
  RefreshCw,
  Zap,
  Trash2,
  User,
  SlidersHorizontal,
  AlertCircle,
  CheckCircle2,
  RotateCcw,
  Key,
  Download,
  Pause,
  Play,
  Clock,
} from 'lucide-react';
import {
  IGBackChevronIcon,
  IGNametagQrIcon,
  IGPostsGridIcon,
  IGCommentBubbleIcon,
  IGRepostsIcon,
  IGArchiveHistoryIcon,
} from '../icons/InstagramIcons';

type ProfileDetailTab = 'gallery' | 'comments' | 'reposts' | 'timeline';

interface ProfileDetailProps {
  target: Target;
  initialTab?: ProfileDetailTab;
  onBack: () => void;
  onOpenSettings: () => void;
  onOpenDownloads?: () => void;
  onTargetUpdated: () => void;
}

export const ProfileDetail: React.FC<ProfileDetailProps> = ({
  target,
  initialTab = 'gallery',
  onBack,
  onOpenSettings,
  onOpenDownloads,
  onTargetUpdated,
}) => {
  const { language, t } = useI18n();
  const [activeTab, setActiveTab] = useState<ProfileDetailTab>(initialTab);
  const [logs, setLogs] = useState<ChangeLog[]>([]);
  const [media, setMedia] = useState<ArchivedMedia[]>([]);
  const [comments, setComments] = useState<PostComment[]>([]);
  const [reposts, setReposts] = useState<RepostRecord[]>([]);
  const [repostsEnabled, setRepostsEnabled] = useState(true);
  const [syncingReposts, setSyncingReposts] = useState(false);
  const [pool, setPool] = useState<TargetPoolConfig | null>(null);
  const [loadingData, setLoadingData] = useState(true);
  const [hasSession, setHasSession] = useState(true);
  const [gatewayOperational, setGatewayOperational] = useState(false);
  const [gatewayAudienceEnabled, setGatewayAudienceEnabled] = useState(false);
  const [isArchiving, setIsArchiving] = useState(false);
  const [syncingTrigger, setSyncingTrigger] = useState(false);
  const [targetDownloads, setTargetDownloads] = useState<DownloadItem[]>([]);
  const [showPoolPanel, setShowPoolPanel] = useState(false);
  const [refreshing, setRefreshing] = useState(false);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [feedback, setFeedback] = useState<{ kind: 'ok' | 'err'; text: string } | null>(null);
  const [isAvatarModalOpen, setIsAvatarModalOpen] = useState(false);
  const [isAccountCardOpen, setIsAccountCardOpen] = useState(false);
  const [followersModalTab, setFollowersModalTab] = useState<'followers' | 'following' | 'changes' | null>(null);
  const [activeStoryGroup, setActiveStoryGroup] = useState<{ title: string; items: ArchivedMedia[] } | null>(null);

  const showToast = useCallback((kind: 'ok' | 'err', text: string) => {
    setFeedback({ kind, text });
    window.setTimeout(() => {
      setFeedback((prev) => (prev?.text === text ? null : prev));
    }, 4500);
  }, []);

  const loadDownloadsState = useCallback(async () => {
    try {
      const res = await api.getDownloads();
      setIsArchiving((res.archiving_targets || []).includes(target.id));
      setTargetDownloads(res.items.filter((it) => it.target_id === target.id));
    } catch {}
  }, [target.id]);

  const loadReposts = useCallback(async () => {
    try {
      const list = await api.getTargetReposts(target.id);
      setReposts(list);
    } catch {}
  }, [target.id]);

  const loadComments = useCallback(async () => {
    try {
      const list = await api.getTargetComments(target.id);
      setComments(list);
    } catch {}
  }, [target.id]);

  const loadData = useCallback(async () => {
    try {
      const [l, m, cm, rp, p, s, gw] = await Promise.all([
        api.getLogs(target.id),
        api.getMedia(target.id),
        api.getTargetComments(target.id).catch(() => [] as PostComment[]),
        api.getTargetReposts(target.id).catch(() => [] as RepostRecord[]),
        api.getTargetPool(target.id).catch(() => null),
        api.getSettings().catch(() => null),
        api.getGatewayStatus().catch(() => null),
      ]);
      setLogs(l);
      setMedia(m);
      setComments(cm);
      setReposts(rp);
      if (p) setPool(p);
      if (s) {
        setHasSession(Boolean(s.has_session_cookie));
        setRepostsEnabled(s.reposts_enabled ?? true);
      }
      if (gw) {
        setGatewayOperational(Boolean(gw.is_operational));
        setGatewayAudienceEnabled(Boolean(gw.is_operational) && (gw.features?.audience ?? true));
      }
    } catch (e: any) {
      showToast('err', e?.message || t.toast_check_failed);
    } finally {
      setLoadingData(false);
    }
  }, [target.id, showToast, t.toast_check_failed]);

  useEffect(() => {
    setActiveTab(initialTab);
  }, [target.id, initialTab]);

  useEffect(() => {
    setLoadingData(true);
    loadData();
    loadDownloadsState();
  }, [loadData, loadDownloadsState]);

  const downloadMap = useMemo(() => {
    const map: Record<string, DownloadItem> = {};
    for (const item of targetDownloads) {
      map[item.id] = item;
    }
    return map;
  }, [targetDownloads]);

  const activeDownloadsCount = useMemo(
    () => targetDownloads.filter((it) => it.status === 'downloading' || it.status === 'queued').length,
    [targetDownloads]
  );

  // Live auto-reconnecting WebSocket updates for this target
  useWebSocket((msg) => {
    if (msg.target_id && msg.target_id !== target.id) return;
    if (msg.type === 'archive_started') {
      setIsArchiving(true);
    } else if (msg.type === 'archive_completed') {
      setIsArchiving(false);
      loadData();
      loadDownloadsState();
      onTargetUpdated();
    } else if (
      msg.type === 'media_discovered' ||
      msg.type === 'media_updated' ||
      msg.type === 'repost_added' ||
      msg.type === 'repost_vanished' ||
      msg.type === 'comments_synced'
    ) {
      loadData();
      loadDownloadsState();
    } else if (msg.type === 'download_update') {
      loadDownloadsState();
    }
  });

  // Fallback polling while archiving or active downloads are in flight
  useEffect(() => {
    if (!isArchiving && activeDownloadsCount === 0) return;
    const timer = window.setInterval(() => {
      loadData();
      loadDownloadsState();
    }, 2000);
    return () => window.clearInterval(timer);
  }, [isArchiving, activeDownloadsCount, loadData, loadDownloadsState]);

  const handleSyncMedia = async () => {
    if (syncingTrigger) return;
    setSyncingTrigger(true);
    setIsArchiving(true);
    try {
      await api.syncTargetMedia(target.id);
      await loadDownloadsState();
      showToast('ok', t.downloads_syncing_posts);
    } catch (e: any) {
      setIsArchiving(false);
      showToast('err', `${t.toast_check_failed}: ${e?.message || ''}`);
    } finally {
      setSyncingTrigger(false);
    }
  };

  const handleSyncReposts = async () => {
    if (syncingReposts) return;
    setSyncingReposts(true);
    try {
      await api.syncTargetReposts(target.id);
      await loadReposts();
      showToast('ok', t.reposts_sync_done);
    } catch (e: any) {
      showToast('err', `${t.toast_check_failed}: ${e?.message || ''}`);
    } finally {
      setSyncingReposts(false);
    }
  };

  const handleCheckNow = async () => {
    setRefreshing(true);
    try {
      await api.checkNow(target.id);
      await loadData();
      onTargetUpdated();
      showToast('ok', `@${target.username} ${t.toast_target_updated}`);
    } catch (e: any) {
      showToast('err', `${t.toast_check_failed}: ${e?.message || ''}`);
    } finally {
      setRefreshing(false);
    }
  };

  const handleToggleTurbo = async () => {
    try {
      await api.toggleTurbo(target.id, !target.turbo_mode);
      onTargetUpdated();
    } catch (e: any) {
      showToast('err', e?.message || t.toast_check_failed);
    }
  };

  const handleToggleStatus = async () => {
    try {
      const next = target.status === 'paused' ? 'active' : 'paused';
      await api.setTargetStatus(target.id, next);
      onTargetUpdated();
    } catch (e: any) {
      showToast('err', e?.message || t.toast_check_failed);
    }
  };

  const handleSetInterval = async (secs: number) => {
    try {
      await api.setTargetInterval(target.id, secs);
      onTargetUpdated();
    } catch (e: any) {
      showToast('err', e?.message || t.toast_check_failed);
    }
  };

  const handleSetPolicies = async (patch: {
    session_policy?: 'auto' | 'use_session' | 'no_session';
    api_gateway_policy?: 'global' | 'fallback' | 'priority' | 'off';
  }) => {
    try {
      await api.setTargetPolicies(target.id, patch);
      onTargetUpdated();
      showToast('ok', t.toast_pool_updated);
    } catch (e: any) {
      showToast('err', e?.message || t.toast_check_failed);
    }
  };

  const handleSavePool = async (patch: Partial<TargetPoolConfig>) => {
    const next = {
      override_mode: pool?.override_mode ?? 'GLOBAL',
      custom_threshold: pool?.custom_threshold ?? 50,
      custom_percent: pool?.custom_percent ?? 0.5,
      custom_digest_minutes: pool?.custom_digest_minutes ?? -1,
      custom_cooldown_minutes: pool?.custom_cooldown_minutes ?? -1,
      ...patch,
    };
    try {
      const updated = await api.updateTargetPool(target.id, next);
      setPool(updated);
      showToast('ok', t.toast_pool_updated);
    } catch (e: any) {
      showToast('err', e?.message || t.toast_check_failed);
    }
  };

  const handleFlushPool = async () => {
    try {
      const updated = await api.flushTargetPool(target.id);
      setPool(updated);
      showToast('ok', t.toast_pool_flushed);
    } catch (e: any) {
      showToast('err', e?.message || t.toast_check_failed);
    }
  };

  const handleDeleteMediaItem = async (item: ArchivedMedia) => {
    try {
      await api.deleteMediaItem(target.id, item.id);
      setMedia((prev) => prev.filter((m) => m.id !== item.id));
      setActiveStoryGroup((prev) =>
        prev ? { ...prev, items: prev.items.filter((m) => m.id !== item.id) } : null
      );
      showToast('ok', t.delete_from_storage);
    } catch (e: any) {
      showToast('err', e?.message || t.toast_check_failed);
    }
  };

  const handleDeleteConfirmed = async () => {
    setConfirmDelete(false);
    try {
      await api.deleteTarget(target.id);
      onBack();
      onTargetUpdated();
    } catch (e: any) {
      showToast('err', e?.message || t.toast_check_failed);
    }
  };

  const isProfileIncomplete =
    target.id.startsWith('usr_') &&
    (target.followers_count || 0) === 0 &&
    (target.following_count || 0) === 0 &&
    target.media_count === 0;

  const activeStories = useMemo(() => media.filter((m) => m.media_type === 'story'), [media]);
  const archivedPostCount = useMemo(
    () => media.filter((m) => m.media_type === 'post' || m.media_type === 'reel').length,
    [media]
  );
  const hasGatewayOperational =
    gatewayOperational && (target.api_gateway_policy || 'global') !== 'off';
  const hasGatewayAudience =
    gatewayAudienceEnabled && (target.api_gateway_policy || 'global') !== 'off';
  const needsSessionForExtras =
    !loadingData &&
    !hasSession &&
    !hasGatewayOperational &&
    (target.session_policy || 'auto') !== 'no_session' &&
    !isProfileIncomplete &&
    ((target.latest_story_at || 0) > 0 || target.media_count > 12 || media.filter((m) => m.media_type === 'highlight').length === 0);

  const policyLabels = useMemo(() => {
    if (language === 'az') {
      return {
        sessionTitle: 'Sessiya siyasəti',
        apiTitle: 'Bulud API siyasəti',
        auto: 'Avto',
        useSession: 'Sessiya ilə',
        noSession: 'Sessiyasız',
        global: 'Qlobal',
        fallback: 'Ehtiyat',
        priority: 'Prioritet',
        off: 'Sönülü',
      };
    }
    if (language === 'ru') {
      return {
        sessionTitle: 'Политика сессии',
        apiTitle: 'Политика облачного API',
        auto: 'Авто',
        useSession: 'С сессией',
        noSession: 'Без сессии',
        global: 'Глобально',
        fallback: 'Резерв',
        priority: 'Приоритет',
        off: 'Выкл',
      };
    }
    if (language === 'tr') {
      return {
        sessionTitle: 'Oturum politikası',
        apiTitle: 'Bulut API politikası',
        auto: 'Oto',
        useSession: 'Oturumlu',
        noSession: 'Oturumsuz',
        global: 'Genel',
        fallback: 'Yedek',
        priority: 'Öncelikli',
        off: 'Kapalı',
      };
    }
    return {
      sessionTitle: 'Session Policy',
      apiTitle: 'Cloud API Policy',
      auto: 'Auto',
      useSession: 'Use Session',
      noSession: 'No Session',
      global: 'Global',
      fallback: 'Fallback',
      priority: 'Priority',
      off: 'Off',
    };
  }, [language]);

  return (
    <div className="pb-20">
      <header className="static lg:sticky lg:top-0 z-20 bg-[var(--bg-canvas)] border-b border-[var(--border-subtle)]">
        <div className="max-w-5xl mx-auto px-4 sm:px-6 lg:px-8 h-16 flex items-center justify-between gap-3">
          <div className="flex items-center gap-3 min-w-0">
            <button
              type="button"
              onClick={onBack}
              className="w-9 h-9 rounded-xl bg-[var(--bg-surface)] border border-[var(--border-subtle)] text-[var(--text-secondary)] hover:text-[var(--text-primary)] hover:border-[var(--border-strong)] flex items-center justify-center active:scale-95 transition-[color,border-color,transform] duration-150 shrink-0"
              aria-label={t.back}
            >
              <IGBackChevronIcon size={18} strokeWidth={2} />
            </button>
            <div className="min-w-0">
              <h1 className="text-base font-semibold text-[var(--text-primary)] truncate">
                @{target.username}
              </h1>
              <p className="text-xs text-[var(--text-muted)] truncate">
                {target.full_name || t.no_name}
              </p>
            </div>
          </div>

          <div className="flex items-center gap-1.5 shrink-0">
            <button
              type="button"
              onClick={handleToggleStatus}
              className={`w-9 h-9 rounded-xl border flex items-center justify-center active:scale-95 transition-colors duration-150 ${
                target.status === 'paused'
                  ? 'bg-amber-500/15 border-amber-500/30 text-amber-600 dark:text-amber-400'
                  : 'bg-[var(--bg-surface)] border-[var(--border-subtle)] text-[var(--text-secondary)] hover:text-[var(--text-primary)]'
              }`}
              title={target.status === 'paused' ? t.status_active : t.status_paused}
              aria-label={target.status === 'paused' ? t.status_active : t.status_paused}
            >
              {target.status === 'paused' ? <Play size={14} strokeWidth={1.75} /> : <Pause size={14} strokeWidth={1.75} />}
            </button>

            <Button
              variant={target.turbo_mode ? 'primary' : 'secondary'}
              size="sm"
              icon={<Zap size={14} strokeWidth={1.75} />}
              onClick={handleToggleTurbo}
            >
              <span className="hidden sm:inline">
                {target.turbo_mode ? t.turbo_active : t.turbo_mode}
              </span>
            </Button>

            <button
              type="button"
              onClick={() => setIsAccountCardOpen(true)}
              className="w-9 h-9 rounded-xl bg-[var(--bg-surface)] border border-[var(--border-subtle)] text-[var(--text-secondary)] hover:text-[#0095F6] hover:border-[var(--border-strong)] flex items-center justify-center active:scale-95 transition-[color,border-color,transform] duration-150"
              title={language === 'az' ? 'Hesab Kartı' : language === 'tr' ? 'Hesap Kartı' : language === 'ru' ? 'Карточка аккаунта' : 'Account Card'}
              aria-label="Account Card"
            >
              <IGNametagQrIcon size={16} strokeWidth={1.85} />
            </button>

            <button
              type="button"
              onClick={() => setShowPoolPanel((v) => !v)}
              className={`w-9 h-9 rounded-xl border flex items-center justify-center active:scale-95 transition-[background-color,border-color,color,transform] duration-150 ${
                showPoolPanel
                  ? 'bg-[#0C7FF2] text-white border-[#0C7FF2]'
                  : 'bg-[var(--bg-surface)] border-[var(--border-subtle)] text-[var(--text-secondary)] hover:text-[var(--text-primary)] hover:border-[var(--border-strong)]'
              }`}
              title={t.batch_override_title}
              aria-label={t.batch_override_title}
            >
              <SlidersHorizontal size={15} strokeWidth={1.75} />
            </button>

            <button
              type="button"
              onClick={handleCheckNow}
              disabled={refreshing}
              className="w-9 h-9 rounded-xl bg-[var(--bg-surface)] border border-[var(--border-subtle)] text-[var(--text-secondary)] hover:text-[#0C7FF2] dark:hover:text-[#58A6FF] hover:border-[var(--border-strong)] disabled:opacity-45 flex items-center justify-center active:scale-95 transition-[color,border-color,transform] duration-150"
              title={t.check_now}
              aria-label={t.check_now}
            >
              <RefreshCw size={15} strokeWidth={1.75} className={refreshing ? 'animate-spin text-[#0C7FF2]' : ''} />
            </button>

            <button
              type="button"
              onClick={() => setConfirmDelete(true)}
              className="w-9 h-9 rounded-xl bg-rose-500/10 border border-rose-500/20 text-rose-600 dark:text-rose-400 hover:bg-rose-500/15 flex items-center justify-center active:scale-95 transition-[background-color,transform] duration-150"
              title={t.delete}
              aria-label={t.delete}
            >
              <Trash2 size={15} strokeWidth={1.75} />
            </button>
          </div>
        </div>
      </header>

      <div className="max-w-5xl mx-auto px-4 sm:px-6 lg:px-8 pt-6 space-y-5">
        {feedback && (
          <div
            role="status"
            className={`rounded-xl px-4 py-3 text-xs font-medium flex items-center gap-2.5 border animate-toast ${
              feedback.kind === 'ok'
                ? 'bg-emerald-500/10 text-emerald-700 dark:text-emerald-400 border-emerald-500/20'
                : 'bg-rose-500/10 text-rose-600 dark:text-rose-400 border-rose-500/20'
            }`}
          >
            {feedback.kind === 'ok' ? (
              <CheckCircle2 size={15} strokeWidth={1.75} className="shrink-0" />
            ) : (
              <AlertCircle size={15} strokeWidth={1.75} className="shrink-0" />
            )}
            <span className="flex-1">{feedback.text}</span>
          </div>
        )}

        {isProfileIncomplete && (
          <div className="rounded-2xl p-4 bg-amber-500/10 border border-amber-500/25 flex flex-col sm:flex-row sm:items-center justify-between gap-3">
            <div className="flex items-start gap-2.5 text-xs text-amber-800 dark:text-amber-300 leading-relaxed">
              <AlertCircle size={16} strokeWidth={1.75} className="shrink-0 mt-0.5" />
              <span>{t.profile_incomplete_notice}</span>
            </div>
            <Button
              type="button"
              size="sm"
              variant="secondary"
              icon={<Key size={14} strokeWidth={1.75} />}
              onClick={onOpenSettings}
              className="shrink-0"
            >
              {t.open_session_settings}
            </Button>
          </div>
        )}

        {needsSessionForExtras && (
          <div className="rounded-2xl p-3.5 bg-amber-500/10 border border-amber-500/25 flex flex-col sm:flex-row sm:items-center justify-between gap-3">
            <div className="flex items-start gap-2.5 text-xs text-amber-800 dark:text-amber-300 leading-relaxed">
              <Key size={15} strokeWidth={1.75} className="shrink-0 mt-0.5" />
              <span>{t.story_highlight_session_notice}</span>
            </div>
            <Button
              type="button"
              size="sm"
              variant="secondary"
              icon={<Key size={13} strokeWidth={1.75} />}
              onClick={onOpenSettings}
              className="shrink-0"
            >
              {t.open_session_settings}
            </Button>
          </div>
        )}

        {/* Profile Overview Card */}
        <Card className="space-y-4">
          <div className="flex items-center gap-4">
            <button
              type="button"
              onClick={() =>
                activeStories.length > 0
                  ? setActiveStoryGroup({ title: t.active_stories, items: activeStories })
                  : setIsAvatarModalOpen(true)
              }
              className={`w-16 h-16 rounded-full shrink-0 transition-transform duration-150 active:scale-95 ${
                activeStories.length > 0
                  ? 'p-[2px] bg-gradient-to-tr from-[#F59E0B] via-[#E1306C] to-[#833AB4]'
                  : 'border border-[var(--border-strong)] hover:border-[#0C7FF2]'
              }`}
              title={activeStories.length > 0 ? t.active_stories : t.avatar_history}
            >
              <div className="w-full h-full rounded-full bg-[var(--bg-subtle)] overflow-hidden flex items-center justify-center p-[2px] bg-[var(--bg-surface)]">
                {target.profile_pic_path ? (
                  <img
                    src={target.profile_pic_path.startsWith('/') ? target.profile_pic_path : `/${target.profile_pic_path}`}
                    alt={target.username}
                    className="w-full h-full object-cover rounded-full"
                  />
                ) : (
                  <User size={24} strokeWidth={1.75} className="text-[var(--text-muted)]" />
                )}
              </div>
            </button>
            <div className="flex-1 min-w-0">
              <div className="flex items-center gap-2 flex-wrap">
                <h2 className="text-lg font-semibold text-[var(--text-primary)] truncate">
                  @{target.username}
                </h2>
                <StatusBadge status={target.is_private ? 'private' : 'public'} />
                {activeStories.length > 0 && (
                  <button
                    type="button"
                    onClick={() => setActiveStoryGroup({ title: t.active_stories, items: activeStories })}
                    className="text-[11px] font-medium px-2 py-0.5 rounded-md bg-pink-500/12 text-pink-600 dark:text-pink-400 border border-pink-500/25 hover:bg-pink-500/20 transition-colors duration-150"
                  >
                    {t.story_badge} ({activeStories.length})
                  </button>
                )}
                <button
                  type="button"
                  onClick={() => setIsAccountCardOpen(true)}
                  className="inline-flex items-center gap-1 text-[11px] font-medium px-2 py-0.5 rounded-md bg-[var(--bg-subtle)] text-[var(--text-secondary)] hover:text-[var(--text-primary)] border border-[var(--border-subtle)] transition-colors duration-150"
                >
                  <IGNametagQrIcon size={12} strokeWidth={1.85} />
                  <span>{language === 'az' ? 'Hesab Kartı' : language === 'tr' ? 'Hesap Kartı' : language === 'ru' ? 'Карточка' : 'Account Card'}</span>
                </button>
                {pool && pool.override_mode !== 'GLOBAL' && (
                  <button
                    type="button"
                    onClick={() => setShowPoolPanel(true)}
                    className="text-[11px] font-medium px-2 py-0.5 rounded-lg bg-[var(--accent-soft)] text-[#0C7FF2] dark:text-[#58A6FF]"
                  >
                    {pool.override_mode}
                  </button>
                )}
              </div>
              <p className="text-xs text-[var(--text-secondary)] mt-0.5">
                {target.full_name || t.no_name}
              </p>
            </div>
          </div>

          {target.biography && (
            <p className="text-xs text-[var(--text-secondary)] whitespace-pre-line leading-relaxed bg-[var(--bg-subtle)] p-3.5 rounded-xl border border-[var(--border-subtle)]">
              {target.biography}
            </p>
          )}

          {/* 4 Balanced Tabular Stat Tiles: Followers, Following, Posts, Archived */}
          <div className="grid grid-cols-2 sm:grid-cols-4 gap-2.5 pt-3 border-t border-[var(--border-subtle)]">
            <button
              type="button"
              onClick={() => setFollowersModalTab('followers')}
              className="min-h-[82px] flex flex-col items-center justify-center bg-[var(--bg-subtle)] hover:border-[#0C7FF2] px-3 py-3 rounded-xl border border-[var(--border-subtle)] text-center transition-colors duration-150 active:scale-[0.98]"
            >
              <div className="text-lg font-semibold text-[var(--text-primary)] tabular-nums">
                {(target.followers_count || 0).toLocaleString()}
              </div>
              <div className="text-[11px] font-medium text-[#0C7FF2] dark:text-[#58A6FF] mt-0.5 truncate max-w-full">
                {t.followers}
              </div>
            </button>
            <button
              type="button"
              onClick={() => setFollowersModalTab('following')}
              className="min-h-[82px] flex flex-col items-center justify-center bg-[var(--bg-subtle)] hover:border-[#0C7FF2] px-3 py-3 rounded-xl border border-[var(--border-subtle)] text-center transition-colors duration-150 active:scale-[0.98]"
            >
              <div className="text-lg font-semibold text-[var(--text-primary)] tabular-nums">
                {(target.following_count || 0).toLocaleString()}
              </div>
              <div className="text-[11px] font-medium text-[#0C7FF2] dark:text-[#58A6FF] mt-0.5 truncate max-w-full">
                {t.following}
              </div>
            </button>
            <div className="min-h-[82px] flex flex-col items-center justify-center bg-[var(--bg-subtle)] px-3 py-3 rounded-xl border border-[var(--border-subtle)] text-center">
              <div className="text-lg font-semibold text-[var(--text-primary)] tabular-nums">
                {Math.max(target.media_count, archivedPostCount).toLocaleString()}
              </div>
              <div className="text-[11px] font-medium text-[var(--text-muted)] mt-0.5 truncate max-w-full">
                {t.instagram_posts}
              </div>
            </div>
            <div className="min-h-[82px] flex flex-col items-center justify-center bg-[var(--bg-subtle)] px-3 py-3 rounded-xl border border-[var(--border-subtle)] text-center">
              <div className="text-lg font-semibold text-[#0C7FF2] dark:text-[#58A6FF] tabular-nums">
                {media.length.toLocaleString()}
              </div>
              <div className="text-[11px] font-medium text-[var(--text-muted)] mt-0.5 truncate max-w-full">
                {t.archived}
              </div>
            </div>
          </div>
          {/* Check Interval & Per-Account Access Policies */}
          <div className="space-y-2.5 pt-3 border-t border-[var(--border-subtle)]">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <span className="inline-flex items-center gap-1.5 text-[11px] font-medium text-[var(--text-muted)]">
                <Clock size={12} /> {t.check_interval_label}
              </span>
              <div className="flex flex-wrap items-center gap-1">
                {[
                  [60, '1m'],
                  [300, '5m'],
                  [900, '15m'],
                  [1800, '30m'],
                  [3600, '1h'],
                ].map(([secs, label]) => (
                  <button
                    key={secs}
                    type="button"
                    onClick={() => handleSetInterval(Number(secs))}
                    className={`h-7 px-2.5 rounded-lg text-[11px] font-mono tabular-nums border transition-colors ${
                      target.check_interval_seconds === Number(secs)
                        ? 'bg-[var(--accent-soft)] border-[#0C7FF2] text-[#0C7FF2] dark:text-[#58A6FF] font-medium'
                        : 'bg-[var(--bg-subtle)] border-[var(--border-subtle)] text-[var(--text-secondary)]'
                    }`}
                  >
                    {label}
                  </button>
                ))}
              </div>
            </div>

            <div className="flex flex-wrap items-center justify-between gap-2">
              <span className="text-[11px] font-medium text-[var(--text-muted)]">
                {policyLabels.sessionTitle}
              </span>
              <div className="flex flex-wrap items-center gap-1">
                {(
                  [
                    ['auto', policyLabels.auto],
                    ['use_session', policyLabels.useSession],
                    ['no_session', policyLabels.noSession],
                  ] as const
                ).map(([val, label]) => (
                  <button
                    key={val}
                    type="button"
                    onClick={() => handleSetPolicies({ session_policy: val })}
                    className={`h-7 px-2.5 rounded-lg text-[11px] border transition-colors ${
                      (target.session_policy || 'auto') === val
                        ? 'bg-[var(--accent-soft)] border-[#0C7FF2] text-[#0C7FF2] dark:text-[#58A6FF] font-medium'
                        : 'bg-[var(--bg-subtle)] border-[var(--border-subtle)] text-[var(--text-secondary)]'
                    }`}
                  >
                    {label}
                  </button>
                ))}
              </div>
            </div>

            <div className="flex flex-wrap items-center justify-between gap-2">
              <span className="text-[11px] font-medium text-[var(--text-muted)]">
                {policyLabels.apiTitle}
              </span>
              <div className="flex flex-wrap items-center gap-1">
                {(
                  [
                    ['global', policyLabels.global],
                    ['fallback', policyLabels.fallback],
                    ['priority', policyLabels.priority],
                    ['off', policyLabels.off],
                  ] as const
                ).map(([val, label]) => (
                  <button
                    key={val}
                    type="button"
                    onClick={() => handleSetPolicies({ api_gateway_policy: val })}
                    className={`h-7 px-2.5 rounded-lg text-[11px] border transition-colors ${
                      (target.api_gateway_policy || 'global') === val
                        ? 'bg-[var(--accent-soft)] border-[#0C7FF2] text-[#0C7FF2] dark:text-[#58A6FF] font-medium'
                        : 'bg-[var(--bg-subtle)] border-[var(--border-subtle)] text-[var(--text-secondary)]'
                    }`}
                  >
                    {label}
                  </button>
                ))}
              </div>
            </div>
          </div>
        </Card>

        <FollowerGrowthChart targetId={target.id} />

        <ActivityHeatmap targetId={target.id} />

        {/* Smooth Collapsible Per-Profile Batching Panel */}
        <div className={`collapse-grid ${showPoolPanel && pool ? 'is-open' : ''}`}>
          <div>
            {pool && (
              <Card className="space-y-4">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div>
                    <h3 className="text-sm font-medium text-[var(--text-primary)]">
                      {t.batch_override_title}
                    </h3>
                    <p className="text-xs text-[var(--text-muted)]">{t.batch_override_desc}</p>
                  </div>
                  <Button
                    type="button"
                    size="sm"
                    variant="secondary"
                    icon={<RotateCcw size={13} strokeWidth={1.75} />}
                    onClick={handleFlushPool}
                  >
                    {t.batch_flush}
                  </Button>
                </div>

                <SegmentedControl<TargetPoolOverrideMode>
                  value={pool.override_mode}
                  onChange={(mode) => handleSavePool({ override_mode: mode })}
                  options={[
                    { value: 'GLOBAL', label: t.batch_mode_global },
                    { value: 'OFF', label: t.batch_mode_off },
                    { value: 'FIXED_COUNT', label: t.batch_mode_fixed },
                    { value: 'PERCENTAGE', label: t.batch_mode_percent },
                    { value: 'AUTO_ADAPTIVE', label: t.batch_mode_auto },
                  ]}
                />

                {pool.override_mode === 'FIXED_COUNT' && (
                  <div className="flex flex-wrap items-center gap-1.5">
                    {[10, 50, 100, 250, 500, 1000].map((v) => (
                      <button
                        key={v}
                        type="button"
                        onClick={() => handleSavePool({ custom_threshold: v })}
                        className={`h-8 px-3 rounded-lg text-xs font-mono tabular-nums border transition-colors duration-150 ${
                          pool.custom_threshold === v
                            ? 'bg-[var(--accent-soft)] border-[#0C7FF2] text-[#0C7FF2] dark:text-[#58A6FF] font-medium'
                            : 'bg-[var(--bg-subtle)] border-[var(--border-subtle)] text-[var(--text-secondary)]'
                        }`}
                      >
                        ±{v}
                      </button>
                    ))}
                  </div>
                )}

                {pool.override_mode === 'PERCENTAGE' && (
                  <div className="flex flex-wrap items-center gap-1.5">
                    {[0.1, 0.5, 1.0, 2.0, 5.0].map((pct) => (
                      <button
                        key={pct}
                        type="button"
                        onClick={() => handleSavePool({ custom_percent: pct })}
                        className={`h-8 px-3 rounded-lg text-xs font-mono tabular-nums border transition-colors duration-150 ${
                          pool.custom_percent === pct
                            ? 'bg-[var(--accent-soft)] border-[#0C7FF2] text-[#0C7FF2] dark:text-[#58A6FF] font-medium'
                            : 'bg-[var(--bg-subtle)] border-[var(--border-subtle)] text-[var(--text-secondary)]'
                        }`}
                      >
                        {pct}%
                      </button>
                    ))}
                  </div>
                )}
              </Card>
            )}
          </div>
        </div>

        {(isArchiving || activeDownloadsCount > 0) ? (
          <div className="rounded-2xl p-3.5 bg-[var(--bg-surface)] border border-[var(--border-subtle)] flex items-center justify-between gap-3">
            <div className="flex items-center gap-2.5 min-w-0 text-xs text-[var(--text-secondary)]">
              <RefreshCw size={14} strokeWidth={1.75} className="animate-spin text-[#0C7FF2] shrink-0" />
              <span className="truncate">
                {t.downloads_syncing_posts}
                {activeDownloadsCount > 0 ? ` (${activeDownloadsCount})` : ''}
              </span>
            </div>
            {onOpenDownloads && (
              <Button
                type="button"
                size="sm"
                variant="secondary"
                icon={<Download size={13} strokeWidth={1.75} />}
                onClick={onOpenDownloads}
                className="shrink-0"
              >
                {t.downloads}
              </Button>
            )}
          </div>
        ) : !loadingData && !target.is_private && target.media_count > archivedPostCount ? (
          <div className="rounded-2xl p-3.5 bg-[var(--bg-surface)] border border-[var(--border-subtle)] flex items-center justify-between gap-3">
            <span className="text-xs text-[var(--text-secondary)] tabular-nums">
              {archivedPostCount} / {target.media_count} {t.posts}
            </span>
            <Button
              type="button"
              size="sm"
              variant="primary"
              icon={<Download size={13} strokeWidth={1.75} />}
              onClick={handleSyncMedia}
              disabled={syncingTrigger}
              className="shrink-0"
            >
              {t.downloads_sync_media}
            </Button>
          </div>
        ) : null}

        <HighlightCirclesRow
          media={media}
          onSelectHighlight={(title, items) => setActiveStoryGroup({ title, items })}
        />

        <SegmentedControl<ProfileDetailTab>
          value={activeTab}
          onChange={setActiveTab}
          options={[
            {
              value: 'gallery',
              label: t.archive_gallery,
              count: media.length,
              icon: <IGPostsGridIcon size={15} strokeWidth={1.75} />,
            },
            {
              value: 'comments',
              label:
                language === 'az'
                  ? 'Rəylər'
                  : language === 'tr'
                  ? 'Yorumlar'
                  : language === 'ru'
                  ? 'Комментарии'
                  : 'Comments',
              count: comments.length,
              icon: <IGCommentBubbleIcon size={15} strokeWidth={1.85} />,
            },
            {
              value: 'reposts',
              label: t.reposts_tab_title,
              count: reposts.length,
              icon: <IGRepostsIcon size={15} strokeWidth={1.9} />,
            },
            {
              value: 'timeline',
              label: t.audit_timeline,
              count: logs.length,
              icon: <IGArchiveHistoryIcon size={15} strokeWidth={1.85} />,
            },
          ]}
        />

        <div key={activeTab} className="animate-view-enter">
          {activeTab === 'gallery' ? (
            <MediaGallery
              media={media}
              loading={loadingData}
              syncing={isArchiving || activeDownloadsCount > 0}
              expectedCount={target.media_count}
              downloadMap={downloadMap}
              onSyncMedia={!target.is_private ? handleSyncMedia : undefined}
              onDeleteMedia={handleDeleteMediaItem}
            />
          ) : activeTab === 'comments' ? (
            <CommentsAnalyzerSection
              targetId={target.id}
              username={target.username}
              posts={media}
              comments={comments}
              loading={loadingData}
              onReloadComments={loadComments}
              onToast={showToast}
            />
          ) : activeTab === 'reposts' ? (
            <RepostsGallery
              targetId={target.id}
              reposts={reposts}
              loading={loadingData}
              syncing={syncingReposts}
              isPrivate={target.is_private}
              followedByViewer={target.followed_by_viewer}
              repostsEnabled={repostsEnabled}
              onSyncReposts={handleSyncReposts}
              onOpenSettings={onOpenSettings}
              onReloadReposts={loadReposts}
            />
          ) : loadingData ? (
            <SkeletonTimeline count={3} />
          ) : (
            <TimelineView logs={logs} />
          )}
        </div>

        <AvatarHistoryModal
          isOpen={isAvatarModalOpen}
          onClose={() => setIsAvatarModalOpen(false)}
          targetId={target.id}
          username={target.username}
        />

        <AccountCardModal
          isOpen={isAccountCardOpen}
          target={target}
          onClose={() => setIsAccountCardOpen(false)}
        />

        <FollowersModal
          isOpen={followersModalTab !== null}
          targetId={target.id}
          username={target.username}
          initialTab={followersModalTab || 'followers'}
          hasSession={hasSession}
          hasGatewayAudience={hasGatewayAudience}
          onOpenSettings={() => {
            setFollowersModalTab(null);
            onOpenSettings();
          }}
          onClose={() => setFollowersModalTab(null)}
        />

        {activeStoryGroup && (
          <InstagramStoryViewerModal
            title={activeStoryGroup.title}
            items={activeStoryGroup.items}
            onClose={() => setActiveStoryGroup(null)}
            onDeleteItem={handleDeleteMediaItem}
          />
        )}

        <ConfirmDialog
          isOpen={confirmDelete}
          title={t.confirm_delete_title}
          description={t.confirm_delete_desc}
          confirmLabel={t.delete}
          cancelLabel={t.cancel}
          destructive
          onConfirm={handleDeleteConfirmed}
          onCancel={() => setConfirmDelete(false)}
        />
      </div>
    </div>
  );
};
