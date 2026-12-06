package top.e404.training

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import top.e404.training.shared.*
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

class PreparedTrainingDeviceTest {
    @Test fun savedZeroSetChangesFollowSlotNotDate() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TrainingApplication
        check(app.packageName.endsWith(".e2e") && !app.vault.load().configured)
        val name = "slot-${UUID.randomUUID()}.db"
        val db = Room.databaseBuilder(app, TrainingDatabase::class.java, name).build()
        try {
            val repo = TrainingRepository(app, db, app.vault)
            repo.initialize(false)
            val lift = repo.data.value.records(Kind.exercise).map { it.value<Exercise>() }.first { it.type == "strength" && it.muscles.isNotEmpty() }
            val target = SetTarget(reps = 10, restSeconds = 90)
            val item = PlanItem("first", lift.id, sets = listOf(target, target))
            val first = SplitSlot("a", "上肢甲", lift.muscles, SlotStart(listOf(item)))
            val second = first.copy(id = "b", name = "上肢乙", start = SlotStart(listOf(item.copy(id = "second"))))
            val program = Program("rotation", "隔离训练", listOf(first, second))
            repo.saveRound(program)
            repo.selectProgram(program.id)
            val day = LocalDate.now(ZoneOffset.ofHours(8))
            repo.prepareToday(day)
            assertEquals(first.id, repo.preparedTraining.value!!.snapshot!!.slotId)
            repo.selectNextOverride(program.id, second.id)
            repo.prepareToday(day)
            val selected = repo.preparedTraining.value!!
            assertEquals(second.id, selected.snapshot!!.slotId)
            val revised = selected.items.single().copy(sets = listOf(target.copy(reps = 8, restSeconds = 45), target.copy(reps = 12, restSeconds = 60)))
            repo.updateSession(selected.id) { session, timer -> session.copy(items = listOf(revised)) to timer }
            val cold = TrainingRepository(app, db, app.vault)
            cold.initialize(false)
            assertTrue(cold.data.value.records(Kind.session).isEmpty())
            assertTrue(cold.data.value.records(Kind.plan).isEmpty())
            cold.prepareToday(day.plusDays(1))
            assertEquals(listOf(revised), cold.preparedTraining.value!!.items)
            cold.selectNextOverride(program.id, null)
            cold.prepareToday(day.plusDays(1))
            assertEquals(listOf(item), cold.preparedTraining.value!!.items)
        } finally { db.close(); app.deleteDatabase(name) }
        Unit
    }
}
