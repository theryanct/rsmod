package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.framework.blocks.QuestDropsScript
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.runemysteries.RuneMysteries.Companion.RUNE_MYSTERIES
import org.rsmod.content.quests.whatliesbelow.WhatLiesBelow
import org.rsmod.content.quests.whatliesbelow.WhatLiesBelow.Companion.WHAT_LIES_BELOW
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * What Lies Below, one step per OSRS Wiki Quick guide step, from state 0 to complete through the
 * real ops: Rat Burgiss, five outlaws west of the Grand Exchange (each drops one of Rat's papers,
 * QUEST BLOCK 6), the pages into the folder, Rat, Surok Magis (turned down once, then "Go on,
 * then!"), the safe route to the Chaos Altar (Anna Jones' pickaxe, the statue of Saradomin, the
 * Tunnel of Chaos portal), the wand infused with 15 chaos runes, Surok with the wand and a bowl,
 * Rat with Surok's letter, Zaff, the fight with King Roald and the beacon ring, and Rat. Every Quest
 * Helper value the quest writes is asserted in order (10, 25, 30, 50, 55, 60, 80, 110, 115, 120,
 * 110, 115, 140, then the end state 150), with a relog after each stage. 5, 20, 40-46, 61, 70-72
 * and 81 are never written (the quest's documented simplifications).
 *
 * The fight (King Roald is a QUEST BLOCK 2 TempSpawn, key "wlb_king"): the ring operated too soon
 * (120, Zaff sets it back to 110); then a MID-FIGHT relog while the king is up: the logout
 * despawns him, Surok's "Bring it on!" restarts the fight, and the ring finds the NEW king (the
 * regression test for the orphaned-king bug, where a Player-keyed map lost him after a relog).
 * The king is beaten down by one server-side hit (combat is not under test; his hits stop at 1
 * hitpoint, so it leaves him at 1).
 *
 * The Chaos Altar's own exit goes to the Wilderness (the quest's shortcut is one way): the way back
 * is a Varrock teleport, as the Wiki advises. Items from outside the quest are given: 15 chaos
 * runes and a bowl.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WhatLiesBelowPlaythroughTest {
    /** The booted scope (set by the setup): reaches the king for the server-side hit. */
    private var scope: GameTestScope? = null

    /** Baby implings within [IMPLING_RADIUS] of [player]. */
    private fun implingsNear(player: Player): Set<Npc> {
        val s = scope ?: error("no scope")
        val id = PlaythroughNames.npc(BABY_IMPLING)
        return s.npcRepo
            .findAll(ZoneKey.from(player.coords), KING_ZONES)
            .filter { it.type.id == id && it.coords.chebyshevDistance(player.coords) <= IMPLING_RADIUS }
            .toSet()
    }

    @Test
    fun GameTestState.`what lies below full playthrough`() =
        runPlaythrough(
            playthrough(WHAT_LIES_BELOW, WhatLiesBelow::class, TempSpawnsScript::class, QuestDropsScript::class, LoginImplingScript::class) {
                requirements()
                // The safe route's statue (not a quest requirement) and the fight.
                setLevel("mining", MINING)
                setLevel("hitpoints", 99)

                // Rat Burgiss at the crossroads south of Varrock: the empty folder.
                talk("surok_rat", at = RAT, options = listOf("Shall I get them back for you?", "Yes."))
                expectState(WhatLiesBelow.STARTED)
                expectCarrying("surok_rat_emptyfolder")
                relog()
                // Five outlaws, five papers; each page into the folder.
                repeat(PAGES) { page ->
                    npcKilled("surok_outlaw1", at = OUTLAW)
                    pickUp("surok_paper", near = OUTLAW)
                    val folder = if (page == 0) "surok_rat_emptyfolder" else "surok_rat_halffolder"
                    useOnHeld("surok_paper", folder, expectDialogue = true)
                    expectVarbit("surok_foldercheck", page + 1)
                }
                expectCarrying("surok_rat_fullfolder")
                expectNotCarrying("surok_paper")
                expectState(WhatLiesBelow.STARTED)
                relog()
                // Back to Rat: the letter for Surok.
                talk("surok_rat", at = RAT)
                expectState(WhatLiesBelow.LETTER)
                expectCarrying("surok_letter1")
                relog()

                // Surok Magis in the Varrock Palace library: the letter, his offer turned down...
                talk("surok_surok_type1", at = SUROK, options = listOf("No thanks. I have other things to do for now!"))
                expectState(WhatLiesBelow.LETTER_GIVEN)
                expectNotCarrying("surok_letter1")
                relog()
                // ...then taken: the wand and Sin'keth's diary.
                talk("surok_surok_type1", at = SUROK, options = listOf("Go on, then!"))
                expectState(WhatLiesBelow.WAND)
                expectCarrying("surok_metalwand")
                expectCarrying("surok_diary")
                relog()

                // The safe route: Anna Jones' pickaxe, the statue, the Tunnel of Chaos portal.
                talk("surok_annajones", at = ANNA, options = listOf("Sorry, who are you?", "Okay, I'd better go."))
                expectCarrying("bronze_pickaxe")
                locOp("surok_statuebase1", "Excavate", near = STATUE, radius = 0, expectDialogue = true)
                expectVarbit("surok_tunnelcheck", 1)
                locOp("surok_statuebase2", "Enter", near = STATUE, radius = 0)
                expectNear(TUNNEL_START, radius = 3)
                locOp("surok_entrance_portal", "Use", near = TUNNEL_PORTAL, radius = 0)
                expectVarbit("surok_portal", 1)
                expectNear(CHAOS_ALTAR_SIDE, radius = 5)
                // The wand on the Chaos Altar with 15 chaos runes.
                give("chaosrune", CHAOS_RUNES)
                useOnLoc("surok_metalwand", "chaos_altar", near = CHAOS_ALTAR, radius = 0, expectDialogue = true)
                expectState(WhatLiesBelow.INFUSED)
                expectCarrying("surok_glowingwand")
                expectNotCarrying("surok_metalwand")
                expectNotCarrying("chaosrune")
                relog()
                // A Varrock teleport back (the altar's own exit leads into the Wilderness).
                standAt(VARROCK_TELEPORT, teleport = true)
                // Surok: the infused wand and a bowl; his letter for Rat.
                give("bowl_empty")
                talk("surok_surok_type1", at = SUROK, options = listOf("I have the things you wanted!"))
                expectState(WhatLiesBelow.SUROK_LETTER)
                expectCarrying("surok_letter2")
                expectNotCarrying("surok_glowingwand")
                expectNotCarrying("bowl_empty")
                relog()
                // Rat reads Surok's letter: see Zaff.
                talk("surok_rat", at = RAT, options = listOf("Yes! I have a letter for you."))
                expectState(WhatLiesBelow.SEE_ZAFF)
                expectNotCarrying("surok_letter2")
                relog()
                // Zaff: the beacon ring and instructions; Surok now wears his Dagon'hai robes.
                talk("zaff", at = ZAFF, options = listOf("Rat Burgiss sent me!"))
                expectState(WhatLiesBelow.RING)
                expectCarrying("surok_ring")
                expectCarrying("surok_instructions")
                expectVarbit("surok_vis", 1)
                relog()

                // The arrest: King Roald attacks. The ring operated while he is still strong: Zaff
                // teleports you both out (120), and talking to him sets it back (110).
                bringItOn()
                heldOp("surok_ring", "Operate", expectDialogue = true)
                expectState(WhatLiesBelow.TOO_SOON)
                expectNpc(KING, near = KING_SPOT, present = false)
                relog()
                talk("zaff", at = ZAFF, options = listOf("Why did you teleport us?"))
                expectState(WhatLiesBelow.RING)
                relog()
                // The fight again, and a relog in the middle of it: the logout despawns the king
                // (TempSpawns), the stage stays FIGHT.
                bringItOn()
                relogHere(restart = false)
                expectState(WhatLiesBelow.FIGHT)
                expectNpc(KING, near = KING_SPOT, present = false)
                // backlog#1093: the runner's mid-relog after the next "Bring it on!" logs in again. A world
                // impling that turns up beside Surok at that login must not pass for the re-created king.
                server("an impling will turn up at the next login") {
                    LoginImplingScript.spawned = null
                    LoginImplingScript.armed = true
                }
                // Surok's "Bring it on!" restarts it with a new king; the ring finds him.
                bringItOn()
                // The repro precondition: that login placed its impling and it is still beside the player.
                // Without it this run would not test #1093 at all.
                server("the mid-relog login's impling is beside Surok") { player ->
                    val impling = LoginImplingScript.spawned
                    check(impling != null && impling in implingsNear(player)) {
                        "repro precondition: no impling from the mid-relog login (armed=${LoginImplingScript.armed}, spawned=$impling)"
                    }
                }
                idle(KING_WATCH_TICKS)
                expectNpc(KING, near = KING_SPOT)
                server("King Roald beaten down (combat is not under test)") { player ->
                    val s = scope ?: error("no scope")
                    val id = PlaythroughNames.npc(KING)
                    val king =
                        s.npcRepo.findAll(ZoneKey.from(player.coords), KING_ZONES).firstOrNull { it.type.id == id }
                            ?: error("no $KING near ${player.coords}")
                    with(s) { king.queueHit(player, 1, HitType.Typeless, BIG_HIT) }
                }
                idle(HIT_TICKS)
                server("King Roald is below 5 hitpoints") { player ->
                    val s = scope ?: error("no scope")
                    val id = PlaythroughNames.npc(KING)
                    val kings = s.npcRepo.findAll(ZoneKey.from(player.coords), KING_ZONES).filter { it.type.id == id }.toList()
                    val desc = kings.joinToString { "slot=${it.slotId} hp=${it.hitpoints} at=${it.coords} del=${it.lifecycleDelCycle} delayed=${it.isDelayed} visible=${it.isVisible} queues=${it.queueList} interaction=${it.interaction} face=${it.faceEntity}" }
                    check(kings.any { it.hitpoints < 5 }) { "kings: [$desc] player uid=${player.uid} slot=${player.slotId}" }
                }
                heldOp("surok_ring", "Operate", expectDialogue = true)
                expectState(WhatLiesBelow.DEFEATED)
                expectNpc(KING, near = KING_SPOT, present = false)
                relog()

                // Rat: the experience, the quest done.
                talk("surok_rat", at = RAT, options = listOf("Yes, give me the experience."))
                expectComplete()
                expectCarrying("surok_ring")
                relog()
                expectComplete()
            }
        ) {
            scope = this
        }

    /**
     * Requirements: Rat has no quest for you without Rune Mysteries, nor below 35 Runecraft; at 35
     * he starts it.
     */
    @Test
    fun GameTestState.`what lies below needs rune mysteries and 35 runecraft`() =
        runPlaythrough(
            playthrough(WHAT_LIES_BELOW, WhatLiesBelow::class, TempSpawnsScript::class, QuestDropsScript::class) {
                setLevel("runecrafting", RUNECRAFT)
                npcOp("surok_rat", "Talk-to", at = RAT, expectDialogue = false)
                expectState(0)
                completeOtherQuest(RUNE_MYSTERIES)
                setLevel("runecrafting", RUNECRAFT - 1)
                talk("surok_rat")
                expectState(0)
                expectNotCarrying("surok_rat_emptyfolder")
                setLevel("runecrafting", RUNECRAFT)
                talk("surok_rat", options = listOf("Shall I get them back for you?", "Yes."))
                expectState(WhatLiesBelow.STARTED)
            }
        )

    private fun PlaythroughBuilder.requirements() {
        completeOtherQuest(RUNE_MYSTERIES)
        setLevel("runecrafting", RUNECRAFT)
    }

    /** Surok in his robes: "Bring it on!" spawns this player's King Roald, who attacks. */
    private fun PlaythroughBuilder.bringItOn() {
        talk("surok_surok_type2", at = SUROK, options = listOf("Bring it on!"))
        expectState(WhatLiesBelow.FIGHT)
        expectNpc(KING, near = KING_SPOT)
    }

    /** Once [armed], the next login finds a temporary world impling beside the player (#1093 repro). */
    class LoginImplingScript
    @Inject
    constructor(private val npcTypes: NpcTypeList, private val npcRepo: NpcRepository) : PluginScript() {
        init {
            armed = false
            spawned = null
        }

        override fun ScriptContext.startup() {
            onPlayerLogin {
                if (armed) {
                    armed = false
                    val type = npcTypes.values.first { it.internalName == BABY_IMPLING }
                    spawned = Npc(type, player.coords).also { npcRepo.add(it, IMPLING_TICKS) }
                }
            }
        }

        companion object {
            @Volatile var armed: Boolean = false
            @Volatile var spawned: Npc? = null
        }
    }

    private companion object {
        const val RUNECRAFT = 35
        const val MINING = 42
        const val PAGES = 5
        const val CHAOS_RUNES = 15
        const val KING = "surok_king"
        const val KING_ZONES = 3
        const val BIG_HIT = 1000
        const val HIT_TICKS = 3
        /** A few ticks to watch the king. */
        const val KING_WATCH_TICKS = 5
        const val BABY_IMPLING = "ii_impling_type_1"
        /** As long as a world impling lives (Implings' WORLD_LIFETIME); it may wander a little. */
        const val IMPLING_TICKS = 500
        const val IMPLING_RADIUS = 16

        /** World spawns. */
        val RAT = coords("0_51_52_3_5")
        val SUROK = coords("0_50_54_10_39")
        val ANNA = coords("0_51_54_22_13")
        val ZAFF = coords("0_50_53_3_42")
        val OUTLAW = coords("0_48_54_44_17")

        /** Map locs (cache map squares). */
        val STATUE = CoordGrid(3283, 3468, 0)
        val TUNNEL_PORTAL = CoordGrid(3152, 5233, 0)
        val CHAOS_ALTAR = CoordGrid(2270, 4841, 0)

        /** WhatLiesBelow's arrival tiles and the king's spot; the Varrock teleport's landing. */
        val TUNNEL_START = CoordGrid(3179, 5191, 0)
        val CHAOS_ALTAR_SIDE = CoordGrid(2270, 4844, 0)
        val KING_SPOT = CoordGrid(3212, 3494, 0)
        val VARROCK_TELEPORT = CoordGrid(3213, 3424, 0)
    }
}
