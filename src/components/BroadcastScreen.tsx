import { useCallback, useEffect, useRef, useState } from 'react';
import {
  Battery,
  Camera,
  Eye,
  EyeOff,
  Mic,
  MicOff,
  Pause,
  Play,
  Repeat,
  RotateCcw,
  SlidersHorizontal,
  Smartphone,
  Square,
  SwitchCamera,
  Upload,
  Video,
  Wifi,
  WifiOff,
  X,
} from 'lucide-react';
import { MatchConfig, MEGCAM_ARENA_BACKDROP, RecordedItem, ScoreState } from '../types/megcam';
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

interface BroadcastScreenProps {
  config: MatchConfig;
  onConfigChange: (next: MatchConfig) => void;
  onMediaSaved: (item: RecordedItem) => void;
  onExit: () => void;
}

interface TimedChunk {
  blob: Blob;
  atMs: number;
}

const MEDIA_ACCEPT = 'image/png,image/jpeg,image/webp,video/mp4,video/webm,image/*,video/*';

export function BroadcastScreen({ config, onConfigChange, onMediaSaved, onExit }: BroadcastScreenProps) {
  const sport = getSportById(config.sportId);
  const [score, setScore] = useState<ScoreState>(() => createInitialScoreState(config.sportId));
  const [controlsVisible, setControlsVisible] = useState(true);
  const [micMuted, setMicMuted] = useState(false);
  const [micAutoMutedByAd, setMicAutoMutedByAd] = useState(false);
  const [zoom, setZoom] = useState(1);
  const [facingMode, setFacingMode] = useState<'environment' | 'user'>('environment');
  const [cameraActive, setCameraActive] = useState(false);
  const [cameraError, setCameraError] = useState<string | null>(null);
  const [isRecording, setIsRecording] = useState(false);
  const [recordElapsedSec, setRecordElapsedSec] = useState(0);
  const [sponsorIndex, setSponsorIndex] = useState(0);
  const [batteryLevel, setBatteryLevel] = useState<number | null>(null);
  const [isOnline, setIsOnline] = useState(() => navigator.onLine);
  const [toast, setToast] = useState<string | null>(null);
  const [showPausePicker, setShowPausePicker] = useState(false);
  const [showSportExtras, setShowSportExtras] = useState(false);
  const [showTimerModal, setShowTimerModal] = useState(false);
  const [timerDraftMin, setTimerDraftMin] = useState('00');
  const [timerDraftSec, setTimerDraftSec] = useState('00');
  const [showRemoteModal, setShowRemoteModal] = useState(false);
  const [remoteCode, setRemoteCode] = useState<string | null>(null);
  const [replayDuration, setReplayDuration] = useState<5 | 10 | 15>(
    config.highlightSeconds === 20 ? 15 : config.highlightSeconds
  );
  const [isReplaying, setIsReplaying] = useState(false);

  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const videoElRef = useRef<HTMLVideoElement | null>(null);
  const replayVideoElRef = useRef<HTMLVideoElement | null>(null);
  const backdropRef = useRef<HTMLImageElement | null>(null);
  const mediaStreamRef = useRef<MediaStream | null>(null);
  const recorderRef = useRef<MediaRecorder | null>(null);
  const fullChunksRef = useRef<Blob[]>([]);
  const initChunkRef = useRef<Blob | null>(null);
  const rollingChunksRef = useRef<TimedChunk[]>([]);
  const recordStartRef = useRef<number>(0);
  const mimeRef = useRef<string>('video/webm');
  const lastRemoteCmdIdRef = useRef<string | null>(null);
  const prevMicBeforeAdRef = useRef<boolean | null>(null);
  const replayStateRef = useRef<ReplayOverlayState>({ phase: 'idle', progress: 0, seconds: 10, videoEl: null });
  const replayUrlRef = useRef<string | null>(null);
  const goalFlashRef = useRef<GoalFlashState>({ active: false, teamName: '', color: '#FFD738', label: '¡GOL!', progress: 0 });
  const goalFlashStartRef = useRef<number>(0);

  const scoreRef = useRef(score);
  const configRef = useRef(config);
  const zoomRef = useRef(zoom);
  const sponsorIdxRef = useRef(sponsorIndex);

  useEffect(() => { scoreRef.current = score; }, [score]);
  useEffect(() => { configRef.current = config; }, [config]);
  useEffect(() => { zoomRef.current = zoom; }, [zoom]);
  useEffect(() => { sponsorIdxRef.current = sponsorIndex; }, [sponsorIndex]);

  const showNotice = useCallback((msg: string) => {
    setToast(msg);
    setTimeout(() => {
      setToast((prev) => (prev === msg ? null : prev));
    }, 3200);
  }, []);

  // Imagen de respaldo cuando no hay cámara disponible
  useEffect(() => {
    const img = new Image();
    img.src = MEGCAM_ARENA_BACKDROP;
    img.onload = () => { backdropRef.current = img; };
  }, []);

  // Red y batería reales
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

  // Reloj del partido (+ shot clock en básquet)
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

  useEffect(() => {
    if (!isRecording) {
      setRecordElapsedSec(0);
      return;
    }
    const id = window.setInterval(() => {
      setRecordElapsedSec(Math.floor((Date.now() - recordStartRef.current) / 1000));
    }, 500);
    return () => window.clearInterval(id);
  }, [isRecording]);

  // Activar cámara real (con fallback sin bloqueo)
  const startCamera = useCallback(async (mode: 'environment' | 'user' = facingMode) => {
    setCameraError(null);
    mediaStreamRef.current?.getTracks().forEach((t) => t.stop());
    try {
      const stream = await navigator.mediaDevices.getUserMedia({
        video: { facingMode: { ideal: mode }, width: { ideal: 1280 }, height: { ideal: 720 } },
        audio: true,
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
        // Reintento solo video si falló micrófono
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
        setCameraError('Sin acceso a cámara: usando fondo de estadio para probar marcador, pausas y repeticiones.');
      }
    }
  }, [facingMode]);

  useEffect(() => {
    startCamera(facingMode);
    return () => {
      mediaStreamRef.current?.getTracks().forEach((t) => t.stop());
      if (recorderRef.current && recorderRef.current.state !== 'inactive') {
        recorderRef.current.stop();
      }
      if (replayUrlRef.current) {
        URL.revokeObjectURL(replayUrlRef.current);
      }
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  // Aplicar silencio real de micrófono
  useEffect(() => {
    mediaStreamRef.current?.getAudioTracks().forEach((track) => {
      track.enabled = !micMuted;
    });
  }, [micMuted]);

  // Auto-silenciar micrófono al activar una tanda publicitaria / pausa configurada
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
        }
      } else {
        if (prevMicBeforeAdRef.current !== null) {
          setMicMuted(prevMicBeforeAdRef.current);
          prevMicBeforeAdRef.current = null;
        }
        setMicAutoMutedByAd(false);
        showNotice('En vivo · Micrófono restaurado.');
      }
    },
    [config.muteMicOnAdBreak, config.pauseScreens, micMuted, showNotice]
  );

  // Actualizar puntaje con banner flash televisivo (ej: ¡GOL!)
  const handleScoreAction = useCallback(
    (isHome: boolean, delta: number, isWicket = false) => {
      setScore((prev) => applySportScore(configRef.current.sportId, prev, isHome, delta, isWicket));
      if (delta > 0 && !isWicket) {
        const team = isHome ? configRef.current.home : configRef.current.away;
        const label =
          configRef.current.sportId === 'futbol' || configRef.current.sportId === 'futsal' || configRef.current.sportId === 'handball' || configRef.current.sportId === 'hockey'
            ? '¡GOL!'
            : configRef.current.sportId === 'rugby' && delta === 5
            ? '¡TRY!'
            : configRef.current.sportId === 'futbol_americano' && delta === 6
            ? '¡TOUCHDOWN!'
            : `+${delta}`;
        goalFlashRef.current = { active: true, teamName: team.name, color: team.color, label, progress: 0 };
        goalFlashStartRef.current = performance.now();
      }
    },
    []
  );

  // Bucle de composición a 30fps
  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const ctx = canvas.getContext('2d');
    if (!ctx) return;

    let rafId = 0;
    const draw = () => {
      const now = performance.now();
      if (goalFlashRef.current.active) {
        const elapsed = (now - goalFlashStartRef.current) / 2600;
        if (elapsed >= 1) {
          goalFlashRef.current.active = false;
        } else {
          goalFlashRef.current.progress = elapsed;
        }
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
        goalFlashRef.current
      );
      rafId = requestAnimationFrame(draw);
    };
    draw();
    return () => cancelAnimationFrame(rafId);
  }, [cameraActive]);

  // Subir imagen PNG/JPG o Video a una pausa desde la misma pantalla de transmisión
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
    showNotice(`Archivo cargado en Pausa ${pauseId}.`);
  }

  // Remoto Wi-Fi real con código de 6 dígitos
  const ensureRemoteSession = useCallback(async () => {
    if (remoteCode) {
      setShowRemoteModal(true);
      return;
    }
    try {
      const res = await fetch('/api/remote/session', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          sportId: config.sportId,
          sportName: sport.name,
          homeName: config.home.name,
          homeShort: config.home.shortName,
          homeColor: config.home.color,
          awayName: config.away.name,
          awayShort: config.away.shortName,
          awayColor: config.away.color,
          homeScore: score.homeScore,
          awayScore: score.awayScore,
          homeSets: score.homeSets,
          awaySets: score.awaySets,
          homeGames: score.homeGames,
          awayGames: score.awayGames,
          homeDisplay: formatScoreDisplay(config.sportId, score, true),
          awayDisplay: formatScoreDisplay(config.sportId, score, false),
          period: score.period,
          periodLabel: formatPeriodLabel(config.sportId, score),
          timerSeconds: score.timerSeconds,
          timerRunning: score.timerRunning,
          activePauseId: score.activePauseId,
        }),
      });
      if (!res.ok) throw new Error('Error');
      const data = (await res.json()) as { code: string };
      setRemoteCode(data.code);
      setShowRemoteModal(true);
    } catch {
      showNotice('No se pudo crear la sesión remota.');
    }
  }, [config, remoteCode, score, showNotice, sport.name]);

  useEffect(() => {
    if (!remoteCode) return;
    const es = new EventSource(`/api/remote/session/${encodeURIComponent(remoteCode)}/events`);
    es.onmessage = (ev) => {
      try {
        const data = JSON.parse(ev.data) as {
          lastCommand?: { id: string; type: string; team?: 'home' | 'away'; delta?: number; wicket?: boolean; pauseId?: number | null };
        };
        const cmd = data.lastCommand;
        if (!cmd || cmd.id === lastRemoteCmdIdRef.current) return;
        lastRemoteCmdIdRef.current = cmd.id;
        if (cmd.type === 'score') {
          handleScoreAction(cmd.team !== 'away', cmd.delta ?? 1, Boolean(cmd.wicket));
        } else if (cmd.type === 'period') {
          setScore((prev) => ({ ...prev, period: Math.max(1, prev.period + (cmd.delta ?? 1)) }));
        } else if (cmd.type === 'timer_toggle') {
          setScore((prev) => ({ ...prev, timerRunning: !prev.timerRunning }));
        } else if (cmd.type === 'timer_reset') {
          const sp = getSportById(configRef.current.sportId);
          setScore((prev) => ({ ...prev, timerRunning: false, timerSeconds: sp.isCountDown ? sp.defaultDurationSeconds : 0 }));
        } else if (cmd.type === 'pause') {
          selectPauseScreen(cmd.pauseId ?? null);
        }
      } catch {
        // Ignorar
      }
    };
    return () => es.close();
  }, [remoteCode, handleScoreAction, selectPauseScreen]);

  useEffect(() => {
    if (!remoteCode) return;
    fetch(`/api/remote/session/${encodeURIComponent(remoteCode)}`, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        homeScore: score.homeScore,
        awayScore: score.awayScore,
        homeSets: score.homeSets,
        awaySets: score.awaySets,
        homeGames: score.homeGames,
        awayGames: score.awayGames,
        homeDisplay: formatScoreDisplay(config.sportId, score, true),
        awayDisplay: formatScoreDisplay(config.sportId, score, false),
        period: score.period,
        periodLabel: formatPeriodLabel(config.sportId, score),
        timerSeconds: score.timerSeconds,
        timerRunning: score.timerRunning,
        activePauseId: score.activePauseId,
      }),
    }).catch(() => {});
  }, [remoteCode, config.sportId, score]);

  // Grabación real con marcador incrustado y buffer circular para repeticiones
  function toggleRecording() {
    if (!isRecording) {
      const canvas = canvasRef.current;
      if (!canvas) return;
      const canvasStream = canvas.captureStream(30);
      const audioTracks = mediaStreamRef.current?.getAudioTracks() ?? [];
      const combined = new MediaStream([...canvasStream.getVideoTracks(), ...audioTracks]);

      const preferredTypes = ['video/webm;codecs=vp9,opus', 'video/webm;codecs=vp8,opus', 'video/webm', 'video/mp4'];
      const chosenMime = preferredTypes.find((m) => MediaRecorder.isTypeSupported(m)) ?? 'video/webm';
      mimeRef.current = chosenMime;

      fullChunksRef.current = [];
      rollingChunksRef.current = [];
      initChunkRef.current = null;
      recordStartRef.current = Date.now();

      const recorder = new MediaRecorder(combined, { mimeType: chosenMime, videoBitsPerSecond: 3_000_000 });
      recorder.ondataavailable = (ev) => {
        if (ev.data.size === 0) return;
        const now = Date.now();
        if (!initChunkRef.current) initChunkRef.current = ev.data;
        fullChunksRef.current.push(ev.data);
        rollingChunksRef.current.push({ blob: ev.data, atMs: now });
        const keepAfter = now - 25_000;
        rollingChunksRef.current = rollingChunksRef.current.filter((c) => c.atMs >= keepAfter);
      };
      recorder.onstop = async () => {
        const blob = new Blob(fullChunksRef.current, { type: mimeRef.current });
        const durationSeconds = Math.max(1, Math.round((Date.now() - recordStartRef.current) / 1000));
        const item: RecordedItem = {
          id: `vid_${Date.now()}`,
          title: `${configRef.current.home.name} vs ${configRef.current.away.name}`,
          sportName: sport.name,
          isHighlight: false,
          durationSeconds,
          sizeBytes: blob.size,
          createdAt: Date.now(),
          mimeType: mimeRef.current,
        };
        await saveRecordedMedia(item, blob);
        onMediaSaved(item);
        showNotice('Video guardado en la galería.');
      };

      recorder.start(500);
      recorderRef.current = recorder;
      setIsRecording(true);
      showNotice('Grabando con marcador TV y buffer de repetición activo.');
    } else {
      recorderRef.current?.stop();
      recorderRef.current = null;
      setIsRecording(false);
    }
  }

  // Guardar y MOSTRAR repetición (5, 10 o 15 s) con animación profesional "REPETICIÓN"
  async function triggerReplay(seconds: 5 | 10 | 15) {
    if (isReplaying) return;
    if (!isRecording || rollingChunksRef.current.length === 0) {
      showNotice('Tocá Iniciar primero para grabar el buffer de repeticiones.');
      return;
    }

    setReplayDuration(seconds);
    setIsReplaying(true);

    const cutoff = Date.now() - seconds * 1000;
    const recent = rollingChunksRef.current.filter((c) => c.atMs >= cutoff).map((c) => c.blob);
    const parts = initChunkRef.current && !recent.includes(initChunkRef.current)
      ? [initChunkRef.current, ...recent]
      : recent;
    const blob = new Blob(parts, { type: mimeRef.current });

    // 1. Guardar siempre en galería local (IndexedDB)
    const item: RecordedItem = {
      id: `rep_${Date.now()}`,
      title: `Repetición ${seconds}s · ${config.home.shortName} ${formatScoreDisplay(config.sportId, score, true)}-${formatScoreDisplay(config.sportId, score, false)} ${config.away.shortName}`,
      sportName: sport.name,
      isHighlight: true,
      durationSeconds: seconds,
      sizeBytes: blob.size,
      createdAt: Date.now(),
      mimeType: mimeRef.current,
    };
    await saveRecordedMedia(item, blob);
    onMediaSaved(item);

    // 2. Guardar archivo en el dispositivo si está activado
    if (config.autoSaveReplayToDevice) {
      const ext = mimeRef.current.includes('mp4') ? 'mp4' : 'webm';
      const dlUrl = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = dlUrl;
      a.download = `MegCam_Repeticion_${seconds}s_${Date.now()}.${ext}`;
      a.click();
      setTimeout(() => URL.revokeObjectURL(dlUrl), 1500);
    }

    // 3. Animación INTRO "REPETICIÓN" (1.1s)
    const introStart = performance.now();
    await new Promise<void>((resolve) => {
      const step = () => {
        const p = Math.min(1, (performance.now() - introStart) / 1100);
        replayStateRef.current = { phase: 'intro', progress: p, seconds, videoEl: null };
        if (p < 1) requestAnimationFrame(step);
        else resolve();
      };
      step();
    });

    // 4. Reproducir clip dentro de la transmisión en vivo
    if (replayUrlRef.current) URL.revokeObjectURL(replayUrlRef.current);
    const playUrl = URL.createObjectURL(blob);
    replayUrlRef.current = playUrl;

    const rVid = replayVideoElRef.current;
    if (rVid) {
      rVid.src = playUrl;
      rVid.currentTime = 0;
      rVid.muted = true;
      await rVid.play().catch(() => {});
      replayStateRef.current = { phase: 'playing', progress: 0, seconds, videoEl: rVid };

      await new Promise<void>((resolve) => {
        const maxMs = (seconds + 1.5) * 1000;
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
        replayStateRef.current = { phase: 'outro', progress: p, seconds, videoEl: null };
        if (p < 1) requestAnimationFrame(step);
        else resolve();
      };
      step();
    });

    replayStateRef.current = { phase: 'idle', progress: 0, seconds, videoEl: null };
    setIsReplaying(false);
    showNotice(`Repetición de ${seconds} s guardada y reproducida.`);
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

  function handleFlipCamera() {
    const next = facingMode === 'environment' ? 'user' : 'environment';
    setFacingMode(next);
    startCamera(next);
  }

  const actions = getScoreActions(config.sportId);
  const remoteShareUrl = remoteCode ? `${window.location.origin}/?remote=${remoteCode}` : '';

  return (
    <div className="relative h-screen w-screen overflow-hidden bg-black text-white select-none">
      {/* Elementos <video> visibles en layout (1px opacity-0) para que Chrome/Safari/WebView NUNCA congelen el decode */}
      <video ref={videoElRef} playsInline autoPlay muted className="pointer-events-none fixed left-0 top-0 h-px w-px opacity-0" />
      <video ref={replayVideoElRef} playsInline muted className="pointer-events-none fixed left-0 top-0 h-px w-px opacity-0" />

      {/* Canvas principal con cámara, marcador TV, escudos, patrocinadores, pausas y repetición */}
      <canvas
        ref={canvasRef}
        width={1280}
        height={720}
        onClick={() => setControlsVisible((v) => !v)}
        className="h-full w-full object-contain bg-black"
      />

      {toast && (
        <div className="pointer-events-none absolute left-1/2 top-20 z-40 -translate-x-1/2 rounded-xl border border-[#FFD738]/50 bg-black/92 px-4 py-2 text-xs font-semibold text-[#FFD738]">
          {toast}
        </div>
      )}

      {micAutoMutedByAd && (
        <div className="pointer-events-none absolute right-4 top-20 z-30 rounded-lg border border-[#DB3D36]/70 bg-black/90 px-3 py-1.5 text-xs font-bold text-[#DB3D36]">
          Micrófono silenciado por tanda
        </div>
      )}

      {!controlsVisible && (
        <button
          onClick={() => setControlsVisible(true)}
          className="absolute right-4 top-4 z-30 inline-flex h-11 items-center gap-2 rounded-lg border border-white/20 bg-black/80 px-3.5 text-xs font-semibold text-white"
        >
          <Eye className="h-4 w-4 text-[#FFD738]" />
          Mostrar controles
        </button>
      )}

      {controlsVisible && (
        <>
          {/* Barra superior */}
          <div className="absolute inset-x-0 top-0 z-20 flex flex-wrap items-center justify-between gap-2 bg-gradient-to-b from-black/90 via-black/70 to-transparent px-4 py-2.5">
            <div className="flex items-center gap-2">
              <button
                onClick={onExit}
                className="inline-flex h-10 items-center justify-center rounded-lg border border-white/15 bg-black/85 px-3 text-xs font-semibold text-white hover:border-[#FFD738]"
              >
                Salir
              </button>
              <button
                onClick={ensureRemoteSession}
                className="inline-flex h-10 items-center gap-1.5 rounded-lg border border-white/15 bg-black/85 px-3 text-xs font-semibold text-[#FFD738] hover:border-[#FFD738]"
              >
                <Smartphone className="h-4 w-4" />
                {remoteCode ? `Remoto ${remoteCode}` : 'Remoto'}
              </button>
              <button
                onClick={handleFlipCamera}
                className="inline-flex h-10 items-center gap-1.5 rounded-lg border border-white/15 bg-black/85 px-3 text-xs font-semibold text-white hover:border-[#58A6D8]"
                title="Cambiar cámara"
              >
                <SwitchCamera className="h-4 w-4" />
              </button>
              {!cameraActive && (
                <button
                  onClick={() => startCamera(facingMode)}
                  className="inline-flex h-10 items-center gap-1.5 rounded-lg border border-[#58A6D8]/60 bg-black/85 px-3 text-xs font-semibold text-[#58A6D8]"
                >
                  <Camera className="h-4 w-4" />
                  Activar cámara
                </button>
              )}
            </div>

            <div className="flex items-center gap-3 text-xs font-medium">
              {isRecording && (
                <span className="font-mono-tabular inline-flex items-center gap-1.5 text-[#DB3D36] font-bold">
                  <span className="h-2.5 w-2.5 rounded-full bg-[#DB3D36]" />
                  REC {formatTimer(recordElapsedSec)}
                </span>
              )}
              <span className={`inline-flex items-center gap-1 ${isOnline ? 'text-[#6AAC6F]' : 'text-[#DB3D36]'}`}>
                {isOnline ? <Wifi className="h-4 w-4" /> : <WifiOff className="h-4 w-4" />}
              </span>
              {batteryLevel !== null && (
                <span className="font-mono-tabular inline-flex items-center gap-1 text-white">
                  <Battery className="h-4 w-4 text-[#FFD738]" />
                  {batteryLevel}%
                </span>
              )}
              <button
                onClick={() => setControlsVisible(false)}
                className="inline-flex h-10 w-10 items-center justify-center rounded-lg border border-white/15 bg-black/85 text-white"
                aria-label="Ocultar controles"
              >
                <EyeOff className="h-4 w-4" />
              </button>
            </div>
          </div>

          {cameraError && (
            <div className="pointer-events-none absolute left-4 top-16 z-20 max-w-sm rounded-lg border border-[#58A6D8]/40 bg-black/85 px-3 py-1.5 text-[11px] text-[#D1D5DB]">
              {cameraError}
            </div>
          )}

          {/* Panel inferior con marcador +/- bien visible, repetición 5/10/15s, tanda publicitaria y cámara */}
          <div className="absolute inset-x-0 bottom-0 z-20 border-t border-[#23262C] bg-black/92 px-3 py-2.5 backdrop-blur-md space-y-2">
            {/* Fila 1: Goles / Puntos grandes y claros */}
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex flex-wrap items-center gap-2">
                {/* Local */}
                <div className="flex items-center gap-1 rounded-xl border border-[#23262C] bg-[#0C0D0F] p-1">
                  <span className="px-2 font-display text-sm font-bold" style={{ color: config.home.color }}>
                    {config.home.shortName}
                  </span>
                  <span className="font-mono-tabular px-2 text-lg font-bold text-white">
                    {formatScoreDisplay(config.sportId, score, true)}
                  </span>
                  {actions.map((act) => (
                    <button
                      key={`lh-${act.label}`}
                      onClick={() => handleScoreAction(true, act.delta, Boolean(act.isWicket))}
                      className="h-10 min-w-[42px] rounded-lg px-2.5 text-xs font-bold transition-transform active:scale-95"
                      style={{
                        backgroundColor: act.delta < 0 ? '#1F232B' : config.home.color,
                        color: act.delta < 0 ? '#FFFFFF' : '#000000',
                      }}
                    >
                      {act.label}
                    </button>
                  ))}
                </div>

                {/* Visitante */}
                <div className="flex items-center gap-1 rounded-xl border border-[#23262C] bg-[#0C0D0F] p-1">
                  <span className="px-2 font-display text-sm font-bold" style={{ color: config.away.color }}>
                    {config.away.shortName}
                  </span>
                  <span className="font-mono-tabular px-2 text-lg font-bold text-white">
                    {formatScoreDisplay(config.sportId, score, false)}
                  </span>
                  {actions.map((act) => (
                    <button
                      key={`la-${act.label}`}
                      onClick={() => handleScoreAction(false, act.delta, Boolean(act.isWicket))}
                      className="h-10 min-w-[42px] rounded-lg px-2.5 text-xs font-bold transition-transform active:scale-95"
                      style={{
                        backgroundColor: act.delta < 0 ? '#1F232B' : config.away.color,
                        color: '#FFFFFF',
                      }}
                    >
                      {act.label}
                    </button>
                  ))}
                </div>
              </div>

              {/* Período, reloj y detalles del deporte */}
              <div className="flex items-center gap-1.5">
                <button
                  onClick={() =>
                    setScore((prev) =>
                      sport.usesInnings
                        ? prev.isTopInning
                          ? { ...prev, isTopInning: false }
                          : { ...prev, isTopInning: true, period: prev.period + 1 }
                        : { ...prev, period: prev.period + 1 }
                    )
                  }
                  className="h-10 rounded-lg border border-[#23262C] bg-[#14161A] px-3 text-xs font-semibold text-[#58A6D8]"
                >
                  {formatPeriodLabel(config.sportId, score)} +
                </button>

                <button
                  onClick={() => setShowSportExtras(true)}
                  className="inline-flex h-10 items-center gap-1.5 rounded-lg border border-[#23262C] bg-[#14161A] px-3 text-xs font-semibold text-white hover:border-[#FFD738]"
                  title="Ajustes del deporte"
                >
                  <SlidersHorizontal className="h-3.5 w-3.5 text-[#FFD738]" />
                  Más
                </button>

                <div className="flex items-center gap-1 rounded-lg border border-[#23262C] bg-[#14161A] p-1">
                  <button
                    onClick={() => setScore((prev) => ({ ...prev, timerRunning: !prev.timerRunning }))}
                    className="inline-flex h-8 w-8 items-center justify-center rounded-md bg-[#FFD738] text-black"
                    aria-label="Iniciar o pausar reloj"
                  >
                    {score.timerRunning ? <Pause className="h-4 w-4" /> : <Play className="h-4 w-4" />}
                  </button>
                  <button
                    onClick={openTimerEditor}
                    className="font-mono-tabular h-8 px-2 text-sm font-bold text-white"
                  >
                    {formatTimer(score.timerSeconds)}
                  </button>
                  <button
                    onClick={() =>
                      setScore((prev) => ({
                        ...prev,
                        timerRunning: false,
                        timerSeconds: sport.isCountDown ? sport.defaultDurationSeconds : 0,
                      }))
                    }
                    className="inline-flex h-8 w-8 items-center justify-center rounded-md text-[#9CA3AF] hover:text-white"
                    aria-label="Reiniciar reloj"
                  >
                    <RotateCcw className="h-4 w-4" />
                  </button>
                </div>
              </div>
            </div>

            {/* Fila 2: Repetición 5/10/15s, Tandas publicitarias, Zoom, Mic y REC */}
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex flex-wrap items-center gap-1.5">
                <div className="flex items-center gap-1 rounded-lg border border-[#23262C] bg-[#0C0D0F] p-1">
                  <span className="inline-flex items-center gap-1 px-2 text-xs font-semibold text-[#6AAC6F]">
                    <Repeat className="h-3.5 w-3.5" />
                    Repetición:
                  </span>
                  {([5, 10, 15] as const).map((sec) => (
                    <button
                      key={`rep-${sec}`}
                      disabled={isReplaying}
                      onClick={() => triggerReplay(sec)}
                      className={`h-9 rounded-md px-3 text-xs font-bold tabular-nums transition-colors ${
                        replayDuration === sec
                          ? 'bg-[#6AAC6F] text-black'
                          : 'bg-[#14161A] text-white hover:bg-[#6AAC6F]/25'
                      } disabled:opacity-50`}
                    >
                      {sec}s
                    </button>
                  ))}
                </div>

                <button
                  onClick={() => setShowPausePicker(true)}
                  className={`h-10 rounded-lg px-3.5 text-xs font-bold ${
                    score.activePauseId !== null
                      ? 'bg-[#FFD738] text-black'
                      : 'border border-[#23262C] bg-[#14161A] text-white hover:border-[#FFD738]'
                  }`}
                >
                  {score.activePauseId !== null ? `Tanda / Pausa ${score.activePauseId}` : 'Tandas / Pausas'}
                </button>

                <div className="hidden md:flex items-center gap-2 rounded-lg border border-[#23262C] bg-[#14161A] px-3 h-10">
                  <span className="text-[11px] text-[#9CA3AF] font-mono-tabular">Zoom {zoom.toFixed(1)}x</span>
                  <input
                    type="range"
                    min={1}
                    max={3}
                    step={0.1}
                    value={zoom}
                    onChange={(e) => setZoom(parseFloat(e.target.value))}
                    className="meg-slider w-20"
                  />
                </div>
              </div>

              <div className="flex items-center gap-2">
                <button
                  onClick={() => {
                    prevMicBeforeAdRef.current = null;
                    setMicAutoMutedByAd(false);
                    setMicMuted((m) => !m);
                  }}
                  className={`inline-flex h-10 items-center gap-1.5 rounded-lg border px-3 text-xs font-semibold ${
                    micMuted ? 'border-[#DB3D36] bg-[#DB3D36]/20 text-[#DB3D36]' : 'border-[#23262C] bg-[#14161A] text-white'
                  }`}
                >
                  {micMuted ? <MicOff className="h-4 w-4" /> : <Mic className="h-4 w-4" />}
                  {micMuted ? 'Mic OFF' : 'Mic ON'}
                </button>

                <button
                  onClick={toggleRecording}
                  className={`inline-flex h-10 items-center gap-2 rounded-lg px-5 text-sm font-bold ${
                    isRecording ? 'bg-[#DB3D36] text-white' : 'bg-[#FFD738] text-black'
                  }`}
                >
                  {isRecording ? <Square className="h-4 w-4 fill-current" /> : <Video className="h-4 w-4" />}
                  {isRecording ? 'Detener' : 'Iniciar'}
                </button>
              </div>
            </div>
          </div>
        </>
      )}

      {/* Modal de Tandas publicitarias y pausas (con carga rápida de PNG/JPG/Video) */}
      {showPausePicker && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/82 p-4">
          <div className="w-full max-w-2xl rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-5">
            <div className="flex items-center justify-between mb-4">
              <div>
                <h2 className="text-base font-semibold text-white">Tandas publicitarias y pausas</h2>
                <p className="text-xs text-[#9CA3AF]">
                  Podés subir imágenes PNG/JPG o videos MP4/WebM. Al activar una tanda, el micrófono se silencia automáticamente.
                </p>
              </div>
              <button onClick={() => setShowPausePicker(false)} className="text-[#9CA3AF] hover:text-white">
                <X className="h-5 w-5" />
              </button>
            </div>
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <button
                onClick={() => {
                  selectPauseScreen(null);
                  setShowPausePicker(false);
                }}
                className={`rounded-xl border p-4 text-left sm:col-span-2 ${
                  score.activePauseId === null ? 'border-[#6AAC6F] bg-[#6AAC6F]/15' : 'border-[#23262C] bg-[#14161A]'
                }`}
              >
                <p className="text-sm font-bold text-[#6AAC6F]">Volver en vivo (restaurar micrófono)</p>
                <p className="text-xs text-[#9CA3AF]">Muestra cámara, marcador TV y audio normal.</p>
              </button>
              {config.pauseScreens.map((ps) => (
                <div
                  key={ps.id}
                  className={`rounded-xl border p-3.5 space-y-2.5 ${
                    score.activePauseId === ps.id ? 'border-[#FFD738] bg-[#FFD738]/12' : 'border-[#23262C] bg-[#14161A]'
                  }`}
                >
                  <button
                    onClick={() => {
                      selectPauseScreen(ps.id);
                      setShowPausePicker(false);
                    }}
                    className="w-full text-left"
                  >
                    <p className="text-sm font-bold text-white">{ps.title || `Pausa ${ps.id}`}</p>
                    <p className="text-xs text-[#9CA3AF] truncate">
                      {ps.mediaType === 'video' ? 'Video cargado' : ps.imageDataUrl ? 'Imagen cargada' : ps.subtitle}
                    </p>
                  </button>
                  <label className="inline-flex h-8 w-full cursor-pointer items-center justify-center gap-1.5 rounded-lg border border-[#23262C] bg-black text-[11px] font-semibold text-[#58A6D8] hover:border-[#58A6D8]">
                    <Upload className="h-3 w-3" />
                    Subir PNG / JPG / Video
                    <input
                      type="file"
                      accept={MEDIA_ACCEPT}
                      className="hidden"
                      onChange={(e) => handleQuickPauseUpload(ps.id, e.target.files?.[0])}
                    />
                  </label>
                </div>
              ))}
            </div>
          </div>
        </div>
      )}

      {/* Controles extra por deporte (adición en fútbol, 24s y faltas en básquet, B-S-O y bases en béisbol, etc.) */}
      {showSportExtras && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/82 p-4">
          <div className="w-full max-w-md rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-5 space-y-4">
            <div className="flex items-center justify-between">
              <h2 className="text-base font-semibold text-white">Controles de {sport.name}</h2>
              <button onClick={() => setShowSportExtras(false)} className="text-[#9CA3AF] hover:text-white">
                <X className="h-5 w-5" />
              </button>
            </div>

            {config.sportId === 'futbol' && (
              <div className="flex items-center justify-between rounded-xl border border-[#23262C] bg-[#14161A] p-3">
                <span className="text-sm text-white">Tiempo adicionado: +{score.addedTimeMinutes}&apos;</span>
                <div className="flex gap-1.5">
                  <button
                    onClick={() => setScore((p) => ({ ...p, addedTimeMinutes: Math.max(0, p.addedTimeMinutes - 1) }))}
                    className="h-9 w-9 rounded-lg bg-[#262A32] font-bold text-white"
                  >
                    -
                  </button>
                  <button
                    onClick={() => setScore((p) => ({ ...p, addedTimeMinutes: p.addedTimeMinutes + 1 }))}
                    className="h-9 w-9 rounded-lg bg-[#6AAC6F] font-bold text-black"
                  >
                    +
                  </button>
                </div>
              </div>
            )}

            {sport.usesShotClock && (
              <div className="space-y-2 rounded-xl border border-[#23262C] bg-[#14161A] p-3">
                <div className="flex items-center justify-between">
                  <span className="text-sm text-white">Reloj de posesión: {score.shotClockSeconds}s</span>
                  <div className="flex gap-1.5">
                    <button onClick={() => setScore((p) => ({ ...p, shotClockSeconds: 24 }))} className="h-9 rounded-lg bg-[#FFD738] px-3 text-xs font-bold text-black">24s</button>
                    <button onClick={() => setScore((p) => ({ ...p, shotClockSeconds: 14 }))} className="h-9 rounded-lg bg-[#58A6D8] px-3 text-xs font-bold text-black">14s</button>
                  </div>
                </div>
                <div className="flex justify-between gap-2 text-xs">
                  <button onClick={() => setScore((p) => ({ ...p, homeFouls: p.homeFouls + 1 }))} className="h-9 flex-1 rounded-lg bg-[#262A32] text-white">
                    Falta {config.home.shortName} ({score.homeFouls})
                  </button>
                  <button onClick={() => setScore((p) => ({ ...p, awayFouls: p.awayFouls + 1 }))} className="h-9 flex-1 rounded-lg bg-[#262A32] text-white">
                    Falta {config.away.shortName} ({score.awayFouls})
                  </button>
                </div>
              </div>
            )}

            {sport.usesInnings && (
              <div className="space-y-3 rounded-xl border border-[#23262C] bg-[#14161A] p-3">
                <div className="flex gap-2">
                  <button onClick={() => setScore((p) => ({ ...p, balls: (p.balls + 1) % 4 }))} className="h-10 flex-1 rounded-lg bg-[#262A32] text-xs font-bold text-white">Bolas: {score.balls}</button>
                  <button onClick={() => setScore((p) => ({ ...p, strikes: (p.strikes + 1) % 3 }))} className="h-10 flex-1 rounded-lg bg-[#262A32] text-xs font-bold text-white">Strikes: {score.strikes}</button>
                  <button onClick={() => setScore((p) => ({ ...p, outs: (p.outs + 1) % 3 }))} className="h-10 flex-1 rounded-lg bg-[#DB3D36] text-xs font-bold text-white">Outs: {score.outs}</button>
                </div>
                <div className="flex gap-2">
                  {(['1B', '2B', '3B'] as const).map((lbl, idx) => (
                    <button
                      key={lbl}
                      onClick={() =>
                        setScore((p) => {
                          const next: [boolean, boolean, boolean] = [...p.bases] as [boolean, boolean, boolean];
                          next[idx] = !next[idx];
                          return { ...p, bases: next };
                        })
                      }
                      className={`h-10 flex-1 rounded-lg text-xs font-bold ${
                        score.bases[idx] ? 'bg-[#FFD738] text-black' : 'bg-black text-[#9CA3AF] border border-[#23262C]'
                      }`}
                    >
                      {lbl}
                    </button>
                  ))}
                </div>
              </div>
            )}

            {sport.usesDownDistance && (
              <div className="flex items-center justify-between gap-2 rounded-xl border border-[#23262C] bg-[#14161A] p-3">
                <button onClick={() => setScore((p) => ({ ...p, down: (p.down % 4) + 1 }))} className="h-10 flex-1 rounded-lg bg-[#FFD738] text-xs font-bold text-black">
                  Down: {score.down}º
                </button>
                <button onClick={() => setScore((p) => ({ ...p, distance: p.distance === 10 ? 5 : p.distance === 5 ? 1 : 10 }))} className="h-10 flex-1 rounded-lg bg-[#58A6D8] text-xs font-bold text-black">
                  Yardas: {score.distance}
                </button>
                <button onClick={() => setScore((p) => ({ ...p, possession: p.possession === 'home' ? 'away' : 'home' }))} className="h-10 flex-1 rounded-lg bg-[#262A32] text-xs font-bold text-white">
                  Posesión: {pName(config, score.possession)}
                </button>
              </div>
            )}

            {(sport.usesGames || sport.usesSets) && (
              <div className="flex gap-2">
                <button
                  onClick={() => setScore((p) => ({ ...p, possession: p.possession === 'home' ? 'away' : 'home' }))}
                  className="h-10 flex-1 rounded-lg bg-[#FFD738] text-xs font-bold text-black"
                >
                  Cambiar saque ({pName(config, score.possession)})
                </button>
                <button
                  onClick={() => setScore((p) => ({ ...p, homeSets: p.homeSets + 1 }))}
                  className="h-10 rounded-lg bg-[#262A32] px-3 text-xs font-bold text-white"
                >
                  +Set {config.home.shortName}
                </button>
                <button
                  onClick={() => setScore((p) => ({ ...p, awaySets: p.awaySets + 1 }))}
                  className="h-10 rounded-lg bg-[#262A32] px-3 text-xs font-bold text-white"
                >
                  +Set {config.away.shortName}
                </button>
              </div>
            )}

            <button
              onClick={() => setShowSportExtras(false)}
              className="h-11 w-full rounded-lg bg-[#FFD738] text-sm font-bold text-black"
            >
              Listo
            </button>
          </div>
        </div>
      )}

      {/* Editor de cronómetro */}
      {showTimerModal && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/82 p-4">
          <div className="w-full max-w-xs rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-5">
            <h2 className="text-base font-semibold text-white">Editar cronómetro</h2>
            <div className="mt-4 flex items-center gap-2">
              <input
                value={timerDraftMin}
                onChange={(e) => setTimerDraftMin(e.target.value.replace(/\D/g, '').slice(0, 3))}
                className="font-mono-tabular h-12 w-full rounded-lg border border-[#23262C] bg-[#14161A] text-center text-xl font-bold text-white"
                placeholder="MM"
              />
              <span className="text-xl font-bold text-[#FFD738]">:</span>
              <input
                value={timerDraftSec}
                onChange={(e) => setTimerDraftSec(e.target.value.replace(/\D/g, '').slice(0, 2))}
                className="font-mono-tabular h-12 w-full rounded-lg border border-[#23262C] bg-[#14161A] text-center text-xl font-bold text-white"
                placeholder="SS"
              />
            </div>
            <div className="mt-4 flex gap-2">
              <button onClick={() => setShowTimerModal(false)} className="h-11 flex-1 rounded-lg border border-[#23262C] text-sm font-semibold text-white">
                Cancelar
              </button>
              <button onClick={saveTimerEditor} className="h-11 flex-1 rounded-lg bg-[#FFD738] text-sm font-bold text-black">
                Guardar
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Marcador remoto */}
      {showRemoteModal && remoteCode && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/82 p-4">
          <div className="w-full max-w-md rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-6">
            <div className="flex items-center justify-between">
              <h2 className="text-lg font-semibold text-white">Marcador remoto por red</h2>
              <button onClick={() => setShowRemoteModal(false)} className="text-[#9CA3AF] hover:text-white">
                <X className="h-5 w-5" />
              </button>
            </div>
            <p className="mt-2 text-sm text-[#9CA3AF]">
              Abrí este enlace en un segundo celular y usá el código de acceso para controlar el marcador en vivo:
            </p>
            <div className="font-mono-tabular my-4 rounded-xl border border-[#FFD738]/40 bg-black py-4 text-center text-4xl font-bold tracking-[0.25em] text-[#FFD738]">
              {remoteCode}
            </div>
            <p className="break-all rounded-lg border border-[#23262C] bg-[#14161A] px-3 py-2 font-mono text-xs text-[#58A6D8]">
              {remoteShareUrl}
            </p>
            <button
              onClick={() => {
                navigator.clipboard?.writeText(remoteShareUrl).catch(() => {});
                showNotice('Enlace remoto copiado.');
              }}
              className="mt-4 h-11 w-full rounded-lg bg-[#FFD738] text-sm font-bold text-black"
            >
              Copiar enlace remoto
            </button>
          </div>
        </div>
      )}
    </div>
  );
}

function pName(config: MatchConfig, possession: 'home' | 'away') {
  return possession === 'home' ? config.home.shortName : config.away.shortName;
}
