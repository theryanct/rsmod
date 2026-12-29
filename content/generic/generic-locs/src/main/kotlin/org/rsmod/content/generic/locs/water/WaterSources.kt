package org.rsmod.content.generic.locs.water

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.events.interact.HeldUEvents
import org.rsmod.api.player.events.interact.LocUEvents
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onPlayerQueueWithArgs
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.events.EventBus
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Filling water containers at water sources (OSRS Wiki "Water source"): use an empty vial, bucket,
 * jug, bowl, cup, waterskin, watering can or fishbowl on a sink, fountain, well, water pump, tap,
 * water barrel, geyser or washbasin. Wells only take buckets, cups and watering cans; taps take
 * everything but fishbowls (the Wiki's table). Every empty container of the used kind is filled,
 * one per [FILL_TICKS] on a weak queue, so a walk or any other click stops it.
 *
 * Also soft clay (Wiki "Soft clay"): a bucket, bowl, jug or vial of water used on clay gives soft
 * clay and the emptied container back, one per [CLAY_TICKS], repeating the same way.
 *
 * Sources and containers that a quest or another script already handles keep their handler
 * (claimed keys are skipped).
 */
class WaterSources
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        for (type in locTypes.values) {
            val source = sourceOf(type) ?: continue
            for (fill in WaterObjs.fills) {
                if (!source.accepts(fill.kind)) continue
                val key = EventBus.composeLongKey(type.id, fill.empty.id)
                if (eventBus.isClaimed(LocUEvents.Op::class.java, key)) continue
                onOpLocU(type, fill.empty) { fillNext(Job(fill, type.name.lowercase(), type.id)) }
            }
        }
        onPlayerQueueWithArgs<Job>(WaterQueues.fill) { fillNext(it.args) }

        for (water in WaterObjs.clayWater) {
            val held = HeldUEvents.Type::class.java
            if (eventBus.isClaimed(held, EventBus.composeLongKey(water.full.id, WaterObjs.clay.id))) continue
            if (eventBus.isClaimed(held, EventBus.composeLongKey(WaterObjs.clay.id, water.full.id))) continue
            onOpHeldU(water.full, WaterObjs.clay) { softenNext(water) }
        }
        onPlayerQueueWithArgs<Fill>(WaterQueues.clay) { softenNext(it.args) }
    }

    /* Filling */

    private fun ProtectedAccess.fillNext(job: Job) {
        val fill = job.fill
        if (fill.empty !in inv) return
        anim(WaterSeqs.fill)
        invDel(inv, fill.empty, 1)
        invAdd(inv, fill.full, 1)
        spam("You fill the ${fill.noun} from the ${job.source}.")
        // Falador Easy: "Fill a bucket from the pump north of Falador west bank." (2947,3382)
        if (job.sourceId == WaterLocs.falador_pump.id && fill.kind == Kind.Bucket) {
            diaries.complete(player, DiaryTask.FaladorPump)
        }
        // Fremennik Easy: "Fill a bucket with water at the Rellekka well." (2668,3660)
        if (job.sourceId == WaterLocs.rellekka_well.id && fill.kind == Kind.Bucket) {
            diaries.complete(player, DiaryTask.FremennikBucket)
        }
        if (fill.empty in inv) {
            weakQueue(WaterQueues.fill, FILL_TICKS, job)
        }
    }

    /* Soft clay */

    private fun ProtectedAccess.softenNext(water: Fill) {
        if (water.full !in inv || WaterObjs.clay !in inv) return
        invDel(inv, WaterObjs.clay, 1)
        invDel(inv, water.full, 1)
        invAdd(inv, WaterObjs.softclay, 1)
        invAdd(inv, water.empty, 1)
        spam("You mix the clay and water. You now have some soft, workable clay.")
        if (water.full in inv && WaterObjs.clay in inv) {
            weakQueue(WaterQueues.clay, CLAY_TICKS, water)
        }
    }

    /* Data */

    private fun sourceOf(type: UnpackedLocType): Source? {
        val name = type.name.lowercase()
        return SOURCES.firstOrNull { name == it.name }
    }

    /** One water container: [empty] becomes [full]; [noun] is the message word. */
    class Fill(val kind: Kind, val empty: ObjType, val full: ObjType, val noun: String)

    /** [sourceId]: the water source loc type (diary tasks key on one source). */
    class Job(val fill: Fill, val source: String, val sourceId: Int)

    enum class Kind { Vial, Bucket, Waterskin, Jug, Cup, Bowl, WateringCan, Fishbowl }

    /** A water source by its loc name, and the container kinds it takes (Wiki table). */
    class Source(val name: String, private val kinds: Set<Kind>) {
        fun accepts(kind: Kind): Boolean = kind in kinds
    }

    private companion object {
        /** Wiki "Bucket of water" recipe (water source): 1 tick (was 2, rsmod-backlog#1228). */
        const val FILL_TICKS = 1
        /** Wiki "Soft clay" recipe (water container or source): 2 ticks. */
        const val CLAY_TICKS = 2

        val ALL = Kind.entries.toSet()

        val SOURCES =
            listOf(
                Source("well", setOf(Kind.Bucket, Kind.Cup, Kind.WateringCan)),
                Source("water tap", ALL - Kind.Fishbowl),
                Source("tap", ALL - Kind.Fishbowl),
                Source("sink", ALL),
                Source("fountain", ALL),
                Source("broken fountain", ALL),
                Source("water pump", ALL),
                Source("waterpump", ALL),
                Source("water barrel", ALL),
                Source("large geyser", ALL),
                Source("geyser", ALL),
                Source("washbasin", ALL),
                Source("water trough", ALL),
            )
    }
}

public object WaterObjs : ObjReferences() {
    val vial_empty = find("vial_empty")
    val vial_water = find("vial_water")
    val dream_vial_empty = find("dream_vial_empty")
    val dream_vial_water = find("dream_vial_water")
    val bucket_empty = find("bucket_empty")
    val bucket_water = find("bucket_water")
    val jug_empty = find("jug_empty")
    val jug_water = find("jug_water")
    val bowl_empty = find("bowl_empty")
    val bowl_water = find("bowl_water")
    val cup_empty = find("cup_empty")
    val cup_water = find("cup_water")
    val fishbowl_empty = find("fishbowl_empty")
    val fishbowl_water = find("fishbowl_water")
    val water_skin0 = find("water_skin0")
    val water_skin1 = find("water_skin1")
    val water_skin2 = find("water_skin2")
    val water_skin3 = find("water_skin3")
    val water_skin4 = find("water_skin4")
    val watering_cans =
        listOf(
            find("watering_can_0"),
            find("watering_can_1"),
            find("watering_can_2"),
            find("watering_can_3"),
            find("watering_can_4"),
            find("watering_can_5"),
            find("watering_can_6"),
            find("watering_can_7"),
        )
    val watering_can_full = find("watering_can_8")
    val clay = find("clay")
    val softclay = find("softclay")

    val fills: List<WaterSources.Fill> =
        listOf(
            WaterSources.Fill(WaterSources.Kind.Vial, vial_empty, vial_water, "vial"),
            // Dream Mentor's dream vial (Wiki: "Fill this with water").
            WaterSources.Fill(WaterSources.Kind.Vial, dream_vial_empty, dream_vial_water, "vial"),
            WaterSources.Fill(WaterSources.Kind.Bucket, bucket_empty, bucket_water, "bucket"),
            WaterSources.Fill(WaterSources.Kind.Jug, jug_empty, jug_water, "jug"),
            WaterSources.Fill(WaterSources.Kind.Bowl, bowl_empty, bowl_water, "bowl"),
            WaterSources.Fill(WaterSources.Kind.Cup, cup_empty, cup_water, "cup"),
            WaterSources.Fill(WaterSources.Kind.Fishbowl, fishbowl_empty, fishbowl_water, "fishbowl"),
        ) +
            listOf(water_skin0, water_skin1, water_skin2, water_skin3).map {
                WaterSources.Fill(WaterSources.Kind.Waterskin, it, water_skin4, "waterskin")
            } +
            watering_cans.map {
                WaterSources.Fill(WaterSources.Kind.WateringCan, it, watering_can_full, "watering can")
            }

    val clayWater: List<WaterSources.Fill> =
        listOf(
            WaterSources.Fill(WaterSources.Kind.Bucket, bucket_empty, bucket_water, "bucket"),
            WaterSources.Fill(WaterSources.Kind.Bowl, bowl_empty, bowl_water, "bowl"),
            WaterSources.Fill(WaterSources.Kind.Jug, jug_empty, jug_water, "jug"),
            WaterSources.Fill(WaterSources.Kind.Vial, vial_empty, vial_water, "vial"),
        )
}

internal object WaterLocs : LocReferences() {
    val falador_pump = find("fai_falador_waterpump")
    val rellekka_well = find("rellekka_well")
}

internal object WaterSeqs : SeqReferences() {
    val fill = find("human_pickuptable")
}

internal object WaterQueues : QueueReferences() {
    /** Custom queue (65517, skilling range): fill the next empty container. */
    val fill = find("water_fill")

    /** Custom queue (65518, skilling range): mix the next soft clay. */
    val clay = find("water_softclay")
}
