package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.config.refs.varps
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.route.RayCastValidator
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossHitRulesScript
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.dragonslayer2.Ds2Dream
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.entity.util.AnimHooks
import org.rsmod.game.entity.util.AnimListener
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.seq.SeqType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.flag.CollisionFlag

/** Robert the Strong's fight (Wiki "Dragon Slayer II", spec robert_the_strong). The prayers_off key itself: BossToolkitKeysTest. */
@Execution(ExecutionMode.SAME_THREAD)
class RobertTheStrongFightTest {
    /** Wiki: the special comes "approximately every twenty-five seconds"; estimate: 9 arrows, never as his first attack. */
    @Test
    fun GameTestState.`his strong arrow comes only after nine arrows, also as the fight opens`() =
        FinaleHits.recorded { hits ->
            withHim { boss ->
                var before = -1
                val seen =
                    fightsPlayer(boss, ticks = 80) {
                        if (before < 0 && STRONG_ARROW in hits.specials) before = hits.all.size
                        before >= 0
                    }
                assertTrue(before >= 0, "no strong arrow in 80 ticks: $seen")
                assertEquals(9, before, "his attacks before the first strong arrow: ${hits.all.map { it.damage }}")
                assertTrue(hits.all.all { it.type == HitType.Ranged }, "only ranged: ${hits.all.map { it.type }}")
            }
        }

    /**
     * Wiki: "a purple arrow ... which will deal 50+ damage and deactivate any current prayer(s) if it hits"; the quick
     * guide: "it can deal up to 60 damage".
     */
    @Test
    fun GameTestState.`out in the open his strong arrow hits 50 to 60 through Protect from Missiles and turns it off`() =
        FinaleHits.recorded { hits ->
            withHim { boss ->
                VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
                var on = true
                val seen =
                    fightsPlayer(boss, ticks = 80) {
                        // His plain arrows don't turn it off: until the strong arrow it stays on.
                        if (STRONG_ARROW !in hits.specials) on = on && player.vars[varbits.protect_from_missiles] == 1
                        player.vars[varbits.protect_from_missiles] == 0
                    }
                assertTrue(on, "the prayer went off before his strong arrow")
                assertEquals(0, player.vars[varbits.protect_from_missiles], "the prayer after his strong arrow: $seen")
                val strong = hits.all.filter { it.damage >= 50 }
                assertEquals(1, strong.size, "one hit of 50 or more: ${hits.all.map { it.damage }}")
                assertTrue(strong.all { it.damage in 50..60 }, "the strong arrow's hit: ${strong.map { it.damage }}")
            }
        }

    /**
     * Wiki: his arrows are "only partially reduced by Protect from Missiles"; the share is ours (half: his spec's
     * prayer_blocks 50), with the server's BossHitRulesScript, which the playthrough loads too. His max is 34, so with the
     * prayer no arrow takes more than 17, and some take something.
     */
    @Test
    fun GameTestState.`protect from missiles takes half of each of his arrows`() =
        FinaleHits.recorded { hits ->
            withHim(listOf(Ds2Dream::class, BossHitRulesScript::class)) { boss ->
                VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
                player.setBaseLevel(stats.prayer, 99)
                // Shown to a client, so that he acts (no ticks yet).
                fightsPlayer(boss, ticks = 0)
                val lost = ArrayList<Int>()
                for (tick in 1..80) {
                    if (boss.interaction == null) boss.opPlayer2(player)
                    player.setCurrentLevel(stats.hitpoints, 99)
                    player.setCurrentLevel(stats.prayer, 99)
                    advance()
                    if (STRONG_ARROW in hits.specials) break
                    if (player.hitpoints < 99) lost += 99 - player.hitpoints
                }
                assertTrue(hits.all.size >= 9, "his arrows before the strong arrow: ${hits.all.size}")
                assertEquals(1, player.vars[varbits.protect_from_missiles], "the prayer went off")
                assertTrue(lost.all { it <= HALF_MAX }, "an arrow through the prayer took more than $HALF_MAX: $lost")
                assertTrue(lost.sum() > 0, "the prayer took all of his arrows (BossHitRulesScript's share not applied): $lost")
            }
        }

    /**
     * His fight starts over with a new guardian (the dream's book out, the barrier in again: a personal npc each time):
     * 4 arrows from the first, he goes, and the next one's strong arrow is 9 arrows after he appears, not 5.
     */
    @Test
    fun GameTestState.`a new guardian's strong arrow is nine arrows away again`() =
        FinaleHits.recorded { hits ->
            withHim { first ->
                fightsPlayer(first, ticks = 40) { hits.all.size >= 4 }
                assertEquals(4, hits.all.size, "the first guardian's arrows")
                assertTrue(STRONG_ARROW !in hits.specials, "a strong arrow in his first four attacks")
                val at = first.coords
                npcRepo.del(first, Int.MAX_VALUE)
                advance(ticks = 6)
                val next = spawnNpc(at, npcTypes.values.first { it.internalName == ROBERT })
                val from = hits.all.size
                var after = -1
                val seen =
                    fightsPlayer(next, ticks = 80) {
                        if (after < 0 && STRONG_ARROW in hits.specials) after = hits.all.size - from
                        after >= 0
                    }
                assertEquals(9, after, "the new guardian's arrows before his strong arrow: $seen")
            }
        }

    /** His fight is the owner's: a second player beside the fight takes none of his arrows, nor his strong arrow. */
    @Test
    fun GameTestState.`a second player beside his fight takes none of his hits`() =
        FinaleHits.recorded { hits ->
            withHim { boss ->
                val other = registerPlayer(player.coords.translate(0, 2), uuid = OTHER_UUID)
                other.setBaseLevel(stats.hitpoints, 99)
                other.setCurrentLevel(stats.hitpoints, 99)
                var hurt = false
                var landedAfter = 0
                val seen =
                    fightsPlayer(boss, ticks = 90) {
                        if (other.hitpoints < 99) hurt = true
                        if (STRONG_ARROW in hits.specials) landedAfter++
                        landedAfter > STRONG_ARROW_LANDS
                    }
                assertTrue(STRONG_ARROW in hits.specials, "no strong arrow: $seen")
                assertTrue(!hurt, "the second player was hit: ${other.hitpoints} health")
                assertEquals(99, other.hitpoints, "the second player's health")
            }
        }

    /**
     * Wiki: "Hide behind any of the four pillars to dodge the attack": in his real arena, the player behind a pillar
     * (out of sight of his tile and the eight beside it) as he shouts takes nothing of the strong arrow, and their prayer
     * stays on. Prints ROBERT-HIDDEN with where he and the player were each tick, for a failure.
     */
    @Test
    fun GameTestState.`behind a pillar his strong arrow takes nothing and leaves the prayer on`() =
        FinaleHits.recorded { hits ->
            val map = collision
            inHisArena { boss ->
                VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
                player.setBaseLevel(stats.prayer, 99)
                var shout = -1
                val trace = ArrayList<String>()
                for (tick in 1..120) {
                    if (shout < 0 && boss.interaction == null) boss.opPlayer2(player)
                    player.setCurrentLevel(stats.prayer, 99)
                    if (shout < 0) player.setCurrentLevel(stats.hitpoints, 99)
                    advance()
                    trace += "$tick: he at ${boss.coords}, the player at ${player.coords} with ${player.hitpoints} health"
                    if (shout < 0 && STRONG_ARROW in hits.specials) {
                        shout = hits.all.size
                        player.setCurrentLevel(stats.hitpoints, 99)
                        val tile = RobertPillarHide.hideTile(RayCastValidator(map), map, boss.coords, player.coords)
                        player.placeAt(tile)
                        trace += "$tick: he shouts; the player hides on $tile"
                        repeat(STRONG_ARROW_LANDS + 2) { t ->
                            player.setCurrentLevel(stats.prayer, 99)
                            advance()
                            trace += "${tick + t + 1}: he at ${boss.coords}, the player at ${player.coords} with ${player.hitpoints} health"
                        }
                        break
                    }
                }
                println("ROBERT-HIDDEN\n" + trace.joinToString("\n"))
                assertTrue(shout >= 0, "no strong arrow: $trace")
                val after = hits.all.drop(shout).map { it.damage }
                assertTrue(after.none { it >= 50 }, "a strong arrow got to the player behind the pillar: $after")
                assertEquals(1, player.vars[varbits.protect_from_missiles], "the prayer went off behind the pillar")
            }
        }

    /**
     * Wiki "Dragon Slayer II": "If you do not run back out to fight him, Robert will teleport you back to him, telling you
     * to 'Face me you coward!'". The player hides as he shouts and stays there: 10 ticks after the shout (our estimate) they
     * stand beside him, unhurt by it, and he said the line. Prints ROBERT-FACE-ME with each tick, for a failure.
     */
    @Test
    fun GameTestState.`a player who stays hidden is teleported back beside him`() =
        FinaleHits.recorded { hits ->
            val map = collision
            inHisArena { boss ->
                val said = sayings(boss)
                var shoutedFrom: org.rsmod.map.CoordGrid? = null
                var hidAt: org.rsmod.map.CoordGrid? = null
                val trace = ArrayList<String>()
                for (tick in 1..140) {
                    if (hidAt == null && boss.interaction == null) boss.opPlayer2(player)
                    player.setCurrentLevel(stats.hitpoints, 99)
                    advance()
                    trace += "$tick: he at ${boss.coords}, the player at ${player.coords}"
                    if (hidAt == null && STRONG_ARROW in hits.specials) {
                        val tile = RobertPillarHide.hideTile(RayCastValidator(map), map, boss.coords, player.coords)
                        player.placeAt(tile)
                        hidAt = tile
                        trace += "$tick: he shouts; the player hides on $tile"
                        repeat(Ds2Dream.FACE_ME_TICKS + 1) { t ->
                            player.setCurrentLevel(stats.hitpoints, 99)
                            // Until he shouts the line: he on 27_35 and the player on 27_32, where the tile beside him
                            // nearest them is the pillar's 26_34 (LOC, not BLOCK_WALK): only a free-tile check misses it.
                            if (Ds2Dream.FACE_ME !in said) {
                                boss.telejump(FACE_ME_HIM)
                                player.placeAt(FACE_ME_HIDDEN)
                            }
                            // He may walk on in the tick he shouts: the player lands beside where he shouted from.
                            val from = boss.coords
                            advance()
                            if (shoutedFrom == null && Ds2Dream.FACE_ME in said) shoutedFrom = from
                            trace += "${tick + t + 1}: he at ${boss.coords}, the player at ${player.coords}"
                        }
                        break
                    }
                }
                println("ROBERT-FACE-ME\n" + trace.joinToString("\n"))
                assertTrue(hidAt != null, "no strong arrow: $trace")
                val shouted = checkNotNull(shoutedFrom) { "he never shouted: $trace" }
                assertTrue(player.coords.chebyshevDistance(shouted) == 1, "the player at ${player.coords}, he shouted from $shouted: $trace")
                val flags = map[player.coords.x, player.coords.z, player.coords.level]
                assertTrue(flags and (CollisionFlag.BLOCK_WALK or CollisionFlag.LOC) == 0, "landed on ${player.coords}, not a free tile (flags $flags): $trace")
                assertTrue(Ds2Dream.FACE_ME in said, "his lines: $said")
            }
        }

    /**
     * The other side: a player who hides as he shouts and is back out in his sight before the window ends (8 ticks, as
     * the chapter's fight steps out) stays where they stood, and he says nothing. Prints ROBERT-STEPPED-OUT.
     */
    @Test
    fun GameTestState.`a player who steps out in time is not teleported`() =
        FinaleHits.recorded { hits ->
            val map = collision
            inHisArena { boss ->
                val said = sayings(boss)
                var back: org.rsmod.map.CoordGrid? = null
                val trace = ArrayList<String>()
                for (tick in 1..140) {
                    if (back == null && boss.interaction == null) boss.opPlayer2(player)
                    player.setCurrentLevel(stats.hitpoints, 99)
                    advance()
                    trace += "$tick: he at ${boss.coords}, the player at ${player.coords}"
                    if (back == null && STRONG_ARROW in hits.specials) {
                        val stood = player.coords
                        player.placeAt(RobertPillarHide.hideTile(RayCastValidator(map), map, boss.coords, player.coords))
                        repeat(RobertPillarHide.AWAY_TICKS) {
                            player.setCurrentLevel(stats.hitpoints, 99)
                            advance()
                        }
                        player.placeAt(stood)
                        back = stood
                        trace += "he shouted; the player hid and is back on $stood"
                        repeat(Ds2Dream.FACE_ME_TICKS) {
                            player.setCurrentLevel(stats.hitpoints, 99)
                            advance()
                            trace += "after: he at ${boss.coords}, the player at ${player.coords}"
                        }
                        break
                    }
                }
                println("ROBERT-STEPPED-OUT\n" + trace.joinToString("\n"))
                assertTrue(back != null, "no strong arrow: $trace")
                assertEquals(back, player.coords, "the player was moved: $trace")
                assertTrue(Ds2Dream.FACE_ME !in said, "his lines: $said")
            }
        }

    /** Wiki "Dragon Slayer II": at his shout "a lightning bolt strikes his bow" (ds2_robert_spec_launch on him, our reading). */
    @Test
    fun GameTestState.`lightning strikes his bow as he shouts`() =
        FinaleHits.recorded { hits ->
            withHim { boss ->
                val lightning = spotanimId(BOW_LIGHTNING)
                val on = ArrayList<Int>()
                val previous = AnimHooks.listener
                AnimHooks.listener =
                    object : AnimListener {
                        override fun seq(entity: PathingEntity, seq: SeqType) {}

                        override fun spotanim(entity: PathingEntity, spot: Int) {
                            if (entity === boss) on += spot
                        }
                    }
                var shoutSeen = -1
                try {
                    val seen =
                        fightsPlayer(boss, ticks = 80) {
                            if (shoutSeen < 0 && STRONG_ARROW in hits.specials) shoutSeen = on.count { it == lightning }
                            shoutSeen >= 0
                        }
                    assertTrue(shoutSeen >= 0, "no strong arrow: $seen")
                } finally {
                    AnimHooks.listener = previous
                }
                assertEquals(1, shoutSeen, "the lightning on him by his shout (spotanims on him: $on)")
            }
        }

    /** Every line [boss] says from now on (his overhead text). */
    private fun sayings(boss: Npc): List<String> {
        val said = ArrayList<String>()
        val info = boss.infoProtocol
        boss.infoProtocol =
            object : NpcInfoProtocol by info {
                override fun setSay(text: String) {
                    said += text
                    info.setSay(text)
                }
            }
        return said
    }

    private fun spotanimId(name: String): Int =
        java.io.File(".data/symbols/spotanim.sym").readLines().map { it.split('\t') }.first { it.size >= 2 && it[1] == name }[0].toInt()

    private fun GameTestState.withHim(scripts: List<kotlin.reflect.KClass<out PluginScript>> = listOf(Ds2Dream::class), block: GameTestScope.(Npc) -> Unit) =
        onBossField(ROBERT, scripts, distance = 5, block)

    /** The player in the open, 5 tiles south of him in his real arena (between the pillars' columns), at 99 health. */
    private fun GameTestState.inHisArena(block: GameTestScope.(Npc) -> Unit) {
        val scripts = CombatScripts.scripts + listOf(FightWorld::class, TempSpawnsScript::class, Ds2Dream::class, BossHitRulesScript::class)
        val modules = StrictScripts.childModule(all = false, extra = CombatScripts.MODULES)
        runInjectedGameTest(PlainQuestBossBaselineTest.Deps::class, modules, *scripts.toTypedArray()) {
            player.placeAt(Ds2Dream.ROBERT_AT.translate(0, -5))
            player.setBaseLevel(stats.hitpoints, 99)
            player.setCurrentLevel(stats.hitpoints, 99)
            player.setVarp(varps.option_nodef, 1)
            // In a new test world's first ticks everyone counts as just out of a fight, and an order to attack is dropped.
            advance(ticks = 20)
            val boss = spawnNpc(Ds2Dream.ROBERT_AT, npcTypes.values.first { it.internalName == ROBERT })
            fightsPlayer(boss, ticks = 0)
            block(boss)
        }
    }

    private companion object {
        const val ROBERT = "dream_robert_combat"
        /** 2_28_81_27_35 and 2_28_81_27_32: the face-me test's last tiles before the teleport. */
        val FACE_ME_HIM = org.rsmod.map.CoordGrid(1819, 5219, 2)
        val FACE_ME_HIDDEN = org.rsmod.map.CoordGrid(1819, 5216, 2)
        const val STRONG_ARROW = "robert_the_strong:strong_arrow"
        /** His spec: the strong arrow lands 6 ticks after his shout. */
        const val STRONG_ARROW_LANDS = 6
        /** Half of his max hit (34), rounded down. */
        const val HALF_MAX = 17
        const val OTHER_UUID = 778L
        const val BOW_LIGHTNING = "ds2_robert_spec_launch"
    }
}
