package top.e404.training

import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import top.e404.training.shared.*

class WorkoutValueInputTest {
    @Test
    fun `十进制加减保留手输入小数且不累计浮点误差`() {
        val first = adjustedValue("82.3", 2.5, 1, BigDecimal.ZERO)
        assertEquals("84.8", first)
        assertEquals("82.3", adjustedValue(first!!, 2.5, -1, BigDecimal.ZERO))
        assertEquals("85", adjustedValue("82.5", 2.5, 1, BigDecimal.ZERO))
    }

    @Test
    fun `重量允许到零但加减不会越过零`() {
        assertEquals("0", adjustedValue("0.5", 0.5, -1, BigDecimal.ZERO))
        assertNull(adjustedValue("0", 0.5, -1, BigDecimal.ZERO))
        assertEquals("0.5", adjustedValue("", 0.5, 1, BigDecimal.ZERO))
    }

    @Test
    fun `次数至少为一次且空白不会预先写入零`() {
        assertNull(adjustedValue("1", 1.0, -1, BigDecimal.ONE))
        assertEquals("1", adjustedValue("", 1.0, 1, BigDecimal.ONE))
        assertEquals("12", adjustedValue("11", 1.0, 1, BigDecimal.ONE))
    }
    @Test fun `仅修改组间休息保留各组重量单位与原次数范围`() {
        val lift = Exercise("a", "下拉", muscles = emptyList(), instructions = emptyList())
        val a = SetTarget(reps = 8, repsMax = 12, load = Load(18.5, "kg", "per_hand"), restSeconds = 60)
        val b = SetTarget(reps = 6, load = Load(40.0, "lb"), restSeconds = 90)
        val item = PlanItem("item", lift.id, sets = listOf(a, b))
        assertEquals(listOf(a.copy(restSeconds = 0), b.copy(restSeconds = 0)),
            RoundTargetEdit(rest = "0").applyTo(item, lift, null).sets)
        assertEquals(listOf(a.copy(reps = 10, repsMax = null), b.copy(reps = 10), b.copy(reps = 10)),
            RoundTargetEdit(count = "3", goal = "10").applyTo(item, lift, null).sets)
    }

    @Test fun `定时动作记录秒数与实际输入的磅数`() {
        val ex = Exercise("hold", "自重悬垂加负重", muscles = emptyList(), instructions = emptyList(), measurement = "seconds", loadMode = "bodyweight")
        val item = PlanItem("i", ex.id, sets = listOf(SetTarget(seconds = 30, side = "left")))
        val target = RoundTargetEdit(amount = "2.5", unit = "lb", goal = "25", rest = "15").applyTo(item, ex, null).sets.single()
        assertEquals(SetTarget(seconds = 25, load = Load(2.5, "lb"), side = "left", restSeconds = 15), target)
    }
}
