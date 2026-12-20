package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.components
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.interact.NpcTInteractions
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.ui.IfOverlayButton
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.barcrawl.Barcrawl.Companion.BARCRAWL
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.horrorfromthedeep.HorrorFromTheDeep
import org.rsmod.content.quests.horrorfromthedeep.HorrorFromTheDeep.Companion.HORROR_FROM_THE_DEEP
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.endure
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.restored
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.comp.ComponentTypeList
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.ui.Component
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.StepValidator
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * An area of the test world with its real walls, and nobody in it: earlier tests leave the tiles they stood on blocked.
 * Also the clicks on a spell and on an item in the inventory.
 */
internal class CaveMap
@Inject
constructor(
    private val collision: CollisionFlagMap,
    private val npcT: NpcTInteractions,
    private val componentTypes: ComponentTypeList,
) : PluginScript() {
    override fun ScriptContext.startup() {
        current = this@CaveMap
    }

    private fun copy(real: CollisionFlagMap, xs: IntRange, zs: IntRange, level: Int) {
        val standing = CollisionFlag.BLOCK_NPCS or CollisionFlag.BLOCK_PLAYERS
        for (x in xs) {
            for (z in zs) {
                if (!real.isZoneAllocated(x, z, level)) continue
                collision.allocateIfAbsent(x, z, level)
                collision.remove(x, z, level, standing)
                collision.add(x, z, level, real[x, z, level] and standing.inv())
            }
        }
    }

    companion object {
        private lateinit var current: CaveMap

        /** Without [xs] and [zs]: the Dagannoth Mother's cave. */
        fun load(real: CollisionFlagMap, xs: IntRange = 2504..2535, zs: IntRange = 10000..10031, level: Int = 0) =
            current.copy(real, xs, zs, level)

        fun cast(player: Player, spell: String, on: Npc) {
            val type = current.componentTypes[Component(PlaythroughNames.component("magic_spellbook:$spell"))]
            current.npcT.interact(player, on, type, -1, null)
        }

        /** The inventory click on [name]'s first option (Wield). */
        fun wield(scope: GameTestScope, player: Player, name: String) {
            val type = scope.objTypes.types.getValue(PlaythroughNames.obj(name))
            val slot = player.inv.indices.firstOrNull { player.inv[it]?.id == type.id } ?: return
            scope.eventBus.publish(IfOverlayButton(player, components.inv_items, slot, type, IfButtonOp.Op3))
        }
    }
}

/**
 * The Dagannoth Mother's fight in Horror from the Deep, in her own cave. Set by hand: the quest's stage, the
 * Barcrawl, level 99 combat stats, no Auto Retaliate, and the player's place at the top of the cave's ladder.
 * Hitpoints are refilled every tick in place of food.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DagannothMotherFightTest {
    /**
     * Next to the player she attacks exactly as she did before she had colours ([BossFightLog]): the same
     * animations, hits, damage and speed. Left out, because it is new: her colours and what she says.
     */
    @Test
    fun GameTestState.next_to_the_player_she_attacks_as_recorded() =
        BossBaseline.check("dagannoth_mother", SERIES.map { checkNotNull(fight(it, away = emptyList())) })

    /**
     * From afar, on the cave's real map: in each of her colours she shoots that colour's spines, two hits of up to 12
     * with each attack. The colours come in the Wiki's order, 30 ticks each, and she calls out and the player is told.
     */
    @Test
    fun GameTestState.`from afar she shoots in all six colours and says each change`() {
        val far = FightSeries("from afar", near = false, attacks = 110, levels = LOW_DEFENCE)
        // Hits, animations and shouts are logged while a tick runs, under the number of the one before; the rest after it.
        val lines =
            checkNotNull(fight(far, away = AWAY)).lines.map {
                val text = it.substringAfter(' ')
                it.substringBefore(' ').toInt() + (if (DURING.any(text::startsWith)) 1 else 0) to text
            }
        val changes = lines.filter { it.second.startsWith("boss form: ") }.map { (tick, text) -> tick to text.substringAfter("-> ") }
        println("changes $changes")
        assertTrue(changes.size >= 12, "two rounds of colours: $changes")
        val order = generateSequence(0) { (it + 1) % ORDER.size }.drop(1).take(changes.size).map { form(ORDER[it]) }.toList()
        assertEquals(order, changes.map { it.second }, "her colours, after white")
        assertEquals(setOf(30), changes.zipWithNext { a, b -> b.first - a.first }.toSet(), "ticks a colour lasts")
        for ((tick, form) in changes) {
            val said = lines.filter { it.first == tick }.map { it.second }
            val (name, call) = SAYS.getValue(form.substringAfterLast('_'))
            assertTrue("message The Dagannoth changes to $name..." in said && "shout $call" in said, "$form at tick $tick: $said")
        }
        for (colour in ORDER) {
            // Not the tick of the change itself: the attack may come before it.
            val ticks = changes.filter { it.second == form(colour) }.flatMap { it.first + 1..it.first + 29 }.toSet()
            val shown = lines.filter { it.first in ticks }.map { it.second }
            val spines = shown.filter { it.startsWith("projectile ") }.map { Regex("id=(\\d+)").find(it)!!.groupValues[1].toInt() }
            val hits = shown.filter { it.startsWith("hit ") }.map { it.split(' ') }
            println("$colour: ${spines.size} spines, hits ${hits.map { it[2] }}")
            assertTrue(spines.size >= 5, "$colour: ${spines.size} attacks")
            assertEquals(setOf(SPINES.getValue(colour)), spines.toSet(), "$colour: the spines shown")
            assertEquals(setOf("Ranged"), hits.map { it[1] }.toSet(), "$colour: kinds of hit")
            assertEquals(2 * spines.size, hits.size, "$colour: hits for ${spines.size} attacks")
            assertTrue(hits.all { it[2].toInt() in 0..12 }, "$colour: $hits")
            val anims = shown.filter { it.startsWith("anim ") }.map { it.split(' ')[1] }.toSet()
            assertEquals(setOf("horror_dagannoth_rangeattack"), anims, "$colour: animations")
        }
        val damage = lines.filter { it.second.startsWith("hit Ranged") }.map { it.second.split(' ')[2].toInt() }
        assertEquals(12, damage.max(), "her hardest hit")
    }

    /**
     * On the cave's real map, from every tile the player can walk to (the ladder, around Jossik, where the first
     * dagannoth died): she fits where she comes, isn't on top of them, and can walk from there to the ladder.
     */
    @Test
    fun GameTestState.`wherever the player stands she comes where there is room`() {
        val map = checkNotNull(realCollision()) { "no real map loaded" }
        val walk = StepValidator(map)
        fun reach(from: CoordGrid, size: Int): Set<CoordGrid> {
            val seen = linkedSetOf(from)
            val todo = ArrayDeque(seen)
            while (todo.isNotEmpty()) {
                val at = todo.removeFirst()
                for ((dx, dz) in listOf(0 to 1, 1 to 0, 0 to -1, -1 to 0)) {
                    val next = at.translate(dx, dz)
                    if (HorrorFromTheDeep.inCave(next) && walk.canTravel(at.level, at.x, at.z, dx, dz, size) && seen.add(next)) todo += next
                }
            }
            return seen
        }
        val tiles = reach(CAVE, size = 1)
        assertTrue(tiles.size > 200, "the whole cave: ${tiles.size} tiles")
        assertTrue(HorrorFromTheDeep.hasRoom(map, CAVE.translate(0, 1)), "room at the foot of the ladder")
        val hers = reach(CAVE.translate(0, 1), size = 3).filter { HorrorFromTheDeep.hasRoom(map, it) }.toSet()
        val spots = tiles.associateWith { HorrorFromTheDeep.motherSpot(map, it) }
        assertEquals(emptyMap<CoordGrid, CoordGrid>(), spots.filterValues { it !in hers }, "no room, or cut off")
        val onTop = spots.filter { (at, spot) -> at.x - spot.x in 0..2 && at.z - spot.z in 0..2 }
        assertEquals(emptyMap<CoordGrid, CoordGrid>(), onTop, "on top of the player")
        assertEquals(CAVE.translate(0, 1), spots[CAVE], "from the ladder: right next to the player")
        val straight = spots.count { (at, spot) -> spot == at.translate(0, 1) }
        println("${tiles.size} tiles, right north of the player on $straight")
    }

    /** Every kind of attack on every colour, through the game's own rule for hits on her. */
    @Test
    fun GameTestState.`each colour is hurt by its own attack only`() =
        mother {
            server("every attack, in all six colours") { player ->
                val boss = boss()
                val seen = LinkedHashSet<String>()
                val wrong = LinkedHashSet<String>()
                repeat(200) {
                    val colour = boss.visType.internalName.orEmpty().substringAfterLast('_')
                    seen += colour
                    for ((hurts, type, spell) in ATTACKS) {
                        boss.hitpoints = FULL
                        val obj = spell?.let { name -> scope.objTypes.types.getValue(PlaythroughNames.obj(name)) }
                        val hit = boss.queueHit(player, 1, type, 10, FightWorld.modifier, sourceSecondary = obj)
                        val expected = if (hurts == colour) 10 else 0
                        if (hit.damage != expected) wrong += "$type $spell on $colour: ${hit.damage}, not $expected"
                    }
                    player.restored()
                    scope.advance()
                }
                assertEquals(ORDER.toSet(), seen, "the colours she had")
                assertEquals(emptySet<String>(), wrong)
            }
        }

    @Test fun GameTestState.`killed while white, the quest is done`() { killedWhile("air") }

    @Test fun GameTestState.`killed while blue, the quest is done`() { killedWhile("water") }

    @Test fun GameTestState.`killed while orange, the quest is done`() { killedWhile("melee") }

    @Test fun GameTestState.`killed while brown, the quest is done`() { killedWhile("earth") }

    @Test fun GameTestState.`killed while red, the quest is done`() { killedWhile("fire") }

    @Test fun GameTestState.`killed while green, the quest is done`() { killedWhile("ranged") }

    /** A hit right for the old colour that lands just before, on and after the change still kills her, and counts. */
    @Test
    fun GameTestState.`a hit on its way when she changes still counts`() {
        val diedAs = (1..4).map { delay -> delay to killedWhile("water", ticksIn = 28, delay = delay) }
        println("died as $diedAs")
        assertEquals(setOf("water", "melee"), diedAs.map { it.second }.toSet(), "lands before and after the change: $diedAs")
    }

    @Test
    fun GameTestState.`up the ladder the fight waits, and nobody is told of her colours`() =
        FinaleHits.recorded { hits ->
            mother {
                lateinit var boss: Npc
                server("hurt her") { boss = boss().also { npc -> strike(it, npc, "air", 20) } }
                endure(3)
                climbOut()
                endure(5)
                server("out of her reach, she goes on changing") { player ->
                    val before = hits.all.size
                    val heard = ArrayList<String>()
                    val colours = LinkedHashSet<String>()
                    repeat(70) {
                        scope.advance()
                        heard += scope.client.filterIsInstance<MessageGame>().map { it.message }
                        colours += boss().visType.internalName.orEmpty()
                    }
                    assertTrue(colours.size >= 2, "$colours")
                    assertEquals(emptyList<String>(), heard.filter { "Dagannoth" in it })
                    assertEquals(0, hits.all.size - before, "hits on the player at ${player.coords}")
                    assertTrue(boss.hitpoints < FULL, "she is as hurt as she was: ${boss.hitpoints}")
                }
                expectState(HorrorFromTheDeep.BABY_DEAD)
                climbDown()
                server("the same one attacks again") {
                    assertSame(boss, boss())
                    attacks(it)
                }
            }
        }

    @Test
    fun GameTestState.`after the player dies she is still there to be fought`() =
        mother {
            lateinit var boss: Npc
            server("a lethal hit") { player ->
                boss = boss()
                strike(player, boss, "air", 20)
                player.setFeature(Feature.InfiniteHealth, false)
                player.queueHit(delay = 1, type = HitType.Typeless, damage = 200)
            }
            idle(15)
            server("dead, and back in Lumbridge") { player ->
                assertTrue(player.coords.chebyshevDistance(RESPAWN) <= 2, "at ${player.coords}")
                player.setFeature(Feature.InfiniteHealth, true)
            }
            expectState(HorrorFromTheDeep.BABY_DEAD)
            standAt(LADDER_TOP, teleport = true)
            climbDown()
            server("the same one attacks again") {
                assertSame(boss, boss())
                attacks(it)
            }
        }

    @Test
    fun GameTestState.`a logout takes her away, and the ladder brings a new one`() =
        mother {
            lateinit var boss: Npc
            server("hurt her") { boss = boss().also { npc -> strike(it, npc, "air", 20) } }
            endure(40)
            relogHere(restart = false)
            expectState(HorrorFromTheDeep.BABY_DEAD)
            server("she is gone") { assertNull(FinaleSight.npc(MOTHER)) }
            climbOut()
            climbDown()
            server("a new one, white and unhurt") { aNewOne(boss, it) }
        }

    /** A player who uses the wrong attacks leaves her unhurt. */
    @Test
    fun GameTestState.`unhurt, she stays for as long as she attacks`() =
        mother {
            server("her time runs out") { player ->
                val boss = boss()
                FinaleSight.leavesIn(boss, 20)
                repeat(130) {
                    player.restored()
                    scope.advance()
                }
                assertTrue(FinaleSight.npc(MOTHER) === boss, "the same one: ${FinaleSight.look(player, MOTHER)}")
                assertEquals(FULL, boss.hitpoints)
                attacks(player)
            }
        }

    /** Her spines are a special, not one of the game's own attacks. */
    @Test
    fun GameTestState.`each shot from afar keeps her too`() =
        mother {
            server("her time is nearly up at each shot") { player ->
                val boss = boss()
                val left = ArrayList<Int>()
                repeat(80) {
                    val far = AWAY.maxBy { it.chebyshevDistance(boss.coords) }
                    if (player.coords.chebyshevDistance(boss.coords) <= 5) with(scope) { player.telejump(far) }
                    val ready = boss.actionDelay
                    FinaleSight.leavesIn(boss, 20)
                    player.restored()
                    scope.advance()
                    val shot = boss.actionDelay > ready && player.coords.chebyshevDistance(boss.coords) > 4
                    if (shot) left += boss.lifecycleDelCycle - boss.currentMapClock
                }
                println("ticks left after each shot: $left")
                assertTrue(left.size >= 3, "shots: $left")
                assertTrue(left.all { it >= 90 }, "ticks left after each shot: $left")
            }
        }

    /** The 1000 ticks she stays don't end a fight; a minute after it they do. */
    @Test
    fun GameTestState.`she stays past ten minutes while she is fought, and goes once left alone`() =
        mother {
            lateinit var boss: Npc
            server("a fight of more than ten minutes") { player ->
                boss = boss()
                repeat(1_060) {
                    player.restored()
                    boss.hitpoints = FULL - 30
                    scope.advance()
                    check(boss.isSlotAssigned) { "she left in the middle of the fight" }
                }
                attacks(player)
            }
            climbOut()
            // At the top of the ladder the player is still within the 17 tiles in which she doesn't give up.
            standAt(UPSTAIRS, teleport = true)
            idle(120)
            server("she is gone") { assertNull(FinaleSight.npc(MOTHER), FinaleSight.look(it, MOTHER)) }
            expectState(HorrorFromTheDeep.BABY_DEAD)
            standAt(LADDER_TOP, teleport = true)
            climbDown()
            server("a new one, white and unhurt") { aNewOne(boss, it) }
        }

    /** Ours, not the Wiki's: in OSRS the cave is each player's own. */
    @Test
    fun GameTestState.`a kill that is mostly another player's gives nobody anything, and she comes back`() =
        mother {
            lateinit var boss: Npc
            lateinit var other: Player
            server("another player does most of it") { player ->
                boss = boss()
                boss.hitpoints = FULL
                other = scope.registerPlayer(JOINS, uuid = 777L)
                strike(other, boss, "air", FULL - 20)
                strike(player, boss, "air", 20)
            }
            endure(12)
            server("she is dead") { assertNull(FinaleSight.npc(MOTHER), FinaleSight.look(it, MOTHER)) }
            expectState(HorrorFromTheDeep.BABY_DEAD)
            expectNotCarrying("horror_casket")
            server("nothing for the other player") { assertEquals(0, FinaleSight.progress(other, "horrorquest")) }
            climbOut()
            climbDown()
            server("a new one, white and unhurt") { aNewOne(boss, it) }
        }

    /** The whole quest, and then her, with clicks only: the spell, the sword or the bow that hurts the colour she has. */
    @Test
    fun GameTestState.`the quest from start to end, changing attacks with her colours`() =
        FinaleHits.recorded { hits ->
            inCave {
                with(HorrorFromTheDeepPlaythroughTest) { toMother() }
                for ((rune, count) in RUNES) give(rune, count)
                give("rune_scimitar")
                give("yew_shortbow")
                give("rune_arrow", 100)
                setVarp("option_nodef", 1)
                climbOut()
                standAt(LADDER_TOP, teleport = true)
                server("only what the fight does counts") { hits.atNpcs.clear() }
                climbDown()
                val fought = ArrayList<String>()
                var hurt = 0
                wear("rune_arrow")
                fightUntil(
                    MOTHER, "she is dead", CombatStats.END_GAME, at = CAVE, maxTicks = 600, spawned = true, then = emptyList(),
                ) { player, boss ->
                    if (player.hitpoints < 99) hurt++
                    player.restored()
                    val colour = boss.visType.internalName.orEmpty().substringAfterLast('_')
                    val changed = fought.lastOrNull() != colour
                    if (boss.hitpoints > 0) {
                        if (changed) fought += colour
                        val spell = BOLTS[colour]
                        if (changed && colour == "melee") CaveMap.wield(scope, player, "rune_scimitar")
                        if (changed && colour == "ranged") CaveMap.wield(scope, player, "yew_shortbow")
                        if (spell != null) {
                            if (changed || player.interaction == null) CaveMap.cast(player, spell, boss)
                        } else if (changed) {
                            with(scope) { player.opNpc2(boss) }
                        }
                    }
                    boss.hitpoints <= 0 || !boss.isSlotAssigned
                }
                server("with more than one kind of attack, against a boss that fought back") {
                    val useful = hits.atNpcs.filter { hit -> hit.damage > 0 }.groupingBy { hit -> hit.type }.eachCount()
                    println("colours $fought, hits that hurt her $useful, hurt the player $hurt times")
                    assertTrue(fought.size >= 3, "$fought")
                    assertTrue(useful.keys.containsAll(listOf(HitType.Magic, HitType.Melee)), "$useful")
                    assertTrue(hurt >= 3, "she hurt the player $hurt times")
                }
                expectComplete()
                expectCarrying("horror_casket")
            }
        }

    /* Her fight */

    /**
     * She dies of one hit, made [ticksIn] ticks after the player has seen her turn [colour] and landing [delay] ticks
     * later; until then her hitpoints are refilled. Returns the colour she had when she died.
     */
    private fun GameTestState.killedWhile(colour: String, ticksIn: Int = 0, delay: Int = 1): String {
        var diedAs = ""
        mother {
            var since = -1
            fightUntil(MOTHER, "she is dead", CombatStats.END_GAME, at = CAVE, maxTicks = 400, spawned = true, then = emptyList()) { player, boss ->
                player.restored()
                if (since < ticksIn) {
                    if (boss.hitpoints > 0) boss.hitpoints = FULL
                    since = if (boss.visType.internalName == form(colour)) since + 1 else -1
                    if (since == ticksIn) strike(player, boss, colour, 200, delay)
                }
                if (boss.hitpoints <= 0 && diedAs.isEmpty()) diedAs = boss.visType.internalName.orEmpty().substringAfterLast('_')
                boss.hitpoints <= 0 || !boss.isSlotAssigned
            }
            expectComplete()
            expectCarrying("horror_casket")
            expectNear(CoordGrid(2516, 10002, 0), radius = 1)
        }
        if (ticksIn == 0) assertEquals(colour, diedAs, "the colour she died in")
        return diedAs
    }

    private fun GameTestState.fight(series: FightSeries, away: List<CoordGrid>): BossFightLog? {
        var log: BossFightLog? = null
        mother { server("record ${series.name}") { log = BossFightLog(scope, boss(), FightWorld.repo, series, away).record() } }
        return log
    }

    private fun boss(): Npc = checkNotNull(FinaleSight.npc(MOTHER)) { "the mother isn't here" }

    /** [by] hits [boss] with the attack that hurts [colour]; it lands [delay] ticks later. */
    private fun strike(by: Player, boss: Npc, colour: String, damage: Int, delay: Int = 1) {
        val (type, spell) = HURT_BY.getValue(colour)
        val obj = spell?.let { name -> scope.objTypes.types.getValue(PlaythroughNames.obj(name)) }
        val hit = boss.queueHit(by, delay, type, damage, FightWorld.modifier, sourceSecondary = obj)
        boss.heroPoints(by, minOf(hit.damage, boss.hitpoints))
    }

    /** She goes for [player], within a few ticks. */
    private fun attacks(player: Player) {
        val seen =
            (1..ATTACKS_WITHIN).map {
                player.restored()
                scope.advance()
                FinaleSight.look(player, MOTHER)
            }
        check(FinaleSight.target(MOTHER) === player && boss().actionDelay > 0) { "she doesn't attack:\n${seen.joinToString("\n")}" }
    }

    private fun aNewOne(old: Npc, player: Player) {
        val now = boss()
        assertNotSame(old, now)
        assertEquals(MOTHER, now.visType.internalName)
        assertEquals(FULL, now.hitpoints)
        assertNotNull(now.interaction, "who she fights")
        attacks(player)
    }

    /* Where it happens */

    /** The test world; set at the start of each playthrough (these tests run one at a time). */
    private lateinit var scope: GameTestScope

    private fun PlaythroughBuilder.climbDown() {
        locOp(
            HorrorFromTheDeepPlaythroughTest.CAVE_LADDER, "Climb",
            near = HorrorFromTheDeepPlaythroughTest.CAVE_LADDER_TOP, radius = 1,
        )
        expectNpc(MOTHER, near = CAVE, radius = 12)
    }

    private fun PlaythroughBuilder.climbOut() {
        locOp("horror_ladder_base2", "Climb", near = CoordGrid(2515, 10007, 0), radius = 2)
        expectNear(LADDER_TOP, radius = 0)
    }

    /** Down the cave's ladder with the first dagannoth dead: she comes by herself. */
    private fun GameTestState.mother(block: PlaythroughBuilder.() -> Unit) = inCave {
        completeOtherQuest(BARCRAWL)
        forceState(HorrorFromTheDeep.BABY_DEAD)
        for (stat in listOf("attack", "strength", "defence", "hitpoints", "magic", "ranged")) setLevel(stat, 99)
        setVarp("option_nodef", 1)
        // In a new test world's first ticks everyone counts as just out of a fight, and the cave is single combat.
        idle(20)
        standAt(LADDER_TOP, teleport = true)
        climbDown()
        server("she attacks by herself") { attacks(it) }
        block()
    }

    private fun GameTestState.inCave(block: PlaythroughBuilder.() -> Unit) {
        val real = realCollision()
        runPlaythrough(
            playthrough(
                HORROR_FROM_THE_DEEP, HorrorFromTheDeep::class, TempSpawnsScript::class, PlayerDeathScript::class,
                FinaleSight::class, FightWorld::class, CaveMap::class,
            ) {
                combat = true
                timedRun("a logout in the cave takes her away") { block() }
            }
        ) {
            scope = this
            CaveMap.load(checkNotNull(real) { "no real map loaded" })
        }
    }

    private companion object {
        const val MOTHER = "horror_dagganoth_air"
        const val FULL = 120
        const val ATTACKS_WITHIN = 12
        val LADDER_TOP = CoordGrid(2515, 10005, 0)
        /** The Lighthouse's ground floor. */
        val UPSTAIRS = CoordGrid(2510, 3644, 0)
        /** The foot of the ladder. */
        val CAVE = CoordGrid(2515, 10008, 0)
        val JOINS = CoordGrid(2518, 10013, 0)
        /** Open floor on three sides of the cave. */
        val AWAY = listOf(CoordGrid(2524, 10022, 0), CoordGrid(2511, 10020, 0), CoordGrid(2526, 10015, 0))
        /** PlayerDeath's default respawn (0_50_50_21_18). */
        val RESPAWN = CoordGrid(3221, 3218, 0)

        /** The Wiki's order (its transcript): white, blue, orange, brown, red, green. */
        val ORDER = listOf("air", "water", "melee", "earth", "fire", "ranged")

        fun form(colour: String) = "horror_dagganoth_$colour"

        /** Wiki "Transcript:Horror from the Deep": the colour's name and what she calls out. */
        val SAYS =
            mapOf(
                "air" to ("white" to "Tktktktktktkt"),
                "water" to ("blue" to "Krrrrrrk"),
                "melee" to ("orange" to "Chkhkhkhkhk"),
                "earth" to ("brown" to "Krrrrrrssssssss"),
                "fire" to ("red" to "Sssssrrrkkkkk"),
                "ranged" to ("green" to "Krkrkrkrkrkrkrkr"),
            )
        /** The cache's horror_spines_travel_<colour>. */
        val SPINES = mapOf("air" to 295, "water" to 296, "fire" to 297, "earth" to 298, "ranged" to 299, "melee" to 300)
        val HURT_BY =
            mapOf(
                "air" to (HitType.Magic to "01_wind_strike"),
                "water" to (HitType.Magic to "65_water_wave"),
                "melee" to (HitType.Melee to null),
                "earth" to (HitType.Magic to "29_earth_bolt"),
                "fire" to (HitType.Magic to "59_fire_blast"),
                "ranged" to (HitType.Ranged to null),
            )
        /** An attack: the colour it hurts (none: not even one), its type and its spell. */
        val ATTACKS =
            listOf(
                Triple("air", HitType.Magic, "17_wind_bolt"),
                Triple("water", HitType.Magic, "23_water_bolt"),
                Triple("earth", HitType.Magic, "29_earth_bolt"),
                Triple("fire", HitType.Magic, "35_fire_bolt"),
                Triple("melee", HitType.Melee, null),
                Triple("ranged", HitType.Ranged, null),
                Triple("none", HitType.Magic, "58_ice_rush"),
                Triple("none", HitType.Magic, null),
                Triple("none", HitType.Typeless, null),
            )
        val DURING = listOf("hit ", "anim ", "shout ")
        val BOLTS = mapOf("air" to "wind_bolt", "water" to "water_bolt", "earth" to "earth_bolt", "fire" to "fire_bolt")
        val RUNES = mapOf("airrune" to 500, "waterrune" to 200, "earthrune" to 300, "firerune" to 400, "chaosrune" to 200)

        val LOW_DEFENCE = CombatStats(attack = 60, strength = 60, defence = 1, hitpoints = 99, ranged = 60, magic = 1, prayer = 60)
        val ARMOURED = CombatStats(attack = 75, strength = 75, defence = 75, hitpoints = 99, ranged = 75, magic = 75, prayer = 75)
        val RUNE =
            mapOf(
                Wearpos.Hat to "rune_full_helm",
                Wearpos.Torso to "rune_platebody",
                Wearpos.Legs to "rune_platelegs",
                Wearpos.LeftHand to "rune_kiteshield",
                Wearpos.RightHand to "abyssal_whip",
            )
        val NEW = listOf("boss form", "shout", "message")

        /** The starts are a million random numbers apart: separate stretches. */
        val SERIES =
            listOf(
                FightSeries("near, no defence, from start 1", near = true, attacks = 400, levels = LOW_DEFENCE, leftOut = NEW),
                FightSeries("near, no defence, from start 2", near = true, attacks = 400, levels = LOW_DEFENCE, start = 1_000_000, leftOut = NEW),
                FightSeries("near, no defence, from start 3", near = true, attacks = 400, levels = LOW_DEFENCE, start = 2_000_000, leftOut = NEW),
                FightSeries("near, rune armour, levels 75", near = true, attacks = 200, levels = ARMOURED, worn = RUNE, leftOut = NEW),
                FightSeries("near, protection prayers", near = true, attacks = 100, levels = LOW_DEFENCE, protected = true, leftOut = NEW),
            )
    }
}
