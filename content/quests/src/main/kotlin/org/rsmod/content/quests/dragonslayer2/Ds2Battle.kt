package org.rsmod.content.quests.dragonslayer2

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.combat.DragonfireAttack
import org.rsmod.api.config.Constants
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.registry.player.PlayerRegistry
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.content.bosses.toolkit.BossQuestPoolsEnd
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.framework.blocks.QuestTicks
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.spec.QuestLeaveHooks
import org.rsmod.content.quests.framework.spec.QuestSpecHooks
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.interact.InteractionPlayer
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.seq.SeqType
import org.rsmod.events.EventBus
import org.rsmod.map.CoordGrid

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
 * is the next checkpoint (185). A crossing may be taken back the way it came where both ends are on its own level and
 * its landing is within the op's reach of it ([TAKE_OFF]); a longer one is one way, as the level-changing ones are.
 *
 * Every player who damaged a ship's dragon and is still near gets its kill when it dies (the spec's [[kills]], share),
 * if it is the one they need next; the dragon
 * comes back after its normal respawn, and a player who has its kill passes its deck freely. On the way to each ship,
 * the ship's dragon breathes on one fixed tile once the player has landed there ([FIRE]): only while it lives and only at
 * a player without its kill, with the normal protections (Dragonfire.kt), and the player stands still until it lands, so
 * no hit falls during a jump.
 *
 * Authored (not Wiki): the landings, the gates' messages, where the dragons and leaders stand and the fire tiles. The
 * wreck is the checkpoint of 180-184 (Wiki), the grand ship's deck from 185: a logout or a login in the battle puts the
 * player back on it, a death or a teleport needs Torfinn, who takes them back to it; the stage they have is kept.
 *
 * On the grand ship (Part III, 185, the first wave, 190, and the second, 195) the fights are the spec's `[quest.rounds]`: started as the
 * player comes on its deck at that stage (the rope, Torfinn, a login there: [startFight]) and ended as they leave the
 * deck by any route, a death, an escape or a teleport ([endFight]); a logout takes the player's spawns with it. Leaving
 * loses the fight under way: back on the deck, the part starts again with fresh dragons (Wiki checkpoints).
 */
@Singleton
public class Ds2Battle
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val npcs: NpcList,
    private val fire: DragonfireAttack,
    private val ticks: QuestTicks,
    private val playerRegistry: PlayerRegistry,
    private val eventBus: EventBus,
) {
    private val ProtectedAccess.ds2: Int
        get() = player.questState(DRAGON_SLAYER_II)

    /** The spec's hooks: each crossing's op (its [[interact]] binds it from up to 3 tiles, `ap`), and the checkpoint. */
    public fun addTo(hooks: QuestSpecHooks) {
        with(hooks) {
            action("battle_cross", QuestSpecHooks.ClickedLoc) { cross(it) }
            // [quest.leave_hooks]: a logout, login or death in the battle's squares at 180-201. A login on the grand
            // ship's deck starts its fight again; a death ends it. At 200-201 Galvek's fight is lost (Ds2Finale).
            leave("battle_checkpoint") { player, moment ->
                when (moment) {
                    QuestLeaveHooks.Moment.Login -> {
                        checkpoint(player, moment, playerRegistry)
                        // Onto the deck at 185-199 while Galvek is out (a dream, a quester's): Torfinn's dock instead.
                        if (Ds2Finale.live?.battleRefused(player, moment, playerRegistry) != true) startFight(player)
                    }
                    QuestLeaveHooks.Moment.Logout -> checkpoint(player, moment, playerRegistry)
                    QuestLeaveHooks.Moment.Death -> endFight(player)
                }
                Ds2Finale.live?.leave(player, moment, playerRegistry)
            }
        }
        this.hooks = hooks
        live = this
    }

    private var hooks: QuestSpecHooks? = null

    /**
     * The grand ship's fight for [player]'s stage, if they are on its deck at one: its round starts (none twice). The
     * first wave's start is the one sender of its first dragon: at the checkpoint after Part III's four (190) it moves the
     * stage to [WAVE_ONE_FIGHTING] (191, the cache's: the deck debris shows Escape and Icthlarin's cat goes from 191), then
     * the round spawns the black dragon. Off the deck nothing is written or sent.
     */
    public fun startFight(player: Player) {
        val round = roundOf(player.questState(DRAGON_SLAYER_II)) ?: return
        if (!onGrandShip(player.coords)) return
        if (player.questState(DRAGON_SLAYER_II) == WAVE_ONE) player.setQuestState(DRAGON_SLAYER_II, WAVE_ONE_FIGHTING)
        hooks?.startRound(player, round)
        watchLeave(player)
    }

    // transient: the players whose fight [watchLeave] is watching (one job each); a logout ends a watch, a login starts
    // the fight and its watch again ([startFight]).
    private val watching = HashSet<Player>()

    /**
     * Each tick while [player]'s fight runs: off the deck by any route (a teleport, a death's respawn, an escape) it
     * ends ([endFight]: dragons gone, kills forgotten). A logout ends the watch (the spawns go with it); so does the
     * fight's end (a stage with no round).
     */
    private fun watchLeave(player: Player) {
        if (!watching.add(player)) return
        var stage = player.questState(DRAGON_SLAYER_II)
        ticks.add {
            // The stage moved on (a kill, a wave, anything that sets it): the rune dragon's bolts at them end with it.
            if (player.isSlotAssigned) {
                val now = player.questState(DRAGON_SLAYER_II)
                if (now != stage) {
                    stage = now
                    eventBus.publish(BossQuestPoolsEnd(player))
                    // Part III's four killed (their last kill sets 190 and sends nothing): the first wave starts here, on
                    // the deck only (startFight checks), so a player who left in between gets it back on the deck.
                    if (now == WAVE_ONE) {
                        startFight(player)
                        stage = player.questState(DRAGON_SLAYER_II)
                    }
                }
            }
            val fighting = player.isSlotAssigned && roundOf(player.questState(DRAGON_SLAYER_II)) != null
            if (fighting && onGrandShip(player.coords)) return@add true
            watching.remove(player)
            if (fighting) endFight(player)
            false
        }
    }

    /** Whether [player]'s fight is watched for their leaving (tests). */
    public fun watched(player: Player): Boolean = player in watching

    /** Ends the grand ship's fight for [player] (a death, an escape): its dragons go, its kills are forgotten. */
    public fun endFight(player: Player) {
        val round = roundOf(player.questState(DRAGON_SLAYER_II)) ?: return
        hooks?.endRound(player, round)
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
        // The op runs from a distance (line of sight): only from the take-off side's level, within TAKE_OFF of the obstacle.
        val start = if (forward) step.from else step.land
        if (player.coords.level != start.level || fromObstacle(player.coords, loc) > TAKE_OFF) {
            mes(CANT_REACH)
            return
        }
        if (forward) {
            val gate = GATES[step.index]
            if (gate != null && stage < gate.need) {
                mes(gate.refusal)
                return
            }
            val tookOff = player.coords
            move(step, player.coords, step.land)
            if (gate?.sets != null && ds2 == gate.need) player.setQuestState(DRAGON_SLAYER_II, gate.sets)
            breathe(step, tookOff)
            // Up the grand ship's rope (its gate sets 185, or a player at 185+ climbing it again): its fight begins.
            if (gate?.sets == Ds2Voyage.GRAND_SHIP) startFight(player)
        } else {
            move(step, player.coords, step.from)
        }
    }

    /** Tiles from [c] to the nearest tile of [loc]'s footprint (0 on it), on any level. */
    private fun fromObstacle(c: CoordGrid, loc: BoundLocInfo): Int {
        val dx = maxOf(loc.coords.x - c.x, 0, c.x - (loc.coords.x + loc.adjustedWidth - 1))
        val dz = maxOf(loc.coords.z - c.z, 0, c.z - (loc.coords.z + loc.adjustedLength - 1))
        return maxOf(dx, dz)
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

    /**
     * The ship's dragon breathes on the fire tile [step] lands on, while it lives and the player lacks its kill; once a
     * pass: a step of [FIRE_AFTER] breathes only when the player took off [tookOff] somewhere other than its fire tile
     * (they jumped past it).
     */
    private suspend fun ProtectedAccess.breathe(step: Step, tookOff: CoordGrid) {
        val jumpedPast = FIRE_AFTER[step.index]?.takeIf { tookOff != ROUTE[it].land }
        val ship = FIRE[step.index] ?: jumpedPast?.let { FIRE[it] } ?: return
        if (player.coords != step.land || ds2 >= ship.kill) return
        val dragon = dragonOf(ship) ?: return
        // From its deck above the debris: no projectile flies between levels, so the breath lands unseen.
        val lands = fire.breathe(dragon, player, unseen = if (dragon.coords.level != player.coords.level) FIRE_LANDS else null)
        // Still until the fire has landed, from however far it flew (the tick it lands on too): no hit during the next jump.
        delay(lands + 1)
    }

    private fun dragonOf(ship: Ship): Npc? =
        npcs.firstOrNull { it.type.id == ship.dragon.id && it.isSlotAssigned && it.hitpoints > 0 && it.coords.chebyshevDistance(ship.dragonAt) <= DECK_RANGE }

    /** [ship]'s dragon on its deck, alive (tests). */
    public fun dragonOn(ship: Ship): Npc? = dragonOf(ship)

    /** The battle's npcs fighting [player] (tests). */
    public fun chasing(player: Player): List<String> =
        npcs.filter { inSquares(it.coords) && (it.interaction as? InteractionPlayer)?.target === player }.map { "${it.type.internalName}@${it.coords}" }

    /** The grand ship's fight dragons alive on its deck, every player's (tests). */
    public fun grandShipDragons(): List<Npc> =
        npcs.filter { onGrandShip(it.coords) && it.isSlotAssigned && it.type.internalName in GRAND_SHIP_DRAGONS }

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

        /**
         * Authored: where Varrock's grand ship's rope, Torfinn and the checkpoint put the player from 185, the south-east
         * corner of its main deck (x 1626-1636, z 5711-5732, level 2: the dream Galvek's, GalvekArenaTest). The stern
         * south of it (z 5704-5709) has no way onto the deck, so it is nobody's destination.
         */
        public val GRAND_SHIP_DECK: CoordGrid = CoordGrid(1635, 5711, 2)

        /** Sir Tiffy's second spawn, beside [GRAND_SHIP_DECK] on the deck: his Escape from 185 (npcs.toml). */
        public val GRAND_SHIP_LEADER: CoordGrid = CoordGrid(1636, 5711, 2)

        /**
         * The battle's squares (x 1600-1727, z 5632-5759): a logout or login in them at 180-201 puts the player on its
         * checkpoint, the wreck at 180-184 and the grand ship's deck from 185 ([checkpoint]; at 200-201 Ds2Finale.leave
         * next, at 185-199 a login while Galvek is out Ds2Finale.battleRefused).
         */
        public val SQUARES_X: IntRange = 1600..1727
        public val SQUARES_Z: IntRange = 5632..5759

        public fun inSquares(c: CoordGrid): Boolean = c.x in SQUARES_X && c.z in SQUARES_Z

        /** The grand ship's deck (x 1626-1636, z 5711-5732, level 2), where its fights are. */
        public val GRAND_SHIP_X: IntRange = 1626..1636
        public val GRAND_SHIP_Z: IntRange = 5711..5732

        public fun onGrandShip(c: CoordGrid): Boolean = c.level == GRAND_SHIP_DECK.level && c.x in GRAND_SHIP_X && c.z in GRAND_SHIP_Z

        /** `[quest.rounds]` names (dragon_slayer_ii.toml). */
        public const val ROUND_FOUR: String = "grand_ship_four"
        public const val ROUND_WAVE_ONE: String = "grand_ship_wave_one"
        public const val ROUND_WAVE_TWO: String = "grand_ship_wave_two"

        /** The grand ship's fight at [stage]: Part III's four dragons at 185-189, the first wave at 190-194, the second at 195-199. */
        public fun roundOf(stage: Int): String? =
            when (stage) {
                in Ds2Voyage.GRAND_SHIP until WAVE_ONE -> ROUND_FOUR
                in WAVE_ONE until WAVE_TWO -> ROUND_WAVE_ONE
                in WAVE_TWO until ARRIVAL_SCENE -> ROUND_WAVE_TWO
                else -> null
            }

        /** The npcs of the grand ship's fights (dragon_slayer_ii.toml's [[spawns]] there). */
        public val GRAND_SHIP_DRAGONS: Set<String> =
            setOf(
                "ds2_green_dragon", "ds2_blue_dragon", "ds2_black_dragon", "ds2_steel_dragon", "ds2_brut_red_dragon",
                "ds2_mithril_dragon", "ds2_adamant_dragon", "ds2_rune_dragon",
            )

        /** The checkpoint after Part III's four (Wiki); the first wave starts from it ([startFight]). */
        public const val WAVE_ONE: Int = 190
        /** The first wave under way (Quest Helper killBlackSteelBrutalRedDragon, the cache's ds2_battle_entry_escape from 191). */
        public const val WAVE_ONE_FIGHTING: Int = 191
        public const val WAVE_TWO: Int = 195

        /**
         * [quest.leave_hooks] battle_checkpoint (180-201) at a logout or login, in the battle's squares: back on the wreck at 180-184, the kills
         * kept; on the grand ship's deck from 185 (Torfinn's checkpoint), wherever they were (the stern, an old save).
         */
        public fun checkpoint(player: Player, moment: QuestLeaveHooks.Moment, registry: PlayerRegistry) {
            if (!inSquares(player.coords)) return
            val to = if (player.questState(DRAGON_SLAYER_II) >= Ds2Voyage.GRAND_SHIP) GRAND_SHIP_DECK else Ds2VoyageHooks.WRECK
            moveOnLeave(player, to, moment, registry)
        }

        /**
         * Moves [player] to [to] at a leave hook's [moment] (a logout or a login; a death moves nobody here). At a
         * logout through [PlayerRegistry.relocate]: their npc block and zone entry go with them, so the logout's own
         * removal (PlayerRegistry.del, at the coords it then finds) leaves none behind. A login holds neither yet (its
         * first tick puts them down): only the coords.
         */
        internal fun moveOnLeave(player: Player, to: CoordGrid, moment: QuestLeaveHooks.Moment, registry: PlayerRegistry) {
            if (moment == QuestLeaveHooks.Moment.Login) player.coords = to else registry.relocate(player, to)
        }

        /** A route step on one of the map's own ship ladders (LadderFallback's: their names aren't this script's). */
        public const val MAP_LADDER: String = "the map's ship ladder"

        /** The engine's own words for a loc out of reach. */
        public const val CANT_REACH: String = "I can't reach that!"

        /** Authored (not Wiki). */
        public const val NOTHING: String = "Nothing interesting happens."

        /** The gates' refusals. Authored (not Wiki). */
        public const val NEED_RED: String = "You should slay the red dragon before moving on." // Authored (not Wiki).
        public const val NEED_IRON: String = "You should slay the iron dragon before moving on." // Authored (not Wiki).
        public const val NEED_BRUTAL: String = "You should slay the brutal green dragon before moving on." // Authored (not Wiki).

        /** The route's steps off each ship's deck, then the grand ship's rope. */
        public val GATE_STEPS: List<Int> = listOf(13, 38, 50, 71)

        /** Quest Helper: 200 is the arrival scene, past Part IV; until it Torfinn is the battle's way back. */
        public const val ARRIVAL_SCENE: Int = 200
        private const val LAST_BATTLE_STAGE = ARRIVAL_SCENE - 1
        /** The take-off area: tiles within this many of the obstacle's footprint, as far as its op reaches (the spec's `ap`). */
        public const val TAKE_OFF: Int = 3

        /** Ticks a ship's fire takes from its deck to a fire tile below (authored: a short flight). */
        public const val FIRE_LANDS: Int = 2
        private const val MOVE_TICKS = 2
        private const val CLIENT_CYCLES_PER_TICK = 30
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
                Step(MAP_LADDER, "Climb-down", c(1621, 5669, 2), c(1620, 5669, 1), c(1621, 5668, 2)),
                Step("ds2_agility_jump_2x1", "Jump", c(1619, 5672, 1), c(1619, 5674, 0), c(1620, 5669, 1)),
                Step("ds2_agility_diagonal_hop_op", "Cross", c(1619, 5675, 0), c(1619, 5681, 0), c(1619, 5674, 0)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1622, 5681, 0), c(1622, 5681, 0), c(1619, 5681, 0)),
                Step("ds2_agility_stepping_stone_ship", "Jump-to", c(1625, 5681, 0), c(1625, 5681, 0), c(1622, 5681, 0)),
                Step(MAP_LADDER, "Climb-up", c(1627, 5681, 0), c(1626, 5681, 1), c(1625, 5681, 0)),
                Step("ds2_agility_mast_1", "Climb-up", c(1633, 5681, 1), c(1640, 5681, 0), c(1626, 5681, 1)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1643, 5681, 0), c(1643, 5681, 0), c(1640, 5681, 0)),
                Step("ds2_agility_jump_1x2", "Jump", c(1644, 5681, 0), c(1647, 5681, 1), c(1643, 5681, 0)),
                Step("ds2_agility_jump_2x1", "Jump", c(1655, 5682, 1), c(1655, 5684, 0), c(1647, 5681, 1)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1655, 5687, 0), c(1655, 5687, 0), c(1655, 5684, 0)),
                Step("ds2_agility_climb_hull", "Climb-up", c(1655, 5688, 0), c(1657, 5688, 2), c(1655, 5687, 0)),
                Step(MAP_LADDER, "Climb-down", c(1659, 5688, 2), c(1660, 5688, 1), c(1657, 5688, 2)),
                Step("ds2_agility_jump_1x2", "Jump", c(1662, 5689, 1), c(1665, 5689, 0), c(1660, 5688, 1)),
                Step("ds2_agility_stepping_stone", "Jump-to", c(1668, 5689, 0), c(1668, 5689, 0), c(1665, 5689, 0)),
                Step("ds2_agility_diagonal_hop_op", "Cross", c(1668, 5690, 0), c(1668, 5696, 0), c(1668, 5689, 0)),
                Step(MAP_LADDER, "Climb-up", c(1668, 5698, 0), c(1668, 5697, 1), c(1668, 5696, 0)),
                Step("ds2_agility_jump_2x1", "Jump", c(1668, 5704, 1), c(1668, 5707, 0), c(1668, 5697, 1)),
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
                Step("ds2_agility_diagonal_hop_op", "Cross", c(1678, 5738, 0), c(1670, 5738, 0), c(1679, 5738, 0)),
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
                Step("ds2_boat_mist_agility_climb", "Climb-up", c(1637, 5706, 0), c(1635, 5711, 2), c(1638, 5706, 0)),
            ).onEachIndexed { i, step -> step.index = i }

        private val byLoc: Map<CoordGrid, Step> = ROUTE.filter { it.kind != Kind.Ladder }.associateBy { it.at }

        /**
         * Back the way it came only where the obstacle and both its ends are on one level, and its landing is close enough to
         * click it from ([TAKE_OFF] of its south-west tile, so of its footprint too).
         */
        public fun mayGoBack(step: Step): Boolean =
            step.land.level == step.at.level && step.from.level == step.at.level && step.land.chebyshevDistance(step.at) <= TAKE_OFF

        public val SHIPS: List<Ship> by lazy {
            listOf(
                Ship(Ds2BattleNpcs.red_dragon, c(1637, 5661, 2), RED_KILLED, listOf(Ds2BattleNpcs.wom to c(1638, 5669, 2), Ds2BattleNpcs.brundt to c(1640, 5669, 2)), "You have slain the red dragon."), // Authored (not Wiki).
                Ship(Ds2BattleNpcs.iron_dragon, c(1675, 5712, 2), IRON_KILLED, listOf(Ds2BattleNpcs.achietties to c(1674, 5709, 2), Ds2BattleNpcs.jardric to c(1676, 5709, 2)), "You have slain the iron dragon."), // Authored (not Wiki).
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
                71 to Gate(AT_GRAND_SHIP, Ds2Voyage.GRAND_SHIP, NEED_BRUTAL),
            )

        /** The fire tiles: a stone near each ship, on the way to it, by route step (one per ship, in order). */
        public val FIRE_STEPS: List<Int> = listOf(10, 35, 47)
        private val FIRE: Map<Int, Ship> by lazy { FIRE_STEPS.withIndex().associate { (i, step) -> step to SHIPS[i] } }

        /**
         * Step -> the fire step just before it that a player can jump past (its obstacle is within [TAKE_OFF] of the
         * landing before the fire tile): landing there breathes instead, so the fire stretch burns once a pass either way.
         */
        public val FIRE_AFTER: Map<Int, Int> = mapOf(36 to 35)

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
