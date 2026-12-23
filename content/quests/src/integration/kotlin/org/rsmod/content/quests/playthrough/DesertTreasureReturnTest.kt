package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.invs
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.KandarinHardScript
import org.rsmod.content.quests.deserttreasure.DesertTreasure
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.DESERT_TREASURE
import org.rsmod.content.quests.deserttreasure.DesertTreasureBlood
import org.rsmod.content.quests.deserttreasure.DesertTreasureIce
import org.rsmod.content.quests.deserttreasure.DesertTreasurePyramid
import org.rsmod.content.quests.deserttreasure.DesertTreasureShadow
import org.rsmod.content.quests.deserttreasure.DesertTreasureSmoke
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Desert Treasure I: coming back after a lost fight or a lost diamond (backlog #1279). Each way back
 * is the OSRS Wiki's ("Desert Treasure I"), quoted at its test.
 *
 * The player goes back in as in the game: down the Shadow Dungeon's ladder ([climbDown], the diary
 * script's real one), or by logging in down there.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DesertTreasureReturnTest {
    private fun GameTestState.run(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(DESERT_TREASURE, *SCRIPTS) {
                forceState(DesertTreasure.FIND_DIAMONDS)
                block()
            }
        )

    /* Damis's second form */

    /** The plain redo: die to him, come back after he is gone, beat the first form again. */
    @Test
    fun GameTestState.`beating damis's first form again after a death brings the second one back`() = run {
        firstFormDown()
        die()
        waitOutSecondForm()
        standAt(BY_DAMIS, teleport = true)
        kill("fd_damis_normal", at = DAMIS)
        expectNpc("fd_damis_tougher", near = DAMIS)
        beatSecondForm()
    }

    /** "When you return, you will only have to defeat his second form." */
    @Test
    fun GameTestState.`after a death only damis's second form is left to beat`() = run {
        firstFormDown()
        die()
        waitOutSecondForm()
        climbDown()
        beatSecondForm()
    }

    @Test
    fun GameTestState.`after leaving damis's second form is still there to beat`() = run {
        firstFormDown()
        standAt(AWAY, teleport = true)
        waitOutSecondForm()
        climbDown()
        beatSecondForm()
    }

    @Test
    fun GameTestState.`after a logout and a server restart damis's second form comes back`() = run {
        firstFormDown()
        standAt(AWAY, teleport = true)
        waitOutSecondForm()
        relogHere(restart = true)
        expectNpc("fd_damis_tougher", near = DAMIS, radius = LAIR, present = false)
        climbDown()
        beatSecondForm()
    }

    /** Logged out in his lair: no ladder on the way back, so the login itself brings him back. */
    @Test
    fun GameTestState.`logging in inside the lair brings damis's second form back`() = run {
        firstFormDown()
        waitOutSecondForm()
        relogHere(restart = true)
        expectNear(BY_DAMIS)
        beatSecondForm()
    }

    @Test
    fun GameTestState.`logging in inside the lair brings a lost shadow diamond back`() = run {
        damisDead()
        standAt(BY_DAMIS, teleport = true)
        expectNotOnFloor("fd_dark_diamond", near = DAMIS)
        relogHere(restart = true)
        pickUp("fd_dark_diamond", near = DAMIS, placeIfMissing = false)
        expectCarrying("fd_dark_diamond")
    }

    /** Back before he is gone: the same one, not a second one beside him (a relog in between too). */
    @Test
    fun GameTestState.`coming back early finds one second form, not two`() = run {
        firstFormDown()
        relogHere(restart = false)
        climbDown()
        beatSecondForm()
        expectNpc("fd_damis_tougher", near = DAMIS, radius = LAIR, present = false)
    }

    /** He still stands, but not for long: coming back gives the time for the walk again. */
    @Test
    fun GameTestState.`coming back late leaves the time to walk to damis's second form`() = run {
        firstFormDown()
        idle(LATE_TICKS)
        climbDown()
        idle(WALK_TICKS)
        beatSecondForm()
    }

    /** The same shortly before the end of the longer time a login in the dungeon gave him. */
    @Test
    fun GameTestState.`coming back late after a login there leaves the time to walk too`() = run {
        firstFormDown()
        relogHere(restart = false)
        standAt(AWAY, teleport = true)
        idle(LATE_RETURN_TICKS)
        expectNpc("fd_damis_tougher", near = DAMIS)
        climbDown()
        idle(WALK_TICKS)
        beatSecondForm()
    }

    /** "You must have the ring of visibility equipped or he will not appear." */
    @Test
    fun GameTestState.`without the ring damis does not come back`() = run {
        firstFormDown()
        waitOutSecondForm()
        unequip("fd_ring_visibility")
        relogHere(restart = true)
        expectNpc("fd_damis_tougher", near = DAMIS, radius = LAIR, present = false)
    }

    /* The Diamond of Shadow: "will make the diamond reappear on the ground" */

    @Test
    fun GameTestState.`a lost shadow diamond lies in the lair again, once`() = run {
        damisDead()
        climbDown()
        climbDown()
        pickUp("fd_dark_diamond", near = DAMIS, placeIfMissing = false)
        expectCarrying("fd_dark_diamond")
        expectNotOnFloor("fd_dark_diamond", near = DAMIS)
        climbDown()
        expectNotOnFloor("fd_dark_diamond", near = DAMIS)
    }

    @Test
    fun GameTestState.`a shadow diamond left on the ground too long comes back`() = run {
        damisDead()
        climbDown()
        idle(GROUND_TICKS)
        expectNotOnFloor("fd_dark_diamond", near = DAMIS)
        climbDown()
        pickUp("fd_dark_diamond", near = DAMIS, placeIfMissing = false)
        expectCarrying("fd_dark_diamond")
    }

    /** Dropped elsewhere and still there: it moves to the lair, there is never a second one. */
    @Test
    fun GameTestState.`a shadow diamond dropped outside the lair moves there`() = run {
        damisDead()
        give("fd_dark_diamond")
        standAt(KandarinHardScript.SHADOW_SURFACE_LANDING, teleport = true)
        heldOp("fd_dark_diamond", "Drop")
        climbDown()
        pickUp("fd_dark_diamond", near = DAMIS, placeIfMissing = false)
        expectCarrying("fd_dark_diamond")
        expectNotOnFloor("fd_dark_diamond", near = KandarinHardScript.SHADOW_SURFACE_LANDING)
    }

    /** The same once everyone can see it (100 ticks): it is still the player's own. */
    @Test
    fun GameTestState.`a shadow diamond others can see still moves to the lair`() = run {
        damisDead()
        give("fd_dark_diamond")
        standAt(KandarinHardScript.SHADOW_SURFACE_LANDING, teleport = true)
        heldOp("fd_dark_diamond", "Drop")
        idle(REVEAL_TICKS)
        climbDown()
        pickUp("fd_dark_diamond", near = DAMIS, placeIfMissing = false)
        expectCarrying("fd_dark_diamond")
        expectNotOnFloor("fd_dark_diamond", near = KandarinHardScript.SHADOW_SURFACE_LANDING)
    }

    @Test
    fun GameTestState.`with a full inventory the shadow diamond waits on the ground`() = run {
        damisDead()
        give("bones", 28)
        climbDown()
        server("room for one") { it.inv[0] = null }
        pickUp("fd_dark_diamond", near = DAMIS, placeIfMissing = false)
        expectCarrying("fd_dark_diamond")
        expectNotOnFloor("fd_dark_diamond", near = DAMIS)
    }

    @Test
    fun GameTestState.`no second shadow diamond while one is banked`() = run {
        damisDead()
        server("the diamond in the bank") { player ->
            val bank = player.invMap.getOrPut(cacheTypes.invs[invs.bank])
            bank[0] = InvObj(cacheTypes.objs.getValue(PlaythroughNames.obj("fd_dark_diamond")), 1)
        }
        climbDown()
        expectNotOnFloor("fd_dark_diamond", near = DAMIS)
    }

    @Test
    fun GameTestState.`no second shadow diamond once it is on its obelisk`() = run {
        damisDead()
        setVarbit("fd_column_shadow", 1)
        climbDown()
        expectNotOnFloor("fd_dark_diamond", near = DAMIS)
    }

    /** The ladder down needs the ring: "If you ever lose it, you can obtain another one from Rasolo." */
    @Test
    fun GameTestState.`rasolo replaces a lost ring while the diamond is still to be fetched`() = run {
        setVarbit("fd_shadowwarrior_quest", DesertTreasureShadow.KILLED)
        talk("shadow_warrior_rasool", at = RASOLO)
        expectCarrying("fd_ring_visibility")
    }

    /** The diamond fetched, the ring lost: the old talk gate (diamond safe) left no way back for it. */
    @Test
    fun GameTestState.`rasolo replaces a lost ring once the shadow diamond is safe`() = run {
        setVarbit("fd_shadowwarrior_quest", DesertTreasureShadow.KILLED)
        setVarbit("fd_column_shadow", 1)
        talk("shadow_warrior_rasool", at = RASOLO)
        expectCarrying("fd_ring_visibility")
    }

    /** After Desert Treasure I (Curse of the Empty Lord and the Kandarin hard diary still need it). */
    @Test
    fun GameTestState.`rasolo replaces a lost ring after the quest, only one`() = run {
        setVarbit("fd_shadowwarrior_quest", DesertTreasureShadow.KILLED)
        setVarbit("fd_column_shadow", 1)
        forceState(DesertTreasure.COMPLETE)
        talk("shadow_warrior_rasool", at = RASOLO)
        expectCarrying("fd_ring_visibility")
        // With the ring held he has no quest talk left: whatever he says, no second ring.
        npcOp("shadow_warrior_rasool", "Talk-to", at = RASOLO, expectDialogue = false)
        server("only one ring") { player ->
            val ring = cacheTypes.objs.getValue(PlaythroughNames.obj("fd_ring_visibility"))
            check(player.inv.count(ring) == 1) { "Rasolo gave a second ring: ${player.inv.count(ring)}" }
        }
    }

    @Test
    fun GameTestState.`no ring from rasolo while one is banked`() = run {
        setVarbit("fd_shadowwarrior_quest", DesertTreasureShadow.KILLED)
        setVarbit("fd_column_shadow", 1)
        forceState(DesertTreasure.COMPLETE)
        server("the ring in the bank") { player ->
            val bank = player.invMap.getOrPut(cacheTypes.invs[invs.bank])
            bank[0] = InvObj(cacheTypes.objs.getValue(PlaythroughNames.obj("fd_ring_visibility")), 1)
        }
        npcOp("shadow_warrior_rasool", "Talk-to", at = RASOLO, expectDialogue = false)
        expectNotCarrying("fd_ring_visibility")
    }

    /** A ring never earned (shadow below RING) is not handed out after the quest. */
    @Test
    fun GameTestState.`no ring from rasolo without having earned one`() = run {
        forceState(DesertTreasure.COMPLETE)
        npcOp("shadow_warrior_rasool", "Talk-to", at = RASOLO, expectDialogue = false)
        expectNotCarrying("fd_ring_visibility")
    }

    /* The other three diamonds */

    /** "If lost, it will reappear in the chamber [...] when the player walks through the gate." */
    @Test
    fun GameTestState.`a lost smoke diamond comes back behind fareed's gate`() = run {
        setVarbit("fd_firewargate", 1)
        setVarbit("fd_killed_firewarrior", 1)
        standAt(FAREED_GATE.translate(-1, 0), teleport = true)
        locOp("fd_fw_metalgateclosed_r", "Open", near = FAREED_GATE, expectDialogue = true)
        expectCarrying("fd_diamond_fire")
    }

    /** "If you lose the diamond, reclaim it from Malak. You will not have to fight Dessous again." */
    @Test
    fun GameTestState.`malak gives a lost blood diamond again`() = run {
        setVarbit("fdvw_subquest", DesertTreasureBlood.DIAMOND)
        talk("fourdiamonds_vampire_lord", at = MALAK)
        expectCarrying("fd_blood_diamond")
    }

    /** "If lost, talk to the Troll child to receive another. Kamil will not have to be fought again." */
    @Test
    fun GameTestState.`the troll child gives a lost ice diamond again`() = run {
        setVarbit("fd_icewarrior_subquest", DesertTreasureIce.DIAMOND)
        talk("fourdiamonds_troll_child_crying", at = TROLL_CHILD)
        expectCarrying("fd_icediamond")
    }

    /** Dessous is gone after a lost fight too: a newly filled pot calls him out again. */
    @Test
    fun GameTestState.`dessous can be called out again after he is gone`() = run {
        setVarbit("fdvw_subquest", DesertTreasureBlood.ASKED)
        give("fd_silver_pot_blood_garlic_spiced_blessed")
        pourPot()
        expectNpc("blooddiamond_vampirewarrior", near = TOMB)
        die()
        idle(SPAWN_TICKS)
        expectNpc("blooddiamond_vampirewarrior", near = TOMB, radius = LAIR, present = false)
        expectCarrying("fd_silver_pot_blessed")
        talk("fourdiamonds_vampire_lord", at = MALAK)
        expectCarrying("fd_silver_pot_blood_blessed")
        give("fd_crushed_garlic")
        give("spicespot")
        useOnHeld("fd_crushed_garlic", "fd_silver_pot_blood_blessed", expectDialogue = true)
        useOnHeld("spicespot", "fd_silver_pot_blood_garlic_blessed", expectDialogue = true)
        pourPot()
        killSpawned("blooddiamond_vampirewarrior", near = TOMB)
        expectVarbit("fdvw_subquest", DesertTreasureBlood.DESSOUS_DEAD)
    }

    /* Steps */

    private fun PlaythroughBuilder.firstFormDown() {
        setVarbit("fd_shadowwarrior_quest", DesertTreasureShadow.RING)
        give("fd_ring_visibility")
        wear("fd_ring_visibility")
        standAt(BY_DAMIS, teleport = true)
        kill("fd_damis_normal", at = DAMIS)
        expectVarbit("fd_shadowwarrior_quest", DesertTreasureShadow.FIRST_FORM_DOWN)
        expectNpc("fd_damis_tougher", near = DAMIS)
    }

    private fun PlaythroughBuilder.damisDead() {
        setVarbit("fd_shadowwarrior_quest", DesertTreasureShadow.KILLED)
        give("fd_ring_visibility")
        wear("fd_ring_visibility")
    }

    /** The runner relogs by itself once he rises: a login in the dungeon, so he has [GROUND_TICKS]. */
    private fun PlaythroughBuilder.waitOutSecondForm() {
        idle(GROUND_TICKS)
        expectNpc("fd_damis_tougher", near = DAMIS, radius = LAIR, present = false)
        expectVarbit("fd_shadowwarrior_quest", DesertTreasureShadow.FIRST_FORM_DOWN)
    }

    private fun PlaythroughBuilder.beatSecondForm() {
        killSpawned("fd_damis_tougher", near = DAMIS)
        expectVarbit("fd_shadowwarrior_quest", DesertTreasureShadow.KILLED)
        expectCarrying("fd_dark_diamond")
    }

    private fun PlaythroughBuilder.climbDown() {
        standAt(KandarinHardScript.SHADOW_SURFACE_LANDING, teleport = true)
        locOp("fd_shadow_ladder_there", "Climb-down", near = SHADOW_LADDER, radius = 2)
        idle(4)
        expectNear(KandarinHardScript.SHADOW_DUNGEON_LANDING, radius = 0)
        standAt(BY_DAMIS, teleport = true)
    }

    private fun PlaythroughBuilder.pourPot() {
        useOnLoc(
            "fd_silver_pot_blood_garlic_spiced_blessed",
            "vampire_big_grave_noblood",
            near = TOMB,
            expectDialogue = true,
        )
    }

    /** A real death (PlayerDeathScript): a lethal hit, the death's delays, the respawn in Lumbridge. */
    private fun PlaythroughBuilder.die() {
        server("a lethal hit") { player ->
            player.setFeature(Feature.InfiniteHealth, false)
            player.queueHit(delay = 1, type = HitType.Typeless, damage = 200)
        }
        idle(15)
        server("dead and respawned") { player ->
            assertEquals(0, player.coords.level)
            assertTrue(
                player.coords.x in RESPAWN.x - 2..RESPAWN.x + 2 && player.coords.z in RESPAWN.z - 2..RESPAWN.z + 2,
                "respawned near $RESPAWN, at ${player.coords}",
            )
            player.setFeature(Feature.InfiniteHealth, true)
        }
    }

    private companion object {
        val SCRIPTS =
            arrayOf<KClass<out PluginScript>>(
                DesertTreasure::class,
                DesertTreasureSmoke::class,
                DesertTreasureShadow::class,
                DesertTreasureBlood::class,
                DesertTreasureIce::class,
                DesertTreasurePyramid::class,
                KandarinHardScript::class,
                PlayerHitScript::class,
                PlayerDeathScript::class,
            )

        val SHADOW_LADDER = CoordGrid(2547, 3421, 0)
        val DAMIS = CoordGrid(2745, 5115, 0)
        val BY_DAMIS = CoordGrid(2742, 5115, 0)
        /** Covers his lair, for "he is nowhere here". */
        const val LAIR = 60
        /** Past the 500 ticks Dessous stays. */
        const val SPAWN_TICKS = 510
        /** Shortly before the 500 ticks he stays after his first form are over. */
        const val LATE_TICKS = 450
        /** Shortly before the 1000 ticks he stays after a return are over. */
        const val LATE_RETURN_TICKS = 900
        /** Longer than the way from the ladder to him (263 steps, about 132 ticks running). */
        const val WALK_TICKS = 200
        /** Past the 100 ticks a dropped item is its owner's alone to see (a drop stays 200). */
        const val REVEAL_TICKS = 110
        /** Past the 1000 ticks the second form or the diamond stays after a return. */
        const val GROUND_TICKS = 1010

        val AWAY = CoordGrid(2531, 3424, 0)
        /** PlayerDeath's default respawn (0_50_50_21_18). */
        val RESPAWN = CoordGrid(3221, 3218, 0)
        val RASOLO = CoordGrid(2531, 3420, 0)
        val FAREED_GATE = CoordGrid(3305, 9376, 0)
        val MALAK = CoordGrid(3496, 3479, 0)
        val TROLL_CHILD = CoordGrid(2835, 3740, 0)
        val TOMB = CoordGrid(3570, 3402, 0)
    }
}
