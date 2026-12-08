import React, { useCallback, useEffect, useMemo, useState } from 'react';
import {
  ArchivedMedia,
  CommentArchiveJobStatus,
  CommentTracker,
  PostComment,
} from '../../types';
import { api } from '../../api/client';
import { useI18n } from '../../i18n';
import { Card } from '../common/Card';
import { Button } from '../common/Button';
import {
  CommentArchiveLauncherModal,
  extractPostShortcode,
} from './CommentArchiveLauncherModal';
import {
  MessageSquare,
  Search,
  RefreshCw,
  Download,
  Copy,
  Check,
  Trash2,
  UserPlus,
  Bell,
  BellOff,
  BarChart3,
  Heart,
  BadgeCheck,
  ChevronDown,
  ChevronRight,
  Square,
  AlertCircle,
  CheckCircle2,
  CornerDownRight,
  Image as ImageIcon,
  X,
  FileDown,
} from 'lucide-react';

interface CommentsAnalyzerSectionProps {
  targetId: string;
  username: string;
  posts: ArchivedMedia[];
  comments: PostComment[];
  loading: boolean;
  onReloadComments: () => Promise<void> | void;
  onToast?: (kind: 'ok' | 'err', text: string) => void;
}

type SubTab = 'feed' | 'analytics' | 'trackers' | 'export';
type FeedFilter = 'all' | 'deleted' | 'media' | 'replies' | 'verified';
type SortMode = 'newest' | 'oldest' | 'likes' | 'replies';
type ExportFormat = 'json' | 'csv' | 'txt' | 'md';

function formatCommentTime(raw: string): string {
  if (!raw) return '—';
  const d = new Date(raw);
  if (Number.isNaN(d.getTime())) return raw;
  return d.toLocaleString(undefined, {
    month: 'short',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

function getCommentMediaSrc(c: PostComment): string | null {
  if (c.media_key) return api.getCommentMediaUrl(c.media_key);
  return c.media_url || c.media_preview_url || null;
}

function csvEscape(v: string): string {
  return `"${(v || '').replace(/"/g, '""').replace(/\r?\n/g, ' ')}"`;
}

export const CommentsAnalyzerSection: React.FC<CommentsAnalyzerSectionProps> = ({
  targetId,
  username,
  posts,
  comments,
  loading,
  onReloadComments,
  onToast,
}) => {
  const { language } = useI18n();
  const [subTab, setSubTab] = useState<SubTab>('feed');
  const [launcherOpen, setLauncherOpen] = useState(false);
  const [launching, setLaunching] = useState(false);
  const [archiveJob, setArchiveJob] = useState<CommentArchiveJobStatus | null>(null);
  const [syncingPost, setSyncingPost] = useState<string | null>(null);

  // Feed filters
  const [searchQuery, setSearchQuery] = useState('');
  const [feedFilter, setFeedFilter] = useState<FeedFilter>('all');
  const [sortMode, setSortMode] = useState<SortMode>('newest');
  const [selectedPostFilter, setSelectedPostFilter] = useState<string>('all');
  const [expandedParents, setExpandedParents] = useState<Record<string, boolean>>({});
  const [visibleLimit, setVisibleLimit] = useState<number>(60);
  const [copiedId, setCopiedId] = useState<string | null>(null);
  const [zoomedMedia, setZoomedMedia] = useState<{ src: string; caption: string } | null>(null);

  // Trackers
  const [trackers, setTrackers] = useState<CommentTracker[]>([]);
  const [loadingTrackers, setLoadingTrackers] = useState(false);
  const [newTrackerUser, setNewTrackerUser] = useState('');
  const [newTrackerNote, setNewTrackerNote] = useState('');
  const [trackerGlobal, setTrackerGlobal] = useState(false);
  const [savingTracker, setSavingTracker] = useState(false);

  // Export
  const [exportSelectedPosts, setExportSelectedPosts] = useState<Set<string>>(new Set());
  const [exportFormat, setExportFormat] = useState<ExportFormat>('json');
  const [exportIncludeDeleted, setExportIncludeDeleted] = useState(true);
  const [exportCopied, setExportCopied] = useState(false);

  const ui = useMemo(() => {
    if (language === 'az') {
      return {
        archiveBtn: 'Rəyləri Arxivlə',
        refreshBtn: 'Yenilə',
        tabs: {
          feed: 'Axın',
          analytics: 'Analitika',
          trackers: 'İzləyicilər',
          export: 'İxrac',
        },
        filters: {
          all: 'Hamısı',
          deleted: 'Silinmiş',
          media: 'GIF/Media',
          replies: 'Cavablar',
          verified: 'Təsdiqlənmiş',
        },
        sorts: {
          newest: 'Ən yeni',
          oldest: 'Ən köhnə',
          likes: 'Ən çox bəyənilən',
          replies: 'Ən çox cavab',
        },
        searchPlaceholder: 'Müəllif, mətn və ya shortcode axtar...',
        allPostsOpt: 'Bütün paylaşımlar',
        syncPost: 'Bu postu yenilə',
        noComments: 'Hələ arxivlənmiş rəy yoxdur. Yuxarıdakı düymə ilə toplamağa başlayın.',
        noMatches: 'Filtrə uyğun rəy tapılmadı.',
        deletedBadge: 'Silinib',
        repliesLabel: (n: number) => `${n} cavab`,
        showMore: (rem: number) => `Daha çox göstər (+${rem})`,
        trackAuthor: 'Müəllifi izlə',
        trackedToast: (u: string) => `@${u} rəy izləyicilərinə əlavə edildi`,
        jobRunning: 'Rəylər arxa planda arxivlənir',
        jobDone: 'Rəy arxivləmə tamamlandı',
        jobCancelled: 'Rəy arxivləmə dayandırıldı',
        cancelJob: 'Dayandır',
        postsProgress: (done: number, total: number) => `${done} / ${total} paylaşım`,
        collectedLabel: (n: number) => `${n.toLocaleString()} rəy toplandı`,
        failedLabel: (n: number) => `${n} xəta`,
        stats: {
          total: 'Ümumi rəy',
          authors: 'Unikal müəllif',
          deleted: 'Silinmiş',
          media: 'GIF / Stiker',
        },
        topAuthors: 'Ən aktiv müəlliflər',
        perPost: 'Paylaşım üzrə bölgü',
        addTrackerTitle: 'Rəy müəllifi izləmə',
        usernamePlaceholder: 'İstifadəçi adı (məs. user123)',
        notePlaceholder: 'Qeyd (istəyə bağlı)',
        scopeThis: 'Yalnız bu profil',
        scopeGlobal: 'Bütün profillər',
        addTrackerBtn: 'Əlavə et',
        noTrackers: 'Hələ izlənilən müəllif yoxdur.',
        exportPostsTitle: 'İxrac ediləcək paylaşımlar',
        selectAll: 'Hamısını seç',
        clearSel: 'Təmizlə',
        formatLabel: 'Format',
        includeDeleted: 'Silinmiş rəyləri daxil et',
        downloadFile: 'Faylı endir',
        copyClipboard: 'Kopyala',
        copied: 'Kopyalandı',
        exportCount: (n: number) => `${n.toLocaleString()} rəy ixrac ediləcək`,
      };
    }
    if (language === 'tr') {
      return {
        archiveBtn: 'Yorumları Arşivle',
        refreshBtn: 'Yenile',
        tabs: {
          feed: 'Akış',
          analytics: 'Analitik',
          trackers: 'Takipçiler',
          export: 'Dışa Aktar',
        },
        filters: {
          all: 'Tümü',
          deleted: 'Silinen',
          media: 'GIF/Medya',
          replies: 'Yanıtlar',
          verified: 'Onaylı',
        },
        sorts: {
          newest: 'En yeni',
          oldest: 'En eski',
          likes: 'En beğenilen',
          replies: 'En çok yanıt',
        },
        searchPlaceholder: 'Yazar, metin veya shortcode ara...',
        allPostsOpt: 'Tüm gönderiler',
        syncPost: 'Bu gönderiyi güncelle',
        noComments: 'Henüz arşivlenmiş yorum yok. Yukarıdan arşivlemeyi başlatın.',
        noMatches: 'Filtreye uygun yorum bulunamadı.',
        deletedBadge: 'Silindi',
        repliesLabel: (n: number) => `${n} yanıt`,
        showMore: (rem: number) => `Daha fazla göster (+${rem})`,
        trackAuthor: 'Yazarı takip et',
        trackedToast: (u: string) => `@${u} yorum takipçilerine eklendi`,
        jobRunning: 'Yorumlar arka planda arşivleniyor',
        jobDone: 'Yorum arşivleme tamamlandı',
        jobCancelled: 'Yorum arşivleme iptal edildi',
        cancelJob: 'Durdur',
        postsProgress: (done: number, total: number) => `${done} / ${total} gönderi`,
        collectedLabel: (n: number) => `${n.toLocaleString()} yorum toplandı`,
        failedLabel: (n: number) => `${n} hata`,
        stats: {
          total: 'Toplam yorum',
          authors: 'Benzersiz yazar',
          deleted: 'Silinen',
          media: 'GIF / Çıkartma',
        },
        topAuthors: 'En aktif yazarlar',
        perPost: 'Gönderi bazında dağılım',
        addTrackerTitle: 'Yorum yazarı takibi',
        usernamePlaceholder: 'Kullanıcı adı',
        notePlaceholder: 'Not (isteğe bağlı)',
        scopeThis: 'Sadece bu profil',
        scopeGlobal: 'Tüm profiller',
        addTrackerBtn: 'Ekle',
        noTrackers: 'Henüz takip edilen yazar yok.',
        exportPostsTitle: 'Dışa aktarılacak gönderiler',
        selectAll: 'Tümünü seç',
        clearSel: 'Temizle',
        formatLabel: 'Format',
        includeDeleted: 'Silinen yorumları dahil et',
        downloadFile: 'Dosyayı indir',
        copyClipboard: 'Kopyala',
        copied: 'Kopyalandı',
        exportCount: (n: number) => `${n.toLocaleString()} yorum dışa aktarılacak`,
      };
    }
    if (language === 'ru') {
      return {
        archiveBtn: 'Архивировать',
        refreshBtn: 'Обновить',
        tabs: {
          feed: 'Лента',
          analytics: 'Аналитика',
          trackers: 'Трекеры',
          export: 'Экспорт',
        },
        filters: {
          all: 'Все',
          deleted: 'Удалённые',
          media: 'GIF/Медиа',
          replies: 'Ответы',
          verified: 'Подтвержд.',
        },
        sorts: {
          newest: 'Сначала новые',
          oldest: 'Сначала старые',
          likes: 'По лайкам',
          replies: 'По ответам',
        },
        searchPlaceholder: 'Поиск по автору, тексту или shortcode...',
        allPostsOpt: 'Все посты',
        syncPost: 'Обновить пост',
        noComments: 'Комментариев пока нет. Запустите архивацию выше.',
        noMatches: 'Совпадений не найдено.',
        deletedBadge: 'Удалён',
        repliesLabel: (n: number) => `${n} отв.`,
        showMore: (rem: number) => `Показать ещё (+${rem})`,
        trackAuthor: 'Отслеживать автора',
        trackedToast: (u: string) => `@${u} добавлен в трекеры`,
        jobRunning: 'Идёт архивация комментариев',
        jobDone: 'Архивация завершена',
        jobCancelled: 'Архивация остановлена',
        cancelJob: 'Остановить',
        postsProgress: (done: number, total: number) => `${done} / ${total} постов`,
        collectedLabel: (n: number) => `Собрано: ${n.toLocaleString()}`,
        failedLabel: (n: number) => `Ошибок: ${n}`,
        stats: {
          total: 'Всего комм.',
          authors: 'Уник. авторы',
          deleted: 'Удалено',
          media: 'GIF / Медиа',
        },
        topAuthors: 'Топ комментаторов',
        perPost: 'По публикациям',
        addTrackerTitle: 'Отслеживание автора',
        usernamePlaceholder: 'Имя пользователя',
        notePlaceholder: 'Заметка (необязательно)',
        scopeThis: 'Этот профиль',
        scopeGlobal: 'Все профили',
        addTrackerBtn: 'Добавить',
        noTrackers: 'Трекеров пока нет.',
        exportPostsTitle: 'Выберите посты для экспорта',
        selectAll: 'Выбрать все',
        clearSel: 'Сбросить',
        formatLabel: 'Формат',
        includeDeleted: 'Включать удалённые',
        downloadFile: 'Скачать файл',
        copyClipboard: 'Копировать',
        copied: 'Скопировано',
        exportCount: (n: number) => `К экспорту: ${n.toLocaleString()} комм.`,
      };
    }
    return {
      archiveBtn: 'Archive Comments',
      refreshBtn: 'Refresh',
      tabs: {
        feed: 'Feed',
        analytics: 'Analytics',
        trackers: 'Trackers',
        export: 'Export',
      },
      filters: {
        all: 'All',
        deleted: 'Deleted',
        media: 'GIF/Media',
        replies: 'Replies',
        verified: 'Verified',
      },
      sorts: {
        newest: 'Newest',
        oldest: 'Oldest',
        likes: 'Most Liked',
        replies: 'Most Replies',
      },
      searchPlaceholder: 'Search author, text, or shortcode...',
      allPostsOpt: 'All posts',
      syncPost: 'Sync this post',
      noComments: 'No archived comments yet. Click Archive Comments above to collect them.',
      noMatches: 'No comments match the current filter.',
      deletedBadge: 'Deleted',
      repliesLabel: (n: number) => `${n} repl${n === 1 ? 'y' : 'ies'}`,
      showMore: (rem: number) => `Show more (+${rem})`,
      trackAuthor: 'Track author',
      trackedToast: (u: string) => `Tracking @${u} in comment alerts`,
      jobRunning: 'Archiving comments in background',
      jobDone: 'Comment archiving complete',
      jobCancelled: 'Comment archiving cancelled',
      cancelJob: 'Cancel',
      postsProgress: (done: number, total: number) => `${done} / ${total} posts`,
      collectedLabel: (n: number) => `${n.toLocaleString()} comments collected`,
      failedLabel: (n: number) => `${n} failed`,
      stats: {
        total: 'Total Comments',
        authors: 'Unique Authors',
        deleted: 'Deleted',
        media: 'GIFs / Media',
      },
      topAuthors: 'Top Commenters',
      perPost: 'Per-Post Breakdown',
      addTrackerTitle: 'Track Comment Author',
      usernamePlaceholder: 'Username (e.g. alex)',
      notePlaceholder: 'Optional note',
      scopeThis: 'This profile only',
      scopeGlobal: 'All profiles',
      addTrackerBtn: 'Add Tracker',
      noTrackers: 'No comment trackers configured yet.',
      exportPostsTitle: 'Posts to Export',
      selectAll: 'Select All',
      clearSel: 'Clear',
      formatLabel: 'Format',
      includeDeleted: 'Include deleted comments',
      downloadFile: 'Download File',
      copyClipboard: 'Copy',
      copied: 'Copied',
      exportCount: (n: number) => `${n.toLocaleString()} comments ready to export`,
    };
  }, [language]);

  // Load trackers and archive job status
  const loadTrackers = useCallback(async () => {
    setLoadingTrackers(true);
    try {
      const list = await api.getCommentTrackers();
      setTrackers(list);
    } catch {
      // ignore
    } finally {
      setLoadingTrackers(false);
    }
  }, []);

  const loadArchiveStatus = useCallback(async () => {
    try {
      const status = await api.getCommentArchiveStatus(targetId);
      setArchiveJob((prev) => {
        if (prev?.running && !status.running) {
          onReloadComments();
        }
        return status.total_posts > 0 ? status : null;
      });
    } catch {
      // ignore
    }
  }, [targetId, onReloadComments]);

  useEffect(() => {
    loadTrackers();
    loadArchiveStatus();
  }, [loadTrackers, loadArchiveStatus]);

  useEffect(() => {
    if (!archiveJob?.running) return;
    const id = window.setInterval(loadArchiveStatus, 1800);
    return () => window.clearInterval(id);
  }, [archiveJob?.running, loadArchiveStatus]);

  // Shortcode index & counts
  const commentCountsByShortcode = useMemo(() => {
    const counts: Record<string, number> = {};
    for (const c of comments) {
      const sc = c.post_id || '';
      if (!sc) continue;
      counts[sc] = (counts[sc] || 0) + 1;
    }
    return counts;
  }, [comments]);

  const allKnownShortcodes = useMemo(() => {
    const set = new Set<string>();
    for (const p of posts) {
      if (p.media_type === 'post' || p.media_type === 'reel') {
        const sc = extractPostShortcode(p);
        if (sc) set.add(sc);
      }
    }
    for (const c of comments) {
      if (c.post_id) set.add(c.post_id);
    }
    return Array.from(set);
  }, [posts, comments]);

  useEffect(() => {
    if (exportSelectedPosts.size === 0 && allKnownShortcodes.length > 0) {
      setExportSelectedPosts(new Set(allKnownShortcodes));
    }
  }, [allKnownShortcodes, exportSelectedPosts.size]);

  // Summary analytics
  const analytics = useMemo(() => {
    const authorMap = new Map<
      string,
      { username: string; fullName: string; verified: boolean; count: number; likes: number; deleted: number }
    >();
    const postMap = new Map<
      string,
      { shortcode: string; count: number; deleted: number; media: number; likes: number }
    >();
    let deleted = 0;
    let mediaCount = 0;

    for (const c of comments) {
      if (c.is_deleted) deleted++;
      if (c.media_key || c.media_url || c.media_preview_url) mediaCount++;

      const uname = (c.author_username || 'unknown').toLowerCase();
      const existingA = authorMap.get(uname);
      if (existingA) {
        existingA.count += 1;
        existingA.likes += c.like_count || 0;
        if (c.is_deleted) existingA.deleted += 1;
        if (c.is_verified) existingA.verified = true;
      } else {
        authorMap.set(uname, {
          username: c.author_username || 'unknown',
          fullName: c.author_full_name || '',
          verified: Boolean(c.is_verified),
          count: 1,
          likes: c.like_count || 0,
          deleted: c.is_deleted ? 1 : 0,
        });
      }

      const sc = c.post_id || 'unknown';
      const existingP = postMap.get(sc);
      if (existingP) {
        existingP.count += 1;
        existingP.likes += c.like_count || 0;
        if (c.is_deleted) existingP.deleted += 1;
        if (c.media_key || c.media_url) existingP.media += 1;
      } else {
        postMap.set(sc, {
          shortcode: sc,
          count: 1,
          deleted: c.is_deleted ? 1 : 0,
          media: c.media_key || c.media_url ? 1 : 0,
          likes: c.like_count || 0,
        });
      }
    }

    const topAuthors = Array.from(authorMap.values())
      .sort((a, b) => b.count - a.count || b.likes - a.likes)
      .slice(0, 20);
    const perPost = Array.from(postMap.values()).sort((a, b) => b.count - a.count);

    return {
      total: comments.length,
      uniqueAuthors: authorMap.size,
      deleted,
      mediaCount,
      topAuthors,
      perPost,
    };
  }, [comments]);

  // Filtered + threaded feed
  const { threadedParents, repliesByParent, filteredTotal } = useMemo(() => {
    const q = searchQuery.trim().toLowerCase();
    const matches = comments.filter((c) => {
      if (selectedPostFilter !== 'all' && c.post_id !== selectedPostFilter) return false;
      if (feedFilter === 'deleted' && !c.is_deleted) return false;
      if (feedFilter === 'media' && !(c.media_key || c.media_url || c.media_preview_url)) return false;
      if (feedFilter === 'replies' && !c.parent_comment_id) return false;
      if (feedFilter === 'verified' && !c.is_verified) return false;
      if (q) {
        const hay = `${c.author_username} ${c.author_full_name} ${c.text} ${c.post_id}`.toLowerCase();
        if (!hay.includes(q)) return false;
      }
      return true;
    });

    const repliesMap = new Map<string, PostComment[]>();
    const matchIds = new Set(matches.map((c) => c.id));
    const parents: PostComment[] = [];

    if (feedFilter === 'replies') {
      parents.push(...matches);
    } else {
      for (const c of matches) {
        if (c.parent_comment_id && matchIds.has(c.parent_comment_id)) {
          const arr = repliesMap.get(c.parent_comment_id) || [];
          arr.push(c);
          repliesMap.set(c.parent_comment_id, arr);
        } else {
          parents.push(c);
        }
      }
    }

    const timeOf = (c: PostComment) => {
      const t = Date.parse(c.created_at || '');
      return Number.isNaN(t) ? 0 : t;
    };

    parents.sort((a, b) => {
      if (sortMode === 'oldest') return timeOf(a) - timeOf(b);
      if (sortMode === 'likes') return (b.like_count || 0) - (a.like_count || 0) || timeOf(b) - timeOf(a);
      if (sortMode === 'replies') {
        const ra = Math.max(a.reply_count || 0, repliesMap.get(a.id)?.length || 0);
        const rb = Math.max(b.reply_count || 0, repliesMap.get(b.id)?.length || 0);
        return rb - ra || timeOf(b) - timeOf(a);
      }
      return timeOf(b) - timeOf(a);
    });

    for (const arr of repliesMap.values()) {
      arr.sort((a, b) => timeOf(a) - timeOf(b));
    }

    return {
      threadedParents: parents,
      repliesByParent: repliesMap,
      filteredTotal: matches.length,
    };
  }, [comments, searchQuery, feedFilter, sortMode, selectedPostFilter]);

  const handleLaunchBatch = async (params: {
    shortcodes: string[];
    concurrency: number;
    limitPerPost: number;
  }) => {
    setLaunching(true);
    try {
      const job = await api.startBatchCommentArchive(targetId, {
        shortcodes: params.shortcodes,
        concurrency: params.concurrency,
        limit_per_post: params.limitPerPost,
      });
      setArchiveJob(job);
      setLauncherOpen(false);
      onToast?.('ok', ui.jobRunning);
    } catch (e: any) {
      onToast?.('err', e?.message || 'Failed to start comment archive');
    } finally {
      setLaunching(false);
    }
  };

  const handleCancelBatch = async () => {
    try {
      await api.cancelCommentArchive(targetId);
      await loadArchiveStatus();
    } catch (e: any) {
      onToast?.('err', e?.message || 'Cancel failed');
    }
  };

  const handleSyncSinglePost = async (shortcode: string) => {
    setSyncingPost(shortcode);
    try {
      const res = await api.syncPostCommentsDetailed(targetId, shortcode, 1000);
      await onReloadComments();
      onToast?.(
        res.error_message && res.fetched === 0 ? 'err' : 'ok',
        res.error_message && res.fetched === 0
          ? res.error_message
          : `${shortcode}: ${res.count} (${res.source || 'synced'})`
      );
    } catch (e: any) {
      onToast?.('err', e?.message || 'Sync failed');
    } finally {
      setSyncingPost(null);
    }
  };

  const handleQuickTrackAuthor = async (authorUsername: string) => {
    const clean = authorUsername.trim().replace(/^@+/, '');
    if (!clean) return;
    try {
      await api.addCommentTracker({
        target_id: targetId,
        tracked_username: clean,
        note: '',
      });
      await loadTrackers();
      onToast?.('ok', ui.trackedToast(clean));
    } catch (e: any) {
      onToast?.('err', e?.message || 'Failed to add tracker');
    }
  };

  const handleAddTracker = async (e: React.FormEvent) => {
    e.preventDefault();
    const clean = newTrackerUser.trim().replace(/^@+/, '');
    if (!clean) return;
    setSavingTracker(true);
    try {
      await api.addCommentTracker({
        target_id: trackerGlobal ? null : targetId,
        tracked_username: clean,
        note: newTrackerNote.trim(),
      });
      setNewTrackerUser('');
      setNewTrackerNote('');
      await loadTrackers();
      onToast?.('ok', ui.trackedToast(clean));
    } catch (err: any) {
      onToast?.('err', err?.message || 'Failed to add tracker');
    } finally {
      setSavingTracker(false);
    }
  };

  const handleToggleTracker = async (tr: CommentTracker) => {
    try {
      await api.toggleCommentTracker(tr.id, !tr.enabled);
      await loadTrackers();
    } catch (err: any) {
      onToast?.('err', err?.message || 'Toggle failed');
    }
  };

  const handleDeleteTracker = async (id: number) => {
    try {
      await api.deleteCommentTracker(id);
      await loadTrackers();
    } catch (err: any) {
      onToast?.('err', err?.message || 'Delete failed');
    }
  };

  // Export data builder
  const exportComments = useMemo(() => {
    return comments.filter((c) => {
      if (!exportSelectedPosts.has(c.post_id)) return false;
      if (!exportIncludeDeleted && c.is_deleted) return false;
      return true;
    });
  }, [comments, exportSelectedPosts, exportIncludeDeleted]);

  const buildExportPayload = useCallback((): { content: string; mime: string; ext: string } => {
    if (exportFormat === 'json') {
      return {
        content: JSON.stringify(
          {
            target: username,
            exported_at: new Date().toISOString(),
            count: exportComments.length,
            comments: exportComments,
          },
          null,
          2
        ),
        mime: 'application/json;charset=utf-8',
        ext: 'json',
      };
    }
    if (exportFormat === 'csv') {
      const header =
        'id,post_id,parent_id,author,verified,likes,replies,created_at,is_deleted,media_url,text\n';
      const rows = exportComments
        .map((c) =>
          [
            csvEscape(c.id),
            csvEscape(c.post_id),
            csvEscape(c.parent_comment_id || ''),
            csvEscape(c.author_username),
            c.is_verified ? 'true' : 'false',
            String(c.like_count || 0),
            String(c.reply_count || 0),
            csvEscape(c.created_at),
            c.is_deleted ? 'true' : 'false',
            csvEscape(c.media_url || ''),
            csvEscape(c.text),
          ].join(',')
        )
        .join('\n');
      return { content: header + rows + '\n', mime: 'text/csv;charset=utf-8', ext: 'csv' };
    }
    if (exportFormat === 'md') {
      const lines = [
        `# Comments Archive — @${username}`,
        `Exported: ${new Date().toISOString()} (${exportComments.length} comments)`,
        '',
        ...exportComments.map(
          (c) =>
            `- **@${c.author_username}** (\`${c.post_id}\`, ${c.created_at}${
              c.is_deleted ? ', DELETED' : ''
            }, ❤️ ${c.like_count}): ${(c.text || '').replace(/\r?\n/g, ' ')}`
        ),
      ];
      return { content: lines.join('\n') + '\n', mime: 'text/markdown;charset=utf-8', ext: 'md' };
    }
    const txt = exportComments
      .map(
        (c) =>
          `[${c.post_id}] [${c.created_at}] @${c.author_username}${
            c.is_deleted ? ' [DELETED]' : ''
          } (♥ ${c.like_count}): ${c.text || ''}`
      )
      .join('\n');
    return { content: txt + '\n', mime: 'text/plain;charset=utf-8', ext: 'txt' };
  }, [exportComments, exportFormat, username]);

  const handleDownloadExport = () => {
    if (exportComments.length === 0) return;
    const { content, mime, ext } = buildExportPayload();
    const blob = new Blob([content], { type: mime });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `comments_${username}_${new Date().toISOString().slice(0, 10)}.${ext}`;
    document.body.appendChild(a);
    a.click();
    a.remove();
    URL.revokeObjectURL(url);
  };

  const handleCopyExport = async () => {
    if (exportComments.length === 0) return;
    try {
      const { content } = buildExportPayload();
      await navigator.clipboard.writeText(content);
      setExportCopied(true);
      window.setTimeout(() => setExportCopied(false), 2000);
    } catch {
      // ignore
    }
  };

  const copyCommentText = async (c: PostComment) => {
    try {
      await navigator.clipboard.writeText(`@${c.author_username}: ${c.text}`);
      setCopiedId(c.id);
      window.setTimeout(() => setCopiedId((prev) => (prev === c.id ? null : prev)), 1800);
    } catch {
      // ignore
    }
  };

  const relevantTrackers = useMemo(
    () => trackers.filter((tr) => !tr.target_id || tr.target_id === targetId),
    [trackers, targetId]
  );

  const trackedSet = useMemo(
    () => new Set(relevantTrackers.filter((tr) => tr.enabled).map((tr) => tr.tracked_username.toLowerCase())),
    [relevantTrackers]
  );

  const renderCommentCard = (c: PostComment, isReply = false) => {
    const replies = !isReply ? repliesByParent.get(c.id) || [] : [];
    const expanded = Boolean(expandedParents[c.id]);
    const mediaSrc = getCommentMediaSrc(c);
    const isTracked = trackedSet.has((c.author_username || '').toLowerCase());

    return (
      <div
        key={c.id}
        className={`rounded-xl border p-3.5 transition-colors ${
          c.is_deleted
            ? 'bg-rose-500/6 border-rose-500/25'
            : isTracked
            ? 'bg-[#0C7FF2]/6 border-[#0C7FF2]/30'
            : 'bg-[var(--bg-surface)] border-[var(--border-subtle)]'
        } ${isReply ? 'ml-5 sm:ml-8 mt-2' : ''}`}
      >
        <div className="flex items-start justify-between gap-2">
          <div className="flex items-center gap-1.5 flex-wrap min-w-0">
            {isReply && (
              <CornerDownRight size={13} className="text-[var(--text-muted)] shrink-0" />
            )}
            <span className="text-xs font-semibold text-[var(--text-primary)] truncate">
              @{c.author_username}
            </span>
            {c.is_verified && (
              <BadgeCheck size={13} className="text-[#0C7FF2] shrink-0" />
            )}
            {c.is_deleted && (
              <span className="text-[10px] font-medium px-1.5 py-0.5 rounded bg-rose-500/15 text-rose-600 dark:text-rose-400 border border-rose-500/25">
                {ui.deletedBadge}
              </span>
            )}
            <button
              type="button"
              onClick={() => setSelectedPostFilter(c.post_id)}
              className="text-[10px] font-mono px-1.5 py-0.5 rounded bg-[var(--bg-subtle)] border border-[var(--border-subtle)] text-[var(--text-muted)] hover:text-[var(--text-primary)]"
            >
              {c.post_id}
            </button>
          </div>

          <div className="flex items-center gap-1 shrink-0">
            <span className="text-[11px] font-mono tabular-nums text-[var(--text-muted)] mr-1">
              {formatCommentTime(c.created_at)}
            </span>
            <button
              type="button"
              onClick={() => copyCommentText(c)}
              title="Copy"
              className="w-7 h-7 rounded-lg bg-[var(--bg-subtle)] text-[var(--text-muted)] hover:text-[var(--text-primary)] flex items-center justify-center"
            >
              {copiedId === c.id ? (
                <Check size={12} className="text-emerald-500" />
              ) : (
                <Copy size={12} />
              )}
            </button>
            <button
              type="button"
              onClick={() => handleQuickTrackAuthor(c.author_username)}
              title={ui.trackAuthor}
              className={`w-7 h-7 rounded-lg flex items-center justify-center ${
                isTracked
                  ? 'bg-[var(--accent-soft)] text-[#0C7FF2] dark:text-[#58A6FF]'
                  : 'bg-[var(--bg-subtle)] text-[var(--text-muted)] hover:text-[var(--text-primary)]'
              }`}
            >
              <Bell size={12} />
            </button>
          </div>
        </div>

        {c.text && (
          <p className="mt-2 text-xs text-[var(--text-primary)] whitespace-pre-wrap break-words leading-relaxed">
            {c.text}
          </p>
        )}

        {mediaSrc && (
          <div className="mt-2.5">
            <button
              type="button"
              onClick={() =>
                setZoomedMedia({
                  src: mediaSrc,
                  caption: `@${c.author_username} (${c.post_id})`,
                })
              }
              className="group relative inline-block rounded-xl overflow-hidden border border-[var(--border-subtle)] bg-[var(--bg-subtle)] max-w-[180px]"
            >
              <img
                src={mediaSrc}
                alt={c.media_title || 'Comment media'}
                loading="lazy"
                className="max-h-36 object-contain"
              />
            </button>
          </div>
        )}

        <div className="mt-2.5 flex items-center gap-3 text-[11px] text-[var(--text-muted)]">
          <span className="inline-flex items-center gap-1 tabular-nums font-mono">
            <Heart size={11} /> {(c.like_count || 0).toLocaleString()}
          </span>
          {replies.length > 0 && (
            <button
              type="button"
              onClick={() =>
                setExpandedParents((prev) => ({ ...prev, [c.id]: !prev[c.id] }))
              }
              className="inline-flex items-center gap-1 text-[#0C7FF2] dark:text-[#58A6FF] font-medium hover:underline"
            >
              {expanded ? <ChevronDown size={13} /> : <ChevronRight size={13} />}
              {ui.repliesLabel(replies.length)}
            </button>
          )}
        </div>

        {expanded && replies.length > 0 && (
          <div className="mt-2 space-y-2">
            {replies.map((rep) => renderCommentCard(rep, true))}
          </div>
        )}
      </div>
    );
  };

  return (
    <div className="space-y-4">
      {/* Top Action Bar */}
      <Card className="p-4 flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-2.5 min-w-0">
          <div className="w-9 h-9 rounded-xl bg-[var(--accent-soft)] text-[#0C7FF2] dark:text-[#58A6FF] flex items-center justify-center shrink-0">
            <MessageSquare size={17} strokeWidth={1.75} />
          </div>
          <div className="min-w-0">
            <div className="text-sm font-semibold text-[var(--text-primary)] tabular-nums">
              {analytics.total.toLocaleString()} {ui.tabs.feed} · {analytics.uniqueAuthors.toLocaleString()}{' '}
              {ui.stats.authors.toLowerCase()}
            </div>
            <div className="text-[11px] text-[var(--text-muted)] tabular-nums">
              {analytics.deleted > 0 ? `${analytics.deleted} ${ui.stats.deleted.toLowerCase()} · ` : ''}
              {analytics.mediaCount > 0 ? `${analytics.mediaCount} ${ui.stats.media} · ` : ''}
              {allKnownShortcodes.length} posts
            </div>
          </div>
        </div>

        <div className="flex items-center gap-2 shrink-0">
          <Button
            type="button"
            size="sm"
            variant="secondary"
            icon={<RefreshCw size={13} className={loading ? 'animate-spin' : ''} />}
            onClick={() => onReloadComments()}
          >
            {ui.refreshBtn}
          </Button>
          <Button
            type="button"
            size="sm"
            variant="primary"
            icon={<Download size={13} />}
            onClick={() => setLauncherOpen(true)}
            disabled={archiveJob?.running}
          >
            {ui.archiveBtn}
          </Button>
        </div>
      </Card>

      {/* Live Background Archive Job Banner */}
      {archiveJob && archiveJob.total_posts > 0 && (
        <div
          className={`rounded-2xl p-4 border space-y-2.5 ${
            archiveJob.running
              ? 'bg-[var(--accent-soft)] border-[#0C7FF2]/35'
              : archiveJob.cancelled
              ? 'bg-amber-500/10 border-amber-500/25'
              : 'bg-emerald-500/10 border-emerald-500/25'
          }`}
        >
          <div className="flex items-center justify-between gap-2">
            <div className="flex items-center gap-2 min-w-0">
              {archiveJob.running ? (
                <RefreshCw size={14} className="animate-spin text-[#0C7FF2] shrink-0" />
              ) : archiveJob.cancelled ? (
                <AlertCircle size={14} className="text-amber-500 shrink-0" />
              ) : (
                <CheckCircle2 size={14} className="text-emerald-500 shrink-0" />
              )}
              <span className="text-xs font-semibold text-[var(--text-primary)] truncate">
                {archiveJob.running
                  ? ui.jobRunning
                  : archiveJob.cancelled
                  ? ui.jobCancelled
                  : ui.jobDone}
              </span>
              {archiveJob.current_shortcode && archiveJob.running && (
                <span className="text-[11px] font-mono text-[var(--text-muted)] truncate">
                  ({archiveJob.current_shortcode})
                </span>
              )}
            </div>

            {archiveJob.running ? (
              <Button
                type="button"
                size="sm"
                variant="secondary"
                icon={<Square size={11} />}
                onClick={handleCancelBatch}
              >
                {ui.cancelJob}
              </Button>
            ) : (
              <button
                type="button"
                onClick={() => setArchiveJob(null)}
                className="w-7 h-7 rounded-lg text-[var(--text-muted)] hover:text-[var(--text-primary)] flex items-center justify-center"
              >
                <X size={14} />
              </button>
            )}
          </div>

          <div className="w-full h-1.5 rounded-full bg-[var(--bg-subtle)] overflow-hidden">
            <div
              className={`h-full transition-all duration-300 ${
                archiveJob.running
                  ? 'bg-[#0C7FF2]'
                  : archiveJob.cancelled
                  ? 'bg-amber-500'
                  : 'bg-emerald-500'
              }`}
              style={{
                width: `${Math.min(
                  100,
                  Math.round(
                    ((archiveJob.processed_posts || 0) / Math.max(1, archiveJob.total_posts)) * 100
                  )
                )}%`,
              }}
            />
          </div>

          <div className="flex flex-wrap items-center gap-3 text-[11px] font-mono tabular-nums text-[var(--text-secondary)]">
            <span>{ui.postsProgress(archiveJob.processed_posts, archiveJob.total_posts)}</span>
            <span>{ui.collectedLabel(archiveJob.total_comments_collected)}</span>
            {archiveJob.failed_posts > 0 && (
              <span className="text-rose-500">{ui.failedLabel(archiveJob.failed_posts)}</span>
            )}
            {archiveJob.last_error && (
              <span className="text-rose-500 truncate max-w-full">{archiveJob.last_error}</span>
            )}
          </div>
        </div>
      )}

      {/* Sub-Tabs */}
      <div className="flex flex-wrap items-center gap-1.5 p-1 rounded-xl bg-[var(--bg-subtle)] border border-[var(--border-subtle)]">
        {(
          [
            ['feed', ui.tabs.feed, MessageSquare, comments.length],
            ['analytics', ui.tabs.analytics, BarChart3, null],
            ['trackers', ui.tabs.trackers, Bell, relevantTrackers.length],
            ['export', ui.tabs.export, FileDown, null],
          ] as const
        ).map(([id, label, Icon, badge]) => (
          <button
            key={id}
            type="button"
            onClick={() => setSubTab(id)}
            className={`flex-1 min-w-[90px] h-9 px-3 rounded-lg text-xs font-medium inline-flex items-center justify-center gap-1.5 transition-colors ${
              subTab === id
                ? 'bg-[var(--bg-surface)] text-[var(--text-primary)] shadow-sm border border-[var(--border-subtle)]'
                : 'text-[var(--text-secondary)] hover:text-[var(--text-primary)]'
            }`}
          >
            <Icon size={13} strokeWidth={1.75} />
            <span>{label}</span>
            {badge !== null && badge > 0 && (
              <span className="text-[10px] font-mono tabular-nums px-1.5 py-0.5 rounded bg-[var(--bg-subtle)] text-[var(--text-muted)]">
                {badge}
              </span>
            )}
          </button>
        ))}
      </div>

      {/* SUB-TAB 1: FEED */}
      {subTab === 'feed' && (
        <div className="space-y-3">
          {/* Search + Post Selector + Sort */}
          <div className="grid grid-cols-1 md:grid-cols-12 gap-2">
            <div className="relative md:col-span-5">
              <Search
                size={14}
                className="absolute left-3 top-1/2 -translate-y-1/2 text-[var(--text-muted)]"
              />
              <input
                type="text"
                value={searchQuery}
                onChange={(e) => {
                  setSearchQuery(e.target.value);
                  setVisibleLimit(60);
                }}
                placeholder={ui.searchPlaceholder}
                className="w-full h-9 pl-9 pr-3 rounded-xl bg-[var(--bg-surface)] border border-[var(--border-subtle)] text-xs text-[var(--text-primary)] placeholder:text-[var(--text-muted)] focus:outline-none focus:border-[#0C7FF2]"
              />
            </div>

            <div className="md:col-span-4 flex items-center gap-1.5">
              <select
                value={selectedPostFilter}
                onChange={(e) => {
                  setSelectedPostFilter(e.target.value);
                  setVisibleLimit(60);
                }}
                className="flex-1 h-9 px-2.5 rounded-xl bg-[var(--bg-surface)] border border-[var(--border-subtle)] text-xs font-mono text-[var(--text-primary)] focus:outline-none focus:border-[#0C7FF2]"
              >
                <option value="all">
                  {ui.allPostsOpt} ({allKnownShortcodes.length})
                </option>
                {allKnownShortcodes.map((sc) => (
                  <option key={sc} value={sc}>
                    {sc} ({commentCountsByShortcode[sc] || 0})
                  </option>
                ))}
              </select>
              {selectedPostFilter !== 'all' && (
                <button
                  type="button"
                  onClick={() => handleSyncSinglePost(selectedPostFilter)}
                  disabled={syncingPost === selectedPostFilter}
                  title={ui.syncPost}
                  className="h-9 px-2.5 rounded-xl bg-[var(--bg-surface)] border border-[var(--border-subtle)] text-[#0C7FF2] hover:border-[#0C7FF2] flex items-center justify-center shrink-0"
                >
                  <RefreshCw
                    size={13}
                    className={syncingPost === selectedPostFilter ? 'animate-spin' : ''}
                  />
                </button>
              )}
            </div>

            <div className="md:col-span-3">
              <select
                value={sortMode}
                onChange={(e) => setSortMode(e.target.value as SortMode)}
                className="w-full h-9 px-2.5 rounded-xl bg-[var(--bg-surface)] border border-[var(--border-subtle)] text-xs text-[var(--text-primary)] focus:outline-none focus:border-[#0C7FF2]"
              >
                <option value="newest">{ui.sorts.newest}</option>
                <option value="oldest">{ui.sorts.oldest}</option>
                <option value="likes">{ui.sorts.likes}</option>
                <option value="replies">{ui.sorts.replies}</option>
              </select>
            </div>
          </div>

          {/* Filter Pills */}
          <div className="flex flex-wrap items-center gap-1.5">
            {(
              [
                ['all', ui.filters.all],
                ['deleted', ui.filters.deleted],
                ['media', ui.filters.media],
                ['replies', ui.filters.replies],
                ['verified', ui.filters.verified],
              ] as const
            ).map(([key, label]) => (
              <button
                key={key}
                type="button"
                onClick={() => {
                  setFeedFilter(key);
                  setVisibleLimit(60);
                }}
                className={`h-7 px-2.5 rounded-lg text-xs font-medium border transition-colors ${
                  feedFilter === key
                    ? 'bg-[var(--accent-soft)] border-[#0C7FF2] text-[#0C7FF2] dark:text-[#58A6FF]'
                    : 'bg-[var(--bg-surface)] border-[var(--border-subtle)] text-[var(--text-secondary)] hover:text-[var(--text-primary)]'
                }`}
              >
                {label}
              </button>
            ))}
            <span className="ml-auto text-[11px] font-mono tabular-nums text-[var(--text-muted)]">
              {filteredTotal.toLocaleString()}
            </span>
          </div>

          {/* Comments List */}
          {comments.length === 0 ? (
            <Card className="p-8 text-center space-y-3">
              <MessageSquare size={26} className="mx-auto text-[var(--text-muted)] opacity-60" />
              <p className="text-xs text-[var(--text-muted)] max-w-md mx-auto">
                {ui.noComments}
              </p>
              <Button
                type="button"
                size="sm"
                variant="primary"
                icon={<Download size={13} />}
                onClick={() => setLauncherOpen(true)}
              >
                {ui.archiveBtn}
              </Button>
            </Card>
          ) : threadedParents.length === 0 ? (
            <Card className="p-8 text-center text-xs text-[var(--text-muted)]">
              {ui.noMatches}
            </Card>
          ) : (
            <div className="space-y-2">
              {threadedParents.slice(0, visibleLimit).map((c) => renderCommentCard(c, false))}
              {threadedParents.length > visibleLimit && (
                <div className="pt-2 text-center">
                  <Button
                    type="button"
                    size="sm"
                    variant="secondary"
                    onClick={() => setVisibleLimit((v) => v + 60)}
                  >
                    {ui.showMore(threadedParents.length - visibleLimit)}
                  </Button>
                </div>
              )}
            </div>
          )}
        </div>
      )}

      {/* SUB-TAB 2: ANALYTICS */}
      {subTab === 'analytics' && (
        <div className="space-y-4">
          <div className="grid grid-cols-2 sm:grid-cols-4 gap-2.5">
            <Card className="p-3.5 text-center">
              <div className="text-lg font-semibold font-mono tabular-nums text-[var(--text-primary)]">
                {analytics.total.toLocaleString()}
              </div>
              <div className="text-[11px] text-[var(--text-muted)] mt-0.5">{ui.stats.total}</div>
            </Card>
            <Card className="p-3.5 text-center">
              <div className="text-lg font-semibold font-mono tabular-nums text-[#0C7FF2] dark:text-[#58A6FF]">
                {analytics.uniqueAuthors.toLocaleString()}
              </div>
              <div className="text-[11px] text-[var(--text-muted)] mt-0.5">{ui.stats.authors}</div>
            </Card>
            <Card className="p-3.5 text-center">
              <div className="text-lg font-semibold font-mono tabular-nums text-rose-500">
                {analytics.deleted.toLocaleString()}
              </div>
              <div className="text-[11px] text-[var(--text-muted)] mt-0.5">{ui.stats.deleted}</div>
            </Card>
            <Card className="p-3.5 text-center">
              <div className="text-lg font-semibold font-mono tabular-nums text-violet-500">
                {analytics.mediaCount.toLocaleString()}
              </div>
              <div className="text-[11px] text-[var(--text-muted)] mt-0.5">{ui.stats.media}</div>
            </Card>
          </div>

          <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
            {/* Top Commenters */}
            <Card className="p-4 space-y-3">
              <h3 className="text-xs font-semibold text-[var(--text-primary)]">
                {ui.topAuthors}
              </h3>
              {analytics.topAuthors.length === 0 ? (
                <p className="text-xs text-[var(--text-muted)]">{ui.noComments}</p>
              ) : (
                <div className="space-y-1.5">
                  {analytics.topAuthors.map((a, idx) => (
                    <div
                      key={a.username}
                      className="flex items-center justify-between gap-2 p-2 rounded-lg bg-[var(--bg-subtle)] border border-[var(--border-subtle)]"
                    >
                      <button
                        type="button"
                        onClick={() => {
                          setSearchQuery(a.username);
                          setSubTab('feed');
                        }}
                        className="flex items-center gap-2 min-w-0 text-left hover:text-[#0C7FF2]"
                      >
                        <span className="w-5 text-[11px] font-mono text-[var(--text-muted)]">
                          #{idx + 1}
                        </span>
                        <span className="text-xs font-medium text-[var(--text-primary)] truncate">
                          @{a.username}
                        </span>
                        {a.verified && <BadgeCheck size={12} className="text-[#0C7FF2] shrink-0" />}
                      </button>
                      <div className="flex items-center gap-2 shrink-0">
                        <span className="text-[11px] font-mono tabular-nums text-[var(--text-secondary)]">
                          {a.count} · ♥ {a.likes}
                        </span>
                        <button
                          type="button"
                          onClick={() => handleQuickTrackAuthor(a.username)}
                          title={ui.trackAuthor}
                          className="w-6 h-6 rounded-md bg-[var(--bg-surface)] border border-[var(--border-subtle)] text-[var(--text-muted)] hover:text-[#0C7FF2] flex items-center justify-center"
                        >
                          <Bell size={11} />
                        </button>
                      </div>
                    </div>
                  ))}
                </div>
              )}
            </Card>

            {/* Per-Post Breakdown */}
            <Card className="p-4 space-y-3">
              <h3 className="text-xs font-semibold text-[var(--text-primary)]">{ui.perPost}</h3>
              {analytics.perPost.length === 0 ? (
                <p className="text-xs text-[var(--text-muted)]">{ui.noComments}</p>
              ) : (
                <div className="space-y-1.5 max-h-[380px] overflow-y-auto pr-1">
                  {analytics.perPost.map((p) => (
                    <div
                      key={p.shortcode}
                      className="flex items-center justify-between gap-2 p-2 rounded-lg bg-[var(--bg-subtle)] border border-[var(--border-subtle)]"
                    >
                      <button
                        type="button"
                        onClick={() => {
                          setSelectedPostFilter(p.shortcode);
                          setSubTab('feed');
                        }}
                        className="text-xs font-mono font-medium text-[var(--text-primary)] hover:text-[#0C7FF2] truncate"
                      >
                        {p.shortcode}
                      </button>
                      <div className="flex items-center gap-2 shrink-0">
                        <span className="text-[11px] font-mono tabular-nums text-[var(--text-secondary)]">
                          {p.count}
                          {p.deleted > 0 ? ` · ${p.deleted} del` : ''}
                          {p.media > 0 ? ` · ${p.media} gif` : ''}
                        </span>
                        <button
                          type="button"
                          onClick={() => handleSyncSinglePost(p.shortcode)}
                          disabled={syncingPost === p.shortcode}
                          title={ui.syncPost}
                          className="w-6 h-6 rounded-md bg-[var(--bg-surface)] border border-[var(--border-subtle)] text-[var(--text-muted)] hover:text-[#0C7FF2] flex items-center justify-center"
                        >
                          <RefreshCw
                            size={11}
                            className={syncingPost === p.shortcode ? 'animate-spin' : ''}
                          />
                        </button>
                      </div>
                    </div>
                  ))}
                </div>
              )}
            </Card>
          </div>
        </div>
      )}

      {/* SUB-TAB 3: TRACKERS */}
      {subTab === 'trackers' && (
        <div className="space-y-4">
          <Card className="p-4 space-y-3">
            <h3 className="text-xs font-semibold text-[var(--text-primary)]">
              {ui.addTrackerTitle}
            </h3>
            <form onSubmit={handleAddTracker} className="grid grid-cols-1 sm:grid-cols-12 gap-2">
              <input
                type="text"
                value={newTrackerUser}
                onChange={(e) => setNewTrackerUser(e.target.value)}
                placeholder={ui.usernamePlaceholder}
                className="sm:col-span-4 h-9 px-3 rounded-xl bg-[var(--bg-subtle)] border border-[var(--border-subtle)] text-xs text-[var(--text-primary)] placeholder:text-[var(--text-muted)] focus:outline-none focus:border-[#0C7FF2]"
              />
              <input
                type="text"
                value={newTrackerNote}
                onChange={(e) => setNewTrackerNote(e.target.value)}
                placeholder={ui.notePlaceholder}
                className="sm:col-span-4 h-9 px-3 rounded-xl bg-[var(--bg-subtle)] border border-[var(--border-subtle)] text-xs text-[var(--text-primary)] placeholder:text-[var(--text-muted)] focus:outline-none focus:border-[#0C7FF2]"
              />
              <button
                type="button"
                onClick={() => setTrackerGlobal((v) => !v)}
                className="sm:col-span-2 h-9 px-2.5 rounded-xl bg-[var(--bg-subtle)] border border-[var(--border-subtle)] text-[11px] text-[var(--text-secondary)] hover:text-[var(--text-primary)] truncate"
              >
                {trackerGlobal ? ui.scopeGlobal : ui.scopeThis}
              </button>
              <Button
                type="submit"
                size="sm"
                variant="primary"
                icon={<UserPlus size={13} />}
                disabled={!newTrackerUser.trim() || savingTracker}
                className="sm:col-span-2 justify-center"
              >
                {ui.addTrackerBtn}
              </Button>
            </form>
          </Card>

          {loadingTrackers ? (
            <Card className="p-6 text-center text-xs text-[var(--text-muted)]">...</Card>
          ) : relevantTrackers.length === 0 ? (
            <Card className="p-6 text-center text-xs text-[var(--text-muted)]">
              {ui.noTrackers}
            </Card>
          ) : (
            <div className="space-y-2">
              {relevantTrackers.map((tr) => {
                const matchCount = comments.filter(
                  (c) => (c.author_username || '').toLowerCase() === tr.tracked_username.toLowerCase()
                ).length;
                return (
                  <Card
                    key={tr.id}
                    className="p-3.5 flex items-center justify-between gap-3"
                  >
                    <div className="min-w-0">
                      <div className="flex items-center gap-2 flex-wrap">
                        <button
                          type="button"
                          onClick={() => {
                            setSearchQuery(tr.tracked_username);
                            setSubTab('feed');
                          }}
                          className="text-xs font-semibold text-[var(--text-primary)] hover:text-[#0C7FF2]"
                        >
                          @{tr.tracked_username}
                        </button>
                        <span className="text-[10px] px-1.5 py-0.5 rounded bg-[var(--bg-subtle)] border border-[var(--border-subtle)] text-[var(--text-muted)]">
                          {tr.target_id ? ui.scopeThis : ui.scopeGlobal}
                        </span>
                        <span className="text-[10px] font-mono tabular-nums px-1.5 py-0.5 rounded bg-[var(--accent-soft)] text-[#0C7FF2] dark:text-[#58A6FF]">
                          {matchCount}
                        </span>
                      </div>
                      {tr.note && (
                        <p className="text-[11px] text-[var(--text-muted)] mt-0.5 truncate">
                          {tr.note}
                        </p>
                      )}
                    </div>

                    <div className="flex items-center gap-1.5 shrink-0">
                      <button
                        type="button"
                        onClick={() => handleToggleTracker(tr)}
                        className={`w-8 h-8 rounded-lg border flex items-center justify-center ${
                          tr.enabled
                            ? 'bg-[var(--accent-soft)] border-[#0C7FF2]/40 text-[#0C7FF2] dark:text-[#58A6FF]'
                            : 'bg-[var(--bg-subtle)] border-[var(--border-subtle)] text-[var(--text-muted)]'
                        }`}
                      >
                        {tr.enabled ? <Bell size={13} /> : <BellOff size={13} />}
                      </button>
                      <button
                        type="button"
                        onClick={() => handleDeleteTracker(tr.id)}
                        className="w-8 h-8 rounded-lg bg-rose-500/10 border border-rose-500/20 text-rose-500 flex items-center justify-center"
                      >
                        <Trash2 size={13} />
                      </button>
                    </div>
                  </Card>
                );
              })}
            </div>
          )}
        </div>
      )}

      {/* SUB-TAB 4: EXPORT */}
      {subTab === 'export' && (
        <Card className="p-4 space-y-4">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <h3 className="text-xs font-semibold text-[var(--text-primary)]">
              {ui.exportPostsTitle}
            </h3>
            <div className="flex items-center gap-1.5">
              <button
                type="button"
                onClick={() => setExportSelectedPosts(new Set(allKnownShortcodes))}
                className="h-7 px-2.5 rounded-lg text-[11px] bg-[var(--bg-subtle)] border border-[var(--border-subtle)] text-[var(--text-secondary)] hover:text-[var(--text-primary)]"
              >
                {ui.selectAll}
              </button>
              <button
                type="button"
                onClick={() => setExportSelectedPosts(new Set())}
                className="h-7 px-2.5 rounded-lg text-[11px] bg-[var(--bg-subtle)] border border-[var(--border-subtle)] text-[var(--text-secondary)] hover:text-[var(--text-primary)]"
              >
                {ui.clearSel}
              </button>
            </div>
          </div>

          <div className="flex flex-wrap gap-1.5 max-h-40 overflow-y-auto">
            {allKnownShortcodes.map((sc) => {
              const active = exportSelectedPosts.has(sc);
              const cnt = commentCountsByShortcode[sc] || 0;
              return (
                <button
                  key={sc}
                  type="button"
                  onClick={() =>
                    setExportSelectedPosts((prev) => {
                      const next = new Set(prev);
                      if (next.has(sc)) next.delete(sc);
                      else next.add(sc);
                      return next;
                    })
                  }
                  className={`h-7 px-2.5 rounded-lg text-[11px] font-mono border transition-colors ${
                    active
                      ? 'bg-[var(--accent-soft)] border-[#0C7FF2] text-[#0C7FF2] dark:text-[#58A6FF]'
                      : 'bg-[var(--bg-subtle)] border-[var(--border-subtle)] text-[var(--text-muted)]'
                  }`}
                >
                  {sc} ({cnt})
                </button>
              );
            })}
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3 pt-2 border-t border-[var(--border-subtle)]">
            <div className="space-y-1.5">
              <div className="text-[11px] font-medium text-[var(--text-muted)]">
                {ui.formatLabel}
              </div>
              <div className="grid grid-cols-4 gap-1.5">
                {(['json', 'csv', 'txt', 'md'] as const).map((fmt) => (
                  <button
                    key={fmt}
                    type="button"
                    onClick={() => setExportFormat(fmt)}
                    className={`h-8 rounded-lg text-xs font-mono uppercase border transition-colors ${
                      exportFormat === fmt
                        ? 'bg-[#0C7FF2] text-white border-[#0C7FF2]'
                        : 'bg-[var(--bg-subtle)] text-[var(--text-secondary)] border-[var(--border-subtle)]'
                    }`}
                  >
                    {fmt}
                  </button>
                ))}
              </div>
            </div>

            <div className="flex items-end">
              <label className="w-full h-8 px-3 rounded-lg bg-[var(--bg-subtle)] border border-[var(--border-subtle)] flex items-center justify-between gap-2 cursor-pointer text-xs text-[var(--text-secondary)]">
                <span>{ui.includeDeleted}</span>
                <input
                  type="checkbox"
                  checked={exportIncludeDeleted}
                  onChange={(e) => setExportIncludeDeleted(e.target.checked)}
                  className="accent-[#0C7FF2]"
                />
              </label>
            </div>
          </div>

          <div className="flex flex-wrap items-center justify-between gap-3 pt-2 border-t border-[var(--border-subtle)]">
            <span className="text-xs font-mono tabular-nums text-[var(--text-secondary)]">
              {ui.exportCount(exportComments.length)}
            </span>
            <div className="flex items-center gap-2">
              <Button
                type="button"
                size="sm"
                variant="secondary"
                icon={exportCopied ? <Check size={13} /> : <Copy size={13} />}
                disabled={exportComments.length === 0}
                onClick={handleCopyExport}
              >
                {exportCopied ? ui.copied : ui.copyClipboard}
              </Button>
              <Button
                type="button"
                size="sm"
                variant="primary"
                icon={<Download size={13} />}
                disabled={exportComments.length === 0}
                onClick={handleDownloadExport}
              >
                {ui.downloadFile}
              </Button>
            </div>
          </div>
        </Card>
      )}

      {/* Batch Launcher Modal */}
      <CommentArchiveLauncherModal
        isOpen={launcherOpen}
        username={username}
        posts={posts}
        commentCountsByShortcode={commentCountsByShortcode}
        launching={launching}
        onClose={() => setLauncherOpen(false)}
        onLaunch={handleLaunchBatch}
      />

      {/* GIF / Media Lightbox */}
      {zoomedMedia && (
        <div
          role="dialog"
          aria-modal="true"
          onClick={() => setZoomedMedia(null)}
          className="fixed inset-0 z-50 bg-black/80 flex items-center justify-center p-4"
        >
          <div
            onClick={(e) => e.stopPropagation()}
            className="max-w-md w-full rounded-2xl bg-[var(--bg-surface)] border border-[var(--border-strong)] p-3 space-y-2"
          >
            <div className="flex items-center justify-between gap-2">
              <span className="text-xs font-medium text-[var(--text-primary)] truncate inline-flex items-center gap-1.5">
                <ImageIcon size={13} /> {zoomedMedia.caption}
              </span>
              <button
                type="button"
                onClick={() => setZoomedMedia(null)}
                className="w-7 h-7 rounded-lg bg-[var(--bg-subtle)] text-[var(--text-secondary)] flex items-center justify-center"
              >
                <X size={14} />
              </button>
            </div>
            <img
              src={zoomedMedia.src}
              alt={zoomedMedia.caption}
              className="w-full max-h-[65vh] object-contain rounded-xl bg-black/30"
            />
          </div>
        </div>
      )}
    </div>
  );
};
