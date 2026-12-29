import { FormEvent, useEffect, useState } from 'react';
import {
  AlertTriangle,
  ArrowLeft,
  Cloud,
  LogIn,
  LogOut,
  Mic,
  MicOff,
  Newspaper,
  Pause,
  Play,
  Plus,
  Radio,
  Repeat,
  RotateCcw,
  Send,
  Trash2,
  Trophy,
  User,
} from 'lucide-react';
import { formatTimer, getScoreActions } from '../data/sports';
import { NEWS_THEMES, NewsThemeId, SportId } from '../types/megcam';
import { useFirebaseAuth } from './FirebaseAuthContext';
import {
  addRoomHeadline,
  CloudHeadline,
  CloudRemoteRoom,
  deleteRoomHeadline,
  formatFriendlyRemoteError,
  getCloudRoom,
  isValidRoomCode,
  sendAssistantNewsUpdate,
  sendAssistantPauseOrMic,
  sendAssistantSportsCommand,
  subscribeCloudRoom,
  subscribeRoomHeadlines,
} from '../lib/cloudRemote';

interface RemoteControllerScreenProps {
  initialCode?: string;
  onBack: () => void;
}

export function RemoteControllerScreen({ initialCode = '', onBack }: RemoteControllerScreenProps) {
  const { user, authReady, authLoading, authError, signIn, signOut } = useFirebaseAuth();
  const [codeInput, setCodeInput] = useState(initialCode);
  const [activeCode, setActiveCode] = useState<string | null>(null);
  const [room, setRoom] = useState<CloudRemoteRoom | null>(null);
  const [headlines, setHeadlines] = useState<CloudHeadline[]>([]);
  const [connecting, setConnecting] = useState(false);
  const [sending, setSending] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  // Borradores locales para evitar escrituras por cada tecla en Firestore
  const [headlineDraft, setHeadlineDraft] = useState('');
  const [subDraft, setSubDraft] = useState('');
  const [channelDraft, setChannelDraft] = useState('');
  const [locationDraft, setLocationDraft] = useState('');
  const [speakerNameDraft, setSpeakerNameDraft] = useState('');
  const [speakerRoleDraft, setSpeakerRoleDraft] = useState('');
  const [tickerDraft, setTickerDraft] = useState('');
  const [bannerDraft, setBannerDraft] = useState('');
  const [newQueueTitle, setNewQueueTitle] = useState('');
  const [newQueueSub, setNewQueueSub] = useState('');
  const [draftsInitializedFor, setDraftsInitializedFor] = useState<string | null>(null);

  function flashNotice(msg: string) {
    setNotice(msg);
    window.setTimeout(() => {
      setNotice((prev) => (prev === msg ? null : prev));
    }, 2400);
  }

  function hydrateDrafts(r: CloudRemoteRoom) {
    setHeadlineDraft(r.headline);
    setSubDraft(r.subheadline);
    setChannelDraft(r.channelName);
    setLocationDraft(r.location);
    setSpeakerNameDraft(r.speakerName);
    setSpeakerRoleDraft(r.speakerRole);
    setTickerDraft(r.tickerText);
    setBannerDraft(r.sportsBannerText);
  }

  async function connectToRoom(rawCode: string) {
    setError(null);
    const trimmed = rawCode.trim();
    if (!isValidRoomCode(trimmed)) {
      setError('Ingresá el código numérico de 6 dígitos que muestra el conductor.');
      return;
    }
    if (!user) {
      setError('Primero iniciá sesión con Google para conectarte a la sala.');
      return;
    }
    setConnecting(true);
    try {
      const data = await getCloudRoom(trimmed);
      if (!data) {
        setError('No existe ninguna sala con ese código. Verificalo con el conductor.');
        return;
      }
      if (!data.isLive) {
        setError('Esta sala fue cerrada por el conductor.');
        return;
      }
      setRoom(data);
      hydrateDrafts(data);
      setDraftsInitializedFor(trimmed);
      setActiveCode(trimmed);
    } catch (err) {
      setError(formatFriendlyRemoteError(err));
    } finally {
      setConnecting(false);
    }
  }

  // Conexión automática cuando se abre un enlace ?remote=XXXXXX y el usuario ya está autenticado
  useEffect(() => {
    if (!authReady || !user || activeCode) return;
    if (initialCode && isValidRoomCode(initialCode)) {
      void connectToRoom(initialCode);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [authReady, user, initialCode]);

  // Escucha en tiempo real de la sala y la cola de titulares
  useEffect(() => {
    if (!authReady || !user || !activeCode) return;
    const unsubRoom = subscribeCloudRoom(
      activeCode,
      (next) => {
        setRoom(next);
        if (draftsInitializedFor !== activeCode) {
          hydrateDrafts(next);
          setDraftsInitializedFor(activeCode);
        }
      },
      (err) => setError(formatFriendlyRemoteError(err))
    );
    const unsubHeadlines = subscribeRoomHeadlines(
      activeCode,
      (items) => setHeadlines(items),
      () => {}
    );
    return () => {
      unsubRoom();
      unsubHeadlines();
    };
  }, [authReady, user, activeCode, draftsInitializedFor]);

  async function runAction(fn: () => Promise<void>, okMessage?: string) {
    setError(null);
    setSending(true);
    try {
      await fn();
      if (okMessage) flashNotice(okMessage);
    } catch (err) {
      setError(formatFriendlyRemoteError(err));
    } finally {
      setSending(false);
    }
  }

  function handleSubmit(e: FormEvent) {
    e.preventDefault();
    void connectToRoom(codeInput);
  }

  function disconnect() {
    setActiveCode(null);
    setRoom(null);
    setHeadlines([]);
    setDraftsInitializedFor(null);
    setError(null);
  }

  return (
    <div className="min-h-screen bg-black text-white pb-12">
      <header className="sticky top-0 z-20 flex h-16 items-center justify-between gap-3 border-b border-[#23262C] bg-black/95 px-4 backdrop-blur-md">
        <div className="flex items-center gap-3 min-w-0">
          <button
            onClick={activeCode ? disconnect : onBack}
            className="inline-flex h-10 w-10 shrink-0 items-center justify-center rounded-lg border border-[#23262C] bg-[#0C0D0F] text-white"
            aria-label="Volver"
          >
            <ArrowLeft className="h-5 w-5" />
          </button>
          <div className="min-w-0">
            <h1 className="font-display text-xl font-bold tracking-wide truncate">
              Asistente remoto 4G/5G
            </h1>
            {room && activeCode && (
              <p className="text-[11px] font-semibold text-[#6AAC6F] truncate">
                Sala {activeCode} · {room.mode === 'news' ? 'Eventos / Noticias' : room.sportName}
              </p>
            )}
          </div>
        </div>

        {user && (
          <button
            onClick={() => {
              disconnect();
              void signOut();
            }}
            className="inline-flex h-9 items-center gap-1.5 rounded-lg border border-[#23262C] bg-[#0C0D0F] px-3 text-xs text-[#9CA3AF] hover:text-white"
          >
            <LogOut className="h-3.5 w-3.5" />
            Salir
          </button>
        )}
      </header>

      {notice && (
        <div className="fixed left-1/2 top-[72px] z-40 -translate-x-1/2 rounded-xl border border-[#FFD738]/70 bg-black/95 px-4 py-2 text-xs font-bold text-[#FFD738] shadow-lg">
          {notice}
        </div>
      )}

      <main className="mx-auto max-w-2xl px-4 py-6">
        {!authReady ? (
          <div className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-8 text-center text-sm text-[#9CA3AF]">
            Preparando conexión segura...
          </div>
        ) : !user ? (
          <div className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-6 space-y-4">
            <div className="flex items-center gap-2.5 text-[#58A6D8]">
              <Cloud className="h-6 w-6" />
              <span className="text-base font-bold text-white">Control remoto por internet</span>
            </div>
            <p className="text-sm text-[#9CA3AF]">
              Iniciá sesión con tu cuenta de Google para conectarte a la transmisión desde cualquier lugar (Wi-Fi, 4G o 5G) usando el código de 6 dígitos.
            </p>
            {authError && <p className="text-xs text-[#DB3D36]">{authError}</p>}
            <button
              onClick={signIn}
              disabled={authLoading}
              className="inline-flex h-12 w-full items-center justify-center gap-2 rounded-xl bg-[#FFD738] text-sm font-bold text-black hover:bg-[#ffe063] disabled:opacity-50"
            >
              <LogIn className="h-4 w-4" />
              {authLoading ? 'Iniciando sesión...' : 'Continuar con Google'}
            </button>
          </div>
        ) : !room || !activeCode ? (
          <form onSubmit={handleSubmit} className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-6 space-y-4">
            <div className="flex items-center gap-2.5 text-[#FFD738]">
              <Cloud className="h-5 w-5" />
              <span className="font-bold">Ingresar a una sala</span>
            </div>
            <p className="text-sm text-[#9CA3AF]">
              Escribí el código de 6 dígitos que aparece en la pantalla del conductor para controlar títulos, banners, pausas o marcador en vivo.
            </p>
            <input
              type="text"
              inputMode="numeric"
              maxLength={6}
              value={codeInput}
              onChange={(e) => setCodeInput(e.target.value.replace(/\D/g, ''))}
              placeholder="Ej: 482910"
              className="font-mono-tabular h-14 w-full rounded-xl border border-[#23262C] bg-[#14161A] px-4 text-center text-2xl font-bold tracking-[0.25em] text-white"
            />
            {error && <p className="text-sm text-[#DB3D36]">{error}</p>}
            <button
              type="submit"
              disabled={connecting}
              className="h-12 w-full rounded-xl bg-[#FFD738] text-sm font-bold text-black hover:bg-[#ffe063] disabled:opacity-50"
            >
              {connecting ? 'Conectando...' : 'Conectar a la transmisión'}
            </button>
          </form>
        ) : (
          <div className="space-y-4">
            {!room.isLive && (
              <div className="rounded-xl border border-[#DB3D36] bg-[#DB3D36]/15 p-3 text-center text-xs font-bold text-[#DB3D36]">
                El conductor cerró esta sala. Esperando reactivación...
              </div>
            )}

            {/* Barra global rápida: Micrófono + Estado en vivo / Pausas 1-4 */}
            <div className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-4 space-y-3">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div className="flex items-center gap-2 text-xs font-bold text-[#D1D5DB]">
                  {room.mode === 'news' ? (
                    <Newspaper className="h-4 w-4 text-[#DB3D36]" />
                  ) : (
                    <Trophy className="h-4 w-4 text-[#FFD738]" />
                  )}
                  <span>{room.ownerName}</span>
                </div>

                <button
                  disabled={sending || !room.isLive}
                  onClick={() =>
                    runAction(
                      () =>
                        sendAssistantPauseOrMic(activeCode, 'mic_toggle', {
                          micMuted: !room.micMuted,
                        }),
                      room.micMuted ? 'Micrófono activado' : 'Micrófono silenciado'
                    )
                  }
                  className={`inline-flex h-10 items-center gap-2 rounded-xl px-4 text-xs font-bold ${
                    room.micMuted
                      ? 'bg-[#DB3D36] text-white'
                      : 'border border-[#6AAC6F] bg-[#6AAC6F]/15 text-[#6AAC6F]'
                  } disabled:opacity-50`}
                >
                  {room.micMuted ? <MicOff className="h-4 w-4" /> : <Mic className="h-4 w-4" />}
                  {room.micMuted ? 'MIC SILENCIADO' : 'MIC EN VIVO'}
                </button>
              </div>

              <div className="grid grid-cols-5 gap-1.5">
                <button
                  disabled={sending || !room.isLive}
                  onClick={() =>
                    runAction(
                      () => sendAssistantPauseOrMic(activeCode, 'pause', { activePauseId: 0 }),
                      'De vuelta al vivo'
                    )
                  }
                  className={`h-10 rounded-lg text-[11px] font-bold ${
                    room.activePauseId === 0
                      ? 'bg-[#6AAC6F] text-black'
                      : 'border border-[#23262C] bg-[#14161A] text-white'
                  } disabled:opacity-50`}
                >
                  En vivo
                </button>
                {[1, 2, 3, 4].map((id) => (
                  <button
                    key={id}
                    disabled={sending || !room.isLive}
                    onClick={() =>
                      runAction(
                        () => sendAssistantPauseOrMic(activeCode, 'pause', { activePauseId: id }),
                        `Pausa / Tanda ${id} al aire`
                      )
                    }
                    className={`h-10 rounded-lg text-[11px] font-bold ${
                      room.activePauseId === id
                        ? 'bg-[#FFD738] text-black'
                        : 'border border-[#23262C] bg-[#14161A] text-white'
                    } disabled:opacity-50`}
                  >
                    Pausa {id}
                  </button>
                ))}
              </div>
            </div>

            {room.mode === 'news' ? (
              <>
                {/* Urgente + Temas visuales */}
                <div className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-4 space-y-3">
                  <button
                    disabled={sending || !room.isLive}
                    onClick={() =>
                      runAction(
                        () =>
                          sendAssistantNewsUpdate(activeCode, {
                            breakingActive: !room.breakingActive,
                          }),
                        room.breakingActive ? 'Último momento quitado' : '¡ÚLTIMO MOMENTO AL AIRE!'
                      )
                    }
                    className={`inline-flex h-12 w-full items-center justify-center gap-2 rounded-xl text-sm font-extrabold tracking-wide ${
                      room.breakingActive
                        ? 'bg-[#FFD738] text-black'
                        : 'bg-[#DB3D36] text-white'
                    } disabled:opacity-50`}
                  >
                    <AlertTriangle className="h-5 w-5" />
                    {room.breakingActive ? 'DESACTIVAR ÚLTIMO MOMENTO' : 'ACTIVAR ÚLTIMO MOMENTO'}
                  </button>

                  <div className="grid grid-cols-2 sm:grid-cols-4 gap-1.5">
                    {NEWS_THEMES.map((t) => (
                      <button
                        key={t.id}
                        disabled={sending || !room.isLive}
                        onClick={() =>
                          runAction(
                            () =>
                              sendAssistantNewsUpdate(activeCode, {
                                newsTheme: t.id as NewsThemeId,
                              }),
                            `Estilo: ${t.name}`
                          )
                        }
                        className={`rounded-lg border px-2 py-2 text-xs font-bold ${
                          room.newsTheme === t.id
                            ? 'border-white'
                            : 'border-[#23262C] bg-[#14161A] text-[#9CA3AF]'
                        } disabled:opacity-50`}
                        style={
                          room.newsTheme === t.id
                            ? { backgroundColor: t.primary, color: t.id === 'entrevista' ? '#000' : '#fff' }
                            : undefined
                        }
                      >
                        {t.name}
                      </button>
                    ))}
                  </div>
                </div>

                {/* Zócalo principal */}
                <div className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-4 space-y-3">
                  <div className="flex items-center justify-between">
                    <div className="flex items-center gap-2">
                      <Radio className="h-4 w-4 text-[#DB3D36]" />
                      <h2 className="text-sm font-bold">ZÓCALO PRINCIPAL</h2>
                    </div>
                    <button
                      disabled={sending || !room.isLive}
                      onClick={() =>
                        runAction(
                          () =>
                            sendAssistantNewsUpdate(activeCode, {
                              lowerThirdVisible: !room.lowerThirdVisible,
                            }),
                          room.lowerThirdVisible ? 'Zócalo ocultado' : 'Zócalo al aire'
                        )
                      }
                      className={`rounded-lg px-3.5 py-1.5 text-xs font-bold ${
                        room.lowerThirdVisible ? 'bg-[#6AAC6F] text-black' : 'bg-[#23262C] text-white'
                      }`}
                    >
                      {room.lowerThirdVisible ? 'AL AIRE' : 'OCULTO'}
                    </button>
                  </div>

                  <div className="grid grid-cols-2 gap-2">
                    <input
                      value={channelDraft}
                      maxLength={40}
                      onChange={(e) => setChannelDraft(e.target.value)}
                      placeholder="Canal (Ej: EN VIVO)"
                      className="rounded-xl border border-[#2A2E37] bg-black px-3 py-2 text-xs text-white"
                    />
                    <input
                      value={locationDraft}
                      maxLength={60}
                      onChange={(e) => setLocationDraft(e.target.value)}
                      placeholder="Lugar / Ciudad"
                      className="rounded-xl border border-[#2A2E37] bg-black px-3 py-2 text-xs text-white"
                    />
                  </div>
                  <input
                    value={headlineDraft}
                    maxLength={160}
                    onChange={(e) => setHeadlineDraft(e.target.value)}
                    placeholder="Titular principal..."
                    className="w-full rounded-xl border border-[#2A2E37] bg-black px-3 py-2.5 text-sm font-bold text-white"
                  />
                  <input
                    value={subDraft}
                    maxLength={220}
                    onChange={(e) => setSubDraft(e.target.value)}
                    placeholder="Subtítulo o bajada..."
                    className="w-full rounded-xl border border-[#2A2E37] bg-black px-3 py-2 text-xs text-white"
                  />
                  <button
                    disabled={sending || !room.isLive}
                    onClick={() =>
                      runAction(
                        () =>
                          sendAssistantNewsUpdate(activeCode, {
                            channelName: channelDraft,
                            location: locationDraft,
                            headline: headlineDraft,
                            subheadline: subDraft,
                            lowerThirdVisible: true,
                          }),
                        'Zócalo actualizado al aire'
                      )
                    }
                    className="inline-flex h-11 w-full items-center justify-center gap-2 rounded-xl bg-[#FFD738] text-xs font-extrabold text-black disabled:opacity-50"
                  >
                    <Send className="h-4 w-4" />
                    ENVIAR ZÓCALO AL AIRE
                  </button>
                </div>

                {/* Cola compartida de titulares */}
                <div className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-4 space-y-2.5">
                  <h2 className="text-sm font-bold text-white">COLA DE TITULARES RÁPIDOS</h2>
                  <div className="flex gap-2">
                    <input
                      value={newQueueTitle}
                      maxLength={160}
                      onChange={(e) => setNewQueueTitle(e.target.value)}
                      placeholder="Nuevo titular..."
                      className="min-w-0 flex-1 rounded-lg border border-[#2A2E37] bg-black px-2.5 py-2 text-xs text-white"
                    />
                    <input
                      value={newQueueSub}
                      maxLength={220}
                      onChange={(e) => setNewQueueSub(e.target.value)}
                      placeholder="Bajada"
                      className="w-28 rounded-lg border border-[#2A2E37] bg-black px-2.5 py-2 text-xs text-white"
                    />
                    <button
                      disabled={sending || !room.isLive || !newQueueTitle.trim()}
                      onClick={() => {
                        const t = newQueueTitle;
                        const s = newQueueSub;
                        setNewQueueTitle('');
                        setNewQueueSub('');
                        void runAction(() => addRoomHeadline(activeCode, t, s), 'Guardado en la cola');
                      }}
                      className="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-lg bg-[#58A6D8] text-black disabled:opacity-50"
                      aria-label="Agregar titular"
                    >
                      <Plus className="h-4 w-4" />
                    </button>
                  </div>

                  <div className="max-h-52 space-y-1.5 overflow-y-auto">
                    {headlines.length === 0 ? (
                      <p className="text-xs text-[#6B7280]">No hay titulares guardados aún.</p>
                    ) : (
                      headlines.map((h) => (
                        <div
                          key={h.id}
                          className="flex items-center justify-between gap-2 rounded-xl border border-[#23262C] bg-black px-3 py-2"
                        >
                          <div className="min-w-0 flex-1">
                            <p className="truncate text-xs font-bold text-white">{h.title}</p>
                            {h.subtitle && (
                              <p className="truncate text-[10px] text-[#9CA3AF]">{h.subtitle}</p>
                            )}
                          </div>
                          <button
                            disabled={sending || !room.isLive}
                            onClick={() => {
                              setHeadlineDraft(h.title);
                              setSubDraft(h.subtitle);
                              void runAction(
                                () =>
                                  sendAssistantNewsUpdate(activeCode, {
                                    headline: h.title,
                                    subheadline: h.subtitle,
                                    lowerThirdVisible: true,
                                  }),
                                'Titular lanzado al aire'
                              );
                            }}
                            className="rounded-lg bg-[#FFD738] px-2.5 py-1.5 text-[11px] font-bold text-black shrink-0"
                          >
                            Al aire
                          </button>
                          <button
                            disabled={sending}
                            onClick={() =>
                              void runAction(
                                () => deleteRoomHeadline(activeCode, h.id),
                                'Titular eliminado'
                              )
                            }
                            className="text-[#DB3D36] p-1"
                            aria-label="Borrar titular"
                          >
                            <Trash2 className="h-3.5 w-3.5" />
                          </button>
                        </div>
                      ))
                    )}
                  </div>
                </div>

                {/* Placa de orador / invitado */}
                <div className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-4 space-y-2.5">
                  <div className="flex items-center justify-between">
                    <div className="flex items-center gap-2">
                      <User className="h-4 w-4 text-[#FFD738]" />
                      <h2 className="text-sm font-bold">PLACA DE ORADOR / INVITADO</h2>
                    </div>
                    <button
                      disabled={sending || !room.isLive}
                      onClick={() =>
                        runAction(
                          () =>
                            sendAssistantNewsUpdate(activeCode, {
                              speakerVisible: !room.speakerVisible,
                            }),
                          room.speakerVisible ? 'Placa oculta' : 'Placa al aire'
                        )
                      }
                      className={`rounded-lg px-3 py-1.5 text-xs font-bold ${
                        room.speakerVisible ? 'bg-[#FFD738] text-black' : 'bg-[#23262C] text-white'
                      }`}
                    >
                      {room.speakerVisible ? 'AL AIRE' : 'OCULTO'}
                    </button>
                  </div>
                  <div className="grid grid-cols-1 sm:grid-cols-2 gap-2">
                    <input
                      value={speakerNameDraft}
                      maxLength={80}
                      onChange={(e) => setSpeakerNameDraft(e.target.value)}
                      placeholder="Nombre y apellido"
                      className="rounded-xl border border-[#2A2E37] bg-black px-3 py-2 text-xs font-bold text-white"
                    />
                    <input
                      value={speakerRoleDraft}
                      maxLength={100}
                      onChange={(e) => setSpeakerRoleDraft(e.target.value)}
                      placeholder="Cargo / Rol"
                      className="rounded-xl border border-[#2A2E37] bg-black px-3 py-2 text-xs text-white"
                    />
                  </div>
                  <button
                    disabled={sending || !room.isLive}
                    onClick={() =>
                      runAction(
                        () =>
                          sendAssistantNewsUpdate(activeCode, {
                            speakerName: speakerNameDraft,
                            speakerRole: speakerRoleDraft,
                            speakerVisible: true,
                          }),
                        'Placa de orador actualizada'
                      )
                    }
                    className="h-10 w-full rounded-xl bg-[#58A6D8] text-xs font-bold text-black disabled:opacity-50"
                  >
                    Mostrar placa al aire
                  </button>
                </div>

                {/* Marquesina / Ticker */}
                <div className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-4 space-y-2.5">
                  <div className="flex items-center justify-between">
                    <div className="flex items-center gap-2">
                      <Repeat className="h-4 w-4 text-[#58A6D8]" />
                      <h2 className="text-sm font-bold">MARQUESINA / TICKER</h2>
                    </div>
                    <button
                      disabled={sending || !room.isLive}
                      onClick={() =>
                        runAction(
                          () =>
                            sendAssistantNewsUpdate(activeCode, {
                              tickerEnabled: !room.tickerEnabled,
                            }),
                          room.tickerEnabled ? 'Marquesina oculta' : 'Marquesina visible'
                        )
                      }
                      className={`rounded-lg px-3 py-1.5 text-xs font-bold ${
                        room.tickerEnabled ? 'bg-[#58A6D8] text-black' : 'bg-[#23262C] text-white'
                      }`}
                    >
                      {room.tickerEnabled ? 'VISIBLE' : 'OCULTO'}
                    </button>
                  </div>
                  <textarea
                    value={tickerDraft}
                    maxLength={500}
                    onChange={(e) => setTickerDraft(e.target.value)}
                    rows={3}
                    placeholder="Textos separados por · ..."
                    className="w-full resize-none rounded-xl border border-[#2A2E37] bg-black px-3 py-2 text-xs text-white"
                  />
                  <button
                    disabled={sending || !room.isLive}
                    onClick={() =>
                      runAction(
                        () =>
                          sendAssistantNewsUpdate(activeCode, {
                            tickerText: tickerDraft,
                            tickerEnabled: true,
                          }),
                        'Marquesina actualizada'
                      )
                    }
                    className="h-10 w-full rounded-xl bg-[#58A6D8] text-xs font-bold text-black disabled:opacity-50"
                  >
                    Actualizar marquesina
                  </button>
                </div>
              </>
            ) : (
              /* MODO DEPORTES EN LA NUBE */
              <>
                <div className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-5">
                  <div className="flex items-center justify-between text-xs text-[#9CA3AF]">
                    <span>{room.sportName} · {room.addedTimeMinutes > 0 ? `+${room.addedTimeMinutes}' extra` : ''}</span>
                    <span className="font-semibold text-[#FFD738]">{room.periodLabel}</span>
                  </div>
                  <div className="font-mono-tabular my-4 text-center text-5xl font-bold text-white">
                    {formatTimer(room.timerSeconds)}
                  </div>
                  <div className="flex gap-2">
                    <button
                      disabled={sending || !room.isLive}
                      onClick={() => runAction(() => sendAssistantSportsCommand(activeCode, 'timer_toggle'))}
                      className="inline-flex h-12 flex-1 items-center justify-center gap-2 rounded-xl bg-[#58A6D8] text-sm font-bold text-black"
                    >
                      {room.timerRunning ? <Pause className="h-4 w-4" /> : <Play className="h-4 w-4" />}
                      {room.timerRunning ? 'Pausar reloj' : 'Iniciar reloj'}
                    </button>
                    <button
                      disabled={sending || !room.isLive}
                      onClick={() => runAction(() => sendAssistantSportsCommand(activeCode, 'timer_reset'))}
                      className="inline-flex h-12 items-center justify-center gap-1.5 rounded-xl border border-[#23262C] bg-[#14161A] px-4 text-sm font-semibold text-white"
                    >
                      <RotateCcw className="h-4 w-4" />
                      Reiniciar
                    </button>
                  </div>
                </div>

                <div className="grid grid-cols-2 gap-3">
                  <div className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-4">
                    <p className="truncate text-xs text-[#9CA3AF]">{room.homeName}</p>
                    <p className="font-mono-tabular mt-1 text-center text-5xl font-bold text-white">
                      {room.homeDisplay}
                    </p>
                    <div className="mt-3 grid grid-cols-2 gap-2">
                      {getScoreActions((room.sportId as SportId) || 'futbol').map((act) => (
                        <button
                          key={`h-${act.label}`}
                          disabled={sending || !room.isLive}
                          onClick={() =>
                            runAction(() =>
                              sendAssistantSportsCommand(activeCode, 'sports_score', {
                                team: 'home',
                                delta: act.delta,
                                wicket: Boolean(act.isWicket),
                              })
                            )
                          }
                          className="h-12 rounded-lg text-sm font-bold"
                          style={{
                            backgroundColor: act.delta < 0 ? '#262A32' : room.homeColor,
                            color: act.delta < 0 ? '#FFFFFF' : '#000000',
                          }}
                        >
                          {act.label}
                        </button>
                      ))}
                    </div>
                  </div>

                  <div className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-4">
                    <p className="truncate text-xs text-[#9CA3AF]">{room.awayName}</p>
                    <p className="font-mono-tabular mt-1 text-center text-5xl font-bold text-white">
                      {room.awayDisplay}
                    </p>
                    <div className="mt-3 grid grid-cols-2 gap-2">
                      {getScoreActions((room.sportId as SportId) || 'futbol').map((act) => (
                        <button
                          key={`a-${act.label}`}
                          disabled={sending || !room.isLive}
                          onClick={() =>
                            runAction(() =>
                              sendAssistantSportsCommand(activeCode, 'sports_score', {
                                team: 'away',
                                delta: act.delta,
                                wicket: Boolean(act.isWicket),
                              })
                            )
                          }
                          className="h-12 rounded-lg text-sm font-bold"
                          style={{
                            backgroundColor: act.delta < 0 ? '#262A32' : room.awayColor,
                            color: '#FFFFFF',
                          }}
                        >
                          {act.label}
                        </button>
                      ))}
                    </div>
                  </div>
                </div>

                <div className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-4 space-y-3">
                  <div className="flex gap-2">
                    <button
                      disabled={sending || !room.isLive}
                      onClick={() =>
                        runAction(() => sendAssistantSportsCommand(activeCode, 'sports_period', { delta: -1 }))
                      }
                      className="h-11 flex-1 rounded-lg border border-[#23262C] bg-[#14161A] text-sm font-semibold text-white"
                    >
                      Período -
                    </button>
                    <button
                      disabled={sending || !room.isLive}
                      onClick={() =>
                        runAction(() => sendAssistantSportsCommand(activeCode, 'sports_period', { delta: 1 }))
                      }
                      className="h-11 flex-1 rounded-lg bg-[#FFD738] text-sm font-bold text-black"
                    >
                      Período +
                    </button>
                  </div>
                  <div className="flex gap-2">
                    <button
                      disabled={sending || !room.isLive}
                      onClick={() =>
                        runAction(() => sendAssistantSportsCommand(activeCode, 'sports_added_time', { delta: -1 }))
                      }
                      className="h-10 flex-1 rounded-lg border border-[#23262C] bg-[#14161A] text-xs font-semibold text-white"
                    >
                      Extra -1'
                    </button>
                    <button
                      disabled={sending || !room.isLive}
                      onClick={() =>
                        runAction(() => sendAssistantSportsCommand(activeCode, 'sports_added_time', { delta: 1 }))
                      }
                      className="h-10 flex-1 rounded-lg bg-[#6AAC6F] text-xs font-bold text-black"
                    >
                      Extra +1'
                    </button>
                  </div>
                  <div className="space-y-2 border-t border-[#23262C] pt-3">
                    <div className="flex items-center justify-between">
                      <span className="text-xs font-bold text-white">BANNER DE TEXTO EN VIVO</span>
                      <button
                        disabled={sending || !room.isLive}
                        onClick={() =>
                          runAction(
                            () =>
                              sendAssistantPauseOrMic(activeCode, 'banner_update', {
                                sportsBannerEnabled: !room.sportsBannerEnabled,
                                sportsBannerText: bannerDraft,
                              }),
                            room.sportsBannerEnabled ? 'Banner ocultado' : 'Banner al aire'
                          )
                        }
                        className={`rounded-lg px-3 py-1 text-[11px] font-bold ${
                          room.sportsBannerEnabled ? 'bg-[#6AAC6F] text-black' : 'bg-[#23262C] text-white'
                        }`}
                      >
                        {room.sportsBannerEnabled ? 'VISIBLE' : 'OCULTO'}
                      </button>
                    </div>
                    <div className="flex gap-2">
                      <input
                        value={bannerDraft}
                        maxLength={220}
                        onChange={(e) => setBannerDraft(e.target.value)}
                        placeholder="Ej: ¡Dejá tu like y suscribite!"
                        className="flex-1 rounded-lg border border-[#2A2E37] bg-black px-3 py-2 text-xs text-white"
                      />
                      <button
                        disabled={sending || !room.isLive}
                        onClick={() =>
                          runAction(
                            () =>
                              sendAssistantPauseOrMic(activeCode, 'banner_update', {
                                sportsBannerEnabled: true,
                                sportsBannerText: bannerDraft,
                              }),
                            'Banner actualizado'
                          )
                        }
                        className="rounded-lg bg-[#FFD738] px-3 text-xs font-bold text-black"
                      >
                        Enviar
                      </button>
                    </div>
                  </div>
                </div>
              </>
            )}

            {error && <p className="text-center text-xs text-[#DB3D36]">{error}</p>}
          </div>
        )}
      </main>
    </div>
  );
}
