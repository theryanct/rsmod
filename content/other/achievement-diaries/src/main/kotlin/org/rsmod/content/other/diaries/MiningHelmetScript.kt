package org.rsmod.content.other.diaries

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.firemakingLvl
import org.rsmod.api.script.onOpHeldLabel
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The mining helmet (OSRS Wiki "Mining helmet"): a tinderbox (or its "Light" op) lights it with 65
 * Firemaking (boostable); a lit helmet never goes out, "Extinguish" puts it out. Lighting it in the
 * Lumbridge Castle cellar is Lumbridge & Draynor Hard.
 */
class MiningHelmetScript
@Inject
constructor(private val objTypes: ObjTypeList, private val diaries: AchievementDiaries) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        onOpHeldU(HelmetObjs.tinderbox, HelmetObjs.unlit) { light() }
        if (!onOpHeldLabel(objTypes, HelmetObjs.unlit, "Light") { light() }) {
            logger.warn { "Mining helmet: no free \"Light\" op." }
        }
        if (!onOpHeldLabel(objTypes, HelmetObjs.lit, "Extinguish") { extinguish() }) {
            logger.warn { "Mining helmet: no free \"Extinguish\" op." }
        }
    }

    private fun ProtectedAccess.light() {
        if (invTotal(inv, HelmetObjs.unlit) == 0) return
        if (invTotal(inv, HelmetObjs.tinderbox) == 0) {
            mes("You need a tinderbox to light the helmet.") // Authored (not Wiki).
            return
        }
        if (player.firemakingLvl < FIREMAKING_LEVEL) {
            mes("You need a Firemaking level of $FIREMAKING_LEVEL to light the helmet.") // Authored (not Wiki).
            return
        }
        invReplace(inv, HelmetObjs.unlit, 1, HelmetObjs.lit)
        mes("You light the helmet.") // Authored (not Wiki).
        // Lumbridge & Draynor Hard: "Light your mining helmet in the Lumbridge castle basement."
        // (Quest Helper LumbridgeHard basement zone 3206-3221 x 9613-9626).
        val c = player.coords
        if (c.level == 0 && c.x in CELLAR_X && c.z in CELLAR_Z) {
            diaries.complete(player, DiaryTask.LumbMiningHelmet)
        }
    }

    private fun ProtectedAccess.extinguish() {
        if (invTotal(inv, HelmetObjs.lit) == 0) return
        invReplace(inv, HelmetObjs.lit, 1, HelmetObjs.unlit)
        mes("You extinguish the helmet.") // Authored (not Wiki).
    }

    private companion object {
        const val FIREMAKING_LEVEL = 65
        val CELLAR_X = 3206..3221
        val CELLAR_Z = 9613..9626
    }
}

internal object HelmetObjs : ObjReferences() {
    val tinderbox = find("tinderbox")
    val unlit = find("cave_goblin_mining_helmet_unlit")
    val lit = find("cave_goblin_mining_helmet_lit")
}
