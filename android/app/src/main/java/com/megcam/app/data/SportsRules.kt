package com.megcam.app.data

data class ScoreActionButton(
    val label: String,
    val delta: Int,
    val isWicket: Boolean = false,
    val isFoul: Boolean = false
)

object SportsRules {
    fun actionButtonsFor(sport: SportType): List<ScoreActionButton> = when (sport) {
        SportType.BASQUET -> listOf(
            ScoreActionButton("+1", 1),
            ScoreActionButton("+2", 2),
            ScoreActionButton("+3", 3),
            ScoreActionButton("-1", -1)
        )
        SportType.RUGBY -> listOf(
            ScoreActionButton("Try +5", 5),
            ScoreActionButton("Conv +2", 2),
            ScoreActionButton("Pen/Drop +3", 3),
            ScoreActionButton("-1", -1)
        )
        SportType.FUTBOL_AMERICANO -> listOf(
            ScoreActionButton("TD +6", 6),
            ScoreActionButton("FG +3", 3),
            ScoreActionButton("PAT +1", 1),
            ScoreActionButton("2P +2", 2),
            ScoreActionButton("-1", -1)
        )
        SportType.CRICKET -> listOf(
            ScoreActionButton("+1", 1),
            ScoreActionButton("+4", 4),
            ScoreActionButton("+6", 6),
            ScoreActionButton("Wkt", 1, isWicket = true)
        )
        else -> listOf(
            ScoreActionButton("+1", 1),
            ScoreActionButton("-1", -1)
        )
    }

    fun applyScore(sport: SportType, state: ScoreState, isHome: Boolean, delta: Int, isWicket: Boolean = false): ScoreState {
        if (isWicket && sport == SportType.CRICKET) {
            return if (isHome) {
                state.copy(homeWickets = (state.homeWickets + delta).coerceIn(0, 10))
            } else {
                state.copy(awayWickets = (state.awayWickets + delta).coerceIn(0, 10))
            }
        }

        if (sport == SportType.TENIS || sport == SportType.PADEL) {
            return if (delta > 0) addRacketPoint(state, isHome) else removeRacketPoint(state, isHome)
        }

        val nextState = if (isHome) {
            state.copy(homeScore = (state.homeScore + delta).coerceAtLeast(0))
        } else {
            state.copy(awayScore = (state.awayScore + delta).coerceAtLeast(0))
        }

        // Auto-cierre de set para deportes de set al alcanzar puntaje objetivo con ventaja de 2
        if (delta > 0) {
            val target = when (sport) {
                SportType.VOLEY -> if (state.period == 5) 15 else 25
                SportType.VOLEY_PLAYA -> if (state.period == 3) 15 else 21
                SportType.BADMINTON -> 21
                SportType.SQUASH -> 11
                else -> Int.MAX_VALUE
            }
            if (target != Int.MAX_VALUE) {
                val h = nextState.homeScore
                val a = nextState.awayScore
                val maxBadminton = sport == SportType.BADMINTON && (h >= 30 || a >= 30)
                if (maxBadminton || (h >= target && h - a >= 2)) {
                    return nextState.copy(homeSets = nextState.homeSets + 1, homeScore = 0, awayScore = 0, period = nextState.period + 1)
                }
                if (maxBadminton || (a >= target && a - h >= 2)) {
                    return nextState.copy(awaySets = nextState.awaySets + 1, homeScore = 0, awayScore = 0, period = nextState.period + 1)
                }
            }
        }
        return nextState
    }

    private fun addRacketPoint(state: ScoreState, isHome: Boolean): ScoreState {
        var h = state.tennisHomePoint
        var a = state.tennisAwayPoint
        if (isHome) {
            when {
                h == 3 && a < 3 -> return winRacketGame(state, true)
                h == 3 && a == 3 -> h = 4
                h == 3 && a == 4 -> a = 3
                h == 4 -> return winRacketGame(state, true)
                else -> h += 1
            }
        } else {
            when {
                a == 3 && h < 3 -> return winRacketGame(state, false)
                a == 3 && h == 3 -> a = 4
                a == 3 && h == 4 -> h = 3
                a == 4 -> return winRacketGame(state, false)
                else -> a += 1
            }
        }
        return state.copy(tennisHomePoint = h, tennisAwayPoint = a)
    }

    private fun removeRacketPoint(state: ScoreState, isHome: Boolean): ScoreState {
        return if (isHome) state.copy(tennisHomePoint = (state.tennisHomePoint - 1).coerceAtLeast(0))
        else state.copy(tennisAwayPoint = (state.tennisAwayPoint - 1).coerceAtLeast(0))
    }

    private fun winRacketGame(state: ScoreState, isHome: Boolean): ScoreState {
        val hg = state.homeGames + if (isHome) 1 else 0
        val ag = state.awayGames + if (isHome) 0 else 1
        val base = state.copy(homeGames = hg, awayGames = ag, tennisHomePoint = 0, tennisAwayPoint = 0)
        return when {
            hg >= 6 && hg - ag >= 2 -> base.copy(homeSets = state.homeSets + 1, homeGames = 0, awayGames = 0, period = state.period + 1)
            ag >= 6 && ag - hg >= 2 -> base.copy(awaySets = state.awaySets + 1, homeGames = 0, awayGames = 0, period = state.period + 1)
            hg == 7 -> base.copy(homeSets = state.homeSets + 1, homeGames = 0, awayGames = 0, period = state.period + 1)
            ag == 7 -> base.copy(awaySets = state.awaySets + 1, homeGames = 0, awayGames = 0, period = state.period + 1)
            else -> base
        }
    }

    fun formatRacketPoint(p: Int): String = when (p) {
        0 -> "0"
        1 -> "15"
        2 -> "30"
        3 -> "40"
        else -> "AD"
    }

    fun formatScore(sport: SportType, state: ScoreState, isHome: Boolean): String = when (sport) {
        SportType.TENIS, SportType.PADEL ->
            formatRacketPoint(if (isHome) state.tennisHomePoint else state.tennisAwayPoint)
        SportType.CRICKET ->
            if (isHome) "${state.homeScore}/${state.homeWickets}" else "${state.awayScore}/${state.awayWickets}"
        else ->
            (if (isHome) state.homeScore else state.awayScore).toString()
    }

    fun formatPeriod(sport: SportType, state: ScoreState): String = when (sport) {
        SportType.BEISBOL, SportType.SOFTBOL ->
            "${if (state.isTopInning) "▲" else "▼"} ${sport.periodLabel} ${state.period}"
        else ->
            "${sport.periodLabel} ${state.period}"
    }

    fun formatTimer(totalSeconds: Int): String {
        val safe = totalSeconds.coerceAtLeast(0)
        val m = safe / 60
        val s = safe % 60
        return "%02d:%02d".format(m, s)
    }
}
