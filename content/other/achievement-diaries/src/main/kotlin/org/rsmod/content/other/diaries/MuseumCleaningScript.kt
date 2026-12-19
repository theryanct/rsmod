package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.config.constants
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.digsite.DigSite.Companion.DIG_SITE
import org.rsmod.content.quests.framework.blocks.HandIns
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Varrock Museum specimen cleaning, no XP (the Wiki lists none) (Wiki: Uncleaned find, Tools (Varrock Museum), Dig Site
 * specimen rocks, Specimen table, Storage crate, Display case (Varrock Museum, number 22/36/37/44/
 * 45), Transcript:Barnabus Hurma). Nothing is kept in memory: the uncleaned find is an item, the
 * displays are the cache's `vm_displays` flags and the kudos go through [MuseumKudos].
 *
 * - Tools (24535 Take): leather boots, leather gloves, rock pick, specimen brush, trowel, each
 *   only if not already worn or carried.
 * - Specimen rocks (24557-24559 Take): one uncleaned find.
 * - Specimen tables (24555/24556 Clean, or the find used on one): boots + gloves worn and the
 *   three tools carried. 14% crumbles (Wiki message). Otherwise out of 51: old symbol, ancient
 *   symbol, old coin, ancient coin 3 each, clean necklace 1, common 38 (pottery, jewellery, old
 *   chipped vase, arrowheads, a quarter each). A unique that is carried or already displayed
 *   (necklace: carried or `vm_necklace` learnt) rolls the unremarkable table instead: broken arrow,
 *   broken glass, iron dagger 26/459 each, uncut jade, bones, 5 coins 13/459 each.
 * - Display cases (the cache multilocs, varbits `vm_digsite_*`): the artefact used on its case
 *   sets the flag and gives 10 kudos (Wiki Kudos "Uncleaned finds"). Old/ancient symbol and coin:
 *   every copy is removed from inventory and bank (Wiki Old symbol); pottery: one piece, and it
 *   still drops later.
 * - Storage crate (24534 Add finds, or a common find used on it): each pottery, jewellery, vase or
 *   arrowheads becomes one roll of the 195-weight crate table (2/195 the 500 XP antique lamp,
 *   XpLampScript). No kudos.
 * - The six archaeologists (Transcript:Barnabus Hurma; the six share it): greeting, equipment
 *   check, "I found something interesting." (also any find used on them), jewellery for 5 coins,
 *   the clean necklace teaches Digsite pendants (`vm_necklace`, necklace taken from inventory and
 *   bank).
 *
 * Simplified:
 * - The Dig Site gate isn't built here (DoorFallback opens the cleaning-area gates for anyone), so
 *   the rocks and tables check The Dig Site instead.
 * - The "Back again? Have you put the X in display case N yet?" branch needs a "shown but not
 *   placed" flag the cache doesn't name (varp 1013's varbits are unnamed and no clientscript reads
 *   them), so an archaeologist always gives the first-time line until the case is filled, and a
 *   case accepts its artefact without it being shown first.
 * - One find per click (no auto-repeat), 4 ticks with the brush animation (timing authored).
 * - Crate coins 19-69 (Wiki Storage crate; Uncleaned find says 17-69, both approximate).
 * - Lvl-3 Enchant doesn't check `vm_necklace` yet (MagicUtilityConfigs). Study on the cases is
 *   MuseumDisplaysScript.
 */
class MuseumCleaningScript
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objRepo: ObjRepository,
) : PluginScript() {
    /** The five artefacts the cleaning area displays (Wiki Kudos "Uncleaned finds"). */
    private class Artefact(
        val obj: ObjType,
        val label: String,
        val case: LocType,
        val flag: VarBitType,
        val all: Boolean,
    )

    private class CrateEntry(val obj: ObjType, val weight: Int, val min: Int = 1, val max: Int = min)

    private lateinit var artefacts: List<Artefact>
    private lateinit var tools: List<ObjType>
    private lateinit var commons: List<ObjType>
    private lateinit var uniques: List<ObjType>
    private lateinit var crate: List<CrateEntry>

    override fun ScriptContext.startup() {
        artefacts =
            listOf(
                Artefact(
                    CleaningObjs.old_symbol, "old symbol", CleaningLocs.case_old_symbol,
                    CleaningVarBits.symbol_old, all = true,
                ),
                Artefact(
                    CleaningObjs.ancient_symbol, "ancient symbol", CleaningLocs.case_ancient_symbol,
                    CleaningVarBits.symbol_anc, all = true,
                ),
                Artefact(
                    CleaningObjs.old_coin, "old coin", CleaningLocs.case_old_coin,
                    CleaningVarBits.coin_sara, all = true,
                ),
                Artefact(
                    CleaningObjs.ancient_coin, "ancient coin", CleaningLocs.case_ancient_coin,
                    CleaningVarBits.coin_senn, all = true,
                ),
                Artefact(
                    CleaningObjs.pottery, "pottery", CleaningLocs.case_pottery,
                    CleaningVarBits.pottery, all = false,
                ),
            )
        uniques =
            listOf(
                CleaningObjs.old_symbol, CleaningObjs.ancient_symbol, CleaningObjs.old_coin,
                CleaningObjs.ancient_coin, CleaningObjs.necklace,
            )
        crate =
            listOf(
                CrateEntry(CleaningObjs.coins, 19, 19, 69),
                CrateEntry(CleaningObjs.bowl, 21),
                CrateEntry(CleaningObjs.pot, 21),
                CrateEntry(CleaningObjs.iron_bolts, 10, 1, 10),
                CrateEntry(CleaningObjs.iron_dagger, 10),
                CrateEntry(CleaningObjs.bronze_limbs, 10),
                CrateEntry(CleaningObjs.wooden_stock, 10),
                CrateEntry(CleaningObjs.tin_ore, 10),
                CrateEntry(CleaningObjs.copper_ore, 10),
                CrateEntry(CleaningObjs.iron_ore, 7),
                CrateEntry(CleaningObjs.coal, 10),
                CrateEntry(CleaningObjs.mithril_ore, 5),
                CrateEntry(CleaningObjs.iron_knife, 10),
                CrateEntry(CleaningObjs.iron_dart, 10, 1, 50),
                CrateEntry(CleaningObjs.iron_arrowtips, 10, 1, 49),
                CrateEntry(CleaningObjs.uncut_jade, 5),
                CrateEntry(CleaningObjs.uncut_opal, 5),
                CrateEntry(CleaningObjs.big_bones, 10),
                CrateEntry(CleaningObjs.lamp, 2),
            )
        tools = listOf(CleaningObjs.rockpick, CleaningObjs.specimen_brush, CleaningObjs.trowel)
        commons =
            listOf(CleaningObjs.pottery, CleaningObjs.jewellery, CleaningObjs.vase, CleaningObjs.arrowheads)

        onOpLoc1(CleaningLocs.tools) { takeTools() }
        for (pile in CleaningLocs.rocks) onOpLoc1(pile) { takeFind() }
        for (table in CleaningLocs.tables) {
            onOpLoc1(table) { clean() }
            onOpLocU(table, CleaningObjs.uncleaned) { clean() }
        }
        onOpLoc1(CleaningLocs.crate) { addFinds() }
        for (find in commons) onOpLocU(CleaningLocs.crate, find) { addFinds() }
        for (artefact in artefacts) onOpLocU(artefact.case, artefact.obj) { display(artefact) }

        with(QuestTalk) {
            for (npc in CleaningNpcs.archaeologists) default(npcTypes, npc) { archaeologist(it) }
        }
        with(HandIns) {
            val shown =
                listOf(
                    CleaningObjs.necklace, CleaningObjs.old_coin, CleaningObjs.ancient_coin,
                    CleaningObjs.ancient_symbol, CleaningObjs.old_symbol, CleaningObjs.pottery,
                    CleaningObjs.arrowheads, CleaningObjs.jewellery, CleaningObjs.vase,
                )
            for (npc in CleaningNpcs.archaeologists) {
                useOnTalk(npc, shown) { showUsed(it) }
            }
        }
    }

    /* Tools (Varrock Museum) */

    private fun ProtectedAccess.takeTools() {
        val wanted = ArrayList<ObjType>()
        for (clothing in listOf(CleaningObjs.leather_boots, CleaningObjs.leather_gloves)) {
            if (invTotal(worn, clothing) == 0 && invTotal(inv, clothing) == 0) wanted += clothing
        }
        for (tool in tools) if (invTotal(inv, tool) == 0) wanted += tool
        if (wanted.isEmpty()) {
            mes("You already have all the equipment you need.") // Authored (not Wiki).
            return
        }
        for (obj in wanted) {
            if (!invAdd(inv, obj).success) {
                mes("You don't have enough inventory space.") // Authored (not Wiki).
                return
            }
        }
        mes("You take a cleaning kit from the tool rack.") // Authored (not Wiki).
    }

    /* Dig Site specimen rocks */

    private fun ProtectedAccess.takeFind() {
        // Wiki Dig Site specimen rocks: "A single rock pile exists within the Digsite, however no
        // uncleaned finds can be taken from it."
        if (coords.x >= DIGSITE_MIN_X) {
            mes("Nothing interesting happens.") // Authored (not Wiki).
            return
        }
        if (!qualified()) return
        if (!invAdd(inv, CleaningObjs.uncleaned).success) {
            mes("You don't have enough inventory space.") // Authored (not Wiki).
            return
        }
        mes("You take an uncleaned find from the pile.") // Authored (not Wiki).
    }

    /** The cleaning area is for The Dig Site's Earth Sciences graduates (Wiki Uncleaned find). */
    private fun ProtectedAccess.qualified(): Boolean {
        if (player.isQuestComplete(DIG_SITE)) return true
        mes("You need to have completed The Dig Site to help clean the finds.") // Authored (not Wiki).
        return false
    }

    private fun ProtectedAccess.equipped(): Boolean =
        invTotal(worn, CleaningObjs.leather_boots) > 0 &&
            invTotal(worn, CleaningObjs.leather_gloves) > 0 &&
            tools.all { invTotal(inv, it) > 0 }

    /* Specimen table */

    private suspend fun ProtectedAccess.clean() {
        if (!qualified()) return
        if (invTotal(inv, CleaningObjs.uncleaned) == 0) {
            mes("You don't have any finds to clean.") // Authored (not Wiki).
            return
        }
        if (!equipped()) {
            // Authored (not Wiki): the archaeologists' equipment line, as a message.
            mes(
                "You need to be wearing leather boots and gloves, and have a trowel, rock pick and " +
                    "specimen brush, to clean finds."
            )
            return
        }
        anim(CleaningSeqs.brush)
        delay(CLEAN_TICKS)
        // The find is only taken once the work is done: a logout mid-clean keeps it.
        if (invDel(inv, CleaningObjs.uncleaned).failure) return
        if (random.of(100) < CRUMBLE_PERCENT) {
            mes("The find crumbles to dust in your hands - oops! Better not let the professionals see that one!")
            return
        }
        val (obj, count) = rollFind()
        invAdd(inv, obj, count)
        mes("You carefully clean the find.") // Authored (not Wiki).
    }

    /** Wiki Uncleaned find, "Cleaning finds": out of 51, then the common or unremarkable table. */
    private fun ProtectedAccess.rollFind(): Pair<ObjType, Int> {
        val roll = random.of(FIND_TOTAL)
        if (roll < COMMON_WEIGHT) return commons[random.of(commons.size)] to 1
        val unique = uniques[(roll - COMMON_WEIGHT) / UNIQUE_WEIGHT]
        if (available(unique)) return unique to 1
        return unremarkable()
    }

    /** A unique "will not be rolled again while it is in the player's inventory, or has been put on display". */
    private fun ProtectedAccess.available(unique: ObjType): Boolean {
        if (invTotal(inv, unique) > 0) return false
        if (unique.id == CleaningObjs.necklace.id) return player.vars[CleaningVarBits.necklace] == 0
        val artefact = artefacts.first { it.obj.id == unique.id }
        return player.vars[artefact.flag] == 0
    }

    /** Unremarkable finds: 26/459 x3, 13/459 x3 (2:2:2:1:1:1 of 9). */
    private fun ProtectedAccess.unremarkable(): Pair<ObjType, Int> =
        when (random.of(UNREMARKABLE_TOTAL)) {
            0, 1 -> CleaningObjs.broken_arrow to 1
            2, 3 -> CleaningObjs.broken_glass to 1
            4, 5 -> CleaningObjs.iron_dagger to 1
            6 -> CleaningObjs.uncut_jade to 1
            7 -> CleaningObjs.bones to 1
            else -> CleaningObjs.coins to 5
        }

    /* Storage crate */

    private fun ProtectedAccess.addFinds() {
        var added = 0
        for (find in commons) {
            while (invTotal(inv, find) > 0) {
                if (invDel(inv, find).failure) break
                val (obj, count) = crateReward()
                invAddOrDrop(objRepo, obj, count)
                added++
            }
        }
        if (added == 0) {
            mes("You don't have any finds for the crate.") // Authored (not Wiki).
            return
        }
        mes("You add your finds to the crate and take something in return.") // Authored (not Wiki).
    }

    /** Wiki Storage crate rewards (out of 195). */
    private fun ProtectedAccess.crateReward(): Pair<ObjType, Int> {
        var roll = random.of(CRATE_TOTAL)
        for (entry in crate) {
            if (roll < entry.weight) {
                val count = if (entry.max > entry.min) random.of(entry.min, entry.max) else entry.min
                return entry.obj to count
            }
            roll -= entry.weight
        }
        return crate.last().obj to 1
    }

    /* Display cases 22, 36, 37, 44, 45 */

    private fun ProtectedAccess.display(artefact: Artefact) {
        if (player.vars[artefact.flag] != 0) {
            mes("There's already one of those on display.") // Authored (not Wiki).
            return
        }
        if (artefact.all) {
            takeAll(artefact.obj)
        } else if (invDel(inv, artefact.obj).failure) {
            return
        }
        VarPlayerIntMapSetter.set(player, artefact.flag, 1)
        MuseumKudos.add(player, DISPLAY_KUDOS)
        mes("You place the ${artefact.label} in the display case.") // Authored (not Wiki).
    }

    /** Handing in removes every copy, inventory and bank (Wiki Old symbol, Clean necklace). */
    private fun ProtectedAccess.takeAll(obj: ObjType) {
        invTotal(inv, obj).takeIf { it > 0 }?.let { invDel(inv, obj, it) }
        invTotal(bank, obj).takeIf { it > 0 }?.let { invDel(bank, obj, it) }
    }

    /* Archaeologists (Transcript:Barnabus Hurma, shared by all six) */

    private suspend fun ProtectedAccess.archaeologist(npc: Npc) {
        val sir = if (player.appearance.bodyType == constants.bodytype_a) "sir" else "madam"
        startDialogue(npc) {
            when (random.of(GREETINGS)) {
                0 -> chatNpc(happy, "Hello there; I see you're qualified. Come to help us out?")
                1 ->
                    chatNpc(
                        happy,
                        "Hello! You're that student who recently finished all three Earth Sciences " +
                            "exams, aren't you? Come to help us out?",
                    )
                else -> chatNpc(happy, "Greetings, my dear $sir. Have you come to give us a hand?")
            }
            when (choice3("Yes, how can I help out?", 1, "I found something interesting.", 2, "No thanks.", 3)) {
                1 -> helpOut()
                2 -> {
                    chatPlayer(neutral, "I found something interesting.")
                    chatNpc(neutral, "Oh? Let's take a look...")
                    showFind(used = false)
                }
                else -> chatPlayer(neutral, "No, just here to watch.")
            }
        }
    }

    private suspend fun Dialogue.helpOut() {
        chatPlayer(neutral, "Yes, how can I help out?")
        if (!access.equipped()) {
            chatNpc(
                neutral,
                "Well, you'll need to get your equipment first - it's all there on the tool rack. Use " +
                    "what you learned from your Earth Sciences exams. You'll need to be wearing your " +
                    "leather gloves and boots as well as have access to",
            )
            chatNpc(neutral, "your trowel, rock pick and specimen brush.")
            return
        }
        chatNpc(happy, "I see you have your equipment - well done.")
        chatNpc(
            neutral,
            "To really give us a hand, you could clean some finds for us. They're mostly done - just " +
                "some fine work to finish off. Take a find from the pile that the workmen are bringing " +
                "in, then there are spare tables over there",
        )
        chatNpc(
            neutral,
            "to clean them on. If you find anything interesting, let us know and we'll see if it's " +
                "good enough to go on display.",
        )
    }

    /** "Using items on Barnabus Hurma": "Take a look at this..." then the find's lines. */
    private suspend fun ProtectedAccess.showUsed(npc: Npc) {
        startDialogue(npc) {
            chatPlayer(neutral, "Take a look at this...")
            showFind(used = true)
        }
    }

    /** [used]: the find was used on the archaeologist ("Take a look at this..." already said). */
    private suspend fun Dialogue.showFind(used: Boolean) {
        val carried = { obj: ObjType -> access.invTotal(access.inv, obj) > 0 }
        when {
            carried(CleaningObjs.necklace) -> necklace()
            carried(CleaningObjs.old_coin) -> oldCoin()
            carried(CleaningObjs.ancient_coin) -> ancientCoin()
            carried(CleaningObjs.ancient_symbol) -> ancientSymbol()
            carried(CleaningObjs.old_symbol) -> oldSymbol()
            carried(CleaningObjs.pottery) -> pottery()
            carried(CleaningObjs.arrowheads) -> {
                chatPlayer(neutral, "I found these old arrowheads.")
                chatNpc(
                    neutral,
                    "Ahh, yes, we find lots of those - they're not important. We already have some in " +
                        "our display. Just add it to the crate of finds over near the door.",
                )
                chatNpc(neutral, "If there is anything already in the crate, feel free to take it as a reward for your work.")
                chatPlayer(neutral, "Oh, okay.")
            }
            carried(CleaningObjs.jewellery) -> jewellery(used)
            carried(CleaningObjs.vase) -> {
                chatPlayer(neutral, "I cleaned up this old vase.")
                chatNpc(
                    neutral,
                    "Ah, the vases... I've lost count of how many we've found of those... The only " +
                        "completely intact one is in the display case already. Just add it to the crate " +
                        "of finds over near the door.",
                )
                chatNpc(neutral, "If there is anything already in the crate, feel free to take it as a reward for your work.")
                chatPlayer(neutral, "Right.")
            }
            else -> {
                val lad = if (player.appearance.bodyType == constants.bodytype_a) "lad" else "lass"
                chatPlayer(sad, "Err... I seem to have lost it. Sorry.")
                chatNpc(laugh, "Sounds like you never had it, $lad!")
            }
        }
    }

    private fun Dialogue.displayed(flag: VarBitType): Boolean = player.vars[flag] != 0

    private suspend fun Dialogue.alreadyShown(line: String) {
        chatPlayer(neutral, line)
        chatNpc(
            neutral,
            "You've already shown me one of those, but it was in better condition. It's in the display " +
                "case over there. You can pop this one in the finds crate over in the corner.",
        )
    }

    private suspend fun Dialogue.oldCoin() {
        val line = "I've cleaned this old coin - is it of any use?"
        if (displayed(CleaningVarBits.coin_sara)) return alreadyShown(line)
        chatPlayer(neutral, line)
        chatNpc(
            shocked,
            "Oh my! What a wonderful find! If this is what I believe it to be, it would allow us to " +
                "date the Dig Site city.",
        )
        chatNpc(
            happy,
            "And look here, it has the name of the city too! Saranthium! That must be during the " +
                "Saradominist occupation. This is a wonderful find. Please take it and place it in " +
                "display case 45.",
        )
        chatPlayer(neutral, "Right, display case 45 it is...")
    }

    private suspend fun Dialogue.ancientCoin() {
        val line = "I found this really old coin - is it of any use?"
        if (displayed(CleaningVarBits.coin_senn)) return alreadyShown(line)
        chatPlayer(neutral, line)
        chatNpc(neutral, "What have we here?")
        chatNpc(
            shocked,
            "Oh! This is very interesting...and confusing at the same time. This coin means that the " +
                "city that we're excavating on the Digsite - Saranthium - was actually inhabited much, " +
                "much earlier by followers of Zamorak,",
        )
        chatNpc(neutral, "at which time, the city was known as Senntisten.")
        chatNpc(
            neutral,
            "This is a most remarkable discovery, as we have other evidence indicating that Zarosian " +
                "followers were resident before the Saradominists took over, but it also seems that " +
                "Zamorakian forces used it during a battle of some",
        )
        chatNpc(
            neutral,
            "sort. Still, it allows us to roughly date when the city changed from following Zaros and " +
                "Zamorak to following Saradomin. Put it in display case 44.",
        )
        chatPlayer(happy, "Case 44 it is!")
    }

    private suspend fun Dialogue.ancientSymbol() {
        val line = "I found this crumbly old decoration - is it of any use?"
        if (displayed(CleaningVarBits.symbol_anc)) return alreadyShown(line)
        chatPlayer(neutral, line)
        chatNpc(
            neutral,
            "Ahh... That looks like an altar piece. Hmm, yes...from the early Saradominist worshippers " +
                "by the looks of it. Quite delicate, too. Put it in display case 37.",
        )
        chatPlayer(happy, "Case 37 it is!")
    }

    private suspend fun Dialogue.oldSymbol() {
        val line = "I found this really old decoration - is it of any use?"
        if (displayed(CleaningVarBits.symbol_old)) return alreadyShown(line)
        chatPlayer(neutral, line)
        chatNpc(shocked, "Wow!")
        chatNpc(
            happy,
            "That's in rather good condition, isn't it? An old altar decoration by the looks of things, " +
                "from the Saradominist city no doubt. Put it in display case 36.",
        )
        chatPlayer(happy, "Case 36 it is!")
    }

    private suspend fun Dialogue.pottery() {
        val line = "I found this piece of pottery - is it of any use?"
        if (displayed(CleaningVarBits.pottery)) return alreadyShown(line)
        chatPlayer(neutral, line)
        chatNpc(
            neutral,
            "Ahh... Oh! Hmm...yes...made by Zaros worshippers, by the looks of it. Beautifully-shaped. " +
                "It looks as if this would go nicely in display case 22. This piece reinforces our " +
                "evidence that the city was occupied by",
        )
        chatNpc(neutral, "Zarosians before Saradominists.")
        chatPlayer(happy, "Case 22 it is!")
    }

    private suspend fun Dialogue.jewellery(used: Boolean) {
        if (!used) chatPlayer(neutral, "Take a look at this...")
        chatPlayer(neutral, "I found these old necklaces.")
        chatNpc(neutral, "An interesting find... Here, let me offer you something in return.")
        chatPlayer(happy, "Oh! Okay.")
        if (access.invDel(access.inv, CleaningObjs.jewellery).failure) return
        access.invAddOrDrop(objRepo, CleaningObjs.coins, JEWELLERY_COINS)
        objbox(CleaningObjs.coins, "The archaeologist gives you 5 coins... must have been worth a lot in his day!")
    }

    private suspend fun Dialogue.necklace() {
        chatPlayer(neutral, "I found this pretty necklace.")
        chatNpc(confused, "Interesting...yes...yes...hmmm.... It looks like it's enchanted.")
        chatPlayer(confused, "With what?")
        chatNpc(
            neutral,
            "Oh, I think it's just a benign teleportation spell. I tinker in magic when I'm not doing " +
                "archaeology. I can teach you how to make more necklaces like this. Amazing that they " +
                "had this kind of knowledge back then.",
        )
        chatPlayer(neutral, "That would be good. Where is the teleport to?")
        chatNpc(
            neutral,
            "Hmm...all the indications are that it's somewhere to the east of us, but I'm not sure how " +
                "far. Perhaps it was a teleport back to Saranthium. Let me just take a closer look.",
        )
        objbox(
            CleaningObjs.necklace,
            "The archaeologist takes the necklace and turns it over in his hands, studying it closely.",
        )
        access.takeAll(CleaningObjs.necklace)
        VarPlayerIntMapSetter.set(player, CleaningVarBits.necklace, 1)
        objbox(
            CleaningObjs.necklace,
            "The archaeologist shows you the techniques for this particular spell, which requires five " +
                "fire runes arranged around one cosmic rune - and level 49 Magic - then casting the " +
                "spell on a crafted ruby necklace of your",
        )
        objbox(CleaningObjs.necklace, "own. <col=800000>You can make enchanted ruby necklaces.</col>")
        chatPlayer(
            neutral,
            "So I just make a ruby necklace and use five fire runes and one cosmic rune to enchant it.",
        )
        chatNpc(happy, "Yes, indeed. Well done, youngster, thanks for helping us.")
    }

    private companion object {
        /** Wiki Uncleaned find: "a 14% chance that it will crumble to dust". */
        const val CRUMBLE_PERCENT = 14
        const val FIND_TOTAL = 51
        const val COMMON_WEIGHT = 38
        const val UNIQUE_WEIGHT = 3
        const val UNREMARKABLE_TOTAL = 9
        const val CRATE_TOTAL = 195
        /** Wiki Kudos: 10 per displayed artefact. */
        const val DISPLAY_KUDOS = 10
        const val JEWELLERY_COINS = 5
        const val GREETINGS = 3
        /** Authored (not Wiki): ticks per clean. */
        const val CLEAN_TICKS = 4
        /** East of the museum's map squares (x 3200-3327): the Digsite's pile (x ~3350+). */
        const val DIGSITE_MIN_X = 3328
    }
}

internal object CleaningNpcs : NpcReferences() {
    /** The six cleaning-area archaeologists (Wiki ids 1903-1908; diaries npcs.toml). */
    val archaeologists =
        listOf(
            find("vm_archaeologist1_npc_dummy"),
            find("vm_archaeologist2_npc_dummy"),
            find("vm_archaeologist3_npc_dummy"),
            find("vm_archaeologist4_npc_dummy"),
            find("vm_archaeologist5_npc_dummy"),
            find("vm_archaeologist6_npc_dummy"),
        )
}

internal object CleaningLocs : LocReferences() {
    /** Tools (Varrock Museum), Wiki id 24535. */
    val tools = find("vm_digsite_tools")
    /** Dig Site specimen rocks, Wiki ids 24557-24559. */
    val rocks =
        listOf(
            find("vm_digsite_wheelbarrow_rock_pile"),
            find("vm_digsite_wheelbarrow_specimen_pile_lft"),
            find("vm_digsite_wheelbarrow_specimen_pile_rht"),
        )
    /** Specimen table, Wiki ids 24555/24556. */
    val tables = listOf(find("vm_specimen_table1"), find("vm_specimen_table2"))
    /** Storage crate, Wiki id 24534. */
    val crate = find("vm_crate")
    /** Display cases (Wiki ids: 36 = 12137, 37 = 12138, 22 = 12139, 44 = 12234, 45 = 15484). */
    val case_old_symbol = find("vm_digsite_finds_saradomin_symbol_old")
    val case_ancient_symbol = find("vm_digsite_finds_saradomin_symbol_ancient")
    val case_pottery = find("vm_digsite_finds_pottery")
    val case_ancient_coin = find("vm_digsite_finds_coin_senntisten")
    val case_old_coin = find("vm_digsite_finds_coin_saranthium")
}

internal object CleaningSeqs : SeqReferences() {
    val brush = find("vm_player_use_specimen_brush")
}

internal object CleaningVarBits : VarBitReferences() {
    /** Varp `vm` bit 12: the clean necklace was shown (Digsite pendants learnt). */
    val necklace = find("vm_necklace")
    /** Varp `vm_displays` bits 2-6 (cs2 vm_kudos_get_status reads them as the five displays). */
    val symbol_anc = find("vm_digsite_symbol_anc")
    val symbol_old = find("vm_digsite_symbol_old")
    val coin_senn = find("vm_digsite_coin_senn")
    val coin_sara = find("vm_digsite_coin_sara")
    val pottery = find("vm_digsite_pottery")
}

internal object CleaningObjs : ObjReferences() {
    val leather_boots = find("leather_boots")
    val leather_gloves = find("leather_gloves")
    val rockpick = find("rockpick")
    val trowel = find("trowel")
    val specimen_brush = find("specimen_brush")
    /** Uncleaned find, Wiki id 11175. */
    val uncleaned = find("vm_digsite_find_unclean")
    val arrowheads = find("vm_arrow_heads_inv")
    val jewellery = find("vm_jewllery_inv")
    val pottery = find("vm_pottery_inv")
    /** Old coin (Saranthium), Wiki id 11179. */
    val old_coin = find("vm_saranthium_inv")
    /** Ancient coin (Senntisten), Wiki id 11180. */
    val ancient_coin = find("vm_senntisten_inv")
    val ancient_symbol = find("vm_symbol_ancient_inv")
    val old_symbol = find("vm_symbol_old_inv")
    val vase = find("vm_vase_inv")
    /** Clean necklace, Wiki id 11195. */
    val necklace = find("necklace_of_digsite")
    /** Broken arrow, Wiki id 687. */
    val broken_arrow = find("digsitearrow")
    val broken_glass = find("broken_glass")
    val iron_dagger = find("iron_dagger")
    val uncut_jade = find("uncut_jade")
    val bones = find("bones")
    val coins = find("coins")
    val bowl = find("bowl_empty")
    val pot = find("pot_empty")
    val iron_bolts = find("xbows_crossbow_bolts_iron")
    val bronze_limbs = find("xbows_crossbow_limbs_bronze")
    val wooden_stock = find("xbows_crossbow_stock_wood")
    val tin_ore = find("tin_ore")
    val copper_ore = find("copper_ore")
    val iron_ore = find("iron_ore")
    val coal = find("coal")
    val mithril_ore = find("mithril_ore")
    val iron_knife = find("iron_knife")
    val iron_dart = find("iron_dart")
    val iron_arrowtips = find("iron_arrowheads")
    val uncut_opal = find("uncut_opal")
    val big_bones = find("big_bones")
    /** Antique lamp (Varrock Museum, uncleaned finds), Wiki id 11189: 500 XP, skill 10+. */
    val lamp = find("vm_reward_digsite")
}
