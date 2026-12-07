package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questPoints
import org.rsmod.content.quests.framework.stepThroughWall
import org.rsmod.game.entity.Npc
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Varrock Medium content that had no home elsewhere.
 * - The Champions' Guild door (Wiki "Champions' Guild": 32 quest points to enter; the door is a
 *   wall loc on the south edge of 3191,3363). Varrock Medium: "Enter the Champions' Guild."
 * - The Apothecary's Potions op (Wiki "Apothecary's Potions": strength potion(4) for a limpwurt
 *   root, red spiders' eggs and 5 coins; energy potion(4) for 2 limpwurt roots and chocolate dust;
 *   antipoison(4) for a limpwurt root, cadava berries and 5 coins). Simplified: a dialogue menu
 *   stands in for the shop interface. Varrock Medium: "Have the Apothecary in Varrock make you a
 *   strength potion."
 * - The Stronghold of Security treasures (Wiki "Gift of Peace", "Grain of Plenty", "Box of Health",
 *   "Cradle of Life"): once each, 2,000 / 3,000 / 5,000 coins and the Flap / Slap Head / Idea
 *   emote; the Cradle gives the Stamp emote and a choice of fancy or fighting boots, and can be
 *   searched again for more boots. Not built: the stat restores, the 2FA requirement, the fancier
 *   boots. Messages are Authored.
 */
class VarrockMediumScript
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val npcTypes: NpcTypeList,
    private val objRepo: ObjRepository,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onLocOpLabel(locTypes, VarrockMediumLocs.champions_door, "Open") { championsDoor(it) }
        onNpcOpLabel(npcTypes, VarrockMediumNpcs.apothecary, "Potions") { apothecaryPotions(it) }
        onLocOpLabel(locTypes, VarrockMediumLocs.gift_of_peace, "Open") {
            sosTreasure("Gift of Peace", 2000, varbits.sos_emote_flap, "Flap")
        }
        onLocOpLabel(locTypes, VarrockMediumLocs.grain_of_plenty, "Search") {
            sosTreasure("Grain of Plenty", 3000, varbits.sos_emote_doh, "Slap Head")
        }
        onLocOpLabel(locTypes, VarrockMediumLocs.box_of_health, "Open") {
            sosTreasure("Box of Health", 5000, varbits.sos_emote_idea, "Idea")
        }
        onLocOpLabel(locTypes, VarrockMediumLocs.cradle_of_life, "Search") { cradleOfLife() }
    }

    private suspend fun ProtectedAccess.sosTreasure(name: String, coins: Int, emote: VarBitType, emoteName: String) {
        if (vars[emote] != 0) {
            mes("The $name is empty.") // Authored (not Wiki).
            return
        }
        VarPlayerIntMapSetter.set(player, emote, 1)
        invAddOrDrop(objRepo, VarrockMediumObjs.coins, coins)
        mes("You open the $name and find $coins coins. You have unlocked the $emoteName emote!") // Authored.
    }

    private suspend fun ProtectedAccess.cradleOfLife() {
        val first = vars[varbits.sos_emote_stamp] == 0
        var boots: ObjType? = null
        startDialogue {
            boots =
                choice2(
                    "Fancy boots", VarrockMediumObjs.fancy_boots,
                    "Fighting boots", VarrockMediumObjs.fighting_boots,
                    title = "Which boots would you like?", // Authored (not Wiki).
                )
        }
        val chosen = boots ?: return
        invAddOrDrop(objRepo, chosen)
        if (first) {
            VarPlayerIntMapSetter.set(player, varbits.sos_emote_stamp, 1)
            mes("You find a pair of boots in the Cradle of Life. You have unlocked the Stamp emote!") // Authored.
        } else {
            mes("You find another pair of boots in the Cradle of Life.") // Authored.
        }
    }

    private class Brew(val name: String, val product: ObjType, val inputs: List<Pair<ObjType, Int>>, val coins: Int)

    private suspend fun ProtectedAccess.apothecaryPotions(npc: Npc) {
        val brews =
            listOf(
                Brew("Strength potion", VarrockMediumObjs.strength4, listOf(VarrockMediumObjs.limpwurt to 1, VarrockMediumObjs.eggs to 1), 5),
                Brew("Energy potion", VarrockMediumObjs.energy4, listOf(VarrockMediumObjs.limpwurt to 2, VarrockMediumObjs.chocolate_dust to 1), 0),
                Brew("Antipoison", VarrockMediumObjs.antipoison4, listOf(VarrockMediumObjs.limpwurt to 1, VarrockMediumObjs.cadava to 1), 5),
            )
        var pick: Brew? = null
        startDialogue(npc) {
            pick =
                choice4(
                    "Strength potion", brews[0],
                    "Energy potion", brews[1],
                    "Antipoison", brews[2],
                    "Nothing, thanks.", null,
                    title = "Which potion would you like?", // Authored (not Wiki).
                )
        }
        val brew = pick ?: return
        val missing = brew.inputs.any { (obj, n) -> invTotal(inv, obj) < n } || invTotal(inv, VarrockMediumObjs.coins) < brew.coins
        if (missing) {
            mes("You don't have the ingredients and coins the Apothecary needs for that.") // Authored (not Wiki).
            return
        }
        for ((obj, n) in brew.inputs) invDel(inv, obj, n)
        if (brew.coins > 0) invDel(inv, VarrockMediumObjs.coins, brew.coins)
        invAdd(inv, brew.product)
        mes("The Apothecary makes you a ${brew.name.lowercase()}.") // Authored (not Wiki).
        if (brew.product == VarrockMediumObjs.strength4) diaries.complete(player, DiaryTask.VarrockApothecary)
    }

    private suspend fun ProtectedAccess.championsDoor(door: BoundLocInfo) {
        val entering = player.coords.z < door.coords.z
        if (entering && player.questPoints < CHAMPIONS_QP) {
            mes("You need $CHAMPIONS_QP quest points to enter the Champions' Guild.") // Authored (not Wiki).
            return
        }
        if (stepThroughWall(door) && entering) diaries.complete(player, DiaryTask.VarrockChampionsGuild)
    }

    private companion object {
        const val CHAMPIONS_QP = 32
    }
}

internal object VarrockMediumLocs : LocReferences() {
    val champions_door = find("championdoor")
    val gift_of_peace = find("sos_war_chest")
    val grain_of_plenty = find("sos_fam_sack")
    val box_of_health = find("sos_pest_chest")
    val cradle_of_life = find("sos_death_pram")
}

internal object VarrockMediumNpcs : NpcReferences() {
    val apothecary = find("apothecary")
}

internal object VarrockMediumObjs : ObjReferences() {
    val coins = find("coins")
    val limpwurt = find("limpwurt_root")
    val eggs = find("red_spiders_eggs")
    val chocolate_dust = find("chocolate_dust")
    val cadava = find("cadavaberries")
    val strength4 = find("strength4")
    val energy4 = find("4dose1energy")
    val antipoison4 = find("4doseantipoison")
    val fancy_boots = find("sos_boots")
    val fighting_boots = find("sos_boots2")
}
