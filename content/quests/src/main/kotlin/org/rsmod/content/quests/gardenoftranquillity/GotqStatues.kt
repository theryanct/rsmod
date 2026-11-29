package org.rsmod.content.quests.gardenoftranquillity

import jakarta.inject.Inject
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sign
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onOpNpc5
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.cutscene.CutsceneRunner
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcWanderRules
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.StepValidator
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.collision.CollisionStrategy

/**
 * Garden of Tranquillity's statues (Wiki "Getting the statues"): Ellamaria's trolley used on the
 * statue of a king outside Lumbridge Castle or Falador's Saradomin statue loads it onto a trolley
 * npc (`garden_trolley`, shown per player by `garden_trolley_varbit`). Push / Pull / Big-push (4
 * tiles) move it; once it is across the Lumbridge bridge or out of Falador's north gate the scene
 * changes to the palace's north backyard; Place next to the right plinth in the garden sets it
 * there. The first Saradomin pickup plays Billy and Bob's cutscene (as in OSRS today it ends before
 * the guards are attacked, Wiki bug note).
 *
 * Wiki: more than five minutes in transit and the guards recapture the statue (and keep the
 * trolley: a new one from Ellamaria). The trolley also vanishes on logout; the statue is back home
 * on the next login, so a relog never strands it.
 */
class GotqStatues
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val collision: CollisionFlagMap,
    private val cutscenes: CutsceneRunner,
) : PluginScript() {
    private val steps by lazy { StepValidator(collision) }

    override fun ScriptContext.startup() {
        // After a push the npc's mode returns to its default (wander): hold it in place instead.
        NpcWanderRules.holdInPlace(GotqNpcs.trolley.id)
        onOpLocU(GotqLocs.lumbridge_statue, GotqObjs.trolley) { loadStatue(king = true) }
        onOpLocU(GotqLocs.falador_statue, GotqObjs.trolley) { loadStatue(king = false) }
        onOpLocU(GotqLocs.queen_statue, GotqObjs.trolley) {
            converse(null) { play(GotqHooks(this@onOpLocU), GotqDialogue.cond("Lumbridge King", "If the player attempts to use the trolley on the Queen statue:")) }
        }
        onOpLocU(GotqLocs.falador_north_statue, GotqObjs.trolley) {
            converse(null) {
                play(GotqHooks(this@onOpLocU), GotqDialogue.cond(SARADOMIN, "If the player uses the trolley on the statue of Saradomin north of Falador:"))
            }
        }
        onOpNpc1(GotqNpcs.trolley) { move(it.npc, tiles = 1, pull = false) }
        onOpNpc3(GotqNpcs.trolley) { move(it.npc, tiles = 1, pull = true) }
        onOpNpc4(GotqNpcs.trolley) { move(it.npc, tiles = BIG_PUSH, pull = false) }
        onOpNpc5(GotqNpcs.trolley) { place(it.npc) }
        onPlayerLogin { resetLost(player, announce = false) }
    }

    /* Loading */

    private suspend fun ProtectedAccess.loadStatue(king: Boolean) {
        resetLost(player, announce = true)
        val varbit = if (king) GotqVarBits.statue_king else GotqVarBits.statue_saradomin
        if (player.gotqStage !in GotqStage.STARTED until GotqStage.COMPLETE || player.vars[varbit] != GotqSub.STATUE_HOME) {
            mes("Nothing interesting happens.")
            return
        }
        if (hasTrolley(player)) {
            mes("You can only move one statue at a time.") // Authored (not Wiki).
            return
        }
        if (!king && player.vars[GotqVarBits.billybob] == 0) {
            if (!guardsCutscene()) return
            player.setSub(GotqVarBits.billybob, 1)
        }
        if (!holds(GotqObjs.trolley)) return
        invDel(inv, GotqObjs.trolley)
        player.setSub(varbit, GotqSub.STATUE_ON_TROLLEY)
        player.setSub(GotqVarBits.trolley, if (king) GotqSub.TROLLEY_KING else GotqSub.TROLLEY_SARADOMIN)
        val spawn = if (king) GotqCoords.LUMBRIDGE_TROLLEY else GotqCoords.FALADOR_TROLLEY
        val npc = Npc(npcTypes[GotqNpcs.trolley], spawn)
        npcRepo.add(npc, TRANSIT_TICKS)
        // A trolley doesn't wander (default npc mode) or walk back to where it was spawned.
        npc.noneMode()
        trolleys[player] = Transit(npc, mapClock + TRANSIT_TICKS, king)
    }

    /** Billy and Bob at the north gate, then PKMaster0036 arrives (Wiki: the scene ends there). */
    private suspend fun ProtectedAccess.guardsCutscene(): Boolean {
        val nodes = GotqDialogue.cond(SARADOMIN, "If the player uses the trolley on the statue of Saradomin at the centre of Falador:")
        val first = nodes.first()
        val self = this
        converse(null) { play(GotqHooks(self), listOf(first)) }
        val scene = nodes.drop(1).takeWhile { !(it is Node.Action && it.tag.startsWith("Note: Due to a bug")) }
        val returnTo = coords
        return cutscenes.play(this, template = null, returnTo = returnTo) {
            val billy = spawn(GotqNpcs.billy, GATE_BILLY)
            val bob = spawn(GotqNpcs.bob, GATE_BOB)
            val pk = spawn(GotqNpcs.pkmaster, GATE_PK)
            billy.faceTile(GATE_PK)
            bob.faceTile(GATE_PK)
            teleport(GATE_VIEW)
            camMoveTo(GATE_VIEW, height = 600)
            camLookAt(GATE_BOB, height = 200)
            fadeIn()
            val hooks =
                GotqHooks(
                    self,
                    boxes = mapOf("Meanwhile..." to { pk.walk(GATE_PK_STOP); false }),
                )
            conversation { converse(null) { play(hooks, scene) } }
        }
    }

    /* Moving */

    private class Transit(val npc: Npc, val until: Int, val king: Boolean)

    private suspend fun ProtectedAccess.move(npc: Npc, tiles: Int, pull: Boolean) {
        val transit = trolleys[player]
        if (transit == null || transit.npc !== npc) {
            mes("That isn't your trolley.") // Authored (not Wiki).
            return
        }
        if (mapClock > transit.until) {
            recapture(transit)
            return
        }
        val dx = (npc.coords.x - coords.x).sign
        val dz = (npc.coords.z - coords.z).sign
        if (dx == 0 && dz == 0) return
        if (pull) {
            // The trolley comes one square towards you; you step back one square.
            if (!canStep(coords, -dx, -dz)) {
                mes("The statue doesn't move.")
                return
            }
            val from = coords
            telejump(coords.translate(-dx, -dz))
            npc.relocate(from)
        } else {
            var pos = npc.coords
            var moved = 0
            while (moved < tiles && canStep(pos, dx, dz)) {
                pos = pos.translate(dx, dz)
                moved++
            }
            if (moved == 0) {
                mes("The statue doesn't move.")
                return
            }
            val from = npc.coords
            npc.relocate(pos)
            if (tiles == 1) telejump(from)
        }
        arrive(transit)
    }

    /** Moves the trolley one or more squares; it is "spawned" wherever it was last pushed. */
    private fun Npc.relocate(dest: CoordGrid) {
        teleport(collision, dest)
        spawnCoords = dest
    }

    private fun canStep(from: CoordGrid, dx: Int, dz: Int): Boolean =
        steps.canTravel(from.level, from.x, from.z, dx, dz, 1, 0, CollisionStrategy.Normal)

    /** Across the Lumbridge bridge / out of Falador's north gate: on to the palace's backyard. */
    private fun ProtectedAccess.arrive(transit: Transit) {
        val at = transit.npc.coords
        val out =
            if (transit.king) {
                at.level == 0 && at.x >= LUMBRIDGE_BRIDGE_END && at.x < 3300 && at.z in 3200..3245
            } else {
                at.level == 0 && at.z >= FALADOR_GATE_END && at.z < 3420 && at.x in 2940..2990
            }
        if (!out) return
        transit.npc.telejump(collision, GotqCoords.BACKYARD_TROLLEY)
        transit.npc.spawnCoords = GotqCoords.BACKYARD_TROLLEY
        telejump(GotqCoords.BACKYARD_PLAYER)
    }

    /* Placing */

    private suspend fun ProtectedAccess.place(npc: Npc) {
        val transit = trolleys[player]
        if (transit == null || transit.npc !== npc) {
            mes("That isn't your trolley.") // Authored (not Wiki).
            return
        }
        if (mapClock > transit.until) {
            recapture(transit)
            return
        }
        val section = if (transit.king) "Lumbridge King" else SARADOMIN
        val right = if (transit.king) KING_PLINTH else SARADOMIN_PLINTH
        val wrong = if (transit.king) SARADOMIN_PLINTH else KING_PLINTH
        val text =
            when {
                right.near(npc.coords) -> "If the player attempts to place the statue on the correct plinth:"
                wrong.near(npc.coords) -> "If the player attempts to place the statue on the incorrect plinth:"
                else -> "If the player attempts to place the statue more than one square from a plinth:"
            }
        if (right.near(npc.coords)) {
            val varbit = if (transit.king) GotqVarBits.statue_king else GotqVarBits.statue_saradomin
            player.setSub(varbit, GotqSub.STATUE_PLACED)
            player.setSub(GotqVarBits.trolley, GotqSub.TROLLEY_EMPTY)
            trolleys.remove(player)
            if (npc.isSlotAssigned) npcRepo.del(npc, Int.MAX_VALUE)
            invAddOrDrop(objRepo, GotqObjs.trolley)
        }
        converse(null) { play(GotqHooks(this@place), GotqDialogue.cond(section, text)) }
    }

    /** A plinth's footprint (x..x+width-1, z); "next to" = within one square of it. */
    private class Plinth(val x: Int, val z: Int, val width: Int) {
        fun near(c: CoordGrid): Boolean {
            val dx = max(0, max(x - c.x, c.x - (x + width - 1)))
            val dz = abs(c.z - z)
            return c.level == 0 && dx <= 1 && dz <= 1
        }
    }

    /* Recapture */

    private suspend fun ProtectedAccess.recapture(transit: Transit) {
        trolleys.remove(player)
        if (transit.npc.isSlotAssigned) npcRepo.del(transit.npc, Int.MAX_VALUE)
        sendHome(player, transit.king)
        if (transit.king) {
            mes("The statue of the king has been returned to Lumbridge.") // Authored (not Wiki).
        } else {
            converse(null) { play(GotqHooks(this@recapture), GotqDialogue.cond(SARADOMIN, "If the player takes longer than two minutes to push the trolley:")) }
        }
    }

    internal companion object {
        private const val SARADOMIN = "Statue of Saradomin (Falador)"
        private const val BIG_PUSH = 4
        /** Wiki: five minutes to get the statue to the garden. */
        private const val TRANSIT_TICKS = 500
        /** East end of the Lumbridge bridge (lum_bridge locs x 3240-3250). */
        private const val LUMBRIDGE_BRIDGE_END = 3251
        /** Just outside Falador's north gate (gate posts z 3392-3394). */
        private const val FALADOR_GATE_END = 3395

        private val KING_PLINTH = Plinth(GotqCoords.KING_PLINTH.x, GotqCoords.KING_PLINTH.z, 1)
        private val SARADOMIN_PLINTH = Plinth(GotqCoords.SARADOMIN_PLINTH.x, GotqCoords.SARADOMIN_PLINTH.z, 2)

        /** Authored cutscene marks at Falador's north gate (posts at x 2963 / 2968, z 3392-3394). */
        private val GATE_BILLY = CoordGrid(2964, 3391, 0)
        private val GATE_BOB = CoordGrid(2967, 3391, 0)
        private val GATE_PK = CoordGrid(2965, 3400, 0)
        private val GATE_PK_STOP = CoordGrid(2965, 3395, 0)
        private val GATE_VIEW = CoordGrid(2965, 3386, 0)

        /** Each player's trolley in transit (session only: the npc doesn't outlive a logout). */
        private val trolleys = WeakHashMap<Player, Transit>()

        fun hasTrolley(player: Player): Boolean = trolleys[player]?.npc?.isSlotAssigned == true

        fun bothPlaced(player: Player): Boolean =
            player.vars[GotqVarBits.statue_king] == GotqSub.STATUE_PLACED &&
                player.vars[GotqVarBits.statue_saradomin] == GotqSub.STATUE_PLACED

        fun sendHome(player: Player, king: Boolean) {
            player.setSub(if (king) GotqVarBits.statue_king else GotqVarBits.statue_saradomin, GotqSub.STATUE_HOME)
            player.setSub(GotqVarBits.trolley, GotqSub.TROLLEY_EMPTY)
        }

        /** A statue "on the trolley" with no trolley out (despawned, logged out): back home. */
        fun resetLost(player: Player, announce: Boolean) {
            if (hasTrolley(player)) return
            for (king in listOf(true, false)) {
                val varbit = if (king) GotqVarBits.statue_king else GotqVarBits.statue_saradomin
                if (player.vars[varbit] != GotqSub.STATUE_ON_TROLLEY) continue
                sendHome(player, king)
                val what = if (king) "statue of the king" else "statue of Saradomin"
                // Authored (not Wiki).
                if (announce) player.mes("The $what is back where you found it.")
            }
        }
    }
}
