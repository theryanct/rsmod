@file:OptIn(InternalApi::class)

package org.rsmod.content.quests.playthrough

import it.unimi.dsi.fastutil.shorts.ShortArrayList
import jakarta.inject.Inject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.annotations.InternalApi
import org.rsmod.api.config.refs.areas
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.stat
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.araxxor.AraxxorBrood
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.game.area.AreaIndex
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Araxxor on the real map with every live script (bosses specs/araxxor.toml, araxxor/Araxxor.kt): from the surface by
 * the Morytania Spider Cave's entrance, on foot through the cave to the boss tunnel, whose Squeeze-through lands in his
 * chamber, where the arena spawns him (on_entry) at his spawn with his nine eggs. He is killed as a player kills him
 * ([RealFight]: Attack clicked, Protect from Melee kept on with potions, food below half health, nothing refilled), his
 * kill counts and nothing he summoned is left. Out by the chamber's tunnel and the cave's exit to the surface.
 * His chamber is multi-combat ([ARAXXOR_MULTI], multiway.json, marked by [AraxxorMultiwayScript]); the tile past the chamber's
 * tunnel, in the cave, is not. Prints ARAXXOR-ROUTE-FIGHT with the kill's ticks, food, doses and lowest health.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class AraxxorStrictRouteTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - from the surface into his chamber, a real kill, and back out`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        var fought = "?"
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, AraxxorMultiwayScript::class, ChildInjectorProbe::class) {
                // specs/araxxor.toml requires: Priest in Peril (Morytania); his npc's Slayer 92.
                completeOtherQuest(PRIEST_IN_PERIL)
                setVarp("option_nodef", 1)
                // The kit before the first server step: the strict warm-up relog then logs its untradeable items in the
                // collection log, so the later relogs find the counts already up (CollectionLogScript at login).
                // The kit's one collection-log item (the infernal cape, untradeable) comes before its first Wear, whose check
                // is the first server step: the warm-up relog counts it there. The kit then gives it again (worn; this one
                // stays in the pack: with 21 food, 4 restores and 2 anti-venom, all 28 slots).
                give("infernal_cape")
                with(KIT) { pack() }
                give(VENOM_CURE + "4", VENOM_CURE_POTIONS)
                server("the boss as the Wiki has him, no prayer flicked for the player, Slayer 92") { player ->
                    with(checkNotNull(world)) {
                        player.setBossDifficulty(BossDifficulty.Normal)
                        player.setBossAutoPrayer(false)
                        player.setBaseLevel(stats.slayer, SLAYER_LEVEL)
                        player.setCurrentLevel(stats.slayer, SLAYER_LEVEL)
                    }
                }
                standAt(SURFACE_LAND, teleport = true)
                locOp(CAVE_ENTRY, "Enter", near = CAVE_ENTRY_AT, radius = 2)
                expectNear(CAVE_LAND, radius = 1, walkable = true)
                // The boss tunnel's Enter form is a stand-in (specs/araxxor.toml), placed where its zone is loaded.
                preloadZone(BOSS_TUNNEL, radius = 2)
                relog()
                locOp(BOSS_TUNNEL_OP, "Squeeze-through", near = BOSS_TUNNEL, radius = 0)
                expectNear(ENTRY_LAND, radius = 0, walkable = true)
                // Live a player sees him (and he hunts) only within 15 tiles; the landing is 17 off, so two steps in first.
                standAt(APPROACH)
                server("he is killed as a player kills him, and nothing he summoned is left") { player ->
                    val scope = checkNotNull(world)
                    var boss: Npc? = null
                    for (t in 1..SPAWN_TICKS) {
                        boss = scope.npcRepo.findAll(ZoneKey.from(SPAWN), 2).firstOrNull { it.type.internalName == ARAXXOR }
                        if (boss != null) break
                        scope.advance()
                    }
                    val npc = checkNotNull(boss) { "he never came at $SPAWN" }
                    // A test world shows no npc to anyone (NoopNpcInfo), and an unseen npc never hunts: shown, as the
                    // player within 15 tiles sees him live.
                    check(npc.coords.chebyshevDistance(player.coords) <= VIEW_TILES) { "player at ${player.coords} is out of view of ${npc.coords}" }
                    npc.infoProtocol = ShownNpcInfo
                    assertEquals(SPAWN, npc.coords, "his spawn")
                    assertEquals(npc.type.hitpoints, npc.hitpoints, "his hitpoints before the fight")
                    for (tile in listOf(SPAWN, ENTRY_LAND, APPROACH, player.coords)) {
                        assertTrue(AraxxorMultiwayScript.multi(tile)) { "$tile in his chamber is not multi-combat" }
                    }
                    assertTrue(!AraxxorMultiwayScript.multi(EXIT_LAND)) { "$EXIT_LAND in the cave is multi-combat" }
                    // A stretch from afar first (Strategies: "Magic or ranged attacks will be used if the player is more than
                    // two tiles away from him"): he is aggressive (infobox), so the player waits by the tunnel until his
                    // ranged drains Defence or his magic drains Prayer (9% each).
                    val defence = player.stat(stats.defence)
                    val prayer = player.stat(stats.prayer)
                    var far = 0
                    while (player.stat(stats.defence) == defence && player.stat(stats.prayer) == prayer && far < FAR_TICKS) {
                        scope.advance()
                        far++
                    }
                    check(far < FAR_TICKS) {
                        "no drain from afar in $FAR_TICKS ticks: player at ${player.coords}, he at ${npc.coords}; " +
                            "huntMode=${npc.huntMode} huntRange=${npc.huntRange} seen=${npc.isAnyoneNear()} " +
                            "interaction=${npc.interaction} huntPlayer=${npc.huntPlayer}"
                    }
                    println("ARAXXOR-ROUTE-AFAR $far ticks: defence $defence -> ${player.stat(stats.defence)}, prayer $prayer -> ${player.stat(stats.prayer)}")
                    val probe = FightProbe(scope, npc)
                    val dodge = Dodge(scope)
                    val fight =
                        RealFight(
                            scope,
                            food = KIT.gear.food,
                            tick = { scope.advance(); probe.ticked() },
                            react = dodge::react,
                            eatBelow = EAT_BELOW,
                            venomCure = VENOM_CURE,
                        )
                    val previous = CombatHooks.listener
                    CombatHooks.listener = probe
                    try {
                        fight.fight(npc, KIT.pray, maxTicks = MAX_TICKS)
                    } finally {
                        CombatHooks.listener = previous
                        val food = player.inv.count(fight.obj(KIT.gear.food))
                        println("ARAXXOR-ROUTE-SUPPLIES ${fight.result}; food left $food, venom cures drunk ${fight.cures}; taken by source ${probe.bySource}")
                    }
                    var waited = 0
                    while (AraxxorBrood.summoned(npc).isNotEmpty() && waited++ < DEATH_TICKS) scope.advance()
                    val left = AraxxorBrood.summoned(npc)
                    check(left.isEmpty()) { "left after his death: ${left.map { "${it.type.internalName}@${it.coords}" }}" }
                    fought = "${fight.result}; $KIT"
                    println("ARAXXOR-ROUTE-FIGHT ${fight.result}; $KIT")
                }
                locOp(CHAMBER_TUNNEL_OP, "Squeeze-through", near = CHAMBER_TUNNEL, radius = 0)
                expectNear(EXIT_LAND, radius = 0, walkable = true)
                locOp(CAVE_EXIT, "Exit", near = CAVE_EXIT_AT, radius = 2)
                expectNear(SURFACE_LAND, radius = 1, walkable = true)
            }
        ) {
            world = this
        }
        println("ARAXXOR-ROUTE $fought")
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    /**
     * What a player does in his fight besides attacking him (Wiki "Araxxor/Strategies"), by real clicks: a ruptura araxyte
     * that hatched is killed before it reaches them (its explosion hurts within 3 tiles); standing on acid, they walk to a
     * free tile beside him and attack again. His numbers are untouched.
     */
    private class Dodge(private val scope: GameTestScope) {
        private val pool = scope.findLocTypes { it.internalName == POOL }.map { it.id }.toSet()
        private var stepTo: CoordGrid? = null
        private var stepTicks = 0
        private var onMinion: Npc? = null

        private fun acid(c: CoordGrid): Boolean = scope.findLocs(c).any { it.id in pool }

        fun react(boss: Npc): Boolean {
            val p = scope.player
            val brood = AraxxorBrood.araxytes(boss).filter { it.hitpoints > 0 }
            val ruptura = brood.firstOrNull { it.type.internalName == RUPTURA }
            if (ruptura != null) return attack(ruptura, "ruptura")
            val going = stepTo
            if (going != null) {
                if (p.coords != going && ++stepTicks <= STEP_TICKS) return true
                stepTo = null
            }
            if (acid(p.coords)) return step(boss, "off the acid")
            // Strategies: the acidic araxyte's ranged "can deal up to 15"; the mirrorback takes a fifth of each hit on
            // him and recoils half of it. Both are killed (the acidic one first: it hits from afar; its death leaves acid,
            // stepped off above).
            val other = brood.firstOrNull { it.type.internalName == ACIDIC } ?: brood.firstOrNull { it.type.internalName == MIRRORBACK }
            if (other != null) return attack(other, other.type.internalName.orEmpty())
            onMinion = null
            if (nearRupturaEgg(boss, p.coords)) return step(boss, "away from a ruptura egg")
            return false
        }

        private fun attack(minion: Npc, what: String): Boolean {
            val p = scope.player
            if (onMinion !== minion || p.interaction == null) {
                println("ARAXXOR-REACT ${scope.mapClock.cycle}: attack the $what at ${minion.coords} from ${p.coords}")
                scope.clickAttack(minion)
                onMinion = minion
                stepTo = null
            }
            return true
        }

        /** To the nearest tile beside him with no acid and no unhatched ruptura egg near it. */
        private fun step(boss: Npc, why: String): Boolean {
            val p = scope.player
            val free =
                besideHim(boss).filter { it != p.coords && !acid(it) && !nearRupturaEgg(boss, it) }.minByOrNull { it.chebyshevDistance(p.coords) }
                    ?: return false
            println("ARAXXOR-REACT ${scope.mapClock.cycle}: $why at ${p.coords} to $free")
            with(scope) { p.moveGameClick(free) }
            stepTo = free
            stepTicks = 0
            return true
        }

        /**
         * Within [EGG_GAP] of an unhatched ruptura egg: the ruptura walks at the player as it hatches, and from that close
         * it explodes before two hits kill it (the Wiki gives no timing for it; ours walks and can blow from the tick after
         * it hatches: a gap).
         */
        private fun nearRupturaEgg(boss: Npc, at: CoordGrid): Boolean =
            AraxxorBrood.eggs(boss).any { it.type.internalName == RUPTURA_EGG && it.coords.chebyshevDistance(at) <= EGG_GAP }

        /** The ring of tiles around his body: within his melee reach. */
        private fun besideHim(boss: Npc): List<CoordGrid> {
            val c = boss.coords
            val s = boss.size
            return (c.x - 1..c.x + s).flatMap { x -> (c.z - 1..c.z + s).map { z -> CoordGrid(x, z, c.level) } }
                .filter { it.x !in c.x until c.x + s || it.z !in c.z until c.z + s }
        }

        private companion object {
            const val POOL = "araxxor_acidpool"
            const val RUPTURA = "araxxor_minion_explode"
            const val ACIDIC = "araxxor_minion_venom"
            const val MIRRORBACK = "araxxor_minion_mirrorback"
            const val RUPTURA_EGG = "araxxor_minion_egg_explode"
            /** A step of a few tiles, then back to attacking. */
            const val STEP_TICKS = 4
            /** Tiles kept from an unhatched ruptura egg (estimate: its blast reaches 3, and a hit or two to kill it). */
            const val EGG_GAP = 4
        }
    }

    /**
     * Prints the fight as it goes (ARAXXOR-HIT / -ATTACK / -TICK): each hit queued on the player with its source and the
     * prayers on, each of his attacks with the ticks since the one before, and each tick the player lost health with the
     * pool under him and the araxytes alive. RealFight's FightWatch chains to it ([CombatHooks] holds one listener).
     */
    private class FightProbe(private val scope: GameTestScope, private val boss: Npc) : CombatListener {
        private val pool = scope.findLocTypes { it.internalName == "araxxor_acidpool" }.map { it.id }.toSet()
        private var lastAttack = -1
        private var hp = scope.player.hitpoints
        private var lines = 0

        private fun now(): Int = scope.mapClock.cycle

        private fun out(line: String) {
            if (lines++ < MAX_LINES) println(line)
        }

        private fun source(slot: Int): String {
            if (slot == boss.slotId) return "araxxor"
            val minion = AraxxorBrood.summoned(boss).firstOrNull { it.slotId == slot } ?: return "npc slot $slot"
            return "${minion.type.internalName}@${minion.coords}"
        }

        private fun prayers(): String {
            val p = scope.player
            val on = listOf("melee" to varbits.protect_from_melee, "missiles" to varbits.protect_from_missiles, "magic" to varbits.protect_from_magic)
                .filter { p.vars[it.second] == 1 }.map { it.first }
            return if (on.isEmpty()) "none" else on.joinToString("+")
        }

        private fun onPool(): Boolean = scope.findLocs(scope.player.coords).any { it.id in pool }

        private fun brood(): String =
            AraxxorBrood.araxytes(boss).joinToString(prefix = "[", postfix = "]") {
                "${it.type.internalName}@${it.coords} interaction=${it.interaction?.javaClass?.simpleName} huntPlayer=${it.huntPlayer}"
            }

        fun ticked() {
            val p = scope.player
            if (p.hitpoints < hp) out("ARAXXOR-TICK ${now()}: hp $hp -> ${p.hitpoints} at ${p.coords} pool=${onPool()} prayer=${prayers()} araxytes=${brood()}")
            hp = p.hitpoints
        }

        /** Damage queued on the player, by source: his style, a minion's kind, or venom/poison ("no npc"). */
        val bySource = sortedMapOf<String, Int>()

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            if (target !== scope.player) return
            val from = if (hit.isFromNpc) source(hit.hitmark.npcSlot) else "no npc"
            val kind = if (from == "araxxor") "araxxor ${hit.type}" else from.substringBefore('@')
            bySource.merge(kind, hit.damage, Int::plus)
            out("ARAXXOR-HIT ${now()}: ${hit.type} ${hit.damage} (after prayer) from $from in $delay; prayer=${prayers()} at ${scope.player.coords} pool=${onPool()}")
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) {
            if (source === boss && target === scope.player) out("ARAXXOR-ROLL ${now()}: $style ${if (success) "hit" else "miss"}")
        }

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {
            if (source !== boss || target !== scope.player) return
            val since = if (lastAttack < 0) "first" else "${now() - lastAttack} ticks after the last"
            lastAttack = now()
            out("ARAXXOR-ATTACK ${now()}: $style max $max (before prayer), $since; he at ${boss.coords}, hp ${boss.hitpoints}")
        }

        override fun attackDelay(player: Player, cycles: Int) {}

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) {
            if (source === boss) out("ARAXXOR-SPECIAL ${now()}: $name")
        }

        private companion object {
            const val MAX_LINES = 600
        }
    }

    /** Seen by a player, as live within 15 tiles: the hunt runs only for an npc someone sees. */
    private object ShownNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private companion object {
        /** His npc (araxxor/Araxxor.kt MAIN). */
        const val ARAXXOR = "araxxor"

        /**
         * The end game melee set with a crush weapon in place of the rapier: his stab defence is 160, crush 15 (Wiki
         * "Araxxor"), and Strategies lists crush weapons for melee, the Inquisitor's mace among them (a 4-tick "Spiked"
         * weapon as the rapier; its first style, Pound, is crush).
         */
        val CRUSH_MELEE =
            CombatGear.END_GAME_MELEE.let {
                CombatGear("end game melee, crush", it.stats, weapon = "inquisitors_mace", armour = it.armour, food = it.food)
            }

        /**
         * Wiki "Araxxor/Strategies": "Melee is the recommended combat style"; the end game set (99s, Protect from Melee
         * "significantly" cuts his melee). Food and doses: an estimate of a normal trip.
         */
        val KIT =
            FightKit(
                CRUSH_MELEE,
                "Wiki, Araxxor/Strategies: melee with a crush weapon and Protect from Melee; the end game set is 99 (supplies an estimate)",
                food = 18,
                pray = "protect_from_melee",
                restores = 4,
            )

        const val SLAYER_LEVEL = 92

        /**
         * His fight only (other RealFights eat below half): an anglerfish is eaten once it wastes none of its 22, so the
         * player stays above his largest unprayed hit (ranged 34, Wiki "Araxxor/Strategies") with venom and a pool tick on
         * top. Our estimate of how a player eats here.
         */
        const val EAT_BELOW = 77

        /**
         * Strategies: "his attacks can inflict venom". Anti-venom+ ("immunity to venom for three minutes", Wiki
         * "Anti-venom+"), two potions: the inventory is the spare cape, putOn's 3 anglerfish, 18 more food, 4 restores and these,
         * all 28 slots.
         */
        const val VENOM_CURE = "antivenom+"
        const val VENOM_CURE_POTIONS = 2

        /** loc_transports.tsv: the cave's entrance (araxyte_cave_entry, 3657,3407) and exit, and their landings. */
        const val CAVE_ENTRY = "araxyte_cave_entry"
        const val CAVE_EXIT = "araxyte_cave_exit"
        val CAVE_ENTRY_AT = CoordGrid(3657, 3407, 0)
        val CAVE_LAND = CoordGrid(3679, 9797, 0)
        val CAVE_EXIT_AT = CoordGrid(3678, 9795, 0)
        val SURFACE_LAND = CoordGrid(3658, 3407, 0)

        /** specs/araxxor.toml [arena]: the boss tunnel and the chamber's tunnel (stand-ins), their lands, his spawn. */
        const val BOSS_TUNNEL_OP = "araxxor_boss_tunnel_op"
        const val CHAMBER_TUNNEL_OP = "araxxor_cave_outer_tunnel_op_4"
        val BOSS_TUNNEL = CoordGrid(3655, 9814, 0)
        val CHAMBER_TUNNEL = CoordGrid(3648, 9814, 0)
        val ENTRY_LAND = CoordGrid(3647, 9814, 0)
        /** Two steps in from the landing: 14 tiles from his south-west tile, inside a player's 15-tile view of npcs. */
        val APPROACH = CoordGrid(3644, 9814, 0)
        const val VIEW_TILES = 15
        val EXIT_LAND = CoordGrid(3658, 9814, 0)
        val SPAWN = CoordGrid(3630, 9813, 0)

        const val SPAWN_TICKS = 10
        /** His walk into range and a few of his far attacks (6 ticks each), with room. */
        const val FAR_TICKS = 60
        /** His 1020 health at a rapier's pace, with room to spare. */
        const val MAX_TICKS = 3000
        /** His death sequence, then the fight's end clears what he summoned. */
        const val DEATH_TICKS = 20
    }
}

/** multiway.json's area for his chamber's floor (specs/araxxor.toml [arena]). */
internal const val ARAXXOR_MULTI = "Araxxor (estimate: Araxxor/Strategies)"

/**
 * Marks multiway.json's area for his chamber ([MultiwayJson]) tile by tile in the test world's area index, as the live
 * boot does from the cache (test worlds from GameTestScope get an empty index; a tile that holds exactly multiway is
 * left, anything else fails); [multi] reads it back as the combat scripts do (AreaIndex, no zone-wide marks).
 */
class AraxxorMultiwayScript @Inject constructor(private val index: AreaIndex) : PluginScript() {
    override fun ScriptContext.startup() {
        val id = listOf(areas.multiway.id.toShort())
        val found = ShortArrayList()
        for (tile in MultiwayJson.tiles(MultiwayJson.box(ARAXXOR_MULTI))) {
            found.clear()
            index.putAreas(tile, found)
            // Exactly multiway already (the base test world, from the installed cache): the index takes each key once.
            if (found.size == 1 && found.getShort(0).toInt() == areas.multiway.id) continue
            check(found.isEmpty()) { "tile $tile already has areas $found" }
            index.registerAll(tile, id.iterator())
        }
        indexed = index
    }

    companion object {
        @Volatile private var indexed: AreaIndex? = null

        fun multi(at: CoordGrid): Boolean {
            val found = ShortArrayList()
            checkNotNull(indexed) { "AraxxorMultiwayScript didn't start" }.putAreas(at, found)
            return found.any { it.toInt() == areas.multiway.id }
        }
    }
}
