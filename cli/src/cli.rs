use clap::{Args, Parser, Subcommand, ValueEnum};
use clap_complete::Shell;
use std::path::PathBuf;

use crate::theme::ColorPref;

#[derive(Debug, Clone, Copy, ValueEnum)]
pub enum ColorArg {
    Auto,
    Always,
    Never,
}

impl From<ColorArg> for ColorPref {
    fn from(value: ColorArg) -> Self {
        match value {
            ColorArg::Auto => ColorPref::Auto,
            ColorArg::Always => ColorPref::Always,
            ColorArg::Never => ColorPref::Never,
        }
    }
}

#[derive(Debug, Parser)]
#[command(
    name = "instalogger",
    version,
    about = "InstaLogger — Native Terminal Studio & CLI",
    propagate_version = true
)]
pub struct Cli {
    /// Background service URL (default: http://127.0.0.1:3000)
    #[arg(long, global = true)]
    pub host: Option<String>,

    /// Output strict JSON for scripting
    #[arg(long, global = true)]
    pub json: bool,

    /// Minimal output
    #[arg(short, long, global = true)]
    pub quiet: bool,

    /// Disable terminal colors
    #[arg(long, global = true)]
    pub no_color: bool,

    /// Color output mode
    #[arg(long, value_enum, default_value = "auto", global = true)]
    pub color: ColorArg,

    /// Force pure ASCII symbols (no Unicode box drawing)
    #[arg(long, global = true)]
    pub ascii: bool,

    /// Interface language (az, en, ru, tr)
    #[arg(long, global = true)]
    pub lang: Option<String>,

    /// Never prompt interactively (exit code 3 if PIN required)
    #[arg(long, global = true)]
    pub non_interactive: bool,

    #[command(subcommand)]
    pub command: Option<Command>,
}

#[derive(Debug, Subcommand)]
pub enum Command {
    /// Launch interactive TUI studio
    Tui,
    /// Start background service
    Start {
        #[arg(long)]
        foreground: bool,
    },
    /// Stop background service gracefully
    Stop,
    /// Restart background service
    Restart,
    /// Show service health, vault, PIN lock, and queue overview
    Status,
    /// Check environment, tools, archive vault, and service connectivity
    Doctor,
    /// Check GitHub updates or pull & rebuild workspace
    Update {
        /// Only check for updates without pulling or rebuilding
        #[arg(long)]
        check: bool,
    },
    /// Build native release binaries into ~/.instalogger/bin
    Build {
        #[arg(long)]
        backend: bool,
        #[arg(long)]
        cli: bool,
        #[arg(long)]
        web: bool,
    },
    /// Symlink `instalogger` into PATH ($PREFIX/bin or ~/.local/bin)
    Install,
    /// Print shell completion script
    Completions { shell: Shell },
    /// Stream real-time WebSocket events
    Events {
        #[arg(long)]
        filter: Option<String>,
    },

    /// Dashboard PIN lock & session token management
    Auth {
        #[command(subcommand)]
        action: AuthCmd,
    },
    /// Instagram account session cookie management
    Session {
        #[command(subcommand)]
        action: SessionCmd,
    },
    /// Manage monitored Instagram profiles
    #[command(aliases = ["t", "profiles"])]
    Targets {
        #[command(subcommand)]
        action: TargetsCmd,
    },
    /// Show Account Card (QR code, bio, metrics, join date, and country)
    Card {
        target: String,
        /// Force refresh live account metadata from Instagram
        #[arg(long)]
        refresh: bool,
    },
    /// Inspect and control media download queue
    #[command(alias = "dl")]
    Downloads {
        #[command(subcommand)]
        action: DownloadsCmd,
    },
    /// Notifications inbox and rule trees
    #[command(alias = "alerts")]
    Notifications {
        #[command(subcommand)]
        action: NotificationsCmd,
    },
    /// Followers, following, and change audits
    #[command(alias = "fl")]
    Followers {
        #[command(subcommand)]
        action: FollowersCmd,
    },
    /// Post comments, exports, and batch archiving
    #[command(alias = "cm")]
    Comments {
        #[command(subcommand)]
        action: CommentsCmd,
    },
    /// Commenter watch-list trackers
    #[command(alias = "tr")]
    Trackers {
        #[command(subcommand)]
        action: TrackersCmd,
    },
    /// Profile reposts and smart cache
    #[command(alias = "rp")]
    Reposts {
        #[command(subcommand)]
        action: RepostsCmd,
    },
    /// Cloud API Gateway multi-key pool and routing
    #[command(alias = "gw")]
    Gateway {
        #[command(subcommand)]
        action: GatewayCmd,
    },
    /// Network Shield (App-Scoped Tor, Bridges & Encrypted Proxy Pool)
    #[command(aliases = ["shield", "proxy"])]
    Net {
        #[command(subcommand)]
        action: NetCmd,
    },
    /// Storage usage, ZIP archive export, cleanup, and engine health
    #[command(alias = "st")]
    Storage {
        #[command(subcommand)]
        action: StorageCmd,
    },
    /// Export and restore backups (JSON / CSV)
    Backup {
        #[command(subcommand)]
        action: BackupCmd,
    },
    /// Daemon settings and local CLI preferences
    Settings {
        #[command(subcommand)]
        action: SettingsCmd,
    },
    /// Inspect, follow, configure, export, or clear diagnostic logs
    #[command(alias = "dev-logs")]
    Logs {
        #[command(subcommand)]
        action: LogsCmd,
    },

    #[command(hide = true)]
    Add {
        username: String,
        #[arg(long)]
        turbo: bool,
    },
    #[command(hide = true)]
    Remove {
        target: String,
        #[arg(short, long)]
        yes: bool,
    },
    #[command(hide = true)]
    Check {
        target: Option<String>,
        #[arg(long)]
        all: bool,
    },
    #[command(hide = true)]
    Sync {
        target: String,
        #[arg(long)]
        watch: bool,
    },
    #[command(hide = true)]
    Providers {
        #[arg(long)]
        reset: bool,
    },
}

#[derive(Debug, Subcommand)]
pub enum AuthCmd {
    /// Show PIN lock and vault status
    Status,
    /// Unlock dashboard interactively and cache session token (0600)
    Unlock,
    /// Lock dashboard and revoke cached session token
    Lock,
    /// Set up or change dashboard PIN
    Setup {
        #[arg(long)]
        timeout: Option<i64>,
        #[arg(long)]
        lock_now: bool,
    },
    /// Disable PIN lock (requires current PIN)
    Disable,
    /// Update auto-lock timeout in minutes (1..1440)
    Timeout { minutes: i64 },
}

#[derive(Debug, Subcommand)]
pub enum SessionCmd {
    /// Show Instagram session connection status
    Status,
    /// Link or update Instagram session cookie (interactive hidden prompt by default)
    Set {
        #[arg(long)]
        from_file: Option<PathBuf>,
        #[arg(long)]
        stdin: bool,
    },
    /// Export saved session cookie (masked unless --raw or --out)
    Export {
        #[arg(short, long)]
        out: Option<PathBuf>,
        #[arg(long)]
        raw: bool,
    },
    /// Clear / unlink saved Instagram session cookie
    Clear {
        #[arg(short, long)]
        yes: bool,
    },
}

#[derive(Debug, Subcommand)]
pub enum TargetsCmd {
    /// List monitored profiles
    #[command(alias = "list")]
    Ls {
        #[arg(long)]
        status: Option<String>,
        #[arg(long)]
        turbo: bool,
        #[arg(long)]
        search: Option<String>,
    },
    /// Add a new profile to monitor
    Add {
        username: String,
        #[arg(long)]
        turbo: bool,
    },
    /// Inspect detailed profile card, policies, and recent timeline
    Show { target: String },
    /// Show Account Card with scannable QR code, bio, metrics, join date, and country
    Card {
        target: String,
        #[arg(long)]
        refresh: bool,
    },
    /// Remove a monitored profile
    #[command(alias = "remove")]
    Rm {
        target: String,
        #[arg(short, long)]
        yes: bool,
    },
    /// Trigger immediate profile check
    Check {
        target: Option<String>,
        #[arg(long)]
        all: bool,
    },
    /// Trigger full media archive sync
    Sync {
        target: String,
        /// Follow live download progress bars until active queue finishes
        #[arg(long)]
        watch: bool,
    },
    /// Pause monitoring for a profile
    Pause { target: String },
    /// Resume monitoring for a profile
    Resume { target: String },
    /// Enable or disable Turbo mode for a profile
    Turbo { target: String, state: OnOff },
    /// Set check interval in seconds (30..86400)
    Interval { target: String, seconds: i64 },
    /// Configure per-profile session & Cloud API routing policies
    Policy {
        target: String,
        #[arg(long)]
        session: Option<String>,
        #[arg(long)]
        api: Option<String>,
    },
    /// View or configure per-profile follower pooling
    Pool {
        target: String,
        #[arg(long)]
        mode: Option<String>,
        #[arg(long)]
        threshold: Option<i64>,
        #[arg(long)]
        percent: Option<f64>,
        #[arg(long)]
        digest: Option<i64>,
        #[arg(long)]
        cooldown: Option<i64>,
    },
    /// Flush/reset follower pool state for a profile
    PoolFlush { target: String },
    /// Show follower growth history and sparkline chart
    History {
        target: String,
        #[arg(long, default_value = "30d")]
        range: String,
    },
    /// Show 7x24 weekly activity heatmap and daily calendar
    Activity {
        target: String,
        #[arg(long, default_value = "90d")]
        range: String,
        #[arg(long, default_value = "all")]
        category: String,
        /// Show daily contribution calendar instead of 7x24 matrix
        #[arg(long)]
        calendar: bool,
        /// Override timezone offset in minutes from UTC
        #[arg(long)]
        tz_offset: Option<i32>,
    },
    /// Show chronological change timeline for a profile
    Logs {
        target: String,
        #[arg(long, default_value_t = 30)]
        limit: usize,
    },
    /// List or delete archived avatars
    Avatars {
        target: String,
        #[arg(long)]
        rm: Option<String>,
    },
    /// List archived media, inspect carousel assets, or delete a media item
    Media {
        target: String,
        #[arg(long = "type")]
        media_type: Option<String>,
        #[arg(long)]
        assets: Option<String>,
        #[arg(long)]
        rm: Option<String>,
    },
    /// Preview an archived media item in terminal and/or open in native viewer
    Open {
        target: String,
        media_id: String,
        /// Show terminal preview only without launching external viewer
        #[arg(long)]
        no_native: bool,
    },
}

#[derive(Debug, Clone, Copy, ValueEnum)]
pub enum OnOff {
    On,
    Off,
}

impl OnOff {
    pub fn as_bool(self) -> bool {
        matches!(self, Self::On)
    }
}

#[derive(Debug, Subcommand)]
pub enum DownloadsCmd {
    /// List downloads with formatted progress bars and summary
    #[command(alias = "list")]
    Ls {
        #[arg(long, default_value = "all")]
        status: String,
    },
    /// Watch live download progress bars in real time
    Watch,
    /// Pause a single download or --all
    Pause {
        id: Option<String>,
        #[arg(long)]
        all: bool,
    },
    /// Resume a single download or --all
    Resume {
        id: Option<String>,
        #[arg(long)]
        all: bool,
    },
    /// Cancel a download item
    Cancel { id: String },
    /// Retry a failed download item
    Retry { id: String },
    /// Clear completed items from the queue
    Clear,
}

#[derive(Debug, Subcommand)]
pub enum NotificationsCmd {
    /// List notifications
    #[command(alias = "list")]
    Ls {
        #[arg(long)]
        unread: bool,
        #[arg(long = "type")]
        event_type: Option<String>,
        #[arg(long, default_value_t = 40)]
        limit: usize,
    },
    /// Mark one notification or --all as read
    Read {
        id: Option<i64>,
        #[arg(long)]
        all: bool,
    },
    /// Delete a single notification
    Rm { id: i64 },
    /// Clear all notifications
    Clear {
        #[arg(short, long)]
        yes: bool,
    },
    /// Manage global and per-profile notification rules & quiet hours
    Rules {
        #[command(subcommand)]
        action: RulesCmd,
    },
}

#[derive(Debug, Subcommand)]
pub enum RulesCmd {
    /// List global and per-profile notification rules
    #[command(alias = "list")]
    Ls,
    /// Create or update notification rule for `global` or a profile
    Set(RuleSetArgs),
}

#[derive(Debug, Args)]
pub struct RuleSetArgs {
    /// "global" or profile @username / ID
    pub scope: String,
    #[arg(long)]
    pub enabled: Option<bool>,
    #[arg(long)]
    pub privacy: Option<bool>,
    #[arg(long)]
    pub bio: Option<bool>,
    #[arg(long)]
    pub avatar: Option<bool>,
    #[arg(long)]
    pub posts: Option<bool>,
    #[arg(long)]
    pub vanished: Option<bool>,
    #[arg(long)]
    pub stories: Option<bool>,
    #[arg(long)]
    pub followers: Option<bool>,
    #[arg(long)]
    pub following: Option<bool>,
    #[arg(long)]
    pub quiet_start: Option<String>,
    #[arg(long)]
    pub quiet_end: Option<String>,
    #[arg(long)]
    pub clear_quiet: bool,
}

#[derive(Debug, Subcommand)]
pub enum FollowersCmd {
    /// List followers, following, or gained/lost audits
    #[command(alias = "list")]
    Ls {
        target: String,
        #[arg(long, default_value = "followers")]
        kind: String,
        #[arg(long)]
        search: Option<String>,
        #[arg(long, default_value_t = 50)]
        limit: usize,
    },
    /// Sync follower & following snapshots now
    Sync { target: String },
}

#[derive(Debug, Subcommand)]
pub enum CommentsCmd {
    /// List archived comments for a profile or specific post shortcode
    #[command(alias = "list")]
    Ls {
        target: String,
        /// Optional post shortcode (omit to list all archived comments for the profile)
        shortcode: Option<String>,
        #[arg(long, default_value_t = 50)]
        limit: usize,
        /// Filter comments by author or text substring
        #[arg(long)]
        search: Option<String>,
        /// Show only comments marked as deleted
        #[arg(long)]
        deleted_only: bool,
    },
    /// Sync comments for a post shortcode
    Sync {
        target: String,
        shortcode: String,
        #[arg(long)]
        limit: Option<usize>,
    },
    /// Export archived comments (json, csv, txt, md)
    Export {
        target: String,
        shortcode: String,
        #[arg(long, default_value = "json")]
        format: String,
        #[arg(short, long)]
        out: Option<PathBuf>,
    },
    /// Batch archive comments across a profile's posts
    ArchiveAll {
        target: String,
        #[arg(long)]
        max_posts: Option<usize>,
        #[arg(long)]
        limit_per_post: Option<usize>,
        #[arg(long)]
        watch: bool,
    },
    /// Show batch comment archive progress
    ArchiveStatus { target: String },
    /// Cancel running batch comment archive
    ArchiveCancel { target: String },
}

#[derive(Debug, Subcommand)]
pub enum TrackersCmd {
    /// List tracked commenters
    #[command(alias = "list")]
    Ls,
    /// Add a commenter tracker
    Add {
        username: String,
        #[arg(long)]
        target: Option<String>,
        #[arg(long)]
        note: Option<String>,
    },
    /// Enable or disable a tracker
    Toggle { id: i64, state: OnOff },
    /// Remove a tracker
    Rm { id: i64 },
}

#[derive(Debug, Subcommand)]
pub enum RepostsCmd {
    /// List indexed reposts for a profile
    #[command(alias = "list")]
    Ls { target: String },
    /// Sync profile reposts now
    Sync { target: String },
    /// Resolve/cache a repost item on demand
    Open { target: String, repost_id: String },
    /// View or clear smart repost cache
    Cache {
        #[arg(long)]
        clear: bool,
    },
}

#[derive(Debug, Subcommand)]
pub enum GatewayCmd {
    /// Show Cloud API Gateway overview, quota, features, and key pool
    Status,
    /// Set routing mode (off, fallback, priority)
    Mode { mode: String },
    /// Set default plan (free, pro, ultra, mega)
    Plan { plan: String },
    /// Set custom HTTPS gateway endpoint (or "clear" to remove)
    Endpoint { url: String },
    /// Toggle feature scopes (stories, comments, profiles, posts, audience)
    Features {
        #[arg(long)]
        stories: Option<bool>,
        #[arg(long)]
        comments: Option<bool>,
        #[arg(long)]
        profiles: Option<bool>,
        #[arg(long)]
        posts: Option<bool>,
        #[arg(long)]
        audience: Option<bool>,
    },
    /// List supported Cloud API providers, signup URLs, and capability coverage
    Providers,
    /// Sync live remaining balances via 0-credit account endpoints
    SyncQuotas {
        #[arg(long)]
        key: Option<String>,
    },
    /// Manage multi-key API pool (up to 20 keys)
    Keys {
        #[command(subcommand)]
        action: GatewayKeysCmd,
    },
    /// Test Cloud API Gateway connectivity (0-credit check by default; --live probes profile)
    Test {
        #[arg(long)]
        probe: Option<String>,
        #[arg(long)]
        key: Option<String>,
        /// Force a live profile probe instead of 0-credit account check
        #[arg(long)]
        live: bool,
    },
}

#[derive(Debug, Subcommand)]
pub enum GatewayKeysCmd {
    /// List API keys in pool (masked)
    #[command(alias = "list")]
    Ls,
    /// Add a new API key (masked prompt, --from-file, or --stdin)
    Add {
        #[arg(long)]
        label: Option<String>,
        /// Provider adapter (apish, extracto, hasdata, apify, scraperapi, custom; auto-detected if omitted)
        #[arg(long)]
        provider: Option<String>,
        /// Custom HTTPS base URL (optional)
        #[arg(long)]
        base_url: Option<String>,
        #[arg(long)]
        plan: Option<String>,
        /// Custom monthly credit/call limit (1..10000000, overrides plan default)
        #[arg(long)]
        limit: Option<i64>,
        /// Optional daily request cap (0 = unlimited, 1..1000000)
        #[arg(long)]
        daily_limit: Option<i64>,
        /// Routing priority 0..100 (0 = auto)
        #[arg(long)]
        priority: Option<i32>,
        /// Comma-separated capability whitelist (e.g. stories,comments,profiles)
        #[arg(long, value_delimiter = ',')]
        scopes: Option<Vec<String>>,
        /// Auto-renewal schedule (monthly, every_n_days, weekly, daily, manual)
        #[arg(long)]
        reset_period: Option<String>,
        /// Custom renewal interval in days when reset_period=every_n_days (1..365)
        #[arg(long)]
        reset_days: Option<u32>,
        /// Billing day of month when reset_period=monthly (1..28)
        #[arg(long)]
        billing_day: Option<u32>,
        /// Auto-reactivate and reset quota on renewal period
        #[arg(long)]
        auto_reactivate: Option<bool>,
        /// Automatically move key to waiting/archive queue when exhausted
        #[arg(long)]
        auto_archive: Option<bool>,
        /// Automatically restore archived key on renewal period
        #[arg(long)]
        auto_unarchive_on_reset: Option<bool>,
        /// Auto-restore archived key when active pool is exhausted (Standby Hot-Swap)
        #[arg(long)]
        standby_hotswap: Option<bool>,
        /// Park this key directly in the waiting/archive queue
        #[arg(long)]
        start_archived: bool,
        #[arg(long)]
        from_file: Option<PathBuf>,
        #[arg(long)]
        stdin: bool,
    },
    /// Remove an API key by ID
    Rm { key_id: String },
    /// Pause or resume an API key slot
    Pause { key_id: String },
    /// Move an API key to the waiting/archive queue
    Archive { key_id: String },
    /// Restore an archived API key back to the active pool
    Unarchive { key_id: String },
    /// Reset monthly/daily usage & cooldown for one key or --all
    Reset {
        key_id: Option<String>,
        #[arg(long)]
        all: bool,
    },
    /// Update plan, provider, limits, scopes, renewal schedule, or archive automation for a key slot
    Plan {
        key_id: String,
        plan: String,
        /// Optional custom monthly credit/call limit (1..10000000)
        #[arg(long)]
        limit: Option<i64>,
        /// Optional daily request cap (0 = unlimited, 1..1000000)
        #[arg(long)]
        daily_limit: Option<i64>,
        /// Optional updated provider adapter (apish, extracto, hasdata, apify, scraperapi, custom)
        #[arg(long)]
        provider: Option<String>,
        /// Optional custom HTTPS base URL (empty clears)
        #[arg(long)]
        base_url: Option<String>,
        /// Optional updated display label
        #[arg(long)]
        label: Option<String>,
        /// Optional updated routing priority (0..100)
        #[arg(long)]
        priority: Option<i32>,
        /// Comma-separated per-key capability whitelist (e.g. stories,comments)
        #[arg(long, value_delimiter = ',')]
        scopes: Option<Vec<String>>,
        /// Clear per-key capability filter (allow all provider capabilities)
        #[arg(long)]
        clear_scopes: bool,
        /// Auto-renewal schedule (monthly, every_n_days, weekly, daily, manual)
        #[arg(long)]
        reset_period: Option<String>,
        /// Custom renewal interval in days (1..365)
        #[arg(long)]
        reset_days: Option<u32>,
        /// Monthly billing reset day (1..28)
        #[arg(long)]
        billing_day: Option<u32>,
        /// Auto-reactivate on renewal
        #[arg(long)]
        auto_reactivate: Option<bool>,
        /// Auto-archive when quota is exhausted
        #[arg(long)]
        auto_archive: Option<bool>,
        /// Auto-unarchive when renewal period arrives
        #[arg(long)]
        auto_unarchive_on_reset: Option<bool>,
        /// Auto-unarchive when active pool is exhausted (Standby Hot-Swap)
        #[arg(long)]
        standby_hotswap: Option<bool>,
        /// Schedule automatic unarchive N days from now (0 clears timer)
        #[arg(long)]
        unarchive_in_days: Option<u32>,
    },
    /// Set any custom monthly credit/call limit (1..10000000) for a key slot
    Limit { key_id: String, limit: i64 },
    /// Set optional daily request cap (0 = unlimited, 1..1000000) for a key slot
    DailyLimit { key_id: String, limit: i64 },
    /// Update routing priority (0..100, 0 = auto) for a specific key slot
    Priority { key_id: String, priority: i32 },
    /// Remove all API keys from the pool
    Clear {
        #[arg(short, long)]
        yes: bool,
    },
}

#[derive(Debug, Subcommand)]
pub enum NetCmd {
    /// Show Network Shield status, active exit IP, Tor health, and proxy pool
    Status,
    /// Switch shield mode (direct, tor, proxy, smart)
    Mode { mode: String },
    /// Rotate active IP (Tor NEWNYM or next healthy proxy)
    Rotate,
    /// Probe active route latency and exit IP
    Test,
    /// Enable or disable fail-closed Kill-Switch
    Killswitch { state: OnOff },
    /// Configure traffic routing scope and protection flags
    Scope {
        #[arg(long)]
        api: Option<bool>,
        #[arg(long)]
        media: Option<bool>,
        #[arg(long)]
        gateway: Option<bool>,
        #[arg(long)]
        sticky: Option<bool>,
        #[arg(long)]
        auto_rotate: Option<bool>,
    },
    /// Manage encrypted proxy pool (add, import, list, toggle, select, test, rm)
    Proxy {
        #[command(subcommand)]
        action: NetProxyCmd,
    },
    /// Manage isolated Tor daemon, external Orbot/Termux source, and bridges
    Tor {
        #[command(subcommand)]
        action: NetTorCmd,
    },
}

#[derive(Debug, Subcommand)]
pub enum NetProxyCmd {
    /// List configured proxy nodes
    #[command(alias = "list")]
    Ls,
    /// Add a proxy URI (socks5h://[user:pass@]host:port or host:port)
    Add { uri: String },
    /// Bulk import proxy URIs from a text file
    Import { file: PathBuf },
    /// Enable or disable a proxy node
    Toggle { id: String },
    /// Set active proxy node
    Select { id: String },
    /// Test connectivity and latency for a proxy node
    Test { id: String },
    /// Delete a proxy node from the pool
    #[command(alias = "remove")]
    Rm { id: String },
}

#[derive(Debug, Subcommand)]
pub enum NetTorCmd {
    /// Install Tor in Termux or show system setup instructions
    Setup,
    /// Start isolated Tor engine
    Start,
    /// Stop isolated Tor engine
    Stop,
    /// Select Tor engine source (embedded or external)
    Source {
        source: String,
        #[arg(long)]
        host: Option<String>,
        #[arg(long)]
        port: Option<u16>,
    },
    /// Configure Tor bridge mode (none, snowflake, obfs4)
    Bridges {
        mode: String,
        #[arg(long)]
        line: Vec<String>,
    },
}

#[derive(Debug, Subcommand)]
pub enum StorageCmd {
    /// Show disk proportion bar, vault status, and per-profile breakdown
    Status,
    /// Export a profile's complete archive as a ZIP file
    Export {
        target: String,
        #[arg(short, long)]
        out: Option<PathBuf>,
    },
    /// Run granular storage cleanup
    Cleanup {
        /// logs | orphans | comment_media_cache | target_media | target_posts | target_reels | target_stories | target_highlights | target_avatars | target_comments | target_reposts | target_followers
        scope: String,
        #[arg(long)]
        target: Option<String>,
        #[arg(short, long)]
        yes: bool,
    },
    /// Inspect or reset download engine health & cooldowns
    Engines {
        #[arg(long)]
        reset: bool,
    },
}

#[derive(Debug, Subcommand)]
pub enum BackupCmd {
    /// Export backup (JSON full, JSON targets, or CSV)
    Export {
        #[arg(long, default_value = "json")]
        format: String,
        #[arg(long, default_value = "full")]
        scope: String,
        #[arg(long)]
        include_secrets: bool,
        #[arg(short, long)]
        out: Option<PathBuf>,
    },
    /// Restore backup from JSON or CSV file
    Import {
        file: PathBuf,
        #[arg(long, default_value = "merge")]
        conflict: String,
        #[arg(long)]
        no_targets: bool,
        #[arg(long)]
        no_settings: bool,
        #[arg(long)]
        no_rules: bool,
        #[arg(long)]
        include_secrets: bool,
    },
}

#[derive(Debug, Subcommand)]
pub enum SettingsCmd {
    /// Show categorized daemon & CLI settings
    Show,
    /// Update a daemon setting (omit value for masked token entry)
    Set { key: String, value: Option<String> },
    /// Configure local CLI preferences (host, lang, theme, ascii, export-dir)
    Cli {
        #[arg(long)]
        host: Option<String>,
        #[arg(long)]
        lang: Option<String>,
        #[arg(long)]
        theme: Option<String>,
        #[arg(long)]
        ascii: Option<bool>,
        #[arg(long)]
        export_dir: Option<String>,
    },
}

#[derive(Debug, Subcommand)]
pub enum LogsCmd {
    /// Show filtered diagnostic logs
    Show {
        #[arg(long)]
        level: Option<String>,
        #[arg(long)]
        tag: Option<String>,
        #[arg(long)]
        search: Option<String>,
        #[arg(long, default_value_t = 60)]
        limit: usize,
    },
    /// Follow live diagnostic logs in real time
    Follow {
        #[arg(long)]
        level: Option<String>,
        #[arg(long)]
        tag: Option<String>,
    },
    /// Configure log ring buffer size & minimum capture level
    Config {
        #[arg(long)]
        max_entries: Option<usize>,
        #[arg(long)]
        min_level: Option<String>,
    },
    /// Export filtered diagnostic logs (txt or jsonl)
    Export {
        #[arg(long, default_value = "txt")]
        format: String,
        #[arg(long)]
        level: Option<String>,
        #[arg(long)]
        tag: Option<String>,
        #[arg(long)]
        search: Option<String>,
        #[arg(short, long)]
        out: Option<PathBuf>,
    },
    /// Clear all logs
    Clear {
        #[arg(short, long)]
        yes: bool,
    },
}
