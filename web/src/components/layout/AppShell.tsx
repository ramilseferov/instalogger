import React, { useState, useEffect } from 'react';
import { Target } from '../../types';
import { useI18n, SUPPORTED_LANGUAGES } from '../../i18n';
import {
  Download,
  HardDrive,
  Terminal,
  Sun,
  Moon,
  Monitor,
  X,
  Lock,
  Shield,
} from 'lucide-react';
import {
  IGHomeIcon,
  IGHeartIcon,
  IGMenuIcon,
  IGCreateBoxIcon,
  IGProfileIcon,
  IGPrivateLockIcon,
} from '../icons/InstagramIcons';

export type NavSection =
  | 'dashboard'
  | 'notifications'
  | 'downloads'
  | 'shield'
  | 'storage'
  | 'dev_logs'
  | 'settings';

interface AppShellProps {
  activeView: NavSection;
  selectedTarget: Target | null;
  targets: Target[];
  wsConnected: boolean;
  unreadNotificationsCount: number;
  activeDownloadsCount: number;
  shieldBadge?: { label: string; tone: 'accent' | 'danger' | 'emerald' | 'neutral' } | null;
  updateBadgeVersion: string | null;
  pinEnabled?: boolean;
  onLockNow?: () => void;
  onNavigate: (view: NavSection) => void;
  onSelectTarget: (target: Target) => void;
  onOpenAddTarget: () => void;
  children: React.ReactNode;
}

export const AppShell: React.FC<AppShellProps> = ({
  activeView,
  selectedTarget,
  targets,
  wsConnected,
  unreadNotificationsCount,
  activeDownloadsCount,
  shieldBadge = null,
  updateBadgeVersion,
  pinEnabled = false,
  onLockNow,
  onNavigate,
  onSelectTarget,
  onOpenAddTarget,
  children,
}) => {
  const { t, language, setLanguage, themeMode, setThemeMode } = useI18n();
  const [mobileMenuOpen, setMobileMenuOpen] = useState(false);
  const [brokenAvatars, setBrokenAvatars] = useState<Record<string, boolean>>({});

  useEffect(() => {
    if (!mobileMenuOpen) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') setMobileMenuOpen(false);
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [mobileMenuOpen]);

  const navItems: Array<{
    id: NavSection;
    label: string;
    icon: React.ComponentType<{ size?: number; strokeWidth?: number; className?: string; filled?: boolean }>;
    badge?: string | number | null;
    badgeTone?: 'accent' | 'danger' | 'emerald' | 'neutral';
  }> = [
    {
      id: 'dashboard',
      label: language === 'az' ? 'Profillər' : language === 'ru' ? 'Профили' : language === 'tr' ? 'Profiller' : 'Profiles',
      icon: IGHomeIcon,
      badge: targets.length > 0 ? targets.length : null,
      badgeTone: 'neutral',
    },
    {
      id: 'notifications',
      label: t.notifications_center,
      icon: IGHeartIcon,
      badge: unreadNotificationsCount > 0 ? (unreadNotificationsCount > 99 ? '99+' : unreadNotificationsCount) : null,
      badgeTone: 'danger',
    },
    {
      id: 'downloads',
      label: t.downloads,
      icon: Download,
      badge: activeDownloadsCount > 0 ? activeDownloadsCount : null,
      badgeTone: 'accent',
    },
    {
      id: 'shield',
      label:
        language === 'az'
          ? 'Şəbəkə Qalxanı'
          : language === 'ru'
          ? 'Сетевой Щит'
          : language === 'tr'
          ? 'Ağ Kalkanı'
          : 'Network Shield',
      icon: Shield,
      badge: shieldBadge?.label ?? null,
      badgeTone: shieldBadge?.tone ?? 'neutral',
    },
    {
      id: 'storage',
      label: t.storage_title,
      icon: HardDrive,
      badge: null,
    },
    {
      id: 'dev_logs',
      label: t.dev_logs,
      icon: Terminal,
      badge: null,
    },
    {
      id: 'settings',
      label: t.settings,
      icon: IGMenuIcon,
      badge: updateBadgeVersion ? `v${updateBadgeVersion}` : null,
      badgeTone: 'emerald',
    },
  ];

  const activeTitle = selectedTarget
    ? `@${selectedTarget.username}`
    : navItems.find((item) => item.id === activeView)?.label || t.app_title;

  const cycleTheme = () => {
    const next = themeMode === 'dark' ? 'light' : themeMode === 'light' ? 'system' : 'dark';
    setThemeMode(next);
  };

  const handleNavClick = (id: NavSection) => {
    onNavigate(id);
    setMobileMenuOpen(false);
  };

  const handleTargetClick = (target: Target) => {
    onSelectTarget(target);
    setMobileMenuOpen(false);
  };

  const renderSidebarContent = (isDrawer: boolean) => (
    <div className="flex flex-col h-full">
      {/* Brand Row */}
      <div className="h-16 px-4 flex items-center justify-between border-b border-[var(--border-subtle)] shrink-0">
        <button
          type="button"
          onClick={() => handleNavClick('dashboard')}
          className="flex items-center gap-2.5 min-w-0 text-left group"
        >
          <img
            src="/instalogger-icon.svg"
            alt={t.app_title}
            className="w-7 h-7 rounded-lg object-contain shrink-0 select-none"
          />
          <div className="min-w-0">
            <div className="text-[15px] font-semibold tracking-tight text-[var(--text-primary)] leading-none truncate">
              {t.app_title}
            </div>
            <div className="mt-1 flex items-center gap-1.5 text-[11px] text-[var(--text-muted)]">
              <span
                className={`w-1.5 h-1.5 rounded-full shrink-0 ${
                  wsConnected ? 'bg-emerald-500' : 'bg-amber-500'
                }`}
              />
              <span className="truncate">
                {wsConnected ? t.monitoring_active : t.reconnecting}
              </span>
            </div>
          </div>
        </button>
        {isDrawer && (
          <button
            type="button"
            onClick={() => setMobileMenuOpen(false)}
            aria-label={t.cancel}
            className="w-8 h-8 rounded-lg flex items-center justify-center text-[var(--text-muted)] hover:text-[var(--text-primary)] hover:bg-[var(--bg-subtle)] transition-colors duration-150"
          >
            <X size={16} strokeWidth={1.6} />
          </button>
        )}
      </div>

      {/* Scrollable Navigation + Quick Profiles */}
      <div className="flex-1 overflow-y-auto px-3 py-4 space-y-6">
        <nav aria-label="Main navigation" className="space-y-0.5">
          {navItems.map((item) => {
            const Icon = item.icon;
            const isActive = !selectedTarget && activeView === item.id;
            return (
              <button
                key={item.id}
                type="button"
                onClick={() => handleNavClick(item.id)}
                className={`w-full h-9 px-2.5 rounded-lg flex items-center gap-2.5 text-[13.5px] transition-[background-color,color,border-color] duration-150 ${
                  isActive
                    ? 'bg-[var(--bg-subtle)] text-[var(--text-primary)] font-medium border border-[var(--border-subtle)] dark:shadow-[inset_0_1px_0_rgba(255,255,255,0.08)]'
                    : 'text-[var(--text-secondary)] hover:text-[var(--text-primary)] hover:bg-[var(--bg-subtle)] border border-transparent font-normal'
                }`}
              >
                <span className="w-5 flex items-center justify-center shrink-0">
                  <Icon
                    size={17}
                    filled={isActive}
                    strokeWidth={1.8}
                    className={isActive ? 'text-[var(--text-primary)]' : 'text-[var(--text-muted)]'}
                  />
                </span>
                <span className="flex-1 text-left truncate">{item.label}</span>
                {item.badge != null && (
                  <span
                    className={`font-mono text-[11px] tabular-nums px-1.5 py-0.5 rounded-md leading-none ${
                      item.badgeTone === 'danger'
                        ? 'bg-rose-500/15 text-rose-600 dark:text-[#f87171] font-medium'
                        : item.badgeTone === 'accent'
                        ? 'bg-[var(--accent-soft)] text-[var(--accent)] font-medium'
                        : item.badgeTone === 'emerald'
                        ? 'bg-emerald-500/15 text-emerald-700 dark:text-[#4cc38a] font-medium'
                        : 'text-[var(--text-muted)]'
                    }`}
                  >
                    {item.badge}
                  </span>
                )}
              </button>
            );
          })}
        </nav>

        {/* Tracked Accounts Quick-Jump */}
        <div className="space-y-2">
          <div className="px-2.5 flex items-center justify-between">
            <span className="text-xs font-medium text-[var(--text-muted)]">
              {language === 'az' ? 'İzlənilənlər' : language === 'ru' ? 'Аккаунты' : language === 'tr' ? 'Takiptekiler' : 'Tracked'}
            </span>
            <button
              type="button"
              onClick={() => {
                setMobileMenuOpen(false);
                onOpenAddTarget();
              }}
              title={t.add_target}
              aria-label={t.add_target}
              className="w-6 h-6 rounded-md flex items-center justify-center text-[var(--text-muted)] hover:text-[var(--text-primary)] hover:bg-[var(--bg-subtle)] transition-colors duration-150"
            >
              <IGCreateBoxIcon size={15} strokeWidth={1.85} />
            </button>
          </div>

          {targets.length === 0 ? (
            <p className="px-2.5 text-xs text-[var(--text-muted)]">
              {t.no_targets_title}
            </p>
          ) : (
            <div className="space-y-0.5">
              {targets.slice(0, 12).map((tgt) => {
                const isSelected = selectedTarget?.id === tgt.id;
                const storyMs =
                  tgt.latest_story_at > 0 && tgt.latest_story_at < 100_000_000_000
                    ? tgt.latest_story_at * 1000
                    : tgt.latest_story_at;
                const hasActiveStory = storyMs > 0 && Date.now() - storyMs < 24 * 60 * 60 * 1000;
                return (
                  <button
                    key={tgt.id}
                    type="button"
                    onClick={() => handleTargetClick(tgt)}
                    className={`w-full h-9 px-2.5 rounded-lg flex items-center gap-2.5 text-[13px] transition-[background-color,color] duration-150 ${
                      isSelected
                        ? 'bg-[var(--bg-subtle)] text-[var(--text-primary)] font-medium border border-[var(--border-subtle)]'
                        : 'text-[var(--text-secondary)] hover:text-[var(--text-primary)] hover:bg-[var(--bg-subtle)] border border-transparent'
                    }`}
                  >
                    <div className="relative w-5 h-5 shrink-0">
                      <div
                        className={`w-5 h-5 rounded-full overflow-hidden bg-[var(--bg-subtle)] flex items-center justify-center ${
                          hasActiveStory ? 'ring-[1.5px] ring-pink-500 ring-offset-1 ring-offset-[var(--bg-sidebar)]' : 'border border-[var(--border-strong)]'
                        }`}
                      >
                        {tgt.profile_pic_path && !brokenAvatars[tgt.id] ? (
                          <img
                            src={tgt.profile_pic_path.startsWith('/') ? tgt.profile_pic_path : `/${tgt.profile_pic_path}`}
                            alt=""
                            onError={() =>
                              setBrokenAvatars((prev) =>
                                prev[tgt.id] ? prev : { ...prev, [tgt.id]: true }
                              )
                            }
                            className="w-full h-full object-cover"
                          />
                        ) : (
                          <IGProfileIcon size={12} strokeWidth={1.7} className="text-[var(--text-muted)]" />
                        )}
                      </div>
                    </div>
                    <span className="flex-1 text-left truncate">@{tgt.username}</span>
                    {tgt.is_private && (
                      <IGPrivateLockIcon size={12} strokeWidth={1.75} className="text-[var(--text-muted)] shrink-0" />
                    )}
                    {tgt.status === 'paused' && (
                      <span className="w-1.5 h-1.5 rounded-full bg-amber-500 shrink-0" />
                    )}
                  </button>
                );
              })}
            </div>
          )}
        </div>
      </div>

      {/* Footer Quick Controls: Lock, Theme & Language */}
      <div className="p-3 border-t border-[var(--border-subtle)] space-y-2 shrink-0">
        {pinEnabled && onLockNow && (
          <button
            type="button"
            onClick={() => {
              setMobileMenuOpen(false);
              onLockNow();
            }}
            className="w-full h-8 px-2.5 rounded-lg bg-amber-500/10 hover:bg-amber-500/15 border border-amber-500/25 text-xs font-medium text-amber-700 dark:text-amber-400 inline-flex items-center justify-center gap-1.5 transition-colors duration-150"
          >
            <Lock size={13} strokeWidth={1.6} />
            <span>{language === 'az' ? 'Paneli kilidlə' : language === 'ru' ? 'Заблокировать' : language === 'tr' ? 'Paneli kilitle' : 'Lock dashboard'}</span>
          </button>
        )}
        <div className="flex items-center justify-between gap-2">
        <button
          type="button"
          onClick={cycleTheme}
          title={t.appearance}
          className="h-8 px-2.5 rounded-lg bg-[var(--bg-subtle)] hover:border-[var(--border-strong)] border border-[var(--border-subtle)] text-xs text-[var(--text-secondary)] hover:text-[var(--text-primary)] inline-flex items-center gap-1.5 transition-colors duration-150"
        >
          {themeMode === 'dark' ? (
            <Moon size={13} strokeWidth={1.6} />
          ) : themeMode === 'light' ? (
            <Sun size={13} strokeWidth={1.6} />
          ) : (
            <Monitor size={13} strokeWidth={1.6} />
          )}
          <span>
            {themeMode === 'dark' ? t.theme_dark : themeMode === 'light' ? t.theme_light : t.theme_system}
          </span>
        </button>

        <select
          aria-label={t.language}
          value={language}
          onChange={(e) => setLanguage(e.target.value as any)}
          className="h-8 px-2 rounded-lg bg-[var(--bg-subtle)] hover:border-[var(--border-strong)] border border-[var(--border-subtle)] text-xs font-mono text-[var(--text-secondary)] hover:text-[var(--text-primary)] focus:outline-none focus:border-[var(--accent)] cursor-pointer transition-colors duration-150"
        >
          {SUPPORTED_LANGUAGES.map((langOpt) => (
            <option key={langOpt.code} value={langOpt.code}>
              {langOpt.code.toUpperCase()}
            </option>
          ))}
        </select>
        </div>
      </div>
    </div>
  );

  return (
    <div className="min-h-screen bg-[var(--bg-canvas)] text-[var(--text-primary)] flex">
      {/* Desktop Persistent Sidebar */}
      <aside className="hidden lg:flex lg:flex-col lg:w-64 lg:fixed lg:inset-y-0 lg:left-0 bg-[var(--bg-sidebar)] border-r border-[var(--border-subtle)] z-30">
        {renderSidebarContent(false)}
      </aside>

      {/* Mobile Slide-Over Drawer */}
      {mobileMenuOpen && (
        <div
          role="dialog"
          aria-modal="true"
          className="fixed inset-0 z-50 lg:hidden flex animate-backdrop"
        >
          <div
            className="fixed inset-0 bg-black/50 backdrop-blur-[2px]"
            onClick={() => setMobileMenuOpen(false)}
          />
          <aside className="relative z-10 w-72 max-w-[85vw] h-full bg-[var(--bg-sidebar)] border-r border-[var(--border-strong)] shadow-2xl">
            {renderSidebarContent(true)}
          </aside>
        </div>
      )}

      {/* Main Content Area */}
      <div className="flex-1 flex flex-col min-w-0 lg:pl-64">
        {/* Mobile Top Navigation Bar */}
        <header className="lg:hidden sticky top-0 z-30 h-14 px-4 bg-[var(--bg-canvas)] border-b border-[var(--border-subtle)] flex items-center justify-between gap-3">
          <div className="flex items-center gap-2.5 min-w-0">
            <button
              type="button"
              onClick={() => setMobileMenuOpen(true)}
              aria-label="Open menu"
              className="w-9 h-9 rounded-lg bg-[var(--bg-surface)] border border-[var(--border-subtle)] flex items-center justify-center text-[var(--text-secondary)] hover:text-[var(--text-primary)] shrink-0"
            >
              <IGMenuIcon size={17} strokeWidth={1.85} />
            </button>
            <div className="flex items-center gap-2 min-w-0">
              <span
                className={`w-1.5 h-1.5 rounded-full shrink-0 ${
                  wsConnected ? 'bg-emerald-500' : 'bg-amber-500'
                }`}
              />
              <span className="text-sm font-semibold text-[var(--text-primary)] truncate">
                {activeTitle}
              </span>
            </div>
          </div>

          <div className="flex items-center gap-1.5 shrink-0">
            {pinEnabled && onLockNow && (
              <button
                type="button"
                onClick={onLockNow}
                title={language === 'az' ? 'Paneli kilidlə' : 'Lock dashboard'}
                aria-label={language === 'az' ? 'Paneli kilidlə' : 'Lock dashboard'}
                className="w-9 h-9 rounded-lg bg-amber-500/10 border border-amber-500/25 flex items-center justify-center text-amber-700 dark:text-amber-400"
              >
                <Lock size={15} strokeWidth={1.6} />
              </button>
            )}
            <button
              type="button"
              onClick={() => onNavigate('notifications')}
              aria-label={t.notifications_center}
              className="relative w-9 h-9 rounded-lg bg-[var(--bg-surface)] border border-[var(--border-subtle)] flex items-center justify-center text-[var(--text-secondary)] hover:text-[var(--text-primary)]"
            >
              <IGHeartIcon
                size={17}
                filled={!selectedTarget && activeView === 'notifications'}
                strokeWidth={1.85}
              />
              {unreadNotificationsCount > 0 && (
                <span className="absolute -top-1 -right-1 min-w-[16px] h-4 px-1 rounded-full bg-[#ff3040] text-white text-[10px] font-mono font-medium tabular-nums inline-flex items-center justify-center">
                  {unreadNotificationsCount > 99 ? '99+' : unreadNotificationsCount}
                </span>
              )}
            </button>
            <button
              type="button"
              onClick={onOpenAddTarget}
              aria-label={t.add_target}
              className="w-9 h-9 rounded-lg bg-[var(--accent)] text-white flex items-center justify-center"
            >
              <IGCreateBoxIcon size={17} strokeWidth={1.85} />
            </button>
          </div>
        </header>

        {/* Fluid View Canvas */}
        <div className="flex-1 min-w-0">{children}</div>
      </div>
    </div>
  );
};
