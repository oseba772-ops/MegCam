import { MEGCAM_DEFAULT_LOGO, NewsConfig, NEWS_THEMES } from '../types/megcam';

const imgCache = new Map<string, HTMLImageElement>();
const vidCache = new Map<string, HTMLVideoElement>();
const failedImgs = new Map<string, number>();

function ensureHiddenHost(): HTMLElement | null {
  if (typeof document === 'undefined') return null;
  let host = document.getElementById('megcam-news-video-host');
  if (!host) {
    host = document.createElement('div');
    host.id = 'megcam-news-video-host';
    host.style.position = 'fixed';
    host.style.left = '0';
    host.style.top = '0';
    host.style.width = '1px';
    host.style.height = '1px';
    host.style.opacity = '0';
    host.style.pointerEvents = 'none';
    host.style.overflow = 'hidden';
    host.style.zIndex = '-1';
    document.body.appendChild(host);
  }
  return host;
}

function loadImg(src: string | null | undefined): HTMLImageElement | null {
  if (!src) return null;
  const cached = imgCache.get(src);
  if (cached) return cached.complete && cached.naturalWidth > 0 ? cached : null;
  const fail = failedImgs.get(src);
  if (fail && Date.now() - fail < 3000) return null;
  const img = new Image();
  if (/^https?:\/\//i.test(src)) img.crossOrigin = 'anonymous';
  img.decoding = 'sync';
  img.onerror = () => {
    imgCache.delete(src);
    failedImgs.set(src, Date.now());
  };
  img.src = src;
  imgCache.set(src, img);
  return img.complete && img.naturalWidth > 0 ? img : null;
}

function loadVid(src: string | null | undefined): HTMLVideoElement | null {
  if (!src) return null;
  let vid = vidCache.get(src);
  if (!vid) {
    vid = document.createElement('video');
    if (/^https?:\/\//i.test(src)) vid.crossOrigin = 'anonymous';
    vid.preload = 'auto';
    vid.loop = true;
    vid.muted = true;
    vid.playsInline = true;
    vid.setAttribute('playsinline', '');
    vid.setAttribute('muted', '');
    vid.src = src;
    const host = ensureHiddenHost();
    if (host) host.appendChild(vid);
    vid.play().catch(() => {});
    vidCache.set(src, vid);
  } else if (vid.paused) {
    vid.play().catch(() => {});
  }
  return vid.readyState >= 2 && vid.videoWidth > 0 ? vid : null;
}

function drawCover(
  ctx: CanvasRenderingContext2D,
  src: HTMLVideoElement | HTMLImageElement,
  w: number,
  h: number,
  zoom = 1,
  rotationDeg = 0,
  mirror = false
) {
  const sw = src instanceof HTMLVideoElement ? src.videoWidth : src.naturalWidth;
  const sh = src instanceof HTMLVideoElement ? src.videoHeight : src.naturalHeight;
  if (!sw || !sh) return;

  const normRot = ((rotationDeg % 360) + 360) % 360;
  const swap = normRot === 90 || normRot === 270;
  const effW = swap ? h : w;
  const effH = swap ? w : h;
  const scale = Math.max(effW / sw, effH / sh) * zoom;
  const dw = sw * scale;
  const dh = sh * scale;

  ctx.save();
  ctx.translate(w / 2, h / 2);
  if (normRot) ctx.rotate((normRot * Math.PI) / 180);
  if (mirror) ctx.scale(-1, 1);
  ctx.drawImage(src, -dw / 2, -dh / 2, dw, dh);
  ctx.restore();
}

function drawContained(
  ctx: CanvasRenderingContext2D,
  src: HTMLVideoElement | HTMLImageElement,
  x: number,
  y: number,
  w: number,
  h: number
) {
  const sw = src instanceof HTMLVideoElement ? src.videoWidth : src.naturalWidth;
  const sh = src instanceof HTMLVideoElement ? src.videoHeight : src.naturalHeight;
  if (!sw || !sh) return;
  const r = Math.min(w / sw, h / sh);
  const dw = sw * r;
  const dh = sh * r;
  ctx.drawImage(src, x + (w - dw) / 2, y + (h - dh) / 2, dw, dh);
}

function fitFont(
  ctx: CanvasRenderingContext2D,
  text: string,
  maxW: number,
  startPx: number,
  minPx: number,
  weight = '800'
): number {
  let px = startPx;
  while (px > minPx) {
    ctx.font = `${weight} ${px}px "Space Grotesk", system-ui, sans-serif`;
    if (ctx.measureText(text).width <= maxW) return px;
    px -= 1;
  }
  return minPx;
}

export interface NewsAnimationState {
  lowerThirdProgress: number; // 0..1 eased
  speakerProgress: number; // 0..1 eased
  breakingFlashElapsed: number; // ms since breaking toggled on
  tickerOffsetPx: number;
  nowMs: number;
}

export function drawNewsBroadcastFrame(
  ctx: CanvasRenderingContext2D,
  width: number,
  height: number,
  config: NewsConfig,
  activePauseId: number | null,
  cameraSource: HTMLVideoElement | HTMLImageElement | null,
  zoom: number,
  sponsorIndex: number,
  anim: NewsAnimationState,
  cameraRotationDeg = 0,
  mirrorCamera = false
) {
  const s = width / 1280;
  ctx.imageSmoothingEnabled = true;
  ctx.imageSmoothingQuality = 'high';
  ctx.fillStyle = '#000000';
  ctx.fillRect(0, 0, width, height);

  if (cameraSource) {
    drawCover(ctx, cameraSource, width, height, zoom, cameraRotationDeg, mirrorCamera);
  }

  // Publicidad / Pausa pantalla completa limpia (sin zócalos, sin ticker, sin sponsors)
  if (activePauseId !== null) {
    const pause = config.pauseScreens.find((p) => p.id === activePauseId);
    ctx.fillStyle = '#000000';
    ctx.fillRect(0, 0, width, height);
    const mediaSrc = pause?.imageDataUrl
      ? pause.mediaType === 'video' || pause.imageDataUrl.startsWith('data:video/')
        ? loadVid(pause.imageDataUrl)
        : loadImg(pause.imageDataUrl)
      : null;

    if (mediaSrc) {
      drawCover(ctx, mediaSrc, width, height, 1, 0, false);
    } else {
      const logo = loadImg(config.customLogoDataUrl || MEGCAM_DEFAULT_LOGO);
      if (logo) drawContained(ctx, logo, width / 2 - 80 * s, height * 0.2, 160 * s, 160 * s);
      ctx.fillStyle = '#FFD738';
      ctx.textAlign = 'center';
      ctx.font = `800 ${62 * s}px "Space Grotesk", system-ui, sans-serif`;
      ctx.fillText(pause?.title || 'PAUSA', width / 2, height * 0.56);
      ctx.fillStyle = '#FFFFFF';
      ctx.font = `500 ${26 * s}px system-ui, sans-serif`;
      ctx.fillText(pause?.subtitle || 'Volvemos en instantes', width / 2, height * 0.63);
    }
    return;
  }

  const theme = NEWS_THEMES.find((t) => t.id === config.theme) ?? NEWS_THEMES[0];
  const isBreaking = config.breakingActive;
  const primaryColor = isBreaking ? '#DB3D36' : theme.primary;
  const accentColor = isBreaking ? '#FFD738' : theme.accent;

  // 1. Bug superior derecho: EN VIVO + Hora real + Ubicación + Logo del canal
  const now = new Date(anim.nowMs);
  const hh = String(now.getHours()).padStart(2, '0');
  const mm = String(now.getMinutes()).padStart(2, '0');
  const clockStr = `${hh}:${mm}`;
  const pulse = 0.55 + 0.45 * Math.sin(anim.nowMs / 320);

  const logoSrc = config.customLogoDataUrl || MEGCAM_DEFAULT_LOGO;
  const logoImg = loadImg(logoSrc);
  const bugY = 24 * s;
  const bugH = 44 * s;
  const bugRight = width - 28 * s;

  // Reloj
  ctx.fillStyle = 'rgba(8, 10, 14, 0.9)';
  ctx.fillRect(bugRight - 88 * s, bugY, 88 * s, bugH);
  ctx.fillStyle = '#FFFFFF';
  ctx.textAlign = 'center';
  ctx.font = `700 ${22 * s}px ui-monospace, SFMono-Regular, monospace`;
  ctx.fillText(clockStr, bugRight - 44 * s, bugY + bugH / 2 + 8 * s);

  // Badge EN VIVO
  const liveLabel = (config.channelName || 'EN VIVO').toUpperCase().slice(0, 12);
  ctx.font = `800 ${18 * s}px "Space Grotesk", system-ui, sans-serif`;
  const liveW = Math.max(118 * s, ctx.measureText(liveLabel).width + 46 * s);
  const liveX = bugRight - 88 * s - liveW;
  ctx.fillStyle = primaryColor;
  ctx.fillRect(liveX, bugY, liveW, bugH);
  ctx.beginPath();
  ctx.arc(liveX + 18 * s, bugY + bugH / 2, 6 * s, 0, Math.PI * 2);
  ctx.fillStyle = `rgba(255,255,255,${pulse})`;
  ctx.fill();
  ctx.fillStyle = config.theme === 'entrevista' && !isBreaking ? '#000000' : '#FFFFFF';
  ctx.textAlign = 'left';
  ctx.fillText(liveLabel, liveX + 32 * s, bugY + bugH / 2 + 6 * s);

  // Logo flotante arriba a la izquierda (sin caja oscura pesada)
  if (logoImg) {
    ctx.save();
    ctx.shadowColor = 'rgba(0,0,0,0.65)';
    ctx.shadowBlur = 10 * s;
    drawContained(ctx, logoImg, 28 * s, 22 * s, 68 * s, 68 * s);
    ctx.restore();
  }

  // Ubicación arriba izquierda al lado del logo
  if (config.location.trim()) {
    const loc = config.location.trim().toUpperCase();
    ctx.font = `700 ${16 * s}px system-ui, sans-serif`;
    const locW = Math.min(360 * s, ctx.measureText(loc).width + 28 * s);
    const locX = logoImg ? 108 * s : 28 * s;
    ctx.fillStyle = 'rgba(0,0,0,0.78)';
    ctx.fillRect(locX, bugY + 6 * s, locW, 32 * s);
    ctx.fillStyle = accentColor;
    ctx.fillRect(locX, bugY + 6 * s, 4 * s, 32 * s);
    ctx.fillStyle = '#FFFFFF';
    ctx.textAlign = 'left';
    ctx.fillText(loc, locX + 14 * s, bugY + 27 * s);
  }

  // 2. Placa de Orador / Entrevistado (slide desde izquierda)
  if (anim.speakerProgress > 0.01 && config.speakerName.trim()) {
    const ep = anim.speakerProgress;
    const offset = (1 - ep) * -420 * s;
    const spY = height - (config.tickerEnabled ? 236 : 194) * s;
    const spX = 36 * s + offset;
    const spW = 430 * s;
    const spH = 74 * s;

    ctx.save();
    ctx.globalAlpha = ep;
    ctx.fillStyle = 'rgba(10, 12, 16, 0.94)';
    ctx.fillRect(spX, spY, spW, spH);
    ctx.fillStyle = accentColor;
    ctx.fillRect(spX, spY, 8 * s, spH);

    ctx.textAlign = 'left';
    ctx.fillStyle = '#FFFFFF';
    const namePx = fitFont(ctx, config.speakerName.trim().toUpperCase(), spW - 36 * s, 26 * s, 16 * s, '800');
    ctx.font = `800 ${namePx}px "Space Grotesk", system-ui, sans-serif`;
    ctx.fillText(config.speakerName.trim().toUpperCase(), spX + 20 * s, spY + 34 * s);

    ctx.fillStyle = accentColor;
    ctx.font = `600 ${16 * s}px system-ui, sans-serif`;
    ctx.fillText(config.speakerRole.trim() || 'EN VIVO', spX + 20 * s, spY + 58 * s);
    ctx.restore();
  }

  // 3. Zócalo / Lower-Third principal animado de noticias
  const tickerH = config.tickerEnabled ? 42 * s : 0;
  const ltBaseBottom = height - tickerH - (config.tickerEnabled ? 18 : 22) * s;
  const hasSponsor = config.sponsors.length > 0;

  if (anim.lowerThirdProgress > 0.01 && config.headline.trim()) {
    const p = anim.lowerThirdProgress;
    const slideY = (1 - p) * 140 * s;
    const ltX = (hasSponsor ? 228 : 28) * s;
    const ltW = width - ltX - 28 * s;
    const ltH = 98 * s;
    const ltY = ltBaseBottom - ltH + slideY;

    ctx.save();
    ctx.globalAlpha = p;

    // Etiqueta superior animada (ÚLTIMO MOMENTO o tema)
    const badgeText = isBreaking ? 'ÚLTIMO MOMENTO' : theme.name.toUpperCase();
    ctx.font = `800 ${15 * s}px "Space Grotesk", system-ui, sans-serif`;
    const bw = Math.max(170 * s, ctx.measureText(badgeText).width + 32 * s);
    ctx.fillStyle = primaryColor;
    ctx.fillRect(ltX, ltY - 30 * s, bw, 30 * s);
    ctx.fillStyle = config.theme === 'entrevista' && !isBreaking ? '#000000' : '#FFFFFF';
    ctx.textAlign = 'left';
    ctx.fillText(badgeText, ltX + 16 * s, ltY - 10 * s);

    // Franja principal
    const grd = ctx.createLinearGradient(ltX, ltY, ltX + ltW, ltY);
    grd.addColorStop(0, 'rgba(10, 12, 16, 0.96)');
    grd.addColorStop(0.85, 'rgba(16, 20, 28, 0.92)');
    grd.addColorStop(1, 'rgba(10, 12, 16, 0.85)');
    ctx.fillStyle = grd;
    ctx.fillRect(ltX, ltY, ltW, ltH);

    // Barra lateral de acento + línea inferior
    ctx.fillStyle = primaryColor;
    ctx.fillRect(ltX, ltY, 10 * s, ltH);
    ctx.fillStyle = accentColor;
    ctx.fillRect(ltX, ltY + ltH - 4 * s, ltW, 4 * s);

    // Titular
    const head = config.headline.trim().toUpperCase();
    const headPx = fitFont(ctx, head, ltW - 44 * s, 38 * s, 20 * s, '800');
    ctx.fillStyle = '#FFFFFF';
    ctx.font = `800 ${headPx}px "Space Grotesk", system-ui, sans-serif`;
    ctx.fillText(head, ltX + 26 * s, ltY + 46 * s);

    // Subtítulo / Bajada
    if (config.subheadline.trim()) {
      const sub = config.subheadline.trim();
      const subPx = fitFont(ctx, sub, ltW - 44 * s, 22 * s, 14 * s, '500');
      ctx.fillStyle = '#E5E7EB';
      ctx.font = `500 ${subPx}px system-ui, sans-serif`;
      ctx.fillText(sub, ltX + 26 * s, ltY + 78 * s);
    }
    ctx.restore();
  }

  // 4. Sponsors abajo a la izquierda SIN fondo oscuro ni borde
  if (hasSponsor) {
    const sp = config.sponsors[sponsorIndex % config.sponsors.length];
    const spSrc = sp
      ? sp.mediaType === 'video' || sp.dataUrl.startsWith('data:video/')
        ? loadVid(sp.dataUrl)
        : loadImg(sp.dataUrl)
      : null;
    if (spSrc) {
      ctx.save();
      ctx.shadowColor = 'rgba(0,0,0,0.6)';
      ctx.shadowBlur = 10 * s;
      const boxY = height - tickerH - 114 * s;
      drawContained(ctx, spSrc, 24 * s, boxY, 186 * s, 96 * s);
      ctx.restore();
    }
  }

  // 5. Marquesina / Ticker continuo de noticias en la base
  if (config.tickerEnabled && config.tickerText.trim()) {
    const tY = height - tickerH;
    ctx.fillStyle = isBreaking ? '#991B1B' : '#0B0D12';
    ctx.fillRect(0, tY, width, tickerH);
    ctx.fillStyle = accentColor;
    ctx.fillRect(0, tY, width, 3 * s);

    // Etiqueta fija izquierda
    const tagW = 136 * s;
    ctx.fillStyle = primaryColor;
    ctx.fillRect(0, tY, tagW, tickerH);
    ctx.fillStyle = config.theme === 'entrevista' && !isBreaking ? '#000000' : '#FFFFFF';
    ctx.textAlign = 'center';
    ctx.font = `800 ${15 * s}px "Space Grotesk", system-ui, sans-serif`;
    ctx.fillText(isBreaking ? 'URGENTE' : 'NOTICIAS', tagW / 2, tY + tickerH / 2 + 5 * s);

    // Texto en scroll continuo
    ctx.save();
    ctx.beginPath();
    ctx.rect(tagW, tY, width - tagW, tickerH);
    ctx.clip();
    const scrollUnit = `   •   ${config.tickerText.trim().toUpperCase()}   `;
    ctx.font = `700 ${19 * s}px system-ui, sans-serif`;
    ctx.fillStyle = '#FFFFFF';
    ctx.textAlign = 'left';
    const unitW = Math.max(200 * s, ctx.measureText(scrollUnit).width);
    const offset = (anim.tickerOffsetPx * s) % unitW;
    let x = tagW - offset;
    while (x < width + unitW) {
      ctx.fillText(scrollUnit, x, tY + tickerH / 2 + 7 * s);
      x += unitW;
    }
    ctx.restore();
  }

  // 6. Transición animada de impacto al activar ÚLTIMO MOMENTO (primeros 1.4 s)
  if (isBreaking && anim.breakingFlashElapsed < 1400) {
    const p = anim.breakingFlashElapsed / 1400;
    const sweepAlpha = p < 0.25 ? p / 0.25 : 1 - (p - 0.25) / 0.75;
    ctx.save();
    ctx.globalAlpha = Math.max(0, Math.min(1, sweepAlpha));
    ctx.fillStyle = 'rgba(219, 61, 54, 0.92)';
    ctx.fillRect(0, height * 0.34, width, height * 0.32);
    ctx.fillStyle = '#FFD738';
    ctx.fillRect(0, height * 0.34, width, 10 * s);
    ctx.fillRect(0, height * 0.66 - 10 * s, width, 10 * s);

    const slideX = (1 - Math.min(1, p * 3)) * -200 * s;
    ctx.fillStyle = '#FFFFFF';
    ctx.textAlign = 'center';
    ctx.font = `900 ${78 * s}px "Space Grotesk", system-ui, sans-serif`;
    ctx.fillText('ÚLTIMO MOMENTO', width / 2 + slideX, height * 0.52);
    ctx.fillStyle = '#FFD738';
    ctx.font = `700 ${26 * s}px system-ui, sans-serif`;
    ctx.fillText('COBERTURA EN DIRECTO', width / 2 - slideX * 0.6, height * 0.59);
    ctx.restore();
  }
}
