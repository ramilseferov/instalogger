import {
  Target,
  TargetAboutResponse,
  ChangeLog,
  ArchivedMedia,
  SystemSettings,
  TargetPoolConfig,
  DevLogEntry,
  DevLogsConfig,
  DevLogsResponse,
  DownloadsResponse,
  RelationshipsResponse,
  FollowerHistoryPoint,
  MediaAsset,
  PostComment,
  PostCommentsSyncResponse,
  CommentTracker,
  CommentArchiveJobStatus,
  BatchCommentArchiveRequest,
  ProviderHealth,
  NotificationRecord,
  NotificationRule,
  StorageOverview,
  StorageCleanupScope,
  AuthStatus,
  UpdateCheckResult,
  BackupImportOptions,
  BackupImportResponse,
  RepostRecord,
  RepostOpenResult,
  RepostCacheStats,
  ActivityHeatmapRange,
  ActivityHeatmapCategory,
  ActivityHeatmapResponse,
  RelayGatewayConfig,
  RelayGatewayTestResult,
  RelayGatewayQuotaSyncResponse,
  RelayGatewayUpdatePayload,
  NetworkShieldConfig,
  NetworkShieldStatus,
  NetworkRouteProbe,
  NetworkProxyNode,
} from '../types';

const BASE_URL = '/api';

async function parseJsonOrThrow(res: Response) {
  let data: any = null;
  try {
    data = await res.json();
  } catch {
    data = null;
  }
  if (res.status === 401 && data?.message === 'Dashboard locked') {
    window.dispatchEvent(new Event('instalogger:locked'));
  }
  if (!res.ok || (data && data.status === 'error')) {
    const msg = data?.message || `HTTP ${res.status} ${res.statusText}`;
    throw new Error(msg);
  }
  return data;
}

export const api = {
  async getTargets(): Promise<Target[]> {
    const res = await fetch(`${BASE_URL}/targets`);
    const data = await parseJsonOrThrow(res);
    return data.targets || [];
  },

  async getTarget(idOrUsername: string): Promise<Target> {
    const res = await fetch(`${BASE_URL}/targets/${encodeURIComponent(idOrUsername)}`);
    const data = await parseJsonOrThrow(res);
    return data.target;
  },

  async getTargetAbout(idOrUsername: string, refresh = false): Promise<TargetAboutResponse> {
    const query = refresh ? '?refresh=1' : '';
    const res = await fetch(`${BASE_URL}/targets/${encodeURIComponent(idOrUsername)}/about${query}`);
    const data = await parseJsonOrThrow(res);
    return {
      target_id: data.target_id || idOrUsername,
      username: data.username || '',
      joined_date: data.joined_date ?? null,
      country: data.country ?? null,
      is_verified: Boolean(data.is_verified),
      requires_session: Boolean(data.requires_session),
      checked_at: Number(data.checked_at || 0),
      cached: Boolean(data.cached),
    };
  },

  async addTarget(username: string, turbo: boolean = false): Promise<{ target: Target; warning?: string | null }> {
    const res = await fetch(`${BASE_URL}/targets`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ username, turbo }),
    });
    const data = await parseJsonOrThrow(res);
    return { target: data.target, warning: data.warning ?? null };
  },

  async deleteTarget(id: string): Promise<void> {
    const res = await fetch(`${BASE_URL}/targets/${encodeURIComponent(id)}`, { method: 'DELETE' });
    await parseJsonOrThrow(res);
  },

  async toggleTurbo(id: string, turbo: boolean): Promise<void> {
    const res = await fetch(`${BASE_URL}/targets/${encodeURIComponent(id)}/turbo`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ turbo }),
    });
    await parseJsonOrThrow(res);
  },

  async checkNow(id: string): Promise<{ target?: Target }> {
    const res = await fetch(`${BASE_URL}/targets/${encodeURIComponent(id)}/check-now`, { method: 'POST' });
    return await parseJsonOrThrow(res);
  },

  async syncTargetMedia(id: string): Promise<void> {
    const res = await fetch(`${BASE_URL}/targets/${encodeURIComponent(id)}/sync-media`, { method: 'POST' });
    await parseJsonOrThrow(res);
  },

  async getDownloads(): Promise<DownloadsResponse> {
    const res = await fetch(`${BASE_URL}/downloads`);
    const data = await parseJsonOrThrow(res);
    return {
      items: data.items || [],
      summary: data.summary || {
        active: 0,
        queued: 0,
        paused: 0,
        completed: 0,
        failed: 0,
        total_speed_bps: 0,
        paused_all: false,
        workers: 4,
      },
      archiving_targets: data.archiving_targets || [],
    };
  },

  async pauseDownload(id: string): Promise<void> {
    const res = await fetch(`${BASE_URL}/downloads/${encodeURIComponent(id)}/pause`, { method: 'POST' });
    await parseJsonOrThrow(res);
  },

  async resumeDownload(id: string): Promise<void> {
    const res = await fetch(`${BASE_URL}/downloads/${encodeURIComponent(id)}/resume`, { method: 'POST' });
    await parseJsonOrThrow(res);
  },

  async cancelDownload(id: string): Promise<void> {
    const res = await fetch(`${BASE_URL}/downloads/${encodeURIComponent(id)}/cancel`, { method: 'POST' });
    await parseJsonOrThrow(res);
  },

  async retryDownload(id: string): Promise<void> {
    const res = await fetch(`${BASE_URL}/downloads/${encodeURIComponent(id)}/retry`, { method: 'POST' });
    await parseJsonOrThrow(res);
  },

  async pauseAllDownloads(): Promise<void> {
    const res = await fetch(`${BASE_URL}/downloads/pause-all`, { method: 'POST' });
    await parseJsonOrThrow(res);
  },

  async resumeAllDownloads(): Promise<void> {
    const res = await fetch(`${BASE_URL}/downloads/resume-all`, { method: 'POST' });
    await parseJsonOrThrow(res);
  },

  async clearCompletedDownloads(): Promise<void> {
    const res = await fetch(`${BASE_URL}/downloads/clear-completed`, { method: 'POST' });
    await parseJsonOrThrow(res);
  },

  async getTargetPool(id: string): Promise<TargetPoolConfig> {
    const res = await fetch(`${BASE_URL}/targets/${encodeURIComponent(id)}/pool`);
    const data = await parseJsonOrThrow(res);
    return data.pool;
  },

  async updateTargetPool(id: string, payload: Partial<TargetPoolConfig>): Promise<TargetPoolConfig> {
    const res = await fetch(`${BASE_URL}/targets/${encodeURIComponent(id)}/pool`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload),
    });
    const data = await parseJsonOrThrow(res);
    return data.pool;
  },

  async flushTargetPool(id: string): Promise<TargetPoolConfig> {
    const res = await fetch(`${BASE_URL}/targets/${encodeURIComponent(id)}/pool/flush`, { method: 'POST' });
    const data = await parseJsonOrThrow(res);
    return data.pool;
  },

  async getLogs(id: string): Promise<ChangeLog[]> {
    const res = await fetch(`${BASE_URL}/targets/${encodeURIComponent(id)}/logs`);
    const data = await parseJsonOrThrow(res);
    return data.logs || [];
  },

  async getAvatars(id: string): Promise<string[]> {
    const res = await fetch(`${BASE_URL}/targets/${encodeURIComponent(id)}/avatars`);
    const data = await parseJsonOrThrow(res);
    return data.avatars || [];
  },

  async getMedia(id: string, type?: string): Promise<ArchivedMedia[]> {
    const query = type && type !== 'all' ? `?type=${encodeURIComponent(type)}` : '';
    const res = await fetch(`${BASE_URL}/targets/${encodeURIComponent(id)}/media${query}`);
    const data = await parseJsonOrThrow(res);
    return data.items || [];
  },

  async getRelationships(id: string): Promise<RelationshipsResponse> {
    const res = await fetch(`${BASE_URL}/targets/${encodeURIComponent(id)}/relationships`);
    const data = await parseJsonOrThrow(res);
    return {
      followers: data.followers || [],
      following: data.following || [],
      audits: data.audits || [],
    };
  },

  async syncRelationships(id: string): Promise<RelationshipsResponse> {
    const res = await fetch(`${BASE_URL}/targets/${encodeURIComponent(id)}/sync-relationships`, {
      method: 'POST',
    });
    const data = await parseJsonOrThrow(res);
    return {
      followers: data.followers || [],
      following: data.following || [],
      audits: data.audits || [],
    };
  },

  async exportSessionCookie(): Promise<string> {
    const res = await fetch(`${BASE_URL}/settings/session-export`);
    const data = await parseJsonOrThrow(res);
    return data.cookie || '';
  },

  async getSettings(): Promise<SystemSettings> {
    const res = await fetch(`${BASE_URL}/settings`);
    const data = await parseJsonOrThrow(res);
    return data.settings;
  },

  async updateSettings(
    payload: Partial<SystemSettings> & { session_cookie?: string; clear_session_cookie?: boolean }
  ): Promise<void> {
    const res = await fetch(`${BASE_URL}/settings`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload),
    });
    await parseJsonOrThrow(res);
  },

  async getGatewayStatus(): Promise<RelayGatewayConfig> {
    const res = await fetch(`${BASE_URL}/gateway`);
    const data = await parseJsonOrThrow(res);
    return data.gateway;
  },

  async updateGatewayConfig(payload: RelayGatewayUpdatePayload): Promise<RelayGatewayConfig> {
    const res = await fetch(`${BASE_URL}/gateway`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload),
    });
    const data = await parseJsonOrThrow(res);
    return data.gateway;
  },

  async testGateway(
    probeUsername?: string,
    keyId?: string,
    liveProbe?: boolean
  ): Promise<{ result: RelayGatewayTestResult; gateway: RelayGatewayConfig }> {
    const payload: Record<string, string | boolean> = {};
    if (probeUsername) payload.probe_username = probeUsername;
    if (keyId) payload.key_id = keyId;
    if (liveProbe) payload.live_probe = true;
    const res = await fetch(`${BASE_URL}/gateway/test`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload),
    });
    const data = await parseJsonOrThrow(res);
    return { result: data.result, gateway: data.gateway };
  },

  async syncGatewayQuotas(keyId?: string): Promise<RelayGatewayQuotaSyncResponse> {
    const payload: Record<string, string> = {};
    if (keyId) payload.key_id = keyId;
    const res = await fetch(`${BASE_URL}/gateway/sync-quotas`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload),
    });
    const data = await parseJsonOrThrow(res);
    return {
      status: data.status || 'ok',
      synced: Number(data.synced || 0),
      results: Array.isArray(data.results) ? data.results : [],
      gateway: data.gateway,
    };
  },

  async getDevLogs(): Promise<DevLogEntry[]> {
    const res = await fetch(`${BASE_URL}/dev-logs`);
    const data = await parseJsonOrThrow(res);
    return data.logs || [];
  },

  async getDevLogsFull(params?: {
    level?: string;
    tag?: string;
    search?: string;
    limit?: number;
    category?: string;
    problems?: boolean;
  }): Promise<DevLogsResponse> {
    const qs = new URLSearchParams();
    if (params?.level && params.level !== 'ALL') qs.set('level', params.level);
    if (params?.tag) qs.set('tag', params.tag);
    if (params?.search) qs.set('q', params.search);
    if (params?.limit) qs.set('limit', String(params.limit));
    if (params?.category && params.category !== 'all') qs.set('category', params.category);
    if (params?.problems) qs.set('problems', 'true');
    const q = qs.toString();
    const res = await fetch(`${BASE_URL}/dev-logs${q ? `?${q}` : ''}`);
    const data = await parseJsonOrThrow(res);
    return {
      logs: data.logs || [],
      total: Number(data.count ?? data.total ?? (data.logs?.length || 0)),
      tags: Array.isArray(data.tags) ? data.tags : [],
      config: {
        max_entries: Number(data.config?.max_entries ?? 5000),
        min_level: String(data.config?.min_level ?? 'D'),
      },
    };
  },

  async updateDevLogsConfig(cfg: Partial<DevLogsConfig>): Promise<DevLogsConfig> {
    const res = await fetch(`${BASE_URL}/dev-logs/config`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(cfg),
    });
    const data = await parseJsonOrThrow(res);
    return {
      max_entries: Number(data.config?.max_entries ?? cfg.max_entries ?? 5000),
      min_level: String(data.config?.min_level ?? cfg.min_level ?? 'D'),
    };
  },

  getDevLogsExportUrl(params: {
    format: 'txt' | 'jsonl';
    level?: string;
    tag?: string;
    search?: string;
    category?: string;
    problems?: boolean;
  }): string {
    const qs = new URLSearchParams({ format: params.format });
    if (params.level && params.level !== 'ALL') qs.set('level', params.level);
    if (params.tag) qs.set('tag', params.tag);
    if (params.search) qs.set('q', params.search);
    if (params.category && params.category !== 'all') qs.set('category', params.category);
    if (params.problems) qs.set('problems', 'true');
    return `${BASE_URL}/dev-logs/export?${qs.toString()}`;
  },

  async clearDevLogs(): Promise<void> {
    const res = await fetch(`${BASE_URL}/dev-logs`, { method: 'DELETE' });
    await parseJsonOrThrow(res);
  },

  async setTargetStatus(id: string, status: 'active' | 'paused'): Promise<void> {
    const res = await fetch(`${BASE_URL}/targets/${encodeURIComponent(id)}/status`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ status }),
    });
    await parseJsonOrThrow(res);
  },

  async setTargetInterval(id: string, check_interval_seconds: number): Promise<void> {
    const res = await fetch(`${BASE_URL}/targets/${encodeURIComponent(id)}/interval`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ check_interval_seconds }),
    });
    await parseJsonOrThrow(res);
  },

  async setTargetPolicies(
    id: string,
    payload: {
      session_policy?: 'auto' | 'use_session' | 'no_session';
      api_gateway_policy?: 'global' | 'fallback' | 'priority' | 'off';
    }
  ): Promise<void> {
    const res = await fetch(`${BASE_URL}/targets/${encodeURIComponent(id)}/policies`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload),
    });
    await parseJsonOrThrow(res);
  },

  async getTargetHistory(id: string, range: '24h' | '7d' | '30d' | 'all' = '30d'): Promise<FollowerHistoryPoint[]> {
    const res = await fetch(`${BASE_URL}/targets/${encodeURIComponent(id)}/history?range=${range}`);
    const data = await parseJsonOrThrow(res);
    return data.history || [];
  },

  async getTargetActivityHeatmap(
    id: string,
    params?: {
      range?: ActivityHeatmapRange;
      category?: ActivityHeatmapCategory;
      tzOffset?: number;
    }
  ): Promise<ActivityHeatmapResponse> {
    const qs = new URLSearchParams();
    qs.set('range', params?.range || '90d');
    qs.set('category', params?.category || 'all');
    const tz =
      typeof params?.tzOffset === 'number'
        ? params.tzOffset
        : -new Date().getTimezoneOffset();
    qs.set('tz_offset', String(tz));
    const res = await fetch(
      `${BASE_URL}/targets/${encodeURIComponent(id)}/activity-heatmap?${qs.toString()}`
    );
    const data = await parseJsonOrThrow(res);
    return data.heatmap;
  },

  async getMediaAssets(targetId: string, mediaId: string): Promise<MediaAsset[]> {
    const res = await fetch(
      `${BASE_URL}/targets/${encodeURIComponent(targetId)}/media/${encodeURIComponent(mediaId)}/assets`
    );
    const data = await parseJsonOrThrow(res);
    return data.assets || [];
  },

  async deleteMediaItem(targetId: string, mediaId: string): Promise<number> {
    const res = await fetch(
      `${BASE_URL}/targets/${encodeURIComponent(targetId)}/media/${encodeURIComponent(mediaId)}`,
      { method: 'DELETE' }
    );
    const data = await parseJsonOrThrow(res);
    return Number(data.freed_bytes || 0);
  },

  async deleteTargetAvatar(targetId: string, filename: string): Promise<void> {
    const res = await fetch(
      `${BASE_URL}/targets/${encodeURIComponent(targetId)}/avatars/${encodeURIComponent(filename)}`,
      { method: 'DELETE' }
    );
    await parseJsonOrThrow(res);
  },

  async getPostComments(targetId: string, shortcode: string): Promise<PostComment[]> {
    const res = await fetch(
      `${BASE_URL}/targets/${encodeURIComponent(targetId)}/posts/${encodeURIComponent(shortcode)}/comments`
    );
    const data = await parseJsonOrThrow(res);
    return data.comments || [];
  },

  async syncPostComments(targetId: string, shortcode: string, limit?: number): Promise<PostComment[]> {
    const result = await this.syncPostCommentsDetailed(targetId, shortcode, limit);
    return result.comments;
  },

  async syncPostCommentsDetailed(
    targetId: string,
    shortcode: string,
    limit?: number
  ): Promise<PostCommentsSyncResponse> {
    const qs = limit !== undefined && limit >= 0 ? `?limit=${encodeURIComponent(String(limit))}` : '';
    const res = await fetch(
      `${BASE_URL}/targets/${encodeURIComponent(targetId)}/posts/${encodeURIComponent(shortcode)}/comments/sync${qs}`,
      { method: 'POST' }
    );
    const data = await parseJsonOrThrow(res);
    return {
      comments: data.comments || [],
      count: Number(data.count ?? (data.comments?.length || 0)),
      fetched: Number(data.fetched ?? data.count ?? 0),
      deleted_detected: Number(data.deleted_count ?? data.deleted_detected ?? 0),
      source: data.source ?? null,
      diagnostics: Array.isArray(data.diagnostics) ? data.diagnostics : [],
      error_message: data.error_message ?? null,
    };
  },

  async getTargetComments(targetId: string): Promise<PostComment[]> {
    const res = await fetch(`${BASE_URL}/targets/${encodeURIComponent(targetId)}/comments`);
    const data = await parseJsonOrThrow(res);
    return data.comments || [];
  },

  async startBatchCommentArchive(
    targetId: string,
    payload?: BatchCommentArchiveRequest
  ): Promise<CommentArchiveJobStatus> {
    const res = await fetch(
      `${BASE_URL}/targets/${encodeURIComponent(targetId)}/comments/archive-all`,
      {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(payload || {}),
      }
    );
    const data = await parseJsonOrThrow(res);
    return data.job;
  },

  async getCommentArchiveStatus(targetId: string): Promise<CommentArchiveJobStatus> {
    const res = await fetch(
      `${BASE_URL}/targets/${encodeURIComponent(targetId)}/comments/archive-status`
    );
    const data = await parseJsonOrThrow(res);
    return data.job;
  },

  async cancelCommentArchive(targetId: string): Promise<boolean> {
    const res = await fetch(
      `${BASE_URL}/targets/${encodeURIComponent(targetId)}/comments/archive-cancel`,
      { method: 'POST' }
    );
    const data = await parseJsonOrThrow(res);
    return Boolean(data.cancelled);
  },

  async getCommentTrackers(): Promise<CommentTracker[]> {
    const res = await fetch(`${BASE_URL}/comment-trackers`);
    const data = await parseJsonOrThrow(res);
    return data.trackers || [];
  },

  async addCommentTracker(payload: {
    target_id?: string | null;
    tracked_username: string;
    note?: string;
  }): Promise<CommentTracker> {
    const res = await fetch(`${BASE_URL}/comment-trackers`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload),
    });
    const data = await parseJsonOrThrow(res);
    return data.tracker;
  },

  async toggleCommentTracker(id: number, enabled: boolean): Promise<void> {
    const res = await fetch(`${BASE_URL}/comment-trackers/${id}/toggle`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ enabled }),
    });
    await parseJsonOrThrow(res);
  },

  async deleteCommentTracker(id: number): Promise<void> {
    const res = await fetch(`${BASE_URL}/comment-trackers/${id}`, { method: 'DELETE' });
    await parseJsonOrThrow(res);
  },

  getPostCommentsExportUrl(
    targetId: string,
    shortcode: string,
    format: 'json' | 'csv' | 'txt' | 'md'
  ): string {
    return `${BASE_URL}/targets/${encodeURIComponent(targetId)}/posts/${encodeURIComponent(
      shortcode
    )}/comments/export?format=${encodeURIComponent(format)}`;
  },

  getCommentMediaUrl(dedupKey: string): string {
    return `${BASE_URL}/comment-media/${encodeURIComponent(dedupKey)}`;
  },

  async getNotifications(): Promise<{ notifications: NotificationRecord[]; unread_count: number }> {
    const res = await fetch(`${BASE_URL}/notifications`);
    const data = await parseJsonOrThrow(res);
    return { notifications: data.notifications || [], unread_count: data.unread_count || 0 };
  },

  async markAllNotificationsRead(): Promise<void> {
    const res = await fetch(`${BASE_URL}/notifications/read-all`, { method: 'POST' });
    await parseJsonOrThrow(res);
  },

  async markNotificationRead(id: number): Promise<void> {
    const res = await fetch(`${BASE_URL}/notifications/${id}/read`, { method: 'POST' });
    await parseJsonOrThrow(res);
  },

  async deleteNotification(id: number): Promise<void> {
    const res = await fetch(`${BASE_URL}/notifications/${id}`, { method: 'DELETE' });
    await parseJsonOrThrow(res);
  },

  async clearNotifications(): Promise<void> {
    const res = await fetch(`${BASE_URL}/notifications`, { method: 'DELETE' });
    await parseJsonOrThrow(res);
  },

  async getNotificationRules(): Promise<NotificationRule[]> {
    const res = await fetch(`${BASE_URL}/notification-rules`);
    const data = await parseJsonOrThrow(res);
    return data.rules || [];
  },

  async upsertNotificationRule(rule: NotificationRule): Promise<void> {
    const res = await fetch(`${BASE_URL}/notification-rules`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(rule),
    });
    await parseJsonOrThrow(res);
  },

  async getStorageOverview(): Promise<StorageOverview> {
    const res = await fetch(`${BASE_URL}/storage`);
    return await parseJsonOrThrow(res);
  },

  async cleanupStorage(scope: StorageCleanupScope, target_id?: string): Promise<void> {
    const res = await fetch(`${BASE_URL}/storage/cleanup`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ scope, target_id }),
    });
    await parseJsonOrThrow(res);
  },

  async getProviderHealth(): Promise<ProviderHealth[]> {
    const res = await fetch(`${BASE_URL}/providers/health`);
    const data = await parseJsonOrThrow(res);
    return data.providers || [];
  },

  async resetProviderHealth(): Promise<void> {
    const res = await fetch(`${BASE_URL}/providers/health/reset`, { method: 'POST' });
    await parseJsonOrThrow(res);
  },

  async getAuthStatus(): Promise<AuthStatus> {
    const res = await fetch(`${BASE_URL}/auth/status`, { credentials: 'same-origin' });
    const data = await parseJsonOrThrow(res);
    return {
      enabled: Boolean(data.enabled),
      locked: Boolean(data.locked),
      timeout_minutes: data.timeout_minutes || 15,
      vault_isolated: Boolean(data.vault_isolated),
    };
  },

  async setupPin(
    pin: string,
    current_pin?: string,
    timeout_minutes?: number,
    lock_immediately: boolean = false
  ): Promise<{ enabled: boolean; locked: boolean; timeout_minutes: number; token?: string }> {
    const res = await fetch(`${BASE_URL}/auth/setup`, {
      method: 'POST',
      credentials: 'same-origin',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ pin, current_pin, timeout_minutes, lock_immediately }),
    });
    const data = await parseJsonOrThrow(res);
    return {
      enabled: Boolean(data.enabled),
      locked: Boolean(data.locked),
      timeout_minutes: data.timeout_minutes || timeout_minutes || 15,
      token: data.token,
    };
  },

  async disablePin(current_pin: string): Promise<{ enabled: boolean }> {
    const res = await fetch(`${BASE_URL}/auth/disable`, {
      method: 'POST',
      credentials: 'same-origin',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ current_pin }),
    });
    const data = await parseJsonOrThrow(res);
    return { enabled: Boolean(data.enabled) };
  },

  async updateLockTimeout(timeout_minutes: number): Promise<{ timeout_minutes: number }> {
    const res = await fetch(`${BASE_URL}/auth/timeout`, {
      method: 'POST',
      credentials: 'same-origin',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ timeout_minutes }),
    });
    const data = await parseJsonOrThrow(res);
    return { timeout_minutes: data.timeout_minutes || timeout_minutes };
  },

  async unlockPin(pin: string): Promise<string> {
    const res = await fetch(`${BASE_URL}/auth/unlock`, {
      method: 'POST',
      credentials: 'same-origin',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ pin }),
    });
    const data = await parseJsonOrThrow(res);
    const token = data.token || '';
    return token;
  },

  async lockDashboard(): Promise<void> {
    await fetch(`${BASE_URL}/auth/lock`, { method: 'POST', credentials: 'same-origin' }).catch(() => {});
  },

  async checkSystemUpdate(force = false): Promise<UpdateCheckResult> {
    const res = await fetch(`${BASE_URL}/system/update-check${force ? '?force=true' : ''}`);
    return await parseJsonOrThrow(res);
  },

  async exportBackup(params: {
    format: 'json' | 'csv';
    scope: 'full' | 'targets';
    include_secrets?: boolean;
    theme_mode?: string;
    language?: string;
  }): Promise<{ blob: Blob; filename: string }> {
    const qs = new URLSearchParams({
      format: params.format,
      scope: params.scope,
      include_secrets: params.include_secrets ? 'true' : 'false',
    });
    if (params.theme_mode) qs.set('theme_mode', params.theme_mode);
    if (params.language) qs.set('language', params.language);
    const res = await fetch(`${BASE_URL}/backup/export?${qs.toString()}`);
    if (!res.ok) {
      let msg = `Export failed (${res.status})`;
      try {
        const j = await res.json();
        if (j?.error) msg = j.error;
      } catch {
        // ignore
      }
      throw new Error(msg);
    }
    const cd = res.headers.get('content-disposition') || '';
    const match = /filename="([^"]+)"/.exec(cd);
    const ext = params.format === 'csv' ? 'csv' : 'json';
    const prefix = params.scope === 'targets' ? 'instalogger-targets' : 'instalogger-backup';
    const filename = match?.[1] || `${prefix}.${ext}`;
    const blob = await res.blob();
    return { blob, filename };
  },

  async importBackup(payload: {
    format: 'json' | 'csv';
    content: string;
    options: BackupImportOptions;
  }): Promise<BackupImportResponse> {
    const res = await fetch(`${BASE_URL}/backup/import`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload),
    });
    return await parseJsonOrThrow(res);
  },

  async getTargetReposts(targetId: string): Promise<RepostRecord[]> {
    const res = await fetch(`${BASE_URL}/targets/${encodeURIComponent(targetId)}/reposts`);
    const data = await parseJsonOrThrow(res);
    return data.reposts || [];
  },

  async syncTargetReposts(targetId: string): Promise<{ synced_count: number }> {
    const res = await fetch(`${BASE_URL}/targets/${encodeURIComponent(targetId)}/reposts/sync`, {
      method: 'POST',
    });
    const data = await parseJsonOrThrow(res);
    return { synced_count: data.synced_count ?? 0 };
  },

  async openRepost(targetId: string, repostId: string): Promise<RepostOpenResult> {
    const res = await fetch(
      `${BASE_URL}/targets/${encodeURIComponent(targetId)}/reposts/${encodeURIComponent(repostId)}/open`,
      { method: 'POST' }
    );
    return await parseJsonOrThrow(res);
  },

  async getRepostCacheStats(): Promise<RepostCacheStats> {
    const res = await fetch(`${BASE_URL}/reposts/cache`);
    const data = await parseJsonOrThrow(res);
    return {
      total_bytes: data.total_bytes ?? 0,
      max_bytes: data.max_bytes ?? 250 * 1024 * 1024,
      max_mb: data.max_mb ?? 250,
      item_count: data.item_count ?? 0,
      retention_days: data.retention_days ?? 30,
    };
  },

  async clearRepostCache(): Promise<{ freed_bytes: number; total_bytes: number; item_count: number }> {
    const res = await fetch(`${BASE_URL}/reposts/cache/clear`, { method: 'POST' });
    const data = await parseJsonOrThrow(res);
    return {
      freed_bytes: data.freed_bytes ?? 0,
      total_bytes: data.total_bytes ?? 0,
      item_count: data.item_count ?? 0,
    };
  },

  async getNetworkStatus(): Promise<NetworkShieldStatus> {
    const res = await fetch(`${BASE_URL}/network/status`);
    return await parseJsonOrThrow(res);
  },

  async updateNetworkConfig(config: NetworkShieldConfig): Promise<NetworkShieldStatus> {
    const res = await fetch(`${BASE_URL}/network/config`, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(config),
    });
    const data = await parseJsonOrThrow(res);
    return data.status;
  },

  async rotateNetworkIp(): Promise<{ ok: boolean; probe: NetworkRouteProbe; status: NetworkShieldStatus }> {
    const res = await fetch(`${BASE_URL}/network/rotate`, { method: 'POST' });
    const data = await parseJsonOrThrow(res);
    return { ok: Boolean(data.ok), probe: data.probe, status: data.status };
  },

  async testNetworkRoute(): Promise<{ ok: boolean; probe: NetworkRouteProbe; status: NetworkShieldStatus }> {
    const res = await fetch(`${BASE_URL}/network/test`, { method: 'POST' });
    const data = await parseJsonOrThrow(res);
    return { ok: Boolean(data.ok), probe: data.probe, status: data.status };
  },

  async addNetworkProxies(input: string): Promise<{
    ok: boolean;
    added: NetworkProxyNode[];
    added_count: number;
    errors: string[];
    status: NetworkShieldStatus;
  }> {
    const res = await fetch(`${BASE_URL}/network/proxies`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ input }),
    });
    const data = await parseJsonOrThrow(res);
    return {
      ok: Boolean(data.ok),
      added: data.added || [],
      added_count: Number(data.added_count || 0),
      errors: Array.isArray(data.errors) ? data.errors : [],
      status: data.status,
    };
  },

  async toggleNetworkProxy(id: string): Promise<{ enabled: boolean; status: NetworkShieldStatus }> {
    const res = await fetch(`${BASE_URL}/network/proxies/${encodeURIComponent(id)}/toggle`, {
      method: 'POST',
    });
    const data = await parseJsonOrThrow(res);
    return { enabled: Boolean(data.enabled), status: data.status };
  },

  async selectNetworkProxy(id: string): Promise<NetworkShieldStatus> {
    const res = await fetch(`${BASE_URL}/network/proxies/${encodeURIComponent(id)}/select`, {
      method: 'POST',
    });
    const data = await parseJsonOrThrow(res);
    return data.status;
  },

  async testNetworkProxy(
    id: string
  ): Promise<{ ok: boolean; probe: NetworkRouteProbe; status: NetworkShieldStatus }> {
    const res = await fetch(`${BASE_URL}/network/proxies/${encodeURIComponent(id)}/test`, {
      method: 'POST',
    });
    const data = await parseJsonOrThrow(res);
    return { ok: Boolean(data.ok), probe: data.probe, status: data.status };
  },

  async deleteNetworkProxy(id: string): Promise<NetworkShieldStatus> {
    const res = await fetch(`${BASE_URL}/network/proxies/${encodeURIComponent(id)}`, {
      method: 'DELETE',
    });
    const data = await parseJsonOrThrow(res);
    return data.status;
  },

  async startNetworkTor(): Promise<NetworkShieldStatus> {
    const res = await fetch(`${BASE_URL}/network/tor/start`, { method: 'POST' });
    const data = await parseJsonOrThrow(res);
    return data.status;
  },

  async stopNetworkTor(): Promise<NetworkShieldStatus> {
    const res = await fetch(`${BASE_URL}/network/tor/stop`, { method: 'POST' });
    const data = await parseJsonOrThrow(res);
    return data.status;
  },
};
