import React, { useState, useEffect } from 'react';
import { api } from '../../api/client';
import {
  ArchiverSpeedPreset,
  NotificationRule,
  PoolMode,
  SystemSettings,
  Target,
  ThemeMode,
  UpdateCheckResult,
  YtDlpQuality,
} from '../../types';
import { Card } from '../common/Card';
import { Button } from '../common/Button';
import { SegmentedControl } from '../common/SegmentedControl';
import { ConfirmDialog } from '../common/ConfirmDialog';
import { DataBackupSection } from './DataBackupSection';
import { RepostSettingsSection } from './RepostSettingsSection';
import { RelayGatewayCard } from './RelayGatewayCard';
import { useI18n, Language, SUPPORTED_LANGUAGES, normalizeLanguage } from '../../i18n';
import {
  Bell,
  Send,
  Key,
  CheckCircle2,
  SlidersHorizontal,
  Terminal,
  AlertCircle,
  Trash2,
  Palette,
  Globe,
  Sun,
  Moon,
  Monitor,
  ChevronRight,
  Download,
  Gauge,
  Copy,
  Share2,
  HardDrive,
  Shield,
  ShieldCheck,
  Lock,
  Unlock,
  Clock,
  RefreshCw,
  ExternalLink,
} from 'lucide-react';

type SettingsCategoryId =
  | 'general'
  | 'account'
  | 'archiver'
  | 'notifications'
  | 'security'
  | 'system';

interface SettingsViewProps {
  onBack?: () => void;
  onOpenDevLogs: () => void;
  onOpenDownloads?: () => void;
  onOpenStorage?: () => void;
  onLockNow?: () => void;
  onAuthStateChanged?: (enabled: boolean, timeoutMinutes: number, lockedNow: boolean) => void;
}

const SPEED_WORKERS: Record<ArchiverSpeedPreset, number> = {
  ECO: 2,
  BALANCED: 4,
  FAST: 6,
  TURBO: 10,
};

const DEFAULT_RULE = (scopeKey: string): NotificationRule => ({
  scope_key: scopeKey,
  enabled: true,
  privacy_change: true,
  bio_change: true,
  avatar_change: true,
  post_count_change: true,
  post_vanished: true,
  story_added: true,
  followers_change: true,
  following_change: true,
  quiet_start: null,
  quiet_end: null,
});

export const SettingsView: React.FC<SettingsViewProps> = ({
  onOpenDevLogs,
  onOpenDownloads,
  onOpenStorage,
  onLockNow,
  onAuthStateChanged,
}) => {
  const { language, setLanguage, themeMode, setThemeMode, t } = useI18n();
  const [activeCategory, setActiveCategory] = useState<SettingsCategoryId>('general');
  const [settings, setSettings] = useState<SystemSettings | null>(null);
  const [sessionCookie, setSessionCookie] = useState('');
  const [sessionCookieDirty, setSessionCookieDirty] = useState(false);
  const [tgToken, setTgToken] = useState('');
  const [tgChatId, setTgChatId] = useState('');
  const [enableTermux, setEnableTermux] = useState(true);
  const [notifLang, setNotifLang] = useState<Language>('en');

  const [archiverSpeed, setArchiverSpeed] = useState<ArchiverSpeedPreset>('BALANCED');
  const [downloadWorkers, setDownloadWorkers] = useState(4);
  const [maxPostsLimit, setMaxPostsLimit] = useState(50);
  const [ytDlpEnabled, setYtDlpEnabled] = useState(true);
  const [ytDlpQuality, setYtDlpQuality] = useState<YtDlpQuality>('BEST');
  const [autoDownloadMedia, setAutoDownloadMedia] = useState(true);
  const [commentConcurrency, setCommentConcurrency] = useState(2);
  const [commentMaxPerPost, setCommentMaxPerPost] = useState(0);

  const [poolMode, setPoolMode] = useState<PoolMode>('OFF');
  const [poolFixed, setPoolFixed] = useState(50);
  const [poolPercent, setPoolPercent] = useState(0.5);
  const [poolDigest, setPoolDigest] = useState(0);
  const [poolCooldown, setPoolCooldown] = useState(0);
  const [poolAntiFlicker, setPoolAntiFlicker] = useState(true);
  const [poolSpike, setPoolSpike] = useState(true);
  const [poolFollowing, setPoolFollowing] = useState(false);
  const [poolSuppressLogs, setPoolSuppressLogs] = useState(true);
  const [listGuard, setListGuard] = useState(true);

  const [saved, setSaved] = useState(false);
  const [copiedSession, setCopiedSession] = useState(false);
  const [saving, setSaving] = useState(false);
  const [savingSession, setSavingSession] = useState(false);
  const [confirmClearSession, setConfirmClearSession] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  // Tree Notification Rules state
  const [targets, setTargets] = useState<Target[]>([]);
  const [rules, setRules] = useState<NotificationRule[]>([]);
  const [selectedScope, setSelectedScope] = useState<string>('global');
  const [activeRule, setActiveRule] = useState<NotificationRule>(DEFAULT_RULE('global'));
  const [savingRule, setSavingRule] = useState(false);

  // PIN Lock & Privacy state
  const [pinEnabled, setPinEnabled] = useState(false);
  const [pinTimeout, setPinTimeout] = useState(15);
  const [vaultIsolated, setVaultIsolated] = useState(false);
  const [currentPin, setCurrentPin] = useState('');
  const [newPin, setNewPin] = useState('');
  const [confirmPin, setConfirmPin] = useState('');
  const [lockAfterSave, setLockAfterSave] = useState(true);
  const [disablePinInput, setDisablePinInput] = useState('');
  const [showDisablePin, setShowDisablePin] = useState(false);
  const [savingPin, setSavingPin] = useState(false);
  const [pinFeedback, setPinFeedback] = useState<{ kind: 'ok' | 'err'; text: string } | null>(null);

  // GitHub Release Update Check state
  const [updateInfo, setUpdateInfo] = useState<UpdateCheckResult | null>(null);
  const [checkingUpdate, setCheckingUpdate] = useState(false);

  const handleCheckUpdate = async (force = false) => {
    setCheckingUpdate(true);
    try {
      const res = await api.checkSystemUpdate(force);
      setUpdateInfo(res);
    } catch (e: any) {
      setErrorMsg(e?.message || 'Update check failed');
    } finally {
      setCheckingUpdate(false);
    }
  };

  useEffect(() => {
    api.checkSystemUpdate(false).then(setUpdateInfo).catch(() => {});
  }, []);

  const loadSettings = async () => {
    try {
      const [s, tgtList, ruleList, authStatus] = await Promise.all([
        api.getSettings(),
        api.getTargets().catch(() => [] as Target[]),
        api.getNotificationRules().catch(() => [] as NotificationRule[]),
        api.getAuthStatus().catch(() => ({ enabled: false, locked: false, timeout_minutes: 15, vault_isolated: false })),
      ]);
      setSettings(s);
      setTargets(tgtList);
      setRules(ruleList);
      setPinEnabled(Boolean(authStatus.enabled));
      setPinTimeout(authStatus.timeout_minutes || 15);
      setVaultIsolated(Boolean(authStatus.vault_isolated));
      const existing = ruleList.find((r) => r.scope_key === selectedScope);
      setActiveRule(existing ? { ...existing } : DEFAULT_RULE(selectedScope));
      setEnableTermux(s.enable_termux_api);
      setTgToken(s.telegram_bot_token);
      setTgChatId(s.telegram_chat_id);
      setNotifLang(normalizeLanguage(s.notification_language, 'en'));
      setArchiverSpeed(s.archiver_speed_preset || 'BALANCED');
      setDownloadWorkers(s.download_workers ?? 4);
      setMaxPostsLimit(s.max_posts_sync_limit ?? 50);
      setYtDlpEnabled(s.yt_dlp_enabled ?? true);
      setYtDlpQuality(s.yt_dlp_quality || 'BEST');
      setAutoDownloadMedia(s.auto_download_media ?? true);
      setCommentConcurrency(s.comment_archive_concurrency ?? 2);
      setCommentMaxPerPost(s.comment_archive_max_per_post ?? 0);
      setPoolMode(s.pool_mode || 'OFF');
      setPoolFixed(s.pool_fixed_threshold ?? 50);
      setPoolPercent(s.pool_percent_threshold ?? 0.5);
      setPoolDigest(s.pool_digest_minutes ?? 0);
      setPoolCooldown(s.pool_cooldown_minutes ?? 0);
      setPoolAntiFlicker(s.pool_anti_flicker ?? true);
      setPoolSpike(s.pool_spike_alert ?? true);
      setPoolFollowing(s.pool_apply_following ?? false);
      setPoolSuppressLogs(s.pool_suppress_logs ?? true);
      setListGuard(s.list_completeness_guard ?? true);
      if (s.has_session_cookie) {
        const exported = await api.exportSessionCookie().catch(() => '');
        if (exported) setSessionCookie(exported);
      } else {
        setSessionCookie('');
      }
      setSessionCookieDirty(false);
    } catch (e: any) {
      setErrorMsg(e?.message || t.toast_check_failed);
    }
  };

  useEffect(() => {
    loadSettings();
  }, []);

  const flashSaved = () => {
    setSaved(true);
    window.setTimeout(() => setSaved(false), 2400);
  };

  const handleSave = async (e?: React.FormEvent) => {
    e?.preventDefault();
    setSaving(true);
    setErrorMsg(null);
    try {
      await api.updateSettings({
        enable_termux_api: enableTermux,
        telegram_bot_token: tgToken,
        telegram_chat_id: tgChatId,
        notification_language: notifLang,
        session_cookie: sessionCookieDirty && sessionCookie.trim() ? sessionCookie.trim() : undefined,
        archiver_speed_preset: archiverSpeed,
        download_workers: downloadWorkers,
        max_posts_sync_limit: maxPostsLimit,
        yt_dlp_enabled: ytDlpEnabled,
        yt_dlp_quality: ytDlpQuality,
        auto_download_media: autoDownloadMedia,
        comment_archive_concurrency: commentConcurrency,
        comment_archive_max_per_post: commentMaxPerPost,
        pool_mode: poolMode,
        pool_fixed_threshold: poolFixed,
        pool_percent_threshold: poolPercent,
        pool_digest_minutes: poolDigest,
        pool_cooldown_minutes: poolCooldown,
        pool_anti_flicker: poolAntiFlicker,
        pool_spike_alert: poolSpike,
        pool_apply_following: poolFollowing,
        pool_suppress_logs: poolSuppressLogs,
        list_completeness_guard: listGuard,
      });
      setSessionCookieDirty(false);
      await loadSettings();
      flashSaved();
    } catch (e: any) {
      setErrorMsg(e?.message || t.toast_check_failed);
    } finally {
      setSaving(false);
    }
  };

  const handleSaveSessionOnly = async () => {
    if (!sessionCookie.trim()) return;
    setSavingSession(true);
    setErrorMsg(null);
    try {
      await api.updateSettings({ session_cookie: sessionCookie.trim() });
      setSessionCookieDirty(false);
      await loadSettings();
      flashSaved();
    } catch (e: any) {
      setErrorMsg(e?.message || t.toast_check_failed);
    } finally {
      setSavingSession(false);
    }
  };

  const handleClearSession = async () => {
    setConfirmClearSession(false);
    setSavingSession(true);
    setErrorMsg(null);
    try {
      await api.updateSettings({ clear_session_cookie: true });
      setSessionCookie('');
      setSessionCookieDirty(false);
      await loadSettings();
      flashSaved();
    } catch (e: any) {
      setErrorMsg(e?.message || t.toast_check_failed);
    } finally {
      setSavingSession(false);
    }
  };

  const themeCards: {
    mode: ThemeMode;
    label: string;
    icon: React.ReactNode;
    previewBg: string;
    previewCard: string;
    previewBar: string;
  }[] = [
    {
      mode: 'light',
      label: t.theme_light,
      icon: <Sun size={14} strokeWidth={1.75} />,
      previewBg: 'bg-[#F4F5F7]',
      previewCard: 'bg-white border-slate-200',
      previewBar: 'bg-slate-300',
    },
    {
      mode: 'dark',
      label: t.theme_dark,
      icon: <Moon size={14} strokeWidth={1.6} />,
      previewBg: 'bg-[#141415]',
      previewCard: 'bg-[#19191b] border-white/10',
      previewBar: 'bg-zinc-600',
    },
    {
      mode: 'system',
      label: t.theme_system,
      icon: <Monitor size={14} strokeWidth={1.6} />,
      previewBg: 'bg-gradient-to-r from-[#FAFAFA] from-50% to-[#141415] to-50%',
      previewCard: 'bg-white/85 dark:bg-[#19191b]/90 border-zinc-300/60 dark:border-white/10',
      previewBar: 'bg-[#0C7FF2]',
    },
  ];

  const ToggleRow = ({
    title,
    desc,
    checked,
    onChange,
  }: {
    title: string;
    desc: string;
    checked: boolean;
    onChange: (next: boolean) => void;
  }) => (
    <div className="flex items-center justify-between gap-4 py-2">
      <div className="min-w-0">
        <div className="text-xs font-medium text-[var(--text-primary)]">{title}</div>
        <div className="text-[11px] text-[var(--text-muted)] leading-relaxed mt-0.5">{desc}</div>
      </div>
      <button
        type="button"
        role="switch"
        aria-checked={checked}
        onClick={() => onChange(!checked)}
        className={`w-11 h-6 rounded-full p-0.5 transition-colors duration-150 shrink-0 ${
          checked ? 'bg-[#0C7FF2]' : 'bg-[var(--border-strong)]'
        }`}
      >
        <div
          className={`w-5 h-5 rounded-full bg-white shadow-xs transition-transform duration-200 ease-[cubic-bezier(0.22,1,0.36,1)] ${
            checked ? 'translate-x-5' : 'translate-x-0'
          }`}
        />
      </button>
    </div>
  );

  const catText = (az: string, en: string, ru: string, tr: string) =>
    language === 'az' ? az : language === 'ru' ? ru : language === 'tr' ? tr : en;

  const categories: {
    id: SettingsCategoryId;
    title: string;
    subtitle: string;
    icon: React.ReactNode;
    statusDot?: 'ok' | 'accent';
  }[] = [
    {
      id: 'general',
      title: catText('Ümumi və Görünüş', 'General & Appearance', 'Общие и вид', 'Genel ve Görünüm'),
      subtitle: `${themeMode === 'dark' ? t.theme_dark : themeMode === 'light' ? t.theme_light : t.theme_system} · ${language.toUpperCase()}`,
      icon: <Palette size={16} strokeWidth={1.75} />,
    },
    {
      id: 'account',
      title: catText('Hesab və Bulud API', 'Account & Cloud API', 'Аккаунт и Cloud API', 'Hesap ve Bulut API'),
      subtitle: settings?.has_session_cookie ? t.session_connected : t.session_not_set,
      icon: <Key size={16} strokeWidth={1.75} />,
      statusDot: settings?.has_session_cookie ? 'ok' : undefined,
    },
    {
      id: 'archiver',
      title: catText('Arxivator və Media', 'Archiver & Media', 'Архиватор и медиа', 'Arşivleyici ve Medya'),
      subtitle: `${archiverSpeed} · ${downloadWorkers}x`,
      icon: <Download size={16} strokeWidth={1.75} />,
    },
    {
      id: 'notifications',
      title: catText('Bildirişlər və Qaydalar', 'Notifications & Rules', 'Уведомления и правила', 'Bildirimler ve Kurallar'),
      subtitle: enableTermux
        ? `Termux · ${poolMode === 'OFF' ? t.batch_off : poolMode}`
        : poolMode === 'OFF'
        ? t.batch_off
        : poolMode,
      icon: <Bell size={16} strokeWidth={1.75} />,
    },
    {
      id: 'security',
      title: catText('Təhlükəsizlik və PIN', 'Security & Privacy', 'Безопасность и PIN', 'Güvenlik ve PIN'),
      subtitle: pinEnabled ? `PIN · ${pinTimeout}m` : t.batch_off,
      icon: <Shield size={16} strokeWidth={1.75} />,
      statusDot: pinEnabled ? 'ok' : undefined,
    },
    {
      id: 'system',
      title: catText('Ehtiyat, Yeniləmə və Sistem', 'Backup, Updates & System', 'Бэкап, обновления и система', 'Yedek, Güncelleme ve Sistem'),
      subtitle: updateInfo?.update_available
        ? `v${updateInfo.latest_version}`
        : updateInfo
        ? `v${updateInfo.current_version}`
        : t.section_diagnostics,
      icon: <HardDrive size={16} strokeWidth={1.75} />,
      statusDot: updateInfo?.update_available ? 'accent' : undefined,
    },
  ];

  const activeCategoryMeta = categories.find((c) => c.id === activeCategory) || categories[0];

  return (
    <div className="max-w-5xl mx-auto px-4 sm:px-6 lg:px-8 pt-6 pb-24 space-y-5">
      {/* Page Header */}
      <div className="flex flex-col sm:flex-row sm:items-end justify-between gap-3 pb-4 border-b border-[var(--border-subtle)]">
        <div className="min-w-0">
          <h1 className="text-xl font-semibold tracking-tight text-[var(--text-primary)] truncate">
            {t.settings}
          </h1>
          <p className="text-xs text-[var(--text-muted)] mt-1 truncate">{t.settings_subtitle}</p>
        </div>

        <div className="flex items-center gap-2 shrink-0 self-start sm:self-auto">
          {saved && (
            <span className="inline-flex items-center gap-1.5 text-xs font-medium text-emerald-600 dark:text-emerald-400 bg-emerald-500/10 px-3 py-1.5 rounded-lg border border-emerald-500/20 animate-toast">
              <CheckCircle2 size={14} strokeWidth={1.6} />
              {t.saved}
            </span>
          )}
          {(activeCategory === 'archiver' || activeCategory === 'notifications') && (
            <Button
              type="button"
              variant="primary"
              size="sm"
              disabled={saving}
              onClick={() => handleSave()}
            >
              {saving ? t.saving : t.save}
            </Button>
          )}
        </div>
      </div>

      {errorMsg && (
        <div className="rounded-xl border border-rose-500/30 bg-rose-500/10 px-4 py-3 text-xs text-rose-600 dark:text-rose-400 flex items-center gap-2.5 animate-toast">
          <AlertCircle size={15} strokeWidth={1.75} className="shrink-0" />
          <span>{errorMsg}</span>
        </div>
      )}

      {/* Mobile & Tablet Category Bar */}
      <div className="lg:hidden -mx-4 px-4 sm:mx-0 sm:px-0 overflow-x-auto pb-1">
        <div className="flex items-center gap-2 w-max min-w-full">
          {categories.map((cat) => {
            const active = activeCategory === cat.id;
            return (
              <button
                key={cat.id}
                type="button"
                onClick={() => setActiveCategory(cat.id)}
                className={`relative inline-flex items-center gap-2 px-3 py-2 rounded-xl border text-xs font-medium whitespace-nowrap transition-[border-color,background-color,color,transform] duration-150 active:scale-[0.98] ${
                  active
                    ? 'border-[#0C7FF2] bg-[var(--accent-soft)] text-[#0C7FF2] dark:text-[#58A6FF]'
                    : 'border-[var(--border-subtle)] bg-[var(--bg-surface)] text-[var(--text-secondary)] hover:border-[var(--border-strong)]'
                }`}
              >
                <span className="shrink-0">{cat.icon}</span>
                <span>{cat.title}</span>
                {cat.statusDot && (
                  <span
                    className={`w-1.5 h-1.5 rounded-full shrink-0 ${
                      cat.statusDot === 'ok' ? 'bg-emerald-500' : 'bg-[#0C7FF2]'
                    }`}
                  />
                )}
              </button>
            );
          })}
        </div>
      </div>

      {/* Categorized 2-Column Layout */}
      <div className="lg:grid lg:grid-cols-[248px_1fr] lg:gap-6 lg:items-start">
        {/* Desktop Category Sidebar */}
        <nav
          aria-label={t.settings}
          className="hidden lg:flex flex-col gap-1.5 sticky top-20 p-1.5 rounded-2xl border border-[var(--border-subtle)] bg-[var(--bg-surface)]"
        >
          {categories.map((cat) => {
            const active = activeCategory === cat.id;
            return (
              <button
                key={cat.id}
                type="button"
                onClick={() => setActiveCategory(cat.id)}
                className={`w-full flex items-center gap-3 px-3 py-2.5 rounded-xl text-left transition-[background-color,color,border-color] duration-150 ${
                  active
                    ? 'bg-[var(--accent-soft)] text-[#0C7FF2] dark:text-[#58A6FF]'
                    : 'text-[var(--text-primary)] hover:bg-[var(--bg-subtle)]'
                }`}
              >
                <div
                  className={`w-8 h-8 rounded-lg flex items-center justify-center shrink-0 ${
                    active
                      ? 'bg-[#0C7FF2] text-white'
                      : 'bg-[var(--bg-subtle)] text-[var(--text-secondary)]'
                  }`}
                >
                  {cat.icon}
                </div>
                <div className="min-w-0 flex-1">
                  <div className="text-xs font-semibold truncate">{cat.title}</div>
                  <div className="text-[11px] text-[var(--text-muted)] truncate mt-0.5">
                    {cat.subtitle}
                  </div>
                </div>
                {cat.statusDot && (
                  <span
                    className={`w-2 h-2 rounded-full shrink-0 ${
                      cat.statusDot === 'ok' ? 'bg-emerald-500' : 'bg-[#0C7FF2]'
                    }`}
                  />
                )}
              </button>
            );
          })}
        </nav>

        {/* Active Category Content */}
        <div className="min-w-0 space-y-6">
          <div className="flex items-center justify-between gap-3 px-1">
            <div className="flex items-center gap-2.5 min-w-0">
              <div className="w-7 h-7 rounded-lg bg-[var(--accent-soft)] text-[#0C7FF2] dark:text-[#58A6FF] flex items-center justify-center shrink-0">
                {activeCategoryMeta.icon}
              </div>
              <div className="min-w-0">
                <div className="text-sm font-semibold text-[var(--text-primary)] truncate">
                  {activeCategoryMeta.title}
                </div>
                <div className="text-[11px] text-[var(--text-muted)] truncate">
                  {activeCategoryMeta.subtitle}
                </div>
              </div>
            </div>
          </div>

        {/* Category 1: General & Appearance */}
        {activeCategory === 'general' && (
        <section className="space-y-2.5">
          <h2 className="text-xs font-medium text-[var(--text-muted)] px-1">
            {t.section_appearance_lang}
          </h2>
          <Card className="space-y-5">
            {/* Theme Selector (3 mini previews like Android/TourJet) */}
            <div className="space-y-3">
              <div className="flex items-center gap-2.5">
                <div className="w-8 h-8 rounded-lg bg-[var(--bg-subtle)] text-[var(--text-secondary)] flex items-center justify-center">
                  <Palette size={16} strokeWidth={1.75} />
                </div>
                <div>
                  <div className="text-sm font-medium text-[var(--text-primary)]">{t.appearance}</div>
                  <div className="text-xs text-[var(--text-muted)]">{t.appearance_desc}</div>
                </div>
              </div>

              <div className="grid grid-cols-3 gap-3">
                {themeCards.map((card) => {
                  const active = themeMode === card.mode;
                  return (
                    <button
                      key={card.mode}
                      type="button"
                      onClick={() => setThemeMode(card.mode)}
                      className={`group rounded-xl p-2.5 border text-left transition-[border-color,background-color,transform] duration-150 active:scale-[0.98] ${
                        active
                          ? 'border-[#0C7FF2] bg-[var(--accent-soft)]'
                          : 'border-[var(--border-subtle)] bg-[var(--bg-subtle)] hover:border-[var(--border-strong)]'
                      }`}
                    >
                      <div
                        className={`h-16 rounded-lg p-2 border border-black/5 dark:border-white/5 flex flex-col justify-between ${card.previewBg}`}
                      >
                        <div className="flex items-center gap-1">
                          <span className="w-1.5 h-1.5 rounded-full bg-[#0C7FF2]" />
                          <span className={`h-1 w-8 rounded-full ${card.previewBar} opacity-60`} />
                        </div>
                        <div className={`h-7 rounded-md border p-1.5 space-y-1 ${card.previewCard}`}>
                          <div className={`h-1 w-10 rounded-full ${card.previewBar}`} />
                          <div className={`h-1 w-6 rounded-full ${card.previewBar} opacity-50`} />
                        </div>
                      </div>
                      <div className="mt-2 flex items-center justify-between gap-1 px-0.5">
                        <span
                          className={`text-xs font-medium ${
                            active ? 'text-[#0C7FF2] dark:text-[#58A6FF]' : 'text-[var(--text-secondary)]'
                          }`}
                        >
                          {card.label}
                        </span>
                        <span className={active ? 'text-[#0C7FF2] dark:text-[#58A6FF]' : 'text-[var(--text-muted)]'}>
                          {card.icon}
                        </span>
                      </div>
                    </button>
                  );
                })}
              </div>
            </div>

            <div className="border-t border-[var(--border-subtle)] pt-5 space-y-3">
              <div className="flex items-center gap-2.5">
                <div className="w-8 h-8 rounded-lg bg-[var(--bg-subtle)] text-[var(--text-secondary)] flex items-center justify-center">
                  <Globe size={16} strokeWidth={1.75} />
                </div>
                <div>
                  <div className="text-sm font-medium text-[var(--text-primary)]">{t.language}</div>
                  <div className="text-xs text-[var(--text-muted)]">{t.language_desc}</div>
                </div>
              </div>

              <div className="grid grid-cols-2 sm:grid-cols-4 gap-2">
                {SUPPORTED_LANGUAGES.map((opt) => {
                  const active = language === opt.code;
                  return (
                    <button
                      key={opt.code}
                      type="button"
                      onClick={() => setLanguage(opt.code)}
                      className={`flex items-center justify-between gap-2 px-3 py-2 rounded-xl border text-left transition-[border-color,background-color,transform] duration-150 active:scale-[0.98] ${
                        active
                          ? 'border-[#0C7FF2] bg-[var(--accent-soft)] text-[#0C7FF2] dark:text-[#58A6FF]'
                          : 'border-[var(--border-subtle)] bg-[var(--bg-subtle)] text-[var(--text-primary)] hover:border-[var(--border-strong)]'
                      }`}
                    >
                      <div className="min-w-0">
                        <div className="text-xs font-medium truncate">{opt.nativeName}</div>
                        <div className="text-[10px] text-[var(--text-muted)] truncate">{opt.englishName}</div>
                      </div>
                      <span
                        className={`text-[10px] font-mono font-semibold px-1.5 py-0.5 rounded-md shrink-0 ${
                          active
                            ? 'bg-[#0C7FF2] text-white'
                            : 'bg-[var(--bg-surface)] text-[var(--text-muted)] border border-[var(--border-subtle)]'
                        }`}
                      >
                        {opt.shortCode}
                      </span>
                    </button>
                  );
                })}
              </div>
            </div>
          </Card>
        </section>
        )}

        {/* Category 2: Account & Cloud API */}
        {activeCategory === 'account' && (
          <div className="space-y-6">
            {/* Cloud API Gateway */}
            <RelayGatewayCard />

            {/* Section 2: Instagram Session */}
            <section className="space-y-2.5">
              <h2 className="text-xs font-medium text-[var(--text-muted)] px-1">{t.section_session}</h2>
          <Card className="space-y-4">
            <div className="flex items-center justify-between gap-3">
              <div className="flex items-center gap-2.5 min-w-0">
                <div className="w-8 h-8 rounded-lg bg-[var(--bg-subtle)] text-[var(--text-secondary)] flex items-center justify-center shrink-0">
                  <Key size={16} strokeWidth={1.75} />
                </div>
                <div className="min-w-0">
                  <div className="text-sm font-medium text-[var(--text-primary)]">{t.session_title}</div>
                  <div className="text-xs text-[var(--text-muted)]">{t.session_desc}</div>
                </div>
              </div>
              <span
                className={`shrink-0 text-xs font-medium px-2.5 py-1 rounded-lg border ${
                  settings?.has_session_cookie
                    ? 'bg-emerald-500/12 text-emerald-700 dark:text-emerald-400 border-emerald-500/20'
                    : 'bg-[var(--bg-subtle)] text-[var(--text-muted)] border-[var(--border-subtle)]'
                }`}
              >
                {settings?.has_session_cookie ? t.session_connected : t.session_not_set}
              </span>
            </div>

            <textarea
              rows={2}
              placeholder={t.session_placeholder}
              value={sessionCookie}
              onChange={(e) => {
                setSessionCookie(e.target.value);
                setSessionCookieDirty(true);
              }}
              className="w-full bg-[var(--bg-subtle)] border border-[var(--border-subtle)] focus:border-[#0C7FF2] rounded-xl p-3 text-xs font-mono text-[var(--text-primary)] placeholder:text-[var(--text-muted)] resize-none focus:outline-none transition-colors duration-150"
            />

            <div className="grid grid-cols-2 gap-2.5">
              <Button
                type="button"
                variant="primary"
                size="md"
                onClick={handleSaveSessionOnly}
                disabled={savingSession || !sessionCookie.trim()}
              >
                {t.session_save}
              </Button>
              <Button
                type="button"
                variant="danger"
                size="md"
                icon={<Trash2 size={14} strokeWidth={1.75} />}
                onClick={() => setConfirmClearSession(true)}
                disabled={savingSession || !settings?.has_session_cookie}
              >
                {t.session_clear}
              </Button>
            </div>

            {settings?.has_session_cookie && (
              <div className="grid grid-cols-2 gap-2.5">
                <Button
                  type="button"
                  variant="secondary"
                  size="md"
                  icon={<Copy size={14} strokeWidth={1.75} />}
                  onClick={async () => {
                    const val = sessionCookie.trim() || (await api.exportSessionCookie().catch(() => ''));
                    if (val) {
                      await navigator.clipboard?.writeText(val).catch(() => {});
                      setCopiedSession(true);
                      window.setTimeout(() => setCopiedSession(false), 2000);
                    }
                  }}
                >
                  {copiedSession ? t.session_copied : t.session_copy}
                </Button>
                <Button
                  type="button"
                  variant="secondary"
                  size="md"
                  icon={<Share2 size={14} strokeWidth={1.75} />}
                  onClick={async () => {
                    const val = sessionCookie.trim() || (await api.exportSessionCookie().catch(() => ''));
                    if (!val) return;
                    const blob = new Blob([val], { type: 'text/plain;charset=utf-8' });
                    const url = URL.createObjectURL(blob);
                    const a = document.createElement('a');
                    a.href = url;
                    a.download = 'instalogger_session_cookie.txt';
                    a.click();
                    URL.revokeObjectURL(url);
                  }}
                >
                  {t.session_export}
                </Button>
              </div>
            )}
          </Card>
        </section>
          </div>
        )}

        {/* Category 4 (Notifications & Rules) — Part 1: Alert Channels */}
        {activeCategory === 'notifications' && (
        <form onSubmit={handleSave} className="space-y-6">
          {/* Section 3: Notifications & Alert Language */}
          <section className="space-y-2.5">
            <h2 className="text-xs font-medium text-[var(--text-muted)] px-1">
              {t.section_notifications}
            </h2>
            <Card className="space-y-4">
              <div className="space-y-2.5">
                <div className="flex items-center gap-2.5">
                  <div className="w-8 h-8 rounded-lg bg-[var(--bg-subtle)] text-[var(--text-secondary)] flex items-center justify-center">
                    <Bell size={16} strokeWidth={1.75} />
                  </div>
                  <div>
                    <div className="text-sm font-medium text-[var(--text-primary)]">{t.notif_lang_title}</div>
                    <div className="text-xs text-[var(--text-muted)]">{t.notif_lang_desc}</div>
                  </div>
                </div>
                <div className="grid grid-cols-2 sm:grid-cols-4 gap-2">
                  {SUPPORTED_LANGUAGES.map((opt) => {
                    const active = notifLang === opt.code;
                    return (
                      <button
                        key={opt.code}
                        type="button"
                        onClick={() => setNotifLang(opt.code)}
                        className={`flex items-center justify-between gap-2 px-3 py-2 rounded-xl border text-left transition-[border-color,background-color,transform] duration-150 active:scale-[0.98] ${
                          active
                            ? 'border-[#0C7FF2] bg-[var(--accent-soft)] text-[#0C7FF2] dark:text-[#58A6FF]'
                            : 'border-[var(--border-subtle)] bg-[var(--bg-subtle)] text-[var(--text-primary)] hover:border-[var(--border-strong)]'
                        }`}
                      >
                        <span className="text-xs font-medium truncate">{opt.nativeName}</span>
                        <span
                          className={`text-[10px] font-mono font-semibold px-1.5 py-0.5 rounded-md shrink-0 ${
                            active
                              ? 'bg-[#0C7FF2] text-white'
                              : 'bg-[var(--bg-surface)] text-[var(--text-muted)] border border-[var(--border-subtle)]'
                          }`}
                        >
                          {opt.shortCode}
                        </span>
                      </button>
                    );
                  })}
                </div>
              </div>

              <div className="border-t border-[var(--border-subtle)] pt-3">
                <ToggleRow
                  title={t.notif_termux_title}
                  desc={t.notif_termux_desc}
                  checked={enableTermux}
                  onChange={setEnableTermux}
                />
              </div>

              <div className="border-t border-[var(--border-subtle)] pt-4 space-y-3">
                <div className="flex items-center gap-2 text-xs font-medium text-[var(--text-primary)]">
                  <Send size={14} strokeWidth={1.75} className="text-[var(--text-secondary)]" />
                  <span>{t.notif_telegram_title}</span>
                </div>
                <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                  <input
                    type="password"
                    placeholder={t.notif_telegram_token}
                    value={tgToken}
                    onChange={(e) => setTgToken(e.target.value)}
                    className="w-full h-10 bg-[var(--bg-subtle)] border border-[var(--border-subtle)] focus:border-[#0C7FF2] rounded-xl px-3.5 text-xs font-mono text-[var(--text-primary)] placeholder:text-[var(--text-muted)] focus:outline-none transition-colors duration-150"
                  />
                  <input
                    type="text"
                    placeholder={t.notif_telegram_chat}
                    value={tgChatId}
                    onChange={(e) => setTgChatId(e.target.value)}
                    className="w-full h-10 bg-[var(--bg-subtle)] border border-[var(--border-subtle)] focus:border-[#0C7FF2] rounded-xl px-3.5 text-xs font-mono text-[var(--text-primary)] placeholder:text-[var(--text-muted)] focus:outline-none transition-colors duration-150"
                  />
                </div>
              </div>
            </Card>
          </section>
        </form>
        )}

        {/* Category 3: Archiver & Media */}
        {activeCategory === 'archiver' && (
        <div className="space-y-6">
        <form onSubmit={handleSave} className="space-y-6">
          {/* Section 4: Downloads & Media Engine */}
          <section className="space-y-2.5">
            <h2 className="text-xs font-medium text-[var(--text-muted)] px-1">
              {t.section_downloads}
            </h2>
            <Card className="space-y-4">
              <div className="flex items-center justify-between gap-3">
                <div className="flex items-center gap-2.5 min-w-0">
                  <div className="w-8 h-8 rounded-lg bg-[var(--bg-subtle)] text-[var(--text-secondary)] flex items-center justify-center shrink-0">
                    <Download size={16} strokeWidth={1.75} />
                  </div>
                  <div className="min-w-0">
                    <div className="text-sm font-medium text-[var(--text-primary)] truncate">
                      {t.dl_engine_title}
                    </div>
                    <div className="text-xs text-[var(--text-muted)]">{t.dl_engine_desc}</div>
                  </div>
                </div>
                <span
                  className={`shrink-0 text-xs font-medium px-2.5 py-1 rounded-lg border ${
                    settings?.yt_dlp_available
                      ? 'bg-emerald-500/12 text-emerald-700 dark:text-emerald-400 border-emerald-500/20'
                      : 'bg-amber-500/12 text-amber-700 dark:text-amber-300 border-amber-500/20'
                  }`}
                >
                  {settings?.yt_dlp_available ? t.dl_engine_ready : t.dl_engine_fallback}
                </span>
              </div>

              <div className="border-t border-[var(--border-subtle)] pt-3">
                <ToggleRow
                  title={t.dl_engine_title}
                  desc={t.dl_engine_desc}
                  checked={ytDlpEnabled}
                  onChange={setYtDlpEnabled}
                />
              </div>

              <div className={`collapse-grid ${ytDlpEnabled ? 'is-open' : ''}`}>
                <div className="space-y-2 pt-1">
                  <label className="block text-xs font-medium text-[var(--text-secondary)]">
                    {t.dl_quality_title}
                  </label>
                  <SegmentedControl<YtDlpQuality>
                    value={ytDlpQuality}
                    onChange={setYtDlpQuality}
                    options={[
                      { value: 'BEST', label: t.dl_quality_best },
                      { value: 'HD_1080', label: '1080p' },
                      { value: 'HD_720', label: '720p' },
                      { value: 'DATA_SAVER', label: '480p' },
                    ]}
                  />
                </div>
              </div>

              <div className="border-t border-[var(--border-subtle)] pt-4 space-y-3">
                <div className="flex items-center gap-2.5">
                  <div className="w-8 h-8 rounded-lg bg-[var(--bg-subtle)] text-[var(--text-secondary)] flex items-center justify-center shrink-0">
                    <Gauge size={16} strokeWidth={1.75} />
                  </div>
                  <div>
                    <div className="text-sm font-medium text-[var(--text-primary)]">
                      {t.dl_speed_title}
                    </div>
                    <div className="text-xs text-[var(--text-muted)]">{t.dl_speed_desc}</div>
                  </div>
                </div>

                <SegmentedControl<ArchiverSpeedPreset>
                  value={archiverSpeed}
                  onChange={(preset) => {
                    setArchiverSpeed(preset);
                    setDownloadWorkers(SPEED_WORKERS[preset]);
                  }}
                  options={[
                    { value: 'ECO', label: t.dl_speed_eco },
                    { value: 'BALANCED', label: t.dl_speed_balanced },
                    { value: 'FAST', label: t.dl_speed_fast },
                    { value: 'TURBO', label: t.dl_speed_turbo },
                  ]}
                />

                <div className="grid grid-cols-1 sm:grid-cols-2 gap-4 pt-2">
                  <div className="space-y-2">
                    <label className="block text-xs font-medium text-[var(--text-secondary)]">
                      {t.dl_workers_title}
                    </label>
                    <div className="flex flex-wrap gap-1.5">
                      {[1, 2, 4, 6, 8, 10].map((w) => (
                        <button
                          key={w}
                          type="button"
                          onClick={() => setDownloadWorkers(w)}
                          className={`h-8 px-3 rounded-lg text-xs font-mono tabular-nums border transition-colors duration-150 ${
                            downloadWorkers === w
                              ? 'bg-[var(--accent-soft)] border-[#0C7FF2] text-[#0C7FF2] dark:text-[#58A6FF] font-medium'
                              : 'bg-[var(--bg-subtle)] border-[var(--border-subtle)] text-[var(--text-secondary)] hover:border-[var(--border-strong)]'
                          }`}
                        >
                          {w}x
                        </button>
                      ))}
                    </div>
                  </div>

                  <div className="space-y-2">
                    <label className="block text-xs font-medium text-[var(--text-secondary)]">
                      {t.dl_max_posts_title}
                    </label>
                    <div className="flex flex-wrap gap-1.5">
                      {[24, 50, 100, 250, 0].map((limit) => (
                        <button
                          key={limit}
                          type="button"
                          onClick={() => setMaxPostsLimit(limit)}
                          className={`h-8 px-2.5 rounded-lg text-xs tabular-nums border transition-colors duration-150 ${
                            maxPostsLimit === limit
                              ? 'bg-[var(--accent-soft)] border-[#0C7FF2] text-[#0C7FF2] dark:text-[#58A6FF] font-medium'
                              : 'bg-[var(--bg-subtle)] border-[var(--border-subtle)] text-[var(--text-secondary)] hover:border-[var(--border-strong)]'
                          }`}
                        >
                          {limit === 0 ? t.dl_max_posts_unlimited : limit}
                        </button>
                      ))}
                    </div>
                  </div>
                </div>
              </div>

              <div className="border-t border-[var(--border-subtle)] pt-3">
                <ToggleRow
                  title={t.dl_auto_title}
                  desc={t.dl_auto_desc}
                  checked={autoDownloadMedia}
                  onChange={setAutoDownloadMedia}
                />
              </div>

              <div className="border-t border-[var(--border-subtle)] pt-4 grid grid-cols-1 sm:grid-cols-2 gap-4">
                <div className="space-y-2">
                  <label className="block text-xs font-medium text-[var(--text-secondary)]">
                    {language === 'az'
                      ? 'Şərh arxivatoru paralellik'
                      : language === 'ru'
                      ? 'Потоки архиватора комментариев'
                      : language === 'tr'
                      ? 'Yorum arşivleyici eşzamanlılık'
                      : 'Comment archiver concurrency'}
                  </label>
                  <div className="flex flex-wrap gap-1.5">
                    {[1, 2, 3, 4].map((c) => (
                      <button
                        key={c}
                        type="button"
                        onClick={() => setCommentConcurrency(c)}
                        className={`h-8 px-3 rounded-lg text-xs font-mono tabular-nums border transition-colors duration-150 ${
                          commentConcurrency === c
                            ? 'bg-[var(--accent-soft)] border-[#0C7FF2] text-[#0C7FF2] dark:text-[#58A6FF] font-medium'
                            : 'bg-[var(--bg-subtle)] border-[var(--border-subtle)] text-[var(--text-secondary)] hover:border-[var(--border-strong)]'
                        }`}
                      >
                        {c}x
                      </button>
                    ))}
                  </div>
                </div>

                <div className="space-y-2">
                  <label className="block text-xs font-medium text-[var(--text-secondary)]">
                    {language === 'az'
                      ? 'Post üzrə maks. şərh limiti'
                      : language === 'ru'
                      ? 'Лимит комментариев на пост'
                      : language === 'tr'
                      ? 'Gönderi başına maks. yorum'
                      : 'Max comments per post'}
                  </label>
                  <div className="flex flex-wrap gap-1.5">
                    {[0, 100, 500, 2000].map((lim) => (
                      <button
                        key={lim}
                        type="button"
                        onClick={() => setCommentMaxPerPost(lim)}
                        className={`h-8 px-2.5 rounded-lg text-xs tabular-nums border transition-colors duration-150 ${
                          commentMaxPerPost === lim
                            ? 'bg-[var(--accent-soft)] border-[#0C7FF2] text-[#0C7FF2] dark:text-[#58A6FF] font-medium'
                            : 'bg-[var(--bg-subtle)] border-[var(--border-subtle)] text-[var(--text-secondary)] hover:border-[var(--border-strong)]'
                        }`}
                      >
                        {lim === 0 ? t.dl_max_posts_unlimited : lim}
                      </button>
                    ))}
                  </div>
                </div>
              </div>
            </Card>
          </section>

          <div className="flex items-center justify-end gap-3">
            <Button type="submit" variant="primary" size="md" disabled={saving}>
              {saving ? t.saving : t.save}
            </Button>
          </div>
        </form>

        {/* Section 5.5: Repost Archiving & Smart Cache */}
        <RepostSettingsSection settings={settings} onSettingsChanged={loadSettings} />
        </div>
        )}

        {/* Category 4 (Notifications & Rules) — Part 2: Batching & Tree Rules */}
        {activeCategory === 'notifications' && (
        <form onSubmit={handleSave} className="space-y-6">
          {/* Section 5: Follower Change Batching */}
          <section className="space-y-2.5">
            <h2 className="text-xs font-medium text-[var(--text-muted)] px-1">
              {t.section_follower_batch}
            </h2>
            <Card className="space-y-4">
              <div className="flex items-center gap-2.5">
                <div className="w-8 h-8 rounded-lg bg-[var(--bg-subtle)] text-[var(--text-secondary)] flex items-center justify-center">
                  <SlidersHorizontal size={16} strokeWidth={1.75} />
                </div>
                <div>
                  <div className="text-sm font-medium text-[var(--text-primary)]">{t.batch_title}</div>
                  <div className="text-xs text-[var(--text-muted)]">{t.batch_desc}</div>
                </div>
              </div>

              <SegmentedControl<PoolMode>
                value={poolMode}
                onChange={setPoolMode}
                options={[
                  { value: 'OFF', label: t.batch_mode_off },
                  { value: 'FIXED_COUNT', label: t.batch_mode_fixed },
                  { value: 'PERCENTAGE', label: t.batch_mode_percent },
                  { value: 'AUTO_ADAPTIVE', label: t.batch_mode_auto },
                ]}
              />

              <div className={`collapse-grid ${poolMode === 'FIXED_COUNT' ? 'is-open' : ''}`}>
                <div className="space-y-2.5 pt-1">
                  <div className="flex flex-wrap gap-1.5">
                    {[10, 50, 100, 250, 500, 1000].map((preset) => (
                      <button
                        key={preset}
                        type="button"
                        onClick={() => setPoolFixed(preset)}
                        className={`h-8 px-3 rounded-lg text-xs font-mono tabular-nums border transition-colors duration-150 ${
                          poolFixed === preset
                            ? 'bg-[var(--accent-soft)] border-[#0C7FF2] text-[#0C7FF2] dark:text-[#58A6FF] font-medium'
                            : 'bg-[var(--bg-subtle)] border-[var(--border-subtle)] text-[var(--text-secondary)] hover:border-[var(--border-strong)]'
                        }`}
                      >
                        ±{preset}
                      </button>
                    ))}
                  </div>
                  <input
                    type="number"
                    min={1}
                    max={1000000}
                    value={poolFixed}
                    onChange={(e) => setPoolFixed(Math.max(1, Number(e.target.value) || 1))}
                    className="w-full sm:w-44 h-9 bg-[var(--bg-subtle)] border border-[var(--border-subtle)] focus:border-[#0C7FF2] rounded-xl px-3 text-xs font-mono tabular-nums text-[var(--text-primary)] focus:outline-none"
                  />
                </div>
              </div>

              <div className={`collapse-grid ${poolMode === 'PERCENTAGE' ? 'is-open' : ''}`}>
                <div className="flex flex-wrap gap-1.5 pt-1">
                  {[0.1, 0.5, 1.0, 2.0, 5.0].map((pct) => (
                    <button
                      key={pct}
                      type="button"
                      onClick={() => setPoolPercent(pct)}
                      className={`h-8 px-3 rounded-lg text-xs font-mono tabular-nums border transition-colors duration-150 ${
                        poolPercent === pct
                          ? 'bg-[var(--accent-soft)] border-[#0C7FF2] text-[#0C7FF2] dark:text-[#58A6FF] font-medium'
                          : 'bg-[var(--bg-subtle)] border-[var(--border-subtle)] text-[var(--text-secondary)] hover:border-[var(--border-strong)]'
                      }`}
                    >
                      {pct}%
                    </button>
                  ))}
                </div>
              </div>

              <div className="grid grid-cols-1 sm:grid-cols-2 gap-4 pt-3 border-t border-[var(--border-subtle)]">
                <div className="space-y-2">
                  <label className="block text-xs font-medium text-[var(--text-secondary)]">
                    {t.batch_digest}
                  </label>
                  <div className="flex flex-wrap gap-1.5">
                    {[
                      [0, t.batch_off],
                      [15, '15m'],
                      [60, '1h'],
                      [360, '6h'],
                      [1440, '24h'],
                    ].map(([mins, label]) => (
                      <button
                        key={String(mins)}
                        type="button"
                        onClick={() => setPoolDigest(Number(mins))}
                        className={`h-8 px-2.5 rounded-lg text-xs tabular-nums border transition-colors duration-150 ${
                          poolDigest === Number(mins)
                            ? 'bg-[var(--accent-soft)] border-[#0C7FF2] text-[#0C7FF2] dark:text-[#58A6FF] font-medium'
                            : 'bg-[var(--bg-subtle)] border-[var(--border-subtle)] text-[var(--text-secondary)] hover:border-[var(--border-strong)]'
                        }`}
                      >
                        {label}
                      </button>
                    ))}
                  </div>
                </div>

                <div className="space-y-2">
                  <label className="block text-xs font-medium text-[var(--text-secondary)]">
                    {t.batch_cooldown}
                  </label>
                  <div className="flex flex-wrap gap-1.5">
                    {[
                      [0, t.batch_off],
                      [1, '1m'],
                      [5, '5m'],
                      [15, '15m'],
                      [60, '1h'],
                    ].map(([mins, label]) => (
                      <button
                        key={String(mins)}
                        type="button"
                        onClick={() => setPoolCooldown(Number(mins))}
                        className={`h-8 px-2.5 rounded-lg text-xs tabular-nums border transition-colors duration-150 ${
                          poolCooldown === Number(mins)
                            ? 'bg-[var(--accent-soft)] border-[#0C7FF2] text-[#0C7FF2] dark:text-[#58A6FF] font-medium'
                            : 'bg-[var(--bg-subtle)] border-[var(--border-subtle)] text-[var(--text-secondary)] hover:border-[var(--border-strong)]'
                        }`}
                      >
                        {label}
                      </button>
                    ))}
                  </div>
                </div>
              </div>

              <div className="pt-3 border-t border-[var(--border-subtle)] divide-y divide-[var(--border-subtle)]">
                <ToggleRow
                  title={t.batch_antiflicker_title}
                  desc={t.batch_antiflicker_desc}
                  checked={poolAntiFlicker}
                  onChange={setPoolAntiFlicker}
                />
                <ToggleRow
                  title={t.batch_spike_title}
                  desc={t.batch_spike_desc}
                  checked={poolSpike}
                  onChange={setPoolSpike}
                />
                <ToggleRow
                  title={t.batch_following_title}
                  desc={t.batch_following_desc}
                  checked={poolFollowing}
                  onChange={setPoolFollowing}
                />
                <ToggleRow
                  title={t.batch_suppress_title}
                  desc={t.batch_suppress_desc}
                  checked={poolSuppressLogs}
                  onChange={setPoolSuppressLogs}
                />
                <ToggleRow
                  title={t.batch_guard_title}
                  desc={t.batch_guard_desc}
                  checked={listGuard}
                  onChange={setListGuard}
                />
              </div>
            </Card>
          </section>

          <div className="flex items-center justify-end gap-3">
            <Button type="submit" variant="primary" size="md" disabled={saving}>
              {saving ? t.saving : t.save}
            </Button>
          </div>
        </form>
        )}

        {/* Section 6: Tree Notification Rules */}
        {activeCategory === 'notifications' && (
        <section className="space-y-2.5">
          <h2 className="text-xs font-medium text-[var(--text-muted)] px-1">
            {t.notif_tree_title}
          </h2>
          <Card className="space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div className="flex items-center gap-2.5 min-w-0">
                <div className="w-8 h-8 rounded-lg bg-[var(--bg-subtle)] text-[var(--text-secondary)] flex items-center justify-center shrink-0">
                  <Bell size={16} strokeWidth={1.75} />
                </div>
                <div className="min-w-0">
                  <div className="text-sm font-medium text-[var(--text-primary)]">{t.notif_tree_title}</div>
                  <div className="text-xs text-[var(--text-muted)]">{t.notif_tree_desc}</div>
                </div>
              </div>
              <select
                value={selectedScope}
                onChange={(e) => {
                  const next = e.target.value;
                  setSelectedScope(next);
                  const found = rules.find((r) => r.scope_key === next);
                  setActiveRule(found ? { ...found } : DEFAULT_RULE(next));
                }}
                className="h-9 bg-[var(--bg-subtle)] border border-[var(--border-subtle)] focus:border-[#0C7FF2] rounded-xl px-3 text-xs text-[var(--text-primary)] focus:outline-none"
              >
                <option value="global">Global</option>
                {targets.map((tg) => (
                  <option key={tg.id} value={tg.id}>
                    @{tg.username}
                  </option>
                ))}
              </select>
            </div>

            <div className="border-t border-[var(--border-subtle)] pt-3 divide-y divide-[var(--border-subtle)]">
              <ToggleRow
                title={selectedScope === 'global' ? 'Global' : `@${targets.find((x) => x.id === selectedScope)?.username || selectedScope}`}
                desc={t.notif_tree_desc}
                checked={activeRule.enabled}
                onChange={(v) => setActiveRule({ ...activeRule, enabled: v })}
              />
              {activeRule.enabled && (
                <>
                  <ToggleRow
                    title={t.event_privacy_opened}
                    desc="account_opened / account_closed"
                    checked={activeRule.privacy_change}
                    onChange={(v) => setActiveRule({ ...activeRule, privacy_change: v })}
                  />
                  <ToggleRow
                    title={t.event_bio_changed}
                    desc="bio_change / full_name_change"
                    checked={activeRule.bio_change}
                    onChange={(v) => setActiveRule({ ...activeRule, bio_change: v })}
                  />
                  <ToggleRow
                    title={t.event_avatar_changed}
                    desc="avatar_change"
                    checked={activeRule.avatar_change}
                    onChange={(v) => setActiveRule({ ...activeRule, avatar_change: v })}
                  />
                  <ToggleRow
                    title={t.event_posts_changed}
                    desc="post_added / post_count_change"
                    checked={activeRule.post_count_change}
                    onChange={(v) => setActiveRule({ ...activeRule, post_count_change: v })}
                  />
                  <ToggleRow
                    title={t.event_post_vanished}
                    desc="post_vanished"
                    checked={activeRule.post_vanished}
                    onChange={(v) => setActiveRule({ ...activeRule, post_vanished: v })}
                  />
                  <ToggleRow
                    title={t.stories}
                    desc="story_added"
                    checked={activeRule.story_added}
                    onChange={(v) => setActiveRule({ ...activeRule, story_added: v })}
                  />
                  <ToggleRow
                    title={t.event_followers_changed}
                    desc="followers_change / follower_gained / follower_lost"
                    checked={activeRule.followers_change}
                    onChange={(v) => setActiveRule({ ...activeRule, followers_change: v })}
                  />
                  <ToggleRow
                    title={t.event_following_changed}
                    desc="following_change / following_gained / following_lost"
                    checked={activeRule.following_change}
                    onChange={(v) => setActiveRule({ ...activeRule, following_change: v })}
                  />
                </>
              )}
            </div>

            <div className="border-t border-[var(--border-subtle)] pt-3 flex flex-wrap items-center justify-between gap-3">
              <div className="flex items-center gap-2 text-xs text-[var(--text-secondary)]">
                <Clock size={14} strokeWidth={1.75} />
                <span>{t.notif_quiet_hours}</span>
              </div>
              <div className="flex items-center gap-2">
                <input
                  type="time"
                  value={activeRule.quiet_start || ''}
                  onChange={(e) => setActiveRule({ ...activeRule, quiet_start: e.target.value || null })}
                  className="h-9 bg-[var(--bg-subtle)] border border-[var(--border-subtle)] rounded-lg px-2.5 text-xs font-mono text-[var(--text-primary)] focus:outline-none"
                />
                <span className="text-xs text-[var(--text-muted)]">—</span>
                <input
                  type="time"
                  value={activeRule.quiet_end || ''}
                  onChange={(e) => setActiveRule({ ...activeRule, quiet_end: e.target.value || null })}
                  className="h-9 bg-[var(--bg-subtle)] border border-[var(--border-subtle)] rounded-lg px-2.5 text-xs font-mono text-[var(--text-primary)] focus:outline-none"
                />
                <Button
                  type="button"
                  size="sm"
                  variant="primary"
                  disabled={savingRule}
                  onClick={async () => {
                    setSavingRule(true);
                    setErrorMsg(null);
                    try {
                      await api.upsertNotificationRule({ ...activeRule, scope_key: selectedScope });
                      const updated = await api.getNotificationRules();
                      setRules(updated);
                      flashSaved();
                    } catch (e: any) {
                      setErrorMsg(e?.message || t.toast_check_failed);
                    } finally {
                      setSavingRule(false);
                    }
                  }}
                >
                  {savingRule ? t.saving : t.save}
                </Button>
              </div>
            </div>
          </Card>
        </section>
        )}

        {/* Category 5: Security & Privacy */}
        {activeCategory === 'security' && (
        <section className="space-y-2.5">
          <h2 className="text-xs font-medium text-[var(--text-muted)] px-1">
            {t.pin_lock_title}
          </h2>
          <Card className="space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div className="flex items-center gap-2.5 min-w-0">
                <div className="w-8 h-8 rounded-lg bg-[var(--bg-subtle)] text-[var(--text-secondary)] flex items-center justify-center shrink-0">
                  <Shield size={16} strokeWidth={1.6} />
                </div>
                <div className="min-w-0">
                  <div className="text-sm font-medium text-[var(--text-primary)]">{t.pin_lock_title}</div>
                  <div className="text-xs text-[var(--text-muted)]">{t.pin_lock_desc}</div>
                </div>
              </div>
              <div className="flex items-center gap-2 shrink-0">
                <span
                  className={`text-xs font-medium px-2.5 py-1 rounded-lg border tabular-nums ${
                    pinEnabled
                      ? 'bg-emerald-500/12 text-emerald-700 dark:text-emerald-400 border-emerald-500/20'
                      : 'bg-[var(--bg-subtle)] text-[var(--text-muted)] border-[var(--border-subtle)]'
                  }`}
                >
                  {pinEnabled
                    ? `${t.session_connected} · ${pinTimeout}m`
                    : t.batch_off}
                </span>
                {pinEnabled && onLockNow && (
                  <Button
                    type="button"
                    size="sm"
                    variant="secondary"
                    icon={<Lock size={13} strokeWidth={1.6} />}
                    onClick={onLockNow}
                  >
                    {language === 'az' ? 'İndi kilidlə' : 'Lock now'}
                  </Button>
                )}
              </div>
            </div>

            {/* Archive Vault Isolation Banner */}
            <div className="rounded-xl bg-emerald-500/8 border border-emerald-500/20 px-3.5 py-2.5 flex items-start gap-2.5 text-xs">
              <ShieldCheck size={15} strokeWidth={1.6} className="text-emerald-600 dark:text-emerald-400 shrink-0 mt-0.5" />
              <div className="space-y-0.5 min-w-0">
                <div className="font-medium text-emerald-700 dark:text-emerald-400">
                  {language === 'az'
                    ? vaultIsolated
                      ? 'Gizli Arxiv Anbarı aktivdir (.nomedia + təcrid)'
                      : 'Arxiv qoruması aktivdir (.nomedia + PIN)'
                    : vaultIsolated
                    ? 'Private Archive Vault active (.nomedia + isolated)'
                    : 'Archive protection active (.nomedia + PIN)'}
                </div>
                <p className="text-[11px] text-[var(--text-secondary)] leading-relaxed">
                  {language === 'az'
                    ? 'Arxivlənmiş media faylları cihaz qalereyasından və fayl menecerlərindən gizlədilir; veb üzərindən bütün /archives sorğuları PIN aktiv olduqda bloklanır.'
                    : 'Archived media is isolated from device Gallery and file managers; web /archives endpoints require an unlocked PIN session.'}
                </p>
              </div>
            </div>

            {/* Auto-lock Timeout Selector */}
            <div className="space-y-2 pt-1 border-t border-[var(--border-subtle)]">
              <div className="flex items-center justify-between">
                <label className="text-xs font-medium text-[var(--text-secondary)]">
                  {language === 'az' ? 'Avtomatik kilidləmə müddəti' : 'Auto-lock inactivity timeout'}
                </label>
                <span className="text-[11px] font-mono text-[var(--text-muted)] tabular-nums">
                  {pinTimeout}m
                </span>
              </div>
              <div className="flex flex-wrap gap-1.5">
                {[1, 5, 15, 30, 60].map((mins) => (
                  <button
                    key={mins}
                    type="button"
                    disabled={savingPin}
                    onClick={async () => {
                      setPinTimeout(mins);
                      if (pinEnabled) {
                        setSavingPin(true);
                        setPinFeedback(null);
                        try {
                          const res = await api.updateLockTimeout(mins);
                          setPinTimeout(res.timeout_minutes);
                          onAuthStateChanged?.(true, res.timeout_minutes, false);
                          setPinFeedback({
                            kind: 'ok',
                            text:
                              language === 'az'
                                ? `Avtomatik kilid müddəti ${res.timeout_minutes} dəqiqə təyin edildi.`
                                : `Auto-lock timeout updated to ${res.timeout_minutes} min.`,
                          });
                        } catch (e: any) {
                          setPinFeedback({ kind: 'err', text: e?.message || t.toast_check_failed });
                        } finally {
                          setSavingPin(false);
                        }
                      }
                    }}
                    className={`h-8 px-3 rounded-lg text-xs font-mono tabular-nums border transition-colors ${
                      pinTimeout === mins
                        ? 'bg-[var(--accent-soft)] border-[var(--accent)] text-[var(--accent)] font-medium'
                        : 'bg-[var(--bg-subtle)] border-[var(--border-subtle)] text-[var(--text-secondary)] hover:border-[var(--border-strong)]'
                    }`}
                  >
                    {mins}m
                  </button>
                ))}
              </div>
            </div>

            {/* Set / Change PIN Form */}
            <div className="space-y-3 pt-2 border-t border-[var(--border-subtle)]">
              <div className="grid grid-cols-1 sm:grid-cols-3 gap-2.5">
                {pinEnabled && (
                  <input
                    type="password"
                    inputMode="numeric"
                    maxLength={12}
                    placeholder={language === 'az' ? 'Hazırkı PIN' : 'Current PIN'}
                    value={currentPin}
                    onChange={(e) => {
                      setPinFeedback(null);
                      setCurrentPin(e.target.value.replace(/\D/g, ''));
                    }}
                    className="w-full h-10 bg-[var(--bg-subtle)] border border-[var(--border-subtle)] focus:border-[var(--accent)] rounded-xl px-3.5 text-xs font-mono text-[var(--text-primary)] placeholder:text-[var(--text-muted)] focus:outline-none"
                  />
                )}
                <input
                  type="password"
                  inputMode="numeric"
                  maxLength={12}
                  placeholder={language === 'az' ? 'Yeni PIN (4–12 rəqəm)' : 'New PIN (4–12 digits)'}
                  value={newPin}
                  onChange={(e) => {
                    setPinFeedback(null);
                    setNewPin(e.target.value.replace(/\D/g, ''));
                  }}
                  className="w-full h-10 bg-[var(--bg-subtle)] border border-[var(--border-subtle)] focus:border-[var(--accent)] rounded-xl px-3.5 text-xs font-mono text-[var(--text-primary)] placeholder:text-[var(--text-muted)] focus:outline-none"
                />
                <input
                  type="password"
                  inputMode="numeric"
                  maxLength={12}
                  placeholder={language === 'az' ? 'Yeni PIN təkrarı' : 'Confirm new PIN'}
                  value={confirmPin}
                  onChange={(e) => {
                    setPinFeedback(null);
                    setConfirmPin(e.target.value.replace(/\D/g, ''));
                  }}
                  className="w-full h-10 bg-[var(--bg-subtle)] border border-[var(--border-subtle)] focus:border-[var(--accent)] rounded-xl px-3.5 text-xs font-mono text-[var(--text-primary)] placeholder:text-[var(--text-muted)] focus:outline-none"
                />
              </div>

              <label className="flex items-center gap-2 text-xs text-[var(--text-secondary)] cursor-pointer select-none">
                <input
                  type="checkbox"
                  checked={lockAfterSave}
                  onChange={(e) => setLockAfterSave(e.target.checked)}
                  className="accent-[var(--accent)] w-4 h-4 rounded"
                />
                <span>
                  {language === 'az'
                    ? 'PIN yadda saxlandıqdan dərhal sonra paneli kilidlə (təsdiqləmək üçün)'
                    : 'Lock dashboard immediately after saving PIN to verify'}
                </span>
              </label>

              {pinFeedback && (
                <div
                  className={`rounded-xl px-3 py-2 text-xs border ${
                    pinFeedback.kind === 'ok'
                      ? 'bg-emerald-500/10 border-emerald-500/20 text-emerald-700 dark:text-emerald-400'
                      : 'bg-rose-500/10 border-rose-500/20 text-rose-600 dark:text-rose-400'
                  }`}
                >
                  {pinFeedback.text}
                </div>
              )}

              <div className="flex flex-wrap items-center justify-between gap-2">
                <Button
                  type="button"
                  size="sm"
                  variant="primary"
                  icon={<Lock size={13} strokeWidth={1.6} />}
                  disabled={
                    savingPin ||
                    newPin.trim().length < 4 ||
                    confirmPin.trim().length < 4 ||
                    (pinEnabled && currentPin.trim().length < 4)
                  }
                  onClick={async () => {
                    if (newPin.trim() !== confirmPin.trim()) {
                      setPinFeedback({
                        kind: 'err',
                        text:
                          language === 'az'
                            ? 'Yeni PIN kodları uyğun gəlmir.'
                            : 'New PIN entries do not match.',
                      });
                      return;
                    }
                    setSavingPin(true);
                    setErrorMsg(null);
                    setPinFeedback(null);
                    try {
                      const res = await api.setupPin(
                        newPin.trim(),
                        pinEnabled ? currentPin.trim() : undefined,
                        pinTimeout,
                        lockAfterSave
                      );
                      setPinEnabled(true);
                      setPinTimeout(res.timeout_minutes);
                      setCurrentPin('');
                      setNewPin('');
                      setConfirmPin('');
                      onAuthStateChanged?.(true, res.timeout_minutes, res.locked);
                      if (!res.locked) {
                        flashSaved();
                        setPinFeedback({
                          kind: 'ok',
                          text:
                            language === 'az'
                              ? 'PIN aktivləşdirildi. Paneli test etmək üçün "İndi kilidlə" düyməsinə toxunun.'
                              : 'PIN saved. Click "Lock now" to test the lock screen.',
                        });
                      }
                    } catch (e: any) {
                      setPinFeedback({ kind: 'err', text: e?.message || t.pin_incorrect });
                    } finally {
                      setSavingPin(false);
                    }
                  }}
                >
                  {pinEnabled
                    ? language === 'az'
                      ? 'PIN-i yenilə'
                      : 'Update PIN'
                    : t.pin_set_btn}
                </Button>

                {pinEnabled && (
                  <button
                    type="button"
                    onClick={() => {
                      setShowDisablePin((v) => !v);
                      setDisablePinInput('');
                      setPinFeedback(null);
                    }}
                    className="text-xs font-medium text-rose-600 dark:text-rose-400 hover:underline inline-flex items-center gap-1"
                  >
                    <Unlock size={13} strokeWidth={1.6} />
                    <span>{language === 'az' ? 'PIN kilidini ləğv et' : 'Disable PIN lock'}</span>
                  </button>
                )}
              </div>

              {pinEnabled && showDisablePin && (
                <div className="rounded-xl bg-rose-500/8 border border-rose-500/20 p-3 flex flex-col sm:flex-row sm:items-center gap-2.5">
                  <input
                    type="password"
                    inputMode="numeric"
                    maxLength={12}
                    placeholder={
                      language === 'az'
                        ? 'Ləğv etmək üçün hazırkı PIN'
                        : 'Enter current PIN to disable'
                    }
                    value={disablePinInput}
                    onChange={(e) => setDisablePinInput(e.target.value.replace(/\D/g, ''))}
                    className="flex-1 h-9 bg-[var(--bg-surface)] border border-rose-500/25 focus:border-rose-500 rounded-lg px-3 text-xs font-mono text-[var(--text-primary)] placeholder:text-[var(--text-muted)] focus:outline-none"
                  />
                  <Button
                    type="button"
                    size="sm"
                    variant="danger"
                    disabled={savingPin || disablePinInput.trim().length < 4}
                    onClick={async () => {
                      setSavingPin(true);
                      setPinFeedback(null);
                      try {
                        await api.disablePin(disablePinInput.trim());
                        setPinEnabled(false);
                        setShowDisablePin(false);
                        setDisablePinInput('');
                        setCurrentPin('');
                        onAuthStateChanged?.(false, pinTimeout, false);
                        setPinFeedback({
                          kind: 'ok',
                          text:
                            language === 'az'
                              ? 'PIN kilidi ləğv edildi.'
                              : 'PIN lock disabled.',
                        });
                      } catch (e: any) {
                        setPinFeedback({ kind: 'err', text: e?.message || t.pin_incorrect });
                      } finally {
                        setSavingPin(false);
                      }
                    }}
                  >
                    {language === 'az' ? 'Təsdiqlə və ləğv et' : 'Confirm disable'}
                  </Button>
                </div>
              )}
            </div>
          </Card>
        </section>
        )}

        {/* Category 6: Backup, Updates & System */}
        {activeCategory === 'system' && (
        <div className="space-y-6">
        {/* Section 8: Version & GitHub Releases */}
        <section className="space-y-2.5">
          <h2 className="text-xs font-medium text-[var(--text-muted)] px-1">
            {t.section_updates}
          </h2>
          <Card className="space-y-3">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div className="min-w-0">
                <div className="flex items-center gap-2">
                  <span className="text-sm font-medium text-[var(--text-primary)]">{t.update_title}</span>
                  {updateInfo && (
                    <span
                      className={`text-[11px] font-semibold px-2 py-0.5 rounded-full ${
                        updateInfo.update_available
                          ? 'bg-emerald-500/15 text-emerald-600 dark:text-emerald-400'
                          : 'bg-[var(--bg-subtle)] text-[var(--text-secondary)]'
                      }`}
                    >
                      {updateInfo.update_available ? `${t.update_available_badge}: v${updateInfo.latest_version}` : t.update_up_to_date}
                    </span>
                  )}
                </div>
                {updateInfo && (
                  <p className="text-xs text-[var(--text-muted)] mt-0.5 tabular-nums">
                    {t.update_current_label}: v{updateInfo.current_version} (b{updateInfo.current_version_code}) · {t.update_latest_label}: {updateInfo.latest_tag}
                    {updateInfo.apk_size_bytes > 0 ? ` · ${(updateInfo.apk_size_bytes / (1024 * 1024)).toFixed(1)} MB` : ''}
                  </p>
                )}
              </div>
              <Button
                type="button"
                size="sm"
                variant="secondary"
                disabled={checkingUpdate}
                icon={<RefreshCw size={14} className={checkingUpdate ? 'animate-spin' : ''} />}
                onClick={() => handleCheckUpdate(true)}
              >
                {t.update_check_now}
              </Button>
            </div>

            {updateInfo && (
              <>
                {(() => {
                  const notes =
                    language === 'az'
                      ? updateInfo.changelog_az || updateInfo.changelog_en
                      : language === 'ru'
                        ? updateInfo.changelog_ru || updateInfo.changelog_en || updateInfo.changelog_az
                        : updateInfo.changelog_en || updateInfo.changelog_az;
                  return notes?.trim() ? (
                    <div className="rounded-xl bg-[var(--bg-subtle)] border border-[var(--border-subtle)] p-3 text-xs text-[var(--text-secondary)] whitespace-pre-line max-h-40 overflow-y-auto">
                      {notes.trim()}
                    </div>
                  ) : null;
                })()}

                <div className="flex flex-wrap items-center gap-2">
                  {updateInfo.apk_url && (
                    <a
                      href={updateInfo.apk_url}
                      target="_blank"
                      rel="noreferrer"
                      className="inline-flex items-center gap-1.5 h-8 px-3 rounded-lg bg-[#0C7FF2] text-white text-xs font-medium hover:bg-[#0A6FD6] transition-colors"
                    >
                      <Download size={13} />
                      {t.update_download_apk} ({updateInfo.apk_name})
                    </a>
                  )}
                  {updateInfo.release_url && (
                    <a
                      href={updateInfo.release_url}
                      target="_blank"
                      rel="noreferrer"
                      className="inline-flex items-center gap-1.5 h-8 px-3 rounded-lg bg-[var(--bg-subtle)] border border-[var(--border-subtle)] text-xs font-medium text-[var(--text-primary)] hover:border-[var(--border-strong)] transition-colors"
                    >
                      <ExternalLink size={13} />
                      {t.update_view_github}
                    </a>
                  )}
                </div>
              </>
            )}
          </Card>
        </section>

        {/* Section 8.5: Backup, Export & Import */}
        <DataBackupSection
          targets={targets}
          settings={settings}
          rules={rules}
          onImportCompleted={loadSettings}
        />

        {/* Section 9: Diagnostics, Storage & Queue */}
        <section className="space-y-2.5">
          <h2 className="text-xs font-medium text-[var(--text-muted)] px-1">
            {t.section_diagnostics}
          </h2>
          <div className="space-y-2.5">
            {onOpenStorage && (
              <Card onClick={onOpenStorage} className="flex items-center justify-between gap-4">
                <div className="flex items-center gap-3 min-w-0">
                  <div className="w-9 h-9 rounded-xl bg-[var(--bg-subtle)] text-[var(--text-secondary)] flex items-center justify-center shrink-0">
                    <HardDrive size={17} strokeWidth={1.75} />
                  </div>
                  <div className="min-w-0">
                    <div className="text-sm font-medium text-[var(--text-primary)]">{t.storage_title}</div>
                    <div className="text-xs text-[var(--text-muted)] truncate">{t.storage_subtitle}</div>
                  </div>
                </div>
                <ChevronRight size={17} strokeWidth={1.75} className="text-[var(--text-muted)] shrink-0" />
              </Card>
            )}

            {onOpenDownloads && (
              <Card onClick={onOpenDownloads} className="flex items-center justify-between gap-4">
                <div className="flex items-center gap-3 min-w-0">
                  <div className="w-9 h-9 rounded-xl bg-[var(--bg-subtle)] text-[var(--text-secondary)] flex items-center justify-center shrink-0">
                    <Download size={17} strokeWidth={1.75} />
                  </div>
                  <div className="min-w-0">
                    <div className="text-sm font-medium text-[var(--text-primary)]">{t.downloads}</div>
                    <div className="text-xs text-[var(--text-muted)] truncate">{t.downloads_subtitle}</div>
                  </div>
                </div>
                <ChevronRight size={17} strokeWidth={1.75} className="text-[var(--text-muted)] shrink-0" />
              </Card>
            )}

            <Card onClick={onOpenDevLogs} className="flex items-center justify-between gap-4">
              <div className="flex items-center gap-3 min-w-0">
                <div className="w-9 h-9 rounded-xl bg-[var(--bg-subtle)] text-[var(--text-secondary)] flex items-center justify-center shrink-0">
                  <Terminal size={17} strokeWidth={1.75} />
                </div>
                <div className="min-w-0">
                  <div className="text-sm font-medium text-[var(--text-primary)]">{t.dev_logs}</div>
                  <div className="text-xs text-[var(--text-muted)] truncate">{t.dev_logs_desc}</div>
                </div>
              </div>
              <ChevronRight size={17} strokeWidth={1.75} className="text-[var(--text-muted)] shrink-0" />
            </Card>
          </div>
        </section>
        </div>
        )}
        </div>
      </div>

      <ConfirmDialog
        isOpen={confirmClearSession}
        title={t.session_clear_confirm_title}
        description={t.session_clear_confirm_desc}
        confirmLabel={t.clear}
        cancelLabel={t.cancel}
        destructive
        onConfirm={handleClearSession}
        onCancel={() => setConfirmClearSession(false)}
      />
    </div>
  );
};
