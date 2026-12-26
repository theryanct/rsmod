package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.rsmod.api.config.refs.huntmodes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.areas.misc.worldspawns.WikiAggression
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.endure
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.restored
import org.rsmod.content.skills.herblore.Herblore
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcHuntRules
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * One check for every quest boss who is there for one player: he fights, stays while he does, goes when he is left alone or
 * the player logs out, gives nothing for another player's kill, can be met again each time, and is beaten in a real fight.
 * On the real map. Set by hand: no Auto Retaliate, and, up to that last fight, level 99 combat stats and hitpoints refilled
 * every tick. The last fight is won with [kit]: its levels, gear, food and prayer, and nothing refilled ([RealFight]).
 */
internal class PersonalBossFight(
    private val quest: QuestDef,
    private val scripts: List<KClass<out PluginScript>>,
    /** His npc, and his hitpoints by the Wiki. */
    private val boss: String,
    private val full: Int,
    /** Where he appears, and the part of the map around it. */
    private val at: CoordGrid,
    private val xs: IntRange,
    private val zs: IntRange,
    /** The quest's state, and what the player has, before they meet him. */
    private val ready: PlaythroughBuilder.() -> Unit,
    /** The clicks that bring him. */
    private val meet: PlaythroughBuilder.() -> Unit,
    /** True whenever he is gone without the player having beaten him. */
    private val gone: PlaythroughBuilder.() -> Unit = {},
    /** True once the player has beaten him, and every form after him. */
    private val won: PlaythroughBuilder.() -> Unit,
    /** What the player beats him with. */
    private val kit: FightKit,
    /** What he turns into when he is beaten, one after the other, each fought on with what is left of the food. */
    private val forms: List<NextForm> = emptyList(),
    /** He goes when his time is up, also while he attacks, as long as nobody has hurt him. */
    private val leaves: Boolean = false,
    /** He doesn't attack before he is attacked. */
    private val waits: Boolean = false,
    /** What both players fight him with; a quest's own weapon also beats him, in place of the one in [kit]. */
    private val weapon: String = DEFAULT_WEAPON,
    /** Logging back in brings a new one at once, where the player logged out. */
    private val returns: Boolean = false,
    /** He sees the player by himself, as on the live server (aggressive_npcs.tsv). */
    private val hunts: Boolean = false,
    /**
     * Opt-in, for a boss one weapon can't beat (a `prayer_switch`): how the last fight is fought, with the same
     * [RealFight] and the player; it ends with him dead. Default: [RealFight.fight] with [kit] to his death.
     */
    private val winBy: (RealFight.(Npc, Player) -> Unit)? = null,
) {
    /** [npc], who comes when the one before him is dead; [before]: what is true by then. */
    class NextForm(val npc: String, val before: PlaythroughBuilder.() -> Unit)

    private lateinit var scope: GameTestScope
    private lateinit var hits: FinaleHits

    fun play(state: GameTestState) {
        val map = checkNotNull(state.realCollision()) { "no real map loaded" }
        val all = scripts + listOf(Herblore::class, TempSpawnsScript::class, FinaleSight::class, FightWorld::class, CaveMap::class)
        var hunter: Int? = null
        try {
            FinaleHits.recorded { recorded ->
                hits = recorded
                state.runPlaythrough(
                    playthrough(quest, *all.toTypedArray()) {
                        combat = true
                        ready()
                        for (stat in listOf("attack", "strength", "defence", "hitpoints", "magic", "ranged")) setLevel(stat, 99)
                        give(weapon)
                        wear(weapon)
                        setVarp("option_nodef", 1)
                        // In a new test world's first ticks everyone counts as just out of a fight.
                        idle(20)
                        timedRun("a logout takes him away") { fights() }
                    }
                ) {
                    scope = this
                    CaveMap.load(map, xs, zs, at.level)
                    if (hunts) {
                        check(boss in WikiAggression.load().map { it.first }) { "$boss isn't in aggressive_npcs.tsv" }
                        val type = npcTypes.values.first { it.internalName == boss }
                        // Shared by all tests in this JVM: a rule that is there already stays.
                        if (NpcHuntRules.huntMode(type.id, null) == null) {
                            NpcHuntRules.setHunt(type.id, huntmodes.constant_melee.id, type.huntRange)
                            hunter = type.id
                        }
                    }
                }
            }
        } finally {
            hunter?.let(NpcHuntRules::clearHunt)
        }
    }

    private fun PlaythroughBuilder.fights() {
        leftAlone()
        loggedOut()
        beatenByAnother()
        beaten()
    }

    private fun PlaythroughBuilder.leftAlone() {
        meet()
        server(if (leaves) "he goes when his time is up" else "he stays for as long as he attacks, and goes once left alone") { player ->
            val first = boss()
            assertEquals(full, first.hitpoints, "hitpoints")
            attacks(player)
            FinaleSight.leavesIn(first, 20)
            if (!leaves) {
                repeat(130) { tick(player) }
                assertSame(first, FinaleSight.npc(boss), FinaleSight.look(player, boss))
                attacks(player)
                with(scope) { player.telejump(AWAY) }
                FinaleSight.leavesIn(first, 20)
            }
            repeat(130) { tick(player) }
            assertNull(FinaleSight.npc(boss), FinaleSight.look(player, boss))
        }
        isGone()
    }

    private fun PlaythroughBuilder.loggedOut() {
        meet()
        server("a new one, hurt") { player ->
            aNewOne(player)
            FinaleSight.hit(boss, player, 5)
        }
        endure(3)
        relogHere(restart = false)
        if (!returns) return isGone()
        endure(3)
        server("a new one after the login") {
            assertEquals(1, FinaleSight.count(boss), "of him in the world")
            assertEquals(full, boss().hitpoints, "hitpoints")
        }
    }

    private fun PlaythroughBuilder.beatenByAnother() {
        lateinit var other: Player
        var before = 0
        meet()
        server("he hurts the player") { player ->
            aNewOne(player)
            var hurt = 0
            for (i in 1..HURTS_WITHIN) {
                tick(player)
                if (player.hitpoints < 99) hurt++
                if (hurt == 2) break
            }
            assertEquals(2, hurt, "times in $HURTS_WITHIN ticks")
        }
        server("another player does most of it") { player ->
            before = player.questState(quest)
            other = scope.registerPlayer(player.coords.translate(-2, 0), uuid = 777L)
            other.worn[Wearpos.RightHand.slot] = player.worn[Wearpos.RightHand.slot]
            FinaleSight.hit(boss, other, full - 5)
            FinaleSight.hit(boss, player, 5)
        }
        endure(12)
        isGone()
        server("nothing for either of them") {
            assertEquals(before to 0, it.questState(quest) to other.questState(quest))
        }
    }

    private fun PlaythroughBuilder.beaten() {
        if (weapon != DEFAULT_WEAPON) give(weapon)
        with(kit) { pack(weapon.takeIf { it != DEFAULT_WEAPON }) }
        lateinit var fight: RealFight
        server("rested") { player ->
            for ((stat, level) in kit.gear.stats.levels) player.statMap.setCurrentLevel(stat, level.toByte())
            if (kit.drained) player.statMap.setCurrentLevel(stats.prayer, 1.toByte())
            fight = RealFight(scope, food = kit.gear.food)
        }
        meet()
        server("$boss is beaten with $kit") { player ->
            assertEquals(1, FinaleSight.count(boss), "of him in the world")
            assertEquals(full, boss().hitpoints, "hitpoints")
            if (hunts) boss().infoProtocol = ShownNpcInfo
            fightOn(fight, boss)
        }
        for (form in forms) {
            form.before(this)
            server("${form.npc} is beaten with what is left") { fightOn(fight, form.npc) }
        }
        server("how it went") { println("WON-FIGHT $boss: ${fight.result}; $kit") }
        idle(8)
        won()
    }

    private fun fightOn(fight: RealFight, name: String) {
        for (i in 1..FORM_WITHIN) if (FinaleSight.npc(name) == null) scope.advance()
        val npc = checkNotNull(FinaleSight.npc(name)) { "$name never came" }
        val by = winBy
        if (by != null && name == boss) fight.by(npc, scope.player) else fight.fight(npc, kit.pray, maxTicks = 2000)
        // The quest hears of it when he has finished dying.
        for (i in 1..DIES_WITHIN) if (npc.isSlotAssigned) scope.advance()
        check(!npc.isSlotAssigned) { "$name is dead, but still here" }
    }

    private fun PlaythroughBuilder.isGone() {
        endure(8)
        server("he is gone") { assertNull(FinaleSight.npc(boss), FinaleSight.look(it, boss)) }
        gone()
    }

    private fun boss(): Npc = checkNotNull(FinaleSight.npc(boss)) { "$boss isn't here" }

    private fun aNewOne(player: Player) {
        assertEquals(1, FinaleSight.count(boss), "of him in the world")
        assertEquals(full, boss().hitpoints, "hitpoints")
        attacks(player)
    }

    private fun tick(player: Player) {
        player.restored()
        scope.advance()
    }

    /** He goes for [player] and hits at them, also if it misses. */
    private fun attacks(player: Player) {
        if (waits && FinaleSight.target(boss) == null) FinaleSight.strike(boss, player, 1)
        // An npc only looks for players while somebody's client shows him; the test world has no clients.
        if (hunts) boss().infoProtocol = ShownNpcInfo
        val before = hits.all.size
        val seen = ArrayList<String>()
        for (i in 1..ATTACKS_WITHIN) {
            tick(player)
            seen += FinaleSight.look(player, boss)
            if (hits.all.size > before && FinaleSight.target(boss) === player) break
        }
        check(FinaleSight.target(boss) === player && hits.all.size > before) { "he doesn't attack:\n${seen.joinToString("\n")}" }
    }

    private object ShownNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private companion object {
        const val ATTACKS_WITHIN = 25
        const val HURTS_WITHIN = 600
        const val FORM_WITHIN = 20
        const val DIES_WITHIN = 20
        const val DEFAULT_WEAPON = "rune_scimitar"

        /** Far from all of them: Lumbridge. */
        val AWAY = CoordGrid(3221, 3218, 0)
    }
}
