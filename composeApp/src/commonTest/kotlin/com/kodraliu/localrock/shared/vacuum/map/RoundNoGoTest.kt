package com.kodraliu.localrock.shared.vacuum.map

import com.kodraliu.localrock.shared.vacuum.MAX_RESTRICTION_VERTICES
import com.kodraliu.localrock.shared.vacuum.saveMapData
import kotlinx.serialization.json.jsonArray
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RoundNoGoTest {

    private val round = roundNoGo(20_000, 18_000, 700)
    private val box = MapZone.rect(10_000, 10_000, 11_000, 12_000, ZoneKind.NO_GO)

    private fun covered(zones: List<MapZone>, distance: Double, degrees: Int): Boolean {
        val a = degrees * PI / 180
        return zones.any { it.covers((20_000 + distance * cos(a)).toInt(), (18_000 + distance * sin(a)).toInt()) }
    }

    @Test
    fun the_robot_is_kept_out_of_the_whole_circle_and_little_more() {
        val stored = listOf(round).noGoForRobot()
        for (degrees in 0 until 360 step 3) {
            for (distance in listOf(0.0, 350.0, 690.0)) assertTrue(covered(stored, distance, degrees), "$distance mm at $degrees")
            assertFalse(covered(stored, 765.0, degrees), "765 mm at $degrees")
        }
    }

    @Test
    fun the_outline_drawn_is_what_the_robot_keeps_clear_of() {
        val stored = listOf(round).noGoForRobot()
        val corners = round.outlineMm()
        assertEquals(8, corners.size)
        assertEquals(corners.toSet(), stored.flatMap { it.outlineMm() }.toSet())
    }

    @Test
    fun it_is_sent_as_four_plain_no_go_zones() {
        val sent = saveMapData(listOf(round).noGoForRobot(), emptyList(), mapIndex = 1)
        assertEquals("[0,19300,18290,20700,18290,20700,17710,19300,17710]", sent.first().toString())
        assertEquals(4, sent.count { it.jsonArray.first().toString() == "0" })
        // Four fit in the robot's 68 points, a fifth does not.
        assertTrue(List(4) { round }.noGoForRobot().size * 4 <= MAX_RESTRICTION_VERTICES)
        assertTrue(List(5) { round }.noGoForRobot().size * 4 > MAX_RESTRICTION_VERTICES)
    }

    @Test
    fun a_round_zone_read_back_is_one_zone_again_whatever_else_is_stored() {
        val other = roundNoGo(24_005, 18_333, 455)
        val stored = (listOf(round, other).noGoForRobot() + box).shuffled(kotlin.random.Random(4))
        val shown = groupRoundNoGo(stored)
        assertEquals(setOf(round, other, box), shown.toSet())
        assertEquals(3, shown.size)
        // Saving what was read sends the same corners, so an untouched zone never creeps.
        assertEquals(stored.toSet(), shown.noGoForRobot().toSet())
    }

    @Test
    fun a_set_the_robot_stored_a_few_millimetres_off_is_still_round() {
        val stored = listOf(round).noGoForRobot().map { it.copy(x1 = it.x1 + 4, y2 = it.y2 - 4) }
        assertEquals(ZoneKind.NO_GO_ROUND, groupRoundNoGo(stored).single().kind)
    }

    @Test
    fun zones_that_only_look_alike_stay_as_they_are() {
        val three = listOf(round).noGoForRobot().drop(1)
        assertEquals(three, groupRoundNoGo(three))
        val moved = listOf(round).noGoForRobot().mapIndexed { i, z -> if (i == 2) z.copy(x0 = z.x0 + 60) else z }
        assertEquals(moved, groupRoundNoGo(moved))
        assertEquals(listOf(box, box), groupRoundNoGo(listOf(box, box)))
    }
}
