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
import {
  Activity,
  BarChart3,
  BedDouble,
  CalendarDays,
  CheckCircle2,
  Clock,
  Flame,
  Grid,
  Moon,
  Sun,
  Sunrise,
  Sunset,
  TrendingDown,
  TrendingUp,
  X,
} from 'lucide-react';

interface ActivityHeatmapProps {
  targetId: string;
}

type ViewMode = 'matrix' | 'calendar' | 'rhythm';

interface HeatmapCopy {
  title: string;
  subtitle: string;
  matrix: string;
  calendar: string;
  rhythm: string;
  ranges: Record<ActivityHeatmapRange, string>;
  categories: Record<ActivityHeatmapCategory, string>;
  days: [string, string, string, string, string, string, string];
  peak: string;
  consistency: string;
  activeDays: string;
  streakSuffix: string;
  bestPrefix: string;
  night: string;
  weekendPrefix: string;
  avgPerDaySuffix: string;
  empty: string;
  events: string;
  less: string;
  more: string;
  rhythm24h: string;
  rhythmWeekday: string;
  todTitle: string;
  todMorning: string;
  todAfternoon: string;
  todEvening: string;
  todNight: string;
  quietest: string;
  chrono: Record<string, string>;
}

const COPY: Record<'az' | 'en' | 'tr' | 'ru', HeatmapCopy> = {
  az: {
    title: 'Hesab Aktivliyi Studiyası',
    subtitle: 'Davranış ritmi, paylaşım sıxlığı və zaman profili',
    matrix: '7×24',
    calendar: 'Təqvim',
    rhythm: 'Ritm',
    ranges: { '30d': '30G', '90d': '90G', '1y': '1İl', all: 'Hamısı' },
    categories: {
      all: 'Hamısı',
      posts: 'Postlar',
      stories: 'Hekayələr',
      reposts: 'Repostlar',
      comments: 'Rəylər',
      changes: 'Dəyişikliklər',
    },
    days: ['B.e', 'Ç.a', 'Çər', 'C.a', 'Cüm', 'Şən', 'Baz'],
    peak: 'Pik Pəncərə',
    consistency: 'Sabitlik Skoru',
    activeDays: 'Aktiv Günlər',
    streakSuffix: 'g seriya',
    bestPrefix: 'maks',
    night: 'Gecə (00–06)',
    weekendPrefix: 'Həftəsonu',
    avgPerDaySuffix: '/gün orta',
    empty: 'Bu dövrdə qeydə alınmış aktivlik yoxdur. Post, hekayə, rəy və dəyişikliklər arxivləndikcə avtomatik dolur.',
    events: 'hadisə',
    less: 'Az',
    more: 'Çox',
    rhythm24h: '24 Saatlıq Sirkadian Paylanma',
    rhythmWeekday: 'Həftə Günləri Üzrə Sıxlıq',
    todTitle: 'Günün Saat Qurşaqları',
    todMorning: 'Səhər',
    todAfternoon: 'Günorta',
    todEvening: 'Axşam',
    todNight: 'Gecə',
    quietest: 'Ən sakit',
    chrono: {
      early_bird: 'Səhər Aktiv',
      daytime: 'Gündüz Aktiv',
      evening: 'Axşam Aktiv',
      night_owl: 'Gecə Quşu',
      balanced: 'Balanslı Ritm',
    },
  },
  en: {
    title: 'Account Activity Studio',
    subtitle: 'Behavioral rhythm, posting cadence & time profile',
    matrix: '7×24',
    calendar: 'Calendar',
    rhythm: 'Rhythm',
    ranges: { '30d': '30D', '90d': '90D', '1y': '1Y', all: 'All' },
    categories: {
      all: 'All',
      posts: 'Posts',
      stories: 'Stories',
      reposts: 'Reposts',
      comments: 'Comments',
      changes: 'Changes',
    },
    days: ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'],
    peak: 'Peak Window',
    consistency: 'Consistency',
    activeDays: 'Active Days',
    streakSuffix: 'd streak',
    bestPrefix: 'best',
    night: 'Night (00–06)',
    weekendPrefix: 'Weekend',
    avgPerDaySuffix: '/day avg',
    empty: 'No recorded activity in this range yet. Data builds automatically as posts, stories, comments, and changes are archived.',
    events: 'events',
    less: 'Less',
    more: 'More',
    rhythm24h: '24-Hour Circadian Distribution',
    rhythmWeekday: 'Day-of-Week Intensity',
    todTitle: 'Time-of-Day Breakdown',
    todMorning: 'Morning',
    todAfternoon: 'Afternoon',
    todEvening: 'Evening',
    todNight: 'Night',
    quietest: 'Quietest',
    chrono: {
      early_bird: 'Early Bird',
      daytime: 'Daytime',
      evening: 'Evening Peak',
      night_owl: 'Night Owl',
      balanced: 'Balanced',
    },
  },
  tr: {
    title: 'Hesap Aktivite Stüdyosu',
    subtitle: 'Davranış ritmi, paylaşım sıklığı ve zaman profili',
    matrix: '7×24',
    calendar: 'Takvim',
    rhythm: 'Ritim',
    ranges: { '30d': '30G', '90d': '90G', '1y': '1Y', all: 'Tümü' },
    categories: {
      all: 'Tümü',
      posts: 'Gönderiler',
      stories: 'Hikayeler',
      reposts: 'Repostlar',
      comments: 'Yorumlar',
      changes: 'Değişiklikler',
    },
    days: ['Pzt', 'Sal', 'Çar', 'Per', 'Cum', 'Cmt', 'Paz'],
    peak: 'Zirve Pencere',
    consistency: 'İstikrar Skoru',
    activeDays: 'Aktif Gün',
    streakSuffix: 'g seri',
    bestPrefix: 'en iyi',
    night: 'Gece (00–06)',
    weekendPrefix: 'Hafta sonu',
    avgPerDaySuffix: '/gün ort.',
    empty: 'Bu aralıkta kayıtlı aktivite yok. Gönderi, hikaye, yorum ve değişiklikler arşivlendikçe otomatik oluşur.',
    events: 'etkinlik',
    less: 'Az',
    more: 'Çok',
    rhythm24h: '24 Saatlik Sirkadiyen Dağılım',
    rhythmWeekday: 'Haftanın Günleri Yoğunluğu',
    todTitle: 'Günün Zaman Dilimleri',
    todMorning: 'Sabah',
    todAfternoon: 'Öğle',
    todEvening: 'Akşam',
    todNight: 'Gece',
    quietest: 'En sakin',
    chrono: {
      early_bird: 'Sabah Aktif',
      daytime: 'Gündüz Aktif',
      evening: 'Akşam Aktif',
      night_owl: 'Gece Kuşu',
      balanced: 'Dengeli Ritim',
    },
  },
  ru: {
    title: 'Студия активности аккаунта',
    subtitle: 'Ритм публикаций, стабильность и профиль времени',
    matrix: '7×24',
    calendar: 'Календарь',
    rhythm: 'Ритм',
    ranges: { '30d': '30Д', '90d': '90Д', '1y': '1Г', all: 'Всё' },
    categories: {
      all: 'Всё',
      posts: 'Посты',
      stories: 'Истории',
      reposts: 'Репосты',
      comments: 'Комментарии',
      changes: 'Изменения',
    },
    days: ['Пн', 'Вт', 'Ср', 'Чт', 'Пт', 'Сб', 'Вс'],
    peak: 'Пиковое окно',
    consistency: 'Стабильность',
    activeDays: 'Активные дни',
    streakSuffix: 'д серия',
    bestPrefix: 'рекорд',
    night: 'Ночь (00–06)',
    weekendPrefix: 'Выходные',
    avgPerDaySuffix: '/день ср.',
    empty: 'За выбранный период активности пока нет. Данные накапливаются автоматически по мере архивации.',
    events: 'событий',
    less: 'Меньше',
    more: 'Больше',
    rhythm24h: '24-часовое распределение',
    rhythmWeekday: 'Интенсивность по дням недели',
    todTitle: 'Время суток',
    todMorning: 'Утро',
    todAfternoon: 'День',
    todEvening: 'Вечер',
    todNight: 'Ночь',
    quietest: 'Тихое окно',
    chrono: {
      early_bird: 'Жаворонок',
      daytime: 'Дневной',
      evening: 'Вечерний',
      night_owl: 'Сова',
      balanced: 'Сбалансированный',
    },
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

const CAT_COLORS: Record<ActivityHeatmapCategory, string> = {
  all: '#0C7FF2',
  posts: '#0C7FF2',
  stories: '#8B5CF6',
  reposts: '#10B981',
  comments: '#06B6D4',
  changes: '#F59E0B',
};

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
  const [selectedHour, setSelectedHour] = useState<number | null>(null);

  useEffect(() => {
    let active = true;
    setLoading(true);
    setSelectedCell(null);
    setSelectedDay(null);
    setSelectedHour(null);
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
    const firstDate = new Date(`${days[0].date}T00:00:00Z`);
    const jsDow = firstDate.getUTCDay();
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

  // Derive hourly & weekday totals cleanly even if talking to an older backend
  const hourlyTotals = useMemo(() => {
    if (summary?.hourly_totals && summary.hourly_totals.length === 24) {
      return summary.hourly_totals;
    }
    const totals = Array(24).fill(0) as number[];
    data?.matrix_7x24?.forEach((row) => {
      row.forEach((v, h) => {
        if (h < 24) totals[h] += v;
      });
    });
    return totals;
  }, [data?.matrix_7x24, summary?.hourly_totals]);

  const weekdayTotals = useMemo(() => {
    if (summary?.weekday_totals && summary.weekday_totals.length === 7) {
      return summary.weekday_totals;
    }
    return (data?.matrix_7x24 || []).map((row) => row.reduce((a, b) => a + b, 0));
  }, [data?.matrix_7x24, summary?.weekday_totals]);

  const timeOfDay = useMemo(() => {
    if (summary?.time_of_day) return summary.time_of_day;
    let morning = 0;
    let afternoon = 0;
    let evening = 0;
    let night = 0;
    hourlyTotals.forEach((cnt, h) => {
      if (h < 6) night += cnt;
      else if (h < 12) morning += cnt;
      else if (h < 18) afternoon += cnt;
      else evening += cnt;
    });
    return { morning, afternoon, evening, night };
  }, [hourlyTotals, summary?.time_of_day]);

  const peakText =
    summary && summary.peak_count > 0
      ? `${copy.days[Math.min(6, Math.max(0, summary.peak_day))]} ${String(summary.peak_hour).padStart(2, '0')}:00`
      : '—';
  const consistencyScore = summary?.consistency_score ?? 0;
  const avgPerActiveDay = summary?.avg_per_active_day ?? (summary && summary.active_days > 0 ? +(totalEvents / summary.active_days).toFixed(1) : 0);
  const weekendPct = Math.round(summary?.weekend_activity_pct ?? 0);
  const nightText = `${Math.round(summary?.night_activity_pct ?? 0)}%`;
  const chronoKey = summary?.chronotype || 'balanced';
  const chronoLabel = copy.chrono[chronoKey] || copy.chrono.balanced;
  const trendDelta = summary?.trend_delta_pct;

  const byCat = summary?.by_category;
  const catCounts: Record<ActivityHeatmapCategory, number> = {
    all: byCat
      ? byCat.posts + byCat.stories + byCat.reposts + (byCat.comments ?? 0) + byCat.changes
      : 0,
    posts: byCat?.posts ?? 0,
    stories: byCat?.stories ?? 0,
    reposts: byCat?.reposts ?? 0,
    comments: byCat?.comments ?? 0,
    changes: byCat?.changes ?? 0,
  };

  const maxHour = Math.max(1, ...hourlyTotals);
  const maxWeekday = Math.max(1, ...weekdayTotals);
  const todTotal = Math.max(1, timeOfDay.morning + timeOfDay.afternoon + timeOfDay.evening + timeOfDay.night);

  return (
    <Card className="space-y-4">
      {/* Studio Header + 3-Mode Toggle */}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-3 min-w-0">
          <div className="w-9 h-9 rounded-xl bg-gradient-to-br from-[#0C7FF2]/18 to-emerald-500/18 text-[#0C7FF2] dark:text-[#58A6FF] flex items-center justify-center shrink-0">
            <Activity size={17} strokeWidth={2} />
          </div>
          <div className="min-w-0">
            <div className="flex items-center gap-2 flex-wrap">
              <h3 className="text-sm font-semibold text-[var(--text-primary)] truncate">
                {copy.title}
              </h3>
              {totalEvents > 0 && (
                <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-[10px] font-semibold bg-violet-500/12 text-violet-600 dark:text-violet-400">
                  {chronoLabel}
                </span>
              )}
              {typeof trendDelta === 'number' && (
                <span
                  className={`inline-flex items-center gap-0.5 px-1.5 py-0.5 rounded-md text-[10px] font-bold ${
                    trendDelta >= 0
                      ? 'bg-emerald-500/12 text-emerald-600 dark:text-emerald-400'
                      : 'bg-amber-500/12 text-amber-600 dark:text-amber-400'
                  }`}
                >
                  {trendDelta >= 0 ? <TrendingUp size={10} /> : <TrendingDown size={10} />}
                  {trendDelta >= 0 ? `+${trendDelta}%` : `${trendDelta}%`}
                </span>
              )}
            </div>
            <p className="text-[11px] text-[var(--text-muted)] truncate">
              {copy.subtitle} · {totalEvents} {copy.events}
            </p>
          </div>
        </div>

        <div className="inline-flex items-center rounded-xl bg-[var(--bg-subtle)] p-0.5 border border-[var(--border-subtle)]">
          {(
            [
              ['matrix', Grid, copy.matrix],
              ['calendar', CalendarDays, copy.calendar],
              ['rhythm', BarChart3, copy.rhythm],
            ] as const
          ).map(([mode, IconComp, label]) => (
            <button
              key={mode}
              type="button"
              onClick={() => {
                setViewMode(mode);
                setSelectedCell(null);
                setSelectedDay(null);
                setSelectedHour(null);
              }}
              className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded-lg text-[11px] font-medium transition-all duration-150 ${
                viewMode === mode
                  ? 'bg-[var(--bg-surface)] text-[#0C7FF2] dark:text-[#58A6FF] shadow-sm'
                  : 'text-[var(--text-muted)] hover:text-[var(--text-primary)]'
              }`}
            >
              <IconComp size={12} />
              {label}
            </button>
          ))}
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
          {(['all', 'posts', 'stories', 'reposts', 'comments', 'changes'] as ActivityHeatmapCategory[]).map(
            (cat) => {
              const active = category === cat;
              const cnt = catCounts[cat];
              return (
                <button
                  key={cat}
                  type="button"
                  onClick={() => setCategory(cat)}
                  className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-[11px] font-medium border transition-colors ${
                    active
                      ? 'border-[#0C7FF2] bg-[var(--accent-soft)] text-[#0C7FF2] dark:text-[#58A6FF]'
                      : 'border-[var(--border-subtle)] bg-[var(--bg-subtle)]/50 text-[var(--text-secondary)] hover:text-[var(--text-primary)]'
                  }`}
                >
                  {cat !== 'all' && (
                    <span
                      className="w-1.5 h-1.5 rounded-full shrink-0"
                      style={{ backgroundColor: CAT_COLORS[cat] }}
                    />
                  )}
                  {copy.categories[cat]}
                  {cnt > 0 ? <span className="opacity-75">{cnt}</span> : null}
                </button>
              );
            }
          )}
        </div>
      </div>

      {/* Proportional Category Mix Bar */}
      {catCounts.all > 0 && (
        <div className="flex h-2 w-full rounded-full overflow-hidden gap-0.5 bg-[var(--bg-subtle)]">
          {(['posts', 'stories', 'reposts', 'comments', 'changes'] as ActivityHeatmapCategory[]).map(
            (cat) => {
              const cnt = catCounts[cat];
              if (cnt <= 0) return null;
              const pct = (cnt / catCounts.all) * 100;
              const emphasized = category === 'all' || category === cat;
              return (
                <button
                  key={cat}
                  type="button"
                  title={`${copy.categories[cat]}: ${cnt} (${Math.round(pct)}%)`}
                  onClick={() => setCategory(category === cat ? 'all' : cat)}
                  style={{
                    width: `${Math.max(pct, 2)}%`,
                    backgroundColor: CAT_COLORS[cat],
                    opacity: emphasized ? 0.9 : 0.25,
                  }}
                  className="h-full rounded-sm transition-all duration-300 hover:opacity-100"
                />
              );
            }
          )}
        </div>
      )}

      {/* Executive 4-KPI Studio Grid */}
      <div className="grid grid-cols-2 lg:grid-cols-4 gap-2.5">
        <div className="rounded-xl bg-[var(--bg-subtle)]/65 border border-[var(--border-subtle)] px-3 py-2.5">
          <div className="flex items-center gap-1.5 text-[10.5px] font-medium text-[var(--text-muted)]">
            <Clock size={12} className="text-[#0C7FF2]" />
            <span className="truncate">{copy.peak}</span>
          </div>
          <div className="text-sm font-bold text-[var(--text-primary)] mt-1 truncate">
            {peakText}
          </div>
          <div className="text-[10px] text-[var(--text-muted)] mt-0.5">
            {summary && summary.peak_count > 0 ? `${summary.peak_count} ${copy.events}` : '—'}
          </div>
        </div>

        <div className="rounded-xl bg-[var(--bg-subtle)]/65 border border-[var(--border-subtle)] px-3 py-2.5">
          <div className="flex items-center gap-1.5 text-[10.5px] font-medium text-[var(--text-muted)]">
            <CheckCircle2 size={12} className="text-emerald-500" />
            <span className="truncate">{copy.consistency}</span>
          </div>
          <div className="text-sm font-bold text-[var(--text-primary)] mt-1 truncate">
            {consistencyScore}/100
          </div>
          <div className="h-1 w-full rounded-full bg-[var(--border-subtle)] mt-1.5 overflow-hidden">
            <div
              className="h-full rounded-full bg-emerald-500 transition-all duration-500"
              style={{ width: `${Math.min(100, Math.max(0, consistencyScore))}%` }}
            />
          </div>
          <div className="text-[10px] text-[var(--text-muted)] mt-1">
            {avgPerActiveDay}
            {copy.avgPerDaySuffix}
          </div>
        </div>

        <div className="rounded-xl bg-[var(--bg-subtle)]/65 border border-[var(--border-subtle)] px-3 py-2.5">
          <div className="flex items-center gap-1.5 text-[10.5px] font-medium text-[var(--text-muted)]">
            <Flame size={12} className="text-amber-500" />
            <span className="truncate">{copy.activeDays}</span>
          </div>
          <div className="text-sm font-bold text-[var(--text-primary)] mt-1 truncate">
            {summary?.active_days ?? 0}d
          </div>
          <div className="text-[10px] text-[var(--text-muted)] mt-0.5 truncate">
            {summary?.current_streak_days ?? 0}
            {copy.streakSuffix} · {copy.bestPrefix} {summary?.longest_streak_days ?? 0}d
          </div>
        </div>

        <div className="rounded-xl bg-[var(--bg-subtle)]/65 border border-[var(--border-subtle)] px-3 py-2.5">
          <div className="flex items-center gap-1.5 text-[10.5px] font-medium text-[var(--text-muted)]">
            <Moon size={12} className="text-violet-500" />
            <span className="truncate">{copy.night}</span>
          </div>
          <div className="text-sm font-bold text-[var(--text-primary)] mt-1 truncate">
            {nightText}
          </div>
          <div className="text-[10px] text-[var(--text-muted)] mt-0.5 truncate">
            {copy.weekendPrefix}: {weekendPct}%
          </div>
        </div>
      </div>

      {/* Visualization Body */}
      {loading ? (
        <div className="h-40 rounded-xl bg-[var(--bg-subtle)]/60 animate-pulse" />
      ) : !data || totalEvents === 0 ? (
        <div className="rounded-xl bg-[var(--bg-subtle)]/60 border border-[var(--border-subtle)] px-4 py-6 text-xs text-[var(--text-muted)] text-center">
          {copy.empty}
        </div>
      ) : viewMode === 'matrix' ? (
        <div className="space-y-1.5 overflow-x-auto pb-1">
          <div className="min-w-[480px] space-y-1">
            {/* Integrated 24h Sparkline above matrix */}
            <div className="flex items-end gap-1.5 pb-1">
              <span className="w-8 shrink-0" />
              <div
                className="flex-1 grid gap-[3px] items-end h-6"
                style={{ gridTemplateColumns: 'repeat(24, minmax(0, 1fr))' }}
              >
                {hourlyTotals.map((cnt, h) => {
                  const pct = cnt > 0 ? Math.max(14, (cnt / maxHour) * 100) : 6;
                  const focused = selectedCell?.hour === h;
                  return (
                    <div
                      key={h}
                      title={`${String(h).padStart(2, '0')}:00 — ${cnt} ${copy.events}`}
                      style={{ height: `${pct}%` }}
                      className={`rounded-t-[2px] transition-all duration-300 ${
                        cnt === 0
                          ? 'bg-[var(--border-subtle)]/50'
                          : focused
                          ? 'bg-emerald-500'
                          : 'bg-[#0C7FF2]/60'
                      }`}
                    />
                  );
                })}
              </div>
              <span className="w-8 shrink-0" />
            </div>

            {data.matrix_7x24.map((row, dayIdx) => {
              const rowTotal = weekdayTotals[dayIdx] ?? 0;
              return (
                <div key={dayIdx} className="flex items-center gap-1.5">
                  <span
                    className={`w-8 text-[10px] font-medium text-right shrink-0 ${
                      selectedCell?.day === dayIdx
                        ? 'text-[#0C7FF2] font-bold'
                        : 'text-[var(--text-muted)]'
                    }`}
                  >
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
                          } ${
                            isSel
                              ? 'ring-2 ring-[var(--text-primary)] ring-offset-1 ring-offset-[var(--bg-surface)]'
                              : ''
                          }`}
                        />
                      );
                    })}
                  </div>
                  <span
                    className={`w-8 text-[10px] font-mono text-right shrink-0 ${
                      rowTotal === maxWeekday && rowTotal > 0
                        ? 'text-emerald-600 dark:text-emerald-400 font-bold'
                        : 'text-[var(--text-muted)]'
                    }`}
                  >
                    {rowTotal > 0 ? rowTotal : '·'}
                  </span>
                </div>
              );
            })}

            {/* Hour tick labels */}
            <div className="flex items-center gap-1.5 pt-0.5">
              <span className="w-8 shrink-0" />
              <div className="flex-1 grid grid-cols-8 text-[10px] font-mono text-[var(--text-muted)]">
                {HOURS_TICKS.map((h) => (
                  <span key={h}>{String(h).padStart(2, '0')}</span>
                ))}
              </div>
              <span className="w-8 shrink-0" />
            </div>
          </div>
        </div>
      ) : viewMode === 'calendar' ? (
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
                        } ${
                          isSel
                            ? 'ring-2 ring-[var(--text-primary)] ring-offset-1 ring-offset-[var(--bg-surface)]'
                            : ''
                        }`}
                      />
                    );
                  })}
                </div>
              ))}
            </div>
          </div>
        </div>
      ) : (
        /* Rhythm & Charts Studio View */
        <div className="space-y-4">
          {/* 24-Hour Circadian Bar Chart */}
          <div className="space-y-2">
            <div className="flex items-center justify-between gap-2">
              <span className="text-xs font-semibold text-[var(--text-primary)]">
                {copy.rhythm24h}
              </span>
              {typeof summary?.quietest_hour_start === 'number' && (
                <span className="inline-flex items-center gap-1 text-[10.5px] text-[var(--text-muted)]">
                  <BedDouble size={12} />
                  {copy.quietest}: {String(summary.quietest_hour_start).padStart(2, '0')}:00–
                  {String((summary.quietest_hour_start + 4) % 24).padStart(2, '0')}:00
                </span>
              )}
            </div>
            <div
              className="grid gap-1 items-end h-24 pt-2"
              style={{ gridTemplateColumns: 'repeat(24, minmax(0, 1fr))' }}
            >
              {hourlyTotals.map((cnt, h) => {
                const pct = cnt > 0 ? Math.max(10, (cnt / maxHour) * 100) : 3;
                const isSel = selectedHour === h;
                const isPeak = cnt === maxHour && cnt > 0;
                const isNight = h < 6;
                return (
                  <button
                    key={h}
                    type="button"
                    title={`${String(h).padStart(2, '0')}:00 — ${cnt} ${copy.events}`}
                    onClick={() => setSelectedHour((prev) => (prev === h ? null : h))}
                    style={{ height: `${pct}%` }}
                    className={`rounded-t-[4px] transition-all duration-200 hover:brightness-110 ${
                      cnt === 0
                        ? 'bg-[var(--border-subtle)]/55'
                        : isSel
                        ? 'bg-emerald-500 ring-2 ring-[var(--text-primary)]'
                        : isPeak
                        ? 'bg-emerald-500'
                        : isNight
                        ? 'bg-violet-500/80'
                        : 'bg-[#0C7FF2]/80'
                    }`}
                  />
                );
              })}
            </div>
            <div className="flex justify-between text-[10px] font-mono text-[var(--text-muted)]">
              <span>00:00</span>
              <span>06:00</span>
              <span>12:00</span>
              <span>18:00</span>
              <span>23:00</span>
            </div>
          </div>

          {/* Weekday Bars + Time-of-Day Breakdown */}
          <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
            <div className="space-y-2 rounded-xl bg-[var(--bg-subtle)]/45 border border-[var(--border-subtle)] p-3">
              <div className="text-xs font-semibold text-[var(--text-primary)]">
                {copy.rhythmWeekday}
              </div>
              <div className="grid grid-cols-7 gap-1.5 items-end pt-2">
                {weekdayTotals.map((cnt, d) => {
                  const pct = cnt > 0 ? Math.max(12, (cnt / maxWeekday) * 100) : 4;
                  const isPeak = cnt === maxWeekday && cnt > 0;
                  const isWeekend = d >= 5;
                  return (
                    <div key={d} className="flex flex-col items-center gap-1">
                      <span className="text-[10px] font-mono text-[var(--text-muted)]">{cnt}</span>
                      <div className="w-full h-14 rounded-md bg-[var(--bg-surface)] flex items-end overflow-hidden p-0.5">
                        <div
                          style={{ height: `${pct}%` }}
                          className={`w-full rounded-[4px] transition-all duration-300 ${
                            cnt === 0
                              ? 'bg-[var(--border-subtle)]/45'
                              : isPeak
                              ? 'bg-emerald-500'
                              : isWeekend
                              ? 'bg-violet-500/80'
                              : 'bg-[#0C7FF2]/75'
                          }`}
                        />
                      </div>
                      <span
                        className={`text-[10px] font-medium ${
                          isWeekend
                            ? 'text-violet-600 dark:text-violet-400'
                            : 'text-[var(--text-muted)]'
                        }`}
                      >
                        {copy.days[d]}
                      </span>
                    </div>
                  );
                })}
              </div>
            </div>

            <div className="space-y-2 rounded-xl bg-[var(--bg-subtle)]/45 border border-[var(--border-subtle)] p-3">
              <div className="text-xs font-semibold text-[var(--text-primary)]">
                {copy.todTitle}
              </div>
              <div className="grid grid-cols-2 gap-2 pt-1">
                {(
                  [
                    { label: copy.todMorning, win: '06–11', cnt: timeOfDay.morning, Icon: Sunrise, color: '#F59E0B' },
                    { label: copy.todAfternoon, win: '12–17', cnt: timeOfDay.afternoon, Icon: Sun, color: '#0C7FF2' },
                    { label: copy.todEvening, win: '18–23', cnt: timeOfDay.evening, Icon: Sunset, color: '#10B981' },
                    { label: copy.todNight, win: '00–05', cnt: timeOfDay.night, Icon: Moon, color: '#8B5CF6' },
                  ] as const
                ).map(({ label, win, cnt, Icon, color }) => {
                  const pct = Math.round((cnt / todTotal) * 100);
                  return (
                    <div
                      key={win}
                      className="rounded-lg bg-[var(--bg-surface)] border border-[var(--border-subtle)] px-2.5 py-2 space-y-1.5"
                    >
                      <div className="flex items-center justify-between gap-1">
                        <div className="flex items-center gap-1.5 min-w-0">
                          <Icon size={12} style={{ color }} className="shrink-0" />
                          <span className="text-[11px] font-medium text-[var(--text-primary)] truncate">
                            {label}
                          </span>
                        </div>
                        <span className="text-[11px] font-bold" style={{ color }}>
                          {pct}%
                        </span>
                      </div>
                      <div className="h-1 w-full rounded-full bg-[var(--bg-subtle)] overflow-hidden">
                        <div
                          className="h-full rounded-full transition-all duration-300"
                          style={{ width: `${pct}%`, backgroundColor: color }}
                        />
                      </div>
                      <div className="flex items-center justify-between text-[9.5px] text-[var(--text-muted)]">
                        <span>{win}</span>
                        <span>{cnt}</span>
                      </div>
                    </div>
                  );
                })}
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Interactive Cell / Day / Hour Detail Bar */}
      {(selectedCell || selectedDay || selectedHour !== null) && (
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
                    {selectedDay.stories}, {copy.categories.reposts}: {selectedDay.reposts}
                    {typeof selectedDay.comments === 'number'
                      ? `, ${copy.categories.comments}: ${selectedDay.comments}`
                      : ''}
                    , {copy.categories.changes}: {selectedDay.changes})
                  </span>
                )}
              </>
            ) : selectedHour !== null ? (
              <>
                {String(selectedHour).padStart(2, '0')}:00–{String(selectedHour).padStart(2, '0')}:59 —{' '}
                <span className="font-semibold">
                  {hourlyTotals[selectedHour] ?? 0} {copy.events}
                </span>
              </>
            ) : null}
          </div>
          <button
            type="button"
            onClick={() => {
              setSelectedCell(null);
              setSelectedDay(null);
              setSelectedHour(null);
            }}
            aria-label="Close detail"
            className="p-1 rounded-lg text-[var(--text-muted)] hover:text-[var(--text-primary)]"
          >
            <X size={13} />
          </button>
        </div>
      )}

      {/* Intensity Legend */}
      {!loading && data && totalEvents > 0 && viewMode !== 'rhythm' && (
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
