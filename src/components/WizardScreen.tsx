import { useEffect, useRef, useState } from 'react';
import { ArrowLeft, ArrowRight, Check, ImagePlus, Trash2, Upload } from 'lucide-react';
import {
  DEFAULT_DESTINATIONS,
  MatchConfig,
  MEGCAM_ARENA_BACKDROP,
  SCOREBOARD_STYLES,
  TEAM_COLOR_PRESETS,
} from '../types/megcam';
import { createInitialScoreState, getSportById, SPORTS_LIST } from '../data/sports';
import { detectMediaKind, drawBroadcastFrame, readFileAsDataUrl } from '../lib/overlayCanvas';

interface WizardScreenProps {
  config: MatchConfig;
  rtmpKeyInitial: string;
  onConfigChange: (next: MatchConfig) => void;
  onSaveRtmpKey: (key: string) => Promise<void>;
  onCancel: () => void;
  onFinish: () => void;
}

const STEP_TITLES = [
  'Elegí el deporte',
  'Equipos y marcador TV',
  'Destino y repeticiones',
  'RTMP, patrocinadores y tandas',
];

const MEDIA_ACCEPT = 'image/png,image/jpeg,image/webp,video/mp4,video/webm,image/*,video/*';

export function WizardScreen({
  config,
  rtmpKeyInitial,
  onConfigChange,
  onSaveRtmpKey,
  onCancel,
  onFinish,
}: WizardScreenProps) {
  const [step, setStep] = useState(1);
  const [rtmpKeyDraft, setRtmpKeyDraft] = useState(rtmpKeyInitial);
  const previewCanvasRef = useRef<HTMLCanvasElement | null>(null);
  const backdropImgRef = useRef<HTMLImageElement | null>(null);

  useEffect(() => {
    const img = new Image();
    img.src = MEGCAM_ARENA_BACKDROP;
    img.onload = () => {
      backdropImgRef.current = img;
    };
  }, []);

  useEffect(() => {
    if (step !== 2) return;
    const canvas = previewCanvasRef.current;
    if (!canvas) return;
    const ctx = canvas.getContext('2d');
    if (!ctx) return;

    const previewState = {
      ...createInitialScoreState(config.sportId),
      homeScore: config.sportId === 'basquet' ? 84 : config.sportId === 'cricket' ? 48 : 2,
      awayScore: config.sportId === 'basquet' ? 79 : config.sportId === 'cricket' ? 36 : 1,
      homeSets: 1,
      awaySets: 0,
      homeGames: 4,
      awayGames: 3,
      homeFouls: 3,
      awayFouls: 2,
      addedTimeMinutes: config.sportId === 'futbol' ? 3 : 0,
      bases: [true, false, true] as [boolean, boolean, boolean],
      balls: 2,
      strikes: 1,
      outs: 1,
      tennisHomePoint: 2,
      tennisAwayPoint: 1,
      timerSeconds: config.sportId === 'futbol' ? 2712 : 412,
    };

    let rafId = 0;
    const render = () => {
      drawBroadcastFrame(ctx, canvas.width, canvas.height, config, previewState, backdropImgRef.current, 1, 0);
      rafId = requestAnimationFrame(render);
    };
    render();
    return () => cancelAnimationFrame(rafId);
  }, [step, config]);

  async function handleCrestUpload(isHome: boolean, file: File | undefined) {
    if (!file) return;
    const dataUrl = await readFileAsDataUrl(file);
    const kind = detectMediaKind(file);
    if (isHome) {
      onConfigChange({ ...config, home: { ...config.home, crestDataUrl: dataUrl, crestMediaType: kind } });
    } else {
      onConfigChange({ ...config, away: { ...config.away, crestDataUrl: dataUrl, crestMediaType: kind } });
    }
  }

  async function handleSponsorUpload(files: FileList | null) {
    if (!files) return;
    const remaining = 6 - config.sponsors.length;
    if (remaining <= 0) return;
    const added = [];
    for (let i = 0; i < Math.min(remaining, files.length); i++) {
      const f = files[i];
      const dataUrl = await readFileAsDataUrl(f);
      added.push({ id: `${Date.now()}_${i}`, name: f.name, dataUrl, mediaType: detectMediaKind(f) });
    }
    onConfigChange({ ...config, sponsors: [...config.sponsors, ...added].slice(0, 6) });
  }

  async function handlePauseMediaUpload(pauseId: number, file: File | undefined) {
    if (!file) return;
    const dataUrl = await readFileAsDataUrl(file);
    const mediaType = detectMediaKind(file);
    onConfigChange({
      ...config,
      pauseScreens: config.pauseScreens.map((p) =>
        p.id === pauseId ? { ...p, imageDataUrl: dataUrl, mediaType } : p
      ),
    });
  }

  async function handleNext() {
    if (step < 4) {
      setStep(step + 1);
      return;
    }
    await onSaveRtmpKey(rtmpKeyDraft);
    onFinish();
  }

  const currentSport = getSportById(config.sportId);

  return (
    <div className="min-h-screen bg-black text-white flex flex-col">
      <header className="sticky top-0 z-20 border-b border-[#23262C] bg-black/95 px-6 py-4 backdrop-blur-md">
        <div className="mx-auto flex max-w-6xl items-center justify-between gap-4">
          <div className="flex items-center gap-3">
            <button
              onClick={() => (step > 1 ? setStep(step - 1) : onCancel())}
              className="inline-flex h-11 w-11 items-center justify-center rounded-lg border border-[#23262C] bg-[#0C0D0F] text-white hover:border-[#FFD738]"
              aria-label="Volver"
            >
              <ArrowLeft className="h-5 w-5" />
            </button>
            <div>
              <p className="text-xs font-medium text-[#FFD738]">Paso {step} de 4</p>
              <h1 className="font-display text-2xl font-bold tracking-wide text-white">
                {STEP_TITLES[step - 1]}
              </h1>
            </div>
          </div>

          <div className="hidden sm:flex items-center gap-1.5">
            {[1, 2, 3, 4].map((num) => (
              <button
                key={num}
                onClick={() => setStep(num)}
                className={`h-2 w-10 rounded-full transition-colors ${
                  num <= step ? 'bg-[#FFD738]' : 'bg-[#23262C]'
                }`}
                aria-label={`Ir al paso ${num}`}
              />
            ))}
          </div>
        </div>
      </header>

      <main className="mx-auto w-full max-w-6xl flex-1 px-6 py-8">
        {step === 1 && (
          <div>
            <p className="mb-5 text-sm text-[#A0A7B4]">
              Cada deporte aplica automáticamente sus reglas reales de puntaje y su diseño de marcador televisivo.
            </p>
            <div className="grid grid-cols-2 gap-3 sm:grid-cols-3 lg:grid-cols-6">
              {SPORTS_LIST.map((sport) => {
                const selected = config.sportId === sport.id;
                return (
                  <button
                    key={sport.id}
                    onClick={() => onConfigChange({ ...config, sportId: sport.id })}
                    className={`flex min-h-[104px] flex-col justify-between rounded-xl border p-4 text-left transition-colors ${
                      selected
                        ? 'border-[#FFD738] bg-[#FFD738] text-black'
                        : 'border-[#23262C] bg-[#0C0D0F] text-white hover:border-[#58A6D8]'
                    }`}
                  >
                    <div className="flex items-start justify-between gap-2">
                      <span className="font-display text-xl font-bold leading-tight">{sport.name}</span>
                      {selected && <Check className="h-4 w-4 shrink-0" />}
                    </div>
                    <span className={`text-[11px] leading-snug ${selected ? 'text-black/75' : 'text-[#9CA3AF]'}`}>
                      {sport.summary}
                    </span>
                  </button>
                );
              })}
            </div>
          </div>
        )}

        {step === 2 && (
          <div className="grid grid-cols-1 gap-8 lg:grid-cols-12">
            <div className="space-y-5 lg:col-span-6">
              <div className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-5 space-y-4">
                <h2 className="text-base font-semibold text-white">Equipo local</h2>
                <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
                  <input
                    value={config.home.name}
                    onChange={(e) =>
                      onConfigChange({
                        ...config,
                        home: {
                          ...config.home,
                          name: e.target.value,
                          shortName: e.target.value.slice(0, 3).toUpperCase() || 'LOC',
                        },
                      })
                    }
                    placeholder="Nombre completo"
                    className="h-11 rounded-lg border border-[#23262C] bg-[#14161A] px-3 text-sm text-white sm:col-span-2"
                  />
                  <input
                    value={config.home.shortName}
                    maxLength={4}
                    onChange={(e) =>
                      onConfigChange({ ...config, home: { ...config.home, shortName: e.target.value.toUpperCase() } })
                    }
                    placeholder="Sigla"
                    className="font-mono-tabular h-11 rounded-lg border border-[#23262C] bg-[#14161A] px-3 text-sm text-white uppercase"
                  />
                </div>
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <div className="flex items-center gap-1.5">
                    {TEAM_COLOR_PRESETS.map((c) => (
                      <button
                        key={`hc-${c}`}
                        onClick={() => onConfigChange({ ...config, home: { ...config.home, color: c } })}
                        className={`h-7 w-7 rounded-full border-2 ${
                          config.home.color === c ? 'border-white scale-110' : 'border-transparent'
                        }`}
                        style={{ backgroundColor: c }}
                        aria-label={`Color local ${c}`}
                      />
                    ))}
                  </div>
                  <label className="inline-flex h-10 cursor-pointer items-center gap-2 rounded-lg border border-[#23262C] bg-[#14161A] px-3 text-xs font-semibold text-white hover:border-[#58A6D8]">
                    <Upload className="h-3.5 w-3.5 text-[#58A6D8]" />
                    {config.home.crestDataUrl ? 'Cambiar PNG/JPG/Video' : 'Escudo PNG/JPG/Video'}
                    <input
                      type="file"
                      accept={MEDIA_ACCEPT}
                      className="hidden"
                      onChange={(e) => handleCrestUpload(true, e.target.files?.[0])}
                    />
                  </label>
                </div>
              </div>

              <div className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-5 space-y-4">
                <h2 className="text-base font-semibold text-white">Equipo visitante</h2>
                <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
                  <input
                    value={config.away.name}
                    onChange={(e) =>
                      onConfigChange({
                        ...config,
                        away: {
                          ...config.away,
                          name: e.target.value,
                          shortName: e.target.value.slice(0, 3).toUpperCase() || 'VIS',
                        },
                      })
                    }
                    placeholder="Nombre completo"
                    className="h-11 rounded-lg border border-[#23262C] bg-[#14161A] px-3 text-sm text-white sm:col-span-2"
                  />
                  <input
                    value={config.away.shortName}
                    maxLength={4}
                    onChange={(e) =>
                      onConfigChange({ ...config, away: { ...config.away, shortName: e.target.value.toUpperCase() } })
                    }
                    placeholder="Sigla"
                    className="font-mono-tabular h-11 rounded-lg border border-[#23262C] bg-[#14161A] px-3 text-sm text-white uppercase"
                  />
                </div>
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <div className="flex items-center gap-1.5">
                    {TEAM_COLOR_PRESETS.map((c) => (
                      <button
                        key={`ac-${c}`}
                        onClick={() => onConfigChange({ ...config, away: { ...config.away, color: c } })}
                        className={`h-7 w-7 rounded-full border-2 ${
                          config.away.color === c ? 'border-white scale-110' : 'border-transparent'
                        }`}
                        style={{ backgroundColor: c }}
                        aria-label={`Color visitante ${c}`}
                      />
                    ))}
                  </div>
                  <label className="inline-flex h-10 cursor-pointer items-center gap-2 rounded-lg border border-[#23262C] bg-[#14161A] px-3 text-xs font-semibold text-white hover:border-[#DB3D36]">
                    <Upload className="h-3.5 w-3.5 text-[#DB3D36]" />
                    {config.away.crestDataUrl ? 'Cambiar PNG/JPG/Video' : 'Escudo PNG/JPG/Video'}
                    <input
                      type="file"
                      accept={MEDIA_ACCEPT}
                      className="hidden"
                      onChange={(e) => handleCrestUpload(false, e.target.files?.[0])}
                    />
                  </label>
                </div>
              </div>

              <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-2">
                {SCOREBOARD_STYLES.map((st) => {
                  const selected = config.scoreboardStyle === st.id;
                  return (
                    <button
                      key={st.id}
                      onClick={() => onConfigChange({ ...config, scoreboardStyle: st.id })}
                      className={`rounded-xl border p-3.5 text-left transition-colors ${
                        selected ? 'border-[#FFD738] bg-[#14161A]' : 'border-[#23262C] bg-[#0C0D0F] hover:border-white/40'
                      }`}
                    >
                      <p className={`text-sm font-semibold ${selected ? 'text-[#FFD738]' : 'text-white'}`}>{st.name}</p>
                      <p className="mt-0.5 text-xs text-[#9CA3AF]">{st.desc}</p>
                    </button>
                  );
                })}
              </div>
            </div>

            <div className="lg:col-span-6 space-y-3">
              <p className="text-xs font-medium text-[#9CA3AF]">
                Vista previa TV incrustada · {currentSport.name}
              </p>
              <div className="overflow-hidden rounded-2xl border border-[#23262C] bg-black">
                <canvas ref={previewCanvasRef} width={1280} height={720} className="block w-full h-auto" />
              </div>
            </div>
          </div>
        )}

        {step === 3 && (
          <div className="grid grid-cols-1 gap-8 lg:grid-cols-12">
            <div className="space-y-3 lg:col-span-7">
              <h2 className="text-sm font-medium text-[#A0A7B4]">Destino de transmisión</h2>
              {DEFAULT_DESTINATIONS.map((dest) => {
                const selected = config.destination === dest.id;
                return (
                  <button
                    key={dest.id}
                    onClick={() =>
                      onConfigChange({
                        ...config,
                        destination: dest.id,
                        rtmpUrl: dest.defaultUrl || config.rtmpUrl,
                      })
                    }
                    className={`flex w-full items-center justify-between rounded-xl border px-5 py-4 text-left transition-colors ${
                      selected ? 'border-[#FFD738] bg-[#14161A]' : 'border-[#23262C] bg-[#0C0D0F] hover:border-white/40'
                    }`}
                  >
                    <div>
                      <p className={`text-base font-semibold ${selected ? 'text-[#FFD738]' : 'text-white'}`}>
                        {dest.name}
                      </p>
                      <p className="mt-0.5 text-xs text-[#9CA3AF]">{dest.hint}</p>
                    </div>
                    {selected && <Check className="h-5 w-5 text-[#FFD738]" />}
                  </button>
                );
              })}
            </div>

            <div className="space-y-5 lg:col-span-5">
              <div className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-5 space-y-4">
                <div className="flex items-center justify-between gap-4">
                  <div>
                    <h3 className="text-base font-semibold text-white">Grabar mientras transmite</h3>
                    <p className="mt-0.5 text-xs text-[#9CA3AF]">Apagado por defecto para no llenar tu almacenamiento.</p>
                  </div>
                  <button
                    type="button"
                    role="switch"
                    aria-checked={config.recordWhileStreaming}
                    onClick={() =>
                      onConfigChange({ ...config, recordWhileStreaming: !config.recordWhileStreaming })
                    }
                    className={`relative h-7 w-12 shrink-0 rounded-full transition-colors ${
                      config.recordWhileStreaming ? 'bg-[#6AAC6F]' : 'bg-[#23262C]'
                    }`}
                  >
                    <span
                      className={`absolute top-1 h-5 w-5 rounded-full bg-white transition-transform ${
                        config.recordWhileStreaming ? 'left-6' : 'left-1'
                      }`}
                    />
                  </button>
                </div>

                <div className="flex items-center justify-between gap-4 border-t border-[#23262C] pt-4">
                  <div>
                    <h3 className="text-base font-semibold text-white">Silenciar micrófono en tanda</h3>
                    <p className="mt-0.5 text-xs text-[#9CA3AF]">Corta el audio al mostrar una publicidad.</p>
                  </div>
                  <button
                    type="button"
                    role="switch"
                    aria-checked={config.muteMicOnAdBreak}
                    onClick={() =>
                      onConfigChange({ ...config, muteMicOnAdBreak: !config.muteMicOnAdBreak })
                    }
                    className={`relative h-7 w-12 shrink-0 rounded-full transition-colors ${
                      config.muteMicOnAdBreak ? 'bg-[#6AAC6F]' : 'bg-[#23262C]'
                    }`}
                  >
                    <span
                      className={`absolute top-1 h-5 w-5 rounded-full bg-white transition-transform ${
                        config.muteMicOnAdBreak ? 'left-6' : 'left-1'
                      }`}
                    />
                  </button>
                </div>

                <div className="flex items-center justify-between gap-4 border-t border-[#23262C] pt-4">
                  <div>
                    <h3 className="text-base font-semibold text-white">Descargar repeticiones</h3>
                    <p className="mt-0.5 text-xs text-[#9CA3AF]">Guarda cada clip directo en tu dispositivo.</p>
                  </div>
                  <button
                    type="button"
                    role="switch"
                    aria-checked={config.autoSaveReplayToDevice}
                    onClick={() =>
                      onConfigChange({ ...config, autoSaveReplayToDevice: !config.autoSaveReplayToDevice })
                    }
                    className={`relative h-7 w-12 shrink-0 rounded-full transition-colors ${
                      config.autoSaveReplayToDevice ? 'bg-[#6AAC6F]' : 'bg-[#23262C]'
                    }`}
                  >
                    <span
                      className={`absolute top-1 h-5 w-5 rounded-full bg-white transition-transform ${
                        config.autoSaveReplayToDevice ? 'left-6' : 'left-1'
                      }`}
                    />
                  </button>
                </div>
              </div>

              <div className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-5">
                <h3 className="text-base font-semibold text-white">Duración predeterminada de repetición</h3>
                <p className="mt-1 text-xs text-[#9CA3AF]">
                  En la transmisión también podés elegir al instante entre 5, 10 o 15 s.
                </p>
                <div className="mt-4 grid grid-cols-4 gap-2">
                  {([5, 10, 15, 20] as const).map((sec) => {
                    const active = config.highlightSeconds === sec;
                    return (
                      <button
                        key={sec}
                        onClick={() => onConfigChange({ ...config, highlightSeconds: sec })}
                        className={`h-12 rounded-xl text-sm font-bold tabular-nums transition-colors ${
                          active ? 'bg-[#6AAC6F] text-black' : 'border border-[#23262C] bg-[#14161A] text-white'
                        }`}
                      >
                        {sec} s
                      </button>
                    );
                  })}
                </div>
              </div>
            </div>
          </div>
        )}

        {step === 4 && (
          <div className="space-y-8">
            {config.destination !== 'solo_grabar' ? (
              <div className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-6 space-y-4">
                <h2 className="text-base font-semibold text-white">Conexión RTMP</h2>
                <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
                  <div>
                    <label className="mb-1.5 block text-xs text-[#9CA3AF]">URL del servidor RTMP</label>
                    <input
                      value={config.rtmpUrl}
                      onChange={(e) => onConfigChange({ ...config, rtmpUrl: e.target.value })}
                      placeholder="rtmp://..."
                      className="h-11 w-full rounded-lg border border-[#23262C] bg-[#14161A] px-3 text-sm text-white"
                    />
                  </div>
                  <div>
                    <label className="mb-1.5 block text-xs text-[#9CA3AF]">Clave de transmisión (cifrada AES-256)</label>
                    <input
                      type="password"
                      value={rtmpKeyDraft}
                      onChange={(e) => setRtmpKeyDraft(e.target.value)}
                      placeholder="Nunca se muestra en logs"
                      autoComplete="off"
                      className="h-11 w-full rounded-lg border border-[#23262C] bg-[#14161A] px-3 text-sm text-white"
                    />
                  </div>
                </div>
              </div>
            ) : (
              <div className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] px-6 py-4 text-sm text-[#9CA3AF]">
                Elegiste Solo grabar: no hace falta configurar URL ni clave RTMP.
              </div>
            )}

            <div className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-6">
              <div className="flex flex-wrap items-center justify-between gap-3">
                <div>
                  <h2 className="text-base font-semibold text-white">Patrocinadores ({config.sponsors.length}/6)</h2>
                  <p className="mt-0.5 text-xs text-[#9CA3AF]">
                    Soporta PNG, JPG, WebP y videos cortos MP4/WebM en rotación automática.
                  </p>
                </div>
                {config.sponsors.length < 6 && (
                  <label className="inline-flex h-10 cursor-pointer items-center gap-2 rounded-lg bg-[#58A6D8] px-4 text-xs font-bold text-black hover:bg-[#71b8e6]">
                    <ImagePlus className="h-4 w-4" />
                    Agregar PNG/JPG/Video
                    <input
                      type="file"
                      accept={MEDIA_ACCEPT}
                      multiple
                      className="hidden"
                      onChange={(e) => handleSponsorUpload(e.target.files)}
                    />
                  </label>
                )}
              </div>

              {config.sponsors.length > 0 && (
                <div className="mt-4 grid grid-cols-3 gap-3 sm:grid-cols-6">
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
                            sponsors: config.sponsors.filter((item) => item.id !== sp.id),
                          })
                        }
                        className="absolute right-1 top-1 flex h-6 w-6 items-center justify-center rounded-full bg-[#DB3D36] text-white"
                        aria-label="Quitar patrocinador"
                      >
                        <Trash2 className="h-3 w-3" />
                      </button>
                    </div>
                  ))}
                </div>
              )}
            </div>

            <div className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-6">
              <h2 className="text-base font-semibold text-white">Tandas publicitarias y pausas (4 disponibles)</h2>
              <p className="mt-0.5 text-xs text-[#9CA3AF]">
                Subí imágenes PNG/JPG o videos MP4/WebM. Al activar una tanda publicitaria, el micrófono se silencia automáticamente.
              </p>
              <div className="mt-4 grid grid-cols-1 gap-4 md:grid-cols-2">
                {config.pauseScreens.map((ps) => (
                  <div key={ps.id} className="rounded-xl border border-[#23262C] bg-[#14161A] p-4 space-y-3">
                    <div className="flex items-center justify-between gap-2">
                      <span className="text-xs font-semibold text-[#FFD738]">
                        Pausa {ps.id} {ps.mediaType === 'video' ? '· Video' : ps.imageDataUrl ? '· Imagen' : ''}
                      </span>
                      <div className="flex items-center gap-2">
                        <label className="inline-flex h-8 cursor-pointer items-center gap-1.5 rounded-md border border-[#23262C] bg-black px-2.5 text-[11px] font-medium text-white hover:border-[#58A6D8]">
                          <Upload className="h-3 w-3" />
                          {ps.imageDataUrl ? 'Cambiar archivo' : 'Subir PNG/JPG/Video'}
                          <input
                            type="file"
                            accept={MEDIA_ACCEPT}
                            className="hidden"
                            onChange={(e) => handlePauseMediaUpload(ps.id, e.target.files?.[0])}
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
                            className="inline-flex h-8 w-8 items-center justify-center rounded-md border border-[#23262C] text-[#DB3D36]"
                            aria-label="Quitar archivo"
                          >
                            <Trash2 className="h-3.5 w-3.5" />
                          </button>
                        )}
                      </div>
                    </div>
                    <input
                      value={ps.title}
                      onChange={(e) =>
                        onConfigChange({
                          ...config,
                          pauseScreens: config.pauseScreens.map((p) =>
                            p.id === ps.id ? { ...p, title: e.target.value } : p
                          ),
                        })
                      }
                      placeholder="Título (opcional si el video ya tiene texto)"
                      className="h-9 w-full rounded-md border border-[#23262C] bg-black px-2.5 text-sm font-semibold text-white"
                    />
                    <input
                      value={ps.subtitle}
                      onChange={(e) =>
                        onConfigChange({
                          ...config,
                          pauseScreens: config.pauseScreens.map((p) =>
                            p.id === ps.id ? { ...p, subtitle: e.target.value } : p
                          ),
                        })
                      }
                      placeholder="Subtítulo"
                      className="h-9 w-full rounded-md border border-[#23262C] bg-black px-2.5 text-xs text-[#D1D5DB]"
                    />
                    <label className="flex items-center gap-2 text-xs text-[#A0A7B4] cursor-pointer">
                      <input
                        type="checkbox"
                        checked={ps.isAdBreak ?? true}
                        onChange={(e) =>
                          onConfigChange({
                            ...config,
                            pauseScreens: config.pauseScreens.map((p) =>
                              p.id === ps.id ? { ...p, isAdBreak: e.target.checked } : p
                            ),
                          })
                        }
                        className="accent-[#FFD738]"
                      />
                      Silenciar micrófono automáticamente al mostrar esta tanda
                    </label>
                  </div>
                ))}
              </div>
            </div>
          </div>
        )}
      </main>

      <footer className="sticky bottom-0 z-20 border-t border-[#23262C] bg-black/95 px-6 py-4 backdrop-blur-md">
        <div className="mx-auto flex max-w-6xl items-center justify-between">
          <button
            onClick={() => (step > 1 ? setStep(step - 1) : onCancel())}
            className="h-12 rounded-xl border border-[#23262C] bg-[#0C0D0F] px-6 text-sm font-semibold text-white hover:border-white/40"
          >
            {step > 1 ? 'Atrás' : 'Cancelar'}
          </button>
          <button
            onClick={handleNext}
            className="inline-flex h-12 items-center gap-2 rounded-xl bg-[#FFD738] px-7 text-sm font-bold text-black hover:bg-[#ffe063]"
          >
            <span>{step < 4 ? 'Siguiente' : 'Ir a transmisión'}</span>
            <ArrowRight className="h-4 w-4" />
          </button>
        </div>
      </footer>
    </div>
  );
}
