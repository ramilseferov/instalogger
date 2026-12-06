import React, { useEffect, useState } from 'react';
import { api } from '../../api/client';
import {
  RelayGatewayConfig,
  RelayGatewayFeatures,
  RelayGatewayKeySlot,
  RelayGatewayMode,
  RelayGatewayPlan,
  RelayGatewayTestResult,
} from '../../types';
import { Card } from '../common/Card';
import { Button } from '../common/Button';
import { useI18n } from '../../i18n';
import {
  Cloud,
  CloudOff,
  Eye,
  EyeOff,
  Zap,
  CheckCircle2,
  AlertCircle,
  ChevronDown,
  ChevronUp,
  Lock,
  Trash2,
  RefreshCw,
  SlidersHorizontal,
  Plus,
  Pause,
  Play,
  RotateCcw,
} from 'lucide-react';

const PLANS: { id: RelayGatewayPlan; label: string; short: string }[] = [
  { id: 'free', label: 'Free (1K)', short: '1K' },
  { id: 'pro', label: 'Pro (50K)', short: '50K' },
  { id: 'ultra', label: 'Ultra (250K)', short: '250K' },
  { id: 'mega', label: 'Mega (1M)', short: '1M' },
];

export const RelayGatewayCard: React.FC = () => {
  const { language } = useI18n();
  const isAz = language === 'az';

  const [config, setConfig] = useState<RelayGatewayConfig | null>(null);
  const [addOpen, setAddOpen] = useState(false);
  const [labelInput, setLabelInput] = useState('');
  const [keyInput, setKeyInput] = useState('');
  const [planInput, setPlanInput] = useState<RelayGatewayPlan>('free');
  const [showKey, setShowKey] = useState(false);
  const [endpointDraft, setEndpointDraft] = useState('');
  const [advancedOpen, setAdvancedOpen] = useState(false);

  const [saving, setSaving] = useState(false);
  const [testingKeyId, setTestingKeyId] = useState<string | null>(null);
  const [testResult, setTestResult] = useState<RelayGatewayTestResult | null>(null);
  const [notice, setNotice] = useState<{ kind: 'ok' | 'err'; text: string } | null>(null);

  const loadConfig = async () => {
    try {
      const gw = await api.getGatewayStatus();
      setConfig(gw);
      setEndpointDraft(gw.base_url);
      if (!gw.keys || gw.keys.length === 0) {
        setAddOpen(true);
      }
    } catch {
      // ignore initial load race
    }
  };

  useEffect(() => {
    loadConfig();
  }, []);

  const flashNotice = (kind: 'ok' | 'err', text: string) => {
    setNotice({ kind, text });
    window.setTimeout(() => setNotice(null), 3500);
  };

  const applyUpdate = async (
    payload: Parameters<typeof api.updateGatewayConfig>[0],
    okMessage?: string
  ) => {
    setSaving(true);
    try {
      const next = await api.updateGatewayConfig(payload);
      setConfig(next);
      setEndpointDraft(next.base_url);
      if (okMessage) flashNotice('ok', okMessage);
    } catch (err: any) {
      flashNotice('err', err?.message || (isAz ? 'Yeniləmə alınmadı' : 'Update failed'));
    } finally {
      setSaving(false);
    }
  };

  const handleAddKey = async () => {
    const trimmed = keyInput.trim();
    if (!trimmed) return;
    await applyUpdate(
      {
        add_key: {
          label: labelInput.trim() || undefined,
          api_key: trimmed,
          plan: planInput,
        },
      },
      isAz ? 'Yeni API açarı hovuza əlavə edildi' : 'API key added to pool'
    );
    setKeyInput('');
    setLabelInput('');
    setShowKey(false);
    setAddOpen(false);
    setTestResult(null);
  };

  const handleTest = async (keyId?: string) => {
    setTestingKeyId(keyId || '__all__');
    setTestResult(null);
    try {
      const { result, gateway } = await api.testGateway(undefined, keyId);
      setConfig(gateway);
      setTestResult(result);
    } catch (err: any) {
      setTestResult({
        ok: false,
        status: 'NETWORK_ERROR',
        http_code: 0,
        latency_ms: 0,
        message: err?.message || (isAz ? 'Bağlantı testi alınmadı' : 'Connection test failed'),
      });
    } finally {
      setTestingKeyId(null);
    }
  };

  const toggleFeature = (key: keyof RelayGatewayFeatures) => {
    if (!config) return;
    applyUpdate({ features: { [key]: !config.features[key] } });
  };

  const keys: RelayGatewayKeySlot[] = config?.keys || [];
  const activeCount = config?.active_key_count ?? keys.filter((k) => k.status === 'active').length;
  const exhaustedCount = config?.exhausted_key_count ?? keys.filter((k) => k.status === 'quota_exceeded').length;

  const usagePct =
    config && config.monthly_limit > 0
      ? Math.min(100, Math.round((config.monthly_used / config.monthly_limit) * 100))
      : 0;

  const statusBadge = (() => {
    if (!config || keys.length === 0) {
      return {
        label: isAz ? 'Qurulmayıb' : 'Not configured',
        cls: 'bg-[var(--bg-subtle)] text-[var(--text-muted)] border-[var(--border-subtle)]',
      };
    }
    if (config.mode === 'off') {
      return {
        label: isAz ? 'Deaktiv' : 'Off',
        cls: 'bg-[var(--bg-subtle)] text-[var(--text-muted)] border-[var(--border-subtle)]',
      };
    }
    if (activeCount === 0) {
      return {
        label: isAz ? 'Bütün açarlar dolub' : 'All keys exhausted',
        cls: 'bg-amber-500/12 text-amber-700 dark:text-amber-400 border-amber-500/25',
      };
    }
    return {
      label: isAz ? `${activeCount}/${keys.length} Aktiv` : `${activeCount}/${keys.length} Active`,
      cls: 'bg-emerald-500/12 text-emerald-700 dark:text-emerald-400 border-emerald-500/25',
    };
  })();

  const keyStatusMeta = (slot: RelayGatewayKeySlot) => {
    if (slot.status === 'quota_exceeded') {
      return {
        label: isAz ? 'Limit doldu · Deaktiv' : 'Quota full · Deactivated',
        cls: 'bg-amber-500/12 text-amber-700 dark:text-amber-400 border-amber-500/25',
      };
    }
    if (slot.status === 'invalid_key') {
      return {
        label: isAz ? 'Yanlış açar · Deaktiv' : 'Invalid · Deactivated',
        cls: 'bg-red-500/12 text-red-700 dark:text-red-400 border-red-500/25',
      };
    }
    if (slot.status === 'paused') {
      return {
        label: isAz ? 'Dayandırılıb' : 'Paused',
        cls: 'bg-[var(--bg-subtle)] text-[var(--text-muted)] border-[var(--border-subtle)]',
      };
    }
    return {
      label: isAz ? 'Aktiv' : 'Active',
      cls: 'bg-emerald-500/12 text-emerald-700 dark:text-emerald-400 border-emerald-500/25',
    };
  };

  const modeDescriptions: Record<RelayGatewayMode, string> = isAz
    ? {
        off: 'Yalnız birbaşa sorğular işləyir. Bulud API çağırılmır.',
        fallback: 'Sessiyasız hekayə və rəylərdə avtomatik qoşulur; bir açarın limiti dolduqda digər aktiv açara keçir.',
        priority: 'Açıq profillər, postlar, hekayələr və rəylər üçün öncəliklə Bulud API hovuzu istifadə olunur.',
      }
    : {
        off: 'Direct requests only. Cloud API Gateway will not be called.',
        fallback: 'Auto-handles sessionless stories & comments; automatically rotates to the next key when a quota fills.',
        priority: 'Uses the Cloud API key pool first for public profiles, posts, stories, and comments.',
      };

  const currentMode: RelayGatewayMode = config?.mode || 'fallback';

  return (
    <section className="space-y-2.5">
      <h2 className="text-xs font-medium text-[var(--text-muted)] px-1">
        {isAz ? 'Bulud API Hovuzu' : 'Cloud API Gateway Pool'}
      </h2>

      <Card className="space-y-4">
        {/* Header & Status Pill */}
        <div className="flex items-start justify-between gap-3">
          <div className="flex items-center gap-2.5 min-w-0">
            <div
              className={`w-9 h-9 rounded-xl flex items-center justify-center shrink-0 transition-colors duration-200 ${
                config?.is_operational
                  ? 'bg-emerald-500/12 text-emerald-600 dark:text-emerald-400'
                  : 'bg-[var(--bg-subtle)] text-[var(--text-secondary)]'
              }`}
            >
              {config?.is_operational ? <Cloud size={18} strokeWidth={1.8} /> : <CloudOff size={18} strokeWidth={1.8} />}
            </div>
            <div className="min-w-0">
              <div className="text-sm font-semibold text-[var(--text-primary)]">
                {isAz ? 'Bulud API Bağlantısı' : 'Cloud API Gateway'}
              </div>
              <div className="text-xs text-[var(--text-muted)]">
                {isAz
                  ? 'Çoxlu açar dəstəyi — limit dolduqda açar avtomatik deaktiv olur və növbəti açara keçir'
                  : 'Multi-key rotation — keys auto-deactivate on quota limit and seamlessly switch'}
              </div>
            </div>
          </div>

          <span className={`shrink-0 text-xs font-medium px-2.5 py-1 rounded-lg border transition-colors ${statusBadge.cls}`}>
            {statusBadge.label}
          </span>
        </div>

        {/* Aggregate Quota Bar */}
        {config && (
          <div className="space-y-1.5 rounded-xl bg-[var(--bg-subtle)]/65 px-3.5 py-2.5 border border-[var(--border-subtle)]">
            <div className="flex items-center justify-between text-xs">
              <span className="text-[var(--text-muted)]">
                {isAz ? 'Ümumi aylıq hovuz balansı' : 'Combined monthly budget'} ({config.usage_month})
              </span>
              <span className="font-mono font-medium text-[var(--text-primary)]">
                {config.monthly_used.toLocaleString()} / {config.monthly_limit.toLocaleString()}
              </span>
            </div>
            <div className="h-1.5 w-full rounded-full bg-[var(--border-subtle)] overflow-hidden">
              <div
                className={`h-full rounded-full transition-[width] duration-500 ease-out ${
                  usagePct >= 92 ? 'bg-red-500' : usagePct >= 75 ? 'bg-amber-500' : 'bg-[#0C7FF2]'
                }`}
                style={{ width: `${Math.max(config.monthly_used > 0 ? 3 : 0, usagePct)}%` }}
              />
            </div>
            {exhaustedCount > 0 && (
              <div className="text-[11px] text-amber-600 dark:text-amber-400">
                {isAz
                  ? `${exhaustedCount} açar limiti dolduğu üçün avtomatik deaktiv edilib.`
                  : `${exhaustedCount} key(s) auto-deactivated due to monthly quota limit.`}
              </div>
            )}
          </div>
        )}

        {/* Multi-Key Pool List */}
        <div className="space-y-2.5">
          <div className="flex items-center justify-between gap-2">
            <div className="flex items-center gap-1.5 text-xs font-medium text-[var(--text-secondary)]">
              <Lock size={12} className="text-emerald-600 dark:text-emerald-400" />
              <span>
                {isAz ? `API Açarları (${keys.length}/10)` : `API Keys Pool (${keys.length}/10)`}
              </span>
            </div>
            {keys.length < 10 && (
              <Button
                variant="secondary"
                size="sm"
                onClick={() => setAddOpen((v) => !v)}
              >
                <Plus size={13} className="mr-1" />
                {isAz ? 'Açar əlavə et' : 'Add Key'}
              </Button>
            )}
          </div>

          {keys.length > 0 && (
            <div className="space-y-2">
              {keys.map((slot) => {
                const badge = keyStatusMeta(slot);
                const slotPct =
                  slot.monthly_limit > 0
                    ? Math.min(100, Math.round((slot.monthly_used / slot.monthly_limit) * 100))
                    : 0;
                const isTestingThis = testingKeyId === slot.id;
                return (
                  <div
                    key={slot.id}
                    className="rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-subtle)]/40 px-3 py-2.5 space-y-2"
                  >
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <div className="min-w-0">
                        <div className="flex items-center gap-2">
                          <span className="text-xs font-semibold text-[var(--text-primary)] truncate">
                            {slot.label}
                          </span>
                          <span className="text-[11px] font-mono text-[var(--text-muted)]">
                            {slot.key_masked}
                          </span>
                          <span className="text-[10px] uppercase font-medium px-1.5 py-0.5 rounded bg-[var(--bg-surface)] border border-[var(--border-subtle)] text-[var(--text-secondary)]">
                            {slot.plan}
                          </span>
                        </div>
                        {slot.last_error && (
                          <div className="text-[11px] text-amber-600 dark:text-amber-400 truncate mt-0.5">
                            {slot.last_error}
                          </div>
                        )}
                      </div>
                      <span className={`text-[11px] font-medium px-2 py-0.5 rounded-md border ${badge.cls}`}>
                        {badge.label}
                      </span>
                    </div>

                    <div className="flex items-center gap-3">
                      <div className="flex-1 h-1 rounded-full bg-[var(--border-subtle)] overflow-hidden">
                        <div
                          className={`h-full rounded-full ${
                            slot.status === 'quota_exceeded' || slotPct >= 95
                              ? 'bg-amber-500'
                              : slot.status === 'invalid_key'
                                ? 'bg-red-500'
                                : 'bg-[#0C7FF2]'
                          }`}
                          style={{ width: `${Math.max(slot.monthly_used > 0 ? 4 : 0, slotPct)}%` }}
                        />
                      </div>
                      <span className="text-[11px] font-mono text-[var(--text-muted)] shrink-0">
                        {slot.monthly_used.toLocaleString()} / {slot.monthly_limit.toLocaleString()}
                      </span>
                    </div>

                    <div className="flex flex-wrap items-center justify-end gap-1.5">
                      <button
                        type="button"
                        disabled={saving || testingKeyId !== null}
                        onClick={() => handleTest(slot.id)}
                        className="inline-flex items-center gap-1 px-2 py-1 rounded-lg text-[11px] font-medium border border-[var(--border-subtle)] bg-[var(--bg-surface)] text-[var(--text-secondary)] hover:text-[var(--text-primary)] transition-colors"
                      >
                        <Zap size={11} />
                        {isTestingThis ? (isAz ? 'Yoxlanır…' : 'Testing…') : isAz ? 'Yoxla' : 'Test'}
                      </button>
                      <button
                        type="button"
                        disabled={saving}
                        onClick={() =>
                          applyUpdate(
                            { toggle_pause_key_id: slot.id },
                            slot.status === 'paused'
                              ? isAz ? 'Açar aktivləşdirildi' : 'Key resumed'
                              : isAz ? 'Açar dayandırıldı' : 'Key paused'
                          )
                        }
                        className="inline-flex items-center gap-1 px-2 py-1 rounded-lg text-[11px] font-medium border border-[var(--border-subtle)] bg-[var(--bg-surface)] text-[var(--text-secondary)] hover:text-[var(--text-primary)] transition-colors"
                      >
                        {slot.status === 'paused' ? <Play size={11} /> : <Pause size={11} />}
                        {slot.status === 'paused'
                          ? isAz ? 'Aktiv et' : 'Resume'
                          : isAz ? 'Dayandır' : 'Pause'}
                      </button>
                      <button
                        type="button"
                        disabled={saving}
                        onClick={() =>
                          applyUpdate(
                            { reset_key_id: slot.id },
                            isAz ? 'Açar sayğacı sıfırlandı' : 'Key counter reset'
                          )
                        }
                        className="inline-flex items-center gap-1 px-2 py-1 rounded-lg text-[11px] font-medium border border-[var(--border-subtle)] bg-[var(--bg-surface)] text-[var(--text-secondary)] hover:text-[var(--text-primary)] transition-colors"
                      >
                        <RotateCcw size={11} />
                        {isAz ? 'Sıfırla' : 'Reset'}
                      </button>
                      <button
                        type="button"
                        disabled={saving}
                        onClick={() =>
                          applyUpdate(
                            { remove_key_id: slot.id },
                            isAz ? 'Açar silindi' : 'Key removed'
                          )
                        }
                        title={isAz ? 'Sil' : 'Remove'}
                        className="p-1.5 rounded-lg border border-[var(--border-subtle)] text-red-500 hover:bg-red-500/10 transition-colors"
                      >
                        <Trash2 size={12} />
                      </button>
                    </div>
                  </div>
                );
              })}
            </div>
          )}

          {/* Expandable Add Key Form */}
          {addOpen && (
            <div className="rounded-xl border border-[#0C7FF2]/30 bg-[var(--bg-subtle)]/50 p-3 space-y-2.5">
              <div className="grid grid-cols-1 sm:grid-cols-2 gap-2">
                <input
                  type="text"
                  value={labelInput}
                  onChange={(e) => setLabelInput(e.target.value)}
                  placeholder={isAz ? 'Etiket (məs. Açar #2)' : 'Label (e.g. Key #2)'}
                  className="rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-surface)] px-3 py-2 text-xs text-[var(--text-primary)] placeholder:text-[var(--text-muted)] focus:outline-none focus:border-[#0C7FF2]"
                />
                <div className="grid grid-cols-4 gap-1">
                  {PLANS.map((p) => (
                    <button
                      key={p.id}
                      type="button"
                      onClick={() => setPlanInput(p.id)}
                      className={`rounded-lg border text-[11px] font-medium py-1.5 transition-colors ${
                        planInput === p.id
                          ? 'border-[#0C7FF2] bg-[var(--accent-soft)] text-[#0C7FF2] dark:text-[#58A6FF]'
                          : 'border-[var(--border-subtle)] bg-[var(--bg-surface)] text-[var(--text-secondary)]'
                      }`}
                    >
                      {p.short}
                    </button>
                  ))}
                </div>
              </div>

              <div className="flex flex-col sm:flex-row gap-2">
                <div className="relative flex-1">
                  <input
                    type={showKey ? 'text' : 'password'}
                    value={keyInput}
                    onChange={(e) => setKeyInput(e.target.value)}
                    placeholder={isAz ? 'API açarını yapışdırın…' : 'Paste your API key…'}
                    autoComplete="off"
                    spellCheck={false}
                    className="w-full rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-surface)] px-3 py-2 pr-9 text-xs font-mono text-[var(--text-primary)] placeholder:text-[var(--text-muted)] focus:outline-none focus:border-[#0C7FF2]"
                  />
                  <button
                    type="button"
                    onClick={() => setShowKey((v) => !v)}
                    aria-label="Toggle API key visibility"
                    className="absolute right-2.5 top-1/2 -translate-y-1/2 text-[var(--text-muted)] hover:text-[var(--text-primary)] p-1"
                  >
                    {showKey ? <EyeOff size={14} /> : <Eye size={14} />}
                  </button>
                </div>
                <Button
                  variant="primary"
                  size="sm"
                  onClick={handleAddKey}
                  disabled={saving || !keyInput.trim()}
                >
                  {isAz ? 'Hovuza əlavə et' : 'Add to Pool'}
                </Button>
              </div>
            </div>
          )}

          {testResult && (
            <div
              className={`flex items-center justify-between gap-2 rounded-xl px-3 py-2 text-xs border transition-colors ${
                testResult.ok
                  ? 'bg-emerald-500/10 text-emerald-700 dark:text-emerald-300 border-emerald-500/25'
                  : 'bg-red-500/10 text-red-700 dark:text-red-300 border-red-500/25'
              }`}
            >
              <div className="flex items-center gap-2 min-w-0">
                {testResult.ok ? <CheckCircle2 size={14} className="shrink-0" /> : <AlertCircle size={14} className="shrink-0" />}
                <span className="truncate">{testResult.message}</span>
              </div>
              {testResult.latency_ms > 0 && (
                <span className="font-mono text-[11px] shrink-0 opacity-85">{testResult.latency_ms} ms</span>
              )}
            </div>
          )}

          {notice && (
            <div
              className={`text-xs px-3 py-1.5 rounded-lg ${
                notice.kind === 'ok'
                  ? 'bg-emerald-500/10 text-emerald-700 dark:text-emerald-300'
                  : 'bg-red-500/10 text-red-700 dark:text-red-300'
              }`}
            >
              {notice.text}
            </div>
          )}
        </div>

        {/* 3-Pill Routing Mode Switch */}
        <div className="space-y-2 pt-2 border-t border-[var(--border-subtle)]">
          <div className="text-xs font-medium text-[var(--text-secondary)]">
            {isAz ? 'İşləmə Rejimi' : 'Routing Mode'}
          </div>
          <div className="grid grid-cols-3 gap-1.5 p-1 rounded-xl bg-[var(--bg-subtle)]">
            {(
              [
                ['off', isAz ? 'Bağlı' : 'Off'],
                ['fallback', isAz ? 'Ehtiyat' : 'Fallback'],
                ['priority', isAz ? 'Öncəlikli' : 'Priority'],
              ] as [RelayGatewayMode, string][]
            ).map(([mode, label]) => {
              const active = currentMode === mode;
              return (
                <button
                  key={mode}
                  type="button"
                  disabled={saving}
                  onClick={() => applyUpdate({ mode })}
                  className={`py-1.5 px-2.5 rounded-lg text-xs font-medium transition-[background-color,color,box-shadow] duration-150 ${
                    active
                      ? 'bg-[#0C7FF2] text-white shadow-sm'
                      : 'text-[var(--text-secondary)] hover:text-[var(--text-primary)]'
                  }`}
                >
                  {label}
                </button>
              );
            })}
          </div>
          <p className="text-[11px] text-[var(--text-muted)]">{modeDescriptions[currentMode]}</p>
        </div>

        {/* Collapsed-by-default Advanced Controls */}
        <div className="pt-2 border-t border-[var(--border-subtle)]">
          <button
            type="button"
            onClick={() => setAdvancedOpen((v) => !v)}
            className="w-full flex items-center justify-between py-1 text-xs font-medium text-[var(--text-secondary)] hover:text-[var(--text-primary)] transition-colors"
          >
            <span className="inline-flex items-center gap-2">
              <SlidersHorizontal size={14} />
              {isAz ? 'Əlavə Tənzimləmələr' : 'Advanced Controls'}
            </span>
            {advancedOpen ? <ChevronUp size={15} /> : <ChevronDown size={15} />}
          </button>

          {advancedOpen && config && (
            <div className="mt-3 space-y-3.5 pt-2 border-t border-[var(--border-subtle)]/70">
              <div className="grid grid-cols-1 sm:grid-cols-2 gap-2">
                {(
                  [
                    ['stories', isAz ? 'Hekayələr və Highlight' : 'Stories & Highlights'],
                    ['comments', isAz ? 'Rəylər və İzləyicilər' : 'Comments & Trackers'],
                    ['profiles', isAz ? 'Profillər və Metadata' : 'Profiles & Metadata'],
                    ['posts', isAz ? 'Postlar və Reels' : 'Posts & Reels'],
                    ['audience', isAz ? 'İzləyicilər / İzlənilənlər' : 'Followers & Following'],
                  ] as [keyof RelayGatewayFeatures, string][]
                ).map(([featKey, label]) => (
                  <label
                    key={featKey}
                    className="flex items-center justify-between gap-2 px-3 py-2 rounded-xl bg-[var(--bg-subtle)]/55 border border-[var(--border-subtle)] cursor-pointer"
                  >
                    <span className="text-xs text-[var(--text-primary)]">{label}</span>
                    <input
                      type="checkbox"
                      checked={Boolean(config.features[featKey] ?? true)}
                      onChange={() => toggleFeature(featKey)}
                      className="accent-[#0C7FF2] h-4 w-4 rounded"
                    />
                  </label>
                ))}
              </div>

              <div className="space-y-1.5">
                <label className="text-xs font-medium text-[var(--text-secondary)]">
                  {isAz ? 'API Ünvanı (HTTPS)' : 'Gateway Endpoint (HTTPS)'}
                </label>
                <div className="flex flex-col sm:flex-row gap-2">
                  <input
                    type="url"
                    value={endpointDraft}
                    onChange={(e) => setEndpointDraft(e.target.value)}
                    className="flex-1 rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-surface)] px-3 py-1.5 text-xs font-mono text-[var(--text-primary)] focus:outline-none focus:border-[#0C7FF2]"
                  />
                  <Button
                    variant="secondary"
                    size="sm"
                    disabled={saving}
                    onClick={() =>
                      applyUpdate(
                        { base_url: endpointDraft },
                        isAz ? 'API ünvanı yeniləndi' : 'Endpoint URL updated'
                      )
                    }
                  >
                    {isAz ? 'Tətbiq et' : 'Apply URL'}
                  </Button>
                </div>
              </div>

              <div className="flex justify-end">
                <Button
                  variant="secondary"
                  size="sm"
                  disabled={saving}
                  onClick={() =>
                    applyUpdate(
                      { reset_usage: true },
                      isAz ? 'Bütün sayğaclar sıfırlandı' : 'All monthly counters reset'
                    )
                  }
                >
                  <RefreshCw size={13} className="mr-1.5" />
                  {isAz ? 'Bütün Sayğacları Sıfırla' : 'Reset All Counters'}
                </Button>
              </div>
            </div>
          )}
        </div>
      </Card>
    </section>
  );
};
