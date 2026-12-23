package org.rsmod.content.bosses.demonicgorilla

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.script.onGameStartup
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Monkey Madness II stand-in for the way to the Crash Site Cavern (rsmod-backlog#1475: the MM2 gate; MM2 isn't
 * built). Wiki "Demonic gorilla/Strategies": "The entrance to the Crash Site Cavern may be found north-west of the Grand Tree
 * through the opening in the fence." The cache's fence (mm2_stronghold_fence_multi, on varbit 5027) shows its
 * Pass-through form (mm2_stronghold_fence_broken, "Opening") only from 145, as MM2 goes on, so that form is placed
 * on both of the fence's tiles, the Stronghold's and the crash site's: the same calls as a boss spec's `[arena]
 * stand_ins` (BossArena.placeStandIn), at startup and checked again on each login. The gorilla has no arena; this moves
 * into his spec's stand_ins once the spec format carries them for a boss without one (rsmod-backlog#1475). The trips are
 * loc_transports_hand.tsv rows (the fence both ways, the cavern entrance, the rope out).
 */
public class CrashSiteFenceScript @Inject constructor(private val locRepo: LocRepository, private val locTypes: LocTypeList) :
    PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        val byName = locTypes.values.associateBy { it.internalName }
        val from = byName[FENCE] ?: error("no loc '$FENCE'")
        val into = byName[OPENING] ?: error("no loc '$OPENING'")
        onGameStartup { for (at in TILES) place(at, from, into) }
        onPlayerLogin { for (at in TILES) place(at, from, into) }
    }

    private fun place(at: CoordGrid, from: UnpackedLocType, into: UnpackedLocType) {
        if (locRepo.findExact(at, into) != null) return
        val placed = locRepo.findExact(at, from)
        if (placed == null) {
            logger.warn { "crash site fence stand-in: no ${from.internalName} at $at" }
            return
        }
        locRepo.change(placed, into, Int.MAX_VALUE)
    }

    public companion object {
        public const val FENCE: String = "mm2_stronghold_fence_multi"
        public const val OPENING: String = "mm2_stronghold_fence_broken"

        /** Cache map: the fence's two placements (wall, south side), the Stronghold's and the crash site's. */
        public val TILES: List<CoordGrid> = listOf(CoordGrid(2435, 3520, 0), CoordGrid(1987, 5568, 0))
    }
}
