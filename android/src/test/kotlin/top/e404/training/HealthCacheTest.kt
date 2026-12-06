package top.e404.training

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class HealthCacheTest {
    @Test fun activityEnergyKeepsMeasuredZeroAndNamesSource() {
        val day = top.e404.training.shared.HealthDaySummary("2026-12-01", 1, stepCaloriesKcal = 45.0)
        assertEquals("未取得", (null as top.e404.training.shared.HealthDaySummary?).activityEnergyText())
        assertEquals("45 kcal（步数热量）", day.activityEnergyText())
        assertEquals("0 kcal（分钟热量）", day.copy(calorieMinutesKcal = 0.0).activityEnergyText())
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
