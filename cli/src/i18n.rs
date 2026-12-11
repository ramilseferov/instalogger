use crate::config::Lang;

#[allow(dead_code)]
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Key {
    AppTagline,
    StatusLive,
    StatusOffline,
    StatusLocked,
    VaultProtected,
    VaultStandard,
    NavProfiles,
    NavDownloads,
    NavAlerts,
    NavTrackers,
    NavGateway,
    NavShield,
    NavAccount,
    NavStorage,
    NavBackup,
    NavSystem,
    OfflineTitle,
    OfflineSubtitle,
    OfflineStarting,
    OfflineStartHint,
    OfflineRetryHint,
    LockTitle,
    LockSubtitle,
    LockEnterPin,
    LockWrongPin,
    LockRateLimited,
    LockFooterHint,
    MicroScreenHint,
    CmdPaletteTitle,
    CmdPalettePlaceholder,
    CmdPaletteEmpty,
    HelpTitle,
    EmptyProfiles,
    EmptyDownloads,
    EmptyNotifications,
    EmptyTrackers,
    EmptyGatewayKeys,
    EmptyMedia,
    EmptyComments,
    EmptyReposts,
    EmptyLogs,
    Active,
    Paused,
    Queued,
    Downloading,
    Completed,
    Failed,
    Cancelled,
    Private,
    Public,
    Turbo,
    Connected,
    NotLinked,
    Enabled,
    Disabled,
    Ready,
    Off,
    All,
    Filter,
    Status,
    ConfirmDeleteTitle,
    ConfirmYesNo,
    ModalSaveCancel,
    ModalScrollClose,
    ModalSelectPost,
    ModalSelectPostHint,
    ActionDone,
    DaemonNotRunning,
    AuthRequiredHint,
    Workers,
    Speed,
    TotalSize,
    Quit,
    Back,
    Refresh,
    Search,
    Help,
    // Header counters
    HdrProfiles,
    HdrActiveDl,
    HdrUnread,
    // Profile tabs & labels
    TabOverview,
    TabMedia,
    TabAvatars,
    TabFollowers,
    TabComments,
    TabReposts,
    TabTimeline,
    TabActivity,
    TabPolicies,
    ActivityPeak,
    ActivityStreak,
    ActivityNight,
    ActivityNoData,
    ActivityMatrix,
    ActivityCalendar,
    LblFollowers,
    LblFollowing,
    LblPosts,
    LblInterval,
    LblPrivacy,
    LblSessionPolicy,
    LblGatewayPolicy,
    LblPoolOverride,
    LblGrowthChart,
    LblNoGrowthData,
    LblNoAvatars,
    LblNoTimeline,
    LblNoFollowers,
    LblNoFollowing,
    LblNoAudits,
    LblAudits,
    LblDeleted,
    LblReplies,
    LblTracked,
    LblAllPosts,
    LblVanished,
    // Account & PIN
    AccSessionTitle,
    AccSessionActions,
    AccPinTitle,
    AccAutoLock,
    AccPinActions,
    AccVaultTitle,
    AccVaultLabel,
    // Network Shield
    ShieldDirect,
    ShieldProtected,
    ShieldBlocked,
    ShieldMode,
    ShieldExit,
    ShieldLatency,
    ShieldRotations,
    ShieldTor,
    ShieldBridges,
    ShieldKillSwitch,
    ShieldAutoRotate,
    ShieldSticky,
    ShieldRouting,
    ShieldDirectFast,
    ShieldViaShield,
    ShieldProxyPool,
    ShieldHealthy,
    ShieldTotal,
    ShieldEmptyProxies,
    ShieldBinaries,
    ShieldTorError,
    // System, Logs, Daemon, Storage, Backup, Gateway, Alerts
    SysTabSettings,
    SysTabLogs,
    SysTabDaemon,
    LogsLevel,
    LogsCategoryAll,
    LogsCategoryNetwork,
    LogsProblemsOnly,
    LogsFollow,
    LogsEntries,
    LogsDiagSession,
    LogsDiagGateway,
    LogsDiagShield,
    DaemonServiceTitle,
    DaemonEnginesTitle,
    DaemonReleaseTitle,
    DaemonAddress,
    StorageArchives,
    StorageDb,
    StorageCache,
    StorageLogsOrphans,
    StorageFiles,
    BackupFullJson,
    BackupFullJsonDesc,
    BackupTargetsJson,
    BackupTargetsJsonDesc,
    BackupTargetsCsv,
    BackupTargetsCsvDesc,
    BackupRestoreMerge,
    BackupRestoreMergeDesc,
    BackupRestoreSkip,
    BackupRestoreSkipDesc,
    GatewayQuota,
    GatewayScopes,
    GatewayEndpoint,
    GatewayLastTest,
    GatewayTestHint,
    GatewayProviders,
    GatewayCoverage,
    GatewaySyncBalances,
    AlertsRulesTitle,
    AlertsGlobalDefault,
    AlertsUnreadOnly,
    InspectorTitle,
    InspectorNoSelection,
    NotSet,
    Configured,
    // Settings labels
    SetSpeedPreset,
    SetDownloadWorkers,
    SetMaxPostsLimit,
    SetAutoDownload,
    SetVideoQuality,
    SetVideoEngine,
    SetCommentConcurrency,
    SetCommentMaxPerPost,
    SetFollowerPool,
    SetPoolDigest,
    SetPoolCooldown,
    SetAntiFlicker,
    SetCompletenessGuard,
    SetRepostsTracking,
    SetCacheReposts,
    SetLogMaxEntries,
    SetLogMinLevel,
    SetTermuxAlerts,
    SetTelegramToken,
    SetTelegramChatId,
    SetLanguage,
    SetTheme,
    SetExportDir,
    SetAskExportPath,
}

pub fn t_on_off(lang: Lang, enabled: bool) -> &'static str {
    if enabled {
        tr(lang, Key::Enabled)
    } else {
        tr(lang, Key::Disabled)
    }
}

pub fn tr(lang: Lang, key: Key) -> &'static str {
    match (lang, key) {
        (Lang::Az, Key::AppTagline) => "Profil İzləmə və Arxiv Studiyası",
        (Lang::En, Key::AppTagline) => "Profile Monitor & Archive Studio",
        (Lang::Ru, Key::AppTagline) => "Мониторинг профилей и архив",
        (Lang::Tr, Key::AppTagline) => "Profil Takip ve Arşiv Stüdyosu",

        (Lang::Az, Key::StatusLive) => "Aktiv",
        (Lang::En, Key::StatusLive) => "Live",
        (Lang::Ru, Key::StatusLive) => "В сети",
        (Lang::Tr, Key::StatusLive) => "Aktif",

        (Lang::Az, Key::StatusOffline) => "Bağlı",
        (Lang::En, Key::StatusOffline) => "Offline",
        (Lang::Ru, Key::StatusOffline) => "Не запущен",
        (Lang::Tr, Key::StatusOffline) => "Kapalı",

        (Lang::Az, Key::StatusLocked) => "Kilidli",
        (Lang::En, Key::StatusLocked) => "Locked",
        (Lang::Ru, Key::StatusLocked) => "Заблокировано",
        (Lang::Tr, Key::StatusLocked) => "Kilitli",

        (Lang::Az, Key::VaultProtected) => "Qorunan Şəxsi Arxiv",
        (Lang::En, Key::VaultProtected) => "Protected Private Vault",
        (Lang::Ru, Key::VaultProtected) => "Защищённый личный архив",
        (Lang::Tr, Key::VaultProtected) => "Korumalı Özel Arşiv",

        (Lang::Az, Key::VaultStandard) => "Standart Arxiv",
        (Lang::En, Key::VaultStandard) => "Standard Archive",
        (Lang::Ru, Key::VaultStandard) => "Стандартный архив",
        (Lang::Tr, Key::VaultStandard) => "Standart Arşiv",

        (Lang::Az, Key::NavProfiles) => "Profillər",
        (Lang::En, Key::NavProfiles) => "Profiles",
        (Lang::Ru, Key::NavProfiles) => "Профили",
        (Lang::Tr, Key::NavProfiles) => "Profiller",

        (Lang::Az, Key::NavDownloads) => "Endirmələr",
        (Lang::En, Key::NavDownloads) => "Downloads",
        (Lang::Ru, Key::NavDownloads) => "Загрузки",
        (Lang::Tr, Key::NavDownloads) => "İndirmeler",

        (Lang::Az, Key::NavAlerts) => "Bildirişlər",
        (Lang::En, Key::NavAlerts) => "Alerts",
        (Lang::Ru, Key::NavAlerts) => "Уведомления",
        (Lang::Tr, Key::NavAlerts) => "Bildirimler",

        (Lang::Az, Key::NavTrackers) => "İzləyicilər",
        (Lang::En, Key::NavTrackers) => "Trackers",
        (Lang::Ru, Key::NavTrackers) => "Трекеры",
        (Lang::Tr, Key::NavTrackers) => "Takipçiler",

        (Lang::Az, Key::NavGateway) => "Bulud API",
        (Lang::En, Key::NavGateway) => "Cloud API",
        (Lang::Ru, Key::NavGateway) => "Облачный API",
        (Lang::Tr, Key::NavGateway) => "Bulut API",

        (Lang::Az, Key::NavShield) => "Şəbəkə Qalxanı",
        (Lang::En, Key::NavShield) => "Network Shield",
        (Lang::Ru, Key::NavShield) => "Сетевой Щит",
        (Lang::Tr, Key::NavShield) => "Ağ Kalkanı",

        (Lang::Az, Key::NavAccount) => "Hesab və PIN",
        (Lang::En, Key::NavAccount) => "Account & PIN",
        (Lang::Ru, Key::NavAccount) => "Аккаунт и PIN",
        (Lang::Tr, Key::NavAccount) => "Hesap ve PIN",

        (Lang::Az, Key::NavStorage) => "Yaddaş",
        (Lang::En, Key::NavStorage) => "Storage",
        (Lang::Ru, Key::NavStorage) => "Хранилище",
        (Lang::Tr, Key::NavStorage) => "Depolama",

        (Lang::Az, Key::NavBackup) => "Ehtiyat nüsxə",
        (Lang::En, Key::NavBackup) => "Backup",
        (Lang::Ru, Key::NavBackup) => "Резервная копия",
        (Lang::Tr, Key::NavBackup) => "Yedekleme",

        (Lang::Az, Key::NavSystem) => "Sistem və Log",
        (Lang::En, Key::NavSystem) => "System & Logs",
        (Lang::Ru, Key::NavSystem) => "Система и логи",
        (Lang::Tr, Key::NavSystem) => "Sistem ve Log",

        (Lang::Az, Key::OfflineTitle) => "Arxa plan xidməti işləmir",
        (Lang::En, Key::OfflineTitle) => "Background service is offline",
        (Lang::Ru, Key::OfflineTitle) => "Фоновая служба не запущена",
        (Lang::Tr, Key::OfflineTitle) => "Arka plan servisi çalışmıyor",

        (Lang::Az, Key::OfflineSubtitle) => "Xidməti buradan bir toxunuşla başlada bilərsiniz",
        (Lang::En, Key::OfflineSubtitle) => "Start the background service right from here",
        (Lang::Ru, Key::OfflineSubtitle) => "Запустите фоновую службу прямо отсюда",
        (Lang::Tr, Key::OfflineSubtitle) => "Arka plan servisini buradan başlatabilirsiniz",

        (Lang::Az, Key::OfflineStarting) => "Arxa plan xidməti başladılır...",
        (Lang::En, Key::OfflineStarting) => "Starting background service...",
        (Lang::Ru, Key::OfflineStarting) => "Запуск фоновой службы...",
        (Lang::Tr, Key::OfflineStarting) => "Arka plan servisi başlatılıyor...",

        (Lang::Az, Key::OfflineStartHint) => "[Enter / s] Xidməti Başlat",
        (Lang::En, Key::OfflineStartHint) => "[Enter / s] Start Service",
        (Lang::Ru, Key::OfflineStartHint) => "[Enter / s] Запустить",
        (Lang::Tr, Key::OfflineStartHint) => "[Enter / s] Servisi Başlat",

        (Lang::Az, Key::OfflineRetryHint) => "[r] Yenidən Yoxla",
        (Lang::En, Key::OfflineRetryHint) => "[r] Retry Connection",
        (Lang::Ru, Key::OfflineRetryHint) => "[r] Повторить",
        (Lang::Tr, Key::OfflineRetryHint) => "[r] Tekrar Dene",

        (Lang::Az, Key::LockTitle) => "Panel Kilidlidir",
        (Lang::En, Key::LockTitle) => "Dashboard Locked",
        (Lang::Ru, Key::LockTitle) => "Панель заблокирована",
        (Lang::Tr, Key::LockTitle) => "Panel Kilitli",

        (Lang::Az, Key::LockSubtitle) => "Davam etmək üçün PIN kodunuzu daxil edin",
        (Lang::En, Key::LockSubtitle) => "Enter your PIN to unlock InstaLogger",
        (Lang::Ru, Key::LockSubtitle) => "Введите PIN-код для продолжения",
        (Lang::Tr, Key::LockSubtitle) => "Devam etmek için PIN kodunuzu girin",

        (Lang::Az, Key::LockEnterPin) => "PIN kod",
        (Lang::En, Key::LockEnterPin) => "PIN code",
        (Lang::Ru, Key::LockEnterPin) => "PIN-код",
        (Lang::Tr, Key::LockEnterPin) => "PIN kodu",

        (Lang::Az, Key::LockWrongPin) => "PIN kod yanlışdır. Yenidən cəhd edin.",
        (Lang::En, Key::LockWrongPin) => "Incorrect PIN. Please try again.",
        (Lang::Ru, Key::LockWrongPin) => "Неверный PIN. Попробуйте снова.",
        (Lang::Tr, Key::LockWrongPin) => "Hatalı PIN. Tekrar deneyin.",

        (Lang::Az, Key::LockRateLimited) => "Çox sayda yanlış cəhd. 60 saniyə gözləyin.",
        (Lang::En, Key::LockRateLimited) => "Too many attempts. Wait 60 seconds.",
        (Lang::Ru, Key::LockRateLimited) => "Слишком много попыток. Подождите 60 сек.",
        (Lang::Tr, Key::LockRateLimited) => "Çok fazla deneme. 60 saniye bekleyin.",

        (Lang::Az, Key::LockFooterHint) => "[0-9] PIN yazın   [Enter] Aç   [q] Çıxış",
        (Lang::En, Key::LockFooterHint) => "[0-9] Enter PIN   [Enter] Unlock   [q] Quit",
        (Lang::Ru, Key::LockFooterHint) => "[0-9] Ввод PIN   [Enter] Открыть   [q] Выход",
        (Lang::Tr, Key::LockFooterHint) => "[0-9] PIN Gir   [Enter] Aç   [q] Çıkış",

        (Lang::Az, Key::MicroScreenHint) => "Ekran çox kiçikdir (min 40x16). Ölçünü böyüdün · [q] Çıxış",
        (Lang::En, Key::MicroScreenHint) => "Terminal too small (min 40x16). Resize window · [q] Quit",
        (Lang::Ru, Key::MicroScreenHint) => "Экран слишком мал (мин 40x16). Увеличьте окно · [q] Выход",
        (Lang::Tr, Key::MicroScreenHint) => "Ekran çok küçük (min 40x16). Büyütün · [q] Çıkış",

        (Lang::Az, Key::CmdPaletteTitle) => "Sürətli Keçid",
        (Lang::En, Key::CmdPaletteTitle) => "Quick Jump",
        (Lang::Ru, Key::CmdPaletteTitle) => "Быстрый переход",
        (Lang::Tr, Key::CmdPaletteTitle) => "Hızlı Geçiş",

        (Lang::Az, Key::CmdPalettePlaceholder) => "Ekran, @profil və ya əmr yazın...",
        (Lang::En, Key::CmdPalettePlaceholder) => "Type screen, @profile, or action...",
        (Lang::Ru, Key::CmdPalettePlaceholder) => "Введите раздел, @профиль или действие...",
        (Lang::Tr, Key::CmdPalettePlaceholder) => "Ekran, @profil veya komut yazın...",

        (Lang::Az, Key::CmdPaletteEmpty) => "Uyğun əmr tapılmadı",
        (Lang::En, Key::CmdPaletteEmpty) => "No matching action",
        (Lang::Ru, Key::CmdPaletteEmpty) => "Ничего не найдено",
        (Lang::Tr, Key::CmdPaletteEmpty) => "Eşleşen komut yok",

        (Lang::Az, Key::HelpTitle) => "Klaviatura Qısayolları",
        (Lang::En, Key::HelpTitle) => "Keyboard Shortcuts",
        (Lang::Ru, Key::HelpTitle) => "Горячие клавиши",
        (Lang::Tr, Key::HelpTitle) => "Klavye Kısayolları",

        (Lang::Az, Key::EmptyProfiles) => "İzlənən profil yoxdur. Əlavə etmək üçün [a] basın.",
        (Lang::En, Key::EmptyProfiles) => "No profiles monitored yet. Press [a] to add one.",
        (Lang::Ru, Key::EmptyProfiles) => "Нет профилей. Нажмите [a], чтобы добавить.",
        (Lang::Tr, Key::EmptyProfiles) => "Takip edilen profil yok. Eklemek için [a] tuşuna basın.",

        (Lang::Az, Key::EmptyDownloads) => "Endirmə növbəsi boşdur.",
        (Lang::En, Key::EmptyDownloads) => "Download queue is empty.",
        (Lang::Ru, Key::EmptyDownloads) => "Очередь загрузок пуста.",
        (Lang::Tr, Key::EmptyDownloads) => "İndirme kuyruğu boş.",

        (Lang::Az, Key::EmptyNotifications) => "Bildiriş yoxdur.",
        (Lang::En, Key::EmptyNotifications) => "No notifications yet.",
        (Lang::Ru, Key::EmptyNotifications) => "Уведомлений пока нет.",
        (Lang::Tr, Key::EmptyNotifications) => "Henüz bildirim yok.",

        (Lang::Az, Key::EmptyTrackers) => "Şərh izləyicisi yoxdur. Əlavə etmək üçün [a] basın.",
        (Lang::En, Key::EmptyTrackers) => "No comment trackers configured. Press [a] to add.",
        (Lang::Ru, Key::EmptyTrackers) => "Трекеры комментариев не заданы. Нажмите [a].",
        (Lang::Tr, Key::EmptyTrackers) => "Yorum takipçisi yok. Eklemek için [a] basın.",

        (Lang::Az, Key::EmptyGatewayKeys) => "API açarı əlavə edilməyib. [a] ilə yeni açar əlavə edin.",
        (Lang::En, Key::EmptyGatewayKeys) => "No API keys added yet. Press [a] to add a key.",
        (Lang::Ru, Key::EmptyGatewayKeys) => "API-ключи не добавлены. Нажмите [a] для добавления.",
        (Lang::Tr, Key::EmptyGatewayKeys) => "API anahtarı eklenmedi. Eklemek için [a] basın.",

        (Lang::Az, Key::EmptyMedia) => "Arxivlənmiş media tapılmadı.",
        (Lang::En, Key::EmptyMedia) => "No archived media found.",
        (Lang::Ru, Key::EmptyMedia) => "Архивных медиа не найдено.",
        (Lang::Tr, Key::EmptyMedia) => "Arşivlenmiş medya bulunamadı.",

        (Lang::Az, Key::EmptyComments) => "Şərh tapılmadı. Yeniləmək üçün [s] və ya hamısı üçün [A] basın.",
        (Lang::En, Key::EmptyComments) => "No comments archived. Press [s] to sync or [A] to archive all.",
        (Lang::Ru, Key::EmptyComments) => "Комментариев нет. [s] синхр. или [A] архивировать все.",
        (Lang::Tr, Key::EmptyComments) => "Yorum bulunamadı. Eşitlemek için [s] veya tümü için [A] basın.",

        (Lang::Az, Key::EmptyReposts) => "Repost qeydi tapılmadı.",
        (Lang::En, Key::EmptyReposts) => "No reposts indexed yet.",
        (Lang::Ru, Key::EmptyReposts) => "Репостов пока нет.",
        (Lang::Tr, Key::EmptyReposts) => "Repost kaydı bulunamadı.",

        (Lang::Az, Key::EmptyLogs) => "Göstəriləcək log qeydi yoxdur.",
        (Lang::En, Key::EmptyLogs) => "No log entries match the current filter.",
        (Lang::Ru, Key::EmptyLogs) => "Подходящих записей журнала нет.",
        (Lang::Tr, Key::EmptyLogs) => "Eşleşen log kaydı bulunamadı.",

        (Lang::Az, Key::Active) => "Aktiv",
        (Lang::En, Key::Active) => "Active",
        (Lang::Ru, Key::Active) => "Активен",
        (Lang::Tr, Key::Active) => "Aktif",

        (Lang::Az, Key::Paused) => "Dayandırılıb",
        (Lang::En, Key::Paused) => "Paused",
        (Lang::Ru, Key::Paused) => "Пауза",
        (Lang::Tr, Key::Paused) => "Duraklatıldı",

        (Lang::Az, Key::Queued) => "Növbədə",
        (Lang::En, Key::Queued) => "Queued",
        (Lang::Ru, Key::Queued) => "В очереди",
        (Lang::Tr, Key::Queued) => "Sırada",

        (Lang::Az, Key::Downloading) => "Endirilir",
        (Lang::En, Key::Downloading) => "Downloading",
        (Lang::Ru, Key::Downloading) => "Загрузка",
        (Lang::Tr, Key::Downloading) => "İndiriliyor",

        (Lang::Az, Key::Completed) => "Tamamlandı",
        (Lang::En, Key::Completed) => "Completed",
        (Lang::Ru, Key::Completed) => "Готово",
        (Lang::Tr, Key::Completed) => "Tamamlandı",

        (Lang::Az, Key::Failed) => "Xəta",
        (Lang::En, Key::Failed) => "Failed",
        (Lang::Ru, Key::Failed) => "Ошибка",
        (Lang::Tr, Key::Failed) => "Başarısız",

        (Lang::Az, Key::Cancelled) => "Ləğv edildi",
        (Lang::En, Key::Cancelled) => "Cancelled",
        (Lang::Ru, Key::Cancelled) => "Отменено",
        (Lang::Tr, Key::Cancelled) => "İptal edildi",

        (Lang::Az, Key::Private) => "Gizli",
        (Lang::En, Key::Private) => "Private",
        (Lang::Ru, Key::Private) => "Закрытый",
        (Lang::Tr, Key::Private) => "Gizli",

        (Lang::Az, Key::Public) => "Açıq",
        (Lang::En, Key::Public) => "Public",
        (Lang::Ru, Key::Public) => "Открытый",
        (Lang::Tr, Key::Public) => "Açık",

        (Lang::Az, Key::Turbo) => "Turbo",
        (Lang::En, Key::Turbo) => "Turbo",
        (Lang::Ru, Key::Turbo) => "Турбо",
        (Lang::Tr, Key::Turbo) => "Turbo",

        (Lang::Az, Key::Connected) => "Bağlıdır",
        (Lang::En, Key::Connected) => "Connected",
        (Lang::Ru, Key::Connected) => "Подключён",
        (Lang::Tr, Key::Connected) => "Bağlı",

        (Lang::Az, Key::NotLinked) => "Bağlı deyil",
        (Lang::En, Key::NotLinked) => "Not Linked",
        (Lang::Ru, Key::NotLinked) => "Не подключён",
        (Lang::Tr, Key::NotLinked) => "Bağlı değil",

        (Lang::Az, Key::Enabled) => "Açıq",
        (Lang::En, Key::Enabled) => "Enabled",
        (Lang::Ru, Key::Enabled) => "Вкл",
        (Lang::Tr, Key::Enabled) => "Açık",

        (Lang::Az, Key::Disabled) => "Bağlı",
        (Lang::En, Key::Disabled) => "Disabled",
        (Lang::Ru, Key::Disabled) => "Выкл",
        (Lang::Tr, Key::Disabled) => "Kapalı",

        (Lang::Az, Key::Ready) => "Hazırdır",
        (Lang::En, Key::Ready) => "Ready",
        (Lang::Ru, Key::Ready) => "Готов",
        (Lang::Tr, Key::Ready) => "Hazır",

        (Lang::Az, Key::Off) => "Sönülü",
        (Lang::En, Key::Off) => "Off",
        (Lang::Ru, Key::Off) => "Выкл",
        (Lang::Tr, Key::Off) => "Kapalı",

        (Lang::Az, Key::All) => "Hamısı",
        (Lang::En, Key::All) => "All",
        (Lang::Ru, Key::All) => "Все",
        (Lang::Tr, Key::All) => "Tümü",

        (Lang::Az, Key::Filter) => "Filtr",
        (Lang::En, Key::Filter) => "Filter",
        (Lang::Ru, Key::Filter) => "Фильтр",
        (Lang::Tr, Key::Filter) => "Filtre",

        (Lang::Az, Key::Status) => "Status",
        (Lang::En, Key::Status) => "Status",
        (Lang::Ru, Key::Status) => "Статус",
        (Lang::Tr, Key::Status) => "Durum",

        (Lang::Az, Key::ConfirmDeleteTitle) => "Təsdiq tələb olunur",
        (Lang::En, Key::ConfirmDeleteTitle) => "Confirm Action",
        (Lang::Ru, Key::ConfirmDeleteTitle) => "Подтвердите действие",
        (Lang::Tr, Key::ConfirmDeleteTitle) => "Onay Gerekli",

        (Lang::Az, Key::ConfirmYesNo) => "[y/Enter] Təsdiqlə   [n/Esc] İmtina",
        (Lang::En, Key::ConfirmYesNo) => "[y/Enter] Confirm   [n/Esc] Cancel",
        (Lang::Ru, Key::ConfirmYesNo) => "[y/Enter] Да   [n/Esc] Отмена",
        (Lang::Tr, Key::ConfirmYesNo) => "[y/Enter] Onayla   [n/Esc] İptal",

        (Lang::Az, Key::ModalSaveCancel) => "[Enter] Yadda saxla   [Esc] İmtina",
        (Lang::En, Key::ModalSaveCancel) => "[Enter] Save   [Esc] Cancel",
        (Lang::Ru, Key::ModalSaveCancel) => "[Enter] Сохранить   [Esc] Отмена",
        (Lang::Tr, Key::ModalSaveCancel) => "[Enter] Kaydet   [Esc] İptal",

        (Lang::Az, Key::ModalScrollClose) => "[↑/↓ / j/k] Sürüşdür   [Enter / Esc] Bağla",
        (Lang::En, Key::ModalScrollClose) => "[↑/↓ / j/k] Scroll   [Enter / Esc] Close",
        (Lang::Ru, Key::ModalScrollClose) => "[↑/↓ / j/k] Прокрутка   [Enter / Esc] Закрыть",
        (Lang::Tr, Key::ModalScrollClose) => "[↑/↓ / j/k] Kaydır   [Enter / Esc] Kapat",

        (Lang::Az, Key::ModalSelectPost) => "Şərhlər üçün paylaşım seçin",
        (Lang::En, Key::ModalSelectPost) => "Select Post for Comments",
        (Lang::Ru, Key::ModalSelectPost) => "Выберите пост для комментариев",
        (Lang::Tr, Key::ModalSelectPost) => "Yorumlar için paylaşım seçin",

        (Lang::Az, Key::ModalSelectPostHint) => "[↑/↓] Seç   [Enter] Təsdiqlə   [Esc] İmtina",
        (Lang::En, Key::ModalSelectPostHint) => "[↑/↓] Move   [Enter] Select Post   [Esc] Cancel",
        (Lang::Ru, Key::ModalSelectPostHint) => "[↑/↓] Выбор   [Enter] Открыть   [Esc] Отмена",
        (Lang::Tr, Key::ModalSelectPostHint) => "[↑/↓] Gez   [Enter] Seç   [Esc] İptal",

        (Lang::Az, Key::ActionDone) => "Tamamlandı",
        (Lang::En, Key::ActionDone) => "Done",
        (Lang::Ru, Key::ActionDone) => "Выполнено",
        (Lang::Tr, Key::ActionDone) => "Tamamlandı",

        (Lang::Az, Key::DaemonNotRunning) => "Arxa plan xidməti işləmir. Başlatmaq üçün: instalogger start",
        (Lang::En, Key::DaemonNotRunning) => "Background service is not running. Start it with: instalogger start",
        (Lang::Ru, Key::DaemonNotRunning) => "Фоновая служба не запущена. Запустите: instalogger start",
        (Lang::Tr, Key::DaemonNotRunning) => "Arka plan servisi çalışmıyor. Başlatmak için: instalogger start",

        (Lang::Az, Key::AuthRequiredHint) => "Panel kilidlidir. Açmaq üçün: instalogger auth unlock",
        (Lang::En, Key::AuthRequiredHint) => "Dashboard is locked. Unlock with: instalogger auth unlock",
        (Lang::Ru, Key::AuthRequiredHint) => "Панель заблокирована. Разблокируйте: instalogger auth unlock",
        (Lang::Tr, Key::AuthRequiredHint) => "Panel kilitli. Açmak için: instalogger auth unlock",

        (Lang::Az, Key::Workers) => "İşçilər",
        (Lang::En, Key::Workers) => "Workers",
        (Lang::Ru, Key::Workers) => "Потоки",
        (Lang::Tr, Key::Workers) => "İşçiler",

        (Lang::Az, Key::Speed) => "Sürət",
        (Lang::En, Key::Speed) => "Speed",
        (Lang::Ru, Key::Speed) => "Скорость",
        (Lang::Tr, Key::Speed) => "Hız",

        (Lang::Az, Key::TotalSize) => "Ümumi həcm",
        (Lang::En, Key::TotalSize) => "Total size",
        (Lang::Ru, Key::TotalSize) => "Общий объём",
        (Lang::Tr, Key::TotalSize) => "Toplam boyut",

        (Lang::Az, Key::Quit) => "Çıxış",
        (Lang::En, Key::Quit) => "Quit",
        (Lang::Ru, Key::Quit) => "Выход",
        (Lang::Tr, Key::Quit) => "Çıkış",

        (Lang::Az, Key::Back) => "Geri",
        (Lang::En, Key::Back) => "Back",
        (Lang::Ru, Key::Back) => "Назад",
        (Lang::Tr, Key::Back) => "Geri",

        (Lang::Az, Key::Refresh) => "Yenilə",
        (Lang::En, Key::Refresh) => "Refresh",
        (Lang::Ru, Key::Refresh) => "Обновить",
        (Lang::Tr, Key::Refresh) => "Yenile",

        (Lang::Az, Key::Search) => "Axtar",
        (Lang::En, Key::Search) => "Search",
        (Lang::Ru, Key::Search) => "Поиск",
        (Lang::Tr, Key::Search) => "Ara",

        (Lang::Az, Key::Help) => "Kömək",
        (Lang::En, Key::Help) => "Help",
        (Lang::Ru, Key::Help) => "Помощь",
        (Lang::Tr, Key::Help) => "Yardım",

        // Header counters
        (Lang::Az, Key::HdrProfiles) => "Profillər",
        (Lang::En, Key::HdrProfiles) => "Profiles",
        (Lang::Ru, Key::HdrProfiles) => "Профили",
        (Lang::Tr, Key::HdrProfiles) => "Profiller",

        (Lang::Az, Key::HdrActiveDl) => "Aktiv Endirmə",
        (Lang::En, Key::HdrActiveDl) => "Active DL",
        (Lang::Ru, Key::HdrActiveDl) => "Загрузки",
        (Lang::Tr, Key::HdrActiveDl) => "Aktif İnd.",

        (Lang::Az, Key::HdrUnread) => "Oxunmamış",
        (Lang::En, Key::HdrUnread) => "Unread",
        (Lang::Ru, Key::HdrUnread) => "Новых",
        (Lang::Tr, Key::HdrUnread) => "Okunmamış",

        // Profile Tabs & Labels
        (Lang::Az, Key::TabOverview) => "Ümumi",
        (Lang::En, Key::TabOverview) => "Overview",
        (Lang::Ru, Key::TabOverview) => "Обзор",
        (Lang::Tr, Key::TabOverview) => "Özet",

        (Lang::Az, Key::TabMedia) => "Media",
        (Lang::En, Key::TabMedia) => "Media",
        (Lang::Ru, Key::TabMedia) => "Медиа",
        (Lang::Tr, Key::TabMedia) => "Medya",

        (Lang::Az, Key::TabAvatars) => "Avatarlar",
        (Lang::En, Key::TabAvatars) => "Avatars",
        (Lang::Ru, Key::TabAvatars) => "Аватары",
        (Lang::Tr, Key::TabAvatars) => "Avatarlar",

        (Lang::Az, Key::TabFollowers) => "İzləyicilər",
        (Lang::En, Key::TabFollowers) => "Followers",
        (Lang::Ru, Key::TabFollowers) => "Подписчики",
        (Lang::Tr, Key::TabFollowers) => "Takipçiler",

        (Lang::Az, Key::TabComments) => "Şərhlər",
        (Lang::En, Key::TabComments) => "Comments",
        (Lang::Ru, Key::TabComments) => "Комменты",
        (Lang::Tr, Key::TabComments) => "Yorumlar",

        (Lang::Az, Key::TabReposts) => "Repostlar",
        (Lang::En, Key::TabReposts) => "Reposts",
        (Lang::Ru, Key::TabReposts) => "Репосты",
        (Lang::Tr, Key::TabReposts) => "Repostlar",

        (Lang::Az, Key::TabTimeline) => "Tarixçə",
        (Lang::En, Key::TabTimeline) => "Timeline",
        (Lang::Ru, Key::TabTimeline) => "История",
        (Lang::Tr, Key::TabTimeline) => "Geçmiş",

        (Lang::Az, Key::TabActivity) => "Aktivlik",
        (Lang::En, Key::TabActivity) => "Activity",
        (Lang::Ru, Key::TabActivity) => "Активность",
        (Lang::Tr, Key::TabActivity) => "Aktivite",

        (Lang::Az, Key::TabPolicies) => "Siyasətlər",
        (Lang::En, Key::TabPolicies) => "Policies",
        (Lang::Ru, Key::TabPolicies) => "Политики",
        (Lang::Tr, Key::TabPolicies) => "Politikalar",

        (Lang::Az, Key::ActivityPeak) => "Pik vaxt",
        (Lang::En, Key::ActivityPeak) => "Peak Time",
        (Lang::Ru, Key::ActivityPeak) => "Пик активности",
        (Lang::Tr, Key::ActivityPeak) => "Zirve Saat",

        (Lang::Az, Key::ActivityStreak) => "Ardıcıl günlər",
        (Lang::En, Key::ActivityStreak) => "Active Streak",
        (Lang::Ru, Key::ActivityStreak) => "Серия дней",
        (Lang::Tr, Key::ActivityStreak) => "Aktif Seri",

        (Lang::Az, Key::ActivityNight) => "Gecə (00-06)",
        (Lang::En, Key::ActivityNight) => "Night (00-06)",
        (Lang::Ru, Key::ActivityNight) => "Ночь (00-06)",
        (Lang::Tr, Key::ActivityNight) => "Gece (00-06)",

        (Lang::Az, Key::ActivityNoData) => "Bu aralıq üçün hələ aktivlik qeydi yoxdur.",
        (Lang::En, Key::ActivityNoData) => "No activity events recorded in this range yet.",
        (Lang::Ru, Key::ActivityNoData) => "Нет событий активности за этот период.",
        (Lang::Tr, Key::ActivityNoData) => "Bu aralıkta henüz aktivite kaydı yok.",

        (Lang::Az, Key::ActivityMatrix) => "7x24 Matris",
        (Lang::En, Key::ActivityMatrix) => "7x24 Matrix",
        (Lang::Ru, Key::ActivityMatrix) => "Матрица 7x24",
        (Lang::Tr, Key::ActivityMatrix) => "7x24 Matris",

        (Lang::Az, Key::ActivityCalendar) => "Gündəlik Təqvim",
        (Lang::En, Key::ActivityCalendar) => "Daily Calendar",
        (Lang::Ru, Key::ActivityCalendar) => "Календарь дней",
        (Lang::Tr, Key::ActivityCalendar) => "Günlük Takvim",

        (Lang::Az, Key::LblFollowers) => "İzləyici",
        (Lang::En, Key::LblFollowers) => "Followers",
        (Lang::Ru, Key::LblFollowers) => "Подписчики",
        (Lang::Tr, Key::LblFollowers) => "Takipçi",

        (Lang::Az, Key::LblFollowing) => "İzlənilən",
        (Lang::En, Key::LblFollowing) => "Following",
        (Lang::Ru, Key::LblFollowing) => "Подписки",
        (Lang::Tr, Key::LblFollowing) => "Takip",

        (Lang::Az, Key::LblPosts) => "Paylaşım",
        (Lang::En, Key::LblPosts) => "Posts",
        (Lang::Ru, Key::LblPosts) => "Посты",
        (Lang::Tr, Key::LblPosts) => "Gönderi",

        (Lang::Az, Key::LblInterval) => "İnterval",
        (Lang::En, Key::LblInterval) => "Interval",
        (Lang::Ru, Key::LblInterval) => "Интервал",
        (Lang::Tr, Key::LblInterval) => "Aralık",

        (Lang::Az, Key::LblPrivacy) => "Məxfilik",
        (Lang::En, Key::LblPrivacy) => "Privacy",
        (Lang::Ru, Key::LblPrivacy) => "Приватность",
        (Lang::Tr, Key::LblPrivacy) => "Gizlilik",

        (Lang::Az, Key::LblSessionPolicy) => "Sessiya siyasəti",
        (Lang::En, Key::LblSessionPolicy) => "Session Policy",
        (Lang::Ru, Key::LblSessionPolicy) => "Политика сессии",
        (Lang::Tr, Key::LblSessionPolicy) => "Oturum Politikası",

        (Lang::Az, Key::LblGatewayPolicy) => "Bulud API siyasəti",
        (Lang::En, Key::LblGatewayPolicy) => "Cloud API Policy",
        (Lang::Ru, Key::LblGatewayPolicy) => "Политика API",
        (Lang::Tr, Key::LblGatewayPolicy) => "Bulut API Politikası",

        (Lang::Az, Key::LblPoolOverride) => "İzləyici hovuzu",
        (Lang::En, Key::LblPoolOverride) => "Follower Pool Override",
        (Lang::Ru, Key::LblPoolOverride) => "Пул подписчиков",
        (Lang::Tr, Key::LblPoolOverride) => "Takipçi Havuzu",

        (Lang::Az, Key::LblGrowthChart) => "Artım Qrafiki",
        (Lang::En, Key::LblGrowthChart) => "Growth Chart",
        (Lang::Ru, Key::LblGrowthChart) => "График роста",
        (Lang::Tr, Key::LblGrowthChart) => "Büyüme Grafiği",

        (Lang::Az, Key::LblNoGrowthData) => "Bu aralıq üçün hələ qrafik məlumatı yoxdur. [c] ilə profili yoxlayın.",
        (Lang::En, Key::LblNoGrowthData) => "No growth history recorded for this range. Press [c] to check profile.",
        (Lang::Ru, Key::LblNoGrowthData) => "Нет данных роста за этот период. Нажмите [c] для проверки.",
        (Lang::Tr, Key::LblNoGrowthData) => "Bu aralık için büyüme verisi yok. Profili kontrol etmek için [c] basın.",

        (Lang::Az, Key::LblNoAvatars) => "Hələ arxivlənmiş profil şəkli yoxdur. Yoxlamaq üçün [c] basın.",
        (Lang::En, Key::LblNoAvatars) => "No archived profile photos yet. Press [c] to check and archive avatars.",
        (Lang::Ru, Key::LblNoAvatars) => "Архивных аватаров пока нет. Нажмите [c] для проверки.",
        (Lang::Tr, Key::LblNoAvatars) => "Henüz arşivlenmiş profil fotoğrafı yok. [c] ile kontrol edin.",

        (Lang::Az, Key::LblNoTimeline) => "Bu profil üçün hələ dəyişiklik tarixçəsi yoxdur.",
        (Lang::En, Key::LblNoTimeline) => "No timeline changes recorded for this profile yet.",
        (Lang::Ru, Key::LblNoTimeline) => "Изменений в истории профиля пока нет.",
        (Lang::Tr, Key::LblNoTimeline) => "Bu profil için henüz değişiklik geçmişi yok.",

        (Lang::Az, Key::LblNoFollowers) => "İzləyici siyahısı hələ yüklənməyib. Yeniləmək üçün [s] basın.",
        (Lang::En, Key::LblNoFollowers) => "No followers captured yet. Press [s] to sync relationships.",
        (Lang::Ru, Key::LblNoFollowers) => "Подписчики ещё не загружены. Нажмите [s] для синхронизации.",
        (Lang::Tr, Key::LblNoFollowers) => "Henüz takipçi verisi yok. Eşitlemek için [s] basın.",

        (Lang::Az, Key::LblNoFollowing) => "İzlənilən hesablar hələ yüklənməyib. Yeniləmək üçün [s] basın.",
        (Lang::En, Key::LblNoFollowing) => "No following accounts captured yet. Press [s] to sync relationships.",
        (Lang::Ru, Key::LblNoFollowing) => "Подписки ещё не загружены. Нажмите [s] для синхронизации.",
        (Lang::Tr, Key::LblNoFollowing) => "Henüz takip edilen hesap yok. Eşitlemek için [s] basın.",

        (Lang::Az, Key::LblNoAudits) => "Gələn / çıxan izləyici dəyişikliyi qeydə alınmayıb.",
        (Lang::En, Key::LblNoAudits) => "No gained/lost follower audits recorded yet.",
        (Lang::Ru, Key::LblNoAudits) => "Изменений среди подписчиков пока не зафиксировано.",
        (Lang::Tr, Key::LblNoAudits) => "Henüz kazanılan/kaybedilen takipçi kaydı yok.",

        (Lang::Az, Key::LblAudits) => "Audit",
        (Lang::En, Key::LblAudits) => "Audits",
        (Lang::Ru, Key::LblAudits) => "Аудит",
        (Lang::Tr, Key::LblAudits) => "Denetim",

        (Lang::Az, Key::LblDeleted) => "Silinmiş",
        (Lang::En, Key::LblDeleted) => "Deleted",
        (Lang::Ru, Key::LblDeleted) => "Удалённые",
        (Lang::Tr, Key::LblDeleted) => "Silinen",

        (Lang::Az, Key::LblReplies) => "Cavablar",
        (Lang::En, Key::LblReplies) => "Replies",
        (Lang::Ru, Key::LblReplies) => "Ответы",
        (Lang::Tr, Key::LblReplies) => "Yanıtlar",

        (Lang::Az, Key::LblTracked) => "İzlənənlər",
        (Lang::En, Key::LblTracked) => "Tracked",
        (Lang::Ru, Key::LblTracked) => "Отслеживаемые",
        (Lang::Tr, Key::LblTracked) => "Takip Edilen",

        (Lang::Az, Key::LblAllPosts) => "Bütün paylaşımlar",
        (Lang::En, Key::LblAllPosts) => "All Posts",
        (Lang::Ru, Key::LblAllPosts) => "Все посты",
        (Lang::Tr, Key::LblAllPosts) => "Tüm Gönderiler",

        (Lang::Az, Key::LblVanished) => "Silinmiş",
        (Lang::En, Key::LblVanished) => "Vanished",
        (Lang::Ru, Key::LblVanished) => "Исчезнувшие",
        (Lang::Tr, Key::LblVanished) => "Kaybolan",

        // Account & PIN
        (Lang::Az, Key::AccSessionTitle) => "Instagram Hesab Sessiyası",
        (Lang::En, Key::AccSessionTitle) => "Instagram Account Session",
        (Lang::Ru, Key::AccSessionTitle) => "Сессия аккаунта Instagram",
        (Lang::Tr, Key::AccSessionTitle) => "Instagram Hesap Oturumu",

        (Lang::Az, Key::AccSessionActions) => "[s] Kukini Bağla / Yenilə (gizli)   [x] Sessiyanı Ayır",
        (Lang::En, Key::AccSessionActions) => "[s] Link / Update Cookie (masked)   [x] Unlink Session",
        (Lang::Ru, Key::AccSessionActions) => "[s] Привязать / обновить Cookie   [x] Отвязать сессию",
        (Lang::Tr, Key::AccSessionActions) => "[s] Çerez Bağla / Güncelle (gizli)   [x] Oturumu Ayır",

        (Lang::Az, Key::AccPinTitle) => "Panel PIN Kilidi",
        (Lang::En, Key::AccPinTitle) => "Dashboard PIN Lock",
        (Lang::Ru, Key::AccPinTitle) => "PIN-блокировка панели",
        (Lang::Tr, Key::AccPinTitle) => "Panel PIN Kilidi",

        (Lang::Az, Key::AccAutoLock) => "avto-kilid",
        (Lang::En, Key::AccAutoLock) => "auto-lock",
        (Lang::Ru, Key::AccAutoLock) => "автоблокировка",
        (Lang::Tr, Key::AccAutoLock) => "oto-kilit",

        (Lang::Az, Key::AccPinActions) => "[p] PIN Qur / Dəyiş   [t] Vaxt   [d] PIN Söndür   [L] İndi Kilidlə",
        (Lang::En, Key::AccPinActions) => "[p] Setup / Change PIN   [t] Timeout   [d] Disable PIN   [L] Lock Now",
        (Lang::Ru, Key::AccPinActions) => "[p] Задать / сменить PIN   [t] Таймаут   [d] Откл. PIN   [L] Блок.",
        (Lang::Tr, Key::AccPinActions) => "[p] PIN Kur / Değiştir   [t] Süre   [d] PIN Kapat   [L] Şimdi Kilitle",

        (Lang::Az, Key::AccVaultTitle) => "Arxiv Saxlanc Qoruması",
        (Lang::En, Key::AccVaultTitle) => "Archive Vault Protection",
        (Lang::Ru, Key::AccVaultTitle) => "Защита хранилища архивов",
        (Lang::Tr, Key::AccVaultTitle) => "Arşiv Kasa Koruması",

        (Lang::Az, Key::AccVaultLabel) => "Saxlanc",
        (Lang::En, Key::AccVaultLabel) => "Vault",
        (Lang::Ru, Key::AccVaultLabel) => "Хранилище",
        (Lang::Tr, Key::AccVaultLabel) => "Kasa",

        // Network Shield
        (Lang::Az, Key::ShieldDirect) => "BİRBAŞA (QALXANSIZ)",
        (Lang::En, Key::ShieldDirect) => "DIRECT (UNPROXIED)",
        (Lang::Ru, Key::ShieldDirect) => "НАПРЯМУЮ (БЕЗ ЩИТА)",
        (Lang::Tr, Key::ShieldDirect) => "DOĞRUDAN (KALKANSIZ)",

        (Lang::Az, Key::ShieldProtected) => "QORUNUR",
        (Lang::En, Key::ShieldProtected) => "PROTECTED",
        (Lang::Ru, Key::ShieldProtected) => "ЗАЩИЩЕНО",
        (Lang::Tr, Key::ShieldProtected) => "KORUNUYOR",

        (Lang::Az, Key::ShieldBlocked) => "KILL-SWITCH BLOKLADI",
        (Lang::En, Key::ShieldBlocked) => "KILL-SWITCH BLOCKED",
        (Lang::Ru, Key::ShieldBlocked) => "БЛОКИРОВКА KILL-SWITCH",
        (Lang::Tr, Key::ShieldBlocked) => "KILL-SWITCH ENGELLEDİ",

        (Lang::Az, Key::ShieldMode) => "Rejim",
        (Lang::En, Key::ShieldMode) => "Mode",
        (Lang::Ru, Key::ShieldMode) => "Режим",
        (Lang::Tr, Key::ShieldMode) => "Mod",

        (Lang::Az, Key::ShieldExit) => "Çıxış IP",
        (Lang::En, Key::ShieldExit) => "Exit IP",
        (Lang::Ru, Key::ShieldExit) => "Выходной IP",
        (Lang::Tr, Key::ShieldExit) => "Çıkış IP",

        (Lang::Az, Key::ShieldLatency) => "Gecikmə",
        (Lang::En, Key::ShieldLatency) => "Latency",
        (Lang::Ru, Key::ShieldLatency) => "Задержка",
        (Lang::Tr, Key::ShieldLatency) => "Gecikme",

        (Lang::Az, Key::ShieldRotations) => "Rotasiya",
        (Lang::En, Key::ShieldRotations) => "Rotations",
        (Lang::Ru, Key::ShieldRotations) => "Ротации",
        (Lang::Tr, Key::ShieldRotations) => "Rotasyon",

        (Lang::Az, Key::ShieldTor) => "Tor",
        (Lang::En, Key::ShieldTor) => "Tor",
        (Lang::Ru, Key::ShieldTor) => "Tor",
        (Lang::Tr, Key::ShieldTor) => "Tor",

        (Lang::Az, Key::ShieldBridges) => "Körpülər",
        (Lang::En, Key::ShieldBridges) => "Bridges",
        (Lang::Ru, Key::ShieldBridges) => "Мосты",
        (Lang::Tr, Key::ShieldBridges) => "Köprüler",

        (Lang::Az, Key::ShieldKillSwitch) => "Kill-Switch",
        (Lang::En, Key::ShieldKillSwitch) => "Kill-Switch",
        (Lang::Ru, Key::ShieldKillSwitch) => "Kill-Switch",
        (Lang::Tr, Key::ShieldKillSwitch) => "Kill-Switch",

        (Lang::Az, Key::ShieldAutoRotate) => "Avto-Rotasiya",
        (Lang::En, Key::ShieldAutoRotate) => "Auto-Rotate",
        (Lang::Ru, Key::ShieldAutoRotate) => "Авто-ротация",
        (Lang::Tr, Key::ShieldAutoRotate) => "Oto-Rotasyon",

        (Lang::Az, Key::ShieldSticky) => "Sessiya Qoruma",
        (Lang::En, Key::ShieldSticky) => "Sticky",
        (Lang::Ru, Key::ShieldSticky) => "Привязка",
        (Lang::Tr, Key::ShieldSticky) => "Sabit Oturum",

        (Lang::Az, Key::ShieldRouting) => "Yönləndirmə",
        (Lang::En, Key::ShieldRouting) => "Routing",
        (Lang::Ru, Key::ShieldRouting) => "Маршруты",
        (Lang::Tr, Key::ShieldRouting) => "Yönlendirme",

        (Lang::Az, Key::ShieldDirectFast) => "Sürətli Birbaşa",
        (Lang::En, Key::ShieldDirectFast) => "Fast Direct",
        (Lang::Ru, Key::ShieldDirectFast) => "Быстро напрямую",
        (Lang::Tr, Key::ShieldDirectFast) => "Hızlı Doğrudan",

        (Lang::Az, Key::ShieldViaShield) => "Qalxanla",
        (Lang::En, Key::ShieldViaShield) => "Shield",
        (Lang::Ru, Key::ShieldViaShield) => "Через Щит",
        (Lang::Tr, Key::ShieldViaShield) => "Kalkanla",

        (Lang::Az, Key::ShieldProxyPool) => "Proxy Hovuzu",
        (Lang::En, Key::ShieldProxyPool) => "Proxy Pool",
        (Lang::Ru, Key::ShieldProxyPool) => "Пул прокси",
        (Lang::Tr, Key::ShieldProxyPool) => "Proxy Havuzu",

        (Lang::Az, Key::ShieldHealthy) => "sağlam",
        (Lang::En, Key::ShieldHealthy) => "healthy",
        (Lang::Ru, Key::ShieldHealthy) => "работает",
        (Lang::Tr, Key::ShieldHealthy) => "sağlıklı",

        (Lang::Az, Key::ShieldTotal) => "cəmi",
        (Lang::En, Key::ShieldTotal) => "total",
        (Lang::Ru, Key::ShieldTotal) => "всего",
        (Lang::Tr, Key::ShieldTotal) => "toplam",

        (Lang::Az, Key::ShieldEmptyProxies) => "Şəxsi proxy əlavə edilməyib. [a] ilə SOCKS5/HTTP əlavə edin və ya [m] ilə Tor seçin.",
        (Lang::En, Key::ShieldEmptyProxies) => "No personal proxies configured. Press [a] to add SOCKS5/HTTP proxy, or [m] for Tor.",
        (Lang::Ru, Key::ShieldEmptyProxies) => "Прокси не добавлены. Нажмите [a] для SOCKS5/HTTP или [m] для Tor.",
        (Lang::Tr, Key::ShieldEmptyProxies) => "Kişisel proxy yok. [a] ile SOCKS5/HTTP ekleyin veya [m] ile Tor seçin.",

        (Lang::Az, Key::ShieldBinaries) => "Mühərriklər",
        (Lang::En, Key::ShieldBinaries) => "Binaries",
        (Lang::Ru, Key::ShieldBinaries) => "Бинарники",
        (Lang::Tr, Key::ShieldBinaries) => "Motorlar",

        (Lang::Az, Key::ShieldTorError) => "Tor Xətası",
        (Lang::En, Key::ShieldTorError) => "Tor Error",
        (Lang::Ru, Key::ShieldTorError) => "Ошибка Tor",
        (Lang::Tr, Key::ShieldTorError) => "Tor Hatası",

        // System, Logs, Daemon, Storage, Backup, Gateway, Alerts
        (Lang::Az, Key::SysTabSettings) => "Ayarlar",
        (Lang::En, Key::SysTabSettings) => "Settings",
        (Lang::Ru, Key::SysTabSettings) => "Настройки",
        (Lang::Tr, Key::SysTabSettings) => "Ayarlar",

        (Lang::Az, Key::SysTabLogs) => "Canlı Loglar",
        (Lang::En, Key::SysTabLogs) => "Live Logs",
        (Lang::Ru, Key::SysTabLogs) => "Живые логи",
        (Lang::Tr, Key::SysTabLogs) => "Canlı Loglar",

        (Lang::Az, Key::SysTabDaemon) => "Xidmət və Mühərrik",
        (Lang::En, Key::SysTabDaemon) => "Daemon & Engines",
        (Lang::Ru, Key::SysTabDaemon) => "Служба и движки",
        (Lang::Tr, Key::SysTabDaemon) => "Servis ve Motorlar",

        (Lang::Az, Key::LogsLevel) => "Səviyyə",
        (Lang::En, Key::LogsLevel) => "Level",
        (Lang::Ru, Key::LogsLevel) => "Уровень",
        (Lang::Tr, Key::LogsLevel) => "Seviye",

        (Lang::Az, Key::LogsCategoryAll) => "Hamısı",
        (Lang::En, Key::LogsCategoryAll) => "All",
        (Lang::Ru, Key::LogsCategoryAll) => "Все",
        (Lang::Tr, Key::LogsCategoryAll) => "Tümü",

        (Lang::Az, Key::LogsCategoryNetwork) => "Şəbəkə / Proxy",
        (Lang::En, Key::LogsCategoryNetwork) => "Network / Proxy",
        (Lang::Ru, Key::LogsCategoryNetwork) => "Сеть / Прокси",
        (Lang::Tr, Key::LogsCategoryNetwork) => "Ağ / Proxy",

        (Lang::Az, Key::LogsProblemsOnly) => "Xəta+Xəbərdarlıq",
        (Lang::En, Key::LogsProblemsOnly) => "Problems W+E",
        (Lang::Ru, Key::LogsProblemsOnly) => "Ошибки W+E",
        (Lang::Tr, Key::LogsProblemsOnly) => "Sorunlar W+E",

        (Lang::Az, Key::LogsFollow) => "İzlə",
        (Lang::En, Key::LogsFollow) => "Follow",
        (Lang::Ru, Key::LogsFollow) => "Следить",
        (Lang::Tr, Key::LogsFollow) => "Takip",

        (Lang::Az, Key::LogsEntries) => "qeyd",
        (Lang::En, Key::LogsEntries) => "entries",
        (Lang::Ru, Key::LogsEntries) => "записей",
        (Lang::Tr, Key::LogsEntries) => "kayıt",

        (Lang::Az, Key::LogsDiagSession) => "Sessiya",
        (Lang::En, Key::LogsDiagSession) => "Session",
        (Lang::Ru, Key::LogsDiagSession) => "Сессия",
        (Lang::Tr, Key::LogsDiagSession) => "Oturum",

        (Lang::Az, Key::LogsDiagGateway) => "Bulud API",
        (Lang::En, Key::LogsDiagGateway) => "Cloud API",
        (Lang::Ru, Key::LogsDiagGateway) => "Облачный API",
        (Lang::Tr, Key::LogsDiagGateway) => "Bulut API",

        (Lang::Az, Key::LogsDiagShield) => "Qalxan",
        (Lang::En, Key::LogsDiagShield) => "Shield",
        (Lang::Ru, Key::LogsDiagShield) => "Щит",
        (Lang::Tr, Key::LogsDiagShield) => "Kalkan",

        (Lang::Az, Key::DaemonServiceTitle) => "Arxa Plan Xidməti",
        (Lang::En, Key::DaemonServiceTitle) => "Background Service",
        (Lang::Ru, Key::DaemonServiceTitle) => "Фоновая служба",
        (Lang::Tr, Key::DaemonServiceTitle) => "Arka Plan Servisi",

        (Lang::Az, Key::DaemonEnginesTitle) => "Endirmə Mühərrikləri",
        (Lang::En, Key::DaemonEnginesTitle) => "Download Engines",
        (Lang::Ru, Key::DaemonEnginesTitle) => "Движки загрузки",
        (Lang::Tr, Key::DaemonEnginesTitle) => "İndirme Motorları",

        (Lang::Az, Key::DaemonReleaseTitle) => "Yeniləmə Yoxlaması",
        (Lang::En, Key::DaemonReleaseTitle) => "Release Check",
        (Lang::Ru, Key::DaemonReleaseTitle) => "Проверка обновлений",
        (Lang::Tr, Key::DaemonReleaseTitle) => "Güncelleme Kontrolü",

        (Lang::Az, Key::DaemonAddress) => "Ünvan",
        (Lang::En, Key::DaemonAddress) => "Address",
        (Lang::Ru, Key::DaemonAddress) => "Адрес",
        (Lang::Tr, Key::DaemonAddress) => "Adres",

        (Lang::Az, Key::StorageArchives) => "Arxivlər",
        (Lang::En, Key::StorageArchives) => "Archives",
        (Lang::Ru, Key::StorageArchives) => "Архивы",
        (Lang::Tr, Key::StorageArchives) => "Arşivler",

        (Lang::Az, Key::StorageDb) => "Verilənlər",
        (Lang::En, Key::StorageDb) => "DB",
        (Lang::Ru, Key::StorageDb) => "БД",
        (Lang::Tr, Key::StorageDb) => "VT",

        (Lang::Az, Key::StorageCache) => "Keş",
        (Lang::En, Key::StorageCache) => "Cache",
        (Lang::Ru, Key::StorageCache) => "Кэш",
        (Lang::Tr, Key::StorageCache) => "Önbellek",

        (Lang::Az, Key::StorageLogsOrphans) => "Log/Artıq",
        (Lang::En, Key::StorageLogsOrphans) => "Logs/Orphans",
        (Lang::Ru, Key::StorageLogsOrphans) => "Логи/Мусор",
        (Lang::Tr, Key::StorageLogsOrphans) => "Log/Artık",

        (Lang::Az, Key::StorageFiles) => "fayl",
        (Lang::En, Key::StorageFiles) => "files",
        (Lang::Ru, Key::StorageFiles) => "файлов",
        (Lang::Tr, Key::StorageFiles) => "dosya",

        (Lang::Az, Key::BackupFullJson) => "Tam Ehtiyat Nüsxə (JSON)",
        (Lang::En, Key::BackupFullJson) => "Export Full Backup (JSON)",
        (Lang::Ru, Key::BackupFullJson) => "Полный экспорт (JSON)",
        (Lang::Tr, Key::BackupFullJson) => "Tam Yedek Dışa Aktar (JSON)",

        (Lang::Az, Key::BackupFullJsonDesc) => "Profillər, ayarlar, izləyici hovuzları və bildiriş qaydaları",
        (Lang::En, Key::BackupFullJsonDesc) => "Profiles, settings, follower pools & notification rules",
        (Lang::Ru, Key::BackupFullJsonDesc) => "Профили, настройки, пулы подписчиков и правила уведомлений",
        (Lang::Tr, Key::BackupFullJsonDesc) => "Profiller, ayarlar, takipçi havuzları ve bildirim kuralları",

        (Lang::Az, Key::BackupTargetsJson) => "Yalnız Profillər (JSON)",
        (Lang::En, Key::BackupTargetsJson) => "Export Profiles Only (JSON)",
        (Lang::Ru, Key::BackupTargetsJson) => "Только профили (JSON)",
        (Lang::Tr, Key::BackupTargetsJson) => "Sadece Profiller (JSON)",

        (Lang::Az, Key::BackupTargetsJsonDesc) => "Siyasətlərlə birlikdə daşına bilən profil siyahısı",
        (Lang::En, Key::BackupTargetsJsonDesc) => "Portable profile list with policies",
        (Lang::Ru, Key::BackupTargetsJsonDesc) => "Переносимый список профилей с политиками",
        (Lang::Tr, Key::BackupTargetsJsonDesc) => "Politikalarıyla taşınabilir profil listesi",

        (Lang::Az, Key::BackupTargetsCsv) => "Profil Cədvəli (CSV)",
        (Lang::En, Key::BackupTargetsCsv) => "Export Profiles Table (CSV)",
        (Lang::Ru, Key::BackupTargetsCsv) => "Таблица профилей (CSV)",
        (Lang::Tr, Key::BackupTargetsCsv) => "Profil Tablosu (CSV)",

        (Lang::Az, Key::BackupTargetsCsvDesc) => "Excel / cədvəl redaktorları üçün CSV ixracı",
        (Lang::En, Key::BackupTargetsCsvDesc) => "Spreadsheet-ready CSV export",
        (Lang::Ru, Key::BackupTargetsCsvDesc) => "Экспорт CSV для таблиц",
        (Lang::Tr, Key::BackupTargetsCsvDesc) => "E-tablo uyumlu CSV dışa aktarma",

        (Lang::Az, Key::BackupRestoreMerge) => "Ehtiyat Nüsxəni Bərpa Et (Birləşdir)",
        (Lang::En, Key::BackupRestoreMerge) => "Restore Backup (Merge)",
        (Lang::Ru, Key::BackupRestoreMerge) => "Восстановить (объединить)",
        (Lang::Tr, Key::BackupRestoreMerge) => "Yedeği Geri Yükle (Birleştir)",

        (Lang::Az, Key::BackupRestoreMergeDesc) => "JSON və ya CSV idxal et, uyğun profilləri yenilə",
        (Lang::En, Key::BackupRestoreMergeDesc) => "Import JSON or CSV file, updating matching profiles",
        (Lang::Ru, Key::BackupRestoreMergeDesc) => "Импорт JSON/CSV с обновлением существующих профилей",
        (Lang::Tr, Key::BackupRestoreMergeDesc) => "JSON veya CSV içe aktar, eşleşen profilleri güncelle",

        (Lang::Az, Key::BackupRestoreSkip) => "Ehtiyat Nüsxəni Bərpa Et (Mövcudu Ötür)",
        (Lang::En, Key::BackupRestoreSkip) => "Restore Backup (Skip Existing)",
        (Lang::Ru, Key::BackupRestoreSkip) => "Восстановить (пропустить существующие)",
        (Lang::Tr, Key::BackupRestoreSkip) => "Yedeği Geri Yükle (Mevcutları Atla)",

        (Lang::Az, Key::BackupRestoreSkipDesc) => "Mövcud profilləri dəyişmədən yalnız yeniləri əlavə et",
        (Lang::En, Key::BackupRestoreSkipDesc) => "Import only new profiles without overwriting",
        (Lang::Ru, Key::BackupRestoreSkipDesc) => "Импортировать только новые профили",
        (Lang::Tr, Key::BackupRestoreSkipDesc) => "Mevcutların üzerine yazmadan sadece yenileri ekle",

        (Lang::Az, Key::GatewayQuota) => "Kvota",
        (Lang::En, Key::GatewayQuota) => "Quota",
        (Lang::Ru, Key::GatewayQuota) => "Квота",
        (Lang::Tr, Key::GatewayQuota) => "Kota",

        (Lang::Az, Key::GatewayScopes) => "Sahələr",
        (Lang::En, Key::GatewayScopes) => "Scopes",
        (Lang::Ru, Key::GatewayScopes) => "Области",
        (Lang::Tr, Key::GatewayScopes) => "Kapsamlar",

        (Lang::Az, Key::GatewayEndpoint) => "Ünvan",
        (Lang::En, Key::GatewayEndpoint) => "Endpoint",
        (Lang::Ru, Key::GatewayEndpoint) => "Сервер",
        (Lang::Tr, Key::GatewayEndpoint) => "Uç Nokta",

        (Lang::Az, Key::GatewayLastTest) => "Son Test",
        (Lang::En, Key::GatewayLastTest) => "Last Test",
        (Lang::Ru, Key::GatewayLastTest) => "Последний тест",
        (Lang::Tr, Key::GatewayLastTest) => "Son Test",

        (Lang::Az, Key::GatewayTestHint) => "Yoxlamaq üçün [t], 0-kredit balans üçün [b] basın",
        (Lang::En, Key::GatewayTestHint) => "Press [t] to test or [b] for 0-credit balance sync",
        (Lang::Ru, Key::GatewayTestHint) => "Нажмите [t] для теста или [b] для синхр. баланса (0 кред.)",
        (Lang::Tr, Key::GatewayTestHint) => "Test için [t], 0-kredi bakiye eşitleme için [b] basın",

        (Lang::Az, Key::GatewayProviders) => "Provayderlər",
        (Lang::En, Key::GatewayProviders) => "Providers",
        (Lang::Ru, Key::GatewayProviders) => "Провайдеры",
        (Lang::Tr, Key::GatewayProviders) => "Sağlayıcılar",

        (Lang::Az, Key::GatewayCoverage) => "Əhatə",
        (Lang::En, Key::GatewayCoverage) => "Coverage",
        (Lang::Ru, Key::GatewayCoverage) => "Покрытие",
        (Lang::Tr, Key::GatewayCoverage) => "Kapsam",

        (Lang::Az, Key::GatewaySyncBalances) => "Balansları Yenilə",
        (Lang::En, Key::GatewaySyncBalances) => "Sync Balances",
        (Lang::Ru, Key::GatewaySyncBalances) => "Синхр. балансы",
        (Lang::Tr, Key::GatewaySyncBalances) => "Bakiyeleri Eşitle",

        (Lang::Az, Key::AlertsRulesTitle) => "Bildiriş Qaydaları",
        (Lang::En, Key::AlertsRulesTitle) => "Notification Rules",
        (Lang::Ru, Key::AlertsRulesTitle) => "Правила уведомлений",
        (Lang::Tr, Key::AlertsRulesTitle) => "Bildirim Kuralları",

        (Lang::Az, Key::AlertsGlobalDefault) => "Qlobal Standart",
        (Lang::En, Key::AlertsGlobalDefault) => "Global Default",
        (Lang::Ru, Key::AlertsGlobalDefault) => "Глобальные по умолч.",
        (Lang::Tr, Key::AlertsGlobalDefault) => "Genel Varsayılan",

        (Lang::Az, Key::AlertsUnreadOnly) => "(Yalnız oxunmamış)",
        (Lang::En, Key::AlertsUnreadOnly) => "(Unread only)",
        (Lang::Ru, Key::AlertsUnreadOnly) => "(Только непрочит.)",
        (Lang::Tr, Key::AlertsUnreadOnly) => "(Sadece okunmamış)",

        (Lang::Az, Key::InspectorTitle) => "İnspektor",
        (Lang::En, Key::InspectorTitle) => "Inspector",
        (Lang::Ru, Key::InspectorTitle) => "Инспектор",
        (Lang::Tr, Key::InspectorTitle) => "Denetçi",

        (Lang::Az, Key::InspectorNoSelection) => "Seçim yoxdur",
        (Lang::En, Key::InspectorNoSelection) => "Nothing selected",
        (Lang::Ru, Key::InspectorNoSelection) => "Ничего не выбрано",
        (Lang::Tr, Key::InspectorNoSelection) => "Seçim yok",

        (Lang::Az, Key::NotSet) => "Təyin edilməyib",
        (Lang::En, Key::NotSet) => "Not set",
        (Lang::Ru, Key::NotSet) => "Не задано",
        (Lang::Tr, Key::NotSet) => "Ayarlanmadı",

        (Lang::Az, Key::Configured) => "Quraşdırılıb",
        (Lang::En, Key::Configured) => "Configured",
        (Lang::Ru, Key::Configured) => "Настроено",
        (Lang::Tr, Key::Configured) => "Yapılandırıldı",

        // Settings labels
        (Lang::Az, Key::SetSpeedPreset) => "Arxiv Sürət Rejimi",
        (Lang::En, Key::SetSpeedPreset) => "Speed Preset",
        (Lang::Ru, Key::SetSpeedPreset) => "Режим скорости",
        (Lang::Tr, Key::SetSpeedPreset) => "Arşiv Hız Modu",

        (Lang::Az, Key::SetDownloadWorkers) => "Endirmə İşçiləri",
        (Lang::En, Key::SetDownloadWorkers) => "Download Workers",
        (Lang::Ru, Key::SetDownloadWorkers) => "Потоки загрузки",
        (Lang::Tr, Key::SetDownloadWorkers) => "İndirme İşçileri",

        (Lang::Az, Key::SetMaxPostsLimit) => "Maks. Paylaşım Limiti",
        (Lang::En, Key::SetMaxPostsLimit) => "Max Posts Sync Limit",
        (Lang::Ru, Key::SetMaxPostsLimit) => "Лимит постов синхр.",
        (Lang::Tr, Key::SetMaxPostsLimit) => "Maks. Gönderi Limiti",

        (Lang::Az, Key::SetAutoDownload) => "Avtomatik Media Endirmə",
        (Lang::En, Key::SetAutoDownload) => "Auto Download Media",
        (Lang::Ru, Key::SetAutoDownload) => "Автозагрузка медиа",
        (Lang::Tr, Key::SetAutoDownload) => "Otomatik Medya İndir",

        (Lang::Az, Key::SetVideoQuality) => "Video Keyfiyyəti",
        (Lang::En, Key::SetVideoQuality) => "Video Quality",
        (Lang::Ru, Key::SetVideoQuality) => "Качество видео",
        (Lang::Tr, Key::SetVideoQuality) => "Video Kalitesi",

        (Lang::Az, Key::SetVideoEngine) => "Video Mühərriki (yt-dlp)",
        (Lang::En, Key::SetVideoEngine) => "Video Engine (yt-dlp)",
        (Lang::Ru, Key::SetVideoEngine) => "Видео движок (yt-dlp)",
        (Lang::Tr, Key::SetVideoEngine) => "Video Motoru (yt-dlp)",

        (Lang::Az, Key::SetCommentConcurrency) => "Şərh Arxivi Paralelliyi",
        (Lang::En, Key::SetCommentConcurrency) => "Comment Archive Workers",
        (Lang::Ru, Key::SetCommentConcurrency) => "Потоки архива комм.",
        (Lang::Tr, Key::SetCommentConcurrency) => "Yorum Arşivi İşçileri",

        (Lang::Az, Key::SetCommentMaxPerPost) => "Paylaşım Başı Maks. Şərh",
        (Lang::En, Key::SetCommentMaxPerPost) => "Max Comments Per Post",
        (Lang::Ru, Key::SetCommentMaxPerPost) => "Макс. комм. на пост",
        (Lang::Tr, Key::SetCommentMaxPerPost) => "Gönderi Başı Maks. Yorum",

        (Lang::Az, Key::SetFollowerPool) => "İzləyici Yığım Hovuzu",
        (Lang::En, Key::SetFollowerPool) => "Follower Batching Pool",
        (Lang::Ru, Key::SetFollowerPool) => "Пул батчинга подписч.",
        (Lang::Tr, Key::SetFollowerPool) => "Takipçi Toplama Havuzu",

        (Lang::Az, Key::SetPoolDigest) => "Hovuz Xülasə Müddəti (dəq)",
        (Lang::En, Key::SetPoolDigest) => "Pool Digest Interval (min)",
        (Lang::Ru, Key::SetPoolDigest) => "Дайджест пула (мин)",
        (Lang::Tr, Key::SetPoolDigest) => "Havuz Özet Aralığı (dk)",

        (Lang::Az, Key::SetPoolCooldown) => "Hovuz Gözləmə (dəq)",
        (Lang::En, Key::SetPoolCooldown) => "Pool Cooldown (min)",
        (Lang::Ru, Key::SetPoolCooldown) => "Пауза пула (мин)",
        (Lang::Tr, Key::SetPoolCooldown) => "Havuz Bekleme (dk)",

        (Lang::Az, Key::SetAntiFlicker) => "İzləyici Anti-Titrəmə",
        (Lang::En, Key::SetAntiFlicker) => "Follower Anti-Flicker",
        (Lang::Ru, Key::SetAntiFlicker) => "Анти-дребезг подписч.",
        (Lang::Tr, Key::SetAntiFlicker) => "Takipçi Titreme Önleme",

        (Lang::Az, Key::SetCompletenessGuard) => "Siyahı Tamlıq Qoruması",
        (Lang::En, Key::SetCompletenessGuard) => "List Completeness Guard",
        (Lang::Ru, Key::SetCompletenessGuard) => "Защита полноты списка",
        (Lang::Tr, Key::SetCompletenessGuard) => "Liste Bütünlük Koruması",

        (Lang::Az, Key::SetRepostsTracking) => "Repost İzləmə",
        (Lang::En, Key::SetRepostsTracking) => "Reposts Tracking",
        (Lang::Ru, Key::SetRepostsTracking) => "Отслеживание репостов",
        (Lang::Tr, Key::SetRepostsTracking) => "Repost Takibi",

        (Lang::Az, Key::SetCacheReposts) => "Açıldıqda Repostu Keşlə",
        (Lang::En, Key::SetCacheReposts) => "Cache Reposts On Open",
        (Lang::Ru, Key::SetCacheReposts) => "Кэш репостов при откр.",
        (Lang::Tr, Key::SetCacheReposts) => "Açılınca Repost Önbellekle",

        (Lang::Az, Key::SetLogMaxEntries) => "Maks. Log Tutumu",
        (Lang::En, Key::SetLogMaxEntries) => "Log Max Entries",
        (Lang::Ru, Key::SetLogMaxEntries) => "Макс. записей логов",
        (Lang::Tr, Key::SetLogMaxEntries) => "Maks. Log Kapasitesi",

        (Lang::Az, Key::SetLogMinLevel) => "Minimum Log Səviyyəsi",
        (Lang::En, Key::SetLogMinLevel) => "Log Minimum Level",
        (Lang::Ru, Key::SetLogMinLevel) => "Мин. уровень логов",
        (Lang::Tr, Key::SetLogMinLevel) => "Minimum Log Seviyesi",

        (Lang::Az, Key::SetTermuxAlerts) => "Termux Bildirişləri",
        (Lang::En, Key::SetTermuxAlerts) => "Termux Alerts",
        (Lang::Ru, Key::SetTermuxAlerts) => "Уведомления Termux",
        (Lang::Tr, Key::SetTermuxAlerts) => "Termux Bildirimleri",

        (Lang::Az, Key::SetTelegramToken) => "Telegram Bot Tokeni",
        (Lang::En, Key::SetTelegramToken) => "Telegram Bot Token",
        (Lang::Ru, Key::SetTelegramToken) => "Токен Telegram-бота",
        (Lang::Tr, Key::SetTelegramToken) => "Telegram Bot Tokenı",

        (Lang::Az, Key::SetTelegramChatId) => "Telegram Çat ID",
        (Lang::En, Key::SetTelegramChatId) => "Telegram Chat ID",
        (Lang::Ru, Key::SetTelegramChatId) => "Telegram Chat ID",
        (Lang::Tr, Key::SetTelegramChatId) => "Telegram Sohbet ID",

        (Lang::Az, Key::SetLanguage) => "İnterfeys Dili",
        (Lang::En, Key::SetLanguage) => "Language",
        (Lang::Ru, Key::SetLanguage) => "Язык интерфейса",
        (Lang::Tr, Key::SetLanguage) => "Arayüz Dili",

        (Lang::Az, Key::SetTheme) => "Terminal Teması",
        (Lang::En, Key::SetTheme) => "Terminal Theme",
        (Lang::Ru, Key::SetTheme) => "Тема терминала",
        (Lang::Tr, Key::SetTheme) => "Terminal Teması",

        (Lang::Az, Key::SetExportDir) => "İxrac Qovluğu",
        (Lang::En, Key::SetExportDir) => "Export Folder",
        (Lang::Ru, Key::SetExportDir) => "Папка экспорта",
        (Lang::Tr, Key::SetExportDir) => "Dışa Aktarma Klasörü",

        (Lang::Az, Key::SetAskExportPath) => "İxrac Yolunu Soruş",
        (Lang::En, Key::SetAskExportPath) => "Ask Export Path",
        (Lang::Ru, Key::SetAskExportPath) => "Спрашивать путь экспорта",
        (Lang::Tr, Key::SetAskExportPath) => "Dışa Aktarma Yolunu Sor",
    }
}

/// Concise 4-language inline localization helper for CLI/TUI strings.
pub fn loc(
    lang: Lang,
    az: &'static str,
    en: &'static str,
    ru: &'static str,
    tr_s: &'static str,
) -> &'static str {
    match lang {
        Lang::Az => az,
        Lang::En => en,
        Lang::Ru => ru,
        Lang::Tr => tr_s,
    }
}

pub fn t_yes_no(lang: Lang, b: bool) -> &'static str {
    if b {
        loc(lang, "Bəli", "Yes", "Да", "Evet")
    } else {
        loc(lang, "Xeyr", "No", "Нет", "Hayır")
    }
}

pub fn t_gateway_status(lang: Lang, status: &str, daily_reached: bool) -> &'static str {
    if daily_reached && status == "active" {
        return loc(
            lang,
            "Günlük limit",
            "Daily cap",
            "Дневной лимит",
            "Günlük limit",
        );
    }
    match status {
        "active" => tr(lang, Key::Active),
        "paused" => tr(lang, Key::Paused),
        "archived" => loc(lang, "Gözləmədə", "Archived", "В архиве", "Arşivde"),
        "quota_exceeded" => loc(lang, "Limit dolub", "Quota full", "Лимит исчерпан", "Kota dolu"),
        "daily_limit" => loc(
            lang,
            "Günlük limit",
            "Daily cap",
            "Дневной лимит",
            "Günlük limit",
        ),
        "cooldown" => loc(lang, "Gözləmə", "Cooldown", "Пауза", "Bekleme"),
        "invalid_key" => loc(
            lang,
            "Keçərsiz açar",
            "Invalid key",
            "Неверный ключ",
            "Geçersiz anahtar",
        ),
        _ => loc(lang, "Naməlum", "Unknown", "Неизвестно", "Bilinmiyor"),
    }
}

pub fn t_gateway_mode(lang: Lang, mode: &str) -> &'static str {
    match mode.trim().to_ascii_lowercase().as_str() {
        "off" => tr(lang, Key::Off),
        "fallback" => loc(lang, "Ehtiyat", "Fallback", "Резервный", "Yedek"),
        "priority" => loc(lang, "Prioritet", "Priority", "Приоритет", "Öncelikli"),
        _ => tr(lang, Key::Off),
    }
}

pub fn t_capability(lang: Lang, cap: &str) -> &'static str {
    match cap.trim().to_ascii_lowercase().as_str() {
        "profiles" => tr(lang, Key::NavProfiles),
        "posts" => tr(lang, Key::LblPosts),
        "reels" => "Reels",
        "stories" => loc(lang, "Hekayələr", "Stories", "Истории", "Hikayeler"),
        "highlights" => loc(lang, "Önə çıxanlar", "Highlights", "Актуальное", "Öne çıkanlar"),
        "comments" => tr(lang, Key::TabComments),
        "tagged" | "tagged_posts" => loc(lang, "Etiketlər", "Tagged", "Отметки", "Etiketlenen"),
        "audience" => loc(lang, "Auditoriya", "Audience", "Аудитория", "Kitle"),
        _ => loc(lang, "Digər", "Other", "Другое", "Diğer"),
    }
}

pub fn t_target_status(lang: Lang, status: &str) -> &'static str {
    match status.trim().to_ascii_lowercase().as_str() {
        "active" => tr(lang, Key::Active),
        "paused" => tr(lang, Key::Paused),
        "error" => tr(lang, Key::Failed),
        _ => tr(lang, Key::Active),
    }
}

pub fn t_download_status(lang: Lang, status: &str) -> &'static str {
    match status.trim().to_ascii_lowercase().as_str() {
        "downloading" => tr(lang, Key::Downloading),
        "queued" => tr(lang, Key::Queued),
        "paused" => tr(lang, Key::Paused),
        "completed" => tr(lang, Key::Completed),
        "failed" => tr(lang, Key::Failed),
        "cancelled" => loc(lang, "Ləğv edilib", "Cancelled", "Отменено", "İptal edildi"),
        _ => tr(lang, Key::Queued),
    }
}

pub fn t_shield_mode(lang: Lang, mode: &str) -> &'static str {
    match mode.trim().to_ascii_lowercase().as_str() {
        "direct" => tr(lang, Key::ShieldDirect),
        "tor" => "TOR",
        "proxy" => "PROXY",
        "smart" => loc(lang, "Ağıllı", "Smart", "Умный", "Akıllı"),
        _ => tr(lang, Key::ShieldDirect),
    }
}

pub fn t_proxy_status(lang: Lang, enabled: bool, status: &str) -> &'static str {
    if !enabled {
        return tr(lang, Key::Disabled);
    }
    match status.trim().to_ascii_lowercase().as_str() {
        "healthy" => tr(lang, Key::ShieldHealthy),
        "cooldown" => loc(lang, "Gözləmə", "Cooldown", "Пауза", "Bekleme"),
        "degraded" => loc(lang, "Zəif", "Degraded", "Сбой", "Zayıf"),
        "offline" => tr(lang, Key::StatusOffline),
        _ => loc(lang, "Gözləyir", "Untested", "Не провер.", "Test yok"),
    }
}

pub fn t_tor_state(lang: Lang, state: &str) -> &'static str {
    match state.trim().to_ascii_lowercase().as_str() {
        "ready" => tr(lang, Key::Ready),
        "bootstrapping" | "connecting" => {
            loc(lang, "Qoşulur", "Connecting", "Подключение", "Bağlanıyor")
        }
        "error" => tr(lang, Key::Failed),
        _ => loc(lang, "Dayanıb", "Stopped", "Остановлен", "Durduruldu"),
    }
}

pub fn t_weekday(lang: Lang, idx: usize) -> &'static str {
    const AZ: [&str; 7] = ["B.e", "Ç.a", "Çər", "C.a", "Cüm", "Şən", "Baz"];
    const EN: [&str; 7] = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"];
    const RU: [&str; 7] = ["Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс"];
    const TR: [&str; 7] = ["Pzt", "Sal", "Çar", "Per", "Cum", "Cmt", "Paz"];
    let i = idx.min(6);
    match lang {
        Lang::Az => AZ[i],
        Lang::En => EN[i],
        Lang::Ru => RU[i],
        Lang::Tr => TR[i],
    }
}

pub fn t_activity_range(lang: Lang, range: &str) -> &'static str {
    match range {
        "30d" => loc(lang, "30 gün", "30d", "30 дн", "30 gün"),
        "90d" => loc(lang, "90 gün", "90d", "90 дн", "90 gün"),
        "1y" => loc(lang, "1 il", "1y", "1 год", "1 yıl"),
        "all" => tr(lang, Key::All),
        "24h" => loc(lang, "24 saat", "24h", "24 ч", "24 sa"),
        "7d" => loc(lang, "7 gün", "7d", "7 дн", "7 gün"),
        _ => tr(lang, Key::All),
    }
}

pub fn t_activity_cat(lang: Lang, cat: &str) -> &'static str {
    match cat {
        "posts" => tr(lang, Key::LblPosts),
        "stories" => loc(lang, "Hekayələr", "Stories", "Истории", "Hikayeler"),
        "reposts" => tr(lang, Key::TabReposts),
        "changes" => loc(lang, "Dəyişikliklər", "Changes", "Изменения", "Değişiklikler"),
        _ => tr(lang, Key::All),
    }
}

