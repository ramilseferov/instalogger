import React, { useEffect, useState } from 'react';
import { api } from '../../api/client';
import {
  RelayGatewayConfig,
  RelayGatewayFeatures,
  RelayGatewayKeySlot,
  RelayGatewayMode,
  RelayGatewayPlan,
  RelayGatewayProviderId,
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
  Pencil,
  Check,
  X,
} from 'lucide-react';

const LIMIT_PRESETS: { value: number; label: string }[] = [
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

const PROVIDER_DEFAULT_LIMITS: Record<string, number> = {
  apish: 1_000,
  extracto: 2_500,
  hasdata: 1_000,
  apify: 500,
  scraperapi: 1_000,
  custom: 1_000,
};

function resolvePlanForLimit(provider: string, limit: number): RelayGatewayPlan {
  if (limit === (PROVIDER_DEFAULT_LIMITS[provider] ?? 1_000)) return 'free';
  if (limit === 50_000) return 'pro';
  if (limit === 250_000) return 'ultra';
  if (limit === 1_000_000) return 'mega';
  return 'custom';
}

function formatCompactLimit(limit: number): string {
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

const PROVIDERS: { id: RelayGatewayProviderId; label: string; hint: string; zeroCredit: boolean }[] = [
  { id: 'apish', label: 'API.SH', hint: '1K free · Profiles/Posts/Highlights', zeroCredit: true },
  { id: 'extracto', label: 'Extracto', hint: '2.5K free · Active 24h Stories', zeroCredit: true },
  { id: 'hasdata', label: 'HasData', hint: '1K free · Comments + GIFs', zeroCredit: false },
  { id: 'apify', label: 'Apify', hint: '$5 free · Tagged/Posts/Profiles', zeroCredit: true },
  { id: 'scraperapi', label: 'ScraperAPI', hint: 'All 11 endpoints + Audience', zeroCredit: false },
  { id: 'custom', label: 'Custom', hint: 'Custom HTTPS Relay', zeroCredit: false },
];

const PROVIDER_LABELS: Record<string, string> = {
  apish: 'API.SH',
  extracto: 'Extracto',
  hasdata: 'HasData',
  apify: 'Apify',
  scraperapi: 'ScraperAPI',
  custom: 'Custom',
};

const ZERO_CREDIT_PROVIDERS = new Set(['apish', 'extracto', 'apify']);

function detectProviderFromKey(rawKey: string): RelayGatewayProviderId | null {
  const k = rawKey.trim();
  if (k.startsWith('ash_live_') || k.startsWith('ash_')) return 'apish';
  if (k.startsWith('ext_')) return 'extracto';
  if (k.startsWith('apify_api_')) return 'apify';
  return null;
}

function formatCredits(value: number, unit?: string): string {
  if (unit === 'usd_cents') {
    return `$${(value / 100).toFixed(2)}`;
  }
  return value.toLocaleString();
}

interface GatewayCopy {
  sectionTitle: string;
  headerTitle: string;
  headerSub: string;
  notConfigured: string;
  off: string;
  allExhausted: string;
  activeRatio: (a: number, t: number) => string;
  combinedBudget: string;
  exhaustedBanner: (n: number) => string;
  poolTitle: (n: number, max: number) => string;
  syncBalances: string;
  syncing: string;
  syncOk: (n: number) => string;
  syncFail: string;
  addKey: string;
  providerLabel: string;
  labelPlaceholder: string;
  keyPlaceholder: string;
  customUrlPlaceholder: string;
  priorityPlaceholder: string;
  addConfirm: string;
  keyAdded: string;
  keyRemoved: string;
  keyPaused: string;
  keyResumed: string;
  keyReset: string;
  keyUpdated: string;
  updateFailed: string;
  testFailed: string;
  testing: string;
  test: string;
  edit: string;
  save: string;
  cancel: string;
  monthlyLimitLabel: string;
  monthlyLimitPlaceholder: string;
  pause: string;
  resume: string;
  reset: string;
  remove: string;
  leftShort: string;
  coverageTitle: string;
  caps: Record<string, string>;
  statusActive: string;
  statusQuota: string;
  statusInvalid: string;
  statusPaused: string;
  routingMode: string;
  modeLabels: Record<RelayGatewayMode, string>;
  modeDesc: Record<RelayGatewayMode, string>;
  advanced: string;
  features: Record<keyof RelayGatewayFeatures, string>;
  endpointTitle: string;
  applyUrl: string;
  urlSaved: string;
  resetAll: string;
  resetAllOk: string;
}

const GATEWAY_COPY: Record<'az' | 'en' | 'tr' | 'ru', GatewayCopy> = {
  az: {
    sectionTitle: 'Çox-Provayderli Bulud API Hovuzu',
    headerTitle: 'Bulud API Bağlantısı',
    headerSub: 'API.SH, Extracto, HasData, Apify və ScraperAPI — avtomatik yönləndirmə və keçid',
    notConfigured: 'Qurulmayıb',
    off: 'Deaktiv',
    allExhausted: 'Bütün açarlar dolub',
    activeRatio: (a, t) => `${a}/${t} Aktiv`,
    combinedBudget: 'Ümumi aylıq hovuz balansı',
    exhaustedBanner: (n) => `${n} açar limiti dolduğu üçün avtomatik deaktiv edilib.`,
    poolTitle: (n, max) => `API Açarları (${n}/${max})`,
    syncBalances: 'Balansları sinxron et (0 cr)',
    syncing: 'Sinxron…',
    syncOk: (n) => `${n} açarın canlı balansı yeniləndi (0 kredit)`,
    syncFail: 'Balans sinxronizasiyası alınmadı',
    addKey: 'Açar əlavə et',
    providerLabel: 'API Provayderi',
    labelPlaceholder: 'Etiket (məs. API.SH #1)',
    keyPlaceholder: 'API açarını yapışdırın (avtomatik tanınır)…',
    customUrlPlaceholder: 'https://custom-relay.example.com/v1',
    priorityPlaceholder: 'Prioritet (0–100)',
    addConfirm: 'Hovuza əlavə et',
    keyAdded: 'Yeni API açarı hovuza əlavə edildi',
    keyRemoved: 'Açar silindi',
    keyPaused: 'Açar dayandırıldı',
    keyResumed: 'Açar aktivləşdirildi',
    keyReset: 'Açar sayğacı sıfırlandı',
    keyUpdated: 'Açar parametrləri yeniləndi',
    updateFailed: 'Yeniləmə alınmadı',
    testFailed: 'Bağlantı testi alınmadı',
    testing: 'Yoxlanır…',
    test: 'Yoxla',
    edit: 'Düzəliş',
    save: 'Saxla',
    cancel: 'Ləğv et',
    monthlyLimitLabel: 'Aylıq limit (istənilən rəqəm)',
    monthlyLimitPlaceholder: 'Aylıq limit (məs. 5000, 15000)',
    pause: 'Dayandır',
    resume: 'Aktiv et',
    reset: 'Sıfırla',
    remove: 'Sil',
    leftShort: 'qalıq',
    coverageTitle: 'Funksional Əhatə',
    caps: {
      profiles: 'Profillər',
      posts: 'Postlar',
      reels: 'Reels',
      stories: 'Hekayələr',
      highlights: 'Highlights',
      comments: 'Rəylər',
      tagged_posts: 'İşarələnən',
      audience: 'Auditoriya',
    },
    statusActive: 'Aktiv',
    statusQuota: 'Limit doldu · Deaktiv',
    statusInvalid: 'Yanlış açar · Deaktiv',
    statusPaused: 'Dayandırılıb',
    routingMode: 'İşləmə Rejimi',
    modeLabels: { off: 'Bağlı', fallback: 'Ehtiyat', priority: 'Öncəlikli' },
    modeDesc: {
      off: 'Yalnız birbaşa sorğular işləyir. Bulud API çağırılmır.',
      fallback: 'Sessiyasız hekayə, highlight və rəylərdə avtomatik qoşulur; bir açar dolduqda digərinə keçir.',
      priority: 'Hər əməliyyatı ən uyğun provayder üzərindən Bulud API hovuzu ilə icra edir.',
    },
    advanced: 'Əlavə Tənzimləmələr',
    features: {
      stories: 'Hekayələr və Highlight',
      comments: 'Rəylər və İzləyicilər',
      profiles: 'Profillər və Metadata',
      posts: 'Postlar və Reels',
      audience: 'İzləyicilər / İzlənilənlər',
    },
    endpointTitle: 'Standart Relay Ünvanı (HTTPS)',
    applyUrl: 'Tətbiq et',
    urlSaved: 'API ünvanı yeniləndi',
    resetAll: 'Bütün Sayğacları Sıfırla',
    resetAllOk: 'Bütün sayğaclar sıfırlandı',
  },
  en: {
    sectionTitle: 'Multi-Provider Cloud API Pool',
    headerTitle: 'Cloud API Gateway',
    headerSub: 'API.SH, Extracto, HasData, Apify & ScraperAPI — smart routing and failover',
    notConfigured: 'Not configured',
    off: 'Off',
    allExhausted: 'All keys exhausted',
    activeRatio: (a, t) => `${a}/${t} Active`,
    combinedBudget: 'Combined monthly budget',
    exhaustedBanner: (n) => `${n} key(s) auto-deactivated due to monthly quota limit.`,
    poolTitle: (n, max) => `API Keys Pool (${n}/${max})`,
    syncBalances: 'Sync Balances (0 cr)',
    syncing: 'Syncing…',
    syncOk: (n) => `Synced live balance for ${n} key(s) (0 credits)`,
    syncFail: 'Could not sync provider balances',
    addKey: 'Add Key',
    providerLabel: 'API Provider',
    labelPlaceholder: 'Label (e.g. API.SH #1)',
    keyPlaceholder: 'Paste your API key (auto-detects provider)…',
    customUrlPlaceholder: 'https://custom-relay.example.com/v1',
    priorityPlaceholder: 'Priority (0–100)',
    addConfirm: 'Add to Pool',
    keyAdded: 'API key added to pool',
    keyRemoved: 'Key removed',
    keyPaused: 'Key paused',
    keyResumed: 'Key resumed',
    keyReset: 'Key counter reset',
    keyUpdated: 'Key settings updated',
    updateFailed: 'Update failed',
    testFailed: 'Connection test failed',
    testing: 'Testing…',
    test: 'Test',
    edit: 'Edit',
    save: 'Save',
    cancel: 'Cancel',
    monthlyLimitLabel: 'Monthly limit (any number)',
    monthlyLimitPlaceholder: 'Monthly limit (e.g. 5000, 15000)',
    pause: 'Pause',
    resume: 'Resume',
    reset: 'Reset',
    remove: 'Remove',
    leftShort: 'left',
    coverageTitle: 'Capability Coverage',
    caps: {
      profiles: 'Profiles',
      posts: 'Posts',
      reels: 'Reels',
      stories: 'Stories',
      highlights: 'Highlights',
      comments: 'Comments',
      tagged_posts: 'Tagged',
      audience: 'Audience',
    },
    statusActive: 'Active',
    statusQuota: 'Quota full · Deactivated',
    statusInvalid: 'Invalid · Deactivated',
    statusPaused: 'Paused',
    routingMode: 'Routing Mode',
    modeLabels: { off: 'Off', fallback: 'Fallback', priority: 'Priority' },
    modeDesc: {
      off: 'Direct requests only. Cloud API Gateway will not be called.',
      fallback: 'Auto-handles sessionless stories, highlights & comments; seamlessly rotates keys and providers.',
      priority: 'Routes each operation through the best-matched active provider in your key pool.',
    },
    advanced: 'Advanced Controls',
    features: {
      stories: 'Stories & Highlights',
      comments: 'Comments & Trackers',
      profiles: 'Profiles & Metadata',
      posts: 'Posts & Reels',
      audience: 'Followers & Following',
    },
    endpointTitle: 'Default Relay Endpoint (HTTPS)',
    applyUrl: 'Apply URL',
    urlSaved: 'Endpoint URL updated',
    resetAll: 'Reset All Counters',
    resetAllOk: 'All monthly counters reset',
  },
  tr: {
    sectionTitle: 'Çok Sağlayıcılı Bulut API Havuzu',
    headerTitle: 'Bulut API Ağ Geçidi',
    headerSub: 'API.SH, Extracto, HasData, Apify ve ScraperAPI — akıllı yönlendirme ve yedekleme',
    notConfigured: 'Yapılandırılmadı',
    off: 'Kapalı',
    allExhausted: 'Tüm anahtarlar doldu',
    activeRatio: (a, t) => `${a}/${t} Aktif`,
    combinedBudget: 'Toplam aylık havuz kotası',
    exhaustedBanner: (n) => `${n} anahtar aylık limit nedeniyle otomatik devre dışı bırakıldı.`,
    poolTitle: (n, max) => `API Anahtarları (${n}/${max})`,
    syncBalances: 'Bakiyeleri Eşitle (0 kr)',
    syncing: 'Eşitleniyor…',
    syncOk: (n) => `${n} anahtarın canlı bakiyesi güncellendi (0 kredi)`,
    syncFail: 'Sağlayıcı bakiyeleri eşitlenemedi',
    addKey: 'Anahtar Ekle',
    providerLabel: 'API Sağlayıcı',
    labelPlaceholder: 'Etiket (örn. API.SH #1)',
    keyPlaceholder: 'API anahtarını yapıştırın (otomatik algılanır)…',
    customUrlPlaceholder: 'https://custom-relay.example.com/v1',
    priorityPlaceholder: 'Öncelik (0–100)',
    addConfirm: 'Havuza Ekle',
    keyAdded: 'API anahtarı havuza eklendi',
    keyRemoved: 'Anahtar silindi',
    keyPaused: 'Anahtar duraklatıldı',
    keyResumed: 'Anahtar etkinleştirildi',
    keyReset: 'Anahtar sayacı sıfırlandı',
    keyUpdated: 'Anahtar ayarları güncellendi',
    updateFailed: 'Güncelleme başarısız',
    testFailed: 'Bağlantı testi başarısız',
    testing: 'Test ediliyor…',
    test: 'Test Et',
    edit: 'Düzenle',
    save: 'Kaydet',
    cancel: 'İptal',
    monthlyLimitLabel: 'Aylık limit (herhangi bir sayı)',
    monthlyLimitPlaceholder: 'Aylık limit (örn. 5000, 15000)',
    pause: 'Duraklat',
    resume: 'Devam Et',
    reset: 'Sıfırla',
    remove: 'Sil',
    leftShort: 'kaldı',
    coverageTitle: 'Kapsam Durumu',
    caps: {
      profiles: 'Profiller',
      posts: 'Gönderiler',
      reels: 'Reels',
      stories: 'Hikayeler',
      highlights: 'Öne Çıkanlar',
      comments: 'Yorumlar',
      tagged_posts: 'Etiketlenen',
      audience: 'Kitle',
    },
    statusActive: 'Aktif',
    statusQuota: 'Kota doldu · Devre dışı',
    statusInvalid: 'Geçersiz · Devre dışı',
    statusPaused: 'Duraklatıldı',
    routingMode: 'Çalışma Modu',
    modeLabels: { off: 'Kapalı', fallback: 'Yedek', priority: 'Öncelikli' },
    modeDesc: {
      off: 'Yalnızca doğrudan istekler kullanılır. Bulut API çağrılmaz.',
      fallback: 'Oturumsuz hikaye, öne çıkanlar ve yorumlarda otomatik devreye girer; anahtarlar arası geçiş yapar.',
      priority: 'Her işlemi havuzdaki en uygun sağlayıcı üzerinden öncelikli olarak çalıştırır.',
    },
    advanced: 'Gelişmiş Ayarlar',
    features: {
      stories: 'Hikayeler ve Öne Çıkanlar',
      comments: 'Yorumlar ve Takipçiler',
      profiles: 'Profiller ve Metadata',
      posts: 'Gönderiler ve Reels',
      audience: 'Takipçiler / Takip Edilenler',
    },
    endpointTitle: 'Varsayılan Relay Adresi (HTTPS)',
    applyUrl: 'URL Uygula',
    urlSaved: 'Uç nokta güncellendi',
    resetAll: 'Tüm Sayaçları Sıfırla',
    resetAllOk: 'Tüm aylık sayaçlar sıfırlandı',
  },
  ru: {
    sectionTitle: 'Мультипровайдерный пул Облачного API',
    headerTitle: 'Облачный API Шлюз',
    headerSub: 'API.SH, Extracto, HasData, Apify и ScraperAPI — умная маршрутизация и резерв',
    notConfigured: 'Не настроен',
    off: 'Выкл',
    allExhausted: 'Все ключи исчерпаны',
    activeRatio: (a, t) => `${a}/${t} Актив.`,
    combinedBudget: 'Общий месячный баланс пула',
    exhaustedBanner: (n) => `${n} ключ(ей) автоматически отключены из-за исчерпания квоты.`,
    poolTitle: (n, max) => `Пул API-ключей (${n}/${max})`,
    syncBalances: 'Синхр. балансы (0 кр)',
    syncing: 'Синхр…',
    syncOk: (n) => `Баланс обновлён для ${n} ключ(ей) (0 кредитов)`,
    syncFail: 'Не удалось обновить балансы провайдеров',
    addKey: 'Добавить ключ',
    providerLabel: 'API провайдер',
    labelPlaceholder: 'Метка (напр. API.SH #1)',
    keyPlaceholder: 'Вставьте API-ключ (автоопределение)…',
    customUrlPlaceholder: 'https://custom-relay.example.com/v1',
    priorityPlaceholder: 'Приоритет (0–100)',
    addConfirm: 'Добавить в пул',
    keyAdded: 'API-ключ добавлен в пул',
    keyRemoved: 'Ключ удалён',
    keyPaused: 'Ключ на паузе',
    keyResumed: 'Ключ возобновлён',
    keyReset: 'Счётчик ключа сброшен',
    keyUpdated: 'Параметры ключа обновлены',
    updateFailed: 'Ошибка обновления',
    testFailed: 'Ошибка проверки соединения',
    testing: 'Проверка…',
    test: 'Тест',
    edit: 'Изменить',
    save: 'Сохранить',
    cancel: 'Отмена',
    monthlyLimitLabel: 'Месячный лимит (любое число)',
    monthlyLimitPlaceholder: 'Месячный лимит (напр. 5000, 15000)',
    pause: 'Пауза',
    resume: 'Возобновить',
    reset: 'Сброс',
    remove: 'Удалить',
    leftShort: 'ост.',
    coverageTitle: 'Покрытие функций',
    caps: {
      profiles: 'Профили',
      posts: 'Посты',
      reels: 'Reels',
      stories: 'Истории',
      highlights: 'Актуальное',
      comments: 'Комментарии',
      tagged_posts: 'Отметки',
      audience: 'Аудитория',
    },
    statusActive: 'Активен',
    statusQuota: 'Квота исчерпана · Откл.',
    statusInvalid: 'Неверный ключ · Откл.',
    statusPaused: 'На паузе',
    routingMode: 'Режим маршрутизации',
    modeLabels: { off: 'Выкл', fallback: 'Резерв', priority: 'Приоритет' },
    modeDesc: {
      off: 'Только прямые запросы. Облачный API не используется.',
      fallback: 'Автоматически обрабатывает истории, актуальное и комментарии без сессии с переключением ключей.',
      priority: 'Направляет каждую операцию через наиболее подходящий активный провайдер из пула.',
    },
    advanced: 'Расширенные настройки',
    features: {
      stories: 'Истории и Актуальное',
      comments: 'Комментарии и Трекеры',
      profiles: 'Профили и Метаданные',
      posts: 'Посты и Reels',
      audience: 'Подписчики и Подписки',
    },
    endpointTitle: 'Адрес Relay по умолчанию (HTTPS)',
    applyUrl: 'Применить URL',
    urlSaved: 'URL шлюза обновлён',
    resetAll: 'Сбросить все счётчики',
    resetAllOk: 'Все месячные счётчики сброшены',
  },
};

export const RelayGatewayCard: React.FC = () => {
  const { language } = useI18n();
  const copy = GATEWAY_COPY[(language in GATEWAY_COPY ? language : 'en') as keyof typeof GATEWAY_COPY];

  const [config, setConfig] = useState<RelayGatewayConfig | null>(null);
  const [addOpen, setAddOpen] = useState(false);
  const [providerInput, setProviderInput] = useState<RelayGatewayProviderId>('apish');
  const [labelInput, setLabelInput] = useState('');
  const [keyInput, setKeyInput] = useState('');
  const [customBaseUrlInput, setCustomBaseUrlInput] = useState('');
  const [priorityInput, setPriorityInput] = useState('');
  const [limitInput, setLimitInput] = useState('1000');
  const [limitTouched, setLimitTouched] = useState(false);
  const [showKey, setShowKey] = useState(false);
  const [endpointDraft, setEndpointDraft] = useState('');
  const [advancedOpen, setAdvancedOpen] = useState(false);

  const [editingKeyId, setEditingKeyId] = useState<string | null>(null);
  const [editLabel, setEditLabel] = useState('');
  const [editLimit, setEditLimit] = useState('');
  const [editPriority, setEditPriority] = useState('0');

  const [saving, setSaving] = useState(false);
  const [syncingQuotas, setSyncingQuotas] = useState(false);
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
      flashNotice('err', err?.message || copy.updateFailed);
    } finally {
      setSaving(false);
    }
  };

  const handleProviderSelect = (nextProvider: RelayGatewayProviderId) => {
    setProviderInput(nextProvider);
    if (!limitTouched) {
      setLimitInput(String(PROVIDER_DEFAULT_LIMITS[nextProvider] ?? 1_000));
    }
  };

  const handleAddKey = async () => {
    const trimmed = keyInput.trim();
    if (!trimmed) return;
    const parsedPriority = Number.parseInt(priorityInput.trim(), 10);
    const rawLimit = Number.parseInt(limitInput.replace(/[^0-9]/g, ''), 10);
    const defaultLim = PROVIDER_DEFAULT_LIMITS[providerInput] ?? 1_000;
    const effectiveLimit =
      Number.isFinite(rawLimit) && rawLimit > 0
        ? Math.max(1, Math.min(10_000_000, rawLimit))
        : defaultLim;
    const resolvedPlan = resolvePlanForLimit(providerInput, effectiveLimit);
    await applyUpdate(
      {
        add_key: {
          label: labelInput.trim() || undefined,
          api_key: trimmed,
          plan: resolvedPlan,
          monthly_limit: effectiveLimit,
          provider: providerInput,
          base_url:
            providerInput === 'custom' && customBaseUrlInput.trim()
              ? customBaseUrlInput.trim()
              : undefined,
          priority: Number.isFinite(parsedPriority)
            ? Math.max(0, Math.min(100, parsedPriority))
            : undefined,
        },
      },
      copy.keyAdded
    );
    setKeyInput('');
    setLabelInput('');
    setCustomBaseUrlInput('');
    setPriorityInput('');
    setLimitTouched(false);
    setLimitInput(String(PROVIDER_DEFAULT_LIMITS[providerInput] ?? 1_000));
    setShowKey(false);
    setAddOpen(false);
    setTestResult(null);
  };

  const startEditKey = (slot: RelayGatewayKeySlot) => {
    setEditingKeyId(slot.id);
    setEditLabel(slot.label || '');
    setEditLimit(String(slot.monthly_limit || 1_000));
    setEditPriority(String(slot.priority ?? 0));
  };

  const handleSaveEditKey = async (slot: RelayGatewayKeySlot) => {
    const rawLimit = Number.parseInt(editLimit.replace(/[^0-9]/g, ''), 10);
    const effectiveLimit =
      Number.isFinite(rawLimit) && rawLimit > 0
        ? Math.max(1, Math.min(10_000_000, rawLimit))
        : slot.monthly_limit;
    const parsedPriority = Number.parseInt(editPriority.trim(), 10);
    const clampedPriority = Number.isFinite(parsedPriority)
      ? Math.max(0, Math.min(100, parsedPriority))
      : slot.priority ?? 0;
    const resolvedPlan = resolvePlanForLimit(slot.provider || 'scraperapi', effectiveLimit);
    await applyUpdate(
      {
        update_key_plan: {
          id: slot.id,
          plan: resolvedPlan,
          monthly_limit: effectiveLimit,
          label: editLabel.trim() || slot.label,
          priority: clampedPriority,
        },
      },
      copy.keyUpdated
    );
    setEditingKeyId(null);
  };

  const handleSyncQuotas = async () => {
    if (syncingQuotas) return;
    setSyncingQuotas(true);
    try {
      const res = await api.syncGatewayQuotas();
      if (res.gateway) setConfig(res.gateway);
      if (res.synced > 0) {
        flashNotice('ok', copy.syncOk(res.synced));
      } else {
        flashNotice('err', copy.syncFail);
      }
    } catch (err: any) {
      flashNotice('err', err?.message || copy.syncFail);
    } finally {
      setSyncingQuotas(false);
    }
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
        message: err?.message || copy.testFailed,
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
  const maxKeys = config?.max_keys ?? 20;
  const activeCount = config?.active_key_count ?? keys.filter((k) => k.status === 'active').length;
  const exhaustedCount =
    config?.exhausted_key_count ?? keys.filter((k) => k.status === 'quota_exceeded').length;
  const hasZeroCreditSyncKey = keys.some((k) => ZERO_CREDIT_PROVIDERS.has(k.provider || 'scraperapi'));

  const usagePct =
    config && config.monthly_limit > 0
      ? Math.min(100, Math.round((config.monthly_used / config.monthly_limit) * 100))
      : 0;

  const statusBadge = (() => {
    if (!config || keys.length === 0) {
      return {
        label: copy.notConfigured,
        cls: 'bg-[var(--bg-subtle)] text-[var(--text-muted)] border-[var(--border-subtle)]',
      };
    }
    if (config.mode === 'off') {
      return {
        label: copy.off,
        cls: 'bg-[var(--bg-subtle)] text-[var(--text-muted)] border-[var(--border-subtle)]',
      };
    }
    if (activeCount === 0) {
      return {
        label: copy.allExhausted,
        cls: 'bg-amber-500/12 text-amber-700 dark:text-amber-400 border-amber-500/25',
      };
    }
    return {
      label: copy.activeRatio(activeCount, keys.length),
      cls: 'bg-emerald-500/12 text-emerald-700 dark:text-emerald-400 border-emerald-500/25',
    };
  })();

  const keyStatusMeta = (slot: RelayGatewayKeySlot) => {
    if (slot.status === 'quota_exceeded') {
      return {
        label: copy.statusQuota,
        cls: 'bg-amber-500/12 text-amber-700 dark:text-amber-400 border-amber-500/25',
      };
    }
    if (slot.status === 'invalid_key') {
      return {
        label: copy.statusInvalid,
        cls: 'bg-red-500/12 text-red-700 dark:text-red-400 border-red-500/25',
      };
    }
    if (slot.status === 'paused') {
      return {
        label: copy.statusPaused,
        cls: 'bg-[var(--bg-subtle)] text-[var(--text-muted)] border-[var(--border-subtle)]',
      };
    }
    return {
      label: copy.statusActive,
      cls: 'bg-emerald-500/12 text-emerald-700 dark:text-emerald-400 border-emerald-500/25',
    };
  };

  const currentMode: RelayGatewayMode = config?.mode || 'fallback';
  const coverage = config?.capability_coverage || null;
  const selectedProviderMeta = PROVIDERS.find((p) => p.id === providerInput);

  return (
    <section className="space-y-2.5">
      <h2 className="text-xs font-medium text-[var(--text-muted)] px-1">{copy.sectionTitle}</h2>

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
              {config?.is_operational ? (
                <Cloud size={18} strokeWidth={1.8} />
              ) : (
                <CloudOff size={18} strokeWidth={1.8} />
              )}
            </div>
            <div className="min-w-0">
              <div className="text-sm font-semibold text-[var(--text-primary)]">
                {copy.headerTitle}
              </div>
              <div className="text-xs text-[var(--text-muted)]">{copy.headerSub}</div>
            </div>
          </div>

          <span
            className={`shrink-0 text-xs font-medium px-2.5 py-1 rounded-lg border transition-colors ${statusBadge.cls}`}
          >
            {statusBadge.label}
          </span>
        </div>

        {/* Aggregate Quota Bar */}
        {config && (
          <div className="space-y-1.5 rounded-xl bg-[var(--bg-subtle)]/65 px-3.5 py-2.5 border border-[var(--border-subtle)]">
            <div className="flex items-center justify-between text-xs">
              <span className="text-[var(--text-muted)]">
                {copy.combinedBudget} ({config.usage_month})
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
                {copy.exhaustedBanner(exhaustedCount)}
              </div>
            )}
          </div>
        )}

        {/* Capability Coverage Strip */}
        {coverage && keys.length > 0 && (
          <div className="space-y-1.5">
            <div className="text-[11px] font-medium text-[var(--text-muted)]">
              {copy.coverageTitle}
            </div>
            <div className="flex flex-wrap gap-1.5">
              {Object.keys(copy.caps).map((capKey) => {
                const entry = coverage[capKey];
                const covered = Boolean(entry?.covered);
                const provNames = (entry?.active_providers || [])
                  .map((p) => PROVIDER_LABELS[p] || p)
                  .join(', ');
                return (
                  <span
                    key={capKey}
                    title={provNames || undefined}
                    className={`inline-flex items-center gap-1.5 px-2 py-0.5 rounded-full text-[11px] border ${
                      covered
                        ? 'bg-emerald-500/10 text-emerald-700 dark:text-emerald-400 border-emerald-500/25 font-medium'
                        : 'bg-[var(--bg-subtle)]/60 text-[var(--text-muted)] border-[var(--border-subtle)]'
                    }`}
                  >
                    <span
                      className={`w-1.5 h-1.5 rounded-full ${
                        covered ? 'bg-emerald-500' : 'bg-[var(--text-muted)]/45'
                      }`}
                    />
                    {copy.caps[capKey]}
                    {covered && entry?.active_key_count ? (
                      <span className="opacity-75">({entry.active_key_count})</span>
                    ) : null}
                  </span>
                );
              })}
            </div>
          </div>
        )}

        {/* Multi-Key Pool List */}
        <div className="space-y-2.5">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex items-center gap-1.5 text-xs font-medium text-[var(--text-secondary)]">
              <Lock size={12} className="text-emerald-600 dark:text-emerald-400" />
              <span>{copy.poolTitle(keys.length, maxKeys)}</span>
            </div>
            <div className="flex items-center gap-1.5">
              {hasZeroCreditSyncKey && (
                <Button
                  variant="secondary"
                  size="sm"
                  disabled={syncingQuotas}
                  onClick={handleSyncQuotas}
                >
                  <RefreshCw size={12} className={`mr-1 ${syncingQuotas ? 'animate-spin' : ''}`} />
                  {syncingQuotas ? copy.syncing : copy.syncBalances}
                </Button>
              )}
              {keys.length < maxKeys && (
                <Button variant="secondary" size="sm" onClick={() => setAddOpen((v) => !v)}>
                  <Plus size={13} className="mr-1" />
                  {copy.addKey}
                </Button>
              )}
            </div>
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
                const provId = slot.provider || 'scraperapi';
                const provLabel = PROVIDER_LABELS[provId] || provId;
                return (
                  <div
                    key={slot.id}
                    className="rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-subtle)]/40 px-3 py-2.5 space-y-2"
                  >
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <div className="min-w-0">
                        <div className="flex flex-wrap items-center gap-1.5">
                          <span className="text-[10px] font-semibold px-1.5 py-0.5 rounded bg-[#0C7FF2]/12 text-[#0C7FF2] dark:text-[#58A6FF] border border-[#0C7FF2]/25">
                            {provLabel}
                          </span>
                          <span className="text-xs font-semibold text-[var(--text-primary)] truncate">
                            {slot.label}
                          </span>
                          <span className="text-[11px] font-mono text-[var(--text-muted)]">
                            {slot.key_masked}
                          </span>
                          <span className="text-[10px] font-mono font-medium px-1.5 py-0.5 rounded bg-[var(--bg-surface)] border border-[var(--border-subtle)] text-[var(--text-secondary)]">
                            {formatCompactLimit(slot.monthly_limit)}
                          </span>
                          {slot.priority && slot.priority > 0 ? (
                            <span className="text-[10px] font-mono px-1.5 py-0.5 rounded bg-amber-500/12 text-amber-700 dark:text-amber-400">
                              P{slot.priority}
                            </span>
                          ) : null}
                        </div>
                        {slot.last_error && (
                          <div className="text-[11px] text-amber-600 dark:text-amber-400 truncate mt-0.5">
                            {slot.last_error}
                          </div>
                        )}
                      </div>
                      <span
                        className={`text-[11px] font-medium px-2 py-0.5 rounded-md border ${badge.cls}`}
                      >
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
                        {formatCredits(slot.monthly_used, slot.credits_unit)} /{' '}
                        {formatCredits(slot.monthly_limit, slot.credits_unit)}
                        {slot.remote_remaining !== undefined && slot.remote_remaining !== null
                          ? ` · ${formatCredits(slot.remote_remaining, slot.credits_unit)} ${copy.leftShort}`
                          : ''}
                      </span>
                    </div>

                    {editingKeyId === slot.id ? (
                      <div className="rounded-lg border border-[#0C7FF2]/30 bg-[var(--bg-surface)] p-2.5 space-y-2">
                        <div className="grid grid-cols-1 sm:grid-cols-3 gap-2">
                          <input
                            type="text"
                            value={editLabel}
                            onChange={(e) => setEditLabel(e.target.value)}
                            placeholder={copy.labelPlaceholder}
                            className="rounded-lg border border-[var(--border-subtle)] bg-[var(--bg-subtle)]/40 px-2.5 py-1.5 text-xs text-[var(--text-primary)] focus:outline-none focus:border-[#0C7FF2]"
                          />
                          <input
                            type="number"
                            min={1}
                            max={10000000}
                            value={editLimit}
                            onChange={(e) => setEditLimit(e.target.value)}
                            placeholder={copy.monthlyLimitPlaceholder}
                            className="rounded-lg border border-[var(--border-subtle)] bg-[var(--bg-subtle)]/40 px-2.5 py-1.5 text-xs font-mono text-[var(--text-primary)] focus:outline-none focus:border-[#0C7FF2]"
                          />
                          <input
                            type="number"
                            min={0}
                            max={100}
                            value={editPriority}
                            onChange={(e) => setEditPriority(e.target.value)}
                            placeholder={copy.priorityPlaceholder}
                            className="rounded-lg border border-[var(--border-subtle)] bg-[var(--bg-subtle)]/40 px-2.5 py-1.5 text-xs font-mono text-[var(--text-primary)] focus:outline-none focus:border-[#0C7FF2]"
                          />
                        </div>
                        <div className="flex flex-wrap gap-1">
                          {LIMIT_PRESETS.map((preset) => {
                            const selected = Number.parseInt(editLimit, 10) === preset.value;
                            return (
                              <button
                                key={preset.value}
                                type="button"
                                onClick={() => setEditLimit(String(preset.value))}
                                className={`px-2 py-0.5 rounded-md border text-[10px] font-medium transition-colors ${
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
                        <div className="flex items-center justify-end gap-1.5">
                          <button
                            type="button"
                            onClick={() => setEditingKeyId(null)}
                            className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg text-[11px] font-medium border border-[var(--border-subtle)] text-[var(--text-secondary)] hover:text-[var(--text-primary)]"
                          >
                            <X size={11} />
                            {copy.cancel}
                          </button>
                          <button
                            type="button"
                            disabled={saving}
                            onClick={() => handleSaveEditKey(slot)}
                            className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg text-[11px] font-medium bg-[#0C7FF2] text-white hover:opacity-90"
                          >
                            <Check size={11} />
                            {copy.save}
                          </button>
                        </div>
                      </div>
                    ) : (
                      <div className="flex flex-wrap items-center justify-end gap-1.5">
                        <button
                          type="button"
                          disabled={saving || testingKeyId !== null}
                          onClick={() => handleTest(slot.id)}
                          className="inline-flex items-center gap-1 px-2 py-1 rounded-lg text-[11px] font-medium border border-[var(--border-subtle)] bg-[var(--bg-surface)] text-[var(--text-secondary)] hover:text-[var(--text-primary)] transition-colors"
                        >
                          <Zap size={11} />
                          {isTestingThis ? copy.testing : copy.test}
                        </button>
                        <button
                          type="button"
                          disabled={saving}
                          onClick={() => startEditKey(slot)}
                          className="inline-flex items-center gap-1 px-2 py-1 rounded-lg text-[11px] font-medium border border-[var(--border-subtle)] bg-[var(--bg-surface)] text-[var(--text-secondary)] hover:text-[var(--text-primary)] transition-colors"
                        >
                          <Pencil size={11} />
                          {copy.edit}
                        </button>
                        <button
                          type="button"
                          disabled={saving}
                          onClick={() =>
                            applyUpdate(
                              { toggle_pause_key_id: slot.id },
                              slot.status === 'paused' ? copy.keyResumed : copy.keyPaused
                            )
                          }
                          className="inline-flex items-center gap-1 px-2 py-1 rounded-lg text-[11px] font-medium border border-[var(--border-subtle)] bg-[var(--bg-surface)] text-[var(--text-secondary)] hover:text-[var(--text-primary)] transition-colors"
                        >
                          {slot.status === 'paused' ? <Play size={11} /> : <Pause size={11} />}
                          {slot.status === 'paused' ? copy.resume : copy.pause}
                        </button>
                        <button
                          type="button"
                          disabled={saving}
                          onClick={() => applyUpdate({ reset_key_id: slot.id }, copy.keyReset)}
                          className="inline-flex items-center gap-1 px-2 py-1 rounded-lg text-[11px] font-medium border border-[var(--border-subtle)] bg-[var(--bg-surface)] text-[var(--text-secondary)] hover:text-[var(--text-primary)] transition-colors"
                        >
                          <RotateCcw size={11} />
                          {copy.reset}
                        </button>
                        <button
                          type="button"
                          disabled={saving}
                          onClick={() => applyUpdate({ remove_key_id: slot.id }, copy.keyRemoved)}
                          title={copy.remove}
                          className="p-1.5 rounded-lg border border-[var(--border-subtle)] text-red-500 hover:bg-red-500/10 transition-colors"
                        >
                          <Trash2 size={12} />
                        </button>
                      </div>
                    )}
                  </div>
                );
              })}
            </div>
          )}

          {/* Expandable Add Key Form */}
          {addOpen && (
            <div className="rounded-xl border border-[#0C7FF2]/30 bg-[var(--bg-subtle)]/50 p-3 space-y-2.5">
              {/* Provider Selector */}
              <div className="space-y-1.5">
                <div className="flex items-center justify-between gap-2 text-[11px] text-[var(--text-muted)]">
                  <span className="font-medium">{copy.providerLabel}</span>
                  {selectedProviderMeta && (
                    <span className="truncate opacity-85">{selectedProviderMeta.hint}</span>
                  )}
                </div>
                <div className="flex flex-wrap gap-1.5">
                  {PROVIDERS.map((p) => (
                    <button
                      key={p.id}
                      type="button"
                      onClick={() => handleProviderSelect(p.id)}
                      className={`px-2.5 py-1 rounded-lg border text-[11px] font-medium transition-colors ${
                        providerInput === p.id
                          ? 'border-[#0C7FF2] bg-[var(--accent-soft)] text-[#0C7FF2] dark:text-[#58A6FF]'
                          : 'border-[var(--border-subtle)] bg-[var(--bg-surface)] text-[var(--text-secondary)] hover:text-[var(--text-primary)]'
                      }`}
                    >
                      {p.label}
                    </button>
                  ))}
                </div>
              </div>

              <div className="grid grid-cols-1 sm:grid-cols-3 gap-2">
                <input
                  type="text"
                  value={labelInput}
                  onChange={(e) => setLabelInput(e.target.value)}
                  placeholder={copy.labelPlaceholder}
                  className="rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-surface)] px-3 py-2 text-xs text-[var(--text-primary)] placeholder:text-[var(--text-muted)] focus:outline-none focus:border-[#0C7FF2]"
                />
                <input
                  type="number"
                  min={1}
                  max={10000000}
                  value={limitInput}
                  onChange={(e) => {
                    setLimitInput(e.target.value);
                    setLimitTouched(true);
                  }}
                  placeholder={copy.monthlyLimitPlaceholder}
                  className="rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-surface)] px-3 py-2 text-xs font-mono text-[var(--text-primary)] placeholder:text-[var(--text-muted)] focus:outline-none focus:border-[#0C7FF2]"
                />
                <input
                  type="number"
                  min={0}
                  max={100}
                  value={priorityInput}
                  onChange={(e) => setPriorityInput(e.target.value)}
                  placeholder={copy.priorityPlaceholder}
                  className="rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-surface)] px-3 py-2 text-xs text-[var(--text-primary)] placeholder:text-[var(--text-muted)] focus:outline-none focus:border-[#0C7FF2]"
                />
              </div>

              {/* Quick Monthly Limit Presets */}
              <div className="space-y-1">
                <div className="text-[11px] text-[var(--text-muted)]">{copy.monthlyLimitLabel}</div>
                <div className="flex flex-wrap gap-1">
                  {LIMIT_PRESETS.map((preset) => {
                    const selected = Number.parseInt(limitInput, 10) === preset.value;
                    return (
                      <button
                        key={preset.value}
                        type="button"
                        onClick={() => {
                          setLimitInput(String(preset.value));
                          setLimitTouched(true);
                        }}
                        className={`px-2 py-1 rounded-lg border text-[11px] font-medium transition-colors ${
                          selected
                            ? 'border-[#0C7FF2] bg-[var(--accent-soft)] text-[#0C7FF2] dark:text-[#58A6FF]'
                            : 'border-[var(--border-subtle)] bg-[var(--bg-surface)] text-[var(--text-secondary)] hover:text-[var(--text-primary)]'
                        }`}
                      >
                        {preset.label}
                      </button>
                    );
                  })}
                </div>
              </div>

              {providerInput === 'custom' && (
                <input
                  type="url"
                  value={customBaseUrlInput}
                  onChange={(e) => setCustomBaseUrlInput(e.target.value)}
                  placeholder={copy.customUrlPlaceholder}
                  className="w-full rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-surface)] px-3 py-2 text-xs font-mono text-[var(--text-primary)] placeholder:text-[var(--text-muted)] focus:outline-none focus:border-[#0C7FF2]"
                />
              )}

              <div className="flex flex-col sm:flex-row gap-2">
                <div className="relative flex-1">
                  <input
                    type={showKey ? 'text' : 'password'}
                    value={keyInput}
                    onChange={(e) => {
                      const nextVal = e.target.value;
                      setKeyInput(nextVal);
                      const detected = detectProviderFromKey(nextVal);
                      if (detected) handleProviderSelect(detected);
                    }}
                    placeholder={copy.keyPlaceholder}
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
                  {copy.addConfirm}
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
                {testResult.ok ? (
                  <CheckCircle2 size={14} className="shrink-0" />
                ) : (
                  <AlertCircle size={14} className="shrink-0" />
                )}
                <span className="truncate">{testResult.message}</span>
              </div>
              {testResult.latency_ms > 0 && (
                <span className="font-mono text-[11px] shrink-0 opacity-85">
                  {testResult.latency_ms} ms
                </span>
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
          <div className="text-xs font-medium text-[var(--text-secondary)]">{copy.routingMode}</div>
          <div className="grid grid-cols-3 gap-1.5 p-1 rounded-xl bg-[var(--bg-subtle)]">
            {(['off', 'fallback', 'priority'] as RelayGatewayMode[]).map((mode) => {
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
                  {copy.modeLabels[mode]}
                </button>
              );
            })}
          </div>
          <p className="text-[11px] text-[var(--text-muted)]">{copy.modeDesc[currentMode]}</p>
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
              {copy.advanced}
            </span>
            {advancedOpen ? <ChevronUp size={15} /> : <ChevronDown size={15} />}
          </button>

          {advancedOpen && config && (
            <div className="mt-3 space-y-3.5 pt-2 border-t border-[var(--border-subtle)]/70">
              <div className="grid grid-cols-1 sm:grid-cols-2 gap-2">
                {(Object.keys(copy.features) as (keyof RelayGatewayFeatures)[]).map((featKey) => (
                  <label
                    key={featKey}
                    className="flex items-center justify-between gap-2 px-3 py-2 rounded-xl bg-[var(--bg-subtle)]/55 border border-[var(--border-subtle)] cursor-pointer"
                  >
                    <span className="text-xs text-[var(--text-primary)]">
                      {copy.features[featKey]}
                    </span>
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
                  {copy.endpointTitle}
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
                    onClick={() => applyUpdate({ base_url: endpointDraft }, copy.urlSaved)}
                  >
                    {copy.applyUrl}
                  </Button>
                </div>
              </div>

              <div className="flex justify-end">
                <Button
                  variant="secondary"
                  size="sm"
                  disabled={saving}
                  onClick={() => applyUpdate({ reset_usage: true }, copy.resetAllOk)}
                >
                  <RefreshCw size={13} className="mr-1.5" />
                  {copy.resetAll}
                </Button>
              </div>
            </div>
          )}
        </div>
      </Card>
    </section>
  );
};
