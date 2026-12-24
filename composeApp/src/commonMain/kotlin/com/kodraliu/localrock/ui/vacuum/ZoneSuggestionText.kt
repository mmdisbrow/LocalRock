package com.kodraliu.localrock.ui.vacuum

import com.kodraliu.localrock.shared.vacuum.MIN_CLEANS
import com.kodraliu.localrock.shared.vacuum.ZoneSuggestion
import com.kodraliu.localrock.shared.vacuum.map.radiusMm
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.math.roundToInt

internal data class SuggestionText(val title: String, val detail: String, val accept: String, val skip: String)

/** What the editor says about [suggestion], which lies in [room] or in none the map knows. */
internal fun suggestionText(suggestion: ZoneSuggestion, room: String?, zone: TimeZone = TimeZone.currentSystemDefault()): SuggestionText {
    val date = Instant.fromEpochSeconds(suggestion.sinceEpoch).toLocalDateTime(zone)
    val since = "${MONTHS[date.monthNumber - 1]} ${date.dayOfMonth}"
    val place = room?.let { " in $it" }.orEmpty()
    return when (suggestion) {
        is ZoneSuggestion.Add -> {
            val decimetres = (suggestion.zone.radiusMm * 2 / 100f).roundToInt()
            SuggestionText(
                title = "Round object$place",
                detail = "Something about ${decimetres / 10}.${decimetres % 10} m wide has been here since $since. The robot " +
                    "ran into it or steered around it in ${suggestion.cleans} cleans. A round no-go zone keeps the robot clear of it.",
                accept = "Add zone",
                skip = "Skip",
            )
        }
        is ZoneSuggestion.Remove -> SuggestionText(
            title = "Round zone$place looks empty",
            detail = "The robot has seen nothing inside this no-go zone since $since. Remove it to have the floor cleaned again.",
            accept = "Remove zone",
            skip = "Keep",
        )
    }
}

internal fun noSuggestionText(cleans: Int): String =
    if (cleans < MIN_CLEANS) "It takes at least $MIN_CLEANS cleans of this map to find an object that stays in place. The robot has $cleans."
    else "Nothing new to suggest from the last $cleans cleans of this map."
