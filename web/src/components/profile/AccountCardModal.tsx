import React, { useEffect, useMemo, useState, useCallback } from 'react';
import { Target, TargetAboutResponse } from '../../types';
import { api } from '../../api/client';
import { encodeQrCode } from '../../utils/qrCode';
import { useI18n } from '../../i18n';
import {
  X,
  RefreshCw,
  Copy,
  Check,
  Download,
  Calendar,
  MapPin,
  BadgeCheck,
  Lock,
  Globe,
  User,
} from 'lucide-react';

interface AccountCardModalProps {
  isOpen: boolean;
  target: Target;
  onClose: () => void;
}

function formatCompactCount(n: number): string {
  const value = Math.max(0, Number(n || 0));
  if (value >= 1_000_000) return `${(value / 1_000_000).toFixed(1).replace(/\.0$/, '')}M`;
  if (value >= 10_000) return `${(value / 1_000).toFixed(1).replace(/\.0$/, '')}K`;
  return value.toLocaleString();
}

export const AccountCardModal: React.FC<AccountCardModalProps> = ({ isOpen, target, onClose }) => {
  const { language } = useI18n();
  const [rendered, setRendered] = useState(isOpen);
  const [visible, setVisible] = useState(false);
  const [about, setAbout] = useState<TargetAboutResponse | null>(null);
  const [loadingAbout, setLoadingAbout] = useState(false);
  const [copied, setCopied] = useState(false);
  const [bioExpanded, setBioExpanded] = useState(false);
  const [avatarFailed, setAvatarFailed] = useState(false);

  const cleanUsername = (target.username || '').replace(/^@/, '').trim();
  const profileUrl = `https://www.instagram.com/${cleanUsername}/`;

  const labels = useMemo(() => {
    if (language === 'az') {
      return {
        title: 'Hesab Kartı',
        bio: 'Bioqrafiya',
        more: 'Daha çox',
        less: 'Gizlət',
        followers: 'İzləyici',
        following: 'İzlənilən',
        posts: 'Paylaşım',
        joined: 'Yaradılma tarixi',
        country: 'Yerləşdiyi ölkə',
        privateAcc: 'Gizli hesab',
        publicAcc: 'Açıq hesab',
        unavailable: 'Məlumat paylaşılmayıb',
        sessionHint: 'Tarix və ölkə üçün sessiya lazımdır',
        qrHint: 'Profilə keçmək üçün QR kodu skan edin',
        copy: 'Linki kopyala',
        copied: 'Kopyalandı',
        download: 'Kartı yüklə',
        refresh: 'Yenilə',
        close: 'Bağla',
      };
    }
    if (language === 'tr') {
      return {
        title: 'Hesap Kartı',
        bio: 'Biyografi',
        more: 'Devamı',
        less: 'Gizle',
        followers: 'Takipçi',
        following: 'Takip',
        posts: 'Gönderi',
        joined: 'Katılma tarihi',
        country: 'Bulunduğu ülke',
        privateAcc: 'Gizli hesap',
        publicAcc: 'Herkese açık',
        unavailable: 'Paylaşılmamış',
        sessionHint: 'Tarih ve ülke için oturum gerekli',
        qrHint: 'Profili açmak için QR kodu tarayın',
        copy: 'Bağlantıyı kopyala',
        copied: 'Kopyalandı',
        download: 'Kartı indir',
        refresh: 'Yenile',
        close: 'Kapat',
      };
    }
    if (language === 'ru') {
      return {
        title: 'Карточка аккаунта',
        bio: 'О себе',
        more: 'Ещё',
        less: 'Скрыть',
        followers: 'Подписчики',
        following: 'Подписки',
        posts: 'Публикации',
        joined: 'Дата создания',
        country: 'Страна аккаунта',
        privateAcc: 'Закрытый',
        publicAcc: 'Открытый',
        unavailable: 'Не указано',
        sessionHint: 'Требуется сессия для даты и страны',
        qrHint: 'Отсканируйте QR-код, чтобы открыть профиль',
        copy: 'Копировать ссылку',
        copied: 'Скопировано',
        download: 'Скачать карту',
        refresh: 'Обновить',
        close: 'Закрыть',
      };
    }
    return {
      title: 'Account Card',
      bio: 'Bio',
      more: 'More',
      less: 'Less',
      followers: 'Followers',
      following: 'Following',
      posts: 'Posts',
      joined: 'Date joined',
      country: 'Account based in',
      privateAcc: 'Private account',
      publicAcc: 'Public account',
      unavailable: 'Not shared',
      sessionHint: 'Session required for joined date & region',
      qrHint: 'Scan QR code to open this profile',
      copy: 'Copy link',
      copied: 'Copied',
      download: 'Save card',
      refresh: 'Refresh',
      close: 'Close',
    };
  }, [language]);

  // Smooth enter & exit animation lifecycle
  useEffect(() => {
    if (isOpen) {
      setRendered(true);
      setAvatarFailed(false);
      setBioExpanded(false);
      const raf = window.requestAnimationFrame(() => {
        window.requestAnimationFrame(() => setVisible(true));
      });
      return () => window.cancelAnimationFrame(raf);
    } else {
      setVisible(false);
      const timer = window.setTimeout(() => setRendered(false), 230);
      return () => window.clearTimeout(timer);
    }
  }, [isOpen]);

  const fetchAbout = useCallback(
    async (forceRefresh = false) => {
      setLoadingAbout(true);
      try {
        const res = await api.getTargetAbout(target.id, forceRefresh);
        setAbout(res);
      } catch {
      } finally {
        setLoadingAbout(false);
      }
    },
    [target.id]
  );

  useEffect(() => {
    if (!isOpen) return;
    setAbout({
      target_id: target.id,
      username: target.username,
      joined_date: target.account_joined_date ?? null,
      country: target.account_country ?? null,
      is_verified: Boolean(target.is_verified),
      requires_session: false,
      checked_at: target.account_about_checked_at ?? 0,
    });
    fetchAbout(false);
  }, [isOpen, target.id, target.username, target.account_joined_date, target.account_country, target.is_verified, target.account_about_checked_at, fetchAbout]);

  useEffect(() => {
    if (!isOpen) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [isOpen, onClose]);

  const qr = useMemo(() => encodeQrCode(profileUrl), [profileUrl]);

  const joinedDate = about?.joined_date || target.account_joined_date || null;
  const country = about?.country || target.account_country || null;
  const isVerified = Boolean(about?.is_verified || target.is_verified);
  const bioText = (target.biography || '').trim();
  const isLongBio = bioText.length > 110 || bioText.split('\n').length > 3;

  const avatarSrc = target.profile_pic_path
    ? target.profile_pic_path.startsWith('/')
      ? target.profile_pic_path
      : `/${target.profile_pic_path}`
    : null;

  const handleCopyLink = async () => {
    try {
      await navigator.clipboard.writeText(profileUrl);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1800);
    } catch {}
  };

  const handleDownloadCard = () => {
    const canvas = document.createElement('canvas');
    const w = 960;
    const h = bioText ? 1280 : 1140;
    canvas.width = w;
    canvas.height = h;
    const ctx = canvas.getContext('2d');
    if (!ctx) return;

    const isDark = document.documentElement.classList.contains('dark');
    const bg = isDark ? '#17191F' : '#FFFFFF';
    const surface = isDark ? '#21242D' : '#F3F5F9';
    const textPrimary = isDark ? '#F5F7FA' : '#11141A';
    const textSecondary = isDark ? '#9BA3B4' : '#5F6778';
    const accent = '#0C7FF2';

    const roundRect = (x: number, y: number, rw: number, rh: number, r: number, fill: string) => {
      ctx.beginPath();
      ctx.moveTo(x + r, y);
      ctx.arcTo(x + rw, y, x + rw, y + rh, r);
      ctx.arcTo(x + rw, y + rh, x, y + rh, r);
      ctx.arcTo(x, y + rh, x, y, r);
      ctx.arcTo(x, y, x + rw, y, r);
      ctx.closePath();
      ctx.fillStyle = fill;
      ctx.fill();
    };

    roundRect(0, 0, w, h, 48, bg);

    // Header text
    ctx.textAlign = 'center';
    ctx.fillStyle = textPrimary;
    ctx.font = '600 40px system-ui, sans-serif';
    ctx.fillText(target.full_name?.trim() || `@${cleanUsername}`, w / 2, 118);

    ctx.fillStyle = textSecondary;
    ctx.font = '500 28px system-ui, sans-serif';
    ctx.fillText(`@${cleanUsername}`, w / 2, 162);

    let y = 205;
    if (bioText) {
      roundRect(64, y, w - 128, 120, 28, surface);
      ctx.fillStyle = textSecondary;
      ctx.font = '400 24px system-ui, sans-serif';
      const singleLine = bioText.replace(/\s+/g, ' ').slice(0, 110);
      ctx.fillText(singleLine, w / 2, y + 68);
      y += 148;
    }

    // Metrics
    roundRect(64, y, w - 128, 132, 28, surface);
    const cols = [
      { v: formatCompactCount(target.followers_count), l: labels.followers },
      { v: formatCompactCount(target.following_count), l: labels.following },
      { v: formatCompactCount(target.media_count), l: labels.posts },
    ];
    cols.forEach((c, i) => {
      const cx = 64 + ((w - 128) / 3) * (i + 0.5);
      ctx.fillStyle = textPrimary;
      ctx.font = '600 34px system-ui, sans-serif';
      ctx.fillText(c.v, cx, y + 60);
      ctx.fillStyle = textSecondary;
      ctx.font = '500 22px system-ui, sans-serif';
      ctx.fillText(c.l, cx, y + 100);
    });
    y += 164;

    // Joined & Country
    roundRect(64, y, w - 128, 148, 28, surface);
    ctx.textAlign = 'left';
    ctx.fillStyle = textSecondary;
    ctx.font = '500 22px system-ui, sans-serif';
    ctx.fillText(labels.joined, 102, y + 54);
    ctx.fillText(labels.country, 102, y + 114);
    ctx.textAlign = 'right';
    ctx.fillStyle = textPrimary;
    ctx.font = '600 24px system-ui, sans-serif';
    ctx.fillText(joinedDate || labels.unavailable, w - 102, y + 54);
    ctx.fillText(country || labels.unavailable, w - 102, y + 114);
    y += 184;

    // White QR block
    const qrBox = 380;
    const qrX = (w - qrBox) / 2;
    roundRect(qrX, y, qrBox, qrBox, 36, '#FFFFFF');
    const quiet = 3;
    const cell = (qrBox - 48) / (qr.size + quiet * 2);
    const ox = qrX + 24 + quiet * cell;
    const oy = y + 24 + quiet * cell;
    ctx.fillStyle = '#0D1017';
    for (let r = 0; r < qr.size; r++) {
      for (let c = 0; c < qr.size; c++) {
        if (qr.modules[r][c]) {
          ctx.fillRect(ox + c * cell, oy + r * cell, Math.ceil(cell), Math.ceil(cell));
        }
      }
    }

    ctx.textAlign = 'center';
    ctx.fillStyle = accent;
    ctx.font = '500 22px system-ui, sans-serif';
    ctx.fillText(`instagram.com/${cleanUsername}`, w / 2, y + qrBox + 48);

    const link = document.createElement('a');
    link.download = `${cleanUsername}_account_card.png`;
    link.href = canvas.toDataURL('image/png');
    link.click();
  };

  if (!rendered) return null;

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-label={labels.title}
      onClick={onClose}
      className={`fixed inset-0 z-50 flex items-center justify-center p-4 sm:p-6 transition-opacity duration-200 ease-out ${
        visible ? 'opacity-100 bg-black/55 backdrop-blur-md' : 'opacity-0 bg-black/0 backdrop-blur-none'
      }`}
    >
      <div
        onClick={(e) => e.stopPropagation()}
        style={{
          transitionTimingFunction: 'cubic-bezier(0.22, 1, 0.36, 1)',
        }}
        className={`w-full max-w-[420px] max-h-[92vh] overflow-y-auto rounded-[30px] bg-[var(--bg-surface)] text-[var(--text-primary)] shadow-[0_24px_60px_rgba(0,0,0,0.32)] border border-[var(--border-subtle)]/80 p-5 sm:p-6 space-y-4 transform transition-all duration-300 will-change-transform ${
          visible ? 'opacity-100 scale-100 translate-y-0' : 'opacity-0 scale-[0.94] translate-y-5'
        }`}
      >
        {/* Top Sheet Bar */}
        <div className="flex items-center justify-between gap-2">
          <span className="text-sm font-semibold tracking-tight text-[var(--text-primary)]">
            {labels.title}
          </span>
          <div className="flex items-center gap-1.5">
            <button
              type="button"
              onClick={() => fetchAbout(true)}
              disabled={loadingAbout}
              title={labels.refresh}
              aria-label={labels.refresh}
              className="w-8 h-8 rounded-full bg-[var(--bg-subtle)] text-[var(--text-secondary)] hover:text-[var(--text-primary)] flex items-center justify-center transition-colors duration-150 disabled:opacity-50"
            >
              <RefreshCw size={14} strokeWidth={1.8} className={loadingAbout ? 'animate-spin' : ''} />
            </button>
            <button
              type="button"
              onClick={onClose}
              title={labels.close}
              aria-label={labels.close}
              className="w-8 h-8 rounded-full bg-[var(--bg-subtle)] text-[var(--text-secondary)] hover:text-[var(--text-primary)] flex items-center justify-center transition-colors duration-150"
            >
              <X size={15} strokeWidth={1.8} />
            </button>
          </div>
        </div>

        {/* Identity Section */}
        <div className="flex flex-col items-center text-center space-y-2.5 pt-1">
          <div className="w-[82px] h-[82px] rounded-full bg-[var(--bg-subtle)] overflow-hidden ring-1 ring-[var(--border-strong)] flex items-center justify-center">
            {avatarSrc && !avatarFailed ? (
              <img
                src={avatarSrc}
                alt={cleanUsername}
                onError={() => setAvatarFailed(true)}
                className="w-full h-full object-cover"
              />
            ) : (
              <User size={30} strokeWidth={1.5} className="text-[var(--text-muted)]" />
            )}
          </div>

          <div className="space-y-0.5 max-w-full">
            <div className="flex items-center justify-center gap-1.5">
              <h2 className="text-lg font-semibold tracking-tight text-[var(--text-primary)] truncate">
                {target.full_name?.trim() || `@${cleanUsername}`}
              </h2>
              {isVerified && (
                <BadgeCheck size={17} strokeWidth={2} className="text-[#0C7FF2] shrink-0" />
              )}
            </div>
            <div className="flex items-center justify-center gap-2 text-xs text-[var(--text-secondary)]">
              <span className="font-medium">@{cleanUsername}</span>
              <span className="text-[var(--border-strong)]">·</span>
              <span className="inline-flex items-center gap-1 text-[var(--text-muted)]">
                {target.is_private ? <Lock size={11} /> : <Globe size={11} />}
                {target.is_private ? labels.privateAcc : labels.publicAcc}
              </span>
            </div>
          </div>
        </div>

        {/* Bio Inset Surface */}
        {bioText && (
          <div className="rounded-2xl bg-[var(--bg-subtle)]/80 px-4 py-3 space-y-1.5">
            <div className="text-[11px] font-medium text-[var(--text-muted)]">{labels.bio}</div>
            <p
              className={`text-[13px] leading-relaxed text-[var(--text-primary)]/90 whitespace-pre-line break-words ${
                bioExpanded ? '' : 'line-clamp-3'
              }`}
            >
              {bioText}
            </p>
            {isLongBio && (
              <button
                type="button"
                onClick={() => setBioExpanded((v) => !v)}
                className="text-xs font-medium text-[var(--accent)] hover:underline"
              >
                {bioExpanded ? labels.less : labels.more}
              </button>
            )}
          </div>
        )}

        {/* 3-Column Metrics Inset Block */}
        <div className="rounded-2xl bg-[var(--bg-subtle)]/80 py-3.5 px-2 grid grid-cols-3 divide-x divide-[var(--border-subtle)] text-center">
          <div className="px-2">
            <div className="text-base font-semibold tabular-nums text-[var(--text-primary)]">
              {formatCompactCount(target.followers_count)}
            </div>
            <div className="text-[11px] text-[var(--text-muted)] mt-0.5">{labels.followers}</div>
          </div>
          <div className="px-2">
            <div className="text-base font-semibold tabular-nums text-[var(--text-primary)]">
              {formatCompactCount(target.following_count)}
            </div>
            <div className="text-[11px] text-[var(--text-muted)] mt-0.5">{labels.following}</div>
          </div>
          <div className="px-2">
            <div className="text-base font-semibold tabular-nums text-[var(--text-primary)]">
              {formatCompactCount(target.media_count)}
            </div>
            <div className="text-[11px] text-[var(--text-muted)] mt-0.5">{labels.posts}</div>
          </div>
        </div>

        {/* Account Details Grouped Inset List */}
        <div className="rounded-2xl bg-[var(--bg-subtle)]/80 divide-y divide-[var(--border-subtle)] overflow-hidden">
          <div className="px-4 py-3 flex items-center justify-between gap-3">
            <div className="flex items-center gap-2.5 text-xs text-[var(--text-secondary)]">
              <Calendar size={15} strokeWidth={1.7} className="text-[var(--text-muted)] shrink-0" />
              <span>{labels.joined}</span>
            </div>
            {loadingAbout && !joinedDate ? (
              <div className="h-4 w-24 rounded-md skeleton-box" />
            ) : (
              <span
                className={`text-xs font-medium text-right ${
                  joinedDate ? 'text-[var(--text-primary)]' : 'text-[var(--text-muted)]'
                }`}
              >
                {joinedDate || labels.unavailable}
              </span>
            )}
          </div>

          <div className="px-4 py-3 flex items-center justify-between gap-3">
            <div className="flex items-center gap-2.5 text-xs text-[var(--text-secondary)]">
              <MapPin size={15} strokeWidth={1.7} className="text-[var(--text-muted)] shrink-0" />
              <span>{labels.country}</span>
            </div>
            {loadingAbout && !country ? (
              <div className="h-4 w-20 rounded-md skeleton-box" />
            ) : (
              <span
                className={`text-xs font-medium text-right ${
                  country ? 'text-[var(--text-primary)]' : 'text-[var(--text-muted)]'
                }`}
              >
                {country || labels.unavailable}
              </span>
            )}
          </div>
        </div>

        {about?.requires_session && !joinedDate && !country && !loadingAbout && (
          <p className="text-[11px] text-center text-[var(--text-muted)] px-2">
            {labels.sessionHint}
          </p>
        )}

        {/* High-Contrast Monochrome QR Block */}
        <div className="rounded-2xl bg-[var(--bg-subtle)]/80 p-4 flex flex-col items-center space-y-2.5">
          <div className="bg-white p-3.5 rounded-[22px] shadow-sm">
            <svg
              width={168}
              height={168}
              viewBox={`0 0 ${qr.size + 4} ${qr.size + 4}`}
              shapeRendering="crispEdges"
              role="img"
              aria-label={`QR ${cleanUsername}`}
            >
              <rect width={qr.size + 4} height={qr.size + 4} fill="#FFFFFF" />
              {qr.modules.map((row, r) =>
                row.map((dark, c) =>
                  dark ? (
                    <rect
                      key={`${r}-${c}`}
                      x={c + 2}
                      y={r + 2}
                      width={1}
                      height={1}
                      fill="#0D1017"
                    />
                  ) : null
                )
              )}
            </svg>
          </div>
          <p className="text-[11px] text-[var(--text-muted)] text-center">{labels.qrHint}</p>
        </div>

        {/* Bottom Balanced Action Pills */}
        <div className="grid grid-cols-2 gap-2.5 pt-1">
          <button
            type="button"
            onClick={handleCopyLink}
            className="h-11 rounded-2xl bg-[var(--bg-subtle)] hover:bg-[var(--border-subtle)] text-[var(--text-primary)] text-xs font-semibold inline-flex items-center justify-center gap-2 transition-colors duration-150 active:scale-[0.98]"
          >
            {copied ? <Check size={15} className="text-emerald-500" /> : <Copy size={15} />}
            <span>{copied ? labels.copied : labels.copy}</span>
          </button>

          <button
            type="button"
            onClick={handleDownloadCard}
            className="h-11 rounded-2xl bg-[#0C7FF2] hover:bg-[#0A6FD4] text-white text-xs font-semibold inline-flex items-center justify-center gap-2 transition-colors duration-150 active:scale-[0.98]"
          >
            <Download size={15} />
            <span>{labels.download}</span>
          </button>
        </div>
      </div>
    </div>
  );
};
