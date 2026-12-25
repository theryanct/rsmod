package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.gemstonecrab.GEMSTONE_CRAB
import org.rsmod.content.bosses.gemstonecrab.GemstoneCrabScript
import org.rsmod.content.bosses.gemstonecrab.GemstoneCrabState
import org.rsmod.content.bosses.gemstonecrab.Quadrant
import org.rsmod.content.bosses.spec.BossSpecException
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.bosses.toolkit.BossTopDamage
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The Gemstone Crab (specs/gemstone_crab.toml, gemstonecrab/GemstoneCrab.kt; Wiki "Gemstone Crab"), and the two keys
 * added for him, `undying` and `[top_damage_reward]`: who uses them, what is refused, what they do and what happens
 * without them. His round on the empty test map: he comes up at his first nest, every blow leaves him full, his bar is
 * the time left, his attack hits only the quadrant he faces (never the centre tile), he burrows after his stay, leaves
 * his shell for the top 16, and comes up at another nest; the shell is mined for three gems and goes after 150 ticks.
 */
@Execution(ExecutionMode.SAME_THREAD)
class GemstoneCrabTest {
    class Deps @Inject constructor(val state: GemstoneCrabState, val top: BossTopDamage)

    @Test
    fun `only the gemstone crab uses undying and top_damage_reward`() {
        val users = BossSpecLoader.loadAll().filter { it.npc.undying || it.topDamageReward != null }.map { it.key }.toSet()
        check(users == setOf(GEMSTONE_CRAB)) { "bosses using undying or top_damage_reward: $users" }
        val crab = BossSpecLoader.load(GEMSTONE_CRAB)
        check(crab.npc.undying) { "his spec lost undying" }
        val reward = checkNotNull(crab.topDamageReward) { "his spec lost top_damage_reward" }
        check(reward.count == 16 && reward.ticks == 150 && reward.remains == "gemstone_crab_remains") { "his reward: $reward" }
    }

    @Test
    fun `an undying or top_damage_reward that could never work is refused`() {
        val good = specText()
        BossSpecLoader.parseText("crab", good)
        val bad =
            listOf(
                "npc.undying: [drops] never drop" to good.replace("[arena]", "[drops]\ntable = \"x\"\n\n[arena]"),
                "npc.undying: death_ticks never happens" to good.replace("undying = true", "undying = true\ndeath_ticks = 4"),
                "top_damage_reward needs ticks" to good.replace("ticks = 150\n", ""),
                "top_damage_reward.count is from 1 to 64" to good.replace("count = 16", "count = 0"),
                "top_damage_reward.ticks is above 0" to good.replace("ticks = 150", "ticks = 0"),
            )
        for ((expected, text) in bad) {
            val message = runCatching { BossSpecLoader.parseText("crab", text) }.exceptionOrNull()
            check(message is BossSpecException && expected in message.message.orEmpty()) { "$expected: $message" }
        }
    }

    @Test
    fun GameTestState.`every blow leaves him full and counts for the player who dealt it`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val crab = comeUp(deps)
            player.placeAt(beside(crab, Quadrant.West))
            crab.queueHit(player, 1, HitType.Melee, 50)
            advance(ticks = 2)
            check(crab.hitpoints == crab.baseHitpointsLvl) { "a 50 left him at ${crab.hitpoints} of ${crab.baseHitpointsLvl}" }
            check(crab.isSlotAssigned && deps.state.crab === crab) { "he is gone after a blow" }
            check(deps.top.damage(crab, player) == 50) { "the player's damage counted ${deps.top.damage(crab, player)}" }
        }

    @Test
    fun GameTestState.`without undying a blow takes his hitpoints as any npc's`() =
        runInjectedGameTest(Deps::class, FightModule, *WITHOUT_ENGINE) { deps ->
            val crab = comeUp(deps)
            player.placeAt(beside(crab, Quadrant.West))
            crab.queueHit(player, 1, HitType.Melee, 50)
            advance(ticks = 2)
            check(crab.hitpoints == crab.baseHitpointsLvl - 50) { "without the engine: ${crab.hitpoints} of ${crab.baseHitpointsLvl}" }
        }

    @Test
    fun GameTestState.`his attack hits the quadrant he faces, not the centre tile or another side`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val crab = comeUp(deps)
            val spot = mapOf("faced" to beside(crab, Quadrant.North), "centre" to centre(crab), "other side" to beside(crab, Quadrant.South))
            for ((where, at) in spot) {
                player.placeAt(at)
                player.setCurrentLevel(stats.hitpoints, 99)
                val hits = hitsOnPlayer(crab) {
                    deps.state.facing = Quadrant.North
                    deps.state.attacks = 0
                    deps.state.ticks = 0
                    advance(ticks = SPEED)
                }
                val expected = if (where == "faced") 1 else 0
                check(hits == expected) { "$where ($at, he at ${crab.coords}): $hits of his attacks, expected $expected" }
            }
        }

    @Test
    fun GameTestState.`after his stay he burrows, leaves his shell to the top 16 and comes up at another nest`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val crab = comeUp(deps)
            val first = deps.state.nest
            player.placeAt(centre(crab))
            player.setBossAutoPrayer(false)
            deps.top.add(crab, player, 500)
            // Sixteen players who dealt more than a 17th: only the 17th is left out.
            val others = (1..17).map { Player() }
            for ((i, other) in others.withIndex()) deps.top.add(crab, other, 100 - i)
            deps.state.ticks = GemstoneCrabState.STAY_TICKS - 1
            advance(ticks = 1)
            val heard = client.mapOf(MessageGame::message)
            check(deps.state.crab == null && !crab.isSlotAssigned) { "he didn't burrow after his stay" }
            check(deps.state.nest != first) { "he comes up at the nest he left, ${deps.state.nest}" }
            check(!under(crab, player.coords)) { "the player under him wasn't shoved out: at ${player.coords}" }
            check("The burrowing crab forces you out of its way." in heard) { "no shove message: $heard" }
            check(heard.any { "enough understanding of the crab to mine" in it }) { "no reward message: $heard" }
            val shell = checkNotNull(deps.state.shell) { "no shell" }
            check(shell.isSlotAssigned && shell.type.internalName == "gemstone_crab_remains") { "the shell: ${shell.type.internalName}" }
            check(shell.coords == crab.coords) { "the shell at ${shell.coords}, he was at ${crab.coords}" }
            check(deps.top.mayTake(shell, player)) { "the top player may not mine" }
            check(others.take(15).all { deps.top.mayTake(shell, it) }) { "one of the next 15 may not mine" }
            check(!deps.top.mayTake(shell, others.last())) { "the 17th may mine" }
            advance(ticks = GemstoneCrabState.BURROW_TICKS + 1)
            val next = checkNotNull(deps.state.crab) { "he never came up again" }
            check(next.coords == GemstoneCrabState.NESTS[deps.state.nest].southWest) { "he came up at ${next.coords}" }
            advance(ticks = SHELL_TICKS - GemstoneCrabState.BURROW_TICKS)
            check(!shell.isSlotAssigned) { "the shell is still there ${SHELL_TICKS + 1} ticks on" }
        }

    @Test
    fun GameTestState.`a top player mines three gems with a pickaxe; one outside the top is refused`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val crab = comeUp(deps)
            player.placeAt(beside(crab, Quadrant.West))
            player.setBaseLevel(stats.mining, 99)
            player.setCurrentLevel(stats.mining, 99)
            player.inv[0] = InvObj(objTypes.values.first { it.internalName == "rune_pickaxe" })
            deps.state.ticks = GemstoneCrabState.STAY_TICKS - 1
            advance(ticks = 1)
            val shell = checkNotNull(deps.state.shell) { "no shell" }
            // He never hit this crab: refused.
            player.opNpc1(shell)
            advance(ticks = MINE_WAIT)
            val refused = client.mapOf(MessageGame::message)
            check(refused.any { "not great enough to mine its shell" in it }) { "no refusal: $refused" }
            check(gems() == 0) { "mined without a share" }
            // At the next nest he hits the crab: three gems from that shell, once.
            val next = comeUp(deps, again = true)
            player.placeAt(beside(next, Quadrant.West))
            deps.top.add(next, player, 1)
            deps.state.ticks = GemstoneCrabState.STAY_TICKS - 1
            advance(ticks = 1)
            val shell2 = checkNotNull(deps.state.shell) { "no second shell" }
            check(shell2 !== shell && deps.top.mayTake(shell2, player)) { "the player may not mine the second shell" }
            player.opNpc1(shell2)
            advance(ticks = MINE_WAIT)
            check(gems() == 3) { "${gems()} gems from the shell: ${client.mapOf(MessageGame::message)}" }
            player.opNpc1(shell2)
            advance(ticks = MINE_WAIT)
            check(gems() == 3) { "mined twice: ${gems()} gems" }
        }

    /** His first nest (or the next, [again]), with the map's zones there; he comes up on the next tick. */
    private fun GameTestScope.comeUp(deps: Deps, again: Boolean = false): Npc {
        for (nest in GemstoneCrabState.NESTS) for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(nest.southWest.translate(dx, dz))
        if (again) advance(ticks = GemstoneCrabState.BURROW_TICKS + 1) else advance(ticks = 1)
        val crab = checkNotNull(deps.state.crab) { "he didn't come up" }
        check(crab.coords == GemstoneCrabState.NESTS[deps.state.nest].southWest) { "he came up at ${crab.coords}" }
        return crab
    }

    /** The [CombatHooks] hits he queued on the player while [block] ran. */
    private fun GameTestScope.hitsOnPlayer(crab: Npc, block: () -> Unit): Int {
        var hits = 0
        val previous = CombatHooks.listener
        CombatHooks.listener =
            object : CombatListener {
                override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
                    if (target === player && hit.isFromNpc && hit.hitmark.npcSlot == crab.slotId) hits++
                }

                override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) {}

                override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {}

                override fun attackDelay(player: Player, cycles: Int) {}

                override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) {}
            }
        try {
            block()
        } finally {
            CombatHooks.listener = previous
        }
        return hits
    }

    private fun GameTestScope.gems(): Int = player.inv.filterNotNull().count { objTypes[it].internalName.orEmpty().startsWith("uncut_") }

    private companion object {
        /** specs/gemstone_crab.toml's attack speed. */
        const val SPEED = 7
        /** His shell's ticks ([top_damage_reward]). */
        const val SHELL_TICKS = 150
        /** Walking beside the shell and one swing of the pickaxe. */
        const val MINE_WAIT = 10

        fun specText(): String =
            checkNotNull(GemstoneCrabTest::class.java.getResourceAsStream("/org/rsmod/content/bosses/specs/gemstone_crab.toml")) {
                "gemstone_crab.toml not on the classpath"
            }.bufferedReader().use { it.readText() }

        fun centre(crab: Npc): CoordGrid = crab.coords.translate(crab.size / 2, crab.size / 2)

        fun under(crab: Npc, at: CoordGrid): Boolean =
            at.x in crab.coords.x until crab.coords.x + crab.size && at.z in crab.coords.z until crab.coords.z + crab.size

        /** The tile just outside his body on [side], in line with his centre. */
        fun beside(crab: Npc, side: Quadrant): CoordGrid {
            val c = centre(crab)
            val out = crab.size / 2 + 1
            return when (side) {
                Quadrant.North -> c.translate(0, out)
                Quadrant.South -> c.translate(0, -out)
                Quadrant.East -> c.translate(out, 0)
                Quadrant.West -> c.translate(-out, 0)
            }
        }

        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> =
            Class.forName("org.rsmod.api.combat.scripts.$name").kotlin as KClass<out PluginScript>

        val WITHOUT_ENGINE: Array<KClass<out PluginScript>> =
            arrayOf(
                script("PvNCombatScript"),
                script("NvPCombatScript"),
                script("NpcRetaliateScript"),
                WeaponAttackStylesScript::class,
                WeaponAttackTypesScript::class,
                NpcHitScript::class,
                PlayerHitScript::class,
                NpcDeathScript::class,
                PrayerTabScript::class,
                BossToolkitScript::class,
                GemstoneCrabScript::class,
            )

        val SCRIPTS: Array<KClass<out PluginScript>> = WITHOUT_ENGINE + BossSpecEngineScript::class
    }

    private object FightModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
            install(PrayerModule())
        }
    }
}
