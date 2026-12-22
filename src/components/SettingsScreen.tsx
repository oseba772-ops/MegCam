import { useState } from 'react';
import { ArrowLeft, Download, KeyRound, Trash2, Upload } from 'lucide-react';
import { MatchConfig, MEGCAM_DEFAULT_LOGO } from '../types/megcam';
import { readFileAsDataUrl } from '../lib/overlayCanvas';

interface SettingsScreenProps {
  config: MatchConfig;
  rtmpKeyLoaded: boolean;
  onSaveRtmpKey: (key: string) => Promise<void>;
  onClearRtmpKey: () => void;
  onConfigChange: (next: MatchConfig) => void;
  onBack: () => void;
}

export function SettingsScreen({
  config,
  rtmpKeyLoaded,
  onSaveRtmpKey,
  onClearRtmpKey,
  onConfigChange,
  onBack,
}: SettingsScreenProps) {
  const [keyDraft, setKeyDraft] = useState('');
  const [statusMessage, setStatusMessage] = useState<string | null>(null);

  async function handleSaveKey() {
    if (!keyDraft.trim()) {
      setStatusMessage('Ingresá una clave RTMP antes de guardar.');
      return;
    }
    await onSaveRtmpKey(keyDraft);
    setKeyDraft('');
    setStatusMessage('Clave guardada y cifrada con AES-256-GCM. Nunca se escribe en logs.');
  }

  async function handleLogoUpload(file: File | undefined) {
    if (!file) return;
    const dataUrl = await readFileAsDataUrl(file);
    onConfigChange({ ...config, customLogoDataUrl: dataUrl });
    setStatusMessage('Logo de MegCam actualizado en la interfaz.');
  }

  const logoSrc = config.customLogoDataUrl || MEGCAM_DEFAULT_LOGO;

  return (
    <div className="min-h-screen bg-black text-white">
      <header className="sticky top-0 z-20 flex h-16 items-center gap-3 border-b border-[#23262C] bg-black/95 px-6 backdrop-blur-md">
        <button
          onClick={onBack}
          className="inline-flex h-11 w-11 items-center justify-center rounded-lg border border-[#23262C] bg-[#0C0D0F] text-white hover:border-[#FFD738]"
          aria-label="Volver"
        >
          <ArrowLeft className="h-5 w-5" />
        </button>
        <h1 className="font-display text-2xl font-bold tracking-wide">Ajustes y proyecto Android</h1>
      </header>

      <main className="mx-auto max-w-4xl space-y-6 px-6 py-8">
        {statusMessage && (
          <div className="rounded-xl border border-[#6AAC6F]/50 bg-[#0C0D0F] px-4 py-3 text-sm text-[#6AAC6F]">
            {statusMessage}
          </div>
        )}

        {/* Seguridad RTMP */}
        <section className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-6">
          <div className="flex items-center gap-2.5">
            <KeyRound className="h-5 w-5 text-[#FFD738]" />
            <h2 className="text-lg font-semibold text-white">Clave RTMP cifrada</h2>
          </div>
          <p className="mt-2 text-sm text-[#9CA3AF]">
            Estado actual: {rtmpKeyLoaded ? 'Clave guardada y cifrada en este dispositivo' : 'Sin clave guardada'}. En el APK nativo se almacena en EncryptedSharedPreferences con AES-256.
          </p>
          <div className="mt-4 flex flex-col gap-3 sm:flex-row">
            <input
              type="password"
              value={keyDraft}
              onChange={(e) => setKeyDraft(e.target.value)}
              placeholder="Ingresar nueva clave RTMP"
              autoComplete="off"
              className="h-11 flex-1 rounded-lg border border-[#23262C] bg-[#14161A] px-3.5 text-sm text-white placeholder-[#6B7280]"
            />
            <button
              onClick={handleSaveKey}
              className="h-11 rounded-lg bg-[#FFD738] px-5 text-sm font-bold text-black hover:bg-[#ffe063] whitespace-nowrap shrink-0"
            >
              Guardar cifrada
            </button>
            {rtmpKeyLoaded && (
              <button
                onClick={() => {
                  onClearRtmpKey();
                  setStatusMessage('Clave eliminada de forma segura.');
                }}
                className="inline-flex h-11 items-center justify-center gap-1.5 rounded-lg border border-[#DB3D36]/60 px-4 text-sm font-semibold text-[#DB3D36] hover:bg-[#DB3D36]/10 whitespace-nowrap shrink-0"
              >
                <Trash2 className="h-4 w-4" />
                Borrar
              </button>
            )}
          </div>
        </section>

        {/* Logo personalizado */}
        <section className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-6">
          <h2 className="text-lg font-semibold text-white">Logo de MegCam</h2>
          <p className="mt-1 text-sm text-[#9CA3AF]">
            Este es el logo deportivo creado a partir de tu diseño original, integrado tanto en la web como en el ícono, splash y pantalla de inicio del APK Android. Podés reemplazarlo cuando quieras.
          </p>
          <div className="mt-4 flex flex-wrap items-center gap-4">
            <img
              src={logoSrc}
              alt="Logo MegCam"
              referrerPolicy="no-referrer"
              className="h-20 w-20 rounded-xl border border-[#23262C] object-cover bg-black"
            />
            <label className="inline-flex h-11 cursor-pointer items-center gap-2 rounded-lg border border-[#23262C] bg-[#14161A] px-4 text-sm font-semibold text-white hover:border-[#58A6D8]">
              <Upload className="h-4 w-4 text-[#58A6D8]" />
              Subir logo propio
              <input
                type="file"
                accept="image/*"
                className="hidden"
                onChange={(e) => handleLogoUpload(e.target.files?.[0])}
              />
            </label>
            {config.customLogoDataUrl && (
              <button
                onClick={() => onConfigChange({ ...config, customLogoDataUrl: null })}
                className="h-11 rounded-lg px-4 text-sm font-medium text-[#9CA3AF] hover:text-white"
              >
                Restaurar ícono oficial
              </button>
            )}
          </div>
        </section>

        {/* Proyecto Android Nativo + APK */}
        <section className="rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-6">
          <h2 className="text-lg font-semibold text-white">Compilar APK Android (Kotlin + Jetpack Compose)</h2>
          <p className="mt-2 text-sm leading-relaxed text-[#9CA3AF]">
            Este entorno web no incluye Android SDK ni Gradle para generar el archivo .apk directamente aquí. Incluimos el proyecto nativo completo (<span className="font-mono text-white">com.megcam.app</span>, <span className="font-mono text-white">minSdk 24</span>, RootEncoder, EncryptedSharedPreferences y servidor NanoHTTPD Wi-Fi) junto con el flujo de GitHub Actions listo para compilar el APK en tu repositorio.
          </p>
          <div className="mt-5 flex flex-wrap items-center gap-3">
            <a
              href="/api/android-project.zip"
              download="MegCam-Android-Kotlin.zip"
              className="inline-flex h-11 items-center gap-2 rounded-lg bg-[#58A6D8] px-5 text-sm font-bold text-black hover:bg-[#71b8e6]"
            >
              <Download className="h-4 w-4" />
              Descargar proyecto Android (.zip)
            </a>
          </div>
        </section>
      </main>
    </div>
  );
}
