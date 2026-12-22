package com.megcam.app.remote

import android.content.Context
import android.net.wifi.WifiManager
import com.megcam.app.data.MatchConfig
import com.megcam.app.data.ScoreState
import com.megcam.app.data.SportsRules
import fi.iki.elonen.NanoHTTPD
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.SecureRandom
import kotlin.math.abs

class RemoteScoreboardServer(
    private val port: Int = 8080,
    private val getConfig: () -> MatchConfig,
    private val getState: () -> ScoreState,
    private val onScoreAction: (team: String, delta: Int, isWicket: Boolean) -> Unit,
    private val onPeriodAction: (delta: Int) -> Unit,
    private val onTimerToggle: () -> Unit,
    private val onTimerReset: () -> Unit,
    private val onPauseSelect: (pauseId: Int?) -> Unit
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
                val payload = json.encodeToString(
                    RemoteSnapshot(
                        sport = getConfig().sport.displayName,
                        homeName = getConfig().home.name,
                        awayName = getConfig().away.name,
                        homeDisplay = SportsRules.formatScore(getConfig().sport, getState(), true),
                        awayDisplay = SportsRules.formatScore(getConfig().sport, getState(), false),
                        periodLabel = SportsRules.formatPeriod(getConfig().sport, getState()),
                        timerText = SportsRules.formatTimer(getState().timerSeconds),
                        timerRunning = getState().timerRunning,
                        activePauseId = getState().activePauseScreenId
                    )
                )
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
                onPauseSelect(if (id != null && id > 0) id else null)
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
            .card{background:#0E1013;border:1px solid #262A32;border-radius:14px;padding:16px;margin-bottom:12px}
            .row{display:flex;gap:8px;align-items:center;justify-content:space-between}
            input{width:100%;padding:12px;border-radius:10px;border:1px solid #262A32;background:#171A1F;color:#fff;font-size:18px;box-sizing:border-box}
            button{background:#171A1F;color:#fff;border:1px solid #262A32;border-radius:10px;padding:14px;font-size:16px;font-weight:700;flex:1}
            button.yellow{background:#FFD738;color:#000;border:none}
            button.blue{background:#58A6D8;color:#000;border:none}
            button.red{background:#DB3D36;color:#fff;border:none}
            .score{font-size:44px;font-weight:800;text-align:center}
            .muted{color:#A0A7B4;font-size:13px}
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
          <div id="panel" style="display:none">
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
                <button onclick="post('/api/pause?id=0')">En vivo</button>
                <button onclick="post('/api/pause?id=1')">Pausa 1</button>
                <button onclick="post('/api/pause?id=2')">Pausa 2</button>
              </div>
            </div>
          </div>
          <script>
            let code = '';
            function connect() {
              code = document.getElementById('codeInput').value.trim();
              refresh(true);
            }
            async function post(url) {
              const sep = url.includes('?') ? '&' : '?';
              await fetch(url + sep + 'code=' + encodeURIComponent(code));
              refresh(false);
            }
            async function refresh(first) {
              const r = await fetch('/api/state?code=' + encodeURIComponent(code));
              if (!r.ok) {
                if (first) document.getElementById('err').textContent = 'Código incorrecto';
                return;
              }
              const s = await r.json();
              document.getElementById('auth').style.display = 'none';
              document.getElementById('panel').style.display = 'block';
              document.getElementById('sport').textContent = s.sport;
              document.getElementById('period').textContent = s.periodLabel;
              document.getElementById('timer').textContent = s.timerText;
              document.getElementById('hName').textContent = s.homeName;
              document.getElementById('aName').textContent = s.awayName;
              document.getElementById('hScore').textContent = s.homeDisplay;
              document.getElementById('aScore').textContent = s.awayDisplay;
            }
            setInterval(() => { if (code) refresh(false); }, 1000);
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

@kotlinx.serialization.Serializable
internal data class RemoteSnapshot(
    val sport: String,
    val homeName: String,
    val awayName: String,
    val homeDisplay: String,
    val awayDisplay: String,
    val periodLabel: String,
    val timerText: String,
    val timerRunning: Boolean,
    val activePauseId: Int?
)
