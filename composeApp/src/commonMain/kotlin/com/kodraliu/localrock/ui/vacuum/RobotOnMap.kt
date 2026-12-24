package com.kodraliu.localrock.ui.vacuum

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import com.kodraliu.localrock.shared.vacuum.map.ParsedMap
import com.kodraliu.localrock.shared.vacuum.map.ParsedMapPoint
import kotlin.math.roundToInt

/** Where the robot is drawn: at [at], with the route behind it drawn up to index [along], which may fall between two points. */
internal data class ShownRobot(val at: ParsedMapPoint, val along: Float)

/** The robot where the map has it, at the end of its route. */
internal fun ParsedMap.robotAtRest(): ShownRobot? = robotMm?.let { ShownRobot(it, pathMm.lastIndex.toFloat()) }

/** The spot at a fractional [index] of a route. */
internal fun List<ParsedMapPoint>.pointAlong(index: Float): ParsedMapPoint {
    val before = index.toInt().coerceIn(0, lastIndex)
    val a = this[before]
    val b = this[(before + 1).coerceAtMost(lastIndex)]
    val t = (index - before).coerceIn(0f, 1f)
    return ParsedMapPoint(lerp(a.x, b.x, t), lerp(a.y, b.y, t))
}

private fun lerp(from: Int, to: Int, t: Float): Int = (from + (to - from) * t).roundToInt()

/**
 * The robot's way from where it is drawn to where a newer map has it, along the route points it logged in
 * between. It logs them at a steady rate, so an even pace through them slows and stops where the robot really
 * did. A map without a route is crossed in a straight line.
 */
internal class RobotGlide private constructor(private val from: ShownRobot, private val to: ShownRobot, private val route: List<ParsedMapPoint>) {

    fun at(progress: Float): ShownRobot {
        if (progress >= 1f) return to
        val along = from.along + (to.along - from.along) * progress
        val turn = ((to.at.angle - from.at.angle) % 360 + 540) % 360 - 180
        val angle = from.at.angle + (turn * progress).roundToInt()
        if (route.isEmpty()) {
            return ShownRobot(ParsedMapPoint(lerp(from.at.x, to.at.x, progress), lerp(from.at.y, to.at.y, progress), angle), along)
        }
        // The robot can stand a little off its route (on the dock, say); that offset fades from the old one to the new.
        val here = route.pointAlong(along)
        val start = route.pointAlong(from.along)
        val end = route.pointAlong(to.along)
        return ShownRobot(
            ParsedMapPoint(
                x = here.x + lerp(from.at.x - start.x, to.at.x - end.x, progress),
                y = here.y + lerp(from.at.y - start.y, to.at.y - end.y, progress),
                angle = angle,
            ),
            along,
        )
    }

    companion object {
        /** More new points than this is a map that was not followed live, such as after a while in the background. */
        const val MAX_NEW_POINTS = 30

        /** Null when [map] does not carry on from [route], the route [shown] was drawn on, so the robot should jump. */
        fun orNull(route: List<ParsedMapPoint>, shown: ShownRobot?, map: ParsedMap): RobotGlide? {
            val to = map.robotAtRest()
            if (shown == null || to == null || to.along - shown.along > MAX_NEW_POINTS) return null
            if (map.pathMm.size < route.size || map.pathMm.subList(0, route.size) != route) return null
            return RobotGlide(shown, to, map.pathMm)
        }
    }
}

/** The robot as drawn on a live map: each new map sends it on from wherever it is, rather than jumping it there. */
internal class RobotOnMap(map: ParsedMap) {
    var shown by mutableStateOf(map.robotAtRest())
        private set
    private var route = map.pathMm

    suspend fun follow(map: ParsedMap) {
        val glide = RobotGlide.orNull(route, shown, map)
        route = map.pathMm
        if (glide == null) {
            shown = map.robotAtRest()
            return
        }
        if (glide.at(1f) == shown) return
        val start = withFrameNanos { it }
        var drawn = start
        do {
            val now = withFrameNanos { it }
            val progress = ((now - start).toFloat() / GLIDE_NANOS).coerceAtMost(1f)
            if (progress < 1f && now - drawn < MIN_REDRAW_NANOS) continue
            drawn = now
            shown = glide.at(progress)
        } while (progress < 1f)
    }

    private companion object {
        /** Longer than the wait between two live maps, so the robot is still moving when the next one arrives. */
        const val GLIDE_NANOS = 3_000_000_000L

        /** About 30 redraws a second: a robot crosses the map slowly, and a long route is costly to draw. */
        const val MIN_REDRAW_NANOS = 30_000_000L
    }
}

/** [identity] is the map's coordinate space; a map in another one starts afresh. */
@Composable
internal fun rememberRobotOnMap(map: ParsedMap, identity: Any?): RobotOnMap {
    val robot = remember(identity) { RobotOnMap(map) }
    // Keyed on what moves the robot, so a map that only names its rooms does not restart the way there.
    LaunchedEffect(robot, map.robotMm, map.pathMm.size) { robot.follow(map) }
    return robot
}
