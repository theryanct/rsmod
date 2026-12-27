package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varps
import org.rsmod.api.death.BossRewards
import org.rsmod.api.death.KillCounts
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.player.events.BossEntryOverrides
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossMovesScript
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.bosses.vorkath.VorkathHeadScript
import org.rsmod.content.bosses.vorkath.VorkathScript
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.Ds2Ungael
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid

/**
 * Dragon Slayer II's Vorkath in the boss's crater (content/quests Ds2Ungael's claim on the ice chunks, the fight in content/bosses
 * vorkath/Vorkath.kt): one fight inside at a time, read from who stands inside.
 * - A player in the quest (ds2 at the keys, ds2_frem between Brundt's word and the win) lands inside to the quest's Vorkath, awake.
 * - The boss's own Vorkath, asleep with nobody inside, goes for the quest fight and is back on the next entry.
 * - Anyone inside keeps the quest player out with one line, nothing changed; a quest player inside keeps everyone out.
 * - Two quest players at the chunks in one tick: exactly one gets in.
 * - Out by a teleport, the chunks, death, a logout, a lost connection (gone from the world with no logout handler) or a
 *   restart's login (a new slot and uid): he goes, ds2_frem stays, the crater is free for the next player's own fight,
 *   and the way back finds him awake at full health. The boat: VorkathStrictRouteTest (it stands outside the crater). A
 *   restart keeps nothing of the lock: it is read from who stands inside, and the save holds only coords and varps.
 * - The win counts even if the player dies in the same tick, and he gives no drop, kill count or pet.
 * - A quest player in while the boss's own Vorkath dies: the arena's late reset leaves the quest fight, and the clear the
 *   quest asked for is not left over for the boss's next player.
 * With the release open (each case sets it): the boss's own players have completed the quest ([bossPlayer], ds2 215), as
 * a real Vorkath fighter has; a player who hasn't is refused at the chunks, even while a quest fight runs inside.
 */
@Execution(ExecutionMode.SAME_THREAD)
class Ds2QuestVorkathTest {
    /** The release flag as this test found it (read before the test): put back afterwards, on or off. */
    private val releaseFound = DragonSlayerII.Ds2Release.open

    @AfterEach
    fun reset() {
        DragonSlayerII.Ds2Release.open = releaseFound
    }

    @Test
    fun GameTestState.`a quest player over the chunks meets his quest's vorkath awake and alone`() =
        crater { bits ->
            questPlayer(player, bits)
            // Auto retaliate off: his first hit would walk the player off the landing.
            player.setVarp(varps.option_nodef, 1)
            climb(player)
            assertEquals(Ds2Ungael.CRATER_LAND, player.coords, "the chunks' landing")
            val npc = theQuests()
            check(script().fightOf(npc)?.target === player) { "he isn't fighting the player: ${state()}" }
            check(listed().isEmpty()) { "the boss's own Vorkath is out too: ${state()}" }
            // Topped up once: a top-up inside the wait would hide his first hit.
            topUp()
            advanceUntil({ player.hitpoints < TOP_UP_HP || npc.hitpoints < npc.baseHitpointsLvl }, timeoutTicks = FIRST_ATTACK) {
                "awake, he never attacked: ${state()}"
            }
        }

    @Test
    fun GameTestState.`the boss's own vorkath asleep with nobody inside goes for the quest fight and comes back after it`() =
        crater { bits ->
            val other = registerPlayer(OUTSIDE, uuid = OTHER_UUID)
            bossPlayer(other, bits)
            climb(other)
            check(listed().size == 1) { "the other player's entry brought no boss: ${state()}" }
            other.placeAt(FAR)
            questPlayer(player, bits)
            climb(player)
            check(listed().isEmpty()) { "the boss's Vorkath, nobody with him, kept the quest fight out: ${state()}" }
            win(theQuests())
            player.placeAt(FAR)
            advance(ticks = LEAVE_TICKS)
            other.placeAt(OUTSIDE)
            climb(other)
            check(listed().size == 1 && theQuestsOrNull() == null) { "after the quest fight the boss's Vorkath isn't back alone: ${state()}" }
        }

    @Test
    fun GameTestState.`someone inside keeps the quest player out with one line and nothing changed`() =
        crater { bits ->
            val other = registerPlayer(OUTSIDE, uuid = OTHER_UUID)
            bossPlayer(other, bits)
            climb(other)
            questPlayer(player, bits)
            val inv = player.inv.objs.toList()
            // The line is sent as the chunks are climbed: read before the next tick clears the messages.
            claim(player)
            assertMessageSent(Ds2Ungael.CRATER_TAKEN)
            advance(ticks = 2)
            assertEquals(OUTSIDE, player.coords, "the refused player moved")
            assertEquals(Ds2Ungael.TALKED, player.vars[bits.getValue(FREM)], "ds2_frem")
            assertEquals(inv, player.inv.objs.toList(), "the pack changed")
            check(theQuestsOrNull() == null && listed().size == 1) { "the refusal changed the crater: ${state()}" }
        }

    @Test
    fun GameTestState.`a quest player inside keeps everyone else out`() =
        crater { bits ->
            questPlayer(player, bits)
            climb(player)
            val other = registerPlayer(OUTSIDE, uuid = OTHER_UUID)
            bossPlayer(other, bits)
            claim(other)
            assertMessageSent(Ds2Ungael.CRATER_TAKEN, other)
            advance(ticks = 2)
            assertEquals(OUTSIDE, other.coords, "the other player got in")
            check(listed().isEmpty()) { "the boss's Vorkath came out beside the quest's: ${state()}" }
        }

    /**
     * With the release open, a player who hasn't completed the quest (ds2 0) is refused at the chunks with the gate's
     * line, not the crater's "someone is fighting" one, while a quest fight runs inside: the gate is read first
     * (Ds2Ungael.enterCrater). Nothing changes inside.
     */
    @Test
    fun GameTestState.`a player who has not completed the quest is refused at the chunks while a quest fight runs`() =
        crater { bits ->
            questPlayer(player, bits)
            climb(player)
            val quest = theQuests()
            val other = registerPlayer(OUTSIDE, uuid = OTHER_UUID)
            assertEquals(0, other.vars[bits.getValue(QUEST)], "the other player's ds2")
            claim(other)
            assertMessageSent(Ds2Ungael.CRATER_GATED, other)
            advance(ticks = 2)
            assertEquals(OUTSIDE, other.coords, "the refused player moved")
            check(quest.isSlotAssigned && script().fightOf(quest)?.target === player && listed().isEmpty()) { "the refusal changed the crater: ${state()}" }
        }

    @Test
    fun GameTestState.`two quest players at the chunks in one tick and exactly one gets in`() =
        crater { bits ->
            val other = registerPlayer(OUTSIDE, uuid = OTHER_UUID)
            questPlayer(player, bits)
            questPlayer(other, bits)
            claim(player)
            claim(other)
            advance(ticks = 1)
            val inside = listOf(player, other).count { BossArenas.inside(VorkathScript.KEY, it.coords) }
            assertEquals(1, inside, "players inside: ${player.coords}, ${other.coords}")
            check(quests().size == 1) { "want one quest Vorkath: ${state()}" }
        }

    @Test
    fun GameTestState.`every way out frees the crater for the next player and he comes back awake at full health`() =
        crater { bits ->
            var p = player
            val next = registerPlayer(FAR, uuid = OTHER_UUID)
            bossPlayer(next, bits)
            for ((i, way) in WAYS.withIndex()) {
                questPlayer(p, bits)
                p.placeAt(OUTSIDE)
                climb(p)
                val npc = theQuests()
                npc.hitpoints = npc.baseHitpointsLvl - HURT
                when (way) {
                    "teleport" -> p.placeAt(FAR)
                    "chunks" -> p.placeAt(OUTSIDE)
                    "death" -> p.queueHit(npc, 1, HitType.Typeless, p.hitpoints + 1)
                    "logout" -> p = relog(p)
                    "lost connection" -> {
                        unregisterPlayer(p)
                        p = registerPlayer(OUTSIDE, uuid = LOST_UUID + i)
                        questPlayer(p, bits)
                    }
                    "restart" -> p = relog(p, newSlot = true)
                }
                advanceUntil({ !npc.isSlotAssigned }, timeoutTicks = GONE_TICKS) { "$way: he stayed: ${state()}" }
                check(!BossArenas.inside(VorkathScript.KEY, p.coords)) { "$way: still inside at ${p.coords}" }
                check(script().fightOf(npc) == null) { "$way: his fight is left" }
                assertEquals(Ds2Ungael.TALKED, p.vars[bits.getValue(FREM)], "$way: ds2_frem")
                // The crater free: the next player, who completed the quest, climbs in to the boss's own Vorkath, then leaves.
                next.placeAt(OUTSIDE)
                climb(next)
                check(BossArenas.inside(VorkathScript.KEY, next.coords) && listed().size == 1) { "$way: the next player's fight didn't start: ${state()}" }
                next.placeAt(FAR)
                advance(ticks = LEAVE_TICKS)
                p.setCurrentLevel(stats.hitpoints, TOP_UP_HP)
                p.placeAt(OUTSIDE)
                climb(p)
                val back = theQuests()
                check(back.hitpoints == back.baseHitpointsLvl && script().fightOf(back)?.target === p) { "$way: back in: ${state()}" }
                p.placeAt(FAR)
                advanceUntil({ !back.isSlotAssigned }, timeoutTicks = GONE_TICKS) { "$way: he stayed after the second way out" }
            }
        }

    @Test
    fun GameTestState.`the win counts even if the player dies in the same tick and gives no drop kill count or pet`() =
        crater { bits ->
            questPlayer(player, bits)
            climb(player)
            val npc = theQuests()
            val at = npc.coords
            val kills = player.collectionLog.kills[VorkathScript.KEY] ?: 0
            check(!BossRewards.eligible(npc) && !KillCounts.counted(npc)) { "he counts as the boss" }
            npc.heroPoints(player, KILL_HIT)
            npc.queueHit(player, 1, HitType.Ranged, KILL_HIT)
            player.queueHit(npc, 1, HitType.Typeless, player.hitpoints + 1)
            advanceUntil({ player.vars[bits.getValue(FREM)] == Ds2Ungael.DEFEATED }, timeoutTicks = DEATH_TICKS) { "his death didn't move the quest on: ${state()}" }
            val drops = (0 until npc.visType.size).flatMap { dx -> (0 until npc.visType.size).flatMap { dz -> objRepo.findAll(at.translate(dx, dz)).toList() } }
            check(drops.isEmpty()) { "he dropped $drops" }
            assertEquals(kills, player.collectionLog.kills[VorkathScript.KEY] ?: 0, "the boss's kill count")
        }

    /**
     * The boss's own Vorkath killed, his player out as he falls, and a quest player in during his death: when his death
     * is over the arena's late reset is the boss's, and the quest's fight goes on.
     */
    @Test
    fun GameTestState.`a quest player in while the boss's own vorkath dies keeps the quest fight through the late reset`() =
        crater { bits ->
            val other = registerPlayer(OUTSIDE, uuid = OTHER_UUID)
            bossPlayer(other, bits)
            val listed = killedAsTheyLeave(other)
            questPlayer(player, bits)
            climb(player)
            val quest = theQuests()
            advanceUntil({ topUp(); !listed.isSlotAssigned }, timeoutTicks = DEATH_TICKS) { "the boss's Vorkath stayed: ${state()}" }
            advance(ticks = LEAVE_TICKS)
            check(quest.isSlotAssigned && script().fightOf(quest)?.target === player) { "the late reset ended the quest fight: ${state()}" }
        }

    /**
     * The same, but the quest player is out again before his death is over (the arena empty then): the clear the quest
     * asked for is not left over. The boss's own player, back in during a later death of his, has him back.
     */
    @Test
    fun GameTestState.`a quest player in and out while the boss's own vorkath dies leaves the next death's respawn`() =
        crater { bits ->
            val other = registerPlayer(OUTSIDE, uuid = OTHER_UUID)
            bossPlayer(other, bits)
            val listed = killedAsTheyLeave(other)
            questPlayer(player, bits)
            climb(player)
            player.placeAt(FAR)
            advanceUntil({ topUp(); !listed.isSlotAssigned && quests().isEmpty() }, timeoutTicks = DEATH_TICKS) { "a Vorkath stayed: ${state()}" }
            advance(ticks = LEAVE_TICKS)
            val again = killedAsTheyLeave(other)
            other.placeAt(Ds2Ungael.CRATER_LAND)
            // His death over (the arena's wait is at most 30 ticks) and his respawn (1 tick), with room.
            advance(ticks = DEATH_TICKS)
            check(!again.isSlotAssigned || again.hitpoints > 0) { "his death never ended: ${state()}" }
            check(BossArenas.inside(VorkathScript.KEY, other.coords) && listed().size == 1) { "the boss's player inside has no Vorkath: ${state()}" }
        }

    /**
     * [p] climbs in to the boss's own Vorkath, pokes him awake and kills him; as he falls [p] steps out and the arena's
     * inside check runs (its reset waits for his death). Still in his death when this returns.
     */
    private fun GameTestScope.killedAsTheyLeave(p: Player): Npc {
        p.placeAt(OUTSIDE)
        climb(p)
        val npc = listed().single()
        p.opNpc1(npc)
        advanceUntil({ topUp(p); script().fightOf(npc) != null }, timeoutTicks = FIRST_ATTACK) { "the poke didn't wake him: ${state()}" }
        npc.heroPoints(p, KILL_HIT)
        // Ranged, as [win]: his hit rule leaves a typeless hit at 0.
        npc.queueHit(p, 1, HitType.Ranged, KILL_HIT)
        advanceUntil({ topUp(p); npc.hitpoints <= 0 }, timeoutTicks = FIRST_ATTACK) { "he didn't fall: ${state()}" }
        p.placeAt(FAR)
        advance(ticks = INSIDE_CHECK)
        check(npc.isSlotAssigned && npc.hitpoints <= 0) { "his death was over before the inside check: ${state()}" }
        return npc
    }

    /* Helpers */

    private fun GameTestState.crater(block: GameTestScope.(Map<String, org.rsmod.game.type.varbit.VarBitType>) -> Unit) {
        val bits = listOf(QUEST, FREM).associateWith { name -> cacheTypes.varbits.values.first { it.internalName == name } }
        val scripts =
            CombatScripts.scripts +
                listOf(
                    FightWorld::class, TempSpawnsScript::class, PlayerDeathScript::class, BossToolkitScript::class, BossSpecEngineScript::class,
                    BossArenaScript::class, BossMovesScript::class, VorkathScript::class, VorkathHeadScript::class, Ds2Ungael::class,
                )
        val modules = StrictScripts.childModule(all = false, extra = CombatScripts.MODULES)
        DragonSlayerII.Ds2Release.open = true
        runInjectedGameTest(PlainQuestBossBaselineTest.Deps::class, modules, *scripts.toTypedArray()) {
            for (x in ZONES_X) for (z in ZONES_Z) allocZoneCollision(CoordGrid(x, z, 0))
            allocZoneCollision(FAR)
            player.placeAt(OUTSIDE)
            topUp()
            advance(ticks = WARMUP)
            block(bits)
        }
    }

    private fun questPlayer(p: Player, bits: Map<String, org.rsmod.game.type.varbit.VarBitType>) {
        VarPlayerIntMapSetter.set(p, bits.getValue(QUEST), DragonSlayerII.KEYS)
        VarPlayerIntMapSetter.set(p, bits.getValue(FREM), Ds2Ungael.TALKED)
    }

    /** A player of the boss's own Vorkath: Dragon Slayer II completed (the Wiki's gate once the release is open). */
    private fun bossPlayer(p: Player, bits: Map<String, org.rsmod.game.type.varbit.VarBitType>) {
        VarPlayerIntMapSetter.set(p, bits.getValue(QUEST), DragonSlayerII.COMPLETE)
    }

    /** The chunks' Climb-over as the arena runs it: the quest's claim first, else the arena's own entry. */
    private fun GameTestScope.claim(p: Player) {
        p.withProtectedAccess { if (!BossEntryOverrides.claim(VorkathScript.KEY, this)) BossEntryOverrides.enter(VorkathScript.KEY, this) }
    }

    private fun GameTestScope.climb(p: Player) {
        claim(p)
        advance(ticks = 2)
    }

    private fun GameTestScope.win(npc: Npc) {
        npc.heroPoints(player, KILL_HIT)
        npc.queueHit(player, 1, HitType.Ranged, KILL_HIT)
        advanceUntil({ topUp(); !npc.isSlotAssigned }, timeoutTicks = DEATH_TICKS) { "he didn't die: ${state()}" }
    }

    private fun GameTestScope.topUp(p: Player = player) {
        p.setBaseLevel(stats.hitpoints, 99)
        p.setCurrentLevel(stats.hitpoints, TOP_UP_HP)
    }

    private fun GameTestScope.alive(name: String): List<Npc> =
        npcRepo.findAll(org.rsmod.map.zone.ZoneKey.from(Ds2Ungael.VORKATH_AT), 2).filter { it.type.internalName == name && it.isSlotAssigned }.toList()

    private fun GameTestScope.quests(): List<Npc> = alive(VorkathScript.QUEST_MAIN)

    private fun GameTestScope.listed(): List<Npc> = alive(VorkathScript.MAIN)

    private fun GameTestScope.theQuestsOrNull(): Npc? = quests().singleOrNull()

    private fun GameTestScope.theQuests(): Npc = checkNotNull(theQuestsOrNull()) { "not one quest Vorkath: ${state()}" }

    private fun GameTestScope.state(): String =
        "quest ${quests().map { "${it.coords} ${it.hitpoints}" }}, boss ${listed().map { "${it.coords} ${it.transmog?.internalName}" }}; player at ${player.coords} with ${player.hitpoints}"

    private fun script(): VorkathScript = checkNotNull(VorkathScript.live) { "VorkathScript didn't start" }

    private companion object {
        const val QUEST = "ds2"
        const val FREM = "ds2_frem"
        const val OTHER_UUID = 779L
        /** specs/vorkath.toml: the tile south of the chunks (its exit's landing and safe logout). */
        val OUTSIDE = CoordGrid(2272, 4052, 0)
        /** Away from Ungael (a teleport's landing). */
        val FAR = CoordGrid(3222, 3218, 0)
        val ZONES_X = listOf(2256, 2264, 2272, 2280)
        val ZONES_Z = listOf(4048, 4056, 4064, 4072)
        val WAYS = listOf("teleport", "chunks", "death", "logout", "lost connection", "restart")
        /** The players who come back after a lost connection (one per way). */
        const val LOST_UUID = 790L
        const val WARMUP = 20
        const val TOP_UP_HP = 250
        /** His first attack (speed 5) with room. */
        const val FIRST_ATTACK = 15
        /** The boss arena's inside check (4 ticks) and its reset, with room. */
        const val LEAVE_TICKS = 10
        /** A way out noticed (his timer each tick; a death's respawn) with room. */
        const val GONE_TICKS = 30
        const val DEATH_TICKS = 40
        const val HURT = 100
        /** The boss arena's inside check (BossArenas.INSIDE_CHECK_TICKS 4) and a tick. */
        const val INSIDE_CHECK = 5
        const val KILL_HIT = 1000
    }
}
