package com.kodraliu.localrock.shared.vacuum

import kotlin.test.Test
import kotlin.test.assertEquals

class MapPollIntervalTest {
    @Test
    fun failedFetchRetriesQuicklyEvenAfterEarlierLoad() {
        assertEquals(VacuumRepository.MAP_RETRY_MS, mapPollNormalIntervalMs(loaded = false, lastFailed = false, active = false))
        assertEquals(VacuumRepository.MAP_RETRY_MS, mapPollNormalIntervalMs(loaded = true, lastFailed = true, active = false))
        assertEquals(VacuumRepository.MAP_FAST_POLL_MS, mapPollNormalIntervalMs(loaded = true, lastFailed = false, active = true))
        assertEquals(VacuumRepository.MAP_IDLE_POLL_MS, mapPollNormalIntervalMs(loaded = true, lastFailed = false, active = false))
    }
}
