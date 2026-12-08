import React, { useState, useEffect, useMemo } from 'react';
import { FollowerHistoryPoint } from '../../types';
import { api } from '../../api/client';
import { Card } from '../common/Card';
import { useI18n } from '../../i18n';
import { TrendingUp, TrendingDown, Minus } from 'lucide-react';

interface FollowerGrowthChartProps {
  targetId: string;
}

type RangeKey = '24h' | '7d' | '30d' | 'all';
type MetricKey = 'followers' | 'following' | 'posts';

/**
 * Generates a smooth monotone cubic Bezier SVG path (Fritsch-Carlson) so small follower
 * changes render cleanly without harsh vertical cliffs or overshoot artifacts.
 */
function buildMonotonePath(pts: { x: number; y: number }[]): string {
  if (pts.length === 0) return '';
  if (pts.length === 1) return `M ${pts[0].x.toFixed(2)} ${pts[0].y.toFixed(2)}`;
  if (pts.length === 2) {
    return `M ${pts[0].x.toFixed(2)} ${pts[0].y.toFixed(2)} L ${pts[1].x.toFixed(2)} ${pts[1].y.toFixed(2)}`;
  }

  const n = pts.length;
  const dx: number[] = [];
  const dy: number[] = [];
  const slopes: number[] = [];

  for (let i = 0; i < n - 1; i++) {
    const dxi = Math.max(0.0001, pts[i + 1].x - pts[i].x);
    const dyi = pts[i + 1].y - pts[i].y;
    dx.push(dxi);
    dy.push(dyi);
    slopes.push(dyi / dxi);
  }

  const tangents: number[] = new Array(n).fill(0);
  tangents[0] = slopes[0];
  tangents[n - 1] = slopes[n - 2];

  for (let i = 1; i < n - 1; i++) {
    if (slopes[i - 1] * slopes[i] <= 0) {
      tangents[i] = 0;
    } else {
      const w1 = 2 * dx[i] + dx[i - 1];
      const w2 = dx[i] + 2 * dx[i - 1];
      tangents[i] = (w1 + w2) / (w1 / slopes[i - 1] + w2 / slopes[i]);
    }
  }

  let d = `M ${pts[0].x.toFixed(2)} ${pts[0].y.toFixed(2)}`;
  for (let i = 0; i < n - 1; i++) {
    const seg = dx[i] / 3;
    const cp1x = pts[i].x + seg;
    const cp1y = pts[i].y + tangents[i] * seg;
    const cp2x = pts[i + 1].x - seg;
    const cp2y = pts[i + 1].y - tangents[i + 1] * seg;
    d += ` C ${cp1x.toFixed(2)} ${cp1y.toFixed(2)}, ${cp2x.toFixed(2)} ${cp2y.toFixed(2)}, ${pts[i + 1].x.toFixed(2)} ${pts[i + 1].y.toFixed(2)}`;
  }
  return d;
}

export const FollowerGrowthChart: React.FC<FollowerGrowthChartProps> = ({ targetId }) => {
  const { t } = useI18n();
  const [range, setRange] = useState<RangeKey>('7d');
  const [metric, setMetric] = useState<MetricKey>('followers');
  const [points, setPoints] = useState<FollowerHistoryPoint[]>([]);
  const [loading, setLoading] = useState(true);
  const [hoverIdx, setHoverIdx] = useState<number | null>(null);

  useEffect(() => {
    let active = true;
    setLoading(true);
    api
      .getTargetHistory(targetId, range)
      .then((rows) => {
        if (active) setPoints(rows);
      })
      .catch(() => {
        if (active) setPoints([]);
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [targetId, range]);

  const series = useMemo(() => {
    const raw = points.map((p) => ({
      val:
        metric === 'followers'
          ? p.followers_count
          : metric === 'following'
            ? p.following_count
            : p.media_count,
      ts: p.recorded_at,
    }));
    // Collapse consecutive duplicate flat runs in huge histories (>90 pts) while preserving edges & changes
    if (raw.length <= 90) return raw;
    const step = Math.ceil(raw.length / 80);
    const sampled: typeof raw = [];
    for (let i = 0; i < raw.length; i++) {
      if (i === 0 || i === raw.length - 1 || i % step === 0 || raw[i].val !== raw[i - 1].val) {
        sampled.push(raw[i]);
      }
    }
    return sampled;
  }, [points, metric]);

  const delta = useMemo(() => {
    if (series.length < 2) return 0;
    return series[series.length - 1].val - series[0].val;
  }, [series]);

  const chart = useMemo(() => {
    const W = 640;
    const H = 190;
    const padL = 56;
    const padR = 16;
    const padT = 18;
    const padB = 30;
    const plotW = W - padL - padR;
    const plotH = H - padT - padB;

    if (series.length === 0) return null;

    const vals = series.map((s) => s.val);
    const rawMin = Math.min(...vals);
    const rawMax = Math.max(...vals);
    const rawSpan = rawMax - rawMin;
    // Add generous vertical breathing room so tiny +/-2 follower changes don't look like cliff drops
    const minPadding = Math.max(2, Math.ceil(rawSpan * 0.25));
    const minV = Math.max(0, rawMin - minPadding);
    const maxV = rawMax + minPadding;
    const span = Math.max(1, maxV - minV);

    const coords = series.map((s, idx) => {
      const x =
        series.length === 1
          ? padL + plotW / 2
          : padL + (idx / (series.length - 1)) * plotW;
      const y = padT + plotH - ((s.val - minV) / span) * plotH;
      return { x, y, val: s.val, ts: s.ts };
    });

    const linePath = buildMonotonePath(coords);
    const bottomY = padT + plotH;
    const areaPath =
      coords.length >= 2
        ? `${linePath} L ${coords[coords.length - 1].x.toFixed(2)} ${bottomY.toFixed(2)} L ${coords[0].x.toFixed(2)} ${bottomY.toFixed(2)} Z`
        : '';

    const yTicks = [0, 0.5, 1].map((frac) => {
      const v = Math.round(minV + frac * span);
      const y = padT + plotH - frac * plotH;
      return { v, y };
    });

    const fmtTickTime = (iso: string) => {
      try {
        const d = new Date(iso);
        if (range === '24h') {
          return d.toLocaleTimeString(undefined, { hour: '2-digit', minute: '2-digit' });
        }
        return d.toLocaleDateString(undefined, { month: 'short', day: 'numeric' });
      } catch {
        return '';
      }
    };

    const xTickIndices =
      coords.length <= 2
        ? coords.map((_, i) => i)
        : Array.from(new Set([0, Math.floor((coords.length - 1) / 2), coords.length - 1]));

    const xTicks = xTickIndices.map((idx) => ({
      x: coords[idx].x,
      label: fmtTickTime(coords[idx].ts),
      anchor: idx === 0 ? 'start' : idx === coords.length - 1 ? 'end' : 'middle',
    }));

    return { W, H, padL, padR, padT, padB, plotW, plotH, coords, linePath, areaPath, yTicks, xTicks };
  }, [series, range]);

  const activePoint =
    chart && hoverIdx !== null && chart.coords[hoverIdx]
      ? chart.coords[hoverIdx]
      : chart && chart.coords.length > 0
        ? chart.coords[chart.coords.length - 1]
        : null;

  const formatCompact = (n: number) => {
    if (n >= 1_000_000) return `${(n / 1_000_000).toFixed(1)}M`;
    if (n >= 10_000) return `${(n / 1_000).toFixed(1)}K`;
    return n.toLocaleString();
  };

  const handlePointerPosition = (clientX: number, rect: DOMRect) => {
    if (!chart || chart.coords.length === 0) return;
    const relX = ((clientX - rect.left) / rect.width) * chart.W;
    let best = 0;
    let bestDist = Infinity;
    chart.coords.forEach((c, i) => {
      const d = Math.abs(c.x - relX);
      if (d < bestDist) {
        bestDist = d;
        best = i;
      }
    });
    setHoverIdx(best);
  };

  return (
    <Card className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div>
          <h3 className="text-sm font-medium text-[var(--text-primary)]">{t.growth_chart_title}</h3>
          <div className="flex items-center gap-2 mt-0.5 flex-wrap">
            {activePoint && (
              <span className="text-xs font-semibold tabular-nums text-[var(--text-primary)]">
                {activePoint.val.toLocaleString()}
              </span>
            )}
            <span
              className={`inline-flex items-center gap-1 text-[11px] font-medium tabular-nums px-1.5 py-0.5 rounded-md ${
                delta > 0
                  ? 'bg-emerald-500/12 text-emerald-600 dark:text-emerald-400'
                  : delta < 0
                    ? 'bg-rose-500/12 text-rose-600 dark:text-rose-400'
                    : 'bg-[var(--bg-subtle)] text-[var(--text-muted)]'
              }`}
            >
              {delta > 0 ? (
                <TrendingUp size={11} />
              ) : delta < 0 ? (
                <TrendingDown size={11} />
              ) : (
                <Minus size={11} />
              )}
              {delta > 0 ? `+${delta.toLocaleString()}` : delta.toLocaleString()}
            </span>
            {activePoint && (
              <span className="text-[11px] text-[var(--text-muted)]">
                {new Date(activePoint.ts).toLocaleString()}
              </span>
            )}
          </div>
        </div>

        <div className="flex flex-wrap items-center gap-1.5">
          <div className="flex items-center rounded-lg bg-[var(--bg-subtle)] p-0.5 border border-[var(--border-subtle)]">
            {(['followers', 'following', 'posts'] as MetricKey[]).map((m) => (
              <button
                key={m}
                type="button"
                onClick={() => setMetric(m)}
                className={`px-2 py-1 rounded-md text-[11px] font-medium transition-colors ${
                  metric === m
                    ? 'bg-[var(--bg-surface)] text-[var(--text-primary)] shadow-sm'
                    : 'text-[var(--text-muted)] hover:text-[var(--text-primary)]'
                }`}
              >
                {m === 'followers' ? t.followers : m === 'following' ? t.following : t.instagram_posts}
              </button>
            ))}
          </div>

          <div className="flex items-center rounded-lg bg-[var(--bg-subtle)] p-0.5 border border-[var(--border-subtle)]">
            {(['24h', '7d', '30d', 'all'] as RangeKey[]).map((r) => (
              <button
                key={r}
                type="button"
                onClick={() => setRange(r)}
                className={`px-2 py-1 rounded-md text-[11px] font-mono transition-colors ${
                  range === r
                    ? 'bg-[#0C7FF2] text-white'
                    : 'text-[var(--text-muted)] hover:text-[var(--text-primary)]'
                }`}
              >
                {r}
              </button>
            ))}
          </div>
        </div>
      </div>

      {loading ? (
        <div className="h-44 rounded-xl bg-[var(--bg-subtle)] animate-pulse" />
      ) : !chart || series.length < 2 ? (
        <div className="h-36 rounded-xl bg-[var(--bg-subtle)] border border-dashed border-[var(--border-subtle)] flex items-center justify-center text-xs text-[var(--text-muted)] px-4 text-center">
          {t.growth_chart_empty}
        </div>
      ) : (
        <div className="w-full overflow-hidden">
          <svg
            viewBox={`0 0 ${chart.W} ${chart.H}`}
            className="w-full h-48 select-none touch-none"
            onMouseLeave={() => setHoverIdx(null)}
            onMouseMove={(e) => handlePointerPosition(e.clientX, e.currentTarget.getBoundingClientRect())}
            onTouchMove={(e) => {
              if (e.touches.length > 0) {
                handlePointerPosition(e.touches[0].clientX, e.currentTarget.getBoundingClientRect());
              }
            }}
            onTouchEnd={() => setHoverIdx(null)}
          >
            <defs>
              <linearGradient id={`growthGrad-${targetId}`} x1="0" y1="0" x2="0" y2="1">
                <stop offset="0%" stopColor="#0C7FF2" stopOpacity="0.28" />
                <stop offset="100%" stopColor="#0C7FF2" stopOpacity="0.01" />
              </linearGradient>
            </defs>

            {chart.yTicks.map((tk, i) => (
              <g key={i}>
                <line
                  x1={chart.padL}
                  y1={tk.y}
                  x2={chart.W - chart.padR}
                  y2={tk.y}
                  stroke="currentColor"
                  className="text-[var(--border-subtle)]"
                  strokeDasharray="3 4"
                  strokeWidth="1"
                />
                <text
                  x={chart.padL - 8}
                  y={tk.y + 3.5}
                  textAnchor="end"
                  fontSize="10"
                  fill="currentColor"
                  className="text-[var(--text-muted)] font-mono"
                >
                  {formatCompact(tk.v)}
                </text>
              </g>
            ))}

            {chart.xTicks.map((tk, i) => (
              <text
                key={i}
                x={tk.x}
                y={chart.H - 8}
                textAnchor={tk.anchor as 'start' | 'middle' | 'end'}
                fontSize="10"
                fill="currentColor"
                className="text-[var(--text-muted)] font-mono"
              >
                {tk.label}
              </text>
            ))}

            {chart.areaPath && <path d={chart.areaPath} fill={`url(#growthGrad-${targetId})`} />}
            <path
              d={chart.linePath}
              fill="none"
              stroke="#0C7FF2"
              strokeWidth="2.5"
              strokeLinejoin="round"
              strokeLinecap="round"
            />

            {chart.coords.length <= 24 &&
              chart.coords.map((c, idx) => (
                <circle
                  key={idx}
                  cx={c.x}
                  cy={c.y}
                  r={hoverIdx === idx ? 4.5 : 2.6}
                  fill={hoverIdx === idx ? '#0C7FF2' : 'var(--bg-surface)'}
                  stroke="#0C7FF2"
                  strokeWidth="1.75"
                />
              ))}

            {activePoint && (
              <g>
                <line
                  x1={activePoint.x}
                  y1={chart.padT}
                  x2={activePoint.x}
                  y2={chart.padT + chart.plotH}
                  stroke="#0C7FF2"
                  strokeOpacity="0.45"
                  strokeDasharray="2 3"
                  strokeWidth="1"
                />
                <circle
                  cx={activePoint.x}
                  cy={activePoint.y}
                  r="4.5"
                  fill="#0C7FF2"
                  stroke="white"
                  strokeWidth="2"
                />
              </g>
            )}
          </svg>
        </div>
      )}
    </Card>
  );
};
