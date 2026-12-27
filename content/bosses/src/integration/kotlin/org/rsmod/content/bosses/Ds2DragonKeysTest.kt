package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.config.refs.varps
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.poison.setPoisonValue
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.spec.SpecEffect
import org.rsmod.content.bosses.toolkit.BossAttackRules
import org.rsmod.content.bosses.toolkit.BossMovesScript
import org.rsmod.content.bosses.toolkit.BossSpecAttacks
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.SelfStartingBosses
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
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The keys made for Dragon Slayer II's adamant and rune dragons, on their own specs, each opt-in: Blood Forfeit (a hit's
 * `current_hp_percent`, the hits' `self_cost_percent`), the poison bomb's `immune_damage` with `split`, Life Leech's
 * `heal_by_damage` in an immediate special, and the electric bolts (a quest_boss's `lasting_pool` with `around_player`
 * and `worn_damage`). Each: what it does, what happens without it, and what is refused. That no other boss changes is
 * the EVERY_SPEC_TESTS classes' (and BossToolkitKeysTest's list of who uses the keys).
 */
@Execution(ExecutionMode.SAME_THREAD)
class Ds2DragonKeysTest {
    class Deps @Inject constructor(val attacks: BossSpecAttacks, val moves: BossMovesScript, val ai: AiPlayerInteractions)

    /**
     * Wiki "Mithril dragon", Attacks: physical 60% (melee beside the player, ranged if not), magic 40%; "If the chosen
     * style was ranged or magic, a 20% chance is then rolled for the attack to be replaced with a dragonfire attack".
     * So beside him 60 melee, 32 magic, 8 fire; from afar 48 ranged, 32 magic, 20 fire.
     */
    @Test
    fun `the mithril dragon rolls dragonfire only after a ranged or magic pick`() {
        val attacks = BossSpecLoader.load("ds2_mithril_dragon").attacks
        fun weights(reach: String) =
            attacks.filter { it.distance == null || it.distance == reach }.groupBy { it.style }.mapValues { (_, a) -> a.sumOf { it.weight } }
        val near = weights("near")
        val far = weights("far")
        check(near == mapOf("melee_stab" to 60, "magic" to 32, "dragonfire" to 8)) { "beside the player: $near" }
        check(far == mapOf("ranged" to 48, "magic" to 32, "dragonfire" to 20)) { "from afar: $far" }
    }

    /**
     * Wiki "Adamant dragon" (:78): "hits through Protect from Missiles", "the dragon sacrifices 10% of its current
     * hitpoints to deal damage equal to 20% of the player's current hitpoints". Never his own last hitpoint (ours).
     * Without the keys the hit rolls as any hit and he keeps his hitpoints.
     */
    @Test
    fun GameTestState.`blood forfeit takes a fifth of the player's hitpoints and a tenth of his own, never his last`() =
        runInjectedGameTest(Deps::class, Module, PlayerHitScript::class) { deps ->
            val boss = field(ADAMANT)
            val spec = BossSpecLoader.load(ADAMANT)
            VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
            val first = forfeit(deps, boss, spec, playerHp = 60, bossHp = 295)
            check(first == (12 to 266)) { "60 and 295: $first; $watched" }
            check(forfeit(deps, boss, spec, playerHp = 99, bossHp = 1) == (19 to 1)) { "his last hitpoint taken" }
            check(forfeit(deps, boss, spec, playerHp = 4, bossHp = 9) == (0 to 9)) { "a fifth of 4 and a tenth of 9 round down" }
            // Without the keys: a hit of its max (always_max), through prayer, and he gives up nothing.
            val plain = BossSpecLoader.parseText(ADAMANT, specText(ADAMANT).replace(SELF_COST, "").replace(CURRENT_HP, "max_hit = 20, always_max = true"))
            check(forfeit(deps, boss, plain, playerHp = 60, bossHp = 295) == (20 to 295)) { "without the keys: ${forfeit(deps, boss, plain, 60, 295)}" }
        }

    @Test
    fun GameTestState.`blood forfeit keys that could never work are refused`() =
        runInjectedGameTest(Deps::class, Module) { _ ->
            val good = specText(ADAMANT)
            check(problems(good).isEmpty()) { "the adamant dragon: ${problems(good)}" }
            val bad =
                listOf(
                    "a hit's current_hp_percent is a share from 1 to 100" to good.replace(CURRENT_HP, "current_hp_percent = 0"),
                    "current_hp_percent can't go with [max_hit]: it has no roll" to good.replace(CURRENT_HP, "$CURRENT_HP, max_hit = 20"),
                    "self_cost_percent is a share from 1 to 99" to good.replace(SELF_COST, "self_cost_percent = 100, "),
                )
            for ((expected, text) in bad) check(expected in problems(text)) { "$expected: ${problems(text)}" }
        }

    /**
     * Wiki "Rune dragon" (:83): Life Leech "hits up to 40 through Protect from Missiles", and he heals "for 100% of the
     * damage dealt": what the hit dealt, after the player's hitpoints and any prayer, not what it rolled. Without the
     * key he heals nothing.
     */
    @Test
    fun GameTestState.`life leech heals by the damage dealt, not the roll, and without the key nothing`() =
        runInjectedGameTest(Deps::class, Module, PlayerHitScript::class) { deps ->
            val boss = field(RUNE)
            val maxed = specText(RUNE).replace(LEECH_HIT, "$LEECH_HIT, always_max = true")
            // A 0: through no prayer, Protect from Missiles takes all of it.
            VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
            val prayed = BossSpecLoader.parseText(RUNE, maxed.replace(", through_prayer = true", ""))
            val stopped = leech(deps, boss, prayed, playerHp = 99)
            check(stopped == (0 to 0)) { "a hit prayer stopped healed him: $stopped; $watched" }
            VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 0)
            // Without heal_by_damage: dealt, and no heal.
            val without = BossSpecLoader.parseText(RUNE, maxed.replace(HEAL_EFFECT, ""))
            check(leech(deps, boss, without, playerHp = 99) == (40 to 0)) { "without the key" }
            // The roll's 40 at a player with 30 left: 30 dealt, 30 healed (last: the player dies of it).
            val spec = BossSpecLoader.parseText(RUNE, maxed)
            check(leech(deps, boss, spec, playerHp = 30) == (30 to 30)) { "above the player's hitpoints" }
        }

    @Test
    fun GameTestState.`an immediate heal_by_damage without its hits is refused`() =
        runInjectedGameTest(Deps::class, Module) { _ ->
            val good = specText(RUNE)
            check(problems(good).isEmpty()) { "the rune dragon: ${problems(good)}" }
            val alone = good.replace(LEECH_HITS_EFFECT, "")
            check("an immediate heal_by_damage needs a hits effect" in problems(alone)) { problems(alone) }
            val judged = good.replace(LEECH_HIT, "max_hit = 40, delay = 2, unless_hidden = true")
            check("an immediate heal_by_damage can't go with a hit judged as it lands" in problems(judged)) { problems(judged) }
        }

    /**
     * Wiki "Rune dragon" (:81): "4-7 damage per tick", 1-2 with insulated boots, avoided "by running four to five squares
     * away from their original position". Ours: the 5x5 round the player's tile, so three squares away is safe.
     */
    @Test
    fun GameTestState.`the bolts hit a player who stands still, miss one who runs off, and insulated boots lower them`() =
        runInjectedGameTest(Deps::class, Module, PlayerHitScript::class, BossMovesScript::class) { deps ->
            val boss = field(RUNE)
            val spec = BossSpecLoader.load(RUNE)
            val bolts = spec.specials.single { it.name == "electric" }.effects.single()
            val stood = bolts(deps, boss, spec, bolts, away = 0)
            check(stood.isNotEmpty() && stood.all { it in 4..7 }) { "standing still: $stood" }
            check(bolts(deps, boss, spec, bolts, away = 3).isEmpty()) { "three squares away was hit" }
            check(bolts(deps, boss, spec, bolts, away = 2).isNotEmpty()) { "two squares away (inside the 5x5) was missed" }
            val booted = bolts(deps, boss, spec, bolts, away = 0, boots = true)
            check(booted.isNotEmpty() && booted.all { it in 1..2 }) { "with insulated boots: $booted" }
        }

    /** Without around_player the pool is the player's tile alone; without worn_damage boots change nothing. */
    @Test
    fun GameTestState.`without the bolts' keys a pool is one tile and boots do nothing`() =
        runInjectedGameTest(Deps::class, Module, PlayerHitScript::class, BossMovesScript::class) { deps ->
            val boss = field(RUNE)
            val spec = BossSpecLoader.load(RUNE)
            val keys = spec.specials.single { it.name == "electric" }.effects.single()
            val plain = SpecEffect("lasting_pool", keys.params - "around_player" - "worn_damage")
            check(deps.moves.moveProblems(plain).isEmpty()) { "the plain pool: ${deps.moves.moveProblems(plain)}" }
            check(bolts(deps, boss, spec, plain, away = 1).isEmpty()) { "a one-tile pool hit a square away" }
            val booted = bolts(deps, boss, spec, plain, away = 0, boots = true)
            check(booted.isNotEmpty() && booted.all { it in 4..7 }) { "boots lowered a pool without worn_damage: $booted" }
        }

    @Test
    fun GameTestState.`the bolts' keys that could never work are refused, and a quest_boss's other moves`() =
        runInjectedGameTest(Deps::class, Module) { deps ->
            val good = BossSpecLoader.load(RUNE).specials.single { it.name == "electric" }.effects.single().params
            fun problems(params: Map<String, Any?>): String = deps.moves.moveProblems(SpecEffect("lasting_pool", params)).joinToString("; ")
            check(problems(good).isEmpty()) { "the bolts: ${problems(good)}" }
            val bad =
                listOf(
                    "lasting_pool's around_player is 1 or 2" to good + ("around_player" to 3),
                    "around_player can't go with at_nearest" to good + ("at_nearest" to listOf(listOf(3200, 3200))),
                    "lasting_pool's worn_damage is { item, damage = [lo, hi] }" to good + ("worn_damage" to mapOf("item" to BOOTS)),
                    "lasting_pool's worn_damage: unknown item 'no_such_boots'" to good + ("worn_damage" to mapOf("item" to "no_such_boots", "damage" to listOf(1, 2))),
                )
            for ((expected, params) in bad) check(expected in problems(params)) { "$expected: ${problems(params)}" }
            // Of BossMovesScript's moves only lasting_pool runs for a quest_boss: another is refused.
            val other = specText(RUNE) + SCATTER_SPECIAL
            val refused = BossAttackRules.problems(BossSpecLoader.parseText(RUNE, other)).joinToString("; ")
            check("effect scatter_strikes needs the boss engine, which doesn't run a quest_boss" in refused) { refused }
        }

    /**
     * Wiki "Adamant dragon" (:76): one bomb on the player's tile, then two more around it in the 5x5, 14-25 each, "4-8
     * by being under the effect of any poison protection"; "moving three squares away" avoids it all. In a real fight
     * (the bomb after every attack: BossSpecEngine.alwaysTrigger).
     */
    @Test
    fun GameTestState.`the poison bomb hits who stands still, 4 to 8 under poison protection, nobody three squares off`() {
        val still = bombs(BOMBS, moveAway = false, immune = false)
        check(still.isNotEmpty() && still.all { it in 14..25 }) { "standing still: $still" }
        val immune = bombs(BOMBS, moveAway = false, immune = true)
        check(immune.isNotEmpty() && immune.all { it in 4..8 }) { "under poison protection: $immune" }
        check(bombs(BOMBS, moveAway = true, immune = false).isEmpty()) { "three squares away was hit" }
    }

    @Test
    fun GameTestState.`immune_damage that could never work is refused`() =
        runInjectedGameTest(Deps::class, Module) { _ ->
            val good = specText(ADAMANT)
            val bad = good.replace("immune_damage = [4, 8]", "immune_damage = [8, 4]")
            check("immune_damage is [lo, hi]" in problems(bad)) { problems(bad) }
            val percent = good.replace("immune_damage = [4, 8]", "immune_damage = [4, 8]\ndamage_percent = 10")
            check("immune_damage can't go with damage_percent" in problems(percent)) { problems(percent) }
        }

    /** Blood Forfeit once at a player on [playerHp] (base 99) from him on [bossHp]: what the player lost, what he has. */
    private fun GameTestScope.forfeit(deps: Deps, boss: Npc, spec: BossSpec, playerHp: Int, bossHp: Int): Pair<Int, Int> {
        player.setCurrentLevel(stats.hitpoints, playerHp)
        boss.hitpoints = bossHp
        val attack = spec.attacks.single { it.special == "blood_forfeit" }
        watch(boss) { deps.attacks.runHits(boss, player, attack, spec.specials.single { it.name == "blood_forfeit" }) }
        return playerHp - player.hitpoints to boss.hitpoints
    }

    /** Life Leech once at a player on [playerHp] (base 99), from him on [LEECH_HP]: what the player lost, what he healed. */
    private fun GameTestScope.leech(deps: Deps, boss: Npc, spec: BossSpec, playerHp: Int): Pair<Int, Int> {
        player.setCurrentLevel(stats.hitpoints, playerHp)
        boss.hitpoints = LEECH_HP
        val attack = spec.attacks.single { it.special == "life_leech" }
        watch(boss) { deps.attacks.runHits(boss, player, attack, spec.specials.single { it.name == "life_leech" }) }
        return playerHp - player.hitpoints to boss.hitpoints - LEECH_HP
    }

    /** What the last [watch] saw, tick by tick: for a failure's message. */
    private var watched = ""

    /**
     * [throwIt], then [HIT_TICKS] ticks: each one's player and boss hitpoints and every hit queued at the player (the
     * throw's own too) kept in [watched].
     */
    private fun GameTestScope.watch(boss: Npc, throwIt: () -> Unit) {
        val seen = ArrayList<String>()
        seen += "start player ${player.hitpoints} boss ${boss.hitpoints}"
        val previous = CombatHooks.listener
        val heard = Heard(player)
        CombatHooks.listener = heard
        try {
            throwIt()
            repeat(HIT_TICKS) { t ->
                advance(ticks = 1)
                seen += "tick ${t + 1} player ${player.hitpoints} boss ${boss.hitpoints}"
            }
        } finally {
            CombatHooks.listener = previous
        }
        watched = "$seen; hits queued ${heard.queued}"
    }

    /**
     * The bolts thrown at the player on [SPOT], who then runs [away] squares east before they form (at once: a run's two
     * ticks); each tick's hit after, [BOLT_TICKS] long, health filled every tick.
     */
    private fun GameTestScope.bolts(deps: Deps, boss: Npc, spec: BossSpec, effect: SpecEffect, away: Int, boots: Boolean = false): List<Int> {
        player.placeAt(SPOT)
        player.setCurrentLevel(stats.hitpoints, 99)
        player.worn[Wearpos.Feet.slot] = if (boots) InvObj(objTypes.values.first { it.internalName == BOOTS }) else null
        // A pool from the call before ends with it.
        advance(ticks = BOLT_TICKS)
        deps.moves.startMove(spec, boss, player, effect)
        if (away > 0) player.placeAt(SPOT.translate(away, 0))
        val hits = ArrayList<Int>()
        repeat(BOLT_TICKS) {
            player.setCurrentLevel(stats.hitpoints, 99)
            advance(ticks = 1)
            if (player.hitpoints < 99) hits += 99 - player.hitpoints
        }
        return hits
    }

    /**
     * The adamant dragon fights the player [BOMB_GAP] tiles off for [throws] bombs (alwaysTrigger: one after each
     * attack). [moveAway]: as each is thrown the player steps three squares off its tile. [immune]: under antipoison.
     * The bombs' hits (typeless, landing at once: his dragonfire lands later), health filled every tick.
     */
    private fun GameTestState.bombs(throws: Int, moveAway: Boolean, immune: Boolean): List<Int> {
        val seen = ArrayList<Int>()
        runInjectedGameTest(Deps::class, Module, *FIGHT_SCRIPTS) { deps ->
            for (dx in -32..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
            player.placeAt(SPOT)
            player.setVarp(varps.option_nodef, 1)
            player.setBaseLevel(stats.hitpoints, 99)
            player.setCurrentLevel(stats.hitpoints, 99)
            advance(ticks = 10)
            val type = npcTypes.values.first { it.internalName == ADAMANT }
            val boss = spawnNpc(SPOT.translate(-type.size - BOMB_GAP, 0), type)
            val bombHits = Bombs(player)
            val previous = CombatHooks.listener
            CombatHooks.listener = bombHits
            BossSpecEngine.alwaysTrigger = true
            BossSpecEngine.forceSpecial = "poison_bomb"
            BossSpecEngine.aoeThrows.clear()
            val throwLog = ArrayList<String>()
            try {
                var tick = 0
                var turn = 0
                // One tick of the fight: a first throw (on the player's tile; a split comes from its own), whichever
                // of this tick's throws it is: three squares off. Round a square (east, north, west, south), so no step
                // comes back within two of a bomb or its splits still to land. Also in the last ticks, while the
                // bombs thrown land: he goes on fighting and throwing then, and a player goes on stepping off.
                fun fightTick() {
                    tick++
                    bombHits.tick = tick
                    if (tick % REENGAGE == 1) boss.opPlayer2(player, deps.ai)
                    if (immune) player.setPoisonValue(-IMMUNE_PERIODS)
                    val thrown = BossSpecEngine.aoeThrows.size
                    advance(ticks = 1)
                    player.setCurrentLevel(stats.hitpoints, 99)
                    val now = BossSpecEngine.aoeThrows.drop(thrown)
                    for (tiles in now) throwLog += "t$tick ${tiles.joinToString(" ") { "${it.x},${it.z}" }} (player ${player.coords.x},${player.coords.z})"
                    if (moveAway && now.any { player.coords in it }) {
                        val (dx, dz) = SQUARE[turn++ % SQUARE.size]
                        player.placeAt(player.coords.translate(dx, dz))
                    }
                }
                while (BossSpecEngine.aoeThrows.size < throws && tick < throws * TICKS_PER_BOMB) fightTick()
                repeat(LAND_TICKS) { fightTick() }
            } finally {
                CombatHooks.listener = previous
                BossSpecEngine.alwaysTrigger = false
                BossSpecEngine.forceSpecial = null
            }
            check(BossSpecEngine.aoeThrows.size >= throws) { "only ${BossSpecEngine.aoeThrows.size} bombs thrown" }
            // Each throw: its tick, its squares, where the player stood; each hit at the player: its tick, type,
            // damage, delay and the player's square (a first bomb lands 4 ticks after its throw, a split 2).
            println("DS2-BOMBS moveAway $moveAway immune $immune: throws $throwLog; hits ${bombHits.where}")
            seen += bombHits.all
        }
        return seen
    }

    /** The adamant or rune dragon on an empty field, west of the player on [SPOT]. */
    private fun GameTestScope.field(name: String): Npc {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        player.setBaseLevel(stats.hitpoints, 99)
        player.setCurrentLevel(stats.hitpoints, 99)
        advance(ticks = 2)
        val type = npcTypes.values.first { it.internalName == name }
        val boss = spawnNpc(SPOT.translate(-type.size - 4, 0), type)
        // A new npc's regeneration clock starts at 0 (NpcRegenProcessor): his first tick restores a point of each stat
        // below its base, then waits his regen rate. Past it, the throws' few ticks see no regeneration.
        advance(ticks = 1)
        check(boss.regenClock > HIT_TICKS * REGEN_FREE_THROWS) { "his regeneration comes again within the throws: ${boss.regenClock}" }
        return boss
    }

    private fun problems(text: String): String = BossAttackRules.problems(BossSpecLoader.parseText("ds2", text)).joinToString("; ")

    /** Every hit queued at [player]: its source, type, damage and delay. */
    private class Heard(private val player: Player) : CombatListener {
        val queued = ArrayList<String>()

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            if (target !== player) return
            val from = if (hit.isFromNpc) "npc" else if (hit.isFromPlayer) "player" else "none"
            queued += "${hit.type} ${hit.damage} in $delay from $from"
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) = Unit

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) = Unit

        override fun attackDelay(player: Player, cycles: Int) = Unit

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) = Unit
    }

    /** The bomb's hits at [player]: typeless and queued to land at once. */
    private class Bombs(private val player: Player) : CombatListener {
        val all = ArrayList<Int>()

        /** The fight's tick, set by the test before each. */
        var tick = 0

        /** Every npc hit at the player (the bombs' and his attacks'), with the tile they stood on as it was queued. */
        val where = ArrayList<String>()

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            if (target !== player || !hit.isFromNpc) return
            where += "t$tick ${hit.type} ${hit.damage} in $delay at ${player.coords.x},${player.coords.z}"
            if (hit.type == HitType.Typeless && delay == 0) all += hit.damage
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) = Unit

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) = Unit

        override fun attackDelay(player: Player, cycles: Int) = Unit

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) = Unit
    }

    private object Module : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
            install(PrayerModule())
        }
    }

    private companion object {
        const val ADAMANT = "ds2_adamant_dragon"
        const val RUNE = "ds2_rune_dragon"
        /** Insulated boots: obj 7159 in this cache. */
        const val BOOTS = "slayer_boots"
        val SPOT = CoordGrid(6400, 6400)
        const val HIT_TICKS = 3
        /** The most throws one test makes at a field's boss (the blood forfeit's, a failure's message included). */
        const val REGEN_FREE_THROWS = 6
        const val LEECH_HP = 100
        /** The bolts' 2 ticks to form and their 5, and a tick over. */
        const val BOLT_TICKS = 8
        /** Throws seen, each bomb's split its own: three bombs. */
        const val BOMBS = 6
        const val BOMB_GAP = 4
        const val TICKS_PER_BOMB = 20
        const val LAND_TICKS = 8
        const val REENGAGE = 20
        /** The bomb test's steps off each first bomb: three squares round a square (east, north, west, south). */
        val SQUARE = listOf(3 to 0, 0 to 3, -3 to 0, 0 to -3)
        const val IMMUNE_PERIODS = 20
        const val SELF_COST = "self_cost_percent = 10, "
        const val CURRENT_HP = "current_hp_percent = 20"
        const val LEECH_HIT = "max_hit = 40, delay = 2, through_prayer = true"
        const val LEECH_HITS_EFFECT = "[[specials.effects]]\neffect = \"hits\"\nparams = { hits = [{ max_hit = 40, delay = 2, through_prayer = true }] }\n"
        const val HEAL_EFFECT = "[[specials.effects]]\neffect = \"heal_by_damage\"\n"
        val SCATTER_SPECIAL: String =
            "\n[[specials]]\nname = \"scatter\"\ntrigger = { on_attack_percent = 10 }\n\n[[specials.effects]]\neffect = \"scatter_strikes\"\n" +
                "params = { count = 3, radius = 2, land_ticks = 3, damage = [1, 2], spotanim = \"rune_dragon_electovortex\" }\n"

        /** A spec file's own text, to change one key of it. */
        fun specText(key: String): String =
            checkNotNull(BossSpecLoader::class.java.getResourceAsStream("/org/rsmod/content/bosses/specs/$key.toml")) { "no $key.toml" }
                .use { it.reader().readText() }

        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> =
            Class.forName("org.rsmod.api.combat.scripts.$name").kotlin as KClass<out PluginScript>

        val FIGHT_SCRIPTS: Array<KClass<out PluginScript>> =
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
                SelfStartingBosses::class,
                BossMovesScript::class,
            )
    }
}
