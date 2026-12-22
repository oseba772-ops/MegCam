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
    val recordWhileStreaming: Boolean = true,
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
    val bannerText: String = ""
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
