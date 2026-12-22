import { ScoreAction, ScoreState, SportDefinition, SportId } from '../types/megcam';

export const SPORTS_LIST: SportDefinition[] = [
  { id: 'futbol', name: 'Fútbol', periodLabel: 'Tiempo', maxPeriods: 2, defaultDurationSeconds: 2700, isCountDown: false, usesSets: false, summary: 'TV tipo Champions · 1T/2T + adición' },
  { id: 'futsal', name: 'Futsal', periodLabel: 'Tiempo', maxPeriods: 2, defaultDurationSeconds: 1200, isCountDown: true, usesSets: false, summary: '2 tiempos · 20:00 regresivo' },
  { id: 'basquet', name: 'Básquet', periodLabel: 'Cuarto', maxPeriods: 4, defaultDurationSeconds: 600, isCountDown: true, usesSets: false, usesShotClock: true, summary: 'TV tipo NBA · +1/+2/+3 · 24s' },
  { id: 'voley', name: 'Vóley', periodLabel: 'Set', maxPeriods: 5, defaultDurationSeconds: 0, isCountDown: false, usesSets: true, summary: 'Sets a 25 (5to a 15, dif. 2)' },
  { id: 'voley_playa', name: 'Vóley playa', periodLabel: 'Set', maxPeriods: 3, defaultDurationSeconds: 0, isCountDown: false, usesSets: true, summary: 'Sets a 21 (3ro a 15, dif. 2)' },
  { id: 'handball', name: 'Handball', periodLabel: 'Tiempo', maxPeriods: 2, defaultDurationSeconds: 1800, isCountDown: false, usesSets: false, summary: '2 tiempos · 30:00 ascendente' },
  { id: 'tenis', name: 'Tenis', periodLabel: 'Set', maxPeriods: 5, defaultDurationSeconds: 0, isCountDown: false, usesSets: true, usesGames: true, summary: 'TV tabla · 0/15/30/40/AD · saque' },
  { id: 'padel', name: 'Pádel', periodLabel: 'Set', maxPeriods: 3, defaultDurationSeconds: 0, isCountDown: false, usesSets: true, usesGames: true, summary: 'TV tabla · 3 sets · 15/30/40' },
  { id: 'hockey', name: 'Hockey', periodLabel: 'Cuarto', maxPeriods: 4, defaultDurationSeconds: 900, isCountDown: true, usesSets: false, summary: '4 cuartos · 15:00 regresivo' },
  { id: 'rugby', name: 'Rugby', periodLabel: 'Tiempo', maxPeriods: 2, defaultDurationSeconds: 2400, isCountDown: false, usesSets: false, summary: 'Try +5 · Conv +2 · Pen +3' },
  { id: 'beisbol', name: 'Béisbol', periodLabel: 'Inning', maxPeriods: 9, defaultDurationSeconds: 0, isCountDown: false, usesSets: false, usesInnings: true, summary: 'TV MLB · diamante y B-S-O' },
  { id: 'softbol', name: 'Softbol', periodLabel: 'Inning', maxPeriods: 7, defaultDurationSeconds: 0, isCountDown: false, usesSets: false, usesInnings: true, summary: 'TV diamante · 7 innings' },
  { id: 'badminton', name: 'Bádminton', periodLabel: 'Set', maxPeriods: 3, defaultDurationSeconds: 0, isCountDown: false, usesSets: true, summary: 'Sets a 21 (tope 30, dif. 2)' },
  { id: 'squash', name: 'Squash', periodLabel: 'Set', maxPeriods: 5, defaultDurationSeconds: 0, isCountDown: false, usesSets: true, summary: 'Sets a 11 (dif. 2)' },
  { id: 'billar', name: 'Billar', periodLabel: 'Frame', maxPeriods: 9, defaultDurationSeconds: 0, isCountDown: false, usesSets: true, summary: 'Conteo por frames/partidas' },
  { id: 'futbol_americano', name: 'Fútbol americano', periodLabel: 'Cuarto', maxPeriods: 4, defaultDurationSeconds: 900, isCountDown: true, usesSets: false, usesDownDistance: true, summary: 'TV NFL · TD/FG/PAT · Down' },
  { id: 'curling', name: 'Curling', periodLabel: 'End', maxPeriods: 8, defaultDurationSeconds: 0, isCountDown: false, usesSets: false, summary: '8 ends · puntaje por piedra' },
  { id: 'cricket', name: 'Cricket', periodLabel: 'Inning', maxPeriods: 2, defaultDurationSeconds: 0, isCountDown: false, usesSets: false, usesWickets: true, summary: 'Carreras +1/+4/+6 · Wickets' },
];

export function getSportById(id: SportId): SportDefinition {
  return SPORTS_LIST.find((s) => s.id === id) ?? SPORTS_LIST[0];
}

export function createInitialScoreState(sportId: SportId): ScoreState {
  const sport = getSportById(sportId);
  return {
    homeScore: 0,
    awayScore: 0,
    homeSets: 0,
    awaySets: 0,
    homeGames: 0,
    awayGames: 0,
    homeFouls: 0,
    awayFouls: 0,
    homeWickets: 0,
    awayWickets: 0,
    period: 1,
    addedTimeMinutes: 0,
    shotClockSeconds: 24,
    isTopInning: true,
    balls: 0,
    strikes: 0,
    outs: 0,
    bases: [false, false, false],
    down: 1,
    distance: 10,
    possession: 'home',
    timerSeconds: sport.isCountDown ? sport.defaultDurationSeconds : 0,
    timerRunning: false,
    activePauseId: null,
    tennisHomePoint: 0,
    tennisAwayPoint: 0,
  };
}

export function getScoreActions(sportId: SportId): ScoreAction[] {
  switch (sportId) {
    case 'basquet':
      return [
        { label: '+1', delta: 1 },
        { label: '+2', delta: 2 },
        { label: '+3', delta: 3 },
        { label: '-1', delta: -1 },
      ];
    case 'rugby':
      return [
        { label: 'Try +5', delta: 5 },
        { label: 'Conv +2', delta: 2 },
        { label: 'Pen +3', delta: 3 },
        { label: '-1', delta: -1 },
      ];
    case 'futbol_americano':
      return [
        { label: 'TD +6', delta: 6 },
        { label: 'FG +3', delta: 3 },
        { label: 'PAT +1', delta: 1 },
        { label: '2P +2', delta: 2 },
        { label: '-1', delta: -1 },
      ];
    case 'cricket':
      return [
        { label: '+1', delta: 1 },
        { label: '+4', delta: 4 },
        { label: '+6', delta: 6 },
        { label: 'Wkt', delta: 1, isWicket: true },
      ];
    default:
      return [
        { label: '+1', delta: 1 },
        { label: '-1', delta: -1 },
      ];
  }
}

export function formatRacketPoint(point: number): string {
  if (point === 0) return '0';
  if (point === 1) return '15';
  if (point === 2) return '30';
  if (point === 3) return '40';
  return 'AD';
}

function winRacketGame(state: ScoreState, isHome: boolean): ScoreState {
  const hg = state.homeGames + (isHome ? 1 : 0);
  const ag = state.awayGames + (isHome ? 0 : 1);
  const base: ScoreState = {
    ...state,
    homeGames: hg,
    awayGames: ag,
    tennisHomePoint: 0,
    tennisAwayPoint: 0,
  };
  if ((hg >= 6 && hg - ag >= 2) || hg === 7) {
    return { ...base, homeSets: base.homeSets + 1, homeGames: 0, awayGames: 0, period: base.period + 1 };
  }
  if ((ag >= 6 && ag - hg >= 2) || ag === 7) {
    return { ...base, awaySets: base.awaySets + 1, homeGames: 0, awayGames: 0, period: base.period + 1 };
  }
  return base;
}

export function applySportScore(
  sportId: SportId,
  state: ScoreState,
  isHome: boolean,
  delta: number,
  isWicket = false
): ScoreState {
  if (isWicket && sportId === 'cricket') {
    return isHome
      ? { ...state, homeWickets: Math.max(0, Math.min(10, state.homeWickets + delta)) }
      : { ...state, awayWickets: Math.max(0, Math.min(10, state.awayWickets + delta)) };
  }

  if (sportId === 'tenis' || sportId === 'padel') {
    if (delta < 0) {
      return isHome
        ? { ...state, tennisHomePoint: Math.max(0, state.tennisHomePoint - 1) }
        : { ...state, tennisAwayPoint: Math.max(0, state.tennisAwayPoint - 1) };
    }
    let h = state.tennisHomePoint;
    let a = state.tennisAwayPoint;
    if (isHome) {
      if (h === 3 && a < 3) return winRacketGame(state, true);
      if (h === 3 && a === 3) h = 4;
      else if (h === 3 && a === 4) a = 3;
      else if (h === 4) return winRacketGame(state, true);
      else h += 1;
    } else {
      if (a === 3 && h < 3) return winRacketGame(state, false);
      if (a === 3 && h === 3) a = 4;
      else if (a === 3 && h === 4) h = 3;
      else if (a === 4) return winRacketGame(state, false);
      else a += 1;
    }
    return { ...state, tennisHomePoint: h, tennisAwayPoint: a };
  }

  const next: ScoreState = isHome
    ? { ...state, homeScore: Math.max(0, state.homeScore + delta) }
    : { ...state, awayScore: Math.max(0, state.awayScore + delta) };

  if (delta > 0) {
    let target = Infinity;
    if (sportId === 'voley') target = state.period === 5 ? 15 : 25;
    else if (sportId === 'voley_playa') target = state.period === 3 ? 15 : 21;
    else if (sportId === 'badminton') target = 21;
    else if (sportId === 'squash') target = 11;

    if (Number.isFinite(target)) {
      const h = next.homeScore;
      const a = next.awayScore;
      const maxHit = sportId === 'badminton' && (h >= 30 || a >= 30);
      if ((maxHit && h > a) || (h >= target && h - a >= 2)) {
        return { ...next, homeSets: next.homeSets + 1, homeScore: 0, awayScore: 0, period: next.period + 1 };
      }
      if ((maxHit && a > h) || (a >= target && a - h >= 2)) {
        return { ...next, awaySets: next.awaySets + 1, homeScore: 0, awayScore: 0, period: next.period + 1 };
      }
    }
  }

  return next;
}

export function formatScoreDisplay(sportId: SportId, state: ScoreState, isHome: boolean): string {
  if (sportId === 'tenis' || sportId === 'padel') {
    return formatRacketPoint(isHome ? state.tennisHomePoint : state.tennisAwayPoint);
  }
  if (sportId === 'cricket') {
    return isHome ? `${state.homeScore}/${state.homeWickets}` : `${state.awayScore}/${state.awayWickets}`;
  }
  return String(isHome ? state.homeScore : state.awayScore);
}

export function formatPeriodLabel(sportId: SportId, state: ScoreState): string {
  const sport = getSportById(sportId);
  if (sport.usesInnings) {
    return `${state.isTopInning ? '▲' : '▼'} ${sport.periodLabel} ${state.period}`;
  }
  return `${sport.periodLabel} ${state.period}`;
}

export function formatTimer(totalSeconds: number): string {
  const safe = Math.max(0, Math.floor(totalSeconds));
  const m = Math.floor(safe / 60);
  const s = safe % 60;
  return `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`;
}
