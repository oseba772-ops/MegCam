import { useCallback, useEffect, useRef, useState } from 'react';
import {
  Battery,
  Camera,
  ChevronLeft,
  FlipHorizontal,
  ImagePlus,
  Maximize2,
  Mic,
  MicOff,
  Minimize2,
  MoreHorizontal,
  Pause,
  Pencil,
  Play,
  Repeat,
  RotateCcw,
  RotateCw,
  Share2,
  SlidersHorizontal,
  Square,
  SwitchCamera,
  Trash2,
  Type,
  Upload,
  Wifi,
  WifiOff,
  X,
  ZoomIn,
} from 'lucide-react';
import {
  MatchConfig,
  MEGCAM_ARENA_BACKDROP,
  RecordedItem,
  SCOREBOARD_STYLES,
  ScoreState,
} from '../types/megcam';
import {
  applySportScore,
  createInitialScoreState,
  formatPeriodLabel,
  formatScoreDisplay,
  formatTimer,
  getScoreActions,
  getSportById,
} from '../data/sports';
import {
  detectMediaKind,
  drawBroadcastFrame,
  GoalFlashState,
  readFileAsDataUrl,
  ReplayOverlayState,
} from '../lib/overlayCanvas';
import { saveRecordedMedia } from '../lib/secureStorage';
import { CloudRemoteModal } from './CloudRemoteModal';
import { useFirebaseAuth } from './FirebaseAuthContext';
import {
  closeCloudRoom,
  createCloudRoom,
  formatFriendlyRemoteError,
  subscribeCloudRoom,
  syncHostSportsState,
} from '../lib/cloudRemote';

interface BroadcastScreenProps {
  config: MatchConfig;
  onConfigChange: (next: MatchConfig) => void;
  onMediaSaved: (item: RecordedItem) => void;
  onExit: () => void;
}

const MEDIA_ACCEPT = 'image/png,image/jpeg,image/webp,video/mp4,video/webm,image/*,video/*';

interface RollingSlot {
  recorder: MediaRecorder;
  chunks: Blob[];
  startedAt: number;
}

function formatHms(totalSeconds: number): string {
  const s = Math.max(0, Math.floor(totalSeconds));
  const hrs = Math.floor(s / 3600);
  const mins = Math.floor((s % 3600) / 60);
  const secs = s % 60;
  return `${String(hrs).padStart(2, '0')}:${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`;
}

export function BroadcastScreen({ config, onConfigChange, onMediaSaved, onExit }: BroadcastScreenProps) {
  const sport = getSportById(config.sportId);
  const [score, setScore] = useState<ScoreState>(() => createInitialScoreState(config.sportId));
  const [isFullscreen, setIsFullscreen] = useState(false);
  const [showMenuDrawer, setShowMenuDrawer] = useState(false);
  const [showTimerModal, setShowTimerModal] = useState(false);
  const [showTeamEdit, setShowTeamEdit] = useState<'home' | 'away' | null>(null);
  const [teamNameDraft, setTeamNameDraft] = useState('');
  const [teamShortDraft, setTeamShortDraft] = useState('');
  const [timerDraftMin, setTimerDraftMin] = useState('00');
  const [timerDraftSec, setTimerDraftSec] = useState('00');
  const { user, authReady } = useFirebaseAuth();
  const [showRemoteModal, setShowRemoteModal] = useState(false);
  const [remoteEnabled, setRemoteEnabled] = useState(false);
  const [remoteCode, setRemoteCode] = useState<string | null>(null);
  const [cloudBusy, setCloudBusy] = useState(false);
  const [cloudError, setCloudError] = useState<string | null>(null);
  const [micMuted, setMicMuted] = useState(false);
  const [micAutoMutedByAd, setMicAutoMutedByAd] = useState(false);
  const [zoom, setZoom] = useState(1);
  const [cameraRotation, setCameraRotation] = useState<number>(0);
  const [mirrorCamera, setMirrorCamera] = useState(false);
  const [adLoopActive, setAdLoopActive] = useState(false);
  const [facingMode, setFacingMode] = useState<'environment' | 'user'>('environment');
  const [cameraActive, setCameraActive] = useState(false);
  const [cameraError, setCameraError] = useState<string | null>(null);
  const [isRecording, setIsRecording] = useState(false);
  const [recordElapsedSec, setRecordElapsedSec] = useState(0);
  const [bufferReadySec, setBufferReadySec] = useState(0);
  const [sponsorIndex, setSponsorIndex] = useState(0);
  const [batteryLevel, setBatteryLevel] = useState<number | null>(null);
  const [isOnline, setIsOnline] = useState(() => navigator.onLine);
  const [toast, setToast] = useState<string | null>(null);
  const [replayDuration, setReplayDuration] = useState<5 | 10 | 15>(
    config.highlightSeconds === 20 ? 15 : config.highlightSeconds
  );
  const [isReplaying, setIsReplaying] = useState(false);

  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const videoElRef = useRef<HTMLVideoElement | null>(null);
  const replayVideoElRef = useRef<HTMLVideoElement | null>(null);
  const backdropRef = useRef<HTMLImageElement | null>(null);
  const mediaStreamRef = useRef<MediaStream | null>(null);
  const mainRecorderRef = useRef<MediaRecorder | null>(null);
  const mainChunksRef = useRef<Blob[]>([]);
  const mainRecordStartRef = useRef<number>(0);

  // Buffer continuo de dos ranuras superpuestas para repeticiones 100% reproducibles
  const rollingSlotsRef = useRef<RollingSlot[]>([]);
  const lastCompletedClipRef = useRef<{ blob: Blob; durationSec: number } | null>(null);
  const mimeRef = useRef<string>('video/webm');
  const lastRemoteSeqRef = useRef<number>(-1);
  const isRemoteUpdateRef = useRef(false);
  const hostSyncTimerRef = useRef<number | null>(null);
  const prevMicBeforeAdRef = useRef<boolean | null>(null);
  const replayStateRef = useRef<ReplayOverlayState>({ phase: 'idle', progress: 0, seconds: 10, videoEl: null });
  const replayUrlRef = useRef<string | null>(null);
  const goalFlashRef = useRef<GoalFlashState>({ active: false, teamName: '', color: '#FFD738', label: '¡GOL!', progress: 0 });
  const goalFlashStartRef = useRef<number>(0);

  const scoreRef = useRef(score);
  const configRef = useRef(config);
  const zoomRef = useRef(zoom);
  const cameraRotationRef = useRef(cameraRotation);
  const mirrorCameraRef = useRef(mirrorCamera);
  const sponsorIdxRef = useRef(sponsorIndex);

  useEffect(() => { scoreRef.current = score; }, [score]);
  useEffect(() => { configRef.current = config; }, [config]);
  useEffect(() => { zoomRef.current = zoom; }, [zoom]);
  useEffect(() => { cameraRotationRef.current = cameraRotation; }, [cameraRotation]);
  useEffect(() => { mirrorCameraRef.current = mirrorCamera; }, [mirrorCamera]);
  useEffect(() => { sponsorIdxRef.current = sponsorIndex; }, [sponsorIndex]);

  // Rotación automática de tanda publicitaria (reproduce todas las publicidades cargadas hasta que el usuario detenga)
  useEffect(() => {
    if (!adLoopActive || score.activePauseId === null) return;
    const loadedAds = config.pauseScreens.filter((p) => Boolean(p.imageDataUrl));
    if (loadedAds.length <= 1) return;
    const id = window.setInterval(() => {
      setScore((prev) => {
        if (prev.activePauseId === null) return prev;
        const idx = loadedAds.findIndex((p) => p.id === prev.activePauseId);
        const nextAd = loadedAds[(idx + 1) % loadedAds.length];
        return { ...prev, activePauseId: nextAd.id };
      });
    }, 10000);
    return () => window.clearInterval(id);
  }, [adLoopActive, score.activePauseId, config.pauseScreens]);

  const showNotice = useCallback((msg: string) => {
    setToast(msg);
    setTimeout(() => {
      setToast((prev) => (prev === msg ? null : prev));
    }, 3200);
  }, []);

  // Imagen de respaldo
  useEffect(() => {
    const img = new Image();
    img.src = MEGCAM_ARENA_BACKDROP;
    img.onload = () => { backdropRef.current = img; };
  }, []);

  // Batería y red reales
  useEffect(() => {
    const onOnline = () => { setIsOnline(true); showNotice('Conexión recuperada.'); };
    const onOffline = () => { setIsOnline(false); showNotice('Sin internet: la grabación local continúa.'); };
    window.addEventListener('online', onOnline);
    window.addEventListener('offline', onOffline);

    const nav = navigator as Navigator & { getBattery?: () => Promise<{ level: number; addEventListener: (e: string, cb: () => void) => void }> };
    if (typeof nav.getBattery === 'function') {
      nav.getBattery().then((bat) => {
        const update = () => setBatteryLevel(Math.round(bat.level * 100));
        update();
        bat.addEventListener('levelchange', update);
      }).catch(() => {});
    }

    return () => {
      window.removeEventListener('online', onOnline);
      window.removeEventListener('offline', onOffline);
    };
  }, [showNotice]);

  // Rotación de patrocinadores
  useEffect(() => {
    if (config.sponsors.length <= 1) return;
    const id = window.setInterval(() => {
      setSponsorIndex((prev) => (prev + 1) % config.sponsors.length);
    }, 8000);
    return () => window.clearInterval(id);
  }, [config.sponsors.length]);

  // Cronómetro del partido (+ reloj 24s básquet)
  useEffect(() => {
    if (!score.timerRunning) return;
    const id = window.setInterval(() => {
      setScore((prev) => {
        if (!prev.timerRunning) return prev;
        const nextTimer = sport.isCountDown ? Math.max(0, prev.timerSeconds - 1) : prev.timerSeconds + 1;
        const nextShot = sport.usesShotClock ? Math.max(0, prev.shotClockSeconds - 1) : prev.shotClockSeconds;
        return {
          ...prev,
          timerSeconds: nextTimer,
          shotClockSeconds: nextShot,
          timerRunning: sport.isCountDown && nextTimer === 0 ? false : true,
        };
      });
    }, 1000);
    return () => window.clearInterval(id);
  }, [score.timerRunning, sport.isCountDown, sport.usesShotClock]);

  // Contador de grabación
  useEffect(() => {
    if (!isRecording) {
      setRecordElapsedSec(0);
      return;
    }
    const id = window.setInterval(() => {
      setRecordElapsedSec(Math.floor((Date.now() - mainRecordStartRef.current) / 1000));
    }, 500);
    return () => window.clearInterval(id);
  }, [isRecording]);

  // Activar cámara real
  const startCamera = useCallback(async (mode: 'environment' | 'user' = facingMode) => {
    setCameraError(null);
    mediaStreamRef.current?.getTracks().forEach((t) => t.stop());
    try {
      const stream = await navigator.mediaDevices.getUserMedia({
        video: {
          facingMode: { ideal: mode },
          width: { ideal: 1920, min: 1280 },
          height: { ideal: 1080, min: 720 },
          frameRate: { ideal: 30, max: 60 },
        },
        audio: {
          echoCancellation: true,
          noiseSuppression: true,
          sampleRate: 48000,
          channelCount: 2,
        },
      });
      mediaStreamRef.current = stream;
      const vid = videoElRef.current;
      if (vid) {
        vid.srcObject = stream;
        vid.muted = true;
        vid.playsInline = true;
        await vid.play();
      }
      setCameraActive(true);
    } catch {
      try {
        const videoOnly = await navigator.mediaDevices.getUserMedia({ video: { facingMode: { ideal: mode } }, audio: false });
        mediaStreamRef.current = videoOnly;
        const vid = videoElRef.current;
        if (vid) {
          vid.srcObject = videoOnly;
          await vid.play();
        }
        setCameraActive(true);
        setCameraError('Cámara activa sin micrófono.');
      } catch {
        setCameraActive(false);
        setCameraError('Sin cámara: usando fondo de estadio para probar marcador, pausas y repeticiones.');
      }
    }
  }, [facingMode]);

  useEffect(() => {
    startCamera(facingMode);
    return () => {
      mediaStreamRef.current?.getTracks().forEach((t) => t.stop());
      if (mainRecorderRef.current && mainRecorderRef.current.state !== 'inactive') {
        mainRecorderRef.current.stop();
      }
      rollingSlotsRef.current.forEach((slot) => {
        if (slot.recorder.state !== 'inactive') {
          try { slot.recorder.stop(); } catch { /* noop */ }
        }
      });
      if (replayUrlRef.current) URL.revokeObjectURL(replayUrlRef.current);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  // Aplicar silencio real al micrófono
  useEffect(() => {
    mediaStreamRef.current?.getAudioTracks().forEach((track) => {
      track.enabled = !micMuted;
    });
  }, [micMuted]);

  // Bucle de renderizado del canvas a 30fps (siempre activo al entrar o salir de pantalla completa)
  useEffect(() => {
    let rafId = 0;
    const draw = () => {
      const canvas = canvasRef.current;
      const ctx = canvas?.getContext('2d');
      if (canvas && ctx) {
        const now = performance.now();
        if (goalFlashRef.current.active) {
          const elapsed = (now - goalFlashStartRef.current) / 2600;
          if (elapsed >= 1) goalFlashRef.current.active = false;
          else goalFlashRef.current.progress = elapsed;
        }

        const vid = videoElRef.current;
        const src = cameraActive && vid && vid.readyState >= 2 && vid.videoWidth > 0 ? vid : backdropRef.current;
        drawBroadcastFrame(
          ctx,
          canvas.width,
          canvas.height,
          configRef.current,
          scoreRef.current,
          src,
          zoomRef.current,
          sponsorIdxRef.current,
          replayStateRef.current,
          goalFlashRef.current,
          cameraRotationRef.current,
          mirrorCameraRef.current
        );
      }
      rafId = requestAnimationFrame(draw);
    };
    draw();
    return () => cancelAnimationFrame(rafId);
  }, [cameraActive, isFullscreen]);

  // Buffer circular automático de repeticiones (siempre grabando los últimos ~20s con cabecera WebM válida)
  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas || typeof MediaRecorder === 'undefined') return;

    const preferredTypes = ['video/webm;codecs=vp9,opus', 'video/webm;codecs=vp8,opus', 'video/webm', 'video/mp4'];
    const chosenMime = preferredTypes.find((m) => MediaRecorder.isTypeSupported(m)) ?? 'video/webm';
    mimeRef.current = chosenMime;

    let cancelled = false;
    const spawnSlot = () => {
      if (cancelled) return;
      try {
        const canvasStream = canvas.captureStream(30);
        const audioTracks = mediaStreamRef.current?.getAudioTracks() ?? [];
        const combined = new MediaStream([...canvasStream.getVideoTracks(), ...audioTracks]);
        const recorder = new MediaRecorder(combined, {
          mimeType: chosenMime,
          videoBitsPerSecond: 4_500_000,
          audioBitsPerSecond: 192_000,
        });
        const slot: RollingSlot = { recorder, chunks: [], startedAt: Date.now() };
        recorder.ondataavailable = (ev) => {
          if (ev.data.size > 0) slot.chunks.push(ev.data);
        };
        recorder.onstop = () => {
          if (slot.chunks.length > 0) {
            const blob = new Blob(slot.chunks, { type: chosenMime });
            const dur = Math.max(1, (Date.now() - slot.startedAt) / 1000);
            lastCompletedClipRef.current = { blob, durationSec: dur };
          }
          rollingSlotsRef.current = rollingSlotsRef.current.filter((s) => s !== slot);
        };
        recorder.start(500);
        rollingSlotsRef.current.push(slot);

        // Mantener hasta 2 ranuras superpuestas; la más vieja se cierra a los 22s
        window.setTimeout(() => {
          if (slot.recorder.state !== 'inactive') {
            try { slot.recorder.stop(); } catch { /* noop */ }
          }
        }, 22000);
      } catch {
        // Algunos navegadores bloquean captureStream antes de interacción
      }
    };

    // Iniciar primer slot inmediatamente y rotar uno nuevo cada 10s
    spawnSlot();
    const rotId = window.setInterval(spawnSlot, 10000);
    const uiId = window.setInterval(() => {
      const oldest = rollingSlotsRef.current[0];
      const activeDur = oldest ? Math.floor((Date.now() - oldest.startedAt) / 1000) : 0;
      const doneDur = lastCompletedClipRef.current ? Math.floor(lastCompletedClipRef.current.durationSec) : 0;
      setBufferReadySec(Math.min(20, Math.max(activeDur, doneDur)));
    }, 1000);

    return () => {
      cancelled = true;
      window.clearInterval(rotId);
      window.clearInterval(uiId);
      rollingSlotsRef.current.forEach((s) => {
        if (s.recorder.state !== 'inactive') {
          try { s.recorder.stop(); } catch { /* noop */ }
        }
      });
      rollingSlotsRef.current = [];
    };
  }, [cameraActive]);

  // Activar/desactivar pantalla de pausa o tanda publicitaria con silencio automático del micrófono
  const selectPauseScreen = useCallback(
    (pauseId: number | null) => {
      setScore((prev) => ({ ...prev, activePauseId: pauseId }));
      if (!config.muteMicOnAdBreak) return;

      if (pauseId !== null) {
        const ps = config.pauseScreens.find((p) => p.id === pauseId);
        if (ps?.isAdBreak ?? true) {
          if (prevMicBeforeAdRef.current === null) {
            prevMicBeforeAdRef.current = micMuted;
          }
          setMicMuted(true);
          setMicAutoMutedByAd(true);
          showNotice('Tanda activa · Micrófono silenciado automáticamente.');
        } else {
          showNotice(`Mostrando: ${ps?.title || `Pausa ${pauseId}`}`);
        }
      } else {
        if (prevMicBeforeAdRef.current !== null) {
          setMicMuted(prevMicBeforeAdRef.current);
          prevMicBeforeAdRef.current = null;
        }
        setMicAutoMutedByAd(false);
        showNotice('En vivo · Marcador TV y micrófono restaurados.');
      }
    },
    [config.muteMicOnAdBreak, config.pauseScreens, micMuted, showNotice]
  );

  const handleScoreAction = useCallback((isHome: boolean, delta: number, isWicket = false) => {
    setScore((prev) => applySportScore(configRef.current.sportId, prev, isHome, delta, isWicket));
    if (delta > 0 && !isWicket) {
      const team = isHome ? configRef.current.home : configRef.current.away;
      const label =
        configRef.current.sportId === 'futbol' ||
        configRef.current.sportId === 'futsal' ||
        configRef.current.sportId === 'handball' ||
        configRef.current.sportId === 'hockey'
          ? '¡GOL!'
          : configRef.current.sportId === 'rugby' && delta === 5
          ? '¡TRY!'
          : configRef.current.sportId === 'futbol_americano' && delta === 6
          ? '¡TOUCHDOWN!'
          : `+${delta}`;
      goalFlashRef.current = { active: true, teamName: team.name, color: team.color, label, progress: 0 };
      goalFlashStartRef.current = performance.now();
    }
  }, []);

  // Subidas rápidas desde el menú de tres puntos (PNG, JPG, WebP o Video MP4/WebM)
  async function handleQuickPauseUpload(pauseId: number, file: File | undefined) {
    if (!file) return;
    const dataUrl = await readFileAsDataUrl(file);
    const mediaType = detectMediaKind(file);
    onConfigChange({
      ...config,
      pauseScreens: config.pauseScreens.map((p) =>
        p.id === pauseId ? { ...p, imageDataUrl: dataUrl, mediaType } : p
      ),
    });
    showNotice(`${mediaType === 'video' ? 'Video' : 'Imagen'} cargada en Pausa ${pauseId}.`);
  }

  async function handleQuickSponsorUpload(files: FileList | null) {
    if (!files || files.length === 0) return;
    const remaining = 6 - config.sponsors.length;
    if (remaining <= 0) {
      showNotice('Ya tenés 6 patrocinadores cargados.');
      return;
    }
    const added = [];
    for (let i = 0; i < Math.min(remaining, files.length); i++) {
      const f = files[i];
      const dataUrl = await readFileAsDataUrl(f);
      added.push({ id: `${Date.now()}_${i}`, name: f.name, dataUrl, mediaType: detectMediaKind(f) });
    }
    onConfigChange({ ...config, sponsors: [...config.sponsors, ...added].slice(0, 6) });
    showNotice(`Patrocinador agregado (${Math.min(6, config.sponsors.length + added.length)}/6).`);
  }

  // Sesión remota en la nube (Firebase 4G/5G)
  const ensureRemoteSession = useCallback(async () => {
    setShowRemoteModal(true);
    if (!user || (remoteCode && remoteEnabled)) return;
    setCloudError(null);
    setCloudBusy(true);
    try {
      const code = await createCloudRoom({
        mode: 'sports',
        matchConfig: configRef.current,
        scoreState: scoreRef.current,
        micMuted,
        activePauseId: scoreRef.current.activePauseId,
        preferredCode: remoteCode ?? undefined,
      });
      lastRemoteSeqRef.current = 0;
      setRemoteCode(code);
      setRemoteEnabled(true);
      showNotice(`Sala remota 4G/5G activa: ${code}`);
    } catch (err) {
      setCloudError(formatFriendlyRemoteError(err));
    } finally {
      setCloudBusy(false);
    }
  }, [micMuted, remoteCode, remoteEnabled, showNotice, user]);

  const stopRemoteSession = useCallback(async () => {
    if (!remoteCode) return;
    setCloudBusy(true);
    try {
      await closeCloudRoom(remoteCode);
      setRemoteEnabled(false);
      showNotice('Sala remota cerrada.');
    } catch (err) {
      setCloudError(formatFriendlyRemoteError(err));
    } finally {
      setCloudBusy(false);
    }
  }, [remoteCode, showNotice]);

  useEffect(() => {
    if (!authReady || !user || !remoteCode || !remoteEnabled) return;
    const unsub = subscribeCloudRoom(
      remoteCode,
      (room) => {
        if (lastRemoteSeqRef.current === -1) {
          lastRemoteSeqRef.current = room.lastCommandSeq;
          return;
        }
        if (room.lastCommandSeq <= lastRemoteSeqRef.current) return;
        lastRemoteSeqRef.current = room.lastCommandSeq;
        isRemoteUpdateRef.current = true;

        if (room.lastCommandType === 'sports_score') {
          handleScoreAction(room.lastCommandTeam !== 'away', room.lastCommandDelta || 1, room.lastCommandWicket);
        } else if (room.lastCommandType === 'sports_period') {
          setScore((prev) => ({ ...prev, period: Math.max(1, prev.period + (room.lastCommandDelta || 1)) }));
        } else if (room.lastCommandType === 'sports_added_time') {
          setScore((prev) => ({
            ...prev,
            addedTimeMinutes: Math.max(0, Math.min(30, prev.addedTimeMinutes + (room.lastCommandDelta || 1))),
          }));
        } else if (room.lastCommandType === 'timer_toggle') {
          setScore((prev) => ({ ...prev, timerRunning: !prev.timerRunning }));
        } else if (room.lastCommandType === 'timer_reset') {
          const sp = getSportById(configRef.current.sportId);
          setScore((prev) => ({ ...prev, timerRunning: false, timerSeconds: sp.isCountDown ? sp.defaultDurationSeconds : 0 }));
        } else if (room.lastCommandType === 'pause') {
          setAdLoopActive(false);
          selectPauseScreen(room.activePauseId === 0 ? null : room.activePauseId);
        } else if (room.lastCommandType === 'mic_toggle') {
          prevMicBeforeAdRef.current = null;
          setMicAutoMutedByAd(false);
          setMicMuted(room.micMuted);
        } else if (room.lastCommandType === 'banner_update') {
          onConfigChange({
            ...configRef.current,
            bannerTextEnabled: room.sportsBannerEnabled,
            bannerText: room.sportsBannerText,
          });
        }

        window.setTimeout(() => {
          isRemoteUpdateRef.current = false;
        }, 400);
      },
      (err) => setCloudError(formatFriendlyRemoteError(err))
    );
    return () => unsub();
  }, [authReady, user, remoteCode, remoteEnabled, handleScoreAction, selectPauseScreen, onConfigChange]);

  // Enviar cambios locales del conductor hacia Firestore con debounce (>= 1.2s)
  useEffect(() => {
    if (!authReady || !user || !remoteCode || !remoteEnabled) return;
    if (isRemoteUpdateRef.current) return;
    if (hostSyncTimerRef.current) window.clearTimeout(hostSyncTimerRef.current);
    hostSyncTimerRef.current = window.setTimeout(() => {
      if (!isRemoteUpdateRef.current) {
        void syncHostSportsState(remoteCode, configRef.current, scoreRef.current, micMuted).catch(() => {});
      }
    }, 1200);
    return () => {
      if (hostSyncTimerRef.current) window.clearTimeout(hostSyncTimerRef.current);
    };
  }, [
    authReady,
    user,
    remoteCode,
    remoteEnabled,
    config.sportId,
    config.home.name,
    config.away.name,
    config.bannerTextEnabled,
    config.bannerText,
    score.homeScore,
    score.awayScore,
    score.period,
    score.addedTimeMinutes,
    score.timerRunning,
    score.activePauseId,
    micMuted,
  ]);

  // Grabación completa del partido
  function toggleRecording() {
    if (!isRecording) {
      const canvas = canvasRef.current;
      if (!canvas) return;
      const canvasStream = canvas.captureStream(30);
      const audioTracks = mediaStreamRef.current?.getAudioTracks() ?? [];
      const combined = new MediaStream([...canvasStream.getVideoTracks(), ...audioTracks]);

      const chosenMime = mimeRef.current;
      mainChunksRef.current = [];
      mainRecordStartRef.current = Date.now();

      const recorder = new MediaRecorder(combined, {
        mimeType: chosenMime,
        videoBitsPerSecond: 6_000_000,
        audioBitsPerSecond: 192_000,
      });
      recorder.ondataavailable = (ev) => {
        if (ev.data.size > 0) mainChunksRef.current.push(ev.data);
      };
      recorder.onstop = async () => {
        const blob = new Blob(mainChunksRef.current, { type: chosenMime });
        const durationSeconds = Math.max(1, Math.round((Date.now() - mainRecordStartRef.current) / 1000));
        const item: RecordedItem = {
          id: `vid_${Date.now()}`,
          title: `${configRef.current.home.name} vs ${configRef.current.away.name}`,
          sportName: sport.name,
          isHighlight: false,
          durationSeconds,
          sizeBytes: blob.size,
          createdAt: Date.now(),
          mimeType: chosenMime,
        };
        await saveRecordedMedia(item, blob);
        onMediaSaved(item);
        showNotice('Video guardado en la galería.');
      };
      recorder.start(500);
      mainRecorderRef.current = recorder;
      setIsRecording(true);
      showNotice('Grabando con marcador TV, escudos y tandas incrustadas.');
    } else {
      mainRecorderRef.current?.stop();
      mainRecorderRef.current = null;
      setIsRecording(false);
    }
  }

  // Obtener un clip válido y reproducible del buffer de 2 ranuras (sin cortes ni WebM rotos)
  async function capturePlayableReplayBlob(): Promise<{ blob: Blob; durationSec: number } | null> {
    const oldestActive = rollingSlotsRef.current[0];
    if (oldestActive && oldestActive.chunks.length > 1) {
      if (oldestActive.recorder.state === 'recording') {
        try { oldestActive.recorder.requestData(); } catch { /* noop */ }
        await new Promise((r) => window.setTimeout(r, 120));
      }
      return {
        blob: new Blob(oldestActive.chunks, { type: mimeRef.current }),
        durationSec: Math.max(1, (Date.now() - oldestActive.startedAt) / 1000),
      };
    }
    if (lastCompletedClipRef.current && lastCompletedClipRef.current.blob.size > 0) {
      return lastCompletedClipRef.current;
    }
    if (mainChunksRef.current.length > 0) {
      return {
        blob: new Blob(mainChunksRef.current, { type: mimeRef.current }),
        durationSec: Math.max(1, (Date.now() - mainRecordStartRef.current) / 1000),
      };
    }
    return null;
  }

  // Disparar REPETICIÓN (5 / 10 / 15 s) con animación profesional, reproducción en vivo y guardado en dispositivo
  async function triggerReplay(seconds: 5 | 10 | 15) {
    if (isReplaying) return;
    setReplayDuration(seconds);
    const clip = await capturePlayableReplayBlob();
    if (!clip || clip.blob.size < 1000) {
      showNotice('Esperá unos segundos para que el buffer de repetición cargue.');
      return;
    }

    setIsReplaying(true);

    // 1. Guardar en galería (IndexedDB)
    const savedSec = Math.min(seconds, Math.max(1, Math.round(clip.durationSec)));
    const item: RecordedItem = {
      id: `rep_${Date.now()}`,
      title: `Repetición ${savedSec}s · ${config.home.shortName} ${formatScoreDisplay(config.sportId, score, true)}-${formatScoreDisplay(config.sportId, score, false)} ${config.away.shortName}`,
      sportName: sport.name,
      isHighlight: true,
      durationSeconds: savedSec,
      sizeBytes: clip.blob.size,
      createdAt: Date.now(),
      mimeType: mimeRef.current,
    };
    await saveRecordedMedia(item, clip.blob);
    onMediaSaved(item);

    // 2. Descargar en el dispositivo si está activado
    if (config.autoSaveReplayToDevice) {
      const ext = mimeRef.current.includes('mp4') ? 'mp4' : 'webm';
      const dlUrl = URL.createObjectURL(clip.blob);
      const a = document.createElement('a');
      a.href = dlUrl;
      a.download = `MegCam_Repeticion_${savedSec}s_${Date.now()}.${ext}`;
      a.click();
      setTimeout(() => URL.revokeObjectURL(dlUrl), 1500);
    }

    // 3. Animación INTRO "REPETICIÓN" (1.1s)
    const introStart = performance.now();
    await new Promise<void>((resolve) => {
      const step = () => {
        const p = Math.min(1, (performance.now() - introStart) / 1100);
        replayStateRef.current = { phase: 'intro', progress: p, seconds: savedSec, videoEl: null };
        if (p < 1) requestAnimationFrame(step);
        else resolve();
      };
      step();
    });

    // 4. Reproducir los últimos X segundos dentro del video en vivo
    if (replayUrlRef.current) URL.revokeObjectURL(replayUrlRef.current);
    const playUrl = URL.createObjectURL(clip.blob);
    replayUrlRef.current = playUrl;

    const rVid = replayVideoElRef.current;
    if (rVid) {
      rVid.src = playUrl;
      rVid.muted = true;
      rVid.playsInline = true;
      await new Promise<void>((resolve) => {
        const onMeta = () => {
          rVid.onloadedmetadata = null;
          rVid.onerror = null;
          const dur = Number.isFinite(rVid.duration) ? rVid.duration : clip.durationSec;
          rVid.currentTime = Math.max(0, dur - seconds);
          resolve();
        };
        rVid.onloadedmetadata = onMeta;
        rVid.onerror = () => resolve();
        window.setTimeout(resolve, 900);
      });
      await rVid.play().catch(() => {});
      replayStateRef.current = { phase: 'playing', progress: 0, seconds: savedSec, videoEl: rVid };

      await new Promise<void>((resolve) => {
        const maxMs = (savedSec + 1.5) * 1000;
        const done = () => {
          rVid.onended = null;
          window.clearTimeout(timer);
          resolve();
        };
        rVid.onended = done;
        const timer = window.setTimeout(done, maxMs);
      });
    }

    // 5. Animación OUTRO de regreso al vivo (0.55s)
    const outroStart = performance.now();
    await new Promise<void>((resolve) => {
      const step = () => {
        const p = Math.min(1, (performance.now() - outroStart) / 550);
        replayStateRef.current = { phase: 'outro', progress: p, seconds: savedSec, videoEl: null };
        if (p < 1) requestAnimationFrame(step);
        else resolve();
      };
      step();
    });

    replayStateRef.current = { phase: 'idle', progress: 0, seconds: savedSec, videoEl: null };
    setIsReplaying(false);
    showNotice(`Repetición de ${savedSec}s guardada en el dispositivo.`);
  }

  function openTimerEditor() {
    setTimerDraftMin(String(Math.floor(score.timerSeconds / 60)).padStart(2, '0'));
    setTimerDraftSec(String(score.timerSeconds % 60).padStart(2, '0'));
    setShowTimerModal(true);
  }

  function saveTimerEditor() {
    const m = Math.max(0, parseInt(timerDraftMin, 10) || 0);
    const s = Math.max(0, Math.min(59, parseInt(timerDraftSec, 10) || 0));
    setScore((prev) => ({ ...prev, timerSeconds: m * 60 + s }));
    setShowTimerModal(false);
  }

  function openTeamEditor(side: 'home' | 'away') {
    const t = side === 'home' ? config.home : config.away;
    setTeamNameDraft(t.name);
    setTeamShortDraft(t.shortName);
    setShowTeamEdit(side);
  }

  function saveTeamEditor() {
    if (!showTeamEdit) return;
    const cleanName = teamNameDraft.trim() || (showTeamEdit === 'home' ? 'Local' : 'Visitante');
    const cleanShort = teamShortDraft.trim().toUpperCase().slice(0, 8) || cleanName.slice(0, 4).toUpperCase();
    onConfigChange({
      ...config,
      [showTeamEdit]: { ...config[showTeamEdit], name: cleanName, shortName: cleanShort },
    });
    setShowTeamEdit(null);
  }

  function handleFlipCamera() {
    const next = facingMode === 'environment' ? 'user' : 'environment';
    setFacingMode(next);
    startCamera(next);
  }

  const actions = getScoreActions(config.sportId);
  const activePause = config.pauseScreens.find((p) => p.id === score.activePauseId) ?? null;

  return (
    <div className="relative flex h-screen w-screen flex-col overflow-hidden bg-black text-white select-none">
      {/* Elementos <video> visibles en layout (1px opacity-0) para que nunca se congele la decodificación */}
      <video ref={videoElRef} playsInline autoPlay muted className="pointer-events-none fixed left-0 top-0 h-px w-px opacity-0" />
      <video ref={replayVideoElRef} playsInline muted className="pointer-events-none fixed left-0 top-0 h-px w-px opacity-0" />

      {toast && (
        <div className="pointer-events-none fixed left-1/2 top-3 z-[60] -translate-x-1/2 rounded-xl border border-[#FFD738]/70 bg-black/95 px-4 py-2 text-xs font-semibold text-[#FFD738] shadow-lg">
          {toast}
        </div>
      )}

      {/* MODO CONSOLA + PANTALLA COMPLETA sobre un ÚNICO <canvas> 1920x1080 siempre montado (evita cortes de grabación y cámara negra) */}
      <div className="flex flex-1 flex-col gap-2.5 overflow-y-auto p-3 sm:p-4">
        {/* FILA SUPERIOR: Vista previa 16:9 SIN TAPAR (izq) + Volver / Remoto / ⋯ + Mic / Cronómetro (der) */}
        <div className="grid grid-cols-1 gap-3 lg:grid-cols-12">
          {/* Vista previa 16:9 — en pantalla completa ocupa fixed inset-0 sin desmontar el canvas */}
          <div
            className={
              isFullscreen
                ? 'fixed inset-0 z-40 flex items-center justify-center bg-black'
                : 'relative overflow-hidden rounded-xl border border-[#2A2E37] bg-black lg:col-span-5'
            }
          >
            <div className={isFullscreen ? 'h-full w-full' : 'aspect-video w-full'}>
              <canvas ref={canvasRef} width={1920} height={1080} className="h-full w-full object-contain" />
            </div>

            {!isFullscreen ? (
              <>
                <button
                  onClick={() => {
                    setIsFullscreen(true);
                    document.documentElement.requestFullscreen?.().catch(() => {});
                    const o = screen.orientation as ScreenOrientation & { lock?: (mode: string) => Promise<void> };
                    o?.lock?.('landscape')?.catch(() => {});
                  }}
                  className="absolute right-2 top-2 inline-flex h-9 w-9 items-center justify-center rounded-full border border-white/25 bg-black/75 text-white hover:border-[#FFD738]"
                  aria-label="Pantalla completa"
                  title="Ver en pantalla completa"
                >
                  <Maximize2 className="h-4 w-4" />
                </button>
                {activePause && (
                  <div className="pointer-events-none absolute bottom-2 left-2 rounded-md bg-[#DB3D36] px-2 py-0.5 text-[10px] font-bold text-white">
                    {activePause.isAdBreak ? 'TANDA ACTIVA · MIC OFF' : `PAUSA ${activePause.id}`}
                  </div>
                )}
                {!cameraActive && (
                  <button
                    onClick={() => startCamera(facingMode)}
                    className="absolute bottom-2 right-2 inline-flex items-center gap-1 rounded-md bg-[#58A6D8] px-2 py-1 text-[11px] font-bold text-black"
                  >
                    <Camera className="h-3.5 w-3.5" />
                    Activar cámara
                  </button>
                )}
              </>
            ) : (
              <div className="absolute inset-x-3 bottom-3 z-30 flex flex-wrap items-center justify-between gap-2 rounded-2xl border border-white/20 bg-black/80 px-3 py-2 backdrop-blur-sm">
                {/* Barra deslizadora de ZOOM dentro del vivo */}
                <div className="flex min-w-[180px] flex-1 max-w-sm items-center gap-2.5">
                  <ZoomIn className="h-4 w-4 shrink-0 text-[#FFD738]" />
                  <input
                    type="range"
                    min={1}
                    max={4}
                    step={0.1}
                    value={zoom}
                    onChange={(e) => setZoom(parseFloat(e.target.value))}
                    aria-label="Zoom de cámara en pantalla completa"
                    className="meg-slider flex-1 cursor-pointer accent-[#FFD738]"
                  />
                  <span className="font-mono-tabular w-9 text-right text-xs font-bold text-[#FFD738]">
                    {zoom.toFixed(1)}x
                  </span>
                </div>

                <div className="flex items-center gap-2">
                  <button
                    onClick={() => setCameraRotation((r) => (r + 90) % 360)}
                    className="inline-flex h-10 items-center gap-1 rounded-lg border border-white/20 bg-[#14161A] px-2.5 text-xs font-bold text-[#FFD738]"
                    title="Rotar ángulo de cámara"
                  >
                    <RotateCw className="h-4 w-4" />
                    {cameraRotation}°
                  </button>
                  {activePause && (
                    <button
                      onClick={() => {
                        setAdLoopActive(false);
                        selectPauseScreen(null);
                      }}
                      className="inline-flex h-10 items-center gap-1.5 rounded-lg bg-[#DB3D36] px-3.5 text-xs font-bold text-white"
                    >
                      <Square className="h-3.5 w-3.5 fill-current" />
                      Detener publicidad
                    </button>
                  )}
                  <button
                    onClick={() => triggerReplay(replayDuration)}
                    disabled={isReplaying}
                    className="inline-flex h-10 items-center gap-1.5 rounded-lg bg-[#FFD738] px-3 text-xs font-bold text-black disabled:opacity-50"
                  >
                    <Repeat className="h-4 w-4" />
                    Rep. {replayDuration}s
                  </button>
                  <button
                    onClick={() => setShowMenuDrawer(true)}
                    className="inline-flex h-10 w-10 items-center justify-center rounded-lg border border-white/25 bg-black/80 text-white"
                    aria-label="Más opciones"
                  >
                    <MoreHorizontal className="h-5 w-5" />
                  </button>
                  <button
                    onClick={() => {
                      setIsFullscreen(false);
                      if (document.fullscreenElement) document.exitFullscreen?.().catch(() => {});
                    }}
                    className="inline-flex h-10 items-center gap-1.5 rounded-lg border border-[#FFD738]/70 bg-[#FFD738] px-3 text-xs font-bold text-black"
                    aria-label="Volver al marcador"
                  >
                    <Minimize2 className="h-4 w-4" />
                    Marcador
                  </button>
                </div>
              </div>
            )}
          </div>

              {/* Panel derecho superior: Controles principales */}
              <div className="flex flex-col justify-between gap-2.5 lg:col-span-7">
                {/* Fila A: Back | Puntuación remota | Tres puntos ⋯ */}
                <div className="flex items-center justify-between gap-2">
                  <button
                    onClick={onExit}
                    className="inline-flex h-11 items-center gap-1 rounded-xl border border-[#23262C] bg-[#0C0D0F] px-3.5 text-sm font-bold text-white hover:border-[#FFD738]"
                  >
                    <ChevronLeft className="h-5 w-5" />
                    VOLVER
                  </button>

                  <div className="flex flex-1 max-w-sm items-center justify-between rounded-xl border border-[#23262C] bg-[#14161A] px-3.5 py-2">
                    <div>
                      <p className="text-xs font-bold tracking-wide text-white">PUNTUACIÓN REMOTA</p>
                      <p className={`text-[11px] font-medium ${remoteEnabled && remoteCode ? 'text-[#6AAC6F]' : 'text-[#DB3D36]'}`}>
                        {remoteEnabled && remoteCode ? `Código activo: ${remoteCode}` : 'Árbitro fuera de línea'}
                      </p>
                    </div>
                    <div className="flex items-center gap-2">
                      <button
                        type="button"
                        role="switch"
                        aria-checked={remoteEnabled}
                        onClick={() => {
                          if (!remoteEnabled) ensureRemoteSession();
                          else setRemoteEnabled(false);
                        }}
                        className={`relative h-7 w-12 rounded-full transition-colors ${remoteEnabled ? 'bg-[#FFD738]' : 'bg-[#2A2E37]'}`}
                      >
                        <span
                          className={`absolute top-1 h-5 w-5 rounded-full bg-white transition-transform ${
                            remoteEnabled ? 'left-6 bg-black' : 'left-1'
                          }`}
                        />
                      </button>
                      <button
                        onClick={ensureRemoteSession}
                        className="inline-flex h-8 w-8 items-center justify-center rounded-lg border border-[#23262C] bg-black text-white hover:border-[#FFD738]"
                        aria-label="Compartir enlace remoto"
                      >
                        <Share2 className="h-4 w-4" />
                      </button>
                    </div>
                  </div>

                  {/* Botón de tres puntos ⋯ (Estilo, Pantalla de descanso/tanda, Texto, Patrocinadores) */}
                  <button
                    onClick={() => setShowMenuDrawer(true)}
                    className="inline-flex h-11 w-11 items-center justify-center rounded-xl border border-[#FFD738]/60 bg-[#14161A] text-[#FFD738] hover:bg-[#FFD738] hover:text-black transition-colors"
                    aria-label="Más opciones (imagen, video, tanda y texto)"
                    title="Opciones: Estilo, Tanda publicitaria, Imagen/Video y Texto"
                  >
                    <MoreHorizontal className="h-6 w-6" />
                  </button>
                </div>

                {/* Fila B: Micrófono + Cámara + Zoom | Cronómetro grande editable + Play/Pause */}
                <div className="flex flex-wrap items-center justify-between gap-2.5">
                  <div className="flex items-center gap-2">
                    <button
                      onClick={() => {
                        prevMicBeforeAdRef.current = null;
                        setMicAutoMutedByAd(false);
                        setMicMuted((m) => !m);
                      }}
                      className={`inline-flex h-14 w-14 flex-col items-center justify-center rounded-2xl border font-bold ${
                        micMuted ? 'border-[#DB3D36] bg-[#DB3D36]/20 text-[#DB3D36]' : 'border-[#23262C] bg-[#0C0D0F] text-white hover:border-[#6AAC6F]'
                      }`}
                      title="Micrófono"
                    >
                      {micMuted ? <MicOff className="h-6 w-6" /> : <Mic className="h-6 w-6" />}
                      <span className="text-[9px] mt-0.5">{micAutoMutedByAd ? 'AUTO' : micMuted ? 'OFF' : 'ON'}</span>
                    </button>

                    <button
                      onClick={handleFlipCamera}
                      className="inline-flex h-14 w-11 items-center justify-center rounded-2xl border border-[#23262C] bg-[#0C0D0F] text-white hover:border-[#58A6D8]"
                      title="Cambiar cámara"
                    >
                      <SwitchCamera className="h-5 w-5" />
                    </button>

                    <button
                      onClick={() => setCameraRotation((r) => (r + 90) % 360)}
                      className="inline-flex h-14 flex-col items-center justify-center rounded-2xl border border-[#23262C] bg-[#0C0D0F] px-2.5 text-white hover:border-[#FFD738]"
                      title="Rotar ángulo de cámara"
                    >
                      <RotateCw className="h-4 w-4 text-[#FFD738]" />
                      <span className="text-[9px] font-mono-tabular mt-0.5">{cameraRotation}°</span>
                    </button>

                    <button
                      onClick={() => setMirrorCamera((m) => !m)}
                      className={`inline-flex h-14 w-11 items-center justify-center rounded-2xl border ${
                        mirrorCamera ? 'border-[#58A6D8] bg-[#58A6D8]/20 text-[#58A6D8]' : 'border-[#23262C] bg-[#0C0D0F] text-white'
                      }`}
                      title="Espejar cámara"
                    >
                      <FlipHorizontal className="h-4 w-4" />
                    </button>

                    {/* Barra deslizadora de ZOOM */}
                    <div className="flex h-14 items-center gap-2.5 rounded-2xl border border-[#23262C] bg-[#0C0D0F] px-3.5">
                      <ZoomIn className="h-4 w-4 text-[#FFD738] shrink-0" />
                      <input
                        type="range"
                        min={1}
                        max={4}
                        step={0.1}
                        value={zoom}
                        onChange={(e) => setZoom(parseFloat(e.target.value))}
                        aria-label="Zoom de cámara"
                        className="meg-slider w-24 sm:w-32 cursor-pointer accent-[#FFD738]"
                      />
                      <span className="font-mono-tabular w-9 text-right text-xs font-bold text-[#FFD738]">
                        {zoom.toFixed(1)}x
                      </span>
                    </div>
                  </div>

                  {/* Pastilla grande del cronómetro */}
                  <div className="flex items-center gap-3 rounded-full border border-[#2A2E37] bg-[#0C0D0F] pl-5 pr-2 py-1.5">
                    <button onClick={openTimerEditor} className="text-left group">
                      <p className="text-[10px] font-bold tracking-widest text-[#9CA3AF]">
                        {sport.isCountDown ? 'CUENTA ATRÁS' : 'CONTAR HASTA'}
                      </p>
                      <div className="flex items-center gap-2">
                        <Pencil className="h-4 w-4 text-[#FFD738]" />
                        <span className="font-mono-tabular text-3xl sm:text-4xl font-extrabold text-white leading-none">
                          {formatTimer(score.timerSeconds)}
                        </span>
                      </div>
                    </button>

                    <button
                      onClick={() => setScore((prev) => ({ ...prev, timerRunning: !prev.timerRunning }))}
                      className="inline-flex h-14 w-14 items-center justify-center rounded-full bg-[#FFD738] text-black hover:bg-[#ffe063] active:scale-95 transition-transform"
                      aria-label="Iniciar o pausar cronómetro"
                    >
                      {score.timerRunning ? <Pause className="h-7 w-7 fill-current" /> : <Play className="h-7 w-7 fill-current ml-0.5" />}
                    </button>
                  </div>
                </div>

                {/* Fila C: Extras rápidos por deporte (Minutos extra fútbol, 24s básquet, B-S-O béisbol) */}
                <div className="flex flex-wrap items-center gap-2">
                  {(config.sportId === 'futbol' || config.sportId === 'futsal' || config.sportId === 'handball' || config.sportId === 'rugby') && (
                    <div className="flex items-center gap-1.5 rounded-lg border border-[#23262C] bg-[#0C0D0F] px-2.5 py-1.5 text-xs">
                      <span className="text-[#9CA3AF] font-semibold">Min. extra:</span>
                      <button
                        onClick={() => setScore((p) => ({ ...p, addedTimeMinutes: Math.max(0, p.addedTimeMinutes - 1) }))}
                        className="h-7 w-7 rounded bg-[#1F232B] font-bold text-white"
                      >
                        -
                      </button>
                      <span className="font-mono-tabular min-w-[32px] text-center font-bold text-[#6AAC6F]">+{score.addedTimeMinutes}&apos;</span>
                      <button
                        onClick={() => setScore((p) => ({ ...p, addedTimeMinutes: p.addedTimeMinutes + 1 }))}
                        className="h-7 w-7 rounded bg-[#6AAC6F] font-bold text-black"
                      >
                        +
                      </button>
                    </div>
                  )}

                  {sport.usesShotClock && (
                    <div className="flex items-center gap-1.5 rounded-lg border border-[#23262C] bg-[#0C0D0F] px-2.5 py-1.5 text-xs">
                      <span className="text-[#FFD738] font-mono-tabular font-bold">Pos: {score.shotClockSeconds}s</span>
                      <button onClick={() => setScore((p) => ({ ...p, shotClockSeconds: 24 }))} className="rounded bg-[#FFD738] px-2 py-1 text-[11px] font-bold text-black">24</button>
                      <button onClick={() => setScore((p) => ({ ...p, shotClockSeconds: 14 }))} className="rounded bg-[#58A6D8] px-2 py-1 text-[11px] font-bold text-black">14</button>
                    </div>
                  )}

                  <button
                    onClick={() => setScore((prev) => ({ ...prev, timerRunning: false, timerSeconds: sport.isCountDown ? sport.defaultDurationSeconds : 0 }))}
                    className="inline-flex h-8 items-center gap-1 rounded-lg border border-[#23262C] bg-[#0C0D0F] px-2.5 text-xs text-[#A0A7B4] hover:text-white"
                  >
                    <RotateCcw className="h-3.5 w-3.5" />
                    Reiniciar reloj
                  </button>

                  {activePause ? (
                    <button
                      onClick={() => {
                        setAdLoopActive(false);
                        selectPauseScreen(null);
                      }}
                      className="inline-flex h-8 items-center gap-1.5 rounded-lg bg-[#DB3D36] px-3 text-xs font-bold text-white"
                    >
                      <Square className="h-3 w-3 fill-current" />
                      Detener publicidad / Volver al vivo
                    </button>
                  ) : (
                    <button
                      onClick={() => setShowMenuDrawer(true)}
                      className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-[#23262C] bg-[#0C0D0F] px-3 text-xs font-semibold text-[#FFD738] hover:border-[#FFD738]"
                    >
                      <ImagePlus className="h-3.5 w-3.5" />
                      Poner tanda / imagen / video
                    </button>
                  )}

                  {cameraError && <span className="text-[11px] text-[#58A6D8]">{cameraError}</span>}
                </div>
              </div>
            </div>

            {/* FILA CENTRAL: Dos tarjetas gigantes Local / Visitante (igual a la referencia, oscuro moderno) */}
            <div className="grid flex-1 grid-cols-1 gap-3 md:grid-cols-2 min-h-[156px]">
              {/* Tarjeta Local */}
              <div className="relative flex flex-col justify-between rounded-2xl border border-[#23262C] bg-[#0C0D0F] px-5 py-3">
                <div className="flex items-center justify-center gap-2.5">
                  <span className="h-4 w-4 rounded-full shrink-0" style={{ backgroundColor: config.home.color }} />
                  {config.home.crestDataUrl && config.home.crestMediaType !== 'video' && (
                    <img src={config.home.crestDataUrl} alt="" className="h-7 w-7 rounded object-contain bg-white/10 p-0.5" />
                  )}
                  <span className="font-display text-lg sm:text-xl font-bold tracking-wide text-white uppercase">
                    {config.home.shortName}
                  </span>
                  <button onClick={() => openTeamEditor('home')} className="text-[#9CA3AF] hover:text-[#FFD738]" aria-label="Editar equipo local">
                    <Pencil className="h-4 w-4" />
                  </button>
                </div>

                <div className="my-1 flex items-center justify-between gap-2">
                  <button
                    onClick={() => handleScoreAction(true, -1)}
                    className="inline-flex h-16 w-16 sm:h-20 sm:w-20 items-center justify-center rounded-full bg-[#1F232B] text-4xl font-bold text-white hover:bg-[#2E3440] active:scale-95 transition-transform"
                    aria-label="Restar local"
                  >
                    −
                  </button>
                  <div className="text-center">
                    <p className="text-[11px] font-semibold tracking-widest text-[#9CA3AF]">PUNTO</p>
                    <p className="font-mono-tabular text-6xl sm:text-7xl font-extrabold leading-none text-white">
                      {formatScoreDisplay(config.sportId, score, true)}
                    </p>
                  </div>
                  <button
                    onClick={() => handleScoreAction(true, actions[0]?.delta ?? 1, Boolean(actions[0]?.isWicket))}
                    className="inline-flex h-16 w-16 sm:h-20 sm:w-20 items-center justify-center rounded-full bg-[#FFD738] text-4xl font-bold text-black hover:bg-[#ffe063] active:scale-95 transition-transform"
                    aria-label="Sumar local"
                  >
                    +
                  </button>
                </div>

                {actions.length > 2 && (
                  <div className="flex flex-wrap justify-center gap-1.5 pt-1">
                    {actions.map((act) => (
                      <button
                        key={`h-extra-${act.label}`}
                        onClick={() => handleScoreAction(true, act.delta, Boolean(act.isWicket))}
                        className="rounded-lg border border-[#23262C] bg-[#14161A] px-2.5 py-1 text-xs font-bold text-white hover:border-[#FFD738]"
                      >
                        {act.label}
                      </button>
                    ))}
                  </div>
                )}
              </div>

              {/* Tarjeta Visitante */}
              <div className="relative flex flex-col justify-between rounded-2xl border border-[#23262C] bg-[#0C0D0F] px-5 py-3">
                <div className="flex items-center justify-center gap-2.5">
                  <span className="h-4 w-4 rounded-full shrink-0" style={{ backgroundColor: config.away.color }} />
                  {config.away.crestDataUrl && config.away.crestMediaType !== 'video' && (
                    <img src={config.away.crestDataUrl} alt="" className="h-7 w-7 rounded object-contain bg-white/10 p-0.5" />
                  )}
                  <span className="font-display text-lg sm:text-xl font-bold tracking-wide text-white uppercase">
                    {config.away.shortName}
                  </span>
                  <button onClick={() => openTeamEditor('away')} className="text-[#9CA3AF] hover:text-[#FFD738]" aria-label="Editar equipo visitante">
                    <Pencil className="h-4 w-4" />
                  </button>
                </div>

                <div className="my-1 flex items-center justify-between gap-2">
                  <button
                    onClick={() => handleScoreAction(false, -1)}
                    className="inline-flex h-16 w-16 sm:h-20 sm:w-20 items-center justify-center rounded-full bg-[#1F232B] text-4xl font-bold text-white hover:bg-[#2E3440] active:scale-95 transition-transform"
                    aria-label="Restar visitante"
                  >
                    −
                  </button>
                  <div className="text-center">
                    <p className="text-[11px] font-semibold tracking-widest text-[#9CA3AF]">PUNTO</p>
                    <p className="font-mono-tabular text-6xl sm:text-7xl font-extrabold leading-none text-white">
                      {formatScoreDisplay(config.sportId, score, false)}
                    </p>
                  </div>
                  <button
                    onClick={() => handleScoreAction(false, actions[0]?.delta ?? 1, Boolean(actions[0]?.isWicket))}
                    className="inline-flex h-16 w-16 sm:h-20 sm:w-20 items-center justify-center rounded-full bg-[#FFD738] text-4xl font-bold text-black hover:bg-[#ffe063] active:scale-95 transition-transform"
                    aria-label="Sumar visitante"
                  >
                    +
                  </button>
                </div>

                {actions.length > 2 && (
                  <div className="flex flex-wrap justify-center gap-1.5 pt-1">
                    {actions.map((act) => (
                      <button
                        key={`a-extra-${act.label}`}
                        onClick={() => handleScoreAction(false, act.delta, Boolean(act.isWicket))}
                        className="rounded-lg border border-[#23262C] bg-[#14161A] px-2.5 py-1 text-xs font-bold text-white hover:border-[#FFD738]"
                      >
                        {act.label}
                      </button>
                    ))}
                  </div>
                )}
              </div>
            </div>
          </div>

          {/* BARRA INFERIOR FIJA (igual al orden de la imagen: Comienzo | Tiempo REC | Repetición/Highlight 5/10/15s | Set/Período -/+ | Batería & Red) */}
          <footer className="flex flex-wrap items-center justify-between gap-3 border-t border-[#23262C] bg-[#0C0D0F] px-4 py-2.5">
            {/* Comienzo / Detener + Estado */}
            <div className="flex items-center gap-3">
              <button
                onClick={toggleRecording}
                className={`inline-flex h-12 w-12 items-center justify-center rounded-full border-2 border-white/25 transition-transform active:scale-95 ${
                  isRecording ? 'bg-[#DB3D36] text-white' : 'bg-[#DB3D36] text-transparent hover:brightness-110'
                }`}
                aria-label={isRecording ? 'Detener grabación' : 'Comenzar grabación'}
              >
                {isRecording && <Square className="h-5 w-5 fill-current" />}
              </button>
              <div className="leading-tight">
                <p className="font-mono-tabular text-sm font-bold text-white">
                  {formatHms(recordElapsedSec)}
                </p>
                <p className={`text-[11px] font-medium ${isRecording ? 'text-[#6AAC6F]' : 'text-[#FFD738]'}`}>
                  {isRecording ? 'Grabando video con marcador' : `Buffer repetición: ${bufferReadySec}s`}
                </p>
              </div>
            </div>

            {/* Repetición / Highlight con selector 5 / 10 / 15s */}
            <div className="flex items-center gap-1.5 rounded-full bg-[#FFD738] p-1 pl-3 text-black">
              <Repeat className="h-4 w-4 shrink-0" />
              <span className="text-xs font-extrabold mr-1">REPETICIÓN</span>
              {([5, 10, 15] as const).map((sec) => (
                <button
                  key={`rep-${sec}`}
                  disabled={isReplaying}
                  onClick={() => triggerReplay(sec)}
                  className={`h-8 rounded-full px-3 text-xs font-extrabold tabular-nums transition-colors ${
                    replayDuration === sec ? 'bg-black text-[#FFD738]' : 'bg-black/15 text-black hover:bg-black/30'
                  } disabled:opacity-40`}
                >
                  {sec}s
                </button>
              ))}
            </div>

            {/* SET / PERÍODO -/+ */}
            <div className="flex items-center gap-2.5">
              <button
                onClick={() => setScore((prev) => ({ ...prev, period: Math.max(1, prev.period - 1) }))}
                className="inline-flex h-10 w-10 items-center justify-center rounded-full border border-[#2A2E37] bg-[#14161A] text-xl font-bold text-white"
              >
                −
              </button>
              <div className="text-center leading-tight min-w-[82px]">
                <p className="font-mono-tabular text-lg font-extrabold text-white">{score.period}</p>
                <p className="text-[10px] font-bold tracking-wider text-[#9CA3AF]">
                  {sport.periodLabel.toUpperCase()}
                </p>
              </div>
              <button
                onClick={() => setScore((prev) => ({ ...prev, period: prev.period + 1 }))}
                className="inline-flex h-10 w-10 items-center justify-center rounded-full border border-[#2A2E37] bg-[#14161A] text-xl font-bold text-white"
              >
                +
              </button>
            </div>

            {/* Red + Batería */}
            <div className="flex items-center gap-3 text-xs font-bold">
              <span className={isOnline ? 'text-[#6AAC6F]' : 'text-[#DB3D36]'}>
                {isOnline ? <Wifi className="h-4 w-4" /> : <WifiOff className="h-4 w-4" />}
              </span>
              <span className="inline-flex items-center gap-1 text-white font-mono-tabular">
                <Battery className="h-4 w-4 text-[#FFD738]" />
                {batteryLevel !== null ? `${batteryLevel}%` : '--'}
              </span>
            </div>
          </footer>

      {/* MENÚ LATERAL DE TRES PUNTOS (⋯) — Estilo, Pantalla de descanso / Tanda con Imagen o Video, Texto y Patrocinadores */}
      {showMenuDrawer && (
        <div className="fixed inset-0 z-50 flex justify-end bg-black/70 backdrop-blur-sm">
          <div className="flex h-full w-full max-w-md flex-col border-l border-[#23262C] bg-[#0C0D0F] text-white shadow-2xl">
            <div className="flex items-center justify-between border-b border-[#23262C] px-5 py-4">
              <h2 className="font-display text-xl font-bold text-[#FFD738]">Opciones en vivo</h2>
              <button
                onClick={() => setShowMenuDrawer(false)}
                className="inline-flex h-9 w-9 items-center justify-center rounded-lg border border-[#23262C] text-white hover:border-[#FFD738]"
              >
                <X className="h-5 w-5" />
              </button>
            </div>

            <div className="flex-1 overflow-y-auto p-5 space-y-6">
              {/* 1. ESTILO */}
              <section className="space-y-2.5">
                <div className="flex items-center gap-2 text-sm font-bold text-white">
                  <SlidersHorizontal className="h-4 w-4 text-[#FFD738]" />
                  ESTILO DE MARCADOR
                </div>
                <div className="grid grid-cols-2 gap-2">
                  {SCOREBOARD_STYLES.map((st) => (
                    <button
                      key={st.id}
                      onClick={() => onConfigChange({ ...config, scoreboardStyle: st.id })}
                      className={`rounded-xl border px-3 py-2 text-left text-xs font-semibold ${
                        config.scoreboardStyle === st.id
                          ? 'border-[#FFD738] bg-[#FFD738]/15 text-[#FFD738]'
                          : 'border-[#23262C] bg-[#14161A] text-white'
                      }`}
                    >
                      {st.name}
                    </button>
                  ))}
                </div>
              </section>

              {/* 2. PANTALLA DE DESCANSO / TANDA PUBLICITARIA (añadir imagen PNG/JPG o video MP4/WebM) */}
              <section className="space-y-3 border-t border-[#23262C] pt-5">
                <div className="flex items-center justify-between">
                  <div>
                    <p className="text-sm font-bold text-white">PANTALLA DE DESCANSO / TANDA</p>
                    <p className="text-[11px] text-[#9CA3AF]">Silencia el micrófono automáticamente al activar una tanda.</p>
                  </div>
                  <button
                    type="button"
                    role="switch"
                    aria-checked={score.activePauseId !== null}
                    onClick={() => {
                      if (score.activePauseId !== null) {
                        setAdLoopActive(false);
                        selectPauseScreen(null);
                      } else {
                        selectPauseScreen(1);
                      }
                    }}
                    className={`relative h-7 w-12 rounded-full transition-colors ${
                      score.activePauseId !== null ? 'bg-[#FFD738]' : 'bg-[#2A2E37]'
                    }`}
                  >
                    <span
                      className={`absolute top-1 h-5 w-5 rounded-full transition-transform ${
                        score.activePauseId !== null ? 'left-6 bg-black' : 'left-1 bg-white'
                      }`}
                    />
                  </button>
                </div>

                {config.pauseScreens.filter((p) => Boolean(p.imageDataUrl)).length > 1 && (
                  <button
                    onClick={() => {
                      if (adLoopActive && score.activePauseId !== null) {
                        setAdLoopActive(false);
                        selectPauseScreen(null);
                      } else {
                        const first = config.pauseScreens.find((p) => Boolean(p.imageDataUrl));
                        if (first) {
                          setAdLoopActive(true);
                          selectPauseScreen(first.id);
                        }
                      }
                    }}
                    className={`w-full rounded-xl py-2.5 text-xs font-bold ${
                      adLoopActive && score.activePauseId !== null
                        ? 'bg-[#DB3D36] text-white'
                        : 'bg-[#6AAC6F] text-black'
                    }`}
                  >
                    {adLoopActive && score.activePauseId !== null
                      ? 'Detener tanda automática'
                      : 'Reproducir todas en loop automático'}
                  </button>
                )}

                <div className="space-y-2.5">
                  {config.pauseScreens.map((ps) => {
                    const isActive = score.activePauseId === ps.id;
                    return (
                      <div
                        key={ps.id}
                        className={`rounded-xl border p-3 space-y-2 ${
                          isActive ? 'border-[#FFD738] bg-[#FFD738]/12' : 'border-[#23262C] bg-[#14161A]'
                        }`}
                      >
                        <div className="flex items-center justify-between gap-2">
                          <div className="min-w-0 flex-1">
                            <p className="text-xs font-bold text-white truncate">{ps.title || `Tanda ${ps.id}`}</p>
                            <p className="text-[10px] text-[#9CA3AF] truncate">
                              {ps.imageDataUrl
                                ? ps.mediaType === 'video'
                                  ? 'Video cargado listo'
                                  : 'Imagen cargada lista'
                                : 'Sin imagen ni video aún'}
                            </p>
                          </div>
                          <button
                            onClick={() => selectPauseScreen(isActive ? null : ps.id)}
                            className={`rounded-lg px-3 py-1.5 text-[11px] font-bold ${
                              isActive ? 'bg-[#DB3D36] text-white' : 'bg-[#FFD738] text-black'
                            }`}
                          >
                            {isActive ? 'Quitar' : 'Mostrar'}
                          </button>
                        </div>

                        <div className="flex items-center gap-2">
                          <label className="inline-flex flex-1 cursor-pointer items-center justify-center gap-1.5 rounded-lg border border-[#2A2E37] bg-black py-1.5 text-[11px] font-semibold text-[#58A6D8] hover:border-[#58A6D8]">
                            <Upload className="h-3.5 w-3.5" />
                            Añadir imagen o video
                            <input
                              type="file"
                              accept={MEDIA_ACCEPT}
                              className="hidden"
                              onChange={(e) => handleQuickPauseUpload(ps.id, e.target.files?.[0])}
                            />
                          </label>
                          {ps.imageDataUrl && (
                            <button
                              onClick={() =>
                                onConfigChange({
                                  ...config,
                                  pauseScreens: config.pauseScreens.map((p) =>
                                    p.id === ps.id ? { ...p, imageDataUrl: null, mediaType: 'image' } : p
                                  ),
                                })
                              }
                              className="inline-flex h-7 w-7 items-center justify-center rounded-lg border border-[#2A2E37] text-[#DB3D36]"
                              aria-label="Quitar archivo"
                            >
                              <Trash2 className="h-3.5 w-3.5" />
                            </button>
                          )}
                        </div>
                      </div>
                    );
                  })}
                </div>
              </section>

              {/* 3. TEXTO / BANNER EN VIVO */}
              <section className="space-y-3 border-t border-[#23262C] pt-5">
                <div className="flex items-center justify-between">
                  <div className="flex items-center gap-2 text-sm font-bold text-white">
                    <Type className="h-4 w-4 text-[#58A6D8]" />
                    TEXTO / BANNER EN VIVO
                  </div>
                  <button
                    type="button"
                    role="switch"
                    aria-checked={Boolean(config.bannerTextEnabled)}
                    onClick={() => onConfigChange({ ...config, bannerTextEnabled: !config.bannerTextEnabled })}
                    className={`relative h-7 w-12 rounded-full transition-colors ${
                      config.bannerTextEnabled ? 'bg-[#6AAC6F]' : 'bg-[#2A2E37]'
                    }`}
                  >
                    <span
                      className={`absolute top-1 h-5 w-5 rounded-full bg-white transition-transform ${
                        config.bannerTextEnabled ? 'left-6' : 'left-1'
                      }`}
                    />
                  </button>
                </div>
                <input
                  value={config.bannerText ?? ''}
                  onChange={(e) => onConfigChange({ ...config, bannerText: e.target.value })}
                  placeholder="Ej: ¡Dejá tu like y suscribite! · Final Copa"
                  className="h-10 w-full rounded-lg border border-[#23262C] bg-black px-3 text-xs text-white focus:border-[#FFD738] outline-none"
                />
              </section>

              {/* 4. PATROCINADORES (0-6) */}
              <section className="space-y-3 border-t border-[#23262C] pt-5">
                <div className="flex items-center justify-between">
                  <span className="text-sm font-bold text-white">PATROCINADORES ({config.sponsors.length}/6)</span>
                  {config.sponsors.length < 6 && (
                    <label className="inline-flex cursor-pointer items-center gap-1.5 rounded-lg bg-[#58A6D8] px-3 py-1.5 text-[11px] font-bold text-black">
                      <ImagePlus className="h-3.5 w-3.5" />
                      Añadir PNG/JPG/Video
                      <input
                        type="file"
                        accept={MEDIA_ACCEPT}
                        multiple
                        className="hidden"
                        onChange={(e) => handleQuickSponsorUpload(e.target.files)}
                      />
                    </label>
                  )}
                </div>
                {config.sponsors.length > 0 && (
                  <div className="grid grid-cols-3 gap-2">
                    {config.sponsors.map((sp) => (
                      <div key={sp.id} className="relative flex aspect-video items-center justify-center overflow-hidden rounded-lg border border-[#23262C] bg-black p-1">
                        {sp.mediaType === 'video' ? (
                          <video src={sp.dataUrl} muted loop autoPlay playsInline className="max-h-full max-w-full object-contain" />
                        ) : (
                          <img src={sp.dataUrl} alt={sp.name} className="max-h-full max-w-full object-contain" />
                        )}
                        <button
                          onClick={() =>
                            onConfigChange({
                              ...config,
                              sponsors: config.sponsors.filter((i) => i.id !== sp.id),
                            })
                          }
                          className="absolute right-1 top-1 flex h-5 w-5 items-center justify-center rounded-full bg-[#DB3D36] text-white"
                          aria-label="Eliminar patrocinador"
                        >
                          <Trash2 className="h-3 w-3" />
                        </button>
                      </div>
                    ))}
                  </div>
                )}
              </section>
            </div>
          </div>
        </div>
      )}

      {/* Editor rápido de cronómetro */}
      {showTimerModal && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/82 p-4">
          <div className="w-full max-w-xs rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-5 space-y-4">
            <h2 className="text-base font-bold text-white">Editar cronómetro</h2>
            <div className="flex items-center gap-2">
              <input
                value={timerDraftMin}
                onChange={(e) => setTimerDraftMin(e.target.value.replace(/\D/g, '').slice(0, 3))}
                className="font-mono-tabular h-14 w-full rounded-xl border border-[#23262C] bg-black text-center text-2xl font-bold text-white"
                placeholder="MM"
              />
              <span className="text-2xl font-bold text-[#FFD738]">:</span>
              <input
                value={timerDraftSec}
                onChange={(e) => setTimerDraftSec(e.target.value.replace(/\D/g, '').slice(0, 2))}
                className="font-mono-tabular h-14 w-full rounded-xl border border-[#23262C] bg-black text-center text-2xl font-bold text-white"
                placeholder="SS"
              />
            </div>
            <div className="flex gap-2">
              <button onClick={() => setShowTimerModal(false)} className="h-10 flex-1 rounded-lg border border-[#23262C] text-xs text-white">
                Cancelar
              </button>
              <button onClick={saveTimerEditor} className="h-10 flex-1 rounded-lg bg-[#FFD738] text-xs font-bold text-black">
                Aplicar
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Editor rápido de equipo */}
      {showTeamEdit && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/82 p-4">
          <div className="w-full max-w-sm rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-5 space-y-4">
            <h2 className="text-base font-bold text-white">Editar {showTeamEdit === 'home' ? 'equipo local' : 'equipo visitante'}</h2>
            <input
              value={teamNameDraft}
              onChange={(e) => setTeamNameDraft(e.target.value)}
              placeholder="Nombre completo"
              className="h-11 w-full rounded-lg border border-[#23262C] bg-black px-3 text-sm text-white"
            />
            <input
              value={teamShortDraft}
              maxLength={8}
              onChange={(e) => setTeamShortDraft(e.target.value.toUpperCase())}
              placeholder="Sigla (ej: CSDM, CAA)"
              className="font-mono-tabular h-11 w-full rounded-lg border border-[#23262C] bg-black px-3 text-sm text-white uppercase"
            />
            <div className="flex gap-2">
              <button onClick={() => setShowTeamEdit(null)} className="h-10 flex-1 rounded-lg border border-[#23262C] text-xs text-white">
                Cancelar
              </button>
              <button onClick={saveTeamEditor} className="h-10 flex-1 rounded-lg bg-[#FFD738] text-xs font-bold text-black">
                Guardar
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Modal de control remoto en la nube (Firebase 4G/5G) */}
      {showRemoteModal && (
        <CloudRemoteModal
          title="Marcador remoto 4G/5G"
          roomCode={remoteCode}
          active={remoteEnabled}
          busy={cloudBusy}
          error={cloudError}
          onStartRoom={ensureRemoteSession}
          onStopRoom={stopRemoteSession}
          onClose={() => setShowRemoteModal(false)}
        />
      )}
    </div>
  );
}
