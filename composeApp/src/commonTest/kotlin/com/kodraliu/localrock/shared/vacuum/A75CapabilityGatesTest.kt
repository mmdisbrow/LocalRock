package com.kodraliu.localrock.shared.vacuum

import com.kodraliu.localrock.shared.protocol.V1Response
import com.kodraliu.localrock.shared.testing.Fixtures
import com.kodraliu.localrock.shared.vacuum.camera.CameraModelSupport
import com.kodraliu.localrock.shared.vacuum.camera.cameraModelSupport
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The dock and camera options a Q Revo (a75) gets from its answers in tests/fixtures/a75. */
class A75CapabilityGatesTest {
    private fun fixture(name: String): JsonObject = Json.parseToJsonElement(Fixtures.A75.getValue(name)).jsonObject
    private fun result(name: String) = fixture(name).getValue("response").jsonObject.getValue("result")

    private val model = fixture("home_data_product_a75").getValue("model").jsonPrimitive.content
    private val device = fixture("home_data_device_q_revo")
    private val featureSet = device.getValue("featureSet").jsonPrimitive.content
    private val newFeatureSet = device.getValue("newFeatureSet").jsonPrimitive.content
    private val dock = DockCapabilities(model, featureSet, newFeatureSet)

    private val status = result("get_status").jsonArray.single().jsonObject
    private val dockType = status.getValue("dock_type").jsonPrimitive.intOrNull
    private val dss = status.getValue("dss").jsonPrimitive.intOrNull

    @Test
    fun the_video_monitor_bit_does_not_give_the_a75_a_camera() {
        val newFeatureInfo = assertNotNull(newFeatureInfoFromInitStatus(result("app_get_init_status")))
        assertTrue(newFeatureInfo and 8L != 0L, "is_video_monitor_supported")
        assertEquals("roborock.vacuum.a75", model)
        assertEquals(CameraModelSupport.UNAVAILABLE, cameraModelSupport(model))
        assertEquals(CameraModelSupport.TESTED, cameraModelSupport("roborock.vacuum.a27"))
    }

    @Test
    fun dust_collection_modes_are_offered() {
        assertEquals(listOf(0, 1, 2, 4), dock.autoEmptyModes.map { it.first })
    }

    @Test
    fun wash_modes_are_light_balanced_and_deep() {
        assertEquals(8, dockType)
        assertEquals(1, dss?.and(3))
        assertEquals(listOf("Light", "Balanced", "Deep"), dock.washModes(dockType, dss).map { it.second })
    }

    @Test
    fun super_deep_wash_needs_the_plumbing_module_in_dss() {
        val plumbed = (dss ?: 0) and 3.inv() or 2
        assertEquals(listOf("Light", "Balanced", "Deep", "Super Deep"), dock.washModes(dockType, plumbed).map { it.second })
        assertEquals("Super Deep", dock.washModeLabel(8, dockType))
    }

    @Test
    fun the_current_wash_mode_reads_as_balanced() {
        val washMode = result("get_wash_towel_mode").jsonObject.getValue("wash_mode").jsonPrimitive.intOrNull
        assertEquals("Balanced", dock.washModeLabel(washMode, dockType))
    }

    @Test
    fun drying_offers_two_three_and_four_hours_including_the_current_four() {
        val dryTime = result("app_get_dryer_setting").jsonObject.getValue("on").jsonObject.getValue("dry_time").jsonPrimitive.intOrNull
        assertEquals(14400, dryTime)
        assertEquals(listOf("2 h", "3 h", "4 h"), dock.dryTimeOptions(dryTime).map { it.label })
    }

    @Test
    fun a_qrevo_pro_with_the_same_flags_gets_the_same_dock_options() {
        val a101 = DockCapabilities("roborock.vacuum.a101", featureSet, newFeatureSet)
        assertEquals(dock.autoEmptyModes, a101.autoEmptyModes)
        assertEquals(dock.washModes(dockType, dss), a101.washModes(dockType, dss))
        assertEquals(dock.dryTimeOptions(null), a101.dryTimeOptions(null))
        assertEquals(dock.washFrequencyOptions, a101.washFrequencyOptions)
    }

    // Same read as VacuumRepository.fetchDockSettings: a refused or missing answer leaves the mode null.
    private fun dustModeFrom(answer: () -> V1Response): Int? {
        val empty = runCatching { answer().requireOk("get_dust_collection_mode").result as? JsonObject }.getOrNull()
        return (empty?.get("mode") as? JsonPrimitive)?.intOrNull
    }

    @Test
    fun an_answered_dust_mode_getter_shows_smart() {
        val mode = dustModeFrom { V1Response(id = 1, result = result("get_dust_collection_mode"), error = null) }
        assertEquals(0, mode)
        assertEquals("Smart", dock.autoEmptyModeLabel(mode))
    }

    @Test
    fun a_refused_or_missing_dust_mode_getter_leaves_the_row_unavailable() {
        val refusals = listOf<() -> V1Response>(
            { V1Response(id = 1, result = JsonPrimitive(UNKNOWN_METHOD_RESULT), error = null) },
            { V1Response(id = 1, result = null, error = buildJsonObject { put("code", -10005); put("message", "unknown_method") }) },
            { error("no answer") },
        )
        for (refusal in refusals) {
            val mode = dustModeFrom(refusal)
            assertNull(mode)
            assertEquals("Unavailable", dock.autoEmptyModeLabel(mode))
        }
    }
}
