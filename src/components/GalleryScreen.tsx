import { useEffect, useState } from 'react';
import { ArrowLeft, Download, Film, Share2, Trash2, X } from 'lucide-react';
import { RecordedItem } from '../types/megcam';
import { formatBytes, getRecordedMediaBlob } from '../lib/secureStorage';
import { formatTimer } from '../data/sports';

interface GalleryScreenProps {
  items: RecordedItem[];
  highlightsOnly: boolean;
  onToggleFilter: (highlightsOnly: boolean) => void;
  onDelete: (id: string) => void;
  onBack: () => void;
}

export function GalleryScreen({
  items,
  highlightsOnly,
  onToggleFilter,
  onDelete,
  onBack,
}: GalleryScreenProps) {
  const [selected, setSelected] = useState<RecordedItem | null>(null);
  const [videoUrl, setVideoUrl] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  const visibleItems = highlightsOnly ? items.filter((i) => i.isHighlight) : items;

  useEffect(() => {
    let activeUrl: string | null = null;
    if (!selected) {
      setVideoUrl(null);
      return;
    }
    getRecordedMediaBlob(selected.id).then((blob) => {
      if (!blob) return;
      activeUrl = URL.createObjectURL(blob);
      setVideoUrl(activeUrl);
    });
    return () => {
      if (activeUrl) URL.revokeObjectURL(activeUrl);
    };
  }, [selected]);

  async function handleShare(item: RecordedItem) {
    setNotice(null);
    const blob = await getRecordedMediaBlob(item.id);
    if (!blob) {
      setNotice('No se encontró el archivo de video.');
      return;
    }
    const ext = item.mimeType.includes('mp4') ? 'mp4' : 'webm';
    const file = new File([blob], `${item.title.replace(/[^a-zA-Z0-9_-]/g, '_')}.${ext}`, {
      type: item.mimeType || 'video/webm',
    });
    if (navigator.canShare && navigator.canShare({ files: [file] })) {
      try {
        await navigator.share({ files: [file], title: item.title });
        return;
      } catch {
        // Usuario canceló compartir o navegador no permitió.
      }
    }
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = file.name;
    a.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
    setNotice('Archivo descargado en tu dispositivo.');
  }

  return (
    <div className="min-h-screen bg-black text-white">
      <header className="sticky top-0 z-20 flex h-16 items-center justify-between gap-4 border-b border-[#23262C] bg-black/95 px-6 backdrop-blur-md">
        <div className="flex items-center gap-3">
          <button
            onClick={onBack}
            className="inline-flex h-11 w-11 items-center justify-center rounded-lg border border-[#23262C] bg-[#0C0D0F] text-white hover:border-[#FFD738]"
            aria-label="Volver"
          >
            <ArrowLeft className="h-5 w-5" />
          </button>
          <h1 className="font-display text-2xl font-bold tracking-wide text-white">
            {highlightsOnly ? 'Highlights guardados' : 'Videos guardados'}
          </h1>
        </div>

        <div className="flex items-center gap-1 rounded-lg bg-[#0C0D0F] p-1 border border-[#23262C]">
          <button
            onClick={() => onToggleFilter(false)}
            className={`rounded-md px-3.5 py-2 text-xs font-semibold transition-colors whitespace-nowrap shrink-0 ${
              !highlightsOnly ? 'bg-[#FFD738] text-black' : 'text-[#A0A7B4] hover:text-white'
            }`}
          >
            Todos
          </button>
          <button
            onClick={() => onToggleFilter(true)}
            className={`rounded-md px-3.5 py-2 text-xs font-semibold transition-colors whitespace-nowrap shrink-0 ${
              highlightsOnly ? 'bg-[#6AAC6F] text-black' : 'text-[#A0A7B4] hover:text-white'
            }`}
          >
            Highlights
          </button>
        </div>
      </header>

      <main className="mx-auto max-w-6xl px-6 py-8">
        {notice && (
          <div className="mb-6 rounded-xl border border-[#58A6D8]/40 bg-[#0C0D0F] px-4 py-3 text-sm text-[#58A6D8]">
            {notice}
          </div>
        )}

        {visibleItems.length === 0 ? (
          <div className="flex min-h-[360px] flex-col items-center justify-center rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-8 text-center">
            <Film className="h-10 w-10 text-[#6B7280]" />
            <p className="mt-4 text-lg font-semibold text-white">
              Todavía no hay {highlightsOnly ? 'highlights' : 'videos'} guardados
            </p>
            <p className="mt-1 max-w-md text-sm text-[#9CA3AF]">
              Iniciá una transmisión o grabación desde la cámara principal. Todo lo que grabes y los clips destacados aparecerán aquí para ver, compartir o borrar.
            </p>
          </div>
        ) : (
          <div className="grid grid-cols-1 gap-4 md:grid-cols-2 lg:grid-cols-3">
            {visibleItems.map((item) => (
              <div
                key={item.id}
                className="flex flex-col justify-between rounded-2xl border border-[#23262C] bg-[#0C0D0F] p-5"
              >
                <div>
                  <div className="flex items-center gap-2 text-xs text-[#9CA3AF]">
                    <span className={item.isHighlight ? 'text-[#6AAC6F] font-semibold' : 'text-[#58A6D8] font-semibold'}>
                      {item.isHighlight ? 'Highlight' : 'Video'}
                    </span>
                    <span aria-hidden="true">·</span>
                    <span>{item.sportName}</span>
                    <span aria-hidden="true">·</span>
                    <span className="tabular-nums">{formatTimer(item.durationSeconds)}</span>
                  </div>
                  <h2 className="mt-2 text-base font-semibold text-white">{item.title}</h2>
                  <p className="mt-1 text-xs text-[#9CA3AF] tabular-nums">
                    {formatBytes(item.sizeBytes)} · {new Date(item.createdAt).toLocaleString('es-AR')}
                  </p>
                </div>

                <div className="mt-5 flex items-center gap-2 border-t border-[#23262C] pt-4">
                  <button
                    onClick={() => setSelected(item)}
                    className="h-10 flex-1 rounded-lg bg-[#FFD738] text-xs font-bold text-black hover:bg-[#ffe063]"
                  >
                    Ver
                  </button>
                  <button
                    onClick={() => handleShare(item)}
                    className="inline-flex h-10 w-10 items-center justify-center rounded-lg border border-[#23262C] bg-[#14161A] text-[#58A6D8] hover:border-[#58A6D8]"
                    aria-label="Compartir o descargar"
                  >
                    {typeof navigator.share === 'function' ? <Share2 className="h-4 w-4" /> : <Download className="h-4 w-4" />}
                  </button>
                  <button
                    onClick={() => onDelete(item.id)}
                    className="inline-flex h-10 w-10 items-center justify-center rounded-lg border border-[#23262C] bg-[#14161A] text-[#DB3D36] hover:border-[#DB3D36]"
                    aria-label="Borrar"
                  >
                    <Trash2 className="h-4 w-4" />
                  </button>
                </div>
              </div>
            ))}
          </div>
        )}
      </main>

      {selected && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/90 p-4">
          <div className="w-full max-w-4xl overflow-hidden rounded-2xl border border-[#23262C] bg-[#0C0D0F]">
            <div className="flex items-center justify-between border-b border-[#23262C] px-5 py-3">
              <div>
                <h3 className="text-base font-semibold text-white">{selected.title}</h3>
                <p className="text-xs text-[#9CA3AF]">
                  {selected.sportName} · {formatTimer(selected.durationSeconds)} · {formatBytes(selected.sizeBytes)}
                </p>
              </div>
              <button
                onClick={() => setSelected(null)}
                className="inline-flex h-10 w-10 items-center justify-center rounded-lg border border-[#23262C] text-white hover:border-[#FFD738]"
                aria-label="Cerrar reproductor"
              >
                <X className="h-5 w-5" />
              </button>
            </div>
            <div className="aspect-video bg-black">
              {videoUrl ? (
                <video src={videoUrl} controls autoPlay className="h-full w-full" />
              ) : (
                <div className="flex h-full items-center justify-center text-sm text-[#9CA3AF]">
                  Cargando video...
                </div>
              )}
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
