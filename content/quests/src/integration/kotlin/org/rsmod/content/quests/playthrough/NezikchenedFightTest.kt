package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.freeze.isFrozen
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.legends.LegendsQuest
import org.rsmod.content.quests.legends.LegendsQuest.Companion.LEGENDS_QUEST
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.endure
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.flag.CollisionFlag

/** What is special about Nezikchened's three fights in Legends' Quest, from the Wiki's quest page and quick guide. */
@Execution(ExecutionMode.SAME_THREAD)
class NezikchenedFightTest {
    /** Quest page: behind the desk he switches "to Magic attacks". */
    @Test
    fun GameTestState.`he casts spells while the player is out of reach`() =
        FinaleHits.recorded { hits ->
            onBossField(DEMON, LegendsQuest::class, distance = 8) { boss ->
                val seen = fightsPlayer(boss, ticks = 20) { hits.all.isNotEmpty() }
                assertEquals(HitType.Magic, hits.all.firstOrNull()?.type, "his first attack, from 8 tiles: $seen")
            }
        }

    /** Quick guide: "drained to 1/10 of your level at the beginning of the fight"; too slow, and it happens again. */
    @Test
    fun GameTestState.`the first fight takes the prayer down to a tenth of the level`() =
        scene { _ ->
            repeat(2) {
                prayer(40)
                firstFight()
                prayerIs(6, "after the binding book, 40 of 60 before")
                relogHere(restart = false)
            }
        }

    /** Quest page, after the Holy Force spell: "At the start of the battle, your Prayer will be halved"; and again if too slow. */
    @Test
    fun GameTestState.`the second fight after the spell halves what is left of the prayer`() =
        scene { _ ->
            secondFightBySpell()
            prayerIs(20, "after Holy Force, 40 of 60 before")
            relogHere(restart = false)
            prayer(40)
            npcOp("boulder_legends", "Push", at = SOURCE_BOULDER)
            prayerIs(20, "when the fight starts over, 40 of 60 before")
        }

    /** His own page, without the spell: "Just like before, he drains the player's prayer". */
    @Test
    fun GameTestState.`the second fight after the dagger takes it down to a tenth`() =
        scene { _ ->
            setVarp("legendsquest", LegendsQuest.BARGAINED)
            setVarp("legends_progress", LegendsQuest.VIYELDI_SLAIN)
            give("deathdaggerdone")
            standAt(SOURCE_STAND, teleport = true)
            prayer(40)
            npcOp("boulder_legends", "Push", at = SOURCE_BOULDER)
            prayerIs(6, "after giving him the dagger, 40 of 60 before")
        }

    /** Quest page, the long path: "he will hit four times before the fight", the player can't move, and he drains the prayer. */
    @Test
    fun GameTestState.`the last fight starts with four free hits and a drained prayer`() =
        scene { hits ->
            totem(progress = 0)
            endure(8)
            server("four free hits") {
                assertTrue(hits.demon.size >= 4, "his hits by the end of his speech: ${hits.demon}")
                assertTrue(hits.demon.all { hit -> hit <= 18 }, "over his max hit: ${hits.demon}")
            }
            endure(4)
            prayerIs(6, "in the last fight, 40 of 60 before")
        }

    /** Teleporting works while he speaks, and a death ends up far away too. */
    @Test
    fun GameTestState.`who is gone while he speaks keeps the prayer and gets no more hits`() =
        scene { _ ->
            totem(progress = 0)
            server("gone during the speech") {
                assertTrue(it.isFrozen(), "he has already finished speaking")
                it.coords = AWAY_FROM_TOTEM
            }
            idle(2) // what was about to land
            prayer(40)
            idle(14)
            server("untouched") {
                assertEquals(listOf(40, 99), listOf(it.stat(stats.prayer), it.hitpoints), "prayer and hitpoints, far from him")
            }
        }

    /** Poison can kill from afar. */
    @Test
    fun GameTestState.`a hero who dies after the player left brings nobody to the player`() =
        scene { _ ->
            totem(progress = LegendsQuest.VIYELDI_SLAIN)
            endure(12)
            server("the hero dies, the player is away") {
                it.coords = AWAY_FROM_TOTEM
                FinaleSight.hit(HEROES[0], it, checkNotNull(FinaleSight.npc(HEROES[0])) { "no hero" }.hitpoints)
            }
            endure(16)
            server("nobody came along") {
                assertEquals(emptyList<String>(), (HEROES + DEMON).filter { name -> FinaleSight.npc(name) != null }, "here now")
            }
            totem(progress = LegendsQuest.VIYELDI_SLAIN or (1 shl 22))
            endure(12)
            server("the next hero, back at the totem") {
                assertEquals(listOf(HEROES[1]), HEROES.filter { name -> FinaleSight.npc(name) != null }, "here now")
            }
        }

    @Test
    fun GameTestState.`his last bolt doesn't reach who is away`() =
        scene { hits ->
            firstFight()
            server("he dies, the player is away") {
                it.coords = LegendsQuest.OCTAGRAM_INSIDE.translate(-30, 0)
                FinaleSight.hit(DEMON, it, checkNotNull(FinaleSight.npc(DEMON)) { "he isn't here" }.hitpoints)
            }
            endure(10)
            expectState(LegendsQuest.FREED)
            server("no bolt") { assertEquals(emptyList<Int>(), hits.bolts, "bolts") }
        }

    /** Quest page: "it is highly recommended to turn on Protect from Melee before replacing the totem". */
    @Test
    fun GameTestState.`Protect from Melee stops the free hits`() =
        scene { hits ->
            server("Protect from Melee") { VarPlayerIntMapSetter.set(it, varbits.protect_from_melee, 1) }
            totem(progress = 0)
            endure(8)
            server("no damage") {
                assertTrue(hits.demon.size >= 4, "his hits by the end of his speech: ${hits.demon}")
                assertEquals(setOf(0), hits.demon.take(4).toSet(), "through the prayer")
            }
        }

    /** Quest page, the short path: after each hero "the interlude repeats", with four free hits; only then he drains the prayer. */
    @Test
    fun GameTestState.`on the dark path he hits four times before each hero and before his own fight`() =
        scene { hits ->
            totem(progress = LegendsQuest.VIYELDI_SLAIN)
            endure(12)
            for ((i, hero) in HEROES.withIndex()) {
                server("before $hero") {
                    assertEquals(4 * (i + 1), hits.demon.size, "his free hits so far: ${hits.demon}")
                    assertEquals(40, it.stat(stats.prayer), "prayer, he hasn't fought yet")
                    FinaleSight.hit(hero, it, checkNotNull(FinaleSight.npc(hero)) { "no $hero" }.hitpoints)
                }
                endure(16)
            }
            server("before his own fight") { assertTrue(hits.demon.size >= 16, "his hits so far: ${hits.demon}") }
            prayerIs(6, "in his own fight, 40 of 60 before")
        }

    /** Quest page: "You are immobile while he is speaking". */
    @Test
    fun GameTestState.`the player can't walk while he speaks before the last fight`() =
        scene { _ ->
            totem(progress = 0)
            server("held") { assertTrue(it.isFrozen(), "the player can walk away") }
            endure(12)
            server("free again") { assertFalse(it.isFrozen(), "the player still can't walk") }
        }

    /** Quest page: "going from the strongest to weakest"; and who then leaves "will not have to fight them again upon returning". */
    @Test
    fun GameTestState.`the heroes come strongest first, and never again once beaten`() =
        scene { _ ->
            totem(progress = LegendsQuest.VIYELDI_SLAIN)
            endure(12)
            for (hero in HEROES) {
                server("$hero is next") {
                    assertEquals(listOf(hero), HEROES.filter { name -> FinaleSight.npc(name) != null }, "here now")
                    FinaleSight.hit(hero, it, checkNotNull(FinaleSight.npc(hero)).hitpoints)
                }
                endure(16)
            }
            relogHere(restart = false)
            useOnLoc("thtotempole", "lg_ord_totem_pole", near = TOTEM, radius = 1, expectDialogue = true)
            endure(12)
            server("only he is here") {
                assertEquals(emptyList<String>(), HEROES.filter { name -> FinaleSight.npc(name) != null }, "heroes who came back")
                assertEquals(1, FinaleSight.count(DEMON), "of him")
            }
        }

    /** Killed while he still speaks: his death brings the next hero, once. */
    @Test
    fun GameTestState.`killed while he speaks, he brings the hero once`() =
        scene { _ ->
            totem(progress = LegendsQuest.VIYELDI_SLAIN)
            server("he dies") { FinaleSight.hit(DEMON, it, checkNotNull(FinaleSight.npc(DEMON)).hitpoints) }
            endure(16)
            server("one hero") {
                assertEquals(1, FinaleSight.count(HEROES.first()), "of the first hero")
                assertEquals(0, FinaleSight.count(DEMON), "of him")
            }
        }

    /** Dying while he speaks ends up far away: no more hits reach the player, the speech isn't drained into them, and he comes again. */
    @Test
    fun GameTestState.`who dies while he speaks gets no more hits, and meets him again at the totem`() =
        scene { hits ->
            totem(progress = 0)
            server("a lethal hit during the speech") { player ->
                assertTrue(player.isFrozen(), "he has already finished speaking")
                player.setFeature(Feature.InfiniteHealth, false)
                player.queueHit(delay = 1, type = HitType.Typeless, damage = 200)
            }
            idle(15)
            var seen = 0
            server("dead, and back in Lumbridge") { player ->
                assertTrue(player.coords.chebyshevDistance(RESPAWN) <= 2, "at ${player.coords}")
                player.setFeature(Feature.InfiniteHealth, true)
                seen = hits.demon.size
            }
            prayer(40)
            idle(14)
            server("untouched") {
                assertEquals(seen, hits.demon.size, "his hits after the death: ${hits.demon}")
                assertEquals(listOf(40, 99), listOf(it.stat(stats.prayer), it.hitpoints), "prayer and hitpoints, in Lumbridge")
            }
            totem(progress = 0)
            server("he speaks again") {
                assertTrue(it.isFrozen(), "the player can walk away")
                assertEquals(1, FinaleSight.count(DEMON), "of him")
            }
        }

    /** A logout while he speaks takes him away: nothing of his lands after it, and the totem brings him again. */
    @Test
    fun GameTestState.`who logs out while he speaks gets no more hits, and meets him again at the totem`() =
        scene { hits ->
            totem(progress = 0)
            server("held") { assertTrue(it.isFrozen(), "he has already finished speaking") }
            relogHere(restart = false)
            var seen = 0
            server("he is gone") {
                assertEquals(0, FinaleSight.count(DEMON), "of him after the logout")
                seen = hits.demon.size
            }
            prayer(40)
            idle(14)
            server("untouched") {
                assertEquals(seen, hits.demon.size, "his hits after the logout: ${hits.demon}")
                assertEquals(listOf(40, 99), listOf(it.stat(stats.prayer), it.hitpoints), "prayer and hitpoints, after the logout")
            }
            totem(progress = 0)
            server("he speaks again") {
                assertTrue(it.isFrozen(), "the player can walk away")
                assertEquals(1, FinaleSight.count(DEMON), "of him")
            }
        }

    /** Killed while he speaks before his own fight: that is his last defeat, and his drain never comes. */
    @Test
    fun GameTestState.`killed while he speaks before the last fight, he is slain and drains nothing`() =
        scene { _ ->
            totem(progress = 0)
            server("he dies") { FinaleSight.hit(DEMON, it, checkNotNull(FinaleSight.npc(DEMON)) { "he isn't here" }.hitpoints) }
            idle(16)
            expectState(LegendsQuest.DEMON_SLAIN)
            server("gone, the prayer kept") {
                assertEquals(0, FinaleSight.count(DEMON), "of him")
                assertEquals(40, it.stat(stats.prayer), "prayer, his drain would take it to 6")
            }
        }

    /** Quest page: the last Fire Blast goes through Protect from Magic. His own page: "upwards of 20"; ours was at most 15. It leaves 1 (our choice). */
    @Test
    fun GameTestState.`his last bolt does up to 20, through Protect from Magic`() =
        scene { hits ->
            server("Protect from Magic") { VarPlayerIntMapSetter.set(it, varbits.protect_from_magic, 1) }
            repeat(8) {
                firstFight()
                server("he dies") { FinaleSight.hit(DEMON, it, checkNotNull(FinaleSight.npc(DEMON)) { "he isn't here" }.hitpoints) }
                endure(10)
                expectState(LegendsQuest.FREED)
            }
            server("the bolts") {
                assertEquals(8, hits.bolts.size, "bolts: ${hits.bolts}")
                assertTrue(hits.bolts.max() in 16..20, "the hardest of ${hits.bolts}")
            }
        }

    /** He covers nine tiles: none of them in a wall or on the player. */
    @Test
    fun GameTestState.`he appears beside the player with all of him on free ground`() =
        scene { _ ->
            firstFight()
            stands("in the octagram")
            server("inside the flames") {
                val at = checkNotNull(FinaleSight.npc(DEMON)).coords
                assertTrue(at.x in 2789..2794 && at.z in 9325..9330, "he is at $at, partly outside the octagram")
            }
            relogHere(restart = false)
            secondFightBySpell()
            stands("at the source")
            relogHere(restart = false)
            totem(progress = 0)
            stands("at the totem")
        }

    private lateinit var map: (CoordGrid) -> Int

    private fun PlaythroughBuilder.stands(where: String) =
        server("where he is, $where") { player ->
            val boss = checkNotNull(FinaleSight.npc(DEMON)) { "he isn't here: $where" }
            val covered = (0..2).flatMap { dx -> (0..2).map { dz -> boss.coords.translate(dx, dz) } }
            assertTrue(player.coords !in covered, "$where he is at ${boss.coords}, on top of the player at ${player.coords}")
            val blocked = covered.filter { map(it) and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK or CollisionFlag.GROUND_DECOR) != 0 }
            assertEquals(emptyList<CoordGrid>(), blocked, "$where he is at ${boss.coords}, with these tiles in something solid")
        }

    private fun PlaythroughBuilder.firstFight() {
        setVarp("legendsquest", LegendsQuest.PURE_WATER)
        if (!given) give("book_of_binding")
        given = true
        standAt(LegendsQuest.OCTAGRAM_INSIDE, teleport = true)
        useOnNpc("book_of_binding", "ungadulu_good")
    }

    private var given = false

    private fun PlaythroughBuilder.secondFightBySpell() {
        setVarp("legendsquest", LegendsQuest.BARGAINED)
        give("holyforce")
        standAt(SOURCE_STAND, teleport = true)
        npcOp("boulder_legends", "Push", at = SOURCE_BOULDER, options = listOf("I don't have the dagger."))
        prayer(40)
        heldOp("holyforce", "Cast Spell", expectDialogue = true)
    }

    private fun PlaythroughBuilder.totem(progress: Int) {
        setVarp("legendsquest", LegendsQuest.POOL_RESTORED)
        setVarp("legends_progress", progress)
        give("thtotempole")
        standAt(TOTEM_STAND, teleport = true)
        prayer(40)
        useOnLoc("thtotempole", "lg_ord_totem_pole", near = TOTEM, radius = 1, expectDialogue = true)
    }

    private fun PlaythroughBuilder.prayer(points: Int) =
        server("$points prayer points, full health") {
            it.statMap.setCurrentLevel(stats.prayer, points.toByte())
            it.statMap.setCurrentLevel(stats.hitpoints, 99.toByte())
        }

    private fun PlaythroughBuilder.prayerIs(points: Int, whenever: String) =
        server("prayer $whenever") { assertEquals(points, it.stat(stats.prayer), "prayer $whenever") }

    /** A player with 99 health, 60 Prayer and no Auto Retaliate, at the quest's three places with their real walls. */
    private fun GameTestState.scene(steps: PlaythroughBuilder.(DemonHits) -> Unit) {
        val real = checkNotNull(realCollision()) { "no real map loaded" }
        map = { real[it.x, it.z, it.level] }
        given = false
        val hits = DemonHits()
        val previous = CombatHooks.listener
        CombatHooks.listener = hits
        try {
            runPlaythrough(
                playthrough(LEGENDS_QUEST, LegendsQuest::class, TempSpawnsScript::class, PlayerDeathScript::class, FinaleSight::class, FightWorld::class, CaveMap::class) {
                    combat = true
                    setLevel("hitpoints", 99)
                    setLevel("prayer", 60)
                    setVarp("option_nodef", 1)
                    // In a new test world's first ticks everyone counts as just out of a fight.
                    idle(20)
                    timedRun("a logout takes him away") { steps(hits) }
                }
            ) {
                CaveMap.load(real, 2752..2815, 9280..9343)
                CaveMap.load(real, 2368..2431, 4672..4735)
                CaveMap.load(real, 2816..2879, 2880..2943)
            }
        } finally {
            CombatHooks.listener = previous
        }
    }

    /** [demon]: the damage of each of his hits at the player, also 0. [bolts]: of the hits that come from nobody, as his last bolt does. */
    private class DemonHits(private val rest: FinaleHits = FinaleHits()) : CombatListener by rest {
        val demon = ArrayList<Int>()
        val bolts = ArrayList<Int>()

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            rest.hitQueued(target, hit, delay)
            if (target !is Player) return
            val boss: Npc? = FinaleSight.npc(DEMON)
            if (hit.type == HitType.Typeless) {
                bolts += hit.damage
            } else if (boss != null && hit.isFromNpc && hit.hitmark.npcSlot == boss.slotId) {
                demon += hit.damage
            }
        }
    }

    private companion object {
        const val DEMON = "nezikchened"
        /** Combat levels 106, 100 and 92. */
        val HEROES = listOf("san_tojalon", "irvig_senay", "ranalph_devere")
        val SOURCE_STAND = CoordGrid(2391, 4681, 0)
        val SOURCE_BOULDER = CoordGrid(2392, 4678, 0)
        val TOTEM = CoordGrid(2852, 2917, 0)
        val TOTEM_STAND = CoordGrid(2853, 2916, 0)
        /** Further away than anything of his reaches, but near enough for him to go on: npcs far from every player sleep. */
        val AWAY_FROM_TOTEM = TOTEM_STAND.translate(-30, 0)
        /** PlayerDeath's default respawn (0_50_50_21_18). */
        val RESPAWN = CoordGrid(3221, 3218, 0)
    }
}
