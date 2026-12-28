package org.rsmod.content.quests.playthrough

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varps
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.npc.plugin.AiSpawnScript
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossItemHits // Not used here: makes affected_tests.py run this test when it changes.
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.demonslayer.DemonSlayer
import org.rsmod.content.quests.fairytale1.FairytaleI
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.soulsbane.SoulsBane
import org.rsmod.content.quests.templeofikov.TempleOfIkov
import org.rsmod.content.quests.zogre.ZogreFleshEaters
import org.rsmod.game.entity.Npc
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos

/**
 * The quest bosses on `[[npc.hit_by_items]]` (content/bosses/specs): what a player's hit does by the item it is made
 * with, as the Wiki says. The rest of each fight is the recording's (PlainQuestBossBaselineTest).
 */
@Execution(ExecutionMode.SAME_THREAD)
class QuestBossItemHitTest {
    /** Wiki "Delrith": "may be damaged by any attack style" / "While equipped, all damage dealt to Delrith is doubled." */
    @Test
    fun GameTestState.`Delrith takes any hit, and double with Silverlight in hand`() = onBossField(DELRITH, DemonSlayer::class) { boss ->
        wield(SILVERLIGHT)
        assertEquals(listOf(6, 0), listOf(hit(boss, HitType.Melee, 3), hit(boss, HitType.Melee, 0)), "Silverlight: x2, a miss stays one")
        assertEquals(6, hit(boss, HitType.Magic, 3), "a spell cast with Silverlight in hand (Wiki: \"will also deal damage\")")
        wield(SCIMITAR)
        assertEquals(listOf(3, 3, 3), HitType.entries.filter { it != HitType.Typeless }.map { hit(boss, it, 3) }, "without it: as made")
    }

    /** x2 takes no more than the hitpoints he has left; brought down he still needs the incantation, however it was done. */
    @Test
    fun GameTestState.`Delrith brought down without Silverlight is only weakened`() = onBossField(DELRITH, DemonSlayer::class) { boss ->
        player.setQuestState(DemonSlayer.DEMON_SLAYER, DemonSlayer.SWORD)
        wield(SCIMITAR)
        boss.hitpoints = 2
        boss.heroPoints(player, 7)
        boss.queueHit(player, 1, HitType.Melee, 5, FightWorld.modifier)
        val heard = ArrayList<String>()
        for (tick in 1..DEATH_TICKS) {
            heard += ticks(1)
            if (!boss.isSlotAssigned) break
        }
        assertTrue(!boss.isSlotAssigned, "he lives: ${boss.hitpoints} hitpoints")
        assertTrue(heard.any { WEAKENED in it }, "messages: $heard")
        assertEquals(DemonSlayer.SWORD, player.questState(DemonSlayer.DEMON_SLAYER), "the quest moved on without the incantation")
        assertTrue(!player.isQuestComplete(DemonSlayer.DEMON_SLAYER), "the quest is complete without the incantation")
    }

    @Test
    fun GameTestState.`Silverlight's double takes no more than the hitpoints he has left`() = onBossField(DELRITH, DemonSlayer::class) { boss ->
        wield(SILVERLIGHT)
        boss.hitpoints = 4
        assertEquals(10, hit(boss, HitType.Melee, 5), "queued")
        ticks(3)
        assertTrue(!boss.isSlotAssigned || boss.hitpoints == 0, "hitpoints after: ${boss.hitpoints}")
    }

    /**
     * Wiki "Lucien": "You decide not to attack Lucien. He is your friend." Without the Armadyl pendant the hit does
     * nothing and the attack ends; with it put on, the player can attack again at once.
     */
    @Test
    fun GameTestState.`Lucien refuses a hit without the Armadyl pendant, and takes one with it at once`() =
        onBossField(LUCIEN, listOf(TempleOfIkov::class, AiSpawnScript::class)) { boss ->
        VarPlayerIntMapSetter.set(player, cacheTypes.varbits.values.first { it.internalName == LUCIEN_VIS }, LUCIEN_ATTACKABLE)
        assertTrue(boss.combatXpMultiplier > 0, "AiSpawnScript set no xp multiplier at his spawn")
        strong()
        val full = boss.hitpoints
        assertEquals(0, hit(boss, HitType.Melee, 5), "without the pendant")
        assertEquals(0, hit(boss, HitType.Magic, 5), "a spell without the pendant")
        // Those two hits queue one mind trick for the next tick: let it go before the real attack starts.
        ticks(2)
        player.opNpc2(boss)
        var refused = false
        for (tick in 1..20) {
            ticks(1)
            if (player.interaction == null) {
                refused = true
                break
            }
        }
        assertTrue(refused, "the attack goes on without the pendant")
        assertEquals(full, boss.hitpoints, "he was hurt without the pendant")
        player.worn[Wearpos.Front.slot] = InvObj(obj(PENDANT), 1)
        assertEquals(5, hit(boss, HitType.Melee, 5), "with the pendant")
        ticks(2)
        val struck = boss.hitpoints
        assertTrue(struck < full, "the hit with the pendant did not land")
        val before = xp()
        player.opNpc2(boss)
        var hurt = false
        for (tick in 1..30) {
            ticks(1)
            if (boss.hitpoints < struck) {
                hurt = true
                break
            }
        }
        assertTrue(hurt, "the attack with the pendant never hurt him: interaction ${player.interaction}")
        assertTrue(xp() > before, "a real hit on Lucien gives combat xp (this test can see xp)")
    }

    /**
     * With Auto Retaliate on (the default; the test field turns it off) a refused attack starts no round of blows:
     * he doesn't fight back, so nothing closes the chat and the player's Auto Retaliate has nothing to answer.
     */
    @Test
    fun GameTestState.`Lucien doesn't fight back at a refused attack, with Auto Retaliate on`() = onBossField(LUCIEN, TempleOfIkov::class) { boss ->
        VarPlayerIntMapSetter.set(player, cacheTypes.varbits.values.first { it.internalName == LUCIEN_VIS }, LUCIEN_ATTACKABLE)
        player.setVarp(varps.option_nodef, AUTO_RETALIATE_ON)
        strong()
        val full = boss.hitpoints
        player.opNpc2(boss)
        var refused = false
        for (tick in 1..20) {
            advance()
            if (player.interaction == null) {
                refused = true
                break
            }
        }
        assertTrue(refused, "the attack goes on without the pendant")
        val hp = player.hitpoints
        repeat(WATCH_TICKS) {
            advance()
            assertEquals(hp, player.hitpoints, "his blow at tick $it")
            assertTrue(player.interaction == null, "attacking again at tick $it (Auto Retaliate)")
        }
        assertTrue(boss.interaction == null, "he still fights the player: ${boss.interaction}")
        assertEquals(full, boss.hitpoints, "he was hurt")
        assertTrue(player.activeCoroutine?.isSuspended == true, "the mind trick's chat closed")
    }

    /** Wiki "Slash Bash": "only hit up to 25% ... with the exception of brutal arrows and Crumble Undead, which deal 100% and 50%". */
    @Test
    fun GameTestState.`Slash Bash takes a quarter, all of a brutal arrow and half of Crumble Undead`() =
        onBossField(SLASH_BASH, ZogreFleshEaters::class) { boss ->
            assertEquals(8, hit(boss, HitType.Ranged, 8, secondary = "zogre_brutal_rune"), "a brutal arrow")
            assertEquals(8, hit(boss, HitType.Ranged, 8, secondary = "zogre_brutal_bronze"), "a bronze brutal arrow")
            assertEquals(4, hit(boss, HitType.Magic, 8, secondary = CRUMBLE_UNDEAD), "Crumble Undead")
            assertEquals(2, hit(boss, HitType.Ranged, 8, secondary = "bronze_arrow"), "a plain arrow")
            assertEquals(2, hit(boss, HitType.Melee, 8), "melee")
            // Mod Ash: "Damage divided by 4. I didn't see any sign of a floor."
            assertEquals(listOf(0, 3), listOf(hit(boss, HitType.Melee, 3), hit(boss, HitType.Melee, 13)), "rounded down")
        }

    /** Wiki "A Soul's Bane": "will deal normal damage multiplied by 10 when correctly chosen"; any other hit does nothing. */
    @Test
    fun GameTestState.`each angry creature takes ten times its own weapon's hit and nothing else`() {
        for ((creature, weapon) in ANGRY) {
            onBossField(creature, SoulsBane::class) { boss ->
                wield(weapon)
                assertEquals(50, hit(boss, HitType.Melee, 5), "$creature, $weapon")
                assertEquals(0, hit(boss, HitType.Melee, 0), "$creature: a miss")
                for (other in ANGRY.values - weapon) {
                    wield(other)
                    assertEquals(0, hit(boss, HitType.Melee, 5), "$creature, $other")
                }
                wield(SCIMITAR)
                assertEquals(listOf(0, 0, 0), listOf(HitType.Melee, HitType.Ranged, HitType.Magic).map { hit(boss, it, 5) }, "$creature, no rack weapon")
            }
        }
    }

    /** Wiki "A Soul's Bane": "no experience will be gained" (infobox xpbonus -100). A real attack, its own weapon. */
    @Test
    fun GameTestState.`an angry creature hurt by its own weapon gives no combat xp`() {
        for ((creature, weapon) in ANGRY) {
            // AiSpawnScript: the game's own step sets the multiplier at spawn, from the enricher's bonus_xp.
            onBossField(creature, listOf(SoulsBane::class, AiSpawnScript::class)) { boss ->
                assertEquals(0, boss.combatXpMultiplier, "$creature: npcs.toml's bonus_xp -100 did not make its multiplier 0")
                wield(weapon)
                strong()
                val full = boss.hitpoints
                val before = xp()
                player.opNpc2(boss)
                var hurt = false
                for (tick in 1..30) {
                    ticks(1)
                    if (!boss.isSlotAssigned || boss.hitpoints < full) {
                        hurt = true
                        break
                    }
                }
                assertTrue(hurt, "$creature: the attack never hurt it")
                assertEquals(before, xp(), "$creature: combat xp for a hit")
            }
        }
    }

    @Test
    fun GameTestState.`ten times takes no more than the hitpoints a creature has left`() = onBossField("soulbane_anger_unicorn", SoulsBane::class) { boss ->
        wield(ANGRY.getValue("soulbane_anger_unicorn"))
        boss.hitpoints = 30
        assertEquals(50, hit(boss, HitType.Melee, 5), "queued")
        ticks(3)
        assertTrue(!boss.isSlotAssigned || boss.hitpoints == 0, "hitpoints after: ${boss.hitpoints}")
    }

    /** As before the template: only magic secateurs hurt it, and each other hit says so. */
    @Test
    fun GameTestState.`the Tanglefoot takes only magic secateurs, and says so of every other hit`() = onBossField(TANGLEFOOT, FairytaleI::class) { boss ->
        wield("fairy_enchanted_secateurs")
        assertEquals(7, hit(boss, HitType.Melee, 7), "magic secateurs")
        ticks(1)
        wield(SCIMITAR)
        assertEquals(listOf(0, 0), listOf(hit(boss, HitType.Melee, 7), hit(boss, HitType.Magic, 7)), "anything else")
        // Told as each hit is made, before the next tick (which clears what the client caught).
        val heard = client.filterIsInstance<MessageGame>().map { it.message }
        assertEquals(2, heard.count { it == NO_DAMAGE }, "messages: $heard")
    }

    /** The damage [boss] takes of a player's hit of [damage], as queued (after the hit rules). */
    private fun GameTestScope.hit(boss: Npc, type: HitType, damage: Int, secondary: String? = null): Int =
        boss.queueHit(player, 1, type, damage, FightWorld.modifier, sourceSecondary = secondary?.let { obj(it) }).damage

    /** The player's combat xp, every combat stat summed (fine xp). */
    private fun GameTestScope.xp(): Long =
        listOf(stats.attack, stats.strength, stats.defence, stats.ranged, stats.magic, stats.hitpoints)
            .sumOf { player.statMap.getFineXP(it).toLong() }

    private fun GameTestScope.strong() {
        for (stat in listOf(stats.attack, stats.strength)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
    }

    private fun GameTestScope.ticks(count: Int): List<String> {
        val heard = ArrayList<String>()
        repeat(count) {
            player.setCurrentLevel(stats.hitpoints, 99)
            advance()
            heard += client.filterIsInstance<MessageGame>().map { it.message }
        }
        return heard
    }

    private fun GameTestScope.wield(name: String) {
        player.worn[Wearpos.RightHand.slot] = InvObj(obj(name), 1)
    }

    private fun GameTestScope.obj(name: String) = objTypes.types.getValue(PlaythroughNames.obj(name))

    private companion object {
        const val DELRITH = "delrith"
        const val LUCIEN = "ikov_lucien2"
        const val SLASH_BASH = "zogre_slash_bash"
        const val TANGLEFOOT = "fairy_tanglefoot"
        const val SILVERLIGHT = "silverlight"
        const val SCIMITAR = "rune_scimitar"
        const val PENDANT = "ikov_pendantofarmardyl"
        const val CRUMBLE_UNDEAD = "39_crumble_undead"
        /** Which Lucien the player sees at his house: 2 the one to attack (TempleOfIkov). */
        const val LUCIEN_VIS = "ikov_lucien_vis"
        const val LUCIEN_ATTACKABLE = 2
        /** `option_nodef` 0: Auto Retaliate on. */
        const val AUTO_RETALIATE_ON = 0
        /** More than his death anim: the kill event comes when he is gone. */
        const val DEATH_TICKS = 15
        /** Longer than his retaliation and two of his attacks (speed 4). */
        const val WATCH_TICKS = 12
        const val WEAKENED = "Delrith is weakened. Now is your chance to banish him!"
        const val NO_DAMAGE = "I can't deal any damage..."
        val ANGRY =
            mapOf(
                "soulbane_anger_unicorn" to "soulbane_anger_swordq",
                "soulbane_anger_bear" to "soulbane_anger_spearq",
                "soulbane_anger_rat" to "soulbane_anger_maceq",
                "soulbane_anger_goblin" to "soulbane_anger_axeq",
            )
    }
}
