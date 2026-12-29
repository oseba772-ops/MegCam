import { DEFAULT_MATCH_CONFIG, DEFAULT_NEWS_CONFIG, MatchConfig, NewsConfig, RecordedItem } from '../types/megcam';

const CONFIG_KEY = 'megcam_match_config_v1';
const NEWS_CONFIG_KEY = 'megcam_news_config_v1';
const CRYPTO_KEY_STORAGE = 'megcam_aes_jwk_v1';
const RTMP_CIPHER_STORAGE = 'megcam_rtmp_key_cipher_v1';

const DB_NAME = 'megcam_media_db';
const DB_VERSION = 1;
const STORE_MEDIA = 'recordings';

export function loadMatchConfig(): MatchConfig {
  try {
    const raw = localStorage.getItem(CONFIG_KEY);
    if (!raw) return DEFAULT_MATCH_CONFIG;
    const parsed = JSON.parse(raw) as Partial<MatchConfig>;
    return {
      ...DEFAULT_MATCH_CONFIG,
      ...parsed,
      home: { ...DEFAULT_MATCH_CONFIG.home, ...(parsed.home ?? {}) },
      away: { ...DEFAULT_MATCH_CONFIG.away, ...(parsed.away ?? {}) },
      pauseScreens: parsed.pauseScreens?.length === 4 ? parsed.pauseScreens : DEFAULT_MATCH_CONFIG.pauseScreens,
      sponsors: Array.isArray(parsed.sponsors) ? parsed.sponsors.slice(0, 6) : [],
    };
  } catch {
    return DEFAULT_MATCH_CONFIG;
  }
}

export function saveMatchConfig(config: MatchConfig): void {
  try {
    localStorage.setItem(CONFIG_KEY, JSON.stringify(config));
  } catch {
    // Si localStorage alcanza límite por imágenes grandes, se mantiene en memoria.
  }
}

export function loadNewsConfig(): NewsConfig {
  try {
    const raw = localStorage.getItem(NEWS_CONFIG_KEY);
    if (!raw) return DEFAULT_NEWS_CONFIG;
    const parsed = JSON.parse(raw) as Partial<NewsConfig>;
    return {
      ...DEFAULT_NEWS_CONFIG,
      ...parsed,
      pauseScreens: parsed.pauseScreens?.length === 4 ? parsed.pauseScreens : DEFAULT_NEWS_CONFIG.pauseScreens,
      sponsors: Array.isArray(parsed.sponsors) ? parsed.sponsors.slice(0, 6) : [],
      savedHeadlines: Array.isArray(parsed.savedHeadlines) ? parsed.savedHeadlines : DEFAULT_NEWS_CONFIG.savedHeadlines,
    };
  } catch {
    return DEFAULT_NEWS_CONFIG;
  }
}

export function saveNewsConfig(config: NewsConfig): void {
  try {
    localStorage.setItem(NEWS_CONFIG_KEY, JSON.stringify(config));
  } catch {
    // Mantener en memoria si excede cuota de localStorage.
  }
}

async function getOrCreateAesKey(): Promise<CryptoKey> {
  const existing = localStorage.getItem(CRYPTO_KEY_STORAGE);
  if (existing) {
    const jwk = JSON.parse(existing) as JsonWebKey;
    return crypto.subtle.importKey('jwk', jwk, { name: 'AES-GCM' }, true, ['encrypt', 'decrypt']);
  }
  const key = await crypto.subtle.generateKey({ name: 'AES-GCM', length: 256 }, true, ['encrypt', 'decrypt']);
  const exported = await crypto.subtle.exportKey('jwk', key);
  localStorage.setItem(CRYPTO_KEY_STORAGE, JSON.stringify(exported));
  return key;
}

// La clave RTMP se cifra con AES-256-GCM y nunca se escribe en logs.
export async function saveEncryptedRtmpKey(plainKey: string): Promise<void> {
  if (!plainKey.trim()) {
    localStorage.removeItem(RTMP_CIPHER_STORAGE);
    return;
  }
  const key = await getOrCreateAesKey();
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const encoded = new TextEncoder().encode(plainKey.trim());
  const cipher = await crypto.subtle.encrypt({ name: 'AES-GCM', iv }, key, encoded);
  const payload = {
    iv: Array.from(iv),
    data: Array.from(new Uint8Array(cipher)),
  };
  localStorage.setItem(RTMP_CIPHER_STORAGE, JSON.stringify(payload));
}

export async function loadEncryptedRtmpKey(): Promise<string> {
  try {
    const raw = localStorage.getItem(RTMP_CIPHER_STORAGE);
    if (!raw) return '';
    const payload = JSON.parse(raw) as { iv: number[]; data: number[] };
    const key = await getOrCreateAesKey();
    const decrypted = await crypto.subtle.decrypt(
      { name: 'AES-GCM', iv: new Uint8Array(payload.iv) },
      key,
      new Uint8Array(payload.data)
    );
    return new TextDecoder().decode(decrypted);
  } catch {
    return '';
  }
}

export function clearEncryptedRtmpKey(): void {
  localStorage.removeItem(RTMP_CIPHER_STORAGE);
}

// IndexedDB para videos y highlights reales grabados por MediaRecorder
function openMediaDb(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    const request = indexedDB.open(DB_NAME, DB_VERSION);
    request.onupgradeneeded = () => {
      const db = request.result;
      if (!db.objectStoreNames.contains(STORE_MEDIA)) {
        db.createObjectStore(STORE_MEDIA, { keyPath: 'meta.id' });
      }
    };
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error);
  });
}

export async function saveRecordedMedia(meta: RecordedItem, blob: Blob): Promise<void> {
  const db = await openMediaDb();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(STORE_MEDIA, 'readwrite');
    tx.objectStore(STORE_MEDIA).put({ meta, blob });
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error);
  });
}

export async function listRecordedMedia(): Promise<RecordedItem[]> {
  const db = await openMediaDb();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(STORE_MEDIA, 'readonly');
    const req = tx.objectStore(STORE_MEDIA).getAll();
    req.onsuccess = () => {
      const rows = (req.result as { meta: RecordedItem; blob: Blob }[]) ?? [];
      resolve(rows.map((r) => r.meta).sort((a, b) => b.createdAt - a.createdAt));
    };
    req.onerror = () => reject(req.error);
  });
}

export async function getRecordedMediaBlob(id: string): Promise<Blob | null> {
  const db = await openMediaDb();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(STORE_MEDIA, 'readonly');
    const req = tx.objectStore(STORE_MEDIA).get(id);
    req.onsuccess = () => {
      const row = req.result as { meta: RecordedItem; blob: Blob } | undefined;
      resolve(row?.blob ?? null);
    };
    req.onerror = () => reject(req.error);
  });
}

export async function deleteRecordedMedia(id: string): Promise<void> {
  const db = await openMediaDb();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(STORE_MEDIA, 'readwrite');
    tx.objectStore(STORE_MEDIA).delete(id);
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error);
  });
}

export function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}
