mod bg;
mod filters;
mod keys;
mod media;
mod modals;
mod profile_keys;

use crossterm::event::KeyCode;
use std::collections::HashSet;
use std::time::{Duration, Instant};
use tokio::sync::mpsc;

use crate::api::dto::*;
use crate::api::ApiClient;
use crate::config::{CliConfig, Lang};
use crate::i18n::{tr, Key};
use crate::theme::{Palette, TerminalCaps};
use crate::tui::media_viewer::MediaSlide;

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
    Activity = 7,
    Policies = 8,
}

impl ProfileTab {
    pub const ALL: [Self; 9] = [
        Self::Overview,
        Self::Media,
        Self::Avatars,
        Self::Followers,
        Self::Comments,
        Self::Reposts,
        Self::Timeline,
        Self::Activity,
        Self::Policies,
    ];

    pub fn title(self, lang: Lang) -> &'static str {
        match self {
            Self::Overview => tr(lang, Key::TabOverview),
            Self::Media => tr(lang, Key::TabMedia),
            Self::Avatars => tr(lang, Key::TabAvatars),
            Self::Followers => tr(lang, Key::TabFollowers),
            Self::Comments => tr(lang, Key::TabComments),
            Self::Reposts => tr(lang, Key::TabReposts),
            Self::Timeline => tr(lang, Key::TabTimeline),
            Self::Activity => tr(lang, Key::TabActivity),
            Self::Policies => tr(lang, Key::TabPolicies),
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

    pub fn label(self, lang: Lang) -> &'static str {
        match self {
            Self::All => tr(lang, Key::All),
            Self::Active => tr(lang, Key::Active),
            Self::Queued => tr(lang, Key::Queued),
            Self::Paused => tr(lang, Key::Paused),
            Self::Completed => tr(lang, Key::Completed),
            Self::Failed => tr(lang, Key::Failed),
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
    EditGatewayDailyLimit(String),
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
    EditExternalTor,
    EditTorBridges,
    EditMaxPostsLimit,
    EditCommentMaxPerPost,
    EditLogMaxEntries,
    EditPoolDigest,
    EditPoolCooldown,
    SearchMedia,
    SearchFollowers,
    SearchComments,
    SearchLogs,
    ExportCommentsPath {
        target_id: String,
        shortcode: Option<String>,
    },
    ExportLogsPath,
    EditExportDir,
}

impl InputAction {
    pub fn is_export_action(&self) -> bool {
        matches!(
            self,
            Self::ExportBackupPath { .. }
                | Self::ExportZipPath { .. }
                | Self::ExportCommentsPath { .. }
                | Self::ExportLogsPath
        )
    }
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
pub struct AccountCardState {
    pub target: Target,
    pub loading: bool,
    pub error: Option<String>,
    pub qr_lines: Vec<ratatui::text::Line<'static>>,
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
    MediaViewer(crate::tui::media_viewer::MediaViewerState),
    AccountCard(AccountCardState),
    DetailViewer {
        title: String,
        lines: Vec<String>,
        scroll: u16,
    },
    PostPicker {
        target_id: String,
        items: Vec<(Option<String>, String)>,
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
    GatewayQuotasSynced(GatewayQuotaSyncResponse),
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
        comments: Vec<PostComment>,
        reposts: Vec<EnrichedRepostItem>,
        logs: Vec<ChangeLog>,
        pool: TargetPoolConfig,
        batch_comments: BatchArchiveStatus,
        activity_heatmap: Option<ActivityHeatmapData>,
    },
    ActivityHeatmapLoaded {
        target_id: String,
        heatmap: ActivityHeatmapData,
    },
    CommentsLoaded(String, Vec<PostComment>),
    MediaPreviewReady {
        item_id: String,
        slide_idx: usize,
        slides: Option<Vec<MediaSlide>>,
        bytes: Option<Vec<u8>>,
        local_path: Option<std::path::PathBuf>,
        error: Option<String>,
    },
    RepostOpened {
        repost: EnrichedRepostItem,
        relative_path: String,
        media_type: String,
        caption: String,
        bytes: Option<Vec<u8>>,
        local_path: Option<std::path::PathBuf>,
        source: String,
    },
    AccountAboutLoaded {
        target_id: String,
        about: Result<TargetAboutResponse, String>,
    },
    AlertMediaResolved {
        notification: NotificationRecord,
        target: Target,
        media: Vec<ArchivedMedia>,
        avatars: Vec<String>,
        reposts: Vec<EnrichedRepostItem>,
    },
    Toast(ToastKind, String),
    AuthUnlocked(AuthUnlockResponse),
    AuthFailed {
        message: String,
        clear_buffer: bool,
    },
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

    pub auth: AuthStatus,
    pub pin_buffer: String,
    pub pin_submitting: bool,
    pub pin_visible: bool,
    pub lock_error: Option<String>,
    pub starting_daemon: bool,

    pub targets: Vec<Target>,
    pub targets_selected: usize,
    pub targets_filter: String,
    pub targets_status_filter: usize,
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
    pub logs_network_only: bool,
    pub logs_problems_only: bool,
    pub logs_follow: bool,
    pub logs_search: String,

    pub system_tab: SystemTab,
    pub update_info: Option<UpdateCheckInfo>,

    pub backup_cursor: usize,

    pub detail_target: Option<Target>,
    pub detail_tab: ProfileTab,
    pub detail_range_idx: usize,
    pub detail_chart_mode: usize,
    pub detail_history: Vec<FollowerHistoryPoint>,
    pub detail_media: Vec<ArchivedMedia>,
    pub detail_media_sel: usize,
    pub detail_media_filter: usize,
    pub detail_media_search: String,
    pub detail_avatars: Vec<String>,
    pub detail_avatars_sel: usize,
    pub detail_rels: RelationshipsResponse,
    pub detail_rels_kind: usize,
    pub detail_rels_sel: usize,
    pub detail_rels_search: String,
    pub detail_comments_shortcode: String,
    pub detail_comments_post_filter: Option<String>,
    pub detail_comments_filter: usize,
    pub detail_comments_search: String,
    pub detail_comments: Vec<PostComment>,
    pub detail_comments_sel: usize,
    pub detail_batch_comments: BatchArchiveStatus,
    pub detail_reposts: Vec<EnrichedRepostItem>,
    pub detail_reposts_sel: usize,
    pub detail_logs: Vec<ChangeLog>,
    pub detail_logs_sel: usize,
    pub detail_pool: TargetPoolConfig,
    pub detail_policy_sel: usize,
    pub detail_activity: Option<ActivityHeatmapData>,
    pub detail_activity_range_idx: usize,
    pub detail_activity_cat_idx: usize,
    pub detail_activity_calendar: bool,

    pub modal: Option<Modal>,
    pub toast: Option<Toast>,
    pub needs_full_clear: bool,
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
            pin_submitting: false,
            pin_visible: false,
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
            logs_network_only: false,
            logs_problems_only: false,
            logs_follow: true,
            logs_search: String::new(),
            system_tab: SystemTab::Settings,
            update_info: None,
            backup_cursor: 0,
            detail_target: None,
            detail_tab: ProfileTab::Overview,
            detail_range_idx: 2,
            detail_chart_mode: 0,
            detail_history: Vec::new(),
            detail_media: Vec::new(),
            detail_media_sel: 0,
            detail_media_filter: 0,
            detail_media_search: String::new(),
            detail_avatars: Vec::new(),
            detail_avatars_sel: 0,
            detail_rels: RelationshipsResponse::default(),
            detail_rels_kind: 0,
            detail_rels_sel: 0,
            detail_rels_search: String::new(),
            detail_comments_shortcode: String::new(),
            detail_comments_post_filter: None,
            detail_comments_filter: 0,
            detail_comments_search: String::new(),
            detail_comments: Vec::new(),
            detail_comments_sel: 0,
            detail_batch_comments: BatchArchiveStatus::default(),
            detail_reposts: Vec::new(),
            detail_reposts_sel: 0,
            detail_logs: Vec::new(),
            detail_logs_sel: 0,
            detail_pool: TargetPoolConfig::default(),
            detail_policy_sel: 0,
            detail_activity: None,
            detail_activity_range_idx: 1,
            detail_activity_cat_idx: 0,
            detail_activity_calendar: false,
            modal: None,
            toast: None,
            needs_full_clear: false,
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

    pub fn load_profile_detail(&mut self, target: Target) {
        let tid = target.id.clone();
        let range = ["24h", "7d", "30d", "all"][self.detail_range_idx.min(3)].to_string();
        let same_target = self
            .detail_target
            .as_ref()
            .is_some_and(|cur| cur.id == target.id);
        if !same_target {
            self.detail_media_sel = 0;
            self.detail_media_filter = 0;
            self.detail_media_search.clear();
            self.detail_avatars_sel = 0;
            self.detail_rels_sel = 0;
            self.detail_rels_search.clear();
            self.detail_comments_sel = 0;
            self.detail_comments_filter = 0;
            self.detail_comments_search.clear();
            self.detail_comments_post_filter = None;
            self.detail_reposts_sel = 0;
            self.detail_logs_sel = 0;
            self.detail_activity = None;
        }
        let act_range = ["30d", "90d", "1y", "all"][self.detail_activity_range_idx.min(3)].to_string();
        let act_cat = ["all", "posts", "stories", "reposts", "changes"][self.detail_activity_cat_idx.min(4)].to_string();
        let tz_offset = chrono::Local::now().offset().local_minus_utc() / 60;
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
            let comments = api
                .list_target_comments(&fresh.id, Some(500))
                .await
                .unwrap_or_default();
            let reposts = api.list_reposts(&fresh.id).await.unwrap_or_default();
            let logs = api.get_target_logs(&fresh.id).await.unwrap_or_default();
            let pool = api.get_target_pool(&fresh.id).await.unwrap_or_default();
            let batch_comments = api
                .comment_archive_status(&fresh.id)
                .await
                .unwrap_or_default();
            let activity_heatmap = api
                .get_target_activity_heatmap(&fresh.id, &act_range, &act_cat, tz_offset)
                .await
                .ok();
            let _ = tx
                .send(BgResult::ProfileDetailLoaded {
                    target: fresh,
                    history,
                    media,
                    avatars,
                    rels,
                    comments,
                    reposts,
                    logs,
                    pool,
                    batch_comments,
                    activity_heatmap,
                })
                .await;
        });
    }

    pub(in crate::tui::app) fn refresh_detail_activity(&self) {
        let Some(ref target) = self.detail_target else {
            return;
        };
        let tid = target.id.clone();
        let act_range = ["30d", "90d", "1y", "all"][self.detail_activity_range_idx.min(3)].to_string();
        let act_cat = ["all", "posts", "stories", "reposts", "changes"][self.detail_activity_cat_idx.min(4)].to_string();
        let tz_offset = chrono::Local::now().offset().local_minus_utc() / 60;
        let api = self.api.clone();
        let tx = self.bg_tx.clone();
        tokio::spawn(async move {
            if let Ok(heatmap) = api
                .get_target_activity_heatmap(&tid, &act_range, &act_cat, tz_offset)
                .await
            {
                let _ = tx
                    .send(BgResult::ActivityHeatmapLoaded {
                        target_id: tid,
                        heatmap,
                    })
                    .await;
            }
        });
    }

    pub(in crate::tui::app) fn open_account_card(&mut self, target: Target, force_refresh: bool) {
        let profile_url = format!("https://www.instagram.com/{}/", target.username);
        let qr_lines = crate::output::qr::encode(&profile_url)
            .map(|m| crate::output::qr::render_tui_lines(&m, self.palette.unicode))
            .unwrap_or_default();
        let tid = target.id.clone();
        self.modal = Some(Modal::AccountCard(AccountCardState {
            target,
            loading: true,
            error: None,
            qr_lines,
        }));
        let api = self.api.clone();
        let tx = self.bg_tx.clone();
        tokio::spawn(async move {
            let res = api
                .get_target_about(&tid, force_refresh)
                .await
                .map_err(|e| e.to_string());
            let _ = tx
                .send(BgResult::AccountAboutLoaded {
                    target_id: tid,
                    about: res,
                })
                .await;
        });
    }

    pub(in crate::tui::app) fn open_notification_interactive(&mut self, n: NotificationRecord) {
        if let Some(item) = self
            .notifications
            .notifications
            .iter_mut()
            .find(|x| x.id == n.id)
        {
            if !item.is_read {
                item.is_read = true;
                self.notifications.unread_count = self.notifications.unread_count.saturating_sub(1);
            }
        }
        let lookup = if !n.target_id.trim().is_empty() {
            n.target_id.clone()
        } else {
            n.username.clone()
        };
        let cached_target = self
            .targets
            .iter()
            .find(|t| t.id == n.target_id || t.username.eq_ignore_ascii_case(&n.username))
            .cloned();
        let (api, tx, lang) = (self.api.clone(), self.bg_tx.clone(), self.lang);
        tokio::spawn(async move {
            let _ = api.mark_notification_read(n.id).await;
            let resolved = match api.resolve_target(&lookup).await {
                Ok(t) => Some(t),
                Err(_) => cached_target,
            };
            let Some(target) = resolved else {
                let _ = tx
                    .send(BgResult::Toast(
                        ToastKind::Warn,
                        format!(
                            "@{} {}",
                            n.username,
                            crate::i18n::loc(
                                lang,
                                "profili tapılmadı",
                                "profile not found",
                                "профиль не найден",
                                "profili bulunamadı"
                            )
                        ),
                    ))
                    .await;
                let _ = tx.send(BgResult::NeedRefresh(Workspace::Alerts)).await;
                return;
            };
            let media = api.list_target_media(&target.id, None).await.unwrap_or_default();
            let avatars = api.get_target_avatars(&target.id).await.unwrap_or_default();
            let reposts = api.list_reposts(&target.id).await.unwrap_or_default();
            let _ = tx
                .send(BgResult::AlertMediaResolved {
                    notification: n,
                    target,
                    media,
                    avatars,
                    reposts,
                })
                .await;
            let _ = tx.send(BgResult::NeedRefresh(Workspace::Alerts)).await;
        });
    }
}

pub(in crate::tui::app) fn clamp_index(idx: &mut usize, len: usize) {
    if *idx >= len {
        *idx = len.saturating_sub(1);
    }
}

pub(in crate::tui::app) fn nav_list(sel: &mut usize, len: usize, code: KeyCode) -> bool {
    match code {
        KeyCode::Down | KeyCode::Char('j') => {
            if len > 0 {
                *sel = (*sel + 1).min(len - 1);
            }
            true
        }
        KeyCode::Up | KeyCode::Char('k') => {
            *sel = sel.saturating_sub(1);
            true
        }
        KeyCode::Char('g') | KeyCode::Home => {
            *sel = 0;
            true
        }
        KeyCode::Char('G') | KeyCode::End => {
            *sel = len.saturating_sub(1);
            true
        }
        _ => false,
    }
}
