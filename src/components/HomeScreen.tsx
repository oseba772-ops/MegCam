import { Bolt, Cast, ChevronRight, Download, Newspaper, Radio, Settings, Smartphone, Video } from 'lucide-react';
import { MatchConfig, MEGCAM_ARENA_BACKDROP, MEGCAM_DEFAULT_LOGO } from '../types/megcam';
import { getSportById } from '../data/sports';

interface HomeScreenProps {
  config: MatchConfig;
  videosCount: number;
  highlightsCount: number;
  onNewMatch: () => void;
  onQuickResume: () => void;
  onOpenNews: () => void;
  onOpenCleanFeed: () => void;
  onOpenVideos: () => void;
  onOpenHighlights: () => void;
  onOpenRemote: () => void;
  onOpenSettings: () => void;
}

export function HomeScreen({
  config,
  videosCount,
  highlightsCount,
  onNewMatch,
  onQuickResume,
  onOpenNews,
  onOpenCleanFeed,
  onOpenVideos,
  onOpenHighlights,
  onOpenRemote,
  onOpenSettings,
}: HomeScreenProps) {
  const sport = getSportById(config.sportId);
  const logoSrc = config.customLogoDataUrl || MEGCAM_DEFAULT_LOGO;

  return (
    <div className="min-h-screen bg-black text-white">
      {/* Encabezado de 3 zonas */}
      <header className="sticky top-0 z-30 flex h-16 items-center justify-between gap-6 border-b border-[#23262C] bg-black/95 px-6 backdrop-blur-md">
        <a
          href="#inicio"
          onClick={(e) => e.preventDefault()}
          className="font-display flex items-center gap-3 text-2xl font-bold tracking-wide text-white whitespace-nowrap shrink-0"
        >
          <img
            src={logoSrc}
            alt="MegCam"
            referrerPolicy="no-referrer"
            className="h-9 w-9 rounded-lg object-cover border border-[#23262C]"
          />
          <span>MegCam</span>
        </a>

        <nav className="hidden md:flex items-center gap-7 text-sm font-medium text-[#A0A7B4]">
          <button onClick={onOpenVideos} className="hover:text-white transition-colors whitespace-nowrap shrink-0">
            Videos
          </button>
          <button onClick={onOpenHighlights} className="hover:text-white transition-colors whitespace-nowrap shrink-0">
            Highlights
          </button>
          <button onClick={onOpenRemote} className="hover:text-white transition-colors whitespace-nowrap shrink-0">
            Remoto Wi-Fi
          </button>
          <button onClick={onOpenSettings} className="hover:text-white transition-colors whitespace-nowrap shrink-0">
            Ajustes
          </button>
        </nav>

        <button
          onClick={onNewMatch}
          className="inline-flex h-10 items-center justify-center rounded-lg bg-[#FFD738] px-5 text-sm font-bold text-black transition-transform hover:bg-[#ffe063] active:scale-[0.98] whitespace-nowrap shrink-0"
        >
          Nuevo partido
        </button>
      </header>

      <main className="mx-auto max-w-6xl px-6 py-10 lg:py-14">
        {/* Hero dividido balanceado */}
        <section className="grid grid-cols-1 items-stretch gap-8 lg:grid-cols-12">
          <div className="flex flex-col justify-between lg:col-span-6">
            <div>
              <p className="text-sm font-medium text-[#FFD738]">
                Estudio deportivo en vivo · 18 deportes
              </p>
              <h1 className="font-display mt-3 text-5xl font-bold leading-[0.98] tracking-tight text-white [text-wrap:balance] sm:text-6xl">
                Transmití y grabá con marcador profesional incrustado
              </h1>
              <p className="mt-4 max-w-xl text-base leading-relaxed text-[#A0A7B4]">
                Configurá deporte, equipos, escudos, hasta 6 patrocinadores y 4 pantallas de pausa. Controlá el tanteador desde un segundo celular en la misma red Wi-Fi.
              </p>
            </div>

            <div className="mt-8 flex flex-wrap items-center gap-3">
              <button
                onClick={onNewMatch}
                className="inline-flex h-12 items-center gap-2 rounded-xl bg-[#FFD738] px-6 text-sm font-bold text-black transition-colors hover:bg-[#ffe063] whitespace-nowrap shrink-0"
              >
                <Radio className="h-4 w-4" />
                Nuevo partido
              </button>
              <button
                onClick={onOpenNews}
                className="inline-flex h-12 items-center gap-2 rounded-xl border border-[#DB3D36] bg-[#DB3D36]/15 px-6 text-sm font-bold text-white transition-colors hover:bg-[#DB3D36] whitespace-nowrap shrink-0"
              >
                <Newspaper className="h-4 w-4" />
                Eventos / Noticias
              </button>
              <button
                onClick={onOpenCleanFeed}
                className="inline-flex h-12 items-center gap-2 rounded-xl border border-[#58A6D8] bg-[#58A6D8]/15 px-5 text-sm font-bold text-white transition-colors hover:bg-[#58A6D8] hover:text-black whitespace-nowrap shrink-0"
              >
                <Cast className="h-4 w-4" />
                Señal limpia (vMix)
              </button>
              <button
                onClick={onQuickResume}
                className="inline-flex h-12 items-center gap-2 rounded-xl border border-[#23262C] bg-[#0C0D0F] px-5 text-sm font-semibold text-white transition-colors hover:border-[#58A6D8] hover:text-[#58A6D8] whitespace-nowrap shrink-0"
              >
                Cámara deportiva
              </button>
            </div>

            <div className="mt-6 flex flex-wrap items-center gap-x-3 gap-y-1 text-xs text-[#9CA3AF]">
              <span>Última configuración: {sport.name}</span>
              <span aria-hidden="true">·</span>
              <span>{config.home.name} vs {config.away.name}</span>
              <span aria-hidden="true">·</span>
              <span>Highlight {config.highlightSeconds}s</span>
            </div>
          </div>

          <div className="relative overflow-hidden rounded-2xl border border-[#23262C] bg-[#0C0D0F] lg:col-span-6 min-h-[280px]">
            <img
              src={MEGCAM_ARENA_BACKDROP}
              alt="Vista de cámara deportiva en estadio oscuro"
              referrerPolicy="no-referrer"
              className="h-full w-full object-cover"
            />
            <div className="absolute inset-0 bg-gradient-to-t from-black/85 via-black/25 to-black/30" />

            {/* Vista previa realista del marcador MegCam sobre la toma */}
            <div className="absolute inset-x-4 top-4 flex items-center justify-between gap-2 rounded-lg border border-white/15 bg-black/85 px-4 py-2.5 backdrop-blur-sm">
              <div className="flex items-center gap-2.5 min-w-0">
                <span className="h-6 w-1.5 shrink-0" style={{ backgroundColor: config.home.color }} />
                <span className="font-display text-lg font-bold tracking-wide text-white truncate">
                  {config.home.shortName}
                </span>
              </div>
              <span className="font-mono-tabular text-xl font-bold text-[#FFD738]">0 - 0</span>
              <div className="flex items-center gap-2.5 min-w-0">
                <span className="font-display text-lg font-bold tracking-wide text-white truncate">
                  {config.away.shortName}
                </span>
                <span className="h-6 w-1.5 shrink-0" style={{ backgroundColor: config.away.color }} />
              </div>
              <span className="hidden sm:inline font-mono-tabular text-sm font-medium text-[#58A6D8]">
                {sport.periodLabel} 1
              </span>
            </div>

            <div className="absolute inset-x-5 bottom-5 flex items-end justify-between gap-4">
              <div>
                <p className="text-sm font-semibold text-white">APK nativo Android incluido</p>
                <p className="mt-0.5 text-xs text-[#D1D5DB]">
                  Kotlin · Jetpack Compose · RootEncoder · GitHub Actions
                </p>
              </div>
              <a
                href="/api/android-project.zip"
                download="MegCam-Android-Kotlin.zip"
                className="inline-flex h-10 items-center gap-2 rounded-lg bg-[#58A6D8] px-4 text-xs font-bold text-black transition-colors hover:bg-[#71b8e6] whitespace-nowrap shrink-0"
              >
                <Download className="h-3.5 w-3.5" />
                Descargar ZIP
              </a>
            </div>
          </div>
        </section>

        {/* Accesos principales: 4 acciones limpias */}
        <section className="mt-10 grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4">
          <button
            onClick={onOpenVideos}
            className="group flex min-h-[128px] flex-col justify-between rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-5 text-left transition-colors hover:border-[#58A6D8]"
          >
            <div className="flex items-center justify-between">
              <Video className="h-6 w-6 text-[#58A6D8]" />
              <ChevronRight className="h-4 w-4 text-[#6B7280] transition-transform group-hover:translate-x-0.5 group-hover:text-white" />
            </div>
            <div>
              <p className="text-lg font-semibold text-white">Videos guardados</p>
              <p className="mt-0.5 text-xs text-[#9CA3AF] tabular-nums">
                {videosCount} {videosCount === 1 ? 'grabación' : 'grabaciones'} locales
              </p>
            </div>
          </button>

          <button
            onClick={onOpenHighlights}
            className="group flex min-h-[128px] flex-col justify-between rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-5 text-left transition-colors hover:border-[#6AAC6F]"
          >
            <div className="flex items-center justify-between">
              <Bolt className="h-6 w-6 text-[#6AAC6F]" />
              <ChevronRight className="h-4 w-4 text-[#6B7280] transition-transform group-hover:translate-x-0.5 group-hover:text-white" />
            </div>
            <div>
              <p className="text-lg font-semibold text-white">Highlights</p>
              <p className="mt-0.5 text-xs text-[#9CA3AF] tabular-nums">
                {highlightsCount} {highlightsCount === 1 ? 'clip destacado' : 'clips destacados'}
              </p>
            </div>
          </button>

          <button
            onClick={onOpenRemote}
            className="group flex min-h-[128px] flex-col justify-between rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-5 text-left transition-colors hover:border-[#FFD738]"
          >
            <div className="flex items-center justify-between">
              <Smartphone className="h-6 w-6 text-[#FFD738]" />
              <ChevronRight className="h-4 w-4 text-[#6B7280] transition-transform group-hover:translate-x-0.5 group-hover:text-white" />
            </div>
            <div>
              <p className="text-lg font-semibold text-white">Control remoto</p>
              <p className="mt-0.5 text-xs text-[#9CA3AF]">Segundo celular por código</p>
            </div>
          </button>

          <button
            onClick={onOpenSettings}
            className="group flex min-h-[128px] flex-col justify-between rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-5 text-left transition-colors hover:border-white/50"
          >
            <div className="flex items-center justify-between">
              <Settings className="h-6 w-6 text-white" />
              <ChevronRight className="h-4 w-4 text-[#6B7280] transition-transform group-hover:translate-x-0.5 group-hover:text-white" />
            </div>
            <div>
              <p className="text-lg font-semibold text-white">Ajustes y APK</p>
              <p className="mt-0.5 text-xs text-[#9CA3AF]">Clave cifrada, logo y código</p>
            </div>
          </button>
        </section>

        <footer className="mt-10 border-t border-[#23262C] pt-5 text-center text-xs text-[#9CA3AF]">
          MegCam · Creador: <span className="font-semibold text-white">Sebastián Ojeda</span>
        </footer>
      </main>
    </div>
  );
}
