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
import { drawBroadcastFrame, readFileAsDataUrl } from '../lib/overlayCanvas';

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
  'Equipos y marcador',
  'Destino y grabación',
  'RTMP, patrocinadores y pausas',
];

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
      homeScore: config.sportId === 'basquet' ? 24 : config.sportId === 'cricket' ? 48 : 2,
      awayScore: config.sportId === 'basquet' ? 21 : config.sportId === 'cricket' ? 36 : 1,
      homeSets: 1,
      awaySets: 0,
      tennisHomePoint: 2,
      tennisAwayPoint: 1,
      timerSeconds: 742,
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
    if (isHome) {
      onConfigChange({ ...config, home: { ...config.home, crestDataUrl: dataUrl } });
    } else {
      onConfigChange({ ...config, away: { ...config.away, crestDataUrl: dataUrl } });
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
      added.push({ id: `${Date.now()}_${i}`, name: f.name, dataUrl });
    }
    onConfigChange({ ...config, sponsors: [...config.sponsors, ...added].slice(0, 6) });
  }

  async function handlePauseImageUpload(pauseId: number, file: File | undefined) {
    if (!file) return;
    const dataUrl = await readFileAsDataUrl(file);
    onConfigChange({
      ...config,
      pauseScreens: config.pauseScreens.map((p) => (p.id === pauseId ? { ...p, imageDataUrl: dataUrl } : p)),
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
        {/* PASO 1: 18 DEPORTES */}
        {step === 1 && (
          <div>
            <p className="mb-5 text-sm text-[#A0A7B4]">
              Cada deporte aplica automáticamente sus reglas reales de puntaje, sets, cuartos, tiempos o innings.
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

        {/* PASO 2: EQUIPOS, ESCUDOS, ESTILO Y VISTA PREVIA */}
        {step === 2 && (
          <div className="grid grid-cols-1 gap-8 lg:grid-cols-12">
            <div className="space-y-6 lg:col-span-6">
              {/* Equipo Local */}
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
                    {config.home.crestDataUrl ? 'Cambiar escudo' : 'Subir escudo'}
                    <input
                      type="file"
                      accept="image/*"
                      className="hidden"
                      onChange={(e) => handleCrestUpload(true, e.target.files?.[0])}
                    />
                  </label>
                </div>
              </div>

              {/* Equipo Visitante */}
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
                    {config.away.crestDataUrl ? 'Cambiar escudo' : 'Subir escudo'}
                    <input
                      type="file"
                      accept="image/*"
                      className="hidden"
                      onChange={(e) => handleCrestUpload(false, e.target.files?.[0])}
                    />
                  </label>
                </div>
              </div>

              {/* Estilos de marcador */}
              <div className="grid grid-cols-2 gap-3">
                {SCOREBOARD_STYLES.map((st) => {
                  const selected = config.scoreboardStyle === st.id;
                  return (
                    <button
                      key={st.id}
                      onClick={() => onConfigChange({ ...config, scoreboardStyle: st.id })}
                      className={`rounded-xl border p-4 text-left transition-colors ${
                        selected ? 'border-[#FFD738] bg-[#14161A]' : 'border-[#23262C] bg-[#0C0D0F] hover:border-white/40'
                      }`}
                    >
                      <p className={`text-sm font-semibold ${selected ? 'text-[#FFD738]' : 'text-white'}`}>{st.name}</p>
                      <p className="mt-1 text-xs text-[#9CA3AF]">{st.desc}</p>
                    </button>
                  );
                })}
              </div>
            </div>

            <div className="lg:col-span-6 space-y-3">
              <p className="text-xs font-medium text-[#9CA3AF]">
                Vista previa real incrustada · {currentSport.name}
              </p>
              <div className="overflow-hidden rounded-2xl border border-[#23262C] bg-black">
                <canvas ref={previewCanvasRef} width={1280} height={720} className="block w-full h-auto" />
              </div>
            </div>
          </div>
        )}

        {/* PASO 3: DESTINO, GRABAR MIENTRAS TRANSMITE, HIGHLIGHT */}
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

            <div className="space-y-6 lg:col-span-5">
              <div className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-5">
                <div className="flex items-center justify-between gap-4">
                  <div>
                    <h3 className="text-base font-semibold text-white">Grabar mientras transmite</h3>
                    <p className="mt-1 text-xs text-[#9CA3AF]">
                      Guarda copia local en la galería con marcador incrustado.
                    </p>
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
              </div>

              <div className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-5">
                <h3 className="text-base font-semibold text-white">Duración de highlight</h3>
                <p className="mt-1 text-xs text-[#9CA3AF]">
                  Cantidad de segundos previos que se recortan al tocar Guardar highlight.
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

        {/* PASO 4: RTMP, HASTA 6 PATROCINADORES Y 4 PANTALLAS DE PAUSA */}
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
                    <label className="mb-1.5 block text-xs text-[#9CA3AF]">Clave de transmisión (se cifra AES-256)</label>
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
                <p className="text-xs text-[#58A6D8]">
                  Nota: el navegador web no permite emitir RTMP directo por TCP; usá la clave aquí para sincronizarla con tu configuración y el proyecto Android APK usa RootEncoder para emitir RTMP real.
                </p>
              </div>
            ) : (
              <div className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] px-6 py-4 text-sm text-[#9CA3AF]">
                Elegiste Solo grabar: no hace falta configurar URL ni clave RTMP.
              </div>
            )}

            {/* Hasta 6 patrocinadores */}
            <div className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-6">
              <div className="flex flex-wrap items-center justify-between gap-3">
                <div>
                  <h2 className="text-base font-semibold text-white">Logos de patrocinadores ({config.sponsors.length}/6)</h2>
                  <p className="mt-0.5 text-xs text-[#9CA3AF]">
                    Rotan automáticamente en la esquina superior derecha del video transmitido y grabado.
                  </p>
                </div>
                {config.sponsors.length < 6 && (
                  <label className="inline-flex h-10 cursor-pointer items-center gap-2 rounded-lg bg-[#58A6D8] px-4 text-xs font-bold text-black hover:bg-[#71b8e6]">
                    <ImagePlus className="h-4 w-4" />
                    Agregar logos
                    <input
                      type="file"
                      accept="image/*"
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
                    <div key={sp.id} className="relative flex aspect-video items-center justify-center rounded-lg border border-[#23262C] bg-black p-2">
                      <img src={sp.dataUrl} alt={sp.name} className="max-h-full max-w-full object-contain" />
                      <button
                        onClick={() =>
                          onConfigChange({
                            ...config,
                            sponsors: config.sponsors.filter((item) => item.id !== sp.id),
                          })
                        }
                        className="absolute -right-1.5 -top-1.5 flex h-6 w-6 items-center justify-center rounded-full bg-[#DB3D36] text-white"
                        aria-label="Quitar patrocinador"
                      >
                        <Trash2 className="h-3 w-3" />
                      </button>
                    </div>
                  ))}
                </div>
              )}
            </div>

            {/* 4 Pantallas de pausa */}
            <div className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-6">
              <h2 className="text-base font-semibold text-white">Pantallas de pausa (4 disponibles)</h2>
              <p className="mt-0.5 text-xs text-[#9CA3AF]">
                Se incrustan a pantalla completa durante entretenimientos, tiempos muertos o problemas técnicos.
              </p>
              <div className="mt-4 grid grid-cols-1 gap-4 md:grid-cols-2">
                {config.pauseScreens.map((ps) => (
                  <div key={ps.id} className="rounded-xl border border-[#23262C] bg-[#14161A] p-4 space-y-2.5">
                    <div className="flex items-center justify-between">
                      <span className="text-xs font-semibold text-[#FFD738]">Pausa {ps.id}</span>
                      <label className="inline-flex h-8 cursor-pointer items-center gap-1.5 rounded-md border border-[#23262C] bg-black px-2.5 text-[11px] font-medium text-white hover:border-[#58A6D8]">
                        <Upload className="h-3 w-3" />
                        {ps.imageDataUrl ? 'Cambiar fondo' : 'Subir imagen'}
                        <input
                          type="file"
                          accept="image/*"
                          className="hidden"
                          onChange={(e) => handlePauseImageUpload(ps.id, e.target.files?.[0])}
                        />
                      </label>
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
                      className="h-9 w-full rounded-md border border-[#23262C] bg-black px-2.5 text-xs text-[#D1D5DB]"
                    />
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
