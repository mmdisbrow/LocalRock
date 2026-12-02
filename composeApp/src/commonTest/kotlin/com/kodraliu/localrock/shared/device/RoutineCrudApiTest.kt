package com.kodraliu.localrock.shared.device

import com.kodraliu.localrock.shared.auth.HawkCreds
import com.kodraliu.localrock.shared.http.HawkAuth
import com.kodraliu.localrock.shared.http.ProdJson
import com.kodraliu.localrock.shared.vacuum.MopRoute
import com.kodraliu.localrock.shared.vacuum.ROUTINE_CREATE_TAG_ID
import com.kodraliu.localrock.shared.vacuum.RoutineArea
import com.kodraliu.localrock.shared.vacuum.RoutineCleanMode
import com.kodraliu.localrock.shared.vacuum.RoutineModes
import com.kodraliu.localrock.shared.vacuum.RoutineSettings
import com.kodraliu.localrock.shared.vacuum.RoutineStep
import com.kodraliu.localrock.shared.vacuum.VacuumFanPower
import com.kodraliu.localrock.shared.vacuum.WaterBoxMode
import com.kodraliu.localrock.shared.vacuum.createSceneBody
import com.kodraliu.localrock.shared.vacuum.parseRoutine
import com.kodraliu.localrock.shared.vacuum.routineParam
import com.kodraliu.localrock.shared.vacuum.routineTids
import com.kodraliu.localrock.shared.vacuum.scenesSegmentsParams
import com.kodraliu.localrock.shared.vacuum.scenesSegmentsTid
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.utils.EmptyContent
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Routine create, rename, step edit and delete as the official app sends them in LocalRock #144, against
 * local_roborock_server's routes/v2/user/scene.py and routes/user/scene/item.py. The MACs are the ones
 * HawkAuthPluginTest checked against the server's `_build_hawk_mac` for the same requests.
 */
class RoutineCrudApiTest {

    private var request: HttpRequestData? = null

    private fun api(body: String = NULL_DATA, status: HttpStatusCode = HttpStatusCode.OK) = DeviceApi(HttpClient(MockEngine {
        request = it
        respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
    }) {
        install(ContentNegotiation) { json(ProdJson) }
        install(HawkAuth) {
            credsProvider = { HawkCreds(id = "rrid123", session = "sess456", key = "key789") }
            nowSeconds = { 1_700_000_000L }
            nonceProvider = { "abcdef0123456789" }
        }
    })

    private fun sent() = request ?: error("nothing was sent")

    private fun macOf(request: HttpRequestData): String {
        val header = request.headers[HttpHeaders.Authorization] ?: error("unsigned")
        return Regex("mac=\"([^\"]+)\"").find(header)?.groupValues?.get(1) ?: error("no mac in $header")
    }

    @Test
    fun create_posts_the_body_as_json_and_returns_the_saved_routine() = runTest {
        val scene = api(
            """{"success":true,"code":200,"msg":"success",
               "data":{"id":1033,"name":"x","enabled":true,"type":"WORKFLOW","homeId":5}}""",
        ).createScene(buildJsonObject { put("name", "x") })

        val sent = sent()
        assertEquals(HttpMethod.Post, sent.method)
        assertEquals("/v2/user/scene", sent.url.encodedPath)
        val body = assertIs<TextContent>(sent.body)
        assertEquals(ContentType.Application.Json, body.contentType.withoutParameters())
        assertEquals("""{"name":"x"}""", body.text)
        assertEquals("FPwsttifKEl1Ejno7cdpw1GeggTueBRTtYeXgpzk1Go=", macOf(sent))
        assertEquals(1033L to "x", scene.id to scene.name)
    }

    @Test
    fun rename_puts_a_form_and_accepts_null_data() = runTest {
        api().renameScene(42, "Evening clean")

        val sent = sent()
        assertEquals(HttpMethod.Put, sent.method)
        assertEquals("/user/scene/42/name", sent.url.encodedPath)
        val body = assertIs<FormDataContent>(sent.body)
        assertEquals(ContentType.Application.FormUrlEncoded, body.contentType.withoutParameters())
        assertEquals(listOf("Evening clean"), body.formData.getAll("name"))
        assertEquals("R6u/+IVfyFYb6z6wKcM1WZ9vo/M9LHv5CL91UcqQN9I=", macOf(sent))
    }

    @Test
    fun step_edit_puts_the_param_as_json_and_accepts_null_data() = runTest {
        api().updateSceneParam(42, buildJsonObject {
            putJsonObject("action") {
                put("type", "S")
                putJsonArray("items") {}
            }
        })

        val sent = sent()
        assertEquals(HttpMethod.Put, sent.method)
        assertEquals("/user/scene/42/param", sent.url.encodedPath)
        val body = assertIs<TextContent>(sent.body)
        assertEquals(ContentType.Application.Json, body.contentType.withoutParameters())
        assertEquals("""{"action":{"type":"S","items":[]}}""", body.text)
        assertEquals("yt2ZnduJhMWiwGEa4vBAtbvtDgSsld5LrPY+W9sVbpg=", macOf(sent))
    }

    @Test
    fun delete_sends_no_body() = runTest {
        api().deleteScene(42)

        val sent = sent()
        assertEquals(HttpMethod.Delete, sent.method)
        assertEquals("/user/scene/42", sent.url.encodedPath)
        assertIs<EmptyContent>(sent.body)
        assertEquals("CKDKHU++flyarG9e/8XUe7tBV/pivq4xx+wqWt4CazQ=", macOf(sent))
    }

    @Test
    fun an_error_envelope_carries_the_server_message() = runTest {
        val error = """{"success":false,"code":500,"msg":"scene not found","data":null}"""
        val calls: List<suspend DeviceApi.() -> Unit> = listOf(
            { createScene(buildJsonObject { put("name", "x") }) },
            { renameScene(42, "x") },
            { updateSceneParam(42, buildJsonObject {}) },
            { deleteScene(42) },
        )
        for (call in calls) {
            val e = assertFailsWith<DeviceApiException> { api(error).call() }
            assertEquals(500, e.responseCode)
            assertTrue("scene not found" in e.message.orEmpty(), e.message)
        }
    }

    @Test
    fun a_non_json_failure_is_an_error() = runTest {
        assertFailsWith<DeviceApiException> {
            api("Internal Server Error", HttpStatusCode.InternalServerError).renameScene(42, "x")
        }
    }

    @Test
    fun scenes_segments_asks_for_the_rooms_in_order() {
        assertEquals(
            ProdJson.parseToJsonElement("""{"data":[{"segs":[{"sid":6},{"sid":5}]}]}"""),
            scenesSegmentsParams(listOf(6, 5)),
        )
    }

    @Test
    fun scenes_segments_answer_gives_the_tid() {
        val answer = ProdJson.parseToJsonElement(
            """[{"tid":"1795102086673","map_flag":0,"segs":[{"sid":6},{"sid":5}]}]""",
        )
        assertEquals("1795102086673", scenesSegmentsTid(answer))
        assertNull(scenesSegmentsTid(ProdJson.parseToJsonElement("""[{"tid":""}]""")))
        assertNull(scenesSegmentsTid(ProdJson.parseToJsonElement("""["ok"]""")))
        assertNull(scenesSegmentsTid(null))
    }

    @Test
    fun whole_home_step_is_do_scenes_app_start() {
        val param = routineParam(listOf(WHOLE_HOME), emptyMap(), DUID, ROUTINE_CREATE_TAG_ID) { "Whole home" }

        assertEquals(
            ProdJson.parseToJsonElement(
                """{"action":{"type":"S","items":[{"entityId":"$DUID","finishDpIds":[130],"id":1,"name":"Whole home","type":"CMD"}]},
                   "matchType":"NONE","tagId":"1004.0","triggers":[]}""",
            ),
            param.withoutStepCommands(),
        )
        assertEquals(
            ProdJson.parseToJsonElement(
                """{"id":1,"method":"do_scenes_app_start","params":[{"fan_power":102,"water_box_mode":201,
                   "mop_mode":300,"repeat":1,"seq_type":0,"source":101}]}""",
            ),
            param.stepCommand(0),
        )
    }

    @Test
    fun rooms_step_is_do_scenes_segments_in_the_picked_order() {
        val rooms = RoutineStep(RoutineArea.Rooms(listOf(6, 5)), VAC_THEN_MOP)
        val param = routineParam(listOf(WHOLE_HOME, rooms), mapOf(listOf(6, 5) to "1795102086673"), DUID, ROUTINE_CREATE_TAG_ID) { "step" }

        assertEquals(
            ProdJson.parseToJsonElement(
                """{"id":2,"method":"do_scenes_segments","params":{"data":[{"tid":"1795102086673",
                   "segs":[{"sid":6},{"sid":5}],"fan_power":102,"water_box_mode":201,"mop_mode":300,
                   "repeat":1,"seq_type":1,"clean_order_mode":1,"region_num":0}],"source":101}}""",
            ),
            param.stepCommand(1),
        )
    }

    @Test
    fun create_body_wraps_the_param_as_an_object() {
        val param = routineParam(listOf(WHOLE_HOME), emptyMap(), DUID, ROUTINE_CREATE_TAG_ID) { "Whole home" }
        val body = createSceneBody(5, "Morning", param)

        assertEquals(
            ProdJson.parseToJsonElement("""{"enabled":true,"homeId":5,"name":"Morning","type":"WORKFLOW"}"""),
            JsonObject(body - "param"),
        )
        assertEquals(param, body["param"])
    }

    @Test
    fun a_saved_routine_reads_back_as_its_steps_and_tids() {
        val rooms = RoutineStep(RoutineArea.Rooms(listOf(6, 5)), VAC_THEN_MOP)
        val tids = mapOf(listOf(6, 5) to "1795102086673")
        // The server stores param as JSON text.
        val stored = JsonPrimitive(routineParam(listOf(WHOLE_HOME, rooms), tids, DUID, ROUTINE_CREATE_TAG_ID) { "step" }.toString())

        val parsed = parseRoutine(stored)

        assertEquals(listOf(WHOLE_HOME, rooms), parsed?.steps)
        assertEquals(tids, parsed?.tids)
    }

    @Test
    fun only_new_or_reordered_rooms_get_a_new_tid() = runTest {
        val asked = mutableListOf<List<Int>>()
        val steps = listOf(
            RoutineStep(RoutineArea.Rooms(listOf(6, 5)), VAC_THEN_MOP),
            RoutineStep(RoutineArea.Rooms(listOf(5, 6)), VAC_THEN_MOP),
            WHOLE_HOME,
        )

        val tids = routineTids(steps, mapOf(listOf(6, 5) to "old")) { asked += it; "new" }

        assertEquals(listOf(listOf(5, 6)), asked)
        assertEquals(mapOf(listOf(6, 5) to "old", listOf(5, 6) to "new"), tids)
    }

    @Test
    fun a75_offers_no_vacuum_then_mop() {
        // Q Revo (a75, 02.20.60) home data: newFeatureSet has no bit 93 (is_clean_then_mop_mode_supported).
        val modes = RoutineModes(A75_NEW_FEATURE_SET, A75_NEW_FEATURE_INFO)

        assertEquals(
            listOf(RoutineCleanMode.VAC_AND_MOP, RoutineCleanMode.VACUUM, RoutineCleanMode.MOP),
            modes.cleanModes,
        )
    }

    @Test
    fun bit_93_offers_vacuum_then_mop() {
        val bit93 = "2" + "0".repeat(23)

        assertTrue(RoutineCleanMode.VAC_THEN_MOP in RoutineModes(bit93, null).cleanModes)
    }

    @Test
    fun room_order_is_kept_without_any_order_clean_flag() {
        // An a75 and a robot reporting no flags at all both get the rooms in the order they were picked.
        for (modes in listOf(RoutineModes(A75_NEW_FEATURE_SET, A75_NEW_FEATURE_INFO), RoutineModes(null, 0L))) {
            val step = RoutineStep(RoutineArea.Rooms(listOf(9, 2, 4)), modes.defaultSettings)
            val param = routineParam(listOf(step), mapOf(listOf(9, 2, 4) to "t"), DUID, ROUTINE_CREATE_TAG_ID) { "step" }

            val entry = param.stepCommand(0)["params"]!!.jsonObject["data"]!!.jsonArray.single().jsonObject
            assertEquals(listOf(9, 2, 4), entry["segs"]!!.jsonArray.map { it.jsonObject["sid"]!!.jsonPrimitive.content.toInt() })
            assertEquals(JsonPrimitive(1), entry["clean_order_mode"])
        }
    }

    private fun JsonObject.items(): JsonArray = this["action"]!!.jsonObject["items"]!!.jsonArray

    /** Each step carries its command as JSON text, like the official app sends it. */
    private fun JsonObject.stepCommand(index: Int): JsonObject =
        ProdJson.parseToJsonElement(items()[index].jsonObject["param"]!!.jsonPrimitive.content).jsonObject

    private fun JsonObject.withoutStepCommands(): JsonObject {
        val action = this["action"]!!.jsonObject
        val items = JsonArray(items().map { JsonObject(it.jsonObject - "param") })
        return JsonObject(this + ("action" to JsonObject(action + ("items" to items))))
    }

    private companion object {
        const val NULL_DATA = """{"success":true,"code":200,"msg":"success","data":null,"result":null}"""
        const val DUID = "6HL2zfniaoYYV6gvBPMQzw"
        const val A75_NEW_FEATURE_SET = "100A80505EDEFFFE"
        const val A75_NEW_FEATURE_INFO = 2238601361260543L
        val VAC_AND_MOP = RoutineSettings(VacuumFanPower.BALANCED, WaterBoxMode.LOW, MopRoute.STANDARD)
        val VAC_THEN_MOP = VAC_AND_MOP.copy(vacuumThenMop = true)
        val WHOLE_HOME = RoutineStep(RoutineArea.WholeHome, VAC_AND_MOP)
    }
}
