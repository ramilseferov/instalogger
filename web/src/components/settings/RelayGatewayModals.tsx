import React, { useEffect, useState } from 'react';
import {
  RelayGatewayKeySlot,
  RelayGatewayPlan,
  RelayGatewayProviderId,
} from '../../types';
import {
  Check,
  Copy,
  ExternalLink,
  Film,
  KeyRound,
  LayoutGrid,
  MessageCircle,
  RefreshCw,
  RotateCcw,
  SlidersHorizontal,
  Sparkles,
  Tag,
  Trash2,
  User,
  Users,
  Bookmark,
  X,
} from 'lucide-react';

export const LIMIT_PRESETS: { value: number; label: string }[] = [
  { value: 1_000, label: '1K' },
  { value: 2_500, label: '2.5K' },
  { value: 5_000, label: '5K' },
  { value: 10_000, label: '10K' },
  { value: 25_000, label: '25K' },
  { value: 50_000, label: '50K' },
  { value: 100_000, label: '100K' },
  { value: 250_000, label: '250K' },
  { value: 500_000, label: '500K' },
  { value: 1_000_000, label: '1M' },
];

export const DAILY_LIMIT_PRESETS: { value: number; label?: string }[] = [
  { value: 0 },
  { value: 25, label: '25/d' },
  { value: 50, label: '50/d' },
  { value: 100, label: '100/d' },
  { value: 250, label: '250/d' },
  { value: 500, label: '500/d' },
  { value: 1_000, label: '1K/d' },
];

export const PROVIDER_DEFAULT_LIMITS: Record<string, number> = {
  apish: 1_000,
  extracto: 2_500,
  hasdata: 1_000,
  apify: 500,
  scraperapi: 1_000,
  custom: 1_000,
};

export interface ProviderShowcaseItem {
  id: RelayGatewayProviderId;
  label: string;
  accentHex: string;
  signupUrl: string;
  zeroCredit: boolean;
  capabilities: string[];
  desc: Record<'az' | 'en' | 'tr' | 'ru', string>;
}

export const PUBLIC_PROVIDER_SHOWCASE: ProviderShowcaseItem[] = [
  {
    id: 'apish',
    label: 'API.SH',
    accentHex: '#3B82F6',
    signupUrl: 'https://app.api.sh/signup',
    zeroCredit: true,
    capabilities: ['profiles', 'posts', 'reels', 'highlights', 'comments'],
    desc: {
      az: 'Aylıq 1,000 pulsuz kredit (1 kr/sorğu). Profillər, postlar, reels, highlights və rəylər üçün sürətli JSON API.',
      en: '1,000 free credits/mo (1 cr/call). Fast JSON API for profiles, posts, reels, highlights, and comments.',
      tr: 'Aylık 1.000 ücretsiz kredi (1 kr/istek). Profiller, gönderiler, reels, öne çıkanlar ve yorumlar için hızlı JSON API.',
      ru: '1 000 бесплатных кредитов/мес (1 кр/запрос). Быстрый JSON API для профилей, постов, reels, актуального и комментариев.',
    },
  },
  {
    id: 'extracto',
    label: 'Extracto',
    accentHex: '#10B981',
    signupUrl: 'https://extracto.cloud/api',
    zeroCredit: true,
    capabilities: ['stories', 'profiles', 'posts', 'comments'],
    desc: {
      az: '2,500 pulsuz kredit və 0-kredit canlı balans yeniləməsi. Aktiv 24s hekayələr, profillər, postlar və rəylər üçün idealdır.',
      en: '2,500 free credits with 0-credit live balance sync. Best for active 24h stories, profiles, posts, and comments.',
      tr: '2.500 ücretsiz kredi ve 0-kredi canlı bakiye eşitleme. Aktif 24s hikayeler, profiller, gönderiler ve yorumlar için ideal.',
      ru: '2 500 бесплатных кредитов и бесплатная проверка баланса. Лучший выбор для активных историй 24ч, профилей, постов и комментариев.',
    },
  },
  {
    id: 'hasdata',
    label: 'HasData',
    accentHex: '#8B5CF6',
    signupUrl: 'https://app.hasdata.com/sign-up',
    zeroCredit: false,
    capabilities: ['comments', 'profiles', 'posts', 'reels'],
    desc: {
      az: '1,000 pulsuz kredit (10 kr/sorğu). GIF rəyləri, profillər, postlar və reels üçün etibarlıdır.',
      en: '1,000 free credits (10 cr/call). Reliable for comments with GIFs, profiles, posts, and reels.',
      tr: '1.000 ücretsiz kredi (10 kr/istek). GIF yorumları, profiller, gönderiler ve reels için güvenilir.',
      ru: '1 000 бесплатных кредитов (10 кр/запрос). Подходит для комментариев с GIF, профилей, постов и reels.',
    },
  },
  {
    id: 'apify',
    label: 'Apify',
    accentHex: '#F59E0B',
    signupUrl: 'https://console.apify.com/sign-up',
    zeroCredit: true,
    capabilities: ['profiles', 'posts', 'reels', 'tagged_posts', 'comments'],
    desc: {
      az: 'Aylıq $5 pulsuz kredit və canlı USD balans yeniləməsi. Profillər, postlar, reels, işarələnmiş postlar və rəylər üçün.',
      en: '$5/mo free credits with live USD balance sync. Covers profiles, posts, reels, tagged posts, and comments.',
      tr: 'Aylık $5 ücretsiz kredi ve canlı USD bakiye eşitleme. Profiller, gönderiler, reels, etiketlenenler ve yorumlar için.',
      ru: '$5/мес бесплатно с проверкой баланса в USD. Поддерживает профили, посты, reels, отметки и комментарии.',
    },
  },
  {
    id: 'scraperapi',
    label: 'ScraperAPI',
    accentHex: '#06B6D4',
    signupUrl: 'https://scraperapi.to',
    zeroCredit: false,
    capabilities: ['profiles', 'posts', 'reels', 'stories', 'highlights', 'comments', 'tagged_posts', 'audience'],
    desc: {
      az: '1,000 pulsuz sorğu. Hekayələr, highlights, işarələnmiş postlar və auditoriya daxil tam əhatə.',
      en: '1,000 free calls. Full-suite coverage including stories, highlights, tagged posts, and audience.',
      tr: '1.000 ücretsiz istek. Hikayeler, öne çıkanlar, etiketlenenler ve kitle dahil tam kapsam.',
      ru: '1 000 бесплатных запросов. Полное покрытие, включая истории, актуальное, отметки и аудиторию.',
    },
  },
];

export const PROVIDERS: { id: RelayGatewayProviderId; label: string }[] = [
  { id: 'apish', label: 'API.SH' },
  { id: 'extracto', label: 'Extracto' },
  { id: 'hasdata', label: 'HasData' },
  { id: 'apify', label: 'Apify' },
  { id: 'scraperapi', label: 'ScraperAPI' },
  { id: 'custom', label: 'Custom' },
];

export const PROVIDER_LABELS: Record<string, string> = {
  apish: 'API.SH',
  extracto: 'Extracto',
  hasdata: 'HasData',
  apify: 'Apify',
  scraperapi: 'ScraperAPI',
  custom: 'Custom',
};

export const ZERO_CREDIT_PROVIDERS = new Set(['apish', 'extracto', 'apify']);

export function resolvePlanForLimit(provider: string, limit: number): RelayGatewayPlan {
  if (limit === (PROVIDER_DEFAULT_LIMITS[provider] ?? 1_000)) return 'free';
  if (limit === 50_000) return 'pro';
  if (limit === 250_000) return 'ultra';
  if (limit === 1_000_000) return 'mega';
  return 'custom';
}

export function formatCompactLimit(limit: number): string {
  if (limit >= 1_000_000) {
    return limit % 1_000_000 === 0
      ? `${limit / 1_000_000}M`
      : `${(limit / 1_000_000).toFixed(1)}M`;
  }
  if (limit >= 1_000) {
    return limit % 1_000 === 0
      ? `${limit / 1_000}K`
      : `${(limit / 1_000).toFixed(1)}K`;
  }
  return String(limit);
}

export function formatCredits(value: number, unit?: string): string {
  if (unit === 'usd_cents') {
    return `$${(value / 100).toFixed(2)}`;
  }
  return value.toLocaleString();
}

const CAP_ICONS: Record<string, React.ComponentType<{ size?: number; className?: string }>> = {
  profiles: User,
  posts: LayoutGrid,
  reels: Film,
  stories: Sparkles,
  highlights: Bookmark,
  comments: MessageCircle,
  tagged_posts: Tag,
  audience: Users,
};

interface GetApiKeyModalProps {
  lang: 'az' | 'en' | 'tr' | 'ru';
  caps: Record<string, string>;
  labels: {
    title: string;
    subtitle: string;
    whereUsed: string;
    zeroSyncBadge: string;
    localCounterBadge: string;
    copyLink: string;
    copied: string;
    openSite: string;
  };
  onClose: () => void;
}

export const GetApiKeyModal: React.FC<GetApiKeyModalProps> = ({
  lang,
  caps,
  labels,
  onClose,
}) => {
  const [copiedId, setCopiedId] = useState<string | null>(null);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [onClose]);

  const handleCopy = async (id: string, url: string) => {
    try {
      await navigator.clipboard.writeText(url);
    } catch {
      const ta = document.createElement('textarea');
      ta.value = url;
      document.body.appendChild(ta);
      ta.select();
      document.execCommand('copy');
      document.body.removeChild(ta);
    }
    setCopiedId(id);
    window.setTimeout(() => {
      setCopiedId((cur) => (cur === id ? null : cur));
    }, 2200);
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 backdrop-blur-[2px] p-4 animate-in fade-in duration-150"
      onClick={onClose}
    >
      <div
        className="w-full max-w-2xl max-h-[86vh] flex flex-col rounded-2xl border border-[var(--border-subtle)] bg-[var(--bg-surface)] shadow-2xl overflow-hidden animate-in zoom-in-95 duration-150"
        onClick={(e) => e.stopPropagation()}
      >
        {/* Header */}
        <div className="flex items-start justify-between gap-3 px-5 py-4 border-b border-[var(--border-subtle)]">
          <div className="flex items-center gap-3 min-w-0">
            <div className="w-10 h-10 rounded-xl bg-[#0C7FF2]/12 text-[#0C7FF2] dark:text-[#58A6FF] flex items-center justify-center shrink-0">
              <KeyRound size={19} />
            </div>
            <div className="min-w-0">
              <h3 className="text-sm font-semibold text-[var(--text-primary)]">{labels.title}</h3>
              <p className="text-xs text-[var(--text-muted)] mt-0.5">{labels.subtitle}</p>
            </div>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close"
            className="p-2 rounded-xl text-[var(--text-muted)] hover:text-[var(--text-primary)] hover:bg-[var(--bg-subtle)] transition-colors"
          >
            <X size={18} />
          </button>
        </div>

        {/* Provider Cards */}
        <div className="overflow-y-auto p-5 space-y-4">
          {PUBLIC_PROVIDER_SHOWCASE.map((item) => {
            const isCopied = copiedId === item.id;
            return (
              <div
                key={item.id}
                className={`rounded-2xl border p-4 space-y-3.5 transition-all duration-200 ${
                  isCopied
                    ? 'border-emerald-500/45 bg-emerald-500/[0.03]'
                    : 'border-[var(--border-subtle)] bg-[var(--bg-subtle)]/35'
                }`}
              >
                <div className="flex items-center justify-between gap-2">
                  <div className="flex items-center gap-2.5">
                    <span
                      className="w-2.5 h-2.5 rounded-full shrink-0"
                      style={{ backgroundColor: item.accentHex }}
                    />
                    <span className="text-sm font-semibold text-[var(--text-primary)]">
                      {item.label}
                    </span>
                  </div>
                  <span
                    className={`text-[11px] font-medium px-2.5 py-0.5 rounded-full ${
                      item.zeroCredit
                        ? 'bg-emerald-500/12 text-emerald-700 dark:text-emerald-400'
                        : 'bg-[var(--bg-surface)] text-[var(--text-muted)] border border-[var(--border-subtle)]'
                    }`}
                  >
                    {item.zeroCredit ? labels.zeroSyncBadge : labels.localCounterBadge}
                  </span>
                </div>

                <p className="text-xs text-[var(--text-secondary)] leading-relaxed">
                  {item.desc[lang]}
                </p>

                {/* Spacious 2-column capability grid with icons */}
                <div className="space-y-1.5">
                  <div className="text-[11px] font-medium text-[var(--text-muted)]">
                    {labels.whereUsed}
                  </div>
                  <div className="grid grid-cols-2 sm:grid-cols-3 gap-2">
                    {item.capabilities.map((capKey) => {
                      const CapIcon = CAP_ICONS[capKey] || Sparkles;
                      return (
                        <div
                          key={capKey}
                          className="flex items-center gap-2 px-2.5 py-1.5 rounded-xl bg-[var(--bg-surface)] border border-[var(--border-subtle)]/80"
                        >
                          <span style={{ color: item.accentHex }} className="shrink-0">
                            <CapIcon size={14} />
                          </span>
                          <span className="text-xs text-[var(--text-primary)] truncate">
                            {caps[capKey] || capKey}
                          </span>
                        </div>
                      );
                    })}
                  </div>
                </div>

                {/* Copyable Signup URL Row */}
                <div className="flex items-center gap-2 rounded-xl bg-[var(--bg-surface)] border border-[var(--border-subtle)] pl-3 pr-1.5 py-1.5">
                  <span className="flex-1 text-xs font-mono text-[var(--text-muted)] truncate">
                    {item.signupUrl}
                  </span>
                  <button
                    type="button"
                    onClick={() => handleCopy(item.id, item.signupUrl)}
                    className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg text-xs font-semibold transition-all duration-200 shrink-0 ${
                      isCopied
                        ? 'bg-emerald-500/15 text-emerald-700 dark:text-emerald-400 scale-[1.02]'
                        : 'bg-[#0C7FF2]/12 text-[#0C7FF2] dark:text-[#58A6FF] hover:bg-[#0C7FF2]/20'
                    }`}
                  >
                    {isCopied ? <Check size={13} /> : <Copy size={13} />}
                    {isCopied ? labels.copied : labels.copyLink}
                  </button>
                  <a
                    href={item.signupUrl}
                    target="_blank"
                    rel="noreferrer"
                    title={labels.openSite}
                    aria-label={labels.openSite}
                    className="p-2 rounded-lg text-[var(--text-muted)] hover:text-[var(--text-primary)] hover:bg-[var(--bg-subtle)] transition-colors shrink-0"
                  >
                    <ExternalLink size={14} />
                  </a>
                </div>
              </div>
            );
          })}
        </div>
      </div>
    </div>
  );
};

interface EditGatewayKeyModalProps {
  slot: RelayGatewayKeySlot;
  saving: boolean;
  syncingThis: boolean;
  syncFeedback: string | null;
  labels: {
    title: string;
    subtitle: string;
    providerLabel: string;
    labelPlaceholder: string;
    customUrlPlaceholder: string;
    monthlyLimitLabel: string;
    monthlyLimitPlaceholder: string;
    dailyLimitLabel: string;
    dailyLimitPlaceholder: string;
    unlimited: string;
    priorityLabel: string;
    quickActions: string;
    syncBalance: string;
    reset: string;
    remove: string;
    cancel: string;
    save: string;
  };
  onClose: () => void;
  onSyncBalance: () => void;
  onResetUsage: () => void;
  onDelete: () => void;
  onSave: (payload: {
    label: string;
    provider: RelayGatewayProviderId;
    base_url?: string;
    monthly_limit: number;
    daily_limit: number;
    priority: number;
  }) => void;
}

export const EditGatewayKeyModal: React.FC<EditGatewayKeyModalProps> = ({
  slot,
  saving,
  syncingThis,
  syncFeedback,
  labels,
  onClose,
  onSyncBalance,
  onResetUsage,
  onDelete,
  onSave,
}) => {
  const [label, setLabel] = useState(slot.label || '');
  const [provider, setProvider] = useState<RelayGatewayProviderId>(
    (slot.provider as RelayGatewayProviderId) || 'scraperapi'
  );
  const [customUrl, setCustomUrl] = useState(slot.base_url || '');
  const [monthlyLimit, setMonthlyLimit] = useState(String(slot.monthly_limit || 1_000));
  const [dailyLimit, setDailyLimit] = useState(String(slot.daily_limit ?? 0));
  const [priority, setPriority] = useState(String(slot.priority ?? 0));

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [onClose]);

  const supportsSync = ZERO_CREDIT_PROVIDERS.has(slot.provider || 'scraperapi');

  const handleSubmit = () => {
    const rawMonthly = Number.parseInt(monthlyLimit.replace(/[^0-9]/g, ''), 10);
    const effectiveMonthly =
      Number.isFinite(rawMonthly) && rawMonthly > 0
        ? Math.max(1, Math.min(10_000_000, rawMonthly))
        : slot.monthly_limit;
    const rawDaily = Number.parseInt(dailyLimit.replace(/[^0-9]/g, ''), 10);
    const effectiveDaily =
      Number.isFinite(rawDaily) && rawDaily >= 0
        ? Math.max(0, Math.min(1_000_000, rawDaily))
        : 0;
    const parsedPriority = Number.parseInt(priority.trim(), 10);
    const clampedPriority = Number.isFinite(parsedPriority)
      ? Math.max(0, Math.min(100, parsedPriority))
      : 0;

    onSave({
      label: label.trim() || slot.label,
      provider,
      base_url: provider === 'custom' ? customUrl.trim() : '',
      monthly_limit: effectiveMonthly,
      daily_limit: effectiveDaily,
      priority: clampedPriority,
    });
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 backdrop-blur-[2px] p-4 animate-in fade-in duration-150"
      onClick={onClose}
    >
      <div
        className="w-full max-w-lg max-h-[88vh] flex flex-col rounded-2xl border border-[var(--border-subtle)] bg-[var(--bg-surface)] shadow-2xl overflow-hidden animate-in zoom-in-95 duration-150"
        onClick={(e) => e.stopPropagation()}
      >
        {/* Header */}
        <div className="flex items-start justify-between gap-3 px-5 py-4 border-b border-[var(--border-subtle)]">
          <div className="flex items-center gap-3 min-w-0">
            <div className="w-10 h-10 rounded-xl bg-[#0C7FF2]/12 text-[#0C7FF2] dark:text-[#58A6FF] flex items-center justify-center shrink-0">
              <SlidersHorizontal size={18} />
            </div>
            <div className="min-w-0">
              <h3 className="text-sm font-semibold text-[var(--text-primary)]">{labels.title}</h3>
              <p className="text-xs font-mono text-[var(--text-muted)] truncate">
                {PROVIDER_LABELS[slot.provider || 'scraperapi'] || slot.provider} · {slot.key_masked}
              </p>
            </div>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close"
            className="p-2 rounded-xl text-[var(--text-muted)] hover:text-[var(--text-primary)] hover:bg-[var(--bg-subtle)] transition-colors"
          >
            <X size={18} />
          </button>
        </div>

        {/* Body */}
        <div className="overflow-y-auto p-5 space-y-4">
          <p className="text-xs text-[var(--text-muted)]">{labels.subtitle}</p>

          {/* Label */}
          <input
            type="text"
            value={label}
            onChange={(e) => setLabel(e.target.value)}
            placeholder={labels.labelPlaceholder}
            className="w-full rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-subtle)]/40 px-3 py-2 text-xs text-[var(--text-primary)] focus:outline-none focus:border-[#0C7FF2]"
          />

          {/* Provider */}
          <div className="space-y-1.5">
            <div className="text-xs font-medium text-[var(--text-secondary)]">
              {labels.providerLabel}
            </div>
            <div className="flex flex-wrap gap-1.5">
              {PROVIDERS.map((p) => (
                <button
                  key={p.id}
                  type="button"
                  onClick={() => setProvider(p.id)}
                  className={`px-2.5 py-1.5 rounded-lg border text-xs font-medium transition-colors ${
                    provider === p.id
                      ? 'border-[#0C7FF2] bg-[var(--accent-soft)] text-[#0C7FF2] dark:text-[#58A6FF]'
                      : 'border-[var(--border-subtle)] bg-[var(--bg-subtle)]/40 text-[var(--text-secondary)] hover:text-[var(--text-primary)]'
                  }`}
                >
                  {p.label}
                </button>
              ))}
            </div>
          </div>

          {provider === 'custom' && (
            <input
              type="url"
              value={customUrl}
              onChange={(e) => setCustomUrl(e.target.value)}
              placeholder={labels.customUrlPlaceholder}
              className="w-full rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-subtle)]/40 px-3 py-2 text-xs font-mono text-[var(--text-primary)] focus:outline-none focus:border-[#0C7FF2]"
            />
          )}

          {/* Monthly Limit */}
          <div className="space-y-1.5">
            <div className="text-xs font-medium text-[var(--text-secondary)]">
              {labels.monthlyLimitLabel}
            </div>
            <div className="flex flex-wrap gap-1">
              {LIMIT_PRESETS.map((preset) => {
                const selected = Number.parseInt(monthlyLimit, 10) === preset.value;
                return (
                  <button
                    key={preset.value}
                    type="button"
                    onClick={() => setMonthlyLimit(String(preset.value))}
                    className={`px-2 py-1 rounded-lg border text-[11px] font-medium transition-colors ${
                      selected
                        ? 'border-[#0C7FF2] bg-[var(--accent-soft)] text-[#0C7FF2] dark:text-[#58A6FF]'
                        : 'border-[var(--border-subtle)] bg-[var(--bg-subtle)]/40 text-[var(--text-secondary)]'
                    }`}
                  >
                    {preset.label}
                  </button>
                );
              })}
            </div>
            <input
              type="number"
              min={1}
              max={10000000}
              value={monthlyLimit}
              onChange={(e) => setMonthlyLimit(e.target.value)}
              placeholder={labels.monthlyLimitPlaceholder}
              className="w-full rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-subtle)]/40 px-3 py-2 text-xs font-mono text-[var(--text-primary)] focus:outline-none focus:border-[#0C7FF2]"
            />
          </div>

          {/* Per-Key Daily Limit */}
          <div className="space-y-1.5">
            <div className="text-xs font-medium text-[var(--text-secondary)]">
              {labels.dailyLimitLabel}
            </div>
            <div className="flex flex-wrap gap-1">
              {DAILY_LIMIT_PRESETS.map((preset) => {
                const selected = (Number.parseInt(dailyLimit, 10) || 0) === preset.value;
                return (
                  <button
                    key={preset.value}
                    type="button"
                    onClick={() => setDailyLimit(String(preset.value))}
                    className={`px-2 py-1 rounded-lg border text-[11px] font-medium transition-colors ${
                      selected
                        ? 'border-[#0C7FF2] bg-[var(--accent-soft)] text-[#0C7FF2] dark:text-[#58A6FF]'
                        : 'border-[var(--border-subtle)] bg-[var(--bg-subtle)]/40 text-[var(--text-secondary)]'
                    }`}
                  >
                    {preset.value === 0 ? labels.unlimited : preset.label}
                  </button>
                );
              })}
            </div>
            <input
              type="number"
              min={0}
              max={1000000}
              value={dailyLimit}
              onChange={(e) => setDailyLimit(e.target.value)}
              placeholder={labels.dailyLimitPlaceholder}
              className="w-full rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-subtle)]/40 px-3 py-2 text-xs font-mono text-[var(--text-primary)] focus:outline-none focus:border-[#0C7FF2]"
            />
          </div>

          {/* Priority */}
          <div className="space-y-1">
            <div className="text-xs font-medium text-[var(--text-secondary)]">
              {labels.priorityLabel}
            </div>
            <input
              type="number"
              min={0}
              max={100}
              value={priority}
              onChange={(e) => setPriority(e.target.value)}
              className="w-full rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-subtle)]/40 px-3 py-2 text-xs font-mono text-[var(--text-primary)] focus:outline-none focus:border-[#0C7FF2]"
            />
          </div>

          {/* Quick Actions */}
          <div className="pt-2 border-t border-[var(--border-subtle)] space-y-2.5">
            <div className="text-xs font-medium text-[var(--text-secondary)]">
              {labels.quickActions}
            </div>
            {syncFeedback && (
              <div className="text-xs px-3 py-2 rounded-xl bg-emerald-500/10 text-emerald-700 dark:text-emerald-300">
                {syncFeedback}
              </div>
            )}
            <div className="flex flex-wrap gap-2">
              {supportsSync && (
                <button
                  type="button"
                  disabled={syncingThis}
                  onClick={onSyncBalance}
                  className="flex-1 inline-flex items-center justify-center gap-1.5 px-3 py-2 rounded-xl border border-[var(--border-subtle)] text-xs font-medium text-[var(--text-primary)] hover:bg-[var(--bg-subtle)] transition-colors"
                >
                  <RefreshCw size={13} className={syncingThis ? 'animate-spin' : ''} />
                  {labels.syncBalance}
                </button>
              )}
              <button
                type="button"
                disabled={saving}
                onClick={onResetUsage}
                className="flex-1 inline-flex items-center justify-center gap-1.5 px-3 py-2 rounded-xl border border-[var(--border-subtle)] text-xs font-medium text-[var(--text-primary)] hover:bg-[var(--bg-subtle)] transition-colors"
              >
                <RotateCcw size={13} />
                {labels.reset}
              </button>
            </div>
            <button
              type="button"
              disabled={saving}
              onClick={onDelete}
              className="w-full inline-flex items-center justify-center gap-1.5 px-3 py-2 rounded-xl text-xs font-medium text-red-600 dark:text-red-400 hover:bg-red-500/10 transition-colors"
            >
              <Trash2 size={13} />
              {labels.remove}
            </button>
          </div>
        </div>

        {/* Footer */}
        <div className="flex items-center justify-end gap-2 px-5 py-3.5 border-t border-[var(--border-subtle)] bg-[var(--bg-subtle)]/25">
          <button
            type="button"
            onClick={onClose}
            className="px-4 py-2 rounded-xl border border-[var(--border-subtle)] text-xs font-medium text-[var(--text-secondary)] hover:text-[var(--text-primary)] transition-colors"
          >
            {labels.cancel}
          </button>
          <button
            type="button"
            disabled={saving}
            onClick={handleSubmit}
            className="inline-flex items-center gap-1.5 px-4 py-2 rounded-xl bg-[#0C7FF2] text-white text-xs font-semibold hover:opacity-90 transition-opacity"
          >
            <Check size={14} />
            {labels.save}
          </button>
        </div>
      </div>
    </div>
  );
};
