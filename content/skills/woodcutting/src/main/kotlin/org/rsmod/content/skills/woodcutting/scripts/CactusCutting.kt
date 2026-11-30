package org.rsmod.content.skills.woodcutting.scripts

import jakarta.inject.Inject
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Kharidian cactus "Cut" (2670 and 44029; OSRS Wiki "Kharidian cactus"): with a knife or a wielded
 * slash weapon, a direct roll on the visible Woodcutting level (chart 30/252, ~12% at 1 to ~99% at
 * 99). Success tops up one waterskin by a dose (10 Woodcutting xp) and leaves the cactus dry for a
 * minute; failure gives 0.4 xp. Messages are the Wiki's, except the no-blade one (Authored).
 */
class CactusCutting
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val locRepo: LocRepository,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        if (!isLocOpBound(CactusLocs.full, 1))
            onOpLoc1(CactusLocs.full) { cut(it.loc, CactusLocs.empty) }
        if (!isLocOpBound(CactusLocs.full_alt, 1)) {
            onOpLoc1(CactusLocs.full_alt) { cut(it.loc, CactusLocs.empty_alt) }
        }
    }

    private suspend fun ProtectedAccess.cut(cactus: BoundLocInfo, dry: LocType) {
        if (!hasBlade()) {
            // Authored (not Wiki).
            mes("You need a knife or a slashing weapon to cut the cactus.")
            return
        }
        anim(CactusSeqs.cut)
        delay(CUT_TICKS)
        // Direct roll on the visible level: no invisible boosts (Mod Ash).
        if (!statRandom(stats.woodcutting, LOW, HIGH, invisibleBoost = 0)) {
            mes("You fail to cut the cactus correctly and it gives no water this time.")
            statAdvance(stats.woodcutting, FAIL_XP * xpMods.get(player, stats.woodcutting))
            return
        }
        val skin = CactusObjs.skins.dropLast(1).firstOrNull { it in inv }
        if (skin == null) {
            mes("You have no empty waterskins to put the water in.")
            return
        }
        val next = CactusObjs.skins[CactusObjs.skins.indexOf(skin) + 1]
        invReplace(inv, skin, 1, next)
        statAdvance(stats.woodcutting, XP * xpMods.get(player, stats.woodcutting))
        if (!player.isFeatureOn(Feature.ResourcesNeverDeplete)) {
            locRepo.change(cactus, dry, REGROW_TICKS)
        }
        mes("You top up your skin with water from the cactus.")
        // Desert Easy: "Cut a desert cactus open to fill a waterskin."
        diaries.complete(player, DiaryTask.DesertCactus)
    }

    /** A knife (carried, worn or belted) or a wielded weapon with a slash attack bonus. */
    private fun ProtectedAccess.hasBlade(): Boolean {
        if (player.hasTool(objs.knife)) return true
        val weapon = player.worn[Wearpos.RightHand.slot] ?: return false
        return objTypes[weapon].param(params.attack_slash) > 0
    }

    private companion object {
        const val LOW = 30
        const val HIGH = 252
        const val XP = 10.0
        const val FAIL_XP = 0.4
        const val CUT_TICKS = 3
        /** "A dry cactus will become healthy again after 1 minute." */
        const val REGROW_TICKS = 100
    }
}

internal object CactusLocs : LocReferences() {
    val full = find("desert_cactus_full")
    val empty = find("desert_cactus_empty")
    val full_alt = find("desert_cactus_full_alt")
    val empty_alt = find("desert_cactus_empty_alt")
}

internal object CactusObjs : ObjReferences() {
    /** Waterskin(0) .. Waterskin(4), emptiest first. */
    val skins =
        listOf(
            find("water_skin0"),
            find("water_skin1"),
            find("water_skin2"),
            find("water_skin3"),
            find("water_skin4"),
        )
}

internal object CactusSeqs : SeqReferences() {
    val cut = find("human_knife_chop")
}
