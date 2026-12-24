package com.kodraliu.localrock.ui.vacuum

import com.kodraliu.localrock.shared.vacuum.ZoneSuggestion
import com.kodraliu.localrock.shared.vacuum.map.roundNoGo
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ZoneSuggestionTextTest {

    // 2026-03-05T23:30:00Z
    private val since = 1_772_753_400L

    @Test
    fun says_what_was_found_where_and_since_when() {
        val text = suggestionText(ZoneSuggestion.Add(roundNoGo(20_000, 20_000, 630), since, cleans = 4), "Study", TimeZone.UTC)
        assertEquals("Round object in Study", text.title)
        assertTrue("1.3 m wide" in text.detail && "since Mar 5" in text.detail && "in 4 cleans" in text.detail, text.detail)
        assertEquals("Add zone" to "Skip", text.accept to text.skip)
    }

    @Test
    fun the_day_is_the_one_on_the_users_clock_and_an_unknown_room_is_left_out() {
        val text = suggestionText(ZoneSuggestion.Remove(roundNoGo(20_000, 20_000, 630), since), null, TimeZone.of("UTC+2"))
        assertEquals("Round zone looks empty", text.title)
        assertTrue("since Mar 6" in text.detail, text.detail)
        assertEquals("Remove zone" to "Keep", text.accept to text.skip)
    }

    @Test
    fun with_nothing_to_suggest_it_says_whether_more_cleans_would_help() {
        assertTrue("at least 3 cleans" in noSuggestionText(2) && "has 2" in noSuggestionText(2))
        assertEquals("Nothing new to suggest from the last 3 cleans of this map.", noSuggestionText(3))
    }
}
