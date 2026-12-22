import { useCallback, useEffect, useRef, useState } from 'react';
import {
  Battery,
  Bolt,
  Camera,
  Eye,
  EyeOff,
  Mic,
  MicOff,
  Pause,
  Play,
  RotateCcw,
  Smartphone,
  Square,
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
import { drawBroadcastFrame } from '../lib/overlayCanvas';
import { saveRecordedMedia } from '../lib/secureStorage';

interface BroadcastScreenProps {
  config: MatchConfig;
  onMediaSaved: (item: RecordedItem) => void;
  onExit: () => void;
}

interface TimedChunk {
  blob: Blob;
  atMs: number;
}

export function BroadcastScreen({ config, onMediaSaved, onExit }: BroadcastScreenProps) {
  const sport = getSportById(config.sportId);
  const [score, setScore] = useState<ScoreState>(() => createInitialScoreState(config.sportId));
  const [controlsVisible, setControlsVisible] = useState(true);
  const [micMuted, setMicMuted] = useState(false);
  const [zoom, setZoom] = useState(1);
  const [cameraActive, setCameraActive] = useState(false);
  const [cameraError, setCameraError] = useState<string | null>(null);
  const [isRecording, setIsRecording] = useState(false);
  const [recordElapsedSec, setRecordElapsedSec] = useState(0);
  const [sponsorIndex, setSponsorIndex] = useState(0);
  const [batteryLevel, setBatteryLevel] = useState<number | null>(null);
  const [isOnline, setIsOnline] = useState(() => navigator.onLine);
  const [toast, setToast] = useState<string | null>(null);
  const [showPausePicker, setShowPausePicker] = useState(false);
  const [showTimerModal, setShowTimerModal] = useState(false);
  const [timerDraftMin, setTimerDraftMin] = useState('00');
  const [timerDraftSec, setTimerDraftSec] = useState('00');
  const [showRemoteModal, setShowRemoteModal] = useState(false);
  const [remoteCode, setRemoteCode] = useState<string | null>(null);

  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const videoElRef = useRef<HTMLVideoElement | null>(null);
  const backdropRef = useRef<HTMLImageElement | null>(null);
  const mediaStreamRef = useRef<MediaStream | null>(null);
  const recorderRef = useRef<MediaRecorder | null>(null);
  const fullChunksRef = useRef<Blob[]>([]);
  const initChunkRef = useRef<Blob | null>(null);
  const rollingChunksRef = useRef<TimedChunk[]>([]);
  const recordStartRef = useRef<number>(0);
  const mimeRef = useRef<string>('video/webm');
  const lastRemoteCmdIdRef = useRef<string | null>(null);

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
    }, 3000);
  }, []);

  // Imagen de respaldo si no hay cámara disponible o permiso denegado
  useEffect(() => {
    const img = new Image();
    img.src = MEGCAM_ARENA_BACKDROP;
    img.onload = () => { backdropRef.current = img; };
  }, []);

  // Estado real de red y batería
  useEffect(() => {
    const onOnline = () => {
      setIsOnline(true);
      showNotice('Conexión recuperada.');
    };
    const onOffline = () => {
      setIsOnline(false);
      showNotice('Sin internet: la grabación local continúa sin cerrarse.');
    };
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

  // Rotación de patrocinadores cada 8 segundos
  useEffect(() => {
    if (config.sponsors.length <= 1) return;
    const id = window.setInterval(() => {
      setSponsorIndex((prev) => (prev + 1) % config.sponsors.length);
    }, 8000);
    return () => window.clearInterval(id);
  }, [config.sponsors.length]);

  // Cronómetro del partido
  useEffect(() => {
    if (!score.timerRunning) return;
    const id = window.setInterval(() => {
      setScore((prev) => {
        if (!prev.timerRunning) return prev;
        const next = sport.isCountDown ? Math.max(0, prev.timerSeconds - 1) : prev.timerSeconds + 1;
        return { ...prev, timerSeconds: next, timerRunning: sport.isCountDown && next === 0 ? false : true };
      });
    }, 1000);
    return () => window.clearInterval(id);
  }, [score.timerRunning, sport.isCountDown]);

  // Tiempo de grabación activa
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

  // Activar cámara y micrófono reales
  const startCamera = useCallback(async () => {
    setCameraError(null);
    try {
      const stream = await navigator.mediaDevices.getUserMedia({
        video: { facingMode: 'environment', width: { ideal: 1280 }, height: { ideal: 720 } },
        audio: true,
      });
      mediaStreamRef.current = stream;
      if (videoElRef.current) {
        videoElRef.current.srcObject = stream;
        await videoElRef.current.play();
      }
      setCameraActive(true);
    } catch {
      setCameraActive(false);
      setCameraError('Sin acceso a cámara: podés probar el marcador y grabar con el fondo de estadio.');
    }
  }, []);

  useEffect(() => {
    startCamera();
    return () => {
      mediaStreamRef.current?.getTracks().forEach((t) => t.stop());
      if (recorderRef.current && recorderRef.current.state !== 'inactive') {
        recorderRef.current.stop();
      }
    };
  }, [startCamera]);

  // Silenciar/activar micrófono real
  useEffect(() => {
    mediaStreamRef.current?.getAudioTracks().forEach((track) => {
      track.enabled = !micMuted;
    });
  }, [micMuted]);

  // Bucle de composición a 30 fps sobre <canvas> (incrusta marcador, escudos, patrocinadores y pausas)
  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const ctx = canvas.getContext('2d');
    if (!ctx) return;

    let rafId = 0;
    const draw = () => {
      const vid = videoElRef.current;
      const src = cameraActive && vid && vid.readyState >= 2 ? vid : backdropRef.current;
      drawBroadcastFrame(
        ctx,
        canvas.width,
        canvas.height,
        configRef.current,
        scoreRef.current,
        src,
        zoomRef.current,
        sponsorIdxRef.current
      );
      rafId = requestAnimationFrame(draw);
    };
    draw();
    return () => cancelAnimationFrame(rafId);
  }, [cameraActive]);

  // Sesión remota real en Express (SSE) con código de 6 dígitos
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
      if (!res.ok) throw new Error('Error de red');
      const data = (await res.json()) as { code: string };
      setRemoteCode(data.code);
      setShowRemoteModal(true);
    } catch {
      showNotice('No se pudo crear la sesión remota.');
    }
  }, [config, remoteCode, score, showNotice, sport.name]);

  // Escuchar comandos remotos desde el segundo celular
  useEffect(() => {
    if (!remoteCode) return;
    const es = new EventSource(`/api/remote/session/${encodeURIComponent(remoteCode)}/events`);
    es.onmessage = (ev) => {
      try {
        const data = JSON.parse(ev.data) as {
          lastCommand?: {
            id: string;
            type: string;
            team?: 'home' | 'away';
            delta?: number;
            wicket?: boolean;
            pauseId?: number | null;
          };
        };
        const cmd = data.lastCommand;
        if (!cmd || cmd.id === lastRemoteCmdIdRef.current) return;
        lastRemoteCmdIdRef.current = cmd.id;
        if (cmd.type === 'score') {
          setScore((prev) =>
            applySportScore(configRef.current.sportId, prev, cmd.team !== 'away', cmd.delta ?? 1, Boolean(cmd.wicket))
          );
        } else if (cmd.type === 'period') {
          setScore((prev) => ({ ...prev, period: Math.max(1, prev.period + (cmd.delta ?? 1)) }));
        } else if (cmd.type === 'timer_toggle') {
          setScore((prev) => ({ ...prev, timerRunning: !prev.timerRunning }));
        } else if (cmd.type === 'timer_reset') {
          const sp = getSportById(configRef.current.sportId);
          setScore((prev) => ({
            ...prev,
            timerRunning: false,
            timerSeconds: sp.isCountDown ? sp.defaultDurationSeconds : 0,
          }));
        } else if (cmd.type === 'pause') {
          setScore((prev) => ({ ...prev, activePauseId: cmd.pauseId ?? null }));
        }
      } catch {
        // Ignorar
      }
    };
    return () => es.close();
  }, [remoteCode]);

  // Sincronizar cambios del marcador hacia el servidor remoto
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

  // Iniciar / detener grabación real con marcador incrustado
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

      const recorder = new MediaRecorder(combined, { mimeType: chosenMime, videoBitsPerSecond: 2_800_000 });
      recorder.ondataavailable = (ev) => {
        if (ev.data.size === 0) return;
        const now = Date.now();
        if (!initChunkRef.current) initChunkRef.current = ev.data;
        fullChunksRef.current.push(ev.data);
        rollingChunksRef.current.push({ blob: ev.data, atMs: now });
        const keepAfter = now - (configRef.current.highlightSeconds + 4) * 1000;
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

      recorder.start(1000);
      recorderRef.current = recorder;
      setIsRecording(true);
      showNotice(
        config.destination === 'solo_grabar'
          ? 'Grabando con marcador incrustado.'
          : 'Grabación local activa (para emisión RTMP nativa usá el APK con RootEncoder).'
      );
    } else {
      recorderRef.current?.stop();
      recorderRef.current = null;
      setIsRecording(false);
    }
  }

  // Guardar highlight real desde el buffer circular de los últimos 5/10/15/20 s
  async function handleSaveHighlight() {
    if (!isRecording || rollingChunksRef.current.length === 0) {
      showNotice('Iniciá la grabación para guardar highlights.');
      return;
    }
    const cutoff = Date.now() - config.highlightSeconds * 1000;
    const recent = rollingChunksRef.current.filter((c) => c.atMs >= cutoff).map((c) => c.blob);
    const parts = initChunkRef.current && !recent.includes(initChunkRef.current)
      ? [initChunkRef.current, ...recent]
      : recent;
    const blob = new Blob(parts, { type: mimeRef.current });
    const item: RecordedItem = {
      id: `hl_${Date.now()}`,
      title: `Highlight ${config.home.shortName} ${formatScoreDisplay(config.sportId, score, true)}-${formatScoreDisplay(config.sportId, score, false)} ${config.away.shortName}`,
      sportName: sport.name,
      isHighlight: true,
      durationSeconds: config.highlightSeconds,
      sizeBytes: blob.size,
      createdAt: Date.now(),
      mimeType: mimeRef.current,
    };
    await saveRecordedMedia(item, blob);
    onMediaSaved(item);
    showNotice(`Highlight de ${config.highlightSeconds} s guardado.`);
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

  const actions = getScoreActions(config.sportId);
  const remoteShareUrl = remoteCode ? `${window.location.origin}/?remote=${remoteCode}` : '';

  return (
    <div className="relative h-screen w-screen overflow-hidden bg-black text-white select-none">
      {/* Video oculto alimentando el canvas */}
      <video ref={videoElRef} playsInline muted className="hidden" />

      {/* Canvas principal en pantalla completa con todo incrustado */}
      <canvas
        ref={canvasRef}
        width={1280}
        height={720}
        onClick={() => setControlsVisible((v) => !v)}
        className="h-full w-full object-contain bg-black"
      />

      {/* Aviso breve */}
      {toast && (
        <div className="pointer-events-none absolute left-1/2 top-20 z-40 -translate-x-1/2 rounded-xl border border-[#FFD738]/50 bg-black/90 px-4 py-2 text-xs font-medium text-[#FFD738]">
          {toast}
        </div>
      )}

      {/* Botón flotante para volver a mostrar controles cuando están ocultos */}
      {!controlsVisible && (
        <button
          onClick={() => setControlsVisible(true)}
          className="absolute right-4 top-4 z-30 inline-flex h-11 items-center gap-2 rounded-lg border border-white/20 bg-black/75 px-3 text-xs font-semibold text-white"
        >
          <Eye className="h-4 w-4 text-[#FFD738]" />
          Mostrar controles
        </button>
      )}

      {controlsVisible && (
        <>
          {/* Barra superior */}
          <div className="absolute inset-x-0 top-0 z-20 flex items-center justify-between gap-3 bg-gradient-to-b from-black/90 via-black/70 to-transparent px-4 py-3">
            <div className="flex items-center gap-2">
              <button
                onClick={onExit}
                className="inline-flex h-11 items-center justify-center rounded-lg border border-white/15 bg-black/80 px-3.5 text-xs font-semibold text-white hover:border-[#FFD738]"
              >
                Salir
              </button>
              <button
                onClick={ensureRemoteSession}
                className="inline-flex h-11 items-center gap-1.5 rounded-lg border border-white/15 bg-black/80 px-3.5 text-xs font-semibold text-[#FFD738] hover:border-[#FFD738]"
              >
                <Smartphone className="h-4 w-4" />
                {remoteCode ? `Remoto ${remoteCode}` : 'Remoto Wi-Fi'}
              </button>
              {!cameraActive && (
                <button
                  onClick={startCamera}
                  className="inline-flex h-11 items-center gap-1.5 rounded-lg border border-[#58A6D8]/50 bg-black/80 px-3 text-xs font-semibold text-[#58A6D8]"
                >
                  <Camera className="h-4 w-4" />
                  Reintentar cámara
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
                <span className="hidden sm:inline">{isOnline ? 'En línea' : 'Sin red'}</span>
              </span>
              {batteryLevel !== null && (
                <span className="font-mono-tabular inline-flex items-center gap-1 text-white">
                  <Battery className="h-4 w-4 text-[#FFD738]" />
                  {batteryLevel}%
                </span>
              )}
              <button
                onClick={() => setControlsVisible(false)}
                className="inline-flex h-11 w-11 items-center justify-center rounded-lg border border-white/15 bg-black/80 text-white"
                aria-label="Ocultar controles"
              >
                <EyeOff className="h-4 w-4" />
              </button>
            </div>
          </div>

          {cameraError && (
            <div className="pointer-events-none absolute left-4 bottom-28 z-20 max-w-sm rounded-lg border border-[#58A6D8]/40 bg-black/85 px-3 py-2 text-[11px] text-[#D1D5DB]">
              {cameraError}
            </div>
          )}

          {/* Panel de controles grandes inferior */}
          <div className="absolute inset-x-0 bottom-0 z-20 bg-black/88 border-t border-[#23262C] px-3 py-2.5 backdrop-blur-md">
            <div className="flex flex-wrap items-center justify-between gap-2">
              {/* Marcador local y visitante según deporte */}
              <div className="flex flex-wrap items-center gap-1.5">
                <div className="flex items-center gap-1 rounded-xl border border-[#23262C] bg-[#0C0D0F] p-1">
                  <span className="px-2 text-xs font-bold" style={{ color: config.home.color }}>
                    {config.home.shortName}
                  </span>
                  {actions.map((act) => (
                    <button
                      key={`lh-${act.label}`}
                      onClick={() => setScore((prev) => applySportScore(config.sportId, prev, true, act.delta, Boolean(act.isWicket)))}
                      className="h-11 min-w-[44px] rounded-lg px-2.5 text-xs font-bold transition-transform active:scale-95"
                      style={{
                        backgroundColor: act.delta < 0 ? '#1F232B' : config.home.color,
                        color: act.delta < 0 ? '#FFFFFF' : '#000000',
                      }}
                    >
                      {act.label}
                    </button>
                  ))}
                </div>

                <div className="flex items-center gap-1 rounded-xl border border-[#23262C] bg-[#0C0D0F] p-1">
                  <span className="px-2 text-xs font-bold" style={{ color: config.away.color }}>
                    {config.away.shortName}
                  </span>
                  {actions.map((act) => (
                    <button
                      key={`la-${act.label}`}
                      onClick={() => setScore((prev) => applySportScore(config.sportId, prev, false, act.delta, Boolean(act.isWicket)))}
                      className="h-11 min-w-[44px] rounded-lg px-2.5 text-xs font-bold transition-transform active:scale-95"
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

              {/* Período, cronómetro editable y zoom */}
              <div className="flex flex-wrap items-center gap-1.5">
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
                  className="h-11 rounded-lg border border-[#23262C] bg-[#14161A] px-3 text-xs font-semibold text-[#58A6D8]"
                >
                  {formatPeriodLabel(config.sportId, score)} +
                </button>

                <div className="flex items-center gap-1 rounded-lg border border-[#23262C] bg-[#14161A] p-1">
                  <button
                    onClick={() => setScore((prev) => ({ ...prev, timerRunning: !prev.timerRunning }))}
                    className="inline-flex h-9 w-9 items-center justify-center rounded-md bg-[#FFD738] text-black"
                    aria-label="Iniciar o pausar cronómetro"
                  >
                    {score.timerRunning ? <Pause className="h-4 w-4" /> : <Play className="h-4 w-4" />}
                  </button>
                  <button
                    onClick={openTimerEditor}
                    className="font-mono-tabular h-9 px-2 text-sm font-bold text-white"
                    title="Editar tiempo"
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
                    className="inline-flex h-9 w-9 items-center justify-center rounded-md text-[#9CA3AF] hover:text-white"
                    aria-label="Reiniciar reloj"
                  >
                    <RotateCcw className="h-4 w-4" />
                  </button>
                </div>

                <div className="hidden xl:flex items-center gap-2 rounded-lg border border-[#23262C] bg-[#14161A] px-3 h-11">
                  <span className="text-[11px] text-[#9CA3AF] font-mono-tabular">{zoom.toFixed(1)}x</span>
                  <input
                    type="range"
                    min={1}
                    max={3}
                    step={0.1}
                    value={zoom}
                    onChange={(e) => setZoom(parseFloat(e.target.value))}
                    className="meg-slider w-20"
                    aria-label="Zoom"
                  />
                </div>
              </div>

              {/* Acciones de transmisión */}
              <div className="flex items-center gap-1.5">
                <button
                  onClick={() => setShowPausePicker(true)}
                  className={`h-11 rounded-lg px-3.5 text-xs font-bold ${
                    score.activePauseId !== null
                      ? 'bg-[#FFD738] text-black'
                      : 'border border-[#23262C] bg-[#14161A] text-white'
                  }`}
                >
                  {score.activePauseId !== null ? `Pausa ${score.activePauseId}` : 'Pausa'}
                </button>

                <button
                  onClick={handleSaveHighlight}
                  className="inline-flex h-11 items-center gap-1.5 rounded-lg bg-[#6AAC6F] px-3.5 text-xs font-bold text-black hover:bg-[#7bbf80]"
                >
                  <Bolt className="h-4 w-4" />
                  HL {config.highlightSeconds}s
                </button>

                <button
                  onClick={() => setMicMuted((m) => !m)}
                  className={`inline-flex h-11 w-11 items-center justify-center rounded-lg border ${
                    micMuted ? 'border-[#DB3D36] bg-[#DB3D36]/20 text-[#DB3D36]' : 'border-[#23262C] bg-[#14161A] text-white'
                  }`}
                  aria-label="Micrófono"
                >
                  {micMuted ? <MicOff className="h-4 w-4" /> : <Mic className="h-4 w-4" />}
                </button>

                <button
                  onClick={toggleRecording}
                  className={`inline-flex h-11 items-center gap-2 rounded-lg px-5 text-sm font-bold ${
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

      {/* Selector de pantallas de pausa */}
      {showPausePicker && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/80 p-4">
          <div className="w-full max-w-lg rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-5">
            <div className="flex items-center justify-between mb-4">
              <h2 className="text-base font-semibold text-white">Pantallas de pausa</h2>
              <button onClick={() => setShowPausePicker(false)} className="text-[#9CA3AF] hover:text-white">
                <X className="h-5 w-5" />
              </button>
            </div>
            <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
              <button
                onClick={() => {
                  setScore((p) => ({ ...p, activePauseId: null }));
                  setShowPausePicker(false);
                }}
                className={`rounded-xl border p-3.5 text-left ${
                  score.activePauseId === null ? 'border-[#6AAC6F] bg-[#6AAC6F]/15' : 'border-[#23262C] bg-[#14161A]'
                }`}
              >
                <p className="text-sm font-bold text-[#6AAC6F]">Volver en vivo</p>
                <p className="text-xs text-[#9CA3AF]">Mostrar cámara y marcador</p>
              </button>
              {config.pauseScreens.map((ps) => (
                <button
                  key={ps.id}
                  onClick={() => {
                    setScore((p) => ({ ...p, activePauseId: ps.id }));
                    setShowPausePicker(false);
                  }}
                  className={`rounded-xl border p-3.5 text-left ${
                    score.activePauseId === ps.id ? 'border-[#FFD738] bg-[#FFD738]/15' : 'border-[#23262C] bg-[#14161A]'
                  }`}
                >
                  <p className="text-sm font-bold text-white">{ps.title}</p>
                  <p className="text-xs text-[#9CA3AF] truncate">{ps.subtitle}</p>
                </button>
              ))}
            </div>
          </div>
        </div>
      )}

      {/* Editor de cronómetro */}
      {showTimerModal && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/80 p-4">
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
              <button
                onClick={() => setShowTimerModal(false)}
                className="h-11 flex-1 rounded-lg border border-[#23262C] text-sm font-semibold text-white"
              >
                Cancelar
              </button>
              <button
                onClick={saveTimerEditor}
                className="h-11 flex-1 rounded-lg bg-[#FFD738] text-sm font-bold text-black"
              >
                Guardar
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Panel de marcador remoto Wi-Fi */}
      {showRemoteModal && remoteCode && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/80 p-4">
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
