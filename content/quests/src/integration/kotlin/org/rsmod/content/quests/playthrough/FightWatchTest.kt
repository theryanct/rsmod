package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.inv.HeldOpScript
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.stat
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.bigchompy.BigChompy
import org.rsmod.content.quests.bigchompy.BigChompy.Companion.BIG_CHOMPY
import org.rsmod.content.quests.impcatcher.ImpCatcher
import org.rsmod.content.quests.impcatcher.ImpCatcher.Companion.IMP_CATCHER
import org.rsmod.game.entity.Npc
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The combat bot never loses a fight by itself ([FightWatch]): its ammo, runes and charges don't run out, a setup it can't
 * fight with is named as one, and a fight it does lose says how it went.
 */
@Execution(ExecutionMode.SAME_THREAD)
class FightWatchTest {
    @Test
    fun GameTestState.`one arrow is enough for a whole fight`() =
        withDemon(CombatStats.END_GAME, weapon = "yew_shortbow", ammo = "rune_arrow", arrows = 1) { demon ->
            val said = assertFights { RealFight(this).fight(demon) }
            assertNull(said, "the fight")
            assertTrue(demon.hitpoints <= 0, "he has ${demon.hitpoints} left")
        }

    @Test
    fun GameTestState.`runes and charges are filled up, and nothing is given that the player lacks`() =
        withDemon(CombatStats.END_GAME, weapon = "tots_charged") {
            player.worn[RIGHT_HAND] = player.worn[RIGHT_HAND]!!.copy(vars = 500)
            player.inv[10] = InvObj(obj("chaosrune"), 3)
            player.inv[11] = InvObj(obj("coins"), 3)
            val supplies = EndlessSupplies(this, runes = true)
            player.worn[RIGHT_HAND] = player.worn[RIGHT_HAND]!!.copy(vars = 499)
            supplies.refill()
            assertEquals(500, player.worn[RIGHT_HAND]?.vars, "charges")
            assertEquals(EndlessSupplies.PLENTY, player.inv[10]?.count, "chaos runes")
            assertEquals(3, player.inv[11]?.count, "coins")
            assertNull(player.worn[Wearpos.Quiver.slot], "an empty quiver")
            player.worn[RIGHT_HAND] = null
            supplies.refill()
            assertNull(player.worn[RIGHT_HAND], "a weapon that was knocked away")
        }

    @Test
    fun GameTestState.`no weapon is an error of the setup`() =
        withDemon(CombatStats.MEDIUM, weapon = null) { refused(it, "no weapon in hand") }

    @Test
    fun GameTestState.`a bow without arrows is an error of the setup`() =
        withDemon(CombatStats.MEDIUM, weapon = "yew_shortbow") { refused(it, "no ammo for yew_shortbow") }

    @Test
    fun GameTestState.`a bow with bolts is an error of the setup`() =
        withDemon(CombatStats.MEDIUM, weapon = "yew_shortbow", ammo = "xbows_crossbow_bolts_runite") {
            refused(it, "the wrong ammo, xbows_crossbow_bolts_runite, for yew_shortbow")
        }

    @Test
    fun GameTestState.`no food is an error of the setup`() =
        withDemon(CombatStats.MEDIUM, weapon = "rune_scimitar", sharks = 0) { refused(it, "no shark in the inventory") }

    @Test
    fun GameTestState.`a prayer above the player's level is an error of the setup`() =
        withDemon(CombatStats(attack = 70, strength = 70, defence = 70, hitpoints = 70, ranged = 70, magic = 70, prayer = 10), weapon = "rune_scimitar") {
            refused(it, "protect_from_melee needs level 43 Prayer", pray = "protect_from_melee")
        }

    @Test
    fun GameTestState.`a monster above the player's Slayer level is an error of the setup`() =
        withDemon(CombatStats.MEDIUM, weapon = "rune_scimitar", npc = "molanisk") { refused(it, "molanisk needs level 39 Slayer") }

    @Test
    fun GameTestState.`an npc without Attack is an error of the setup`() =
        withDemon(CombatStats.MEDIUM, weapon = "rune_scimitar", npc = "hans") { refused(it, "hans has no Attack option") }

    /** Never next to him long enough to count as standing still, and never attacking: named when the time is up. */
    @Test
    fun GameTestState.`a player who runs about without attacking is named when the time is up`() =
        withDemon(CombatStats.END_GAME, weapon = "rune_scimitar") { demon ->
            val home = player.coords
            var ticks = 0
            val bot =
                RealFight(
                    this,
                    tick = {
                        player.telejump(home.translate(0, ticks++ % 2))
                        advance()
                    },
                    attack = {},
                )
            val said = assertFights { bot.fight(demon, maxTicks = FightWatch.LONG_QUIET + 10) }.orEmpty()
            assertTrue(TestSetupError.LABEL in said && "hadn't attacked greater_demon for" in said, said)
            assertEquals(demon.baseHitpointsLvl, demon.hitpoints, "his hitpoints")
        }

    /** Afterwards the counts from before are back, so a later step that needs more runes than were carried still fails. */
    @Test
    fun GameTestState.`after the fight the arrows and runes are what they were`() =
        withDemon(CombatStats.END_GAME, weapon = "yew_shortbow", ammo = "rune_arrow", arrows = 1) { demon ->
            player.inv[10] = InvObj(obj("chaosrune"), 3)
            assertNull(assertFights { RealFight(this).fight(demon) }, "the fight")
            assertEquals(1, player.worn[Wearpos.Quiver.slot]?.count, "arrows")
            assertEquals(3, player.inv.count(obj("chaosrune")), "chaos runes")
        }

    /** The weapon goes during the fight, as a boss may knock it away. */
    @Test
    fun GameTestState.`a player who stops attacking is an error of the setup, at once`() =
        withDemon(CombatStats.END_GAME, weapon = "yew_shortbow", ammo = "rune_arrow") { demon ->
            demon.baseHitpointsLvl = 5000
            demon.hitpoints = 5000
            var ticks = 0
            val bot =
                RealFight(
                    this,
                    tick = {
                        if (ticks++ == 20) player.worn[Wearpos.Quiver.slot] = null
                        advance()
                    },
                )
            val said = assertFights { bot.fight(demon) }.orEmpty()
            assertTrue(TestSetupError.LABEL in said && "no ammo for yew_shortbow" in said, said)
            assertTrue(ticks in 40..60, "stopped after $ticks ticks: $said")
        }

    /** Nothing of the map is loaded where he stands, so there is no way to him. */
    @Test
    fun GameTestState.`a boss out of reach is an error of the setup`() =
        withDemon(CombatStats.END_GAME, weapon = "rune_scimitar", distance = 40) { refused(it, "can't reach him with rune_scimitar") }

    /** Only an ogre bow hurts a chompy. */
    @Test
    fun GameTestState.`a weapon that can't hurt him is an error of the setup`() =
        onBossField("chompybird", BigChompy::class) { bird ->
            ready(CombatStats.END_GAME, "rune_scimitar", null, 0, sharks = 0)
            val said = assertFights { RealFight(this).fight(bird, harmless = true) }.orEmpty()
            assertTrue("chompybird takes no damage from rune_scimitar: the wrong weapon or style" in said, said)
            assertTrue(TestSetupError.LABEL_OR_GAME in said, said)
        }

    /** The playthroughs' fight step names it too, instead of fighting on until the time is up. */
    @Test
    fun GameTestState.`the fight step names a weapon that can't hurt him`() {
        val said =
            assertThrows(PlaythroughFailure::class.java) {
                    runPlaythrough(
                        playthrough(BIG_CHOMPY, BigChompy::class) {
                            combat = true
                            setCombatStats(CombatStats.END_GAME)
                            give("rune_scimitar")
                            wear("rune_scimitar")
                            fightToDeath("chompybird", CombatStats.END_GAME, at = IMP_SPAWN, maxTicks = 600)
                        }
                    )
                }
                .message
                .orEmpty()
        assertTrue(TestSetupError.LABEL_OR_GAME in said && "chompybird takes no damage from rune_scimitar" in said, said)
    }

    /** Asleep, in the air, changing form: nobody can attack him, so nobody stands idle. */
    @Test
    fun GameTestState.`a boss who can't be attacked for a while stops no test`() =
        withDemon(CombatStats.END_GAME, weapon = "rune_scimitar") { demon ->
            var ticks = 0
            val bot =
                RealFight(
                    this,
                    tick = {
                        if (++ticks == 10) demon.delay = demon.currentMapClock + PHASE
                        advance()
                    },
                )
            demon.baseHitpointsLvl = 400
            demon.hitpoints = 400
            assertNull(assertFights { bot.fight(demon) }, "the fight")
            assertTrue(ticks > 10 + PHASE, "over after $ticks ticks, before the phase was")
        }

    /** The same for a rule of his own that only the quest knows, here a player who waits for him to come down. */
    @Test
    fun GameTestState.`a phase the test names as safe is no standing still`() =
        withDemon(CombatStats.END_GAME, weapon = "rune_scimitar") { demon ->
            var ticks = 0
            fun inTheAir() = ticks in 10 until 10 + PHASE
            val bot =
                RealFight(
                    this,
                    tick = {
                        ticks++
                        if (inTheAir()) player.clearInteraction()
                        advance()
                    },
                    attack = { if (!inTheAir()) player.opNpc2(it) },
                    safe = { inTheAir() },
                )
            demon.baseHitpointsLvl = 400
            demon.hitpoints = 400
            assertNull(assertFights { bot.fight(demon) }, "the fight")
            assertTrue(ticks > 10 + PHASE, "over after $ticks ticks, before the phase was")
        }

    /** Immune for his first 90 ticks: more than a dozen hits land and do nothing, and that is his rule, not a wrong weapon. */
    @Test
    fun GameTestState.`hits for nothing in a phase in which he is immune stop no test`() =
        FinaleHits.recorded { hits ->
            onBossField("chompybird", BigChompy::class) { bird ->
                ready(CombatStats.END_GAME, "rune_scimitar", null, 0, sharks = 0)
                var ticks = 0
                val said = assertFights { RealFight(this, tick = { ticks++; advance() }).fight(bird, harmless = true) { ticks >= 90 } }
                assertNull(said, "the fight")
                assertTrue(hits.landedAtNpcs.size >= FightWatch.BLOCKED, "only ${hits.landedAtNpcs.size} hits landed")
                assertEquals(0, hits.atNpcs.sumOf { it.damage }, "damage")
            }
        }

    @Test
    fun GameTestState.`misses are no hits for nothing`() =
        FinaleHits.recorded { hits ->
            withDemon(CombatStats.END_GAME, weapon = "rune_scimitar") { demon ->
                demon.defenceLvl = 30_000
                var ticks = 0
                val said = assertFights { RealFight(this, tick = { ticks++; advance() }).fight(demon) { ticks >= 250 } }
                assertNull(said, "the fight")
                assertTrue(hits.atNpcs.size >= 40, "only ${hits.atNpcs.size} attacks")
                assertTrue(hits.landedAtNpcs.size < FightWatch.BLOCKED, "${hits.landedAtNpcs.size} hits landed")
            }
        }

    /** Only what the player fights with is filled up. */
    @Test
    fun GameTestState.`food, potions, health and prayer are never filled up`() =
        withDemon(CombatStats.MEDIUM, weapon = "rune_scimitar", sharks = 3) { demon ->
            player.inv[0] = InvObj(obj("4doseprayerrestore"), 1)
            player.setCurrentLevel(stats.hitpoints, 20)
            player.setCurrentLevel(stats.prayer, 5)
            EndlessSupplies(this, runes = true).refill()
            assertEquals(3, player.inv.count(obj("shark")), "sharks")
            assertEquals(1, player.inv.count(obj("4doseprayerrestore")), "potions")
            assertEquals(20 to 5, player.hitpoints to player.stat(stats.prayer), "health and prayer")
            assertEquals(demon.baseHitpointsLvl, demon.hitpoints, "his hitpoints")
        }

    @Test
    fun GameTestState.`a lost fight tells both sides in numbers, and isn't called an error of the setup`() =
        withDemon(WEAK, weapon = "bronze_sword", sharks = 1) { demon ->
            val said = assertFights { RealFight(this).fight(demon) }.orEmpty()
            for (part in listOf("the player died", "the player attacked ", "times, hit ", " damage, highest ", "he attacked ", "ate ", "drank ", "prayed for ")) {
                assertTrue(part in said, "'$part' in: $said")
            }
            assertFalse(TestSetupError.LABEL in said, said)
        }

    /** The playthroughs' own fight step has the same watch. */
    @Test
    fun GameTestState.`the fight step shoots on with one arrow, and names a bow without any`() {
        fun fight(arrows: Int) =
            runPlaythrough(
                playthrough(IMP_CATCHER, ImpCatcher::class) {
                    combat = true
                    setCombatStats(CombatStats.LOW)
                    give("yew_shortbow")
                    wear("yew_shortbow")
                    if (arrows > 0) {
                        give("rune_arrow", arrows)
                        wear("rune_arrow")
                    }
                    fightToDeath("imp", CombatStats.LOW, at = IMP_SPAWN, maxTicks = 600)
                }
            )
        fight(arrows = 1)
        val said = assertThrows(PlaythroughFailure::class.java) { fight(arrows = 0) }.message.orEmpty()
        assertTrue(TestSetupError.LABEL in said && "no ammo for yew_shortbow" in said, said)
    }

    /**
     * A spawn that runs out is no kill (Legends' Nezikchened leaves after 500 ticks): the fight step names it instead of
     * reading his empty slot as his death.
     */
    @Test
    fun GameTestState.`the fight step fails when he leaves alive, not killed`() {
        val said =
            assertThrows(PlaythroughFailure::class.java) {
                    runPlaythrough(
                        playthrough(IMP_CATCHER, ImpCatcher::class, ShortLivedSpawnScript::class) {
                            combat = true
                            setCombatStats(CombatStats.END_GAME)
                            give("rune_scimitar")
                            wear("rune_scimitar")
                            standAt(IMP_SPAWN, teleport = true)
                            server("a greater demon taken away after $SHORT_LIFE ticks, with too much health to kill in them") { player ->
                                ShortLivedSpawnScript.spawn(player.coords.translateX(1))
                            }
                            fightToDeath(SHORT_LIVED, CombatStats.END_GAME, at = IMP_SPAWN, maxTicks = 200, spawned = true)
                        }
                    )
                }
                .message
                .orEmpty()
        assertTrue("$SHORT_LIVED left after" in said && "not killed" in said, said)
    }

    /**
     * Spawns [SHORT_LIVED] with [SHORT_LIVED_HP] health and takes him away [SHORT_LIFE] ticks later, mid-fight, as a quest
     * script despawns its temp npc (TempSpawns on a re-talk). Not by a lifetime: NpcRepository keeps an npc that is hurt
     * and fighting past it (isMidFight; focused 52166845935: still fought after 200 ticks).
     */
    class ShortLivedSpawnScript
    @Inject
    constructor(private val npcTypes: NpcTypeList, private val npcRepo: NpcRepository) : PluginScript() {
        override fun ScriptContext.startup() {
            spawner = { at ->
                val npc = Npc(npcTypes.values.first { it.internalName == SHORT_LIVED }, at)
                npcRepo.add(npc, Int.MAX_VALUE)
                npc.baseHitpointsLvl = SHORT_LIVED_HP
                npc.hitpoints = SHORT_LIVED_HP
                spawned = npc
                ticksLeft = SHORT_LIFE
            }
            onEvent<GameLifecycle.LateCycle> {
                val npc = spawned ?: return@onEvent
                if (--ticksLeft > 0) return@onEvent
                spawned = null
                if (npc.isSlotAssigned) npcRepo.del(npc, Int.MAX_VALUE)
            }
        }

        companion object {
            @Volatile private var spawner: ((CoordGrid) -> Unit)? = null
            @Volatile private var spawned: Npc? = null
            @Volatile private var ticksLeft = 0

            fun spawn(at: CoordGrid) = (spawner ?: error("ShortLivedSpawnScript not loaded"))(at)
        }
    }

    /** The fight can't start: the [reason] is named before anybody has hit. */
    private fun GameTestScope.refused(demon: Npc, reason: String, pray: String? = null) {
        val said = assertFights { RealFight(this).fight(demon, pray) }.orEmpty()
        assertTrue(TestSetupError.LABEL in said && reason in said, said)
        assertEquals(demon.baseHitpointsLvl, demon.hitpoints, "his hitpoints")
    }

    /** What [fight] failed with; null: it was won. */
    private fun assertFights(fight: () -> Unit): String? =
        try {
            fight()
            null
        } catch (e: TestSetupError) {
            e.message
        } catch (e: IllegalStateException) {
            e.message
        }

    private fun GameTestState.withDemon(
        levels: CombatStats,
        weapon: String?,
        ammo: String? = null,
        arrows: Int = 100,
        sharks: Int = 15,
        distance: Int = 1,
        npc: String = "greater_demon",
        block: GameTestScope.(Npc) -> Unit,
    ) =
        onBossField(npc, listOf(HeldOpScript::class), distance) { demon ->
            ready(levels, weapon, ammo, arrows, sharks)
            block(demon)
        }

    private fun GameTestScope.ready(levels: CombatStats, weapon: String?, ammo: String?, arrows: Int, sharks: Int) {
        for ((stat, level) in levels.levels) {
            player.setBaseLevel(stat, level)
            player.setCurrentLevel(stat, level)
        }
        if (weapon != null) player.worn[RIGHT_HAND] = InvObj(obj(weapon), 1)
        if (ammo != null) player.worn[Wearpos.Quiver.slot] = InvObj(obj(ammo), arrows)
        for (slot in 0 until sharks) player.inv[slot + FOOD_FROM] = InvObj(obj("shark"), 1)
    }

    private fun GameTestScope.obj(name: String) = objTypes.types.getValue(PlaythroughNames.obj(name))

    private companion object {
        val RIGHT_HAND = Wearpos.RightHand.slot

        /** Longer than the watch's patience, and than a run about counts as an excuse. */
        const val PHASE = 80

        /** Behind the slots that the tests fill themselves. */
        const val FOOD_FROM = 12
        val WEAK = CombatStats(attack = 1, strength = 1, defence = 1, hitpoints = 10, ranged = 1, magic = 1, prayer = 1)

        const val SHORT_LIVED = "greater_demon"
        const val SHORT_LIFE = 20
        const val SHORT_LIVED_HP = 5000

        /** As PlaythroughCombatTest's. */
        val IMP_SPAWN = CoordGrid(3073, 3250, 0)
    }
}
