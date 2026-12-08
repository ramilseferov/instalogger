use crossterm::event::{KeyCode, KeyEvent, KeyEventKind, KeyModifiers};
use serde_json::json;
use std::collections::HashSet;
use std::time::{Duration, Instant};
use tokio::sync::mpsc;

use crate::api::dto::*;
use crate::api::ws::WsEvent;
use crate::api::{ApiClient, ApiError};
use crate::config::{CliConfig, Lang};
use crate::daemon;
use crate::i18n::{tr, Key};
use crate::theme::{Palette, TerminalCaps};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Screen {
    Offline,
    Locked,
    Main,
    ProfileDetail,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Workspace {
    Profiles = 0,
    Downloads = 1,
    Alerts = 2,
    Trackers = 3,
    Gateway = 4,
    Shield = 5,
    Account = 6,
    Storage = 7,
    Backup = 8,
    System = 9,
}

impl Workspace {
    pub const ALL: [Workspace; 10] = [
        Self::Profiles,
        Self::Downloads,
        Self::Alerts,
        Self::Trackers,
        Self::Gateway,
        Self::Shield,
        Self::Account,
        Self::Storage,
        Self::Backup,
        Self::System,
    ];

    pub fn from_num(n: u8) -> Option<Self> {
        Self::ALL.get((n.saturating_sub(1)) as usize).copied()
    }

    pub fn next(self) -> Self {
        Self::ALL[((self as usize) + 1) % Self::ALL.len()]
    }

    pub fn prev(self) -> Self {
        Self::ALL[((self as usize) + Self::ALL.len() - 1) % Self::ALL.len()]
    }

    pub fn label(self, lang: Lang) -> &'static str {
        match self {
            Self::Profiles => tr(lang, Key::NavProfiles),
            Self::Downloads => tr(lang, Key::NavDownloads),
            Self::Alerts => tr(lang, Key::NavAlerts),
            Self::Trackers => tr(lang, Key::NavTrackers),
            Self::Gateway => tr(lang, Key::NavGateway),
            Self::Shield => tr(lang, Key::NavShield),
            Self::Account => tr(lang, Key::NavAccount),
            Self::Storage => tr(lang, Key::NavStorage),
            Self::Backup => tr(lang, Key::NavBackup),
            Self::System => tr(lang, Key::NavSystem),
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ProfileTab {
    Overview = 0,
    Media = 1,
    Avatars = 2,
    Followers = 3,
    Comments = 4,
    Reposts = 5,
    Timeline = 6,
    Policies = 7,
}

impl ProfileTab {
    pub const ALL: [Self; 8] = [
        Self::Overview,
        Self::Media,
        Self::Avatars,
        Self::Followers,
        Self::Comments,
        Self::Reposts,
        Self::Timeline,
        Self::Policies,
    ];

    pub fn title(self) -> &'static str {
        match self {
            Self::Overview => "Overview",
            Self::Media => "Media",
            Self::Avatars => "Avatars",
            Self::Followers => "Followers",
            Self::Comments => "Comments",
            Self::Reposts => "Reposts",
            Self::Timeline => "Timeline",
            Self::Policies => "Policies",
        }
    }

    pub fn next(self) -> Self {
        Self::ALL[((self as usize) + 1) % Self::ALL.len()]
    }

    pub fn prev(self) -> Self {
        Self::ALL[((self as usize) + Self::ALL.len() - 1) % Self::ALL.len()]
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DownloadFilter {
    All,
    Active,
    Queued,
    Paused,
    Completed,
    Failed,
}

impl DownloadFilter {
    pub const ALL: [Self; 6] = [
        Self::All,
        Self::Active,
        Self::Queued,
        Self::Paused,
        Self::Completed,
        Self::Failed,
    ];

    pub fn next(self) -> Self {
        let idx = Self::ALL.iter().position(|&x| x == self).unwrap_or(0);
        Self::ALL[(idx + 1) % Self::ALL.len()]
    }

    pub fn label(self) -> &'static str {
        match self {
            Self::All => "All",
            Self::Active => "Active",
            Self::Queued => "Queued",
            Self::Paused => "Paused",
            Self::Completed => "Done",
            Self::Failed => "Failed",
        }
    }

    pub fn matches(self, status: &str) -> bool {
        match self {
            Self::All => true,
            Self::Active => status == "downloading",
            Self::Queued => status == "queued",
            Self::Paused => status == "paused",
            Self::Completed => status == "completed",
            Self::Failed => status == "failed" || status == "cancelled",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SystemTab {
    Settings,
    Logs,
    Daemon,
}

impl SystemTab {
    pub fn next(self) -> Self {
        match self {
            Self::Settings => Self::Logs,
            Self::Logs => Self::Daemon,
            Self::Daemon => Self::Settings,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ToastKind {
    Ok,
    Warn,
    Err,
    Info,
}

#[derive(Debug, Clone)]
pub struct Toast {
    pub message: String,
    pub kind: ToastKind,
    pub expires_at: Instant,
}

#[derive(Debug, Clone)]
pub enum InputAction {
    AddProfile,
    AddTracker,
    AddGatewayKey,
    EditGatewayUrl,
    SetSessionCookie,
    SetupPin { step_current: Option<String> },
    DisablePin,
    SetPinTimeout,
    SetTargetInterval(String),
    ExportBackupPath { format: String, scope: String, include_secrets: bool },
    ImportBackupPath { conflict_mode: String },
    ExportZipPath { target_id: String, username: String },
    SearchList,
    EditQuietHours(String),
    EditTelegramChatId,
    EditTelegramToken,
    SyncCommentShortcode(String),
    AddShieldProxy,
}

#[derive(Debug, Clone)]
pub enum ConfirmAction {
    DeleteTarget { id: String, username: String },
    DeleteMedia { target_id: String, media_id: String },
    DeleteAvatar { target_id: String, filename: String },
    ClearNotifications,
    ClearSession,
    DeleteGatewayKey(String),
    DeleteShieldProxy(String),
    ClearRepostCache,
    CleanupStorage { scope: String, target_id: Option<String> },
    ClearLogs,
}

#[derive(Debug, Clone)]
pub enum Modal {
    Input {
        title: String,
        hint: String,
        value: String,
        masked: bool,
        action: InputAction,
    },
    Confirm {
        title: String,
        message: String,
        action: ConfirmAction,
    },
    CommandPalette {
        query: String,
        selected: usize,
    },
    Help,
}

#[derive(Debug, Clone)]
pub enum PaletteCmd {
    SwitchWorkspace(Workspace),
    OpenProfile(String),
    PauseAllDownloads,
    ResumeAllDownloads,
    LockNow,
    RefreshAll,
    TestGateway,
    RestartDaemon,
}

#[derive(Debug, Clone)]
pub struct PaletteEntry {
    pub label: String,
    pub detail: String,
    pub cmd: PaletteCmd,
}

#[derive(Debug)]
pub enum BgResult {
    Bootstrap {
        online: bool,
        version: String,
        auth: AuthStatus,
    },
    Targets(Vec<Target>),
    Downloads(DownloadsSnapshot),
    Notifications(NotificationsResponse),
    NotificationRules(Vec<NotificationRule>),
    Trackers(Vec<CommentTracker>),
    Gateway(GatewaySnapshot),
    GatewayTested(GatewayTestResult, GatewaySnapshot),
    Shield(NetworkShieldStatus),
    ShieldProbed(RouteProbeResult, NetworkShieldStatus),
    Storage(StorageOverview),
    Providers(Vec<ProviderHealth>),
    Settings(SettingsSnapshot),
    Logs(DevLogsResponse),
    UpdateCheck(UpdateCheckInfo),
    ProfileDetailLoaded {
        target: Target,
        history: Vec<FollowerHistoryPoint>,
        media: Vec<ArchivedMedia>,
        avatars: Vec<String>,
        rels: RelationshipsResponse,
        reposts: Vec<EnrichedRepostItem>,
        logs: Vec<ChangeLog>,
        pool: TargetPoolConfig,
        batch_comments: BatchArchiveStatus,
    },
    CommentsLoaded(String, Vec<PostComment>),
    Toast(ToastKind, String),
    AuthUnlocked(AuthUnlockResponse),
    AuthFailed(String),
    DaemonStarted(Result<u32, String>),
    NeedRefresh(Workspace),
}

pub struct App {
    pub cfg: CliConfig,
    pub lang: Lang,
    pub api: ApiClient,
    pub caps: TerminalCaps,
    pub palette: Palette,
    pub bg_tx: mpsc::Sender<BgResult>,

    pub screen: Screen,
    pub workspace: Workspace,
    pub show_inspector: bool,
    pub should_quit: bool,
    pub ws_connected: bool,
    pub service_version: String,
    pub tick_count: u64,
    pub last_activity: Instant,
    pub last_poll: Instant,

    // Auth / Lock state
    pub auth: AuthStatus,
    pub pin_buffer: String,
    pub lock_error: Option<String>,
    pub starting_daemon: bool,

    // Global caches
    pub targets: Vec<Target>,
    pub targets_selected: usize,
    pub targets_filter: String,
    pub targets_status_filter: usize, // 0=All, 1=Active, 2=Paused, 3=Turbo, 4=Private, 5=Error
    pub archiving_ids: HashSet<String>,

    pub downloads: DownloadsSnapshot,
    pub downloads_selected: usize,
    pub download_filter: DownloadFilter,

    pub notifications: NotificationsResponse,
    pub notif_selected: usize,
    pub notif_unread_only: bool,
    pub notif_rules_mode: bool,
    pub notif_rules: Vec<NotificationRule>,
    pub rules_selected: usize,

    pub trackers: Vec<CommentTracker>,
    pub trackers_selected: usize,

    pub gateway: GatewaySnapshot,
    pub gateway_selected: usize,
    pub gateway_last_test: Option<GatewayTestResult>,

    pub shield: NetworkShieldStatus,
    pub shield_selected: usize,
    pub shield_last_probe: Option<RouteProbeResult>,

    pub storage: StorageOverview,
    pub storage_selected: usize,
    pub providers: Vec<ProviderHealth>,

    pub settings: SettingsSnapshot,
    pub settings_selected: usize,

    pub logs: Vec<DevLogEntry>,
    pub logs_selected: usize,
    pub logs_level: Option<String>,
    pub logs_follow: bool,
    pub logs_search: String,

    pub system_tab: SystemTab,
    pub update_info: Option<UpdateCheckInfo>,

    // Backup UI selections
    pub backup_cursor: usize,

    // Profile Detail state
    pub detail_target: Option<Target>,
    pub detail_tab: ProfileTab,
    pub detail_range_idx: usize, // 0=24h, 1=7d, 2=30d, 3=all
    pub detail_history: Vec<FollowerHistoryPoint>,
    pub detail_media: Vec<ArchivedMedia>,
    pub detail_media_sel: usize,
    pub detail_avatars: Vec<String>,
    pub detail_avatars_sel: usize,
    pub detail_rels: RelationshipsResponse,
    pub detail_rels_kind: usize, // 0=followers, 1=following, 2=audits
    pub detail_rels_sel: usize,
    pub detail_comments_shortcode: String,
    pub detail_comments: Vec<PostComment>,
    pub detail_comments_sel: usize,
    pub detail_batch_comments: BatchArchiveStatus,
    pub detail_reposts: Vec<EnrichedRepostItem>,
    pub detail_reposts_sel: usize,
    pub detail_logs: Vec<ChangeLog>,
    pub detail_pool: TargetPoolConfig,
    pub detail_policy_sel: usize,

    // Overlays
    pub modal: Option<Modal>,
    pub toast: Option<Toast>,
}

impl App {
    pub fn new(
        cfg: CliConfig,
        lang: Lang,
        api: ApiClient,
        caps: TerminalCaps,
        bg_tx: mpsc::Sender<BgResult>,
    ) -> Self {
        let palette = caps.palette();
        Self {
            cfg,
            lang,
            api,
            caps,
            palette,
            bg_tx,
            screen: Screen::Offline,
            workspace: Workspace::Profiles,
            show_inspector: true,
            should_quit: false,
            ws_connected: false,
            service_version: env!("CARGO_PKG_VERSION").to_string(),
            tick_count: 0,
            last_activity: Instant::now(),
            last_poll: Instant::now(),
            auth: AuthStatus::default(),
            pin_buffer: String::new(),
            lock_error: None,
            starting_daemon: false,
            targets: Vec::new(),
            targets_selected: 0,
            targets_filter: String::new(),
            targets_status_filter: 0,
            archiving_ids: HashSet::new(),
            downloads: DownloadsSnapshot::default(),
            downloads_selected: 0,
            download_filter: DownloadFilter::All,
            notifications: NotificationsResponse::default(),
            notif_selected: 0,
            notif_unread_only: false,
            notif_rules_mode: false,
            notif_rules: Vec::new(),
            rules_selected: 0,
            trackers: Vec::new(),
            trackers_selected: 0,
            gateway: GatewaySnapshot::default(),
            gateway_selected: 0,
            gateway_last_test: None,
            shield: NetworkShieldStatus::default(),
            shield_selected: 0,
            shield_last_probe: None,
            storage: StorageOverview::default(),
            storage_selected: 0,
            providers: Vec::new(),
            settings: SettingsSnapshot::default(),
            settings_selected: 0,
            logs: Vec::new(),
            logs_selected: 0,
            logs_level: None,
            logs_follow: true,
            logs_search: String::new(),
            system_tab: SystemTab::Settings,
            update_info: None,
            backup_cursor: 0,
            detail_target: None,
            detail_tab: ProfileTab::Overview,
            detail_range_idx: 2,
            detail_history: Vec::new(),
            detail_media: Vec::new(),
            detail_media_sel: 0,
            detail_avatars: Vec::new(),
            detail_avatars_sel: 0,
            detail_rels: RelationshipsResponse::default(),
            detail_rels_kind: 0,
            detail_rels_sel: 0,
            detail_comments_shortcode: String::new(),
            detail_comments: Vec::new(),
            detail_comments_sel: 0,
            detail_batch_comments: BatchArchiveStatus::default(),
            detail_reposts: Vec::new(),
            detail_reposts_sel: 0,
            detail_logs: Vec::new(),
            detail_pool: TargetPoolConfig::default(),
            detail_policy_sel: 0,
            modal: None,
            toast: None,
        }
    }

    pub fn is_live_unlocked(&self) -> bool {
        matches!(self.screen, Screen::Main | Screen::ProfileDetail)
    }

    pub fn toast(&mut self, kind: ToastKind, msg: impl Into<String>) {
        self.toast = Some(Toast {
            message: msg.into(),
            kind,
            expires_at: Instant::now() + Duration::from_secs(4),
        });
    }

    pub async fn bootstrap(&mut self) {
        match self.api.health().await {
            Ok(h) => {
                self.service_version = h.version;
                let mut auth = self.api.auth_status().await.unwrap_or_default();
                if auth.enabled && auth.locked && self.api.try_env_auto_unlock().await {
                    auth = self.api.auth_status().await.unwrap_or(auth);
                }
                self.auth = auth.clone();
                if auth.enabled && auth.locked {
                    self.screen = Screen::Locked;
                } else {
                    self.screen = Screen::Main;
                    self.refresh_all();
                }
            }
            Err(_) => {
                self.screen = Screen::Offline;
            }
        }
    }

    pub fn spawn_rebootstrap(&self) {
        let api = self.api.clone();
        let tx = self.bg_tx.clone();
        tokio::spawn(async move {
            match api.health().await {
                Ok(h) => {
                    let auth = api.auth_status().await.unwrap_or_default();
                    let _ = tx
                        .send(BgResult::Bootstrap {
                            online: true,
                            version: h.version,
                            auth,
                        })
                        .await;
                }
                Err(_) => {
                    let _ = tx
                        .send(BgResult::Bootstrap {
                            online: false,
                            version: String::new(),
                            auth: AuthStatus::default(),
                        })
                        .await;
                }
            }
        });
    }

    pub fn refresh_all(&self) {
        self.refresh_workspace(Workspace::Profiles);
        self.refresh_workspace(Workspace::Downloads);
        self.refresh_workspace(Workspace::Alerts);
        self.refresh_workspace(Workspace::Gateway);
        self.refresh_workspace(Workspace::Shield);
        self.refresh_workspace(Workspace::Storage);
        self.refresh_workspace(Workspace::System);
        self.refresh_workspace(Workspace::Trackers);
    }

    pub fn refresh_workspace(&self, ws: Workspace) {
        let api = self.api.clone();
        let tx = self.bg_tx.clone();
        let log_lvl = self.logs_level.clone();
        let log_q = if self.logs_search.is_empty() {
            None
        } else {
            Some(self.logs_search.clone())
        };
        tokio::spawn(async move {
            match ws {
                Workspace::Profiles => {
                    if let Ok(list) = api.list_targets().await {
                        let _ = tx.send(BgResult::Targets(list)).await;
                    }
                }
                Workspace::Downloads => {
                    if let Ok(snap) = api.list_downloads().await {
                        let _ = tx.send(BgResult::Downloads(snap)).await;
                    }
                }
                Workspace::Alerts => {
                    if let Ok(notifs) = api.list_notifications().await {
                        let _ = tx.send(BgResult::Notifications(notifs)).await;
                    }
                    if let Ok(rules) = api.list_notification_rules().await {
                        let _ = tx.send(BgResult::NotificationRules(rules)).await;
                    }
                }
                Workspace::Trackers => {
                    if let Ok(list) = api.list_comment_trackers().await {
                        let _ = tx.send(BgResult::Trackers(list)).await;
                    }
                }
                Workspace::Gateway => {
                    if let Ok(gw) = api.get_gateway().await {
                        let _ = tx.send(BgResult::Gateway(gw)).await;
                    }
                }
                Workspace::Shield => {
                    if let Ok(st) = api.get_network_status().await {
                        let _ = tx.send(BgResult::Shield(st)).await;
                    }
                }
                Workspace::Account => {
                    if let Ok(s) = api.get_settings().await {
                        let _ = tx.send(BgResult::Settings(s)).await;
                    }
                    if let Ok(auth) = api.auth_status().await {
                        let _ = tx
                            .send(BgResult::Bootstrap {
                                online: true,
                                version: env!("CARGO_PKG_VERSION").into(),
                                auth,
                            })
                            .await;
                    }
                }
                Workspace::Storage => {
                    if let Ok(st) = api.get_storage().await {
                        let _ = tx.send(BgResult::Storage(st)).await;
                    }
                    if let Ok(pr) = api.list_providers().await {
                        let _ = tx.send(BgResult::Providers(pr)).await;
                    }
                }
                Workspace::Backup => {}
                Workspace::System => {
                    if let Ok(s) = api.get_settings().await {
                        let _ = tx.send(BgResult::Settings(s)).await;
                    }
                    if let Ok(pr) = api.list_providers().await {
                        let _ = tx.send(BgResult::Providers(pr)).await;
                    }
                    if let Ok(logs) = api
                        .get_dev_logs(log_lvl.as_deref(), None, log_q.as_deref(), Some(200))
                        .await
                    {
                        let _ = tx.send(BgResult::Logs(logs)).await;
                    }
                }
            }
        });
    }

    pub fn load_profile_detail(&mut self, target: Target) {
        let tid = target.id.clone();
        let range = ["24h", "7d", "30d", "all"][self.detail_range_idx.min(3)].to_string();
        self.detail_target = Some(target.clone());
        self.screen = Screen::ProfileDetail;
        let api = self.api.clone();
        let tx = self.bg_tx.clone();
        tokio::spawn(async move {
            let fresh = api.resolve_target(&tid).await.unwrap_or(target);
            let history = api.get_target_history(&fresh.id, &range).await.unwrap_or_default();
            let media = api.list_target_media(&fresh.id, None).await.unwrap_or_default();
            let avatars = api.get_target_avatars(&fresh.id).await.unwrap_or_default();
            let rels = api.get_relationships(&fresh.id).await.unwrap_or_default();
            let reposts = api.list_reposts(&fresh.id).await.unwrap_or_default();
            let logs = api.get_target_logs(&fresh.id).await.unwrap_or_default();
            let pool = api.get_target_pool(&fresh.id).await.unwrap_or_default();
            let batch_comments = api
                .comment_archive_status(&fresh.id)
                .await
                .unwrap_or_default();
            let _ = tx
                .send(BgResult::ProfileDetailLoaded {
                    target: fresh,
                    history,
                    media,
                    avatars,
                    rels,
                    reposts,
                    logs,
                    pool,
                    batch_comments,
                })
                .await;
        });
    }

    pub fn filtered_targets(&self) -> Vec<&Target> {
        let q = self.targets_filter.to_ascii_lowercase();
        self.targets
            .iter()
            .filter(|t| {
                let st_ok = match self.targets_status_filter {
                    1 => t.status == "active",
                    2 => t.status == "paused",
                    3 => t.turbo_mode,
                    4 => t.is_private,
                    5 => t.status == "error",
                    _ => true,
                };
                let q_ok = q.is_empty()
                    || t.username.to_ascii_lowercase().contains(&q)
                    || t.full_name.to_ascii_lowercase().contains(&q);
                st_ok && q_ok
            })
            .collect()
    }

    pub fn filtered_downloads(&self) -> Vec<&DownloadItem> {
        self.downloads
            .items
            .iter()
            .filter(|d| self.download_filter.matches(&d.status))
            .collect()
    }

    pub fn filtered_notifications(&self) -> Vec<&NotificationRecord> {
        self.notifications
            .notifications
            .iter()
            .filter(|n| !self.notif_unread_only || !n.is_read)
            .collect()
    }

    pub fn build_palette_matches(&self, query: &str) -> Vec<PaletteEntry> {
        let q = query.trim().to_ascii_lowercase();
        let mut all = Vec::new();
        for ws in Workspace::ALL {
            all.push(PaletteEntry {
                label: ws.label(self.lang).to_string(),
                detail: format!("Workspace [{}]", (ws as usize) + 1),
                cmd: PaletteCmd::SwitchWorkspace(ws),
            });
        }
        for t in &self.targets {
            all.push(PaletteEntry {
                label: format!("@{}", t.username),
                detail: format!("{} followers · {}", t.followers_count, t.status),
                cmd: PaletteCmd::OpenProfile(t.id.clone()),
            });
        }
        all.push(PaletteEntry {
            label: "Pause All Downloads".into(),
            detail: "Action".into(),
            cmd: PaletteCmd::PauseAllDownloads,
        });
        all.push(PaletteEntry {
            label: "Resume All Downloads".into(),
            detail: "Action".into(),
            cmd: PaletteCmd::ResumeAllDownloads,
        });
        all.push(PaletteEntry {
            label: "Test Cloud API Gateway".into(),
            detail: "Action".into(),
            cmd: PaletteCmd::TestGateway,
        });
        all.push(PaletteEntry {
            label: "Refresh All Data".into(),
            detail: "Action".into(),
            cmd: PaletteCmd::RefreshAll,
        });
        all.push(PaletteEntry {
            label: "Restart Background Service".into(),
            detail: "Daemon".into(),
            cmd: PaletteCmd::RestartDaemon,
        });
        if self.auth.enabled {
            all.push(PaletteEntry {
                label: "Lock Dashboard".into(),
                detail: "Security".into(),
                cmd: PaletteCmd::LockNow,
            });
        }

        if q.is_empty() {
            all
        } else {
            all.into_iter()
                .filter(|e| {
                    e.label.to_ascii_lowercase().contains(&q)
                        || e.detail.to_ascii_lowercase().contains(&q)
                })
                .collect()
        }
    }

    pub fn on_ws_event(&mut self, ev: WsEvent) {
        match ev {
            WsEvent::Connected => self.ws_connected = true,
            WsEvent::Disconnected => self.ws_connected = false,
            WsEvent::DownloadUpdate { summary, .. } => {
                self.downloads.summary = summary;
                self.refresh_workspace(Workspace::Downloads);
            }
            WsEvent::ArchiveState { target_id, active } => {
                if active {
                    self.archiving_ids.insert(target_id);
                } else {
                    self.archiving_ids.remove(&target_id);
                    self.refresh_workspace(Workspace::Profiles);
                }
            }
            WsEvent::ChangeDetected { .. } | WsEvent::MediaEvent { .. } | WsEvent::RepostVanished { .. } => {
                self.refresh_workspace(Workspace::Profiles);
                self.refresh_workspace(Workspace::Alerts);
            }
            WsEvent::Notification(rec) => {
                self.notifications.unread_count += 1;
                let toast_msg = format!("@{}: {}", rec.username, rec.title);
                self.notifications.notifications.insert(0, rec);
                self.notifications.notifications.truncate(200);
                self.toast(ToastKind::Info, toast_msg);
            }
            WsEvent::DevLog(entry) => {
                self.logs.push(entry);
                if self.logs.len() > 2000 {
                    self.logs.drain(0..self.logs.len() - 2000);
                }
                if self.logs_follow && !self.logs.is_empty() {
                    self.logs_selected = self.logs.len() - 1;
                }
            }
            WsEvent::NetworkShieldUpdated(st) => {
                self.shield = st;
                if self.shield_selected >= self.shield.proxies.len() {
                    self.shield_selected = self.shield.proxies.len().saturating_sub(1);
                }
            }
            WsEvent::Other(_) => {}
        }
    }

    pub fn on_bg_result(&mut self, res: BgResult) {
        match res {
            BgResult::Bootstrap {
                online,
                version,
                auth,
            } => {
                self.starting_daemon = false;
                if !online {
                    self.screen = Screen::Offline;
                } else {
                    if !version.is_empty() {
                        self.service_version = version;
                    }
                    self.auth = auth.clone();
                    if auth.enabled && auth.locked {
                        self.screen = Screen::Locked;
                    } else if matches!(self.screen, Screen::Offline | Screen::Locked) {
                        self.screen = Screen::Main;
                        self.refresh_all();
                    }
                }
            }
            BgResult::Targets(list) => {
                self.targets = list;
                if self.targets_selected >= self.targets.len() {
                    self.targets_selected = self.targets.len().saturating_sub(1);
                }
            }
            BgResult::Downloads(snap) => {
                self.archiving_ids = snap.archiving_targets.iter().cloned().collect();
                self.downloads = snap;
                let n = self.filtered_downloads().len();
                if self.downloads_selected >= n {
                    self.downloads_selected = n.saturating_sub(1);
                }
            }
            BgResult::Notifications(n) => {
                self.notifications = n;
                let len = self.filtered_notifications().len();
                if self.notif_selected >= len {
                    self.notif_selected = len.saturating_sub(1);
                }
            }
            BgResult::NotificationRules(rules) => {
                self.notif_rules = rules;
                if self.rules_selected >= self.notif_rules.len() {
                    self.rules_selected = self.notif_rules.len().saturating_sub(1);
                }
            }
            BgResult::Trackers(list) => {
                self.trackers = list;
                if self.trackers_selected >= self.trackers.len() {
                    self.trackers_selected = self.trackers.len().saturating_sub(1);
                }
            }
            BgResult::Gateway(gw) => {
                self.gateway = gw;
                if self.gateway_selected >= self.gateway.keys.len() {
                    self.gateway_selected = self.gateway.keys.len().saturating_sub(1);
                }
            }
            BgResult::GatewayTested(report, gw) => {
                self.gateway = gw;
                if report.ok {
                    self.toast(
                        ToastKind::Ok,
                        format!("Cloud API OK (HTTP {} · {} ms)", report.http_code, report.latency_ms),
                    );
                } else {
                    self.toast(
                        ToastKind::Err,
                        report.message.clone().unwrap_or_else(|| report.status.clone()),
                    );
                }
                self.gateway_last_test = Some(report);
            }
            BgResult::Shield(st) => {
                self.shield = st;
                if self.shield_selected >= self.shield.proxies.len() {
                    self.shield_selected = self.shield.proxies.len().saturating_sub(1);
                }
            }
            BgResult::ShieldProbed(probe, st) => {
                self.shield = st;
                if probe.ok {
                    let ip = probe.exit_ip.clone().unwrap_or_else(|| "—".into());
                    let cc = probe.exit_country.clone().unwrap_or_default();
                    self.toast(
                        ToastKind::Ok,
                        format!("Shield OK: {} {} ({} ms)", ip, cc, probe.latency_ms),
                    );
                } else {
                    self.toast(
                        ToastKind::Err,
                        probe.error_message.clone().unwrap_or_else(|| "Route probe failed".into()),
                    );
                }
                self.shield_last_probe = Some(probe);
            }
            BgResult::Storage(st) => {
                self.storage = st;
                if self.storage_selected >= self.storage.targets.len() {
                    self.storage_selected = self.storage.targets.len().saturating_sub(1);
                }
            }
            BgResult::Providers(list) => self.providers = list,
            BgResult::Settings(s) => self.settings = s,
            BgResult::Logs(resp) => {
                self.logs = resp.logs;
                if self.logs_follow && !self.logs.is_empty() {
                    self.logs_selected = self.logs.len() - 1;
                }
            }
            BgResult::UpdateCheck(info) => {
                let msg = if info.update_available {
                    format!("Update available: {}", info.latest_tag)
                } else {
                    format!("Up to date ({})", info.current_version)
                };
                self.update_info = Some(info);
                self.toast(ToastKind::Info, msg);
            }
            BgResult::ProfileDetailLoaded {
                target,
                history,
                media,
                avatars,
                rels,
                reposts,
                logs,
                pool,
                batch_comments,
            } => {
                self.detail_target = Some(target);
                self.detail_history = history;
                self.detail_media = media;
                self.detail_avatars = avatars;
                self.detail_rels = rels;
                self.detail_reposts = reposts;
                self.detail_logs = logs;
                self.detail_pool = pool;
                self.detail_batch_comments = batch_comments;
            }
            BgResult::CommentsLoaded(sc, list) => {
                self.detail_comments_shortcode = sc;
                self.detail_comments = list;
                self.detail_comments_sel = 0;
            }
            BgResult::Toast(k, msg) => self.toast(k, msg),
            BgResult::AuthUnlocked(resp) => {
                self.auth.locked = false;
                self.auth.enabled = resp.enabled;
                self.auth.timeout_minutes = resp.timeout_minutes;
                self.pin_buffer.clear();
                self.lock_error = None;
                self.screen = Screen::Main;
                self.last_activity = Instant::now();
                self.refresh_all();
                self.toast(ToastKind::Ok, "Unlocked");
            }
            BgResult::AuthFailed(msg) => {
                self.pin_buffer.clear();
                self.lock_error = Some(msg);
            }
            BgResult::DaemonStarted(res) => {
                self.starting_daemon = false;
                match res {
                    Ok(pid) => {
                        self.toast(ToastKind::Ok, format!("Service started (PID {})", pid));
                        self.spawn_rebootstrap();
                    }
                    Err(e) => {
                        self.toast(ToastKind::Err, e);
                    }
                }
            }
            BgResult::NeedRefresh(ws) => {
                self.refresh_workspace(ws);
                if self.screen == Screen::ProfileDetail {
                    if let Some(t) = self.detail_target.clone() {
                        self.load_profile_detail(t);
                    }
                }
            }
        }
    }

    pub async fn on_tick(&mut self) {
        self.tick_count = self.tick_count.wrapping_add(1);
        if let Some(ref t) = self.toast {
            if Instant::now() >= t.expires_at {
                self.toast = None;
            }
        }
        // Synchronized idle auto-lock when PIN lock is enabled
        if self.is_live_unlocked() && self.auth.enabled {
            let idle_limit = Duration::from_secs((self.auth.timeout_minutes.max(1) as u64) * 60);
            if self.last_activity.elapsed() >= idle_limit {
                self.lock_now();
                return;
            }
        }
        // Periodic lightweight sync for active downloads / batch comment jobs
        if self.is_live_unlocked() && self.last_poll.elapsed() >= Duration::from_secs(2) {
            self.last_poll = Instant::now();
            if self.workspace == Workspace::Downloads
                || self.downloads.summary.active > 0
                || self.downloads.summary.queued > 0
            {
                self.refresh_workspace(Workspace::Downloads);
            }
            if self.screen == Screen::ProfileDetail && self.detail_batch_comments.running {
                if let Some(t) = self.detail_target.clone() {
                    self.load_profile_detail(t);
                }
            }
        }
    }

    pub fn on_paste(&mut self, text: &str) {
        let clean = text.trim_matches(['\r', '\n']);
        if self.screen == Screen::Locked {
            for c in clean.chars().filter(|c| c.is_ascii_digit()) {
                if self.pin_buffer.len() < 12 {
                    self.pin_buffer.push(c);
                }
            }
            return;
        }
        if let Some(Modal::Input { value, .. }) = &mut self.modal {
            value.push_str(clean);
        }
    }

    pub fn lock_now(&mut self) {
        if !self.auth.enabled {
            self.toast(ToastKind::Warn, "PIN lock is disabled. Set up a PIN in Account & PIN.");
            return;
        }
        let api = self.api.clone();
        tokio::spawn(async move {
            let _ = api.auth_lock().await;
        });
        self.auth.locked = true;
        self.pin_buffer.clear();
        self.lock_error = None;
        self.modal = None;
        self.screen = Screen::Locked;
    }

    pub async fn on_key(&mut self, key: KeyEvent) {
        if key.kind != KeyEventKind::Press {
            return;
        }
        self.last_activity = Instant::now();

        if key.code == KeyCode::Char('c') && key.modifiers.contains(KeyModifiers::CONTROL) {
            self.should_quit = true;
            return;
        }

        // Modal takes precedence
        if self.modal.is_some() {
            self.handle_modal_key(key).await;
            return;
        }

        match self.screen {
            Screen::Offline => self.handle_offline_key(key),
            Screen::Locked => self.handle_locked_key(key),
            Screen::ProfileDetail => self.handle_profile_detail_key(key),
            Screen::Main => self.handle_main_key(key),
        }
    }

    fn handle_offline_key(&mut self, key: KeyEvent) {
        match key.code {
            KeyCode::Char('q') | KeyCode::Esc => self.should_quit = true,
            KeyCode::Char('r') | KeyCode::Char('R') => {
                self.toast(ToastKind::Info, "Checking connection...");
                self.spawn_rebootstrap();
            }
            KeyCode::Enter | KeyCode::Char('s') | KeyCode::Char('S') => {
                if self.starting_daemon {
                    return;
                }
                self.starting_daemon = true;
                self.toast(ToastKind::Info, "Starting InstaLogger service...");
                let cfg = self.cfg.clone();
                let api = self.api.clone();
                let tx = self.bg_tx.clone();
                tokio::spawn(async move {
                    let res = daemon::start_daemon(&cfg, &api, false)
                        .await
                        .map_err(|e| e.to_string());
                    let _ = tx.send(BgResult::DaemonStarted(res)).await;
                });
            }
            _ => {}
        }
    }

    fn handle_locked_key(&mut self, key: KeyEvent) {
        match key.code {
            KeyCode::Char('q') | KeyCode::Esc => self.should_quit = true,
            KeyCode::Backspace => {
                self.pin_buffer.pop();
                self.lock_error = None;
            }
            KeyCode::Char(c) if c.is_ascii_digit() => {
                if self.pin_buffer.len() < 12 {
                    self.pin_buffer.push(c);
                    self.lock_error = None;
                }
            }
            KeyCode::Enter => {
                if self.pin_buffer.len() < 4 {
                    self.lock_error = Some("PIN must be 4-12 digits".into());
                    return;
                }
                let pin = self.pin_buffer.clone();
                let api = self.api.clone();
                let tx = self.bg_tx.clone();
                let lang = self.lang;
                tokio::spawn(async move {
                    match api.auth_unlock(&pin).await {
                        Ok(resp) => {
                            let _ = tx.send(BgResult::AuthUnlocked(resp)).await;
                        }
                        Err(ApiError::RateLimited) => {
                            let _ = tx
                                .send(BgResult::AuthFailed(tr(lang, Key::LockRateLimited).into()))
                                .await;
                        }
                        Err(_) => {
                            let _ = tx
                                .send(BgResult::AuthFailed(tr(lang, Key::LockWrongPin).into()))
                                .await;
                        }
                    }
                });
            }
            _ => {}
        }
    }

    fn handle_main_key(&mut self, key: KeyEvent) {
        // Global shortcuts
        if (key.code == KeyCode::Char('k') && key.modifiers.contains(KeyModifiers::CONTROL))
            || key.code == KeyCode::Char(':')
        {
            self.modal = Some(Modal::CommandPalette {
                query: String::new(),
                selected: 0,
            });
            return;
        }
        match key.code {
            KeyCode::Char('q') => {
                self.should_quit = true;
                return;
            }
            KeyCode::Char('?') => {
                self.modal = Some(Modal::Help);
                return;
            }
            KeyCode::Char('L') => {
                self.lock_now();
                return;
            }
            KeyCode::Char('i') => {
                self.show_inspector = !self.show_inspector;
                return;
            }
            KeyCode::Char('R') => {
                self.refresh_workspace(self.workspace);
                self.toast(ToastKind::Info, tr(self.lang, Key::Refresh));
                return;
            }
            KeyCode::Tab => {
                self.workspace = self.workspace.next();
                self.refresh_workspace(self.workspace);
                return;
            }
            KeyCode::BackTab => {
                self.workspace = self.workspace.prev();
                self.refresh_workspace(self.workspace);
                return;
            }
            KeyCode::Char(d @ '1'..='9') => {
                if let Some(ws) = Workspace::from_num((d as u8) - b'0') {
                    self.workspace = ws;
                    self.refresh_workspace(ws);
                    return;
                }
            }
            KeyCode::Char('0') => {
                if let Some(ws) = Workspace::from_num(10) {
                    self.workspace = ws;
                    self.refresh_workspace(ws);
                    return;
                }
            }
            _ => {}
        }

        match self.workspace {
            Workspace::Profiles => self.key_profiles(key),
            Workspace::Downloads => self.key_downloads(key),
            Workspace::Alerts => self.key_alerts(key),
            Workspace::Trackers => self.key_trackers(key),
            Workspace::Gateway => self.key_gateway(key),
            Workspace::Shield => self.key_shield(key),
            Workspace::Account => self.key_account(key),
            Workspace::Storage => self.key_storage(key),
            Workspace::Backup => self.key_backup(key),
            Workspace::System => self.key_system(key),
        }
    }

    fn key_profiles(&mut self, key: KeyEvent) {
        let len = self.filtered_targets().len();
        match key.code {
            KeyCode::Down | KeyCode::Char('j') => {
                if len > 0 {
                    self.targets_selected = (self.targets_selected + 1).min(len - 1);
                }
            }
            KeyCode::Up | KeyCode::Char('k') => {
                self.targets_selected = self.targets_selected.saturating_sub(1);
            }
            KeyCode::Char('g') => self.targets_selected = 0,
            KeyCode::Char('G') => self.targets_selected = len.saturating_sub(1),
            KeyCode::Char('/') => {
                self.modal = Some(Modal::Input {
                    title: "Search Profiles".into(),
                    hint: "Filter by username or full name (empty to clear)".into(),
                    value: self.targets_filter.clone(),
                    masked: false,
                    action: InputAction::SearchList,
                });
            }
            KeyCode::Char('f') => {
                self.targets_status_filter = (self.targets_status_filter + 1) % 6;
                self.targets_selected = 0;
            }
            KeyCode::Enter => {
                if let Some(t) = self.filtered_targets().get(self.targets_selected).copied().cloned() {
                    self.detail_tab = ProfileTab::Overview;
                    self.load_profile_detail(t);
                }
            }
            KeyCode::Char('a') => {
                self.modal = Some(Modal::Input {
                    title: "Add Profile".into(),
                    hint: "Enter Instagram username (without @)".into(),
                    value: String::new(),
                    masked: false,
                    action: InputAction::AddProfile,
                });
            }
            KeyCode::Char('d') => {
                if let Some(t) = self.filtered_targets().get(self.targets_selected).copied().cloned() {
                    self.modal = Some(Modal::Confirm {
                        title: tr(self.lang, Key::ConfirmDeleteTitle).into(),
                        message: format!("Stop monitoring and remove @{}?", t.username),
                        action: ConfirmAction::DeleteTarget {
                            id: t.id,
                            username: t.username,
                        },
                    });
                }
            }
            KeyCode::Char('c') => {
                if let Some(t) = self.filtered_targets().get(self.targets_selected).copied().cloned() {
                    self.toast(ToastKind::Info, format!("Checking @{}...", t.username));
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        match api.check_target_now(&t.id).await {
                            Ok(_) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Checked @{}", t.username))).await;
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                            }
                        }
                    });
                }
            }
            KeyCode::Char('s') => {
                if let Some(t) = self.filtered_targets().get(self.targets_selected).copied().cloned() {
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        match api.sync_target_media(&t.id).await {
                            Ok(_) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Media sync started for @{}", t.username))).await;
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Downloads)).await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                            }
                        }
                    });
                }
            }
            KeyCode::Char('p') => {
                if let Some(t) = self.filtered_targets().get(self.targets_selected).copied().cloned() {
                    let next = if t.status == "paused" { "active" } else { "paused" };
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        if api.set_target_status(&t.id, next).await.is_ok() {
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("@{} -> {}", t.username, next))).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                        }
                    });
                }
            }
            KeyCode::Char('t') => {
                if let Some(t) = self.filtered_targets().get(self.targets_selected).copied().cloned() {
                    let next = !t.turbo_mode;
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        if api.set_target_turbo(&t.id, next).await.is_ok() {
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("@{} turbo: {}", t.username, if next { "ON" } else { "OFF" }))).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                        }
                    });
                }
            }
            _ => {}
        }
    }

    fn key_downloads(&mut self, key: KeyEvent) {
        let len = self.filtered_downloads().len();
        match key.code {
            KeyCode::Down | KeyCode::Char('j') => {
                if len > 0 {
                    self.downloads_selected = (self.downloads_selected + 1).min(len - 1);
                }
            }
            KeyCode::Up | KeyCode::Char('k') => {
                self.downloads_selected = self.downloads_selected.saturating_sub(1);
            }
            KeyCode::Char('f') => {
                self.download_filter = self.download_filter.next();
                self.downloads_selected = 0;
            }
            KeyCode::Char('p') => {
                if let Some(item) = self.filtered_downloads().get(self.downloads_selected).copied().cloned() {
                    let path = if item.status == "paused" {
                        format!("/api/downloads/{}/resume", item.id)
                    } else {
                        format!("/api/downloads/{}/pause", item.id)
                    };
                    self.spawn_download_action(path, "Updated download state");
                }
            }
            KeyCode::Char('P') => {
                let path = if self.downloads.summary.paused_all {
                    "/api/downloads/resume-all"
                } else {
                    "/api/downloads/pause-all"
                };
                self.spawn_download_action(path.into(), if self.downloads.summary.paused_all { "Resumed all downloads" } else { "Paused all downloads" });
            }
            KeyCode::Char('r') => {
                if let Some(item) = self.filtered_downloads().get(self.downloads_selected).copied().cloned() {
                    self.spawn_download_action(format!("/api/downloads/{}/retry", item.id), "Download re-queued");
                }
            }
            KeyCode::Char('x') => {
                if let Some(item) = self.filtered_downloads().get(self.downloads_selected).copied().cloned() {
                    self.spawn_download_action(format!("/api/downloads/{}/cancel", item.id), "Download cancelled");
                }
            }
            KeyCode::Char('c') => {
                self.spawn_download_action("/api/downloads/clear-completed".into(), "Cleared completed downloads");
            }
            KeyCode::Char('+') | KeyCode::Char('=') => {
                let next = (self.downloads.summary.workers as i64 + 1).clamp(1, 10);
                self.spawn_update_setting("download_workers", json!(next), format!("Workers: {}", next));
            }
            KeyCode::Char('-') => {
                let next = (self.downloads.summary.workers as i64 - 1).clamp(1, 10);
                self.spawn_update_setting("download_workers", json!(next), format!("Workers: {}", next));
            }
            _ => {}
        }
    }

    fn spawn_download_action(&self, path: String, ok_msg: &str) {
        let api = self.api.clone();
        let tx = self.bg_tx.clone();
        let msg = ok_msg.to_string();
        tokio::spawn(async move {
            match api.download_action(&path).await {
                Ok(_) => {
                    let _ = tx.send(BgResult::Toast(ToastKind::Ok, msg)).await;
                    let _ = tx.send(BgResult::NeedRefresh(Workspace::Downloads)).await;
                }
                Err(e) => {
                    let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                }
            }
        });
    }

    fn key_alerts(&mut self, key: KeyEvent) {
        if key.code == KeyCode::Char('g') {
            self.notif_rules_mode = !self.notif_rules_mode;
            return;
        }
        if self.notif_rules_mode {
            let len = self.notif_rules.len();
            match key.code {
                KeyCode::Down | KeyCode::Char('j') => {
                    if len > 0 {
                        self.rules_selected = (self.rules_selected + 1).min(len - 1);
                    }
                }
                KeyCode::Up | KeyCode::Char('k') => {
                    self.rules_selected = self.rules_selected.saturating_sub(1);
                }
                KeyCode::Char(' ') => self.toggle_rule_field(0),
                KeyCode::Char('p') => self.toggle_rule_field(1),
                KeyCode::Char('b') => self.toggle_rule_field(2),
                KeyCode::Char('v') => self.toggle_rule_field(3),
                KeyCode::Char('m') => self.toggle_rule_field(4),
                KeyCode::Char('s') => self.toggle_rule_field(5),
                KeyCode::Char('f') => self.toggle_rule_field(6),
                KeyCode::Char('h') => {
                    if let Some(r) = self.notif_rules.get(self.rules_selected).cloned() {
                        let cur = match (&r.quiet_start, &r.quiet_end) {
                            (Some(a), Some(b)) => format!("{}-{}", a, b),
                            _ => String::new(),
                        };
                        self.modal = Some(Modal::Input {
                            title: "Quiet Hours".into(),
                            hint: "Format HH:MM-HH:MM (e.g. 23:00-07:00), or empty to clear".into(),
                            value: cur,
                            masked: false,
                            action: InputAction::EditQuietHours(r.scope_key),
                        });
                    }
                }
                _ => {}
            }
            return;
        }

        let len = self.filtered_notifications().len();
        match key.code {
            KeyCode::Down | KeyCode::Char('j') => {
                if len > 0 {
                    self.notif_selected = (self.notif_selected + 1).min(len - 1);
                }
            }
            KeyCode::Up | KeyCode::Char('k') => {
                self.notif_selected = self.notif_selected.saturating_sub(1);
            }
            KeyCode::Char('u') => {
                self.notif_unread_only = !self.notif_unread_only;
                self.notif_selected = 0;
            }
            KeyCode::Char('m') | KeyCode::Enter => {
                if let Some(n) = self.filtered_notifications().get(self.notif_selected).copied().cloned() {
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        if api.mark_notification_read(n.id).await.is_ok() {
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Alerts)).await;
                        }
                    });
                }
            }
            KeyCode::Char('M') => {
                let api = self.api.clone();
                let tx = self.bg_tx.clone();
                tokio::spawn(async move {
                    if api.mark_all_notifications_read().await.is_ok() {
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, "All alerts marked read".into())).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::Alerts)).await;
                    }
                });
            }
            KeyCode::Char('d') => {
                if let Some(n) = self.filtered_notifications().get(self.notif_selected).copied().cloned() {
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        if api.delete_notification(n.id).await.is_ok() {
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Alerts)).await;
                        }
                    });
                }
            }
            KeyCode::Char('C') => {
                self.modal = Some(Modal::Confirm {
                    title: tr(self.lang, Key::ConfirmDeleteTitle).into(),
                    message: "Clear all notifications?".into(),
                    action: ConfirmAction::ClearNotifications,
                });
            }
            _ => {}
        }
    }

    fn toggle_rule_field(&mut self, field: usize) {
        let Some(mut rule) = self.notif_rules.get(self.rules_selected).cloned() else {
            return;
        };
        match field {
            0 => rule.enabled = !rule.enabled,
            1 => rule.privacy_change = !rule.privacy_change,
            2 => rule.bio_change = !rule.bio_change,
            3 => rule.avatar_change = !rule.avatar_change,
            4 => {
                rule.post_count_change = !rule.post_count_change;
                rule.post_vanished = rule.post_count_change;
            }
            5 => rule.story_added = !rule.story_added,
            6 => {
                rule.followers_change = !rule.followers_change;
                rule.following_change = rule.followers_change;
            }
            _ => {}
        }
        let api = self.api.clone();
        let tx = self.bg_tx.clone();
        tokio::spawn(async move {
            if api.upsert_notification_rule(&rule).await.is_ok() {
                let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Rule updated".into())).await;
                let _ = tx.send(BgResult::NeedRefresh(Workspace::Alerts)).await;
            }
        });
    }

    fn key_trackers(&mut self, key: KeyEvent) {
        let len = self.trackers.len();
        match key.code {
            KeyCode::Down | KeyCode::Char('j') => {
                if len > 0 {
                    self.trackers_selected = (self.trackers_selected + 1).min(len - 1);
                }
            }
            KeyCode::Up | KeyCode::Char('k') => {
                self.trackers_selected = self.trackers_selected.saturating_sub(1);
            }
            KeyCode::Char('a') => {
                self.modal = Some(Modal::Input {
                    title: "Add Comment Tracker".into(),
                    hint: "Commenter username (optional: username | note)".into(),
                    value: String::new(),
                    masked: false,
                    action: InputAction::AddTracker,
                });
            }
            KeyCode::Char(' ') => {
                if let Some(tr_item) = self.trackers.get(self.trackers_selected).cloned() {
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    let next = !tr_item.enabled;
                    tokio::spawn(async move {
                        if api.toggle_comment_tracker(tr_item.id, next).await.is_ok() {
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Trackers)).await;
                        }
                    });
                }
            }
            KeyCode::Char('d') => {
                if let Some(tr_item) = self.trackers.get(self.trackers_selected).cloned() {
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        if api.delete_comment_tracker(tr_item.id).await.is_ok() {
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Tracker removed".into())).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Trackers)).await;
                        }
                    });
                }
            }
            _ => {}
        }
    }

    fn key_gateway(&mut self, key: KeyEvent) {
        let len = self.gateway.keys.len();
        match key.code {
            KeyCode::Down | KeyCode::Char('j') => {
                if len > 0 {
                    self.gateway_selected = (self.gateway_selected + 1).min(len - 1);
                }
            }
            KeyCode::Up | KeyCode::Char('k') => {
                self.gateway_selected = self.gateway_selected.saturating_sub(1);
            }
            KeyCode::Char('a') => {
                self.modal = Some(Modal::Input {
                    title: "Add Cloud API Key".into(),
                    hint: "Paste API key (masked input)".into(),
                    value: String::new(),
                    masked: true,
                    action: InputAction::AddGatewayKey,
                });
            }
            KeyCode::Char('m') => {
                let next = match self.gateway.mode.as_str() {
                    "off" => "fallback",
                    "fallback" => "priority",
                    _ => "off",
                };
                self.spawn_gateway_update(json!({ "mode": next }), format!("Routing mode: {}", next));
            }
            KeyCode::Char('u') => {
                self.modal = Some(Modal::Input {
                    title: "Gateway Endpoint URL".into(),
                    hint: "HTTPS URL (or empty to restore default)".into(),
                    value: self.gateway.base_url.clone(),
                    masked: false,
                    action: InputAction::EditGatewayUrl,
                });
            }
            KeyCode::Char(' ') => {
                if let Some(k) = self.gateway.keys.get(self.gateway_selected).cloned() {
                    self.spawn_gateway_update(json!({ "toggle_pause_key_id": k.id }), format!("Toggled {}", k.label));
                }
            }
            KeyCode::Char('p') => {
                if let Some(k) = self.gateway.keys.get(self.gateway_selected).cloned() {
                    let next = match k.plan.as_str() {
                        "free" => "pro",
                        "pro" => "ultra",
                        "ultra" => "mega",
                        _ => "free",
                    };
                    self.spawn_gateway_update(
                        json!({ "update_key_plan": { "id": k.id, "plan": next } }),
                        format!("{} plan -> {}", k.label, next),
                    );
                }
            }
            KeyCode::Char('z') => {
                if let Some(k) = self.gateway.keys.get(self.gateway_selected).cloned() {
                    self.spawn_gateway_update(json!({ "reset_key_id": k.id }), format!("Reset quota for {}", k.label));
                }
            }
            KeyCode::Char('Z') => {
                self.spawn_gateway_update(json!({ "reset_usage": true }), "Reset all key quotas".into());
            }
            KeyCode::Char('d') => {
                if let Some(k) = self.gateway.keys.get(self.gateway_selected).cloned() {
                    self.modal = Some(Modal::Confirm {
                        title: tr(self.lang, Key::ConfirmDeleteTitle).into(),
                        message: format!("Remove API key {} ({})?", k.label, k.key_masked),
                        action: ConfirmAction::DeleteGatewayKey(k.id),
                    });
                }
            }
            KeyCode::Char('t') => {
                self.toast(ToastKind::Info, "Testing Cloud API connection...");
                let key_id = self.gateway.keys.get(self.gateway_selected).map(|k| k.id.clone());
                let api = self.api.clone();
                let tx = self.bg_tx.clone();
                tokio::spawn(async move {
                    match api.test_gateway(None, key_id.as_deref()).await {
                        Ok((rep, gw)) => {
                            let _ = tx.send(BgResult::GatewayTested(rep, gw)).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            // Feature scope toggles: S(stories), C(comments), P(profiles), O(posts), A(audience)
            KeyCode::Char('S') => {
                let v = !self.gateway.features.stories;
                self.spawn_gateway_update(json!({ "features": { "stories": v } }), format!("Stories scope: {}", if v { "ON" } else { "OFF" }));
            }
            KeyCode::Char('C') => {
                let v = !self.gateway.features.comments;
                self.spawn_gateway_update(json!({ "features": { "comments": v } }), format!("Comments scope: {}", if v { "ON" } else { "OFF" }));
            }
            KeyCode::Char('P') => {
                let v = !self.gateway.features.profiles;
                self.spawn_gateway_update(json!({ "features": { "profiles": v } }), format!("Profiles scope: {}", if v { "ON" } else { "OFF" }));
            }
            KeyCode::Char('O') => {
                let v = !self.gateway.features.posts;
                self.spawn_gateway_update(json!({ "features": { "posts": v } }), format!("Posts scope: {}", if v { "ON" } else { "OFF" }));
            }
            KeyCode::Char('A') => {
                let v = !self.gateway.features.audience;
                self.spawn_gateway_update(json!({ "features": { "audience": v } }), format!("Audience scope: {}", if v { "ON" } else { "OFF" }));
            }
            _ => {}
        }
    }

    fn spawn_gateway_update(&self, payload: serde_json::Value, ok_msg: String) {
        let api = self.api.clone();
        let tx = self.bg_tx.clone();
        tokio::spawn(async move {
            match api.update_gateway(payload).await {
                Ok(gw) => {
                    let _ = tx.send(BgResult::Gateway(gw)).await;
                    let _ = tx.send(BgResult::Toast(ToastKind::Ok, ok_msg)).await;
                }
                Err(e) => {
                    let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                }
            }
        });
    }

    fn key_shield(&mut self, key: KeyEvent) {
        let len = self.shield.proxies.len();
        match key.code {
            KeyCode::Down | KeyCode::Char('j') => {
                if len > 0 {
                    self.shield_selected = (self.shield_selected + 1).min(len - 1);
                }
            }
            KeyCode::Up | KeyCode::Char('k') => {
                self.shield_selected = self.shield_selected.saturating_sub(1);
            }
            KeyCode::Char('m') => {
                let mut cfg = self.shield.config.clone();
                cfg.mode = match cfg.mode.as_str() {
                    "direct" => "tor".into(),
                    "tor" => "proxy".into(),
                    "proxy" => "smart".into(),
                    _ => "direct".into(),
                };
                let label = format!("Shield mode: {}", cfg.mode);
                self.spawn_shield_config(cfg, label);
            }
            KeyCode::Char('r') => {
                self.toast(ToastKind::Info, "Rotating exit IP...");
                let api = self.api.clone();
                let tx = self.bg_tx.clone();
                tokio::spawn(async move {
                    match api.rotate_network_ip().await {
                        Ok((p, st)) => {
                            let _ = tx.send(BgResult::ShieldProbed(p, st)).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            KeyCode::Char('t') => {
                self.toast(ToastKind::Info, "Probing active route...");
                let api = self.api.clone();
                let tx = self.bg_tx.clone();
                tokio::spawn(async move {
                    match api.test_network_route().await {
                        Ok((p, st)) => {
                            let _ = tx.send(BgResult::ShieldProbed(p, st)).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            KeyCode::Char('K') => {
                let mut cfg = self.shield.config.clone();
                cfg.kill_switch_enabled = !cfg.kill_switch_enabled;
                let msg = format!(
                    "Kill-Switch: {}",
                    if cfg.kill_switch_enabled { "ON" } else { "OFF" }
                );
                self.spawn_shield_config(cfg, msg);
            }
            KeyCode::Char('o') => {
                let mut cfg = self.shield.config.clone();
                cfg.auto_rotate_on_rate_limit = !cfg.auto_rotate_on_rate_limit;
                let msg = format!(
                    "Auto-Rotate: {}",
                    if cfg.auto_rotate_on_rate_limit { "ON" } else { "OFF" }
                );
                self.spawn_shield_config(cfg, msg);
            }
            KeyCode::Char('y') => {
                let mut cfg = self.shield.config.clone();
                cfg.sticky_session_protection = !cfg.sticky_session_protection;
                let msg = format!(
                    "Sticky Session: {}",
                    if cfg.sticky_session_protection { "ON" } else { "OFF" }
                );
                self.spawn_shield_config(cfg, msg);
            }
            KeyCode::Char('b') => {
                let mut cfg = self.shield.config.clone();
                cfg.tor_bridge_mode = match cfg.tor_bridge_mode.as_str() {
                    "none" => "snowflake".into(),
                    "snowflake" => "obfs4".into(),
                    _ => "none".into(),
                };
                let msg = format!("Tor bridge mode: {}", cfg.tor_bridge_mode);
                self.spawn_shield_config(cfg, msg);
            }
            KeyCode::Char('e') => {
                let mut cfg = self.shield.config.clone();
                cfg.tor_engine_source = if cfg.tor_engine_source == "external" {
                    "embedded".into()
                } else {
                    "external".into()
                };
                let msg = format!("Tor engine: {}", cfg.tor_engine_source);
                self.spawn_shield_config(cfg, msg);
            }
            KeyCode::Char('s') => {
                let mut cfg = self.shield.config.clone();
                cfg.routing_scope.media_downloads = !cfg.routing_scope.media_downloads;
                let msg = format!(
                    "Media via Shield: {}",
                    if cfg.routing_scope.media_downloads { "ON" } else { "OFF (Direct Fast)" }
                );
                self.spawn_shield_config(cfg, msg);
            }
            KeyCode::Char('a') => {
                self.modal = Some(Modal::Input {
                    title: "Add Proxy to Pool".into(),
                    hint: "socks5h://[user:pass@]host:port or http://host:port".into(),
                    value: String::new(),
                    masked: false,
                    action: InputAction::AddShieldProxy,
                });
            }
            KeyCode::Char(' ') => {
                if let Some(p) = self.shield.proxies.get(self.shield_selected).cloned() {
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        match api.toggle_network_proxy(&p.id).await {
                            Ok(st) => {
                                let _ = tx.send(BgResult::Shield(st)).await;
                                let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Proxy toggled".into())).await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                            }
                        }
                    });
                }
            }
            KeyCode::Enter => {
                if let Some(p) = self.shield.proxies.get(self.shield_selected).cloned() {
                    self.toast(ToastKind::Info, format!("Testing {}...", p.safe_uri));
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        let _ = api.select_network_proxy(&p.id).await;
                        match api.test_network_proxy(&p.id).await {
                            Ok((pr, st)) => {
                                let _ = tx.send(BgResult::ShieldProbed(pr, st)).await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                            }
                        }
                    });
                }
            }
            KeyCode::Char('d') => {
                if let Some(p) = self.shield.proxies.get(self.shield_selected).cloned() {
                    self.modal = Some(Modal::Confirm {
                        title: tr(self.lang, Key::ConfirmDeleteTitle).into(),
                        message: format!("Remove proxy {}?", p.safe_uri),
                        action: ConfirmAction::DeleteShieldProxy(p.id),
                    });
                }
            }
            _ => {}
        }
    }

    fn spawn_shield_config(&self, cfg: NetworkShieldConfig, ok_msg: String) {
        let api = self.api.clone();
        let tx = self.bg_tx.clone();
        tokio::spawn(async move {
            match api.update_network_config(&cfg).await {
                Ok(st) => {
                    let _ = tx.send(BgResult::Shield(st)).await;
                    let _ = tx.send(BgResult::Toast(ToastKind::Ok, ok_msg)).await;
                }
                Err(e) => {
                    let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                }
            }
        });
    }

    fn key_account(&mut self, key: KeyEvent) {
        match key.code {
            KeyCode::Char('s') => {
                self.modal = Some(Modal::Input {
                    title: "Link Instagram Session".into(),
                    hint: "Paste session cookie JSON or Cookie header (masked)".into(),
                    value: String::new(),
                    masked: true,
                    action: InputAction::SetSessionCookie,
                });
            }
            KeyCode::Char('x') => {
                self.modal = Some(Modal::Confirm {
                    title: tr(self.lang, Key::ConfirmDeleteTitle).into(),
                    message: "Unlink saved Instagram session cookie?".into(),
                    action: ConfirmAction::ClearSession,
                });
            }
            KeyCode::Char('p') => {
                if self.auth.enabled {
                    self.modal = Some(Modal::Input {
                        title: "Change PIN (Step 1/2)".into(),
                        hint: "Enter current PIN".into(),
                        value: String::new(),
                        masked: true,
                        action: InputAction::SetupPin { step_current: None },
                    });
                } else {
                    self.modal = Some(Modal::Input {
                        title: "Enable PIN Lock".into(),
                        hint: "Enter new 4-12 digit PIN".into(),
                        value: String::new(),
                        masked: true,
                        action: InputAction::SetupPin {
                            step_current: Some(String::new()),
                        },
                    });
                }
            }
            KeyCode::Char('t') => {
                self.modal = Some(Modal::Input {
                    title: "Auto-Lock Timeout".into(),
                    hint: "Minutes of inactivity before lock (1-1440)".into(),
                    value: self.auth.timeout_minutes.to_string(),
                    masked: false,
                    action: InputAction::SetPinTimeout,
                });
            }
            KeyCode::Char('d') if self.auth.enabled => {
                self.modal = Some(Modal::Input {
                    title: "Disable PIN Lock".into(),
                    hint: "Enter current PIN to disable lock".into(),
                    value: String::new(),
                    masked: true,
                    action: InputAction::DisablePin,
                });
            }
            _ => {}
        }
    }

    fn key_storage(&mut self, key: KeyEvent) {
        let len = self.storage.targets.len();
        match key.code {
            KeyCode::Down | KeyCode::Char('j') => {
                if len > 0 {
                    self.storage_selected = (self.storage_selected + 1).min(len - 1);
                }
            }
            KeyCode::Up | KeyCode::Char('k') => {
                self.storage_selected = self.storage_selected.saturating_sub(1);
            }
            KeyCode::Char('z') => {
                if let Some(t) = self.storage.targets.get(self.storage_selected).cloned() {
                    let default_file = self
                        .cfg
                        .default_export_path(&format!("instalogger_{}.zip", t.username))
                        .to_string_lossy()
                        .to_string();
                    self.modal = Some(Modal::Input {
                        title: format!("Export ZIP · @{}", t.username),
                        hint: "Destination ZIP file path".into(),
                        value: default_file,
                        masked: false,
                        action: InputAction::ExportZipPath {
                            target_id: t.target_id,
                            username: t.username,
                        },
                    });
                }
            }
            KeyCode::Char('l') => {
                self.modal = Some(Modal::Confirm {
                    title: tr(self.lang, Key::ConfirmDeleteTitle).into(),
                    message: "Clear runtime & diagnostic log files?".into(),
                    action: ConfirmAction::CleanupStorage {
                        scope: "logs".into(),
                        target_id: None,
                    },
                });
            }
            KeyCode::Char('o') => {
                self.modal = Some(Modal::Confirm {
                    title: tr(self.lang, Key::ConfirmDeleteTitle).into(),
                    message: "Remove orphan archive folders?".into(),
                    action: ConfirmAction::CleanupStorage {
                        scope: "orphans".into(),
                        target_id: None,
                    },
                });
            }
            KeyCode::Char('c') => {
                self.modal = Some(Modal::Confirm {
                    title: tr(self.lang, Key::ConfirmDeleteTitle).into(),
                    message: "Clear repost cache?".into(),
                    action: ConfirmAction::ClearRepostCache,
                });
            }
            KeyCode::Char('m') => {
                if let Some(t) = self.storage.targets.get(self.storage_selected).cloned() {
                    self.modal = Some(Modal::Confirm {
                        title: tr(self.lang, Key::ConfirmDeleteTitle).into(),
                        message: format!("Clear all archived media for @{}?", t.username),
                        action: ConfirmAction::CleanupStorage {
                            scope: "target_media".into(),
                            target_id: Some(t.target_id),
                        },
                    });
                }
            }
            _ => {}
        }
    }

    fn key_backup(&mut self, key: KeyEvent) {
        match key.code {
            KeyCode::Down | KeyCode::Char('j') => {
                self.backup_cursor = (self.backup_cursor + 1).min(4);
            }
            KeyCode::Up | KeyCode::Char('k') => {
                self.backup_cursor = self.backup_cursor.saturating_sub(1);
            }
            KeyCode::Enter => {
                let stamp = chrono::Utc::now().format("%Y%m%d-%H%M");
                match self.backup_cursor {
                    0 => {
                        let def = self.cfg.default_export_path(&format!("instalogger-backup-{}.json", stamp));
                        self.modal = Some(Modal::Input {
                            title: "Export Full Backup (JSON)".into(),
                            hint: "Destination path".into(),
                            value: def.to_string_lossy().to_string(),
                            masked: false,
                            action: InputAction::ExportBackupPath {
                                format: "json".into(),
                                scope: "full".into(),
                                include_secrets: false,
                            },
                        });
                    }
                    1 => {
                        let def = self.cfg.default_export_path(&format!("instalogger-targets-{}.json", stamp));
                        self.modal = Some(Modal::Input {
                            title: "Export Profiles Only (JSON)".into(),
                            hint: "Destination path".into(),
                            value: def.to_string_lossy().to_string(),
                            masked: false,
                            action: InputAction::ExportBackupPath {
                                format: "json".into(),
                                scope: "targets".into(),
                                include_secrets: false,
                            },
                        });
                    }
                    2 => {
                        let def = self.cfg.default_export_path(&format!("instalogger-targets-{}.csv", stamp));
                        self.modal = Some(Modal::Input {
                            title: "Export Profiles (CSV)".into(),
                            hint: "Destination path".into(),
                            value: def.to_string_lossy().to_string(),
                            masked: false,
                            action: InputAction::ExportBackupPath {
                                format: "csv".into(),
                                scope: "targets".into(),
                                include_secrets: false,
                            },
                        });
                    }
                    3 => {
                        self.modal = Some(Modal::Input {
                            title: "Restore Backup (Merge)".into(),
                            hint: "Path to .json or .csv backup file".into(),
                            value: String::new(),
                            masked: false,
                            action: InputAction::ImportBackupPath {
                                conflict_mode: "merge".into(),
                            },
                        });
                    }
                    _ => {
                        self.modal = Some(Modal::Input {
                            title: "Restore Backup (Skip Existing)".into(),
                            hint: "Path to .json or .csv backup file".into(),
                            value: String::new(),
                            masked: false,
                            action: InputAction::ImportBackupPath {
                                conflict_mode: "skip".into(),
                            },
                        });
                    }
                }
            }
            _ => {}
        }
    }

    fn key_system(&mut self, key: KeyEvent) {
        if key.code == KeyCode::Char('s') && self.system_tab != SystemTab::Logs {
            self.system_tab = self.system_tab.next();
            self.refresh_workspace(Workspace::System);
            return;
        }
        if key.code == KeyCode::Right || key.code == KeyCode::Left {
            self.system_tab = self.system_tab.next();
            self.refresh_workspace(Workspace::System);
            return;
        }

        match self.system_tab {
            SystemTab::Settings => match key.code {
                KeyCode::Down | KeyCode::Char('j') => {
                    self.settings_selected = (self.settings_selected + 1).min(13);
                }
                KeyCode::Up | KeyCode::Char('k') => {
                    self.settings_selected = self.settings_selected.saturating_sub(1);
                }
                KeyCode::Enter | KeyCode::Char(' ') => self.toggle_selected_setting(),
                _ => {}
            },
            SystemTab::Logs => {
                let len = self.logs.len();
                match key.code {
                    KeyCode::Down | KeyCode::Char('j') => {
                        if len > 0 {
                            self.logs_selected = (self.logs_selected + 1).min(len - 1);
                            self.logs_follow = self.logs_selected + 1 >= len;
                        }
                    }
                    KeyCode::Up | KeyCode::Char('k') => {
                        self.logs_selected = self.logs_selected.saturating_sub(1);
                        self.logs_follow = false;
                    }
                    KeyCode::Char('f') => {
                        self.logs_follow = !self.logs_follow;
                        if self.logs_follow && len > 0 {
                            self.logs_selected = len - 1;
                        }
                    }
                    KeyCode::Char('l') => {
                        self.logs_level = match self.logs_level.as_deref() {
                            None => Some("I".into()),
                            Some("I") => Some("W".into()),
                            Some("W") => Some("E".into()),
                            Some("E") => Some("D".into()),
                            _ => None,
                        };
                        self.refresh_workspace(Workspace::System);
                    }
                    KeyCode::Char('C') => {
                        self.modal = Some(Modal::Confirm {
                            title: tr(self.lang, Key::ConfirmDeleteTitle).into(),
                            message: "Clear all diagnostic logs?".into(),
                            action: ConfirmAction::ClearLogs,
                        });
                    }
                    _ => {}
                }
            }
            SystemTab::Daemon => match key.code {
                KeyCode::Char('u') => {
                    self.toast(ToastKind::Info, "Checking GitHub releases...");
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        match api.check_updates(true).await {
                            Ok(info) => {
                                let _ = tx.send(BgResult::UpdateCheck(info)).await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                            }
                        }
                    });
                }
                KeyCode::Char('r') => {
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        if api.reset_providers().await.is_ok() {
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Download engine cooldowns reset".into())).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::System)).await;
                        }
                    });
                }
                KeyCode::Char('d') => {
                    self.restart_daemon_bg();
                }
                _ => {}
            },
        }
    }

    fn toggle_selected_setting(&mut self) {
        let s = self.settings.clone();
        match self.settings_selected {
            0 => {
                let next = match s.archiver_speed_preset.as_str() {
                    "ECO" => "BALANCED",
                    "BALANCED" => "FAST",
                    "FAST" => "TURBO",
                    _ => "ECO",
                };
                self.spawn_update_setting("archiver_speed_preset", json!(next), format!("Speed preset: {}", next));
            }
            1 => {
                let next = if s.download_workers >= 10 { 1 } else { s.download_workers + 1 };
                self.spawn_update_setting("download_workers", json!(next), format!("Workers: {}", next));
            }
            2 => {
                let next = !s.auto_download_media;
                self.spawn_update_setting("auto_download_media", json!(next), format!("Auto download: {}", if next { "ON" } else { "OFF" }));
            }
            3 => {
                let next = match s.yt_dlp_quality.as_str() {
                    "BEST" => "HD_1080",
                    "HD_1080" => "HD_720",
                    "HD_720" => "DATA_SAVER",
                    _ => "BEST",
                };
                self.spawn_update_setting("yt_dlp_quality", json!(next), format!("Video quality: {}", next));
            }
            4 => {
                let next = !s.yt_dlp_enabled;
                self.spawn_update_setting("yt_dlp_enabled", json!(next), format!("Video engine: {}", if next { "ON" } else { "OFF" }));
            }
            5 => {
                let next = match s.pool_mode.as_str() {
                    "OFF" => "FIXED_COUNT",
                    "FIXED_COUNT" => "PERCENTAGE",
                    "PERCENTAGE" => "AUTO_ADAPTIVE",
                    _ => "OFF",
                };
                self.spawn_update_setting("pool_mode", json!(next), format!("Follower pool: {}", next));
            }
            6 => {
                let next = !s.pool_anti_flicker;
                self.spawn_update_setting("pool_anti_flicker", json!(next), format!("Anti-flicker: {}", if next { "ON" } else { "OFF" }));
            }
            7 => {
                let next = !s.reposts_enabled;
                self.spawn_update_setting("reposts_enabled", json!(next), format!("Reposts: {}", if next { "ON" } else { "OFF" }));
            }
            8 => {
                let next = !s.reposts_cache_on_open;
                self.spawn_update_setting("reposts_cache_on_open", json!(next), format!("Cache reposts on open: {}", if next { "ON" } else { "OFF" }));
            }
            9 => {
                let next = !s.enable_termux_api;
                self.spawn_update_setting("enable_termux_api", json!(next), format!("Termux notifications: {}", if next { "ON" } else { "OFF" }));
            }
            10 => {
                self.modal = Some(Modal::Input {
                    title: "Telegram Bot Token".into(),
                    hint: "Paste BotFather token (masked)".into(),
                    value: String::new(),
                    masked: true,
                    action: InputAction::EditTelegramToken,
                });
            }
            11 => {
                self.modal = Some(Modal::Input {
                    title: "Telegram Chat ID".into(),
                    hint: "Numeric Telegram chat ID".into(),
                    value: s.telegram_chat_id,
                    masked: false,
                    action: InputAction::EditTelegramChatId,
                });
            }
            12 => {
                self.lang = self.lang.next();
                self.cfg.language = self.lang.code().to_string();
                let _ = self.cfg.save();
                self.spawn_update_setting(
                    "notification_language",
                    json!(self.lang.code()),
                    format!("Language: {}", self.lang.code().to_uppercase()),
                );
            }
            _ => {
                self.cfg.theme = self.cfg.theme.next();
                self.caps.polarity = self.cfg.theme;
                self.palette = self.caps.palette();
                let _ = self.cfg.save();
                self.toast(ToastKind::Ok, format!("Theme: {}", self.cfg.theme.as_str()));
            }
        }
    }

    fn spawn_update_setting(&self, key: &str, val: serde_json::Value, ok_msg: String) {
        let mut map = serde_json::Map::new();
        map.insert(key.to_string(), val);
        let api = self.api.clone();
        let tx = self.bg_tx.clone();
        tokio::spawn(async move {
            match api.update_settings(serde_json::Value::Object(map)).await {
                Ok(_) => {
                    let _ = tx.send(BgResult::Toast(ToastKind::Ok, ok_msg)).await;
                    let _ = tx.send(BgResult::NeedRefresh(Workspace::System)).await;
                    let _ = tx.send(BgResult::NeedRefresh(Workspace::Downloads)).await;
                }
                Err(e) => {
                    let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                }
            }
        });
    }

    fn restart_daemon_bg(&mut self) {
        self.toast(ToastKind::Info, "Restarting background service...");
        let cfg = self.cfg.clone();
        let api = self.api.clone();
        let tx = self.bg_tx.clone();
        tokio::spawn(async move {
            let _ = daemon::stop_daemon(&cfg).await;
            let res = daemon::start_daemon(&cfg, &api, false)
                .await
                .map_err(|e| e.to_string());
            let _ = tx.send(BgResult::DaemonStarted(res)).await;
        });
    }

    fn handle_profile_detail_key(&mut self, key: KeyEvent) {
        match key.code {
            KeyCode::Esc | KeyCode::Backspace => {
                self.screen = Screen::Main;
                return;
            }
            KeyCode::Char('q') => {
                self.should_quit = true;
                return;
            }
            KeyCode::Tab | KeyCode::Right => {
                self.detail_tab = self.detail_tab.next();
                return;
            }
            KeyCode::BackTab | KeyCode::Left => {
                self.detail_tab = self.detail_tab.prev();
                return;
            }
            KeyCode::Char('R') => {
                if let Some(t) = self.detail_target.clone() {
                    self.load_profile_detail(t);
                }
                return;
            }
            _ => {}
        }

        let Some(target) = self.detail_target.clone() else {
            return;
        };

        match self.detail_tab {
            ProfileTab::Overview => match key.code {
                KeyCode::Char('[') => {
                    self.detail_range_idx = (self.detail_range_idx + 3) % 4;
                    self.load_profile_detail(target);
                }
                KeyCode::Char(']') => {
                    self.detail_range_idx = (self.detail_range_idx + 1) % 4;
                    self.load_profile_detail(target);
                }
                KeyCode::Char('c') => {
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        if api.check_target_now(&target.id).await.is_ok() {
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Checked @{}", target.username))).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                        }
                    });
                }
                KeyCode::Char('s') => {
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        if api.sync_target_media(&target.id).await.is_ok() {
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Media sync started for @{}", target.username))).await;
                        }
                    });
                }
                _ => {}
            },
            ProfileTab::Media => match key.code {
                KeyCode::Down | KeyCode::Char('j') if !self.detail_media.is_empty() => {
                    self.detail_media_sel = (self.detail_media_sel + 1).min(self.detail_media.len() - 1);
                }
                KeyCode::Up | KeyCode::Char('k') => {
                    self.detail_media_sel = self.detail_media_sel.saturating_sub(1);
                }
                KeyCode::Char('d') => {
                    if let Some(m) = self.detail_media.get(self.detail_media_sel).cloned() {
                        self.modal = Some(Modal::Confirm {
                            title: tr(self.lang, Key::ConfirmDeleteTitle).into(),
                            message: format!("Delete archived media {}?", m.id),
                            action: ConfirmAction::DeleteMedia {
                                target_id: target.id,
                                media_id: m.id,
                            },
                        });
                    }
                }
                _ => {}
            },
            ProfileTab::Avatars => match key.code {
                KeyCode::Down | KeyCode::Char('j') if !self.detail_avatars.is_empty() => {
                    self.detail_avatars_sel = (self.detail_avatars_sel + 1).min(self.detail_avatars.len() - 1);
                }
                KeyCode::Up | KeyCode::Char('k') => {
                    self.detail_avatars_sel = self.detail_avatars_sel.saturating_sub(1);
                }
                KeyCode::Char('d') => {
                    if let Some(av) = self.detail_avatars.get(self.detail_avatars_sel).cloned() {
                        let fname = av.rsplit('/').next().unwrap_or(&av).to_string();
                        self.modal = Some(Modal::Confirm {
                            title: tr(self.lang, Key::ConfirmDeleteTitle).into(),
                            message: format!("Delete avatar {}?", fname),
                            action: ConfirmAction::DeleteAvatar {
                                target_id: target.id,
                                filename: fname,
                            },
                        });
                    }
                }
                _ => {}
            },
            ProfileTab::Followers => match key.code {
                KeyCode::Char('f') => {
                    self.detail_rels_kind = (self.detail_rels_kind + 1) % 3;
                    self.detail_rels_sel = 0;
                }
                KeyCode::Down | KeyCode::Char('j') => {
                    let len = match self.detail_rels_kind {
                        0 => self.detail_rels.followers.len(),
                        1 => self.detail_rels.following.len(),
                        _ => self.detail_rels.audits.len(),
                    };
                    if len > 0 {
                        self.detail_rels_sel = (self.detail_rels_sel + 1).min(len - 1);
                    }
                }
                KeyCode::Up | KeyCode::Char('k') => {
                    self.detail_rels_sel = self.detail_rels_sel.saturating_sub(1);
                }
                KeyCode::Char('s') => {
                    self.toast(ToastKind::Info, format!("Syncing followers for @{}...", target.username));
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        match api.sync_relationships(&target.id).await {
                            Ok(_) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Followers synced".into())).await;
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                            }
                        }
                    });
                }
                _ => {}
            },
            ProfileTab::Comments => match key.code {
                KeyCode::Down | KeyCode::Char('j') if !self.detail_comments.is_empty() => {
                    self.detail_comments_sel = (self.detail_comments_sel + 1).min(self.detail_comments.len() - 1);
                }
                KeyCode::Up | KeyCode::Char('k') => {
                    self.detail_comments_sel = self.detail_comments_sel.saturating_sub(1);
                }
                KeyCode::Char('s') => {
                    self.modal = Some(Modal::Input {
                        title: "Load / Sync Post Comments".into(),
                        hint: "Enter post shortcode (e.g. C9xK2pL)".into(),
                        value: self.detail_comments_shortcode.clone(),
                        masked: false,
                        action: InputAction::SyncCommentShortcode(target.id),
                    });
                }
                KeyCode::Char('A') => {
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        match api.archive_all_comments(&target.id, None, None).await {
                            Ok(job) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Batch comment archive started ({} posts)", job.total_posts))).await;
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                            }
                        }
                    });
                }
                KeyCode::Char('X') => {
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        let _ = api.cancel_comment_archive(&target.id).await;
                        let _ = tx.send(BgResult::Toast(ToastKind::Warn, "Batch comment archive cancelled".into())).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                    });
                }
                _ => {}
            },
            ProfileTab::Reposts => match key.code {
                KeyCode::Down | KeyCode::Char('j') if !self.detail_reposts.is_empty() => {
                    self.detail_reposts_sel = (self.detail_reposts_sel + 1).min(self.detail_reposts.len() - 1);
                }
                KeyCode::Up | KeyCode::Char('k') => {
                    self.detail_reposts_sel = self.detail_reposts_sel.saturating_sub(1);
                }
                KeyCode::Char('s') => {
                    self.toast(ToastKind::Info, "Syncing reposts...");
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        match api.sync_reposts(&target.id).await {
                            Ok(_) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Reposts synced".into())).await;
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                            }
                        }
                    });
                }
                KeyCode::Char('o') | KeyCode::Enter => {
                    if let Some(rp) = self.detail_reposts.get(self.detail_reposts_sel).cloned() {
                        let api = self.api.clone();
                        let tx = self.bg_tx.clone();
                        tokio::spawn(async move {
                            match api.open_repost(&target.id, &rp.id).await {
                                Ok(v) => {
                                    let src = v.get("source").and_then(|s| s.as_str()).unwrap_or("resolved");
                                    let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Repost ready ({})", src))).await;
                                    let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                                }
                                Err(e) => {
                                    let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                                }
                            }
                        });
                    }
                }
                _ => {}
            },
            ProfileTab::Timeline => {}
            ProfileTab::Policies => match key.code {
                KeyCode::Down | KeyCode::Char('j') => {
                    self.detail_policy_sel = (self.detail_policy_sel + 1).min(5);
                }
                KeyCode::Up | KeyCode::Char('k') => {
                    self.detail_policy_sel = self.detail_policy_sel.saturating_sub(1);
                }
                KeyCode::Enter | KeyCode::Char(' ') => {
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    match self.detail_policy_sel {
                        0 => {
                            let next = if target.status == "paused" { "active" } else { "paused" };
                            tokio::spawn(async move {
                                let _ = api.set_target_status(&target.id, next).await;
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                            });
                        }
                        1 => {
                            let next = !target.turbo_mode;
                            tokio::spawn(async move {
                                let _ = api.set_target_turbo(&target.id, next).await;
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                            });
                        }
                        2 => {
                            self.modal = Some(Modal::Input {
                                title: format!("Check Interval · @{}", target.username),
                                hint: "Seconds between checks (30 - 86400)".into(),
                                value: target.check_interval_seconds.to_string(),
                                masked: false,
                                action: InputAction::SetTargetInterval(target.id),
                            });
                        }
                        3 => {
                            let next = match target.session_policy.as_str() {
                                "auto" => "use_session",
                                "use_session" => "no_session",
                                _ => "auto",
                            };
                            tokio::spawn(async move {
                                let _ = api.set_target_policies(&target.id, Some(next), None).await;
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                            });
                        }
                        4 => {
                            let next = match target.api_gateway_policy.as_str() {
                                "global" => "fallback",
                                "fallback" => "priority",
                                "priority" => "off",
                                _ => "global",
                            };
                            tokio::spawn(async move {
                                let _ = api.set_target_policies(&target.id, None, Some(next)).await;
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                            });
                        }
                        _ => {
                            let next = match self.detail_pool.override_mode.as_str() {
                                "GLOBAL" => "OFF",
                                "OFF" => "FIXED_COUNT",
                                "FIXED_COUNT" => "PERCENTAGE",
                                "PERCENTAGE" => "AUTO_ADAPTIVE",
                                _ => "GLOBAL",
                            };
                            let p = self.detail_pool.clone();
                            tokio::spawn(async move {
                                let _ = api
                                    .update_target_pool(
                                        &target.id,
                                        json!({
                                            "override_mode": next,
                                            "custom_threshold": p.custom_threshold,
                                            "custom_percent": p.custom_percent,
                                            "custom_digest_minutes": p.custom_digest_minutes,
                                            "custom_cooldown_minutes": p.custom_cooldown_minutes
                                        }),
                                    )
                                    .await;
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                            });
                        }
                    }
                }
                KeyCode::Char('f') => {
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        let _ = api.flush_target_pool(&target.id).await;
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Follower pool flushed".into())).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                    });
                }
                _ => {}
            },
        }
    }

    async fn handle_modal_key(&mut self, key: KeyEvent) {
        let Some(modal) = self.modal.take() else {
            return;
        };
        match modal {
            Modal::Help => {
                if !matches!(key.code, KeyCode::Esc | KeyCode::Char('?') | KeyCode::Char('q') | KeyCode::Enter) {
                    self.modal = Some(Modal::Help);
                }
            }
            Modal::CommandPalette { mut query, mut selected } => match key.code {
                KeyCode::Esc => {}
                KeyCode::Backspace => {
                    query.pop();
                    selected = 0;
                    self.modal = Some(Modal::CommandPalette { query, selected });
                }
                KeyCode::Down => {
                    let n = self.build_palette_matches(&query).len();
                    if n > 0 {
                        selected = (selected + 1).min(n - 1);
                    }
                    self.modal = Some(Modal::CommandPalette { query, selected });
                }
                KeyCode::Up => {
                    selected = selected.saturating_sub(1);
                    self.modal = Some(Modal::CommandPalette { query, selected });
                }
                KeyCode::Char(c) => {
                    query.push(c);
                    selected = 0;
                    self.modal = Some(Modal::CommandPalette { query, selected });
                }
                KeyCode::Enter => {
                    let matches = self.build_palette_matches(&query);
                    if let Some(entry) = matches.get(selected).cloned() {
                        self.exec_palette_cmd(entry.cmd);
                    }
                }
                _ => self.modal = Some(Modal::CommandPalette { query, selected }),
            },
            Modal::Confirm { title, message, action } => match key.code {
                KeyCode::Esc | KeyCode::Char('n') | KeyCode::Char('N') => {}
                KeyCode::Enter | KeyCode::Char('y') | KeyCode::Char('Y') => {
                    self.exec_confirm(action);
                }
                _ => self.modal = Some(Modal::Confirm { title, message, action }),
            },
            Modal::Input {
                title,
                hint,
                mut value,
                masked,
                action,
            } => match key.code {
                KeyCode::Esc => {}
                KeyCode::Backspace => {
                    value.pop();
                    self.modal = Some(Modal::Input {
                        title,
                        hint,
                        value,
                        masked,
                        action,
                    });
                }
                KeyCode::Char(c) => {
                    value.push(c);
                    self.modal = Some(Modal::Input {
                        title,
                        hint,
                        value,
                        masked,
                        action,
                    });
                }
                KeyCode::Enter => {
                    self.exec_input(action, value);
                }
                _ => {
                    self.modal = Some(Modal::Input {
                        title,
                        hint,
                        value,
                        masked,
                        action,
                    });
                }
            },
        }
    }

    fn exec_palette_cmd(&mut self, cmd: PaletteCmd) {
        match cmd {
            PaletteCmd::SwitchWorkspace(ws) => {
                self.screen = Screen::Main;
                self.workspace = ws;
                self.refresh_workspace(ws);
            }
            PaletteCmd::OpenProfile(tid) => {
                if let Some(t) = self.targets.iter().find(|x| x.id == tid).cloned() {
                    self.detail_tab = ProfileTab::Overview;
                    self.load_profile_detail(t);
                }
            }
            PaletteCmd::PauseAllDownloads => {
                self.spawn_download_action("/api/downloads/pause-all".into(), "Paused all downloads");
            }
            PaletteCmd::ResumeAllDownloads => {
                self.spawn_download_action("/api/downloads/resume-all".into(), "Resumed all downloads");
            }
            PaletteCmd::LockNow => self.lock_now(),
            PaletteCmd::RefreshAll => {
                self.refresh_all();
                self.toast(ToastKind::Info, "Refreshed all views");
            }
            PaletteCmd::TestGateway => {
                self.workspace = Workspace::Gateway;
                self.toast(ToastKind::Info, "Testing Cloud API...");
                let api = self.api.clone();
                let tx = self.bg_tx.clone();
                tokio::spawn(async move {
                    if let Ok((r, gw)) = api.test_gateway(None, None).await {
                        let _ = tx.send(BgResult::GatewayTested(r, gw)).await;
                    }
                });
            }
            PaletteCmd::RestartDaemon => self.restart_daemon_bg(),
        }
    }

    fn exec_confirm(&mut self, action: ConfirmAction) {
        let api = self.api.clone();
        let tx = self.bg_tx.clone();
        match action {
            ConfirmAction::DeleteTarget { id, username } => {
                tokio::spawn(async move {
                    match api.delete_target(&id).await {
                        Ok(_) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Removed @{}", username))).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            ConfirmAction::DeleteMedia { target_id, media_id } => {
                tokio::spawn(async move {
                    if api.delete_media_item(&target_id, &media_id).await.is_ok() {
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Media deleted".into())).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                    }
                });
            }
            ConfirmAction::DeleteAvatar { target_id, filename } => {
                tokio::spawn(async move {
                    if api.delete_target_avatar(&target_id, &filename).await.is_ok() {
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Avatar deleted".into())).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                    }
                });
            }
            ConfirmAction::ClearNotifications => {
                tokio::spawn(async move {
                    if api.clear_notifications().await.is_ok() {
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Notifications cleared".into())).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::Alerts)).await;
                    }
                });
            }
            ConfirmAction::ClearSession => {
                tokio::spawn(async move {
                    if api.update_settings(json!({ "clear_session_cookie": true })).await.is_ok() {
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Instagram session unlinked".into())).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::Account)).await;
                    }
                });
            }
            ConfirmAction::DeleteGatewayKey(kid) => {
                tokio::spawn(async move {
                    if let Ok(gw) = api.update_gateway(json!({ "remove_key_id": kid })).await {
                        let _ = tx.send(BgResult::Gateway(gw)).await;
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, "API key removed".into())).await;
                    }
                });
            }
            ConfirmAction::DeleteShieldProxy(pid) => {
                tokio::spawn(async move {
                    match api.delete_network_proxy(&pid).await {
                        Ok(st) => {
                            let _ = tx.send(BgResult::Shield(st)).await;
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Proxy removed".into())).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            ConfirmAction::ClearRepostCache => {
                tokio::spawn(async move {
                    if api.clear_repost_cache().await.is_ok() {
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Repost cache cleared".into())).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::Storage)).await;
                    }
                });
            }
            ConfirmAction::CleanupStorage { scope, target_id } => {
                tokio::spawn(async move {
                    match api.cleanup_storage(&scope, target_id.as_deref()).await {
                        Ok(_) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Cleaned {}", scope))).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Storage)).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            ConfirmAction::ClearLogs => {
                tokio::spawn(async move {
                    if api.clear_dev_logs().await.is_ok() {
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Logs cleared".into())).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::System)).await;
                    }
                });
            }
        }
    }

    fn exec_input(&mut self, action: InputAction, raw: String) {
        let val = raw.trim().to_string();
        let api = self.api.clone();
        let tx = self.bg_tx.clone();
        match action {
            InputAction::SearchList => {
                self.targets_filter = val;
                self.targets_selected = 0;
            }
            InputAction::AddProfile => {
                if val.is_empty() { return; }
                self.toast(ToastKind::Info, format!("Adding @{}...", val.trim_start_matches('@')));
                tokio::spawn(async move {
                    match api.add_target(&val, false).await {
                        Ok(_) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Added @{}", val.trim_start_matches('@')))).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            InputAction::AddTracker => {
                if val.is_empty() { return; }
                let (user, note) = match val.split_once('|') {
                    Some((u, n)) => (u.trim().to_string(), n.trim().to_string()),
                    None => (val, String::new()),
                };
                tokio::spawn(async move {
                    match api.add_comment_tracker(&user, None, Some(&note)).await {
                        Ok(_) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Tracking @{}", user.trim_start_matches('@')))).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Trackers)).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            InputAction::AddGatewayKey => {
                if val.is_empty() { return; }
                tokio::spawn(async move {
                    match api.update_gateway(json!({ "add_key": { "api_key": val } })).await {
                        Ok(gw) => {
                            let _ = tx.send(BgResult::Gateway(gw)).await;
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, "API key added".into())).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            InputAction::AddShieldProxy => {
                if val.is_empty() { return; }
                tokio::spawn(async move {
                    match api.add_network_proxies(&val).await {
                        Ok(res) => {
                            let added = res.get("added_count").and_then(|v| v.as_u64()).unwrap_or(0);
                            if added > 0 {
                                let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Added {} proxy node(s)", added))).await;
                            } else {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, "Invalid proxy URI format".into())).await;
                            }
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Shield)).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            InputAction::EditGatewayUrl => {
                tokio::spawn(async move {
                    match api.update_gateway(json!({ "base_url": val })).await {
                        Ok(gw) => {
                            let _ = tx.send(BgResult::Gateway(gw)).await;
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Endpoint updated".into())).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            InputAction::SetSessionCookie => {
                if val.is_empty() { return; }
                tokio::spawn(async move {
                    match api.update_settings(json!({ "session_cookie": val })).await {
                        Ok(_) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Instagram session linked".into())).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Account)).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            InputAction::SetupPin { step_current } => match step_current {
                None => {
                    // Collected current PIN; now prompt for new PIN
                    self.modal = Some(Modal::Input {
                        title: "Change PIN (Step 2/2)".into(),
                        hint: "Enter new 4-12 digit PIN".into(),
                        value: String::new(),
                        masked: true,
                        action: InputAction::SetupPin {
                            step_current: Some(val),
                        },
                    });
                }
                Some(cur) => {
                    let cur_opt = if cur.is_empty() { None } else { Some(cur) };
                    tokio::spawn(async move {
                        match api.auth_setup(&val, cur_opt.as_deref(), None, false).await {
                            Ok(_) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Ok, "PIN updated".into())).await;
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Account)).await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                            }
                        }
                    });
                }
            },
            InputAction::DisablePin => {
                if val.is_empty() { return; }
                tokio::spawn(async move {
                    match api.auth_disable(&val).await {
                        Ok(_) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, "PIN lock disabled".into())).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Account)).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            InputAction::SetPinTimeout => {
                let Ok(mins) = val.parse::<i64>() else {
                    self.toast(ToastKind::Err, "Enter a number between 1 and 1440");
                    return;
                };
                tokio::spawn(async move {
                    match api.auth_timeout(mins).await {
                        Ok(_) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Timeout: {} min", mins.clamp(1, 1440)))).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Account)).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            InputAction::SetTargetInterval(tid) => {
                let Ok(secs) = val.parse::<i64>() else {
                    self.toast(ToastKind::Err, "Enter seconds (30-86400)");
                    return;
                };
                tokio::spawn(async move {
                    if api.set_target_interval(&tid, secs).await.is_ok() {
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Interval: {}s", secs.clamp(30, 86400)))).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                    }
                });
            }
            InputAction::ExportBackupPath {
                format,
                scope,
                include_secrets,
            } => {
                if val.is_empty() { return; }
                let lang = self.lang.code().to_string();
                let theme = self.cfg.theme.as_str().to_string();
                tokio::spawn(async move {
                    match api.export_backup(&format, &scope, include_secrets, &lang, &theme).await {
                        Ok(body) => match std::fs::write(&val, body) {
                            Ok(_) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Exported to {}", val))).await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                            }
                        },
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            InputAction::ImportBackupPath { conflict_mode } => {
                if val.is_empty() { return; }
                tokio::spawn(async move {
                    match std::fs::read_to_string(&val) {
                        Ok(content) => {
                            let fmt = if val.to_ascii_lowercase().ends_with(".csv") {
                                "csv"
                            } else {
                                "json"
                            };
                            match api
                                .import_backup(fmt, &content, true, true, true, &conflict_mode, false)
                                .await
                            {
                                Ok(rep) => {
                                    let _ = tx
                                        .send(BgResult::Toast(
                                            ToastKind::Ok,
                                            format!(
                                                "Restored: +{} added, {} updated",
                                                rep.added_targets, rep.updated_targets
                                            ),
                                        ))
                                        .await;
                                    let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                                }
                                Err(e) => {
                                    let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                                }
                            }
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, format!("Read failed: {}", e))).await;
                        }
                    }
                });
            }
            InputAction::ExportZipPath {
                target_id,
                username,
            } => {
                if val.is_empty() { return; }
                self.toast(ToastKind::Info, format!("Exporting @{} archive...", username));
                tokio::spawn(async move {
                    let path = std::path::PathBuf::from(&val);
                    match api.export_target_zip(&target_id, &path, |_, _| {}).await {
                        Ok(n) => {
                            let _ = tx
                                .send(BgResult::Toast(
                                    ToastKind::Ok,
                                    format!("Saved {} ({})", val, crate::output::format_bytes(n)),
                                ))
                                .await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            InputAction::EditQuietHours(scope_key) => {
                let existing = self
                    .notif_rules
                    .iter()
                    .find(|r| r.scope_key == scope_key)
                    .cloned()
                    .unwrap_or_else(|| NotificationRule {
                        scope_key: scope_key.clone(),
                        ..NotificationRule::default()
                    });
                let mut updated = existing;
                if val.is_empty() {
                    updated.quiet_start = None;
                    updated.quiet_end = None;
                } else if let Some((a, b)) = val.split_once('-') {
                    updated.quiet_start = Some(a.trim().to_string());
                    updated.quiet_end = Some(b.trim().to_string());
                } else {
                    self.toast(ToastKind::Err, "Use HH:MM-HH:MM");
                    return;
                }
                tokio::spawn(async move {
                    if api.upsert_notification_rule(&updated).await.is_ok() {
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Quiet hours updated".into())).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::Alerts)).await;
                    }
                });
            }
            InputAction::EditTelegramToken => {
                if val.is_empty() { return; }
                self.spawn_update_setting("telegram_bot_token", json!(val), "Telegram bot token saved".into());
            }
            InputAction::EditTelegramChatId => {
                self.spawn_update_setting("telegram_chat_id", json!(val), "Telegram chat ID updated".into());
            }
            InputAction::SyncCommentShortcode(tid) => {
                if val.is_empty() { return; }
                self.toast(ToastKind::Info, format!("Syncing comments for /p/{}...", val));
                tokio::spawn(async move {
                    let _ = api.sync_post_comments(&tid, &val, None).await;
                    if let Ok(list) = api.list_post_comments(&tid, &val).await {
                        let _ = tx.send(BgResult::CommentsLoaded(val, list)).await;
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Comments synced".into())).await;
                    }
                });
            }
        }
    }
}
