package top.e404.training.server

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Path
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.zip.*
import javax.imageio.ImageIO
import kotlinx.serialization.json.*
import kotlin.test.*
import top.e404.training.shared.*

class OptimizationBehaviorTest {
    @TempDir lateinit var dir: Path
    private val day = LocalDate.parse("2026-12-01")
    private val at = day.atStartOfDay().toInstant(ZoneOffset.ofHours(8)).toEpochMilli()
    @Test fun basalUsesPastMeasurementOnly() {
        Store(dir, emptyList()).use { s ->
            fun body(offset: Long, kcal: Double?) { val date=day.plusDays(offset); val r=HealthRecord("b$offset",date.toString(),at+offset*86400000,buildJsonObject { put("weightKg",75.0); if(kcal!=null) put("basalMetabolismKcal",kcal) }); s.healthImport(HealthImportRequest(HealthDataset.body,listOf(r))) }
            body(-2,1650.0);body(-1,null);body(1,1800.0); assertNull(s.basalAt(day.minusDays(3)).kcal); assertEquals(BasalMeasurement(day.minusDays(2).toString(),1650.0),s.basalAt(day))
        }
    }
    @Test fun continuationAndWarmup() {
        val catalog=top.e404.training.shared.SmartWorkoutCatalog.load { javaClass.classLoader.getResourceAsStream(it)!!.bufferedReader().use { r->r.readText() } }
        val dual=catalog.list().first { "WARMUP" in it.categories && it.categories.size>1 }; val warm=catalog.exerciseDocument(dual.sourceId,"warmup")!!.value<Exercise>(); assertEquals("strength",catalog.exerciseDocument(dual.sourceId,"strength")!!.value<Exercise>().type); assertNotNull(catalog.guideForExercise(warm.id)); assertTrue(catalog.recommend("warmup",warm.muscles.toSet()).any { it.sourceId==dual.sourceId }); assertTrue(catalog.recommend("stretch",emptySet()).isEmpty())
        val a=warm.copy(id="lift",type="strength"); val w=PlanItem("w",warm.id,sets=listOf(SetTarget(seconds=25))); val old=PlanItem("a",a.id,sets=listOf(SetTarget(reps=12))); val kg=Load(20.0,"kg","per_hand"); val lb=Load(25.0,"lb","per_hand"); val next=PlanItem("b",a.id,sets=listOf(SetTarget(reps=10,restSeconds=45),SetTarget(reps=8,load=kg,restSeconds=30)),nextTimePrefix=listOf(SetTarget(reps=9)))
        val unused=old.copy(id="unused"); val slot=SplitSlot("p","推",a.muscles); val p=Program("P","分化",listOf(slot,slot.copy(id="l",name="拉"))); val snapshot=Plan("old","推",p.id,slot.id,items=listOf(old)); val s=Session("day-$day","推",snapshot,listOf(a,warm),at,status="active",localDate=day.toString(),items=listOf(old,next,w,unused),skippedItems=listOf("a"),results=listOf(SetResult("a",0,reps=8,completedAt=at),SetResult("b",0,reps=14,segments=listOf(SetSegment(8,kg),SetSegment(6,lb)),completedAt=at+1),SetResult("w",0,seconds=29,completedAt=at+2)))
        fun resolve(slot:SplitSlot)=resolveTrainingPlan(p,slot,emptyList(),listOf(s),emptyMap(),day.plusDays(1))!!.items
        val items=resolve(slot); assertEquals(listOf("b","w","unused"),items.map { it.id });assertEquals(listOf(SetTarget(reps=9),SetTarget(reps=6,load=lb,restSeconds=45),next.sets[1]),items.first().sets);assertEquals(29,items[1].sets.single().seconds);assertEquals(unused,items.last());assertEquals(listOf(w),resolve(slot.copy(start=SlotStart(listOf(w),savedDate=day.toString(),savedAt=at+3))))
        assertEquals("p",nextSlot(p,listOf(s.copy(results=s.results.takeLast(1)))).id);val summary=summarizeHistory(listOf(s));assertEquals(1,summary.warmupSets);assertEquals(2,summary.strengthSets)
        val custom = slot.copy(name="上肢甲",start=SlotStart(listOf(unused),notes="优先卧推"))
        assertEquals(listOf("b","w","unused"),resolve(custom).map { it.id })
        val saved = resolveTrainingPlan(p,custom,emptyList(),emptyList(),emptyMap(),day)!!
        assertEquals("优先卧推",saved.notes)
    }
}
