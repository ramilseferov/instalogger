import React from 'react';
import {
  UserPlus,
  UserMinus,
  Users,
  TrendingUp,
  TrendingDown,
  Lock,
  Unlock,
  Image as ImageIcon,
  FileText,
  AtSign,
  Grid,
  EyeOff,
  PlayCircle,
  History,
  Bookmark,
  Layers,
  Repeat2,
  MessageSquare,
  MessageSquareOff,
  Zap,
  Bell,
  Plus,
  Minus,
  Trash2,
} from 'lucide-react';
import type { Language } from '../i18n';
import { getLocaleTag } from '../i18n';

export type EventCategory = 'activity' | 'profile' | 'privacy' | 'system';
export type EventTone = 'emerald' | 'rose' | 'amber' | 'blue' | 'violet' | 'pink' | 'cyan' | 'teal' | 'neutral';

export interface EventVisualSpec {
  icon: React.ComponentType<{ size?: number; strokeWidth?: number; className?: string }>;
  pipIcon?: React.ComponentType<{ size?: number; strokeWidth?: number; className?: string }>;
  tone: EventTone;
  category: EventCategory;
  profileTab: 'gallery' | 'comments' | 'reposts' | 'timeline';
  badgeText: string;
}

export interface ToneClasses {
  bar: string;
  iconBox: string;
  iconBoxMuted: string;
  iconColor: string;
  badge: string;
  pip: string;
  borderUnread: string;
}

export const TONE_CLASSES: Record<EventTone, ToneClasses> = {
  emerald: {
    bar: 'bg-emerald-500',
    iconBox: 'bg-emerald-500/12 border-emerald-500/25',
    iconBoxMuted: 'bg-emerald-500/[0.07] border-emerald-500/15',
    iconColor: 'text-emerald-600 dark:text-[#4cc38a]',
    badge: 'bg-emerald-500/12 text-emerald-700 dark:text-[#4cc38a] border-emerald-500/20',
    pip: 'bg-emerald-500 text-white',
    borderUnread: 'border-emerald-500/30',
  },
  rose: {
    bar: 'bg-rose-500',
    iconBox: 'bg-rose-500/12 border-rose-500/25',
    iconBoxMuted: 'bg-rose-500/[0.07] border-rose-500/15',
    iconColor: 'text-rose-600 dark:text-[#e5484d]',
    badge: 'bg-rose-500/12 text-rose-700 dark:text-[#f87171] border-rose-500/20',
    pip: 'bg-rose-500 text-white',
    borderUnread: 'border-rose-500/30',
  },
  amber: {
    bar: 'bg-amber-500',
    iconBox: 'bg-amber-500/12 border-amber-500/25',
    iconBoxMuted: 'bg-amber-500/[0.07] border-amber-500/15',
    iconColor: 'text-amber-600 dark:text-amber-400',
    badge: 'bg-amber-500/12 text-amber-700 dark:text-amber-300 border-amber-500/20',
    pip: 'bg-amber-500 text-white',
    borderUnread: 'border-amber-500/30',
  },
  blue: {
    bar: 'bg-[#0C7FF2] dark:bg-[#3b96f7]',
    iconBox: 'bg-[#0C7FF2]/12 border-[#0C7FF2]/25',
    iconBoxMuted: 'bg-[#0C7FF2]/[0.07] border-[#0C7FF2]/15',
    iconColor: 'text-[#0C7FF2] dark:text-[#58a6ff]',
    badge: 'bg-[#0C7FF2]/12 text-[#0C7FF2] dark:text-[#58a6ff] border-[#0C7FF2]/20',
    pip: 'bg-[#0C7FF2] text-white',
    borderUnread: 'border-[#0C7FF2]/35',
  },
  violet: {
    bar: 'bg-violet-500',
    iconBox: 'bg-violet-500/12 border-violet-500/25',
    iconBoxMuted: 'bg-violet-500/[0.07] border-violet-500/15',
    iconColor: 'text-violet-600 dark:text-violet-400',
    badge: 'bg-violet-500/12 text-violet-700 dark:text-violet-300 border-violet-500/20',
    pip: 'bg-violet-500 text-white',
    borderUnread: 'border-violet-500/30',
  },
  pink: {
    bar: 'bg-pink-500',
    iconBox: 'bg-pink-500/12 border-pink-500/25',
    iconBoxMuted: 'bg-pink-500/[0.07] border-pink-500/15',
    iconColor: 'text-pink-600 dark:text-pink-400',
    badge: 'bg-pink-500/12 text-pink-700 dark:text-pink-300 border-pink-500/20',
    pip: 'bg-pink-500 text-white',
    borderUnread: 'border-pink-500/30',
  },
  cyan: {
    bar: 'bg-cyan-500',
    iconBox: 'bg-cyan-500/12 border-cyan-500/25',
    iconBoxMuted: 'bg-cyan-500/[0.07] border-cyan-500/15',
    iconColor: 'text-cyan-600 dark:text-cyan-400',
    badge: 'bg-cyan-500/12 text-cyan-700 dark:text-cyan-300 border-cyan-500/20',
    pip: 'bg-cyan-500 text-white',
    borderUnread: 'border-cyan-500/30',
  },
  teal: {
    bar: 'bg-teal-500',
    iconBox: 'bg-teal-500/12 border-teal-500/25',
    iconBoxMuted: 'bg-teal-500/[0.07] border-teal-500/15',
    iconColor: 'text-teal-600 dark:text-teal-400',
    badge: 'bg-teal-500/12 text-teal-700 dark:text-teal-300 border-teal-500/20',
    pip: 'bg-teal-500 text-white',
    borderUnread: 'border-teal-500/30',
  },
  neutral: {
    bar: 'bg-[var(--text-muted)]',
    iconBox: 'bg-[var(--bg-subtle)] border-[var(--border-strong)]',
    iconBoxMuted: 'bg-[var(--bg-subtle)] border-[var(--border-subtle)]',
    iconColor: 'text-[var(--text-secondary)]',
    badge: 'bg-[var(--bg-subtle)] text-[var(--text-secondary)] border-[var(--border-subtle)]',
    pip: 'bg-[var(--text-secondary)] text-white',
    borderUnread: 'border-[var(--border-strong)]',
  },
};

function detectDeltaDirection(oldVal?: string, newVal?: string, hint?: string): number {
  const o = parseInt(oldVal || '', 10);
  const n = parseInt(newVal || '', 10);
  if (!Number.isNaN(o) && !Number.isNaN(n) && o !== n) return n > o ? 1 : -1;
  const text = `${newVal || ''} ${hint || ''}`;
  if (/(^|\s|\()-\d+/.test(text) || /azaldı|lost|unfollow|dropped|silindi|removed|уменьш/i.test(text)) return -1;
  if (/(^|\s|\()\+\d+/.test(text) || /artdı|gained|new|əlavə|увелич/i.test(text)) return 1;
  return 1;
}

const BADGE_LABELS: Record<string, Record<'az' | 'ru' | 'tr' | 'en', string>> = {
  follower_gained: { az: 'Yeni izləyici', ru: 'Новый подписчик', tr: 'Yeni takipçi', en: 'New follower' },
  follower_lost: { az: 'İzləyici çıxdı', ru: 'Отписка', tr: 'Takipçi çıktı', en: 'Unfollowed' },
  following_gained: { az: 'Yeni izləmə', ru: 'Новая подписка', tr: 'Yeni takip', en: 'New following' },
  following_lost: { az: 'İzləmədən çıxdı', ru: 'Снята подписка', tr: 'Takipten çıktı', en: 'Unfollowed' },
  followers: { az: 'İzləyicilər', ru: 'Подписчики', tr: 'Takipçiler', en: 'Followers' },
  following: { az: 'İzlənilənlər', ru: 'Подписки', tr: 'Takip edilen', en: 'Following' },
  spike: { az: 'Sürətli artım', ru: 'Скачок', tr: 'Hızlı artış', en: 'Spike' },
  pool: { az: 'Toplama', ru: 'Сводка', tr: 'Havuz özeti', en: 'Digest' },
  avatar: { az: 'Avatar', ru: 'Аватар', tr: 'Avatar', en: 'Avatar' },
  bio: { az: 'Bio', ru: 'Био', tr: 'Biyografi', en: 'Bio' },
  profile: { az: 'Profil', ru: 'Профиль', tr: 'Profil', en: 'Profile' },
  privacy_public: { az: 'Açıq hesab', ru: 'Открыт', tr: 'Herkese açık', en: 'Now public' },
  privacy_private: { az: 'Gizli hesab', ru: 'Закрыт', tr: 'Gizli hesap', en: 'Now private' },
  post_added: { az: 'Yeni post', ru: 'Новый пост', tr: 'Yeni gönderi', en: 'New post' },
  post_vanished: { az: 'Post silindi', ru: 'Пост удалён', tr: 'Gönderi silindi', en: 'Post removed' },
  posts: { az: 'Postlar', ru: 'Посты', tr: 'Gönderiler', en: 'Posts' },
  story_added: { az: 'Hekayə', ru: 'История', tr: 'Hikaye', en: 'Story' },
  story_vanished: { az: 'Hekayə silindi', ru: 'История удалена', tr: 'Hikaye silindi', en: 'Story removed' },
  highlight: { az: 'Highlight', ru: 'Актуальное', tr: 'Öne çıkan', en: 'Highlight' },
  highlight_vanished: { az: 'Highlight silindi', ru: 'Актуальное удалено', tr: 'Öne çıkan silindi', en: 'Highlight removed' },
  repost: { az: 'Repost', ru: 'Репост', tr: 'Repost', en: 'Repost' },
  repost_vanished: { az: 'Repost silindi', ru: 'Репост удалён', tr: 'Repost silindi', en: 'Repost removed' },
  comment: { az: 'Rəy', ru: 'Комментарий', tr: 'Yorum', en: 'Comment' },
  comment_deleted: { az: 'Rəy silindi', ru: 'Комментарий удалён', tr: 'Yorum silindi', en: 'Comment deleted' },
  system: { az: 'Sistem', ru: 'Система', tr: 'Sistem', en: 'System' },
};

function labelFor(key: string, lang: Language): string {
  const row = BADGE_LABELS[key] || BADGE_LABELS.system;
  if (lang === 'az' || lang === 'ru' || lang === 'tr') return row[lang];
  return row.en;
}

export function resolveEventVisual(
  eventType: string,
  lang: Language,
  opts?: { oldValue?: string; newValue?: string; hintText?: string }
): EventVisualSpec {
  const type = (eventType || '').toLowerCase().trim();
  const dir = detectDeltaDirection(opts?.oldValue, opts?.newValue, opts?.hintText);

  switch (type) {
    case 'follower_gained':
      return {
        icon: UserPlus,
        pipIcon: Plus,
        tone: 'emerald',
        category: 'activity',
        profileTab: 'timeline',
        badgeText: labelFor('follower_gained', lang),
      };
    case 'follower_lost':
      return {
        icon: UserMinus,
        pipIcon: Minus,
        tone: 'rose',
        category: 'activity',
        profileTab: 'timeline',
        badgeText: labelFor('follower_lost', lang),
      };
    case 'following_gained':
      return {
        icon: Users,
        pipIcon: Plus,
        tone: 'blue',
        category: 'activity',
        profileTab: 'timeline',
        badgeText: labelFor('following_gained', lang),
      };
    case 'following_lost':
      return {
        icon: UserMinus,
        pipIcon: Minus,
        tone: 'amber',
        category: 'activity',
        profileTab: 'timeline',
        badgeText: labelFor('following_lost', lang),
      };
    case 'followers_change':
    case 'follower_count_change':
      return {
        icon: dir < 0 ? TrendingDown : TrendingUp,
        tone: dir < 0 ? 'rose' : 'emerald',
        category: 'activity',
        profileTab: 'timeline',
        badgeText: labelFor('followers', lang),
      };
    case 'following_change':
    case 'following_count_change':
      return {
        icon: dir < 0 ? TrendingDown : Users,
        tone: dir < 0 ? 'amber' : 'blue',
        category: 'activity',
        profileTab: 'timeline',
        badgeText: labelFor('following', lang),
      };
    case 'follower_spike':
      return {
        icon: Zap,
        tone: 'amber',
        category: 'activity',
        profileTab: 'timeline',
        badgeText: labelFor('spike', lang),
      };
    case 'follower_pool_flush':
    case 'following_pool_flush':
      return {
        icon: Layers,
        tone: 'blue',
        category: 'activity',
        profileTab: 'timeline',
        badgeText: labelFor('pool', lang),
      };
    case 'avatar_change':
      return {
        icon: ImageIcon,
        tone: 'violet',
        category: 'profile',
        profileTab: 'timeline',
        badgeText: labelFor('avatar', lang),
      };
    case 'bio_change':
      return {
        icon: FileText,
        tone: 'teal',
        category: 'profile',
        profileTab: 'timeline',
        badgeText: labelFor('bio', lang),
      };
    case 'username_change':
    case 'full_name_change':
    case 'name_change':
      return {
        icon: AtSign,
        tone: 'teal',
        category: 'profile',
        profileTab: 'timeline',
        badgeText: labelFor('profile', lang),
      };
    case 'privacy_change': {
      const text = `${opts?.newValue || ''} ${opts?.hintText || ''}`.toLowerCase();
      const isNowPrivate =
        opts?.newValue === 'true' ||
        text.includes('gizli') ||
        text.includes('private') ||
        text.includes('закрыт') ||
        text.includes('kapalı');
      return {
        icon: isNowPrivate ? Lock : Unlock,
        tone: isNowPrivate ? 'amber' : 'emerald',
        category: 'privacy',
        profileTab: 'timeline',
        badgeText: labelFor(isNowPrivate ? 'privacy_private' : 'privacy_public', lang),
      };
    }
    case 'post_added':
      return {
        icon: Grid,
        pipIcon: Plus,
        tone: 'emerald',
        category: 'activity',
        profileTab: 'gallery',
        badgeText: labelFor('post_added', lang),
      };
    case 'post_count_change':
      return {
        icon: Grid,
        pipIcon: dir < 0 ? Minus : Plus,
        tone: dir < 0 ? 'rose' : 'blue',
        category: 'activity',
        profileTab: 'gallery',
        badgeText: labelFor('posts', lang),
      };
    case 'post_vanished':
      return {
        icon: EyeOff,
        pipIcon: Trash2,
        tone: 'rose',
        category: 'activity',
        profileTab: 'gallery',
        badgeText: labelFor('post_vanished', lang),
      };
    case 'story_added':
    case 'story_posted':
      return {
        icon: PlayCircle,
        tone: 'pink',
        category: 'activity',
        profileTab: 'gallery',
        badgeText: labelFor('story_added', lang),
      };
    case 'story_vanished':
      return {
        icon: History,
        pipIcon: Trash2,
        tone: 'rose',
        category: 'activity',
        profileTab: 'gallery',
        badgeText: labelFor('story_vanished', lang),
      };
    case 'highlight_added':
    case 'highlight_updated':
      return {
        icon: Bookmark,
        tone: 'cyan',
        category: 'activity',
        profileTab: 'gallery',
        badgeText: labelFor('highlight', lang),
      };
    case 'highlight_vanished':
    case 'highlight_item_vanished':
      return {
        icon: Bookmark,
        pipIcon: Trash2,
        tone: 'rose',
        category: 'activity',
        profileTab: 'gallery',
        badgeText: labelFor('highlight_vanished', lang),
      };
    case 'repost_added':
      return {
        icon: Repeat2,
        tone: 'violet',
        category: 'activity',
        profileTab: 'reposts',
        badgeText: labelFor('repost', lang),
      };
    case 'repost_vanished':
      return {
        icon: Repeat2,
        pipIcon: Trash2,
        tone: 'rose',
        category: 'activity',
        profileTab: 'reposts',
        badgeText: labelFor('repost_vanished', lang),
      };
    case 'comment_tracker_new':
      return {
        icon: MessageSquare,
        tone: 'blue',
        category: 'activity',
        profileTab: 'comments',
        badgeText: labelFor('comment', lang),
      };
    case 'comment_tracker_deleted':
    case 'comment_deleted':
      return {
        icon: MessageSquareOff,
        tone: 'rose',
        category: 'activity',
        profileTab: 'comments',
        badgeText: labelFor('comment_deleted', lang),
      };
    default:
      return {
        icon: Bell,
        tone: 'blue',
        category: 'system',
        profileTab: 'timeline',
        badgeText: labelFor('system', lang),
      };
  }
}

export function normalizeEpochMs(raw: number | string | null | undefined): number {
  if (raw == null) return 0;
  if (typeof raw === 'number') {
    if (!Number.isFinite(raw) || raw <= 0) return 0;
    if (raw < 100_000_000_000) return Math.round(raw * 1000);
    if (raw > 10_000_000_000_000) return Math.round(raw / 1000);
    return Math.round(raw);
  }
  const s = String(raw).trim();
  if (!s) return 0;
  if (/^\d+(\.\d+)?$/.test(s)) {
    return normalizeEpochMs(parseFloat(s));
  }
  const parsed = Date.parse(s);
  return Number.isNaN(parsed) ? 0 : parsed;
}

export function formatRelativeTime(ts: number | string | null | undefined, lang: Language): string {
  const ms = normalizeEpochMs(ts);
  if (!ms) return '—';
  const diffSec = Math.floor((Date.now() - ms) / 1000);
  if (diffSec < 45) {
    if (lang === 'az') return 'İndicə';
    if (lang === 'ru') return 'Только что';
    if (lang === 'tr') return 'Az önce';
    return 'Just now';
  }
  const diffMin = Math.floor(diffSec / 60);
  if (diffMin < 60) {
    if (lang === 'az') return `${diffMin} dəq əvvəl`;
    if (lang === 'ru') return `${diffMin} мин назад`;
    if (lang === 'tr') return `${diffMin} dk önce`;
    return `${diffMin}m ago`;
  }
  const diffHr = Math.floor(diffMin / 60);
  if (diffHr < 24) {
    if (lang === 'az') return `${diffHr} saat əvvəl`;
    if (lang === 'ru') return `${diffHr} ч назад`;
    if (lang === 'tr') return `${diffHr} sa önce`;
    return `${diffHr}h ago`;
  }
  const diffDay = Math.floor(diffHr / 24);
  if (diffDay < 7) {
    if (lang === 'az') return `${diffDay} gün əvvəl`;
    if (lang === 'ru') return `${diffDay} дн назад`;
    if (lang === 'tr') return `${diffDay} gün önce`;
    return `${diffDay}d ago`;
  }
  const locale = getLocaleTag(lang);
  return new Date(ms).toLocaleDateString(locale, { day: '2-digit', month: 'short', year: 'numeric' });
}

export function formatDateBucketLabel(ts: number | string, lang: Language): { key: string; label: string } {
  const ms = normalizeEpochMs(ts) || Date.now();
  const d = new Date(ms);
  const now = new Date();
  const startOfToday = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
  const startOfTarget = new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime();
  const dayDiff = Math.round((startOfToday - startOfTarget) / (24 * 60 * 60 * 1000));
  const key = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
  if (dayDiff === 0) {
    const label = lang === 'az' ? 'Bu gün' : lang === 'ru' ? 'Сегодня' : lang === 'tr' ? 'Bugün' : 'Today';
    return { key, label };
  }
  if (dayDiff === 1) {
    const label = lang === 'az' ? 'Dünən' : lang === 'ru' ? 'Вчера' : lang === 'tr' ? 'Dün' : 'Yesterday';
    return { key, label };
  }
  const locale = getLocaleTag(lang);
  return {
    key,
    label: d.toLocaleDateString(locale, { day: 'numeric', month: 'long', year: d.getFullYear() !== now.getFullYear() ? 'numeric' : undefined }),
  };
}
