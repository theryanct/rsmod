package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.hauntedmine.HauntedMine.Companion.HAUNTED_MINE
import org.rsmod.content.quests.tarnslair.TarnsLair
import org.rsmod.content.quests.tarnslair.TarnsLair.Companion.TARNS_LAIR
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid

/**
 * The Lair of Tarn Razorlor (miniquest), as the Wiki's walkthrough: in through the Haunted Mine's
 * lair door, a passageway pair, Tarn's door (Slayer 40), the mutant then the ghost, his north door
 * and the diary. Not driven: the full route through the lair (the player is put at Tarn's door,
 * as the slayer ring's teleport does); one passageway pair stands for the rest.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TarnsLairPlaythroughTest {
    @Test
    fun GameTestState.`lair of tarn razorlor playthrough`() =
        runPlaythrough(
            // TempSpawnsScript: the mutant's / ghost's onKilled (without it the ghost never comes).
            playthrough(TARNS_LAIR, TarnsLair::class, TempSpawnsScript::class) {
                expectLoginRelocation(
                    3176..3196,
                    4611..4626,
                    TarnsLair.OUTSIDE_TARN,
                    "a logout ends Tarn's fight: back in at his door",
                    level = 0,
                )
                completeOtherQuest(HAUNTED_MINE)

                // Into the lair through the Haunted Mine's door.
                standAt(TarnsLair.MINE_EXIT, teleport = true)
                locOp("lotr_entrance_door", "Enter", near = ENTRANCE, radius = 1)
                expectNear(TarnsLair.LAIR_ARRIVAL, radius = 2)

                // A numbered passageway pair: 19a (L0) up to 19b's side (L1).
                standAt(DOOR_19A.translate(0, -1), teleport = true)
                locOp("lotr_ruins_door_19a", "Enter", near = DOOR_19A, radius = 1)
                expectNear(CoordGrid(3195, 4575, 1), radius = 2)

                // Tarn's fight at the Wiki's levels ("Lair of Tarn Razorlor": recommended Combat 50, "fairly easy with
                // high level combat stats (60+)"): his magic reaches a player who isn't beside him.
                for (stat in listOf("attack", "strength", "defence", "hitpoints")) setLevel(stat, 60)
                // Tarn's door: the Wiki's aura below Slayer 40.
                setLevel("slayer", 39)
                standAt(TarnsLair.OUTSIDE_TARN, teleport = true)
                locOp("lotr_ruins_door_30", "Enter", near = DOOR_30, radius = 1, expectDialogue = true)
                expectNear(TarnsLair.OUTSIDE_TARN, radius = 1)
                expectState(0)

                setLevel("slayer", 40)
                // Auto Retaliate off through the door (a player's own setting, kept over the runner's mid-quest relog
                // like any saved varp): a step ends when the player has been idle for 2 ticks, and Tarn's first cast
                // can land inside those 2 ticks. Retaliating then holds the step as an unarmed fight with Tarn and
                // both dogs for up to 300 ticks (strict 52364679688: died in the relog's redo of this door). On again
                // before the kill step, which is no fight: killSpawned queues one killing hit. A real fight with him is
                // TarnFightTest's.
                setVarp("option_nodef", 1)
                locOp("lotr_ruins_door_30", "Enter", near = DOOR_30, radius = 1, expectDialogue = true)
                expectState(TarnsLair.ENTERED)
                setVarp("option_nodef", 0)
                killSpawned("lotr_tran_razorlor_mutant", near = TarnsLair.TARN_AT)
                // CI 48171247793: no ghost anywhere near after re-entering. Is it there at the kill?
                expectNpc("lotr_tran_razorlor_ghost", near = TarnsLair.TARN_AT, radius = 40)
                // The runner's mid-quest relog ends the fight (a logout puts you back at his door) and
                // redoes the door: back in, the slain mutant's ghost is waiting (tarn_mutant_slain).
                // It chases the player across his room, so look room-wide.
                standAt(TarnsLair.OUTSIDE_TARN, teleport = true)
                locOp("lotr_ruins_door_30", "Enter", near = DOOR_30, radius = 1)
                // CI 48168703750: no ghost within 12. Where is the player, and is the ghost anywhere?
                expectNear(TarnsLair.TARN_AT, radius = ROOM_RADIUS)
                expectNpc("lotr_tran_razorlor_ghost", near = TarnsLair.TARN_AT, radius = 40)
                killSpawned(
                    "lotr_tran_razorlor_ghost",
                    near = TarnsLair.TARN_AT,
                    radius = ROOM_RADIUS,
                    mes = "Killing Tarn Razorlor has greatly improved your Slayer knowledge.",
                )
                expectState(TarnsLair.KILLED)

                // North to the diary.
                standAt(TRAN_DOOR.translate(0, -1), teleport = true)
                locOp("lotr_ruins_tran_door_closed", "Enter", near = TRAN_DOOR, radius = 1)
                pickUp("lotr_diary", near = TarnsLair.DIARY_AT)
                expectComplete()
                expectCarrying("lotr_diary")

                // The diary on a salve amulet: salve amulet(e).
                give("crystalshard_necklace")
                useOnHeld("lotr_diary", "crystalshard_necklace")
                expectCarrying("lotr_crystalshard_necklace_upgrade")
                expectCarrying("lotr_diary")
            }
        )

    @Test
    fun GameTestState.`odovacar banks for 100 coins`() =
        runPlaythrough(
            playthrough(TARNS_LAIR, TarnsLair::class) {
                give("coins", 150)
                standAt(TarnsLair.ODOVACAR_AT.translate(0, -1), teleport = true)
                npcOp("lotr_banker", "Bank", at = TarnsLair.ODOVACAR_AT, expectDialogue = false)
                // The fee is the evidence: the runner closes idle modals between steps, so the bank
                // window itself is gone by the next step (CI 48135456339).
                expectCarrying("coins", 50)
            }
        )

    @Test
    fun GameTestState.`a floor spike hits until searched`() =
        runPlaythrough(
            // PlayerHitScript: the runner only loads npc hits; without it a queued hit on the player is
            // consumed with no damage (as ContactPlaythroughTest's traps).
            playthrough(TARNS_LAIR, TarnsLair::class, PlayerHitScript::class) {
                var before = 0
                // The test player starts at 1 hp (CI 48135456339: "hp 1, was 1").
                setLevel("hitpoints", 99)
                standAt(SPIKE.translate(-1, 0), teleport = true)
                locOp("lotr_trap_floor_spike", "Search", near = SPIKE, radius = 0)
                standAt(SPIKE, teleport = true)
                idle(3)
                server("a searched spike doesn't fire") { player -> before = player.hitpoints }
                standAt(UNSEARCHED.translate(-1, 0), teleport = true)
                idle(2)
                var slot = -1
                server("slot before the spike") { player -> slot = player.slotId }
                // Control (CI 48161766506: no relog, empty queue, hp unchanged): does a plain queued
                // hit land here at all? Then the spike's own queue right after it fires.
                var control = ""
                server("control hit") { player ->
                    control = "infiniteHealth=${player.isFeatureOn(Feature.InfiniteHealth)}; "
                    player.setFeature(Feature.InfiniteHealth, false)
                    player.queueHit(delay = 1, type = HitType.Typeless, damage = 5)
                }
                idle(2)
                server("control hp") { player -> control += "control hp ${player.hitpoints} (was $before)"; before = player.hitpoints }
                standAt(UNSEARCHED, teleport = true)
                server("spike queue") { player -> control += "; queue on arrival ${player.queueList}" }
                // Per tick: hp@slot (a changed slot = a relog dropped the queued hit). CI 48154263756
                // saw the trap message but no damage.
                val seen = mutableListOf<String>()
                repeat(4) {
                    idle(1)
                    server("spike tick") { player -> seen += "${player.hitpoints}@${player.slotId}" }
                }
                expectMessage("You step on a floor spike trap!")
                server("an armed spike hits 7-8") { player ->
                    assertTrue(player.hitpoints in before - 8..before - 7) {
                        "hp ${player.hitpoints}, was $before; slot before $slot, per tick $seen; queues=${player.queueList}; $control"
                    }
                }
            }
        )

    private companion object {
        /** Tarn's room is 21x16 (TarnsLair ROOM_X/ROOM_Z) around TARN_AT. */
        const val ROOM_RADIUS = 12
        val ENTRANCE = CoordGrid(3424, 9661, 0)
        val DOOR_19A = CoordGrid(3195, 4571, 0)
        val DOOR_30 = CoordGrid(3185, 4602, 0)
        val TRAN_DOOR = CoordGrid(3186, 4627, 0)
        /** Two lair floor spikes (L0; TarnLairData's rows, which are internal to main). */
        val SPIKE = CoordGrid(3141, 4555, 0)
        val UNSEARCHED = CoordGrid(3143, 4594, 0)
    }
}
