import React from 'react';
import { Loader2 } from 'lucide-react';

interface ButtonProps extends React.ButtonHTMLAttributes<HTMLButtonElement> {
  variant?: 'primary' | 'secondary' | 'danger' | 'ghost';
  size?: 'sm' | 'md' | 'lg';
  icon?: React.ReactNode;
  loading?: boolean;
}

export const Button: React.FC<ButtonProps> = ({
  children,
  variant = 'primary',
  size = 'md',
  icon,
  loading = false,
  disabled,
  className = '',
  ...props
}) => {
  const baseStyles =
    'inline-flex items-center justify-center font-medium rounded-lg transition-[background-color,border-color,color,transform,opacity] duration-150 ease-[cubic-bezier(0.22,1,0.36,1)] active:scale-[0.98] disabled:opacity-45 disabled:pointer-events-none select-none focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--accent)]/50';

  const sizeStyles = {
    sm: 'text-xs px-3 h-8 gap-1.5',
    md: 'text-[13px] px-3.5 h-9 gap-2',
    lg: 'text-sm px-4 h-10 gap-2',
  };

  const variantStyles = {
    primary:
      'bg-[var(--accent)] text-white hover:bg-[var(--accent-hover)] border border-transparent shadow-[inset_0_1px_0_rgba(255,255,255,0.14)]',
    secondary:
      'bg-[var(--bg-surface)] text-[var(--text-primary)] hover:bg-[var(--bg-subtle)] border border-[var(--border-strong)]',
    danger:
      'bg-rose-500/10 text-rose-600 dark:text-[#f87171] hover:bg-rose-500/15 border border-rose-500/25',
    ghost:
      'bg-transparent text-[var(--text-secondary)] hover:bg-[var(--bg-subtle)] hover:text-[var(--text-primary)] border border-transparent',
  };

  return (
    <button
      disabled={disabled || loading}
      aria-busy={loading || undefined}
      className={`${baseStyles} ${sizeStyles[size]} ${variantStyles[variant]} ${className}`}
      {...props}
    >
      {loading ? (
        <span className="flex items-center shrink-0">
          <Loader2 size={size === 'sm' ? 13 : 14} strokeWidth={2} className="animate-spin" />
        </span>
      ) : (
        icon && <span className="flex items-center shrink-0">{icon}</span>
      )}
      <span className="truncate">{children}</span>
    </button>
  );
};
