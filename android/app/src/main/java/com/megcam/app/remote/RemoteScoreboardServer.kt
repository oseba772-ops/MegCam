package com.megcam.app.remote

import android.content.Context
import android.net.wifi.WifiManager
import com.megcam.app.data.MatchConfig
import com.megcam.app.data.NewsConfig
import com.megcam.app.data.NewsLiveState
import com.megcam.app.data.NewsTheme
import com.megcam.app.data.ScoreState
import com.megcam.app.data.SportsRules
import fi.iki.elonen.NanoHTTPD
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.SecureRandom
import kotlin.math.abs

class RemoteScoreboardServer(
    private val port: Int = 8080,
    private val mode: String = "sports",
    private val getConfig: () -> MatchConfig = { MatchConfig() },
    private val getState: () -> ScoreState = { ScoreState() },
    private val onScoreAction: (team: String, delta: Int, isWicket: Boolean) -> Unit = { _, _, _ -> },
    private val onPeriodAction: (delta: Int) -> Unit = {},
    private val onTimerToggle: () -> Unit = {},
    private val onTimerReset: () -> Unit = {},
    private val onPauseSelect: (pauseId: Int?) -> Unit = {},
    private val getNewsConfig: () -> NewsConfig = { NewsConfig() },
    private val getNewsState: () -> NewsLiveState = { NewsLiveState() },
    private val getMicMuted: () -> Boolean = { false },
    private val onMicToggle: () -> Unit = {},
    private val onNewsStateUpdate: (NewsLiveState) -> Unit = {},
    private val onNewsThemeChange: (NewsTheme) -> Unit = {}
) : NanoHTTPD(port) {

    private val json = Json { encodeDefaults = true }
    val accessCode: String = generateCode()

    private fun generateCode(): String {
        val random = SecureRandom()
        return (100000 + abs(random.nextInt()) % 900000).toString()
    }

    @Suppress("DEPRECATION")
    override fun serve(session: IHTTPSession): Response {
        val uri = session.uri
        val params = session.parms
        val providedCode = params["code"] ?: session.headers["x-megcam-code"]

        if (uri == "/" || uri == "/index.html") {
            return newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", buildRemoteHtml())
        }

        if (providedCode != accessCode) {
            return newFixedLengthResponse(
                Response.Status.UNAUTHORIZED,
                "application/json",
                """{"error":"Código de acceso inválido"}"""
            )
        }

        return when (uri) {
            "/api/state" -> {
                val payload = if (mode == "news") {
                    val cfg = getNewsConfig()
                    val st = getNewsState()
                    json.encodeToString(
                        RemoteNewsSnapshot(
                            mode = "news",
                            theme = cfg.theme.name,
                            headline = st.headline,
                            subheadline = st.subheadline,
                            showLowerThird = st.showLowerThird,
                            speakerName = st.speakerName,
                            speakerRole = st.speakerRole,
                            showSpeakerCard = st.showSpeakerCard,
                            tickerText = st.tickerText,
                            showTicker = st.showTicker,
                            breakingActive = st.breakingActive,
                            activePauseId = st.activePauseScreenId,
                            micMuted = getMicMuted(),
                            headlines = cfg.headlines.map { RemoteHeadlineItem(it.id, it.title, it.subtitle) }
                        )
                    )
                } else {
                    json.encodeToString(
                        RemoteSnapshot(
                            mode = "sports",
                            sport = getConfig().sport.displayName,
                            homeName = getConfig().home.name,
                            awayName = getConfig().away.name,
                            homeDisplay = SportsRules.formatScore(getConfig().sport, getState(), true),
                            awayDisplay = SportsRules.formatScore(getConfig().sport, getState(), false),
                            periodLabel = SportsRules.formatPeriod(getConfig().sport, getState()),
                            timerText = SportsRules.formatTimer(getState().timerSeconds),
                            timerRunning = getState().timerRunning,
                            activePauseId = getState().activePauseScreenId,
                            micMuted = getMicMuted()
                        )
                    )
                }
                newFixedLengthResponse(Response.Status.OK, "application/json", payload)
            }
            "/api/score" -> {
                val team = params["team"] ?: "home"
                val delta = params["delta"]?.toIntOrNull() ?: 1
                val isWicket = params["wicket"] == "true"
                onScoreAction(team, delta, isWicket)
                newFixedLengthResponse(Response.Status.OK, "application/json", """{"ok":true}""")
            }
            "/api/period" -> {
                val delta = params["delta"]?.toIntOrNull() ?: 1
                onPeriodAction(delta)
                newFixedLengthResponse(Response.Status.OK, "application/json", """{"ok":true}""")
            }
            "/api/timer/toggle" -> {
                onTimerToggle()
                newFixedLengthResponse(Response.Status.OK, "application/json", """{"ok":true}""")
            }
            "/api/timer/reset" -> {
                onTimerReset()
                newFixedLengthResponse(Response.Status.OK, "application/json", """{"ok":true}""")
            }
            "/api/pause" -> {
                val id = params["id"]?.toIntOrNull()
                onPauseSelect(if (id != null && id in 1..4) id else null)
                newFixedLengthResponse(Response.Status.OK, "application/json", """{"ok":true}""")
            }
            "/api/mic/toggle" -> {
                onMicToggle()
                newFixedLengthResponse(Response.Status.OK, "application/json", """{"ok":true}""")
            }
            "/api/news/update" -> {
                val cur = getNewsState()
                val next = cur.copy(
                    headline = params["headline"]?.take(160) ?: cur.headline,
                    subheadline = params["subheadline"]?.take(220) ?: cur.subheadline,
                    showLowerThird = params["showLowerThird"]?.let { it == "true" } ?: cur.showLowerThird,
                    speakerName = params["speakerName"]?.take(80) ?: cur.speakerName,
                    speakerRole = params["speakerRole"]?.take(100) ?: cur.speakerRole,
                    showSpeakerCard = params["showSpeakerCard"]?.let { it == "true" } ?: cur.showSpeakerCard,
                    tickerText = params["tickerText"]?.take(500) ?: cur.tickerText,
                    showTicker = params["showTicker"]?.let { it == "true" } ?: cur.showTicker,
                    breakingActive = params["breakingActive"]?.let { it == "true" } ?: cur.breakingActive
                )
                onNewsStateUpdate(next)
                newFixedLengthResponse(Response.Status.OK, "application/json", """{"ok":true}""")
            }
            "/api/news/theme" -> {
                val themeName = params["theme"]
                val theme = NewsTheme.entries.firstOrNull { it.name == themeName }
                if (theme != null) onNewsThemeChange(theme)
                newFixedLengthResponse(Response.Status.OK, "application/json", """{"ok":true}""")
            }
            else -> newFixedLengthResponse(Response.Status.NOT_FOUND, "application/json", """{"error":"Ruta no encontrada"}""")
        }
    }

    private fun buildRemoteHtml(): String = """
        <!doctype html>
        <html lang="es">
        <head>
          <meta charset="utf-8"/>
          <meta name="viewport" content="width=device-width,initial-scale=1"/>
          <title>MegCam Control Remoto</title>
          <style>
            body{background:#000;color:#fff;font-family:system-ui,sans-serif;margin:0;padding:16px}
            .card{background:#0E1013;border:1px solid #262A32;border-radius:14px;padding:14px;margin-bottom:12px}
            .row{display:flex;gap:8px;align-items:center;justify-content:space-between;flex-wrap:wrap}
            input,textarea{width:100%;padding:10px;border-radius:10px;border:1px solid #262A32;background:#171A1F;color:#fff;font-size:15px;box-sizing:border-box;margin-top:6px}
            button{background:#171A1F;color:#fff;border:1px solid #262A32;border-radius:10px;padding:12px;font-size:14px;font-weight:700;flex:1}
            button.yellow{background:#FFD738;color:#000;border:none}
            button.blue{background:#58A6D8;color:#000;border:none}
            button.green{background:#6AAC6F;color:#000;border:none}
            button.red{background:#DB3D36;color:#fff;border:none}
            .score{font-size:42px;font-weight:800;text-align:center}
            .muted{color:#A0A7B4;font-size:12px}
            .hitem{background:#000;border:1px solid #262A32;border-radius:10px;padding:8px;margin-top:6px;display:flex;justify-content:space-between;align-items:center;gap:8px}
          </style>
        </head>
        <body>
          <h2 style="margin:0 0 12px;color:#FFD738">MegCam Remoto</h2>
          <div id="auth" class="card">
            <p class="muted">Ingresá el código de 6 dígitos que aparece en la cámara principal:</p>
            <input id="codeInput" maxlength="6" inputmode="numeric" placeholder="Código"/>
            <div style="height:10px"></div>
            <button class="yellow" style="width:100%" onclick="connect()">Conectar</button>
            <p id="err" style="color:#DB3D36"></p>
          </div>

          <div id="sportsPanel" style="display:none">
            <div class="card">
              <div class="row"><span id="sport" class="muted"></span><span id="period" style="color:#FFD738;font-weight:700"></span></div>
              <div id="timer" class="score" style="font-size:32px;margin:8px 0">00:00</div>
              <div class="row">
                <button class="blue" onclick="post('/api/timer/toggle')">Iniciar / Pausar</button>
                <button onclick="post('/api/timer/reset')">Reiniciar</button>
              </div>
            </div>
            <div class="card">
              <div class="row">
                <div style="flex:1;text-align:center"><div id="hName" class="muted">Local</div><div id="hScore" class="score">0</div></div>
                <div style="flex:1;text-align:center"><div id="aName" class="muted">Visitante</div><div id="aScore" class="score">0</div></div>
              </div>
              <div class="row" style="margin-top:8px">
                <button class="blue" onclick="post('/api/score?team=home&delta=1')">+1 Local</button>
                <button class="red" onclick="post('/api/score?team=away&delta=1')">+1 Visita</button>
              </div>
              <div class="row" style="margin-top:8px">
                <button onclick="post('/api/score?team=home&delta=-1')">-1 Local</button>
                <button onclick="post('/api/score?team=away&delta=-1')">-1 Visita</button>
              </div>
            </div>
            <div class="card">
              <div class="row" style="margin-bottom:8px">
                <button onclick="post('/api/period?delta=-1')">Período -</button>
                <button class="yellow" onclick="post('/api/period?delta=1')">Período +</button>
              </div>
              <div class="row">
                <button class="green" onclick="post('/api/pause?id=0')">Vivo</button>
                <button onclick="post('/api/pause?id=1')">P1</button>
                <button onclick="post('/api/pause?id=2')">P2</button>
                <button onclick="post('/api/pause?id=3')">P3</button>
                <button onclick="post('/api/pause?id=4')">P4</button>
              </div>
            </div>
          </div>

          <div id="newsPanel" style="display:none">
            <div class="card">
              <div class="row" style="margin-bottom:8px">
                <button id="micBtn" onclick="post('/api/mic/toggle')">MIC</button>
                <button id="brkBtn" class="red" onclick="toggleBreaking()">ÚLTIMO MOMENTO</button>
              </div>
              <div class="row">
                <button class="green" onclick="post('/api/pause?id=0')">Vivo</button>
                <button onclick="post('/api/pause?id=1')">P1</button>
                <button onclick="post('/api/pause?id=2')">P2</button>
                <button onclick="post('/api/pause?id=3')">P3</button>
                <button onclick="post('/api/pause?id=4')">P4</button>
              </div>
              <div class="row" style="margin-top:8px">
                <button onclick="post('/api/news/theme?theme=NOTICIERO')">Noticiero</button>
                <button onclick="post('/api/news/theme?theme=CORPORATIVO')">Evento</button>
                <button onclick="post('/api/news/theme?theme=URGENTE')">Urgente</button>
                <button onclick="post('/api/news/theme?theme=ENTREVISTA')">Entrevista</button>
              </div>
            </div>

            <div class="card">
              <div class="row"><strong style="font-size:13px">ZÓCALO PRINCIPAL</strong><button id="ltBtn" onclick="toggleLt()">AL AIRE</button></div>
              <input id="headlineIn" maxlength="160" placeholder="Titular principal"/>
              <input id="subIn" maxlength="220" placeholder="Subtítulo / Bajada"/>
              <button class="yellow" style="width:100%;margin-top:8px" onclick="sendHeadline()">ENVIAR AL AIRE</button>
              <div id="queueBox"></div>
            </div>

            <div class="card">
              <div class="row"><strong style="font-size:13px">ORADOR / INVITADO</strong><button id="spBtn" onclick="toggleSp()">OCULTO</button></div>
              <input id="spNameIn" maxlength="80" placeholder="Nombre y apellido"/>
              <input id="spRoleIn" maxlength="100" placeholder="Cargo / Rol"/>
              <button class="blue" style="width:100%;margin-top:8px" onclick="sendSpeaker()">MOSTRAR ORADOR</button>
            </div>

            <div class="card">
              <div class="row"><strong style="font-size:13px">MARQUESINA / TICKER</strong><button id="tkBtn" onclick="toggleTk()">VISIBLE</button></div>
              <textarea id="tkIn" rows="2" maxlength="500" placeholder="Textos separados por •"></textarea>
              <button class="blue" style="width:100%;margin-top:8px" onclick="sendTicker()">ACTUALIZAR TICKER</button>
            </div>
          </div>

          <script>
            let code = '', lastNews = null, draftsReady = false;
            function connect() { code = document.getElementById('codeInput').value.trim(); refresh(true); }
            async function post(url) {
              const sep = url.includes('?') ? '&' : '?';
              await fetch(url + sep + 'code=' + encodeURIComponent(code));
              refresh(false);
            }
            function sendHeadline() {
              const h = document.getElementById('headlineIn').value;
              const s = document.getElementById('subIn').value;
              post('/api/news/update?showLowerThird=true&headline=' + encodeURIComponent(h) + '&subheadline=' + encodeURIComponent(s));
            }
            function useQueue(h, s) {
              document.getElementById('headlineIn').value = h;
              document.getElementById('subIn').value = s;
              post('/api/news/update?showLowerThird=true&headline=' + encodeURIComponent(h) + '&subheadline=' + encodeURIComponent(s));
            }
            function sendSpeaker() {
              const n = document.getElementById('spNameIn').value;
              const r = document.getElementById('spRoleIn').value;
              post('/api/news/update?showSpeakerCard=true&speakerName=' + encodeURIComponent(n) + '&speakerRole=' + encodeURIComponent(r));
            }
            function sendTicker() {
              const t = document.getElementById('tkIn').value;
              post('/api/news/update?showTicker=true&tickerText=' + encodeURIComponent(t));
            }
            function toggleBreaking() { if (lastNews) post('/api/news/update?breakingActive=' + (!lastNews.breakingActive)); }
            function toggleLt() { if (lastNews) post('/api/news/update?showLowerThird=' + (!lastNews.showLowerThird)); }
            function toggleSp() { if (lastNews) post('/api/news/update?showSpeakerCard=' + (!lastNews.showSpeakerCard)); }
            function toggleTk() { if (lastNews) post('/api/news/update?showTicker=' + (!lastNews.showTicker)); }
            async function refresh(first) {
              const r = await fetch('/api/state?code=' + encodeURIComponent(code));
              if (!r.ok) { if (first) document.getElementById('err').textContent = 'Código incorrecto'; return; }
              const s = await r.json();
              document.getElementById('auth').style.display = 'none';
              if (s.mode === 'news') {
                lastNews = s;
                document.getElementById('sportsPanel').style.display = 'none';
                document.getElementById('newsPanel').style.display = 'block';
                document.getElementById('micBtn').textContent = s.micMuted ? 'MIC OFF' : 'MIC ON';
                document.getElementById('micBtn').className = s.micMuted ? 'red' : 'green';
                document.getElementById('brkBtn').textContent = s.breakingActive ? 'QUITAR URGENTE' : 'ÚLTIMO MOMENTO';
                document.getElementById('brkBtn').className = s.breakingActive ? 'yellow' : 'red';
                document.getElementById('ltBtn').textContent = s.showLowerThird ? 'AL AIRE' : 'OCULTO';
                document.getElementById('spBtn').textContent = s.showSpeakerCard ? 'AL AIRE' : 'OCULTO';
                document.getElementById('tkBtn').textContent = s.showTicker ? 'VISIBLE' : 'OCULTO';
                if (!draftsReady) {
                  document.getElementById('headlineIn').value = s.headline;
                  document.getElementById('subIn').value = s.subheadline;
                  document.getElementById('spNameIn').value = s.speakerName;
                  document.getElementById('spRoleIn').value = s.speakerRole;
                  document.getElementById('tkIn').value = s.tickerText;
                  draftsReady = true;
                }
                const qbox = document.getElementById('queueBox');
                qbox.innerHTML = '';
                (s.headlines || []).forEach(item => {
                  const div = document.createElement('div');
                  div.className = 'hitem';
                  const info = document.createElement('div');
                  info.style.flex = '1';
                  info.textContent = item.title;
                  const b = document.createElement('button');
                  b.className = 'yellow';
                  b.style.flex = '0 0 auto';
                  b.style.padding = '6px 10px';
                  b.textContent = 'Al aire';
                  b.onclick = () => useQueue(item.title, item.subtitle || '');
                  div.appendChild(info);
                  div.appendChild(b);
                  qbox.appendChild(div);
                });
              } else {
                document.getElementById('newsPanel').style.display = 'none';
                document.getElementById('sportsPanel').style.display = 'block';
                document.getElementById('sport').textContent = s.sport;
                document.getElementById('period').textContent = s.periodLabel;
                document.getElementById('timer').textContent = s.timerText;
                document.getElementById('hName').textContent = s.homeName;
                document.getElementById('aName').textContent = s.awayName;
                document.getElementById('hScore').textContent = s.homeDisplay;
                document.getElementById('aScore').textContent = s.awayDisplay;
              }
            }
            setInterval(() => { if (code) refresh(false); }, 1500);
          </script>
        </body>
        </html>
    """.trimIndent()

    companion object {
        @Suppress("DEPRECATION")
        fun getLocalIpAddress(context: Context): String {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val ip = wm?.connectionInfo?.ipAddress ?: return "192.168.1.x"
            if (ip == 0) return "192.168.1.x"
            return "%d.%d.%d.%d".format(ip and 0xff, ip shr 8 and 0xff, ip shr 16 and 0xff, ip shr 24 and 0xff)
        }
    }
}

@Serializable
internal data class RemoteSnapshot(
    val mode: String = "sports",
    val sport: String,
    val homeName: String,
    val awayName: String,
    val homeDisplay: String,
    val awayDisplay: String,
    val periodLabel: String,
    val timerText: String,
    val timerRunning: Boolean,
    val activePauseId: Int?,
    val micMuted: Boolean = false
)

@Serializable
internal data class RemoteHeadlineItem(
    val id: String,
    val title: String,
    val subtitle: String
)

@Serializable
internal data class RemoteNewsSnapshot(
    val mode: String = "news",
    val theme: String,
    val headline: String,
    val subheadline: String,
    val showLowerThird: Boolean,
    val speakerName: String,
    val speakerRole: String,
    val showSpeakerCard: Boolean,
    val tickerText: String,
    val showTicker: Boolean,
    val breakingActive: Boolean,
    val activePauseId: Int?,
    val micMuted: Boolean,
    val headlines: List<RemoteHeadlineItem>
)
