package com.kodraliu.localrock.shared.vacuum

import com.kodraliu.localrock.shared.vacuum.map.MapFormat
import com.kodraliu.localrock.shared.vacuum.map.MapObstacle
import com.kodraliu.localrock.shared.vacuum.map.MapZone
import com.kodraliu.localrock.shared.vacuum.map.ParsedMap
import com.kodraliu.localrock.shared.vacuum.map.ParsedMapPoint
import com.kodraliu.localrock.shared.vacuum.map.ZoneKind
import com.kodraliu.localrock.shared.vacuum.map.centerXmm
import com.kodraliu.localrock.shared.vacuum.map.centerYmm
import com.kodraliu.localrock.shared.vacuum.map.radiusMm
import com.kodraliu.localrock.shared.vacuum.map.roundNoGo
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ZoneSuggestionsTest {

    // A made-up home of 8 x 8 m with its corner at (10000, 10000). The object stands at (14000, 15000).
    private val cx = 14_000
    private val cy = 15_000
    private val day = 86_400L

    private fun at(degrees: Int, distance: Int, x: Int = cx, y: Int = cy): Pair<Int, Int> =
        (x + distance * cos(degrees * PI / 180)).toInt() to (y + distance * sin(degrees * PI / 180)).toInt()

    private val farRoute = List(400) { 11_000 + it * 10 to 11_000 }
    private val routeThroughObject = List(400) { 12_000 + it * 10 to cy }

    private fun clean(
        dayNo: Int,
        contacts: List<Pair<Int, Int>> = emptyList(),
        route: List<Pair<Int, Int>> = farRoute,
        ignored: Boolean = false,
        /** Cells across of what the lidar draws in the middle of the object. */
        post: Int = 0,
        unmapped: Boolean = false,
    ): PastClean {
        val grid = ByteArray(160 * 160) { if (unmapped) 0 else 128.toByte() }
        for (r in 0 until post) for (c in 0 until post) grid[(100 + r) * 160 + 80 + c] = 127
        val map = ParsedMap(
            width = 160, height = 160, grid = grid, rooms = emptyList(), resolution = 0.05f,
            pixelOffsetLeft = 200, pixelOffsetTop = 200, format = MapFormat.LEGACY,
            pathMm = route.map { (x, y) -> ParsedMapPoint(x, y) },
            obstacles = contacts.map { (x, y) -> MapObstacle(x, y, 18, null, null, ignored) },
        )
        return PastClean(dayNo * day, map)
    }

    /** Three cleans, each meeting the front of a 1.2 m wide object in a few places. */
    private val threeCleans = listOf(
        clean(1, listOf(at(190, 610), at(250, 590), at(300, 605))),
        clean(2, listOf(at(205, 600), at(330, 595))),
        clean(3, listOf(at(230, 615), at(275, 585), at(350, 600))),
    )

    private fun suggest(cleans: List<PastClean>, zones: List<MapZone> = emptyList(), dock: ParsedMapPoint? = null) =
        suggestZones(cleans, zones, dock)

    @Test
    fun an_object_met_in_three_cleans_gets_a_zone_that_fits_it() {
        val found = assertIs<ZoneSuggestion.Add>(suggest(threeCleans.shuffled(kotlin.random.Random(2))).single())
        assertEquals(ZoneKind.NO_GO_ROUND, found.zone.kind)
        assertTrue(abs(found.zone.centerXmm - cx) <= 25 && abs(found.zone.centerYmm - cy) <= 25, "${found.zone}")
        assertTrue(found.zone.radiusMm in 610..660, "radius ${found.zone.radiusMm}")
        assertEquals(1 * day, found.sinceEpoch)
        assertEquals(3, found.cleans)
    }

    @Test
    fun two_cleans_are_not_enough() {
        val two = listOf(threeCleans[0], clean(2, threeCleans[1].contacts() + threeCleans[2].contacts()))
        assertEquals(emptyList(), suggest(two))
    }

    @Test
    fun something_else_beside_the_object_does_not_hide_it() {
        val chair = clean(4, listOf(at(260, 1_000)))
        assertIs<ZoneSuggestion.Add>(suggest(threeCleans + chair).single())
    }

    @Test
    fun an_object_the_robot_has_since_driven_across_is_gone() {
        assertEquals(emptyList(), suggest(threeCleans + clean(4, route = routeThroughObject)))
    }

    @Test
    fun only_cleans_since_the_spot_was_last_free_count() {
        val free = clean(4, route = routeThroughObject)
        val back = threeCleans.mapIndexed { i, c -> clean(5 + i, c.contacts()) }
        assertEquals(emptyList(), suggest(threeCleans + free + back.take(2)))
        val found = assertIs<ZoneSuggestion.Add>(suggest(threeCleans + free + back).single())
        assertEquals(5 * day, found.sinceEpoch)
        assertEquals(3, found.cleans)
    }

    @Test
    fun things_that_are_not_a_round_object_are_left_alone() {
        val wallEdge = List(4) { n -> clean(n, List(3) { 12_000 + 300 * it + 40 * n to 13_000 + (it * 7) % 20 }) }
        assertEquals(emptyList(), suggest(wallEdge), "a straight edge")
        val chairLeg = List(5) { n -> clean(n, listOf(at(n * 70, 40), at(n * 50 + 20, 45))) }
        assertEquals(emptyList(), suggest(chairLeg), "one small spot")
        val clutter = List(4) { n -> clean(n, listOf(at(n * 80, 200 + 180 * n), at(n * 100 + 40, 150 + 210 * (n % 3)))) }
        assertEquals(emptyList(), suggest(clutter), "scattered things")
        val told = threeCleans.mapIndexed { i, c -> clean(i, c.contacts(), ignored = true) }
        assertEquals(emptyList(), suggest(told), "obstacles the user told the robot to ignore")
    }

    @Test
    fun a_spot_that_already_has_a_zone_or_holds_the_dock_gets_none() {
        val box = MapZone.rect(cx - 700, cy - 700, cx + 700, cy + 700, ZoneKind.NO_GO)
        assertEquals(emptyList(), suggest(threeCleans, zones = listOf(box)))
        assertEquals(emptyList(), suggest(threeCleans, zones = listOf(roundNoGo(cx, cy, 630))))
        assertEquals(emptyList(), suggest(threeCleans, dock = ParsedMapPoint(cx, cy - 800)))
        // Carpet under the object does not keep the robot away from it.
        assertEquals(1, suggest(threeCleans, zones = listOf(box.copy(kind = ZoneKind.CARPET))).size)
    }

    private val zone = roundNoGo(cx, cy, 700)

    @Test
    fun a_round_zone_is_offered_for_removal_once_two_cleans_see_nothing_in_it() {
        val standing = List(3) { clean(it, post = 5) }
        assertEquals(emptyList(), suggest(standing, listOf(zone)))
        assertEquals(emptyList(), suggest(standing + clean(3), listOf(zone)))
        val gone = suggest(standing + clean(3) + clean(4), listOf(zone)).single()
        assertEquals(ZoneSuggestion.Remove(zone, 3 * day), gone)
    }

    @Test
    fun a_zone_is_kept_when_the_robot_cannot_tell() {
        assertEquals(emptyList(), suggest(List(6) { clean(it) }, listOf(zone)), "never saw anything stand there")
        val standing = List(3) { clean(it, post = 5) }
        assertEquals(emptyList(), suggest(standing + List(3) { clean(3 + it, unmapped = true) }, listOf(zone)), "no view of it")
        assertEquals(emptyList(), suggest(standing + List(3) { clean(3 + it, route = farRoute.take(5)) }, listOf(zone)), "aborted runs")
        val box = MapZone.rect(cx - 700, cy - 700, cx + 700, cy + 700, ZoneKind.NO_GO)
        assertEquals(emptyList(), suggest(standing + clean(3) + clean(4), listOf(box)), "a zone drawn by hand")
    }

    private fun PastClean.contacts() = map.obstacles.map { it.x to it.y }
}
