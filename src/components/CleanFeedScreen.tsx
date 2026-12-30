import { useEffect, useMemo, useRef, useState } from 'react';
import {
  ArrowLeft,
  Camera,
  Check,
  Copy,
  ExternalLink,
  Maximize2,
  Mic,
  MicOff,
  Minimize2,
  Radio,
  RotateCw,
  Square,
  Video,
  VideoOff,
  ZoomIn,
} from 'lucide-react';

type CleanTab = 'srt' | 'vmix' | 'zoom';

interface CleanFeedScreenProps {
  onExit: () => void;
}

function buildVmixCallUrl(raw: string): string {
  const trimmed = raw.trim();
  if (!trimmed) return '';
  if (trimmed.startsWith('http://') || trimmed.startsWith('https://')) return trimmed;
  return `https://www.vmixcall.com/call.aspx?k=${encodeURIComponent(trimmed)}`;
}

function buildZoomUrl(raw: string): string {
  const trimmed = raw.trim();
  if (!trimmed) return '';
  if (
    trimmed.startsWith('http://') ||
    trimmed.startsWith('https://') ||
    trimmed.startsWith('zoommtg://')
  ) {
    return trimmed;
  }
  const digits = trimmed.replace(/[^0-9]/g, '');
  return digits ? `https://zoom.us/j/${digits}` : 'https://zoom.us/join';
}

export function CleanFeedScreen({ onExit }: CleanFeedScreenProps) {
  const [tab, setTab] = useState<CleanTab>('vmix');

  // Estado de cámara limpia local (solo vista previa/grabación sin zócalos)
  const videoRef = useRef<HTMLVideoElement | null>(null);
  const streamRef = useRef<MediaStream | null>(null);
  const recorderRef = useRef<MediaRecorder | null>(null);
  const chunksRef = useRef<Blob[]>([]);

  const [camActive, setCamActive] = useState(false);
  const [camError, setCamError] = useState<string | null>(null);
  const [micMuted, setMicMuted] = useState(false);
  const [zoom, setZoom] = useState(1);
  const [rotation, setRotation] = useState(0);
  const [mirrored, setMirrored] = useState(false);
  const [isRecording, setIsRecording] = useState(false);
  const [isFullscreen, setIsFullscreen] = useState(false);
  const [recSeconds, setRecSeconds] = useState(0);

  // Parámetros SRT (generador de URL para vMix / Android)
  const [srtHost, setSrtHost] = useState('');
  const [srtPort, setSrtPort] = useState('7000');
  const [srtStreamId, setSrtStreamId] = useState('');
  const [srtLatencyMs, setSrtLatencyMs] = useState(500);
  const [srtPassphrase, setSrtPassphrase] = useState('');
  const [copiedSrt, setCopiedSrt] = useState(false);

  // vMix Call
  const [vmixInput, setVmixInput] = useState('');
  const [copiedVmix, setCopiedVmix] = useState(false);

  // Zoom
  const [zoomInput, setZoomInput] = useState('');
  const [copiedZoom, setCopiedZoom] = useState(false);

  const srtUrl = useMemo(() => {
    const host = srtHost.trim() || 'TU_IP_O_DOMINIO';
    const port = srtPort.trim() || '7000';
    const params = new URLSearchParams();
    params.set('mode', 'caller');
    params.set('latency', String(srtLatencyMs * 1000));
    if (srtStreamId.trim()) params.set('streamid', srtStreamId.trim());
    if (srtPassphrase.trim()) params.set('passphrase', srtPassphrase.trim());
    return `srt://${host}:${port}?${params.toString()}`;
  }, [srtHost, srtPort, srtLatencyMs, srtStreamId, srtPassphrase]);

  const vmixUrl = useMemo(() => buildVmixCallUrl(vmixInput), [vmixInput]);
  const zoomUrl = useMemo(() => buildZoomUrl(zoomInput), [zoomInput]);

  useEffect(() => {
    let timer: number | undefined;
    if (isRecording) {
      setRecSeconds(0);
      timer = window.setInterval(() => setRecSeconds((s) => s + 1), 1000);
    }
    return () => {
      if (timer) window.clearInterval(timer);
    };
  }, [isRecording]);

  useEffect(() => {
    return () => {
      stopCamera();
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  async function startCamera() {
    setCamError(null);
    try {
      const stream = await navigator.mediaDevices.getUserMedia({
        video: {
          width: { ideal: 1920 },
          height: { ideal: 1080 },
          aspectRatio: { ideal: 16 / 9 },
          frameRate: { ideal: 30, max: 60 },
        },
        audio: {
          echoCancellation: false,
          noiseSuppression: false,
          autoGainControl: false,
          sampleRate: 48000,
          channelCount: 2,
        },
      });
      streamRef.current = stream;
      if (videoRef.current) {
        videoRef.current.srcObject = stream;
        await videoRef.current.play().catch(() => {});
      }
      setCamActive(true);
      setMicMuted(false);
    } catch {
      setCamError('No se pudo acceder a la cámara o el micrófono. Revisá los permisos del navegador.');
    }
  }

  function stopCamera() {
    if (recorderRef.current && recorderRef.current.state !== 'inactive') {
      recorderRef.current.stop();
    }
    streamRef.current?.getTracks().forEach((t) => t.stop());
    streamRef.current = null;
    if (videoRef.current) {
      videoRef.current.srcObject = null;
    }
    setCamActive(false);
    setIsRecording(false);
  }

  function toggleMic() {
    const stream = streamRef.current;
    if (!stream) return;
    const next = !micMuted;
    stream.getAudioTracks().forEach((t) => {
      t.enabled = !next;
    });
    setMicMuted(next);
  }

  function toggleRecording() {
    const stream = streamRef.current;
    if (!stream) return;
    if (isRecording && recorderRef.current) {
      recorderRef.current.stop();
      setIsRecording(false);
      return;
    }
    chunksRef.current = [];
    const mimeType = MediaRecorder.isTypeSupported('video/webm;codecs=vp9,opus')
      ? 'video/webm;codecs=vp9,opus'
      : 'video/webm';
    const recorder = new MediaRecorder(stream, {
      mimeType,
      videoBitsPerSecond: 8_500_000,
      audioBitsPerSecond: 192_000,
    });
    recorder.ondataavailable = (e) => {
      if (e.data.size > 0) chunksRef.current.push(e.data);
    };
    recorder.onstop = () => {
      const blob = new Blob(chunksRef.current, { type: mimeType });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = `MegCam-limpia-${Date.now()}.webm`;
      a.click();
      window.setTimeout(() => URL.revokeObjectURL(url), 5000);
    };
    recorder.start(1000);
    recorderRef.current = recorder;
    setIsRecording(true);
  }

  async function copyText(text: string, onDone: (v: boolean) => void) {
    try {
      await navigator.clipboard.writeText(text);
      onDone(true);
      window.setTimeout(() => onDone(false), 2000);
    } catch {
      // Fallback silencioso
    }
  }

  function formatDuration(total: number) {
    const m = Math.floor(total / 60)
      .toString()
      .padStart(2, '0');
    const s = (total % 60).toString().padStart(2, '0');
    return `${m}:${s}`;
  }

  return (
    <div className="min-h-screen bg-black text-white">
      {!isFullscreen && (
        <header className="sticky top-0 z-30 flex h-16 items-center justify-between gap-4 border-b border-[#23262C] bg-black/95 px-4 sm:px-6 backdrop-blur-md">
          <div className="flex items-center gap-3 min-w-0">
            <button
              onClick={() => {
                stopCamera();
                onExit();
              }}
              className="inline-flex h-10 w-10 items-center justify-center rounded-lg border border-[#23262C] bg-[#0C0D0F] text-white hover:border-[#58A6D8]"
              aria-label="Volver"
            >
              <ArrowLeft className="h-5 w-5" />
            </button>
            <div className="min-w-0">
              <h1 className="font-display text-xl font-bold tracking-wide text-white truncate">
                Señal limpia · vMix / Zoom
              </h1>
              <p className="text-xs text-[#9CA3AF] truncate">
                Solo imagen y audio, sin zócalos ni gráficos
              </p>
            </div>
          </div>

          <div className="flex items-center gap-1.5 rounded-xl border border-[#23262C] bg-[#0C0D0F] p-1">
            <button
              onClick={() => setTab('vmix')}
              className={`rounded-lg px-3 py-1.5 text-xs font-bold transition-colors ${
                tab === 'vmix' ? 'bg-[#58A6D8] text-black' : 'text-[#A0A7B4] hover:text-white'
              }`}
            >
              vMix Call
            </button>
            <button
              onClick={() => setTab('srt')}
              className={`rounded-lg px-3 py-1.5 text-xs font-bold transition-colors ${
                tab === 'srt' ? 'bg-[#FFD738] text-black' : 'text-[#A0A7B4] hover:text-white'
              }`}
            >
              SRT (vMix)
            </button>
            <button
              onClick={() => setTab('zoom')}
              className={`rounded-lg px-3 py-1.5 text-xs font-bold transition-colors ${
                tab === 'zoom' ? 'bg-[#6AAC6F] text-black' : 'text-[#A0A7B4] hover:text-white'
              }`}
            >
              Zoom
            </button>
          </div>
        </header>
      )}

      <main className={`mx-auto ${isFullscreen ? 'max-w-none p-0' : 'max-w-6xl px-4 py-6 sm:px-6'}`}>
        {/* Vista de cámara limpia 16:9 */}
        <section className={isFullscreen ? 'fixed inset-0 z-50 bg-black flex items-center justify-center' : ''}>
          <div
            className={`relative overflow-hidden bg-[#0C0D0F] ${
              isFullscreen
                ? 'h-full w-full'
                : 'aspect-video w-full rounded-2xl border border-[#23262C]'
            }`}
          >
            <video
              ref={videoRef}
              autoPlay
              playsInline
              muted
              className="h-full w-full object-cover"
              style={{
                transform: `scale(${zoom}) rotate(${rotation}deg) scaleX(${mirrored ? -1 : 1})`,
              }}
            />

            {!camActive && (
              <div className="absolute inset-0 flex flex-col items-center justify-center gap-4 bg-black/85 p-6 text-center">
                <Camera className="h-12 w-12 text-[#58A6D8]" />
                <div>
                  <p className="text-lg font-semibold text-white">Cámara limpia 1080p · 16:9</p>
                  <p className="mt-1 max-w-md text-xs text-[#9CA3AF]">
                    Ideal para capturar en vMix / Zoom o verificar encuadre y audio estéreo de 48 kHz antes de salir al aire.
                  </p>
                  {camError && <p className="mt-2 text-xs font-medium text-[#DB3D36]">{camError}</p>}
                </div>
                <button
                  onClick={startCamera}
                  className="inline-flex h-11 items-center gap-2 rounded-xl bg-[#FFD738] px-6 text-sm font-bold text-black hover:bg-[#ffe063]"
                >
                  <Video className="h-4 w-4" />
                  Activar cámara y micrófono
                </button>
              </div>
            )}

            {isRecording && (
              <div className="absolute left-4 top-4 flex items-center gap-2 rounded-lg bg-[#DB3D36] px-3 py-1.5 text-xs font-bold text-white">
                <span className="h-2 w-2 rounded-full bg-white animate-pulse" />
                REC {formatDuration(recSeconds)}
              </div>
            )}

            {camActive && (
              <div className="absolute inset-x-3 bottom-3 flex flex-wrap items-center justify-between gap-2 rounded-xl border border-white/10 bg-black/75 p-2.5 backdrop-blur-md">
                <div className="flex items-center gap-2">
                  <button
                    onClick={toggleMic}
                    className={`inline-flex h-9 items-center gap-1.5 rounded-lg px-3 text-xs font-bold ${
                      micMuted ? 'bg-[#DB3D36] text-white' : 'bg-[#1F2937] text-white hover:bg-[#374151]'
                    }`}
                  >
                    {micMuted ? <MicOff className="h-4 w-4" /> : <Mic className="h-4 w-4" />}
                    {micMuted ? 'Mutado' : 'Audio'}
                  </button>

                  <button
                    onClick={() => setRotation((r) => (r + 180) % 360)}
                    className="inline-flex h-9 items-center gap-1.5 rounded-lg bg-[#1F2937] px-3 text-xs font-bold text-white hover:bg-[#374151]"
                    title="Girar 180°"
                  >
                    <RotateCw className="h-4 w-4" />
                    {rotation}°
                  </button>

                  <button
                    onClick={() => setMirrored((m) => !m)}
                    className={`inline-flex h-9 items-center rounded-lg px-3 text-xs font-bold ${
                      mirrored ? 'bg-[#58A6D8] text-black' : 'bg-[#1F2937] text-white hover:bg-[#374151]'
                    }`}
                  >
                    Espejo
                  </button>

                  <div className="hidden sm:flex items-center gap-2 px-2">
                    <ZoomIn className="h-4 w-4 text-[#9CA3AF]" />
                    <input
                      type="range"
                      min={1}
                      max={3}
                      step={0.1}
                      value={zoom}
                      onChange={(e) => setZoom(parseFloat(e.target.value))}
                      className="w-24 accent-[#FFD738]"
                    />
                    <span className="font-mono-tabular text-xs text-[#D1D5DB]">{zoom.toFixed(1)}x</span>
                  </div>
                </div>

                <div className="flex items-center gap-2">
                  <button
                    onClick={toggleRecording}
                    className={`inline-flex h-9 items-center gap-1.5 rounded-lg px-3 text-xs font-bold ${
                      isRecording
                        ? 'bg-[#DB3D36] text-white'
                        : 'border border-[#23262C] bg-[#0C0D0F] text-white hover:border-[#DB3D36]'
                    }`}
                  >
                    {isRecording ? <Square className="h-3.5 w-3.5" /> : <Radio className="h-3.5 w-3.5 text-[#DB3D36]" />}
                    {isRecording ? 'Detener REC' : 'Grabar local'}
                  </button>

                  <button
                    onClick={() => setIsFullscreen((f) => !f)}
                    className="inline-flex h-9 w-9 items-center justify-center rounded-lg bg-[#1F2937] text-white hover:bg-[#374151]"
                    title="Pantalla completa"
                  >
                    {isFullscreen ? <Minimize2 className="h-4 w-4" /> : <Maximize2 className="h-4 w-4" />}
                  </button>

                  <button
                    onClick={stopCamera}
                    className="inline-flex h-9 w-9 items-center justify-center rounded-lg bg-[#1F2937] text-[#DB3D36] hover:bg-[#374151]"
                    title="Apagar cámara"
                  >
                    <VideoOff className="h-4 w-4" />
                  </button>
                </div>
              </div>
            )}
          </div>
        </section>

        {/* Panel de conexión según pestaña */}
        {!isFullscreen && (
          <section className="mt-6 rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-5 sm:p-6">
            {tab === 'vmix' && (
              <div className="space-y-4">
                <div>
                  <h2 className="text-lg font-bold text-[#58A6D8]">Conectar con vMix Call</h2>
                  <p className="mt-1 text-xs text-[#A0A7B4]">
                    Pegá el enlace completo o la clave numérica de 8 dígitos que te pasa el operador desde vMix Call.
                  </p>
                </div>

                <div className="flex flex-col gap-3 sm:flex-row">
                  <input
                    type="text"
                    value={vmixInput}
                    onChange={(e) => setVmixInput(e.target.value)}
                    placeholder="Ej: 12345678 o https://www.vmixcall.com/call.aspx?k=..."
                    className="flex-1 rounded-xl border border-[#23262C] bg-black px-4 py-3 text-sm text-white placeholder:text-[#6B7280] focus:border-[#58A6D8] focus:outline-none"
                  />
                  <a
                    href={vmixUrl || '#'}
                    target="_blank"
                    rel="noreferrer"
                    onClick={(e) => {
                      if (!vmixUrl) e.preventDefault();
                    }}
                    className={`inline-flex h-12 items-center justify-center gap-2 rounded-xl px-6 text-sm font-bold whitespace-nowrap ${
                      vmixUrl
                        ? 'bg-[#58A6D8] text-black hover:bg-[#71b8e6]'
                        : 'bg-[#1F2937] text-[#6B7280] cursor-not-allowed'
                    }`}
                  >
                    <ExternalLink className="h-4 w-4" />
                    Abrir vMix Call
                  </a>
                  <button
                    disabled={!vmixUrl}
                    onClick={() => copyText(vmixUrl, setCopiedVmix)}
                    className="inline-flex h-12 items-center justify-center gap-2 rounded-xl border border-[#23262C] bg-black px-4 text-sm font-semibold text-white hover:border-[#58A6D8] disabled:opacity-40"
                  >
                    {copiedVmix ? <Check className="h-4 w-4 text-[#6AAC6F]" /> : <Copy className="h-4 w-4" />}
                    {copiedVmix ? 'Copiado' : 'Copiar link'}
                  </button>
                </div>

                <div className="rounded-xl border border-[#23262C] bg-black/70 p-4 text-xs leading-relaxed text-[#A0A7B4]">
                  <p className="font-semibold text-white">Recomendación de máxima calidad</p>
                  <p className="mt-1">
                    En la app Android de MegCam, vMix Call se abre en modo escritorio para evitar que vMix limite la calidad a 360p/480p. En navegador web, el sitio bloquea la incrustación dentro de otra página, por eso el botón abre vMix Call en una pestaña dedicada.
                  </p>
                </div>
              </div>
            )}

            {tab === 'srt' && (
              <div className="space-y-4">
                <div>
                  <h2 className="text-lg font-bold text-[#FFD738]">Señal directa SRT para vMix (Android)</h2>
                  <p className="mt-1 text-xs text-[#A0A7B4]">
                    Los navegadores web no permiten enviar UDP SRT directo. Usá la app Android de MegCam para transmitir 1080p @ 30fps / 6–12 Mbps con audio 48 kHz estéreo directo al puerto Listener de vMix.
                  </p>
                </div>

                <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-4">
                  <div>
                    <label className="mb-1 block text-xs text-[#9CA3AF]">IP o dominio de vMix</label>
                    <input
                      type="text"
                      value={srtHost}
                      onChange={(e) => setSrtHost(e.target.value)}
                      placeholder="190.xx.xx.xx o dominio"
                      className="w-full rounded-xl border border-[#23262C] bg-black px-3 py-2.5 text-sm text-white focus:border-[#FFD738] focus:outline-none"
                    />
                  </div>
                  <div>
                    <label className="mb-1 block text-xs text-[#9CA3AF]">Puerto Listener</label>
                    <input
                      type="text"
                      value={srtPort}
                      onChange={(e) => setSrtPort(e.target.value)}
                      placeholder="7000"
                      className="w-full rounded-xl border border-[#23262C] bg-black px-3 py-2.5 text-sm text-white focus:border-[#FFD738] focus:outline-none"
                    />
                  </div>
                  <div>
                    <label className="mb-1 block text-xs text-[#9CA3AF]">Stream ID (opcional)</label>
                    <input
                      type="text"
                      value={srtStreamId}
                      onChange={(e) => setSrtStreamId(e.target.value)}
                      placeholder="cam1"
                      className="w-full rounded-xl border border-[#23262C] bg-black px-3 py-2.5 text-sm text-white focus:border-[#FFD738] focus:outline-none"
                    />
                  </div>
                  <div>
                    <label className="mb-1 block text-xs text-[#9CA3AF]">Passphrase (opcional)</label>
                    <input
                      type="password"
                      value={srtPassphrase}
                      onChange={(e) => setSrtPassphrase(e.target.value)}
                      placeholder="10–79 caracteres"
                      className="w-full rounded-xl border border-[#23262C] bg-black px-3 py-2.5 text-sm text-white focus:border-[#FFD738] focus:outline-none"
                    />
                  </div>
                </div>

                <div>
                  <div className="flex items-center justify-between text-xs">
                    <span className="text-[#9CA3AF]">Latencia / buffer para estabilidad 4G/5G</span>
                    <span className="font-mono-tabular font-bold text-[#FFD738]">{srtLatencyMs} ms</span>
                  </div>
                  <input
                    type="range"
                    min={200}
                    max={2000}
                    step={50}
                    value={srtLatencyMs}
                    onChange={(e) => setSrtLatencyMs(parseInt(e.target.value, 10))}
                    className="mt-2 w-full accent-[#FFD738]"
                  />
                </div>

                <div className="flex flex-col gap-2 sm:flex-row sm:items-center">
                  <code className="flex-1 overflow-x-auto rounded-xl border border-[#23262C] bg-black px-3 py-3 font-mono text-xs text-[#FFD738]">
                    {srtUrl}
                  </code>
                  <button
                    onClick={() => copyText(srtUrl, setCopiedSrt)}
                    className="inline-flex h-11 items-center justify-center gap-2 rounded-xl bg-[#FFD738] px-5 text-xs font-bold text-black hover:bg-[#ffe063] whitespace-nowrap"
                  >
                    {copiedSrt ? <Check className="h-4 w-4" /> : <Copy className="h-4 w-4" />}
                    {copiedSrt ? 'URL copiada' : 'Copiar URL SRT'}
                  </button>
                  <button
                    onClick={() => copyText(srtPort.trim() || '7000', () => {})}
                    className="inline-flex h-11 items-center justify-center gap-2 rounded-xl border border-[#58A6D8] bg-black px-4 text-xs font-bold text-[#58A6D8] hover:bg-[#58A6D8]/10 whitespace-nowrap"
                  >
                    <Copy className="h-3.5 w-3.5" />
                    Copiar puerto ({srtPort.trim() || '7000'})
                  </button>
                </div>

                <div className="rounded-xl border border-[#58A6D8]/40 bg-black/70 p-4 text-xs leading-relaxed text-[#D1D5DB]">
                  <p className="font-bold text-[#58A6D8]">Qué cargar en vMix para recibir la señal:</p>
                  <p className="mt-1">
                    1) <span className="text-white font-semibold">Add Input → Stream / SRT</span> · 2) Stream Type: <span className="text-white font-semibold">SRT (Listener)</span> · 3) Port: <span className="font-mono text-[#FFD738]">{srtPort.trim() || '7000'}</span> · 4) Latency: <span className="font-mono text-[#FFD738]">{srtLatencyMs} ms</span>.
                  </p>
                  <p className="mt-1 text-[#9CA3AF]">
                    En datos 4G/5G las operadoras bloquean puertos entrantes al celular, por eso vMix siempre debe ser <span className="text-white">Listener</span> (y si la PC del estudio no tiene el puerto UDP abierto en el router, usen <span className="text-white">Tailscale</span> o <span className="text-white">ZeroTier</span> gratis).
                  </p>
                </div>
              </div>
            )}

            {tab === 'zoom' && (
              <div className="space-y-4">
                <div>
                  <h2 className="text-lg font-bold text-[#6AAC6F]">Conectar por Zoom</h2>
                  <p className="mt-1 text-xs text-[#A0A7B4]">
                    Pegá el ID de reunión o el link de invitación. Para evitar pérdida de calidad en vMix, usá la captura de ventana o salida NDI/ZoomISO desde la PC del estudio.
                  </p>
                </div>

                <div className="flex flex-col gap-3 sm:flex-row">
                  <input
                    type="text"
                    value={zoomInput}
                    onChange={(e) => setZoomInput(e.target.value)}
                    placeholder="Ej: 812 3456 7890 o https://zoom.us/j/..."
                    className="flex-1 rounded-xl border border-[#23262C] bg-black px-4 py-3 text-sm text-white placeholder:text-[#6B7280] focus:border-[#6AAC6F] focus:outline-none"
                  />
                  <a
                    href={zoomUrl || 'https://zoom.us/join'}
                    target="_blank"
                    rel="noreferrer"
                    className="inline-flex h-12 items-center justify-center gap-2 rounded-xl bg-[#6AAC6F] px-6 text-sm font-bold text-black hover:bg-[#7fc084] whitespace-nowrap"
                  >
                    <ExternalLink className="h-4 w-4" />
                    Abrir Zoom
                  </a>
                  <button
                    disabled={!zoomUrl}
                    onClick={() => copyText(zoomUrl, setCopiedZoom)}
                    className="inline-flex h-12 items-center justify-center gap-2 rounded-xl border border-[#23262C] bg-black px-4 text-sm font-semibold text-white hover:border-[#6AAC6F] disabled:opacity-40"
                  >
                    {copiedZoom ? <Check className="h-4 w-4 text-[#6AAC6F]" /> : <Copy className="h-4 w-4" />}
                    {copiedZoom ? 'Copiado' : 'Copiar link'}
                  </button>
                </div>
              </div>
            )}
          </section>
        )}
      </main>
    </div>
  );
}
