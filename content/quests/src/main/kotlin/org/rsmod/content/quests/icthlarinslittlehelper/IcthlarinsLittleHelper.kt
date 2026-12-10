package org.rsmod.content.quests.icthlarinslittlehelper

import jakarta.inject.Inject
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.passThroughWall
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.questTalk
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.gertrudescat.GertrudesCat.Companion.GERTRUDES_CAT
import org.rsmod.game.entity.Npc
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Icthlarin's Little Helper (OSRS Wiki). Cache quest varbit `ics_little_var` (bits 0-4 of
 * `main_ics_var`), end state 26 (dbrow `quest_icthlarinslittlehelper` column 19). Gertrude's Cat to
 * start. The stages are pinned to the cache multis: the wanderer (`ics_little_multi_wanderer`) shows
 * at 0-2, the desert rock (`ics_little_entrance_multi`) opens at 2, the town High Priest
 * (`ics_little_hipriest_town`) is away at 16-24, the pyramid sarcophagi are searchable at 0-18 and
 * the ceremony High Priest (`ics_little_hipriest_ceremony`) can be talked to from 23.
 * - 1 the wanderer west of the Agility Pyramid wants a full waterskin and a tinderbox; 2 she
 *   hypnotises you, 3 you wake outside Klenter's Pyramid in Sophanem with a canopic jar (the jar,
 *   and so the apparition later, follows your best combat style: Het melee, Apmeken ranged,
 *   Scabaras magic; Crondis is unused, as on the Wiki).
 * - 4 flashback 1 (touching the pyramid door; QH 3 is touch the door, 4 the flashback); the west
 *   door's puzzle solved puts you outside (5); 5 the Sphinx's riddle (9) gets her token; 6 the
 *   High Priest takes the token and wants the jar returned (cat needed to open the door).
 * - 7 inside again; 8 flashback 2 (jump the pit): take your jar in the west room and kill its
 *   apparition (9), take the jar (10), jump back (11: the flashback ends), enter the west room to
 *   return it (12), tell the High Priest (13).
 * - 13 the embalmer wants salt (salt lake water on the suntrap, or a bag of salt), sap (knife on a
 *   tree with a bucket) and linen (Raetul, 30 coins); the carpenter wants willow logs, and gives
 *   the holy symbol once the embalmer has everything (16: the High Priest goes to the pyramid).
 * - 17 flashback 3 (jump the pit): hide the unholy symbol in a sarcophagus (18); leaving the east
 *   chamber ends the flashback (19; QH 18 "Leave the east room"); entering it again starts the
 *   ceremony, the Devourer possesses a priest; kill him (23); give the High
 *   Priest the holy symbol (24); leaving the chamber is flashback 4, Icthlarin frees you (25); the
 *   High Priest in town gives the rewards (26).
 * Sub-steps (jar type, embalmer/carpenter hand-ins, Sphinx talks) live in server varp
 * `ilh_progress`; the jar locs' `ics_*pot_vis` bits hide the stolen jar.
 *
 * Simplified: the cat is a carried cat obj (kitten, cat, overgrown cat or hellcat; there is no cat
 * follower), so "cat follower" checks are false and "follower or in the inventory" checks look at
 * the inventory. Cutscenes are dialogue; flashbacks don't swap the jar for the unholy symbol; the
 * 25-tile door puzzle is skipped (opening the west door during flashback 1 solves it; returning
 * the jar is entering that room at 11); the wall crushers, pit traps, mummies, scarabs and the
 * spectre aren't modelled; the pit jump always succeeds (it still needs and drains 20% run
 * energy); the possessed priest and apparitions drop no potions; the Sophanem gates stay as they
 * are (no quarantine gating). The four High Priest menus share one question menu (the jar-return
 * one, so "Why is it so important..." shows in all of them). Saps come from regular trees and
 * evergreens only. Klenter isn't spawned (his intro lines play as you wake). Lines marked
 * "Authored (not Wiki)" fill gaps (npcs before the quest and after it).
 */
class IcthlarinsLittleHelper
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objRepo: ObjRepository,
    private val npcRepo: NpcRepository,
    private val xpMods: XpModifiers,
    private val aiInteractions: AiPlayerInteractions,
    private val launcher: ProtectedAccessLauncher,
) : PluginScript() {
    private val dialogue by lazy {
        QuestDialogue.load(IcthlarinsLittleHelper::class.java, "icthlarins_little_helper")
    }

    private val speakers by lazy {
        mapOf(
            "Cat" to IlhNpcs.cat,
            "Klenter" to IlhNpcs.klenter,
            "Apparition" to IlhNpcs.apparitions[0],
            "High Priest" to IlhNpcs.high_priest_vis,
            "Wanderer" to IlhNpcs.wanderer_vis,
            "Amascut" to IlhNpcs.amascut,
            "Possessed Priest" to IlhNpcs.possessed_vis,
            "Icthlarin" to IlhNpcs.icthlarin,
        )
    }

    // transient: the current fight's opponent (temp npc); progress is the Perm quest state, and the
    // fight's trigger spawns one for the (new) uid.
    private val fighters = HashMap<Int, Npc>()

    override fun ScriptContext.startup() {
        // The real ending and ::questcomplete both grant through this.
        QuestRewards.register(ICTHLARINS_LITTLE_HELPER) {
            statAdvance(stats.thieving, REWARD_THIEVING_XP * xpMods.get(player, stats.thieving))
            statAdvance(stats.agility, REWARD_XP * xpMods.get(player, stats.agility))
            statAdvance(stats.woodcutting, REWARD_XP * xpMods.get(player, stats.woodcutting))
            invAddOrDrop(objRepo, IlhObjs.catspeak)
        }
        // The wanderer is an op-less multinpc base: its clicks arrive on the base.
        onOpNpc1(IlhNpcs.wanderer) { talkWanderer(it.npc) }
        onOpNpcU(IlhNpcs.wanderer, IlhObjs.tinderbox) { talkWanderer(it.npc) }
        onOpNpcU(IlhNpcs.wanderer, IlhObjs.waterskin) { talkWanderer(it.npc) }
        bindLoc(IlhLocs.tent_flap, "Enter") { talk(null, "Entering the Wanderer's tent") }
        bindLoc(IlhLocs.desert_rock, "Enter") { telejump(SOPHANEM_HOLE) }

        with(QuestTalk) {
            register(npcTypes, IlhNpcs.high_priest_vis, ICTHLARINS_LITTLE_HELPER, wants = { state < COMPLETE }) {
                talkHighPriest(it)
            }
            // Using a hand-in item on the npc runs the same conversation (OSRS takes it either way).
            onOpNpcU(IlhNpcs.high_priest_vis, IlhObjs.token) {
                questTalk(it.npc, IlhNpcs.high_priest_vis)
            }
            default(npcTypes, IlhNpcs.high_priest_vis) { highPriestAfter(it) }
            forwardBase(npcTypes, IlhNpcs.high_priest_town, IlhNpcs.high_priest_vis)
        }
        onOpNpc1(IlhNpcs.high_priest_ceremony) { talkCeremonyPriest(it.npc) }
        onOpNpcU(IlhNpcs.high_priest_ceremony, IlhObjs.holy_symbol) { talkCeremonyPriest(it.npc) }
        bindTalk(IlhNpcs.priest) { talkPriest(it) }
        // Shared with A Tail of Two Cats (its Sphinx visit registers first): QuestTalk dispatches.
        with(QuestTalk) { default(npcTypes, IlhNpcs.sphinx) { talkSphinx(it) } }
        bindTalk(IlhNpcs.embalmer) { talkEmbalmer(it) }
        for (handIn in listOf(IlhObjs.linen, IlhObjs.sap)) {
            onOpNpcU(IlhNpcs.embalmer, handIn) { talkEmbalmer(it.npc) }
        }
        bindTalk(IlhNpcs.carpenter) { talkCarpenter(it) }
        // Siamun, Sophanem's linen trader (Wiki transcript "Talking to Siamun").
        bindTalk(IlhNpcs.siamun) { talk(it, "Talking to Siamun") }
        onOpNpcU(IlhNpcs.carpenter, IlhObjs.willow_logs) { talkCarpenter(it.npc) }
        bindTalk(IlhNpcs.raetul) { talkRaetul(it) }

        // Klenter's Pyramid.
        bindLoc(IlhLocs.pyramid_door, "Open") { pyramidDoor() }
        bindLoc(IlhLocs.ladder, "Climb-up") { climbLadder() }
        bindLoc(IlhLocs.pit_to, "Jump-across") { jumpPit(it) }
        bindLoc(IlhLocs.pit_from, "Jump-across") { jumpPit(it) }
        bindLoc(IlhLocs.west_door, "Open") { westDoor(it) }
        bindLoc(IlhLocs.east_door, "Open") { eastDoor(it) }
        for ((index, jar) in IlhLocs.jars.withIndex()) bindLoc(jar, "Take") { takeJar(index) }
        bindLoc(IlhLocs.sarcophagus, "Search") { talk(null, "Attempting to loot the sarcophagus") }
        onOpLocU(IlhLocs.sarcophagus, IlhObjs.unholy_symbol) { hideSymbol() }
        onOpLocU(IlhLocs.ceremony_table, IlhObjs.unholy_symbol) {
            talk(null, "Attempting to hide the symbol under the table")
        }

        // The embalmer's supplies.
        bindLoc(IlhLocs.salt_lake, "Collect") { collectSaltWater() }
        onOpLocU(IlhLocs.salt_lake, IlhObjs.bucket) { collectSaltWater() }
        bindLoc(IlhLocs.suntrap, "Use") { useSuntrap() }
        onOpLocU(IlhLocs.suntrap, IlhObjs.saltwater) { useSuntrap() }
        for (tree in IlhLocs.sap_trees) onOpLocU(tree, IlhObjs.knife) { collectSap() }

        onEvent<NpcKilledEvent> { npcKilled(this) }
    }

    private fun ScriptContext.bindTalk(npc: NpcType, action: suspend ProtectedAccess.(Npc) -> Unit) {
        check(onNpcOpLabel(npcTypes, npc, "Talk-to", action)) {
            "Icthlarin's Little Helper: ${npc.internalName} has no Talk-to"
        }
    }

    private fun ScriptContext.bindLoc(
        loc: LocType,
        label: String,
        action: suspend ProtectedAccess.(BoundLocInfo) -> Unit,
    ) {
        check(onLocOpLabel(locTypes, loc, label, action)) {
            "Icthlarin's Little Helper: ${loc.internalName} has no $label"
        }
    }

    /* Vars */

    private val ProtectedAccess.state: Int
        get() = player.questState(ICTHLARINS_LITTLE_HELPER)

    private fun ProtectedAccess.setStage(stage: Int) = player.setQuestState(ICTHLARINS_LITTLE_HELPER, stage)

    private fun ProtectedAccess.flag(bit: Int): Boolean = player.vars[IlhVarps.progress] and bit != 0

    private fun ProtectedAccess.setFlag(bit: Int) {
        VarPlayerIntMapSetter.set(player, IlhVarps.progress, player.vars[IlhVarps.progress] or bit)
    }

    /** The jar (0 liver/Het, 1 intestines/Apmeken, 2 stomach/Scabaras, 3 lungs/Crondis). */
    private val ProtectedAccess.jarType: Int
        get() = player.vars[IlhVarps.progress] and JAR_MASK

    private fun ProtectedAccess.chooseJar(): Int {
        val melee = maxOf(statBase(stats.attack), statBase(stats.strength))
        val ranged = statBase(stats.ranged)
        val magic = statBase(stats.magic)
        val type =
            when {
                melee >= ranged && melee >= magic -> 0
                ranged >= magic -> 1
                else -> 2
            }
        val now = player.vars[IlhVarps.progress] and JAR_MASK.inv()
        VarPlayerIntMapSetter.set(player, IlhVarps.progress, now or type)
        return type
    }

    /** Hides ([missing]) or shows the player's jar in the tomb's jar room. */
    private fun ProtectedAccess.setJarMissing(missing: Boolean) {
        VarPlayerIntMapSetter.set(player, IlhVarBits.pot_vis[jarType], if (missing) 1 else 0)
    }

    private val ProtectedAccess.jar: ObjType
        get() = IlhObjs.jars[jarType]

    private fun ProtectedAccess.hasCat(): Boolean = IlhObjs.cats.any { carries(it) }

    private fun ProtectedAccess.hasSupplies(): Boolean = carries(IlhObjs.waterskin) && carries(IlhObjs.tinderbox)

    private fun ProtectedAccess.hasSalt(): Boolean = carries(IlhObjs.pile_of_salt) || carries(IlhObjs.bag_of_salt)

    private fun ProtectedAccess.embalmerDone(): Boolean = flag(GOT_SALT) && flag(GOT_SAP) && flag(GOT_LINEN)

    /* Dialogue */

    /** Conditions any section may use (the cat, the jar, the ghostspeak amulet...). */
    private fun ProtectedAccess.baseConds(): Map<String, () -> Boolean> =
        mapOf(
            "If the player has a cat follower:" to { false },
            "If the player does not have a cat follower:" to { true },
            "If the player has a cat follower or in the inventory:" to { hasCat() },
            "If the player does not have a cat follower or in the inventory:" to { !hasCat() },
            "If a ghostspeak amulet is worn:" to { invTotal(worn, IlhObjs.ghostspeak) > 0 },
            "If an amulet of ghostspeak is not worn:" to { invTotal(worn, IlhObjs.ghostspeak) == 0 },
            "If not:" to { true },
            "If the player has the jar:" to { carries(jar) },
            "If the player does not have the canopic jar:" to { !carries(jar) },
            "If the Sphinx previously stole the player's cat:" to { flag(CAT_STOLEN) },
            "If the embalmer has everything he needs:" to { embalmerDone() },
        )

    private suspend fun ProtectedAccess.talk(
        npc: Npc?,
        section: String,
        conds: Map<String, () -> Boolean> = emptyMap(),
        options: Map<String, suspend () -> Unit> = emptyMap(),
        boxes: Map<String, suspend () -> Boolean> = emptyMap(),
        actions: Map<String, suspend Dialogue.() -> Unit> = emptyMap(),
    ) {
        val hooks = IlhHooks(baseConds() + conds, options, boxes, actions)
        val nodes = dialogue.section(section)
        val conversation: suspend Dialogue.() -> Unit = { QuestDialogueRunner(hooks, speakers).run(this, nodes) }
        if (npc != null) startDialogue(npc, conversation = conversation) else startDialogue(conversation)
    }

    /* The wanderer */

    private suspend fun ProtectedAccess.talkWanderer(npc: Npc) {
        when (state) {
            0 -> {
                if (!hasCat() || !player.isQuestComplete(GERTRUDES_CAT)) {
                    talk(npc, "Meeting the wanderer without having a cat with you")
                    return
                }
                val conds =
                    mapOf(
                        "If the player already has a full waterskin and a tinderbox:" to { hasSupplies() },
                        "If the player does not:" to { !hasSupplies() },
                    )
                talk(npc, "Meeting the wanderer while having a cat with you", conds, options = mapOf<String, suspend () -> Unit>("Yes." to { setStage(STARTED) }))
                if (state == STARTED && hasSupplies()) hypnotise(npc)
            }
            STARTED -> {
                val conds =
                    mapOf(
                        "If the player has a full waterskin and a tinderbox:" to { hasSupplies() },
                        "If the player does not have a full waterskin or a tinderbox:" to { !hasSupplies() },
                    )
                talk(npc, "Talking to the Wanderer, or using a full waterskin or tinderbox on her", conds)
                if (hasSupplies()) hypnotise(npc)
            }
            else -> startDialogue(npc) { chatNpc(angry, "Leave me be. I have a long journey ahead of me.") } // Authored (not Wiki).
        }
    }

    private suspend fun ProtectedAccess.hypnotise(npc: Npc) {
        talk(npc, "When the player has all the supplies")
        if (state != STARTED || !hasSupplies()) return
        invDel(inv, IlhObjs.waterskin)
        invDel(inv, IlhObjs.tinderbox)
        chooseJar()
        setJarMissing(true)
        setStage(HYPNOTISED)
        telejump(PYRAMID_OUTSIDE)
        delay(2)
        invAddOrDrop(objRepo, jar)
        talk(null, "City of the Dead")
        setStage(WOKEN)
    }

    /* The High Priest (town) */

    private suspend fun ProtectedAccess.talkHighPriest(npc: Npc) {
        when (state) {
            0,
            STARTED ->
                startDialogue(npc) {
                    chatNpc(neutral, "These are dark days for Sophanem, stranger. I have no time to talk.") // Authored (not Wiki).
                }
            in HYPNOTISED until TOKEN -> talk(npc, "Talking to the High Priest")
            TOKEN -> {
                val conds =
                    mapOf(
                        "If player does not have the token:" to { !carries(IlhObjs.token) },
                        "If the player has the token:" to { carries(IlhObjs.token) },
                    )
                val boxes =
                    mapOf<String, suspend () -> Boolean>(
                        "You hand the token to the High Priest." to {
                            invDel(inv, IlhObjs.token)
                            setStage(RETURN_JAR)
                            false
                        }
                    )
                talk(npc, "Talking to the High Priest after receiving the Sphinx's token", conds, boxes = boxes)
            }
            in RETURN_JAR until JAR_RETURNED -> {
                val boxes =
                    mapOf<String, suspend () -> Boolean>(
                        "The High Priest gives you a burial jar." to {
                            invAddOrDrop(objRepo, jar)
                            false
                        }
                    )
                talk(npc, "Talking to the High Priest after being told to return the jar", boxes = boxes)
            }
            JAR_RETURNED -> {
                setStage(PREPARATIONS)
                talk(npc, "Informing the High Priest of the jar's return")
            }
            in PREPARATIONS until CEREMONY ->
                talk(npc, "Talking to the High Priest after being asked to help with the ceremony")
            ICTHLARIN -> {
                talk(npc, "Speaking with the High Priest at the temple")
                if (state == ICTHLARIN) finishQuest()
            }
            // 16-24: the town High Priest is in the pyramid (the multinpc hides him).
            else -> highPriestAfter(npc)
        }
    }

    private suspend fun ProtectedAccess.highPriestAfter(npc: Npc) {
        startDialogue(npc) {
            chatNpc(happy, "Icthlarin's blessings upon you, adventurer. Klenter rests easy once more.") // Authored (not Wiki).
        }
    }

    private fun ProtectedAccess.finishQuest() {
        completeQuest(ICTHLARINS_LITTLE_HELPER) // Rewards come from the reward hook.
    }

    /* The High Priest (ceremony chamber) */

    private suspend fun ProtectedAccess.talkCeremonyPriest(npc: Npc) {
        when (state) {
            SAVED -> {
                val boxes =
                    mapOf<String, suspend () -> Boolean>(
                        "You give the holy symbol to the High Priest." to {
                            if (carries(IlhObjs.holy_symbol)) invDel(inv, IlhObjs.holy_symbol)
                            false
                        }
                    )
                talk(npc, "Talking to the High Priest after saving the ceremony", boxes = boxes)
                if (state == SAVED) setStage(THANKED)
            }
            THANKED ->
                startDialogue(npc) {
                    chatNpc(neutral, "We have a few things to finish here, but then we'll head back up into the city. Please join us there.")
                }
            else ->
                startDialogue(npc) { chatNpc(happy, "The tomb is consecrated once more. Thank you, adventurer.") } // Authored (not Wiki).
        }
    }

    /* The priest in the temple */

    private suspend fun ProtectedAccess.talkPriest(npc: Npc) {
        when (state) {
            0,
            STARTED ->
                startDialogue(npc) { chatNpc(neutral, "May Icthlarin guide your soul, traveller.") } // Authored (not Wiki).
            in HYPNOTISED until TOKEN -> talk(npc, "Talking to a priest in the temple")
            TOKEN -> talk(npc, "Talking to a priest after receiving the Sphinx's token")
            in RETURN_JAR until JAR_RETURNED -> talk(npc, "Talking to a priest in the temple after being told to return the jar")
            in JAR_RETURNED until SAVED -> talk(npc, "Talking to a priest after returning the jar")
            else -> talk(npc, "Talking to a priest in the temple after saving the ceremony")
        }
    }

    /* The Sphinx */

    private suspend fun ProtectedAccess.talkSphinx(npc: Npc) {
        when (state) {
            0,
            STARTED -> startDialogue(npc) { chatNpc(neutral, "A human. How very dull.") } // Authored (not Wiki).
            HYPNOTISED,
            WOKEN,
            FLASHBACK1 ->
                if (flag(SPHINX_MET)) {
                    talk(npc, "Talking to the Sphinx again")
                } else {
                    talk(npc, "Talking to the Sphinx")
                    if (hasCat()) setFlag(SPHINX_MET)
                }
            REMEMBERED -> riddle(npc)
            TOKEN -> {
                val conds = mapOf("If the player has lost the token:" to { !carries(IlhObjs.token) })
                val boxes = mapOf<String, suspend () -> Boolean>("The Sphinx gives you another token." to { giveToken() })
                talk(npc, "Talking to the Sphinx after receiving the Sphinx's token", conds, boxes = boxes)
            }
            else -> talk(npc, "Talking to the Sphinx after being told to return the jar")
        }
    }

    private fun ProtectedAccess.giveToken(): Boolean {
        if (!carries(IlhObjs.token)) invAddOrDrop(objRepo, IlhObjs.token)
        return false
    }

    private suspend fun ProtectedAccess.riddle(npc: Npc) {
        var answer = 0
        var confirmed = 0
        val conds = mapOf("If the player has not asked the Sphinx before:" to { !flag(SPHINX_ASKED) })
        val options =
            mapOf<String, suspend () -> Unit>(
                "7." to { answer = 7 },
                "9." to { answer = 9 },
                "12." to { answer = 12 },
                "14." to { answer = 14 },
                "Totally positive." to { confirmed = answer },
            )
        val boxes =
            mapOf<String, suspend () -> Boolean>(
                "Your cat abandons you for the Sphinx." to {
                    IlhObjs.cats.firstOrNull { carries(it) }?.let { invDel(inv, it) }
                    setFlag(CAT_STOLEN)
                    false
                }
            )
        talk(npc, "Asking the Sphinx for help", conds, options, boxes)
        if (hasCat() || confirmed != 0) setFlag(SPHINX_ASKED)
        if (confirmed == 0 || state != REMEMBERED) return
        val tokenBox =
            mapOf<String, suspend () -> Boolean>(
                "The Sphinx gives you a token." to {
                    setStage(TOKEN)
                    giveToken()
                }
            )
        talk(npc, "Being accused of robbing a grave after answering the Sphinx's riddle", boxes = tokenBox)
    }

    /* The embalmer */

    private suspend fun ProtectedAccess.talkEmbalmer(npc: Npc) {
        when {
            state < HYPNOTISED ->
                startDialogue(npc) { chatNpc(neutral, "I prepare the dead for their journey. I hope you won't need my services.") } // Authored (not Wiki).
            state < PREPARATIONS -> talk(npc, "Talking to the Embalmer")
            state >= CEREMONY -> talk(npc, "Talking to the Embalmer after aiding both him and the Carpenter")
            embalmerDone() -> talk(npc, "Talking to the Embalmer after handing in all the items and before aiding the Carpenter")
            else -> {
                var gave = false
                val handIn: suspend Dialogue.() -> Unit = {
                    // Authored lines (checker): verbatim Wiki boxes; the .dialogue predates them
                    if (!flag(GOT_SAP) && carries(IlhObjs.sap)) {
                        mesbox("You hand a bucket of sap to the embalmer.")
                        invDel(inv, IlhObjs.sap)
                        setFlag(GOT_SAP)
                        gave = true
                    }
                    if (!flag(GOT_SALT) && hasSalt()) {
                        mesbox("You hand some salt to the embalmer.")
                        invDel(inv, if (carries(IlhObjs.pile_of_salt)) IlhObjs.pile_of_salt else IlhObjs.bag_of_salt)
                        setFlag(GOT_SALT)
                        gave = true
                    }
                    if (!flag(GOT_LINEN) && carries(IlhObjs.linen)) {
                        mesbox("You hand a sheet of linen to the embalmer.")
                        invDel(inv, IlhObjs.linen)
                        setFlag(GOT_LINEN)
                        gave = true
                    }
                }
                val conds =
                    mapOf(
                        "If the player gave an item to the Embalmer:" to { gave },
                        "If the Embalmer now has all the items:" to { embalmerDone() },
                        "If the player gave an item but the Embalmer still needs more:" to { gave && !embalmerDone() },
                        "If the player did not have any items the Embalmer needs:" to { !gave },
                    )
                val section = if (flag(EMBALMER_MET)) "Talking to the Embalmer again" else "Aiding the Embalmer"
                setFlag(EMBALMER_MET)
                talk(npc, section, conds, actions = mapOf<String, suspend Dialogue.() -> Unit>("handin" to handIn))
            }
        }
    }

    private suspend fun ProtectedAccess.collectSaltWater() {
        if (!carries(IlhObjs.bucket)) {
            mes("You need a bucket to collect the water.") // Authored (not Wiki).
            return
        }
        invDel(inv, IlhObjs.bucket)
        invAdd(inv, IlhObjs.saltwater)
        mes("You fill the bucket with salt water.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.useSuntrap() {
        val conds =
            mapOf(
                "If the player does not have a bucket of saltwater:" to { !carries(IlhObjs.saltwater) },
                "If the player has a bucket of saltwater:" to { carries(IlhObjs.saltwater) },
            )
        val boxes =
            mapOf<String, suspend () -> Boolean>(
                "You pour the water into the suntrap and it quickly evaporates, leaving you with a pile of salt." to {
                    invDel(inv, IlhObjs.saltwater)
                    invAdd(inv, IlhObjs.bucket)
                    invAddOrDrop(objRepo, IlhObjs.pile_of_salt)
                    false
                }
            )
        talk(null, "Using the suntrap", conds, boxes = boxes)
    }

    private suspend fun ProtectedAccess.collectSap() {
        if (!carries(IlhObjs.bucket)) {
            mes("You need a bucket to catch the sap.") // Authored (not Wiki).
            return
        }
        invDel(inv, IlhObjs.bucket)
        invAdd(inv, IlhObjs.sap)
        talk(null, "Collecting tree sap")
    }

    /* Raetul (linen) */

    private suspend fun ProtectedAccess.talkRaetul(npc: Npc) {
        when {
            state in HYPNOTISED until PREPARATIONS -> talk(npc, "Talking to Raetul")
            state == PREPARATIONS && !flag(GOT_LINEN) && !carries(IlhObjs.linen) -> {
                val conds =
                    mapOf(
                        "If the player does not have 30 coins:" to { !carries(IlhObjs.coins, LINEN_PRICE) },
                        "If the player has 30 coins:" to { carries(IlhObjs.coins, LINEN_PRICE) },
                    )
                val boxes =
                    mapOf<String, suspend () -> Boolean>(
                        "The merchant takes your money and hands you a sheet of linen before you realise that a transaction has been agreed." to {
                            invDel(inv, IlhObjs.coins, LINEN_PRICE)
                            invAddOrDrop(objRepo, IlhObjs.linen)
                            false
                        }
                    )
                talk(npc, "Buying linen from Raetul", conds, boxes = boxes)
            }
            else -> startDialogue(npc) { chatNpc(happy, "It's hot and sunny, which is good enough for me. So can I help you with anything?") }
        }
    }

    /* The carpenter */

    private suspend fun ProtectedAccess.talkCarpenter(npc: Npc) {
        val boxes =
            mapOf<String, suspend () -> Boolean>(
                "You give the carpenter some willow logs." to {
                    invDel(inv, IlhObjs.willow_logs)
                    setFlag(LOGS_GIVEN)
                    false
                },
                "The carpenter gives you a holy symbol." to {
                    invAddOrDrop(objRepo, IlhObjs.holy_symbol)
                    if (state == PREPARATIONS) setStage(CEREMONY)
                    false
                },
            )
        val conds =
            mapOf(
                "If the player has willow logs:" to { carries(IlhObjs.willow_logs) },
                "If the player does not have willow logs:" to { !carries(IlhObjs.willow_logs) },
                "If the player still has the holy symbol:" to { carries(IlhObjs.holy_symbol) },
                "If the player lost the holy symbol:" to { !carries(IlhObjs.holy_symbol) },
            )
        when {
            state < HYPNOTISED ->
                startDialogue(npc) { chatNpc(neutral, "Good day. Willow is the wood for holy work, you know.") } // Authored (not Wiki).
            state < PREPARATIONS -> talk(npc, "Talking to the Carpenter")
            state in CEREMONY until THANKED -> talk(npc, "Talking to the Carpenter after aiding both him and the Embalmer", conds, boxes = boxes)
            state >= THANKED ->
                startDialogue(npc) { chatNpc(happy, "I hear the ceremony went well in the end. Good work.") } // Authored (not Wiki).
            !flag(CARPENTER_MET) -> {
                setFlag(CARPENTER_MET)
                talk(npc, "Aiding the Carpenter", conds, boxes = boxes)
            }
            !flag(LOGS_GIVEN) -> talk(npc, "Talking to the Carpenter again", conds, boxes = boxes)
            !embalmerDone() -> talk(npc, "Talking to the Carpenter after handing in the logs and before aiding the Embalmer")
            else -> talk(npc, "Talking to the Carpenter after handing in the logs and after aiding the Embalmer", conds, boxes = boxes)
        }
    }

    /* Klenter's Pyramid */

    private suspend fun ProtectedAccess.pyramidDoor() {
        when (state) {
            0,
            STARTED -> mes("The door won't budge.") // Authored (not Wiki).
            HYPNOTISED,
            WOKEN -> {
                talk(null, "Flashback 1: Touching the door of Klenter's pyramid")
                setStage(FLASHBACK1)
                telejump(PYRAMID_INSIDE)
            }
            FLASHBACK1 -> telejump(PYRAMID_INSIDE)
            REMEMBERED,
            TOKEN -> talk(null, "Trying to enter the pyramid again")
            in RETURN_JAR until CEREMONY -> {
                val conds = mapOf("If the player does not have the canopic jar:" to { state < JAR_RETURNED && !carries(jar) })
                val boxes =
                    mapOf<String, suspend () -> Boolean>(
                        "You notice an oddly familiar decorative jar lying nearby and pick it up." to {
                            invAddOrDrop(objRepo, jar)
                            false
                        }
                    )
                val section = if (state == RETURN_JAR) "Entering Klenter's pyramid" else "Entering the pyramid again after leaving"
                talk(null, section, conds, boxes = boxes)
                if (!hasCat()) return
                if (state == RETURN_JAR) setStage(IN_PYRAMID)
                telejump(PYRAMID_INSIDE)
            }
            in CEREMONY until ICTHLARIN -> {
                talk(null, "Entering Klenter's pyramid to attend the ceremony")
                if (hasCat()) telejump(PYRAMID_INSIDE)
            }
            else -> talk(null, "Trying to enter the pyramid after the quest")
        }
    }

    private suspend fun ProtectedAccess.climbLadder() {
        if (state == FLASHBACK1) {
            var leave = false
            talk(null, "Attempting to climb up the ladder during the flashback", actions = mapOf<String, suspend Dialogue.() -> Unit>("The flashback ends early" to { leave = true }))
            if (!leave) return
            setStage(WOKEN)
        }
        telejump(PYRAMID_OUTSIDE)
    }

    private suspend fun ProtectedAccess.jumpPit(pit: BoundLocInfo) {
        val north = player.coords.z > PIT_ROW
        if (state == FLASHBACK3 && north) {
            talk(null, "Attempting to jump over the pit")
            return
        }
        if (player.runEnergy < PIT_ENERGY) {
            talk(null, "Trying to jump the gap without enough run energy")
            return
        }
        player.runEnergy -= PIT_ENERGY
        val dest = CoordGrid(pit.coords.x, if (north) PIT_SOUTH_Z else PIT_NORTH_Z, pit.coords.level)
        telejump(dest)
        delay(1)
        when (state) {
            IN_PYRAMID -> {
                setStage(FLASHBACK2)
                setJarMissing(false)
                talk(null, "Flashback 2: Jumping over the pit")
            }
            JAR_TAKEN -> {
                setStage(PUT_BACK)
                talk(null, "Leaving through the western hallway")
            }
            CEREMONY -> {
                setStage(FLASHBACK3)
                if (!carries(IlhObjs.unholy_symbol)) invAddOrDrop(objRepo, IlhObjs.unholy_symbol)
                talk(null, "Flashback 3: Jumping over the pit after the ceremony has begun")
            }
        }
    }

    private suspend fun ProtectedAccess.westDoor(door: BoundLocInfo) {
        when (state) {
            FLASHBACK1 -> {
                talk(null, "Solving the puzzle")
                setStage(REMEMBERED)
                telejump(PYRAMID_OUTSIDE)
            }
            PUT_BACK -> {
                val entering = player.coords.z > door.coords.z
                passThroughWall(door)
                if (!entering || !carries(jar)) return
                val boxes =
                    mapOf<String, suspend () -> Boolean>(
                        "You return the burial jar." to {
                            invDel(inv, jar)
                            setJarMissing(false)
                            setStage(JAR_RETURNED)
                            false
                        }
                    )
                talk(null, "Returning the jar", boxes = boxes)
            }
            else -> passThroughWall(door)
        }
    }

    private suspend fun ProtectedAccess.takeJar(index: Int) {
        val mine = index == jarType
        when {
            state >= JAR_RETURNED -> talk(null, "Attempting to take a jar again")
            !mine || state !in FLASHBACK2..GUARDIAN_DEAD -> talk(null, "Attempting to take the wrong jar")
            state == FLASHBACK2 ->
                talk(null, "Attempting to take the correct jar", actions = mapOf<String, suspend Dialogue.() -> Unit>("(A ghostly apparition appears!)" to { spawnFighter(IlhNpcs.apparitions[jarType]) }))
            else -> {
                val boxes =
                    mapOf<String, suspend () -> Boolean>(
                        "You take the burial jar." to {
                            if (!carries(jar)) invAddOrDrop(objRepo, jar)
                            setJarMissing(true)
                            setStage(JAR_TAKEN)
                            false
                        }
                    )
                talk(null, "Taking the jar after defeating the apparition", boxes = boxes)
            }
        }
    }

    private suspend fun ProtectedAccess.hideSymbol() {
        if (state != FLASHBACK3) {
            mes("Nothing interesting happens.")
            return
        }
        invDel(inv, IlhObjs.unholy_symbol)
        setStage(SYMBOL_HIDDEN)
        talk(null, "Hiding the symbol in a sarcophagus")
    }

    private suspend fun ProtectedAccess.eastDoor(door: BoundLocInfo) {
        val entering = player.coords.z > door.coords.z
        passThroughWall(door)
        when {
            // Out of the chamber with the symbol hidden: flashback 3 ends (QH 18 "Leave the east
            // room"; Quick guide: "... Exit the room.", then "enter the eastern room again").
            !entering && state == SYMBOL_HIDDEN -> setStage(POSSESSED)
            entering && state == POSSESSED && fighters[player.uid.packed]?.isSlotAssigned != true -> {
                talk(null, "Opening the door to the eastern chamber")
                spawnFighter(IlhNpcs.possessed_priest)
            }
            entering && state == POSSESSED -> spawnFighter(IlhNpcs.possessed_priest)
            !entering && state == THANKED -> {
                talk(null, "Flashback 4: Leaving the ceremonial room")
                setStage(ICTHLARIN)
                telejump(PYRAMID_OUTSIDE)
            }
        }
    }

    /* Fights */

    private fun ProtectedAccess.spawnFighter(type: NpcType) {
        val existing = fighters[player.uid.packed]
        if (existing != null && existing.isSlotAssigned) {
            existing.opPlayer2(player, aiInteractions)
            return
        }
        val fighter = Npc(npcTypes[type], player.coords)
        npcRepo.add(fighter, FIGHT_TICKS)
        fighters[player.uid.packed] = fighter
        fighter.opPlayer2(player, aiInteractions)
    }

    private fun npcKilled(event: NpcKilledEvent) {
        val player = event.hero
        val id = event.npc.type.id
        when {
            id == npcTypes[IlhNpcs.possessed_priest].id -> {
                fighters.remove(player.uid.packed)
                if (player.questState(ICTHLARINS_LITTLE_HELPER) != POSSESSED) return
                player.setQuestState(ICTHLARINS_LITTLE_HELPER, SAVED)
                launcher.launch(player) { talk(null, "Defeating the posessed priest") }
            }
            IlhNpcs.apparitions.any { npcTypes[it].id == id } -> {
                fighters.remove(player.uid.packed)
                if (player.questState(ICTHLARINS_LITTLE_HELPER) == FLASHBACK2) {
                    player.setQuestState(ICTHLARINS_LITTLE_HELPER, GUARDIAN_DEAD)
                }
            }
        }
    }

    /** Hooks for this quest; "Otherwise:" is the fallback branch of a condition group. */
    private inner class IlhHooks(
        private val conds: Map<String, () -> Boolean>,
        private val options: Map<String, suspend () -> Unit>,
        private val boxes: Map<String, suspend () -> Boolean>,
        private val actions: Map<String, suspend Dialogue.() -> Unit>,
    ) : QuestDialogueHooks {
        override fun condition(text: String): Boolean = conds[text]?.invoke() ?: (text == OTHERWISE)

        override suspend fun Dialogue.onOption(label: String) {
            options[label]?.invoke()
        }

        override suspend fun Dialogue.onBox(text: String): Boolean = boxes[text]?.invoke() ?: false

        override suspend fun Dialogue.onAction(tag: String) {
            val shared = SHARED_MENUS[tag]
            if (shared != null) {
                QuestDialogueRunner(this@IlhHooks, speakers).run(this, dialogue.section(shared))
                return
            }
            actions[tag]?.invoke(this)
        }
    }

    companion object {
        /* Real OSRS values (RuneLite Quest Helper); 13 is never written. */
        const val STARTED = 1
        /** The hypnosis (until the wake-up lines end; the wanderer multi shows through 2). */
        private const val HYPNOTISED = 2
        /** Awake outside Klenter's Pyramid: QH 3 "touch the pyramid door". */
        private const val WOKEN = 3
        private const val FLASHBACK1 = 4
        private const val REMEMBERED = 5
        private const val TOKEN = 6
        private const val RETURN_JAR = 7
        private const val IN_PYRAMID = 8
        private const val FLASHBACK2 = 9
        private const val GUARDIAN_DEAD = 10
        private const val JAR_TAKEN = 11
        private const val PUT_BACK = 12
        private const val JAR_RETURNED = 14
        private const val PREPARATIONS = 15
        private const val CEREMONY = 16
        private const val FLASHBACK3 = 17
        private const val SYMBOL_HIDDEN = 18
        /** Flashback 3 over (left the east chamber): the ceremony, the possessed priest. */
        private const val POSSESSED = 19
        private const val SAVED = 23
        private const val THANKED = 24
        private const val ICTHLARIN = 25
        const val COMPLETE = 26

        /* ilh_progress: bits 0-1 the jar type, then flags */
        private const val JAR_MASK = 3
        private const val SPHINX_MET = 1 shl 2
        private const val SPHINX_ASKED = 1 shl 3
        private const val CAT_STOLEN = 1 shl 4
        private const val EMBALMER_MET = 1 shl 5
        private const val GOT_SALT = 1 shl 6
        private const val GOT_SAP = 1 shl 7
        private const val GOT_LINEN = 1 shl 8
        private const val CARPENTER_MET = 1 shl 9
        private const val LOGS_GIVEN = 1 shl 10

        private const val REWARD_THIEVING_XP = 4_500.0
        private const val REWARD_XP = 4_000.0
        private const val LINEN_PRICE = 30
        private const val PIT_ENERGY = constants.run_max_energy / 5
        private const val PIT_ROW = 9195
        private const val PIT_SOUTH_Z = 9193
        private const val PIT_NORTH_Z = 9197
        private const val FIGHT_TICKS = 500
        private const val OTHERWISE = "Otherwise:"

        private val SHARED_MENUS =
            mapOf("priest questions" to "High Priest's questions", "sphinx questions" to "Sphinx's questions")

        /** Outside Klenter's Pyramid's door (north face), where the wanderer's victim wakes. */
        private val PYRAMID_OUTSIDE = CoordGrid(3294, 2781, 0)
        /** Inside, by the entrance ladder. */
        private val PYRAMID_INSIDE = CoordGrid(3277, 9173, 0)
        /** Inside Sophanem's east wall, by the hole (the desert rock's other end). */
        private val SOPHANEM_HOLE = CoordGrid(3320, 2796, 0)

        val ICTHLARINS_LITTLE_HELPER =
            QuestDef(
                name = "Icthlarin's Little Helper",
                varbit = { IlhVarBits.quest },
                complete = COMPLETE,
                questPoints = 2,
                rewards =
                    listOf(
                        "4,500 Thieving XP",
                        "4,000 Agility XP",
                        "4,000 Woodcutting XP",
                        "Amulet of catspeak",
                        "Access to Sophanem",
                    ),
                scrollObj = { IlhObjs.catspeak },
                listRow = "quest_icthlarinslittlehelper",
            )
    }
}

internal object IlhNpcs : NpcReferences() {
    val wanderer = find("ics_little_multi_wanderer")
    val siamun = find("ics_little_linen2_nospots")
    val wanderer_vis = find("ics_little_redheadlady")
    val high_priest_town = find("ics_little_hipriest_town")
    val high_priest_vis = find("ics_little_hipriest_vis")
    val high_priest_ceremony = find("ics_little_hipriest_ceremony")
    val priest = find("ics_little_priest")
    val sphinx = find("ics_little_sphinx")
    val embalmer = find("ics_little_embalmer_nospots")
    val carpenter = find("ics_little_carpenter")
    val raetul = find("ics_little_linen1_2op")
    val possessed_priest = find("ics_little_possessedpriest")
    val possessed_vis = find("ics_little_priest_ceremony_possessed")
    val klenter = find("ics_little_spectre_vis")
    val amascut = find("ics_little_devourer_ceremony")
    val icthlarin = find("ics_little_ic")
    val cat = find("ics_little_cat_visible")

    /** By jar type: Het (liver), Apmeken (intestines), Scabaras (stomach), Crondis (lungs). */
    val apparitions =
        listOf(
            find("ics_little_het"),
            find("ics_little_apmeken"),
            find("ics_little_scabaras"),
            find("ics_little_crondis"),
        )
}

internal object IlhLocs : LocReferences() {
    val tent_flap = find("icthalarins_tent_door")
    val desert_rock = find("icthal_entrance_open")
    val pyramid_door = find("icthalarins_temple_door")
    val ladder = find("ics_ladder")
    val pit_to = find("ics_little_pit_to")
    val pit_from = find("ics_little_pit_from")
    val west_door = find("icthalarins_ancient_temple_door_1")
    val east_door = find("icthalarins_ancient_temple_door_2")
    val sarcophagus = find("ics_sarcophigi_door_2_op")
    val ceremony_table = find("ics_ceremtable")
    val salt_lake = find("icthalarins_waters_edge")
    val suntrap = find("icthalarins_suntrap_centre")

    /** The jar room's visible jars, by jar type (see [IlhNpcs.apparitions]). */
    val jars =
        listOf(
            find("ics_little_pot_liver"),
            find("ics_little_pot_intestines"),
            find("ics_little_pot_stomach"),
            find("ics_little_pot_lungs"),
        )

    /** Trees a knife takes sap from (regular trees and evergreens). */
    val sap_trees =
        listOf(find("tree"), find("tree2"), find("tree3"), find("evergreen"), find("evergreen_large"))
}

internal object IlhObjs : ObjReferences() {
    val tinderbox = find("tinderbox")
    val waterskin = find("water_skin4")
    val knife = find("knife")
    val bucket = find("bucket_empty")
    val saltwater = find("ics_little_saltwaterbucket")
    val pile_of_salt = find("ics_little_pileofsalt")
    val bag_of_salt = find("slayer_bag_of_salt")
    val sap = find("ics_little_sap_bucket")
    val linen = find("ics_little_linen")
    val willow_logs = find("willow_logs")
    val holy_symbol = find("ics_little_holy_symbol")
    val unholy_symbol = find("ics_little_unholy_symbol")
    val token = find("ics_little_sphinxstatue")
    val catspeak = find("ics_little_amulet_of_catspeak")
    val ghostspeak = find("amulet_of_ghostspeak")
    val coins = find("coins")

    /** By jar type (see [IlhNpcs.apparitions]). */
    val jars =
        listOf(
            find("ics_little_canopic_jar_liver"),
            find("ics_little_canopic_jar_intestines"),
            find("ics_little_canopic_jar_stomach"),
            find("ics_little_canopic_jar_lungs"),
        )

    /** Cats the Wiki accepts: kittens, cats, overgrown cats and hellcats. */
    val cats =
        listOf(
            find("kittenobject"),
            find("kittenobject_light"),
            find("kittenobject_brown"),
            find("kittenobject_black"),
            find("kittenobject_browngrey"),
            find("kittenobject_bluegrey"),
            find("kittenobject_hell"),
            find("growncatobject"),
            find("growncatobject_light"),
            find("growncatobject_brown"),
            find("growncatobject_black"),
            find("growncatobject_browngrey"),
            find("growncatobject_bluegrey"),
            find("growncatobject_hell"),
            find("overgrowncatobject"),
            find("overgrowncatobject_light"),
            find("overgrowncatobject_brown"),
            find("overgrowncatobject_black"),
            find("overgrowncatobject_browngrey"),
            find("overgrowncatobject_bluegrey"),
            find("overgrowncatobject_hell"),
        )
}

internal object IlhVarBits : VarBitReferences() {
    val quest = find("ics_little_var")

    /** The jar room's jars (1 hides one), by jar type (see [IlhNpcs.apparitions]). */
    val pot_vis =
        listOf(
            find("ics_liverpot_vis"),
            find("ics_intestinespot_vis"),
            find("ics_stomachpot_vis"),
            find("ics_lungpot_vis"),
        )
}

internal object IlhVarps : VarpReferences() {
    /** Server varp (65809): the `ilh_progress` bits in [IcthlarinsLittleHelper.Companion]. */
    val progress = find("ilh_progress")
}

internal object IlhVarpBuilds : VarpBuilder() {
    init {
        build("ilh_progress")
    }
}
