import { useState } from 'react';
import { Check, Cloud, CloudOff, Copy, LogIn, LogOut, X } from 'lucide-react';
import { useFirebaseAuth } from './FirebaseAuthContext';

interface CloudRemoteModalProps {
  title?: string;
  roomCode: string | null;
  active: boolean;
  busy: boolean;
  error: string | null;
  onStartRoom: () => void;
  onStopRoom: () => void;
  onClose: () => void;
}

export function CloudRemoteModal({
  title = 'Asistente remoto por internet (4G/5G)',
  roomCode,
  active,
  busy,
  error,
  onStartRoom,
  onStopRoom,
  onClose,
}: CloudRemoteModalProps) {
  const { user, authLoading, authError, signIn, signOut } = useFirebaseAuth();
  const [copied, setCopied] = useState(false);

  const shareUrl = roomCode ? `${window.location.origin}/?remote=${roomCode}` : '';

  async function handleCopy() {
    if (!shareUrl) return;
    try {
      await navigator.clipboard.writeText(shareUrl);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 2000);
    } catch {
      setCopied(false);
    }
  }

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/82 p-4">
      <div className="w-full max-w-md rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-5 text-white space-y-4">
        <div className="flex items-start justify-between gap-3">
          <div className="flex items-center gap-2.5">
            <Cloud className="h-5 w-5 text-[#58A6D8] shrink-0" />
            <div>
              <h2 className="text-base font-bold text-white">{title}</h2>
              <p className="text-[11px] text-[#9CA3AF]">
                Funciona desde cualquier ciudad usando Wi-Fi, 4G o 5G.
              </p>
            </div>
          </div>
          <button
            onClick={onClose}
            className="rounded-lg p-1 text-[#9CA3AF] hover:text-white"
            aria-label="Cerrar"
          >
            <X className="h-5 w-5" />
          </button>
        </div>

        {!user ? (
          <div className="space-y-3 rounded-xl border border-[#23262C] bg-[#14161A] p-4">
            <p className="text-xs text-[#D1D5DB]">
              Iniciá sesión con Google para crear una sala segura y compartir el código de 6 dígitos con tu asistente.
            </p>
            {(authError || error) && (
              <p className="text-xs text-[#DB3D36]">{authError || error}</p>
            )}
            <button
              onClick={signIn}
              disabled={authLoading}
              className="inline-flex h-11 w-full items-center justify-center gap-2 rounded-xl bg-[#FFD738] text-sm font-bold text-black hover:bg-[#ffe063] disabled:opacity-50"
            >
              <LogIn className="h-4 w-4" />
              {authLoading ? 'Conectando...' : 'Continuar con Google'}
            </button>
          </div>
        ) : (
          <div className="space-y-4">
            <div className="flex items-center justify-between rounded-xl border border-[#23262C] bg-[#14161A] px-3.5 py-2.5 text-xs">
              <span className="truncate text-[#D1D5DB]">
                Sesión: <strong className="text-white">{user.displayName || user.email}</strong>
              </span>
              <button
                onClick={signOut}
                className="inline-flex items-center gap-1 text-[#9CA3AF] hover:text-white shrink-0"
              >
                <LogOut className="h-3.5 w-3.5" />
                Salir
              </button>
            </div>

            {active && roomCode ? (
              <>
                <div className="rounded-xl border border-[#6AAC6F]/50 bg-black p-4 text-center">
                  <p className="text-[11px] font-semibold uppercase tracking-wider text-[#6AAC6F]">
                    Sala en la nube activa
                  </p>
                  <p className="font-mono-tabular mt-1 text-4xl font-extrabold tracking-[0.25em] text-[#FFD738]">
                    {roomCode}
                  </p>
                </div>

                <div className="space-y-1.5">
                  <p className="text-[11px] text-[#9CA3AF]">
                    Enviá este enlace a tu asistente (lo abre desde su celular o PC):
                  </p>
                  <div className="flex items-center gap-2">
                    <div className="flex-1 truncate rounded-lg border border-[#23262C] bg-[#14161A] px-3 py-2 text-[11px] text-[#58A6D8]">
                      {shareUrl}
                    </div>
                    <button
                      onClick={handleCopy}
                      className="inline-flex h-9 items-center gap-1.5 rounded-lg bg-[#58A6D8] px-3 text-xs font-bold text-black shrink-0"
                    >
                      {copied ? <Check className="h-3.5 w-3.5" /> : <Copy className="h-3.5 w-3.5" />}
                      {copied ? 'Copiado' : 'Copiar'}
                    </button>
                  </div>
                </div>

                {error && <p className="text-xs text-[#DB3D36]">{error}</p>}

                <div className="flex gap-2">
                  <button
                    onClick={onStopRoom}
                    disabled={busy}
                    className="inline-flex h-10 flex-1 items-center justify-center gap-1.5 rounded-xl border border-[#DB3D36] bg-[#DB3D36]/15 text-xs font-bold text-[#DB3D36] disabled:opacity-50"
                  >
                    <CloudOff className="h-4 w-4" />
                    Cerrar sala
                  </button>
                  <button
                    onClick={onClose}
                    className="h-10 flex-1 rounded-xl bg-[#FFD738] text-xs font-bold text-black"
                  >
                    Listo
                  </button>
                </div>
              </>
            ) : (
              <div className="space-y-3">
                <p className="text-xs text-[#9CA3AF]">
                  Al activar la sala, tu asistente podrá cambiar títulos, bajadas, placa de orador, marquesina, ÚLTIMO MOMENTO, tema visual, micrófono, pausas y marcador desde cualquier red.
                </p>
                {error && <p className="text-xs text-[#DB3D36]">{error}</p>}
                <button
                  onClick={onStartRoom}
                  disabled={busy}
                  className="inline-flex h-11 w-full items-center justify-center gap-2 rounded-xl bg-[#FFD738] text-sm font-bold text-black hover:bg-[#ffe063] disabled:opacity-50"
                >
                  <Cloud className="h-4 w-4" />
                  {busy ? 'Creando sala...' : 'Activar sala remota (4G/5G)'}
                </button>
              </div>
            )}
          </div>
        )}
      </div>
    </div>
  );
}
