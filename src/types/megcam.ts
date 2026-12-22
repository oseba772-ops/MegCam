export type SportId =
  | 'futbol'
  | 'futsal'
  | 'basquet'
  | 'voley'
  | 'voley_playa'
  | 'handball'
  | 'tenis'
  | 'padel'
  | 'hockey'
  | 'rugby'
  | 'beisbol'
  | 'softbol'
  | 'badminton'
  | 'squash'
  | 'billar'
  | 'futbol_americano'
  | 'curling'
  | 'cricket';

export type ScoreboardStyleId = 'tv_auto' | 'clasico' | 'minimal' | 'transmision' | 'estadio';

export type StreamDestinationId = 'youtube' | 'facebook' | 'twitch' | 'rtmp_propio' | 'solo_grabar';

export type OverlayMediaKind = 'image' | 'video';

export interface SportDefinition {
  id: SportId;
  name: string;
  periodLabel: string;
  maxPeriods: number;
  defaultDurationSeconds: number;
  isCountDown: boolean;
  usesSets: boolean;
  usesGames?: boolean;
  usesInnings?: boolean;
  usesWickets?: boolean;
  usesShotClock?: boolean;
  usesDownDistance?: boolean;
  summary: string;
}

export interface ScoreAction {
  label: string;
  delta: number;
  isWicket?: boolean;
}

export interface TeamConfig {
  name: string;
  shortName: string;
  color: string;
  crestDataUrl: string | null;
  crestMediaType?: OverlayMediaKind;
}

export interface PauseScreenConfig {
  id: number;
  title: string;
  subtitle: string;
  imageDataUrl: string | null;
  mediaType?: OverlayMediaKind;
  isAdBreak?: boolean;
}

export interface SponsorLogo {
  id: string;
  name: string;
  dataUrl: string;
  mediaType?: OverlayMediaKind;
}

export interface MatchConfig {
  sportId: SportId;
  home: TeamConfig;
  away: TeamConfig;
  scoreboardStyle: ScoreboardStyleId;
  destination: StreamDestinationId;
  recordWhileStreaming: boolean;
  highlightSeconds: 5 | 10 | 15 | 20;
  autoSaveReplayToDevice: boolean;
  muteMicOnAdBreak: boolean;
  rtmpUrl: string;
  sponsors: SponsorLogo[];
  pauseScreens: PauseScreenConfig[];
  customLogoDataUrl: string | null;
  bannerTextEnabled?: boolean;
  bannerText?: string;
}

export interface ScoreState {
  homeScore: number;
  awayScore: number;
  homeSets: number;
  awaySets: number;
  homeGames: number;
  awayGames: number;
  homeFouls: number;
  awayFouls: number;
  homeWickets: number;
  awayWickets: number;
  period: number;
  addedTimeMinutes: number;
  shotClockSeconds: number;
  isTopInning: boolean;
  balls: number;
  strikes: number;
  outs: number;
  bases: [boolean, boolean, boolean]; // 1B, 2B, 3B
  down: number;
  distance: number;
  possession: 'home' | 'away';
  timerSeconds: number;
  timerRunning: boolean;
  activePauseId: number | null;
  tennisHomePoint: number; // 0=0, 1=15, 2=30, 3=40, 4=AD
  tennisAwayPoint: number;
}

export interface RecordedItem {
  id: string;
  title: string;
  sportName: string;
  isHighlight: boolean;
  durationSeconds: number;
  sizeBytes: number;
  createdAt: number;
  mimeType: string;
}

export const DEFAULT_DESTINATIONS: { id: StreamDestinationId; name: string; defaultUrl: string; hint: string }[] = [
  { id: 'youtube', name: 'YouTube', defaultUrl: 'rtmp://a.rtmp.youtube.com/live2', hint: 'Copiá la clave desde YouTube Studio' },
  { id: 'facebook', name: 'Facebook', defaultUrl: 'rtmps://live-api-s.facebook.com:443/rtmp/', hint: 'Usá Facebook Live Producer' },
  { id: 'twitch', name: 'Twitch', defaultUrl: 'rtmp://live.twitch.tv/app/', hint: 'Clave primaria del panel de creador' },
  { id: 'rtmp_propio', name: 'RTMP propio', defaultUrl: '', hint: 'Servidor RTMP o RTMPS personalizado' },
  { id: 'solo_grabar', name: 'Solo grabar', defaultUrl: '', hint: 'Guarda video y repeticiones localmente' },
];

export const SCOREBOARD_STYLES: { id: ScoreboardStyleId; name: string; desc: string }[] = [
  { id: 'tv_auto', name: 'TV por deporte', desc: 'Adaptado como en TV (Fútbol, NBA, Tenis, MLB, NFL)' },
  { id: 'clasico', name: 'Clásico superior', desc: 'Barra superior con escudos, siglas y reloj' },
  { id: 'minimal', name: 'Compacto lateral', desc: 'Bloque discreto en la esquina superior izquierda' },
  { id: 'transmision', name: 'Franja inferior', desc: 'Banda ancha estilo transmisión de TV' },
  { id: 'estadio', name: 'Alto contraste', desc: 'Números grandes pensados para exteriores' },
];

export const TEAM_COLOR_PRESETS = [
  '#58A6D8',
  '#DB3D36',
  '#FFD738',
  '#6AAC6F',
  '#FFFFFF',
  '#E67E22',
  '#8E44AD',
  '#1ABC9C',
];

export const MEGCAM_DEFAULT_LOGO = '/src/assets/images/megcam_sport_logo_1797970521718.jpg';
export const MEGCAM_ARENA_BACKDROP = '/src/assets/images/megcam_arena_backdrop_1797969454348.jpg';

export const DEFAULT_MATCH_CONFIG: MatchConfig = {
  sportId: 'futbol',
  home: {
    name: 'Local',
    shortName: 'LOC',
    color: '#58A6D8',
    crestDataUrl: null,
    crestMediaType: 'image',
  },
  away: {
    name: 'Visitante',
    shortName: 'VIS',
    color: '#DB3D36',
    crestDataUrl: null,
    crestMediaType: 'image',
  },
  scoreboardStyle: 'tv_auto',
  destination: 'solo_grabar',
  recordWhileStreaming: true,
  highlightSeconds: 10,
  autoSaveReplayToDevice: true,
  muteMicOnAdBreak: true,
  rtmpUrl: '',
  sponsors: [],
  pauseScreens: [
    { id: 1, title: 'TANDA PUBLICITARIA', subtitle: 'Volvemos en instantes', imageDataUrl: null, mediaType: 'image', isAdBreak: true },
    { id: 2, title: 'ENTRETIEMPO', subtitle: 'Pausa del partido', imageDataUrl: null, mediaType: 'image', isAdBreak: true },
    { id: 3, title: 'INICIO PRÓXIMO', subtitle: 'Preparando la transmisión', imageDataUrl: null, mediaType: 'image', isAdBreak: false },
    { id: 4, title: 'FINAL DEL PARTIDO', subtitle: 'Gracias por acompañarnos', imageDataUrl: null, mediaType: 'image', isAdBreak: false },
  ],
  customLogoDataUrl: null,
  bannerTextEnabled: false,
  bannerText: '',
};
