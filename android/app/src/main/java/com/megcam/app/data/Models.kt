package com.megcam.app.data

import kotlinx.serialization.Serializable

@Serializable
enum class SportType(
    val displayName: String,
    val periodLabel: String,
    val maxPeriods: Int,
    val defaultDurationSeconds: Int,
    val isCountDown: Boolean,
    val usesSets: Boolean = false
) {
    FUTBOL("Fútbol", "Tiempo", 2, 2700, false),
    FUTSAL("Futsal", "Tiempo", 2, 1200, true),
    BASQUET("Básquet", "Cuarto", 4, 600, true),
    VOLEY("Vóley", "Set", 5, 0, false, true),
    VOLEY_PLAYA("Vóley playa", "Set", 3, 0, false, true),
    HANDBALL("Handball", "Tiempo", 2, 1800, false),
    TENIS("Tenis", "Set", 5, 0, false, true),
    PADEL("Pádel", "Set", 3, 0, false, true),
    HOCKEY("Hockey", "Cuarto", 4, 900, true),
    RUGBY("Rugby", "Tiempo", 2, 2400, false),
    BEISBOL("Béisbol", "Inning", 9, 0, false),
    SOFTBOL("Softbol", "Inning", 7, 0, false),
    BADMINTON("Bádminton", "Set", 3, 0, false, true),
    SQUASH("Squash", "Set", 5, 0, false, true),
    BILLAR("Billar", "Frame", 9, 0, false, true),
    FUTBOL_AMERICANO("Fútbol americano", "Cuarto", 4, 900, true),
    CURLING("Curling", "End", 8, 0, false),
    CRICKET("Cricket", "Inning", 2, 0, false)
}

@Serializable
enum class ScoreboardStyle(val displayName: String) {
    TV_AUTO("TV por deporte"),
    CLASICO("Clásico superior"),
    MINIMAL("Compacto lateral"),
    TRANSMISION("Franja inferior"),
    ESTADIO("Alto contraste")
}

@Serializable
enum class StreamDestination(val displayName: String, val defaultRtmpUrl: String) {
    YOUTUBE("YouTube", "rtmp://a.rtmp.youtube.com/live2"),
    FACEBOOK("Facebook", "rtmps://live-api-s.facebook.com:443/rtmp/"),
    TWITCH("Twitch", "rtmp://live.twitch.tv/app/"),
    RTMP_PROPIO("RTMP propio", ""),
    SOLO_GRABAR("Solo grabar", "")
}

@Serializable
data class TeamConfig(
    val name: String = "Local",
    val shortName: String = "LOC",
    val colorHex: String = "#58A6D8",
    val crestUri: String? = null
)

@Serializable
data class PauseScreenConfig(
    val id: Int,
    val title: String,
    val subtitle: String,
    val imageUri: String? = null,
    val isVideo: Boolean = false,
    val isAdBreak: Boolean = true
)

@Serializable
data class MatchConfig(
    val sport: SportType = SportType.FUTBOL,
    val home: TeamConfig = TeamConfig(name = "Local", shortName = "LOC", colorHex = "#58A6D8"),
    val away: TeamConfig = TeamConfig(name = "Visitante", shortName = "VIS", colorHex = "#DB3D36"),
    val scoreboardStyle: ScoreboardStyle = ScoreboardStyle.TV_AUTO,
    val destination: StreamDestination = StreamDestination.SOLO_GRABAR,
    val recordWhileStreaming: Boolean = false,
    val highlightSeconds: Int = 10,
    val muteMicOnAdBreak: Boolean = true,
    val rtmpUrl: String = "",
    val sponsorUris: List<String> = emptyList(),
    val pauseScreens: List<PauseScreenConfig> = listOf(
        PauseScreenConfig(1, "TANDA PUBLICITARIA", "Volvemos en instantes", isAdBreak = true),
        PauseScreenConfig(2, "ENTRETIEMPO", "Pausa del partido", isAdBreak = true),
        PauseScreenConfig(3, "INICIO PRÓXIMO", "Preparando la transmisión", isAdBreak = false),
        PauseScreenConfig(4, "FINAL DEL PARTIDO", "Gracias por acompañarnos", isAdBreak = false)
    ),
    val bannerTextEnabled: Boolean = false,
    val bannerText: String = "",
    val prefer1080p: Boolean = true,
    val videoQualityBitrateKbps: Int = 8500,
    val videoFps: Int = 30
)

@Serializable
data class ScoreState(
    val homeScore: Int = 0,
    val awayScore: Int = 0,
    val homeSets: Int = 0,
    val awaySets: Int = 0,
    val homeGames: Int = 0,
    val awayGames: Int = 0,
    val homeFouls: Int = 0,
    val awayFouls: Int = 0,
    val homeWickets: Int = 0,
    val awayWickets: Int = 0,
    val period: Int = 1,
    val addedTimeMinutes: Int = 0,
    val shotClockSeconds: Int = 24,
    val isTopInning: Boolean = true,
    val timerSeconds: Int = 0,
    val timerRunning: Boolean = false,
    val activePauseScreenId: Int? = null,
    val tennisHomePoint: Int = 0, // 0=0,1=15,2=30,3=40,4=AD
    val tennisAwayPoint: Int = 0
)

@Serializable
data class RecordedMedia(
    val id: String,
    val title: String,
    val sportName: String,
    val path: String,
    val isHighlight: Boolean,
    val durationMs: Long,
    val sizeBytes: Long,
    val createdAt: Long
)

@Serializable
enum class NewsTheme(
    val displayName: String,
    val primaryHex: String,
    val accentHex: String,
    val badgeLabel: String
) {
    NOTICIERO("Noticiero", "#DB3D36", "#FFD738", "NOTICIAS"),
    CORPORATIVO("Corporativo", "#58A6D8", "#FFD738", "EVENTO"),
    URGENTE("Urgente", "#DB3D36", "#FFFFFF", "URGENTE"),
    ENTREVISTA("Entrevista", "#6AAC6F", "#FFD738", "EN VIVO")
}

@Serializable
data class NewsHeadline(
    val id: String,
    val title: String,
    val subtitle: String = ""
)

@Serializable
data class NewsConfig(
    val theme: NewsTheme = NewsTheme.NOTICIERO,
    val destination: StreamDestination = StreamDestination.SOLO_GRABAR,
    val rtmpUrl: String = "",
    val recordWhileStreaming: Boolean = false,
    val muteMicOnAdBreak: Boolean = true,
    val channelName: String = "MEG NOTICIAS",
    val locationTag: String = "BUENOS AIRES",
    val channelLogoUri: String? = null,
    val sponsorUris: List<String> = emptyList(),
    val headlines: List<NewsHeadline> = listOf(
        NewsHeadline("h1", "COBERTURA ESPECIAL EN VIVO", "Seguimos minuto a minuto las últimas novedades"),
        NewsHeadline("h2", "CONFERENCIA DE PRENSA", "Transmisión oficial desde el salón principal")
    ),
    val pauseScreens: List<PauseScreenConfig> = listOf(
        PauseScreenConfig(1, "TANDA PUBLICITARIA", "Volvemos en instantes", isAdBreak = true),
        PauseScreenConfig(2, "PAUSA", "En breve retomamos la transmisión", isAdBreak = true),
        PauseScreenConfig(3, "INICIO PRÓXIMO", "Preparando el evento en vivo", isAdBreak = false),
        PauseScreenConfig(4, "FINAL DEL EVENTO", "Gracias por acompañarnos", isAdBreak = false)
    )
)

@Serializable
data class NewsLiveState(
    val headline: String = "COBERTURA ESPECIAL EN VIVO",
    val subheadline: String = "Seguimos minuto a minuto las últimas novedades",
    val showLowerThird: Boolean = true,
    val speakerName: String = "",
    val speakerRole: String = "",
    val showSpeakerCard: Boolean = false,
    val tickerText: String = "BIENVENIDOS A LA TRANSMISIÓN EN VIVO  •  SEGUÍ TODAS LAS NOVEDADES MINUTO A MINUTO  •  ",
    val showTicker: Boolean = true,
    val breakingActive: Boolean = false,
    val activePauseScreenId: Int? = null
)

@Serializable
enum class CleanFeedTab(val displayName: String) {
    SRT("SRT (vMix)"),
    VMIX_CALL("vMix Call"),
    ZOOM("Zoom")
}

@Serializable
data class CleanFeedConfig(
    val activeTab: CleanFeedTab = CleanFeedTab.SRT,
    val srtHost: String = "",
    val srtPort: Int = 7000,
    val srtStreamId: String = "",
    val srtLatencyMs: Int = 500,
    val bitrateKbps: Int = 8500,
    val fps: Int = 30,
    val prefer1080p: Boolean = true,
    val vmixCallInput: String = "",
    val zoomInput: String = "",
    val recordWhileStreaming: Boolean = false
)
