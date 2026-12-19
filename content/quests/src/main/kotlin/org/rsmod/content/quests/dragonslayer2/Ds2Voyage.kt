package org.rsmod.content.quests.dragonslayer2

import jakarta.inject.Inject
import java.util.concurrent.ConcurrentHashMap
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.registry.region.RegionRegistry
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.region.RegionRepository
import org.rsmod.api.repo.region.RegionTemplate
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.FINISHING
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.TO_THE_FLEET
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.VOYAGE
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.WRECKED
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.blocks.ownerKey
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.fremenniktrials.fremennikName
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.region.Region
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Dragon Slayer II: the voyage to Ungael (Wiki "The Assault", Part I; Quest Helper takeBoatToUngael
 * and keepShipAfloat):
 * - 170: Torfinn in Rellekka takes you to the fleet, with 4 free inventory spaces (Wiki);
 * - 175: a private copy of Brundt's ship. Its crates give a hammer (masts), a water container
 *   (fires), swamp paste (leaks) and revitalisation potions (warriors). The dragons damage the ship
 *   and you put it right; then it is wrecked;
 * - 180: you wake on the wreck. Each part is a checkpoint (Wiki), so Torfinn takes you back to
 *   the wreck from then on, and a voyage you leave (a logout, a teleport) starts over.
 *
 * Simplified (Ryan's DS2 call 1, "a scripted set-path: fixed holes always patched on click, attackers
 * scripted, then arrive"): four fixed rounds of damage, each starting once the last is put right,
 * in place of the Wiki's four minutes against a falling ship integrity. So the ship can't be lost,
 * and the integrity and timer display (`ds2_boat_defend`) isn't shown.
 *
 * Not on the Wiki (authored, flagged for the checker): which parts are damaged and in what order,
 * the messages, how many swamp pastes and potions a crate gives and that each repair uses one, where
 * the crew and the dragons are, and the tile you wake on.
 */
class Ds2Voyage
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val regionRepo: RegionRepository,
    private val locRepo: LocRepository,
    private val spawns: TempSpawns,
) : PluginScript() {
    /** One player's ship; [open] is the damage left in this [round] (instance coords). */
    private class Ship(val region: Region) {
        var round = 0
        val open = HashMap<CoordGrid, Damage>()
    }

    /** Damage shown by [broken]; once fixed with [tool], [whole] is put back (null: it just goes). */
    private class Damage(
        val broken: LocType,
        val whole: LocType?,
        val op: String,
        val tool: ObjType,
        val usedUp: Boolean,
        val needs: String,
        val fixed: String,
    )

    private val dialogue by lazy { QuestDialogue.load(DragonSlayerII::class.java, "dragon_slayer_ii") }

    private val speakers by lazy {
        mapOf(
            "Torfinn" to Ds2UngaelNpcs.torfinn,
            "Thorvald the Warrior" to Ds2VoyageNpcs.thorvald,
            "Koschei the Deathless" to Ds2VoyageNpcs.koschei,
        )
    }

    // Authored (not Wiki): the messages.
    private val leak = Damage(Ds2VoyageLocs.leak, null, "Fill", Ds2VoyageObjs.paste, true, "some swamp paste to fill the leak", "You fill the leak.")
    private val fire = Damage(Ds2VoyageLocs.fire, null, "Douse", Ds2VoyageObjs.water, false, "a water container to douse the fire", "You douse the fire.")
    private val mast = Damage(Ds2VoyageLocs.mast_broken, Ds2VoyageLocs.mast, "Repair", Ds2VoyageObjs.hammer, false, "a hammer to repair the mast", "You repair the mast.")
    private val starboardWarrior = warrior(Ds2VoyageLocs.soldier_hurt, Ds2VoyageLocs.soldier)
    private val portWarrior = warrior(Ds2VoyageLocs.soldier_hurt_m, Ds2VoyageLocs.soldier_m)

    private fun warrior(hurt: LocType, well: LocType) =
        Damage(hurt, well, "Heal", Ds2VoyageObjs.potion, true, "a revitalisation potion to heal the warrior", "You heal the warrior.")

    /** Authored: the fixed damage of each round, on real tiles of the ship. */
    private val rounds: List<Map<CoordGrid, Damage>> =
        listOf(
            mapOf(deck(1697, 5535) to leak, deck(1695, 5538) to fire),
            mapOf(deck(1696, 5540) to mast, deck(1698, 5537) to starboardWarrior),
            mapOf(deck(1695, 5531) to leak, deck(1697, 5541) to fire, deck(1693, 5535) to portWarrior),
            mapOf(deck(1696, 5532) to mast, deck(1697, 5530) to fire, deck(1695, 5542) to leak, deck(1698, 5531) to starboardWarrior),
        )

    // transient: a voyage is one sitting; leaving the ship in any way only means starting it over.
    private val ships = ConcurrentHashMap<Long, Ship>()

    private val ProtectedAccess.ds2: Int
        get() = player.questState(DRAGON_SLAYER_II)

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            for (torfinn in Ds2UngaelNpcs.torfinns_rellekka) {
                register(npcTypes, torfinn, DRAGON_SLAYER_II, wants = { ds2 in TO_THE_FLEET until FINISHING }) { talkTorfinn(it) }
            }
        }
        for (crate in CRATES) {
            check(onLocOpLabel(locTypes, crate.loc, "Take") { take(crate) }) { "DS2: a ship's crate has no 'Take' op" }
        }
        for (damage in listOf(leak, fire, mast, starboardWarrior, portWarrior)) {
            check(onLocOpLabel(locTypes, damage.broken, damage.op) { fix(it.coords) }) { "DS2: ship damage has no '${damage.op}' op" }
            onOpLocU(damage.broken, damage.tool) { fix(it.loc.coords) }
        }
        onPlayerLogout { loggedOut(player) }
    }

    /* Torfinn */

    private suspend fun ProtectedAccess.talkTorfinn(npc: Npc) {
        var go = false
        val name = player.fremennikName
        val hooks =
            SimpleQuestHooks(
                // Exile isn't tracked (as in Ds2Ungael).
                conditions = mapOf("If the player is not exiled:" to { true }, "If the player is exiled:" to { false }),
                options = mapOf("Yes please." to { go = true }),
                rewrites = { it.replace("[Fremennik name]", name) },
            )
        // The Assault's "Talking to Torfinn": the second section of that name (the first is Ungael's).
        runQuestSection(npc, dialogue, "Talking to Torfinn (2)", hooks, speakers)
        if (!go) return
        if (ds2 >= WRECKED) telejump(WRECK) else board()
    }

    /* Aboard */

    private suspend fun ProtectedAccess.board() {
        val needed = CRATES.count { !carries(it.gives) }
        if (inv.freeSpace() < needed) {
            mes("You need $needed free inventory ${if (needed == 1) "space" else "spaces"} to join the fleet.")
            return
        }
        leaveShip(player)
        val region = regionRepo.add(SHIP_TEMPLATE)
        if (region == null) {
            // Authored: no free instance space (not on the Wiki).
            mes("The fleet isn't ready to sail. Try again in a few seconds.")
            return
        }
        val ship = Ship(region)
        ships[player.ownerKey] = ship
        // The map's own crates are the kind without a "Take" option.
        for (crate in CRATES) place(region.at(crate.at), crate.loc, LocAngle.West)
        if (ds2 < VOYAGE) player.setQuestState(DRAGON_SLAYER_II, VOYAGE)
        telejump(region.at(DECK))
        delay(1)
        for ((npc, at) in CREW) spawns.spawn(player, key(npc), npc, region.at(at), LIFETIME)
        startRound(ship)
    }

    private fun ProtectedAccess.startRound(ship: Ship) {
        for ((at, damage) in rounds[ship.round]) {
            val here = ship.region.at(at)
            place(here, damage.broken, LocAngle.East)
            ship.open[here] = damage
        }
        val dragon = DRAGONS[ship.round % DRAGONS.size]
        spawns.spawn(player, key(dragon), dragon, ship.region.at(DRAGON_AT), LIFETIME)
        mes("The dragons attack the ship! Put the damage right before she sinks.")
    }

    private fun ProtectedAccess.take(crate: Crate) {
        if (carries(crate.gives)) {
            mes("You already have ${crate.name}.")
            return
        }
        if (inv.freeSpace() == 0) {
            mes("You don't have enough inventory space.")
            return
        }
        invAdd(inv, crate.gives, crate.count)
        mes("You take ${crate.name}.")
    }

    private suspend fun ProtectedAccess.fix(at: CoordGrid) {
        val ship = ships[player.ownerKey] ?: return
        val damage = ship.open[at] ?: return
        if (!carries(damage.tool)) {
            mes("You need ${damage.needs}.")
            return
        }
        if (damage.usedUp) invDel(inv, damage.tool, 1)
        ship.open.remove(at)
        if (damage.whole != null) {
            place(at, damage.whole, LocAngle.East)
        } else {
            locRepo.findExact(at, damage.broken)?.let { locRepo.del(it, Int.MAX_VALUE) }
        }
        mes(damage.fixed)
        if (ship.open.isNotEmpty()) return
        delay(ROUND_GAP)
        spawns.despawn(player, key(DRAGONS[ship.round % DRAGONS.size]))
        ship.round++
        if (ship.round < rounds.size) startRound(ship) else crash()
    }

    /** "Crashing the ship": the crew's warnings at sea, then Koschei wakes you on the wreck. */
    private suspend fun ProtectedAccess.crash() {
        val nodes = dialogue.section("Crashing the ship")
        val incoming = nodes.indexOfFirst { it is Node.Line && it.text == "Incoming!" }
        check(incoming >= 0) { "DS2: no 'Incoming!' in the crash" }
        for (line in nodes.take(incoming + 1).filterIsInstance<Node.Line>()) {
            val speaker = speakers.getValue(line.speaker)
            spawns.active(player, key(speaker))?.say(line.text)
            delay(SHOUT_TICKS)
        }
        // Saved and off the ship before the talk: closing it can't leave anyone on a ship that's gone.
        player.setQuestState(DRAGON_SLAYER_II, WRECKED)
        leaveShip(player)
        telejump(WRECK)
        val name = player.fremennikName
        val hooks = SimpleQuestHooks(rewrites = { it.replace("[Fremennik name]", name) })
        startDialogue { QuestDialogueRunner(hooks, speakers).run(this, nodes.drop(incoming + 1)) }
    }

    private fun place(at: CoordGrid, loc: LocType, angle: LocAngle) {
        locRepo.add(at, loc, Int.MAX_VALUE, angle, LocShape.CentrepieceStraight)
    }

    /* Leaving */

    /** Forgets [player]'s ship (the region frees itself once empty), its crew and its dragons. */
    private fun leaveShip(player: Player): Ship? {
        val ship = ships.remove(player.ownerKey) ?: return null
        for ((npc, _) in CREW) spawns.despawn(player, key(npc))
        for (dragon in DRAGONS) spawns.despawn(player, key(dragon))
        return ship
    }

    private fun loggedOut(player: Player) {
        val ship = leaveShip(player) ?: return
        if (aboard(ship, player.coords)) player.coords = Ds2Ungael.RELLEKKA
    }

    private fun aboard(ship: Ship, coords: CoordGrid): Boolean {
        val sw = ship.region.southWest
        val ne = ship.region.northEast
        return RegionRegistry.inWorkingArea(coords) && coords.x in sw.x..ne.x && coords.z in sw.z..ne.z
    }

    private class Crate(val loc: LocType, val at: CoordGrid, val gives: ObjType, val count: Int, val name: String)

    companion object {
        /**
         * The wrecked ship's deck, where Koschei wakes the player (real map, square 26,88). Authored. The
         * map draws it on level 1 as a bridge, so the server has it on level 0; level 1 is open air.
         */
        val WRECK: CoordGrid = CoordGrid(1695, 5664, 0)

        /** Authored: amidships on Brundt's ship. */
        private val DECK = deck(1696, 5536)
        /** Authored: over the water off the starboard side. */
        private val DRAGON_AT = deck(1703, 5534)

        private const val LIFETIME = 6000
        private const val ROUND_GAP = 2
        private const val SHOUT_TICKS = 3
        /** Authored: enough for a voyage (three leaks, three warriors) with some over. */
        private const val SUPPLIES = 5

        /** The crates' tiles are the cache map's (square 26,86); what each gives is the Wiki's. */
        private val CRATES by lazy {
            listOf(
                Crate(Ds2VoyageLocs.hammers, deck(1697, 5543), Ds2VoyageObjs.hammer, 1, "a hammer"),
                Crate(Ds2VoyageLocs.water, deck(1695, 5529), Ds2VoyageObjs.water, 1, "a water container"),
                Crate(Ds2VoyageLocs.paste, deck(1697, 5529), Ds2VoyageObjs.paste, SUPPLIES, "some swamp paste"),
                Crate(Ds2VoyageLocs.potions, deck(1695, 5543), Ds2VoyageObjs.potion, SUPPLIES, "some revitalisation potions"),
            )
        }

        private val CREW: List<Pair<NpcType, CoordGrid>> by lazy {
            listOf(
                Ds2VoyageNpcs.brundt to deck(1696, 5542),
                Ds2VoyageNpcs.thorvald to deck(1697, 5537),
                Ds2VoyageNpcs.koschei to deck(1695, 5536),
            )
        }

        private val DRAGONS: List<NpcType> by lazy { listOf(Ds2VoyageNpcs.green_dragon, Ds2VoyageNpcs.blue_dragon, Ds2VoyageNpcs.red_dragon) }

        /** The fleet's map square (26,86): Brundt's ship, with a ship on either side. */
        private val SHIP_TEMPLATE =
            RegionTemplate.create {
                copyAllLevels(SHIP_ZONE_X, SHIP_ZONE_Z) {
                    zoneWidth = 8
                    zoneLength = 8
                }
            }
        private const val SHIP_ZONE_X = 208
        private const val SHIP_ZONE_Z = 688

        private fun deck(x: Int, z: Int): CoordGrid = CoordGrid(x, z, 1)

        private fun key(npc: NpcType): String = "ds2_voyage_${npc.id}"

        /** [real] (on the copied map square) inside this instance. */
        private fun Region.at(real: CoordGrid): CoordGrid = normal[real]
    }
}

internal object Ds2VoyageLocs : LocReferences() {
    val hammers = find("ds2_viking_ship_hammers")
    val water = find("ds2_viking_ship_water")
    val paste = find("ds2_viking_ship_paste")
    val potions = find("ds2_viking_ship_potions")
    val fire = find("ds2_viking_ship_fire")
    val leak = find("ds2_viking_ship_leak")
    val soldier = find("ds2_viking_ship_soldier")
    val soldier_hurt = find("ds2_viking_ship_soldier_hurt")
    val soldier_m = find("ds2_viking_ship_soldier_m")
    val soldier_hurt_m = find("ds2_viking_ship_soldier_hurt_m")
    val mast = find("ds2_viking_ship_mast")
    val mast_broken = find("ds2_viking_ship_mast_broken")
}

internal object Ds2VoyageNpcs : NpcReferences() {
    val brundt = find("ds2_fleet_brundt")
    val thorvald = find("ds2_fleet_thorvald")
    val koschei = find("ds2_fleet_koschei")
    val green_dragon = find("ds2_green_dragon_flying")
    val blue_dragon = find("ds2_blue_dragon_flying")
    val red_dragon = find("ds2_red_dragon_flying")
}

internal object Ds2VoyageObjs : ObjReferences() {
    val hammer = find("hammer")
    val water = find("ds2_water_container")
    val paste = find("ds2_swamppaste")
    val potion = find("ds2_potion")
}
