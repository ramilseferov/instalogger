mod bg;
mod keys;
mod modals;
mod profile_keys;

use serde_json::json;
use std::collections::HashSet;
use std::time::{Duration, Instant};
use tokio::sync::mpsc;

use crate::api::dto::*;
use crate::api::ApiClient;
use crate::config::{CliConfig, Lang};
use crate::i18n::{tr, Key};
use crate::theme::{Palette, TerminalCaps};
use crate::tui::media_viewer::{self, MediaSlide, MediaViewerKind, MediaViewerState};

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

    pub fn title(self, lang: Lang) -> &'static str {
        match self {
            Self::Overview => tr(lang, Key::TabOverview),
            Self::Media => tr(lang, Key::TabMedia),
            Self::Avatars => tr(lang, Key::TabAvatars),
            Self::Followers => tr(lang, Key::TabFollowers),
            Self::Comments => tr(lang, Key::TabComments),
            Self::Reposts => tr(lang, Key::TabReposts),
            Self::Timeline => tr(lang, Key::TabTimeline),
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
    MediaViewer(MediaViewerState),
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
    pub logs_network_only: bool,
    pub logs_problems_only: bool,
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
    pub detail_chart_mode: usize, // 0=Both, 1=Followers, 2=Following
    pub detail_history: Vec<FollowerHistoryPoint>,
    pub detail_media: Vec<ArchivedMedia>,
    pub detail_media_sel: usize,
    pub detail_media_filter: usize, // 0=All, 1=Posts, 2=Reels, 3=Stories, 4=Highlights, 5=Vanished
    pub detail_media_search: String,
    pub detail_avatars: Vec<String>,
    pub detail_avatars_sel: usize,
    pub detail_rels: RelationshipsResponse,
    pub detail_rels_kind: usize, // 0=followers, 1=following, 2=audits
    pub detail_rels_sel: usize,
    pub detail_rels_search: String,
    pub detail_comments_shortcode: String,
    pub detail_comments_post_filter: Option<String>,
    pub detail_comments_filter: usize, // 0=All, 1=Deleted, 2=Replies, 3=Tracked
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
        }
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
                })
                .await;
        });
    }

    pub fn filtered_detail_media(&self) -> Vec<&ArchivedMedia> {
        let q = self.detail_media_search.trim().to_ascii_lowercase();
        self.detail_media
            .iter()
            .filter(|m| {
                let mt = m.media_type.to_ascii_lowercase();
                let kind_ok = match self.detail_media_filter {
                    1 => mt.contains("post") || mt == "image" || mt == "carousel",
                    2 => mt.contains("reel") || mt.contains("video"),
                    3 => mt.contains("story"),
                    4 => mt.contains("highlight"),
                    5 => m.is_vanished,
                    _ => true,
                };
                let q_ok = q.is_empty()
                    || m.id.to_ascii_lowercase().contains(&q)
                    || m.media_type.to_ascii_lowercase().contains(&q)
                    || m.caption
                        .as_deref()
                        .unwrap_or("")
                        .to_ascii_lowercase()
                        .contains(&q)
                    || m.highlight_title
                        .as_deref()
                        .unwrap_or("")
                        .to_ascii_lowercase()
                        .contains(&q);
                kind_ok && q_ok
            })
            .collect()
    }

    pub fn filtered_detail_comments(&self) -> Vec<&PostComment> {
        let q = self.detail_comments_search.trim().to_ascii_lowercase();
        let tracked_set: HashSet<String> = self
            .trackers
            .iter()
            .filter(|t| t.enabled)
            .map(|t| t.tracked_username.trim().trim_start_matches('@').to_ascii_lowercase())
            .collect();
        self.detail_comments
            .iter()
            .filter(|c| {
                if let Some(ref sc) = self.detail_comments_post_filter {
                    if !c.post_id.eq_ignore_ascii_case(sc) {
                        return false;
                    }
                }
                let f_ok = match self.detail_comments_filter {
                    1 => c.is_deleted,
                    2 => c.parent_comment_id.is_some(),
                    3 => tracked_set.contains(&c.author_username.trim().trim_start_matches('@').to_ascii_lowercase()),
                    _ => true,
                };
                if !f_ok {
                    return false;
                }
                if !q.is_empty() {
                    let hit = c.author_username.to_ascii_lowercase().contains(&q)
                        || c.author_full_name.to_ascii_lowercase().contains(&q)
                        || c.text.to_ascii_lowercase().contains(&q)
                        || c.post_id.to_ascii_lowercase().contains(&q);
                    if !hit {
                        return false;
                    }
                }
                true
            })
            .collect()
    }

    pub fn filtered_detail_followers(&self) -> Vec<&RelationshipUser> {
        let q = self.detail_rels_search.trim().to_ascii_lowercase();
        self.detail_rels
            .followers
            .iter()
            .filter(|u| {
                q.is_empty()
                    || u.username.to_ascii_lowercase().contains(&q)
                    || u.full_name.to_ascii_lowercase().contains(&q)
            })
            .collect()
    }

    pub fn filtered_detail_following(&self) -> Vec<&RelationshipUser> {
        let q = self.detail_rels_search.trim().to_ascii_lowercase();
        self.detail_rels
            .following
            .iter()
            .filter(|u| {
                q.is_empty()
                    || u.username.to_ascii_lowercase().contains(&q)
                    || u.full_name.to_ascii_lowercase().contains(&q)
            })
            .collect()
    }

    pub fn filtered_detail_audits(&self) -> Vec<&FollowerAudit> {
        let q = self.detail_rels_search.trim().to_ascii_lowercase();
        self.detail_rels
            .audits
            .iter()
            .filter(|a| {
                q.is_empty()
                    || a.username.to_ascii_lowercase().contains(&q)
                    || a.full_name.to_ascii_lowercase().contains(&q)
                    || a.event_type.to_ascii_lowercase().contains(&q)
            })
            .collect()
    }

    pub(super) fn open_media_viewer_for_media(&mut self, target: &Target, m: &ArchivedMedia) {
        let slide = MediaSlide {
            label: m.id.clone(),
            media_type: m.media_type.clone(),
            relative_path: m.relative_file_path.clone(),
            file_size_bytes: m.file_size_bytes.max(0) as u64,
            cdn_url: m.cdn_url.clone(),
        };
        let is_post_like = matches!(
            m.media_type.to_ascii_lowercase().as_str(),
            "post" | "reel" | "carousel" | "image" | "video"
        );
        let state = MediaViewerState {
            kind: MediaViewerKind::Media,
            target_id: target.id.clone(),
            target_username: target.username.clone(),
            item_id: m.id.clone(),
            shortcode: if is_post_like { Some(m.id.clone()) } else { None },
            title: format!("Media ({})", m.media_type),
            media_type: m.media_type.clone(),
            caption: m.caption.clone().unwrap_or_default(),
            status: m.download_status.clone(),
            is_vanished: m.is_vanished,
            posted_at: m.posted_at.clone(),
            slides: vec![slide],
            slide_idx: 0,
            preview_lines: Vec::new(),
            preview_loading: true,
            preview_error: None,
            image_dims: None,
            resolved_local_path: None,
            cached_bytes: None,
        };
        self.spawn_load_slide_preview(&state, true);
        self.modal = Some(Modal::MediaViewer(state));
    }

    pub(super) fn open_media_viewer_for_avatar(&mut self, target: &Target, avatar_rel: &str) {
        let fname = avatar_rel.rsplit('/').next().unwrap_or(avatar_rel).to_string();
        let slide = MediaSlide {
            label: fname.clone(),
            media_type: "avatar".to_string(),
            relative_path: avatar_rel.to_string(),
            file_size_bytes: 0,
            cdn_url: String::new(),
        };
        let state = MediaViewerState {
            kind: MediaViewerKind::Avatar,
            target_id: target.id.clone(),
            target_username: target.username.clone(),
            item_id: fname.clone(),
            shortcode: None,
            title: format!("Avatar · {}", fname),
            media_type: "avatar".to_string(),
            caption: String::new(),
            status: "archived".to_string(),
            is_vanished: false,
            posted_at: String::new(),
            slides: vec![slide],
            slide_idx: 0,
            preview_lines: Vec::new(),
            preview_loading: true,
            preview_error: None,
            image_dims: None,
            resolved_local_path: None,
            cached_bytes: None,
        };
        self.spawn_load_slide_preview(&state, false);
        self.modal = Some(Modal::MediaViewer(state));
    }

    pub(super) fn spawn_load_slide_preview(&self, state: &MediaViewerState, fetch_carousel_assets: bool) {
        let api = self.api.clone();
        let tx = self.bg_tx.clone();
        let target_id = state.target_id.clone();
        let item_id = state.item_id.clone();
        let slide_idx = state.slide_idx;
        let current_slide = state.current_slide().cloned();
        let kind = state.kind;

        tokio::spawn(async move {
            let mut extra_slides: Option<Vec<MediaSlide>> = None;
            let mut active_slide = current_slide;

            if fetch_carousel_assets && kind == MediaViewerKind::Media {
                if let Ok(assets) = api.list_media_assets(&target_id, &item_id).await {
                    if assets.len() > 1 {
                        let mapped: Vec<MediaSlide> = assets
                            .into_iter()
                            .map(|a| MediaSlide {
                                label: format!("Slide {}", a.position + 1),
                                media_type: a.media_type,
                                relative_path: a.relative_file_path,
                                file_size_bytes: a.file_size_bytes.max(0) as u64,
                                cdn_url: a.cdn_url,
                            })
                            .collect();
                        if let Some(s) = mapped.get(slide_idx).cloned() {
                            active_slide = Some(s);
                        }
                        extra_slides = Some(mapped);
                    }
                }
            }

            let Some(slide) = active_slide else {
                let _ = tx
                    .send(BgResult::MediaPreviewReady {
                        item_id,
                        slide_idx,
                        slides: extra_slides,
                        bytes: None,
                        local_path: None,
                        error: Some("No media file associated with this item".into()),
                    })
                    .await;
                return;
            };

            let local_path = media_viewer::find_local_archive_file(&slide.relative_path);
            let is_vid = media_viewer::is_video_hint(&slide.media_type, &slide.relative_path);
            if is_vid {
                let _ = tx
                    .send(BgResult::MediaPreviewReady {
                        item_id,
                        slide_idx,
                        slides: extra_slides,
                        bytes: None,
                        local_path,
                        error: None,
                    })
                    .await;
                return;
            }

            let bytes = if let Some(ref lp) = local_path {
                std::fs::read(lp).ok()
            } else if !slide.relative_path.is_empty() {
                api.download_archive_bytes(&slide.relative_path).await.ok()
            } else {
                None
            };

            let error = if bytes.is_none() {
                Some("Image not downloaded yet (press [o] or sync media)".into())
            } else {
                None
            };
            let _ = tx
                .send(BgResult::MediaPreviewReady {
                    item_id,
                    slide_idx,
                    slides: extra_slides,
                    bytes,
                    local_path,
                    error,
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

    pub fn is_network_log(entry: &DevLogEntry) -> bool {
        let tag_l = entry.tag.to_ascii_lowercase();
        if matches!(
            tag_l.as_str(),
            "networkshield"
                | "tor"
                | "proxy"
                | "nettransport"
                | "relaygateway"
                | "relaygatewaypy"
                | "socks"
                | "network"
        ) {
            return true;
        }
        let msg_l = entry.message.to_ascii_lowercase();
        msg_l.contains("tor ")
            || msg_l.contains("socks5")
            || msg_l.contains("proxy")
            || msg_l.contains("kill-switch")
            || msg_l.contains("snowflake")
            || msg_l.contains("obfs4")
            || msg_l.contains("newnym")
            || msg_l.contains("shield")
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

}

pub(super) fn format_comments_local_export(comments: &[PostComment], fmt: &str) -> String {
    match fmt {
        "csv" => {
            let mut out = String::from("post_id,comment_id,parent_id,author,likes,deleted,created_at,text\n");
            for c in comments {
                let esc = c.text.replace('"', "\"\"").replace('\n', " ");
                out.push_str(&format!(
                    "{},{},{},{},{},{},{},\"{}\"\n",
                    c.post_id,
                    c.id,
                    c.parent_comment_id.as_deref().unwrap_or(""),
                    c.author_username,
                    c.like_count,
                    c.is_deleted,
                    c.created_at,
                    esc
                ));
            }
            out
        }
        "md" => {
            let mut out = format!("# Archived Comments ({})\n\n", comments.len());
            for c in comments {
                let del = if c.is_deleted { " `[DELETED]`" } else { "" };
                let reply = if c.parent_comment_id.is_some() { "  - ↳ " } else { "- " };
                out.push_str(&format!(
                    "{}**@{}**{} (`/p/{}` · {} likes · {}): {}\n",
                    reply,
                    c.author_username,
                    del,
                    c.post_id,
                    c.like_count,
                    c.created_at,
                    c.text.replace('\n', " ")
                ));
            }
            out
        }
        "txt" => {
            let mut out = format!("Archived Comments ({})\n\n", comments.len());
            for c in comments {
                let del = if c.is_deleted { " [DELETED]" } else { "" };
                let reply = if c.parent_comment_id.is_some() { "  -> " } else { "" };
                out.push_str(&format!(
                    "{}@{} (/p/{}){} [{} likes | {}]: {}\n",
                    reply,
                    c.author_username,
                    c.post_id,
                    del,
                    c.like_count,
                    c.created_at,
                    c.text.replace('\n', " ")
                ));
            }
            out
        }
        _ => serde_json::to_string_pretty(&json!({
            "count": comments.len(),
            "comments": comments
        }))
        .unwrap_or_else(|_| "{}".to_string()),
    }
}
