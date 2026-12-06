package top.e404.training

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import top.e404.training.shared.estimatedTotalKcal

class HealthCacheTest {
    @Test fun estimatedEnergyRequiresBasalAndActivityAndKeepsMeasuredZero() {
        val day = top.e404.training.shared.HealthDaySummary("2026-12-01", 1, basalKcal = 1600.0, stepCaloriesKcal = 45.0)
        assertEquals(null, day.copy(basalKcal = null).estimatedTotalKcal())
        assertEquals(null, day.copy(stepCaloriesKcal = null).estimatedTotalKcal())
        assertEquals(1645.0, day.estimatedTotalKcal()!!, 0.0)
        assertEquals(1600.0, day.copy(calorieMinutesKcal = 0.0).estimatedTotalKcal()!!, 0.0)
    }
    @Test fun detailCoverageRequiresCompletedDatasetAtRevision() {
        val incomplete = LocalHealthDetailState("2026-10-28", "heartRate", 7, false, 1000)
        val complete = LocalHealthDetailState("2026-10-28", "heartRate", 7, true, 2000)

        assertEquals(HealthDetailStatus.partial, incomplete.uiState(7).status)
        assertEquals(7L, incomplete.uiState(7).revision)
        assertEquals(HealthDetailStatus.complete, complete.uiState(7).status)
        assertEquals(HealthDetailStatus.partial, complete.uiState(8).status)
        assertFalse(incomplete.complete)
    }

}
