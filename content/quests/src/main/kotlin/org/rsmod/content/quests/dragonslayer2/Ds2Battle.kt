package org.rsmod.content.quests.dragonslayer2

import jakarta.inject.Inject
import org.rsmod.api.combat.DragonfireAttack
import org.rsmod.api.config.Constants
import org.rsmod.api.config.refs.queues
import org.rsmod.api.death.NpcDeath
import org.rsmod.api.npc.access.StandardNpcAccess
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onApLoc1
import org.rsmod.api.script.onApLoc2
import org.rsmod.api.script.onApLoc3
import org.rsmod.api.script.onApLoc4
import org.rsmod.api.script.onApLoc5
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.interact.InteractionPlayer
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.seq.SeqType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Dragon Slayer II, the battle's Part II (Wiki "The Assault"; Quest Helper getToMainShip, killRedDragon, killIronDragon,
 * killBrutalGreen, boardGrandShip): from the wreck (180) over the wrecked ships' debris to Varrock's grand ship (185),
 * past three ships each held by a dragon the player kills for real (181 red, 182 iron, 183 brutal green). The leaders
 * fighting beside them are scripted: they stand on the decks, can't be attacked and do no damage (the owner's DS2 call).
 *
 * The way is a fixed route ([ROUTE]) over the cache's own obstacles: each crossing has one landing, worked out from the
 * cache map and checked on the server's collision by Ds2WreckPlaythroughTest. A crossing never fails and does no damage
 * (Simplified: the Wiki's Agility fails and fall damage are not done). The obstacle off each ship's deck opens only for
 * a player who has that ship's kill; past the third ship the player reaches the grand ship's rope (184) and climbing it
 * is the next checkpoint (185). A crossing may be taken back the way it came where both ends are on its own level.
 *
 * Every player who damaged a ship's dragon gets its kill when it dies, if it is the one they need next; the dragon
 * comes back after its normal respawn, and a player who has its kill passes its deck freely. On the way to each ship,
 * the ship's dragon breathes on one fixed tile once the player has landed there ([FIRE]): only while it lives and only at
 * a player without its kill, with the normal protections (Dragonfire.kt), and the player stands still until it lands, so
 * no hit falls during a jump.
 *
 * Authored (not Wiki): the landings, the gates' messages, where the dragons and leaders stand and the fire tiles. The
 * wreck is the checkpoint of 180-184 (Wiki): a logout or a login there puts the player back on the wreck, a death or a
 * teleport needs Torfinn, who takes them back to it; the kills they have are kept.
 */
class Ds2Battle
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val players: PlayerList,
    private val npcs: NpcList,
    private val death: NpcDeath,
    private val fire: DragonfireAttack,
) : PluginScript() {
    private val ProtectedAccess.ds2: Int
        get() = player.questState(DRAGON_SLAYER_II)

    override fun ScriptContext.startup() {
        for (type in Ds2BattleLocs.crossings) {
            val unpacked = locTypes[type]
            val label = ROUTE.first { it.loc == unpacked.internalName }.op
            val slot = unpacked.op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
            check(slot in 1..5) { "DS2: ${unpacked.internalName} has no '$label' op" }
            // Most of the debris sits in water with no tile beside it: acted on from REACH tiles, as stepping stones are.
            when (slot) {
                1 -> onApLoc1(type) { if (isWithinApRange(it.loc, REACH)) cross(it.loc) }
                2 -> onApLoc2(type) { if (isWithinApRange(it.loc, REACH)) cross(it.loc) }
                3 -> onApLoc3(type) { if (isWithinApRange(it.loc, REACH)) cross(it.loc) }
                4 -> onApLoc4(type) { if (isWithinApRange(it.loc, REACH)) cross(it.loc) }
                else -> onApLoc5(type) { if (isWithinApRange(it.loc, REACH)) cross(it.loc) }
            }
        }
        for (ship in SHIPS) onNpcQueue(ship.dragon, queues.death) { killed(npc, ship) }
        live = this
    }

    /* Crossing */

    private suspend fun ProtectedAccess.cross(loc: BoundLocInfo) {
        val step = byLoc[loc.coords]
        if (step == null || step.loc != locTypes[loc].internalName) {
            mes(NOTHING)
            return
        }
        val stage = ds2
        if (stage !in Ds2Voyage.WRECKED..LAST_BATTLE_STAGE) return
        val forward = step.kind == Kind.Stone || !mayGoBack(step) || player.coords.chebyshevDistance(step.from) <= player.coords.chebyshevDistance(step.land)
        if (forward) {
            val gate = GATES[step.index]
            if (gate != null && stage < gate.need) {
                mes(gate.refusal)
                return
            }
            move(step, player.coords, step.land)
            if (gate?.sets != null && ds2 == gate.need) player.setQuestState(DRAGON_SLAYER_II, gate.sets)
            breathe(step)
        } else {
            move(step, player.coords, step.from)
        }
    }

    private suspend fun ProtectedAccess.move(step: Step, from: CoordGrid, to: CoordGrid) {
        if (from == to) return
        anim(step.kind.anim)
        if (step.kind != Kind.Climb && from.level == to.level) {
            exactMove(from, to, 0, MOVE_TICKS * CLIENT_CYCLES_PER_TICK, direction(from, to))
        }
        delay(MOVE_TICKS)
        resetAnim()
        if (player.coords != to) telejump(to)
    }

    /** The ship's dragon breathes on the fire tile [step] lands on, while it lives and the player lacks its kill. */
    private suspend fun ProtectedAccess.breathe(step: Step) {
        val ship = FIRE[step.index] ?: return
        if (player.coords != step.land || ds2 >= ship.kill) return
        val dragon = dragonOf(ship) ?: return
        fire.breathe(dragon, player)
        // Still until the fire has landed: no hit during the next jump.
        delay(FIRE_HOLD)
    }

    private fun dragonOf(ship: Ship): Npc? =
        npcs.firstOrNull { it.type.id == ship.dragon.id && it.isSlotAssigned && it.hitpoints > 0 && it.coords.chebyshevDistance(ship.dragonAt) <= DECK_RANGE }

    /* Kills */

    /** Every player who damaged it and needs this kill next gets it; then its normal death and respawn. */
    private suspend fun StandardNpcAccess.killed(dragon: Npc, ship: Ship) {
        val heroes = dragon.heroPoints.toMutableList().filter { it.points > 0 }.map { it.uuid }.toSet()
        for (player in players) {
            if (player.uuid !in heroes || player.questState(DRAGON_SLAYER_II) != ship.kill - 1) continue
            player.setQuestState(DRAGON_SLAYER_II, ship.kill)
            player.mes(ship.killed)
        }
        death.deathNoDrops(this)
    }

    /** The battle's npcs fighting [player] (tests). */
    public fun chasing(player: Player): List<String> =
        npcs.filter { inSquares(it.coords) && (it.interaction as? InteractionPlayer)?.target === player }.map { "${it.type.internalName}@${it.coords}" }

    public enum class Kind(private val seq: () -> SeqType) {
        Jump({ Ds2BattleSeqs.jump }),
        Stone({ Ds2BattleSeqs.stone }),
        Hop({ Ds2BattleSeqs.stone }),
        Climb({ Ds2BattleSeqs.climb }),
        /** The map's own ship ladders between the debris: LadderFallback's, not this script's. */
        Ladder({ Ds2BattleSeqs.climb });

        internal val anim: SeqType
            get() = seq()
    }

    /** One click of the route: [loc] at [at] (its south-west tile), from where the last one landed to [land]. */
    public class Step(public val loc: String, public val op: String, public val at: CoordGrid, public val land: CoordGrid, public val from: CoordGrid) {
        public var index: Int = -1
            internal set

        public val kind: Kind =
            when {
                loc == MAP_LADDER -> Kind.Ladder
                op == "Jump-to" -> Kind.Stone
                op == "Cross" -> Kind.Hop
                op == "Climb-up" -> Kind.Climb
                else -> Kind.Jump
            }
    }

    /** A ship of Part II: its dragon, where it stands, the kill it gives and where its leaders stand. */
    public class Ship(
        public val dragon: NpcType,
        public val dragonAt: CoordGrid,
        public val kill: Int,
        public val leaders: List<Pair<NpcType, CoordGrid>>,
        public val killed: String,
    )

    public companion object {
        /** The running script (tests). */
        @Volatile public var live: Ds2Battle? = null

        /** Quest Helper's stages of Part II: a kill each, then at the grand ship's rope. */
        public const val RED_KILLED: Int = 181
        public const val IRON_KILLED: Int = 182
        public const val BRUTAL_KILLED: Int = 183
        public const val AT_GRAND_SHIP: Int = 184

        /** Authored: where Varrock's grand ship's rope puts the player, on its deck (the checkpoint of 185). */
        public val GRAND_SHIP_DECK: CoordGrid = CoordGrid(1636, 5706, 2)

        /** The battle's squares (x 1600-1727, z 5632-5759): a logout or login in them at 180-184 puts the player on the wreck. */
        public val SQUARES_X: IntRange = 1600..1727
        public val SQUARES_Z: IntRange = 5632..5759

        public fun inSquares(c: CoordGrid): Boolean = c.x in SQUARES_X && c.z in SQUARES_Z

        /** [quest.leave_hooks] battle_checkpoint (180-184): back on the wreck, the kills kept. */
        public fun checkpoint(player: Player) {
            if (inSquares(player.coords)) player.coords = Ds2VoyageHooks.WRECK
        }

        /** A route step on one of the map's own ship ladders (LadderFallback's: their names aren't this script's). */
        public const val MAP_LADDER: String = "the map's ship ladder"

        /** Authored (not Wiki). */
        public const val NOTHING: String = "Nothing interesting happens."

        /** The gates' refusals. Authored (not Wiki). */
        public const val NEED_RED: String = "You should slay the red dragon before moving on." // Authored (not Wiki).
        public const val NEED_IRON: String = "You should slay the iron dragon before moving on." // Authored (not Wiki).
        public const val NEED_BRUTAL: String = "You should slay the brutal green dragon before moving on." // Authored (not Wiki).

        /** The route's steps off each ship's deck, then the grand ship's rope. */
        public val GATE_STEPS: List<Int> = listOf(13, 38, 50, 72)

        /** Quest Helper: 200 is the arrival scene, past Part IV. */
        private const val LAST_BATTLE_STAGE = 199
        private const val REACH = 3
        private const val MOVE_TICKS = 2
        private const val CLIENT_CYCLES_PER_TICK = 30
        /** Long enough for a breath from across the ships to land. */
        private const val FIRE_HOLD = 4
        private const val DECK_RANGE = 8

        private fun c(x: Int, z: Int, level: Int) = CoordGrid(x, z, level)

        /**
         * The route from the wreck to the grand ship's rope, in order: the battle's crossings and the map's ship ladders
         * between them. Each landing is the cache map's (four read from it by hand: the jumps off the first and third
         * decks down onto the debris, the bowsprit's far end and the long jump along the second ship's fallen mast).
         */
        public val ROUTE: List<Step> =
            listOf(
                Step("ds2_agility_jump_1x2", "Jump", c(1692, 5665, 0), c(1688, 5665, 1), c(1695, 5664, 0)),
                Step("ds2_agility_jump_1x2", "Jump", c(1678, 5665, 1), c(1673, 5665, 1), c(1688, 5665, 1)),
                Step("ds2_agility_jump_1x2", "Jump", c(1669, 5667, 1), c(1667, 5667, 0), c(1673, 5665, 1)),
                Step("ds2_agility_diagonal_hop_op", "Cross", c(1666, 5667, 0), c(1662, 5667, 0), c(1667, 5667, 0)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1662, 5664, 0), c(1662, 5664, 0), c(1662, 5667, 0)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1662, 5661, 0), c(1662, 5661, 0), c(1662, 5664, 0)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1659, 5661, 0), c(1659, 5661, 0), c(1662, 5661, 0)),
                Step("ds2_agility_stepping_stone_ship", "Jump-to", c(1656, 5661, 0), c(1656, 5661, 0), c(1659, 5661, 0)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1649, 5662, 0), c(1649, 5662, 0), c(1656, 5661, 0)),
                Step("ds2_agility_diagonal_hop_ap", "Cross", c(1648, 5661, 0), c(1647, 5660, 0), c(1649, 5662, 0)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1644, 5660, 0), c(1644, 5660, 0), c(1647, 5660, 0)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1642, 5660, 0), c(1642, 5660, 0), c(1644, 5660, 0)),
                Step("ds2_boat_kand_agility_climb", "Climb-up", c(1641, 5660, 0), c(1641, 5660, 2), c(1642, 5660, 0)),
                Step("ds2_agility_jump_1x2", "Jump", c(1634, 5666, 2), c(1632, 5666, 0), c(1641, 5660, 2)),
                Step("ds2_agility_diagonal_hop_op", "Cross", c(1631, 5666, 0), c(1625, 5666, 0), c(1632, 5666, 0)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1622, 5666, 0), c(1622, 5666, 0), c(1625, 5666, 0)),
                Step("ds2_agility_climb_hull+porthole", "Climb-up", c(1621, 5666, 0), c(1621, 5668, 2), c(1622, 5666, 0)),
                Step(MAP_LADDER, "Climb-down", c(1621, 5669, 2), c(1621, 5670, 1), c(1621, 5668, 2)),
                Step("ds2_agility_jump_2x1", "Jump", c(1619, 5672, 1), c(1619, 5674, 0), c(1621, 5670, 1)),
                Step("ds2_agility_diagonal_hop_op", "Cross", c(1619, 5675, 0), c(1619, 5681, 0), c(1619, 5674, 0)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1622, 5681, 0), c(1622, 5681, 0), c(1619, 5681, 0)),
                Step("ds2_agility_stepping_stone_ship", "Jump-to", c(1625, 5681, 0), c(1625, 5681, 0), c(1622, 5681, 0)),
                Step(MAP_LADDER, "Climb-up", c(1627, 5681, 0), c(1628, 5681, 1), c(1625, 5681, 0)),
                Step("ds2_agility_mast_1", "Climb-up", c(1633, 5681, 1), c(1640, 5681, 0), c(1628, 5681, 1)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1643, 5681, 0), c(1643, 5681, 0), c(1640, 5681, 0)),
                Step("ds2_agility_jump_1x2", "Jump", c(1644, 5681, 0), c(1647, 5681, 1), c(1643, 5681, 0)),
                Step("ds2_agility_jump_2x1", "Jump", c(1655, 5682, 1), c(1655, 5684, 0), c(1647, 5681, 1)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1655, 5687, 0), c(1655, 5687, 0), c(1655, 5684, 0)),
                Step("ds2_agility_climb_hull", "Climb-up", c(1655, 5688, 0), c(1657, 5688, 2), c(1655, 5687, 0)),
                Step(MAP_LADDER, "Climb-down", c(1659, 5688, 2), c(1660, 5688, 1), c(1657, 5688, 2)),
                Step("ds2_agility_jump_1x2", "Jump", c(1662, 5689, 1), c(1665, 5689, 0), c(1660, 5688, 1)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1668, 5689, 0), c(1668, 5689, 0), c(1665, 5689, 0)),
                Step("ds2_agility_diagonal_hop_op", "Cross", c(1668, 5690, 0), c(1668, 5695, 0), c(1668, 5689, 0)),
                Step(MAP_LADDER, "Climb-up", c(1668, 5698, 0), c(1668, 5699, 1), c(1668, 5695, 0)),
                Step("ds2_agility_jump_2x1", "Jump", c(1668, 5704, 1), c(1668, 5707, 0), c(1668, 5699, 1)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1668, 5710, 0), c(1668, 5710, 0), c(1668, 5707, 0)),
                Step("ds2_agility_diagonal_hop_op", "Cross", c(1669, 5710, 0), c(1672, 5710, 0), c(1668, 5710, 0)),
                Step("ds2_boat_alk_agility_climb", "Climb-up", c(1673, 5710, 0), c(1673, 5710, 2), c(1672, 5710, 0)),
                Step("ds2_agility_jump_1x2", "Jump", c(1679, 5708, 2), c(1690, 5708, 1), c(1673, 5710, 2)),
                Step("ds2_agility_jump_2x1", "Jump", c(1698, 5710, 1), c(1698, 5712, 0), c(1690, 5708, 1)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1698, 5715, 0), c(1698, 5715, 0), c(1698, 5712, 0)),
                Step("ds2_agility_diagonal_hop_ap", "Cross", c(1699, 5716, 0), c(1702, 5719, 0), c(1698, 5715, 0)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1702, 5722, 0), c(1702, 5722, 0), c(1702, 5719, 0)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1705, 5722, 0), c(1705, 5722, 0), c(1702, 5722, 0)),
                Step("ds2_agility_jump_2x1", "Jump", c(1706, 5722, 0), c(1708, 5723, 1), c(1705, 5722, 0)),
                Step("ds2_agility_jump_ship", "Jump", c(1708, 5726, 1), c(1708, 5729, 0), c(1708, 5723, 1)),
                Step("ds2_agility_diagonal_hop_ap", "Cross", c(1709, 5730, 0), c(1710, 5731, 0), c(1708, 5729, 0)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1710, 5734, 0), c(1710, 5734, 0), c(1710, 5731, 0)),
                Step("ds2_agility_diagonal_hop_ap", "Cross", c(1709, 5735, 0), c(1705, 5739, 0), c(1710, 5734, 0)),
                Step("ds2_boat_asg_agility_climb", "Climb-up", c(1704, 5739, 0), c(1704, 5739, 2), c(1705, 5739, 0)),
                Step("ds2_agility_jump_1x2", "Jump", c(1697, 5737, 2), c(1696, 5737, 0), c(1704, 5739, 2)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1693, 5737, 0), c(1693, 5737, 0), c(1696, 5737, 0)),
                Step("ds2_agility_diagonal_hop_op", "Cross", c(1692, 5737, 0), c(1689, 5737, 0), c(1693, 5737, 0)),
                Step("ds2_agility_jump_2x1", "Jump", c(1688, 5737, 0), c(1687, 5738, 0), c(1689, 5737, 0)),
                Step("ds2_agility_jump_1x2", "Jump", c(1684, 5738, 0), c(1682, 5738, 0), c(1687, 5738, 0)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1679, 5738, 0), c(1679, 5738, 0), c(1682, 5738, 0)),
                Step("ds2_agility_diagonal_hop_op", "Cross", c(1678, 5738, 0), c(1673, 5738, 0), c(1679, 5738, 0)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1670, 5738, 0), c(1670, 5738, 0), c(1673, 5738, 0)),
                Step("ds2_agility_diagonal_hop_ap", "Cross", c(1669, 5737, 0), c(1666, 5734, 0), c(1670, 5738, 0)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1663, 5734, 0), c(1663, 5734, 0), c(1666, 5734, 0)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1660, 5734, 0), c(1660, 5734, 0), c(1663, 5734, 0)),
                Step("ds2_agility_jump_2x1", "Jump", c(1659, 5733, 0), c(1657, 5733, 1), c(1660, 5734, 0)),
                Step("ds2_agility_jump_2x1", "Jump", c(1657, 5725, 1), c(1657, 5724, 0), c(1657, 5733, 1)),
                Step("ds2_agility_diagonal_hop_op", "Cross", c(1657, 5723, 0), c(1657, 5719, 0), c(1657, 5724, 0)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1657, 5716, 0), c(1657, 5716, 0), c(1657, 5719, 0)),
                Step("ds2_agility_jump_1x2", "Jump", c(1657, 5714, 0), c(1657, 5713, 1), c(1657, 5716, 0)),
                Step("ds2_agility_jump_1x2", "Jump", c(1655, 5704, 1), c(1654, 5704, 0), c(1657, 5713, 1)),
                Step("ds2_agility_diagonal_hop_ap", "Cross", c(1653, 5703, 0), c(1651, 5701, 0), c(1654, 5704, 0)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1648, 5701, 0), c(1648, 5701, 0), c(1651, 5701, 0)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1645, 5701, 0), c(1645, 5701, 0), c(1648, 5701, 0)),
                Step("ds2_agility_diagonal_hop_ap", "Cross", c(1644, 5702, 0), c(1640, 5706, 0), c(1645, 5701, 0)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1638, 5706, 0), c(1638, 5706, 0), c(1640, 5706, 0)),
                Step("ds2_boat_mist_agility_climb", "Climb-up", c(1637, 5706, 0), c(1636, 5706, 2), c(1638, 5706, 0)),
            ).onEachIndexed { i, step -> step.index = i }

        /** The four landings read from the map by hand (the route test checks them on the server's collision). */
        public val HAND_LANDINGS: List<CoordGrid> = listOf(c(1632, 5666, 0), c(1640, 5681, 0), c(1690, 5708, 1), c(1696, 5737, 0))

        private val byLoc: Map<CoordGrid, Step> = ROUTE.filter { it.kind != Kind.Ladder }.associateBy { it.at }

        /** Back the way it came only where the obstacle and both its ends are on one level. */
        public fun mayGoBack(step: Step): Boolean = step.land.level == step.at.level && step.from.level == step.at.level

        public val SHIPS: List<Ship> by lazy {
            listOf(
                Ship(Ds2BattleNpcs.red_dragon, c(1637, 5661, 2), RED_KILLED, listOf(Ds2BattleNpcs.wom to c(1638, 5669, 2), Ds2BattleNpcs.brundt to c(1640, 5669, 2)), "You have slain the red dragon."), // Authored (not Wiki).
                Ship(Ds2BattleNpcs.iron_dragon, c(1675, 5712, 2), IRON_KILLED, listOf(Ds2BattleNpcs.achietties to c(1675, 5704, 2), Ds2BattleNpcs.jardric to c(1677, 5704, 2)), "You have slain the iron dragon."), // Authored (not Wiki).
                Ship(Ds2BattleNpcs.brutal_green_dragon, c(1699, 5741, 2), BRUTAL_KILLED, listOf(Ds2BattleNpcs.oneiromancer to c(1700, 5731, 2), Ds2BattleNpcs.sir_tiffy to c(1702, 5731, 2)), "You have slain the brutal green dragon."), // Authored (not Wiki).
            )
        }

        /** A gate: the stage a crossing needs, the stage it sets once crossed (if any) and its refusal. */
        private class Gate(val need: Int, val sets: Int?, val refusal: String)

        /** Off each ship's deck, then the grand ship's rope ([GATE_STEPS]). */
        private val GATES: Map<Int, Gate> =
            mapOf(
                13 to Gate(RED_KILLED, null, NEED_RED),
                38 to Gate(IRON_KILLED, null, NEED_IRON),
                50 to Gate(BRUTAL_KILLED, AT_GRAND_SHIP, NEED_BRUTAL),
                72 to Gate(AT_GRAND_SHIP, Ds2Voyage.GRAND_SHIP, NEED_BRUTAL),
            )

        /** The fire tiles: a stone near each ship, on the way to it (route steps 10, 35, 47). */
        private val FIRE: Map<Int, Ship> by lazy { mapOf(10 to SHIPS[0], 35 to SHIPS[1], 47 to SHIPS[2]) }

        /** Dragons on the decks, while one is fighting [player], stop (Escape mid-fight). */
        public fun release(npcs: NpcList, player: Player) {
            for (npc in npcs) {
                if (!inSquares(npc.coords)) continue
                if ((npc.interaction as? InteractionPlayer)?.target === player) npc.defaultMode()
            }
        }

        private fun direction(from: CoordGrid, to: CoordGrid): Int {
            val dx = to.x - from.x
            val dz = to.z - from.z
            return if (kotlin.math.abs(dz) >= kotlin.math.abs(dx)) {
                if (dz > 0) Constants.em_face_north else Constants.em_face_south
            } else {
                if (dx > 0) Constants.em_face_east else Constants.em_face_west
            }
        }
    }
}

internal object Ds2BattleLocs : LocReferences() {
    val crossings: List<LocType> =
        listOf(
            find("ds2_agility_jump_1x2"),
            find("ds2_agility_jump_2x1"),
            find("ds2_agility_jump_ship"),
            find("ds2_agility_diagonal_hop_op"),
            find("ds2_agility_diagonal_hop_ap"),
            find("ds2_agility_stepping_stone"),
            find("ds2_agility_stepping_stone_ship"),
            find("ds2_boat_kand_agility_climb"),
            find("ds2_boat_alk_agility_climb"),
            find("ds2_boat_asg_agility_climb"),
            find("ds2_boat_mist_agility_climb"),
            find("ds2_agility_climb_hull"),
            find("ds2_agility_climb_hull+porthole"),
            find("ds2_agility_mast_1"),
        )
}

internal object Ds2BattleNpcs : NpcReferences() {
    val red_dragon = find("ds2_red_dragon")
    val iron_dragon = find("ds2_iron_dragon")
    val brutal_green_dragon = find("ds2_brut_green_dragon")
    val brundt = find("ds2_battle_brundt")
    val wom = find("ds2_battle_wom")
    val jardric = find("ds2_battle_jardric")
    val achietties = find("ds2_battle_achietties")
    val sir_tiffy = find("ds2_battle_sir_tiffy_cashien")
    val oneiromancer = find("ds2_battle_oneiromancer")
}

internal object Ds2BattleSeqs : SeqReferences() {
    val jump = find("human_jump_hurdle")
    val stone = find("human_steppingstonejump")
    val climb = find("human_reachforladder")
}

/** The battle's npcs stay where they stand: the dragons on their decks, the leaders beside them. */
internal object Ds2BattleNpcEditor : NpcEditor() {
    init {
        for (npc in listOf(
            Ds2BattleNpcs.red_dragon, Ds2BattleNpcs.iron_dragon, Ds2BattleNpcs.brutal_green_dragon,
            Ds2BattleNpcs.brundt, Ds2BattleNpcs.wom, Ds2BattleNpcs.jardric,
            Ds2BattleNpcs.achietties, Ds2BattleNpcs.sir_tiffy, Ds2BattleNpcs.oneiromancer,
        )) {
            edit(npc) { wanderRange = 0 }
        }
    }
}
