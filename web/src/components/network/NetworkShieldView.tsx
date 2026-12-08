import React, { useState, useEffect, useCallback, useMemo } from 'react';
import {
  NetworkShieldConfig,
  NetworkShieldMode,
  NetworkShieldStatus,
  NetworkTorStatus,
  TorBridgeMode,
  TorEngineSource,
} from '../../types';
import { api } from '../../api/client';
import { useI18n } from '../../i18n';
import { Button } from '../common/Button';
import {
  Shield,
  ShieldAlert,
  ShieldCheck,
  ShieldOff,
  RefreshCw,
  Activity,
  ChevronDown,
  ChevronUp,
  Plus,
  Trash2,
  CheckCircle2,
  XCircle,
  AlertTriangle,
  Globe,
  Server,
  Zap,
  Wifi,
  Lock,
  Play,
  Square,
  Eye,
  EyeOff,
  Sparkles,
  Power,
  Save,
} from 'lucide-react';

interface NetworkShieldViewProps {
  externalStatus?: NetworkShieldStatus | null;
  onStatusChanged?: (status: NetworkShieldStatus) => void;
  onBack?: () => void;
}

function maskIp(ip: string): string {
  const parts = ip.split('.');
  if (parts.length === 4) {
    return `${parts[0]}.${parts[1]}.•••.•••`;
  }
  if (ip.includes(':')) {
    const segs = ip.split(':');
    return `${segs.slice(0, 2).join(':')}:••••:••••`;
  }
  return '•••.•••.•••.•••';
}

export const NetworkShieldView: React.FC<NetworkShieldViewProps> = ({
  externalStatus,
  onStatusChanged,
}) => {
  const { language } = useI18n();
  const [status, setStatus] = useState<NetworkShieldStatus | null>(externalStatus || null);
  const [loading, setLoading] = useState(!externalStatus);
  const [busyAction, setBusyAction] = useState<string | null>(null);
  const [feedback, setFeedback] = useState<{ ok: boolean; text: string } | null>(null);
  const [advancedOpen, setAdvancedOpen] = useState(false);

  // Proxy pool inputs
  const [proxyInput, setProxyInput] = useState('');
  const [testingProxyId, setTestingProxyId] = useState<string | null>(null);

  // External Tor & bridge local draft inputs
  const [extHost, setExtHost] = useState('127.0.0.1');
  const [extPort, setExtPort] = useState('9050');
  const [bridgeLinesText, setBridgeLinesText] = useState('');

  const copy = useMemo(() => {
    if (language === 'az') {
      return {
        title: 'Şəbəkə Qalxanı',
        subtitle: 'Tətbiq daxili Tor və şəxsi proksi marşrutu — cihazın digər tətbiqlərinə toxunmadan',
        protected: 'Qorunur',
        blocked: 'Kill-Switch blokladı',
        connecting: 'Qoşulur',
        directLabel: 'Birbaşa bağlantı',
        newIp: 'Yeni IP',
        testBtn: 'Yoxla',
        exitIp: 'Çıxış IP',
        latency: 'Gecikmə',
        rotations: 'IP dəyişməsi',
        healthyProxies: 'Sağlam proksi',
        modeSection: 'Bağlantı rejimi',
        modes: {
          direct: { title: 'Birbaşa', desc: 'Normal şəbəkə — proksi və Tor olmadan' },
          tor: { title: 'Tor Qalxanı', desc: 'Avtomatik anonim marşrut, heç bir ayar lazım deyil' },
          proxy: { title: 'Şəxsi Proksi', desc: 'Öz SOCKS5 / HTTP proksi hovuzunuzdan istifadə' },
          smart: { title: 'Ağıllı Qalxan', desc: 'Əvvəl proksi hovuzu, problem olduqda avtomatik Tor' },
        },
        protectionsTitle: 'Qoruma ayarları',
        killSwitch: 'Kill-Switch (Sızma kilidi)',
        killSwitchDesc: 'Tor və ya proksi kəsildikdə Instagram trafikini dərhal blokla',
        autoRotate: 'Limitdə avtomatik IP dəyiş',
        autoRotateDesc: 'Instagram 429 / məhdudiyyət verdikdə növbəti sağlam IP-yə keç',
        stickySession: 'Sessiya qorunması (Sticky)',
        stickySessionDesc: 'Giriş edilmiş sessiya sorğularını Tor çıxışından qoru (checkpoint riskini azaldır)',
        advancedTitle: 'Ətraflı ayarlar',
        advancedDesc: 'Proksi hovuzu, Tor körpüləri, trafik əhatəsi və xarici Tor portu',
        proxyPoolTitle: 'Şəxsi Proksi Hovuzu',
        proxyPlaceholder: 'socks5://host:port\nhttp://user:pass@host:port',
        addProxies: 'Əlavə et',
        testAllProxies: 'Hamısını yoxla',
        saveAll: 'Yadda saxla',
        savedMsg: 'Şəbəkə Qalxanı ayarları yadda saxlandı',
        noProxies: 'Hələ proksi əlavə edilməyib.',
        activeTag: 'Aktiv',
        selectBtn: 'Seç',
        bridgesTitle: 'Tor Körpüləri (Senzura əleyhinə)',
        bridgeNone: 'Standart Tor',
        bridgeSnowflake: 'Snowflake (Avtomatik)',
        bridgeObfs4: 'Xüsusi obfs4',
        bridgeLinesPlaceholder: 'Bridge obfs4 1.2.3.4:443 FINGERPRINT cert=... iat-mode=0',
        saveBridges: 'Körpüləri yadda saxla',
        scopeTitle: 'Trafik marşrut əhatəsi',
        scopeApi: 'Instagram API və profil yoxlamaları',
        scopeWebview: 'Daxili brauzer və sessiya pəncərəsi',
        scopeMedia: 'Media və video endirmələri (söndürüləndə sürətli birbaşa)',
        scopeGateway: 'Relay Gateway və yeniləmə yoxlamaları',
        torEngineTitle: 'Tor Mühərriki Mənbəyi',
        torEmbedded: 'Daxili Tor mühərriki',
        torExternal: 'Xarici Tor / Orbot (127.0.0.1:9050)',
        saveExternal: 'Yadda saxla',
        startTor: 'Tor başlat',
        stopTor: 'Tor dayandır',
        torNotInstalled: 'Termux/sistemdə `tor` paketi tapılmadı (`pkg install tor`).',
        snowflakeMissing: '`snowflake-client` tapılmadı — standart Tor istifadə olunacaq.',
        obfs4Missing: '`lyrebird` / `obfs4proxy` tapılmadı.',
        unknown: 'Məlum deyil',
        localBypassNote: 'Yerli şəbəkə (127.0.0.1, localhost, LAN) həmişə birbaşa qalır.',
      };
    }
    if (language === 'ru') {
      return {
        title: 'Сетевой Щит',
        subtitle: 'Встроенный Tor и прокси-маршрут только для InstaLogger',
        protected: 'Защищено',
        blocked: 'Заблокировано Kill-Switch',
        connecting: 'Подключение',
        directLabel: 'Прямое соединение',
        newIp: 'Новый IP',
        testBtn: 'Проверить',
        exitIp: 'Выходной IP',
        latency: 'Задержка',
        rotations: 'Смены IP',
        healthyProxies: 'Рабочие прокси',
        modeSection: 'Режим подключения',
        modes: {
          direct: { title: 'Прямой', desc: 'Обычная сеть без прокси и Tor' },
          tor: { title: 'Tor Щит', desc: 'Автоматический анонимный маршрут без настроек' },
          proxy: { title: 'Личный прокси', desc: 'Ваш пул SOCKS5 / HTTP прокси' },
          smart: { title: 'Умный щит', desc: 'Сначала прокси, при сбое автоматически Tor' },
        },
        protectionsTitle: 'Параметры защиты',
        killSwitch: 'Kill-Switch (Защита от утечки)',
        killSwitchDesc: 'Мгновенно блокировать трафик при обрыве Tor или прокси',
        autoRotate: 'Авто-смена IP при лимите',
        autoRotateDesc: 'Переключать маршрут при 429 / ограничении Instagram',
        stickySession: 'Защита сессии (Sticky)',
        stickySessionDesc: 'Беречь сессионные запросы от частых смен Tor exit-узлов',
        advancedTitle: 'Расширенные настройки',
        advancedDesc: 'Пул прокси, мосты Tor, охват трафика и внешний Tor',
        proxyPoolTitle: 'Пул личных прокси',
        proxyPlaceholder: 'socks5://host:port\nhttp://user:pass@host:port',
        addProxies: 'Добавить',
        testAllProxies: 'Проверить все',
        saveAll: 'Сохранить',
        savedMsg: 'Настройки Сетевого Щита сохранены',
        noProxies: 'Прокси ещё не добавлены.',
        activeTag: 'Активен',
        selectBtn: 'Выбрать',
        bridgesTitle: 'Мосты Tor (Обход блокировок)',
        bridgeNone: 'Стандартный Tor',
        bridgeSnowflake: 'Snowflake (Авто)',
        bridgeObfs4: 'Свои obfs4',
        bridgeLinesPlaceholder: 'Bridge obfs4 1.2.3.4:443 FINGERPRINT cert=... iat-mode=0',
        saveBridges: 'Сохранить мосты',
        scopeTitle: 'Охват маршрутизации',
        scopeApi: 'Instagram API и проверки профилей',
        scopeWebview: 'Встроенный браузер и сессии',
        scopeMedia: 'Загрузка фото и видео (выкл = быстро напрямую)',
        scopeGateway: 'Relay Gateway и проверка обновлений',
        torEngineTitle: 'Источник движка Tor',
        torEmbedded: 'Встроенный Tor',
        torExternal: 'Внешний Tor / Orbot (127.0.0.1:9050)',
        saveExternal: 'Сохранить',
        startTor: 'Запустить Tor',
        stopTor: 'Остановить Tor',
        torNotInstalled: 'Пакет `tor` не найден в системе (`pkg install tor`).',
        snowflakeMissing: '`snowflake-client` не найден.',
        obfs4Missing: '`lyrebird` / `obfs4proxy` не найден.',
        unknown: 'Неизвестно',
        localBypassNote: 'Локальная сеть (127.0.0.1, localhost, LAN) всегда идет напрямую.',
      };
    }
    if (language === 'tr') {
      return {
        title: 'Ağ Kalkanı',
        subtitle: 'Yalnızca uygulama içi Tor ve kişisel proxy yönlendirmesi',
        protected: 'Korunuyor',
        blocked: 'Kill-Switch engelledi',
        connecting: 'Bağlanıyor',
        directLabel: 'Doğrudan bağlantı',
        newIp: 'Yeni IP',
        testBtn: 'Test Et',
        exitIp: 'Çıkış IP',
        latency: 'Gecikme',
        rotations: 'IP değişimi',
        healthyProxies: 'Sağlıklı proxy',
        modeSection: 'Bağlantı modu',
        modes: {
          direct: { title: 'Doğrudan', desc: 'Proxy ve Tor olmadan normal ağ' },
          tor: { title: 'Tor Kalkanı', desc: 'Ayar gerektirmeyen otomatik anonim rota' },
          proxy: { title: 'Kişisel Proxy', desc: 'Kendi SOCKS5 / HTTP proxy havuzunuz' },
          smart: { title: 'Akıllı Kalkan', desc: 'Önce proxy havuzu, hata olursa otomatik Tor' },
        },
        protectionsTitle: 'Koruma ayarları',
        killSwitch: 'Kill-Switch (Sızıntı kilidi)',
        killSwitchDesc: 'Tor veya proxy koptuğunda trafiği anında durdur',
        autoRotate: 'Limitte otomatik IP değiştir',
        autoRotateDesc: 'Instagram 429 verdiğinde sonraki sağlıklı rotaya geç',
        stickySession: 'Oturum koruması (Sticky)',
        stickySessionDesc: 'Girişli oturum isteklerini Tor çıkışından koru',
        advancedTitle: 'Gelişmiş ayarlar',
        advancedDesc: 'Proxy havuzu, Tor köprüleri, trafik kapsamı ve harici Tor',
        proxyPoolTitle: 'Kişisel Proxy Havuzu',
        proxyPlaceholder: 'socks5://host:port\nhttp://user:pass@host:port',
        addProxies: 'Ekle',
        testAllProxies: 'Tümünü test et',
        saveAll: 'Kaydet',
        savedMsg: 'Ağ Kalkanı ayarları kaydedildi',
        noProxies: 'Henüz proxy eklenmedi.',
        activeTag: 'Aktif',
        selectBtn: 'Seç',
        bridgesTitle: 'Tor Köprüleri (Sansür aşma)',
        bridgeNone: 'Standart Tor',
        bridgeSnowflake: 'Snowflake (Otomatik)',
        bridgeObfs4: 'Özel obfs4',
        bridgeLinesPlaceholder: 'Bridge obfs4 1.2.3.4:443 FINGERPRINT cert=... iat-mode=0',
        saveBridges: 'Köprüleri kaydet',
        scopeTitle: 'Trafik yönlendirme kapsamı',
        scopeApi: 'Instagram API ve profil kontrolleri',
        scopeWebview: 'Dahili tarayıcı ve oturumlar',
        scopeMedia: 'Medya ve video indirmeleri (kapalı = hızlı doğrudan)',
        scopeGateway: 'Relay Gateway ve güncelleme kontrolleri',
        torEngineTitle: 'Tor Motor Kaynağı',
        torEmbedded: 'Dahili Tor motoru',
        torExternal: 'Harici Tor / Orbot (127.0.0.1:9050)',
        saveExternal: 'Kaydet',
        startTor: 'Tor başlat',
        stopTor: 'Tor durdur',
        torNotInstalled: 'Sistemde `tor` paketi bulunamadı (`pkg install tor`).',
        snowflakeMissing: '`snowflake-client` bulunamadı.',
        obfs4Missing: '`lyrebird` / `obfs4proxy` bulunamadı.',
        unknown: 'Bilinmiyor',
        localBypassNote: 'Yerel ağ (127.0.0.1, localhost, LAN) her zaman doğrudan geçer.',
      };
    }
    return {
      title: 'Network Shield',
      subtitle: 'App-scoped Tor and personal proxy routing without touching other apps',
      protected: 'Protected',
      blocked: 'Kill-Switch Blocking',
      connecting: 'Connecting',
      directLabel: 'Direct connection',
      newIp: 'New IP',
      testBtn: 'Test Route',
      exitIp: 'Exit IP',
      latency: 'Latency',
      rotations: 'IP rotations',
      healthyProxies: 'Healthy proxies',
      modeSection: 'Connection mode',
      modes: {
        direct: { title: 'Direct', desc: 'Normal network without Tor or proxy' },
        tor: { title: 'Tor Shield', desc: 'Automatic anonymous routing with zero setup' },
        proxy: { title: 'Personal Proxy', desc: 'Route through your SOCKS5 / HTTP proxy pool' },
        smart: { title: 'Smart Shield', desc: 'Healthy proxy first, automatic Tor fallback' },
      },
      protectionsTitle: 'Protection controls',
      killSwitch: 'Kill-Switch (Fail-Closed)',
      killSwitchDesc: 'Block Instagram traffic immediately if Tor or proxy drops',
      autoRotate: 'Auto-Rotate on Rate Limit',
      autoRotateDesc: 'Switch to a fresh IP automatically when Instagram returns 429',
      stickySession: 'Sticky Session Protection',
      stickySessionDesc: 'Protect authenticated session requests from Tor exit churn',
      advancedTitle: 'Advanced settings',
      advancedDesc: 'Proxy pool, Tor bridges, traffic scope, and external Tor port',
      proxyPoolTitle: 'Personal Proxy Pool',
      proxyPlaceholder: 'socks5://host:port\nhttp://user:pass@host:port',
      addProxies: 'Add Proxies',
      testAllProxies: 'Test All',
      saveAll: 'Save',
      savedMsg: 'Network Shield settings saved',
      noProxies: 'No personal proxies added yet.',
      activeTag: 'Active',
      selectBtn: 'Use',
      bridgesTitle: 'Tor Bridges (Anti-Censorship)',
      bridgeNone: 'Standard Tor',
      bridgeSnowflake: 'Snowflake (Built-in)',
      bridgeObfs4: 'Custom obfs4',
      bridgeLinesPlaceholder: 'Bridge obfs4 1.2.3.4:443 FINGERPRINT cert=... iat-mode=0',
      saveBridges: 'Save Bridges',
      scopeTitle: 'Traffic routing scope',
      scopeApi: 'Instagram API & profile checks',
      scopeWebview: 'Built-in browser & session login',
      scopeMedia: 'Media & video downloads (off = fast direct CDN)',
      scopeGateway: 'Relay Gateway & update checks',
      torEngineTitle: 'Tor Engine Source',
      torEmbedded: 'Built-in Tor engine',
      torExternal: 'External Tor / Orbot (127.0.0.1:9050)',
      saveExternal: 'Save',
      startTor: 'Start Tor',
      stopTor: 'Stop Tor',
      torNotInstalled: 'System `tor` binary not found (`pkg install tor`).',
      snowflakeMissing: '`snowflake-client` binary not installed.',
      obfs4Missing: '`lyrebird` / `obfs4proxy` binary not installed.',
      unknown: 'Unknown',
      localBypassNote: 'Local network (127.0.0.1, localhost, LAN) always bypasses the shield.',
    };
  }, [language]);

  const applyStatus = useCallback(
    (next: NetworkShieldStatus) => {
      setStatus(next);
      setExtHost(next.config.external_tor_host || '127.0.0.1');
      setExtPort(String(next.config.external_tor_port || 9050));
      setBridgeLinesText((next.config.custom_bridge_lines || []).join('\n'));
      onStatusChanged?.(next);
    },
    [onStatusChanged]
  );

  const fetchStatus = useCallback(async () => {
    try {
      const next = await api.getNetworkStatus();
      applyStatus(next);
    } catch (e: any) {
      setFeedback({ ok: false, text: e?.message || 'Failed to load Network Shield status' });
    } finally {
      setLoading(false);
    }
  }, [applyStatus]);

  useEffect(() => {
    fetchStatus();
  }, [fetchStatus]);

  useEffect(() => {
    if (externalStatus) {
      applyStatus(externalStatus);
      setLoading(false);
    }
  }, [externalStatus, applyStatus]);

  // Poll while Tor is bootstrapping so progress bar animates smoothly even without WS
  useEffect(() => {
    const torState = status?.tor?.state;
    if (torState !== 'starting' && torState !== 'bootstrapping') return;
    const id = window.setInterval(() => {
      api
        .getNetworkStatus()
        .then(applyStatus)
        .catch(() => {});
    }, 1500);
    return () => window.clearInterval(id);
  }, [status?.tor?.state, applyStatus]);

  const saveConfig = async (mutator: (cfg: NetworkShieldConfig) => NetworkShieldConfig, actionKey: string) => {
    if (!status) return;
    setBusyAction(actionKey);
    setFeedback(null);
    try {
      const nextCfg = mutator({
        ...status.config,
        routing_scope: { ...status.config.routing_scope },
        custom_bridge_lines: [...(status.config.custom_bridge_lines || [])],
      });
      const updated = await api.updateNetworkConfig(nextCfg);
      applyStatus(updated);
    } catch (e: any) {
      setFeedback({ ok: false, text: e?.message || 'Update failed' });
    } finally {
      setBusyAction(null);
    }
  };

  const handleRotate = async () => {
    setBusyAction('rotate');
    setFeedback(null);
    try {
      const res = await api.rotateNetworkIp();
      applyStatus(res.status);
      setFeedback({
        ok: res.ok,
        text: res.ok
          ? `${res.probe.route_label} • ${res.probe.exit_ip || copy.unknown} (${res.probe.latency_ms}ms)`
          : res.probe.error_message || 'Rotation failed',
      });
    } catch (e: any) {
      setFeedback({ ok: false, text: e?.message || 'Rotation failed' });
    } finally {
      setBusyAction(null);
    }
  };

  const handleTest = async () => {
    setBusyAction('test');
    setFeedback(null);
    try {
      const res = await api.testNetworkRoute();
      applyStatus(res.status);
      setFeedback({
        ok: res.ok,
        text: res.ok
          ? `${res.probe.route_label} • ${res.probe.exit_ip || copy.unknown}${res.probe.exit_country ? ` (${res.probe.exit_country})` : ''} • ${res.probe.latency_ms}ms`
          : res.probe.error_message || 'Route probe failed',
      });
    } catch (e: any) {
      setFeedback({ ok: false, text: e?.message || 'Route test failed' });
    } finally {
      setBusyAction(null);
    }
  };

  const handleAddProxies = async () => {
    const trimmed = proxyInput.trim();
    if (!trimmed) return;
    setBusyAction('add_proxies');
    setFeedback(null);
    try {
      const res = await api.addNetworkProxies(trimmed);
      applyStatus(res.status);
      if (res.added_count > 0) {
        setProxyInput('');
      }
      const errSuffix = res.errors.length > 0 ? ` (${res.errors.length} invalid)` : '';
      setFeedback({
        ok: res.added_count > 0,
        text: `+${res.added_count} proxy${errSuffix}`,
      });
    } catch (e: any) {
      setFeedback({ ok: false, text: e?.message || 'Failed to add proxies' });
    } finally {
      setBusyAction(null);
    }
  };

  const handleTestProxy = async (id: string) => {
    setTestingProxyId(id);
    setFeedback(null);
    try {
      const res = await api.testNetworkProxy(id);
      applyStatus(res.status);
      setFeedback({
        ok: res.ok,
        text: res.ok
          ? `${res.probe.exit_ip || copy.unknown} • ${res.probe.latency_ms}ms`
          : res.probe.error_message || 'Proxy unreachable',
      });
    } catch (e: any) {
      setFeedback({ ok: false, text: e?.message || 'Proxy test failed' });
    } finally {
      setTestingProxyId(null);
    }
  };

  const handleToggleProxy = async (id: string) => {
    try {
      const res = await api.toggleNetworkProxy(id);
      applyStatus(res.status);
    } catch (e: any) {
      setFeedback({ ok: false, text: e?.message || 'Failed to toggle proxy' });
    }
  };

  const handleSelectProxy = async (id: string) => {
    try {
      const updated = await api.selectNetworkProxy(id);
      applyStatus(updated);
    } catch (e: any) {
      setFeedback({ ok: false, text: e?.message || 'Failed to select proxy' });
    }
  };

  const handleDeleteProxy = async (id: string) => {
    try {
      const updated = await api.deleteNetworkProxy(id);
      applyStatus(updated);
    } catch (e: any) {
      setFeedback({ ok: false, text: e?.message || 'Failed to delete proxy' });
    }
  };

  const handleTorToggle = async (start: boolean) => {
    setBusyAction('tor');
    setFeedback(null);
    try {
      const updated = start ? await api.startNetworkTor() : await api.stopNetworkTor();
      applyStatus(updated);
    } catch (e: any) {
      setFeedback({ ok: false, text: e?.message || 'Tor action failed' });
    } finally {
      setBusyAction(null);
    }
  };

  const handleSaveAll = async () => {
    if (!status) return;
    setBusyAction('save_all');
    setFeedback(null);
    try {
      const updated = await api.updateNetworkConfig({
        ...status.config,
        routing_scope: { ...status.config.routing_scope },
        external_tor_host: extHost.trim() || '127.0.0.1',
        external_tor_port: Math.min(65535, Math.max(1, parseInt(extPort, 10) || 9050)),
        custom_bridge_lines: bridgeLinesText
          .split('\n')
          .map((l) => l.trim())
          .filter(Boolean),
      });
      applyStatus(updated);
      setFeedback({ ok: true, text: copy.savedMsg });
    } catch (e: any) {
      setFeedback({ ok: false, text: e?.message || 'Save failed' });
    } finally {
      setBusyAction(null);
    }
  };

  const handleTestAllProxies = async () => {
    if (!status || status.proxies.length === 0) return;
    setBusyAction('test_all');
    setFeedback(null);
    let healthy = 0;
    try {
      for (const proxy of status.proxies) {
        setTestingProxyId(proxy.id);
        try {
          const res = await api.testNetworkProxy(proxy.id);
          applyStatus(res.status);
          if (res.ok) healthy += 1;
        } catch {
          // continue testing remaining nodes
        }
      }
      setFeedback({
        ok: healthy > 0,
        text: `${copy.healthyProxies}: ${healthy} / ${status.proxies.length}`,
      });
    } finally {
      setTestingProxyId(null);
      setBusyAction(null);
    }
  };

  if (loading || !status) {
    return (
      <div className="max-w-5xl mx-auto px-4 sm:px-6 py-6 sm:py-8">
        <div className="h-44 rounded-2xl bg-[var(--bg-surface)] border border-[var(--border-subtle)] animate-pulse" />
      </div>
    );
  }

  const cfg = status.config;
  const tor: NetworkTorStatus = status.tor;
  const isDirect = cfg.mode === 'direct';
  const isBlocked = status.kill_switch_blocking;
  const isConnecting =
    !isDirect &&
    (tor.state === 'starting' || tor.state === 'bootstrapping') &&
    (cfg.mode === 'tor' || (cfg.mode === 'smart' && status.healthy_proxy_count === 0));

  const heroTone = isBlocked
    ? {
        border: 'border-rose-500/40',
        badgeBg: 'bg-rose-500/15 text-rose-600 dark:text-[#f87171]',
        iconBg: 'bg-rose-500/15 text-rose-500',
        Icon: ShieldAlert,
        label: copy.blocked,
      }
    : isDirect
    ? {
        border: 'border-[var(--border-subtle)]',
        badgeBg: 'bg-[var(--bg-subtle)] text-[var(--text-secondary)]',
        iconBg: 'bg-[var(--bg-subtle)] text-[var(--text-muted)]',
        Icon: ShieldOff,
        label: copy.directLabel,
      }
    : isConnecting
    ? {
        border: 'border-amber-500/40',
        badgeBg: 'bg-amber-500/15 text-amber-700 dark:text-amber-400',
        iconBg: 'bg-amber-500/15 text-amber-500',
        Icon: Shield,
        label: `${copy.connecting} (${tor.bootstrap_percent}%)`,
      }
    : {
        border: 'border-emerald-500/35',
        badgeBg: 'bg-emerald-500/15 text-emerald-700 dark:text-[#4cc38a]',
        iconBg: 'bg-emerald-500/15 text-emerald-500',
        Icon: ShieldCheck,
        label: copy.protected,
      };

  const HeroIcon = heroTone.Icon;
  const displayIp = status.exit_ip
    ? cfg.mask_exit_ip
      ? maskIp(status.exit_ip)
      : status.exit_ip
    : copy.unknown;

  const modeCards: Array<{
    id: NetworkShieldMode;
    title: string;
    desc: string;
    Icon: React.ComponentType<{ size?: number; strokeWidth?: number; className?: string }>;
  }> = [
    { id: 'direct', title: copy.modes.direct.title, desc: copy.modes.direct.desc, Icon: Wifi },
    { id: 'tor', title: copy.modes.tor.title, desc: copy.modes.tor.desc, Icon: Globe },
    { id: 'proxy', title: copy.modes.proxy.title, desc: copy.modes.proxy.desc, Icon: Server },
    { id: 'smart', title: copy.modes.smart.title, desc: copy.modes.smart.desc, Icon: Sparkles },
  ];

  return (
    <div className="max-w-5xl mx-auto px-4 sm:px-6 py-6 sm:py-8 space-y-6">
      {/* Page Header */}
      <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-3">
        <div>
          <h1 className="text-xl sm:text-2xl font-semibold tracking-tight text-[var(--text-primary)] flex items-center gap-2.5">
            <Shield size={22} strokeWidth={1.7} className="text-[var(--accent)]" />
            <span>{copy.title}</span>
          </h1>
          <p className="text-xs sm:text-sm text-[var(--text-secondary)] mt-1">{copy.subtitle}</p>
        </div>
        <div className="shrink-0">
          <Button
            variant="primary"
            size="sm"
            disabled={busyAction !== null}
            loading={busyAction === 'save_all'}
            icon={<Save size={14} strokeWidth={1.7} />}
            onClick={handleSaveAll}
          >
            {copy.saveAll}
          </Button>
        </div>
      </div>

      {/* Feedback Banner */}
      {feedback && (
        <div
          className={`px-4 py-3 rounded-xl border text-xs font-medium flex items-center gap-2.5 ${
            feedback.ok
              ? 'bg-emerald-500/10 border-emerald-500/30 text-emerald-700 dark:text-[#4cc38a]'
              : 'bg-rose-500/10 border-rose-500/30 text-rose-600 dark:text-[#f87171]'
          }`}
        >
          {feedback.ok ? <CheckCircle2 size={15} /> : <AlertTriangle size={15} />}
          <span className="flex-1 break-words">{feedback.text}</span>
        </div>
      )}

      {/* Hero Status Card */}
      <section
        className={`bg-[var(--bg-surface)] rounded-2xl border ${heroTone.border} shadow-[var(--shadow-card)] p-5 sm:p-6 space-y-5`}
      >
        <div className="flex flex-col md:flex-row md:items-center justify-between gap-4">
          <div className="flex items-start gap-3.5 min-w-0">
            <div
              className={`w-12 h-12 rounded-2xl flex items-center justify-center shrink-0 ${heroTone.iconBg}`}
            >
              <HeroIcon size={24} strokeWidth={1.7} />
            </div>
            <div className="min-w-0 space-y-1">
              <div className="flex flex-wrap items-center gap-2">
                <span className={`px-2.5 py-0.5 rounded-full text-xs font-medium ${heroTone.badgeBg}`}>
                  {heroTone.label}
                </span>
                <span className="text-xs font-mono text-[var(--text-muted)] truncate">
                  {status.active_route_label}
                </span>
              </div>
              <div className="flex items-center gap-2">
                <span className="text-lg sm:text-xl font-semibold font-mono tabular-nums text-[var(--text-primary)]">
                  {displayIp}
                </span>
                {status.exit_country && (
                  <span className="px-2 py-0.5 rounded-md bg-[var(--bg-subtle)] text-[11px] font-medium text-[var(--text-secondary)]">
                    {status.exit_country}
                  </span>
                )}
                {status.exit_ip && (
                  <button
                    type="button"
                    onClick={() =>
                      saveConfig((c) => ({ ...c, mask_exit_ip: !c.mask_exit_ip }), 'mask')
                    }
                    className="w-7 h-7 rounded-lg flex items-center justify-center text-[var(--text-muted)] hover:text-[var(--text-primary)] hover:bg-[var(--bg-subtle)] transition-colors"
                    title={cfg.mask_exit_ip ? 'Show IP' : 'Mask IP'}
                    aria-label={cfg.mask_exit_ip ? 'Show IP' : 'Mask IP'}
                  >
                    {cfg.mask_exit_ip ? <Eye size={14} /> : <EyeOff size={14} />}
                  </button>
                )}
              </div>
            </div>
          </div>

          <div className="flex flex-wrap items-center gap-2 shrink-0">
            <Button
              variant="primary"
              size="md"
              disabled={busyAction !== null || isDirect}
              loading={busyAction === 'rotate'}
              icon={<RefreshCw size={15} strokeWidth={1.7} />}
              onClick={handleRotate}
            >
              {copy.newIp}
            </Button>
            <Button
              variant="secondary"
              size="md"
              disabled={busyAction !== null}
              loading={busyAction === 'test'}
              icon={<Activity size={15} strokeWidth={1.7} />}
              onClick={handleTest}
            >
              {copy.testBtn}
            </Button>
          </div>
        </div>

        {/* Live Tor Bootstrap Bar */}
        {(tor.state === 'starting' || tor.state === 'bootstrapping') && (
          <div className="space-y-1.5">
            <div className="flex items-center justify-between text-xs text-[var(--text-secondary)]">
              <span className="truncate">{tor.summary || copy.connecting}</span>
              <span className="font-mono tabular-nums">{tor.bootstrap_percent}%</span>
            </div>
            <div className="h-2 rounded-full bg-[var(--bg-subtle)] overflow-hidden">
              <div
                className="h-full bg-amber-500 transition-all duration-300"
                style={{ width: `${Math.max(6, tor.bootstrap_percent)}%` }}
              />
            </div>
          </div>
        )}

        {tor.state === 'error' && tor.error_message && (
          <div className="px-3.5 py-2.5 rounded-xl bg-rose-500/10 border border-rose-500/25 text-xs text-rose-600 dark:text-[#f87171] flex items-center gap-2">
            <XCircle size={14} className="shrink-0" />
            <span className="break-words">{tor.error_message}</span>
          </div>
        )}

        {/* Quick Metrics Strip */}
        <div className="grid grid-cols-2 sm:grid-cols-4 gap-3 pt-1">
          <div className="rounded-xl bg-[var(--bg-subtle)] border border-[var(--border-subtle)] px-3.5 py-2.5">
            <div className="text-[11px] text-[var(--text-muted)]">{copy.exitIp}</div>
            <div className="text-xs font-mono font-medium text-[var(--text-primary)] mt-0.5 truncate">
              {displayIp}
            </div>
          </div>
          <div className="rounded-xl bg-[var(--bg-subtle)] border border-[var(--border-subtle)] px-3.5 py-2.5">
            <div className="text-[11px] text-[var(--text-muted)]">{copy.latency}</div>
            <div className="text-xs font-mono font-medium tabular-nums text-[var(--text-primary)] mt-0.5">
              {status.latency_ms > 0 ? `${status.latency_ms} ms` : '—'}
            </div>
          </div>
          <div className="rounded-xl bg-[var(--bg-subtle)] border border-[var(--border-subtle)] px-3.5 py-2.5">
            <div className="text-[11px] text-[var(--text-muted)]">{copy.healthyProxies}</div>
            <div className="text-xs font-mono font-medium tabular-nums text-[var(--text-primary)] mt-0.5">
              {status.healthy_proxy_count} / {status.proxies.length}
            </div>
          </div>
          <div className="rounded-xl bg-[var(--bg-subtle)] border border-[var(--border-subtle)] px-3.5 py-2.5">
            <div className="text-[11px] text-[var(--text-muted)]">{copy.rotations}</div>
            <div className="text-xs font-mono font-medium tabular-nums text-[var(--text-primary)] mt-0.5">
              {status.total_rotations}
            </div>
          </div>
        </div>
      </section>

      {/* 4 Mode Cards */}
      <section className="space-y-3">
        <h2 className="text-sm font-semibold text-[var(--text-primary)]">{copy.modeSection}</h2>
        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-3">
          {modeCards.map(({ id, title, desc, Icon }) => {
            const selected = cfg.mode === id;
            return (
              <button
                key={id}
                type="button"
                disabled={busyAction !== null}
                onClick={() => saveConfig((c) => ({ ...c, mode: id }), `mode-${id}`)}
                className={`h-full flex flex-col justify-between text-left p-4 rounded-2xl border transition-all duration-150 gap-2.5 ${
                  selected
                    ? 'bg-[var(--accent-soft)] border-[var(--accent)] shadow-sm'
                    : 'bg-[var(--bg-surface)] border-[var(--border-subtle)] hover:border-[var(--border-strong)] hover:bg-[var(--bg-subtle)]'
                }`}
              >
                <div className="flex items-center justify-between w-full">
                  <div
                    className={`w-9 h-9 rounded-xl flex items-center justify-center ${
                      selected
                        ? 'bg-[var(--accent)] text-white'
                        : 'bg-[var(--bg-subtle)] text-[var(--text-secondary)]'
                    }`}
                  >
                    <Icon size={17} strokeWidth={1.7} />
                  </div>
                  {selected && (
                    <span className="w-2.5 h-2.5 rounded-full bg-[var(--accent)]" />
                  )}
                </div>
                <div>
                  <div className="text-sm font-semibold text-[var(--text-primary)]">{title}</div>
                  <p className="text-xs text-[var(--text-secondary)] mt-0.5 leading-relaxed">
                    {desc}
                  </p>
                </div>
              </button>
            );
          })}
        </div>
      </section>

      {/* 3 Essential Protection Toggles */}
      <section className="bg-[var(--bg-surface)] rounded-2xl border border-[var(--border-subtle)] divide-y divide-[var(--border-subtle)] overflow-hidden">
        <div className="px-5 py-3.5">
          <h2 className="text-sm font-semibold text-[var(--text-primary)]">
            {copy.protectionsTitle}
          </h2>
        </div>

        <ToggleRow
          icon={<Lock size={16} strokeWidth={1.7} className="text-rose-500" />}
          title={copy.killSwitch}
          description={copy.killSwitchDesc}
          checked={cfg.kill_switch_enabled}
          disabled={busyAction !== null}
          onChange={(v) => saveConfig((c) => ({ ...c, kill_switch_enabled: v }), 'ks')}
        />
        <ToggleRow
          icon={<Zap size={16} strokeWidth={1.7} className="text-amber-500" />}
          title={copy.autoRotate}
          description={copy.autoRotateDesc}
          checked={cfg.auto_rotate_on_rate_limit}
          disabled={busyAction !== null}
          onChange={(v) => saveConfig((c) => ({ ...c, auto_rotate_on_rate_limit: v }), 'rot')}
        />
        <ToggleRow
          icon={<ShieldCheck size={16} strokeWidth={1.7} className="text-emerald-500" />}
          title={copy.stickySession}
          description={copy.stickySessionDesc}
          checked={cfg.sticky_session_protection}
          disabled={busyAction !== null}
          onChange={(v) =>
            saveConfig((c) => ({ ...c, sticky_session_protection: v }), 'sticky')
          }
        />
      </section>

      {/* Collapsible Advanced Settings */}
      <section className="bg-[var(--bg-surface)] rounded-2xl border border-[var(--border-subtle)] overflow-hidden">
        <button
          type="button"
          onClick={() => setAdvancedOpen((v) => !v)}
          className="w-full px-5 py-4 flex items-center justify-between gap-3 text-left hover:bg-[var(--bg-subtle)] transition-colors"
        >
          <div>
            <div className="text-sm font-semibold text-[var(--text-primary)]">
              {copy.advancedTitle}
            </div>
            <div className="text-xs text-[var(--text-secondary)] mt-0.5">{copy.advancedDesc}</div>
          </div>
          {advancedOpen ? (
            <ChevronUp size={18} className="text-[var(--text-muted)] shrink-0" />
          ) : (
            <ChevronDown size={18} className="text-[var(--text-muted)] shrink-0" />
          )}
        </button>

        {advancedOpen && (
          <div className="border-t border-[var(--border-subtle)] p-5 space-y-6">
            {/* 1. Proxy Pool */}
            <div className="space-y-3">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <h3 className="text-xs font-semibold uppercase tracking-wider text-[var(--text-muted)]">
                  {copy.proxyPoolTitle}
                </h3>
                {status.proxies.length > 0 && (
                  <Button
                    variant="secondary"
                    size="sm"
                    disabled={busyAction !== null}
                    loading={busyAction === 'test_all'}
                    icon={<Activity size={13} />}
                    onClick={handleTestAllProxies}
                  >
                    {copy.testAllProxies}
                  </Button>
                )}
              </div>

              <div className="space-y-2">
                <textarea
                  rows={2}
                  value={proxyInput}
                  onChange={(e) => setProxyInput(e.target.value)}
                  placeholder={copy.proxyPlaceholder}
                  className="w-full rounded-xl bg-[var(--bg-canvas)] border border-[var(--border-subtle)] focus:border-[var(--accent)] px-3.5 py-2.5 text-xs font-mono text-[var(--text-primary)] placeholder:text-[var(--text-muted)] focus:outline-none"
                />
                <div className="flex justify-end">
                  <Button
                    variant="primary"
                    size="sm"
                    disabled={!proxyInput.trim() || busyAction !== null}
                    loading={busyAction === 'add_proxies'}
                    icon={<Plus size={14} />}
                    onClick={handleAddProxies}
                  >
                    {copy.addProxies}
                  </Button>
                </div>
              </div>

              {status.proxies.length === 0 ? (
                <p className="text-xs text-[var(--text-muted)] py-2">{copy.noProxies}</p>
              ) : (
                <div className="space-y-2">
                  {status.proxies.map((proxy) => {
                    const isActive = status.active_proxy_id === proxy.id;
                    const statusColor =
                      proxy.status === 'healthy'
                        ? 'bg-emerald-500'
                        : proxy.status === 'degraded'
                        ? 'bg-amber-500'
                        : proxy.status === 'offline'
                        ? 'bg-rose-500'
                        : 'bg-[var(--text-muted)]';
                    return (
                      <div
                        key={proxy.id}
                        className={`rounded-xl border px-3.5 py-3 flex flex-col sm:flex-row sm:items-center justify-between gap-3 ${
                          isActive
                            ? 'border-[var(--accent)] bg-[var(--accent-soft)]'
                            : 'border-[var(--border-subtle)] bg-[var(--bg-canvas)]'
                        }`}
                      >
                        <div className="min-w-0 space-y-0.5">
                          <div className="flex items-center gap-2">
                            <span className={`w-2 h-2 rounded-full shrink-0 ${statusColor}`} />
                            <span className="text-xs font-mono font-medium text-[var(--text-primary)] truncate">
                              {proxy.safe_uri}
                            </span>
                            {isActive && (
                              <span className="px-1.5 py-0.5 rounded bg-[var(--accent)] text-white text-[10px] font-medium">
                                {copy.activeTag}
                              </span>
                            )}
                            {proxy.has_auth && (
                              <span className="px-1.5 py-0.5 rounded bg-[var(--bg-subtle)] text-[10px] text-[var(--text-muted)]">
                                AUTH
                              </span>
                            )}
                          </div>
                          <div className="text-[11px] font-mono text-[var(--text-muted)] flex flex-wrap items-center gap-2.5">
                            <span>{proxy.status}</span>
                            {proxy.latency_ms > 0 && <span>{proxy.latency_ms}ms</span>}
                            {proxy.exit_ip && (
                              <span>
                                {cfg.mask_exit_ip ? maskIp(proxy.exit_ip) : proxy.exit_ip}
                                {proxy.exit_country ? ` (${proxy.exit_country})` : ''}
                              </span>
                            )}
                          </div>
                        </div>

                        <div className="flex items-center gap-1.5 shrink-0">
                          <button
                            type="button"
                            onClick={() => handleToggleProxy(proxy.id)}
                            title={proxy.enabled ? 'Disable' : 'Enable'}
                            className={`h-8 px-2.5 rounded-lg border text-xs inline-flex items-center gap-1 transition-colors ${
                              proxy.enabled
                                ? 'bg-emerald-500/10 border-emerald-500/30 text-emerald-700 dark:text-[#4cc38a]'
                                : 'bg-[var(--bg-subtle)] border-[var(--border-subtle)] text-[var(--text-muted)]'
                            }`}
                          >
                            <Power size={13} />
                          </button>
                          <button
                            type="button"
                            disabled={!proxy.enabled || isActive}
                            onClick={() => handleSelectProxy(proxy.id)}
                            className="h-8 px-2.5 rounded-lg border border-[var(--border-subtle)] bg-[var(--bg-surface)] hover:bg-[var(--bg-subtle)] disabled:opacity-40 text-xs text-[var(--text-primary)] transition-colors"
                          >
                            {copy.selectBtn}
                          </button>
                          <button
                            type="button"
                            disabled={testingProxyId === proxy.id}
                            onClick={() => handleTestProxy(proxy.id)}
                            className="h-8 px-2.5 rounded-lg border border-[var(--border-subtle)] bg-[var(--bg-surface)] hover:bg-[var(--bg-subtle)] text-xs text-[var(--text-secondary)] inline-flex items-center gap-1 transition-colors"
                          >
                            <Activity
                              size={13}
                              className={testingProxyId === proxy.id ? 'animate-spin' : ''}
                            />
                          </button>
                          <button
                            type="button"
                            onClick={() => handleDeleteProxy(proxy.id)}
                            aria-label="Delete proxy"
                            className="h-8 w-8 rounded-lg border border-rose-500/25 bg-rose-500/10 hover:bg-rose-500/20 text-rose-500 inline-flex items-center justify-center transition-colors"
                          >
                            <Trash2 size={13} />
                          </button>
                        </div>
                      </div>
                    );
                  })}
                </div>
              )}
            </div>

            {/* 2. Tor Bridges */}
            <div className="space-y-3 pt-4 border-t border-[var(--border-subtle)]">
              <h3 className="text-xs font-semibold uppercase tracking-wider text-[var(--text-muted)]">
                {copy.bridgesTitle}
              </h3>

              <div className="flex flex-wrap gap-2">
                {(
                  [
                    ['none', copy.bridgeNone],
                    ['snowflake', copy.bridgeSnowflake],
                    ['obfs4', copy.bridgeObfs4],
                  ] as Array<[TorBridgeMode, string]>
                ).map(([bMode, label]) => {
                  const active = cfg.tor_bridge_mode === bMode;
                  return (
                    <button
                      key={bMode}
                      type="button"
                      disabled={busyAction !== null}
                      onClick={() =>
                        saveConfig((c) => ({ ...c, tor_bridge_mode: bMode }), `bridge-${bMode}`)
                      }
                      className={`h-9 px-3.5 rounded-xl border text-xs font-medium transition-colors ${
                        active
                          ? 'bg-[var(--accent)] text-white border-[var(--accent)]'
                          : 'bg-[var(--bg-canvas)] text-[var(--text-secondary)] border-[var(--border-subtle)] hover:text-[var(--text-primary)]'
                      }`}
                    >
                      {label}
                    </button>
                  );
                })}
              </div>

              {cfg.tor_bridge_mode === 'snowflake' && !status.snowflake_installed && (
                <p className="text-xs text-amber-600 dark:text-amber-400">{copy.snowflakeMissing}</p>
              )}
              {cfg.tor_bridge_mode === 'obfs4' && !status.obfs4_installed && (
                <p className="text-xs text-amber-600 dark:text-amber-400">{copy.obfs4Missing}</p>
              )}

              {cfg.tor_bridge_mode === 'obfs4' && (
                <div className="space-y-2">
                  <textarea
                    rows={3}
                    value={bridgeLinesText}
                    onChange={(e) => setBridgeLinesText(e.target.value)}
                    placeholder={copy.bridgeLinesPlaceholder}
                    className="w-full rounded-xl bg-[var(--bg-canvas)] border border-[var(--border-subtle)] focus:border-[var(--accent)] px-3.5 py-2.5 text-xs font-mono text-[var(--text-primary)] placeholder:text-[var(--text-muted)] focus:outline-none"
                  />
                  <div className="flex justify-end">
                    <Button
                      variant="secondary"
                      size="sm"
                      disabled={busyAction !== null}
                      onClick={() =>
                        saveConfig(
                          (c) => ({
                            ...c,
                            custom_bridge_lines: bridgeLinesText
                              .split('\n')
                              .map((l) => l.trim())
                              .filter(Boolean),
                          }),
                          'bridges'
                        )
                      }
                    >
                      {copy.saveBridges}
                    </Button>
                  </div>
                </div>
              )}
            </div>

            {/* 3. Traffic Routing Scope */}
            <div className="space-y-3 pt-4 border-t border-[var(--border-subtle)]">
              <h3 className="text-xs font-semibold uppercase tracking-wider text-[var(--text-muted)]">
                {copy.scopeTitle}
              </h3>
              <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
                <ScopeCheckbox
                  label={copy.scopeApi}
                  checked={cfg.routing_scope.instagram_api}
                  onChange={(v) =>
                    saveConfig(
                      (c) => ({ ...c, routing_scope: { ...c.routing_scope, instagram_api: v } }),
                      'scope-api'
                    )
                  }
                />
                <ScopeCheckbox
                  label={copy.scopeWebview}
                  checked={cfg.routing_scope.webview}
                  onChange={(v) =>
                    saveConfig(
                      (c) => ({ ...c, routing_scope: { ...c.routing_scope, webview: v } }),
                      'scope-web'
                    )
                  }
                />
                <ScopeCheckbox
                  label={copy.scopeMedia}
                  checked={cfg.routing_scope.media_downloads}
                  onChange={(v) =>
                    saveConfig(
                      (c) => ({
                        ...c,
                        routing_scope: { ...c.routing_scope, media_downloads: v },
                      }),
                      'scope-media'
                    )
                  }
                />
                <ScopeCheckbox
                  label={copy.scopeGateway}
                  checked={cfg.routing_scope.gateway_and_updates}
                  onChange={(v) =>
                    saveConfig(
                      (c) => ({
                        ...c,
                        routing_scope: { ...c.routing_scope, gateway_and_updates: v },
                      }),
                      'scope-gw'
                    )
                  }
                />
              </div>
              <p className="text-[11px] text-[var(--text-muted)]">{copy.localBypassNote}</p>
            </div>

            {/* 4. Tor Engine Source */}
            <div className="space-y-3 pt-4 border-t border-[var(--border-subtle)]">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <h3 className="text-xs font-semibold uppercase tracking-wider text-[var(--text-muted)]">
                  {copy.torEngineTitle}
                </h3>
                <div className="flex items-center gap-2">
                  <Button
                    variant="secondary"
                    size="sm"
                    disabled={busyAction !== null || tor.state === 'ready' || tor.state === 'bootstrapping'}
                    icon={<Play size={13} />}
                    onClick={() => handleTorToggle(true)}
                  >
                    {copy.startTor}
                  </Button>
                  <Button
                    variant="secondary"
                    size="sm"
                    disabled={busyAction !== null || tor.state === 'stopped'}
                    icon={<Square size={13} />}
                    onClick={() => handleTorToggle(false)}
                  >
                    {copy.stopTor}
                  </Button>
                </div>
              </div>

              <div className="flex flex-wrap gap-2">
                {(
                  [
                    ['embedded', copy.torEmbedded],
                    ['external', copy.torExternal],
                  ] as Array<[TorEngineSource, string]>
                ).map(([src, label]) => {
                  const active = cfg.tor_engine_source === src;
                  return (
                    <button
                      key={src}
                      type="button"
                      disabled={busyAction !== null}
                      onClick={() =>
                        saveConfig((c) => ({ ...c, tor_engine_source: src }), `src-${src}`)
                      }
                      className={`h-9 px-3.5 rounded-xl border text-xs font-medium transition-colors ${
                        active
                          ? 'bg-[var(--accent)] text-white border-[var(--accent)]'
                          : 'bg-[var(--bg-canvas)] text-[var(--text-secondary)] border-[var(--border-subtle)] hover:text-[var(--text-primary)]'
                      }`}
                    >
                      {label}
                    </button>
                  );
                })}
              </div>

              <div className="flex flex-wrap items-center gap-1.5 text-[11px] font-mono">
                <span
                  className={`px-2 py-0.5 rounded-md border ${
                    status.tor_binary_installed
                      ? 'bg-emerald-500/10 border-emerald-500/25 text-emerald-700 dark:text-[#4cc38a]'
                      : 'bg-rose-500/10 border-rose-500/25 text-rose-600 dark:text-[#f87171]'
                  }`}
                >
                  tor: {status.tor_binary_installed ? 'OK' : '—'}
                </span>
                <span
                  className={`px-2 py-0.5 rounded-md border ${
                    status.snowflake_installed
                      ? 'bg-emerald-500/10 border-emerald-500/25 text-emerald-700 dark:text-[#4cc38a]'
                      : 'bg-[var(--bg-subtle)] border-[var(--border-subtle)] text-[var(--text-muted)]'
                  }`}
                >
                  snowflake: {status.snowflake_installed ? 'OK' : '—'}
                </span>
                <span
                  className={`px-2 py-0.5 rounded-md border ${
                    status.obfs4_installed
                      ? 'bg-emerald-500/10 border-emerald-500/25 text-emerald-700 dark:text-[#4cc38a]'
                      : 'bg-[var(--bg-subtle)] border-[var(--border-subtle)] text-[var(--text-muted)]'
                  }`}
                >
                  obfs4: {status.obfs4_installed ? 'OK' : '—'}
                </span>
              </div>

              {cfg.tor_engine_source === 'embedded' && !status.tor_binary_installed && (
                <p className="text-xs text-amber-600 dark:text-amber-400">{copy.torNotInstalled}</p>
              )}

              {cfg.tor_engine_source === 'external' && (
                <div className="flex flex-wrap items-center gap-2">
                  <input
                    type="text"
                    value={extHost}
                    onChange={(e) => setExtHost(e.target.value)}
                    placeholder="127.0.0.1"
                    className="h-9 w-44 rounded-lg bg-[var(--bg-canvas)] border border-[var(--border-subtle)] focus:border-[var(--accent)] px-3 text-xs font-mono text-[var(--text-primary)] focus:outline-none"
                  />
                  <input
                    type="number"
                    min={1}
                    max={65535}
                    value={extPort}
                    onChange={(e) => setExtPort(e.target.value)}
                    placeholder="9050"
                    className="h-9 w-24 rounded-lg bg-[var(--bg-canvas)] border border-[var(--border-subtle)] focus:border-[var(--accent)] px-3 text-xs font-mono text-[var(--text-primary)] focus:outline-none"
                  />
                  <Button
                    variant="secondary"
                    size="sm"
                    disabled={busyAction !== null}
                    onClick={() =>
                      saveConfig(
                        (c) => ({
                          ...c,
                          external_tor_host: extHost.trim() || '127.0.0.1',
                          external_tor_port: Math.min(
                            65535,
                            Math.max(1, parseInt(extPort, 10) || 9050)
                          ),
                        }),
                        'ext-tor'
                      )
                    }
                  >
                    {copy.saveExternal}
                  </Button>
                </div>
              )}
            </div>
          </div>
        )}
      </section>
    </div>
  );
};

interface ToggleRowProps {
  icon: React.ReactNode;
  title: string;
  description: string;
  checked: boolean;
  disabled?: boolean;
  onChange: (next: boolean) => void;
}

const ToggleRow: React.FC<ToggleRowProps> = ({
  icon,
  title,
  description,
  checked,
  disabled,
  onChange,
}) => (
  <div className="px-5 py-3.5 flex items-center justify-between gap-4">
    <div className="flex items-center gap-3 min-w-0">
      <div className="w-9 h-9 rounded-xl bg-[var(--bg-subtle)] border border-[var(--border-subtle)] flex items-center justify-center shrink-0">
        {icon}
      </div>
      <div className="min-w-0">
        <div className="text-sm font-medium text-[var(--text-primary)]">{title}</div>
        <div className="text-xs text-[var(--text-secondary)] mt-0.5 leading-relaxed">
          {description}
        </div>
      </div>
    </div>
    <button
      type="button"
      role="switch"
      aria-checked={checked}
      disabled={disabled}
      onClick={() => onChange(!checked)}
      className={`relative w-11 h-6 rounded-full border transition-colors duration-150 shrink-0 ${
        checked
          ? 'bg-[var(--accent)] border-[var(--accent)]'
          : 'bg-[var(--bg-subtle)] border-[var(--border-strong)]'
      } disabled:opacity-50`}
    >
      <span
        className={`absolute top-0.5 left-0.5 w-4 h-4 rounded-full shadow transition-transform duration-150 ${
          checked ? 'translate-x-5 bg-white' : 'translate-x-0 bg-[var(--text-secondary)]'
        }`}
      />
    </button>
  </div>
);

interface ScopeCheckboxProps {
  label: string;
  checked: boolean;
  onChange: (next: boolean) => void;
}

const ScopeCheckbox: React.FC<ScopeCheckboxProps> = ({ label, checked, onChange }) => (
  <label className="flex items-center gap-2.5 px-3.5 py-2.5 rounded-xl bg-[var(--bg-canvas)] border border-[var(--border-subtle)] cursor-pointer hover:border-[var(--border-strong)] transition-colors">
    <input
      type="checkbox"
      checked={checked}
      onChange={(e) => onChange(e.target.checked)}
      className="w-4 h-4 rounded accent-[var(--accent)]"
    />
    <span className="text-xs text-[var(--text-primary)]">{label}</span>
  </label>
);
