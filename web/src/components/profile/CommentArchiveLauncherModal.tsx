import React, { useEffect, useMemo, useState } from 'react';
import { ArchivedMedia } from '../../types';
import { useI18n } from '../../i18n';
import { Button } from '../common/Button';
import {
  X,
  Search,
  Check,
  Play,
  Film,
  Image as ImageIcon,
  MessageSquare,
  SlidersHorizontal,
} from 'lucide-react';

interface CommentArchiveLauncherModalProps {
  isOpen: boolean;
  username: string;
  posts: ArchivedMedia[];
  commentCountsByShortcode: Record<string, number>;
  launching?: boolean;
  onClose: () => void;
  onLaunch: (params: {
    shortcodes: string[];
    concurrency: number;
    limitPerPost: number;
  }) => void;
}

const CONCURRENCY_OPTIONS = [1, 2, 3, 4, 5];
const LIMIT_OPTIONS = [
  { value: 500, label: '500' },
  { value: 1000, label: '1,000' },
  { value: 2500, label: '2,500' },
  { value: 10000, label: 'MAX' },
];

export function extractPostShortcode(item: ArchivedMedia): string {
  const id = item.id || '';
  if (id.startsWith('post_')) return id.slice(5);
  if (id.startsWith('reel_')) return id.slice(5);
  return id;
}

export const CommentArchiveLauncherModal: React.FC<CommentArchiveLauncherModalProps> = ({
  isOpen,
  username,
  posts,
  commentCountsByShortcode,
  launching = false,
  onClose,
  onLaunch,
}) => {
  const { language } = useI18n();
  const [concurrency, setConcurrency] = useState<number>(2);
  const [limitPerPost, setLimitPerPost] = useState<number>(1000);
  const [query, setQuery] = useState('');
  const [selected, setSelected] = useState<Set<string>>(new Set());
  const [brokenThumbs, setBrokenThumbs] = useState<Record<string, boolean>>({});

  const ui = useMemo(() => {
    if (language === 'az') {
      return {
        title: 'Rəy Arxivləşdirmə',
        subtitle: `@${username} paylaşımlarından rəyləri topla`,
        concurrency: 'Paralel sorğu',
        maxPerPost: 'Paylaşım başına limit',
        allPosts: 'Hamısı',
        unscanned: 'Arxivlənməmiş',
        last25: 'Son 25',
        last50: 'Son 50',
        clear: 'Təmizlə',
        searchPlaceholder: 'Shortcode və ya açıqlama axtar...',
        selectedCount: (n: number) => `${n} paylaşım seçildi`,
        noPosts: 'Bu hesab üçün hələ arxivlənmiş paylaşım yoxdur.',
        noMatches: 'Axtarışa uyğun paylaşım tapılmadı.',
        cancel: 'Ləğv et',
        start: (n: number) => `Arxivləşdirməni Başlat (${n})`,
        commentsLabel: 'rəy',
        unscannedTag: 'Yeni',
      };
    }
    if (language === 'tr') {
      return {
        title: 'Yorum Arşivleme',
        subtitle: `@${username} gönderilerinden yorumları topla`,
        concurrency: 'Eşzamanlılık',
        maxPerPost: 'Gönderi başı limit',
        allPosts: 'Tümü',
        unscanned: 'Taranmamış',
        last25: 'Son 25',
        last50: 'Son 50',
        clear: 'Temizle',
        searchPlaceholder: 'Shortcode veya açıklama ara...',
        selectedCount: (n: number) => `${n} gönderi seçildi`,
        noPosts: 'Bu hesap için henüz arşivlenmiş gönderi yok.',
        noMatches: 'Eşleşen gönderi bulunamadı.',
        cancel: 'İptal',
        start: (n: number) => `Arşivlemeyi Başlat (${n})`,
        commentsLabel: 'yorum',
        unscannedTag: 'Yeni',
      };
    }
    if (language === 'ru') {
      return {
        title: 'Архивация комментариев',
        subtitle: `Сбор комментариев для @${username}`,
        concurrency: 'Потоки',
        maxPerPost: 'Лимит на пост',
        allPosts: 'Все',
        unscanned: 'Новые',
        last25: 'Посл. 25',
        last50: 'Посл. 50',
        clear: 'Сброс',
        searchPlaceholder: 'Поиск по shortcode или описанию...',
        selectedCount: (n: number) => `Выбрано постов: ${n}`,
        noPosts: 'Для этого профиля пока нет архивных постов.',
        noMatches: 'Посты не найдены.',
        cancel: 'Отмена',
        start: (n: number) => `Запустить (${n})`,
        commentsLabel: 'комм.',
        unscannedTag: 'Новый',
      };
    }
    return {
      title: 'Archive Comments',
      subtitle: `Collect comments from @${username}'s posts`,
      concurrency: 'Concurrency',
      maxPerPost: 'Max per post',
      allPosts: 'All',
      unscanned: 'Unscanned',
      last25: 'Last 25',
      last50: 'Last 50',
      clear: 'Clear',
      searchPlaceholder: 'Search by shortcode or caption...',
      selectedCount: (n: number) => `${n} post${n === 1 ? '' : 's'} selected`,
      noPosts: 'No archived posts available for this profile yet.',
      noMatches: 'No matching posts found.',
      cancel: 'Cancel',
      start: (n: number) => `Start Archiving (${n})`,
      commentsLabel: 'comments',
      unscannedTag: 'New',
    };
  }, [language, username]);

  const normalizedPosts = useMemo(() => {
    const seen = new Set<string>();
    const out: Array<{ item: ArchivedMedia; shortcode: string; count: number }> = [];
    for (const item of posts) {
      if (item.media_type !== 'post' && item.media_type !== 'reel') continue;
      const sc = extractPostShortcode(item);
      if (!sc || seen.has(sc)) continue;
      seen.add(sc);
      out.push({ item, shortcode: sc, count: commentCountsByShortcode[sc] || 0 });
    }
    return out;
  }, [posts, commentCountsByShortcode]);

  const unscannedShortcodes = useMemo(
    () => normalizedPosts.filter((p) => p.count === 0).map((p) => p.shortcode),
    [normalizedPosts]
  );

  useEffect(() => {
    if (!isOpen) return;
    setQuery('');
    const initial =
      unscannedShortcodes.length > 0
        ? unscannedShortcodes.slice(0, 50)
        : normalizedPosts.slice(0, 25).map((p) => p.shortcode);
    setSelected(new Set(initial));
  }, [isOpen, normalizedPosts, unscannedShortcodes]);

  useEffect(() => {
    if (!isOpen) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [isOpen, onClose]);

  const filteredPosts = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return normalizedPosts;
    return normalizedPosts.filter(
      (p) =>
        p.shortcode.toLowerCase().includes(q) ||
        (p.item.caption || '').toLowerCase().includes(q)
    );
  }, [normalizedPosts, query]);

  if (!isOpen) return null;

  const togglePost = (sc: string) => {
    setSelected((prev) => {
      const next = new Set(prev);
      if (next.has(sc)) next.delete(sc);
      else next.add(sc);
      return next;
    });
  };

  const handleLaunch = () => {
    const ordered = normalizedPosts
      .map((p) => p.shortcode)
      .filter((sc) => selected.has(sc));
    if (ordered.length === 0) return;
    onLaunch({
      shortcodes: ordered,
      concurrency,
      limitPerPost,
    });
  };

  return (
    <div
      role="dialog"
      aria-modal="true"
      className="fixed inset-0 z-50 flex items-center justify-center p-3 sm:p-5 bg-black/60 backdrop-blur-[2px] animate-backdrop"
      onClick={(e) => {
        if (e.target === e.currentTarget) onClose();
      }}
    >
      <div className="w-full max-w-2xl max-h-[88vh] flex flex-col rounded-2xl bg-[var(--bg-surface)] border border-[var(--border-strong)] shadow-2xl overflow-hidden animate-panel">
        {/* Header */}
        <div className="px-5 py-4 border-b border-[var(--border-subtle)] flex items-center justify-between gap-3 shrink-0">
          <div className="flex items-center gap-3 min-w-0">
            <div className="w-9 h-9 rounded-xl bg-[var(--accent-soft)] text-[#0C7FF2] dark:text-[#58A6FF] flex items-center justify-center shrink-0">
              <MessageSquare size={17} strokeWidth={1.75} />
            </div>
            <div className="min-w-0">
              <h2 className="text-sm font-semibold text-[var(--text-primary)] truncate">
                {ui.title}
              </h2>
              <p className="text-xs text-[var(--text-muted)] truncate">{ui.subtitle}</p>
            </div>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label={ui.cancel}
            className="w-8 h-8 rounded-lg bg-[var(--bg-subtle)] border border-[var(--border-subtle)] text-[var(--text-secondary)] hover:text-[var(--text-primary)] flex items-center justify-center shrink-0"
          >
            <X size={15} strokeWidth={1.75} />
          </button>
        </div>

        {/* Body */}
        <div className="flex-1 overflow-y-auto p-5 space-y-4">
          {/* Speed & Limit Controls */}
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <div className="rounded-xl bg-[var(--bg-subtle)] border border-[var(--border-subtle)] p-3 space-y-2">
              <div className="flex items-center gap-1.5 text-[11px] font-medium text-[var(--text-muted)]">
                <SlidersHorizontal size={12} />
                <span>{ui.concurrency}</span>
              </div>
              <div className="grid grid-cols-5 gap-1">
                {CONCURRENCY_OPTIONS.map((c) => (
                  <button
                    key={c}
                    type="button"
                    onClick={() => setConcurrency(c)}
                    className={`h-8 rounded-lg text-xs font-mono font-medium border transition-colors ${
                      concurrency === c
                        ? 'bg-[#0C7FF2] text-white border-[#0C7FF2]'
                        : 'bg-[var(--bg-surface)] text-[var(--text-secondary)] border-[var(--border-subtle)] hover:border-[var(--border-strong)]'
                    }`}
                  >
                    {c}x
                  </button>
                ))}
              </div>
            </div>

            <div className="rounded-xl bg-[var(--bg-subtle)] border border-[var(--border-subtle)] p-3 space-y-2">
              <div className="text-[11px] font-medium text-[var(--text-muted)]">
                {ui.maxPerPost}
              </div>
              <div className="grid grid-cols-4 gap-1">
                {LIMIT_OPTIONS.map((opt) => (
                  <button
                    key={opt.value}
                    type="button"
                    onClick={() => setLimitPerPost(opt.value)}
                    className={`h-8 rounded-lg text-xs font-mono font-medium border transition-colors ${
                      limitPerPost === opt.value
                        ? 'bg-[#0C7FF2] text-white border-[#0C7FF2]'
                        : 'bg-[var(--bg-surface)] text-[var(--text-secondary)] border-[var(--border-subtle)] hover:border-[var(--border-strong)]'
                    }`}
                  >
                    {opt.label}
                  </button>
                ))}
              </div>
            </div>
          </div>

          {/* Quick Selection Chips */}
          <div className="flex flex-wrap items-center gap-1.5">
            <button
              type="button"
              onClick={() => setSelected(new Set(normalizedPosts.map((p) => p.shortcode)))}
              className="h-7 px-2.5 rounded-lg text-xs font-medium bg-[var(--bg-subtle)] border border-[var(--border-subtle)] text-[var(--text-secondary)] hover:text-[var(--text-primary)] hover:border-[var(--border-strong)]"
            >
              {ui.allPosts} ({normalizedPosts.length})
            </button>
            <button
              type="button"
              onClick={() => setSelected(new Set(unscannedShortcodes))}
              className="h-7 px-2.5 rounded-lg text-xs font-medium bg-[var(--bg-subtle)] border border-[var(--border-subtle)] text-[var(--text-secondary)] hover:text-[var(--text-primary)] hover:border-[var(--border-strong)]"
            >
              {ui.unscanned} ({unscannedShortcodes.length})
            </button>
            <button
              type="button"
              onClick={() =>
                setSelected(new Set(normalizedPosts.slice(0, 25).map((p) => p.shortcode)))
              }
              className="h-7 px-2.5 rounded-lg text-xs font-medium bg-[var(--bg-subtle)] border border-[var(--border-subtle)] text-[var(--text-secondary)] hover:text-[var(--text-primary)] hover:border-[var(--border-strong)]"
            >
              {ui.last25}
            </button>
            <button
              type="button"
              onClick={() =>
                setSelected(new Set(normalizedPosts.slice(0, 50).map((p) => p.shortcode)))
              }
              className="h-7 px-2.5 rounded-lg text-xs font-medium bg-[var(--bg-subtle)] border border-[var(--border-subtle)] text-[var(--text-secondary)] hover:text-[var(--text-primary)] hover:border-[var(--border-strong)]"
            >
              {ui.last50}
            </button>
            <button
              type="button"
              onClick={() => setSelected(new Set())}
              className="h-7 px-2.5 rounded-lg text-xs font-medium bg-transparent border border-[var(--border-subtle)] text-[var(--text-muted)] hover:text-[var(--text-primary)]"
            >
              {ui.clear}
            </button>
          </div>

          {/* Search */}
          <div className="relative">
            <Search
              size={14}
              className="absolute left-3 top-1/2 -translate-y-1/2 text-[var(--text-muted)]"
            />
            <input
              type="text"
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              placeholder={ui.searchPlaceholder}
              className="w-full h-9 pl-9 pr-3 rounded-xl bg-[var(--bg-subtle)] border border-[var(--border-subtle)] text-xs text-[var(--text-primary)] placeholder:text-[var(--text-muted)] focus:outline-none focus:border-[#0C7FF2]"
            />
          </div>

          {/* Post List */}
          {normalizedPosts.length === 0 ? (
            <div className="py-10 text-center text-xs text-[var(--text-muted)]">
              {ui.noPosts}
            </div>
          ) : filteredPosts.length === 0 ? (
            <div className="py-8 text-center text-xs text-[var(--text-muted)]">
              {ui.noMatches}
            </div>
          ) : (
            <div className="space-y-1.5 max-h-[340px] overflow-y-auto pr-1">
              {filteredPosts.map(({ item, shortcode, count }) => {
                const isSelected = selected.has(shortcode);
                const thumbSrc =
                  item.relative_file_path && !item.relative_file_path.endsWith('.mp4')
                    ? item.relative_file_path.startsWith('/')
                      ? item.relative_file_path
                      : `/${item.relative_file_path}`
                    : null;
                return (
                  <button
                    key={shortcode}
                    type="button"
                    onClick={() => togglePost(shortcode)}
                    className={`w-full p-2.5 rounded-xl border text-left flex items-center gap-3 transition-colors ${
                      isSelected
                        ? 'bg-[var(--accent-soft)] border-[#0C7FF2]/50'
                        : 'bg-[var(--bg-subtle)] border-[var(--border-subtle)] hover:border-[var(--border-strong)]'
                    }`}
                  >
                    <div
                      className={`w-5 h-5 rounded-md border flex items-center justify-center shrink-0 transition-colors ${
                        isSelected
                          ? 'bg-[#0C7FF2] border-[#0C7FF2] text-white'
                          : 'bg-[var(--bg-surface)] border-[var(--border-strong)]'
                      }`}
                    >
                      {isSelected && <Check size={12} strokeWidth={2.5} />}
                    </div>

                    <div className="w-10 h-10 rounded-lg bg-[var(--bg-surface)] border border-[var(--border-subtle)] overflow-hidden flex items-center justify-center shrink-0">
                      {thumbSrc && !brokenThumbs[shortcode] ? (
                        <img
                          src={thumbSrc}
                          alt=""
                          onError={() =>
                            setBrokenThumbs((prev) => ({ ...prev, [shortcode]: true }))
                          }
                          className="w-full h-full object-cover"
                        />
                      ) : item.media_type === 'reel' ? (
                        <Film size={15} className="text-[var(--text-muted)]" />
                      ) : (
                        <ImageIcon size={15} className="text-[var(--text-muted)]" />
                      )}
                    </div>

                    <div className="flex-1 min-w-0">
                      <div className="flex items-center gap-1.5">
                        <span className="text-xs font-mono font-medium text-[var(--text-primary)] truncate">
                          {shortcode}
                        </span>
                        <span className="text-[10px] uppercase px-1.5 py-0.5 rounded bg-[var(--bg-surface)] border border-[var(--border-subtle)] text-[var(--text-muted)]">
                          {item.media_type}
                        </span>
                      </div>
                      <p className="text-[11px] text-[var(--text-muted)] truncate mt-0.5">
                        {item.caption || '—'}
                      </p>
                    </div>

                    <div className="shrink-0">
                      {count > 0 ? (
                        <span className="text-[11px] font-mono tabular-nums px-2 py-0.5 rounded-md bg-[var(--bg-surface)] border border-[var(--border-subtle)] text-[var(--text-secondary)]">
                          {count.toLocaleString()} {ui.commentsLabel}
                        </span>
                      ) : (
                        <span className="text-[11px] font-medium px-2 py-0.5 rounded-md bg-amber-500/12 text-amber-600 dark:text-amber-400 border border-amber-500/25">
                          {ui.unscannedTag}
                        </span>
                      )}
                    </div>
                  </button>
                );
              })}
            </div>
          )}
        </div>

        {/* Footer */}
        <div className="px-5 py-3.5 border-t border-[var(--border-subtle)] bg-[var(--bg-surface)] flex items-center justify-between gap-3 shrink-0">
          <span className="text-xs font-medium text-[var(--text-secondary)] tabular-nums">
            {ui.selectedCount(selected.size)}
          </span>
          <div className="flex items-center gap-2">
            <Button type="button" size="sm" variant="secondary" onClick={onClose}>
              {ui.cancel}
            </Button>
            <Button
              type="button"
              size="sm"
              variant="primary"
              icon={<Play size={13} strokeWidth={2} />}
              disabled={selected.size === 0 || launching}
              onClick={handleLaunch}
            >
              {ui.start(selected.size)}
            </Button>
          </div>
        </div>
      </div>
    </div>
  );
};
