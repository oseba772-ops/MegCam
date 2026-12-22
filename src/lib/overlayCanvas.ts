import { formatPeriodLabel, formatScoreDisplay, formatTimer, getSportById } from '../data/sports';
import { MatchConfig, MEGCAM_DEFAULT_LOGO, OverlayMediaKind, ScoreState } from '../types/megcam';

const imageCache = new Map<string, HTMLImageElement>();
const videoCache = new Map<string, HTMLVideoElement>();

export interface ReplayOverlayState {
  phase: 'idle' | 'intro' | 'playing' | 'outro';
  progress: number; // 0..1 within current phase
  seconds: number;
  videoEl: HTMLVideoElement | null;
}

export interface GoalFlashState {
  active: boolean;
  teamName: string;
  color: string;
  label: string;
  progress: number; // 0..1
}

export function detectMediaKind(file: File): OverlayMediaKind {
  return file.type.startsWith('video/') || /\.(mp4|webm|mov|m4v)$/i.test(file.name) ? 'video' : 'image';
}

export function isVideoDataUrl(url: string | null | undefined, hint?: OverlayMediaKind): boolean {
  if (!url) return false;
  if (hint === 'video') return true;
  return url.startsWith('data:video/') || /\.(mp4|webm|mov|m4v)(\?|$)/i.test(url);
}

const failedImages = new Map<string, number>();

function ensureHiddenVideoHost(): HTMLElement | null {
  if (typeof document === 'undefined') return null;
  let host = document.getElementById('megcam-overlay-video-host');
  if (!host) {
    host = document.createElement('div');
    host.id = 'megcam-overlay-video-host';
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

function getCachedImage(src: string | null | undefined): HTMLImageElement | null {
  if (!src) return null;
  const cached = imageCache.get(src);
  if (cached) {
    return cached.complete && cached.naturalWidth > 0 ? cached : null;
  }
  const lastFail = failedImages.get(src);
  if (lastFail && Date.now() - lastFail < 3000) return null;

  const img = new Image();
  if (/^https?:\/\//i.test(src)) {
    img.crossOrigin = 'anonymous';
  }
  img.decoding = 'sync';
  img.onerror = () => {
    imageCache.delete(src);
    failedImages.set(src, Date.now());
  };
  img.src = src;
  imageCache.set(src, img);
  return img.complete && img.naturalWidth > 0 ? img : null;
}

function getCachedVideo(src: string | null | undefined): HTMLVideoElement | null {
  if (!src) return null;
  let vid = videoCache.get(src);
  if (!vid) {
    vid = document.createElement('video');
    if (/^https?:\/\//i.test(src)) {
      vid.crossOrigin = 'anonymous';
    }
    vid.preload = 'auto';
    vid.loop = true;
    vid.muted = true;
    vid.playsInline = true;
    vid.setAttribute('playsinline', '');
    vid.setAttribute('muted', '');
    vid.src = src;
    const host = ensureHiddenVideoHost();
    if (host) host.appendChild(vid);
    vid.play().catch(() => {});
    videoCache.set(src, vid);
  } else if (vid.paused) {
    vid.play().catch(() => {});
  }
  return vid.readyState >= 2 && vid.videoWidth > 0 ? vid : null;
}

function getOverlayDrawable(
  src: string | null | undefined,
  mediaType?: OverlayMediaKind
): HTMLImageElement | HTMLVideoElement | null {
  if (!src) return null;
  if (isVideoDataUrl(src, mediaType)) {
    return getCachedVideo(src);
  }
  return getCachedImage(src);
}

function fitFontSize(
  ctx: CanvasRenderingContext2D,
  text: string,
  maxWidth: number,
  initialPx: number,
  minPx: number,
  fontFamily: string
): number {
  let size = initialPx;
  while (size > minPx) {
    ctx.font = `700 ${Math.round(size)}px ${fontFamily}`;
    if (ctx.measureText(text).width <= maxWidth) return Math.round(size);
    size -= 1;
  }
  return Math.round(minPx);
}

function drawRoundedRect(
  ctx: CanvasRenderingContext2D,
  x: number,
  y: number,
  w: number,
  h: number,
  r: number
) {
  ctx.beginPath();
  ctx.moveTo(x + r, y);
  ctx.lineTo(x + w - r, y);
  ctx.quadraticCurveTo(x + w, y, x + w, y + r);
  ctx.lineTo(x + w, y + h - r);
  ctx.quadraticCurveTo(x + w, y + h, x + w - r, y + h);
  ctx.lineTo(x + r, y + h);
  ctx.quadraticCurveTo(x, y + h, x, y + h - r);
  ctx.lineTo(x, y + r);
  ctx.quadraticCurveTo(x, y, x + r, y);
  ctx.closePath();
}

function drawCoverSource(
  ctx: CanvasRenderingContext2D,
  source: HTMLVideoElement | HTMLImageElement,
  width: number,
  height: number,
  zoom: number
) {
  const srcW = source instanceof HTMLVideoElement ? source.videoWidth : source.naturalWidth;
  const srcH = source instanceof HTMLVideoElement ? source.videoHeight : source.naturalHeight;
  if (!srcW || !srcH) return;

  const scale = Math.max(width / srcW, height / srcH) * Math.max(1, zoom);
  const drawW = srcW * scale;
  const drawH = srcH * scale;
  const offsetX = (width - drawW) / 2;
  const offsetY = (height - drawH) / 2;
  ctx.drawImage(source, offsetX, offsetY, drawW, drawH);
}

function drawContainedSource(
  ctx: CanvasRenderingContext2D,
  source: HTMLVideoElement | HTMLImageElement,
  x: number,
  y: number,
  w: number,
  h: number
) {
  const srcW = source instanceof HTMLVideoElement ? source.videoWidth : source.naturalWidth;
  const srcH = source instanceof HTMLVideoElement ? source.videoHeight : source.naturalHeight;
  if (!srcW || !srcH) return;
  const ratio = Math.min(w / srcW, h / srcH);
  const dw = srcW * ratio;
  const dh = srcH * ratio;
  ctx.drawImage(source, x + (w - dw) / 2, y + (h - dh) / 2, dw, dh);
}

export function drawBroadcastFrame(
  ctx: CanvasRenderingContext2D,
  width: number,
  height: number,
  config: MatchConfig,
  state: ScoreState,
  source: HTMLVideoElement | HTMLImageElement | null,
  zoom: number,
  sponsorIndex: number,
  replay?: ReplayOverlayState,
  goalFlash?: GoalFlashState
) {
  ctx.save();
  ctx.imageSmoothingEnabled = true;
  ctx.imageSmoothingQuality = 'high';
  ctx.fillStyle = '#000000';
  ctx.fillRect(0, 0, width, height);

  // Si está reproduciendo una repetición grabada
  if (replay && replay.phase === 'playing' && replay.videoEl && replay.videoEl.readyState >= 2) {
    drawCoverSource(ctx, replay.videoEl, width, height, 1);
    drawReplayCornerBug(ctx, width, height, replay.seconds);
    drawSponsorBug(ctx, width, height, config, sponsorIndex);
    ctx.restore();
    return;
  }

  // Pantalla de pausa / tanda publicitaria (soporta PNG, JPG y VIDEO)
  if (state.activePauseId !== null) {
    const pause = config.pauseScreens.find((p) => p.id === state.activePauseId);
    const mediaDrawable = getOverlayDrawable(pause?.imageDataUrl, pause?.mediaType);

    if (mediaDrawable) {
      drawCoverSource(ctx, mediaDrawable, width, height, 1);
      // Si el usuario subió su propia imagen/video de tanda, scrim liviano abajo para no tapar el arte
      if (pause?.title.trim() || pause?.subtitle.trim()) {
        const scrim = ctx.createLinearGradient(0, height * 0.62, 0, height);
        scrim.addColorStop(0, 'rgba(0,0,0,0)');
        scrim.addColorStop(1, 'rgba(0,0,0,0.82)');
        ctx.fillStyle = scrim;
        ctx.fillRect(0, height * 0.62, width, height * 0.38);

        ctx.textAlign = 'center';
        ctx.fillStyle = '#FFD738';
        ctx.font = `700 ${Math.round(height * 0.068)}px "Barlow Condensed", sans-serif`;
        ctx.fillText(pause.title, width / 2, height * 0.87);

        if (pause.subtitle.trim()) {
          ctx.fillStyle = '#FFFFFF';
          ctx.font = `500 ${Math.round(height * 0.032)}px "Plus Jakarta Sans", sans-serif`;
          ctx.fillText(pause.subtitle, width / 2, height * 0.935);
        }
      }
    } else {
      if (source) {
        ctx.save();
        ctx.globalAlpha = 0.2;
        drawCoverSource(ctx, source, width, height, 1);
        ctx.restore();
      }
      ctx.fillStyle = 'rgba(0, 0, 0, 0.72)';
      ctx.fillRect(0, 0, width, height);

      const megLogo = getCachedImage(config.customLogoDataUrl || MEGCAM_DEFAULT_LOGO);
      if (megLogo) {
        const logoSize = Math.round(height * 0.2);
        ctx.drawImage(megLogo, (width - logoSize) / 2, height * 0.22, logoSize, logoSize);
      }

      ctx.textAlign = 'center';
      ctx.fillStyle = '#FFD738';
      ctx.font = `700 ${Math.round(height * 0.095)}px "Barlow Condensed", sans-serif`;
      ctx.fillText(pause?.title || 'PAUSA', width / 2, height * 0.56);

      ctx.fillStyle = '#FFFFFF';
      ctx.font = `500 ${Math.round(height * 0.038)}px "Plus Jakarta Sans", sans-serif`;
      ctx.fillText(pause?.subtitle || '', width / 2, height * 0.64);
    }

    drawSponsorBug(ctx, width, height, config, sponsorIndex);
    ctx.restore();
    return;
  }

  // Cámara en vivo o fondo de arena con zoom digital
  if (source) {
    drawCoverSource(ctx, source, width, height, zoom);
  }

  const topGrad = ctx.createLinearGradient(0, 0, 0, height * 0.2);
  topGrad.addColorStop(0, 'rgba(0,0,0,0.48)');
  topGrad.addColorStop(1, 'rgba(0,0,0,0)');
  ctx.fillStyle = topGrad;
  ctx.fillRect(0, 0, width, height * 0.2);

  drawScoreboardOverlay(ctx, width, height, config, state);
  drawSponsorBug(ctx, width, height, config, sponsorIndex);

  if (config.bannerTextEnabled && config.bannerText && config.bannerText.trim().length > 0) {
    drawInfoTextBanner(ctx, width, height, config.bannerText.trim());
  }

  if (goalFlash && goalFlash.active) {
    drawGoalBanner(ctx, width, height, goalFlash);
  }

  // Animación de transición "REPETICIÓN" (intro / outro)
  if (replay && (replay.phase === 'intro' || replay.phase === 'outro')) {
    drawReplayWipeAnimation(ctx, width, height, config, replay);
  }

  ctx.restore();
}

function drawInfoTextBanner(
  ctx: CanvasRenderingContext2D,
  width: number,
  height: number,
  text: string
) {
  const s = width / 1280;
  const h = 44 * s;
  const x = 32 * s;
  const y = height - h - 22 * s;
  const maxW = width - 64 * s;

  ctx.save();
  drawRoundedRect(ctx, x, y, maxW, h, 8 * s);
  ctx.fillStyle = 'rgba(0, 0, 0, 0.88)';
  ctx.fill();
  ctx.strokeStyle = 'rgba(255, 215, 56, 0.55)';
  ctx.lineWidth = 1.5 * s;
  ctx.stroke();

  ctx.fillStyle = '#FFD738';
  ctx.fillRect(x, y + 6 * s, 6 * s, h - 12 * s);

  const fontSize = fitFontSize(ctx, text.toUpperCase(), maxW - 36 * s, 23 * s, 14 * s, '"Plus Jakarta Sans", sans-serif');
  ctx.textAlign = 'left';
  ctx.textBaseline = 'middle';
  ctx.fillStyle = '#FFFFFF';
  ctx.font = `700 ${fontSize}px "Plus Jakarta Sans", sans-serif`;
  ctx.fillText(text.toUpperCase(), x + 18 * s, y + h / 2 + 1 * s);
  ctx.restore();
}

function drawReplayCornerBug(
  ctx: CanvasRenderingContext2D,
  width: number,
  height: number,
  seconds: number
) {
  const s = width / 1280;
  const x = 32 * s;
  const y = 26 * s;
  const w = 230 * s;
  const h = 48 * s;

  ctx.save();
  drawRoundedRect(ctx, x, y, w, h, 8 * s);
  ctx.fillStyle = 'rgba(0, 0, 0, 0.88)';
  ctx.fill();
  ctx.strokeStyle = '#FFD738';
  ctx.lineWidth = 2 * s;
  ctx.stroke();

  ctx.fillStyle = '#DB3D36';
  ctx.beginPath();
  ctx.arc(x + 22 * s, y + h / 2, 7 * s, 0, Math.PI * 2);
  ctx.fill();

  ctx.textAlign = 'left';
  ctx.textBaseline = 'middle';
  ctx.fillStyle = '#FFD738';
  ctx.font = `700 ${Math.round(24 * s)}px "Barlow Condensed", sans-serif`;
  ctx.fillText(`REPETICIÓN · ${seconds}s`, x + 38 * s, y + h / 2 + 1 * s);
  ctx.restore();
}

function drawReplayWipeAnimation(
  ctx: CanvasRenderingContext2D,
  width: number,
  height: number,
  config: MatchConfig,
  replay: ReplayOverlayState
) {
  const t = Math.max(0, Math.min(1, replay.progress));
  const easeOut = 1 - Math.pow(1 - t, 3);
  const sweepOffset = replay.phase === 'intro' ? (easeOut - 0.5) * width * 0.45 : (t) * width * 1.4;
  const panelAlpha = replay.phase === 'intro'
    ? t < 0.18 ? t / 0.18 : t > 0.85 ? (1 - t) / 0.15 : 1
    : 1 - t;

  ctx.save();
  ctx.globalAlpha = Math.max(0, Math.min(1, panelAlpha));

  // Fondo deportivo oscuro con franjas diagonales animadas
  ctx.fillStyle = '#050608';
  ctx.fillRect(0, 0, width, height);

  const stripes = [
    { color: '#FFD738', offset: -260, w: 68 },
    { color: '#58A6D8', offset: -170, w: 38 },
    { color: '#DB3D36', offset: 180, w: 54 },
    { color: '#6AAC6F', offset: 255, w: 32 },
  ];

  ctx.save();
  ctx.translate(width / 2 + sweepOffset * 0.35, height / 2);
  ctx.rotate(-0.24);
  for (const st of stripes) {
    ctx.fillStyle = st.color;
    ctx.fillRect(st.offset * (width / 1280), -height, st.w * (width / 1280), height * 2);
  }
  ctx.restore();

  // Banda central de alto contraste
  const bandH = height * 0.38;
  const bandY = (height - bandH) / 2;
  ctx.fillStyle = 'rgba(0, 0, 0, 0.92)';
  ctx.fillRect(0, bandY, width, bandH);
  ctx.fillStyle = '#FFD738';
  ctx.fillRect(0, bandY, width, 4 * (width / 1280));
  ctx.fillStyle = '#58A6D8';
  ctx.fillRect(0, bandY + bandH - 4 * (width / 1280), width, 4 * (width / 1280));

  const megLogo = getCachedImage(config.customLogoDataUrl || MEGCAM_DEFAULT_LOGO);
  const scalePop = replay.phase === 'intro' ? 0.86 + Math.sin(Math.min(1, t * 1.4) * Math.PI / 2) * 0.14 : 1;
  ctx.save();
  ctx.translate(width / 2, height / 2);
  ctx.scale(scalePop, scalePop);

  if (megLogo) {
    const logoSize = Math.round(height * 0.17);
    ctx.drawImage(megLogo, -width * 0.28 - logoSize / 2, -logoSize / 2, logoSize, logoSize);
  }

  ctx.textAlign = 'center';
  ctx.textBaseline = 'middle';
  ctx.fillStyle = '#FFFFFF';
  ctx.font = `700 ${Math.round(height * 0.15)}px "Barlow Condensed", sans-serif`;
  ctx.fillText('REPETICIÓN', megLogo ? width * 0.04 : 0, -height * 0.02);

  ctx.fillStyle = '#FFD738';
  ctx.font = `700 ${Math.round(height * 0.042)}px "JetBrains Mono", monospace`;
  ctx.fillText(`ÚLTIMOS ${replay.seconds} SEGUNDOS`, megLogo ? width * 0.04 : 0, height * 0.095);
  ctx.restore();

  ctx.restore();
}

function drawGoalBanner(
  ctx: CanvasRenderingContext2D,
  width: number,
  height: number,
  goalFlash: GoalFlashState
) {
  const t = goalFlash.progress;
  const alpha = t < 0.15 ? t / 0.15 : t > 0.82 ? (1 - t) / 0.18 : 1;
  const s = width / 1280;
  const w = 480 * s;
  const h = 58 * s;
  const x = 32 * s;
  const y = 104 * s;

  ctx.save();
  ctx.globalAlpha = Math.max(0, Math.min(1, alpha));
  drawRoundedRect(ctx, x, y, w, h, 8 * s);
  ctx.fillStyle = goalFlash.color;
  ctx.fill();

  ctx.textAlign = 'left';
  ctx.textBaseline = 'middle';
  ctx.fillStyle = '#000000';
  ctx.font = `700 ${Math.round(30 * s)}px "Barlow Condensed", sans-serif`;
  ctx.fillText(`${goalFlash.label}  ·  ${goalFlash.teamName.toUpperCase()}`, x + 20 * s, y + h / 2 + 1 * s);
  ctx.restore();
}

export function drawScoreboardOverlay(
  ctx: CanvasRenderingContext2D,
  width: number,
  height: number,
  config: MatchConfig,
  state: ScoreState
) {
  if (config.scoreboardStyle === 'tv_auto') {
    if (
      config.sportId === 'tenis' ||
      config.sportId === 'padel' ||
      config.sportId === 'voley' ||
      config.sportId === 'voley_playa' ||
      config.sportId === 'badminton' ||
      config.sportId === 'squash' ||
      config.sportId === 'billar'
    ) {
      drawRacketAndSetTvScorebug(ctx, width, height, config, state);
      return;
    }
    if (config.sportId === 'basquet') {
      drawBasketballTvScorebug(ctx, width, height, config, state);
      return;
    }
    if (config.sportId === 'beisbol' || config.sportId === 'softbol') {
      drawBaseballTvScorebug(ctx, width, height, config, state);
      return;
    }
    if (config.sportId === 'futbol_americano') {
      drawFootballNflTvScorebug(ctx, width, height, config, state);
      return;
    }
    // Fútbol (Champions League / LaLiga / Premier League TV layout) + Futsal/Handball/Hockey/Rugby/Cricket/Curling
    drawFootballTvScorebug(ctx, width, height, config, state);
    return;
  }

  drawClassicStyledScorebug(ctx, width, height, config, state);
}

function drawFootballTvScorebug(
  ctx: CanvasRenderingContext2D,
  width: number,
  height: number,
  config: MatchConfig,
  state: ScoreState
) {
  const s = width / 1280;
  const x = 28 * s;
  const y = 24 * s;
  const h = 68 * s;
  const sport = getSportById(config.sportId);

  const halfText =
    config.sportId === 'futbol' || config.sportId === 'futsal' || config.sportId === 'handball' || config.sportId === 'rugby'
      ? `${state.period}T`
      : config.sportId === 'hockey'
      ? `Q${state.period}`
      : config.sportId === 'curling'
      ? `E${state.period}`
      : `I${state.period}`;

  const homeScore = formatScoreDisplay(config.sportId, state, true);
  const awayScore = formatScoreDisplay(config.sportId, state, false);
  const clockText = formatTimer(state.timerSeconds);
  const showAdded =
    state.addedTimeMinutes > 0 &&
    (config.sportId === 'futbol' || config.sportId === 'futsal' || config.sportId === 'handball' || config.sportId === 'rugby');

  const homeLabel = (config.home.shortName || config.home.name.slice(0, 4)).trim().slice(0, 8).toUpperCase();
  const awayLabel = (config.away.shortName || config.away.name.slice(0, 4)).trim().slice(0, 8).toUpperCase();

  const halfW = 54 * s;
  const clockW = (showAdded ? 160 : 108) * s;
  const crestBox = 48 * s;
  const teamW = 190 * s;
  const scoreW = (sport.usesWickets ? 136 : 114) * s;
  const totalW = halfW + clockW + teamW + scoreW + teamW;

  ctx.save();
  // Contenedor principal estilo transmisión TV europea en alta nitidez
  drawRoundedRect(ctx, x, y, totalW, h, 10 * s);
  ctx.fillStyle = 'rgba(10, 12, 16, 0.96)';
  ctx.fill();
  ctx.strokeStyle = 'rgba(255,255,255,0.22)';
  ctx.lineWidth = 2 * s;
  ctx.stroke();

  ctx.save();
  drawRoundedRect(ctx, x, y, totalW, h, 10 * s);
  ctx.clip();

  // Bloque período (1T / 2T)
  ctx.fillStyle = '#FFD738';
  ctx.fillRect(x, y, halfW, h);
  ctx.textAlign = 'center';
  ctx.textBaseline = 'middle';
  ctx.fillStyle = '#000000';
  ctx.font = `700 ${Math.round(26 * s)}px "Barlow Condensed", sans-serif`;
  ctx.fillText(halfText, x + halfW / 2, y + h / 2 + 1 * s);

  // Bloque reloj monoespaciado (+ minutos extra destacados)
  const clkX = x + halfW;
  ctx.fillStyle = '#171A21';
  ctx.fillRect(clkX, y, clockW, h);
  ctx.fillStyle = '#FFFFFF';
  ctx.font = `700 ${Math.round(25 * s)}px "JetBrains Mono", monospace`;
  ctx.fillText(clockText, clkX + (showAdded ? 54 * s : clockW / 2), y + h / 2 + 1 * s);
  if (showAdded) {
    ctx.fillStyle = '#6AAC6F';
    drawRoundedRect(ctx, clkX + 102 * s, y + 14 * s, 50 * s, h - 28 * s, 6 * s);
    ctx.fill();
    ctx.fillStyle = '#000000';
    ctx.font = `700 ${Math.round(20 * s)}px "JetBrains Mono", monospace`;
    ctx.fillText(`+${state.addedTimeMinutes}'`, clkX + 127 * s, y + h / 2 + 1 * s);
  }

  // Bloque Local (Escudo grande nítido + Nombre auto-ajustable + Franja color)
  const homeX = clkX + clockW;
  ctx.fillStyle = '#0C0D10';
  ctx.fillRect(homeX, y, teamW, h);
  ctx.fillStyle = config.home.color;
  ctx.fillRect(homeX, y + h - 7 * s, teamW, 7 * s);

  const homeCrest = getOverlayDrawable(config.home.crestDataUrl, config.home.crestMediaType);
  if (homeCrest) {
    drawRoundedRect(ctx, homeX + 10 * s, y + 8 * s, crestBox, crestBox - 4 * s, 8 * s);
    ctx.fillStyle = 'rgba(255,255,255,0.08)';
    ctx.fill();
    drawContainedSource(ctx, homeCrest, homeX + 13 * s, y + 11 * s, crestBox - 6 * s, crestBox - 10 * s);
  }
  const homeMaxTxtW = teamW - (homeCrest ? crestBox + 28 * s : 24 * s);
  const homeFontPx = fitFontSize(ctx, homeLabel, homeMaxTxtW, 31 * s, 18 * s, '"Barlow Condensed", sans-serif');
  ctx.textAlign = 'right';
  ctx.fillStyle = '#FFFFFF';
  ctx.font = `700 ${homeFontPx}px "Barlow Condensed", sans-serif`;
  ctx.fillText(homeLabel, homeX + teamW - 14 * s, y + h / 2 - 2 * s);

  // Bloque Central de Goles / Puntaje alto contraste
  const scX = homeX + teamW;
  ctx.fillStyle = '#FFFFFF';
  ctx.fillRect(scX, y, scoreW, h);
  ctx.textAlign = 'center';
  ctx.fillStyle = '#000000';
  const scoreTxt = `${homeScore}-${awayScore}`;
  const scoreFontPx = fitFontSize(ctx, scoreTxt, scoreW - 16 * s, 36 * s, 22 * s, '"JetBrains Mono", monospace');
  ctx.font = `700 ${scoreFontPx}px "JetBrains Mono", monospace`;
  ctx.fillText(scoreTxt, scX + scoreW / 2, y + h / 2 + 1 * s);

  // Bloque Visitante (Nombre + Escudo grande nítido + Franja color)
  const awayX = scX + scoreW;
  ctx.fillStyle = '#0C0D10';
  ctx.fillRect(awayX, y, teamW, h);
  ctx.fillStyle = config.away.color;
  ctx.fillRect(awayX, y + h - 7 * s, teamW, 7 * s);

  const awayCrest = getOverlayDrawable(config.away.crestDataUrl, config.away.crestMediaType);
  const awayMaxTxtW = teamW - (awayCrest ? crestBox + 28 * s : 24 * s);
  const awayFontPx = fitFontSize(ctx, awayLabel, awayMaxTxtW, 31 * s, 18 * s, '"Barlow Condensed", sans-serif');
  ctx.textAlign = 'left';
  ctx.fillStyle = '#FFFFFF';
  ctx.font = `700 ${awayFontPx}px "Barlow Condensed", sans-serif`;
  ctx.fillText(awayLabel, awayX + 14 * s, y + h / 2 - 2 * s);

  if (awayCrest) {
    drawRoundedRect(ctx, awayX + teamW - crestBox - 10 * s, y + 8 * s, crestBox, crestBox - 4 * s, 8 * s);
    ctx.fillStyle = 'rgba(255,255,255,0.08)';
    ctx.fill();
    drawContainedSource(ctx, awayCrest, awayX + teamW - crestBox - 7 * s, y + 11 * s, crestBox - 6 * s, crestBox - 10 * s);
  }

  ctx.restore();
  ctx.restore();
}

function drawBasketballTvScorebug(
  ctx: CanvasRenderingContext2D,
  width: number,
  height: number,
  config: MatchConfig,
  state: ScoreState
) {
  const s = width / 1280;
  const x = 32 * s;
  const y = 26 * s;
  const h = 62 * s;
  const w = 590 * s;

  ctx.save();
  drawRoundedRect(ctx, x, y, w, h, 8 * s);
  ctx.fillStyle = 'rgba(10, 12, 16, 0.94)';
  ctx.fill();
  ctx.strokeStyle = 'rgba(255,255,255,0.16)';
  ctx.lineWidth = 1.5 * s;
  ctx.stroke();

  // Local
  ctx.fillStyle = config.home.color;
  ctx.fillRect(x + 8 * s, y + 8 * s, 6 * s, h - 16 * s);
  const homeCrest = getOverlayDrawable(config.home.crestDataUrl, config.home.crestMediaType);
  if (homeCrest) drawContainedSource(ctx, homeCrest, x + 20 * s, y + 12 * s, 34 * s, 36 * s);
  ctx.textAlign = 'left';
  ctx.textBaseline = 'middle';
  ctx.fillStyle = '#FFFFFF';
  ctx.font = `700 ${Math.round(24 * s)}px "Barlow Condensed", sans-serif`;
  ctx.fillText(config.home.shortName.slice(0, 4).toUpperCase(), x + (homeCrest ? 60 : 22) * s, y + 24 * s);
  ctx.fillStyle = '#9CA3AF';
  ctx.font = `600 ${Math.round(12 * s)}px "Plus Jakarta Sans", sans-serif`;
  ctx.fillText(`Faltas: ${state.homeFouls}`, x + (homeCrest ? 60 : 22) * s, y + 46 * s);

  // Score Local
  ctx.textAlign = 'right';
  ctx.fillStyle = '#FFD738';
  ctx.font = `700 ${Math.round(32 * s)}px "JetBrains Mono", monospace`;
  ctx.fillText(String(state.homeScore), x + 200 * s, y + h / 2 + 1 * s);

  // Separador central Q + Clock + Shot Clock
  ctx.fillStyle = '#191D26';
  ctx.fillRect(x + 214 * s, y + 4 * s, 162 * s, h - 8 * s);
  ctx.textAlign = 'center';
  ctx.fillStyle = '#58A6D8';
  ctx.font = `700 ${Math.round(14 * s)}px "Plus Jakarta Sans", sans-serif`;
  ctx.fillText(`Q${state.period}`, x + 246 * s, y + 21 * s);
  ctx.fillStyle = '#FFFFFF';
  ctx.font = `700 ${Math.round(20 * s)}px "JetBrains Mono", monospace`;
  ctx.fillText(formatTimer(state.timerSeconds), x + 264 * s, y + 43 * s);

  // Shot clock 24s box
  ctx.fillStyle = state.shotClockSeconds <= 5 ? '#DB3D36' : '#FFD738';
  drawRoundedRect(ctx, x + 324 * s, y + 10 * s, 44 * s, h - 20 * s, 6 * s);
  ctx.fill();
  ctx.fillStyle = state.shotClockSeconds <= 5 ? '#FFFFFF' : '#000000';
  ctx.font = `700 ${Math.round(22 * s)}px "JetBrains Mono", monospace`;
  ctx.fillText(String(state.shotClockSeconds).padStart(2, '0'), x + 346 * s, y + h / 2 + 1 * s);

  // Score Visitante
  ctx.textAlign = 'left';
  ctx.fillStyle = '#FFD738';
  ctx.font = `700 ${Math.round(32 * s)}px "JetBrains Mono", monospace`;
  ctx.fillText(String(state.awayScore), x + 390 * s, y + h / 2 + 1 * s);

  // Visitante
  ctx.textAlign = 'right';
  ctx.fillStyle = '#FFFFFF';
  ctx.font = `700 ${Math.round(24 * s)}px "Barlow Condensed", sans-serif`;
  const awayCrest = getOverlayDrawable(config.away.crestDataUrl, config.away.crestMediaType);
  ctx.fillText(config.away.shortName.slice(0, 4).toUpperCase(), x + w - (awayCrest ? 60 : 22) * s, y + 24 * s);
  ctx.fillStyle = '#9CA3AF';
  ctx.font = `600 ${Math.round(12 * s)}px "Plus Jakarta Sans", sans-serif`;
  ctx.fillText(`Faltas: ${state.awayFouls}`, x + w - (awayCrest ? 60 : 22) * s, y + 46 * s);
  if (awayCrest) drawContainedSource(ctx, awayCrest, x + w - 52 * s, y + 12 * s, 34 * s, 36 * s);
  ctx.fillStyle = config.away.color;
  ctx.fillRect(x + w - 14 * s, y + 8 * s, 6 * s, h - 16 * s);

  ctx.restore();
}

function drawRacketAndSetTvScorebug(
  ctx: CanvasRenderingContext2D,
  width: number,
  height: number,
  config: MatchConfig,
  state: ScoreState
) {
  const s = width / 1280;
  const sport = getSportById(config.sportId);
  const x = 32 * s;
  const y = 26 * s;
  const rowH = 38 * s;
  const headerH = 22 * s;
  const nameW = 208 * s;
  const colW = 54 * s;
  const hasGames = Boolean(sport.usesGames);
  const w = nameW + colW * (hasGames ? 3 : 2);
  const h = headerH + rowH * 2;

  ctx.save();
  drawRoundedRect(ctx, x, y, w, h, 8 * s);
  ctx.fillStyle = 'rgba(10, 12, 16, 0.94)';
  ctx.fill();
  ctx.strokeStyle = 'rgba(255,255,255,0.16)';
  ctx.lineWidth = 1.5 * s;
  ctx.stroke();

  ctx.textBaseline = 'middle';
  ctx.fillStyle = '#9CA3AF';
  ctx.font = `700 ${Math.round(11 * s)}px "Plus Jakarta Sans", sans-serif`;
  ctx.textAlign = 'left';
  ctx.fillText(`${sport.name.toUpperCase()} · ${sport.periodLabel.toUpperCase()} ${state.period}`, x + 12 * s, y + headerH / 2);

  ctx.textAlign = 'center';
  ctx.fillText('SET', x + nameW + colW * 0.5, y + headerH / 2);
  if (hasGames) {
    ctx.fillText('GMS', x + nameW + colW * 1.5, y + headerH / 2);
    ctx.fillText('PTS', x + nameW + colW * 2.5, y + headerH / 2);
  } else {
    ctx.fillText('PTS', x + nameW + colW * 1.5, y + headerH / 2);
  }

  const rows = [
    {
      name: config.home.name.slice(0, 14).toUpperCase(),
      color: config.home.color,
      crest: config.home.crestDataUrl,
      crestType: config.home.crestMediaType,
      sets: state.homeSets,
      games: state.homeGames,
      pts: formatScoreDisplay(config.sportId, state, true),
      serving: state.possession === 'home',
    },
    {
      name: config.away.name.slice(0, 14).toUpperCase(),
      color: config.away.color,
      crest: config.away.crestDataUrl,
      crestType: config.away.crestMediaType,
      sets: state.awaySets,
      games: state.awayGames,
      pts: formatScoreDisplay(config.sportId, state, false),
      serving: state.possession === 'away',
    },
  ];

  rows.forEach((row, idx) => {
    const ry = y + headerH + idx * rowH;
    ctx.fillStyle = row.color;
    ctx.fillRect(x, ry, 6 * s, rowH);

    if (idx === 1) {
      ctx.fillStyle = 'rgba(255,255,255,0.08)';
      ctx.fillRect(x, ry, w, 1 * s);
    }

    const crest = getOverlayDrawable(row.crest, row.crestType);
    let nx = x + 16 * s;
    if (crest) {
      drawContainedSource(ctx, crest, nx, ry + 6 * s, 26 * s, 26 * s);
      nx += 32 * s;
    }

    ctx.textAlign = 'left';
    ctx.fillStyle = '#FFFFFF';
    ctx.font = `700 ${Math.round(20 * s)}px "Barlow Condensed", sans-serif`;
    ctx.fillText(row.name, nx, ry + rowH / 2 + 1 * s);

    if (row.serving && hasGames) {
      ctx.fillStyle = '#FFD738';
      ctx.beginPath();
      ctx.arc(x + nameW - 14 * s, ry + rowH / 2, 4.5 * s, 0, Math.PI * 2);
      ctx.fill();
    }

    ctx.textAlign = 'center';
    ctx.fillStyle = '#FFFFFF';
    ctx.font = `700 ${Math.round(21 * s)}px "JetBrains Mono", monospace`;
    ctx.fillText(String(row.sets), x + nameW + colW * 0.5, ry + rowH / 2 + 1 * s);

    if (hasGames) {
      ctx.fillStyle = '#58A6D8';
      ctx.fillText(String(row.games), x + nameW + colW * 1.5, ry + rowH / 2 + 1 * s);
      ctx.fillStyle = '#FFD738';
      ctx.fillRect(x + nameW + colW * 2, ry + 1 * s, colW - 2 * s, rowH - 2 * s);
      ctx.fillStyle = '#000000';
      ctx.fillText(row.pts, x + nameW + colW * 2.5, ry + rowH / 2 + 1 * s);
    } else {
      ctx.fillStyle = '#FFD738';
      ctx.fillRect(x + nameW + colW, ry + 1 * s, colW - 2 * s, rowH - 2 * s);
      ctx.fillStyle = '#000000';
      ctx.fillText(row.pts, x + nameW + colW * 1.5, ry + rowH / 2 + 1 * s);
    }
  });

  ctx.restore();
}

function drawBaseballTvScorebug(
  ctx: CanvasRenderingContext2D,
  width: number,
  height: number,
  config: MatchConfig,
  state: ScoreState
) {
  const s = width / 1280;
  const x = 32 * s;
  const y = 26 * s;
  const w = 430 * s;
  const h = 76 * s;

  ctx.save();
  drawRoundedRect(ctx, x, y, w, h, 8 * s);
  ctx.fillStyle = 'rgba(10, 12, 16, 0.94)';
  ctx.fill();
  ctx.strokeStyle = 'rgba(255,255,255,0.16)';
  ctx.lineWidth = 1.5 * s;
  ctx.stroke();

  // Filas de equipos
  ctx.textBaseline = 'middle';
  const rows = [
    { short: config.away.shortName, color: config.away.color, score: state.awayScore, y: y + 22 * s },
    { short: config.home.shortName, color: config.home.color, score: state.homeScore, y: y + 54 * s },
  ];
  for (const r of rows) {
    ctx.fillStyle = r.color;
    ctx.fillRect(x + 8 * s, r.y - 11 * s, 5 * s, 22 * s);
    ctx.textAlign = 'left';
    ctx.fillStyle = '#FFFFFF';
    ctx.font = `700 ${Math.round(22 * s)}px "Barlow Condensed", sans-serif`;
    ctx.fillText(r.short.slice(0, 4).toUpperCase(), x + 22 * s, r.y);
    ctx.textAlign = 'right';
    ctx.fillStyle = '#FFD738';
    ctx.font = `700 ${Math.round(24 * s)}px "JetBrains Mono", monospace`;
    ctx.fillText(String(r.score), x + 160 * s, r.y);
  }

  // Mini diamante MLB (1B, 2B, 3B)
  const dx = x + 226 * s;
  const dy = y + 38 * s;
  const dSize = 14 * s;
  const baseCoords = [
    { x: dx + dSize, y: dy, on: state.bases[0] }, // 1B
    { x: dx, y: dy - dSize, on: state.bases[1] }, // 2B
    { x: dx - dSize, y: dy, on: state.bases[2] }, // 3B
  ];
  for (const b of baseCoords) {
    ctx.save();
    ctx.translate(b.x, b.y);
    ctx.rotate(Math.PI / 4);
    ctx.fillStyle = b.on ? '#FFD738' : '#2C313A';
    ctx.fillRect(-6 * s, -6 * s, 12 * s, 12 * s);
    ctx.restore();
  }

  // Inning & B-S-O
  ctx.textAlign = 'center';
  ctx.fillStyle = '#58A6D8';
  ctx.font = `700 ${Math.round(20 * s)}px "Barlow Condensed", sans-serif`;
  ctx.fillText(`${state.isTopInning ? '▲' : '▼'} ${state.period}`, x + 310 * s, y + 24 * s);

  ctx.fillStyle = '#FFFFFF';
  ctx.font = `700 ${Math.round(16 * s)}px "JetBrains Mono", monospace`;
  ctx.fillText(`${state.outs} OUT`, x + 310 * s, y + 52 * s);

  ctx.fillStyle = '#9CA3AF';
  ctx.font = `700 ${Math.round(15 * s)}px "JetBrains Mono", monospace`;
  ctx.fillText(`B${state.balls}-S${state.strikes}`, x + 384 * s, y + 38 * s);
  ctx.restore();
}

function drawFootballNflTvScorebug(
  ctx: CanvasRenderingContext2D,
  width: number,
  height: number,
  config: MatchConfig,
  state: ScoreState
) {
  const s = width / 1280;
  const w = 720 * s;
  const h = 58 * s;
  const x = (width - w) / 2;
  const y = 24 * s;

  ctx.save();
  drawRoundedRect(ctx, x, y, w, h, 8 * s);
  ctx.fillStyle = 'rgba(10, 12, 16, 0.94)';
  ctx.fill();
  ctx.strokeStyle = 'rgba(255,255,255,0.16)';
  ctx.lineWidth = 1.5 * s;
  ctx.stroke();

  ctx.textBaseline = 'middle';
  // Local
  ctx.fillStyle = config.home.color;
  ctx.fillRect(x, y, 165 * s, h);
  ctx.textAlign = 'left';
  ctx.fillStyle = '#FFFFFF';
  ctx.font = `700 ${Math.round(25 * s)}px "Barlow Condensed", sans-serif`;
  ctx.fillText(config.home.shortName.slice(0, 4).toUpperCase(), x + 16 * s, y + h / 2);
  ctx.textAlign = 'right';
  ctx.font = `700 ${Math.round(30 * s)}px "JetBrains Mono", monospace`;
  ctx.fillText(String(state.homeScore), x + 150 * s, y + h / 2);

  // Visitante
  ctx.fillStyle = config.away.color;
  ctx.fillRect(x + 165 * s, y, 165 * s, h);
  ctx.textAlign = 'left';
  ctx.fillStyle = '#FFFFFF';
  ctx.font = `700 ${Math.round(25 * s)}px "Barlow Condensed", sans-serif`;
  ctx.fillText(config.away.shortName.slice(0, 4).toUpperCase(), x + 181 * s, y + h / 2);
  ctx.textAlign = 'right';
  ctx.font = `700 ${Math.round(30 * s)}px "JetBrains Mono", monospace`;
  ctx.fillText(String(state.awayScore), x + 315 * s, y + h / 2);

  // Quarter + Clock + Down & Distance
  ctx.textAlign = 'center';
  ctx.fillStyle = '#58A6D8';
  ctx.font = `700 ${Math.round(18 * s)}px "Barlow Condensed", sans-serif`;
  ctx.fillText(`Q${state.period}`, x + 382 * s, y + h / 2);
  ctx.fillStyle = '#FFFFFF';
  ctx.font = `700 ${Math.round(22 * s)}px "JetBrains Mono", monospace`;
  ctx.fillText(formatTimer(state.timerSeconds), x + 468 * s, y + h / 2);

  ctx.fillStyle = '#FFD738';
  ctx.fillRect(x + 545 * s, y + 6 * s, 165 * s, h - 12 * s);
  ctx.fillStyle = '#000000';
  ctx.font = `700 ${Math.round(22 * s)}px "Barlow Condensed", sans-serif`;
  ctx.fillText(`${state.down}º & ${state.distance} · ${state.possession === 'home' ? '◀' : '▶'}`, x + 628 * s, y + h / 2);
  ctx.restore();
}

function drawClassicStyledScorebug(
  ctx: CanvasRenderingContext2D,
  width: number,
  height: number,
  config: MatchConfig,
  state: ScoreState
) {
  const sport = getSportById(config.sportId);
  const homeDisplay = formatScoreDisplay(config.sportId, state, true);
  const awayDisplay = formatScoreDisplay(config.sportId, state, false);
  const periodLabel = formatPeriodLabel(config.sportId, state);
  const timerText = formatTimer(state.timerSeconds);
  const s = width / 1280;

  let barW = 640 * s;
  let barH = 68 * s;
  let x = 32 * s;
  let y = 26 * s;

  if (config.scoreboardStyle === 'minimal') {
    barW = 470 * s;
    barH = 60 * s;
    x = 24 * s;
    y = 24 * s;
  } else if (config.scoreboardStyle === 'transmision') {
    barW = width - 80 * s;
    barH = 74 * s;
    x = 40 * s;
    y = height - barH - 28 * s;
  } else if (config.scoreboardStyle === 'estadio') {
    barW = 720 * s;
    barH = 86 * s;
    x = 32 * s;
    y = 24 * s;
  }

  ctx.save();
  drawRoundedRect(ctx, x, y, barW, barH, 10 * s);
  ctx.fillStyle = config.scoreboardStyle === 'estadio' ? 'rgba(0,0,0,0.92)' : 'rgba(12,13,15,0.88)';
  ctx.fill();
  ctx.lineWidth = 1.5 * s;
  ctx.strokeStyle = config.scoreboardStyle === 'estadio' ? '#FFD738' : '#262A32';
  ctx.stroke();

  const cy = y + barH / 2;

  ctx.fillStyle = config.home.color;
  ctx.fillRect(x + 10 * s, y + 10 * s, 6 * s, barH - 20 * s);

  const homeCrest = getOverlayDrawable(config.home.crestDataUrl, config.home.crestMediaType);
  let homeTextX = x + 26 * s;
  if (homeCrest) {
    const imgSize = barH - 22 * s;
    drawContainedSource(ctx, homeCrest, x + 22 * s, y + 11 * s, imgSize, imgSize);
    homeTextX = x + 28 * s + imgSize;
  }

  ctx.textBaseline = 'middle';
  ctx.textAlign = 'left';
  ctx.fillStyle = '#FFFFFF';
  ctx.font = `700 ${Math.round(24 * s)}px "Barlow Condensed", sans-serif`;
  ctx.fillText(config.home.shortName.slice(0, 4).toUpperCase(), homeTextX, cy + 1 * s);

  const scoreCenterX = x + barW * 0.44;
  ctx.textAlign = 'center';
  ctx.fillStyle = '#FFD738';
  ctx.font = `700 ${Math.round((config.scoreboardStyle === 'estadio' ? 44 : 36) * s)}px "JetBrains Mono", monospace`;
  ctx.fillText(`${homeDisplay} - ${awayDisplay}`, scoreCenterX, cy + 1 * s);

  if (sport.usesSets || sport.usesGames) {
    ctx.fillStyle = '#9CA3AF';
    ctx.font = `600 ${Math.round(13 * s)}px "Plus Jakarta Sans", sans-serif`;
    const meta = sport.usesGames
      ? `Sets ${state.homeSets}-${state.awaySets} · Games ${state.homeGames}-${state.awayGames}`
      : `Sets ${state.homeSets}-${state.awaySets}`;
    ctx.fillText(meta, scoreCenterX, y + barH - 9 * s);
  }

  const awayRightX = x + barW * 0.72;
  ctx.textAlign = 'right';
  ctx.fillStyle = '#FFFFFF';
  ctx.font = `700 ${Math.round(24 * s)}px "Barlow Condensed", sans-serif`;
  ctx.fillText(config.away.shortName.slice(0, 4).toUpperCase(), awayRightX, cy + 1 * s);

  const awayCrest = getOverlayDrawable(config.away.crestDataUrl, config.away.crestMediaType);
  if (awayCrest) {
    const imgSize = barH - 22 * s;
    drawContainedSource(ctx, awayCrest, awayRightX + 8 * s, y + 11 * s, imgSize, imgSize);
    ctx.fillStyle = config.away.color;
    ctx.fillRect(awayRightX + 14 * s + imgSize, y + 10 * s, 6 * s, barH - 20 * s);
  } else {
    ctx.fillStyle = config.away.color;
    ctx.fillRect(awayRightX + 10 * s, y + 10 * s, 6 * s, barH - 20 * s);
  }

  const divX = x + barW * 0.81;
  ctx.strokeStyle = 'rgba(255,255,255,0.14)';
  ctx.lineWidth = 1 * s;
  ctx.beginPath();
  ctx.moveTo(divX, y + 10 * s);
  ctx.lineTo(divX, y + barH - 10 * s);
  ctx.stroke();

  ctx.textAlign = 'right';
  ctx.fillStyle = '#58A6D8';
  ctx.font = `600 ${Math.round(14 * s)}px "Plus Jakarta Sans", sans-serif`;
  ctx.fillText(periodLabel.toUpperCase(), x + barW - 16 * s, y + barH * 0.34);

  ctx.fillStyle = '#FFFFFF';
  ctx.font = `700 ${Math.round(22 * s)}px "JetBrains Mono", monospace`;
  ctx.fillText(timerText, x + barW - 16 * s, y + barH * 0.7);
  ctx.restore();
}

function drawSponsorBug(
  ctx: CanvasRenderingContext2D,
  width: number,
  height: number,
  config: MatchConfig,
  sponsorIndex: number
) {
  if (!config.sponsors.length) return;
  const sponsor = config.sponsors[sponsorIndex % config.sponsors.length];
  const drawable = getOverlayDrawable(sponsor.dataUrl, sponsor.mediaType);
  if (!drawable) return;
  const s = width / 1280;
  const boxW = 196 * s;
  const boxH = 98 * s;
  const x = width - boxW - 24 * s;
  const y = 24 * s;
  ctx.save();
  drawRoundedRect(ctx, x, y, boxW, boxH, 10 * s);
  ctx.fillStyle = 'rgba(0,0,0,0.82)';
  ctx.fill();
  ctx.strokeStyle = 'rgba(255,255,255,0.22)';
  ctx.lineWidth = 1.5 * s;
  ctx.stroke();
  drawContainedSource(ctx, drawable, x + 8 * s, y + 8 * s, boxW - 16 * s, boxH - 16 * s);
  ctx.restore();
}

export function readFileAsDataUrl(file: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result));
    reader.onerror = () => reject(reader.error);
    reader.readAsDataURL(file);
  });
}
