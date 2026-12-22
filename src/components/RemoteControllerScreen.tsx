import { FormEvent, useEffect, useState } from 'react';
import { ArrowLeft, Pause, Play, RotateCcw, Smartphone } from 'lucide-react';
import { formatTimer, getScoreActions } from '../data/sports';
import { SportId } from '../types/megcam';

interface RemoteSnapshot {
  code: string;
  sportId: SportId;
  sportName: string;
  homeName: string;
  homeShort: string;
  homeColor: string;
  awayName: string;
  awayShort: string;
  awayColor: string;
  homeDisplay: string;
  awayDisplay: string;
  homeSets: number;
  awaySets: number;
  homeGames: number;
  awayGames: number;
  period: number;
  periodLabel: string;
  timerSeconds: number;
  timerRunning: boolean;
  activePauseId: number | null;
}

interface RemoteControllerScreenProps {
  initialCode?: string;
  onBack: () => void;
}

export function RemoteControllerScreen({ initialCode = '', onBack }: RemoteControllerScreenProps) {
  const [codeInput, setCodeInput] = useState(initialCode);
  const [activeCode, setActiveCode] = useState<string | null>(null);
  const [snapshot, setSnapshot] = useState<RemoteSnapshot | null>(null);
  const [error, setError] = useState<string | null>(null);

  async function connect(code: string) {
    setError(null);
    const trimmed = code.trim();
    if (trimmed.length !== 6) {
      setError('Ingresá el código de 6 dígitos que muestra la cámara principal.');
      return;
    }
    const res = await fetch(`/api/remote/session/${encodeURIComponent(trimmed)}`);
    if (!res.ok) {
      setError('Código inválido o la transmisión aún no inició sesión remota.');
      return;
    }
    const data = (await res.json()) as RemoteSnapshot;
    setSnapshot(data);
    setActiveCode(trimmed);
  }

  useEffect(() => {
    if (initialCode && initialCode.length === 6) {
      connect(initialCode);
    }
  }, [initialCode]);

  useEffect(() => {
    if (!activeCode) return;
    const es = new EventSource(`/api/remote/session/${encodeURIComponent(activeCode)}/events`);
    es.onmessage = (ev) => {
      try {
        const next = JSON.parse(ev.data) as RemoteSnapshot;
        setSnapshot(next);
      } catch {
        // Ignorar frame malformado
      }
    };
    es.onerror = () => {
      setError('Conexión en tiempo real interrumpida. Reintentando...');
    };
    return () => es.close();
  }, [activeCode]);

  async function sendCommand(payload: Record<string, unknown>) {
    if (!activeCode) return;
    await fetch(`/api/remote/session/${encodeURIComponent(activeCode)}/command`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload),
    });
  }

  function handleSubmit(e: FormEvent) {
    e.preventDefault();
    connect(codeInput);
  }

  return (
    <div className="min-h-screen bg-black text-white">
      <header className="sticky top-0 z-20 flex h-16 items-center gap-3 border-b border-[#23262C] bg-black/95 px-5 backdrop-blur-md">
        <button
          onClick={onBack}
          className="inline-flex h-11 w-11 items-center justify-center rounded-lg border border-[#23262C] bg-[#0C0D0F] text-white"
          aria-label="Volver"
        >
          <ArrowLeft className="h-5 w-5" />
        </button>
        <h1 className="font-display text-2xl font-bold tracking-wide">Control remoto</h1>
      </header>

      <main className="mx-auto max-w-xl px-5 py-8">
        {!snapshot ? (
          <form onSubmit={handleSubmit} className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-6">
            <div className="flex items-center gap-2.5 text-[#FFD738]">
              <Smartphone className="h-5 w-5" />
              <span className="font-semibold">Conectar segundo celular</span>
            </div>
            <p className="mt-2 text-sm text-[#9CA3AF]">
              Abrí la pantalla de transmisión en la cámara principal, tocá Remoto y escribí aquí el código de 6 dígitos.
            </p>
            <input
              type="text"
              inputMode="numeric"
              maxLength={6}
              value={codeInput}
              onChange={(e) => setCodeInput(e.target.value.replace(/\D/g, ''))}
              placeholder="Ej: 482910"
              className="font-mono-tabular mt-4 h-14 w-full rounded-xl border border-[#23262C] bg-[#14161A] px-4 text-center text-2xl font-bold tracking-[0.25em] text-white"
            />
            {error && <p className="mt-3 text-sm text-[#DB3D36]">{error}</p>}
            <button
              type="submit"
              className="mt-5 h-12 w-full rounded-xl bg-[#FFD738] text-sm font-bold text-black hover:bg-[#ffe063]"
            >
              Conectar marcador
            </button>
          </form>
        ) : (
          <div className="space-y-4">
            <div className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-5">
              <div className="flex items-center justify-between text-xs text-[#9CA3AF]">
                <span>{snapshot.sportName} · Código {activeCode}</span>
                <span className="font-semibold text-[#FFD738]">{snapshot.periodLabel}</span>
              </div>
              <div className="font-mono-tabular my-4 text-center text-5xl font-bold text-white">
                {formatTimer(snapshot.timerSeconds)}
              </div>
              <div className="flex gap-2">
                <button
                  onClick={() => sendCommand({ type: 'timer_toggle' })}
                  className="inline-flex h-12 flex-1 items-center justify-center gap-2 rounded-xl bg-[#58A6D8] text-sm font-bold text-black"
                >
                  {snapshot.timerRunning ? <Pause className="h-4 w-4" /> : <Play className="h-4 w-4" />}
                  {snapshot.timerRunning ? 'Pausar reloj' : 'Iniciar reloj'}
                </button>
                <button
                  onClick={() => sendCommand({ type: 'timer_reset' })}
                  className="inline-flex h-12 items-center justify-center gap-1.5 rounded-xl border border-[#23262C] bg-[#14161A] px-4 text-sm font-semibold text-white"
                >
                  <RotateCcw className="h-4 w-4" />
                  Reiniciar
                </button>
              </div>
            </div>

            <div className="grid grid-cols-2 gap-3">
              <div className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-4">
                <p className="truncate text-xs text-[#9CA3AF]">{snapshot.homeName}</p>
                <p className="font-mono-tabular mt-1 text-center text-5xl font-bold text-white">
                  {snapshot.homeDisplay}
                </p>
                <div className="mt-3 grid grid-cols-2 gap-2">
                  {getScoreActions(snapshot.sportId).map((act) => (
                    <button
                      key={`h-${act.label}`}
                      onClick={() =>
                        sendCommand({
                          type: 'score',
                          team: 'home',
                          delta: act.delta,
                          wicket: Boolean(act.isWicket),
                        })
                      }
                      className="h-12 rounded-lg text-sm font-bold text-black"
                      style={{ backgroundColor: act.delta < 0 ? '#262A32' : snapshot.homeColor, color: act.delta < 0 ? '#FFFFFF' : '#000000' }}
                    >
                      {act.label}
                    </button>
                  ))}
                </div>
              </div>

              <div className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-4">
                <p className="truncate text-xs text-[#9CA3AF]">{snapshot.awayName}</p>
                <p className="font-mono-tabular mt-1 text-center text-5xl font-bold text-white">
                  {snapshot.awayDisplay}
                </p>
                <div className="mt-3 grid grid-cols-2 gap-2">
                  {getScoreActions(snapshot.sportId).map((act) => (
                    <button
                      key={`a-${act.label}`}
                      onClick={() =>
                        sendCommand({
                          type: 'score',
                          team: 'away',
                          delta: act.delta,
                          wicket: Boolean(act.isWicket),
                        })
                      }
                      className="h-12 rounded-lg text-sm font-bold"
                      style={{ backgroundColor: act.delta < 0 ? '#262A32' : snapshot.awayColor, color: '#FFFFFF' }}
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
                  onClick={() => sendCommand({ type: 'period', delta: -1 })}
                  className="h-11 flex-1 rounded-lg border border-[#23262C] bg-[#14161A] text-sm font-semibold text-white"
                >
                  Período -
                </button>
                <button
                  onClick={() => sendCommand({ type: 'period', delta: 1 })}
                  className="h-11 flex-1 rounded-lg bg-[#FFD738] text-sm font-bold text-black"
                >
                  Período +
                </button>
              </div>
              <div className="grid grid-cols-5 gap-1.5">
                <button
                  onClick={() => sendCommand({ type: 'pause', pauseId: null })}
                  className={`h-11 rounded-lg text-xs font-bold ${
                    snapshot.activePauseId === null ? 'bg-[#6AAC6F] text-black' : 'bg-[#14161A] text-white border border-[#23262C]'
                  }`}
                >
                  En vivo
                </button>
                {[1, 2, 3, 4].map((id) => (
                  <button
                    key={id}
                    onClick={() => sendCommand({ type: 'pause', pauseId: id })}
                    className={`h-11 rounded-lg text-xs font-bold ${
                      snapshot.activePauseId === id ? 'bg-[#FFD738] text-black' : 'bg-[#14161A] text-white border border-[#23262C]'
                    }`}
                  >
                    Pausa {id}
                  </button>
                ))}
              </div>
            </div>

            {error && <p className="text-center text-xs text-[#DB3D36]">{error}</p>}
          </div>
        )}
      </main>
    </div>
  );
}
