package org.rsmod.content.skills.fishing.scripts

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.fishingLvl
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.skills.fishing.configs.fishing_seqs
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Pet fish (OSRS Wiki "Pet fish", "Fishbowl", "Aquarium"): seaweed on a fishbowl of water makes the
 * seaweed bowl (1 tick); "Fish-in" an aquarium in Harry's Fishing Shop with a tiny net and that
 * bowl (Fishing 10, 1 xp) puts a fish in the bowl. The catch is the Wiki's cascade: spinefish
 * 51/256 from Fishing 70, else greenfish 25-112/256 (128 from 70), else bluefish. Harry sells the
 * net (GenericShopsScript). Kandarin Easy: "Get a pet fish from Harry in Catherby."
 */
class PetFish @Inject constructor(private val xpMods: XpModifiers, private val diaries: AchievementDiaries) :
    PluginScript() {
    override fun ScriptContext.startup() {
        onOpHeldU(PetFishObjs.seaweed, PetFishObjs.fishbowl_water) { addSeaweed() }
        onOpLoc1(PetFishLocs.aquarium) { fishIn() }
    }

    private fun ProtectedAccess.addSeaweed() {
        invDel(inv, PetFishObjs.seaweed, 1)
        invReplace(inv, PetFishObjs.fishbowl_water, 1, PetFishObjs.fishbowl_water_weed)
        mes("You put the seaweed into the fishbowl.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.fishIn() {
        if (player.fishingLvl < LEVEL) {
            mes("You need a Fishing level of $LEVEL to fish here.") // Authored (not Wiki).
            return
        }
        if (invTotal(inv, PetFishObjs.tiny_net) == 0) {
            mes("You need a tiny net to catch these fish.") // Authored (not Wiki).
            return
        }
        if (invTotal(inv, PetFishObjs.fishbowl_water_weed) == 0) {
            mes("You need a fishbowl with water and seaweed to keep a fish in.") // Authored (not Wiki).
            return
        }
        anim(fishing_seqs.human_smallnet)
        delay(CATCH_TICKS)
        val lvl = player.fishingLvl
        val fish =
            when {
                lvl >= SPINE_LEVEL && random.of(0, 255) < SPINE_CHANCE -> PetFishObjs.spinefish
                greenfish(lvl) -> PetFishObjs.greenfish
                else -> PetFishObjs.bluefish
            }
        invReplace(inv, PetFishObjs.fishbowl_water_weed, 1, fish)
        statAdvance(stats.fishing, XP * xpMods.get(player, stats.fishing))
        mes("You catch a tiny fish and put it in your fishbowl.") // Authored (not Wiki).
        diaries.complete(player, DiaryTask.KandarinPetFish)
    }

    private fun ProtectedAccess.greenfish(lvl: Int): Boolean =
        if (lvl >= SPINE_LEVEL) random.of(0, 255) < GREEN_FROM_70 else statRandom(stats.fishing, GREEN_LOW, GREEN_HIGH, 0)

    private companion object {
        const val LEVEL = 10
        const val XP = 1.0
        const val CATCH_TICKS = 3
        const val SPINE_LEVEL = 70
        const val SPINE_CHANCE = 51
        const val GREEN_LOW = 25
        const val GREEN_HIGH = 112
        const val GREEN_FROM_70 = 128
    }
}

internal object PetFishObjs : ObjReferences() {
    val seaweed = find("seaweed")
    val fishbowl_water = find("fishbowl_water")
    val fishbowl_water_weed = find("fishbowl_water_weed")
    val tiny_net = find("tiny_net")
    val bluefish = find("fishbowl_bluefish")
    val greenfish = find("fishbowl_greenfish")
    val spinefish = find("fishbowl_spinefish")
}

internal object PetFishLocs : LocReferences() {
    val aquarium = find("aquarium")
}
