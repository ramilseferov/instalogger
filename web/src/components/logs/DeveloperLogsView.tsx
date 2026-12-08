import React, { useEffect, useMemo, useRef, useState } from 'react';
import { api } from '../../api/client';
import { DevLogEntry, DevLogsConfig } from '../../types';
import { useI18n } from '../../i18n';
import { SegmentedControl } from '../common/SegmentedControl';
import { ConfirmDialog } from '../common/ConfirmDialog';
import {
  Copy,
  Trash2,
  Search,
  RefreshCw,
  Shield,
  ShieldCheck,
  Check,
  ArrowDownToLine,
  Download,
  SlidersHorizontal,
  AlertTriangle,
  Key,
  Cloud,
} from 'lucide-react';

interface DeveloperLogsViewProps {
  onBack?: () => void;
}

type LevelFilter = 'ALL' | 'E' | 'W' | 'I' | 'D';

const LEVEL_BADGE: Record<string, string> = {
  E: 'bg-rose-500/12 text-rose-600 dark:text-rose-400 border-rose-500/20',
  W: 'bg-amber-500/12 text-amber-700 dark:text-amber-400 border-amber-500/20',
  I: 'bg-[var(--accent-soft)] text-[var(--accent)] border-[var(--accent)]',
  D: 'bg-[var(--bg-subtle)] text-[var(--text-muted)] border-[var(--border-subtle)]',
};

function isNetworkLogEntry(entry: DevLogEntry): boolean {
  const tag = (entry.tag || '').toLowerCase();
  const msg = (entry.message || '').toLowerCase();
  if (
    tag.includes('network') ||
    tag.includes('proxy') ||
    tag.includes('tor') ||
    tag.includes('shield') ||
    tag.includes('gateway') ||
    tag.includes('relay')
  ) {
    return true;
  }
  return (
    msg.includes('socks5') ||
    msg.includes('tor ') ||
    msg.includes('proxy') ||
    msg.includes('kill-switch') ||
    msg.includes('kill switch') ||
    msg.includes('exit_ip') ||
    msg.includes('snowflake') ||
    msg.includes('obfs4')
  );
}

const LIMIT_PRESETS: Array<{ value: number; label: string }> = [
  { value: 1500, label: '1.5K' },
  { value: 5000, label: '5K' },
  { value: 10000, label: '10K' },
  { value: 25000, label: '25K' },
  { value: 50000, label: '50K' },
  { value: 0, label: '∞' },
];

const MIN_LEVEL_OPTIONS: Array<{ value: 'D' | 'I' | 'W' | 'E'; label: string }> = [
  { value: 'D', label: 'DEBUG' },
  { value: 'I', label: 'INFO' },
  { value: 'W', label: 'WARN' },
  { value: 'E', label: 'ERROR' },
];

const USERNAME_RE = /@([a-zA-Z0-9._]{2,30})/g;

export const DeveloperLogsView: React.FC<DeveloperLogsViewProps> = () => {
  const { t, language } = useI18n();
  const isAz = language === 'az';
  const [logs, setLogs] = useState<DevLogEntry[]>([]);
  const [totalCount, setTotalCount] = useState(0);
  const [tags, setTags] = useState<string[]>([]);
  const [selectedTag, setSelectedTag] = useState<string>('ALL');
  const [selectedProfile, setSelectedProfile] = useState<string>('ALL');
  const [logConfig, setLogConfig] = useState<DevLogsConfig>({ max_entries: 10000, min_level: 'D' });
  const [showConfig, setShowConfig] = useState(false);
  const [savingConfig, setSavingConfig] = useState(false);
  const [levelFilter, setLevelFilter] = useState<LevelFilter>('ALL');
  const [networkOnly, setNetworkOnly] = useState(false);
  const [problemsOnly, setProblemsOnly] = useState(false);
  const [query, setQuery] = useState('');
  const [livePoll, setLivePoll] = useState(true);
  const [autoScroll, setAutoScroll] = useState(true);
  const [refreshing, setRefreshing] = useState(false);
  const [copiedId, setCopiedId] = useState<number | 'all' | null>(null);
  const [confirmClear, setConfirmClear] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [diagStatus, setDiagStatus] = useState<{
    hasSession: boolean;
    gatewayActive: boolean;
    shieldMode: string;
    shieldBlocked: boolean;
    shieldIp: string | null;
  } | null>(null);
  const scrollRef = useRef<HTMLDivElement | null>(null);

  const fetchLogs = async (manual = false) => {
    if (manual) setRefreshing(true);
    try {
      const [res, settingsRes, gwRes, netRes] = await Promise.all([
        api.getDevLogsFull({ limit: 5000 }),
        api.getSettings().catch(() => null),
        api.getGatewayStatus().catch(() => null),
        api.getNetworkStatus().catch(() => null),
      ]);
      setLogs(res.logs);
      setTotalCount(res.total);
      setTags(res.tags);
      setLogConfig(res.config);
      if (settingsRes || gwRes || netRes) {
        setDiagStatus({
          hasSession: Boolean(settingsRes?.has_session_cookie),
          gatewayActive: Boolean(gwRes?.is_operational),
          shieldMode: netRes?.config?.mode || 'direct',
          shieldBlocked: Boolean(netRes?.kill_switch_blocking),
          shieldIp: netRes?.exit_ip || null,
        });
      }
      setErrorMsg(null);
    } catch (e: any) {
      setErrorMsg(e?.message || t.toast_check_failed);
    } finally {
      if (manual) setRefreshing(false);
    }
  };

  useEffect(() => {
    fetchLogs();
    if (!livePoll) return;
    const timer = window.setInterval(() => fetchLogs(false), 3000);
    return () => window.clearInterval(timer);
  }, [livePoll]);

  const mentionedProfiles = useMemo(() => {
    const counts = new Map<string, number>();
    for (const entry of logs) {
      let match: RegExpExecArray | null;
      USERNAME_RE.lastIndex = 0;
      while ((match = USERNAME_RE.exec(entry.message)) !== null) {
        const handle = match[1].toLowerCase();
        counts.set(handle, (counts.get(handle) || 0) + 1);
      }
    }
    return Array.from(counts.entries())
      .sort((a, b) => b[1] - a[1])
      .slice(0, 12)
      .map(([handle]) => handle);
  }, [logs]);

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    const profNeedle = selectedProfile === 'ALL' ? '' : `@${selectedProfile}`;
    return logs.filter((entry) => {
      const levelOk = problemsOnly
        ? entry.level === 'E' || entry.level === 'W'
        : levelFilter === 'ALL' || entry.level === levelFilter;
      const netOk = !networkOnly || isNetworkLogEntry(entry);
      const tagOk = selectedTag === 'ALL' || entry.tag === selectedTag;
      const msgLower = entry.message.toLowerCase();
      const profOk = !profNeedle || msgLower.includes(profNeedle);
      const qOk =
        !q ||
        entry.tag.toLowerCase().includes(q) ||
        msgLower.includes(q);
      return levelOk && netOk && tagOk && profOk && qOk;
    });
  }, [logs, levelFilter, problemsOnly, networkOnly, selectedTag, selectedProfile, query]);

  const errCount = useMemo(() => logs.filter((l) => l.level === 'E').length, [logs]);
  const warnCount = useMemo(() => logs.filter((l) => l.level === 'W').length, [logs]);
  const netCount = useMemo(() => logs.filter(isNetworkLogEntry).length, [logs]);

  useEffect(() => {
    if (autoScroll && scrollRef.current) {
      scrollRef.current.scrollTop = scrollRef.current.scrollHeight;
    }
  }, [filtered.length, autoScroll]);

  const formatLine = (l: DevLogEntry) => {
    const ts = l.timestamp.replace('T', ' ').slice(11, 23);
    return `${ts} [${l.level}][${l.tag}] ${l.message}`;
  };

  const copyText = async (text: string, key: number | 'all') => {
    try {
      await navigator.clipboard.writeText(text);
      setCopiedId(key);
      window.setTimeout(() => setCopiedId((prev) => (prev === key ? null : prev)), 1600);
    } catch {
      setErrorMsg('Clipboard access denied');
    }
  };

  const handleUpdateConfig = async (patch: Partial<DevLogsConfig>) => {
    setSavingConfig(true);
    try {
      const next = await api.updateDevLogsConfig(patch);
      setLogConfig(next);
      setErrorMsg(null);
      await fetchLogs();
    } catch (e: any) {
      setErrorMsg(e?.message || t.toast_check_failed);
    } finally {
      setSavingConfig(false);
    }
  };

  const handleClearConfirmed = async () => {
    setConfirmClear(false);
    try {
      await api.clearDevLogs();
      setLogs([]);
      setTotalCount(0);
    } catch (e: any) {
      setErrorMsg(e?.message || t.toast_check_failed);
    }
  };

  const exportParams = {
    level: problemsOnly ? undefined : levelFilter,
    tag: selectedTag === 'ALL' ? undefined : selectedTag,
    search: query.trim() || (selectedProfile !== 'ALL' ? `@${selectedProfile}` : undefined),
    category: networkOnly ? 'network' : undefined,
    problems: problemsOnly || undefined,
  };

  const limitDisplay = logConfig.max_entries <= 0 ? '∞' : logConfig.max_entries.toLocaleString();

  return (
    <div className="max-w-6xl mx-auto px-4 sm:px-6 lg:px-8 pt-6 pb-16 space-y-4">
      {/* Page Header */}
      <div className="flex flex-col lg:flex-row lg:items-end justify-between gap-4 pb-5 border-b border-[var(--border-subtle)]">
        <div className="min-w-0">
          <h1 className="text-xl font-semibold tracking-tight text-[var(--text-primary)] truncate">
            {t.dev_logs}
          </h1>
          <p className="text-xs text-[var(--text-muted)] mt-1 tabular-nums">
            {filtered.length}/{totalCount} {t.logs_lines} · {errCount} {t.logs_level_err.toLowerCase()} · {warnCount}{' '}
            {t.logs_level_warn.toLowerCase()} · max {limitDisplay} ({logConfig.min_level}+)
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            onClick={() => fetchLogs(true)}
            disabled={refreshing}
            className="w-8 h-8 rounded-lg bg-[var(--bg-surface)] hover:bg-[var(--bg-subtle)] border border-[var(--border-strong)] text-[var(--text-secondary)] hover:text-[var(--text-primary)] flex items-center justify-center transition-colors"
            title={t.check_now}
            aria-label={t.check_now}
          >
            <RefreshCw size={14} strokeWidth={1.6} className={refreshing ? 'animate-spin' : ''} />
          </button>

          <button
            type="button"
            onClick={() => setLivePoll((v) => !v)}
            className={`h-8 px-3 rounded-lg border text-xs font-medium inline-flex items-center gap-2 transition-colors ${
              livePoll
                ? 'bg-emerald-500/10 border-emerald-500/25 text-emerald-700 dark:text-emerald-400'
                : 'bg-[var(--bg-surface)] border-[var(--border-strong)] text-[var(--text-secondary)]'
            }`}
          >
            <span
              className={`w-1.5 h-1.5 rounded-full ${
                livePoll ? 'bg-emerald-500' : 'bg-[var(--text-muted)]'
              }`}
            />
            <span>{livePoll ? t.logs_live : t.logs_paused}</span>
          </button>

          <button
            type="button"
            onClick={() => setShowConfig((v) => !v)}
            className={`h-8 px-3 rounded-lg border text-xs font-medium inline-flex items-center gap-1.5 transition-colors ${
              showConfig
                ? 'bg-[var(--accent-soft)] border-[var(--accent)] text-[var(--accent)]'
                : 'bg-[var(--bg-surface)] border-[var(--border-strong)] text-[var(--text-secondary)] hover:text-[var(--text-primary)]'
            }`}
            title={isAz ? 'Log buferi və səviyyə' : 'Log buffer & level config'}
          >
            <SlidersHorizontal size={13} strokeWidth={1.6} />
            <span className="font-mono">{limitDisplay}</span>
          </button>

          <button
            type="button"
            onClick={() => setAutoScroll((v) => !v)}
            className={`w-8 h-8 rounded-lg border flex items-center justify-center transition-colors ${
              autoScroll
                ? 'bg-[var(--accent-soft)] border-[var(--accent)] text-[var(--accent)]'
                : 'bg-[var(--bg-surface)] border-[var(--border-strong)] text-[var(--text-muted)]'
            }`}
            title="Auto-scroll"
            aria-label="Auto-scroll"
          >
            <ArrowDownToLine size={14} strokeWidth={1.6} />
          </button>

          <a
            href={api.getDevLogsExportUrl({ format: 'txt', ...exportParams })}
            download
            className="h-8 px-2.5 rounded-lg bg-[var(--bg-surface)] hover:bg-[var(--bg-subtle)] border border-[var(--border-strong)] text-xs font-medium text-[var(--text-primary)] inline-flex items-center gap-1.5 transition-colors"
            title="Export TXT"
          >
            <Download size={13} strokeWidth={1.6} className="text-[var(--text-secondary)]" />
            <span>TXT</span>
          </a>

          <a
            href={api.getDevLogsExportUrl({ format: 'jsonl', ...exportParams })}
            download
            className="h-8 px-2.5 rounded-lg bg-[var(--bg-surface)] hover:bg-[var(--bg-subtle)] border border-[var(--border-strong)] text-xs font-medium text-[var(--text-primary)] inline-flex items-center gap-1.5 transition-colors"
            title="Export JSONL"
          >
            <Download size={13} strokeWidth={1.6} className="text-[var(--text-secondary)]" />
            <span>JSONL</span>
          </a>

          <button
            type="button"
            onClick={() => copyText(filtered.map(formatLine).join('\n'), 'all')}
            disabled={filtered.length === 0}
            className="h-8 px-3 rounded-lg bg-[var(--bg-surface)] hover:bg-[var(--bg-subtle)] border border-[var(--border-strong)] text-xs font-medium text-[var(--text-primary)] inline-flex items-center gap-1.5 disabled:opacity-40 transition-colors"
          >
            {copiedId === 'all' ? (
              <Check size={14} strokeWidth={1.6} className="text-emerald-500" />
            ) : (
              <Copy size={14} strokeWidth={1.6} className="text-[var(--text-secondary)]" />
            )}
            <span>{copiedId === 'all' ? t.logs_copied : t.logs_copy_all}</span>
          </button>

          <button
            type="button"
            onClick={() => setConfirmClear(true)}
            disabled={logs.length === 0}
            className="w-8 h-8 rounded-lg bg-rose-500/10 hover:bg-rose-500/15 border border-rose-500/20 text-rose-600 dark:text-rose-400 flex items-center justify-center disabled:opacity-40 transition-colors"
            title={t.logs_clear}
            aria-label={t.logs_clear}
          >
            <Trash2 size={14} strokeWidth={1.6} />
          </button>
        </div>
      </div>

      {/* Collapsible Buffer Config */}
      {showConfig && (
        <div className="rounded-2xl bg-[var(--bg-surface)] border border-[var(--border-subtle)] shadow-[var(--shadow-card)] p-4 flex flex-col sm:flex-row sm:items-center justify-between gap-4">
          <div className="space-y-1.5">
            <div className="text-[11px] font-medium text-[var(--text-muted)]">
              {isAz ? 'Bufer limiti' : 'Buffer limit'}
            </div>
            <div className="flex flex-wrap gap-1.5">
              {LIMIT_PRESETS.map((p) => {
                const active = logConfig.max_entries === p.value;
                return (
                  <button
                    key={p.value}
                    type="button"
                    disabled={savingConfig}
                    onClick={() => handleUpdateConfig({ max_entries: p.value })}
                    className={`h-7 px-2.5 rounded-lg text-xs font-mono font-medium border transition-colors ${
                      active
                        ? 'bg-[var(--accent)] text-white border-[var(--accent)]'
                        : 'bg-[var(--bg-subtle)] text-[var(--text-secondary)] border-[var(--border-subtle)] hover:border-[var(--border-strong)]'
                    }`}
                  >
                    {p.label}
                  </button>
                );
              })}
            </div>
          </div>

          <div className="space-y-1.5">
            <div className="text-[11px] font-medium text-[var(--text-muted)]">
              {isAz ? 'Minimum səviyyə' : 'Minimum capture level'}
            </div>
            <div className="flex flex-wrap gap-1.5">
              {MIN_LEVEL_OPTIONS.map((opt) => {
                const active = logConfig.min_level.toUpperCase().startsWith(opt.value);
                return (
                  <button
                    key={opt.value}
                    type="button"
                    disabled={savingConfig}
                    onClick={() => handleUpdateConfig({ min_level: opt.value })}
                    className={`h-7 px-2.5 rounded-lg text-xs font-mono font-medium border transition-colors ${
                      active
                        ? 'bg-[var(--accent)] text-white border-[var(--accent)]'
                        : 'bg-[var(--bg-subtle)] text-[var(--text-secondary)] border-[var(--border-subtle)] hover:border-[var(--border-strong)]'
                    }`}
                  >
                    {opt.label}
                  </button>
                );
              })}
            </div>
          </div>
        </div>
      )}

      {/* Live Diagnostic Health Strip */}
      {diagStatus && (
        <div className="grid grid-cols-1 sm:grid-cols-3 gap-2.5">
          <div className="rounded-xl bg-[var(--bg-surface)] border border-[var(--border-subtle)] px-3.5 py-2.5 flex items-center justify-between gap-2">
            <div className="flex items-center gap-2 text-xs text-[var(--text-secondary)] min-w-0">
              <Key size={14} className="text-[var(--text-muted)] shrink-0" />
              <span className="truncate">{isAz ? 'Instagram Sessiyası' : 'Instagram Session'}</span>
            </div>
            <span
              className={`text-[11px] font-medium px-2 py-0.5 rounded-md shrink-0 ${
                diagStatus.hasSession
                  ? 'bg-emerald-500/12 text-emerald-700 dark:text-emerald-400'
                  : 'bg-amber-500/12 text-amber-700 dark:text-amber-400'
              }`}
            >
              {diagStatus.hasSession
                ? isAz
                  ? 'Bağlı'
                  : 'Linked'
                : isAz
                ? 'Sessiyasız'
                : 'No session'}
            </span>
          </div>

          <div className="rounded-xl bg-[var(--bg-surface)] border border-[var(--border-subtle)] px-3.5 py-2.5 flex items-center justify-between gap-2">
            <div className="flex items-center gap-2 text-xs text-[var(--text-secondary)] min-w-0">
              <Cloud size={14} className="text-[var(--text-muted)] shrink-0" />
              <span className="truncate">{isAz ? 'Bulud API' : 'Cloud API'}</span>
            </div>
            <span
              className={`text-[11px] font-medium px-2 py-0.5 rounded-md shrink-0 ${
                diagStatus.gatewayActive
                  ? 'bg-emerald-500/12 text-emerald-700 dark:text-emerald-400'
                  : 'bg-[var(--bg-subtle)] text-[var(--text-muted)]'
              }`}
            >
              {diagStatus.gatewayActive
                ? isAz
                  ? 'Aktiv'
                  : 'Active'
                : isAz
                ? 'Sönülü'
                : 'Off'}
            </span>
          </div>

          <div className="rounded-xl bg-[var(--bg-surface)] border border-[var(--border-subtle)] px-3.5 py-2.5 flex items-center justify-between gap-2">
            <div className="flex items-center gap-2 text-xs text-[var(--text-secondary)] min-w-0">
              <Shield size={14} className="text-[var(--text-muted)] shrink-0" />
              <span className="truncate">{isAz ? 'Şəbəkə Qalxanı' : 'Network Shield'}</span>
            </div>
            <span
              className={`text-[11px] font-mono font-medium px-2 py-0.5 rounded-md shrink-0 truncate max-w-[140px] ${
                diagStatus.shieldBlocked
                  ? 'bg-rose-500/12 text-rose-600 dark:text-rose-400'
                  : diagStatus.shieldMode !== 'direct'
                  ? 'bg-emerald-500/12 text-emerald-700 dark:text-emerald-400'
                  : 'bg-[var(--bg-subtle)] text-[var(--text-muted)]'
              }`}
            >
              {diagStatus.shieldBlocked
                ? 'BLOCKED'
                : `${diagStatus.shieldMode.toUpperCase()}${diagStatus.shieldIp ? ` · ${diagStatus.shieldIp}` : ''}`}
            </span>
          </div>
        </div>
      )}

      {/* Search & Level Filter */}
      <div className="flex flex-col md:flex-row gap-2.5 md:items-center">
        <div className="relative flex-1">
          <Search
            size={14}
            strokeWidth={1.6}
            className="absolute left-3 top-1/2 -translate-y-1/2 text-[var(--text-muted)]"
          />
          <input
            type="text"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder={t.logs_search_placeholder}
            className="w-full h-9 bg-[var(--bg-surface)] border border-[var(--border-subtle)] focus:border-[var(--accent)] rounded-xl pl-9 pr-3 text-xs text-[var(--text-primary)] placeholder:text-[var(--text-muted)] focus:outline-none transition-colors"
          />
        </div>

        <SegmentedControl<LevelFilter>
          value={levelFilter}
          onChange={(v) => {
            setProblemsOnly(false);
            setLevelFilter(v);
          }}
          className="md:w-[380px]"
          options={[
            { value: 'ALL', label: t.logs_level_all },
            { value: 'E', label: t.logs_level_err },
            { value: 'W', label: t.logs_level_warn },
            { value: 'I', label: t.logs_level_info },
            { value: 'D', label: t.logs_level_debug },
          ]}
        />
      </div>

      {/* Category & Quick Filter Bar (Network / Proxy + W+E Problems) */}
      <div className="flex flex-wrap items-center gap-1.5">
        <button
          type="button"
          onClick={() => setNetworkOnly((v) => !v)}
          className={`h-7 px-2.5 rounded-lg text-[11px] font-medium border inline-flex items-center gap-1.5 transition-colors ${
            networkOnly
              ? 'bg-[var(--accent-soft)] border-[var(--accent)] text-[var(--accent)]'
              : 'bg-[var(--bg-surface)] border-[var(--border-subtle)] text-[var(--text-secondary)] hover:text-[var(--text-primary)]'
          }`}
        >
          <Shield size={12} strokeWidth={1.7} />
          <span>{isAz ? 'Şəbəkə / Proxy' : language === 'ru' ? 'Сеть / Прокси' : language === 'tr' ? 'Ağ / Proxy' : 'Network / Proxy'}</span>
          <span className="font-mono text-[10px] opacity-80">({netCount})</span>
        </button>

        <button
          type="button"
          onClick={() => setProblemsOnly((v) => !v)}
          className={`h-7 px-2.5 rounded-lg text-[11px] font-medium border inline-flex items-center gap-1.5 transition-colors ${
            problemsOnly
              ? 'bg-rose-500/12 border-rose-500/30 text-rose-600 dark:text-rose-400'
              : 'bg-[var(--bg-surface)] border-[var(--border-subtle)] text-[var(--text-secondary)] hover:text-[var(--text-primary)]'
          }`}
        >
          <AlertTriangle size={12} strokeWidth={1.7} />
          <span>W+E</span>
          <span className="font-mono text-[10px] opacity-80">({errCount + warnCount})</span>
        </button>
      </div>

      {/* Tag & @Profile Filter Strips */}
      {(tags.length > 0 || mentionedProfiles.length > 0) && (
        <div className="space-y-2">
          {tags.length > 0 && (
            <div className="flex items-center gap-1.5 overflow-x-auto pb-0.5 no-scrollbar">
              <button
                type="button"
                onClick={() => setSelectedTag('ALL')}
                className={`h-7 px-2.5 rounded-lg text-[11px] font-medium border shrink-0 transition-colors ${
                  selectedTag === 'ALL'
                    ? 'bg-[var(--accent-soft)] border-[var(--accent)] text-[var(--accent)]'
                    : 'bg-[var(--bg-surface)] border-[var(--border-subtle)] text-[var(--text-muted)] hover:text-[var(--text-primary)]'
                }`}
              >
                {isAz ? 'Bütün modullar' : 'All tags'}
              </button>
              {tags.map((tag) => (
                <button
                  key={tag}
                  type="button"
                  onClick={() => setSelectedTag(tag)}
                  className={`h-7 px-2.5 rounded-lg text-[11px] font-mono border shrink-0 transition-colors ${
                    selectedTag === tag
                      ? 'bg-[var(--accent-soft)] border-[var(--accent)] text-[var(--accent)]'
                      : 'bg-[var(--bg-surface)] border-[var(--border-subtle)] text-[var(--text-muted)] hover:text-[var(--text-primary)]'
                  }`}
                >
                  {tag}
                </button>
              ))}
            </div>
          )}

          {mentionedProfiles.length > 0 && (
            <div className="flex items-center gap-1.5 overflow-x-auto pb-0.5 no-scrollbar">
              <button
                type="button"
                onClick={() => setSelectedProfile('ALL')}
                className={`h-7 px-2.5 rounded-lg text-[11px] font-medium border shrink-0 transition-colors ${
                  selectedProfile === 'ALL'
                    ? 'bg-[var(--accent-soft)] border-[var(--accent)] text-[var(--accent)]'
                    : 'bg-[var(--bg-surface)] border-[var(--border-subtle)] text-[var(--text-muted)] hover:text-[var(--text-primary)]'
                }`}
              >
                {isAz ? 'Bütün profillər' : 'All profiles'}
              </button>
              {mentionedProfiles.map((handle) => (
                <button
                  key={handle}
                  type="button"
                  onClick={() => setSelectedProfile(handle === selectedProfile ? 'ALL' : handle)}
                  className={`h-7 px-2.5 rounded-lg text-[11px] font-mono border shrink-0 transition-colors ${
                    selectedProfile === handle
                      ? 'bg-[var(--accent-soft)] border-[var(--accent)] text-[var(--accent)]'
                      : 'bg-[var(--bg-surface)] border-[var(--border-subtle)] text-[var(--text-muted)] hover:text-[var(--text-primary)]'
                  }`}
                >
                  @{handle}
                </button>
              ))}
            </div>
          )}
        </div>
      )}

      <div className="flex items-center gap-1.5 text-[11px] text-[var(--text-muted)]">
        <ShieldCheck size={13} strokeWidth={1.6} />
        <span>{t.logs_redacted_notice}</span>
      </div>

      {errorMsg && (
        <div className="rounded-xl border border-rose-500/25 bg-rose-500/10 px-3.5 py-2.5 text-xs text-rose-600 dark:text-rose-400">
          {errorMsg}
        </div>
      )}

      {/* Log Stream Table */}
      <div
        ref={scrollRef}
        className="max-h-[68vh] overflow-y-auto bg-[var(--bg-surface)] rounded-2xl border border-[var(--border-subtle)] shadow-[var(--shadow-card)] select-text"
      >
        {filtered.length === 0 ? (
          <div className="py-20 text-center text-xs text-[var(--text-muted)]">
            {t.logs_empty}
          </div>
        ) : (
          <div className="divide-y divide-[var(--border-subtle)] font-mono text-xs">
            {filtered.map((entry) => {
              const isCopied = copiedId === entry.id;
              return (
                <div
                  key={entry.id}
                  onClick={() => copyText(formatLine(entry), entry.id)}
                  className={`px-3.5 py-2 flex items-start gap-2.5 cursor-pointer transition-colors ${
                    isCopied
                      ? 'bg-emerald-500/10'
                      : 'hover:bg-[var(--bg-subtle)]'
                  }`}
                >
                  <span className="text-[11px] text-[var(--text-muted)] tabular-nums shrink-0 pt-0.5">
                    {entry.timestamp.replace('T', ' ').slice(11, 23)}
                  </span>
                  <span
                    className={`px-1.5 py-0.5 rounded text-[10px] font-medium border shrink-0 ${
                      LEVEL_BADGE[entry.level] || LEVEL_BADGE.D
                    }`}
                  >
                    {entry.level}
                  </span>
                  <span className="text-[var(--text-secondary)] font-medium shrink-0 pt-0.5">
                    {entry.tag}
                  </span>
                  <span className="text-[var(--text-primary)] break-all leading-relaxed flex-1 pt-0.5 whitespace-pre-wrap">
                    {entry.message}
                  </span>
                  {isCopied && (
                    <Check size={14} strokeWidth={1.6} className="text-emerald-500 shrink-0 mt-0.5" />
                  )}
                </div>
              );
            })}
          </div>
        )}
      </div>

      <ConfirmDialog
        isOpen={confirmClear}
        title={t.logs_clear_confirm_title}
        description={t.logs_clear_confirm_desc}
        confirmLabel={t.logs_clear}
        cancelLabel={t.cancel}
        destructive
        onConfirm={handleClearConfirmed}
        onCancel={() => setConfirmClear(false)}
      />
    </div>
  );
};
