import { useCallback, useEffect, useRef, useState } from 'react';
import {
  AlertTriangle,
  Battery,
  Camera,
  ChevronLeft,
  Cloud,
  FlipHorizontal,
  ImagePlus,
  Maximize2,
  Mic,
  MicOff,
  Minimize2,
  MoreHorizontal,
  Newspaper,
  Plus,
  Radio,
  Repeat,
  RotateCw,
  Square,
  SwitchCamera,
  Trash2,
  Upload,
  User,
  Wifi,
  WifiOff,
  X,
  ZoomIn,
} from 'lucide-react';
import {
  MEGCAM_ARENA_BACKDROP,
  NEWS_THEMES,
  NewsConfig,
  RecordedItem,
} from '../types/megcam';
import { detectMediaKind, readFileAsDataUrl } from '../lib/overlayCanvas';
import { drawNewsBroadcastFrame } from '../lib/newsOverlayCanvas';
import { saveRecordedMedia } from '../lib/secureStorage';
import { CloudRemoteModal } from './CloudRemoteModal';
import { useFirebaseAuth } from './FirebaseAuthContext';
import {
  closeCloudRoom,
  createCloudRoom,
  formatFriendlyRemoteError,
  subscribeCloudRoom,
  subscribeRoomHeadlines,
  syncHostNewsState,
} from '../lib/cloudRemote';

interface NewsBroadcastScreenProps {
  config: NewsConfig;
  onConfigChange: (next: NewsConfig) => void;
  onMediaSaved: (item: RecordedItem) => void;
  onExit: () => void;
}

const MEDIA_ACCEPT = 'image/png,image/jpeg,image/webp,video/mp4,video/webm,image/*,video/*';

function formatHms(totalSeconds: number): string {
  const s = Math.max(0, Math.floor(totalSeconds));
  const hrs = Math.floor(s / 3600);
  const mins = Math.floor((s % 3600) / 60);
  const secs = s % 60;
  return `${String(hrs).padStart(2, '0')}:${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`;
}

export function NewsBroadcastScreen({
  config,
  onConfigChange,
  onMediaSaved,
  onExit,
}: NewsBroadcastScreenProps) {
  const [isFullscreen, setIsFullscreen] = useState(false);
  const [showDrawer, setShowDrawer] = useState(false);
  const [activePauseId, setActivePauseId] = useState<number | null>(null);
  const [adLoopActive, setAdLoopActive] = useState(false);
  const [micMuted, setMicMuted] = useState(false);
  const [micAutoMutedByAd, setMicAutoMutedByAd] = useState(false);
  const [zoom, setZoom] = useState(1);
  const [cameraRotation, setCameraRotation] = useState(0);
  const [mirrorCamera, setMirrorCamera] = useState(false);
  const [facingMode, setFacingMode] = useState<'environment' | 'user'>('environment');
  const [cameraActive, setCameraActive] = useState(false);
  const [isRecording, setIsRecording] = useState(false);
  const [recordElapsedSec, setRecordElapsedSec] = useState(0);
  const [sponsorIndex, setSponsorIndex] = useState(0);
  const [batteryLevel, setBatteryLevel] = useState<number | null>(null);
  const [isOnline, setIsOnline] = useState(() => navigator.onLine);
  const [toast, setToast] = useState<string | null>(null);
  const { user, authReady } = useFirebaseAuth();
  const [newHeadlineDraft, setNewHeadlineDraft] = useState('');
  const [newSubDraft, setNewSubDraft] = useState('');
  const [showCloudModal, setShowCloudModal] = useState(false);
  const [cloudRoomCode, setCloudRoomCode] = useState<string | null>(null);
  const [cloudActive, setCloudActive] = useState(false);
  const [cloudBusy, setCloudBusy] = useState(false);
  const [cloudError, setCloudError] = useState<string | null>(null);

  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const videoElRef = useRef<HTMLVideoElement | null>(null);
  const backdropRef = useRef<HTMLImageElement | null>(null);
  const mediaStreamRef = useRef<MediaStream | null>(null);
  const recorderRef = useRef<MediaRecorder | null>(null);
  const chunksRef = useRef<Blob[]>([]);
  const recordStartRef = useRef<number>(0);
  const mimeRef = useRef<string>('video/webm');
  const prevMicBeforeAdRef = useRef<boolean | null>(null);
  const lastRemoteSeqRef = useRef<number>(-1);
  const isRemoteUpdateRef = useRef(false);
  const hostSyncTimerRef = useRef<number | null>(null);

  const configRef = useRef(config);
  const activePauseRef = useRef<number | null>(activePauseId);
  const zoomRef = useRef(zoom);
  const rotRef = useRef(cameraRotation);
  const mirrorRef = useRef(mirrorCamera);
  const sponsorIdxRef = useRef(sponsorIndex);

  const animRef = useRef({
    lowerThirdProgress: config.lowerThirdVisible ? 1 : 0,
    speakerProgress: config.speakerVisible ? 1 : 0,
    breakingStartedAt: 0,
    tickerOffsetPx: 0,
    lastFrameMs: performance.now(),
  });

  useEffect(() => {
    const prevBreaking = configRef.current.breakingActive;
    configRef.current = config;
    if (!prevBreaking && config.breakingActive) {
      animRef.current.breakingStartedAt = performance.now();
    }
  }, [config]);
  useEffect(() => { activePauseRef.current = activePauseId; }, [activePauseId]);
  useEffect(() => { zoomRef.current = zoom; }, [zoom]);
  useEffect(() => { rotRef.current = cameraRotation; }, [cameraRotation]);
  useEffect(() => { mirrorRef.current = mirrorCamera; }, [mirrorCamera]);
  useEffect(() => { sponsorIdxRef.current = sponsorIndex; }, [sponsorIndex]);

  const showNotice = useCallback((msg: string) => {
    setToast(msg);
    setTimeout(() => {
      setToast((prev) => (prev === msg ? null : prev));
    }, 3200);
  }, []);

  useEffect(() => {
    const img = new Image();
    img.src = MEGCAM_ARENA_BACKDROP;
    img.onload = () => { backdropRef.current = img; };
  }, []);

  useEffect(() => {
    const onOnline = () => setIsOnline(true);
    const onOffline = () => setIsOnline(false);
    window.addEventListener('online', onOnline);
    window.addEventListener('offline', onOffline);

    const nav = navigator as Navigator & {
      getBattery?: () => Promise<{ level: number; addEventListener: (e: string, cb: () => void) => void }>;
    };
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
  }, []);

  useEffect(() => {
    if (config.sponsors.length <= 1) return;
    const id = window.setInterval(() => {
      setSponsorIndex((p) => (p + 1) % config.sponsors.length);
    }, 8000);
    return () => window.clearInterval(id);
  }, [config.sponsors.length]);

  useEffect(() => {
    if (!adLoopActive || activePauseId === null) return;
    const loaded = config.pauseScreens.filter((p) => Boolean(p.imageDataUrl));
    if (loaded.length <= 1) return;
    const id = window.setInterval(() => {
      setActivePauseId((prev) => {
        if (prev === null) return null;
        const idx = loaded.findIndex((p) => p.id === prev);
        return loaded[(idx + 1) % loaded.length].id;
      });
    }, 10000);
    return () => window.clearInterval(id);
  }, [adLoopActive, activePauseId, config.pauseScreens]);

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

  const startCamera = useCallback(async (mode: 'environment' | 'user' = facingMode) => {
    mediaStreamRef.current?.getTracks().forEach((t) => t.stop());
    try {
      const stream = await navigator.mediaDevices.getUserMedia({
        video: {
          facingMode: { ideal: mode },
          width: { ideal: 1920, min: 1280 },
          height: { ideal: 1080, min: 720 },
          frameRate: { ideal: 30, max: 60 },
        },
        audio: { echoCancellation: true, noiseSuppression: true, sampleRate: 48000, channelCount: 2 },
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
      } catch {
        setCameraActive(false);
        showNotice('Sin cámara: usando fondo de estudio para probar banners y zócalos.');
      }
    }
  }, [facingMode, showNotice]);

  useEffect(() => {
    startCamera(facingMode);
    return () => {
      mediaStreamRef.current?.getTracks().forEach((t) => t.stop());
      if (recorderRef.current && recorderRef.current.state !== 'inactive') {
        recorderRef.current.stop();
      }
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  useEffect(() => {
    mediaStreamRef.current?.getAudioTracks().forEach((t) => { t.enabled = !micMuted; });
  }, [micMuted]);

  // Bucle de renderizado 1920x1080 con animaciones suaves (zócalo, orador, ticker y flash urgente)
  useEffect(() => {
    let rafId = 0;
    const draw = () => {
      const now = performance.now();
      const dt = Math.min(80, Math.max(0, now - animRef.current.lastFrameMs));
      animRef.current.lastFrameMs = now;

      const cfg = configRef.current;
      const ltTarget = cfg.lowerThirdVisible ? 1 : 0;
      const spTarget = cfg.speakerVisible ? 1 : 0;
      const easeRate = Math.min(1, dt / 180);
      animRef.current.lowerThirdProgress += (ltTarget - animRef.current.lowerThirdProgress) * easeRate;
      animRef.current.speakerProgress += (spTarget - animRef.current.speakerProgress) * easeRate;
      animRef.current.tickerOffsetPx += (dt / 1000) * 105;

      const canvas = canvasRef.current;
      const ctx = canvas?.getContext('2d');
      if (canvas && ctx) {
        const vid = videoElRef.current;
        const src = cameraActive && vid && vid.readyState >= 2 && vid.videoWidth > 0 ? vid : backdropRef.current;
        drawNewsBroadcastFrame(
          ctx,
          canvas.width,
          canvas.height,
          cfg,
          activePauseRef.current,
          src,
          zoomRef.current,
          sponsorIdxRef.current,
          {
            lowerThirdProgress: animRef.current.lowerThirdProgress,
            speakerProgress: animRef.current.speakerProgress,
            breakingFlashElapsed: now - animRef.current.breakingStartedAt,
            tickerOffsetPx: animRef.current.tickerOffsetPx,
            nowMs: Date.now(),
          },
          rotRef.current,
          mirrorRef.current
        );
      }
      rafId = requestAnimationFrame(draw);
    };
    draw();
    return () => cancelAnimationFrame(rafId);
  }, [cameraActive, isFullscreen]);

  const selectPause = useCallback(
    (pauseId: number | null) => {
      setActivePauseId(pauseId);
      if (!config.muteMicOnAdBreak) return;
      if (pauseId !== null) {
        const ps = config.pauseScreens.find((p) => p.id === pauseId);
        if (ps?.isAdBreak ?? true) {
          if (prevMicBeforeAdRef.current === null) prevMicBeforeAdRef.current = micMuted;
          setMicMuted(true);
          setMicAutoMutedByAd(true);
          showNotice('Tanda activa · Micrófono silenciado.');
        }
      } else {
        if (prevMicBeforeAdRef.current !== null) {
          setMicMuted(prevMicBeforeAdRef.current);
          prevMicBeforeAdRef.current = null;
        }
        setMicAutoMutedByAd(false);
        showNotice('De vuelta en vivo.');
      }
    },
    [config.muteMicOnAdBreak, config.pauseScreens, micMuted, showNotice]
  );

  // Sincronización en la nube (Firebase 4G/5G) con asistente remoto
  const handleStartCloudRoom = useCallback(async () => {
    setCloudError(null);
    setCloudBusy(true);
    try {
      const code = await createCloudRoom({
        mode: 'news',
        newsConfig: configRef.current,
        micMuted,
        activePauseId: activePauseRef.current,
        preferredCode: cloudRoomCode ?? undefined,
      });
      lastRemoteSeqRef.current = 0;
      setCloudRoomCode(code);
      setCloudActive(true);
      showNotice(`Sala remota 4G/5G activa: ${code}`);
    } catch (err) {
      setCloudError(formatFriendlyRemoteError(err));
    } finally {
      setCloudBusy(false);
    }
  }, [cloudRoomCode, micMuted, showNotice]);

  const handleStopCloudRoom = useCallback(async () => {
    if (!cloudRoomCode) return;
    setCloudBusy(true);
    try {
      await closeCloudRoom(cloudRoomCode);
      setCloudActive(false);
      showNotice('Sala remota cerrada.');
    } catch (err) {
      setCloudError(formatFriendlyRemoteError(err));
    } finally {
      setCloudBusy(false);
    }
  }, [cloudRoomCode, showNotice]);

  useEffect(() => {
    if (!authReady || !user || !cloudActive || !cloudRoomCode) return;
    const unsubRoom = subscribeCloudRoom(
      cloudRoomCode,
      (room) => {
        if (lastRemoteSeqRef.current === -1) {
          lastRemoteSeqRef.current = room.lastCommandSeq;
          return;
        }
        if (room.lastCommandSeq <= lastRemoteSeqRef.current) return;
        lastRemoteSeqRef.current = room.lastCommandSeq;
        isRemoteUpdateRef.current = true;

        if (room.lastCommandType === 'news_update') {
          const cur = configRef.current;
          onConfigChange({
            ...cur,
            theme: room.newsTheme,
            channelName: room.channelName,
            location: room.location,
            headline: room.headline,
            subheadline: room.subheadline,
            lowerThirdVisible: room.lowerThirdVisible,
            speakerName: room.speakerName,
            speakerRole: room.speakerRole,
            speakerVisible: room.speakerVisible,
            tickerText: room.tickerText,
            tickerEnabled: room.tickerEnabled,
            breakingActive: room.breakingActive,
          });
          showNotice('Asistente remoto actualizó los títulos.');
        } else if (room.lastCommandType === 'pause') {
          setAdLoopActive(false);
          selectPause(room.activePauseId === 0 ? null : room.activePauseId);
        } else if (room.lastCommandType === 'mic_toggle') {
          prevMicBeforeAdRef.current = null;
          setMicAutoMutedByAd(false);
          setMicMuted(room.micMuted);
          showNotice(room.micMuted ? 'Asistente silenció el micrófono.' : 'Asistente activó el micrófono.');
        }

        window.setTimeout(() => {
          isRemoteUpdateRef.current = false;
        }, 400);
      },
      (err) => setCloudError(formatFriendlyRemoteError(err))
    );

    const unsubQueue = subscribeRoomHeadlines(
      cloudRoomCode,
      (items) => {
        const cur = configRef.current;
        const mapped = items.map((i) => ({ id: i.id, headline: i.title, subheadline: i.subtitle }));
        if (mapped.length > 0 && JSON.stringify(mapped) !== JSON.stringify(cur.savedHeadlines)) {
          isRemoteUpdateRef.current = true;
          onConfigChange({ ...cur, savedHeadlines: mapped });
          window.setTimeout(() => {
            isRemoteUpdateRef.current = false;
          }, 400);
        }
      },
      () => {}
    );

    return () => {
      unsubRoom();
      unsubQueue();
    };
  }, [authReady, user, cloudActive, cloudRoomCode, onConfigChange, selectPause, showNotice]);

  // Enviar cambios locales del conductor hacia Firestore con debounce (>= 1.2s)
  useEffect(() => {
    if (!authReady || !user || !cloudActive || !cloudRoomCode) return;
    if (isRemoteUpdateRef.current) return;
    if (hostSyncTimerRef.current) window.clearTimeout(hostSyncTimerRef.current);
    hostSyncTimerRef.current = window.setTimeout(() => {
      if (!isRemoteUpdateRef.current) {
        void syncHostNewsState(cloudRoomCode, configRef.current, micMuted, activePauseId).catch(() => {});
      }
    }, 1200);
    return () => {
      if (hostSyncTimerRef.current) window.clearTimeout(hostSyncTimerRef.current);
    };
  }, [authReady, user, cloudActive, cloudRoomCode, config, micMuted, activePauseId]);

  function toggleRecording() {
    if (!isRecording) {
      const canvas = canvasRef.current;
      if (!canvas) return;
      const preferred = ['video/webm;codecs=vp9,opus', 'video/webm;codecs=vp8,opus', 'video/webm', 'video/mp4'];
      const chosenMime = preferred.find((m) => MediaRecorder.isTypeSupported(m)) ?? 'video/webm';
      mimeRef.current = chosenMime;
      const stream = new MediaStream([
        ...canvas.captureStream(30).getVideoTracks(),
        ...(mediaStreamRef.current?.getAudioTracks() ?? []),
      ]);
      chunksRef.current = [];
      recordStartRef.current = Date.now();
      const rec = new MediaRecorder(stream, {
        mimeType: chosenMime,
        videoBitsPerSecond: 6_000_000,
        audioBitsPerSecond: 192_000,
      });
      rec.ondataavailable = (ev) => {
        if (ev.data.size > 0) chunksRef.current.push(ev.data);
      };
      rec.onstop = async () => {
        const blob = new Blob(chunksRef.current, { type: chosenMime });
        const dur = Math.max(1, Math.round((Date.now() - recordStartRef.current) / 1000));
        const item: RecordedItem = {
          id: `evt_${Date.now()}`,
          title: configRef.current.headline.trim() || 'Transmisión de evento',
          sportName: 'Eventos / Noticias',
          isHighlight: false,
          durationSeconds: dur,
          sizeBytes: blob.size,
          createdAt: Date.now(),
          mimeType: chosenMime,
        };
        await saveRecordedMedia(item, blob);
        onMediaSaved(item);
        showNotice('Transmisión guardada en la galería.');
      };
      rec.start(500);
      recorderRef.current = rec;
      setIsRecording(true);
      showNotice('Grabando en Full HD 1080p con zócalos y marquesina.');
    } else {
      recorderRef.current?.stop();
      recorderRef.current = null;
      setIsRecording(false);
    }
  }

  async function handlePauseUpload(pauseId: number, file: File | undefined) {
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

  async function handleSponsorUpload(files: FileList | null) {
    if (!files || files.length === 0) return;
    const rem = 6 - config.sponsors.length;
    if (rem <= 0) return;
    const added = [];
    for (let i = 0; i < Math.min(rem, files.length); i++) {
      const f = files[i];
      const dataUrl = await readFileAsDataUrl(f);
      added.push({ id: `${Date.now()}_${i}`, name: f.name, dataUrl, mediaType: detectMediaKind(f) });
    }
    onConfigChange({ ...config, sponsors: [...config.sponsors, ...added].slice(0, 6) });
  }

  async function handleLogoUpload(file: File | undefined) {
    if (!file) return;
    const dataUrl = await readFileAsDataUrl(file);
    onConfigChange({ ...config, customLogoDataUrl: dataUrl });
    showNotice('Logo de canal actualizado.');
  }

  function addSavedHeadline() {
    const h = newHeadlineDraft.trim();
    if (!h) return;
    const entry = { id: `h_${Date.now()}`, headline: h, subheadline: newSubDraft.trim() };
    onConfigChange({
      ...config,
      savedHeadlines: [entry, ...config.savedHeadlines],
      headline: entry.headline,
      subheadline: entry.subheadline,
      lowerThirdVisible: true,
    });
    setNewHeadlineDraft('');
    setNewSubDraft('');
  }

  const loadedAdsCount = config.pauseScreens.filter((p) => Boolean(p.imageDataUrl)).length;
  const activePause = config.pauseScreens.find((p) => p.id === activePauseId) ?? null;

  return (
    <div className="relative flex h-screen w-screen flex-col overflow-hidden bg-black text-white select-none">
      <video ref={videoElRef} playsInline autoPlay muted className="pointer-events-none fixed left-0 top-0 h-px w-px opacity-0" />

      {toast && (
        <div className="pointer-events-none fixed left-1/2 top-3 z-[60] -translate-x-1/2 rounded-xl border border-[#FFD738]/70 bg-black/95 px-4 py-2 text-xs font-semibold text-[#FFD738] shadow-lg">
          {toast}
        </div>
      )}

      <div className="flex flex-1 flex-col gap-2.5 overflow-y-auto p-3 sm:p-4">
        {/* FILA SUPERIOR: Vista previa 16:9 + Controles */}
        <div className="grid grid-cols-1 gap-3 lg:grid-cols-12">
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
                    const o = screen.orientation as ScreenOrientation & { lock?: (m: string) => Promise<void> };
                    o?.lock?.('landscape')?.catch(() => {});
                  }}
                  className="absolute right-2 top-2 inline-flex h-9 w-9 items-center justify-center rounded-full border border-white/25 bg-black/75 text-white hover:border-[#FFD738]"
                  aria-label="Pantalla completa"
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
                <div className="flex min-w-[180px] flex-1 max-w-sm items-center gap-2.5">
                  <ZoomIn className="h-4 w-4 shrink-0 text-[#FFD738]" />
                  <input
                    type="range"
                    min={1}
                    max={4}
                    step={0.1}
                    value={zoom}
                    onChange={(e) => setZoom(parseFloat(e.target.value))}
                    className="meg-slider flex-1 cursor-pointer accent-[#FFD738]"
                  />
                  <span className="font-mono-tabular w-9 text-right text-xs font-bold text-[#FFD738]">{zoom.toFixed(1)}x</span>
                </div>
                <div className="flex items-center gap-2">
                  <button
                    onClick={() => setCameraRotation((r) => (r + 90) % 360)}
                    className="inline-flex h-10 items-center gap-1 rounded-lg border border-white/20 bg-[#14161A] px-2.5 text-xs font-bold text-[#FFD738]"
                  >
                    <RotateCw className="h-4 w-4" />
                    {cameraRotation}°
                  </button>
                  <button
                    onClick={() => onConfigChange({ ...config, breakingActive: !config.breakingActive })}
                    className={`inline-flex h-10 items-center gap-1.5 rounded-lg px-3 text-xs font-bold ${
                      config.breakingActive ? 'bg-[#FFD738] text-black' : 'bg-[#DB3D36] text-white'
                    }`}
                  >
                    <AlertTriangle className="h-4 w-4" />
                    {config.breakingActive ? 'Quitar Urgente' : 'Urgente'}
                  </button>
                  {activePause && (
                    <button
                      onClick={() => {
                        setAdLoopActive(false);
                        selectPause(null);
                      }}
                      className="inline-flex h-10 items-center gap-1.5 rounded-lg bg-[#DB3D36] px-3 text-xs font-bold text-white"
                    >
                      <Square className="h-3.5 w-3.5 fill-current" />
                      Detener tanda
                    </button>
                  )}
                  <button
                    onClick={() => setShowDrawer(true)}
                    className="inline-flex h-10 w-10 items-center justify-center rounded-lg border border-white/25 bg-black/80 text-white"
                  >
                    <MoreHorizontal className="h-5 w-5" />
                  </button>
                  <button
                    onClick={() => {
                      setIsFullscreen(false);
                      if (document.fullscreenElement) document.exitFullscreen?.().catch(() => {});
                    }}
                    className="inline-flex h-10 items-center gap-1.5 rounded-lg bg-[#FFD738] px-3 text-xs font-bold text-black"
                  >
                    <Minimize2 className="h-4 w-4" />
                    Estudio
                  </button>
                </div>
              </div>
            )}
          </div>

          {/* Panel superior derecho */}
          <div className="flex flex-col justify-between gap-2.5 lg:col-span-7">
            <div className="flex items-center justify-between gap-2">
              <button
                onClick={onExit}
                className="inline-flex h-11 items-center gap-1 rounded-xl border border-[#23262C] bg-[#0C0D0F] px-3.5 text-sm font-bold text-white hover:border-[#FFD738]"
              >
                <ChevronLeft className="h-5 w-5" />
                VOLVER
              </button>

              <div className="flex flex-1 max-w-md items-center gap-2 rounded-xl border border-[#23262C] bg-[#14161A] px-3 py-2">
                <Newspaper className="h-5 w-5 text-[#DB3D36] shrink-0" />
                <input
                  value={config.channelName}
                  onChange={(e) => onConfigChange({ ...config, channelName: e.target.value })}
                  placeholder="EN VIVO"
                  className="w-24 rounded-md border border-[#2A2E37] bg-black px-2 py-1 text-xs font-bold text-white"
                />
                <input
                  value={config.location}
                  onChange={(e) => onConfigChange({ ...config, location: e.target.value })}
                  placeholder="Lugar / Ciudad"
                  className="flex-1 min-w-0 rounded-md border border-[#2A2E37] bg-black px-2 py-1 text-xs text-white"
                />
              </div>

              <button
                onClick={() => setShowCloudModal(true)}
                className={`inline-flex h-11 items-center gap-1.5 rounded-xl border px-3 text-xs font-bold shrink-0 ${
                  cloudActive && cloudRoomCode
                    ? 'border-[#6AAC6F] bg-[#6AAC6F]/15 text-[#6AAC6F]'
                    : 'border-[#58A6D8]/70 bg-[#14161A] text-[#58A6D8]'
                }`}
                title="Asistente remoto por internet (4G/5G)"
              >
                <Cloud className="h-4 w-4" />
                {cloudActive && cloudRoomCode ? cloudRoomCode : 'Remoto 4G'}
              </button>

              <button
                onClick={() => setShowDrawer(true)}
                className="inline-flex h-11 w-11 items-center justify-center rounded-xl border border-[#FFD738]/60 bg-[#14161A] text-[#FFD738] hover:bg-[#FFD738] hover:text-black"
                title="Temas, Sponsors, Tandas y Logo"
              >
                <MoreHorizontal className="h-6 w-6" />
              </button>
            </div>

            {/* Cámara, Audio, Zoom + Botón ÚLTIMO MOMENTO */}
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex items-center gap-2">
                <button
                  onClick={() => {
                    prevMicBeforeAdRef.current = null;
                    setMicAutoMutedByAd(false);
                    setMicMuted((m) => !m);
                  }}
                  className={`inline-flex h-12 w-12 flex-col items-center justify-center rounded-xl border font-bold ${
                    micMuted ? 'border-[#DB3D36] bg-[#DB3D36]/20 text-[#DB3D36]' : 'border-[#23262C] bg-[#0C0D0F] text-white'
                  }`}
                >
                  {micMuted ? <MicOff className="h-5 w-5" /> : <Mic className="h-5 w-5" />}
                  <span className="text-[9px]">{micAutoMutedByAd ? 'AUTO' : micMuted ? 'OFF' : 'ON'}</span>
                </button>
                <button
                  onClick={() => {
                    const next = facingMode === 'environment' ? 'user' : 'environment';
                    setFacingMode(next);
                    startCamera(next);
                  }}
                  className="inline-flex h-12 w-10 items-center justify-center rounded-xl border border-[#23262C] bg-[#0C0D0F] text-white"
                >
                  <SwitchCamera className="h-5 w-5" />
                </button>
                <button
                  onClick={() => setCameraRotation((r) => (r + 90) % 360)}
                  className="inline-flex h-12 flex-col items-center justify-center rounded-xl border border-[#23262C] bg-[#0C0D0F] px-2.5 text-white"
                >
                  <RotateCw className="h-4 w-4 text-[#FFD738]" />
                  <span className="text-[9px] font-mono-tabular">{cameraRotation}°</span>
                </button>
                <button
                  onClick={() => setMirrorCamera((m) => !m)}
                  className={`inline-flex h-12 w-10 items-center justify-center rounded-xl border ${
                    mirrorCamera ? 'border-[#58A6D8] bg-[#58A6D8]/20 text-[#58A6D8]' : 'border-[#23262C] bg-[#0C0D0F] text-white'
                  }`}
                >
                  <FlipHorizontal className="h-4 w-4" />
                </button>

                <div className="flex h-12 items-center gap-2 rounded-xl border border-[#23262C] bg-[#0C0D0F] px-3">
                  <ZoomIn className="h-4 w-4 text-[#FFD738] shrink-0" />
                  <input
                    type="range"
                    min={1}
                    max={4}
                    step={0.1}
                    value={zoom}
                    onChange={(e) => setZoom(parseFloat(e.target.value))}
                    className="meg-slider w-24 sm:w-28 cursor-pointer accent-[#FFD738]"
                  />
                  <span className="font-mono-tabular w-8 text-right text-xs font-bold text-[#FFD738]">{zoom.toFixed(1)}x</span>
                </div>
              </div>

              <button
                onClick={() => onConfigChange({ ...config, breakingActive: !config.breakingActive })}
                className={`inline-flex h-12 items-center gap-2 rounded-xl px-4 text-xs font-extrabold tracking-wide transition-colors ${
                  config.breakingActive
                    ? 'bg-[#FFD738] text-black'
                    : 'border border-[#DB3D36] bg-[#DB3D36]/20 text-[#DB3D36] hover:bg-[#DB3D36] hover:text-white'
                }`}
              >
                <AlertTriangle className="h-4 w-4" />
                {config.breakingActive ? 'DESACTIVAR URGENTE' : 'ÚLTIMO MOMENTO'}
              </button>
            </div>

            {/* Selector rápido de tema visual de noticias */}
            <div className="flex flex-wrap gap-1.5">
              {NEWS_THEMES.map((t) => (
                <button
                  key={t.id}
                  onClick={() => onConfigChange({ ...config, theme: t.id })}
                  className={`rounded-lg border px-3 py-1.5 text-xs font-bold transition-colors ${
                    config.theme === t.id
                      ? 'border-white text-black'
                      : 'border-[#23262C] bg-[#0C0D0F] text-[#A0A7B4] hover:text-white'
                  }`}
                  style={config.theme === t.id ? { backgroundColor: t.primary, color: t.id === 'entrevista' ? '#000' : '#fff' } : undefined}
                >
                  {t.name}
                </button>
              ))}
            </div>
          </div>
        </div>

        {/* PANEL CENTRAL: Control de Zócalo / Titulares + Orador / Marquesina */}
        <div className="grid flex-1 grid-cols-1 gap-3 md:grid-cols-2">
          {/* Zócalo Principal y Cola de Titulares */}
          <div className="flex flex-col gap-2.5 rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-4">
            <div className="flex items-center justify-between">
              <div className="flex items-center gap-2">
                <Radio className="h-4 w-4 text-[#DB3D36]" />
                <h2 className="text-sm font-bold tracking-wide text-white">ZÓCALO PRINCIPAL</h2>
              </div>
              <button
                onClick={() => onConfigChange({ ...config, lowerThirdVisible: !config.lowerThirdVisible })}
                className={`rounded-lg px-3.5 py-1.5 text-xs font-bold ${
                  config.lowerThirdVisible ? 'bg-[#6AAC6F] text-black' : 'bg-[#23262C] text-white'
                }`}
              >
                {config.lowerThirdVisible ? 'AL AIRE' : 'OCULTO'}
              </button>
            </div>

            <input
              value={config.headline}
              onChange={(e) => onConfigChange({ ...config, headline: e.target.value })}
              placeholder="Titular principal..."
              className="rounded-xl border border-[#2A2E37] bg-black px-3 py-2.5 text-sm font-bold text-white"
            />
            <input
              value={config.subheadline}
              onChange={(e) => onConfigChange({ ...config, subheadline: e.target.value })}
              placeholder="Subtítulo o bajada..."
              className="rounded-xl border border-[#2A2E37] bg-black px-3 py-2 text-xs text-white"
            />

            <div className="mt-1 flex items-center gap-2">
              <input
                value={newHeadlineDraft}
                onChange={(e) => setNewHeadlineDraft(e.target.value)}
                placeholder="Nuevo titular rápido..."
                className="flex-1 min-w-0 rounded-lg border border-[#2A2E37] bg-black px-2.5 py-1.5 text-xs text-white"
              />
              <input
                value={newSubDraft}
                onChange={(e) => setNewSubDraft(e.target.value)}
                placeholder="Bajada (opcional)"
                className="w-32 rounded-lg border border-[#2A2E37] bg-black px-2.5 py-1.5 text-xs text-white"
              />
              <button
                onClick={addSavedHeadline}
                className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-lg bg-[#FFD738] text-black"
                aria-label="Guardar titular"
              >
                <Plus className="h-4 w-4" />
              </button>
            </div>

            <div className="flex max-h-28 flex-col gap-1.5 overflow-y-auto">
              {config.savedHeadlines.map((h) => (
                <div
                  key={h.id}
                  className="flex items-center justify-between gap-2 rounded-lg border border-[#23262C] bg-black px-2.5 py-1.5"
                >
                  <button
                    onClick={() =>
                      onConfigChange({
                        ...config,
                        headline: h.headline,
                        subheadline: h.subheadline,
                        lowerThirdVisible: true,
                      })
                    }
                    className="flex-1 min-w-0 text-left"
                  >
                    <p className="truncate text-xs font-bold text-white">{h.headline}</p>
                    {h.subheadline && <p className="truncate text-[10px] text-[#9CA3AF]">{h.subheadline}</p>}
                  </button>
                  <button
                    onClick={() =>
                      onConfigChange({
                        ...config,
                        savedHeadlines: config.savedHeadlines.filter((x) => x.id !== h.id),
                      })
                    }
                    className="text-[#DB3D36] hover:text-red-400"
                    aria-label="Borrar titular"
                  >
                    <Trash2 className="h-3.5 w-3.5" />
                  </button>
                </div>
              ))}
            </div>
          </div>

          {/* Orador / Entrevistado + Marquesina Continua */}
          <div className="flex flex-col gap-3 rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-4">
            <div className="flex flex-col gap-2">
              <div className="flex items-center justify-between">
                <div className="flex items-center gap-2">
                  <User className="h-4 w-4 text-[#FFD738]" />
                  <h2 className="text-sm font-bold tracking-wide text-white">PLACA DE ORADOR / INVITADO</h2>
                </div>
                <button
                  onClick={() => onConfigChange({ ...config, speakerVisible: !config.speakerVisible })}
                  className={`rounded-lg px-3.5 py-1.5 text-xs font-bold ${
                    config.speakerVisible ? 'bg-[#FFD738] text-black' : 'bg-[#23262C] text-white'
                  }`}
                >
                  {config.speakerVisible ? 'AL AIRE' : 'OCULTO'}
                </button>
              </div>
              <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
                <input
                  value={config.speakerName}
                  onChange={(e) => onConfigChange({ ...config, speakerName: e.target.value })}
                  placeholder="Nombre y apellido"
                  className="rounded-xl border border-[#2A2E37] bg-black px-3 py-2 text-xs font-bold text-white"
                />
                <input
                  value={config.speakerRole}
                  onChange={(e) => onConfigChange({ ...config, speakerRole: e.target.value })}
                  placeholder="Cargo / Rol"
                  className="rounded-xl border border-[#2A2E37] bg-black px-3 py-2 text-xs text-white"
                />
              </div>
            </div>

            <div className="h-px bg-[#23262C]" />

            <div className="flex flex-1 flex-col gap-2">
              <div className="flex items-center justify-between">
                <div className="flex items-center gap-2">
                  <Repeat className="h-4 w-4 text-[#58A6D8]" />
                  <h2 className="text-sm font-bold tracking-wide text-white">MARQUESINA / TICKER INFERIOR</h2>
                </div>
                <button
                  onClick={() => onConfigChange({ ...config, tickerEnabled: !config.tickerEnabled })}
                  className={`rounded-lg px-3.5 py-1.5 text-xs font-bold ${
                    config.tickerEnabled ? 'bg-[#58A6D8] text-black' : 'bg-[#23262C] text-white'
                  }`}
                >
                  {config.tickerEnabled ? 'VISIBLE' : 'OCULTO'}
                </button>
              </div>
              <textarea
                value={config.tickerText}
                onChange={(e) => onConfigChange({ ...config, tickerText: e.target.value })}
                rows={3}
                placeholder="Escribí las noticias o avisos separados por · ..."
                className="flex-1 resize-none rounded-xl border border-[#2A2E37] bg-black px-3 py-2 text-xs text-white"
              />
            </div>
          </div>
        </div>
      </div>

      {/* BARRA INFERIOR FIJA */}
      <footer className="flex h-16 shrink-0 items-center justify-between gap-3 border-t border-[#23262C] bg-[#0C0D0F] px-4">
        <div className="flex items-center gap-3">
          <button
            onClick={toggleRecording}
            className={`inline-flex h-11 w-11 items-center justify-center rounded-full border-2 transition-transform active:scale-95 ${
              isRecording ? 'border-white bg-[#DB3D36]' : 'border-white/30 bg-[#DB3D36] hover:scale-105'
            }`}
          >
            {isRecording && <Square className="h-4 w-4 fill-white text-white" />}
          </button>
          <div>
            <p className="text-xs font-bold text-white">{isRecording ? 'GRABANDO 1080p' : 'Comienzo'}</p>
            <p className="font-mono-tabular text-[11px] text-[#9CA3AF]">{formatHms(recordElapsedSec)}</p>
          </div>
        </div>

        <div className="flex items-center gap-2">
          {activePause && (
            <button
              onClick={() => {
                setAdLoopActive(false);
                selectPause(null);
              }}
              className="inline-flex h-9 items-center gap-1.5 rounded-lg bg-[#DB3D36] px-3 text-xs font-bold text-white"
            >
              <Square className="h-3 w-3 fill-current" />
              Detener publicidad
            </button>
          )}
          <button
            onClick={() => setShowDrawer(true)}
            className="inline-flex h-9 items-center gap-1.5 rounded-lg border border-[#2A2E37] bg-black px-3 text-xs font-bold text-[#FFD738]"
          >
            <ImagePlus className="h-4 w-4" />
            Tandas / Sponsors
          </button>
        </div>

        <div className="flex items-center gap-3 text-xs font-bold">
          <span className={isOnline ? 'text-[#6AAC6F]' : 'text-[#DB3D36]'}>
            {isOnline ? <Wifi className="h-4 w-4" /> : <WifiOff className="h-4 w-4" />}
          </span>
          <span className="inline-flex items-center gap-1 font-mono-tabular text-white">
            <Battery className="h-4 w-4 text-[#FFD738]" />
            {batteryLevel !== null ? `${batteryLevel}%` : '--'}
          </span>
        </div>
      </footer>

      {/* MENÚ LATERAL (⋯) — Tandas, Sponsors y Logo */}
      {showDrawer && (
        <div className="fixed inset-0 z-50 flex justify-end bg-black/70 backdrop-blur-sm">
          <div className="flex h-full w-full max-w-md flex-col border-l border-[#23262C] bg-[#0C0D0F] text-white shadow-2xl">
            <div className="flex items-center justify-between border-b border-[#23262C] px-5 py-4">
              <h2 className="font-display text-xl font-bold text-[#FFD738]">Opciones de Eventos / Noticias</h2>
              <button onClick={() => setShowDrawer(false)} className="rounded-lg p-1.5 text-[#A0A7B4] hover:text-white">
                <X className="h-5 w-5" />
              </button>
            </div>
            <div className="flex-1 space-y-5 overflow-y-auto p-5">
              {/* Logo del canal */}
              <div className="space-y-2">
                <p className="text-xs font-bold tracking-wider text-white">LOGO DEL CANAL / EVENTO</p>
                <label className="inline-flex cursor-pointer items-center gap-2 rounded-lg border border-[#58A6D8] px-3 py-2 text-xs font-bold text-[#58A6D8]">
                  <Upload className="h-4 w-4" />
                  Subir logo PNG/JPG
                  <input type="file" accept="image/*" className="hidden" onChange={(e) => handleLogoUpload(e.target.files?.[0])} />
                </label>
              </div>

              {/* Sponsors abajo a la izquierda */}
              <div className="space-y-2 border-t border-[#23262C] pt-4">
                <div className="flex items-center justify-between">
                  <p className="text-xs font-bold tracking-wider text-white">PATROCINADORES ({config.sponsors.length}/6)</p>
                  <label className="inline-flex cursor-pointer items-center gap-1 rounded-lg bg-[#FFD738] px-2.5 py-1 text-[11px] font-bold text-black">
                    <Plus className="h-3.5 w-3.5" />
                    Añadir
                    <input type="file" multiple accept={MEDIA_ACCEPT} className="hidden" onChange={(e) => handleSponsorUpload(e.target.files)} />
                  </label>
                </div>
                <p className="text-[11px] text-[#9CA3AF]">Se muestran abajo a la izquierda sin fondo oscuro.</p>
                <div className="grid grid-cols-3 gap-2">
                  {config.sponsors.map((sp) => (
                    <div key={sp.id} className="relative rounded-lg border border-[#23262C] bg-black p-1.5">
                      <img src={sp.dataUrl} alt={sp.name} className="h-12 w-full object-contain" />
                      <button
                        onClick={() => onConfigChange({ ...config, sponsors: config.sponsors.filter((x) => x.id !== sp.id) })}
                        className="absolute -right-1 -top-1 rounded-full bg-[#DB3D36] p-0.5 text-white"
                      >
                        <X className="h-3 w-3" />
                      </button>
                    </div>
                  ))}
                </div>
              </div>

              {/* Tandas / Pausas en pantalla completa con loop automático */}
              <div className="space-y-2.5 border-t border-[#23262C] pt-4">
                <p className="text-xs font-bold tracking-wider text-white">TANDAS / PAUSAS (PANTALLA COMPLETA)</p>
                {loadedAdsCount > 1 && (
                  <button
                    onClick={() => {
                      if (adLoopActive) {
                        setAdLoopActive(false);
                      } else {
                        setAdLoopActive(true);
                        const first = config.pauseScreens.find((p) => Boolean(p.imageDataUrl));
                        if (first && activePauseId === null) selectPause(first.id);
                        setShowDrawer(false);
                      }
                    }}
                    className={`w-full rounded-xl py-2 text-xs font-bold ${
                      adLoopActive ? 'bg-[#DB3D36] text-white' : 'bg-[#FFD738] text-black'
                    }`}
                  >
                    {adLoopActive ? 'Detener tanda automática' : 'Reproducir todas en loop automático'}
                  </button>
                )}
                <button
                  onClick={() => {
                    setAdLoopActive(false);
                    selectPause(null);
                    setShowDrawer(false);
                  }}
                  className="w-full rounded-xl bg-[#6AAC6F] py-2 text-xs font-bold text-black"
                >
                  VOLVER AL VIVO (quitar tanda)
                </button>
                {config.pauseScreens.map((ps) => {
                  const isActive = activePauseId === ps.id;
                  return (
                    <div
                      key={ps.id}
                      className={`rounded-xl border p-3 ${isActive ? 'border-[#DB3D36] bg-[#171A1F]' : 'border-[#23262C] bg-black'}`}
                    >
                      <div className="flex items-center justify-between gap-2">
                        <div className="min-w-0">
                          <p className="truncate text-xs font-bold text-white">{ps.title}</p>
                          <p className="text-[10px] text-[#9CA3AF]">
                            {ps.imageDataUrl ? (ps.mediaType === 'video' ? 'Video listo' : 'Imagen lista') : 'Sin archivo'}
                          </p>
                        </div>
                        <button
                          onClick={() => {
                            if (isActive) {
                              setAdLoopActive(false);
                              selectPause(null);
                            } else {
                              selectPause(ps.id);
                            }
                            setShowDrawer(false);
                          }}
                          className={`rounded-lg px-3 py-1.5 text-[11px] font-bold ${
                            isActive ? 'bg-[#DB3D36] text-white' : 'bg-[#FFD738] text-black'
                          }`}
                        >
                          {isActive ? 'Quitar' : 'Mostrar'}
                        </button>
                      </div>
                      <div className="mt-2 flex items-center gap-2">
                        <label className="inline-flex cursor-pointer items-center gap-1 rounded-lg border border-[#58A6D8] px-2.5 py-1 text-[10px] font-bold text-[#58A6D8]">
                          <Upload className="h-3 w-3" />
                          Imagen / Video
                          <input type="file" accept={MEDIA_ACCEPT} className="hidden" onChange={(e) => handlePauseUpload(ps.id, e.target.files?.[0])} />
                        </label>
                        {ps.imageDataUrl && (
                          <button
                            onClick={() =>
                              onConfigChange({
                                ...config,
                                pauseScreens: config.pauseScreens.map((p) => (p.id === ps.id ? { ...p, imageDataUrl: null } : p)),
                              })
                            }
                            className="rounded-lg border border-[#DB3D36] px-2.5 py-1 text-[10px] font-bold text-[#DB3D36]"
                          >
                            Quitar archivo
                          </button>
                        )}
                      </div>
                    </div>
                  );
                })}
              </div>
            </div>
          </div>
        </div>
      )}

      {showCloudModal && (
        <CloudRemoteModal
          title="Asistente de Eventos / Noticias (4G/5G)"
          roomCode={cloudRoomCode}
          active={cloudActive}
          busy={cloudBusy}
          error={cloudError}
          onStartRoom={handleStartCloudRoom}
          onStopRoom={handleStopCloudRoom}
          onClose={() => setShowCloudModal(false)}
        />
      )}
    </div>
  );
}
