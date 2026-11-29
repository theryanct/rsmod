package org.rsmod.content.quests.taleoftherighteous

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.taleoftherighteous.TaleOfTheRighteous.Companion.ALTAR
import org.rsmod.content.quests.taleoftherighteous.TaleOfTheRighteous.Companion.DUFFY
import org.rsmod.content.quests.taleoftherighteous.TaleOfTheRighteous.Companion.KILLED
import org.rsmod.content.quests.taleoftherighteous.TaleOfTheRighteous.Companion.ROPE
import org.rsmod.content.quests.taleoftherighteous.TaleOfTheRighteous.Companion.START_MINING
import org.rsmod.content.quests.taleoftherighteous.TaleOfTheRighteous.Companion.START_STRENGTH
import org.rsmod.content.skills.mining.scripts.Mining
import org.rsmod.content.skills.mining.scripts.Mining.Companion.pickaxeAnim
import org.rsmod.game.entity.Npc
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Tale of the Righteous: Mount Quidamortem's crevice and the Quidamortem Cave.
 * - A rope used on the crevice (after Duffy, state 8) ties it (9; the cache multiloc then shows
 *   the roped crevice); its prompt or the roped crevice's Enter takes you down. The rope in the
 *   cave climbs back out.
 * - The two boulders (OSRS Wiki pins, not in the map: the cave is an instance in OSRS): the first
 *   is mined (Mining 10 and a pickaxe, Mining's [Mining.findPickaxe] and its pickaxe animation),
 *   the second pushed (Strength 16). Each lets you through to its other side; once past them
 *   (state 10+) they are no work.
 * - The magic gate: before the kill, passing it calls up the Corrupt Lizardman, who attacks;
 *   killing it is state 10 (it drops 3 Xerician fabric). Then the gate lets you through to the
 *   Unstable Altar (its voice: state 11).
 *
 * Authored (not Wiki): the boulder messages and the cave arrival spots. Simplified: the boulders
 * don't animate away; dying in the cave doesn't move your grave outside.
 */
class TotrCave
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val locTypes: LocTypeList,
    private val locRepo: LocRepository,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val aiInteractions: AiPlayerInteractions,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(TaleOfTheRighteous::class.java, "tale_of_the_righteous") }

    /** The Corrupt Lizardman each player called up, so the gate can't spawn a crowd. */
    private val lizards = HashMap<Int, Npc>()

    override fun ScriptContext.startup() {
        onLocOpLabel(locTypes, TotrLocs.crevice_norope, "Inspect") { inspectCrevice() }
        onOpLocU(TotrLocs.crevice_norope, TotrObjs.rope) { tieRope() }
        onLocOpLabel(locTypes, TotrLocs.crevice_rope, "Enter") { enterCrevice() }
        onLocOpLabel(locTypes, TotrLocs.exit_rope, "Climb") { telejumpNear(CREVICE_OUTSIDE, radius = 1) }
        onLocOpLabel(locTypes, TotrLocs.blockage, "Mine") { mineBlockage() }
        onLocOpLabel(locTypes, TotrLocs.boulder, "Push") { pushBoulder() }
        onLocOpLabel(locTypes, TotrLocs.magic_gate, "Pass") { passGate() }
        onLocOpLabel(locTypes, TotrLocs.altar, "Inspect") { inspectAltar() }
        onEvent<NpcKilledEvent> { lizardKilled(this) }
        onPlayerLogin { placeCaveLocs() }
    }

    private val ProtectedAccess.state: Int
        get() = player.totrState

    private suspend fun ProtectedAccess.run(title: String, hooks: QuestDialogueHooks = SimpleQuestHooks()) {
        val nodes = dialogue.section(title)
        startDialogue { QuestDialogueRunner(hooks, TOTR_SPEAKERS).run(this, nodes) }
    }

    /* The crevice */

    private suspend fun ProtectedAccess.inspectCrevice() {
        if (state < DUFFY) {
            mes("A crevice.") // wiki: Crevice (Quidamortem Cave) (examine)
            return
        }
        run("Investigating the crevice")
    }

    private suspend fun ProtectedAccess.tieRope() {
        if (state != DUFFY) {
            mes("Nothing interesting happens.") // Authored (not Wiki).
            return
        }
        // The rope and the state go together, before the boxes (a close keeps both).
        invDel(inv, TotrObjs.rope, 1)
        player.totrState = ROPE
        enterPrompt(tied = true)
    }

    private suspend fun ProtectedAccess.enterCrevice() {
        if (state < ROPE) return
        enterPrompt(tied = false)
    }

    private suspend fun ProtectedAccess.enterPrompt(tied: Boolean) {
        var enter = false
        val hooks =
            SimpleQuestHooks(
                options = mapOf("Yes." to { enter = true }),
                // Entering by the roped crevice: no rope to tie this time.
                boxes = mapOf("You attach a rope to the crevice." to { !tied }),
            )
        commitOnClose({ if (enter) enterCave() }) { run("Using a rope on the crevice", hooks) }
    }

    private fun ProtectedAccess.enterCave() {
        placeCaveLocs()
        telejumpNear(CAVE_ARRIVAL, radius = 1)
    }

    /** The boulders aren't in the map (the cave is an instance in OSRS). */
    private fun placeCaveLocs() {
        place(BLOCKAGE, TotrLocs.blockage)
        place(BOULDER, TotrLocs.boulder)
    }

    private fun place(at: CoordGrid, type: LocType) {
        if (locRepo.findExact(at, type) != null) return
        locRepo.add(at, type, Int.MAX_VALUE, LocAngle.West, LocShape.CentrepieceStraight)
    }

    /* The boulders */

    private suspend fun ProtectedAccess.mineBlockage() {
        if (state < KILLED) {
            val pickaxe = Mining.findPickaxe(player, objTypes)
            if (pickaxe == null) {
                mes("You need a pickaxe to mine this rock.") // Authored (not Wiki).
                return
            }
            if (statBase(stats.mining) < START_MINING) {
                mes("You need a Mining level of $START_MINING to mine this rock.") // Authored (not Wiki).
                return
            }
            anim(objTypes[pickaxe].pickaxeAnim)
            delay(MINE_TICKS)
            resetAnim()
            mes("You break the boulder apart.") // Authored (not Wiki).
        }
        // West of it <-> east of it, along the tunnel.
        val z = player.coords.z.coerceIn(BLOCKAGE.z, BLOCKAGE.z + BLOCKAGE_SIZE - 1)
        val west = player.coords.x < BLOCKAGE.x
        val x = if (west) BLOCKAGE.x + BLOCKAGE_SIZE else BLOCKAGE.x - 1
        telejump(CoordGrid(x, z, 0))
    }

    private suspend fun ProtectedAccess.pushBoulder() {
        if (state < KILLED) {
            if (statBase(stats.strength) < START_STRENGTH) {
                mes("You need a Strength level of $START_STRENGTH to push this boulder.") // Authored (not Wiki).
                return
            }
            anim(TotrSeqs.push)
            delay(PUSH_TICKS)
            resetAnim()
            mes("You push the boulder out of the way.") // Authored (not Wiki).
        }
        // North of it <-> south of it, along the passage.
        val x = player.coords.x.coerceIn(BOULDER.x, BOULDER.x + BOULDER_SIZE - 1)
        val north = player.coords.z >= BOULDER.z + BOULDER_SIZE
        val z = if (north) BOULDER.z - 1 else BOULDER.z + BOULDER_SIZE
        telejump(CoordGrid(x, z, 0))
    }

    /* The magic gate and the Corrupt Lizardman */

    private fun ProtectedAccess.passGate() {
        if (state < KILLED) {
            callLizard()
            return
        }
        val x = player.coords.x.coerceIn(GATE.x, GATE.x + 1)
        val north = player.coords.z >= GATE.z + 2
        telejump(CoordGrid(x, if (north) GATE.z - 1 else GATE.z + 2, 0))
    }

    private fun ProtectedAccess.callLizard() {
        if (state < ROPE) return
        val current = lizards[player.uid.packed]
        if (current != null && current.isSlotAssigned) {
            current.opPlayer2(player, aiInteractions)
            return
        }
        val lizard = Npc(npcTypes[TotrNpcs.lizardman], LIZARD_SPAWN)
        npcRepo.add(lizard, LIZARD_TICKS)
        lizards[player.uid.packed] = lizard
        lizard.opPlayer2(player, aiInteractions)
    }

    private fun lizardKilled(event: NpcKilledEvent) {
        if (event.npc.type.id != TotrNpcs.lizardman.id) return
        val player = event.hero
        if (player.totrState !in ROPE until KILLED) return
        player.totrState = KILLED
        lizards.remove(player.uid.packed)?.let { if (it !== event.npc && it.isSlotAssigned) npcRepo.del(it, Int.MAX_VALUE) }
        // OSRS Wiki rewards: 3 Xerician fabric, dropped by the Corrupt Lizardman.
        objRepo.add(TotrObjs.xerician_fabric, event.npc.coords, FABRIC_TICKS, receiver = player, count = FABRIC_COUNT)
    }

    private suspend fun ProtectedAccess.inspectAltar() {
        if (state < KILLED) {
            mes("It looks dangerous.") // wiki: Unstable Altar (examine)
            return
        }
        // The state is committed before the voice's pages (a close keeps it).
        if (state == KILLED) player.totrState = ALTAR
        run("Inspecting the Unstable Altar")
    }

    private companion object {
        /** Beside the crevice on the mountain's western face, and by the rope in the cave. */
        val CREVICE_OUTSIDE = CoordGrid(1216, 3558, 0)
        val CAVE_ARRIVAL = CoordGrid(1170, 9973, 0)
        /** OSRS Wiki pins (south-west tiles): the 4x4 mined boulder and the 3x3 pushed one. */
        val BLOCKAGE = CoordGrid(1180, 9972, 0)
        const val BLOCKAGE_SIZE = 4
        val BOULDER = CoordGrid(1200, 9958, 0)
        const val BOULDER_SIZE = 3
        /** The 2x2 magic gate (map loc) and where the lizardman steps out, north of it. */
        val GATE = CoordGrid(1171, 9946, 0)
        val LIZARD_SPAWN = CoordGrid(1172, 9950, 0)
        const val MINE_TICKS = 4
        const val PUSH_TICKS = 2
        const val LIZARD_TICKS = 1000
        const val FABRIC_TICKS = 200
        const val FABRIC_COUNT = 3
    }
}
