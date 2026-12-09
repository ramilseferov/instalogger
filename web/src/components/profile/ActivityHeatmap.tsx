import React, { useEffect, useMemo, useState } from 'react';
import {
  ActivityDayCell,
  ActivityHeatmapCategory,
  ActivityHeatmapRange,
  ActivityHeatmapResponse,
} from '../../types';
import { api } from '../../api/client';
import { Card } from '../common/Card';
import { useI18n } from '../../i18n';
import { CalendarDays, Clock, Flame, Grid, Moon, X } from 'lucide-react';

interface ActivityHeatmapProps {
  targetId: string;
}

type ViewMode = 'matrix' | 'calendar';

interface HeatmapCopy {
  title: string;
  subtitle: string;
  matrix: string;
  calendar: string;
  ranges: Record<ActivityHeatmapRange, string>;
  categories: Record<ActivityHeatmapCategory, string>;
  days: [string, string, string, string, string, string, string];
  peak: string;
  activeDays: string;
  streakSuffix: string;
  night: string;
  empty: string;
  events: string;
  less: string;
  more: string;
}

const COPY: Record<'az' | 'en' | 'tr' | 'ru', HeatmapCopy> = {
  az: {
    title: 'Aktivlik Xəritəsi',
    subtitle: 'Həftəlik paylaşım və dəyişiklik ritmi (yerli saat)',
    matrix: '7×24',
    calendar: 'Təqvim',
    ranges: { '30d': '30G', '90d': '90G', '1y': '1İl', all: 'Hamısı' },
    categories: {
      all: 'Hamısı',
      posts: 'Postlar',
      stories: 'Hekayələr',
      reposts: 'Repostlar',
      changes: 'Dəyişikliklər',
    },
    days: ['B.e', 'Ç.a', 'Çər', 'C.a', 'Cüm', 'Şən', 'Baz'],
    peak: 'Pik Saat',
    activeDays: 'Aktiv Günlər',
    streakSuffix: 'g seriya',
    night: 'Gecə (00–06)',
    empty: 'Bu dövrdə qeydə alınmış aktivlik yoxdur. Post, hekayə və dəyişikliklər arxivləndikcə avtomatik dolur.',
    events: 'hadisə',
    less: 'Az',
    more: 'Çox',
  },
  en: {
    title: 'Activity Heatmap',
    subtitle: 'Weekly posting & change rhythm (local time)',
    matrix: '7×24',
    calendar: 'Calendar',
    ranges: { '30d': '30D', '90d': '90D', '1y': '1Y', all: 'All' },
    categories: {
      all: 'All',
      posts: 'Posts',
      stories: 'Stories',
      reposts: 'Reposts',
      changes: 'Changes',
    },
    days: ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'],
    peak: 'Peak Time',
    activeDays: 'Active Days',
    streakSuffix: 'd streak',
    night: 'Night (00–06)',
    empty: 'No recorded activity in this range yet. Data builds automatically as posts, stories, and changes are archived.',
    events: 'events',
    less: 'Less',
    more: 'More',
  },
  tr: {
    title: 'Aktivite Haritası',
    subtitle: 'Haftalık paylaşım ve değişiklik ritmi (yerel saat)',
    matrix: '7×24',
    calendar: 'Takvim',
    ranges: { '30d': '30G', '90d': '90G', '1y': '1Y', all: 'Tümü' },
    categories: {
      all: 'Tümü',
      posts: 'Gönderiler',
      stories: 'Hikayeler',
      reposts: 'Repostlar',
      changes: 'Değişiklikler',
    },
    days: ['Pzt', 'Sal', 'Çar', 'Per', 'Cum', 'Cmt', 'Paz'],
    peak: 'Zirve Saat',
    activeDays: 'Aktif Gün',
    streakSuffix: 'g seri',
    night: 'Gece (00–06)',
    empty: 'Bu aralıkta kayıtlı aktivite yok. Gönderi, hikaye ve değişiklikler arşivlendikçe otomatik oluşur.',
    events: 'etkinlik',
    less: 'Az',
    more: 'Çok',
  },
  ru: {
    title: 'Карта активности',
    subtitle: 'Недельный ритм публикаций и изменений (местное время)',
    matrix: '7×24',
    calendar: 'Календарь',
    ranges: { '30d': '30Д', '90d': '90Д', '1y': '1Г', all: 'Всё' },
    categories: {
      all: 'Всё',
      posts: 'Посты',
      stories: 'Истории',
      reposts: 'Репосты',
      changes: 'Изменения',
    },
    days: ['Пн', 'Вт', 'Ср', 'Чт', 'Пт', 'Сб', 'Вс'],
    peak: 'Пик активности',
    activeDays: 'Активные дни',
    streakSuffix: 'д серия',
    night: 'Ночь (00–06)',
    empty: 'За выбранный период активности пока нет. Данные накапливаются автоматически по мере архивации.',
    events: 'событий',
    less: 'Меньше',
    more: 'Больше',
  },
};

function quantizeLevel(count: number, maxVal: number): number {
  if (count <= 0 || maxVal <= 0) return 0;
  const ratio = count / maxVal;
  if (ratio <= 0.25) return 1;
  if (ratio <= 0.5) return 2;
  if (ratio <= 0.75) return 3;
  return 4;
}

const LEVEL_CLASSES = [
  'bg-[var(--bg-subtle)] border border-[var(--border-subtle)]/60',
  'bg-[#0C7FF2]/25 border border-[#0C7FF2]/20',
  'bg-[#0C7FF2]/55 border border-[#0C7FF2]/35',
  'bg-emerald-500/75 border border-emerald-500/40',
  'bg-emerald-500 border border-emerald-400/60',
];

const HOURS_TICKS = [0, 3, 6, 9, 12, 15, 18, 21];

export const ActivityHeatmap: React.FC<ActivityHeatmapProps> = ({ targetId }) => {
  const { language } = useI18n();
  const copy = COPY[(language in COPY ? language : 'en') as keyof typeof COPY];

  const [viewMode, setViewMode] = useState<ViewMode>('matrix');
  const [range, setRange] = useState<ActivityHeatmapRange>('90d');
  const [category, setCategory] = useState<ActivityHeatmapCategory>('all');
  const [data, setData] = useState<ActivityHeatmapResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [selectedCell, setSelectedCell] = useState<{ day: number; hour: number; count: number } | null>(null);
  const [selectedDay, setSelectedDay] = useState<ActivityDayCell | null>(null);

  useEffect(() => {
    let active = true;
    setLoading(true);
    setSelectedCell(null);
    setSelectedDay(null);
    api
      .getTargetActivityHeatmap(targetId, { range, category })
      .then((res) => {
        if (active) setData(res);
      })
      .catch(() => {
        if (active) setData(null);
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [targetId, range, category]);

  const calendarWeeks = useMemo(() => {
    const days = data?.daily_calendar || [];
    if (days.length === 0) return [] as (ActivityDayCell | null)[][];
    // Align first day to Monday-start week column
    const firstDate = new Date(`${days[0].date}T00:00:00Z`);
    const jsDow = firstDate.getUTCDay(); // 0=Sun..6=Sat
    const mon0 = (jsDow + 6) % 7;
    const padded: (ActivityDayCell | null)[] = Array(mon0).fill(null).concat(days);
    const weeks: (ActivityDayCell | null)[][] = [];
    for (let i = 0; i < padded.length; i += 7) {
      const slice = padded.slice(i, i + 7);
      while (slice.length < 7) slice.push(null);
      weeks.push(slice);
    }
    return weeks;
  }, [data?.daily_calendar]);

  const summary = data?.summary;
  const totalEvents = summary?.total_events ?? 0;
  const peakText =
    summary && summary.peak_count > 0
      ? `${copy.days[Math.min(6, Math.max(0, summary.peak_day))]} ${String(summary.peak_hour).padStart(2, '0')}:00`
      : '—';
  const activeDaysText =
    summary && summary.current_streak_days > 0
      ? `${summary.active_days} · ${summary.current_streak_days}${copy.streakSuffix}`
      : `${summary?.active_days ?? 0}`;
  const nightText = `${Math.round(summary?.night_activity_pct ?? 0)}%`;

  const byCat = summary?.by_category;
  const catCounts: Record<ActivityHeatmapCategory, number | null> = {
    all: byCat ? byCat.posts + byCat.stories + byCat.reposts + byCat.changes : null,
    posts: byCat?.posts ?? null,
    stories: byCat?.stories ?? null,
    reposts: byCat?.reposts ?? null,
    changes: byCat?.changes ?? null,
  };

  return (
    <Card className="space-y-4">
      {/* Header + View Mode Toggle */}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-2.5 min-w-0">
          <div className="w-8 h-8 rounded-xl bg-emerald-500/12 text-emerald-600 dark:text-emerald-400 flex items-center justify-center shrink-0">
            <Flame size={16} strokeWidth={1.85} />
          </div>
          <div className="min-w-0">
            <h3 className="text-sm font-semibold text-[var(--text-primary)] truncate">{copy.title}</h3>
            <p className="text-[11px] text-[var(--text-muted)] truncate">{copy.subtitle}</p>
          </div>
        </div>

        <div className="inline-flex items-center rounded-xl bg-[var(--bg-subtle)] p-0.5 border border-[var(--border-subtle)]">
          <button
            type="button"
            onClick={() => {
              setViewMode('matrix');
              setSelectedDay(null);
            }}
            className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded-lg text-[11px] font-medium transition-colors ${
              viewMode === 'matrix'
                ? 'bg-[var(--bg-surface)] text-[var(--text-primary)] shadow-sm'
                : 'text-[var(--text-muted)] hover:text-[var(--text-primary)]'
            }`}
          >
            <Grid size={12} />
            {copy.matrix}
          </button>
          <button
            type="button"
            onClick={() => {
              setViewMode('calendar');
              setSelectedCell(null);
            }}
            className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded-lg text-[11px] font-medium transition-colors ${
              viewMode === 'calendar'
                ? 'bg-[var(--bg-surface)] text-[var(--text-primary)] shadow-sm'
                : 'text-[var(--text-muted)] hover:text-[var(--text-primary)]'
            }`}
          >
            <CalendarDays size={12} />
            {copy.calendar}
          </button>
        </div>
      </div>

      {/* Controls: Range + Category Chips */}
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="inline-flex items-center gap-1 rounded-xl bg-[var(--bg-subtle)] p-0.5 border border-[var(--border-subtle)]">
          {(['30d', '90d', '1y', 'all'] as ActivityHeatmapRange[]).map((r) => (
            <button
              key={r}
              type="button"
              onClick={() => setRange(r)}
              className={`px-2.5 py-1 rounded-lg text-[11px] font-medium transition-colors ${
                range === r
                  ? 'bg-[#0C7FF2] text-white shadow-sm'
                  : 'text-[var(--text-secondary)] hover:text-[var(--text-primary)]'
              }`}
            >
              {copy.ranges[r]}
            </button>
          ))}
        </div>

        <div className="flex flex-wrap items-center gap-1.5">
          {(['all', 'posts', 'stories', 'reposts', 'changes'] as ActivityHeatmapCategory[]).map((cat) => {
            const active = category === cat;
            const cnt = catCounts[cat];
            return (
              <button
                key={cat}
                type="button"
                onClick={() => setCategory(cat)}
                className={`px-2.5 py-1 rounded-full text-[11px] font-medium border transition-colors ${
                  active
                    ? 'border-[#0C7FF2] bg-[var(--accent-soft)] text-[#0C7FF2] dark:text-[#58A6FF]'
                    : 'border-[var(--border-subtle)] bg-[var(--bg-subtle)]/50 text-[var(--text-secondary)] hover:text-[var(--text-primary)]'
                }`}
              >
                {copy.categories[cat]}
                {cnt !== null && cnt > 0 ? <span className="ml-1 opacity-75">{cnt}</span> : null}
              </button>
            );
          })}
        </div>
      </div>

      {/* 3 KPI Strip */}
      <div className="grid grid-cols-3 gap-2">
        <div className="rounded-xl bg-[var(--bg-subtle)]/65 border border-[var(--border-subtle)] px-3 py-2">
          <div className="flex items-center gap-1 text-[10px] font-medium text-[var(--text-muted)]">
            <Clock size={11} className="text-[#0C7FF2]" />
            <span className="truncate">{copy.peak}</span>
          </div>
          <div className="text-xs sm:text-sm font-semibold text-[var(--text-primary)] mt-0.5 truncate">
            {peakText}
          </div>
        </div>
        <div className="rounded-xl bg-[var(--bg-subtle)]/65 border border-[var(--border-subtle)] px-3 py-2">
          <div className="flex items-center gap-1 text-[10px] font-medium text-[var(--text-muted)]">
            <Flame size={11} className="text-emerald-500" />
            <span className="truncate">{copy.activeDays}</span>
          </div>
          <div className="text-xs sm:text-sm font-semibold text-[var(--text-primary)] mt-0.5 truncate">
            {activeDaysText}
          </div>
        </div>
        <div className="rounded-xl bg-[var(--bg-subtle)]/65 border border-[var(--border-subtle)] px-3 py-2">
          <div className="flex items-center gap-1 text-[10px] font-medium text-[var(--text-muted)]">
            <Moon size={11} className="text-amber-500" />
            <span className="truncate">{copy.night}</span>
          </div>
          <div className="text-xs sm:text-sm font-semibold text-[var(--text-primary)] mt-0.5 truncate">
            {nightText}
          </div>
        </div>
      </div>

      {/* Visualization Body */}
      {loading ? (
        <div className="h-36 rounded-xl bg-[var(--bg-subtle)]/60 animate-pulse" />
      ) : !data || totalEvents === 0 ? (
        <div className="rounded-xl bg-[var(--bg-subtle)]/60 border border-[var(--border-subtle)] px-4 py-5 text-xs text-[var(--text-muted)] text-center">
          {copy.empty}
        </div>
      ) : viewMode === 'matrix' ? (
        <div className="space-y-1.5 overflow-x-auto pb-1">
          <div className="min-w-[460px] space-y-1">
            {data.matrix_7x24.map((row, dayIdx) => (
              <div key={dayIdx} className="flex items-center gap-1.5">
                <span className="w-8 text-[10px] font-medium text-[var(--text-muted)] text-right shrink-0">
                  {copy.days[dayIdx]}
                </span>
                <div
                  className="flex-1 grid gap-[3px]"
                  style={{ gridTemplateColumns: 'repeat(24, minmax(0, 1fr))' }}
                >
                  {row.map((count, hourIdx) => {
                    const lvl = quantizeLevel(count, data.max_cell);
                    const isSel = selectedCell?.day === dayIdx && selectedCell?.hour === hourIdx;
                    return (
                      <button
                        key={hourIdx}
                        type="button"
                        title={`${copy.days[dayIdx]} ${String(hourIdx).padStart(2, '0')}:00 — ${count} ${copy.events}`}
                        onClick={() =>
                          setSelectedCell((prev) =>
                            prev && prev.day === dayIdx && prev.hour === hourIdx
                              ? null
                              : { day: dayIdx, hour: hourIdx, count }
                          )
                        }
                        className={`h-4 rounded-[4px] transition-transform duration-150 hover:scale-110 ${
                          LEVEL_CLASSES[lvl]
                        } ${isSel ? 'ring-2 ring-[var(--text-primary)] ring-offset-1 ring-offset-[var(--bg-surface)]' : ''}`}
                      />
                    );
                  })}
                </div>
              </div>
            ))}

            {/* Hour tick labels */}
            <div className="flex items-center gap-1.5 pt-0.5">
              <span className="w-8 shrink-0" />
              <div className="flex-1 grid grid-cols-8 text-[10px] font-mono text-[var(--text-muted)]">
                {HOURS_TICKS.map((h) => (
                  <span key={h}>{String(h).padStart(2, '0')}</span>
                ))}
              </div>
            </div>
          </div>
        </div>
      ) : (
        <div className="overflow-x-auto pb-1">
          <div className="inline-flex items-start gap-1.5 min-w-full">
            <div className="flex flex-col gap-[3px] pr-1">
              {copy.days.map((d, idx) => (
                <span
                  key={d}
                  className="h-3.5 text-[9px] leading-3.5 text-[var(--text-muted)] text-right w-7"
                >
                  {idx % 2 === 0 ? d : ''}
                </span>
              ))}
            </div>
            <div className="flex gap-[3px]">
              {calendarWeeks.map((week, wIdx) => (
                <div key={wIdx} className="flex flex-col gap-[3px]">
                  {week.map((day, dIdx) => {
                    if (!day) {
                      return <div key={dIdx} className="w-3.5 h-3.5 rounded-[3px] opacity-0" />;
                    }
                    const isSel = selectedDay?.date === day.date;
                    return (
                      <button
                        key={day.date}
                        type="button"
                        title={`${day.date} — ${day.total} ${copy.events}`}
                        onClick={() =>
                          setSelectedDay((prev) => (prev?.date === day.date ? null : day))
                        }
                        className={`w-3.5 h-3.5 rounded-[3px] transition-transform duration-150 hover:scale-115 ${
                          LEVEL_CLASSES[Math.min(4, Math.max(0, day.level))]
                        } ${isSel ? 'ring-2 ring-[var(--text-primary)] ring-offset-1 ring-offset-[var(--bg-surface)]' : ''}`}
                      />
                    );
                  })}
                </div>
              ))}
            </div>
          </div>
        </div>
      )}

      {/* Interactive Cell Detail Bar */}
      {(selectedCell || selectedDay) && (
        <div className="flex items-center justify-between gap-2 rounded-xl bg-[var(--accent-soft)] border border-[#0C7FF2]/30 px-3 py-2 text-xs">
          <div className="font-medium text-[var(--text-primary)] truncate">
            {selectedCell ? (
              <>
                {copy.days[selectedCell.day]} · {String(selectedCell.hour).padStart(2, '0')}:00 —{' '}
                <span className="font-semibold">
                  {selectedCell.count} {copy.events}
                </span>
              </>
            ) : selectedDay ? (
              <>
                {selectedDay.date} —{' '}
                <span className="font-semibold">
                  {selectedDay.total} {copy.events}
                </span>
                {selectedDay.total > 0 && (
                  <span className="ml-2 text-[11px] text-[var(--text-secondary)]">
                    ({copy.categories.posts}: {selectedDay.posts}, {copy.categories.stories}:{' '}
                    {selectedDay.stories}, {copy.categories.reposts}: {selectedDay.reposts},{' '}
                    {copy.categories.changes}: {selectedDay.changes})
                  </span>
                )}
              </>
            ) : null}
          </div>
          <button
            type="button"
            onClick={() => {
              setSelectedCell(null);
              setSelectedDay(null);
            }}
            aria-label="Close detail"
            className="p-1 rounded-lg text-[var(--text-muted)] hover:text-[var(--text-primary)]"
          >
            <X size={13} />
          </button>
        </div>
      )}

      {/* Intensity Legend */}
      {!loading && data && totalEvents > 0 && (
        <div className="flex items-center justify-end gap-1.5 text-[10px] text-[var(--text-muted)]">
          <span>{copy.less}</span>
          {LEVEL_CLASSES.map((cls, i) => (
            <span key={i} className={`w-3 h-3 rounded-[3px] inline-block ${cls}`} />
          ))}
          <span>{copy.more}</span>
        </div>
      )}
    </Card>
  );
};
