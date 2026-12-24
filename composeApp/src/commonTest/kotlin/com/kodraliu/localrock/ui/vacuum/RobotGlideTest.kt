package com.kodraliu.localrock.ui.vacuum

import com.kodraliu.localrock.shared.vacuum.map.ParsedMap
import com.kodraliu.localrock.shared.vacuum.map.ParsedMapPoint
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RobotGlideTest {
    private fun p(x: Int, y: Int, angle: Int = 0) = ParsedMapPoint(x, y, angle)

    private fun map(route: List<ParsedMapPoint>, robot: ParsedMapPoint? = route.lastOrNull()) =
        ParsedMap(width = 1, height = 1, grid = ByteArray(1), rooms = emptyList(), resolution = 1f, robotMm = robot, pathMm = route)

    private fun glide(old: ParsedMap, new: ParsedMap, shown: ShownRobot? = old.robotAtRest()) =
        RobotGlide.orNull(old.pathMm, shown, new)

    @Test
    fun followsTheRouteAroundACorner() {
        val old = map(listOf(p(0, 0), p(100, 0)))
        val way = assertNotNull(glide(old, map(old.pathMm + listOf(p(300, 0), p(300, 200)))))

        assertEquals(p(100, 0), way.at(0f).at)
        assertEquals(p(200, 0), way.at(0.25f).at)
        assertEquals(p(300, 0), way.at(0.5f).at)
        assertEquals(p(300, 100), way.at(0.75f).at)
        assertEquals(ShownRobot(p(300, 200), along = 3f), way.at(1f))
    }

    @Test
    fun standsStillWhereTheRobotDid() {
        val old = map(listOf(p(0, 0), p(100, 0)))
        val way = assertNotNull(glide(old, map(old.pathMm + listOf(p(100, 0), p(100, 0), p(200, 0), p(300, 0)))))

        assertEquals(p(100, 0), way.at(0.25f).at)
        assertEquals(p(100, 0), way.at(0.5f).at)
        assertEquals(p(200, 0), way.at(0.75f).at)
    }

    @Test
    fun aMapArrivingMidwayCarriesOnWithoutAJump() {
        val first = map(listOf(p(0, 0)))
        val second = map(first.pathMm + listOf(p(100, 0), p(200, 0)))
        val third = map(second.pathMm + listOf(p(200, 100), p(200, 200)))
        val midway = assertNotNull(glide(first, second)).at(0.75f)
        val way = assertNotNull(glide(second, third, shown = midway))

        assertEquals(p(150, 0), midway.at)
        assertEquals(midway, way.at(0f))
        val steps = (0..100).map { way.at(it / 100f).at }.zipWithNext { a, b -> hypot((b.x - a.x).toFloat(), (b.y - a.y).toFloat()) }
        assertTrue(steps.all { it in 1f..4f }, "even steps, got $steps")
    }

    @Test
    fun turnsTheShortWay() {
        val route = listOf(p(0, 0))
        val old = map(route, robot = p(0, 0, angle = 170))
        val way = assertNotNull(glide(old, map(route, robot = p(0, 0, angle = -170))))

        assertEquals(180, way.at(0.5f).at.angle)
        assertEquals(-170, way.at(1f).at.angle)
    }

    @Test
    fun goesStraightWhenTheRouteDoesNotSayHow() {
        val noRoute = assertNotNull(glide(map(emptyList(), robot = p(0, 0)), map(emptyList(), robot = p(100, 200))))
        assertEquals(p(50, 100), noRoute.at(0.5f).at)

        val route = listOf(p(0, 0), p(100, 0))
        val ontoTheDock = assertNotNull(glide(map(route), map(route, robot = p(200, 100))))
        assertEquals(p(150, 50), ontoTheDock.at(0.5f).at)
    }

    @Test
    fun jumpsWhenTheMapDoesNotCarryOn() {
        val old = map(listOf(p(0, 0), p(100, 0)))
        assertNull(glide(old, map(listOf(p(900, 900)))), "a new run")
        assertNull(glide(old, map(listOf(p(0, 0), p(50, 0), p(60, 0)))), "another route")
        assertNull(glide(old, map(old.pathMm + List(RobotGlide.MAX_NEW_POINTS + 1) { p(it, 0) })), "back after a while")
        assertNull(glide(old, map(old.pathMm, robot = null)), "no robot on the map")
        assertNull(glide(map(old.pathMm, robot = null), old), "the first sight of it")
    }
}
