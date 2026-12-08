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
    OfflineStartHint,
    OfflineRetryHint,
    LockTitle,
    LockSubtitle,
    LockEnterPin,
    LockWrongPin,
    LockRateLimited,
    MicroScreenHint,
    CmdPaletteTitle,
    CmdPalettePlaceholder,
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
    ConfirmDeleteTitle,
    ConfirmYesNo,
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

        (Lang::Az, Key::EmptyComments) => "Şərh tapılmadı. Yeniləmək üçün [s] basın.",
        (Lang::En, Key::EmptyComments) => "No comments archived. Press [s] to sync.",
        (Lang::Ru, Key::EmptyComments) => "Комментариев нет. Нажмите [s] для загрузки.",
        (Lang::Tr, Key::EmptyComments) => "Yorum bulunamadı. Eşitlemek için [s] basın.",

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

        (Lang::Az, Key::ConfirmDeleteTitle) => "Təsdiq tələb olunur",
        (Lang::En, Key::ConfirmDeleteTitle) => "Confirm Action",
        (Lang::Ru, Key::ConfirmDeleteTitle) => "Подтвердите действие",
        (Lang::Tr, Key::ConfirmDeleteTitle) => "Onay Gerekli",

        (Lang::Az, Key::ConfirmYesNo) => "[y/Enter] Təsdiqlə   [n/Esc] İmtina",
        (Lang::En, Key::ConfirmYesNo) => "[y/Enter] Confirm   [n/Esc] Cancel",
        (Lang::Ru, Key::ConfirmYesNo) => "[y/Enter] Да   [n/Esc] Отмена",
        (Lang::Tr, Key::ConfirmYesNo) => "[y/Enter] Onayla   [n/Esc] İptal",

        (Lang::Az, Key::ActionDone) => "Tamamlandı",
        (Lang::En, Key::ActionDone) => "Done",
        (Lang::Ru, Key::ActionDone) => "Выполнено",
        (Lang::Tr, Key::ActionDone) => "Tamamlandı",

        (Lang::Az, Key::DaemonNotRunning) => {
            "Arxa plan xidməti işləmir. Başlatmaq üçün: instalogger start"
        }
        (Lang::En, Key::DaemonNotRunning) => {
            "Background service is not running. Start it with: instalogger start"
        }
        (Lang::Ru, Key::DaemonNotRunning) => {
            "Фоновая служба не запущена. Запустите: instalogger start"
        }
        (Lang::Tr, Key::DaemonNotRunning) => {
            "Arka plan servisi çalışmıyor. Başlatmak için: instalogger start"
        }

        (Lang::Az, Key::AuthRequiredHint) => {
            "Panel kilidlidir. Açmaq üçün: instalogger auth unlock"
        }
        (Lang::En, Key::AuthRequiredHint) => {
            "Dashboard is locked. Unlock with: instalogger auth unlock"
        }
        (Lang::Ru, Key::AuthRequiredHint) => {
            "Панель заблокирована. Разблокируйте: instalogger auth unlock"
        }
        (Lang::Tr, Key::AuthRequiredHint) => {
            "Panel kilitli. Açmak için: instalogger auth unlock"
        }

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
    }
}
