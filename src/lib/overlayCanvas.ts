import { formatPeriodLabel, formatScoreDisplay, formatTimer, getSportById } from '../data/sports';
import { MatchConfig, ScoreState } from '../types/megcam';

const imageCache = new Map<string, HTMLImageElement>();

function getCachedImage(src: string | null | undefined): HTMLImageElement | null {
  if (!src) return null;
  const cached = imageCache.get(src);
  if (cached) return cached.complete && cached.naturalWidth > 0 ? cached : null;
  const img = new Image();
  img.crossOrigin = 'anonymous';
  img.src = src;
  imageCache.set(src, img);
  return null;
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

export function drawBroadcastFrame(
  ctx: CanvasRenderingContext2D,
  width: number,
  height: number,
  config: MatchConfig,
  state: ScoreState,
  source: HTMLVideoElement | HTMLImageElement | null,
  zoom: number,
  sponsorIndex: number
) {
  ctx.save();
  ctx.fillStyle = '#000000';
  ctx.fillRect(0, 0, width, height);

  // Pantalla de pausa cubre toda la imagen incrustada en el video
  if (state.activePauseId !== null) {
    const pause = config.pauseScreens.find((p) => p.id === state.activePauseId);
    const bgImg = getCachedImage(pause?.imageDataUrl);
    if (bgImg) {
      drawCoverImage(ctx, bgImg, width, height, 1);
    } else if (source) {
      ctx.save();
      ctx.globalAlpha = 0.25;
      drawCoverImage(ctx, source, width, height, 1);
      ctx.restore();
    }

    ctx.fillStyle = 'rgba(0, 0, 0, 0.72)';
    ctx.fillRect(0, 0, width, height);

    const megLogo = getCachedImage(config.customLogoDataUrl || '/src/assets/images/megcam_sport_logo_1797970521718.jpg');
    if (megLogo) {
      const logoSize = Math.round(height * 0.19);
      ctx.drawImage(megLogo, (width - logoSize) / 2, height * 0.22, logoSize, logoSize);
    }

    ctx.textAlign = 'center';
    ctx.fillStyle = '#FFD738';
    ctx.font = `700 ${Math.round(height * 0.095)}px "Barlow Condensed", sans-serif`;
    ctx.fillText(pause?.title || 'PAUSA', width / 2, height * 0.56);

    ctx.fillStyle = '#FFFFFF';
    ctx.font = `500 ${Math.round(height * 0.04)}px "Plus Jakarta Sans", sans-serif`;
    ctx.fillText(pause?.subtitle || '', width / 2, height * 0.64);

    drawSponsorBug(ctx, width, height, config, sponsorIndex);
    ctx.restore();
    return;
  }

  // Cámara o fondo de arena con zoom digital
  if (source) {
    drawCoverImage(ctx, source, width, height, zoom);
  }

  // Sutil viñeta superior/inferior para legibilidad del marcador incrustado
  const topGrad = ctx.createLinearGradient(0, 0, 0, height * 0.22);
  topGrad.addColorStop(0, 'rgba(0,0,0,0.55)');
  topGrad.addColorStop(1, 'rgba(0,0,0,0)');
  ctx.fillStyle = topGrad;
  ctx.fillRect(0, 0, width, height * 0.22);

  drawScoreboardOverlay(ctx, width, height, config, state);
  drawSponsorBug(ctx, width, height, config, sponsorIndex);
  ctx.restore();
}

function drawCoverImage(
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

export function drawScoreboardOverlay(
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

  // Color + Escudo Local
  ctx.fillStyle = config.home.color;
  ctx.fillRect(x + 10 * s, y + 10 * s, 6 * s, barH - 20 * s);

  const homeCrest = getCachedImage(config.home.crestDataUrl);
  let homeTextX = x + 26 * s;
  if (homeCrest) {
    const imgSize = barH - 22 * s;
    ctx.drawImage(homeCrest, x + 22 * s, y + 11 * s, imgSize, imgSize);
    homeTextX = x + 28 * s + imgSize;
  }

  ctx.textBaseline = 'middle';
  ctx.textAlign = 'left';
  ctx.fillStyle = '#FFFFFF';
  ctx.font = `700 ${Math.round(24 * s)}px "Barlow Condensed", sans-serif`;
  ctx.fillText(config.home.shortName.slice(0, 4).toUpperCase(), homeTextX, cy + 1 * s);

  // Puntaje central + sets/games si aplica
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

  // Visitante + Escudo
  const awayRightX = x + barW * 0.72;
  ctx.textAlign = 'right';
  ctx.fillStyle = '#FFFFFF';
  ctx.font = `700 ${Math.round(24 * s)}px "Barlow Condensed", sans-serif`;
  ctx.fillText(config.away.shortName.slice(0, 4).toUpperCase(), awayRightX, cy + 1 * s);

  const awayCrest = getCachedImage(config.away.crestDataUrl);
  if (awayCrest) {
    const imgSize = barH - 22 * s;
    ctx.drawImage(awayCrest, awayRightX + 8 * s, y + 11 * s, imgSize, imgSize);
    ctx.fillStyle = config.away.color;
    ctx.fillRect(awayRightX + 14 * s + imgSize, y + 10 * s, 6 * s, barH - 20 * s);
  } else {
    ctx.fillStyle = config.away.color;
    ctx.fillRect(awayRightX + 10 * s, y + 10 * s, 6 * s, barH - 20 * s);
  }

  // Divisor antes de período/reloj
  const divX = x + barW * 0.81;
  ctx.strokeStyle = 'rgba(255,255,255,0.14)';
  ctx.lineWidth = 1 * s;
  ctx.beginPath();
  ctx.moveTo(divX, y + 10 * s);
  ctx.lineTo(divX, y + barH - 10 * s);
  ctx.stroke();

  // Período y cronómetro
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
  const img = getCachedImage(sponsor.dataUrl);
  if (!img) return;
  const s = width / 1280;
  const boxW = 154 * s;
  const boxH = 82 * s;
  const x = width - boxW - 24 * s;
  const y = 24 * s;
  ctx.save();
  drawRoundedRect(ctx, x, y, boxW, boxH, 10 * s);
  ctx.fillStyle = 'rgba(0,0,0,0.78)';
  ctx.fill();
  ctx.strokeStyle = 'rgba(255,255,255,0.16)';
  ctx.lineWidth = 1 * s;
  ctx.stroke();
  const ratio = Math.min((boxW - 18 * s) / img.naturalWidth, (boxH - 18 * s) / img.naturalHeight);
  const dw = img.naturalWidth * ratio;
  const dh = img.naturalHeight * ratio;
  ctx.drawImage(img, x + (boxW - dw) / 2, y + (boxH - dh) / 2, dw, dh);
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
