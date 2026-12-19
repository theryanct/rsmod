package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.player.interact.LocInteractions
import org.rsmod.api.player.interact.NpcInteractions
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.locs.transports.TransportFallback
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.Ds2Ungael
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.fremenniktrials.FremennikTrials.Companion.FREMENNIK_TRIALS
import org.rsmod.content.skills.agility.GenericObstacles
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocEntity
import org.rsmod.game.loc.LocInfo
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag
import org.rsmod.routefinder.loc.LocLayerConstants

/**
 * Getting to Vorkath and back (OSRS Wiki "Torfinn", "Transcript:Torfinn", "Ice chunks (Vorkath)",
 * "Vorkath"): Torfinn and his boat between Rellekka and Ungael, and the ice chunks into the crater.
 * Torfinn is a multinpc on `ds2_frem` at both docks: from 25 on (Vorkath is dead at 30) he shows
 * his "collect" forms, the ones a player sees for good after the quest (rsmod-backlog #1202).
 */
@Execution(ExecutionMode.SAME_THREAD)
class UngaelTravelTest {
    class Deps @Inject constructor(val npcs: NpcInteractions, val locs: LocInteractions)

    @BeforeEach
    fun openRelease() {
        DragonSlayerII.Ds2Release.open = true
    }

    @AfterEach
    fun closeRelease() {
        DragonSlayerII.Ds2Release.open = false
    }

    @Test
    fun GameTestState.`after the quest torfinn's options go to ungael, over the chunks and back (stage set by hand)`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                afterTheQuest()
                standAt(BY_TORFINN_RELLEKKA, teleport = true)
                npcOp("torfinn_collect_rellekka", "Ungael", at = TORFINN_RELLEKKA, expectDialogue = false)
                expectNear(TORFINN_UNGAEL, radius = 2)

                standAt(CHUNKS_SOUTH, teleport = true)
                locOp("ungael_crater_entrance", "Climb-over", near = CHUNKS, radius = 1, from = CHUNKS_SOUTH)
                expectNear(CHUNKS_NORTH, radius = 0)
                locOp("ungael_crater_entrance", "Climb-over", near = CHUNKS, radius = 1, from = CHUNKS_NORTH)
                expectNear(CHUNKS_SOUTH, radius = 0)

                standAt(BY_TORFINN_UNGAEL, teleport = true)
                npcOp("torfinn_collect_ungael", "Rellekka", at = TORFINN_UNGAEL, expectDialogue = false)
                expectNear(TORFINN_RELLEKKA, radius = 2)
            }
        )

    @Test
    fun GameTestState.`after the quest torfinn offers both trips when talked to (stage set by hand)`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                afterTheQuest()
                standAt(BY_TORFINN_RELLEKKA, teleport = true)
                talk("torfinn_collect_rellekka", at = TORFINN_RELLEKKA, options = listOf("No thank you."))
                expectHeard("Do you want to go to Ungael?")
                expectNotHeard("[Fremennik name]")
                expectNear(BY_TORFINN_RELLEKKA, radius = 1)
                talk("torfinn_collect_rellekka", at = TORFINN_RELLEKKA, options = listOf("Yes please."))
                expectNear(TORFINN_UNGAEL, radius = 2)
                talk("torfinn_collect_ungael", at = TORFINN_UNGAEL, options = listOf("Yes please."))
                expectHeard("Do you want to return to Rellekka?")
                expectNotHeard("[Fremennik name]")
                expectNear(TORFINN_RELLEKKA, radius = 2)
            }
        )

    @Test
    fun GameTestState.`after the quest the boats travel both ways (stage set by hand)`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                afterTheQuest()
                standAt(BY_BOAT_RELLEKKA, teleport = true)
                locOp("fremennik_boat_ungael", "Travel", near = BOAT_RELLEKKA, radius = 1, from = BY_BOAT_RELLEKKA)
                expectNear(TORFINN_UNGAEL, radius = 2)
                locOp("ungael_boat", "Travel", near = BOAT_UNGAEL, radius = 1, from = BY_BOAT_UNGAEL)
                expectNear(TORFINN_RELLEKKA, radius = 2)
            }
        )

    /** Nothing is ever lost to him here (no item retrieval), so he always has nothing. */
    @Test
    fun GameTestState.`torfinn has nothing to collect at either dock (stage set by hand)`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                afterTheQuest()
                for ((npc, at) in listOf("torfinn_collect_rellekka" to TORFINN_RELLEKKA, "torfinn_collect_ungael" to TORFINN_UNGAEL)) {
                    standAt(at.translate(0, 1), teleport = true)
                    npcOp(npc, "Collect", at = at)
                    expectHeard("I'm afraid I don't have anything for you")
                    expectNotHeard("[Fremennik name]")
                    talk(npc, at = at, options = listOf("Do you have any of my items?"))
                    expectHeard("I'm afraid not")
                }
            }
        )

    /** Vorkath beaten (30), the key piece not taken: the player can leave, and come back for it. */
    @Test
    fun GameTestState.`a quest player who beat vorkath can leave ungael and return (stage set by hand)`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                with(Ds2Prerequisites) { ds2Prerequisites() }
                setVarbit("ds2", DragonSlayerII.KEYS)
                setVarbit("ds2_frem", Ds2Ungael.DEFEATED)
                standAt(BY_TORFINN_UNGAEL, teleport = true)
                npcOp("torfinn_collect_ungael", "Rellekka", at = TORFINN_UNGAEL, expectDialogue = false)
                expectNear(TORFINN_RELLEKKA, radius = 2)
                npcOp("torfinn_collect_rellekka", "Ungael", at = TORFINN_RELLEKKA, expectDialogue = false)
                expectNear(TORFINN_UNGAEL, radius = 2)
                expectNpc("vorkath_quest", near = Ds2Ungael.VORKATH_AT, radius = 12, present = false)
            }
        )

    /** Wiki: the quick options and the boat unlock after the first trip, before Vorkath is beaten. */
    @Test
    fun GameTestState.`the first trip unlocks the quick options and the boat (stage set by hand)`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                with(Ds2Prerequisites) { ds2Prerequisites() }
                setVarbit("ds2", DragonSlayerII.KEYS)
                setVarbit("ds2_frem", Ds2Ungael.TALKED)
                standAt(BY_TORFINN_RELLEKKA, teleport = true)
                talk("torfinn_no_travel", at = TORFINN_RELLEKKA, options = listOf("I'm ready."))
                expectNotHeard("[Fremennik name]")
                expectNear(TORFINN_UNGAEL, radius = 2)
                npcOp("torfinn_travel_ungael", "Rellekka", at = TORFINN_UNGAEL, expectDialogue = false)
                expectNear(TORFINN_RELLEKKA, radius = 2)
                npcOp("torfinn_travel_rellekka", "Ungael", at = TORFINN_RELLEKKA, expectDialogue = false)
                expectNear(TORFINN_UNGAEL, radius = 2)
                expectNpc("vorkath_quest", near = Ds2Ungael.VORKATH_AT, radius = 12)
                locOp("ungael_boat", "Travel", near = BOAT_UNGAEL, radius = 1, from = BY_BOAT_UNGAEL)
                expectNear(TORFINN_RELLEKKA, radius = 2)
                locOp("fremennik_boat_ungael", "Travel", near = BOAT_RELLEKKA, radius = 1, from = BY_BOAT_RELLEKKA)
                expectNear(TORFINN_UNGAEL, radius = 2)
            }
        )

    /** A save from before the first trip was recorded (`ds2_frem` still 10 on Ungael) isn't stuck. */
    @Test
    fun GameTestState.`an older save still at 10 on ungael can leave and unlocks the trip next time (stage set by hand)`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                with(Ds2Prerequisites) { ds2Prerequisites() }
                setVarbit("ds2", DragonSlayerII.KEYS)
                setVarbit("ds2_frem", Ds2Ungael.TALKED)
                standAt(BY_BOAT_UNGAEL, teleport = true)
                locOp("ungael_boat", "Travel", near = BOAT_UNGAEL, radius = 1, from = BY_BOAT_UNGAEL)
                expectNear(TORFINN_RELLEKKA, radius = 2)
                expectVarbit("ds2_frem", Ds2Ungael.TALKED)
                talk("torfinn_no_travel", at = TORFINN_RELLEKKA, options = listOf("I'm ready."))
                expectNear(TORFINN_UNGAEL, radius = 2)
                expectVarbit("ds2_frem", 20)
            }
        )

    /** Transcript:Torfinn before Dragon Slayer II: a greeting only, by The Fremennik Trials. */
    @Test
    fun GameTestState.`a player without the quest gets a greeting and no trip`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                standAt(BY_TORFINN_RELLEKKA, teleport = true)
                talk("torfinn_no_travel", at = TORFINN_RELLEKKA)
                expectHeard("Watch yourself, outerlander.")
                expectNear(BY_TORFINN_RELLEKKA, radius = 1)
                completeOtherQuest(FREMENNIK_TRIALS)
                talk("torfinn_no_travel", at = TORFINN_RELLEKKA)
                expectHeard("Good day to you")
                expectNotHeard("[Fremennik name]")
                expectNear(BY_TORFINN_RELLEKKA, radius = 1)
            }
        )

    /** What the client offers at `ds2_frem` 0, 10, 20, 30 and 40: no way over before the first trip. */
    @Test
    fun GameTestState.`rellekka offers no trip until the first one is made (stage set by hand)`() =
        runInjectedGameTest(Deps::class, null, Ds2Ungael::class) { deps ->
            val frem = cacheTypes.varbits.types.values.first { it.internalName == "ds2_frem" }
            val torfinn = cacheTypes.npcs.values.first { it.internalName == "torfinn_rellekka" }
            val boat = findLocTypes { it.internalName == "fremennik_boat_ungael" }.first()
            // Not placed: test worlds share the booted map's collision, so a placed boat would block
            // the dock for the landing test below.
            val entity = LocEntity(boat.id, LocShape.CentrepieceStraight.id, LocAngle.South.id)
            val placed = BoundLocInfo(LocInfo(LocLayerConstants.of(entity.shape), BOAT_RELLEKKA, entity), boat)
            for ((value, offered) in listOf(0 to false, 10 to false, 20 to true, 30 to true, 40 to true)) {
                VarPlayerIntMapSetter.set(player, frem, value)
                val npcOps = (deps.npcs.multiNpc(torfinn, player.vars) ?: torfinn).op.toList()
                val shown = deps.locs.multiLoc(placed, boat, player.vars)?.let { locTypes[it] } ?: boat
                assertEquals(offered, "Ungael" in npcOps, "Torfinn's Ungael option at ds2_frem $value: $npcOps")
                assertEquals(offered, "Travel" in shown.op.toList(), "the boat's Travel at ds2_frem $value: ${shown.op.toList()}")
            }
        }

    @Test
    fun GameTestState.`every landing on the way to vorkath is walkable on the real map`() =
        runAdvancedGameTest { advanced ->
            val real = advanced.readOnly.collision
            val blocked = listOf(CHUNKS_SOUTH, CHUNKS_NORTH, Ds2Ungael.ARRIVAL, Ds2Ungael.RELLEKKA).filterNot { walkable(real, it) }
            check(blocked.isEmpty()) { "landings blocked or unloaded: $blocked" }
        }

    private fun walkable(map: CollisionFlagMap, c: CoordGrid): Boolean =
        map.isZoneAllocated(c.x, c.z, c.level) && map[c.x, c.z, c.level] and BLOCKING == 0

    private fun PlaythroughBuilder.afterTheQuest() {
        with(Ds2Prerequisites) { ds2Prerequisites() }
        setVarbit("ds2", DragonSlayerII.COMPLETE)
        setVarbit("ds2_frem", FREM_AFTER_QUEST)
    }

    private companion object {
        val SCRIPTS =
            arrayOf<KClass<out PluginScript>>(
                DragonSlayerII::class,
                Ds2Ungael::class,
                TempSpawnsScript::class,
                NpcHitScript::class,
                NpcDeathScript::class,
                TransportFallback::class,
                // The ice chunks' Climb-over.
                GenericObstacles::class,
            )

        /** `ds2_frem` once the mithril door is open (Quest Helper openedMithrilDoor): its last value. */
        const val FREM_AFTER_QUEST = 40

        val TORFINN_RELLEKKA = CoordGrid(2641, 3697, 0) // Wiki
        val BY_TORFINN_RELLEKKA = CoordGrid(2640, 3697, 0)
        val TORFINN_UNGAEL = CoordGrid(2278, 4034, 0) // Wiki
        val BY_TORFINN_UNGAEL = CoordGrid(2278, 4035, 0)

        /** The map's boats, and Shortest Path's tiles beside them (boats.tsv "Rellekka, Ungael"). */
        val BOAT_RELLEKKA = CoordGrid(2638, 3696, 0)
        val BY_BOAT_RELLEKKA = CoordGrid(2640, 3697, 0)
        val BOAT_UNGAEL = CoordGrid(2275, 4032, 0)
        val BY_BOAT_UNGAEL = CoordGrid(2277, 4034, 0)

        /** Wiki "Ice chunks (Vorkath)" pin, and the corridor's tiles either side of it. */
        val CHUNKS = CoordGrid(2272, 4053, 0)
        val CHUNKS_SOUTH = CoordGrid(2272, 4052, 0)
        val CHUNKS_NORTH = CoordGrid(2272, 4054, 0)

        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
