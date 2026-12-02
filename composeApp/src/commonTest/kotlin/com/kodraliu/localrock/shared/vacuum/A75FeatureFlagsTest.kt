package com.kodraliu.localrock.shared.vacuum

import com.kodraliu.localrock.shared.testing.Fixtures
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The options a Q Revo (a75) gets from its own app_get_init_status answer in tests/fixtures/a75.
 * Bit names follow python-roborock's DeviceFeatures.
 */
class A75FeatureFlagsTest {
    private fun fixture(name: String): JsonObject = Json.parseToJsonElement(Fixtures.A75.getValue(name)).jsonObject

    private val initStatus = fixture("app_get_init_status").getValue("response").jsonObject["result"]
    private val flags = featureSetFromInitStatus(initStatus)
    private val info = newFeatureInfoFromInitStatus(initStatus)

    @Test
    fun the_robots_answer_matches_its_server_record() {
        val device = fixture("home_data_device_q_revo")
        assertEquals(device.getValue("newFeatureSet").jsonPrimitive.content, flags)
        assertEquals(device.getValue("featureSet").jsonPrimitive.content, info?.toString())
    }

    @Test
    fun collision_avoidance_and_the_carpet_options_are_offered() {
        val ids = supportedBetaFeatures(flags).map { it.id }.toSet()
        for (id in listOf("avoid_collision", "carpet_deep_clean", "carpet_first")) {
            assertTrue(id in ids, "$id should be offered")
        }
        assertFalse("collision_mode" in ids, "without bit 118 collision avoidance stays a switch")
    }

    @Test
    fun cliff_zones_stuck_zones_and_wash_then_charge_are_advertised() {
        assertTrue(newFeatureBit(flags, 9), "is_support_cliff_zone")
        assertTrue(newFeatureBit(flags, 4), "is_support_stuck_zone")
        val newFeatureInfo = assertNotNull(info)
        assertTrue(newFeatureInfo and (1L shl 37) != 0L, "is_wash_then_charge_cmd_supported")
    }

    @Test
    fun hot_water_wash_vacuum_then_mop_voice_and_matter_are_not() {
        assertFalse(newFeatureBit(flags, 41), "is_hot_wash_towel_supported")
        assertFalse(newFeatureBit(flags, 93), "is_clean_then_mop_mode_supported")
        assertFalse(isVoiceAssistantSupported(flags))
        assertFalse(isMatterSupported(flags))
    }
}
