package org.rsmod.content.quests.dragonslayer2

import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.WeakHashMap
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.registry.player.PlayerRegistry
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.blocks.ownerKey
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.framework.spec.QuestLeaveHooks
import org.rsmod.content.quests.framework.spec.QuestSpecHooks
import org.rsmod.content.quests.fremenniktrials.fremennikName
import org.rsmod.game.MapClock
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocInfo
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Dragon Slayer II: the voyage to Ungael (Wiki "The Assault", Part I; Quest Helper takeBoatToUngael and keepShipAfloat).
 * The spec (dragon_slayer_ii.toml) has Torfinn's talk, the crates' and the damage's ops, and its `leave_hooks` put a
 * player at 175 ashore on a logout, a login after a restart or a death. The ship is [Ds2VoyageHooks].
 */
object Ds2Voyage {
    /** Quest Helper keepShipAfloat. */
    const val VOYAGE: Int = 175
    /** Quest Helper getToMainShip: the wreck. */
    const val WRECKED: Int = 180
    /** Quest Helper's grand ship (Part III): the later stages'. */
    const val GRAND_SHIP: Int = 185
}

/**
 * The voyage's parts the spec calls (DragonSlayerIIHooks adds them):
 * - 170: Torfinn takes you to the fleet ("Talking to Torfinn (2)"), with 4 free inventory spaces (Wiki);
 * - 175: Brundt's ship, on the map where it is (square 26,86, its deck on level 1). Its crates give a hammer (masts),
 *   a water container (fires), swamp paste (leaks) and revitalisation potions (the wounded rowers), as the Wiki pairs
 *   them; the dragons damage the ship and you put it right; then "Crashing the ship";
 * - 180: you wake on the wreck (Koschei). It is a checkpoint (Wiki): Torfinn takes you back to it.
 *
 * The ship is one place in the world, not a copy per player: one player sails at a time, and another is told it is
 * busy. It frees itself on every way off it: the crash, a logout (ashore by Torfinn), a death, a teleport, and a
 * login on its deck after a restart (ashore). A ship whose sailor has left by a teleport is freed, its crew and
 * dragons gone, as soon as anyone asks Torfinn; so is one whose sailor has stood idle on its deck for 5 minutes, when
 * someone else asks (the idle one goes back to Torfinn's dock and is told). Each tile it changed (its crates' Take
 * forms, the damage) gets the map's loc back.
 *
 * Simplified (the owner's DS2 call 1, "a scripted set-path: fixed holes always patched on click, attackers scripted,
 * then arrive"): four fixed rounds of damage, each starting once the last is put right, in place of the Wiki's four
 * minutes against a falling ship integrity. So the ship can't be lost, and no integrity or timer is shown.
 *
 * Not on the Wiki (authored, flagged for the checker): which parts are damaged and in what order, the messages, how
 * many swamp pastes and potions a crate gives and that each repair uses one, where the crew and the dragons are, the
 * tile you board on and the busy line. Past the wreck Torfinn takes you back to the battle's checkpoints ([go]).
 */
@Singleton
public class Ds2VoyageHooks
@Inject
constructor(
    private val locRepo: LocRepository,
    private val spawns: TempSpawns,
    private val players: PlayerList,
    private val npcs: NpcList,
    private val objTypes: ObjTypeList,
    private val collision: CollisionFlagMap,
    private val playerRegistry: PlayerRegistry,
    private val clock: MapClock,
) {
    /**
     * The one sailing: whose it is, its [round], the damage left in it, each changed tile's map loc (or none), and the
     * clock of its sailor's last crate or repair ([IDLE_TICKS]).
     */
    private class Sailing(val owner: Long, var lastActive: Int) {
        var round = 0
        val open = HashMap<CoordGrid, Damage>()
        val changed = HashMap<CoordGrid, LocInfo?>()
    }

    /** Damage shown by [broken]; once fixed with [tool], [whole] is put there (null: it just goes). */
    private class Damage(
        val broken: LocType,
        val whole: LocType?,
        val tool: ObjType,
        val usedUp: Boolean,
        val needs: String,
        val fixed: String,
    )

    private class Crate(val loc: LocType, val mapLoc: LocType, val at: CoordGrid, val gives: ObjType, val count: Int, val name: String)

    private val dialogue by lazy { QuestDialogue.load(DragonSlayerII::class.java, "dragon_slayer_ii") }

    private val speakers by lazy {
        mapOf("Thorvald the Warrior" to Ds2VoyageNpcs.thorvald, "Koschei the Deathless" to Ds2VoyageNpcs.koschei)
    }

    // The Wiki's pairs: swamp paste fills leaks, water douses fires, a hammer repairs masts, a revitalisation potion
    // heals the warriors. Authored (not Wiki): the messages.
    private val leak by lazy { Damage(Ds2VoyageLocs.leak, null, Ds2VoyageObjs.paste, true, "some swamp paste to fill the leak", "You fill the leak.") }
    private val fire by lazy { Damage(Ds2VoyageLocs.fire, null, Ds2VoyageObjs.water, false, "a water container to douse the fire", "You douse the fire.") }
    private val mast by lazy {
        Damage(Ds2VoyageLocs.mast_broken, Ds2VoyageLocs.mast, Ds2VoyageObjs.hammer, false, "a hammer to repair the mast", "You repair the mast.")
    }
    private val starboardWarrior by lazy { warrior(Ds2VoyageLocs.soldier_hurt, Ds2VoyageLocs.soldier) }
    private val portWarrior by lazy { warrior(Ds2VoyageLocs.soldier_hurt_m, Ds2VoyageLocs.soldier_m) }

    private fun warrior(hurt: LocType, well: LocType) =
        Damage(hurt, well, Ds2VoyageObjs.potion, true, "a revitalisation potion to heal the warrior", "You heal the warrior.")

    /** Authored: the fixed damage of each round, on deck tiles of the ship. Every crate's item is needed. */
    private val rounds: List<Map<CoordGrid, Damage>> by lazy {
        ROUND_TILES.zip(
            listOf(listOf(leak, fire), listOf(mast, starboardWarrior), listOf(leak, fire, portWarrior), listOf(mast, fire, leak, starboardWarrior))
        ) { tiles, damage ->
            check(tiles.size == damage.size) { "DS2: a round's tiles and damage differ" }
            tiles.zip(damage).toMap()
        }
    }

    // transient: a voyage is one sitting; leaving the ship in any way only means starting it over.
    @Volatile private var sailing: Sailing? = null

    /** Players who said "Yes please." to Torfinn: they go once the chat has ended. */
    // transient: set and read within one chat with Torfinn (a close before its end drops the trip, not progress).
    private val chosen = WeakHashMap<Player, Unit>()

    private val ProtectedAccess.ds2: Int
        get() = player.questState(DRAGON_SLAYER_II)

    public fun addTo(hooks: QuestSpecHooks) {
        with(hooks) {
            action("voyage_chosen") { chosen[player] = Unit }
            action("voyage_declined") { chosen.remove(player) }
            action("voyage_go") { if (chosen.remove(player) != null) go() }
            action("voyage_take", QuestSpecHooks.ClickedLoc) { take(it) }
            action("voyage_fix", QuestSpecHooks.ClickedLoc) { fix(it.coords) }
            // [quest.leave_hooks]: a logout, a login after a restart (nothing sails then) or a death at 175.
            leave("voyage_ashore") { player, moment -> ashore(player, moment) }
            action("wreck_escape") { escape() }
        }
        live = this
    }

    /* Torfinn */

    /** Aboard at 170-175; back to the last checkpoint after: the wreck (180-184), Varrock's grand ship (185-199). */
    private suspend fun ProtectedAccess.go() {
        when {
            // Part V (200-201): the deck, refused while Galvek is someone else's (Ds2Finale).
            ds2 >= Ds2Finale.READY -> Ds2Finale.live?.run { toDeck() }
            // The battle's last fights (185-199): refused while the deck is Galvek's (a dream, a quester's fight or scene).
            ds2 >= Ds2Voyage.GRAND_SHIP && Ds2Finale.live?.deckTaken(player) == true -> mes(Ds2Finale.BUSY)
            ds2 >= Ds2Voyage.GRAND_SHIP -> {
                telejump(Ds2Battle.GRAND_SHIP_DECK)
                Ds2Battle.live?.startFight(player)
            }
            ds2 >= Ds2Voyage.WRECKED -> telejump(WRECK)
            else -> board()
        }
    }

    /**
     * Brundt's "Escape" (his cache op) on the wreck, and the leaders' on the ships, 180-199: back to land at Torfinn's
     * dock after a confirmation (the Wiki: the way to escape "has a confirmation"), the stage kept, so Torfinn takes
     * you back to the checkpoint. A dragon fighting the player stops. Authored (not Wiki): the confirmation's lines and
     * where it lands. Closing it changes nothing.
     */
    public suspend fun ProtectedAccess.escape() {
        if (!choice2(ESCAPE_YES, true, ESCAPE_NO, false, title = ESCAPE_TITLE)) return
        Ds2Battle.release(npcs, player)
        Ds2Battle.live?.endFight(player)
        telejump(Ds2Ungael.RELLEKKA)
    }

    /* Aboard */

    private suspend fun ProtectedAccess.board() {
        val needed = CRATES.count { !carries(it.gives) }
        if (inv.freeSpace() < needed) {
            mes("You need $needed free inventory ${if (needed == 1) "space" else "spaces"} to join the fleet.")
            return
        }
        if (busyFor(player)) {
            mes(BUSY)
            return
        }
        leaveShip(player)
        val ship = Sailing(player.ownerKey, clock.cycle)
        sailing = ship
        // The map's own crates are the kind without a "Take" option: the Take kind stands in for them while it sails.
        for (crate in CRATES) {
            val mapCrate = locRepo.findExact(crate.at, crate.mapLoc)
            change(ship, crate.at, crate.loc, mapCrate?.angle ?: LocAngle.West, mapCrate?.shape ?: LocShape.CentrepieceStraight)
        }
        if (ds2 < Ds2Voyage.VOYAGE) player.setQuestState(DRAGON_SLAYER_II, Ds2Voyage.VOYAGE)
        telejump(BOARD_AT)
        delay(1)
        for ((npc, at) in CREW) spawns.spawn(player, key(npc), npc, at, LIFETIME)
        startRound(ship)
    }

    private fun ProtectedAccess.startRound(ship: Sailing) {
        for ((at, damage) in rounds[ship.round]) {
            change(ship, at, damage.broken, LocAngle.East, LocShape.CentrepieceStraight)
            ship.open[at] = damage
        }
        val dragon = DRAGONS[ship.round % DRAGONS.size]
        spawns.spawn(player, key(dragon), dragon, DRAGON_AT, LIFETIME)
        mes("The dragons attack the ship! Put the damage right.")
    }

    /** A crate's Take: its item, again whenever the player has none (dropped or used up). */
    private fun ProtectedAccess.take(loc: BoundLocInfo) {
        val ship = sailing?.takeIf { it.owner == player.ownerKey } ?: return
        ship.lastActive = clock.cycle
        val crate = CRATES.firstOrNull { it.at == loc.coords } ?: return
        if (carries(crate.gives)) {
            mes("You already have ${crate.name}.")
            return
        }
        if (inv.freeSpace() == 0) {
            mes("You don't have enough inventory space.")
            return
        }
        // A crate's item takes one space (the Wiki's 4 for the four): several only if it stacks.
        invAdd(inv, crate.gives, if (objTypes[crate.gives].isStackable) crate.count else 1)
        mes("You take ${crate.name}.")
    }

    private suspend fun ProtectedAccess.fix(at: CoordGrid) {
        val ship = sailing?.takeIf { it.owner == player.ownerKey } ?: return
        ship.lastActive = clock.cycle
        val damage = ship.open[at] ?: return
        if (!carries(damage.tool)) {
            mes("You need ${damage.needs}.")
            return
        }
        if (damage.usedUp) invDel(inv, damage.tool, 1)
        ship.open.remove(at)
        if (damage.whole != null) {
            change(ship, at, damage.whole, LocAngle.East, LocShape.CentrepieceStraight)
        } else {
            locRepo.findExact(at, damage.broken)?.let { locRepo.del(it, Int.MAX_VALUE) }
        }
        mes(damage.fixed)
        if (ship.open.isNotEmpty()) return
        delay(ROUND_GAP)
        if (sailing !== ship) return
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
        // Saved and off the ship before the talk: closing it can't leave anyone on the ship.
        player.setQuestState(DRAGON_SLAYER_II, Ds2Voyage.WRECKED)
        leaveShip(player)
        telejump(WRECK)
        val name = player.fremennikName
        val hooks = SimpleQuestHooks(rewrites = { it.replace("[Fremennik name]", name) })
        startDialogue { QuestDialogueRunner(hooks, speakers).run(this, nodes.drop(incoming + 1)) }
    }

    /** Puts [loc] on [at] for this sailing, remembering the map's loc there the first time. */
    private fun change(ship: Sailing, at: CoordGrid, loc: LocType, angle: LocAngle, shape: LocShape) {
        if (at !in ship.changed) ship.changed[at] = locRepo.findExact(at, shape)
        locRepo.add(at, loc, Int.MAX_VALUE, angle, shape)
    }

    /* Leaving */

    /**
     * Whether another player sails now, so [player] can't board. A sailing whose player has left it (a teleport, or
     * offline) is ended here, its crew and dragons gone, so the ship is [player]'s to take at once. So is one whose
     * sailor has taken no crate and made no repair for [IDLE_TICKS]: they go back to Torfinn's dock, still at 175, and
     * are told why. Nobody asking: nothing happens to an idle sailor.
     */
    public fun busyFor(player: Player): Boolean {
        val current = sailing ?: return false
        if (current.owner == player.ownerKey) return false
        val sailor = players.firstOrNull { it.ownerKey == current.owner }
        if (sailor != null && onDeck(sailor.coords) && sailor.questState(DRAGON_SLAYER_II) == Ds2Voyage.VOYAGE) {
            if (clock.cycle - current.lastActive < IDLE_TICKS) return true
            leaveShip(sailor)
            PathingEntityCommon.telejump(sailor, collision, Ds2Ungael.RELLEKKA)
            sailor.mes(IDLE_SENT_ASHORE)
            return false
        }
        if (sailor != null) leaveShip(sailor) else free(current)
        return false
    }

    /** Someone sails now (tests). */
    public val sailingNow: Boolean
        get() = sailing != null

    /** Any damage on the deck's tiles (tests: none once a trip has ended). */
    public fun damageLeft(): Boolean {
        val broken = listOf(Ds2VoyageLocs.leak, Ds2VoyageLocs.fire, Ds2VoyageLocs.mast_broken, Ds2VoyageLocs.soldier_hurt, Ds2VoyageLocs.soldier_hurt_m)
        return ROUND_TILES.flatten().any { at -> broken.any { locRepo.findExact(at, it) != null } }
    }

    /** Ends [player]'s sailing, if theirs: its crew and dragons go, and every tile it changed gets the map's loc back. */
    public fun leaveShip(player: Player) {
        val ship = sailing?.takeIf { it.owner == player.ownerKey } ?: return
        for ((npc, _) in CREW) spawns.despawn(player, key(npc))
        for (dragon in DRAGONS) spawns.despawn(player, key(dragon))
        free(ship)
    }

    /** The ship as the map has it, and nobody sailing. */
    private fun free(ship: Sailing) {
        for ((at, before) in ship.changed) {
            if (before != null) {
                locRepo.add(before, Int.MAX_VALUE)
            } else {
                locRepo.findExact(at, LocShape.CentrepieceStraight)?.let { locRepo.del(it, Int.MAX_VALUE) }
            }
        }
        ship.changed.clear()
        ship.open.clear()
        if (sailing === ship) sailing = null
    }

    /** A logout, a login after a restart or a death: off the ship (ashore by Torfinn, if still on its deck). */
    public fun ashore(player: Player, moment: QuestLeaveHooks.Moment) {
        chosen.remove(player)
        leaveShip(player)
        // The player's npc block goes with them (Ds2Battle.moveOnLeave): none is left on the deck's tile.
        if (onDeck(player.coords)) Ds2Battle.moveOnLeave(player, Ds2Ungael.RELLEKKA, moment, playerRegistry)
    }

    public companion object {
        /**
         * The wrecked ship's deck, where Koschei wakes the player (real map, square 26,88). Authored. The map draws it
         * on level 1 as a bridge, so the server has it on level 0; level 1 is open air.
         */
        public val WRECK: CoordGrid = CoordGrid(1695, 5664, 0)

        /** Authored: amidships on Brundt's ship. */
        public val BOARD_AT: CoordGrid = deck(1696, 5536)
        /** Authored: over the water off the starboard side. */
        private val DRAGON_AT = deck(1703, 5534)

        /** Brundt's ship on the map (square 26,86, level 1): the box a player on it stands in. Authored, around its deck. */
        public val SHIP_X: IntRange = 1688..1704
        public val SHIP_Z: IntRange = 5524..5548
        public const val SHIP_LEVEL: Int = 1

        /** Authored (not Wiki: the ship is an instance there). */
        public const val BUSY: String = "The fleet is already sailing with someone aboard. Try again in a moment."

        /** Authored: the sailor sent ashore for being idle while someone else waits. */
        public const val IDLE_SENT_ASHORE: String = "You stood idle too long and the fleet sailed without you. Talk to Torfinn to try again."

        /** Authored (not Wiki): Brundt's Escape confirmation on the wreck. */
        public const val ESCAPE_TITLE: String = "Escape to Rellekka? You'll have to come back to the wreck." // Authored (not Wiki).
        public const val ESCAPE_YES: String = "Yes, escape to Rellekka." // Authored (not Wiki).
        public const val ESCAPE_NO: String = "No, stay and fight." // Authored (not Wiki).

        /**
         * Brundt on the wreck's deck (server level 0, as [WRECK]): a world spawn (the quests' npcs.toml), there for
         * everyone; his Escape only does something at 180-199. Authored: the tile.
         */
        public val WRECK_BRUNDT: CoordGrid = CoordGrid(1695, 5662, 0)

        /** Authored: 5 minutes (500 ticks) without a crate or a repair frees the ship for someone who asks. */
        public const val IDLE_TICKS: Int = 500

        /** The running hooks (tests). */
        @Volatile public var live: Ds2VoyageHooks? = null

        private const val LIFETIME = 6000
        private const val ROUND_GAP = 2
        private const val SHOUT_TICKS = 3
        /** Authored: enough for a voyage (three leaks, three warriors) with some over. */
        private const val SUPPLIES = 5

        public fun onDeck(coords: CoordGrid): Boolean = coords.level == SHIP_LEVEL && coords.x in SHIP_X && coords.z in SHIP_Z

        /**
         * The crates' tiles, the cache map's (square 26,86: the hammers', the water's, the paste's, the potions'); what
         * each gives is the Wiki's.
         */
        public val CRATE_AT: List<CoordGrid> = listOf(deck(1697, 5543), deck(1695, 5529), deck(1697, 5529), deck(1695, 5543))

        /**
         * Authored: each round's damaged tiles on the deck (the masts and warriors on the map's own, which get them back).
         * Round 1 a leak and a fire; 2 a mast and the starboard warrior; 3 a leak, a fire and the port warrior; 4 a mast,
         * a fire, a leak and the starboard warrior.
         */
        public val ROUND_TILES: List<List<CoordGrid>> =
            listOf(
                listOf(deck(1697, 5535), deck(1695, 5538)),
                listOf(deck(1696, 5540), deck(1698, 5537)),
                listOf(deck(1695, 5531), deck(1697, 5541), deck(1693, 5535)),
                listOf(deck(1696, 5532), deck(1697, 5530), deck(1695, 5542), deck(1698, 5531)),
            )

        private val CRATES by lazy {
            listOf(
                Crate(Ds2VoyageLocs.hammers, Ds2VoyageLocs.hammers_map, CRATE_AT[0], Ds2VoyageObjs.hammer, 1, "a hammer"),
                Crate(Ds2VoyageLocs.water, Ds2VoyageLocs.water_map, CRATE_AT[1], Ds2VoyageObjs.water, 1, "a water container"),
                Crate(Ds2VoyageLocs.paste, Ds2VoyageLocs.paste_map, CRATE_AT[2], Ds2VoyageObjs.paste, SUPPLIES, "some swamp paste"),
                Crate(Ds2VoyageLocs.potions, Ds2VoyageLocs.potions_map, CRATE_AT[3], Ds2VoyageObjs.potion, SUPPLIES, "some revitalisation potions"),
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

        private fun deck(x: Int, z: Int): CoordGrid = CoordGrid(x, z, SHIP_LEVEL)

        private fun key(npc: NpcType): String = "ds2_voyage_${npc.id}"
    }
}

internal object Ds2VoyageLocs : LocReferences() {
    val hammers = find("ds2_viking_ship_hammers")
    val water = find("ds2_viking_ship_water")
    val paste = find("ds2_viking_ship_paste")
    val potions = find("ds2_viking_ship_potions")
    val hammers_map = find("ds2_viking_ship_hammers_noop")
    val water_map = find("ds2_viking_ship_water_noop")
    val paste_map = find("ds2_viking_ship_paste_noop")
    val potions_map = find("ds2_viking_ship_potions_noop")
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
