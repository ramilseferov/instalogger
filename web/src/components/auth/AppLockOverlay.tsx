import React, { useState } from 'react';
import { api } from '../../api/client';
import { useI18n } from '../../i18n';
import { Button } from '../common/Button';
import { Lock, ShieldCheck, Eye, EyeOff, AlertCircle } from 'lucide-react';

interface AppLockOverlayProps {
  onUnlocked: (token: string) => void;
}

export const AppLockOverlay: React.FC<AppLockOverlayProps> = ({ onUnlocked }) => {
  const { t, language } = useI18n();
  const isAz = language === 'az';
  const [pin, setPin] = useState('');
  const [showPin, setShowPin] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (pin.trim().length < 4 || submitting) return;
    setSubmitting(true);
    setError(null);
    try {
      const token = await api.unlockPin(pin.trim());
      setPin('');
      onUnlocked(token);
    } catch (err: any) {
      const msg = String(err?.message || '');
      if (msg.toLowerCase().includes('try again later') || msg.includes('429')) {
        setError(
          isAz
            ? 'Çox sayda yanlış cəhd. 60 saniyə sonra yenidən yoxlayın.'
            : 'Too many failed attempts. Try again in 60 seconds.'
        );
      } else {
        setError(t.pin_incorrect);
      }
      setPin('');
    } finally {
      setSubmitting(false);
    }
  };

  const dotCount = Math.max(4, Math.min(pin.length || 4, 12));

  return (
    <div className="fixed inset-0 z-50 bg-[var(--bg-canvas)] flex items-center justify-center p-4">
      <div className="w-full max-w-sm space-y-5">
        <div className="flex items-center justify-center gap-2.5">
          <img
            src="/instalogger-icon.svg"
            alt={t.app_title}
            className="w-7 h-7 rounded-lg object-contain select-none"
          />
          <span className="text-[15px] font-semibold tracking-tight text-[var(--text-primary)]">
            {t.app_title}
          </span>
        </div>

        <form
          onSubmit={handleSubmit}
          className="bg-[var(--bg-surface)] border border-[var(--border-subtle)] rounded-2xl p-6 shadow-[var(--shadow-float)] space-y-5 text-center dark:shadow-[inset_0_1px_0_rgba(255,255,255,0.06),var(--shadow-float)]"
        >
          <div className="w-11 h-11 rounded-xl bg-[var(--accent-soft)] text-[var(--accent)] border border-[var(--accent)]/20 flex items-center justify-center mx-auto">
            <Lock size={20} strokeWidth={1.6} />
          </div>

          <div className="space-y-1">
            <h1 className="text-base font-semibold tracking-tight text-[var(--text-primary)]">
              {t.pin_lock_title}
            </h1>
            <p className="text-xs text-[var(--text-muted)]">
              {isAz
                ? 'Arxivlərə və idarəetmə panelinə daxil olmaq üçün PIN kodunuzu daxil edin'
                : t.pin_lock_desc}
            </p>
          </div>

          {/* Visual PIN Dot Indicator */}
          <div className="flex items-center justify-center gap-2 py-1" aria-hidden="true">
            {Array.from({ length: dotCount }).map((_, idx) => {
              const filled = idx < pin.length;
              return (
                <span
                  key={idx}
                  className={`w-2.5 h-2.5 rounded-full transition-[background-color,transform] duration-150 ${
                    filled
                      ? 'bg-[var(--accent)] scale-110'
                      : 'bg-[var(--border-strong)]'
                  }`}
                />
              );
            })}
          </div>

          <div className="relative">
            <input
              type={showPin ? 'text' : 'password'}
              inputMode="numeric"
              autoComplete="one-time-code"
              autoFocus
              maxLength={12}
              value={pin}
              onChange={(e) => {
                setError(null);
                setPin(e.target.value.replace(/\D/g, ''));
              }}
              placeholder={isAz ? '4–12 rəqəmli PIN' : '4–12 digit PIN'}
              className="w-full h-11 text-center tracking-[0.35em] text-base font-mono bg-[var(--bg-subtle)] border border-[var(--border-subtle)] focus:border-[var(--accent)] rounded-xl pl-10 pr-10 text-[var(--text-primary)] placeholder:tracking-normal placeholder:text-xs placeholder:text-[var(--text-muted)] focus:outline-none transition-colors"
            />
            <button
              type="button"
              onClick={() => setShowPin((v) => !v)}
              aria-label={showPin ? 'Hide PIN' : 'Show PIN'}
              className="absolute right-2.5 top-1/2 -translate-y-1/2 p-1.5 rounded-lg text-[var(--text-muted)] hover:text-[var(--text-primary)] transition-colors"
            >
              {showPin ? <EyeOff size={15} strokeWidth={1.6} /> : <Eye size={15} strokeWidth={1.6} />}
            </button>
          </div>

          {error && (
            <div
              role="alert"
              className="rounded-xl bg-rose-500/10 border border-rose-500/20 px-3 py-2 text-xs text-rose-600 dark:text-rose-400 flex items-center justify-center gap-2"
            >
              <AlertCircle size={14} strokeWidth={1.6} className="shrink-0" />
              <span>{error}</span>
            </div>
          )}

          <Button
            type="submit"
            variant="primary"
            size="md"
            disabled={submitting || pin.length < 4}
            className="w-full"
          >
            {submitting
              ? isAz
                ? 'Yoxlanılır…'
                : 'Unlocking…'
              : t.pin_unlock}
          </Button>
        </form>

        <div className="flex items-center justify-center gap-1.5 text-[11px] text-[var(--text-muted)]">
          <ShieldCheck size={13} strokeWidth={1.6} />
          <span>
            {isAz
              ? 'Bütün API sorğuları və arxivlənmiş media PIN ilə qorunur'
              : 'All API endpoints and archived media are protected by PIN'}
          </span>
        </div>
      </div>
    </div>
  );
};
