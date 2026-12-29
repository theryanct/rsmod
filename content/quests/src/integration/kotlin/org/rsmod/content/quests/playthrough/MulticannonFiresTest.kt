package org.rsmod.content.quests.playthrough

import java.io.File
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.stats
import org.rsmod.api.inv.HeldOpScript
import org.rsmod.api.npc.owner.NpcOwners
import org.rsmod.api.player.ui.IfOverlayButton
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.generic.poison.WeaponPoison
import org.rsmod.content.other.multicannon.CannonImmuneNpcs
import org.rsmod.content.other.multicannon.CannonNoGoAreas
import org.rsmod.content.other.multicannon.Multicannon
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Backlog #1229: the multicannon fires. Wiki (Dwarf multicannon): "Once deployed and loaded with
 * ammunition, the cannon will fire at targets within its line-of-sight and range", and "Squares may
 * be cut off from the target region by an obstacle".
 *
 * Each test sets up a cannon centred on [SPOT] (the Set-up click on the carried base, Dwarf Cannon
 * done), puts a man 3 tiles north-east of the centre and loads [BALLS] cannonballs with the Fire
 * click. The cannon faces north and turns 45 degrees a tick, so north-east is the first direction
 * it fires in.
 *
 * [SPOT] is off the real map: allocZoneCollision only allocates a missing zone and never clears a
 * real one's walls. (The first version stood in Lumbridge, where a wall cut the man off, which read
 * as "the cannon never fires".) [assertOpenGround] checks it before every shot.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MulticannonFiresTest {
    @Test
    fun GameTestState.`cannon fires at an npc in range on open ground`() =
        runInjectedGameTest(PlaythroughDeps::class, StrictScripts.childModule(all = false, extra = CombatScripts.MODULES), *SCRIPTS) { deps ->
            val man = setUp(deps)
            assertOpenGround(deps)
            watching(man) { hits ->
                load()
                advanceUntilHit(hits)
                assertTrue(hits.isNotEmpty()) {
                    "the cannon queued no hit on the man in $MAX_TICKS ticks; centre tile flags ${flags(deps, 0, 0)}"
                }
            }
            player.opLoc3(cannon())
            advance(ticks = 2)
            assertTrue(ballsHeld() < BALLS) { "Empty returned ${ballsHeld()} of $BALLS: no cannonball was used" }
        }

    /**
     * One known obstacle on otherwise open ground cuts the man off: no hit over two full turns. The
     * same loaded cannon then hits him once the obstacle is gone, so nothing else held it back.
     */
    @Test
    fun GameTestState.`cannon holds fire at an npc behind an obstacle until it is gone`() =
        runInjectedGameTest(PlaythroughDeps::class, StrictScripts.childModule(all = false, extra = CombatScripts.MODULES), *SCRIPTS) { deps ->
            val man = setUp(deps)
            assertOpenGround(deps)
            // The one tile between the man (SPOT+3,3) and the cannon's nearest tile (SPOT+1,1).
            val block = SPOT.translate(2, 2)
            watching(man) { hits ->
                deps.collision.add(block.x, block.z, block.level, CollisionFlag.LOC_PROJ_BLOCKER)
                // The collision map is borrowed between tests: the obstacle goes even on a failure.
                try {
                    load()
                    advance(ticks = TWO_TURNS)
                    assertTrue(hits.isEmpty()) { "the cannon fired at the cut-off man: $hits" }
                } finally {
                    deps.collision.remove(block.x, block.z, block.level, CollisionFlag.LOC_PROJ_BLOCKER)
                }
                assertOpenGround(deps)
                advanceUntilHit(hits)
                assertTrue(hits.isNotEmpty()) { "no hit in $MAX_TICKS ticks after the obstacle went" }
            }
        }

    /**
     * rsmod-backlog#1387. Wiki (Giant Roc): "The Giant Roc will destroy a dwarf multicannon if a player uses one." Ours:
     * when the cannon would fire at it, the cannon is destroyed instead, with no hit, and lost (Nulodion replaces it).
     */
    @Test
    fun GameTestState.`the giant roc destroys a cannon that fires at it`() = assertDestroys(ROC)

    /**
     * rsmod-backlog#1407. Wiki (Kalphite Lair): "The cannon will be destroyed by the queen if used in
     * her vicinity". Both her forms (crawling, then airborne).
     */
    @Test
    fun GameTestState.`the kalphite queen destroys a cannon that fires at her`() {
        assertDestroys("kalphite_queen")
        assertDestroys("kalphite_flyingqueen")
    }

    /**
     * rsmod-backlog#1407. Wiki (Dwarf multicannon): "The Kalphite Queen, King Black Dragon, [...] may
     * also destroy a cannon if a player attempts to use it".
     */
    @Test
    fun GameTestState.`the king black dragon destroys a cannon that fires at it`() = assertDestroys("king_dragon")

    /**
     * rsmod-backlog#1407 part 2. Wiki (Dwarf multicannon, Prohibited areas), each boss arena that has
     * its own message there: no cannon is set up at the boss's spawn, and the Wiki's message is sent.
     */
    @Test
    fun GameTestState.`no cannon can be set up in the boss lairs the Wiki names`() {
        for ((lair, tile, message) in NO_CANNON_LAIRS) {
            runInjectedGameTest(PlaythroughDeps::class, StrictScripts.childModule(all = false, extra = CombatScripts.MODULES), *SCRIPTS) { deps ->
                val heard = trySetUp(deps, tile)
                assertTrue(cannonOrNull(tile.translate(-1, -1)) == null) { "$lair: a cannon was set up at $tile; heard $heard" }
                assertTrue(message in heard) { "$lair: no \"$message\"; heard $heard" }
            }
        }
    }

    /**
     * The no-cannon table against the boss specs, read as files (multicannon and bosses don't depend
     * on each other): each boss row is its spec's arena box, on a spec with `cannon = false`; and
     * every `cannon = false` spec has a row, or all its npcs ([specNpcs]) in CannonImmuneNpcs, or is in
     * [NO_DECISION_BASELINE] (rsmod-backlog#1480): `cannon = false` alone does nothing in the game, so a new one gets a
     * decision.
     */
    @Test
    fun `the no-cannon table matches the boss specs`() {
        val specs = File(StandIns.repoRoot(), "content/bosses/specs")
        val problems = ArrayList<String>()
        val rows = CannonNoGoAreas.areas.filter { it.boss != null }.associateBy { it.boss!! }
        for ((boss, area) in rows) {
            val text = File(specs, "$boss.toml").takeIf { it.isFile }?.readText()
            if (text == null) {
                problems += "$boss: no spec file"
                continue
            }
            if (!CANNON_FALSE.containsMatchIn(text)) problems += "$boss: the spec doesn't say cannon = false"
            val m = AREA.find(text)
            val box = m?.groupValues?.drop(1)?.map { it.toInt() }
            val ours = listOf(area.southWest.x, area.southWest.z, area.northEast.x, area.northEast.z, area.southWest.level)
            if (box != ours || area.northEast.level != area.southWest.level) {
                problems += "$boss: table box $ours, spec arena $box"
            }
        }
        val noCannon = specs.listFiles().orEmpty().filter { it.extension == "toml" && CANNON_FALSE.containsMatchIn(it.readText()) }
        for (file in noCannon.sortedBy { it.name }) {
            val key = file.nameWithoutExtension
            val npcs = specNpcs(file.readText())
            val immune = npcs.isNotEmpty() && npcs.all { it in CannonImmuneNpcs.names }
            val decided = key in rows || immune
            if (!decided && key !in NO_DECISION_BASELINE) {
                problems += "$key: cannon = false, but no table row, its npcs $npcs not all in CannonImmuneNpcs, and not in NO_DECISION_BASELINE"
            }
            if (decided && key in NO_DECISION_BASELINE) problems += "$key: decided (a row or immune), so take it out of NO_DECISION_BASELINE"
        }
        val noCannonKeys = noCannon.map { it.nameWithoutExtension }.toSet()
        for (key in NO_DECISION_BASELINE) if (key !in noCannonKeys) problems += "$key: in NO_DECISION_BASELINE without a cannon = false spec"
        assertTrue(problems.isEmpty()) { problems.joinToString("\n") }
    }

    /**
     * Wiki "Demonic gorilla": they "cannot be damaged with a Dwarf multicannon" (infobox immunecannon = Yes). One in
     * another prayer's id (his transmog, CannonImmuneNpcs checks both) is never fired at, and no cannonball is used.
     */
    @Test
    fun GameTestState.`cannon never fires at a demonic gorilla in any of his ids`() =
        runInjectedGameTest(PlaythroughDeps::class, StrictScripts.childModule(all = false, extra = CombatScripts.MODULES), *SCRIPTS) { deps ->
            val gorilla = setUp(deps, target = "mm2_demon_gorilla_1_melee")
            gorilla.transmog(npcTypes.values.first { it.internalName == "mm2_demon_gorilla_1_ranged" }, Int.MAX_VALUE)
            assertOpenGround(deps)
            watching(gorilla) { hits ->
                load()
                advance(ticks = MAX_TICKS)
                assertTrue(hits.isEmpty()) { "the cannon hit a demonic gorilla: $hits" }
            }
            player.opLoc3(cannon())
            advance(ticks = 2)
            assertEquals(BALLS, ballsHeld(), "Empty didn't return every cannonball: one was fired at the gorilla")
        }

    /** Wiki infobox immunecannon = Yes (tools/bosses/wiki_snapshot/Tormented_Demon.infobox): never fired at, no ball used. */
    @Test
    fun GameTestState.`cannon never fires at the Tormented Demon`() = assertNeverFires("tormented_demon_1")

    /** Wiki infobox immunecannon = Yes (Vardorvis.infobox). */
    @Test
    fun GameTestState.`cannon never fires at Vardorvis`() = assertNeverFires("vardorvis")

    /** Wiki infobox immunecannon = Yes (Amoxliatl.infobox). */
    @Test
    fun GameTestState.`cannon never fires at Amoxliatl`() = assertNeverFires("amoxliatl")

    /** Wiki infobox immunecannon = Yes (Duke_Sucellus.infobox). */
    @Test
    fun GameTestState.`cannon never fires at Duke Sucellus`() = assertNeverFires("duke_sucellus_awake")

    /** Wiki infobox immunecannon = Yes (The_Leviathan.infobox). */
    @Test
    fun GameTestState.`cannon never fires at the Leviathan`() = assertNeverFires("leviathan")

    /** Wiki infobox immunecannon = Yes (Kraken.infobox, the whirlpool he sleeps as and him). */
    @Test
    fun GameTestState.`cannon never fires at the Kraken`() = assertNeverFires("slayer_kraken_boss")

    /** Wiki infobox immunecannon = Yes (Hespori.infobox). */
    @Test
    fun GameTestState.`cannon never fires at Hespori`() = assertNeverFires("hespori")

    /** Wiki infobox immunecannon = Yes (Phantom_Muspah.infobox; his other forms are in the same list). */
    @Test
    fun GameTestState.`cannon never fires at the Phantom Muspah`() = assertNeverFires("muspah")

    /** Wiki infobox immunecannon = Yes (Blue_Moon.infobox). */
    @Test
    fun GameTestState.`cannon never fires at the Blue Moon`() = assertNeverFires("pmoon_boss_blue_moon")

    /** Wiki infobox immunecannon = Yes (Eclipse_Moon.infobox). */
    @Test
    fun GameTestState.`cannon never fires at the Eclipse Moon`() = assertNeverFires("pmoon_boss_eclipse_moon")

    /** Wiki infobox immunecannon = Yes (Blood_Moon.infobox). */
    @Test
    fun GameTestState.`cannon never fires at the Blood Moon`() = assertNeverFires("pmoon_boss_blood_moon")

    /** Wiki infobox immunecannon = Yes (Brutus.infobox). */
    @Test
    fun GameTestState.`cannon never fires at Brutus`() = assertNeverFires("cowboss")

    /** Wiki infobox immunecannon = Yes (Gemstone_Crab.infobox). */
    @Test
    fun GameTestState.`cannon never fires at the Gemstone Crab`() = assertNeverFires("gemstone_crab")

    /** Wiki Dwarf multicannon, Prohibited areas: "Gemstone Crab's current location - You can't set up a cannon here." */
    @Test
    fun `no cannon at any of the gemstone crab's nests`() {
        for ((x, z) in listOf(1271 to 3171, 1351 to 3110, 1237 to 3042)) {
            val area = CannonNoGoAreas.at(org.rsmod.map.CoordGrid(x + 2, z + 2, 0))
            assertEquals("You can't set up a cannon here.", area?.message, "the nest at $x,$z")
        }
    }

    /** Wiki infobox immunecannon = Yes (Araxxor.infobox). */
    @Test
    fun GameTestState.`cannon never fires at Araxxor`() = assertNeverFires("araxxor")

    /** Wiki infobox immunecannon = Yes (Vorkath.infobox). */
    @Test
    fun GameTestState.`cannon never fires at Vorkath`() = assertNeverFires("vorkath")

    /** Vorkath.infobox: the sleeping dragon he shows between fights is him too. */
    @Test
    fun GameTestState.`cannon never fires at Vorkath asleep`() = assertNeverFires("vorkath_sleeping")

    /** Vorkath.infobox: immunecannon = Yes for both versions, Dragon Slayer II's too. */
    @Test
    fun GameTestState.`cannon never fires at the quest's Vorkath`() = assertNeverFires("vorkath_quest")

    /** Zombified_spawn.infobox: immunecannon = Yes. */
    @Test
    fun GameTestState.`cannon never fires at the zombified spawn`() = assertNeverFires("vorkath_spawn")

    /**
     * A real cannon hit, a toxic blowpipe worn and the venom roll forced: the hit names its cannonball (Multicannon's
     * shoot, `sourceSecondary`), so it is the cannon's and never the blowpipe's ranged hit; the man is never envenomed.
     * Without the ball on the hit, the first damaging shot would envenom him (the blowpipe's own style is ranged).
     */
    @Test
    fun GameTestState.`a cannon's hit doesn't envenom with a toxic blowpipe worn`() =
        runInjectedGameTest(
            PlaythroughDeps::class,
            StrictScripts.childModule(all = false, extra = CombatScripts.MODULES),
            *(SCRIPTS + WeaponPoison::class),
        ) { deps ->
            val man = setUp(deps)
            assertOpenGround(deps)
            player.setBaseLevel(stats.ranged, 99)
            player.setCurrentLevel(stats.ranged, 99)
            player.worn[Wearpos.RightHand.slot] = InvObj(obj("toxic_blowpipe_loaded"))
            WeaponPoison.forceRoll = true
            try {
                watching(man) { hits ->
                    load()
                    var ticks = 0
                    while (hits.none { it > 0 } && ticks++ < MAX_TICKS * 2) advance(ticks = 1)
                    assertTrue(hits.any { it > 0 }) { "no damaging cannon hit in ${MAX_TICKS * 2} ticks: $hits" }
                    advance(ticks = LAND_TICKS)
                    assertNull(WeaponPoison.venomOf(man), "a cannon hit envenomed the man: hits $hits")
                }
            } finally {
                WeaponPoison.forceRoll = false
            }
        }

    /** NpcOwners: an npc another player owns (the Warriors' Guild armour) is no cannon target; the first test is the control. */
    @Test
    fun GameTestState.`cannon never fires at an npc someone else owns`() =
        runInjectedGameTest(PlaythroughDeps::class, StrictScripts.childModule(all = false, extra = CombatScripts.MODULES), *SCRIPTS) { deps ->
            val man = setUp(deps)
            assertOpenGround(deps)
            val other = registerPlayer(SPOT.translate(6, 6))
            NpcOwners.claim(man, other, "Not yours.")
            try {
                watching(man) { hits ->
                    load()
                    advance(ticks = MAX_TICKS)
                    assertTrue(hits.isEmpty()) { "the cannon hit someone else's npc: $hits" }
                }
            } finally {
                NpcOwners.release(man)
            }
        }

    /** The cannon loaded next to [npc] never hits it, and Empty gives back every cannonball. */
    private fun GameTestState.assertNeverFires(npc: String) =
        runInjectedGameTest(PlaythroughDeps::class, StrictScripts.childModule(all = false, extra = CombatScripts.MODULES), *SCRIPTS) { deps ->
            val target = setUp(deps, target = npc)
            assertOpenGround(deps)
            watching(target) { hits ->
                load()
                advance(ticks = MAX_TICKS)
                assertTrue(hits.isEmpty()) { "the cannon hit $npc: $hits" }
            }
            player.opLoc3(cannon())
            advance(ticks = 2)
            assertEquals(BALLS, ballsHeld(), "Empty didn't return every cannonball: one was fired at $npc")
        }

    /** A cannon loaded next to [npc] is destroyed with no hit on it, and lost (Nulodion replaces it). */
    private fun GameTestState.assertDestroys(npc: String) =
        runInjectedGameTest(PlaythroughDeps::class, StrictScripts.childModule(all = false, extra = CombatScripts.MODULES), *SCRIPTS) { deps ->
            val target = setUp(deps, target = npc)
            assertOpenGround(deps)
            watching(target) { hits ->
                load()
                var ticks = 0
                while (cannonOrNull() != null && ticks++ < MAX_TICKS) advance(ticks = 1)
                assertTrue(cannonOrNull() == null) { "$npc: the cannon still stands after $MAX_TICKS ticks; hits $hits" }
                assertTrue(hits.isEmpty()) { "$npc: the cannon hit it: $hits" }
            }
            val state = deps.varpTypes.values.first { it.internalName == "mcannon_state" }
            assertEquals(LOST, player.vars[state], "$npc: the cannon's state (2: lost, for Nulodion)")
        }

    /** The cannon set up at [SPOT] through the Set-up click, the player beside it, and the man (or [target]). */
    private fun GameTestScope.setUp(deps: PlaythroughDeps, target: String = "man"): Npc {
        for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        VarPlayerIntMapSetter.set(player, deps.varpTypes.values.first { it.internalName == "mcannon" }, DWARF_CANNON_DONE)
        for ((slot, part) in CANNON_PARTS.withIndex()) player.inv[slot] = InvObj(obj(part), 1)
        val base = obj(CANNON_PARTS[0])
        assertEquals("Set-up", base.iop[0], "the cannon base's first inventory op")
        // HeldOp1 is the inventory's If op2 (HeldOpScript).
        val click = IfOverlayButton(player, components.inv_items, 0, base, IfButtonOp.Op2)
        assertTrue(eventBus.publish(click), "no inventory click handler (HeldOpScript)")
        advance(ticks = SET_UP_TICKS)
        cannon()
        // Beside the cannon's west side, so Fire and Empty are plain adjacent ops.
        player.placeAt(SPOT.translate(-2, 0))
        val man = spawnNpc(SPOT.translate(MAN, MAN), npcTypes.values.first { it.internalName == target })
        man.baseHitpointsLvl = NPC_HP
        man.hitpoints = NPC_HP
        man.mode = NpcMode.None
        return man
    }

    private fun GameTestScope.cannon(): BoundLocInfo {
        val loc = cannonOrNull()
        assertNotNull(loc, "no cannon set up at ${SPOT.translate(-1, -1)} (inv ${player.inv.indices.map { player.inv[it]?.id }})")
        return loc!!
    }

    private fun GameTestScope.cannonOrNull(origin: CoordGrid = SPOT.translate(-1, -1)): BoundLocInfo? {
        val type = locTypes.values.first { it.internalName == "dwarf_multicannon1" }
        val loc = findLocs(origin).firstOrNull { it.coords == origin && it.id == type.id } ?: return null
        return BoundLocInfo(loc, type)
    }

    /** The Set-up click on the carried base at [tile] (Dwarf Cannon done); the game messages sent meanwhile. */
    private fun GameTestScope.trySetUp(deps: PlaythroughDeps, tile: CoordGrid): List<String> {
        player.placeAt(tile)
        VarPlayerIntMapSetter.set(player, deps.varpTypes.values.first { it.internalName == "mcannon" }, DWARF_CANNON_DONE)
        for ((slot, part) in CANNON_PARTS.withIndex()) player.inv[slot] = InvObj(obj(part), 1)
        val base = obj(CANNON_PARTS[0])
        val click = IfOverlayButton(player, components.inv_items, 0, base, IfButtonOp.Op2)
        assertTrue(eventBus.publish(click), "no inventory click handler (HeldOpScript)")
        // The click runs at once (red run 50756477049 heard no "You add the base."), and advance()
        // clears the client's messages: collect them before the first tick, then each tick.
        val heard = ArrayList(client.filterIsInstance<MessageGame>().map { it.message })
        repeat(SET_UP_TICKS) {
            advance(ticks = 1)
            heard += client.filterIsInstance<MessageGame>().map { it.message }
        }
        return heard
    }

    /** The Fire click with [BALLS] cannonballs carried; all of them are loaded. */
    private fun GameTestScope.load() {
        player.inv[0] = InvObj(obj(BALL), BALLS)
        player.opLoc1(cannon())
        advance(ticks = 2)
        assertEquals(0, ballsHeld(), "Fire never loaded the cannonballs")
    }

    /** No tile from the cannon's edge to the man, his own included, blocks sight. */
    private fun assertOpenGround(deps: PlaythroughDeps) {
        for (dx in -1..MAN) {
            for (dz in -1..MAN) {
                if (dx <= 1 && dz <= 1) continue // The cannon's own 3x3.
                val tile = SPOT.translate(dx, dz)
                val sight = deps.collision[tile.x, tile.z, tile.level] and BLOCKS_SIGHT
                assertEquals(0, sight, "the test ground at +$dx,+$dz blocks sight: ${flags(deps, dx, dz)}")
            }
        }
    }

    private fun flags(deps: PlaythroughDeps, dx: Int, dz: Int): String {
        val tile = SPOT.translate(dx, dz)
        return "0x" + Integer.toHexString(deps.collision[tile.x, tile.z, tile.level])
    }

    private fun GameTestScope.advanceUntilHit(hits: List<Int>) {
        var ticks = 0
        while (hits.isEmpty() && ticks++ < MAX_TICKS) advance(ticks = 1)
    }

    private fun GameTestScope.ballsHeld(): Int {
        val balls = obj(BALL)
        return player.inv.indices.sumOf { slot -> player.inv[slot]?.takeIf { it.id == balls.id }?.count ?: 0 }
    }

    /** Runs [body] with the damages of the hits queued on [target] so far. */
    private fun watching(target: Npc, body: (List<Int>) -> Unit) {
        val log = HitLog(target)
        val previous = CombatHooks.listener
        CombatHooks.listener = log
        try {
            body(log.queued)
        } finally {
            CombatHooks.listener = previous
        }
    }

    private class HitLog(private val target: Npc) : CombatListener {
        val queued = ArrayList<Int>()

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            if (target === this.target) queued += hit.damage
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) = Unit

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) = Unit

        override fun attackDelay(player: Player, cycles: Int) = Unit

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) = Unit
    }

    private fun GameTestScope.obj(name: String): UnpackedObjType = objTypes.values.first { it.internalName == name }

    private companion object {
        val SPOT = CoordGrid(6400, 6400)

        /** The man's offset from the centre, east and north. */
        const val MAN = 3
        const val BALL = "mcannonball"
        const val BALLS = 10
        const val NPC_HP = 500

        /** Four parts, two ticks each, and a margin. */
        const val SET_UP_TICKS = 12

        /** One full turn is 8 ticks (45 degrees a tick); the first north-east shot comes on tick 1. */
        const val MAX_TICKS = 20
        /** A queued cannon hit lands and its venom roll runs (hit delay and a margin). */
        const val LAND_TICKS = 4
        const val TWO_TURNS = 16
        const val DWARF_CANNON_DONE = 11
        const val ROC = "myarm_giant_roc"

        /** mcannon_state bit 1: lost (Multicannon). */
        const val LOST = 2
        val CANNON_PARTS = listOf("twpart1", "twpart2", "twpart3", "twpart4")

        val CANNON_FALSE = Regex("""(?m)^cannon\s*=\s*false""")
        val AREA = Regex("""(?m)^area\s*=\s*\[\[(\d+),\s*(\d+)],\s*\[(\d+),\s*(\d+)],\s*(\d+)]""")

        val NPC_TABLE = Regex("""(?ms)^\[npc]\s*\n(.*?)(?=^\[|\z)""")
        val NPC_MAIN = Regex("(?m)^main\\s*=\\s*\"([^\"]+)\"")
        val NPC_LISTS = Regex("""(?m)^(?:variants|spawns_as)\s*=\s*\[([^\]]*)]""")
        val QUOTED = Regex("\"([^\"]+)\"")

        /** A spec's npcs: `main`, `variants` and `spawns_as` of its `[npc]` table. */
        fun specNpcs(text: String): List<String> {
            val table = NPC_TABLE.find(text)?.groupValues?.get(1) ?: return emptyList()
            val main = NPC_MAIN.find(table)?.groupValues?.get(1)
            val listed = NPC_LISTS.findAll(table).flatMap { QUOTED.findAll(it.groupValues[1]).map { q -> q.groupValues[1] } }
            return listOfNotNull(main) + listed
        }

        /**
         * `cannon = false` bosses with neither a CannonNoGoAreas row nor every npc in CannonImmuneNpcs: nothing in the
         * game keeps a cannon off them yet (rsmod-backlog#1480, each needs its decision). Infobox immunecannon = No:
         * artio, calvarion, chaos_elemental, chaos_fanatic, crazy_archaeologist, scorpia, spindel and
         * thermonuclear_smoke_devil (the Wiki: he destroys a cannon instead). No immunecannon field in our snapshots:
         * obor, sarachnis, skotizo. Only shrinks.
         */
        val NO_DECISION_BASELINE =
            setOf(
                "artio", "calvarion", "chaos_elemental", "chaos_fanatic", "crazy_archaeologist", "scorpia", "spindel",
                "thermonuclear_smoke_devil", "obor", "sarachnis", "skotizo",
            )

        /** Each lair's boss spawn (its boss spec) and the Wiki's message there (Dwarf multicannon). */
        val NO_CANNON_LAIRS =
            listOf(
                Triple("Bryophyta's lair", CoordGrid(3219, 9932), "You can't set up a cannon here."),
                Triple("Callisto's Den", CoordGrid(3356, 10318), "It doesn't seem safe to set up a cannon here."),
                Triple("Vet'ion's Rest", CoordGrid(3295, 10203, 1), "It doesn't seem safe to set up a cannon here."),
                Triple("the Silk Chasm", CoordGrid(3421, 10201, 2), "It doesn't seem safe to set up a cannon here."),
                // The bridge in front of the Kraken (his spawn is the whirlpool, in the water).
                Triple("Kraken Cove", CoordGrid(2280, 10030), "Lieve McCracken won't be happy if you set up a cannon here."),
                // Out in the cove, where his room's exit lands (specs/kraken.toml arena exit).
                Triple("Kraken Cove (the cove)", CoordGrid(2280, 10016), "Lieve McCracken won't be happy if you set up a cannon here."),
                // Inside, by the way in (his spawn is where he stands).
                Triple("Scurrius' Lair", CoordGrid(3291, 9867), "It's far too damp for you to set up a cannon in here."),
                // Inside, by the portcullis (her spawn is where she sits).
                Triple("Cerberus' Lair", CoordGrid(1240, 1230), "Your cannon would melt if you set it up here."),
                // Inside, on her chamber's landing (AmoxliatlRouteTest walks it).
                Triple("Amoxliatl's room", CoordGrid(1376, 4511), "An ancient magical force won't let you set up a cannon here."),
                // Inside, by the door (his spawn is where he stands).
                Triple("the Alchemical Hydra's chamber", CoordGrid(1358, 10259), "The electricity bursting through this part of the cavern would render the cannon useless."),
                // Inside, where the guild's entrance lands (hespori/Hespori.kt CAVE_IN).
                Triple("Hespori's cave", CoordGrid(1247, 10081), "It's far too damp down here to set up a cannon."),
            )

        const val BLOCKS_SIGHT =
            CollisionFlag.LOC or
                CollisionFlag.LOC_PROJ_BLOCKER or
                CollisionFlag.WALL_NORTH_PROJ_BLOCKER or
                CollisionFlag.WALL_EAST_PROJ_BLOCKER or
                CollisionFlag.WALL_SOUTH_PROJ_BLOCKER or
                CollisionFlag.WALL_WEST_PROJ_BLOCKER or
                CollisionFlag.WALL_NORTH_EAST_PROJ_BLOCKER or
                CollisionFlag.WALL_NORTH_WEST_PROJ_BLOCKER or
                CollisionFlag.WALL_SOUTH_EAST_PROJ_BLOCKER or
                CollisionFlag.WALL_SOUTH_WEST_PROJ_BLOCKER or
                CollisionFlag.BLOCK_PLAYERS

        val SCRIPTS
            get() = (CombatScripts.scripts + HeldOpScript::class + Multicannon::class).toTypedArray()
    }
}
