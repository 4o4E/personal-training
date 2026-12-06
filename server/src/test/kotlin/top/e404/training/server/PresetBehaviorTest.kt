package top.e404.training.server

import org.junit.jupiter.api.Test
import top.e404.training.shared.*
import kotlin.test.*

class PresetBehaviorTest {
    private val exercises by lazy {
        javaClass.classLoader.getResourceAsStream("catalog.json")!!.bufferedReader().use { reader ->
            wireJson.decodeFromString<List<Document>>(reader.readText()).filter { it.kind == Kind.exercise }.associate { it.id to it.value<Exercise>() }
        }
    }

    @Test fun `已知分化只预填部位而自定义分化从空白开始`() {
        for (count in listOf(1, 2, 3, 4, 5, 6)) {
            var id = 0
            val slots = initialSplitSlots(count) { "slot-${++id}" }
            assertEquals(count, slots.map { it.id }.distinct().size)
            assertTrue(slots.all { it.start == null })
            if (count in 3..5) assertTrue(slots.all { it.muscles.isNotEmpty() })
            else assertTrue(slots.withIndex().all { (i, slot) -> slot.muscles.isEmpty() && slot.name == "训练${i + 1}" })
        }
    }

    private val program = Program("rotation", "轮换", listOf(SplitSlot("push", "推", listOf("chest")), SplitSlot("pull", "拉", listOf("lats")), SplitSlot("legs", "腿", listOf("quadriceps"))))
    private fun plan(slot: String, id: String = "plan-$slot", date: String? = null) = Plan(id, "训练", program.id, slot, date = date,
        items = listOf(PlanItem("item-$id", "exercise_3601968b", sets = List(4) { SetTarget(reps = 10) })))
    private fun completed(plan: Plan, order: Int, status: String = "completed"): Session {
        val time = 1_792_500_000_000L + order * 100_000L
        val date = java.time.Instant.ofEpochMilli(time).atZone(java.time.ZoneId.of("Asia/Shanghai")).toLocalDate()
        return Session("session-$order", plan.name, plan, listOf(exercises.getValue("exercise_3601968b")), time, time + 20_000, status,
            listOf(SetResult(plan.items.first().id, 0, reps = 10, completedAt = time + 10_000)), localDate = date.toString())
    }

    @Test fun `取消保留实际组也推进轮换且模板循环可复用`() {
        val plans = program.slots.map { plan(it.id) }
        val history = mutableListOf<Session>()
        assertEquals(plans.first(), rotationPlans(program, plans, history, emptyMap()).first().plan)
        history += completed(plans[0], 1)
        history += completed(plans[1], 2, "cancelled")
        assertEquals(plans[2], rotationPlans(program, plans, history, emptyMap()).first().plan)
        history += completed(plans[1], 3)
        history += completed(plans[2], 4)
        assertEquals(plans[0].items, rotationPlans(program, plans, history, emptyMap()).first().plan?.items)
        history += completed(plans[0], 5)
        assertEquals(plans[1].items, rotationPlans(program, plans, history, emptyMap()).first().plan?.items)
    }

    @Test fun `日期执行一次且多个循环模板只采用明确选择`() {
        val first = plan("push", "template-kg").copy(items = listOf(PlanItem("kg", "exercise_3601968b", sets = listOf(SetTarget(reps = 10, load = Load(20.0, "kg", "per_hand"))))))
        val preferred = plan("push", "template-lb").copy(items = listOf(PlanItem("lb", "exercise_3601968b", sets = listOf(SetTarget(reps = 12, load = Load(45.0, "lb", "per_hand"))))))
        val dated = plan("push", "dated", "2026-10-25")
        assertNull(rotationPlans(program, listOf(first, preferred), emptyList(), emptyMap()).first().plan)
        assertEquals(preferred, rotationPlans(program, listOf(first, preferred), emptyList(), mapOf("push" to preferred.id)).first().plan)
        assertEquals(dated, rotationPlans(program, listOf(first, preferred, dated), emptyList(), mapOf("push" to preferred.id), date = java.time.LocalDate.parse("2026-10-25")).first().plan)
        val history = listOf(completed(dated, 1), completed(plan("legs"), 2))
        assertEquals(dated.items, rotationPlans(program, listOf(first, preferred, dated), history, mapOf("push" to preferred.id), date = java.time.LocalDate.parse("2026-10-25")).first().plan?.items)
        assertFailsWith<IllegalArgumentException> {
            rotationPlans(program, listOf(first, preferred), history, mapOf("push" to "deleted")).first()
        }
    }
}
