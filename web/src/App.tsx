import React, { useState, useEffect, useMemo, useCallback } from 'react';
import { NetworkShieldStatus, NotificationRecord, Target } from './types';
import { api } from './api/client';
import { AppShell, NavSection } from './components/layout/AppShell';
import { SkeletonTargetList } from './components/common/Skeleton';
import { TargetCard } from './components/targets/TargetCard';
import { AddTargetModal } from './components/targets/AddTargetModal';
import { ProfileDetail } from './components/profile/ProfileDetail';
import { SettingsView } from './components/settings/SettingsView';
import { DeveloperLogsView } from './components/logs/DeveloperLogsView';
import { DownloadsView } from './components/downloads/DownloadsView';
import { NotificationsView } from './components/notifications/NotificationsView';
import { StorageManagerView } from './components/storage/StorageManagerView';
import { NetworkShieldView } from './components/network/NetworkShieldView';
import { AppLockOverlay } from './components/auth/AppLockOverlay';
import { EventIconBadge } from './components/common/EventIconBadge';
import { Button } from './components/common/Button';
import { useWebSocket } from './hooks/useWebSocket';
import { useI18n } from './i18n';
import {
  resolveEventVisual,
  formatRelativeTime,
  normalizeEpochMs,
} from './utils/eventVisuals';
import {
  UserPlus,
  AlertCircle,
  RefreshCw,
  Search,
  CheckCircle2,
  Bell,
  ArrowUpRight,
} from 'lucide-react';

type TargetFilter = 'all' | 'public' | 'private' | 'stories' | 'paused';

export const App: React.FC = () => {
  const { t, language } = useI18n();
  const [targets, setTargets] = useState<Target[]>([]);
  const [recentNotifications, setRecentNotifications] = useState<NotificationRecord[]>([]);
  const [selectedTarget, setSelectedTarget] = useState<Target | null>(null);
  const [profileInitialTab, setProfileInitialTab] = useState<'gallery' | 'comments' | 'reposts' | 'timeline'>('gallery');
  const [isAddModalOpen, setIsAddModalOpen] = useState(false);
  const [activeView, setActiveView] = useState<NavSection>('dashboard');
  const [loading, setLoading] = useState(true);
  const [refreshingAll, setRefreshingAll] = useState(false);
  const [checkingId, setCheckingId] = useState<string | null>(null);
  const [searchQuery, setSearchQuery] = useState('');
  const [targetFilter, setTargetFilter] = useState<TargetFilter>('all');
  const [activeDownloadsCount, setActiveDownloadsCount] = useState(0);
  const [unreadNotifCount, setUnreadNotifCount] = useState(0);
  const [shieldStatus, setShieldStatus] = useState<NetworkShieldStatus | null>(null);
  const [updateBadgeVersion, setUpdateBadgeVersion] = useState<string | null>(null);
  const [isLocked, setIsLocked] = useState(true);
  const [authChecked, setAuthChecked] = useState(false);
  const [authOffline, setAuthOffline] = useState(false);
  const [pinEnabled, setPinEnabled] = useState(false);
  const [lockTimeoutMinutes, setLockTimeoutMinutes] = useState(15);
  const [toast, setToast] = useState<{ kind: 'info' | 'err'; text: string } | null>(null);

  const showToast = useCallback((kind: 'info' | 'err', text: string) => {
    setToast({ kind, text });
    window.setTimeout(() => {
      setToast((prev) => (prev?.text === text ? null : prev));
    }, 4500);
  }, []);

  const fetchTargets = useCallback(async () => {
    try {
      const list = await api.getTargets();
      setTargets(list);
    } catch (e: any) {
      showToast('err', e?.message || t.toast_check_failed);
    } finally {
      setLoading(false);
    }
  }, [showToast, t.toast_check_failed]);

  const refreshCounts = useCallback(() => {
    api
      .getDownloads()
      .then((res) => setActiveDownloadsCount((res.summary?.active || 0) + (res.summary?.queued || 0)))
      .catch(() => {});
    api
      .getNotifications()
      .then((res) => {
        setUnreadNotifCount(res.unread_count || 0);
        setRecentNotifications((res.notifications || []).slice(0, 6));
      })
      .catch(() => {});
    api
      .getNetworkStatus()
      .then((st) => setShieldStatus(st))
      .catch(() => {});
  }, []);

  const clearSensitiveStateAndLock = useCallback(() => {
    setTargets([]);
    setRecentNotifications([]);
    setSelectedTarget(null);
    setUnreadNotifCount(0);
    setActiveDownloadsCount(0);
    setLoading(true);
    setIsLocked(true);
  }, []);

  const handleLockNow = useCallback(async () => {
    await api.lockDashboard();
    clearSensitiveStateAndLock();
  }, [clearSensitiveStateAndLock]);

  const syncAuthStatus = useCallback(() => {
    api
      .getAuthStatus()
      .then((st) => {
        setAuthOffline(false);
        setAuthChecked(true);
        setPinEnabled(Boolean(st.enabled));
        setLockTimeoutMinutes(st.timeout_minutes || 15);
        if (st.enabled && st.locked) {
          clearSensitiveStateAndLock();
        } else {
          setIsLocked(false);
        }
      })
      .catch(() => {
        setAuthOffline(true);
      });
  }, [clearSensitiveStateAndLock]);

  useEffect(() => {
    if (!authOffline) return;
    const timer = window.setInterval(() => {
      syncAuthStatus();
    }, 2000);
    return () => window.clearInterval(timer);
  }, [authOffline, syncAuthStatus]);

  useEffect(() => {
    const lock = () => clearSensitiveStateAndLock();
    const onVisibility = () => {
      if (document.visibilityState === 'visible') {
        syncAuthStatus();
      }
    };
    window.addEventListener('instalogger:locked', lock);
    document.addEventListener('visibilitychange', onVisibility);
    syncAuthStatus();
    return () => {
      window.removeEventListener('instalogger:locked', lock);
      document.removeEventListener('visibilitychange', onVisibility);
    };
  }, [clearSensitiveStateAndLock, syncAuthStatus]);

  // Automatic inactivity lock when PIN is active
  useEffect(() => {
    if (!pinEnabled || isLocked) return;
    const timeoutMs = Math.max(1, lockTimeoutMinutes) * 60 * 1000;
    let timer = window.setTimeout(() => {
      handleLockNow();
    }, timeoutMs);

    const resetTimer = () => {
      window.clearTimeout(timer);
      timer = window.setTimeout(() => {
        handleLockNow();
      }, timeoutMs);
    };

    const events: Array<keyof WindowEventMap> = ['pointerdown', 'keydown', 'touchstart', 'scroll'];
    for (const ev of events) {
      window.addEventListener(ev, resetTimer, { passive: true });
    }
    return () => {
      window.clearTimeout(timer);
      for (const ev of events) {
        window.removeEventListener(ev, resetTimer);
      }
    };
  }, [pinEnabled, isLocked, lockTimeoutMinutes, handleLockNow]);

  useEffect(() => {
    if (isLocked) return;
    api
      .checkSystemUpdate(false)
      .then((upd) => {
        if (upd.update_available && upd.latest_version) {
          setUpdateBadgeVersion(upd.latest_version);
        }
      })
      .catch(() => {});
    fetchTargets();
    refreshCounts();
  }, [fetchTargets, refreshCounts, isLocked]);

  const wsConnected = useWebSocket((msg) => {
    if (msg.type === 'change_detected') {
      showToast('info', `@${msg.username}: ${msg.old} -> ${msg.new}`);
      fetchTargets();
      refreshCounts();
    } else if (msg.type === 'download_update' && msg.summary) {
      setActiveDownloadsCount((msg.summary.active || 0) + (msg.summary.queued || 0));
    } else if (msg.type === 'archive_completed') {
      fetchTargets();
      refreshCounts();
    } else if (msg.type === 'network_shield_updated') {
      api
        .getNetworkStatus()
        .then((st) => setShieldStatus(st))
        .catch(() => {});
    }
  }, !isLocked);

  const metrics = useMemo(() => {
    let pub = 0;
    let priv = 0;
    let activeStories = 0;
    let paused = 0;
    const now = Date.now();
    for (const item of targets) {
      if (item.is_private) priv++;
      else pub++;
      if (item.status === 'paused') paused++;
      const sMs = normalizeEpochMs(item.latest_story_at);
      if (sMs > 0 && now - sMs < 24 * 60 * 60 * 1000) activeStories++;
    }
    return { total: targets.length, pub, priv, activeStories, paused };
  }, [targets]);

  const filteredTargets = useMemo(() => {
    const q = searchQuery.trim().toLowerCase();
    const now = Date.now();
    return targets.filter((item) => {
      if (targetFilter === 'public' && item.is_private) return false;
      if (targetFilter === 'private' && !item.is_private) return false;
      if (targetFilter === 'paused' && item.status !== 'paused') return false;
      if (targetFilter === 'stories') {
        const sMs = normalizeEpochMs(item.latest_story_at);
        if (!(sMs > 0 && now - sMs < 24 * 60 * 60 * 1000)) return false;
      }
      if (!q) return true;
      return (
        (item.username || '').toLowerCase().includes(q) ||
        (item.full_name || '').toLowerCase().includes(q)
      );
    });
  }, [targets, searchQuery, targetFilter]);

  const handleToggleTurbo = async (target: Target, turbo: boolean) => {
    try {
      await api.toggleTurbo(target.id, turbo);
      await fetchTargets();
    } catch (e: any) {
      showToast('err', e?.message || t.toast_check_failed);
    }
  };

  const handleToggleStatus = async (target: Target, nextStatus: 'active' | 'paused') => {
    try {
      await api.setTargetStatus(target.id, nextStatus);
      await fetchTargets();
    } catch (e: any) {
      showToast('err', e?.message || t.toast_check_failed);
    }
  };

  const handleCheckNow = async (target: Target) => {
    setCheckingId(target.id);
    try {
      await api.checkNow(target.id);
      await fetchTargets();
      refreshCounts();
      showToast('info', `@${target.username} ${t.toast_target_updated}`);
    } catch (e: any) {
      showToast('err', `@${target.username}: ${e?.message || t.toast_check_failed}`);
    } finally {
      setCheckingId(null);
    }
  };

  const handleRefreshAll = async () => {
    if (refreshingAll || targets.length === 0) return;
    setRefreshingAll(true);
    let ok = 0;
    let fail = 0;
    for (const item of targets) {
      try {
        await api.checkNow(item.id);
        ok++;
      } catch {
        fail++;
      }
    }
    await fetchTargets();
    refreshCounts();
    setRefreshingAll(false);
    if (fail === 0) {
      showToast('info', `${t.toast_refresh_done} (${ok}/${targets.length})`);
    } else {
      showToast('err', `${t.toast_refresh_partial}: ${ok}/${targets.length}`);
    }
  };

  const openTargetByUsername = useCallback(
    (username: string, tab: 'gallery' | 'comments' | 'reposts' | 'timeline' = 'timeline') => {
      const clean = username.replace(/^@/, '').trim().toLowerCase();
      const found = targets.find((item) => (item.username || '').toLowerCase() === clean);
      if (found) {
        setProfileInitialTab(tab);
        setSelectedTarget(found);
        setActiveView('dashboard');
      }
    },
    [targets]
  );

  const handleNavigate = (view: NavSection) => {
    setSelectedTarget(null);
    setActiveView(view);
    if (view === 'dashboard' || view === 'notifications') {
      refreshCounts();
    }
  };

  if (!authChecked) {
    return (
      <div className="min-h-screen bg-[var(--bg-canvas)] text-[var(--text-primary)] flex items-center justify-center p-6">
        <div className="max-w-sm w-full bg-[var(--bg-surface)] border border-[var(--border-subtle)] rounded-2xl p-6 text-center space-y-3 shadow-[var(--shadow-card)]">
          <RefreshCw size={22} strokeWidth={1.7} className="animate-spin text-[var(--accent)] mx-auto" />
          <div className="text-sm font-medium">
            {authOffline
              ? language === 'az'
                ? 'Servisə qoşulur…'
                : 'Connecting to service…'
              : language === 'az'
              ? 'Yüklənir…'
              : 'Loading…'}
          </div>
          {authOffline && (
            <p className="text-xs text-[var(--text-muted)]">
              {language === 'az'
                ? 'InstaLogger fon servisi cavab gözləyir (avtomatik yenidən yoxlanılır)'
                : 'Waiting for InstaLogger daemon response (retrying automatically)'}
            </p>
          )}
        </div>
      </div>
    );
  }

  if (isLocked) {
    return (
      <AppLockOverlay
        onUnlocked={() => {
          setIsLocked(false);
          syncAuthStatus();
        }}
      />
    );
  }

  const filterLabels: Record<TargetFilter, string> = {
    all: t.all,
    public: t.public,
    private: t.private,
    stories: t.story_badge,
    paused: t.status_paused,
  };

  const filterCounts: Record<TargetFilter, number> = {
    all: metrics.total,
    public: metrics.pub,
    private: metrics.priv,
    stories: metrics.activeStories,
    paused: metrics.paused,
  };

  const renderContent = () => {
    if (selectedTarget) {
      return (
        <div key={`view-profile-${selectedTarget.id}`} className="animate-view-enter">
          <ProfileDetail
            target={selectedTarget}
            initialTab={profileInitialTab}
            onBack={() => {
              setSelectedTarget(null);
              fetchTargets();
            }}
            onOpenSettings={() => {
              setSelectedTarget(null);
              setActiveView('settings');
            }}
            onOpenDownloads={() => {
              setSelectedTarget(null);
              setActiveView('downloads');
            }}
            onTargetUpdated={() => {
              fetchTargets();
              api
                .getTarget(selectedTarget.id)
                .then(setSelectedTarget)
                .catch(() => {});
            }}
          />
        </div>
      );
    }

    if (activeView === 'notifications') {
      return (
        <div key="view-notifications" className="animate-view-enter">
          <NotificationsView
            targets={targets}
            onBack={() => handleNavigate('dashboard')}
            onOpenSettings={() => handleNavigate('settings')}
            onOpenTarget={openTargetByUsername}
            onUnreadCountChanged={setUnreadNotifCount}
          />
        </div>
      );
    }

    if (activeView === 'storage') {
      return (
        <div key="view-storage" className="animate-view-enter">
          <StorageManagerView onBack={() => handleNavigate('dashboard')} />
        </div>
      );
    }

    if (activeView === 'downloads') {
      return (
        <div key="view-downloads" className="animate-view-enter">
          <DownloadsView onBack={() => handleNavigate('dashboard')} />
        </div>
      );
    }

    if (activeView === 'shield') {
      return (
        <div key="view-shield" className="animate-view-enter">
          <NetworkShieldView
            externalStatus={shieldStatus}
            onStatusChanged={setShieldStatus}
            onBack={() => handleNavigate('dashboard')}
          />
        </div>
      );
    }

    if (activeView === 'dev_logs') {
      return (
        <div key="view-dev-logs" className="animate-view-enter">
          <DeveloperLogsView onBack={() => handleNavigate('dashboard')} />
        </div>
      );
    }

    if (activeView === 'settings') {
      return (
        <div key="view-settings" className="animate-view-enter">
          <SettingsView
            onBack={() => handleNavigate('dashboard')}
            onOpenDevLogs={() => handleNavigate('dev_logs')}
            onOpenDownloads={() => handleNavigate('downloads')}
            onOpenStorage={() => handleNavigate('storage')}
            onLockNow={handleLockNow}
            onAuthStateChanged={(enabled, timeoutMins, lockedNow) => {
              setPinEnabled(enabled);
              setLockTimeoutMinutes(timeoutMins);
              if (lockedNow) {
                clearSensitiveStateAndLock();
              }
            }}
          />
        </div>
      );
    }

    // Dashboard Home View
    return (
      <div
        key="view-dashboard"
        className="max-w-[1440px] mx-auto px-4 sm:px-6 lg:px-8 py-6 pb-20 space-y-6 animate-view-enter"
      >
        {/* Top Page Title + Primary Actions */}
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
          <div className="space-y-1 min-w-0">
            <h1 className="text-2xl font-medium tracking-tight text-[var(--text-primary)]">
              {language === 'az' ? 'İzlənilən profillər' : language === 'ru' ? 'Отслеживаемые профили' : language === 'tr' ? 'İzlenen profiller' : 'Tracked profiles'}
            </h1>
            <p className="text-sm text-[var(--text-secondary)] truncate">
              {t.app_subtitle}
            </p>
          </div>

          <div className="flex items-center gap-2 shrink-0">
            <Button
              size="md"
              variant="secondary"
              icon={<RefreshCw size={15} strokeWidth={1.6} className={refreshingAll ? 'animate-spin' : ''} />}
              onClick={handleRefreshAll}
              disabled={refreshingAll || targets.length === 0}
            >
              {refreshingAll ? t.checking : t.check_now}
            </Button>
            <Button
              size="md"
              variant="primary"
              icon={<UserPlus size={15} strokeWidth={1.6} />}
              onClick={() => setIsAddModalOpen(true)}
            >
              {t.add_target}
            </Button>
          </div>
        </div>

        {/* 4 Clean Numeric Telemetry Cards */}
        <div className="grid grid-cols-2 lg:grid-cols-4 gap-3">
          <div className="bg-[var(--bg-surface)] rounded-2xl p-4 border border-[var(--border-subtle)] shadow-[var(--shadow-card)]">
            <div className="text-xs text-[var(--text-muted)]">
              {language === 'az' ? 'Cəmi profil' : language === 'ru' ? 'Всего профилей' : language === 'tr' ? 'Toplam profil' : 'Tracked profiles'}
            </div>
            <div className="mt-1.5 flex items-baseline gap-2">
              <span className="text-2xl font-medium tabular-nums text-[var(--text-primary)]">
                {metrics.total}
              </span>
              {metrics.paused > 0 && (
                <span className="text-xs font-mono tabular-nums text-[var(--text-muted)]">
                  {metrics.paused} {t.status_paused.toLowerCase()}
                </span>
              )}
            </div>
          </div>

          <div className="bg-[var(--bg-surface)] rounded-2xl p-4 border border-[var(--border-subtle)] shadow-[var(--shadow-card)]">
            <div className="text-xs text-[var(--text-muted)]">
              {language === 'az' ? 'Açıq / Gizli' : language === 'ru' ? 'Открытые / Закрытые' : language === 'tr' ? 'Açık / Gizli' : 'Public / Private'}
            </div>
            <div className="mt-1.5 flex items-baseline gap-1.5 font-mono tabular-nums">
              <span className="text-2xl font-medium text-emerald-600 dark:text-[#4cc38a]">
                {metrics.pub}
              </span>
              <span className="text-sm text-[var(--text-muted)]">/</span>
              <span className="text-2xl font-medium text-amber-600 dark:text-amber-400">
                {metrics.priv}
              </span>
            </div>
          </div>

          <button
            type="button"
            onClick={() => setTargetFilter(targetFilter === 'stories' ? 'all' : 'stories')}
            className="text-left bg-[var(--bg-surface)] hover:border-[var(--border-strong)] rounded-2xl p-4 border border-[var(--border-subtle)] shadow-[var(--shadow-card)] transition-colors duration-150"
          >
            <div className="text-xs text-[var(--text-muted)]">{t.active_stories}</div>
            <div className="mt-1.5 flex items-baseline gap-2">
              <span className="text-2xl font-medium tabular-nums text-pink-600 dark:text-pink-400">
                {metrics.activeStories}
              </span>
              <span className="text-xs text-[var(--text-muted)]">24h</span>
            </div>
          </button>

          <button
            type="button"
            onClick={() => handleNavigate('notifications')}
            className="text-left bg-[var(--bg-surface)] hover:border-[var(--border-strong)] rounded-2xl p-4 border border-[var(--border-subtle)] shadow-[var(--shadow-card)] transition-colors duration-150"
          >
            <div className="flex items-center justify-between gap-2">
              <span className="text-xs text-[var(--text-muted)]">{t.notifications_unread}</span>
              <ArrowUpRight size={13} strokeWidth={1.6} className="text-[var(--text-muted)]" />
            </div>
            <div className="mt-1.5 text-2xl font-medium tabular-nums text-[var(--accent)]">
              {unreadNotifCount}
            </div>
          </button>
        </div>

        {/* Main Content Grid: Profiles Workspace + Recent Activity Feed */}
        <div className="grid grid-cols-1 2xl:grid-cols-[minmax(0,1fr)_360px] gap-6 items-start">
          {/* Left: Profiles Filter + Cards */}
          <div className="space-y-4 min-w-0">
            <div className="flex flex-col md:flex-row md:items-center justify-between gap-3">
              <div className="flex items-center gap-1.5 overflow-x-auto no-scrollbar pb-0.5">
                {(['all', 'public', 'private', 'stories', 'paused'] as TargetFilter[]).map((key) => {
                  const active = targetFilter === key;
                  return (
                    <button
                      key={key}
                      type="button"
                      onClick={() => setTargetFilter(key)}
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
                        {filterCounts[key]}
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
                  placeholder={t.search_targets}
                  className="w-full h-9 bg-[var(--bg-surface)] border border-[var(--border-subtle)] focus:border-[var(--accent)] rounded-lg pl-9 pr-3 text-xs text-[var(--text-primary)] placeholder:text-[var(--text-muted)] focus:outline-none transition-colors duration-150"
                />
              </div>
            </div>

            {loading ? (
              <SkeletonTargetList count={4} />
            ) : filteredTargets.length === 0 ? (
              <div className="bg-[var(--bg-surface)] rounded-2xl p-12 text-center border border-[var(--border-subtle)] space-y-4">
                <div className="w-11 h-11 rounded-xl bg-[var(--bg-subtle)] border border-[var(--border-subtle)] text-[var(--text-secondary)] flex items-center justify-center mx-auto">
                  <UserPlus size={20} strokeWidth={1.5} />
                </div>
                <div className="space-y-1">
                  <h2 className="text-base font-medium text-[var(--text-primary)]">
                    {t.no_targets_title}
                  </h2>
                  <p className="text-xs text-[var(--text-secondary)] max-w-sm mx-auto leading-relaxed">
                    {t.no_targets_desc}
                  </p>
                </div>
                {targets.length === 0 && (
                  <Button
                    variant="primary"
                    size="md"
                    icon={<UserPlus size={15} strokeWidth={1.6} />}
                    onClick={() => setIsAddModalOpen(true)}
                  >
                    {t.add_target}
                  </Button>
                )}
              </div>
            ) : (
              <div className="grid grid-cols-1 md:grid-cols-2 gap-3.5">
                {filteredTargets.map((target, idx) => (
                  <TargetCard
                    key={target.id}
                    target={target}
                    index={idx}
                    checking={checkingId === target.id}
                    onSelect={(item) => {
                      setProfileInitialTab('gallery');
                      setSelectedTarget(item);
                    }}
                    onToggleTurbo={handleToggleTurbo}
                    onToggleStatus={handleToggleStatus}
                    onCheckNow={handleCheckNow}
                  />
                ))}
              </div>
            )}
          </div>

          {/* Right: Recent Event Alerts Stream with Semantic Icons */}
          <aside className="bg-[var(--bg-surface)] rounded-2xl border border-[var(--border-subtle)] shadow-[var(--shadow-card)] overflow-hidden">
            <div className="px-4 py-3.5 border-b border-[var(--border-subtle)] flex items-center justify-between gap-2">
              <div className="flex items-center gap-2 min-w-0">
                <Bell size={15} strokeWidth={1.6} className="text-[var(--text-muted)] shrink-0" />
                <h2 className="text-sm font-medium text-[var(--text-primary)] truncate">
                  {language === 'az' ? 'Son bildirişlər' : language === 'ru' ? 'Последние события' : language === 'tr' ? 'Son bildirimler' : 'Recent alerts'}
                </h2>
              </div>
              <button
                type="button"
                onClick={() => handleNavigate('notifications')}
                className="text-xs font-medium text-[var(--accent)] hover:underline shrink-0"
              >
                {t.all}
              </button>
            </div>

            {recentNotifications.length === 0 ? (
              <div className="py-10 px-5 text-center space-y-1.5">
                <p className="text-xs font-medium text-[var(--text-secondary)]">
                  {t.notifications_empty}
                </p>
              </div>
            ) : (
              <div className="divide-y divide-[var(--border-subtle)]">
                {recentNotifications.map((n) => {
                  const spec = resolveEventVisual(n.event_type, language, {
                    hintText: `${n.title} ${n.body}`,
                  });
                  const cleanUser = (n.username || '').replace(/^@/, '').trim();
                  return (
                    <button
                      key={n.id}
                      type="button"
                      onClick={() => {
                        if (!n.is_read) {
                          api.markNotificationRead(n.id).then(refreshCounts).catch(() => {});
                        }
                        if (cleanUser) {
                          openTargetByUsername(cleanUser, spec.profileTab);
                        } else {
                          handleNavigate('notifications');
                        }
                      }}
                      className="w-full text-left px-4 py-3 hover:bg-[var(--bg-subtle)]/60 transition-colors duration-150 flex items-start gap-3"
                    >
                      <EventIconBadge spec={spec} highlighted={!n.is_read} size="sm" />
                      <div className="flex-1 min-w-0 space-y-0.5">
                        <div className="flex items-center justify-between gap-2">
                          <span className="text-xs font-medium text-[var(--text-primary)] truncate">
                            {cleanUser ? `@${cleanUser}` : spec.badgeText}
                          </span>
                          <span className="font-mono text-[10.5px] tabular-nums text-[var(--text-muted)] shrink-0">
                            {formatRelativeTime(n.timestamp, language)}
                          </span>
                        </div>
                        <p className="text-xs text-[var(--text-secondary)] line-clamp-2 leading-relaxed">
                          {n.title || n.body}
                        </p>
                      </div>
                      {!n.is_read && (
                        <span className="w-1.5 h-1.5 rounded-full bg-[var(--accent)] mt-1.5 shrink-0" />
                      )}
                    </button>
                  );
                })}
              </div>
            )}
          </aside>
        </div>
      </div>
    );
  };

  return (
    <AppShell
      activeView={activeView}
      selectedTarget={selectedTarget}
      targets={targets}
      wsConnected={wsConnected}
      unreadNotificationsCount={unreadNotifCount}
      activeDownloadsCount={activeDownloadsCount}
      shieldBadge={
        shieldStatus
          ? shieldStatus.kill_switch_blocking
            ? { label: 'LOCK', tone: 'danger' }
            : shieldStatus.config.mode === 'direct'
            ? null
            : { label: shieldStatus.config.mode.toUpperCase(), tone: 'emerald' }
          : null
      }
      updateBadgeVersion={updateBadgeVersion}
      pinEnabled={pinEnabled}
      onLockNow={handleLockNow}
      onNavigate={handleNavigate}
      onSelectTarget={(tgt) => {
        setProfileInitialTab('gallery');
        setSelectedTarget(tgt);
      }}
      onOpenAddTarget={() => setIsAddModalOpen(true)}
    >
      {toast && (
        <div
          role="status"
          className={`fixed top-4 right-4 z-50 max-w-sm px-4 py-3 rounded-xl border shadow-[var(--shadow-float)] backdrop-blur-md text-xs font-medium flex items-center gap-2.5 animate-toast ${
            toast.kind === 'err'
              ? 'bg-[var(--bg-surface)] text-rose-600 dark:text-[#f87171] border-rose-500/30'
              : 'bg-[var(--bg-surface)] text-[var(--text-primary)] border-[var(--border-strong)]'
          }`}
        >
          {toast.kind === 'err' ? (
            <AlertCircle size={15} strokeWidth={1.6} className="text-rose-500 shrink-0" />
          ) : (
            <CheckCircle2 size={15} strokeWidth={1.6} className="text-emerald-500 shrink-0" />
          )}
          <span className="flex-1 truncate">{toast.text}</span>
        </div>
      )}

      {renderContent()}

      <AddTargetModal
        isOpen={isAddModalOpen}
        onClose={() => setIsAddModalOpen(false)}
        onAdd={async (username, turbo) => {
          const res = await api.addTarget(username, turbo);
          await fetchTargets();
          refreshCounts();
          if (res.warning) {
            showToast('err', res.warning);
          } else {
            showToast('info', `@${res.target.username} ${t.toast_target_updated}`);
          }
        }}
      />
    </AppShell>
  );
};

export default App;
