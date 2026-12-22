import 'dotenv/config';
import express, { Request, Response } from 'express';
import fs from 'fs';
import path from 'path';
import crypto from 'crypto';
import JSZip from 'jszip';
import { createServer as createViteServer } from 'vite';

interface RemoteSessionState {
  code: string;
  updatedAt: number;
  sportId: string;
  sportName: string;
  homeName: string;
  homeShort: string;
  homeColor: string;
  awayName: string;
  awayShort: string;
  awayColor: string;
  homeScore: number;
  awayScore: number;
  homeSets: number;
  awaySets: number;
  homeGames: number;
  awayGames: number;
  homeDisplay: string;
  awayDisplay: string;
  period: number;
  periodLabel: string;
  timerSeconds: number;
  timerRunning: boolean;
  activePauseId: number | null;
  lastCommand?: {
    id: string;
    type: 'score' | 'period' | 'timer_toggle' | 'timer_reset' | 'pause' | 'highlight';
    team?: 'home' | 'away';
    delta?: number;
    wicket?: boolean;
    pauseId?: number | null;
  };
}

interface SessionBucket {
  state: RemoteSessionState;
  clients: Set<Response>;
}

const sessions = new Map<string, SessionBucket>();

function generateAccessCode(): string {
  return String(crypto.randomInt(100000, 999999));
}

function broadcastSession(bucket: SessionBucket) {
  const payload = `data: ${JSON.stringify(bucket.state)}\n\n`;
  for (const res of bucket.clients) {
    try {
      res.write(payload);
    } catch {
      bucket.clients.delete(res);
    }
  }
}

function addDirectoryToZip(zip: JSZip, fsDir: string, zipPrefix: string) {
  if (!fs.existsSync(fsDir)) return;
  const entries = fs.readdirSync(fsDir, { withFileTypes: true });
  for (const entry of entries) {
    const fullPath = path.join(fsDir, entry.name);
    const entryZipPath = path.posix.join(zipPrefix, entry.name);
    if (entry.isDirectory()) {
      addDirectoryToZip(zip, fullPath, entryZipPath);
    } else if (entry.isFile()) {
      zip.file(entryZipPath, fs.readFileSync(fullPath));
    }
  }
}

async function startServer() {
  const app = express();
  const PORT = Number(process.env.PORT) || 3000;

  app.use(express.json({ limit: '2mb' }));

  // Crear nueva sesión de marcador remoto con código de acceso de 6 dígitos
  app.post('/api/remote/session', (req: Request, res: Response) => {
    let code = generateAccessCode();
    while (sessions.has(code)) {
      code = generateAccessCode();
    }
    const body = req.body ?? {};
    const initialState: RemoteSessionState = {
      code,
      updatedAt: Date.now(),
      sportId: String(body.sportId ?? 'futbol'),
      sportName: String(body.sportName ?? 'Fútbol'),
      homeName: String(body.homeName ?? 'Local'),
      homeShort: String(body.homeShort ?? 'LOC'),
      homeColor: String(body.homeColor ?? '#58A6D8'),
      awayName: String(body.awayName ?? 'Visitante'),
      awayShort: String(body.awayShort ?? 'VIS'),
      awayColor: String(body.awayColor ?? '#DB3D36'),
      homeScore: Number(body.homeScore ?? 0),
      awayScore: Number(body.awayScore ?? 0),
      homeSets: Number(body.homeSets ?? 0),
      awaySets: Number(body.awaySets ?? 0),
      homeGames: Number(body.homeGames ?? 0),
      awayGames: Number(body.awayGames ?? 0),
      homeDisplay: String(body.homeDisplay ?? '0'),
      awayDisplay: String(body.awayDisplay ?? '0'),
      period: Number(body.period ?? 1),
      periodLabel: String(body.periodLabel ?? 'Tiempo 1'),
      timerSeconds: Number(body.timerSeconds ?? 0),
      timerRunning: Boolean(body.timerRunning ?? false),
      activePauseId: typeof body.activePauseId === 'number' ? body.activePauseId : null,
    };
    sessions.set(code, { state: initialState, clients: new Set() });
    res.json({ code, state: initialState });
  });

  // Actualizar estado desde la cámara principal (sin guardar ni recibir claves RTMP)
  app.put('/api/remote/session/:code', (req: Request, res: Response) => {
    const code = req.params.code;
    const bucket = sessions.get(code);
    if (!bucket) {
      res.status(404).json({ error: 'Sesión remota no encontrada' });
      return;
    }
    const body = req.body ?? {};
    bucket.state = {
      ...bucket.state,
      sportId: body.sportId ?? bucket.state.sportId,
      sportName: body.sportName ?? bucket.state.sportName,
      homeName: body.homeName ?? bucket.state.homeName,
      homeShort: body.homeShort ?? bucket.state.homeShort,
      homeColor: body.homeColor ?? bucket.state.homeColor,
      awayName: body.awayName ?? bucket.state.awayName,
      awayShort: body.awayShort ?? bucket.state.awayShort,
      awayColor: body.awayColor ?? bucket.state.awayColor,
      homeScore: Number(body.homeScore ?? bucket.state.homeScore),
      awayScore: Number(body.awayScore ?? bucket.state.awayScore),
      homeSets: Number(body.homeSets ?? bucket.state.homeSets),
      awaySets: Number(body.awaySets ?? bucket.state.awaySets),
      homeGames: Number(body.homeGames ?? bucket.state.homeGames),
      awayGames: Number(body.awayGames ?? bucket.state.awayGames),
      homeDisplay: String(body.homeDisplay ?? bucket.state.homeDisplay),
      awayDisplay: String(body.awayDisplay ?? bucket.state.awayDisplay),
      period: Number(body.period ?? bucket.state.period),
      periodLabel: String(body.periodLabel ?? bucket.state.periodLabel),
      timerSeconds: Number(body.timerSeconds ?? bucket.state.timerSeconds),
      timerRunning: Boolean(body.timerRunning ?? bucket.state.timerRunning),
      activePauseId: body.activePauseId === null ? null : (typeof body.activePauseId === 'number' ? body.activePauseId : bucket.state.activePauseId),
      updatedAt: Date.now(),
    };
    broadcastSession(bucket);
    res.json({ ok: true });
  });

  // Consultar estado actual desde el segundo celular
  app.get('/api/remote/session/:code', (req: Request, res: Response) => {
    const bucket = sessions.get(req.params.code);
    if (!bucket) {
      res.status(404).json({ error: 'Código de acceso inválido o sesión cerrada' });
      return;
    }
    res.json(bucket.state);
  });

  // Stream en tiempo real (SSE)
  app.get('/api/remote/session/:code/events', (req: Request, res: Response) => {
    const bucket = sessions.get(req.params.code);
    if (!bucket) {
      res.status(404).json({ error: 'Sesión no encontrada' });
      return;
    }
    res.setHeader('Content-Type', 'text/event-stream');
    res.setHeader('Cache-Control', 'no-cache');
    res.setHeader('Connection', 'keep-alive');
    res.flushHeaders?.();
    res.write(`data: ${JSON.stringify(bucket.state)}\n\n`);
    bucket.clients.add(res);

    req.on('close', () => {
      bucket.clients.delete(res);
    });
  });

  // Enviar comando desde el segundo celular hacia la cámara principal
  app.post('/api/remote/session/:code/command', (req: Request, res: Response) => {
    const bucket = sessions.get(req.params.code);
    if (!bucket) {
      res.status(404).json({ error: 'Código inválido' });
      return;
    }
    const body = req.body ?? {};
    const validTypes = ['score', 'period', 'timer_toggle', 'timer_reset', 'pause', 'highlight'];
    if (!validTypes.includes(body.type)) {
      res.status(400).json({ error: 'Comando inválido' });
      return;
    }
    bucket.state = {
      ...bucket.state,
      updatedAt: Date.now(),
      lastCommand: {
        id: crypto.randomUUID(),
        type: body.type,
        team: body.team === 'away' ? 'away' : 'home',
        delta: typeof body.delta === 'number' ? body.delta : 1,
        wicket: Boolean(body.wicket),
        pauseId: body.pauseId === null ? null : Number(body.pauseId),
      },
    };
    broadcastSession(bucket);
    res.json({ ok: true, commandId: bucket.state.lastCommand?.id });
  });

  // Descargar proyecto Android Kotlin/Compose + GitHub Actions workflow como ZIP
  app.get('/api/android-project.zip', async (_req: Request, res: Response) => {
    try {
      const zip = new JSZip();
      const rootDir = process.cwd();
      addDirectoryToZip(zip, path.join(rootDir, 'android'), 'android');
      addDirectoryToZip(zip, path.join(rootDir, '.github'), '.github');
      const readmePath = path.join(rootDir, 'README_ANDROID.md');
      if (fs.existsSync(readmePath)) {
        zip.file('README_ANDROID.md', fs.readFileSync(readmePath));
      }
      const buffer = await zip.generateAsync({ type: 'nodebuffer', compression: 'DEFLATE' });
      res.setHeader('Content-Type', 'application/zip');
      res.setHeader('Content-Disposition', 'attachment; filename="MegCam-Android-Kotlin.zip"');
      res.send(buffer);
    } catch (err) {
      console.error('Error al generar ZIP de proyecto Android:', err);
      res.status(500).json({ error: 'No se pudo generar el paquete Android' });
    }
  });

  // Limpiar sesiones inactivas mayores a 6 horas
  setInterval(() => {
    const cutoff = Date.now() - 6 * 60 * 60 * 1000;
    for (const [code, bucket] of sessions.entries()) {
      if (bucket.state.updatedAt < cutoff && bucket.clients.size === 0) {
        sessions.delete(code);
      }
    }
  }, 15 * 60 * 1000);

  if (process.env.NODE_ENV !== 'production') {
    const vite = await createViteServer({
      server: { middlewareMode: true },
      appType: 'spa',
    });
    app.use(vite.middlewares);
  } else {
    const distDir = path.join(process.cwd(), 'dist');
    app.use(express.static(distDir));
    app.get('*', (_req, res) => {
      res.sendFile(path.join(distDir, 'index.html'));
    });
  }

  app.listen(PORT, '0.0.0.0', () => {
    console.log(`MegCam server listening on http://localhost:${PORT}`);
  });
}

startServer();
