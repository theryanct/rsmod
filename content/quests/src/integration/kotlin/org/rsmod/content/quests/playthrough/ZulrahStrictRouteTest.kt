package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossAttackLimits
import org.rsmod.content.bosses.zulrah.ZulrahScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.regicide.Regicide.Companion.REGICIDE
import org.rsmod.content.bosses.zulrah.ZulAndraScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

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
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                // Wiki "Zulrah": Regicide's start, to Port Tyras (Zul-Andra's boat checks it).
                completeOtherQuest(REGICIDE)
                setVarp("option_nodef", 1)
                with(KIT) { pack() }
                give(VENOM_CURE + "4", VENOM_CURE_POTIONS)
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
                server("she is killed through a whole rotation as a player kills her; her snakelings go") { player ->
                    val scope = checkNotNull(world)
                    var boss: Npc? = null
                    for (t in 1..SPAWN_TICKS) {
                        boss = scope.npcRepo.findAll(ZoneKey.from(SPAWN), 2).firstOrNull { it.type.internalName == ZulrahScript.MAIN && it.hitpoints > 0 }
                        if (boss != null) break
                        scope.advance()
                    }
                    val npc = checkNotNull(boss) { "she never came at $SPAWN" }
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
        private var tailHits = 0
        private var cloudSteps = 0
        val firstRotation: Int = zul.rotation

        fun story(): String =
            "tails $tails (stepped from all but $tailHits), cloud steps $cloudSteps; she is ${boss.visType.internalName} at ${boss.coords}, " +
                "phases ${zul.forms}, attacks ${zul.attacks}, diving ${zul.diving}; player at ${scope.player.coords} with ${scope.player.hitpoints}"

        /** Strategies: Missiles against green (and its Jad phase's ranged), Magic against tanzanite and the Jad phase's magic. */
        fun prayer(npc: Npc): String =
            when (npc.visType.internalName) {
                TANZANITE -> MAGIC_PRAYER
                ZulrahScript.MAIN -> if (BossAttackLimits.of(npc)?.contains(JAD_MAGIC) == true) MAGIC_PRAYER else MISSILES_PRAYER
                else -> MISSILES_PRAYER
            }

        fun react(npc: Npc): Boolean {
            val p = scope.player
            val swung = zul.attacks > seen
            seen = zul.attacks
            if (swung && npc.visType.internalName == MAGMA) {
                tails++
                val stare = p.coords
                val out = pick { it.chebyshevDistance(stare) >= 2 }
                if (out != null) return walk(out)
                tailHits++
            }
            if (pending()) return true
            val clouds = cloudTiles()
            if (p.coords in clouds) {
                val out = pick { it !in clouds }
                if (out != null) {
                    cloudSteps++
                    return walk(out)
                }
            }
            return false
        }

        /** The free island tile nearest to her body that also passes [also]: off every cloud and from under her. */
        private fun pick(also: (CoordGrid) -> Boolean): CoordGrid? {
            val clouds = cloudTiles()
            val p = scope.player.coords
            return island.filter { it !in clouds && !underHer(it) && also(it) }.minWithOrNull(compareBy({ gap(it) }, { it.chebyshevDistance(p) }))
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
            /** Her spec's green magic, the Jad phase's other attack. */
            const val JAD_MAGIC = "magic"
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
         * Wiki "Zulrah/Strategies": ranged against her ("A good ranged weapon" for magma and tanzanite) with Protect from
         * Missiles or Magic; a rune crossbow and black d'hide at 70s. Food, doses and cures: our estimate of a trip.
         */
        val KIT =
            FightKit(
                CombatGear.MEDIUM_RANGED,
                "Wiki, Zulrah/Strategies: ranged, Protect from Missiles or Magic by form; the medium set (supplies an estimate)",
                food = 16,
                pray = "protect_from_missiles",
                restores = 4,
            )

        /** Strategies: "Anti-venom+ ... venom immunity": two, by the inventory click when venomed. */
        const val VENOM_CURE = "antivenom+"
        const val VENOM_CURE_POTIONS = 2
        /** Our estimate: a shark heals 20, her largest unprayed hit is 41 (tanzanite's ranged under Protect from Magic). */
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
        /** Her 500 health at a rune crossbow's pace through her dives, with room. */
        const val MAX_TICKS = 2500
        const val DEATH_TICKS = 20
    }
}
