import React, { useEffect, useState } from 'react';
import { api } from '../../api/client';
import {
  RelayGatewayConfig,
  RelayGatewayFeatures,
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
  const [keyInput, setKeyInput] = useState('');
  const [showKey, setShowKey] = useState(false);
  const [endpointDraft, setEndpointDraft] = useState('');
  const [advancedOpen, setAdvancedOpen] = useState(false);

  const [saving, setSaving] = useState(false);
  const [testing, setTesting] = useState(false);
  const [testResult, setTestResult] = useState<RelayGatewayTestResult | null>(null);
  const [notice, setNotice] = useState<{ kind: 'ok' | 'err'; text: string } | null>(null);

  const loadConfig = async () => {
    try {
      const gw = await api.getGatewayStatus();
      setConfig(gw);
      setEndpointDraft(gw.base_url);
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

  const applyUpdate = async (payload: Parameters<typeof api.updateGatewayConfig>[0], okMessage?: string) => {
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

  const handleSaveKey = async () => {
    const trimmed = keyInput.trim();
    if (!trimmed) return;
    await applyUpdate(
      { api_key: trimmed },
      isAz ? 'API açarı saxlandı' : 'API key saved securely'
    );
    setKeyInput('');
    setShowKey(false);
    setTestResult(null);
  };

  const handleClearKey = async () => {
    await applyUpdate(
      { clear_api_key: true },
      isAz ? 'API açarı silindi' : 'API key removed'
    );
    setKeyInput('');
    setTestResult(null);
  };

  const handleTest = async () => {
    setTesting(true);
    setTestResult(null);
    try {
      const { result, gateway } = await api.testGateway();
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
      setTesting(false);
    }
  };

  const toggleFeature = (key: keyof RelayGatewayFeatures) => {
    if (!config) return;
    applyUpdate({ features: { [key]: !config.features[key] } });
  };

  const usagePct = config && config.monthly_limit > 0
    ? Math.min(100, Math.round((config.monthly_used / config.monthly_limit) * 100))
    : 0;

  const statusBadge = (() => {
    if (!config || !config.has_key) {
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
    if (config.monthly_used >= config.monthly_limit || config.last_status === 'rate_limited') {
      return {
        label: isAz ? 'Limit dolub' : 'Quota limit',
        cls: 'bg-amber-500/12 text-amber-700 dark:text-amber-400 border-amber-500/25',
      };
    }
    if (config.last_status === 'auth_error') {
      return {
        label: isAz ? 'Açar yanlışdır' : 'Key invalid',
        cls: 'bg-red-500/12 text-red-700 dark:text-red-400 border-red-500/25',
      };
    }
    return {
      label: isAz ? 'Aktiv' : 'Active',
      cls: 'bg-emerald-500/12 text-emerald-700 dark:text-emerald-400 border-emerald-500/25',
    };
  })();

  const modeDescriptions: Record<RelayGatewayMode, string> = isAz
    ? {
        off: 'Yalnız birbaşa sorğular işləyir. Bulud API çağırılmır.',
        fallback: 'Əvvəlcə pulsuz birbaşa sorğular yoxlanır; yalnız bloklandıqda və ya cavab alınmadıqda Bulud API işə düşür.',
        priority: 'Açıq profillər, hekayələr və rəylər üçün əvvəlcə Bulud API istifadə olunur.',
      }
    : {
        off: 'Direct requests only. Cloud API Gateway will not be called.',
        fallback: 'Tries free direct requests first; calls Cloud API only when blocked or unavailable.',
        priority: 'Uses Cloud API Gateway first for public profiles, stories, and comments.',
      };

  const currentMode: RelayGatewayMode = config?.mode || 'fallback';

  return (
    <section className="space-y-2.5">
      <h2 className="text-xs font-medium text-[var(--text-muted)] px-1">
        {isAz ? 'Bulud API Bağlantısı' : 'Cloud API Gateway'}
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
                  ? 'Sessiya olmadan hekayə, highlight və rəy bildirişlərini işlədir'
                  : 'Powers sessionless stories, highlights, comments & alerts'}
              </div>
            </div>
          </div>

          <span className={`shrink-0 text-xs font-medium px-2.5 py-1 rounded-lg border transition-colors ${statusBadge.cls}`}>
            {statusBadge.label}
          </span>
        </div>

        {/* Smooth Quota Bar */}
        {config && (
          <div className="space-y-1.5 rounded-xl bg-[var(--bg-subtle)]/65 px-3.5 py-2.5 border border-[var(--border-subtle)]">
            <div className="flex items-center justify-between text-xs">
              <span className="text-[var(--text-muted)]">
                {isAz ? 'Aylıq sorğu balansı' : 'Monthly budget'} ({config.usage_month})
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
          </div>
        )}

        {/* API Key Input */}
        <div className="space-y-2">
          <div className="flex items-center justify-between">
            <label className="text-xs font-medium text-[var(--text-secondary)]">
              {isAz ? 'API Giriş Açarı' : 'API Access Key'}
            </label>
            <span className="inline-flex items-center gap-1 text-[11px] text-emerald-600 dark:text-emerald-400">
              <Lock size={11} />
              {config?.has_key ? config.key_masked : isAz ? 'Maskalanır' : 'Protected'}
            </span>
          </div>

          <div className="flex flex-col sm:flex-row gap-2">
            <div className="relative flex-1">
              <input
                type={showKey ? 'text' : 'password'}
                value={keyInput}
                onChange={(e) => setKeyInput(e.target.value)}
                placeholder={
                  config?.has_key
                    ? config.key_masked
                    : isAz
                      ? 'API açarını yapışdırın…'
                      : 'Paste your API key…'
                }
                autoComplete="off"
                spellCheck={false}
                className="w-full rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-surface)] px-3 py-2 pr-9 text-xs font-mono text-[var(--text-primary)] placeholder:text-[var(--text-muted)] focus:outline-none focus:border-[#0C7FF2] transition-colors"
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

            <div className="flex items-center gap-2 shrink-0">
              <Button
                variant="primary"
                size="sm"
                onClick={handleSaveKey}
                disabled={saving || !keyInput.trim()}
              >
                {isAz ? 'Saxla' : 'Save Key'}
              </Button>
              <Button
                variant="secondary"
                size="sm"
                onClick={handleTest}
                disabled={testing || !config?.has_key}
              >
                <Zap size={13} className="mr-1" />
                {testing ? (isAz ? 'Yoxlanılır…' : 'Testing…') : isAz ? 'Yoxla' : 'Test'}
              </Button>
              {config?.has_key && (
                <button
                  type="button"
                  onClick={handleClearKey}
                  disabled={saving}
                  title={isAz ? 'Açarı sil' : 'Remove key'}
                  className="p-2 rounded-lg border border-[var(--border-subtle)] text-red-500 hover:bg-red-500/10 transition-colors"
                >
                  <Trash2 size={14} />
                </button>
              )}
            </div>
          </div>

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
        <div className="space-y-2 pt-1 border-t border-[var(--border-subtle)]">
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

        {/* Plan Selector */}
        <div className="space-y-2">
          <div className="text-xs font-medium text-[var(--text-secondary)]">
            {isAz ? 'Plan və Sürət Limiti' : 'Quota & Pacing Plan'}
          </div>
          <div className="grid grid-cols-2 sm:grid-cols-4 gap-2">
            {PLANS.map((p) => {
              const active = (config?.plan || 'free') === p.id;
              return (
                <button
                  key={p.id}
                  type="button"
                  disabled={saving}
                  onClick={() => applyUpdate({ plan: p.id })}
                  className={`px-3 py-1.5 rounded-xl border text-xs font-medium transition-[border-color,background-color,color] duration-150 ${
                    active
                      ? 'border-[#0C7FF2] bg-[var(--accent-soft)] text-[#0C7FF2] dark:text-[#58A6FF]'
                      : 'border-[var(--border-subtle)] bg-[var(--bg-subtle)]/50 text-[var(--text-secondary)] hover:border-[var(--border-strong)]'
                  }`}
                >
                  {p.label}
                </button>
              );
            })}
          </div>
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
                    ['profiles', isAz ? 'Profillər, Postlar, Reels' : 'Profiles, Posts & Reels'],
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
                      checked={Boolean(config.features[featKey])}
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
                      isAz ? 'Aylıq sayğac sıfırlandı' : 'Monthly counter reset'
                    )
                  }
                >
                  <RefreshCw size={13} className="mr-1.5" />
                  {isAz ? 'Aylıq Sayğacı Sıfırla' : 'Reset Monthly Counter'}
                </Button>
              </div>
            </div>
          )}
        </div>
      </Card>
    </section>
  );
};
