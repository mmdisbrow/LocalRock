package com.kodraliu.localrock.shared.vacuum

import com.kodraliu.localrock.shared.vacuum.map.MapZone
import com.kodraliu.localrock.shared.vacuum.map.ParsedMap
import com.kodraliu.localrock.shared.vacuum.map.ParsedMapPoint
import com.kodraliu.localrock.shared.vacuum.map.ZoneKind
import com.kodraliu.localrock.shared.vacuum.map.centerXmm
import com.kodraliu.localrock.shared.vacuum.map.centerYmm
import com.kodraliu.localrock.shared.vacuum.map.covers
import com.kodraliu.localrock.shared.vacuum.map.radiusMm
import com.kodraliu.localrock.shared.vacuum.map.roundNoGo
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.sqrt

/*
 * Finds round objects that stay in one place, such as a Christmas tree or a plant pot, by comparing the
 * maps of past cleans. One clean only marks the few spots where the robot met something, too few to tell
 * a shape. The spots of several cleans together lie on the object's edge.
 *
 * The limits come from 5 cleans of a Q Revo around a 1.35 m wide tree: its contacts lay within 31 mm
 * (standard deviation) of one circle, and the third clean was enough to find it.
 */

/** One finished clean: when it began and the map the robot drew for it. */
class PastClean(val beginEpoch: Long, val map: ParsedMap)

sealed interface ZoneSuggestion {
    /** The round zone to add, or the one to remove. */
    val zone: MapZone
    val sinceEpoch: Long

    /** A round object has stood where no zone is, met in [cleans] cleans since [sinceEpoch]. */
    data class Add(override val zone: MapZone, override val sinceEpoch: Long, val cleans: Int) : ZoneSuggestion

    /** The object inside this round zone has been gone since [sinceEpoch]. */
    data class Remove(override val zone: MapZone, override val sinceEpoch: Long) : ZoneSuggestion
}

/** A run shorter than this did not see enough of the home to say anything. The route has about one point a second. */
private const val MIN_ROUTE_POINTS = 60

/** What [cleans] of one map say about its [zones]: round objects without a zone, and round zones without an object. */
fun suggestZones(cleans: List<PastClean>, zones: List<MapZone>, dock: ParsedMapPoint?): List<ZoneSuggestion> {
    val oldestFirst = cleans.filter { it.map.pathMm.size >= MIN_ROUTE_POINTS }.sortedBy { it.beginEpoch }
    val noGo = zones.filter { it.kind == ZoneKind.NO_GO || it.kind == ZoneKind.NO_GO_ROUND }
    val gone = noGo.filter { it.kind == ZoneKind.NO_GO_ROUND }.mapNotNull { zone ->
        emptySince(zone, oldestFirst)?.let { ZoneSuggestion.Remove(zone, it) }
    }
    val found = roundObjects(oldestFirst).filter { add ->
        val (x, y) = add.zone.centerXmm to add.zone.centerYmm
        noGo.none { it.covers(x, y) } &&
            (dock == null || hypot((dock.x - x).toDouble(), (dock.y - y).toDouble()) > add.zone.radiusMm + DOCK_CLEARANCE_MM)
    }
    return gone + found
}

private const val DOCK_CLEARANCE_MM = 300

// ---- Round objects without a zone ----

/** An object must have been met in this many cleans. */
internal const val MIN_CLEANS = 3
private const val MIN_CONTACTS = 6
private const val MIN_RADIUS_MM = 200.0
private const val MAX_RADIUS_MM = 1_200.0
private const val MAX_SPREAD_MM = 50.0
/** Contacts must surround this much of the circle, or a straight edge would pass for a large one. */
private const val MIN_ARC_DEGREES = 120.0
/** Contacts closer together than this may be of the same object. */
private const val SAME_OBJECT_MM = 500.0
/** One contact in this many may be of something else beside the object. */
private const val CONTACTS_PER_STRAY = 5
private const val ZONE_MARGIN_MM = 25
private const val ZONE_STEP_MM = 10

private data class Contact(val x: Int, val y: Int, val beginEpoch: Long)

private class Circle(val x: Double, val y: Double, val radius: Double) {
    fun distance(px: Int, py: Int): Double = hypot(px - x, py - y)

    /** How far [contacts] lie from the circle, as a root mean square. */
    fun spread(contacts: List<Contact>): Double =
        sqrt(contacts.sumOf { c -> (distance(c.x, c.y) - radius).let { it * it } } / contacts.size)
}

private class RoundObject(val circle: Circle, val contacts: List<Contact>)

private fun roundObjects(oldestFirst: List<PastClean>): List<ZoneSuggestion.Add> {
    val contacts = oldestFirst.flatMap { clean ->
        clean.map.obstacles.filterNot { it.ignored }.map { Contact(it.x, it.y, clean.beginEpoch) }
    }
    return nearbyGroups(contacts).mapNotNull { group ->
        val seen = roundObject(group) ?: return@mapNotNull null
        // Contacts from before the robot last crossed the middle are of something that has left since.
        val crossed = oldestFirst.lastOrNull { clean ->
            clean.map.pathMm.any { seen.circle.distance(it.x, it.y) < seen.circle.radius / 2 }
        }
        val current = if (crossed == null) seen else roundObject(group.filter { it.beginEpoch > crossed.beginEpoch })
        current?.toSuggestion()
    }
}

private fun RoundObject.toSuggestion(): ZoneSuggestion.Add? {
    val cleans = contacts.map { it.beginEpoch }.distinct()
    if (cleans.size < MIN_CLEANS) return null
    val radius = ceil((circle.radius + ZONE_MARGIN_MM) / ZONE_STEP_MM).toInt() * ZONE_STEP_MM
    return ZoneSuggestion.Add(roundNoGo(circle.x.toInt(), circle.y.toInt(), radius), cleans.min(), cleans.size)
}

/** Groups in which every contact is close to another one of the group. */
private fun nearbyGroups(contacts: List<Contact>): List<List<Contact>> {
    val left = contacts.toMutableList()
    return buildList {
        while (left.isNotEmpty()) {
            val group = mutableListOf(left.removeAt(0))
            var next = 0
            while (next < group.size) {
                val at = group[next++]
                val near = left.filter { hypot((it.x - at.x).toDouble(), (it.y - at.y).toDouble()) <= SAME_OBJECT_MM }
                group += near
                left -= near.toSet()
            }
            add(group)
        }
    }
}

/** The round object these contacts are of, leaving out a few strays, or null when they do not lie on a circle. */
private fun roundObject(contacts: List<Contact>): RoundObject? {
    var kept = contacts
    val fewest = maxOf(MIN_CONTACTS, contacts.size - contacts.size / CONTACTS_PER_STRAY)
    while (kept.size >= fewest) {
        val circle = fitCircle(kept) ?: return null
        if (circle.spread(kept) <= MAX_SPREAD_MM) {
            val fits = circle.radius in MIN_RADIUS_MM..MAX_RADIUS_MM && arcDegrees(circle, kept) >= MIN_ARC_DEGREES
            return if (fits) RoundObject(circle, kept) else null
        }
        // A stray pulls the circle towards itself, so it is not always the contact furthest from it.
        kept = kept.indices.map { i -> kept.filterIndexed { j, _ -> j != i } }
            .minBy { rest -> fitCircle(rest)?.spread(rest) ?: Double.MAX_VALUE }
    }
    return null
}

/** Least-squares circle through the contacts (Kåsa's method); null when they lie on a line. */
private fun fitCircle(contacts: List<Contact>): Circle? {
    val mx = contacts.sumOf { it.x.toDouble() } / contacts.size
    val my = contacts.sumOf { it.y.toDouble() } / contacts.size
    var uu = 0.0; var vv = 0.0; var uv = 0.0; var uw = 0.0; var vw = 0.0
    for (c in contacts) {
        val u = c.x - mx
        val v = c.y - my
        val w = u * u + v * v
        uu += u * u; vv += v * v; uv += u * v; uw += u * w; vw += v * w
    }
    val det = uu * vv - uv * uv
    if (det <= 1e-6 * (uu + vv) * (uu + vv)) return null
    val a = (uw * vv - vw * uv) / (2 * det)
    val b = (vw * uu - uw * uv) / (2 * det)
    return Circle(mx + a, my + b, sqrt(a * a + b * b + (uu + vv) / contacts.size))
}

/** How much of the circle lies between contacts: the full turn less the widest gap. */
private fun arcDegrees(circle: Circle, contacts: List<Contact>): Double {
    val angles = contacts.map { atan2(it.y - circle.y, it.x - circle.x) * 180 / PI }.sorted()
    val widestGap = (angles + (angles.first() + 360)).zipWithNext { a, b -> b - a }.max()
    return 360 - widestGap
}

// ---- Round zones whose object has left ----

private const val MIN_EMPTY_CLEANS = 2
private const val MIN_STANDING_CLEANS = 2
/** Only the middle of the zone is looked at, so a wall it touches does not count as the object. */
private const val MIDDLE_OF_ZONE = 0.8
private const val MIN_MAPPED_SHARE = 0.9
private const val STANDING_SHARE = 0.02
private const val EMPTY_SHARE = 0.005
private const val MIN_STANDING_CELLS = 3
private const val CELL_MM = 50
private const val WALL_CELL = 127

/**
 * When the object inside [zone] left, or null while it is there or it can't be told. The robot does not
 * go near a zone, so contacts say nothing. Its lidar still draws what stands inside as wall cells.
 */
private fun emptySince(zone: MapZone, oldestFirst: List<PastClean>): Long? {
    val seen = oldestFirst.mapNotNull { clean -> somethingStandsIn(zone, clean.map)?.let { clean.beginEpoch to it } }
    val empty = seen.takeLastWhile { (_, standing) -> !standing }
    val standing = seen.count { (_, standing) -> standing }
    return if (empty.size >= MIN_EMPTY_CLEANS && standing >= MIN_STANDING_CLEANS) empty.first().first else null
}

/** Null when the map does not show the zone well enough, or shows too little in it to be sure. */
private fun somethingStandsIn(zone: MapZone, map: ParsedMap): Boolean? {
    var cells = 0; var mapped = 0; var walls = 0
    val reach = zone.radiusMm * MIDDLE_OF_ZONE
    for (row in 0 until map.height) {
        val y = (row + map.pixelOffsetTop) * CELL_MM + CELL_MM / 2
        if (abs(y - zone.centerYmm) > reach) continue
        for (col in 0 until map.width) {
            val x = (col + map.pixelOffsetLeft) * CELL_MM + CELL_MM / 2
            if (hypot((x - zone.centerXmm).toDouble(), (y - zone.centerYmm).toDouble()) > reach) continue
            cells++
            val cell = map.grid[row * map.width + col].toInt() and 0xff
            if (cell != 0) mapped++
            if (cell == WALL_CELL) walls++
        }
    }
    return when {
        cells == 0 || mapped < cells * MIN_MAPPED_SHARE -> null
        walls >= MIN_STANDING_CELLS && walls >= cells * STANDING_SHARE -> true
        walls <= cells * EMPTY_SHARE -> false
        else -> null
    }
}
