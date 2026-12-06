import React, { useEffect, useState, useMemo } from 'react';
import { api } from '../../api/client';
import { FollowerHistoryPoint } from '../../types';
import { useI18n, getLocaleTag } from '../../i18n';
import { Card } from '../common/Card';
import { TrendingUp, TrendingDown } from 'lucide-react';
import { normalizeEpochMs } from '../../utils/eventVisuals';

interface FollowerGrowthChartProps {
  targetId: string;
}

type RangeKey = '24h' | '7d' | '30d' | 'all';

export const FollowerGrowthChart: React.FC<FollowerGrowthChartProps> = ({ targetId }) => {
  const { t, language } = useI18n();
  const locale = getLocaleTag(language);
  const [range, setRange] = useState<RangeKey>('30d');
  const [points, setPoints] = useState<FollowerHistoryPoint[]>([]);
  const [loading, setLoading] = useState(true);
  const [hoverIndex, setHoverIndex] = useState<number | null>(null);

  useEffect(() => {
    setLoading(true);
    setHoverIndex(null);
    api
      .getTargetHistory(targetId, range)
      .then(setPoints)
      .catch(() => setPoints([]))
      .finally(() => setLoading(false));
  }, [targetId, range]);

  const stats = useMemo(() => {
    if (points.length === 0) return null;
    const vals = points.map((p) => p.followers_count);
    const min = Math.min(...vals);
    const max = Math.max(...vals);
    const mid = Math.round((min + max) / 2);
    const first = vals[0];
    const last = vals[vals.length - 1];
    const delta = last - first;
    return { min, mid, max, first, last, delta };
  }, [points]);

  const chart = useMemo(() => {
    if (points.length < 2 || !stats) return null;
    const w = 640;
    const h = 196;
    const padLeft = 56;
    const padRight = 14;
    const padTop = 16;
    const padBottom = 22;
    const plotW = w - padLeft - padRight;
    const plotH = h - padTop - padBottom;
    const span = Math.max(1, stats.max - stats.min);

    const coords = points.map((p, i) => {
      const x = padLeft + (i / (points.length - 1)) * plotW;
      const y = padTop + plotH - ((p.followers_count - stats.min) / span) * plotH;
      return { x, y, point: p };
    });

    const line = coords
      .map((c, i) => `${i === 0 ? 'M' : 'L'}${c.x.toFixed(1)},${c.y.toFixed(1)}`)
      .join(' ');
    const area = `${line} L${coords[coords.length - 1].x.toFixed(1)},${(padTop + plotH).toFixed(1)} L${coords[0].x.toFixed(1)},${(padTop + plotH).toFixed(1)} Z`;

    return {
      w,
      h,
      padLeft,
      padRight,
      padTop,
      padBottom,
      plotH,
      coords,
      line,
      area,
    };
  }, [points, stats]);

  const hovered = hoverIndex != null && chart ? chart.coords[hoverIndex] : null;

  const rangeLabels: Record<RangeKey, string> = {
    '24h': '24h',
    '7d': '7d',
    '30d': '30d',
    all: t.all,
  };

  return (
    <Card className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2.5">
          <h3 className="text-sm font-medium text-[var(--text-primary)]">{t.growth_chart_title}</h3>
          {stats && (
            <span
              className={`inline-flex items-center gap-1 text-xs font-mono font-medium tabular-nums px-2 py-0.5 rounded-md border ${
                stats.delta >= 0
                  ? 'bg-emerald-500/12 text-emerald-700 dark:text-[#4cc38a] border-emerald-500/20'
                  : 'bg-rose-500/12 text-rose-600 dark:text-[#f87171] border-rose-500/20'
              }`}
            >
              {stats.delta >= 0 ? (
                <TrendingUp size={12} strokeWidth={1.6} />
              ) : (
                <TrendingDown size={12} strokeWidth={1.6} />
              )}
              {stats.delta >= 0 ? `+${stats.delta.toLocaleString()}` : stats.delta.toLocaleString()}
              <span className="opacity-75 font-sans text-[11px]">({rangeLabels[range]})</span>
            </span>
          )}
        </div>

        <div className="flex items-center gap-1 p-0.5 rounded-lg bg-[var(--bg-subtle)] border border-[var(--border-subtle)]">
          {(['24h', '7d', '30d', 'all'] as RangeKey[]).map((r) => (
            <button
              key={r}
              type="button"
              onClick={() => setRange(r)}
              className={`h-7 px-2.5 rounded-md text-xs font-medium transition-colors duration-150 ${
                range === r
                  ? 'bg-[var(--bg-surface)] text-[var(--text-primary)] border border-[var(--border-strong)] shadow-[var(--shadow-card)]'
                  : 'text-[var(--text-muted)] hover:text-[var(--text-primary)] border border-transparent'
              }`}
            >
              {rangeLabels[r]}
            </button>
          ))}
        </div>
      </div>

      {loading ? (
        <div className="h-52 rounded-xl skeleton-box" />
      ) : points.length < 2 || !chart || !stats ? (
        <div className="h-36 rounded-xl bg-[var(--bg-subtle)]/70 border border-[var(--border-subtle)] flex items-center justify-center text-xs text-[var(--text-muted)] px-4 text-center">
          {t.growth_chart_empty}
        </div>
      ) : (
        <>
          <div className="relative w-full rounded-xl bg-[var(--bg-subtle)]/60 border border-[var(--border-subtle)] px-2 py-2.5">
            {hovered && (
              <div className="absolute top-2.5 right-3 z-10 px-2.5 py-1 rounded-lg bg-[var(--bg-surface)] border border-[var(--border-strong)] text-xs shadow-[var(--shadow-float)] flex items-center gap-2 pointer-events-none">
                <span className="font-mono font-medium tabular-nums text-[var(--text-primary)]">
                  {hovered.point.followers_count.toLocaleString()}
                </span>
                <span className="font-mono text-[11px] text-[var(--text-muted)]">
                  {new Date(normalizeEpochMs(hovered.point.recorded_at) || Date.now()).toLocaleString(locale, {
                    day: '2-digit',
                    month: 'short',
                    hour: '2-digit',
                    minute: '2-digit',
                  })}
                </span>
              </div>
            )}

            <svg
              viewBox={`0 0 ${chart.w} ${chart.h}`}
              className="w-full h-48 select-none"
              onMouseLeave={() => setHoverIndex(null)}
            >
              <defs>
                <linearGradient id="growthAreaGrad" x1="0" y1="0" x2="0" y2="1">
                  <stop offset="0%" stopColor="var(--accent)" stopOpacity="0.18" />
                  <stop offset="100%" stopColor="var(--accent)" stopOpacity="0.0" />
                </linearGradient>
              </defs>

              {/* Horizontal Gridlines & Mono Y Labels */}
              {[
                { y: chart.padTop, val: stats.max },
                { y: chart.padTop + chart.plotH / 2, val: stats.mid },
                { y: chart.padTop + chart.plotH, val: stats.min },
              ].map((tick, idx) => (
                <g key={idx}>
                  <line
                    x1={chart.padLeft}
                    y1={tick.y}
                    x2={chart.w - chart.padRight}
                    y2={tick.y}
                    stroke="currentColor"
                    strokeOpacity="0.09"
                    strokeDasharray={idx === 1 ? '3 3' : undefined}
                  />
                  <text
                    x={chart.padLeft - 8}
                    y={tick.y + 3.5}
                    textAnchor="end"
                    fill="var(--text-muted)"
                    fontSize="10"
                    fontFamily="JetBrains Mono, ui-monospace, monospace"
                  >
                    {tick.val.toLocaleString()}
                  </text>
                </g>
              ))}

              <path d={chart.area} fill="url(#growthAreaGrad)" />
              <path
                d={chart.line}
                fill="none"
                stroke="var(--accent)"
                strokeWidth="2"
                strokeLinecap="round"
                strokeLinejoin="round"
              />

              {/* Hover Crosshair & Active Point */}
              {hovered && (
                <g>
                  <line
                    x1={hovered.x}
                    y1={chart.padTop}
                    x2={hovered.x}
                    y2={chart.padTop + chart.plotH}
                    stroke="var(--accent)"
                    strokeOpacity="0.35"
                    strokeDasharray="3 3"
                  />
                  <circle
                    cx={hovered.x}
                    cy={hovered.y}
                    r="4"
                    fill="var(--bg-surface)"
                    stroke="var(--accent)"
                    strokeWidth="2"
                  />
                </g>
              )}

              {/* Invisible Hit Columns for Smooth Point Inspection */}
              {chart.coords.map((c, idx) => {
                const prevX = idx === 0 ? chart.padLeft : (chart.coords[idx - 1].x + c.x) / 2;
                const nextX =
                  idx === chart.coords.length - 1
                    ? chart.w - chart.padRight
                    : (c.x + chart.coords[idx + 1].x) / 2;
                return (
                  <rect
                    key={idx}
                    x={prevX}
                    y={chart.padTop}
                    width={Math.max(4, nextX - prevX)}
                    height={chart.plotH}
                    fill="transparent"
                    onMouseEnter={() => setHoverIndex(idx)}
                  />
                );
              })}
            </svg>
          </div>

          <div className="grid grid-cols-3 gap-2.5">
            <div className="rounded-xl bg-[var(--bg-subtle)]/70 py-2.5 px-3 border border-[var(--border-subtle)]">
              <div className="text-[11px] text-[var(--text-muted)]">{t.growth_min}</div>
              <div className="mt-0.5 text-sm font-mono font-medium tabular-nums text-[var(--text-primary)]">
                {stats.min.toLocaleString()}
              </div>
            </div>
            <div className="rounded-xl bg-[var(--bg-subtle)]/70 py-2.5 px-3 border border-[var(--border-subtle)]">
              <div className="text-[11px] text-[var(--text-muted)]">{t.growth_max}</div>
              <div className="mt-0.5 text-sm font-mono font-medium tabular-nums text-[var(--text-primary)]">
                {stats.max.toLocaleString()}
              </div>
            </div>
            <div className="rounded-xl bg-[var(--bg-subtle)]/70 py-2.5 px-3 border border-[var(--border-subtle)]">
              <div className="text-[11px] text-[var(--text-muted)]">{t.growth_points}</div>
              <div className="mt-0.5 text-sm font-mono font-medium tabular-nums text-[var(--text-primary)]">
                {points.length.toLocaleString()}
              </div>
            </div>
          </div>
        </>
      )}
    </Card>
  );
};
