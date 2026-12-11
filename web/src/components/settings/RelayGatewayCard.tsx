import React, { useEffect, useState } from 'react';
import { api } from '../../api/client';
import {
  RelayGatewayConfig,
  RelayGatewayFeatures,
  RelayGatewayKeySlot,
  RelayGatewayMode,
  RelayGatewayProviderId,
  RelayGatewayTestResult,
} from '../../types';
import { Card } from '../common/Card';
import { Button } from '../common/Button';
import { useI18n } from '../../i18n';
import {
  Archive,
  ArchiveRestore,
  CalendarClock,
  Clock,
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
  RefreshCw,
  SlidersHorizontal,
  Plus,
  Pause,
  Play,
  Sparkles,
} from 'lucide-react';
import {
  DAILY_LIMIT_PRESETS,
  EditGatewayKeyModal,
  formatCompactLimit,
  formatCredits,
  formatRelativeCountdown,
  GatewayAutomationLabels,
  GatewayAutomationSections,
  GatewayAutomationState,
  GetApiKeyModal,
  LIMIT_PRESETS,
  PROVIDER_CAPABILITIES,
  PROVIDER_DEFAULT_LIMITS,
  PROVIDER_LABELS,
  PROVIDERS,
  resolvePlanForLimit,
  ZERO_CREDIT_PROVIDERS,
} from './RelayGatewayModals';

function detectProviderFromKey(rawKey: string): RelayGatewayProviderId | null {
  const k = rawKey.trim();
  if (k.startsWith('ash_live_') || k.startsWith('ash_')) return 'apish';
  if (k.startsWith('ext_')) return 'extracto';
  if (k.startsWith('apify_api_')) return 'apify';
  return null;
}

interface GatewayCopy {
  sectionTitle: string;
  headerTitle: string;
  headerSub: string;
  notConfigured: string;
  off: string;
  quotaReached: string;
  dailyLimitReached: string;
  activeRatio: (a: number, t: number) => string;
  combinedBudget: string;
  poolTitle: (n: number, max: number) => string;
  getApiKey: string;
  getApiKeyTitle: string;
  getApiKeySub: string;
  whereUsed: string;
  zeroSyncBadge: string;
  localCounterBadge: string;
  copyLink: string;
  copied: string;
  openSite: string;
  syncAllTitle: string;
  syncSingleTitle: string;
  syncOk: (n: number) => string;
  syncSingleResult: (used: string, rem: string) => string;
  syncUnsupported: string;
  syncFail: string;
  addKey: string;
  providerLabel: string;
  labelPlaceholder: string;
  keyPlaceholder: string;
  customUrlPlaceholder: string;
  priorityLabel: string;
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
  testTitle: string;
  editTitle: string;
  editSubtitle: string;
  quickActions: string;
  save: string;
  cancel: string;
  monthlyLimitLabel: string;
  monthlyLimitPlaceholder: string;
  dailyLimitLabel: string;
  dailyLimitPlaceholder: string;
  unlimited: string;
  todayProgress: (used: number, cap: number) => string;
  pauseTitle: string;
  resumeTitle: string;
  reset: string;
  remove: string;
  leftShort: string;
  coverageTitle: string;
  caps: Record<string, string>;
  statusActive: string;
  statusQuota: string;
  statusDaily: string;
  statusInvalid: string;
  statusPaused: string;
  statusArchived: string;
  tabActivePool: string;
  tabWaitingQueue: string;
  emptyActivePool: string;
  emptyWaitingQueue: string;
  archiveTitle: string;
  unarchiveTitle: string;
  keyArchived: string;
  keyUnarchived: string;
  autoSwapBadge: string;
  customScopesBadge: (n: number, total: number) => string;
  configureAutomation: string;
  automation: GatewayAutomationLabels;
  routingMode: string;
  modeLabels: Record<RelayGatewayMode, string>;
  modeDesc: Record<RelayGatewayMode, string>;
  advanced: string;
  features: Record<keyof RelayGatewayFeatures, string>;
  endpointTitle: string;
  endpointDesc: string;
  applyUrl: string;
  clearUrl: string;
  urlSaved: string;
  urlCleared: string;
  resetAll: string;
  resetAllOk: string;
}

const GATEWAY_COPY: Record<'az' | 'en' | 'tr' | 'ru', GatewayCopy> = {
  az: {
    sectionTitle: 'Çox-Provayderli Bulud API Hovuzu',
    headerTitle: 'Bulud API Bağlantısı',
    headerSub: 'API.SH, Extracto, HasData, Apify və ScraperAPI — ağıllı yönləndirmə',
    notConfigured: 'Qurulmayıb',
    off: 'Bağlı',
    quotaReached: 'Limit dolub',
    dailyLimitReached: 'Gündəlik limit',
    activeRatio: (a, t) => `${a}/${t} Aktiv`,
    combinedBudget: 'Ümumi aylıq hovuz balansı',
    poolTitle: (n, max) => `API Açarları (${n}/${max})`,
    getApiKey: 'API açarı al',
    getApiKeyTitle: 'API Açarı Al',
    getApiKeySub: 'Aşağıdakı servislərdən birini seçin, qeydiyyat linkini kopyalayın və açarı əlavə edin.',
    whereUsed: 'Haralarda istifadə olunur',
    zeroSyncBadge: 'Canlı balans · 0 kr',
    localCounterBadge: 'Yerli sayğac',
    copyLink: 'Linki kopyala',
    copied: 'Kopyalandı',
    openSite: 'Saytı aç',
    syncAllTitle: 'Bütün balansları yenilə',
    syncSingleTitle: 'Canlı balansı yenilə',
    syncOk: (n) => `${n} açarın canlı balansı yeniləndi (0 kredit)`,
    syncSingleResult: (u, r) => `İstifadə: ${u} · Qalıq: ${r}`,
    syncUnsupported: 'Bu provayder canlı balans sorğusunu dəstəkləmir — yerli sayğac istifadə olunur',
    syncFail: 'Balans yenilənə bilmədi',
    addKey: 'Açar əlavə et',
    providerLabel: 'API Provayderi',
    labelPlaceholder: 'Etiket (məs. API.SH #1)',
    keyPlaceholder: 'API açarını yapışdırın (avtomatik tanınır)…',
    customUrlPlaceholder: 'https://api.example.com/v1',
    priorityLabel: 'Prioritet (0 = avtomatik, böyük rəqəm əvvəl)',
    priorityPlaceholder: 'Prioritet (0–100)',
    addConfirm: 'Hovuza əlavə et',
    keyAdded: 'Yeni API açarı hovuza əlavə edildi',
    keyRemoved: 'Açar silindi',
    keyPaused: 'Açar dayandırıldı',
    keyResumed: 'Açar aktivləşdirildi',
    keyReset: 'Açar sayğacları sıfırlandı',
    keyUpdated: 'Açar ayarları yeniləndi',
    updateFailed: 'Yeniləmə alınmadı',
    testFailed: 'Bağlantı testi alınmadı',
    testTitle: 'Açarı yoxla',
    editTitle: 'Açar ayarlarını redaktə et',
    editSubtitle: 'Bu açar üçün provayder, aylıq/gündəlik limit və prioriteti ayrıca tənzimləyin.',
    quickActions: 'Sürətli əməliyyatlar',
    save: 'Saxla',
    cancel: 'Ləğv et',
    monthlyLimitLabel: 'Aylıq limit (kredit / sorğu)',
    monthlyLimitPlaceholder: 'Aylıq limit (məs. 5000, 15000)',
    dailyLimitLabel: 'Gündəlik sorğu limiti (bu açar üçün)',
    dailyLimitPlaceholder: '0 = limitsiz (məs. 50, 100, 250)',
    unlimited: 'Limitsiz',
    todayProgress: (u, c) => `Bu gün: ${u.toLocaleString()} / ${c.toLocaleString()}`,
    pauseTitle: 'Dayandır',
    resumeTitle: 'Aktiv et',
    reset: 'Sayğacı sıfırla',
    remove: 'Açarı sil',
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
    statusQuota: 'Limit dolub',
    statusDaily: 'Gündəlik limit',
    statusInvalid: 'Yanlış açar',
    statusPaused: 'Dayandırılıb',
    statusArchived: 'Gözləmədə / Arxiv',
    tabActivePool: 'Aktiv Hovuz',
    tabWaitingQueue: 'Gözləmə / Arxiv',
    emptyActivePool: 'Aktiv hovuzda açar yoxdur. Yeni açar əlavə edin və ya gözləmə növbəsindən aktivləşdirin.',
    emptyWaitingQueue: 'Gözləmə növbəsi boşdur. Ehtiyat açarları burada saxlayıb avtomatik aktivləşmə qura bilərsiniz.',
    archiveTitle: 'Gözləmə növbəsinə / arxivə göndər',
    unarchiveTitle: 'Arxivdən çıxar və aktiv et',
    keyArchived: 'Açar gözləmə / arxiv növbəsinə köçürüldü',
    keyUnarchived: 'Açar arxivdən çıxarıldı və aktiv edildi',
    autoSwapBadge: 'Avto-Keçid',
    customScopesBadge: (n, total) => `${n}/${total} sahə`,
    configureAutomation: 'Yeniləmə periodu, sahələr və arxiv avtomatlaşdırması',
    automation: {
      scopesTitle: 'İstifadə sahələri (bu açar üçün)',
      scopesSubtitle: 'Bu açarın yalnız hansı əməliyyatlarda işləyəcəyini seçin.',
      scopesAll: 'Hamısı',
      renewalTitle: 'Avtomatik yeniləmə və sıfırlama periodu',
      renewalPeriodLabel: 'Yeniləmə tezliyi',
      periodLabels: {
        monthly: 'Aylıq',
        every_n_days: 'Hər N gün',
        weekly: 'Həftəlik',
        daily: 'Gündəlik',
        manual: 'Əl ilə',
      },
      billingDayLabel: 'Yeniləmə günü (1–28)',
      intervalDaysLabel: 'İnterval (gün)',
      autoReactivateLabel: 'Yeniləndikdə limiti sıfırla və avtomatik aktivləşdir',
      autoArchiveExhaustedLabel: 'Limit dolduqda avtomatik arxivə köçür',
      archiveAutomationTitle: 'Gözləmə növbəsi və avtomatik arxivdən çıxarma',
      autoUnarchiveOnResetLabel: 'Yeniləmə periodu çatdıqda avtomatik arxivdən çıxar',
      autoUnarchiveHotSwapLabel: 'Aktiv açarlar bitdikdə dərhal aktiv et (Auto-Swap)',
      autoUnarchiveDelayLabel: 'Vaxta görə avtomatik çıxarma',
      delayOff: 'Bağlı',
      scheduledFor: (d, rel) => `${d} (${rel})`,
      addToWaitingQueue: 'Birbaşa gözləmə / arxiv növbəsinə əlavə et',
    },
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
    endpointTitle: 'Xüsusi API Ünvanı (HTTPS)',
    endpointDesc: 'İxtiyari. Öz xüsusi API servisinizi qoşmaq istəmirsinizsə boş saxlayın.',
    applyUrl: 'Tətbiq et',
    clearUrl: 'Təmizlə',
    urlSaved: 'Xüsusi API ünvanı yadda saxlanıldı',
    urlCleared: 'Xüsusi API ünvanı təmizləndi',
    resetAll: 'Bütün Sayğacları Sıfırla',
    resetAllOk: 'Bütün sayğaclar sıfırlandı',
  },
  en: {
    sectionTitle: 'Multi-Provider Cloud API Pool',
    headerTitle: 'Cloud API Gateway',
    headerSub: 'API.SH, Extracto, HasData, Apify & ScraperAPI — smart routing and failover',
    notConfigured: 'Not configured',
    off: 'Off',
    quotaReached: 'Quota reached',
    dailyLimitReached: 'Daily limit',
    activeRatio: (a, t) => `${a}/${t} Active`,
    combinedBudget: 'Combined monthly budget',
    poolTitle: (n, max) => `API Keys Pool (${n}/${max})`,
    getApiKey: 'Get API Key',
    getApiKeyTitle: 'Get an API Key',
    getApiKeySub: 'Pick a provider below, copy its signup link, and paste your key into the pool.',
    whereUsed: 'Supported data',
    zeroSyncBadge: 'Live balance · 0 cr',
    localCounterBadge: 'Local counter',
    copyLink: 'Copy link',
    copied: 'Copied',
    openSite: 'Open website',
    syncAllTitle: 'Refresh all live balances',
    syncSingleTitle: 'Refresh live balance',
    syncOk: (n) => `Synced live balance for ${n} key(s) (0 credits)`,
    syncSingleResult: (u, r) => `Used: ${u} · Remaining: ${r}`,
    syncUnsupported: 'This provider tracks usage locally — live balance check is not supported',
    syncFail: 'Could not sync provider balances',
    addKey: 'Add Key',
    providerLabel: 'API Provider',
    labelPlaceholder: 'Label (e.g. API.SH #1)',
    keyPlaceholder: 'Paste your API key (auto-detects provider)…',
    customUrlPlaceholder: 'https://api.example.com/v1',
    priorityLabel: 'Priority (0 = auto, higher runs first)',
    priorityPlaceholder: 'Priority (0–100)',
    addConfirm: 'Add to Pool',
    keyAdded: 'API key added to pool',
    keyRemoved: 'Key removed',
    keyPaused: 'Key paused',
    keyResumed: 'Key resumed',
    keyReset: 'Key counters reset',
    keyUpdated: 'Key settings updated',
    updateFailed: 'Update failed',
    testFailed: 'Connection test failed',
    testTitle: 'Test API key',
    editTitle: 'Edit API Key Settings',
    editSubtitle: 'Configure provider, monthly & daily limits, priority, and counters for this key.',
    quickActions: 'Quick actions',
    save: 'Save',
    cancel: 'Cancel',
    monthlyLimitLabel: 'Monthly limit (credits / requests)',
    monthlyLimitPlaceholder: 'Monthly limit (e.g. 5000, 15000)',
    dailyLimitLabel: 'Daily request limit (per key)',
    dailyLimitPlaceholder: '0 = unlimited (e.g. 50, 100, 250)',
    unlimited: 'Unlimited',
    todayProgress: (u, c) => `Today: ${u.toLocaleString()} / ${c.toLocaleString()}`,
    pauseTitle: 'Pause key',
    resumeTitle: 'Resume key',
    reset: 'Reset counters',
    remove: 'Delete key',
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
    statusQuota: 'Quota reached',
    statusDaily: 'Daily limit',
    statusInvalid: 'Invalid key',
    statusPaused: 'Paused',
    statusArchived: 'Waiting / Archived',
    tabActivePool: 'Active Pool',
    tabWaitingQueue: 'Waiting / Archive',
    emptyActivePool: 'No keys in the active pool. Add a key or restore one from the waiting queue.',
    emptyWaitingQueue: 'Waiting queue is empty. Park standby keys here with scheduled or hot-swap auto-restore.',
    archiveTitle: 'Move to waiting / archive queue',
    unarchiveTitle: 'Restore from archive to active pool',
    keyArchived: 'Key moved to waiting / archive queue',
    keyUnarchived: 'Key restored from archive',
    autoSwapBadge: 'Auto-Swap',
    customScopesBadge: (n, total) => `${n}/${total} scopes`,
    configureAutomation: 'Renewal schedule, scopes & archive automation',
    automation: {
      scopesTitle: 'Allowed scopes (per key)',
      scopesSubtitle: 'Choose exactly which endpoints this key can serve.',
      scopesAll: 'All',
      renewalTitle: 'Auto-renewal & quota reset schedule',
      renewalPeriodLabel: 'Renewal frequency',
      periodLabels: {
        monthly: 'Monthly',
        every_n_days: 'Every N days',
        weekly: 'Weekly',
        daily: 'Daily',
        manual: 'Manual',
      },
      billingDayLabel: 'Billing reset day (1–28)',
      intervalDaysLabel: 'Interval (days)',
      autoReactivateLabel: 'Auto-reset quota & reactivate on renewal',
      autoArchiveExhaustedLabel: 'Auto-archive when quota is exhausted',
      archiveAutomationTitle: 'Waiting queue & auto-unarchive rules',
      autoUnarchiveOnResetLabel: 'Auto-unarchive when renewal period arrives',
      autoUnarchiveHotSwapLabel: 'Hot-swap automatically when active pool is exhausted',
      autoUnarchiveDelayLabel: 'Scheduled auto-unarchive timer',
      delayOff: 'Off',
      scheduledFor: (d, rel) => `${d} (${rel})`,
      addToWaitingQueue: 'Add directly to waiting / archive queue',
    },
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
    endpointTitle: 'Custom API Endpoint (HTTPS)',
    endpointDesc: 'Optional. Leave empty unless you want to connect your own custom API service.',
    applyUrl: 'Apply URL',
    clearUrl: 'Clear',
    urlSaved: 'Custom endpoint saved',
    urlCleared: 'Custom endpoint cleared',
    resetAll: 'Reset All Counters',
    resetAllOk: 'All counters reset',
  },
  tr: {
    sectionTitle: 'Çok Sağlayıcılı Bulut API Havuzu',
    headerTitle: 'Bulut API Ağ Geçidi',
    headerSub: 'API.SH, Extracto, HasData, Apify ve ScraperAPI — akıllı yönlendirme',
    notConfigured: 'Yapılandırılmadı',
    off: 'Kapalı',
    quotaReached: 'Limit doldu',
    dailyLimitReached: 'Günlük limit',
    activeRatio: (a, t) => `${a}/${t} Aktif`,
    combinedBudget: 'Toplam aylık havuz kotası',
    poolTitle: (n, max) => `API Anahtarları (${n}/${max})`,
    getApiKey: 'API anahtarı al',
    getApiKeyTitle: 'API Anahtarı Al',
    getApiKeySub: 'Aşağıdaki sağlayıcılardan birini seçin, kayıt linkini kopyalayın ve anahtarınızı ekleyin.',
    whereUsed: 'Nerelerde kullanılır',
    zeroSyncBadge: 'Canlı bakiye · 0 kr',
    localCounterBadge: 'Yerel sayaç',
    copyLink: 'Linki kopyala',
    copied: 'Kopyalandı',
    openSite: 'Siteyi aç',
    syncAllTitle: 'Tüm bakiyeleri yenile',
    syncSingleTitle: 'Canlı bakiyeyi yenile',
    syncOk: (n) => `${n} anahtarın canlı bakiyesi güncellendi (0 kredi)`,
    syncSingleResult: (u, r) => `Kullanılan: ${u} · Kalan: ${r}`,
    syncUnsupported: 'Bu sağlayıcı canlı bakiye sorgulamasını desteklemiyor — yerel sayaç kullanılıyor',
    syncFail: 'Bakiye yenilenemedi',
    addKey: 'Anahtar Ekle',
    providerLabel: 'API Sağlayıcı',
    labelPlaceholder: 'Etiket (örn. API.SH #1)',
    keyPlaceholder: 'API anahtarını yapıştırın (otomatik algılanır)…',
    customUrlPlaceholder: 'https://api.example.com/v1',
    priorityLabel: 'Öncelik (0 = otomatik, yüksek önce çalışır)',
    priorityPlaceholder: 'Öncelik (0–100)',
    addConfirm: 'Havuza Ekle',
    keyAdded: 'API anahtarı havuza eklendi',
    keyRemoved: 'Anahtar silindi',
    keyPaused: 'Anahtar duraklatıldı',
    keyResumed: 'Anahtar etkinleştirildi',
    keyReset: 'Anahtar sayaçları sıfırlandı',
    keyUpdated: 'Anahtar ayarları güncellendi',
    updateFailed: 'Güncelleme başarısız',
    testFailed: 'Bağlantı testi başarısız',
    testTitle: 'Anahtarı test et',
    editTitle: 'Anahtar Ayarlarını Düzenle',
    editSubtitle: 'Bu anahtar için sağlayıcı, aylık/günlük limit ve önceliği özelleştirin.',
    quickActions: 'Hızlı işlemler',
    save: 'Kaydet',
    cancel: 'İptal',
    monthlyLimitLabel: 'Aylık limit (kredi / istek)',
    monthlyLimitPlaceholder: 'Aylık limit (örn. 5000, 15000)',
    dailyLimitLabel: 'Günlük istek limiti (bu anahtar için)',
    dailyLimitPlaceholder: '0 = sınırsız (örn. 50, 100, 250)',
    unlimited: 'Sınırsız',
    todayProgress: (u, c) => `Bugün: ${u.toLocaleString()} / ${c.toLocaleString()}`,
    pauseTitle: 'Duraklat',
    resumeTitle: 'Devam ettir',
    reset: 'Sayaçları sıfırla',
    remove: 'Anahtarı sil',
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
    statusQuota: 'Limit doldu',
    statusDaily: 'Günlük limit',
    statusInvalid: 'Geçersiz anahtar',
    statusPaused: 'Duraklatıldı',
    statusArchived: 'Beklemede / Arşiv',
    tabActivePool: 'Aktif Havuz',
    tabWaitingQueue: 'Bekleme / Arşiv',
    emptyActivePool: 'Aktif havuzda anahtar yok. Yeni anahtar ekleyin veya bekleme kuyruğundan geri yükleyin.',
    emptyWaitingQueue: 'Bekleme kuyruğu boş. Yedek anahtarları burada tutarak otomatik aktifleştirme ayarlayabilirsiniz.',
    archiveTitle: 'Bekleme / arşiv kuyruğuna taşı',
    unarchiveTitle: 'Arşivden çıkar ve aktifleştir',
    keyArchived: 'Anahtar bekleme / arşiv kuyruğuna taşındı',
    keyUnarchived: 'Anahtar arşivden çıkarıldı',
    autoSwapBadge: 'Oto-Geçiş',
    customScopesBadge: (n, total) => `${n}/${total} alan`,
    configureAutomation: 'Yenileme periyodu, alanlar ve arşiv otomasyonu',
    automation: {
      scopesTitle: 'Kullanım alanları (bu anahtar için)',
      scopesSubtitle: 'Bu anahtarın yalnızca hangi işlemlerde kullanılacağını belirleyin.',
      scopesAll: 'Tümü',
      renewalTitle: 'Otomatik yenileme ve kota sıfırlama',
      renewalPeriodLabel: 'Yenileme periyodu',
      periodLabels: {
        monthly: 'Aylık',
        every_n_days: 'Her N gün',
        weekly: 'Haftalık',
        daily: 'Günlük',
        manual: 'Manuel',
      },
      billingDayLabel: 'Yenileme günü (1–28)',
      intervalDaysLabel: 'Aralık (gün)',
      autoReactivateLabel: 'Yenilemede kotayı sıfırla ve otomatik aktifleştir',
      autoArchiveExhaustedLabel: 'Kota dolduğunda otomatik arşivle',
      archiveAutomationTitle: 'Bekleme kuyruğu ve otomatik arşivden çıkarma',
      autoUnarchiveOnResetLabel: 'Yenileme zamanı gelince otomatik arşivden çıkar',
      autoUnarchiveHotSwapLabel: 'Aktif havuz tükendiğinde anında devreye al (Auto-Swap)',
      autoUnarchiveDelayLabel: 'Zamanlanmış otomatik çıkarma',
      delayOff: 'Kapalı',
      scheduledFor: (d, rel) => `${d} (${rel})`,
      addToWaitingQueue: 'Doğrudan bekleme / arşiv kuyruğuna ekle',
    },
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
    endpointTitle: 'Özel API Adresi (HTTPS)',
    endpointDesc: 'İsteğe bağlı. Kendi özel API servisinizi bağlamıyorsanız boş bırakın.',
    applyUrl: 'URL Uygula',
    clearUrl: 'Temizle',
    urlSaved: 'Özel API adresi kaydedildi',
    urlCleared: 'Özel API adresi temizlendi',
    resetAll: 'Tüm Sayaçları Sıfırla',
    resetAllOk: 'Tüm sayaçlar sıfırlandı',
  },
  ru: {
    sectionTitle: 'Мультипровайдерный пул Облачного API',
    headerTitle: 'Облачный API Шлюз',
    headerSub: 'API.SH, Extracto, HasData, Apify и ScraperAPI — умная маршрутизация',
    notConfigured: 'Не настроен',
    off: 'Выкл',
    quotaReached: 'Лимит исчерпан',
    dailyLimitReached: 'Дневной лимит',
    activeRatio: (a, t) => `${a}/${t} Актив.`,
    combinedBudget: 'Общий месячный баланс пула',
    poolTitle: (n, max) => `Пул API-ключей (${n}/${max})`,
    getApiKey: 'Получить ключ',
    getApiKeyTitle: 'Получить API-ключ',
    getApiKeySub: 'Выберите провайдера, скопируйте ссылку регистрации и добавьте ключ в пул.',
    whereUsed: 'Где используется',
    zeroSyncBadge: 'Баланс · 0 кр',
    localCounterBadge: 'Локальный счётчик',
    copyLink: 'Копировать',
    copied: 'Скопировано',
    openSite: 'Открыть сайт',
    syncAllTitle: 'Обновить все балансы',
    syncSingleTitle: 'Обновить баланс',
    syncOk: (n) => `Баланс обновлён для ${n} ключ(ей) (0 кредитов)`,
    syncSingleResult: (u, r) => `Использовано: ${u} · Осталось: ${r}`,
    syncUnsupported: 'Этот провайдер использует локальный счётчик — онлайн-баланс недоступен',
    syncFail: 'Не удалось обновить баланс',
    addKey: 'Добавить ключ',
    providerLabel: 'API провайдер',
    labelPlaceholder: 'Метка (напр. API.SH #1)',
    keyPlaceholder: 'Вставьте API-ключ (автоопределение)…',
    customUrlPlaceholder: 'https://api.example.com/v1',
    priorityLabel: 'Приоритет (0 = авто, больше = выше)',
    priorityPlaceholder: 'Приоритет (0–100)',
    addConfirm: 'Добавить в пул',
    keyAdded: 'API-ключ добавлен в пул',
    keyRemoved: 'Ключ удалён',
    keyPaused: 'Ключ на паузе',
    keyResumed: 'Ключ возобновлён',
    keyReset: 'Счётчики ключа сброшены',
    keyUpdated: 'Параметры ключа обновлены',
    updateFailed: 'Ошибка обновления',
    testFailed: 'Ошибка проверки соединения',
    testTitle: 'Проверить ключ',
    editTitle: 'Настройки API-ключа',
    editSubtitle: 'Настройте провайдера, месячный и дневной лимиты, приоритет и счётчики этого ключа.',
    quickActions: 'Быстрые действия',
    save: 'Сохранить',
    cancel: 'Отмена',
    monthlyLimitLabel: 'Месячный лимит (кредиты / запросы)',
    monthlyLimitPlaceholder: 'Месячный лимит (напр. 5000, 15000)',
    dailyLimitLabel: 'Дневной лимит запросов (для ключа)',
    dailyLimitPlaceholder: '0 = без лимита (напр. 50, 100, 250)',
    unlimited: 'Без лимита',
    todayProgress: (u, c) => `Сегодня: ${u.toLocaleString()} / ${c.toLocaleString()}`,
    pauseTitle: 'Приостановить',
    resumeTitle: 'Возобновить',
    reset: 'Сбросить счётчики',
    remove: 'Удалить ключ',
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
    statusQuota: 'Лимит исчерпан',
    statusDaily: 'Дневной лимит',
    statusInvalid: 'Неверный ключ',
    statusPaused: 'На паузе',
    statusArchived: 'В ожидании / Архив',
    tabActivePool: 'Активный пул',
    tabWaitingQueue: 'Ожидание / Архив',
    emptyActivePool: 'В активном пуле нет ключей. Добавьте ключ или восстановите из очереди ожидания.',
    emptyWaitingQueue: 'Очередь ожидания пуста. Храните здесь резервные ключи с автовосстановлением.',
    archiveTitle: 'Переместить в ожидание / архив',
    unarchiveTitle: 'Восстановить из архива в активный пул',
    keyArchived: 'Ключ перемещён в очередь ожидания / архив',
    keyUnarchived: 'Ключ восстановлен из архива',
    autoSwapBadge: 'Авто-Замена',
    customScopesBadge: (n, total) => `${n}/${total} обл.`,
    configureAutomation: 'Период сброса, области и авто-архив',
    automation: {
      scopesTitle: 'Разрешённые области (для ключа)',
      scopesSubtitle: 'Выберите, для каких разделов используется именно этот ключ.',
      scopesAll: 'Все',
      renewalTitle: 'Автообновление и сброс квоты',
      renewalPeriodLabel: 'Период сброса',
      periodLabels: {
        monthly: 'Ежемесячно',
        every_n_days: 'Каждые N дн.',
        weekly: 'Еженедельно',
        daily: 'Ежедневно',
        manual: 'Вручную',
      },
      billingDayLabel: 'День сброса (1–28)',
      intervalDaysLabel: 'Интервал (дни)',
      autoReactivateLabel: 'Сбрасывать квоту и автоактивировать по расписанию',
      autoArchiveExhaustedLabel: 'Автоархивировать при исчерпании квоты',
      archiveAutomationTitle: 'Очередь ожидания и автовывод из архива',
      autoUnarchiveOnResetLabel: 'Автовывод из архива в период сброса',
      autoUnarchiveHotSwapLabel: 'Авто-замена при исчерпании активного пула',
      autoUnarchiveDelayLabel: 'Таймер автовывода из архива',
      delayOff: 'Выкл',
      scheduledFor: (d, rel) => `${d} (${rel})`,
      addToWaitingQueue: 'Добавить сразу в очередь ожидания / архив',
    },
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
    endpointTitle: 'Пользовательский API URL (HTTPS)',
    endpointDesc: 'Необязательно. Оставьте пустым, если не подключаете собственный API-сервер.',
    applyUrl: 'Применить URL',
    clearUrl: 'Очистить',
    urlSaved: 'Пользовательский URL сохранён',
    urlCleared: 'Пользовательский URL очищен',
    resetAll: 'Сбросить все счётчики',
    resetAllOk: 'Все счётчики сброшены',
  },
};

export const RelayGatewayCard: React.FC = () => {
  const { language } = useI18n();
  const langKey = (language in GATEWAY_COPY ? language : 'en') as keyof typeof GATEWAY_COPY;
  const copy = GATEWAY_COPY[langKey];

  const [config, setConfig] = useState<RelayGatewayConfig | null>(null);
  const [poolTab, setPoolTab] = useState<'active' | 'archived'>('active');
  const [addOpen, setAddOpen] = useState(false);
  const [addAutomationOpen, setAddAutomationOpen] = useState(false);
  const [getKeyModalOpen, setGetKeyModalOpen] = useState(false);
  const [editingKeyId, setEditingKeyId] = useState<string | null>(null);

  const [providerInput, setProviderInput] = useState<RelayGatewayProviderId>('apish');
  const [labelInput, setLabelInput] = useState('');
  const [keyInput, setKeyInput] = useState('');
  const [customBaseUrlInput, setCustomBaseUrlInput] = useState('');
  const [priorityInput, setPriorityInput] = useState('');
  const [limitInput, setLimitInput] = useState('1000');
  const [dailyLimitInput, setDailyLimitInput] = useState('0');
  const [limitTouched, setLimitTouched] = useState(false);
  const [showKey, setShowKey] = useState(false);
  const [addAutomation, setAddAutomation] = useState<GatewayAutomationState>({
    enabledCapabilities: null,
    resetPeriod: 'monthly',
    resetIntervalDays: 30,
    resetDayOfMonth: 1,
    autoReactivateOnReset: true,
    autoArchiveOnExhausted: false,
    autoUnarchiveOnReset: true,
    autoUnarchiveAt: 0,
    autoUnarchiveWhenPoolExhausted: false,
    startArchived: false,
  });

  const [endpointDraft, setEndpointDraft] = useState('');
  const [advancedOpen, setAdvancedOpen] = useState(false);

  const [saving, setSaving] = useState(false);
  const [syncingAll, setSyncingAll] = useState(false);
  const [syncingKeyId, setSyncingKeyId] = useState<string | null>(null);
  const [syncFeedbackByKey, setSyncFeedbackByKey] = useState<Record<string, string>>({});
  const [testingKeyId, setTestingKeyId] = useState<string | null>(null);
  const [testResult, setTestResult] = useState<RelayGatewayTestResult | null>(null);
  const [notice, setNotice] = useState<{ kind: 'ok' | 'info' | 'err'; text: string } | null>(null);

  const loadConfig = async () => {
    try {
      const gw = await api.getGatewayStatus();
      setConfig(gw);
      setEndpointDraft(gw.base_url || '');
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

  const flashNotice = (kind: 'ok' | 'info' | 'err', text: string) => {
    setNotice({ kind, text });
    window.setTimeout(() => setNotice(null), 3800);
  };

  const applyUpdate = async (
    payload: Parameters<typeof api.updateGatewayConfig>[0],
    okMessage?: string
  ) => {
    setSaving(true);
    try {
      const next = await api.updateGatewayConfig(payload);
      setConfig(next);
      setEndpointDraft(next.base_url || '');
      if (okMessage) flashNotice('ok', okMessage);
    } catch (err: any) {
      flashNotice('err', err?.message || copy.updateFailed);
    } finally {
      setSaving(false);
    }
  };

  const handleProviderSelect = (nextProvider: RelayGatewayProviderId) => {
    setProviderInput(nextProvider);
    setAddAutomation((cur) => ({ ...cur, enabledCapabilities: null }));
    if (!limitTouched) {
      setLimitInput(String(PROVIDER_DEFAULT_LIMITS[nextProvider] ?? 1_000));
    }
  };

  const handleAddKey = async () => {
    const trimmed = keyInput.trim();
    if (!trimmed) return;
    const parsedPriority = Number.parseInt(priorityInput.trim(), 10);
    const rawLimit = Number.parseInt(limitInput.replace(/[^0-9]/g, ''), 10);
    const rawDaily = Number.parseInt(dailyLimitInput.replace(/[^0-9]/g, ''), 10);
    const defaultLim = PROVIDER_DEFAULT_LIMITS[providerInput] ?? 1_000;
    const effectiveLimit =
      Number.isFinite(rawLimit) && rawLimit > 0
        ? Math.max(1, Math.min(10_000_000, rawLimit))
        : defaultLim;
    const effectiveDaily =
      Number.isFinite(rawDaily) && rawDaily >= 0
        ? Math.max(0, Math.min(1_000_000, rawDaily))
        : 0;
    const resolvedPlan = resolvePlanForLimit(providerInput, effectiveLimit);
    await applyUpdate(
      {
        add_key: {
          label: labelInput.trim() || undefined,
          api_key: trimmed,
          plan: resolvedPlan,
          monthly_limit: effectiveLimit,
          daily_limit: effectiveDaily,
          provider: providerInput,
          base_url:
            providerInput === 'custom' && customBaseUrlInput.trim()
              ? customBaseUrlInput.trim()
              : undefined,
          priority: Number.isFinite(parsedPriority)
            ? Math.max(0, Math.min(100, parsedPriority))
            : undefined,
          initial_status: addAutomation.startArchived ? 'archived' : 'active',
          enabled_capabilities: addAutomation.enabledCapabilities ?? undefined,
          reset_period: addAutomation.resetPeriod,
          reset_interval_days: addAutomation.resetIntervalDays,
          reset_day_of_month: addAutomation.resetDayOfMonth,
          auto_reactivate_on_reset: addAutomation.autoReactivateOnReset,
          auto_archive_on_exhausted: addAutomation.autoArchiveOnExhausted,
          auto_unarchive_on_reset: addAutomation.autoUnarchiveOnReset,
          auto_unarchive_at: addAutomation.autoUnarchiveAt,
          auto_unarchive_when_pool_exhausted: addAutomation.autoUnarchiveWhenPoolExhausted,
        },
      },
      copy.keyAdded
    );
    if (addAutomation.startArchived) {
      setPoolTab('archived');
    }
    setKeyInput('');
    setLabelInput('');
    setCustomBaseUrlInput('');
    setPriorityInput('');
    setDailyLimitInput('0');
    setLimitTouched(false);
    setLimitInput(String(PROVIDER_DEFAULT_LIMITS[providerInput] ?? 1_000));
    setAddAutomation({
      enabledCapabilities: null,
      resetPeriod: 'monthly',
      resetIntervalDays: 30,
      resetDayOfMonth: 1,
      autoReactivateOnReset: true,
      autoArchiveOnExhausted: false,
      autoUnarchiveOnReset: true,
      autoUnarchiveAt: 0,
      autoUnarchiveWhenPoolExhausted: false,
      startArchived: false,
    });
    setAddAutomationOpen(false);
    setShowKey(false);
    setAddOpen(false);
    setTestResult(null);
  };

  const handleSyncAllQuotas = async () => {
    if (syncingAll || syncingKeyId) return;
    setSyncingAll(true);
    try {
      const res = await api.syncGatewayQuotas();
      if (res.gateway) setConfig(res.gateway);
      if (res.synced > 0) {
        flashNotice('ok', copy.syncOk(res.synced));
      } else {
        flashNotice('info', copy.syncFail);
      }
    } catch (err: any) {
      flashNotice('err', err?.message || copy.syncFail);
    } finally {
      setSyncingAll(false);
    }
  };

  const handleSyncSingleKey = async (slot: RelayGatewayKeySlot) => {
    const provId = slot.provider || 'scraperapi';
    if (!ZERO_CREDIT_PROVIDERS.has(provId)) {
      flashNotice('info', copy.syncUnsupported);
      return;
    }
    if (syncingAll || syncingKeyId) return;
    setSyncingKeyId(slot.id);
    try {
      const res = await api.syncGatewayQuotas(slot.id);
      if (res.gateway) setConfig(res.gateway);
      const updated = res.gateway?.keys?.find((k) => k.id === slot.id) || slot;
      if (res.synced > 0) {
        const usedVal = updated.monthly_used;
        const remVal =
          updated.remote_remaining !== undefined && updated.remote_remaining !== null
            ? updated.remote_remaining
            : Math.max(0, updated.monthly_limit - updated.monthly_used);
        const text = copy.syncSingleResult(
          formatCredits(usedVal, updated.credits_unit),
          formatCredits(remVal, updated.credits_unit)
        );
        setSyncFeedbackByKey((prev) => ({ ...prev, [slot.id]: text }));
        flashNotice('ok', `${updated.label}: ${text}`);
      } else {
        flashNotice('info', copy.syncFail);
      }
    } catch (err: any) {
      flashNotice('err', err?.message || copy.syncFail);
    } finally {
      setSyncingKeyId(null);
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
  const activePoolKeys = keys.filter((k) => k.status !== 'archived');
  const archivedPoolKeys = keys.filter((k) => k.status === 'archived');
  const visibleKeys = poolTab === 'active' ? activePoolKeys : archivedPoolKeys;
  const maxKeys = config?.max_keys ?? 20;
  const activeCount = config?.active_key_count ?? keys.filter((k) => k.status === 'active' && !k.is_daily_limit_reached).length;
  const dailyLimitedCount = config?.daily_limited_key_count ?? keys.filter((k) => k.is_daily_limit_reached).length;
  const hasZeroCreditSyncKey = keys.some((k) => ZERO_CREDIT_PROVIDERS.has(k.provider || 'scraperapi'));
  const editingSlot = editingKeyId ? keys.find((k) => k.id === editingKeyId) || null : null;

  const usagePct =
    config && config.monthly_limit > 0
      ? Math.min(100, Math.round((config.monthly_used / config.monthly_limit) * 100))
      : 0;

  // Single calm status badge — never red for simple quota exhaustion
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
        label: dailyLimitedCount > 0 ? copy.dailyLimitReached : copy.quotaReached,
        cls: 'bg-amber-500/12 text-amber-700 dark:text-amber-400 border-amber-500/25',
      };
    }
    return {
      label: copy.activeRatio(activeCount, activePoolKeys.length || keys.length),
      cls: 'bg-emerald-500/12 text-emerald-700 dark:text-emerald-400 border-emerald-500/25',
    };
  })();

  const keyStatusMeta = (slot: RelayGatewayKeySlot) => {
    if (slot.status === 'archived') {
      return {
        label: copy.statusArchived,
        cls: 'bg-violet-500/12 text-violet-700 dark:text-violet-300 border-violet-500/25',
      };
    }
    if (slot.status === 'invalid_key') {
      return {
        label: copy.statusInvalid,
        cls: 'bg-red-500/12 text-red-700 dark:text-red-400 border-red-500/25',
      };
    }
    if (slot.status === 'quota_exceeded') {
      return {
        label: copy.statusQuota,
        cls: 'bg-amber-500/12 text-amber-700 dark:text-amber-400 border-amber-500/25',
      };
    }
    if (slot.is_daily_limit_reached) {
      return {
        label: copy.statusDaily,
        cls: 'bg-amber-500/12 text-amber-700 dark:text-amber-400 border-amber-500/25',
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

  return (
    <section className="space-y-2.5">
      <h2 className="text-xs font-medium text-[var(--text-muted)] px-1">{copy.sectionTitle}</h2>

      <Card className="space-y-4">
        {/* Header & Single Calm Status Pill */}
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

        {/* Aggregate Quota Bar (Calm amber when high/full — no red spam) */}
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
                  usagePct >= 85 ? 'bg-amber-500' : 'bg-[#0C7FF2]'
                }`}
                style={{ width: `${Math.max(config.monthly_used > 0 ? 3 : 0, usagePct)}%` }}
              />
            </div>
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
                    className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-[11px] border ${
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
        <div className="space-y-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex items-center gap-1.5 text-xs font-medium text-[var(--text-secondary)]">
              <Lock size={12} className="text-emerald-600 dark:text-emerald-400" />
              <span>{copy.poolTitle(keys.length, maxKeys)}</span>
            </div>
            <div className="flex items-center gap-1.5">
              {hasZeroCreditSyncKey && (
                <button
                  type="button"
                  disabled={syncingAll}
                  onClick={handleSyncAllQuotas}
                  title={copy.syncAllTitle}
                  aria-label={copy.syncAllTitle}
                  className="p-2 rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-surface)] text-[#0C7FF2] dark:text-[#58A6FF] hover:bg-[var(--bg-subtle)] transition-colors"
                >
                  <RefreshCw size={14} className={syncingAll ? 'animate-spin' : ''} />
                </button>
              )}
              <Button
                variant="secondary"
                size="sm"
                onClick={() => setGetKeyModalOpen(true)}
              >
                <Sparkles size={13} className="mr-1.5 text-[#0C7FF2]" />
                {copy.getApiKey}
              </Button>
              {keys.length < maxKeys && (
                <Button variant="secondary" size="sm" onClick={() => setAddOpen((v) => !v)}>
                  <Plus size={13} className="mr-1" />
                  {copy.addKey}
                </Button>
              )}
            </div>
          </div>

          {/* Segmented Pool Tabs: Active Pool vs Waiting / Archive Queue */}
          {keys.length > 0 && (
            <div className="grid grid-cols-2 gap-1.5 p-1 rounded-xl bg-[var(--bg-subtle)] border border-[var(--border-subtle)]/70">
              <button
                type="button"
                onClick={() => setPoolTab('active')}
                className={`flex items-center justify-center gap-1.5 py-1.5 px-3 rounded-lg text-xs font-medium transition-all duration-150 ${
                  poolTab === 'active'
                    ? 'bg-[var(--bg-surface)] text-[var(--text-primary)] shadow-sm'
                    : 'text-[var(--text-muted)] hover:text-[var(--text-primary)]'
                }`}
              >
                <span>{copy.tabActivePool}</span>
                <span className="text-[11px] font-mono px-1.5 py-0.2 rounded-full bg-[#0C7FF2]/12 text-[#0C7FF2] dark:text-[#58A6FF]">
                  {activePoolKeys.length}
                </span>
              </button>
              <button
                type="button"
                onClick={() => setPoolTab('archived')}
                className={`flex items-center justify-center gap-1.5 py-1.5 px-3 rounded-lg text-xs font-medium transition-all duration-150 ${
                  poolTab === 'archived'
                    ? 'bg-[var(--bg-surface)] text-[var(--text-primary)] shadow-sm'
                    : 'text-[var(--text-muted)] hover:text-[var(--text-primary)]'
                }`}
              >
                <Archive size={12} className="text-violet-500" />
                <span>{copy.tabWaitingQueue}</span>
                <span className="text-[11px] font-mono px-1.5 py-0.2 rounded-full bg-violet-500/12 text-violet-700 dark:text-violet-300">
                  {archivedPoolKeys.length}
                </span>
              </button>
            </div>
          )}

          {keys.length > 0 && visibleKeys.length === 0 && (
            <div className="rounded-2xl border border-dashed border-[var(--border-subtle)] bg-[var(--bg-subtle)]/25 px-4 py-5 text-center text-xs text-[var(--text-muted)]">
              {poolTab === 'active' ? copy.emptyActivePool : copy.emptyWaitingQueue}
            </div>
          )}

          {visibleKeys.length > 0 && (
            <div className="space-y-2.5">
              {visibleKeys.map((slot) => {
                const badge = keyStatusMeta(slot);
                const slotPct =
                  slot.monthly_limit > 0
                    ? Math.min(100, Math.round((slot.monthly_used / slot.monthly_limit) * 100))
                    : 0;
                const dailyLimitVal = slot.daily_limit ?? 0;
                const dailyUsedVal = slot.daily_used ?? 0;
                const dailyPct =
                  dailyLimitVal > 0
                    ? Math.min(100, Math.round((dailyUsedVal / dailyLimitVal) * 100))
                    : 0;
                const isTestingThis = testingKeyId === slot.id;
                const isSyncingThis = syncingKeyId === slot.id;
                const provId = slot.provider || 'scraperapi';
                const provLabel = PROVIDER_LABELS[provId] || provId;
                const supportsSync = ZERO_CREDIT_PROVIDERS.has(provId);
                const isArchived = slot.status === 'archived';
                const remainingVal =
                  slot.remote_remaining !== undefined && slot.remote_remaining !== null
                    ? slot.remote_remaining
                    : Math.max(0, slot.monthly_limit - slot.monthly_used);
                const resetCountdown =
                  slot.reset_period && slot.reset_period !== 'manual'
                    ? formatRelativeCountdown(slot.next_reset_at)
                    : null;
                const unarchiveCountdown =
                  isArchived && slot.auto_unarchive_at && slot.auto_unarchive_at > Date.now()
                    ? formatRelativeCountdown(slot.auto_unarchive_at)
                    : null;
                const providerCaps = PROVIDER_CAPABILITIES[provId] || PROVIDER_CAPABILITIES.custom;
                const hasCustomScopes =
                  Array.isArray(slot.enabled_capabilities) &&
                  slot.enabled_capabilities.length > 0 &&
                  slot.enabled_capabilities.length < providerCaps.length;

                return (
                  <div
                    key={slot.id}
                    className={`rounded-2xl border bg-[var(--bg-subtle)]/35 p-3.5 space-y-2.5 transition-colors ${
                      slot.status === 'invalid_key'
                        ? 'border-red-500/35'
                        : isArchived
                          ? 'border-violet-500/30 bg-violet-500/[0.03]'
                          : 'border-[var(--border-subtle)]'
                    }`}
                  >
                    {/* Top Identity + Calm Status Pill */}
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <div className="min-w-0 flex flex-wrap items-center gap-1.5">
                        <span className="text-[10.5px] font-semibold px-2 py-0.5 rounded-md bg-[#0C7FF2]/12 text-[#0C7FF2] dark:text-[#58A6FF]">
                          {provLabel}
                        </span>
                        <span className="text-xs font-semibold text-[var(--text-primary)] truncate">
                          {slot.label}
                        </span>
                        <span className="text-[11px] font-mono text-[var(--text-muted)]">
                          {slot.key_masked}
                        </span>
                        {slot.priority && slot.priority > 0 ? (
                          <span className="text-[10px] font-mono px-1.5 py-0.5 rounded bg-[var(--bg-surface)] border border-[var(--border-subtle)] text-[var(--text-secondary)]">
                            P{slot.priority}
                          </span>
                        ) : null}
                      </div>
                      <span
                        className={`text-[11px] font-medium px-2.5 py-0.5 rounded-full border ${badge.cls}`}
                      >
                        {badge.label}
                      </span>
                    </div>

                    {/* Renewal, Auto-Swap & Per-Key Scope Badges */}
                    {(resetCountdown ||
                      unarchiveCountdown ||
                      slot.auto_unarchive_when_pool_exhausted ||
                      hasCustomScopes) && (
                      <div className="flex flex-wrap items-center gap-1.5">
                        {resetCountdown && (
                          <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-[10.5px] bg-[var(--bg-surface)] border border-[var(--border-subtle)] text-[var(--text-secondary)]">
                            <CalendarClock size={10} className="text-[#0C7FF2]" />
                            {copy.automation.periodLabels[slot.reset_period || 'monthly']} · {resetCountdown}
                          </span>
                        )}
                        {slot.auto_unarchive_when_pool_exhausted && (
                          <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-[10.5px] bg-amber-500/12 border border-amber-500/25 text-amber-700 dark:text-amber-300 font-medium">
                            <Zap size={10} />
                            {copy.autoSwapBadge}
                          </span>
                        )}
                        {unarchiveCountdown && (
                          <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-[10.5px] bg-violet-500/12 border border-violet-500/25 text-violet-700 dark:text-violet-300 font-medium">
                            <Clock size={10} />
                            {unarchiveCountdown}
                          </span>
                        )}
                        {hasCustomScopes && (
                          <span
                            title={(slot.enabled_capabilities || [])
                              .map((c) => copy.caps[c] || c)
                              .join(', ')}
                            className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-[10.5px] bg-[#0C7FF2]/10 border border-[#0C7FF2]/25 text-[#0C7FF2] dark:text-[#58A6FF] font-medium"
                          >
                            {copy.customScopesBadge(
                              slot.enabled_capabilities!.length,
                              providerCaps.length
                            )}
                            :{' '}
                            {slot.enabled_capabilities!
                              .slice(0, 3)
                              .map((c) => copy.caps[c] || c)
                              .join(', ')}
                            {slot.enabled_capabilities!.length > 3 ? '…' : ''}
                          </span>
                        )}
                      </div>
                    )}

                    {/* Monthly Progress + Remaining */}
                    <div className="space-y-1">
                      <div className="flex items-center justify-between text-[11px] font-mono text-[var(--text-muted)]">
                        <span>
                          {formatCredits(slot.monthly_used, slot.credits_unit)} /{' '}
                          {formatCredits(slot.monthly_limit, slot.credits_unit)} ·{' '}
                          {formatCredits(remainingVal, slot.credits_unit)} {copy.leftShort}
                        </span>
                        {slot.last_latency_ms > 0 && <span>{slot.last_latency_ms} ms</span>}
                      </div>
                      <div className="h-1.5 w-full rounded-full bg-[var(--border-subtle)] overflow-hidden">
                        <div
                          className={`h-full rounded-full transition-[width] duration-300 ${
                            isArchived
                              ? 'bg-violet-500'
                              : slot.status === 'quota_exceeded' || slotPct >= 85
                                ? 'bg-amber-500'
                                : 'bg-[#0C7FF2]'
                          }`}
                          style={{ width: `${Math.max(slot.monthly_used > 0 ? 4 : 0, slotPct)}%` }}
                        />
                      </div>
                    </div>

                    {/* Per-Key Daily Progress (when daily_limit > 0) */}
                    {dailyLimitVal > 0 && (
                      <div className="space-y-1">
                        <div className="text-[11px] text-[var(--text-muted)]">
                          {copy.todayProgress(dailyUsedVal, dailyLimitVal)}
                        </div>
                        <div className="h-1 w-full rounded-full bg-[var(--border-subtle)] overflow-hidden">
                          <div
                            className={`h-full rounded-full transition-[width] duration-300 ${
                              slot.is_daily_limit_reached || dailyPct >= 85
                                ? 'bg-amber-500'
                                : 'bg-emerald-500'
                            }`}
                            style={{ width: `${Math.max(dailyUsedVal > 0 ? 4 : 0, dailyPct)}%` }}
                          />
                        </div>
                      </div>
                    )}

                    {/* Inline Live Balance Feedback */}
                    {syncFeedbackByKey[slot.id] && (
                      <div className="text-[11px] font-medium text-emerald-600 dark:text-emerald-400">
                        {syncFeedbackByKey[slot.id]}
                      </div>
                    )}

                    {/* Error line ONLY for invalid_key (avoid quota spam) */}
                    {slot.last_error && slot.status === 'invalid_key' && (
                      <div className="text-[11px] text-red-600 dark:text-red-400 truncate">
                        {slot.last_error}
                      </div>
                    )}

                    {/* Spacious Icon-Only Action Toolbar */}
                    <div className="flex items-center justify-end gap-1 pt-1">
                      <button
                        type="button"
                        disabled={isSyncingThis}
                        onClick={() => handleSyncSingleKey(slot)}
                        title={copy.syncSingleTitle}
                        aria-label={copy.syncSingleTitle}
                        className={`p-2 rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-surface)] transition-colors ${
                          supportsSync
                            ? 'text-[#0C7FF2] dark:text-[#58A6FF] hover:bg-[var(--bg-subtle)]'
                            : 'text-[var(--text-muted)]/50 hover:text-[var(--text-muted)]'
                        }`}
                      >
                        <RefreshCw size={14} className={isSyncingThis ? 'animate-spin' : ''} />
                      </button>
                      <button
                        type="button"
                        disabled={saving || testingKeyId !== null}
                        onClick={() => handleTest(slot.id)}
                        title={copy.testTitle}
                        aria-label={copy.testTitle}
                        className="p-2 rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-surface)] text-[var(--text-secondary)] hover:text-[var(--text-primary)] hover:bg-[var(--bg-subtle)] transition-colors"
                      >
                        <Zap size={14} className={isTestingThis ? 'animate-pulse text-[#0C7FF2]' : ''} />
                      </button>
                      {!isArchived && (
                        <button
                          type="button"
                          disabled={saving}
                          onClick={() =>
                            applyUpdate(
                              { toggle_pause_key_id: slot.id },
                              slot.status === 'paused' ? copy.keyResumed : copy.keyPaused
                            )
                          }
                          title={slot.status === 'paused' ? copy.resumeTitle : copy.pauseTitle}
                          aria-label={slot.status === 'paused' ? copy.resumeTitle : copy.pauseTitle}
                          className={`p-2 rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-surface)] hover:bg-[var(--bg-subtle)] transition-colors ${
                            slot.status === 'paused'
                              ? 'text-emerald-600 dark:text-emerald-400'
                              : 'text-[var(--text-secondary)] hover:text-[var(--text-primary)]'
                          }`}
                        >
                          {slot.status === 'paused' ? <Play size={14} /> : <Pause size={14} />}
                        </button>
                      )}
                      <button
                        type="button"
                        disabled={saving}
                        onClick={() =>
                          applyUpdate(
                            isArchived
                              ? { unarchive_key_id: slot.id }
                              : { archive_key_id: slot.id },
                            isArchived ? copy.keyUnarchived : copy.keyArchived
                          )
                        }
                        title={isArchived ? copy.unarchiveTitle : copy.archiveTitle}
                        aria-label={isArchived ? copy.unarchiveTitle : copy.archiveTitle}
                        className="p-2 rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-surface)] text-violet-600 dark:text-violet-400 hover:bg-violet-500/10 transition-colors"
                      >
                        {isArchived ? <ArchiveRestore size={14} /> : <Archive size={14} />}
                      </button>
                      <button
                        type="button"
                        disabled={saving}
                        onClick={() => setEditingKeyId(slot.id)}
                        title={copy.editTitle}
                        aria-label={copy.editTitle}
                        className="p-2 rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-surface)] text-[#0C7FF2] dark:text-[#58A6FF] hover:bg-[var(--bg-subtle)] transition-colors"
                      >
                        <SlidersHorizontal size={14} />
                      </button>
                    </div>
                  </div>
                );
              })}
            </div>
          )}

          {/* Expandable Add Key Form */}
          {addOpen && (
            <div className="rounded-2xl border border-[#0C7FF2]/30 bg-[var(--bg-subtle)]/45 p-4 space-y-3">
              {/* Provider Selector */}
              <div className="space-y-1.5">
                <div className="text-[11px] font-medium text-[var(--text-muted)]">
                  {copy.providerLabel}
                </div>
                <div className="flex flex-wrap gap-1.5">
                  {PROVIDERS.map((p) => (
                    <button
                      key={p.id}
                      type="button"
                      onClick={() => handleProviderSelect(p.id)}
                      className={`px-2.5 py-1.5 rounded-lg border text-xs font-medium transition-colors ${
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

              {/* Monthly Limit Presets */}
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

              {/* Per-Key Daily Limit Presets + Input */}
              <div className="space-y-1.5">
                <div className="text-[11px] text-[var(--text-muted)]">{copy.dailyLimitLabel}</div>
                <div className="flex flex-wrap gap-1">
                  {DAILY_LIMIT_PRESETS.map((preset) => {
                    const selected = (Number.parseInt(dailyLimitInput, 10) || 0) === preset.value;
                    return (
                      <button
                        key={preset.value}
                        type="button"
                        onClick={() => setDailyLimitInput(String(preset.value))}
                        className={`px-2 py-1 rounded-lg border text-[11px] font-medium transition-colors ${
                          selected
                            ? 'border-[#0C7FF2] bg-[var(--accent-soft)] text-[#0C7FF2] dark:text-[#58A6FF]'
                            : 'border-[var(--border-subtle)] bg-[var(--bg-surface)] text-[var(--text-secondary)] hover:text-[var(--text-primary)]'
                        }`}
                      >
                        {preset.value === 0 ? copy.unlimited : preset.label}
                      </button>
                    );
                  })}
                </div>
                <input
                  type="number"
                  min={0}
                  max={1000000}
                  value={dailyLimitInput}
                  onChange={(e) => setDailyLimitInput(e.target.value)}
                  placeholder={copy.dailyLimitPlaceholder}
                  className="w-full rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-surface)] px-3 py-2 text-xs font-mono text-[var(--text-primary)] placeholder:text-[var(--text-muted)] focus:outline-none focus:border-[#0C7FF2]"
                />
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

              {/* Expandable Scopes, Renewal Schedule & Waiting Queue Automation */}
              <div className="pt-1">
                <button
                  type="button"
                  onClick={() => setAddAutomationOpen((v) => !v)}
                  className="w-full flex items-center justify-between px-3 py-2 rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-surface)] text-xs font-medium text-[var(--text-secondary)] hover:text-[var(--text-primary)] transition-colors"
                >
                  <span className="inline-flex items-center gap-2">
                    <CalendarClock size={13} className="text-[#0C7FF2]" />
                    {copy.configureAutomation}
                  </span>
                  {addAutomationOpen ? <ChevronUp size={14} /> : <ChevronDown size={14} />}
                </button>
                {addAutomationOpen && (
                  <div className="mt-2.5">
                    <GatewayAutomationSections
                      provider={providerInput}
                      state={addAutomation}
                      onChange={setAddAutomation}
                      caps={copy.caps}
                      labels={copy.automation}
                      showStartArchivedToggle
                    />
                  </div>
                )}
              </div>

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
                  : 'bg-amber-500/10 text-amber-700 dark:text-amber-300 border-amber-500/25'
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
              className={`text-xs px-3 py-2 rounded-xl ${
                notice.kind === 'ok'
                  ? 'bg-emerald-500/10 text-emerald-700 dark:text-emerald-300'
                  : notice.kind === 'info'
                    ? 'bg-[var(--bg-subtle)] text-[var(--text-secondary)]'
                    : 'bg-amber-500/10 text-amber-700 dark:text-amber-300'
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

              {/* Clean Optional Custom Endpoint (Empty by default, NO legacy scraperapi.to) */}
              <div className="space-y-1.5">
                <label className="text-xs font-medium text-[var(--text-secondary)]">
                  {copy.endpointTitle}
                </label>
                <p className="text-[11px] text-[var(--text-muted)]">{copy.endpointDesc}</p>
                <div className="flex flex-col sm:flex-row gap-2">
                  <input
                    type="url"
                    value={endpointDraft}
                    onChange={(e) => setEndpointDraft(e.target.value)}
                    placeholder={copy.customUrlPlaceholder}
                    className="flex-1 rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-surface)] px-3 py-1.5 text-xs font-mono text-[var(--text-primary)] placeholder:text-[var(--text-muted)] focus:outline-none focus:border-[#0C7FF2]"
                  />
                  <Button
                    variant="secondary"
                    size="sm"
                    disabled={saving}
                    onClick={() =>
                      applyUpdate(
                        { base_url: endpointDraft.trim() },
                        endpointDraft.trim() ? copy.urlSaved : copy.urlCleared
                      )
                    }
                  >
                    {copy.applyUrl}
                  </Button>
                  {(endpointDraft.trim() || config.base_url) && (
                    <Button
                      variant="secondary"
                      size="sm"
                      disabled={saving}
                      onClick={() => {
                        setEndpointDraft('');
                        applyUpdate({ base_url: '' }, copy.urlCleared);
                      }}
                    >
                      {copy.clearUrl}
                    </Button>
                  )}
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

      {/* Sleek "API açarı al" Modal */}
      {getKeyModalOpen && (
        <GetApiKeyModal
          lang={langKey}
          caps={copy.caps}
          labels={{
            title: copy.getApiKeyTitle,
            subtitle: copy.getApiKeySub,
            whereUsed: copy.whereUsed,
            zeroSyncBadge: copy.zeroSyncBadge,
            localCounterBadge: copy.localCounterBadge,
            copyLink: copy.copyLink,
            copied: copy.copied,
            openSite: copy.openSite,
          }}
          onClose={() => setGetKeyModalOpen(false)}
        />
      )}

      {/* Individual Per-Key Settings Modal */}
      {editingSlot && (
        <EditGatewayKeyModal
          slot={editingSlot}
          saving={saving}
          syncingThis={syncingKeyId === editingSlot.id}
          syncFeedback={syncFeedbackByKey[editingSlot.id] || null}
          caps={copy.caps}
          automationLabels={copy.automation}
          labels={{
            title: copy.editTitle,
            subtitle: copy.editSubtitle,
            providerLabel: copy.providerLabel,
            labelPlaceholder: copy.labelPlaceholder,
            customUrlPlaceholder: copy.customUrlPlaceholder,
            monthlyLimitLabel: copy.monthlyLimitLabel,
            monthlyLimitPlaceholder: copy.monthlyLimitPlaceholder,
            dailyLimitLabel: copy.dailyLimitLabel,
            dailyLimitPlaceholder: copy.dailyLimitPlaceholder,
            unlimited: copy.unlimited,
            priorityLabel: copy.priorityLabel,
            quickActions: copy.quickActions,
            syncBalance: copy.syncSingleTitle,
            reset: copy.reset,
            archive: copy.archiveTitle,
            unarchive: copy.unarchiveTitle,
            remove: copy.remove,
            cancel: copy.cancel,
            save: copy.save,
          }}
          onClose={() => setEditingKeyId(null)}
          onSyncBalance={() => handleSyncSingleKey(editingSlot)}
          onResetUsage={() => applyUpdate({ reset_key_id: editingSlot.id }, copy.keyReset)}
          onToggleArchive={() => {
            const id = editingSlot.id;
            const isArchived = editingSlot.status === 'archived';
            setEditingKeyId(null);
            applyUpdate(
              isArchived ? { unarchive_key_id: id } : { archive_key_id: id },
              isArchived ? copy.keyUnarchived : copy.keyArchived
            );
          }}
          onDelete={() => {
            const id = editingSlot.id;
            setEditingKeyId(null);
            applyUpdate({ remove_key_id: id }, copy.keyRemoved);
          }}
          onSave={(payload) => {
            const resolvedPlan = resolvePlanForLimit(payload.provider, payload.monthly_limit);
            applyUpdate(
              {
                update_key_plan: {
                  id: editingSlot.id,
                  plan: resolvedPlan,
                  monthly_limit: payload.monthly_limit,
                  daily_limit: payload.daily_limit,
                  label: payload.label,
                  priority: payload.priority,
                  provider: payload.provider,
                  base_url: payload.base_url,
                  enabled_capabilities: payload.enabled_capabilities,
                  clear_capability_filter: payload.clear_capability_filter,
                  reset_period: payload.reset_period,
                  reset_interval_days: payload.reset_interval_days,
                  reset_day_of_month: payload.reset_day_of_month,
                  auto_reactivate_on_reset: payload.auto_reactivate_on_reset,
                  auto_archive_on_exhausted: payload.auto_archive_on_exhausted,
                  auto_unarchive_on_reset: payload.auto_unarchive_on_reset,
                  auto_unarchive_at: payload.auto_unarchive_at,
                  auto_unarchive_when_pool_exhausted: payload.auto_unarchive_when_pool_exhausted,
                },
              },
              copy.keyUpdated
            );
            setEditingKeyId(null);
          }}
        />
      )}
    </section>
  );
};
