import React, { useEffect, useState, useCallback } from 'react';
import { RepostCacheStats, SystemSettings } from '../../types';
import { api } from '../../api/client';
import { useI18n } from '../../i18n';
import { Card } from '../common/Card';
import { Button } from '../common/Button';
import { ConfirmDialog } from '../common/ConfirmDialog';
import { Repeat2, Trash2, CheckCircle2, ShieldCheck, HardDrive } from 'lucide-react';

interface RepostSettingsSectionProps {
  settings: SystemSettings | null;
  onSettingsChanged: () => void;
}

const formatBytes = (bytes: number): string => {
  if (bytes <= 0) return '0 MB';
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(0)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
};

export const RepostSettingsSection: React.FC<RepostSettingsSectionProps> = ({
  settings,
  onSettingsChanged,
}) => {
  const { t } = useI18n();
  const [enabled, setEnabled] = useState(true);
  const [reuseArchives, setReuseArchives] = useState(true);
  const [cacheOnOpen, setCacheOnOpen] = useState(true);
  const [maxMb, setMaxMb] = useState(250);
  const [retentionDays, setRetentionDays] = useState(30);
  const [notifyNew, setNotifyNew] = useState(true);
  const [notifyVanished, setNotifyVanished] = useState(true);

  const [stats, setStats] = useState<RepostCacheStats | null>(null);
  const [barPercent, setBarPercent] = useState(0);
  const [clearing, setClearing] = useState(false);
  const [confirmClear, setConfirmClear] = useState(false);
  const [toast, setToast] = useState<string | null>(null);

  useEffect(() => {
    if (!settings) return;
    setEnabled(settings.reposts_enabled ?? true);
    setReuseArchives(settings.reposts_reuse_archives ?? true);
    setCacheOnOpen(settings.reposts_cache_on_open ?? true);
    setMaxMb(settings.reposts_cache_max_mb ?? 250);
    setRetentionDays(settings.reposts_cache_retention_days ?? 30);
    setNotifyNew(settings.reposts_notify_new ?? true);
    setNotifyVanished(settings.reposts_notify_vanished ?? true);
  }, [settings]);

  const loadStats = useCallback(async () => {
    try {
      const s = await api.getRepostCacheStats();
      setStats(s);
    } catch {
      // ignore
    }
  }, []);

  useEffect(() => {
    loadStats();
  }, [loadStats]);

  // Smooth animated entrance & update for cache usage progress bar
  useEffect(() => {
    if (!stats || stats.max_bytes <= 0) {
      setBarPercent(0);
      return;
    }
    const target = Math.min(100, Math.max(stats.total_bytes > 0 ? 2 : 0, (stats.total_bytes / stats.max_bytes) * 100));
    const id = window.requestAnimationFrame(() => setBarPercent(target));
    return () => window.cancelAnimationFrame(id);
  }, [stats]);

  const showToast = (msg: string) => {
    setToast(msg);
    window.setTimeout(() => setToast((cur) => (cur === msg ? null : cur)), 2600);
  };

  const patchSetting = async (patch: Record<string, unknown>) => {
    try {
      await api.updateSettings(patch);
      await loadStats();
      onSettingsChanged();
    } catch {
      // ignore
    }
  };

  const handleClearCache = async () => {
    setConfirmClear(false);
    setClearing(true);
    try {
      await api.clearRepostCache();
      await loadStats();
      showToast(t.reposts_cache_cleared_toast);
    } catch {
      // ignore
    } finally {
      setClearing(false);
    }
  };

  const SimpleSwitch = ({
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
    <div className="flex items-center justify-between gap-4 py-2.5">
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

  return (
    <section className="space-y-2.5">
      <h2 className="text-xs font-medium text-[var(--text-muted)] px-1">
        {t.reposts_settings_section}
      </h2>
      <Card className="space-y-4">
        <div className="flex items-center justify-between gap-3">
          <div className="flex items-center gap-2.5 min-w-0">
            <div className="w-8 h-8 rounded-lg bg-[var(--accent-soft)] text-[#0C7FF2] dark:text-[#58A6FF] flex items-center justify-center shrink-0">
              <Repeat2 size={16} strokeWidth={1.75} />
            </div>
            <div className="min-w-0">
              <div className="text-sm font-medium text-[var(--text-primary)]">
                {t.reposts_settings_title}
              </div>
              <div className="text-xs text-[var(--text-muted)]">{t.reposts_settings_subtitle}</div>
            </div>
          </div>
          {toast && (
            <span className="inline-flex items-center gap-1 text-[11px] font-medium text-emerald-600 dark:text-emerald-400 bg-emerald-500/12 px-2.5 py-1 rounded-lg border border-emerald-500/20 animate-toast shrink-0">
              <CheckCircle2 size={13} strokeWidth={1.75} />
              {toast}
            </span>
          )}
        </div>

        <div className="border-t border-[var(--border-subtle)] pt-1">
          <SimpleSwitch
            title={t.reposts_enable_title}
            desc={t.reposts_enable_desc}
            checked={enabled}
            onChange={(next) => {
              setEnabled(next);
              patchSetting({ reposts_enabled: next });
            }}
          />
        </div>

        <div className={`collapse-grid ${enabled ? 'is-open' : ''}`}>
          <div className="space-y-4">
            <div className="border-t border-[var(--border-subtle)] pt-1 divide-y divide-[var(--border-subtle)]">
              <SimpleSwitch
                title={t.reposts_reuse_archives_title}
                desc={t.reposts_reuse_archives_desc}
                checked={reuseArchives}
                onChange={(next) => {
                  setReuseArchives(next);
                  patchSetting({ reposts_reuse_archives: next });
                }}
              />
              <SimpleSwitch
                title={t.reposts_cache_on_open_title}
                desc={t.reposts_cache_on_open_desc}
                checked={cacheOnOpen}
                onChange={(next) => {
                  setCacheOnOpen(next);
                  patchSetting({ reposts_cache_on_open: next });
                }}
              />
            </div>

            {/* Cache Limit & Auto-Cleanup Window */}
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-4 pt-3 border-t border-[var(--border-subtle)]">
              <div className="space-y-2">
                <label className="block text-xs font-medium text-[var(--text-secondary)]">
                  {t.reposts_cache_limit_label}
                </label>
                <div className="flex flex-wrap gap-1.5">
                  {[100, 250, 500].map((mb) => (
                    <button
                      key={mb}
                      type="button"
                      onClick={() => {
                        setMaxMb(mb);
                        patchSetting({ reposts_cache_max_mb: mb });
                      }}
                      className={`h-8 px-3 rounded-lg text-xs font-mono tabular-nums border transition-colors duration-150 ${
                        maxMb === mb
                          ? 'bg-[var(--accent-soft)] border-[#0C7FF2] text-[#0C7FF2] dark:text-[#58A6FF] font-medium'
                          : 'bg-[var(--bg-subtle)] border-[var(--border-subtle)] text-[var(--text-secondary)] hover:border-[var(--border-strong)]'
                      }`}
                    >
                      {mb} MB
                    </button>
                  ))}
                </div>
              </div>

              <div className="space-y-2">
                <label className="block text-xs font-medium text-[var(--text-secondary)]">
                  {t.reposts_retention_label}
                </label>
                <div className="flex flex-wrap gap-1.5">
                  {[7, 30, 90].map((days) => (
                    <button
                      key={days}
                      type="button"
                      onClick={() => {
                        setRetentionDays(days);
                        patchSetting({ reposts_cache_retention_days: days });
                      }}
                      className={`h-8 px-3 rounded-lg text-xs tabular-nums border transition-colors duration-150 ${
                        retentionDays === days
                          ? 'bg-[var(--accent-soft)] border-[#0C7FF2] text-[#0C7FF2] dark:text-[#58A6FF] font-medium'
                          : 'bg-[var(--bg-subtle)] border-[var(--border-subtle)] text-[var(--text-secondary)] hover:border-[var(--border-strong)]'
                      }`}
                    >
                      {days} {t.reposts_days_suffix}
                    </button>
                  ))}
                </div>
              </div>
            </div>

            {/* Alerts */}
            <div className="pt-3 border-t border-[var(--border-subtle)] space-y-1">
              <div className="text-[11px] font-semibold uppercase tracking-wide text-[var(--text-muted)]">
                {t.reposts_alerts_group}
              </div>
              <div className="divide-y divide-[var(--border-subtle)]">
                <SimpleSwitch
                  title={t.reposts_notify_new_title}
                  desc={t.reposts_notify_new_desc}
                  checked={notifyNew}
                  onChange={(next) => {
                    setNotifyNew(next);
                    patchSetting({ reposts_notify_new: next });
                  }}
                />
                <SimpleSwitch
                  title={t.reposts_notify_vanished_title}
                  desc={t.reposts_notify_vanished_desc}
                  checked={notifyVanished}
                  onChange={(next) => {
                    setNotifyVanished(next);
                    patchSetting({ reposts_notify_vanished: next });
                  }}
                />
              </div>
            </div>

            {/* Live Cache Usage Card + 1-Tap Clear */}
            <div className="rounded-xl p-3.5 bg-[var(--bg-subtle)] border border-[var(--border-subtle)] space-y-3">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div className="flex items-center gap-2 text-xs font-medium text-[var(--text-primary)]">
                  <HardDrive size={14} strokeWidth={1.75} className="text-[#0C7FF2]" />
                  <span>{t.reposts_cache_usage_title}</span>
                  <span className="text-[11px] text-[var(--text-muted)] font-normal tabular-nums">
                    ({stats?.item_count ?? 0} {t.reposts_cache_items_count})
                  </span>
                </div>
                <span className="text-xs font-mono tabular-nums text-[var(--text-secondary)]">
                  {formatBytes(stats?.total_bytes ?? 0)} / {stats?.max_mb ?? maxMb} MB
                </span>
              </div>

              <div className="h-2 w-full rounded-full bg-[var(--border-subtle)] overflow-hidden">
                <div
                  className="h-full rounded-full bg-gradient-to-r from-[#0C7FF2] to-[#38BDF8] transition-[width] duration-700 ease-[cubic-bezier(0.22,1,0.36,1)]"
                  style={{ width: `${barPercent}%` }}
                />
              </div>

              <div className="flex flex-wrap items-center justify-between gap-3 pt-0.5">
                <span className="inline-flex items-center gap-1.5 text-[11px] text-[var(--text-muted)]">
                  <ShieldCheck size={13} strokeWidth={1.75} className="text-emerald-500 shrink-0" />
                  <span>{t.reposts_cache_safe_note}</span>
                </span>
                <Button
                  type="button"
                  size="sm"
                  variant="danger"
                  icon={<Trash2 size={13} strokeWidth={1.75} />}
                  disabled={clearing || (stats?.total_bytes ?? 0) === 0}
                  onClick={() => setConfirmClear(true)}
                >
                  {t.reposts_clear_cache_btn}
                </Button>
              </div>
            </div>
          </div>
        </div>
      </Card>

      <ConfirmDialog
        isOpen={confirmClear}
        title={t.reposts_clear_cache_confirm_title}
        description={t.reposts_clear_cache_confirm_desc}
        confirmLabel={t.reposts_clear_cache_btn}
        cancelLabel={t.cancel}
        destructive
        onConfirm={handleClearCache}
        onCancel={() => setConfirmClear(false)}
      />
    </section>
  );
};
