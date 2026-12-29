import {
  addDoc,
  collection,
  deleteDoc,
  doc,
  getDoc,
  getDocs,
  increment,
  limit,
  onSnapshot,
  orderBy,
  query,
  serverTimestamp,
  setDoc,
  updateDoc,
  where,
  type Unsubscribe,
} from 'firebase/firestore';
import { auth, db, handleFirestoreError, OperationType } from './firebase';
import { MatchConfig, NewsConfig, NewsThemeId, ScoreState } from '../types/megcam';
import { formatPeriodLabel, formatScoreDisplay, getSportById } from '../data/sports';

export const ROOM_CODE_REGEX = /^[0-9]{6}$/;

export type RemoteMode = 'news' | 'sports';
export type RemoteCommandType =
  | 'none'
  | 'news_update'
  | 'sports_score'
  | 'sports_period'
  | 'sports_added_time'
  | 'timer_toggle'
  | 'timer_reset'
  | 'pause'
  | 'mic_toggle'
  | 'banner_update';

export interface CloudRemoteRoom {
  roomId: string;
  ownerId: string;
  ownerName: string;
  mode: RemoteMode;
  isLive: boolean;
  micMuted: boolean;
  activePauseId: number; // 0 = en vivo, 1..4 = pausa activa
  newsTheme: NewsThemeId;
  channelName: string;
  location: string;
  headline: string;
  subheadline: string;
  lowerThirdVisible: boolean;
  speakerName: string;
  speakerRole: string;
  speakerVisible: boolean;
  tickerText: string;
  tickerEnabled: boolean;
  breakingActive: boolean;
  sportId: string;
  sportName: string;
  homeName: string;
  homeShort: string;
  homeColor: string;
  awayName: string;
  awayShort: string;
  awayColor: string;
  homeScore: number;
  awayScore: number;
  homeDisplay: string;
  awayDisplay: string;
  period: number;
  periodLabel: string;
  addedTimeMinutes: number;
  timerSeconds: number;
  timerRunning: boolean;
  lastCommandSeq: number;
  lastCommandType: RemoteCommandType;
  lastCommandTeam: 'none' | 'home' | 'away';
  lastCommandDelta: number;
  lastCommandWicket: boolean;
  lastUpdatedBy: string;
  sportsBannerEnabled: boolean;
  sportsBannerText: string;
}

export interface CloudHeadline {
  id: string;
  title: string;
  subtitle: string;
  createdBy: string;
}

function clampStr(val: string | undefined | null, maxLen: number): string {
  return (val ?? '').slice(0, maxLen);
}

function clampInt(val: number | undefined | null, min: number, max: number): number {
  const n = Math.round(Number.isFinite(val) ? Number(val) : min);
  return Math.max(min, Math.min(max, n));
}

export function generateRoomCode(): string {
  const arr = new Uint32Array(1);
  crypto.getRandomValues(arr);
  return String(100000 + (arr[0] % 900000));
}

export function isValidRoomCode(code: string): boolean {
  return ROOM_CODE_REGEX.test(code.trim());
}

export function isQuotaError(err: unknown): boolean {
  const msg = err instanceof Error ? err.message : String(err);
  return msg.toLowerCase().includes('quota exceeded') || msg.toLowerCase().includes('resource-exhausted');
}

export function formatFriendlyRemoteError(err: unknown): string {
  const msg = err instanceof Error ? err.message : String(err);
  if (isQuotaError(err)) {
    return 'Se alcanzó el límite diario gratuito de Firebase Firestore. Se reinicia mañana.';
  }
  if (msg.includes('Missing or insufficient permissions') || msg.includes('PERMISSION_DENIED')) {
    return 'Permiso denegado. Verificá que iniciaste sesión con Google y que la sala esté activa.';
  }
  if (msg.includes('offline')) {
    return 'Sin conexión a internet. Revisá tus datos móviles o Wi-Fi.';
  }
  return 'No se pudo sincronizar con la nube. Intentá de nuevo.';
}

export function buildNewsFields(news: NewsConfig) {
  return {
    newsTheme: news.theme,
    channelName: clampStr(news.channelName, 40),
    location: clampStr(news.location, 60),
    headline: clampStr(news.headline, 160),
    subheadline: clampStr(news.subheadline, 220),
    lowerThirdVisible: Boolean(news.lowerThirdVisible),
    speakerName: clampStr(news.speakerName, 80),
    speakerRole: clampStr(news.speakerRole, 100),
    speakerVisible: Boolean(news.speakerVisible),
    tickerText: clampStr(news.tickerText, 500),
    tickerEnabled: Boolean(news.tickerEnabled),
    breakingActive: Boolean(news.breakingActive),
  };
}

export function buildSportsFields(match: MatchConfig, score: ScoreState) {
  const sport = getSportById(match.sportId);
  return {
    sportId: clampStr(match.sportId, 32),
    sportName: clampStr(sport.name, 40),
    homeName: clampStr(match.home.name, 60),
    homeShort: clampStr(match.home.shortName, 10),
    homeColor: clampStr(match.home.color, 16),
    awayName: clampStr(match.away.name, 60),
    awayShort: clampStr(match.away.shortName, 10),
    awayColor: clampStr(match.away.color, 16),
    homeScore: clampInt(score.homeScore, 0, 999),
    awayScore: clampInt(score.awayScore, 0, 999),
    homeDisplay: clampStr(formatScoreDisplay(match.sportId, score, true), 20),
    awayDisplay: clampStr(formatScoreDisplay(match.sportId, score, false), 20),
    period: clampInt(score.period, 1, 20),
    periodLabel: clampStr(formatPeriodLabel(match.sportId, score), 30),
    addedTimeMinutes: clampInt(score.addedTimeMinutes, 0, 30),
    timerSeconds: clampInt(score.timerSeconds, 0, 36000),
    timerRunning: Boolean(score.timerRunning),
    sportsBannerEnabled: Boolean(match.bannerTextEnabled),
    sportsBannerText: clampStr(match.bannerText, 220),
  };
}

export async function createCloudRoom(params: {
  mode: RemoteMode;
  newsConfig?: NewsConfig;
  matchConfig?: MatchConfig;
  scoreState?: ScoreState;
  micMuted: boolean;
  activePauseId: number | null;
  preferredCode?: string;
}): Promise<string> {
  const user = auth.currentUser;
  if (!user) throw new Error('Iniciá sesión con Google para activar el control remoto en la nube.');

  const roomId =
    params.preferredCode && isValidRoomCode(params.preferredCode)
      ? params.preferredCode
      : generateRoomCode();
  const path = `remoteRooms/${roomId}`;

  const defaultNews: NewsConfig = params.newsConfig ?? {
    theme: 'noticiero',
    channelName: 'EN VIVO',
    location: '',
    headline: 'Cobertura especial en directo',
    subheadline: '',
    lowerThirdVisible: true,
    tickerEnabled: true,
    tickerText: '',
    speakerVisible: false,
    speakerName: '',
    speakerRole: '',
    breakingActive: false,
    savedHeadlines: [],
    sponsors: [],
    pauseScreens: [],
    muteMicOnAdBreak: true,
    destination: 'solo_grabar',
    rtmpUrl: '',
    customLogoDataUrl: null,
  };

  const defaultMatch: MatchConfig = params.matchConfig ?? {
    sportId: 'futbol',
    home: { name: 'Local', shortName: 'LOC', color: '#58A6D8', crestDataUrl: null },
    away: { name: 'Visitante', shortName: 'VIS', color: '#DB3D36', crestDataUrl: null },
    scoreboardStyle: 'tv_auto',
    destination: 'solo_grabar',
    recordWhileStreaming: false,
    highlightSeconds: 10,
    autoSaveReplayToDevice: true,
    muteMicOnAdBreak: true,
    rtmpUrl: '',
    sponsors: [],
    pauseScreens: [],
    customLogoDataUrl: null,
    bannerTextEnabled: false,
    bannerText: '',
  };

  const defaultScore: ScoreState = params.scoreState ?? {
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
    timerSeconds: 0,
    timerRunning: false,
    activePauseId: null,
    tennisHomePoint: 0,
    tennisAwayPoint: 0,
  };

  const payload = {
    roomId,
    ownerId: user.uid,
    ownerName: clampStr(user.displayName || 'Conductor MegCam', 80),
    mode: params.mode,
    isLive: true,
    micMuted: Boolean(params.micMuted),
    activePauseId: clampInt(params.activePauseId ?? 0, 0, 4),
    ...buildNewsFields(defaultNews),
    ...buildSportsFields(defaultMatch, defaultScore),
    lastCommandSeq: 0,
    lastCommandType: 'none' as RemoteCommandType,
    lastCommandTeam: 'none' as const,
    lastCommandDelta: 0,
    lastCommandWicket: false,
    lastUpdatedBy: user.uid,
    createdAt: serverTimestamp(),
    updatedAt: serverTimestamp(),
  };

  try {
    await setDoc(doc(db, 'remoteRooms', roomId), payload);
    if (params.mode === 'news' && params.newsConfig?.savedHeadlines?.length) {
      const top = params.newsConfig.savedHeadlines.slice(0, 10);
      for (const h of top) {
        const cleanTitle = clampStr(h.headline, 160).trim();
        if (!cleanTitle) continue;
        await addDoc(collection(db, 'remoteRooms', roomId, 'headlines'), {
          title: cleanTitle,
          subtitle: clampStr(h.subheadline, 220),
          createdBy: user.uid,
          createdAt: serverTimestamp(),
          updatedAt: serverTimestamp(),
        });
      }
    }
    return roomId;
  } catch (err) {
    handleFirestoreError(err, OperationType.CREATE, path);
  }
}

export async function syncHostNewsState(
  roomId: string,
  news: NewsConfig,
  micMuted: boolean,
  activePauseId: number | null
) {
  const user = auth.currentUser;
  if (!user) return;
  const path = `remoteRooms/${roomId}`;
  try {
    await updateDoc(doc(db, 'remoteRooms', roomId), {
      mode: 'news',
      isLive: true,
      micMuted: Boolean(micMuted),
      activePauseId: clampInt(activePauseId ?? 0, 0, 4),
      ...buildNewsFields(news),
      lastUpdatedBy: user.uid,
      updatedAt: serverTimestamp(),
    });
  } catch (err) {
    handleFirestoreError(err, OperationType.UPDATE, path);
  }
}

export async function syncHostSportsState(
  roomId: string,
  match: MatchConfig,
  score: ScoreState,
  micMuted: boolean
) {
  const user = auth.currentUser;
  if (!user) return;
  const path = `remoteRooms/${roomId}`;
  try {
    await updateDoc(doc(db, 'remoteRooms', roomId), {
      mode: 'sports',
      isLive: true,
      micMuted: Boolean(micMuted),
      activePauseId: clampInt(score.activePauseId ?? 0, 0, 4),
      ...buildSportsFields(match, score),
      lastUpdatedBy: user.uid,
      updatedAt: serverTimestamp(),
    });
  } catch (err) {
    handleFirestoreError(err, OperationType.UPDATE, path);
  }
}

export async function closeCloudRoom(roomId: string) {
  const user = auth.currentUser;
  if (!user) return;
  const path = `remoteRooms/${roomId}`;
  try {
    await updateDoc(doc(db, 'remoteRooms', roomId), {
      isLive: false,
      lastUpdatedBy: user.uid,
      updatedAt: serverTimestamp(),
    });
  } catch (err) {
    handleFirestoreError(err, OperationType.UPDATE, path);
  }
}

export async function getCloudRoom(roomId: string): Promise<CloudRemoteRoom | null> {
  const clean = roomId.trim();
  if (!isValidRoomCode(clean)) return null;
  const path = `remoteRooms/${clean}`;
  try {
    const snap = await getDoc(doc(db, 'remoteRooms', clean));
    if (!snap.exists()) return null;
    return snap.data() as CloudRemoteRoom;
  } catch (err) {
    handleFirestoreError(err, OperationType.GET, path);
  }
}

export async function listMyOwnedRooms(ownerUid: string): Promise<CloudRemoteRoom[]> {
  const path = 'remoteRooms';
  try {
    const q = query(collection(db, path), where('ownerId', '==', ownerUid), limit(5));
    const snap = await getDocs(q);
    return snap.docs.map((d) => d.data() as CloudRemoteRoom);
  } catch (err) {
    handleFirestoreError(err, OperationType.LIST, path);
  }
}

export function subscribeCloudRoom(
  roomId: string,
  onData: (room: CloudRemoteRoom) => void,
  onError?: (err: Error) => void
): Unsubscribe {
  const path = `remoteRooms/${roomId}`;
  return onSnapshot(
    doc(db, 'remoteRooms', roomId),
    (snap) => {
      if (snap.exists()) {
        onData(snap.data() as CloudRemoteRoom);
      }
    },
    (err) => {
      console.error('onSnapshot remoteRooms error', err);
      if (onError) onError(err);
      else handleFirestoreError(err, OperationType.GET, path);
    }
  );
}

export function subscribeRoomHeadlines(
  roomId: string,
  onData: (items: CloudHeadline[]) => void,
  onError?: (err: Error) => void
): Unsubscribe {
  const path = `remoteRooms/${roomId}/headlines`;
  const q = query(collection(db, 'remoteRooms', roomId, 'headlines'), orderBy('createdAt', 'desc'), limit(30));
  return onSnapshot(
    q,
    (snap) => {
      onData(
        snap.docs.map((d) => {
          const data = d.data() as { title?: string; subtitle?: string; createdBy?: string };
          return {
            id: d.id,
            title: data.title ?? '',
            subtitle: data.subtitle ?? '',
            createdBy: data.createdBy ?? '',
          };
        })
      );
    },
    (err) => {
      console.error('onSnapshot headlines error', err);
      if (onError) onError(err);
      else handleFirestoreError(err, OperationType.LIST, path);
    }
  );
}

export async function addRoomHeadline(roomId: string, title: string, subtitle: string) {
  const user = auth.currentUser;
  if (!user) throw new Error('Sesión requerida.');
  const cleanTitle = clampStr(title.trim(), 160);
  if (!cleanTitle) return;
  const path = `remoteRooms/${roomId}/headlines`;
  try {
    await addDoc(collection(db, 'remoteRooms', roomId, 'headlines'), {
      title: cleanTitle,
      subtitle: clampStr(subtitle.trim(), 220),
      createdBy: user.uid,
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
    });
  } catch (err) {
    handleFirestoreError(err, OperationType.CREATE, path);
  }
}

export async function deleteRoomHeadline(roomId: string, headlineId: string) {
  const path = `remoteRooms/${roomId}/headlines/${headlineId}`;
  try {
    await deleteDoc(doc(db, 'remoteRooms', roomId, 'headlines', headlineId));
  } catch (err) {
    handleFirestoreError(err, OperationType.DELETE, path);
  }
}

export async function sendAssistantNewsUpdate(
  roomId: string,
  fields: Partial<{
    newsTheme: NewsThemeId;
    channelName: string;
    location: string;
    headline: string;
    subheadline: string;
    lowerThirdVisible: boolean;
    speakerName: string;
    speakerRole: string;
    speakerVisible: boolean;
    tickerText: string;
    tickerEnabled: boolean;
    breakingActive: boolean;
  }>
) {
  const user = auth.currentUser;
  if (!user) throw new Error('Iniciá sesión con Google para enviar cambios.');
  const path = `remoteRooms/${roomId}`;
  const clean: Record<string, unknown> = {
    lastCommandSeq: increment(1),
    lastCommandType: 'news_update',
    lastCommandTeam: 'none',
    lastCommandDelta: 0,
    lastCommandWicket: false,
    lastUpdatedBy: user.uid,
    updatedAt: serverTimestamp(),
  };
  if (fields.newsTheme !== undefined) clean.newsTheme = fields.newsTheme;
  if (fields.channelName !== undefined) clean.channelName = clampStr(fields.channelName, 40);
  if (fields.location !== undefined) clean.location = clampStr(fields.location, 60);
  if (fields.headline !== undefined) clean.headline = clampStr(fields.headline, 160);
  if (fields.subheadline !== undefined) clean.subheadline = clampStr(fields.subheadline, 220);
  if (fields.lowerThirdVisible !== undefined) clean.lowerThirdVisible = Boolean(fields.lowerThirdVisible);
  if (fields.speakerName !== undefined) clean.speakerName = clampStr(fields.speakerName, 80);
  if (fields.speakerRole !== undefined) clean.speakerRole = clampStr(fields.speakerRole, 100);
  if (fields.speakerVisible !== undefined) clean.speakerVisible = Boolean(fields.speakerVisible);
  if (fields.tickerText !== undefined) clean.tickerText = clampStr(fields.tickerText, 500);
  if (fields.tickerEnabled !== undefined) clean.tickerEnabled = Boolean(fields.tickerEnabled);
  if (fields.breakingActive !== undefined) clean.breakingActive = Boolean(fields.breakingActive);

  try {
    await updateDoc(doc(db, 'remoteRooms', roomId), clean);
  } catch (err) {
    handleFirestoreError(err, OperationType.UPDATE, path);
  }
}

export async function sendAssistantPauseOrMic(
  roomId: string,
  commandType: 'pause' | 'mic_toggle' | 'banner_update',
  payload: {
    activePauseId?: number;
    micMuted?: boolean;
    sportsBannerEnabled?: boolean;
    sportsBannerText?: string;
  }
) {
  const user = auth.currentUser;
  if (!user) throw new Error('Iniciá sesión con Google para enviar cambios.');
  const path = `remoteRooms/${roomId}`;
  const clean: Record<string, unknown> = {
    lastCommandSeq: increment(1),
    lastCommandType: commandType,
    lastCommandTeam: 'none',
    lastCommandDelta: 0,
    lastCommandWicket: false,
    lastUpdatedBy: user.uid,
    updatedAt: serverTimestamp(),
  };
  if (payload.activePauseId !== undefined) clean.activePauseId = clampInt(payload.activePauseId, 0, 4);
  if (payload.micMuted !== undefined) clean.micMuted = Boolean(payload.micMuted);
  if (payload.sportsBannerEnabled !== undefined) clean.sportsBannerEnabled = Boolean(payload.sportsBannerEnabled);
  if (payload.sportsBannerText !== undefined) clean.sportsBannerText = clampStr(payload.sportsBannerText, 220);

  try {
    await updateDoc(doc(db, 'remoteRooms', roomId), clean);
  } catch (err) {
    handleFirestoreError(err, OperationType.UPDATE, path);
  }
}

export async function sendAssistantSportsCommand(
  roomId: string,
  commandType: 'sports_score' | 'sports_period' | 'sports_added_time' | 'timer_toggle' | 'timer_reset',
  options?: { team?: 'home' | 'away'; delta?: number; wicket?: boolean }
) {
  const user = auth.currentUser;
  if (!user) throw new Error('Iniciá sesión con Google para enviar comandos.');
  const path = `remoteRooms/${roomId}`;
  try {
    await updateDoc(doc(db, 'remoteRooms', roomId), {
      lastCommandSeq: increment(1),
      lastCommandType: commandType,
      lastCommandTeam: options?.team ?? 'none',
      lastCommandDelta: clampInt(options?.delta ?? 0, -50, 50),
      lastCommandWicket: Boolean(options?.wicket),
      lastUpdatedBy: user.uid,
      updatedAt: serverTimestamp(),
    });
  } catch (err) {
    handleFirestoreError(err, OperationType.UPDATE, path);
  }
}
