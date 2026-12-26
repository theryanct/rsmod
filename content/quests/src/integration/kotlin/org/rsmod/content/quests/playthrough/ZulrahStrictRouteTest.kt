@file:OptIn(InternalApi::class)

package org.rsmod.content.quests.playthrough

import it.unimi.dsi.fastutil.shorts.ShortArrayList
import jakarta.inject.Inject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.annotations.InternalApi
import org.rsmod.api.config.refs.areas
import org.rsmod.api.config.refs.params
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.hit.modifier.PlayerHitModifiers
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossAttackLimits
import org.rsmod.content.bosses.zulrah.ZulAndraScript
import org.rsmod.content.bosses.zulrah.ZulrahScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.regicide.Regicide.Companion.REGICIDE
import org.rsmod.game.area.AreaIndex
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Zulrah on the real map with every live script (bosses specs/zulrah.toml, zulrah/Zulrah.kt; zulrah/ZulAndra.kt, her entry):
 * after Regicide, at Zul-Andra the player offers themself to High Priestess Zul-Harcinqa, and the sacrificial boat's Board
 * and "Yes, let's go." land them on her shrine, where the arena spawns her (on_entry) green in the middle. She is killed
 * as a player kills her ([RealFight]: Attack clicked, food below 45, prayer potions, anti-venom when venomed, nothing
 * refilled) through at least one whole rotation, by a player who knows it (Wiki "Zulrah/Strategies"): Protect from
 * Missiles against green, from Magic against tanzanite, swapped on each attack of the green "Jad" phase; two tiles off
 * the tile her magma form stares at; off her venom clouds. Her kill counts, her snakelings go, her scales are picked up
 * from under the player, and the Zul-andra teleport scroll's Read takes them back to Zul-Andra. Prints ZULRAH-ROUTE-FIGHT.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class ZulrahStrictRouteTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - by boat from zul-andra, a real kill through a whole rotation, her loot, and back`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        var fought = "?"
        runPlaythrough(
            // Her shrine marked multi as the live boot marks it (ZulrahMultiwayScript): without it her snakelings lock her
            // out of the fight at her South spot and wherever a snakeling is the player's latest attacker.
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, ZulrahMultiwayScript::class, ZulrahDamageScript::class) {
                // Wiki "Zulrah": Regicide's start, to Port Tyras (Zul-Andra's boat checks it).
                completeOtherQuest(REGICIDE)
                setVarp("option_nodef", 1)
                with(KIT) { pack() }
                give(VENOM_CURE + "4", VENOM_CURE_POTIONS)
                give(RANGING_POTION, 1)
                // The combat tab's Rapid (its second stance on a bow): "Rapid" shoots a tick sooner.
                setVarp("com_mode", RAPID)
                server("the boss as the Wiki has her, no prayer flicked for the player") { player ->
                    player.setBossDifficulty(BossDifficulty.Normal)
                    player.setBossAutoPrayer(false)
                }
                standAt(ZUL_ANDRA, teleport = true)
                talk(
                    "snakeboss_highpriest",
                    at = HARCINQA,
                    options =
                        listOf(
                            "How do people get chosen as a sacrifice to Zulrah?",
                            "I won't let you sacrifice him - take me instead!",
                            "I'm off.",
                        ),
                )
                expectVarbit("snakeboss_info", ZulAndraScript.OFFERED)
                locOp("snakeboss_boat", "Board", near = BOAT, radius = 2, options = listOf("Yes, let's go."), expectDialogue = true)
                expectNear(SHRINE_LAND, radius = 0, walkable = true)
                // Strategies' inventory: one Divine ranging potion, drunk as the fight starts (five minutes, her kill's length).
                heldOp(RANGING_POTION, "Drink")
                server("she is killed through a whole rotation as a player kills her; her snakelings go") { player ->
                    val scope = checkNotNull(world)
                    var boss: Npc? = null
                    for (t in 1..SPAWN_TICKS) {
                        boss = scope.npcRepo.findAll(ZoneKey.from(SPAWN), 2).firstOrNull { it.type.internalName == ZulrahScript.MAIN && it.hitpoints > 0 }
                        if (boss != null) break
                        scope.advance()
                    }
                    val npc = checkNotNull(boss) { "she never came at $SPAWN" }
                    val single = ZulrahScript.Spot.entries.filter { !ZulrahMultiwayScript.multi(it.grid) }
                    check(single.isEmpty()) { "spots of hers single-combat in the world's area index: $single" }
                    check(npc.coords == SPAWN && npc.visType.internalName == ZulrahScript.MAIN) { "she came as ${npc.visType.internalName} at ${npc.coords}" }
                    // A test world shows no npc to anyone (NoopNpcInfo): shown, as she is to the player on her shrine.
                    npc.infoProtocol = ShownNpcInfo
                    val script = checkNotNull(ZulrahScript.live) { "her script isn't running" }
                    val zul = checkNotNull(script.fightOf(npc)) { "her spawn started no fight" }
                    val dodge = Dodge(scope, script, npc, zul)
                    val fight =
                        RealFight(
                            scope,
                            food = KIT.gear.food,
                            safe = { zul.diving },
                            react = dodge::react,
                            eatBelow = EAT_BELOW,
                            venomCure = VENOM_CURE,
                            prayFor = dodge::prayer,
                        ) { "ZULRAH ${dodge.story()}" }
                    val kills = player.collectionLog.kills[ZulrahScript.KEY] ?: 0
                    try {
                        fight.fight(npc, KIT.pray, maxTicks = MAX_TICKS)
                    } finally {
                        println("ZULRAH-ROUTE-SUPPLIES ${fight.result}; venom cures drunk ${fight.cures}; ${dodge.story()}")
                    }
                    var waited = 0
                    while (player.collectionLog.kills[ZulrahScript.KEY] != kills + 1 && waited++ < DEATH_TICKS) scope.advance()
                    check(player.collectionLog.kills[ZulrahScript.KEY] == kills + 1) { "her kill didn't count: ${player.collectionLog.kills[ZulrahScript.KEY]}" }
                    // A whole rotation: her opening, every phase of the rotation she chose, and green in the middle again.
                    val whole = 1 + ZulrahScript.ROTATIONS[dodge.firstRotation].size + 1
                    check(zul.forms.size >= whole) { "she died in phase ${zul.forms.size} of rotation ${dodge.firstRotation + 1}, before a whole one ($whole): ${zul.forms}" }
                    check(zul.over && zul.snakelings.isEmpty()) { "her fight wasn't ended by her kill" }
                    val left = scope.npcRepo.findAll(ZoneKey.from(SPAWN), 3).filter { it.isSlotAssigned && it.type.internalName in ZulrahScript.SNAKELINGS }.toList()
                    check(left.isEmpty()) { "snakelings left after her death: ${left.map { it.coords }}" }
                    fought = "${fight.result}; rotation ${dodge.firstRotation + 1}, ${zul.forms.size} phases; ${dodge.story()}; $KIT"
                    println("ZULRAH-ROUTE-FIGHT $fought")
                }
                // Her drop: under the player (her tile is in the swamp: NpcDropReach), picked up.
                pickUp(SCALES, near = SHRINE_LAND, radius = ISLAND_RADIUS, placeIfMissing = false)
                locOp(EXIT_SCROLL, "Read", near = SHRINE_LAND, radius = ISLAND_RADIUS)
                expectNear(ZUL_ANDRA, radius = 0, walkable = true)
            }
        ) {
            world = this
        }
        println("ZULRAH-ROUTE $fought")
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    /**
     * What a player who knows her does besides attacking (Wiki "Zulrah/Strategies"), by real clicks: as her magma form
     * swings ("stare at the player's position ... before whipping its tail at that area"; "can be avoided by moving two
     * tiles away") a walk to an island tile two or more off it; standing in a venom cloud, a walk to the nearest tile out
     * of every cloud. Tiles are picked nearest to her body, so the walk back into reach is short. Her numbers are
     * untouched; what she names next is read only for the Jad phase's prayer, which a player knows by heart.
     */
    private class Dodge(
        private val scope: GameTestScope,
        private val script: ZulrahScript,
        private val boss: Npc,
        private val zul: ZulrahScript.Fight,
    ) {
        private val cloud = scope.findLocTypes { it.internalName == CLOUD }.map { it.id }.toSet()
        private val island = script.islandTiles()
        private var seen = zul.attacks
        private var stepTo: CoordGrid? = null
        private var stepTicks = 0
        private var tails = 0
        /** Swings with no free island tile two out of her stare (the player stayed). */
        private var noTileForTail = 0
        /** The tick the tail the player stepped from lands. */
        private var tailLandsAt = 0
        private var cloudSteps = 0
        /** Ticks the Attack click waited: nothing free in the bow's reach of her. */
        private var held = 0
        /** The snakeling last clicked while she was under, and how many such clicks. */
        private var onSnakeling: Npc? = null
        private var snakelingClicks = 0
        /** Her magma form's last stare: the tail lands on its 3x3. */
        private var tailStare: CoordGrid? = null
        /** Ticks she was up and the route held the Attack click on her, by why. */
        private val why = LinkedHashMap<String, Int>()
        /** Every snakeling of hers seen in the fight, to tell in the story how each went. */
        private val snakelingsSeen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Npc, Boolean>())
        val firstRotation: Int = zul.rotation

        fun story(): String =
            "tails $tails (no tile to step to $noTileForTail; landed on the player: ${ZulrahDamageScript.tails()}), cloud steps $cloudSteps, held $held, snakeling clicks $snakelingClicks; ${snakelings()}; no shot while she was up $why; she is ${boss.visType.internalName} at ${boss.coords}, " +
                "phases ${zul.forms}, attacks ${zul.attacks}, diving ${zul.diving}; player at ${scope.player.coords} with ${scope.player.hitpoints}; " +
                "damage taken by source: ${ZulrahDamageScript.story()}"

        /**
         * Strategies: Missiles against green's ranged (and its Jad phase's), Magic against tanzanite ("it is recommended
         * to use Protect from Magic"). Snakelings: "Protection prayers block their attacks", so Magic whenever no ranged
         * shot of hers is coming (under water, her magma form, her barrage and orb steps): Missiles only for her next
         * named attack when it is green's ranged (she names it as she surfaces, three ticks before it comes).
         */
        fun prayer(npc: Npc): String {
            if (zul.diving || npc.visType.internalName != ZulrahScript.MAIN) return MAGIC_PRAYER
            return if (BossAttackLimits.of(npc)?.contains(GREEN_RANGED) == true) MISSILES_PRAYER else MAGIC_PRAYER
        }

        fun react(npc: Npc): Boolean {
            val p = scope.player
            snakelingsSeen += zul.snakelings
            val swung = zul.attacks > seen
            seen = zul.attacks
            if (swung && npc.visType.internalName == MAGMA) {
                tails++
                val stare = p.coords
                tailStare = stare
                val out = pick { it.chebyshevDistance(stare) >= 2 }
                if (out != null) {
                    // No Attack click until it has landed: the click could walk them back into its 3x3.
                    tailLandsAt = scope.mapClock.cycle + TAIL_LANDS
                    return walk(out)
                }
                noTileForTail++
            }
            if (pending()) return hold("walking")
            // Stepped out of her tail's 3x3 to a tile in reach and in her sight: the Attack click needs no walk, so the
            // player shoots from there while it lands; held only while a click could walk them back in.
            if (scope.mapClock.cycle < tailLandsAt) {
                val stare = tailStare
                if (stare == null || p.coords.chebyshevDistance(stare) < 2 || gap(p.coords) > reach() || !script.sees(boss, p.coords)) return hold("tail")
            }
            val clouds = cloudTiles()
            if (p.coords in clouds) {
                val out = pick { it !in clouds }
                if (out != null) {
                    cloudSteps++
                    return walk(out) && hold("cloud")
                }
            }
            // Strategies, Snakelings: "If you are hiding from Zulrah, it is best to use this time to kill the snakelings"
            // (1 hitpoint each). While she is under, or her phase's attacks are spent, an Attack click on the nearest;
            // one hit and the player's attack ends, so the fight's own click puts them back on her as she surfaces.
            if (zul.diving || zul.spent || onlyIslandSteps()) {
                val snakeling = zul.snakelings.filter { it.isSlotAssigned && it.hitpoints > 0 }.minByOrNull { it.coords.chebyshevDistance(p.coords) }
                if (snakeling != null) {
                    if (onSnakeling !== snakeling || p.interaction == null) {
                        scope.clickAttack(snakeling)
                        onSnakeling = snakeling
                        snakelingClicks++
                    }
                    return hold("snakeling")
                }
            }
            // Out of the bow's reach of her (she surfaced far off, or a cloud put the player there): the Attack click
            // would walk them straight at her, through her clouds (run 51908971166, ticks 229-243). A player walks to a
            // free tile in reach instead, or holds the click until one is free.
            // Out of her sight on this tile too (a pillar between): the click would have the server walk them round it,
            // through her clouds.
            if (gap(p.coords) > reach() || (!zul.diving && !script.sees(boss, p.coords))) {
                val back = pick { true }
                if (back != null && gap(back) <= reach() && script.sees(boss, back)) return walk(back)
                held++
                // A click on their own tile stops an attack that is walking them in.
                if (p.interaction != null) with(scope) { p.moveGameClick(p.coords) }
                return hold("reach or sight")
            }
            return false
        }

        /**
         * The free island tile nearest to her body that also passes [also]: off every cloud and from under her; one in the
         * bow's reach of her first, so the next Attack click needs no walk.
         */
        private fun pick(also: (CoordGrid) -> Boolean): CoordGrid? {
            val clouds = cloudTiles()
            val p = scope.player.coords
            val free = island.filter { it !in clouds && !underHer(it) && also(it) }
            val order = compareBy<CoordGrid>({ gap(it) }, { it.chebyshevDistance(p) })
            // In the bow's reach and in her sight from where she is (a pillar between and the Attack click walks the
            // player back out, into her tail or a cloud: run 51914481648, ticks 222-240), then in reach, then any.
            return free.filter { gap(it) <= reach() && script.sees(boss, it) }.minWithOrNull(order)
                ?: free.filter { gap(it) <= reach() }.minWithOrNull(order)
                ?: free.minWithOrNull(order)
        }

        /** The route holds the Attack click this tick for [reason] (counted while she is up). */
        private fun hold(reason: String): Boolean {
            if (!zul.diving) why.merge(reason, 1, Int::plus)
            return true
        }

        private fun snakelings(): String {
            val killed = snakelingsSeen.count { it.hitpoints <= 0 }
            val up = snakelingsSeen.count { it.isSlotAssigned && it.hitpoints > 0 }
            return "snakelings ${snakelingsSeen.size} (killed $killed, timed out ${snakelingsSeen.size - killed - up}, up $up)"
        }

        /** Her phase's steps left are only barrages and orbs (they land on the island): no shot of hers is coming. */
        private fun onlyIslandSteps(): Boolean {
            val left = zul.phase.steps.drop(zul.stepIndex)
            return left.isNotEmpty() && left.all { step -> step.all { it == ORB_STEP || it.startsWith(CLOUD_STEPS) } }
        }

        /** The worn weapon's attack range (its attackrange param, as PlayerCommons reads it). */
        private fun reach(): Int {
            val weapon = scope.player.worn[Wearpos.RightHand.slot] ?: return 1
            return scope.objTypes[weapon].param(params.attackrange)
        }

        /** Every tile of every venom cloud on the island (each a 3x3 loc by its south-west tile). */
        private fun cloudTiles(): Set<CoordGrid> {
            val out = HashSet<CoordGrid>()
            val zones = island.map { ZoneKey.from(it) }.toSet()
            for (zone in zones) {
                for (loc in scope.findLocs(zone.toCoords())) {
                    if (loc.id !in cloud) continue
                    for (dx in 0 until CLOUD_SIZE) for (dz in 0 until CLOUD_SIZE) out += loc.coords.translate(dx, dz)
                }
            }
            return out
        }

        private fun underHer(t: CoordGrid): Boolean =
            t.x in boss.coords.x until boss.coords.x + boss.size && t.z in boss.coords.z until boss.coords.z + boss.size

        /** Tiles between [t] and her body. */
        private fun gap(t: CoordGrid): Int {
            val dx = maxOf(boss.coords.x - t.x, t.x - (boss.coords.x + boss.size - 1), 0)
            val dz = maxOf(boss.coords.z - t.z, t.z - (boss.coords.z + boss.size - 1), 0)
            return maxOf(dx, dz)
        }

        private fun pending(): Boolean {
            val going = stepTo ?: return false
            if (scope.player.coords != going && ++stepTicks <= STEP_TICKS) return true
            stepTo = null
            return false
        }

        private fun walk(to: CoordGrid): Boolean {
            val p = scope.player
            if (p.coords == to) return false
            println("ZULRAH-REACT ${scope.mapClock.cycle}: ${boss.visType.internalName} from ${p.coords} to $to")
            with(scope) { p.moveGameClick(to) }
            stepTo = to
            stepTicks = 0
            return true
        }

        private companion object {
            const val CLOUD = "snakeboss_poisoncloud"
            const val CLOUD_SIZE = 3
            const val MAGMA = "snakeboss_boss_melee"
            const val TANZANITE = "snakeboss_boss_magic"
            /** From her tail's swing to its landing (specs/zulrah.toml land_ticks 5), and the tick after. */
            const val TAIL_LANDS = 6
            /** Her spec's orb and barrage attacks (`clouds_near`, `clouds_mid`, `clouds_far`). */
            const val ORB_STEP = "orb"
            const val CLOUD_STEPS = "clouds_"
            /** Her spec's green magic, the Jad phase's other attack. */
            const val JAD_MAGIC = "magic"
            /** Her spec's green ranged, her serpentine form's and the Jad phase's other attack. */
            const val GREEN_RANGED = "ranged"
            const val MAGIC_PRAYER = "protect_from_magic"
            const val MISSILES_PRAYER = "protect_from_missiles"
            /** A walk across the island, then back to attacking. */
            const val STEP_TICKS = 6
        }
    }

    private object ShownNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private companion object {
        /**
         * Wiki "Zulrah/Strategies": ranged against her ("A good ranged weapon" for magma and tanzanite; the twisted bow
         * works on all three forms) with Protect from Missiles or Magic. The rune crossbow at 70s fell short: the player
         * died with her at 242 of 500 (run 51908971166). The end-game ranged set; food and doses fill the pack with the
         * two anti-venoms (our estimate of a trip).
         */
        val KIT =
            FightKit(
                CombatGear.END_GAME_RANGED,
                "Wiki, Zulrah/Strategies: ranged, the twisted bow on every form, Protect from Missiles or Magic by form (supplies an estimate)",
                // 28 slots: the set's 3 anglerfish and these 16, 6 prayer potions, 2 anti-venoms, 1 divine ranging potion
                // (the bow and arrows worn).
                food = 16,
                pray = "protect_from_missiles",
                restores = 6,
            )

        /** Strategies: "Anti-venom+ ... venom immunity": two, by the inventory click when venomed. */
        const val VENOM_CURE = "antivenom+"
        const val VENOM_CURE_POTIONS = 2
        /** Strategies' inventory: "1 Bastion potion/Divine ranging potion". */
        const val RANGING_POTION = "4dosedivinerange"
        /** com_mode's value for a bow's second stance (Rapid). */
        const val RAPID = 1
        /** Our estimate: an anglerfish heals 20 or more, her largest unprayed hit is 41 (tanzanite's ranged under Protect from Magic). */
        const val EAT_BELOW = 45

        const val SCALES = "snakeboss_scale"
        const val EXIT_SCROLL = "snakeboss_exit"
        /** The sacrificial boat (map loc snakeboss_boat) and High Priestess Zul-Harcinqa (world spawn). */
        val BOAT = CoordGrid(2214, 3056, 0)
        val HARCINQA = CoordGrid(2193, 3056, 0)
        /** specs/zulrah.toml [arena]: the safe logout and exit land at Zul-Andra, the shrine's landing, her spawn. */
        val ZUL_ANDRA = CoordGrid(2205, 3056, 0)
        val SHRINE_LAND = CoordGrid(2268, 3069, 0)
        val SPAWN = CoordGrid(2266, 3072, 0)
        /** The island round her landing (x 2262-2274, z 3068-3078). */
        const val ISLAND_RADIUS = 9

        const val SPAWN_TICKS = 10
        /** Her 500 health at a ranged player's pace through her dives, with room. */
        const val MAX_TICKS = 2500
        const val DEATH_TICKS = 20
    }
}

/** multiway.json's area for her shrine (specs/zulrah.toml [arena]). */
internal const val ZULRAH_MULTI = "Zulrah"

/**
 * What hurt the player on the route, by source: the npc's form (or none: venom) and the hit's type, each hit as it was
 * queued. Read for the route's story; it changes no hit. The modifier list is rebuilt with each test world.
 */
class ZulrahDamageScript @Inject constructor(private val npcs: NpcList) : PluginScript() {
    override fun ScriptContext.startup() {
        taken.clear()
        counts.clear()
        tailHits.set(0)
        tailDamage.set(0)
        PlayerHitModifiers.register { _ ->
            val source = if (isFromNpc) sourceSlot?.let { npcs[it] }?.visType?.internalName ?: "npc gone" else "no npc"
            val key = "$source ${type.name.lowercase()}"
            taken.merge(key, damage, Int::plus)
            counts.merge(key, 1, Int::plus)
            // Her tail: typeless from her magma form, 20-30 (a cloud's tick is 1-5, while it lingers into her red phase).
            if (source == MAGMA_FORM && type == HitType.Typeless && damage >= TAIL_MIN) {
                tailHits.incrementAndGet()
                tailDamage.addAndGet(damage)
            }
        }
    }

    companion object {
        private const val MAGMA_FORM = "snakeboss_boss_melee"
        /** specs/zulrah.toml's tail: damage 20-30. */
        private const val TAIL_MIN = 20
        private val taken: MutableMap<String, Int> = ConcurrentHashMap()
        private val counts: MutableMap<String, Int> = ConcurrentHashMap()
        private val tailHits = AtomicInteger()
        private val tailDamage = AtomicInteger()

        /** Her tails that hit the player: how many, and their damage. */
        fun tails(): String = "${tailHits.get()} for ${tailDamage.get()}"

        /** e.g. "snakeboss_minion_melee melee 120 in 14 hits", the most first. */
        fun story(): String =
            taken.entries.sortedByDescending { it.value }.joinToString { (key, total) -> "$key $total in ${counts[key]} hits" }
    }
}

/**
 * Marks multiway.json's area for her shrine ([MultiwayJson]) tile by tile in the test world's area index, as the live
 * boot does from the cache (as AraxxorMultiwayScript: a tile that holds exactly multiway is left, anything else fails);
 * [multi] reads it back as the combat scripts do.
 */
class ZulrahMultiwayScript @Inject constructor(private val index: AreaIndex) : PluginScript() {
    override fun ScriptContext.startup() {
        val id = listOf(areas.multiway.id.toShort())
        val found = ShortArrayList()
        for (tile in MultiwayJson.tiles(MultiwayJson.box(ZULRAH_MULTI))) {
            found.clear()
            index.putAreas(tile, found)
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
            checkNotNull(indexed) { "ZulrahMultiwayScript didn't start" }.putAreas(at, found)
            return found.any { it.toInt() == areas.multiway.id }
        }
    }
}
