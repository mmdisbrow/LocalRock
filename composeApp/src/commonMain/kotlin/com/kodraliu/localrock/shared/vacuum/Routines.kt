package com.kodraliu.localrock.shared.vacuum

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/*
 * Routines ("scenes") written the way the official app writes them, from LocalRock #144 (app 4.76.08
 * on an a294, captured against local_roborock_server). The server stores the steps and runs them in
 * order. A rooms step carries the tid the robot gave its rooms through set_scenes_segments.
 *
 * Per-room Customize (`new_segments`) is not written: the server ignores it until
 * local_roborock_server #298 lands, so every room in a step gets the step's settings.
 */

sealed interface RoutineArea {
    data object WholeHome : RoutineArea

    /** Cleaned in this order. */
    data class Rooms(val segments: List<Int>) : RoutineArea
}

/** Codes from [VacuumFanPower], [WaterBoxMode] and [MopRoute]; -1 is a value the official app left unset. */
data class RoutineSettings(
    val fanPower: Int,
    val waterBoxMode: Int,
    val mopMode: Int,
    val repeat: Int = 1,
    val vacuumThenMop: Boolean = false,
)

data class RoutineStep(val area: RoutineArea, val settings: RoutineSettings)

/** A saved routine's steps, and the tid each room list already has so an unchanged step keeps it. */
data class ParsedRoutine(val steps: List<RoutineStep>, val tids: Map<List<Int>, String>)

enum class RoutineCleanMode(val label: String) {
    VAC_AND_MOP("Vac & Mop"),
    VACUUM("Vacuum"),
    MOP("Mop"),
    VAC_THEN_MOP("Vac → Mop"),
}

fun RoutineSettings.cleanMode(): RoutineCleanMode = when {
    vacuumThenMop -> RoutineCleanMode.VAC_THEN_MOP
    waterBoxMode == WaterBoxMode.OFF -> RoutineCleanMode.VACUUM
    fanPower == VacuumFanPower.OFF -> RoutineCleanMode.MOP
    else -> RoutineCleanMode.VAC_AND_MOP
}

private const val CLEAN_ROUTE_FAST_BIT = 8
private const val CLEAN_ROUTE_DEEP_PLUS_BIT = 24
private const val CLEAN_COUNT_BIT = 30
private const val CLEAN_THEN_MOP_BIT = 93
private const val CLEAN_THEN_MOP_REPEAT_BIT = 102
private const val CLEAN_EFFICIENCY_BIT = 108

/** python-roborock's is_careful_slow_mop_supported: bit 9 of the upper half of `new_feature_info`. */
private const val CAREFUL_SLOW_MOP_INFO_BIT = 41

/**
 * What a routine step may be set to on this robot, from its feature flags (python-roborock's
 * DeviceFeatures names in brackets). Max+ and SmartPlan are left out: Max+ is known only from the
 * model, not a flag, and a SmartPlan step has not been captured.
 */
class RoutineModes(newFeatureSet: String?, newFeatureInfo: Long?) {
    private val waterSlide = isWaterSlideSupported(newFeatureSet)
    private val deepRoute = newFeatureInfo != null && ((newFeatureInfo shr CAREFUL_SLOW_MOP_INFO_BIT) and 1L) == 1L
    private val deepPlusRoute = newFeatureBit(newFeatureSet, CLEAN_ROUTE_DEEP_PLUS_BIT)
    private val fastRoute = newFeatureBit(newFeatureSet, CLEAN_ROUTE_FAST_BIT)
    private val cleanCount = newFeatureBit(newFeatureSet, CLEAN_COUNT_BIT)
    private val vacuumThenMopRepeat = newFeatureBit(newFeatureSet, CLEAN_THEN_MOP_REPEAT_BIT)
    private val cleanEfficiency = newFeatureBit(newFeatureSet, CLEAN_EFFICIENCY_BIT)

    /** [RoutineCleanMode.VAC_THEN_MOP] only with is_clean_then_mop_mode_supported. */
    val cleanModes: List<RoutineCleanMode> = RoutineCleanMode.entries.filter {
        it != RoutineCleanMode.VAC_THEN_MOP || newFeatureBit(newFeatureSet, CLEAN_THEN_MOP_BIT)
    }

    val fanPowers: List<FeatureChoice> = listOf(
        FeatureChoice(VacuumFanPower.QUIET, "Quiet"),
        FeatureChoice(VacuumFanPower.BALANCED, "Standard"),
        FeatureChoice(VacuumFanPower.TURBO, "Strong"),
        FeatureChoice(VacuumFanPower.MAX, "MAX"),
    )

    /** Water slide robots [is_water_slide_mode_supported] report and take 225/235/245 for the same levels. */
    val waterModes: List<FeatureChoice> = if (waterSlide) {
        listOf(FeatureChoice(225, "Low"), FeatureChoice(WaterBoxMode.SLIDE_MEDIUM, "Med"), FeatureChoice(245, "High"))
    } else {
        listOf(FeatureChoice(WaterBoxMode.LOW, "Low"), FeatureChoice(WaterBoxMode.MEDIUM, "Med"), FeatureChoice(WaterBoxMode.HIGH, "High"))
    }

    /**
     * Deep [is_careful_slow_mop_supported], Deep+ [is_clean_route_deep_slow_plus_supported] and Fast
     * [is_clean_route_fast_mode_supported]. Vacuum then mop keeps to Standard and Fast unless the robot
     * has CleanEfficiency, as the stock app does.
     */
    fun routes(vacuumThenMop: Boolean): List<FeatureChoice> = buildList {
        val deepAllowed = !vacuumThenMop || cleanEfficiency
        add(FeatureChoice(MopRoute.STANDARD, "Standard"))
        if (deepRoute && deepAllowed) add(FeatureChoice(MopRoute.DEEP, "Deep"))
        if (deepPlusRoute && deepAllowed) add(FeatureChoice(MopRoute.DEEP_PLUS, "Deep+"))
        if (fastRoute) add(FeatureChoice(MopRoute.FAST, "Fast"))
    }

    /** Two passes with is_clean_count_setting_supported; vacuum then mop also needs CtmWithRepeat. */
    fun repeats(vacuumThenMop: Boolean): List<Int> =
        if (cleanCount && (!vacuumThenMop || vacuumThenMopRepeat)) listOf(1, 2) else listOf(1)

    val defaultSettings: RoutineSettings =
        RoutineSettings(VacuumFanPower.BALANCED, waterModes.first().value, MopRoute.STANDARD)

    /**
     * [settings] switched to [mode]: a side the mode turns on gets its default when it was off, the
     * route goes back to Standard without water, and route and passes are kept to what the mode allows.
     */
    fun withCleanMode(settings: RoutineSettings, mode: RoutineCleanMode): RoutineSettings {
        val fan = settings.fanPower.takeUnless { it == VacuumFanPower.OFF } ?: defaultSettings.fanPower
        val water = settings.waterBoxMode.takeUnless { it == WaterBoxMode.OFF } ?: defaultSettings.waterBoxMode
        val vacuumThenMop = mode == RoutineCleanMode.VAC_THEN_MOP
        val changed = when (mode) {
            RoutineCleanMode.VACUUM -> settings.copy(fanPower = fan, waterBoxMode = WaterBoxMode.OFF, mopMode = MopRoute.STANDARD)
            RoutineCleanMode.MOP -> settings.copy(fanPower = VacuumFanPower.OFF, waterBoxMode = water)
            RoutineCleanMode.VAC_AND_MOP, RoutineCleanMode.VAC_THEN_MOP -> settings.copy(fanPower = fan, waterBoxMode = water)
        }.copy(vacuumThenMop = vacuumThenMop)
        val route = changed.mopMode.takeIf { r -> routes(vacuumThenMop).any { it.value == r } } ?: MopRoute.STANDARD
        val repeat = changed.repeat.takeIf { it in repeats(vacuumThenMop) } ?: 1
        return changed.copy(mopMode = route, repeat = repeat)
    }
}

private const val SCENE_SOURCE = 101

/** The task_complete data point (schema id 130): a step is done when the robot reports it. */
private const val TASK_COMPLETE_DP = 130

/** What the official app sent on create and on edit; its meaning is not known (#144). */
const val ROUTINE_CREATE_TAG_ID = "1004.0"
const val ROUTINE_EDIT_TAG_ID = "1006.0"

/**
 * The `param` object of `POST /v2/user/scene`, and the whole body of `PUT /user/scene/{id}/param`.
 * Every rooms step needs its tid in [tids]; [stepName] is what the official app shows for a step.
 */
fun routineParam(
    steps: List<RoutineStep>,
    tids: Map<List<Int>, String>,
    duid: String,
    tagId: String,
    stepName: (RoutineStep) -> String,
): JsonObject = buildJsonObject {
    putJsonObject("action") {
        put("type", "S")
        putJsonArray("items") {
            steps.forEachIndexed { index, step ->
                val id = index + 1
                addJsonObject {
                    put("entityId", duid)
                    putJsonArray("finishDpIds") { add(TASK_COMPLETE_DP) }
                    put("id", id)
                    put("name", stepName(step))
                    put("type", "CMD")
                    put("param", stepCommand(id, step, tids).toString())
                }
            }
        }
    }
    put("matchType", "NONE")
    put("tagId", tagId)
    putJsonArray("triggers") {}
}

/** The create body around [param]. */
fun createSceneBody(homeId: Long, name: String, param: JsonObject): JsonObject = buildJsonObject {
    put("enabled", true)
    put("homeId", homeId)
    put("name", name)
    put("type", "WORKFLOW")
    put("param", param)
}

private fun stepCommand(id: Int, step: RoutineStep, tids: Map<List<Int>, String>): JsonObject = buildJsonObject {
    put("id", id)
    when (val area = step.area) {
        RoutineArea.WholeHome -> {
            put("method", "do_scenes_app_start")
            putJsonArray("params") {
                addJsonObject {
                    putSettings(step.settings)
                    put("source", SCENE_SOURCE)
                }
            }
        }
        is RoutineArea.Rooms -> {
            put("method", "do_scenes_segments")
            putJsonObject("params") {
                putJsonArray("data") {
                    addJsonObject {
                        put("tid", tids[area.segments] ?: error("Rooms ${area.segments} have no tid"))
                        putJsonArray("segs") { area.segments.forEach { sid -> addJsonObject { put("sid", sid) } } }
                        putSettings(step.settings)
                        put("clean_order_mode", 1)
                        put("region_num", 0)
                    }
                }
                put("source", SCENE_SOURCE)
            }
        }
    }
}

private fun JsonObjectBuilder.putSettings(settings: RoutineSettings) {
    put("fan_power", settings.fanPower)
    put("water_box_mode", settings.waterBoxMode)
    put("mop_mode", settings.mopMode)
    put("repeat", settings.repeat)
    put("seq_type", if (settings.vacuumThenMop) 1 else 0)
}

private val SceneJson = Json { ignoreUnknownKeys = true }

/**
 * A saved routine's steps, or null when one of them is not a whole-home or rooms step LocalRock writes
 * itself (a zone step, per-room Customize, anything else). Such a routine can still be renamed or deleted.
 */
fun parseRoutine(param: JsonElement?): ParsedRoutine? {
    val root = param.asObject() ?: return null
    val items = (root["action"] as? JsonObject)?.get("items") as? JsonArray
    if (items.isNullOrEmpty()) return null
    val tids = mutableMapOf<List<Int>, String>()
    val steps = items.map { item ->
        val command = (item as? JsonObject)?.get("param").asObject() ?: return null
        val params = command["params"]
        when ((command["method"] as? JsonPrimitive)?.contentOrNull) {
            "do_scenes_app_start" -> {
                val entry = (params as? JsonArray)?.singleOrNull() as? JsonObject ?: return null
                RoutineStep(RoutineArea.WholeHome, entry.routineSettings())
            }
            "do_scenes_segments" -> {
                val entry = ((params as? JsonObject)?.get("data") as? JsonArray)?.singleOrNull() as? JsonObject ?: return null
                if (entry.isCustomized()) return null
                val segments = (entry["segs"] as? JsonArray)?.map { (it as? JsonObject)?.int("sid") ?: return null }
                if (segments.isNullOrEmpty()) return null
                (entry["tid"] as? JsonPrimitive)?.contentOrNull?.let { tids[segments] = it }
                RoutineStep(RoutineArea.Rooms(segments), entry.routineSettings())
            }
            else -> return null
        }
    }
    return ParsedRoutine(steps, tids)
}

/** The server keeps `param` and each step's `param` as JSON text; the create body sends objects. */
private fun JsonElement?.asObject(): JsonObject? = when (this) {
    is JsonObject -> this
    is JsonPrimitive -> contentOrNull?.let { runCatching { SceneJson.parseToJsonElement(it) }.getOrNull() } as? JsonObject
    else -> null
}

private fun JsonObject.int(key: String): Int? =
    (this[key] as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toInt() }

private fun JsonObject.isCustomized(): Boolean =
    (int("region_num") ?: 0) > 0 || (this["new_segments"] as? JsonArray)?.isNotEmpty() == true

private fun JsonObject.routineSettings() = RoutineSettings(
    fanPower = int("fan_power") ?: -1,
    waterBoxMode = int("water_box_mode") ?: -1,
    mopMode = int("mop_mode") ?: -1,
    repeat = int("repeat") ?: 1,
    vacuumThenMop = int("seq_type") == 1,
)

/**
 * The tid for every rooms step, asking the robot ([register]) only for room lists [known] has none
 * for: a new step, or one whose rooms or their order changed.
 */
suspend fun routineTids(
    steps: List<RoutineStep>,
    known: Map<List<Int>, String>,
    register: suspend (List<Int>) -> String,
): Map<List<Int>, String> {
    val tids = mutableMapOf<List<Int>, String>()
    for (step in steps) {
        val segments = (step.area as? RoutineArea.Rooms)?.segments ?: continue
        if (segments !in tids) tids[segments] = known[segments] ?: register(segments)
    }
    return tids
}

/** Why the steps can't be saved, or null when they can. */
fun routineStepsProblem(steps: List<RoutineStep>): String? = when {
    steps.isEmpty() -> "Add at least one step"
    steps.any { (it.area as? RoutineArea.Rooms)?.segments?.isEmpty() == true } -> "Pick at least one room for every rooms step"
    else -> null
}
