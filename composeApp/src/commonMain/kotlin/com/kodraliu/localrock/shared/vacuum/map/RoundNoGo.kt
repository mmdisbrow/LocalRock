package com.kodraliu.localrock.shared.vacuum.map

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

/*
 * Round no-go zones. The robot stores a no-go zone as four corners and has no round one, but zones may
 * be turned and may overlap. Four rectangles turned 45 degrees from each other cover exactly a regular
 * octagon, so a round zone goes to the robot as those four. In the app it is one
 * [ZoneKind.NO_GO_ROUND] zone, held as its bounding square like a round carpet.
 */

private const val PIECES = 4
private val HALF_SIDE_PER_RADIUS = tan(PI / 8)

/** How far a stored corner may be off and still belong to a round zone. */
private const val SAME_CORNER_MM = 10

/** The round no-go zone that covers the circle of [radiusMm] around ([cx], [cy]). */
fun roundNoGo(cx: Int, cy: Int, radiusMm: Int): MapZone =
    MapZone.rect(cx - radiusMm, cy - radiusMm, cx + radiusMm, cy + radiusMm, ZoneKind.NO_GO_ROUND)

internal val MapZone.centerXmm: Int get() = (minXmm + maxXmm) / 2
internal val MapZone.centerYmm: Int get() = (minYmm + maxYmm) / 2

/** Radius of a round zone; the octagon's corners reach 8 % further. */
internal val MapZone.radiusMm: Int get() = (maxXmm - minXmm) / 2

/** The zone's outline in robot millimetres: the octagon the robot keeps clear of, or the four corners. */
fun MapZone.outlineMm(): List<Pair<Int, Int>> {
    if (kind != ZoneKind.NO_GO_ROUND) return listOf(x0 to y0, x1 to y1, x2 to y2, x3 to y3)
    val half = radiusMm * HALF_SIDE_PER_RADIUS
    return List(2 * PIECES) { turned(radiusMm.toDouble(), half, it) }
}

/** The point ([x], [y]) from the zone's centre, turned [eighths] eighths of a full turn. */
private fun MapZone.turned(x: Double, y: Double, eighths: Int): Pair<Int, Int> {
    val angle = eighths * PI / PIECES
    return (centerXmm + x * cos(angle) - y * sin(angle)).roundToInt() to
        (centerYmm + x * sin(angle) + y * cos(angle)).roundToInt()
}

private fun MapZone.roundPieces(): List<MapZone> {
    val r = radiusMm.toDouble()
    val half = r * HALF_SIDE_PER_RADIUS
    return List(PIECES) { i ->
        val (a, b, c, d) = listOf(-r to half, r to half, r to -half, -r to -half).map { (x, y) -> turned(x, y, i) }
        MapZone(a.first, a.second, b.first, b.second, c.first, c.second, d.first, d.second, ZoneKind.NO_GO)
    }
}

/** The no-go zones among these, as the robot stores them. */
fun List<MapZone>.noGoForRobot(): List<MapZone> = flatMap {
    when (it.kind) {
        ZoneKind.NO_GO -> listOf(it)
        ZoneKind.NO_GO_ROUND -> it.roundPieces()
        ZoneKind.NO_MOP, ZoneKind.CARPET, ZoneKind.THRESHOLD, ZoneKind.ERASER -> emptyList()
    }
}

/** The robot's no-go zones with every four that make up a round zone put back together. The rest are unchanged. */
fun groupRoundNoGo(stored: List<MapZone>): List<MapZone> {
    val left = stored.toMutableList()
    val rounds = stored.mapNotNull { seed ->
        // The piece that lies flat spans the full width, so it gives the round zone it would belong to.
        val round = roundNoGo(seed.centerXmm, seed.centerYmm, seed.radiusMm)
        val rest = left.toMutableList()
        val complete = round.roundPieces().all { piece ->
            val i = rest.indexOfFirst { it.hasCornersOf(piece) }
            if (i >= 0) rest.removeAt(i)
            i >= 0
        }
        if (!complete) return@mapNotNull null
        left.clear()
        left += rest
        round
    }
    return left + rounds
}

private fun MapZone.hasCornersOf(other: MapZone): Boolean = other.outlineMm().all { (x, y) ->
    outlineMm().any { (ox, oy) -> abs(ox - x) <= SAME_CORNER_MM && abs(oy - y) <= SAME_CORNER_MM }
}
