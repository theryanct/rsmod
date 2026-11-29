package org.rsmod.content.quests.ascentofarceuus

import jakarta.inject.Inject
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Ascent of Arceuus' tracking (OSRS Wiki walkthrough + Trapped Soul): the Ancient Grave south-
 * east of Mount Karuulm (Inspect from arcquest 8) reveals the first stretch of tracks; each stretch
 * ends by a bush, plant or tree stump whose Inspect reveals the next (`arcquest_hunting_trail_1..6`,
 * the cache's trail decor multilocs). The other plants and bushes along the way are decoys. The
 * last plant, east of the Farming Guild, only gives up the Trapped Soul once all six stretches have
 * been followed (Wiki change, 2 May 2019). The soul jumps out and attacks; it fades if the fight
 * drags on, and inspecting the plant again brings it back.
 *
 * There is no tracking mechanic in content/skills/hunter to reuse, so the trail is the quest's own.
 * Which loc ends each stretch is read off the cache map: the trail decor of stretch n+1 starts at
 * it. The messages are ours (the Wiki records none). // authored (tracking messages)
 */
class ArcTracking
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val npcRepo: NpcRepository,
    private val aiInteractions: AiPlayerInteractions,
) : PluginScript() {
    /** Each player's Trapped Soul (temp spawn). */
    private val souls = HashMap<Int, Npc>()

    override fun ScriptContext.startup() {
        onLocOpLabel(locTypes, AoaLocs.grave, "Inspect") { inspectGrave() }
        for (loc in listOf(AoaLocs.stump, AoaLocs.bush, AoaLocs.plant, AoaLocs.plant2)) {
            onLocOpLabel(locTypes, loc, "Inspect") { inspectHideout(it, loc) }
        }
        onLocOpLabel(locTypes, AoaLocs.trail_end, "Inspect") { inspectEnd() }
        onEvent<NpcKilledEvent> { soulKilled(this) }
        onPlayerLogout { despawnSoul(player) }
    }

    private val ProtectedAccess.state: Int
        get() = player.aoaState

    private fun ProtectedAccess.found(trail: VarBitType): Boolean = player.vars[trail] != 0

    private fun ProtectedAccess.reveal(trail: VarBitType) {
        VarPlayerIntMapSetter.set(player, trail, 1)
    }

    private suspend fun ProtectedAccess.inspectGrave() {
        arriveDelay()
        when (state) {
            AscentOfArceuus.SOUL_TASK -> {
                reveal(AoaVarBits.trail1)
                player.setAoaState(AscentOfArceuus.TRACKING)
                mes("You inspect the grave and find some tracks leading away from it.") // authored
            }
            else -> mes("The tracks lead away from the grave.") // authored
        }
    }

    private suspend fun ProtectedAccess.inspectHideout(loc: BoundLocInfo, type: LocType) {
        arriveDelay()
        val name = locTypes[type].name.lowercase()
        if (state != AscentOfArceuus.TRACKING) {
            mes("You inspect the $name but find nothing of interest.") // authored
            return
        }
        val stretch = HIDEOUTS.indexOf(loc.coords)
        // Stretch k's end (k = 1..5) reveals stretch k + 1 once stretch k has been followed.
        val ends = stretch >= 0 && found(AoaVarBits.trails[stretch])
        if (!ends) {
            mes("You inspect the $name but find nothing of interest.") // authored
            return
        }
        val next = AoaVarBits.trails[stretch + 1]
        if (found(next)) {
            mes("You've already found the tracks leading on from here.") // authored
            return
        }
        reveal(next)
        mes("You inspect the $name and find some more tracks.") // authored
    }

    private suspend fun ProtectedAccess.inspectEnd() {
        arriveDelay()
        when (state) {
            AscentOfArceuus.TRACKING -> {
                if (!AoaVarBits.trails.all { found(it) }) {
                    mes("You inspect the plant but find nothing of interest.") // authored
                    return
                }
                player.setAoaState(AscentOfArceuus.SOUL_FOUND)
                spawnSoul(player)
            }
            AscentOfArceuus.SOUL_FOUND ->
                if (souls[player.uid.packed]?.isSlotAssigned != true) {
                    spawnSoul(player)
                } else {
                    mes("You inspect the plant but find nothing of interest.") // authored
                }
            else -> mes("You inspect the plant but find nothing of interest.") // authored
        }
    }

    private fun spawnSoul(player: Player) {
        despawnSoul(player)
        val npc = Npc(npcTypes[AoaNpcs.trapped_soul], SOUL_TILE)
        npcRepo.add(npc, SOUL_TICKS)
        souls[player.uid.packed] = npc
        // wiki: Trapped Soul (chat message when found)
        player.mes("A trapped soul that was lurking in the plants jumps out and attacks you!")
        npc.opPlayer2(player, aiInteractions)
    }

    private fun despawnSoul(player: Player) {
        val npc = souls.remove(player.uid.packed) ?: return
        if (npc.isSlotAssigned) npcRepo.del(npc, Int.MAX_VALUE)
    }

    private fun soulKilled(event: NpcKilledEvent) {
        if (event.npc.type.id != AoaNpcs.trapped_soul.id) return
        val player = event.hero
        if (player.aoaState != AscentOfArceuus.SOUL_FOUND) return
        despawnSoul(player)
        player.setAoaState(AscentOfArceuus.SOUL_FREED)
    }

    companion object {
        /**
         * The loc ending stretch 1..5 (index 0..4), whose Inspect reveals the next stretch: a
         * bush, a bush, a plant, the tree stump, a bush (cache map; stretch n+1 starts beside it).
         */
        val HIDEOUTS: List<CoordGrid> =
            listOf(
                CoordGrid(1335, 3743, 0),
                CoordGrid(1320, 3748, 0),
                CoordGrid(1305, 3750, 0),
                CoordGrid(1287, 3750, 0),
                CoordGrid(1288, 3740, 0),
            )

        /** The last plant (`arcquest_hunting_end`, east of the Farming Guild). */
        val TRAIL_END: CoordGrid = CoordGrid(1281, 3725, 0)

        /** Beside the last plant, where the soul jumps out. */
        val SOUL_TILE: CoordGrid = CoordGrid(1282, 3727, 0)

        /** The soul gives up and fades after this long (ticks; Wiki: "if you take too long"). */
        private const val SOUL_TICKS = 300
    }
}
