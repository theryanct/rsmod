package org.rsmod.content.quests.animalmagnetism

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onIfModalButton
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.shops.ShopDirectory
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.ernest.ErnestTheChicken.Companion.ERNEST
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestBranch
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.ghostsahoy.GhostsAhoy.Companion.GHOSTS_AHOY
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.content.quests.restlessghost.RestlessGhost.Companion.RESTLESS_GHOST
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.isType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Animal Magnetism (OSRS Wiki). `anma_main` varbit, on the real OSRS values (RuneLite Quest Helper;
 * the cache's multinpcs show only these: Malcolm's amulet child from 80, the undead trees
 * choppable from 150, Ava's comfortable bed from 180; db end state 240):
 * - 10 Ava wants two undead chickens; 10-60 the ghost farm's quarrel (Malcolm and his living wife
 *   Alice, in turns from Malcolm: love, savings, bank accounts); 70 the old crone asked for a
 *   crone-made amulet, 73 she took Alice's hair, 76 got it, 80 Malcolm has it; 90 he catches the
 *   chickens (cutscene); 100 he sells undead chickens.
 * - 100 / 110 the first / second chicken to Ava (she wants a magnet); 120 the Witch asks for five
 *   iron bars, 130 trades them for her selected iron, 140 hammered into a bar magnet in the
 *   Rimmington mine; 150 magnet to Ava (50 Crafting xp; try the undead trees); 160 the mithril axe
 *   bounced off; 170 Turael asked; 180 his blessed axe (for a mithril axe and a holy symbol).
 * - 190 twigs delivered, 200 Ava's garbled research notes, 210 translated, 220 handed in (a
 *   pattern), 230 the container made (pattern, hard leather, polished buttons), 240 complete.
 *   Rewards: 1,000 Crafting, 1,000 Fletching, 1,000 Slayer and 2,500 Woodcutting xp, Ava's
 *   attractor (accumulator at 50 Ranged), 1 QP.
 *
 * Malcolm sells chickens for ecto-tokens (Ectofuntus, Prayer module); Ava's devices are her
 * generic shop; the research notes are translated on their orb interface. Not here: the
 * facing-north check in the mine (the server doesn't track facing). Turael's Talk-to is the Slayer
 * module's, so the blessed-axe swap starts from using a mithril axe or holy symbol on him.
 */
class AnimalMagnetism
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private val dialogue by lazy {
        QuestDialogue.load(AnimalMagnetism::class.java, "animal_magnetism")
    }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf("Malcolm" to AmNpcs.malcolm, "Alice" to AmNpcs.alice, "Ava" to AmNpcs.ava)
    }

    override fun ScriptContext.startup() {
        JournalStages.register(ANIMAL_MAGNETISM) { journalStep(it) }
        // The real ending and ::questcomplete both grant through this.
        QuestRewards.register(ANIMAL_MAGNETISM) {
            val ranged = statBase(stats.ranged) >= ACCUMULATOR_RANGED
            invAddOrDrop(objRepo, if (ranged) AmObjs.accumulator else AmObjs.attractor)
            statAdvance(stats.crafting, 1000.0 * xpMods.get(player, stats.crafting))
            statAdvance(stats.fletching, 1000.0 * xpMods.get(player, stats.fletching))
            statAdvance(stats.slayer, 1000.0 * xpMods.get(player, stats.slayer))
            statAdvance(stats.woodcutting, 2500.0 * xpMods.get(player, stats.woodcutting))
        }
        // Through QuestTalk: Dragon Slayer II's key piece talks to Ava too (one Talk-to per npc).
        with(QuestTalk) {
            // Animal Magnetism's entry until complete; after it the default still plays her post-quest talk.
            default(npcTypes, AmNpcs.ava, ANIMAL_MAGNETISM, wants = { state < COMPLETE }) { talkAva(it) }
        }
        // Ava's Trade op is her generic shop (generic-shops shops.tsv).
        onNpcOpLabel(npcTypes, AmNpcs.alice, "Talk-to") { talkAlice(it) }
        for (malcolm in AmNpcs.malcolms) {
            onNpcOpLabel(npcTypes, malcolm, "Talk-to") { talkMalcolm(it) }
            // Using a hand-in item on the npc runs the same conversation (OSRS takes it either way).
            for (handIn in listOf(AmObjs.crone_amulet, AmObjs.ecto_token)) {
                onOpNpcU(malcolm, handIn) { talkMalcolm(it.npc) }
            }
        }
        // The crone is shared with Ghosts Ahoy (QuestTalk menu while both want her).
        with(QuestTalk) {
            register(
                npcTypes,
                AmNpcs.crone,
                ANIMAL_MAGNETISM,
                wants = { state in CRONE_ASKED..AMULET_MADE },
            ) {
                talkCrone(it)
            }
        }
        onNpcOpLabel(npcTypes, AmNpcs.witch, "Talk-to") { talkWitch(it) }
        onOpNpcU(AmNpcs.witch, AmObjs.iron_bar) { talkWitch(it.npc) }
        onOpNpcU(AmNpcs.turael, AmObjs.mithril_axe) { askTurael(it.npc) }
        onOpNpcU(AmNpcs.turael, AmObjs.holy_symbol) { askTurael(it.npc) }
        onOpHeldU(AmObjs.hammer, AmObjs.selected_iron) { hammerIron() }
        onNpcOpLabel(npcTypes, AmNpcs.tree_choppable, "Chop") { chopTree() }
        onHeldOpLabel(objTypes, AmObjs.garbled_notes, "Translate") { translate() }
        for (i in 0 until ORBS) {
            onIfModalButton(AmComponents.orbs_on[i]) { toggleOrb(i) }
            onIfModalButton(AmComponents.orbs_off[i]) { toggleOrb(i) }
        }
        onOpHeldU(AmObjs.pattern, AmObjs.hard_leather) { makeContainer() }
        onOpHeldU(AmObjs.pattern, AmObjs.buttons) { makeContainer() }
        onOpHeldU(AmObjs.buttons, AmObjs.hard_leather) {
            runQuestSection(null, dialogue, NO_PATTERN)
        }
    }

    /**
     * The journal snapshot (journals/quest_animalmagnetism.journal step) within a stage, from the
     * item each step makes (the chickens bought, the magnet, the twigs); every other step is
     * pinned to its own OSRS value. `null`: the pinned stage.
     */
    private fun journalStep(player: Player): Int? {
        val carrying = { obj: ObjType -> obj in player.inv }
        val chickens =
            player.inv.indices.sumOf { slot -> player.inv[slot]?.takeIf { it.isType(AmObjs.chicken) }?.count ?: 0 }
        return when (player.questState(ANIMAL_MAGNETISM)) {
            CHICKENS -> if (chickens >= 2) 9 else 8
            IRON_GIVEN -> if (carrying(AmObjs.magnet)) 13 else 12
            BLESSED_AXE -> if (carrying(AmObjs.twigs)) 19 else 18
            else -> null
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(ANIMAL_MAGNETISM)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(ANIMAL_MAGNETISM, value)
    }

    private fun ProtectedAccess.chickens(): Int = invTotal(inv, AmObjs.chicken)

    private fun ProtectedAccess.meetsRequirements(): Boolean =
        player.isQuestComplete(ERNEST) &&
            player.isQuestComplete(RESTLESS_GHOST) &&
            player.isQuestComplete(PRIEST_IN_PERIL) &&
            statBase(stats.slayer) >= 18 &&
            statBase(stats.crafting) >= 19 &&
            statBase(stats.ranged) >= 30 &&
            statBase(stats.woodcutting) >= 35

    /* Ava */

    private suspend fun ProtectedAccess.talkAva(npc: Npc) {
        when {
            state == 0 && !meetsRequirements() ->
                runQuestSection(npc, dialogue, "Talking to Ava without meeting the requirements")
            state == 0 -> {
                var start = false
                val hooks = SimpleQuestHooks(options = mapOf("Yes." to { start = true }))
                runQuestSection(npc, dialogue, "Talking to Ava", hooks)
                if (start) setState(STARTED)
            }
            state < AMULET_GIVEN -> runQuestSection(npc, dialogue, "Talking to Ava again")
            // Malcolm hasn't caught them yet: none to hand over.
            state < CHICKENS ->
                runQuestSection(npc, dialogue, "Speaking to Ava without undead chickens")
            state == CHICKENS || state == ONE_CHICKEN -> handChickens(npc)
            state == MET_WITCH ->
                runQuestSection(npc, dialogue, "Talking to Ava before giving the iron bars to the Witch")
            state == BOTH_CHICKENS -> runQuestSection(npc, dialogue, AVA_BEFORE_WITCH)
            state == IRON_GIVEN && carries(AmObjs.magnet) -> {
                runQuestSection(npc, dialogue, "Handing the magnet to Ava")
                invDel(inv, AmObjs.magnet)
                statAdvance(stats.crafting, MAGNET_XP * xpMods.get(player, stats.crafting))
                setState(MAGNET_GIVEN)
            }
            state == IRON_GIVEN ->
                runQuestSection(npc, dialogue, "Talking to Ava before making the magnet")
            state == MAGNET_GIVEN ->
                runQuestSection(npc, dialogue, "Talking to Ava before chopping at undead trees")
            // The axe bounced off: Ava points to Turael (no state; QH 160 is Turael).
            state == TREE_TRIED -> runQuestSection(npc, dialogue, "Returning to Ava")
            state == ASKED_TURAEL -> runQuestSection(npc, dialogue, AVA_BEFORE_AXE)
            state == BLESSED_AXE && carries(AmObjs.twigs) -> {
                runQuestSection(npc, dialogue, "Delivering the twigs")
                invDel(inv, AmObjs.twigs)
                setState(TWIGS_GIVEN)
            }
            state == BLESSED_AXE -> runQuestSection(npc, dialogue, AVA_AFTER_AXE)
            // "Just ask me for a copy": the notes are a second talk (QH 190 -> 200).
            state == TWIGS_GIVEN -> {
                runQuestSection(npc, dialogue, "Talking to Ava again (2)")
                invAddOrDrop(objRepo, AmObjs.garbled_notes)
                setState(NOTES_HANDED)
            }
            state == NOTES_HANDED && !carries(AmObjs.garbled_notes) -> {
                runQuestSection(npc, dialogue, "Talking to Ava after losing the research notes")
                invAddOrDrop(objRepo, AmObjs.garbled_notes)
            }
            state == NOTES_HANDED -> runQuestSection(npc, dialogue, "Talking to Ava with the notes")
            state == TRANSLATED && carries(AmObjs.translated_notes) -> {
                runQuestSection(npc, dialogue, "Handing in the notes")
                invDel(inv, AmObjs.translated_notes)
                invAddOrDrop(objRepo, AmObjs.pattern)
                setState(NOTES_GIVEN)
            }
            state == TRANSLATED -> {
                runQuestSection(npc, dialogue, "Talking to Ava after losing the translated notes")
                if (!carries(AmObjs.garbled_notes)) invAddOrDrop(objRepo, AmObjs.garbled_notes)
            }
            state == NOTES_GIVEN && carries(AmObjs.pattern) ->
                runQuestSection(npc, dialogue, "Talking to Ava again with the pattern")
            state == NOTES_GIVEN -> {
                runQuestSection(npc, dialogue, "Talking to Ava after losing the pattern")
                invAddOrDrop(objRepo, AmObjs.pattern)
            }
            state == CONTAINER_MADE && carries(AmObjs.container) -> deliverContainer(npc)
            state == CONTAINER_MADE && carries(AmObjs.pattern) ->
                runQuestSection(npc, dialogue, "Talking to Ava after she gives you another pattern")
            state == CONTAINER_MADE -> {
                runQuestSection(npc, dialogue, CONTAINER_LOST)
                invAddOrDrop(objRepo, AmObjs.pattern)
            }
            state >= COMPLETE -> talkAvaAfter(npc)
            else -> runQuestSection(npc, dialogue, "Talking to Ava again (2)")
        }
    }

    private suspend fun ProtectedAccess.handChickens(npc: Npc) {
        val wielding = invTotal(worn, AmObjs.chicken) > 0
        val have = chickens()
        when {
            wielding -> {
                var give = false
                val hooks =
                    SimpleQuestHooks(
                        options = mapOf("You can take it; it smells anyway." to { give = true })
                    )
                runQuestSection(npc, dialogue, AVA_WIELDING, hooks)
                if (give) {
                    invDel(worn, AmObjs.chicken)
                    setState(if (state == CHICKENS) ONE_CHICKEN else BOTH_CHICKENS)
                }
            }
            have == 0 && state == CHICKENS ->
                runQuestSection(npc, dialogue, "Speaking to Ava without undead chickens")
            have == 0 -> runQuestSection(npc, dialogue, AVA_ANOTHER)
            state == CHICKENS && have == 1 -> {
                runQuestSection(npc, dialogue, "Speaking to Ava with one undead chicken")
                invDel(inv, AmObjs.chicken)
                setState(ONE_CHICKEN)
            }
            else -> {
                runQuestSection(npc, dialogue, "Handing over the second chicken to Ava")
                invDel(inv, AmObjs.chicken, if (state == CHICKENS) 2 else 1)
                setState(BOTH_CHICKENS)
            }
        }
    }

    /**
     * Transcript:Ava, standard dialogue (after the quest): devices, information or her shop. Locator
     * orbs (Dragon Slayer II), cannonballs (Pandemonium) and Dizana's quiver aren't offered. Her
     * Devices interface is a menu here: Ava's attractor for 999 coins (Wiki stock), or Ava's
     * accumulator for 75 steel arrows plus an attractor or 999 coins at 50 Ranged (Wiki Lumbridge
     * Diary; unboostable). Buying the accumulator is Lumbridge & Draynor Medium "Purchase an upgraded
     * device from Ava." The menu's lines and refusals are authored (not Wiki).
     */
    private suspend fun ProtectedAccess.talkAvaAfter(npc: Npc) {
        var pick = 0
        startDialogue(npc) {
            chatNpc(neutral, "Hello again. Are you after another device, or some information, or would you like to see my goods for sale?")
            pick =
                choice3(
                    "Devices, please.",
                    1,
                    "I'd like information, please.",
                    2,
                    "I'd like to see your stuff for sale, please.",
                    3,
                )
            when (pick) {
                1 -> chatPlayer(neutral, "Devices, please.")
                2 -> {
                    chatPlayer(neutral, "I'd like information, please.")
                    for (line in AVA_INFO) chatNpc(neutral, line)
                }
                else -> {
                    chatPlayer(neutral, "I'd like to see your stuff for sale, please.")
                    chatNpc(neutral, "Here's my shop.")
                }
            }
        }
        when (pick) {
            1 -> avaDevices(npc)
            3 -> ShopDirectory.open(this, AVA_SHOP)
        }
    }

    private suspend fun ProtectedAccess.avaDevices(npc: Npc) {
        val device =
            menu(
                "Ava's devices",
                hotkeys = true,
                choices = listOf("Ava's attractor (999 coins)", "Ava's accumulator (75 steel arrows and 999 coins or an attractor)"),
            )
        when (device) {
            0 -> {
                if (invTotal(inv, AmObjs.coins) < DEVICE_COINS) {
                    mes("You need 999 coins for Ava's attractor.")
                    return
                }
                invDel(inv, AmObjs.coins, DEVICE_COINS)
                invAddOrDrop(objRepo, AmObjs.attractor)
                startDialogue(npc) { objbox(AmObjs.attractor, "Ava gives you an attractor.") } // Authored (not Wiki).
            }
            1 -> {
                if (statBase(stats.ranged) < ACCUMULATOR_RANGED) {
                    mes("You need a Ranged level of 50 to use Ava's accumulator.")
                    return
                }
                val hasAttractor = invTotal(inv, AmObjs.attractor) > 0
                if (invTotal(inv, AmObjs.steel_arrow) < ACCUMULATOR_ARROWS || (!hasAttractor && invTotal(inv, AmObjs.coins) < DEVICE_COINS)) {
                    mes("You need 75 steel arrows and either Ava's attractor or 999 coins for Ava's accumulator.")
                    return
                }
                invDel(inv, AmObjs.steel_arrow, ACCUMULATOR_ARROWS)
                if (hasAttractor) invDel(inv, AmObjs.attractor) else invDel(inv, AmObjs.coins, DEVICE_COINS)
                invAddOrDrop(objRepo, AmObjs.accumulator)
                diaries.complete(player, DiaryTask.LumbAvaDevice)
                startDialogue(npc) { objbox(AmObjs.accumulator, "Ava gives you an accumulator.") } // Authored (not Wiki).
            }
        }
    }

    private suspend fun ProtectedAccess.deliverContainer(npc: Npc) {
        val ranged = statBase(stats.ranged) >= ACCUMULATOR_RANGED
        val hooks =
            SimpleQuestHooks(
                conditions = mapOf("If the player has level 50 Ranged:" to { ranged })
            )
        runQuestSection(npc, dialogue, "Delivering the container", hooks)
        invDel(inv, AmObjs.container)
        completeQuest(ANIMAL_MAGNETISM) // Rewards come from the reward hook.
    }

    /* The ghost farm */

    private suspend fun ProtectedAccess.talkAlice(npc: Npc) {
        val section =
            when (state) {
                // OSRS: her first talk only sends you to Malcolm (no stage); Malcolm is 10 -> 20.
                STARTED -> "Talking to Alice"
                LOVE_ANSWER -> "Talking to Alice again"
                SAVINGS -> "Talking to Alice again before talking to her husband again"
                SAVINGS_ANSWER -> "Talking to Alice (2)"
                BANKS -> "Talking to Alice again before talking to her husband again (2)"
                BANKS_ANSWER -> "Talking to Alice again (2)"
                CRONE_ASKED,
                CRONE_TALKED -> "Talking to Alice before obtaining the amulet"
                AMULET_MADE -> "Speaking to Alice"
                else -> "Speaking to Alice again"
            }
        runQuestSection(npc, dialogue, section)
        when (state) {
            LOVE_ANSWER -> setState(SAVINGS)
            SAVINGS_ANSWER -> setState(BANKS)
            BANKS_ANSWER -> setState(CRONE_ASKED)
        }
    }

    private suspend fun ProtectedAccess.talkMalcolm(npc: Npc) {
        if (invTotal(worn, AmObjs.ghostspeak) == 0 && invTotal(worn, AmObjs.ghostspeak_e) == 0) {
            startDialogue(npc) { chatNpc(sad, "Woo woo!") }
            return
        }
        when (state) {
            STARTED -> {
                runQuestSection(npc, dialogue, "Talking to Malcolm")
                setState(LOVE_ANSWER)
            }
            LOVE_ANSWER -> runQuestSection(npc, dialogue, MALCOLM_BEFORE_ALICE)
            SAVINGS -> {
                runQuestSection(npc, dialogue, "Talking to Malcolm (2)")
                setState(SAVINGS_ANSWER)
            }
            SAVINGS_ANSWER -> runQuestSection(npc, dialogue, MALCOLM_BEFORE_ALICE_AGAIN)
            BANKS -> {
                runQuestSection(npc, dialogue, "Talking to Malcolm again")
                setState(BANKS_ANSWER)
            }
            BANKS_ANSWER -> runQuestSection(npc, dialogue, MALCOLM_BEFORE_ALICE_AGAIN_2)
            CRONE_ASKED,
            CRONE_TALKED ->
                runQuestSection(npc, dialogue, "Talking to Malcolm before obtaining the amulet")
            AMULET_MADE -> {
                var give = false
                val has = carries(AmObjs.crone_amulet)
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player has the crone-made amulet:" to { has },
                                "If the player does not have the crone-made amulet:" to { !has },
                            ),
                        options =
                            mapOf(GIVE_AMULET to { give = true }),
                    )
                runQuestSection(npc, dialogue, "Speaking to Malcolm", hooks, speakers)
                if (give && has) {
                    invDel(inv, AmObjs.crone_amulet)
                    setState(AMULET_GIVEN)
                }
            }
            // The amulet on: he goes to catch the chickens (QH 80 and 90, the cutscene).
            AMULET_GIVEN -> {
                runQuestSection(npc, dialogue, "Speaking to Malcolm again")
                setState(CATCHING)
                catchChickens()
            }
            CATCHING -> catchChickens()
            0 -> startDialogue(npc) { chatNpc(neutral, "Talk to my wife and I'll think about it.") }
            else -> sellChickens(npc)
        }
    }

    /**
     * Malcolm's chicken chase (a cutscene in OSRS); its end lets him sell them (90 -> 100). Cut
     * short, it stays at 90 (QH's 90 is Talk to Malcolm again): the next talk runs the chase again.
     */
    private suspend fun ProtectedAccess.catchChickens() {
        runQuestSection(null, dialogue, "Catching the chicken", speakers = speakers)
        if (state == CATCHING) setState(CHICKENS)
    }

    private suspend fun ProtectedAccess.sellChickens(npc: Npc) {
        var want = 0
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf(
                        "Could I buy 1 chicken now?" to { want = 1 },
                        "Could I buy 2 chickens?" to { want = 2 },
                    )
            )
        runQuestSection(npc, dialogue, "Speaking to Malcolm after catching the chicken", hooks)
        if (want == 0) return
        if (invTotal(inv, AmObjs.ecto_token) < want * TOKEN_PRICE) {
            mes("You need ${want * TOKEN_PRICE} ecto-tokens. The Ectofuntus earns them.")
            return
        }
        invDel(inv, AmObjs.ecto_token, want * TOKEN_PRICE)
        invAddOrDrop(objRepo, AmObjs.chicken, want)
    }

    private suspend fun ProtectedAccess.talkCrone(npc: Npc) {
        val ghostspeak =
            carries(AmObjs.ghostspeak) || invTotal(worn, AmObjs.ghostspeak) > 0
        when {
            state < CRONE_ASKED || state > AMULET_MADE ->
                runQuestSection(npc, dialogue, CRONE_AFTER)
            state == AMULET_MADE && carries(AmObjs.crone_amulet) ->
                runQuestSection(npc, dialogue, CRONE_BEFORE_ALICE)
            // First talk: she takes Alice's hair and asks for a ghostspeak amulet and space (Wiki;
            // QH 70 -> 73, the crone talked to twice).
            state == CRONE_ASKED -> {
                val ahoyDone = player.isQuestComplete(GHOSTS_AHOY)
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf("If the player has completed Ghosts Ahoy:" to { ahoyDone })
                    )
                runQuestSection(npc, dialogue, "Speaking to the old crone", hooks)
                setState(CRONE_TALKED)
            }
            !ghostspeak ->
                runQuestSection(npc, dialogue, CRONE_NO_GHOSTSPEAK)
            inv.isFull() ->
                runQuestSection(npc, dialogue, "Speaking to the old crone without inventory space")
            else -> {
                val section =
                    if (state == AMULET_MADE) CRONE_LOST else "Speaking to the old crone again"
                runQuestSection(npc, dialogue, section)
                invAdd(inv, AmObjs.crone_amulet)
                setState(AMULET_MADE)
            }
        }
    }

    /* The witch, the magnet and the twigs */

    private suspend fun ProtectedAccess.talkWitch(npc: Npc) {
        val bars = invTotal(inv, AmObjs.iron_bar)
        when {
            // authored: fallback line, the Wiki transcript has none
            state < BOTH_CHICKENS -> startDialogue(npc) { chatNpc(neutral, "Shoo, I'm busy.") }
            // First chat (Wiki "Helpful Witch"): she asks for the 5 iron bars (QH 120 -> 130).
            state == BOTH_CHICKENS -> {
                runQuestSection(npc, dialogue, "Helpful Witch")
                setState(MET_WITCH)
            }
            state == MET_WITCH && bars == 0 ->
                runQuestSection(npc, dialogue, "Talking to the Witch again without iron bars")
            state == MET_WITCH && bars < IRON_BARS ->
                runQuestSection(npc, dialogue, "Talking to the Witch with less than five iron bars")
            state == MET_WITCH -> {
                runQuestSection(npc, dialogue, "Talking to the Witch again")
                invDel(inv, AmObjs.iron_bar, IRON_BARS)
                invAddOrDrop(objRepo, AmObjs.selected_iron)
                setState(IRON_GIVEN)
            }
            state == IRON_GIVEN && !carries(AmObjs.selected_iron) && !carries(AmObjs.magnet) -> {
                runQuestSection(npc, dialogue, WITCH_LOST_IRON)
                invAddOrDrop(objRepo, AmObjs.selected_iron)
            }
            state == IRON_GIVEN && carries(AmObjs.magnet) ->
                runQuestSection(npc, dialogue, "Talking to the Witch after creating the magnet")
            state == IRON_GIVEN ->
                runQuestSection(npc, dialogue, "Talking to the Witch before making the magnet")
            else ->
                runQuestSection(npc, dialogue, "Talking to the Witch after handing over the magnet")
        }
    }

    private suspend fun ProtectedAccess.hammerIron() {
        val c = player.coords
        if (c.level != 0 || c.x !in MINE_X || c.z !in MINE_Z) {
            runQuestSection(null, dialogue, HAMMER_WRONG_PLACE)
            return
        }
        runQuestSection(null, dialogue, "Using hammer on selected iron as intended")
        invDel(inv, AmObjs.selected_iron)
        invAdd(inv, AmObjs.magnet)
    }

    private suspend fun ProtectedAccess.askTurael(npc: Npc) {
        // Ava sends you to Turael once the mithril axe has bounced off (QH 160).
        if (state < TREE_TRIED) {
            mes("Turael has no use for that.")
            return
        }
        val axe = carries(AmObjs.mithril_axe)
        val symbol = carries(AmObjs.holy_symbol)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has both holy symbol and mithril axe:" to { axe && symbol },
                        "If the player only has a mithril axe:" to { axe && !symbol },
                        "If the player only has a holy symbol:" to { symbol && !axe },
                        "If the player has neither axe nor holy symbol:" to { !axe && !symbol },
                        "If the player has a blessed axe in their inventory:" to {
                            carries(AmObjs.blessed_axe)
                        },
                        "Otherwise:" to { !carries(AmObjs.blessed_axe) },
                        "If the player does not have a mithril axe:" to { !axe },
                    )
            )
        when {
            // The first ask only explains (Wiki: "talk to Turael again" for the axe; 160 -> 170).
            state == TREE_TRIED -> {
                runQuestBranch(npc, dialogue, "Turael", "I'm here about a quest.", hooks)
                setState(ASKED_TURAEL)
            }
            state == ASKED_TURAEL -> {
                runQuestBranch(npc, dialogue, TURAEL_AGAIN, TREES_AGAIN, hooks)
                if (axe && symbol) exchange()
            }
            carries(AmObjs.blessed_axe) || invTotal(worn, AmObjs.blessed_axe) > 0 ->
                mes("You already have Turael's blessed axe.")
            else -> {
                runQuestBranch(npc, dialogue, TURAEL_REPLACE, AXES_AGAIN, hooks)
                if (axe && symbol) exchange()
            }
        }
    }

    private fun ProtectedAccess.exchange() {
        invDel(inv, AmObjs.mithril_axe)
        invDel(inv, AmObjs.holy_symbol)
        invAdd(inv, AmObjs.blessed_axe)
        if (state == ASKED_TURAEL) setState(BLESSED_AXE)
    }

    private suspend fun ProtectedAccess.chopTree() {
        val blessed = carries(AmObjs.blessed_axe) || invTotal(worn, AmObjs.blessed_axe) > 0
        when {
            blessed && state >= BLESSED_AXE -> {
                if (random.of(1, CHOP_ODDS) != 1) {
                    runQuestSection(null, dialogue, "Failing to chop an undead tree")
                    return
                }
                runQuestSection(null, dialogue, "Successfully chopping an undead tree")
                invAddOrDrop(objRepo, AmObjs.twigs)
            }
            // The axe bounces off: report to Ava (QH 150 -> 160). The Wiki section is a mes only.
            carries(AmObjs.mithril_axe) -> {
                runQuestSection(null, dialogue, CHOP_MITHRIL)
                mes("The axe bounces off the undead wood. You should report this to Ava.")
                if (state == MAGNET_GIVEN) setState(TREE_TRIED)
            }
            else -> runQuestSection(null, dialogue, CHOP_NO_AXE)
        }
    }

    /* The notes and the container */

    /**
     * The notes interface (anma_rgb): nine orbs, all lit to start; clicking one toggles it. The
     * notes read clearly once only the 2nd, 5th and 9th are lit (OSRS Wiki quick guide); until then
     * the page shows one of six garbled symbols. Orb state is bits 1-9 of anma_progress (set =
     * unlit).
     */
    private suspend fun ProtectedAccess.translate() {
        runQuestSection(null, dialogue, "Reading the research notes")
        setOrbs(0)
        ifOpenMainModal(AmInterfaces.notes)
        // anma_rgb is an if1 interface (buttontype 1 orbs): the client sends If1Button, no
        // IF_SETEVENTS needed.
        refreshNotes()
    }

    private fun ProtectedAccess.orbs(): Int = (player.vars[AmVarps.progress] shr 1) and ORB_MASK

    private fun ProtectedAccess.setOrbs(unlit: Int) {
        val flags = (player.vars[AmVarps.progress] and ORB_MASK.shl(1).inv()) or (unlit shl 1)
        VarPlayerIntMapSetter.set(player, AmVarps.progress, flags)
    }

    private suspend fun ProtectedAccess.toggleOrb(index: Int) {
        if (!carries(AmObjs.garbled_notes)) {
            ifClose()
            return
        }
        setOrbs(orbs() xor (1 shl index))
        refreshNotes()
        if (orbs() != SOLVED_UNLIT) return
        delay(2)
        ifClose()
        invDel(inv, AmObjs.garbled_notes)
        invAdd(inv, AmObjs.translated_notes)
        if (state == NOTES_HANDED) setState(TRANSLATED)
        runQuestSection(null, dialogue, "Successfully translating the notes")
    }

    private fun ProtectedAccess.refreshNotes() {
        val unlit = orbs()
        for (i in 0 until ORBS) {
            val lit = unlit and (1 shl i) == 0
            ifSetHide(AmComponents.orbs_on[i], !lit)
            ifSetHide(AmComponents.orbs_off[i], lit)
        }
        val solved = unlit == SOLVED_UNLIT
        for (symbol in AmComponents.complete) ifSetHide(symbol, !solved)
        val garbled = (unlit * GARBLE_MIX).countOneBits() % AmComponents.garbled.size
        for ((i, symbol) in AmComponents.garbled.withIndex()) {
            ifSetHide(symbol, solved || i != garbled)
        }
    }

    private suspend fun ProtectedAccess.makeContainer() {
        when {
            !carries(AmObjs.hard_leather) ->
                runQuestSection(null, dialogue, NO_LEATHER)
            !carries(AmObjs.buttons) ->
                runQuestSection(null, dialogue, NO_BUTTONS)
            else -> {
                invDel(inv, AmObjs.pattern)
                invDel(inv, AmObjs.hard_leather)
                invDel(inv, AmObjs.buttons)
                invAdd(inv, AmObjs.container)
                if (state == NOTES_GIVEN) setState(CONTAINER_MADE)
                mes("You make a container for the undead chicken.")
            }
        }
    }

    companion object {
        /* The real OSRS values (RuneLite Quest Helper, the anma_main multinpcs). */
        const val STARTED = 10
        const val LOVE_ANSWER = 20
        const val SAVINGS = 30
        const val SAVINGS_ANSWER = 40
        const val BANKS = 50
        const val BANKS_ANSWER = 60
        const val CRONE_ASKED = 70
        /** The crone took Alice's hair: talk to her again for the amulet. */
        const val CRONE_TALKED = 73
        const val AMULET_MADE = 76
        /** Malcolm has the amulet: talk to him again (he goes to catch the chickens). */
        const val AMULET_GIVEN = 80
        /** Malcolm's chicken chase (the cutscene). */
        const val CATCHING = 90
        /** Malcolm sells undead chickens: two to Ava. */
        const val CHICKENS = 100
        const val ONE_CHICKEN = 110
        /** Both chickens given: talk to the Witch. */
        const val BOTH_CHICKENS = 120
        /** The Witch wants five iron bars. */
        const val MET_WITCH = 130
        /** The selected iron: hammer it in the Rimmington mine, the magnet to Ava. */
        const val IRON_GIVEN = 140
        /** The magnet given: try an undead tree with a mithril axe. */
        const val MAGNET_GIVEN = 150
        /** The axe bounced off: ask Turael. */
        const val TREE_TRIED = 160
        /** Turael explained: talk to him again with a mithril axe and a holy symbol. */
        const val ASKED_TURAEL = 170
        /** The blessed axe: undead twigs to Ava. */
        const val BLESSED_AXE = 180
        /** Twigs given: ask Ava for the research notes. */
        const val TWIGS_GIVEN = 190
        /** The garbled notes: translate them. */
        const val NOTES_HANDED = 200
        /** Translated: the notes to Ava. */
        const val TRANSLATED = 210
        /** The pattern: make the container. */
        const val NOTES_GIVEN = 220
        /** The container made: to Ava. */
        const val CONTAINER_MADE = 230
        const val COMPLETE = 240

        private const val ORBS = 9
        private const val ORB_MASK = (1 shl ORBS) - 1

        /** Every orb unlit except the 2nd, 5th and 9th. */
        private const val SOLVED_UNLIT = ORB_MASK xor ((1 shl 1) or (1 shl 4) or (1 shl 8))
        private const val GARBLE_MIX = 0x2F5
        private const val TOKEN_PRICE = 10
        private const val IRON_BARS = 5
        private const val MAGNET_XP = 50.0
        private const val ACCUMULATOR_RANGED = 50
        private const val ACCUMULATOR_ARROWS = 75
        private const val DEVICE_COINS = 999
        /** generic-shops shops.tsv title of anma_shop. */
        private const val AVA_SHOP = "Ava's Odds and Ends"
        private val AVA_INFO =
            listOf(
                "Just a few bits of information before you run away to persecute rock crabs or cows.",
                "Firstly, your new device won't work if you are wearing certain metallic chest armours.",
                "The magnetic attraction required for operation would cause feedback, so the device does not allow such incompatible item equip page.",
                "Secondly, although the device is calibrated to attract only arrow heads, there is a chance that other magnetically active items will be attracted.",
                "The arrow recovery function of the devices is slightly different and relies upon a harmonic bond between your arrows and the chicken's magnet. You'll thus only recover arrows which you have fired rather than those",
                "fired by nearby folks.",
                "You'll also need to move about if you want to collect arrows since the gathering of long-lost arrowheads can't work otherwise.",
                "Finally, the device will only work when worn. It automatically deactivates in other circumstances.",
                "I was worried about what would happen if you were to place it in a bank in its active state, so I've made sure it only works when it's on your back.",
            )
        private const val CHOP_ODDS = 3

        private val MINE_X = 2965..2992
        private val MINE_Z = 3228..3252

        private const val GIVE_AMULET = "Okay, you need it more than I do, I suppose."
        private const val NO_PATTERN =
            "Trying to combine buttons and leather without a pattern"
        private const val CRONE_AFTER =
            "Speaking to the old crone after delivering the amulet"
        private const val CRONE_NO_GHOSTSPEAK =
            "Speaking to the old crone without a ghostspeak amulet"
        private const val WITCH_LOST_IRON =
            "Talking to the Witch after losing the selected iron"
        private const val TREES_AGAIN =
            "Hello, I'm here about those trees again."
        private const val AXES_AGAIN =
            "I'm here about blessed axes again."
        private const val NO_LEATHER =
            "Trying to combine buttons with pattern without hard leather"
        private const val NO_BUTTONS =
            "Trying to combine hard leather with pattern without buttons"
        private const val AVA_BEFORE_WITCH = "Talking to Ava again before talking to the witch"
        private const val AVA_BEFORE_AXE = "Talking to Ava before obtaining a blessed axe"
        private const val AVA_AFTER_AXE = "Talking to Ava after obtaining a blessed axe"
        private const val AVA_WIELDING = "Speaking to Ava while wielding an undead chicken"
        private const val AVA_ANOTHER = "Speaking to Ava before giving her another chicken"
        private const val MALCOLM_BEFORE_ALICE = "Talking to Malcolm again before talking to Alice"
        private const val MALCOLM_BEFORE_ALICE_AGAIN_2 =
            "Talking to Malcolm again before talking to Alice again"
        private const val MALCOLM_BEFORE_ALICE_AGAIN =
            "Talking to Malcolm before talking to Alice again"
        private const val CRONE_BEFORE_ALICE =
            "Speaking to the old crone before delivering the amulet to Alice"
        private const val CRONE_LOST =
            "Speaking to the old crone after losing the ghostspeak amulet"
        private const val HAMMER_WRONG_PLACE =
            "Using hammer on selected iron without being in Rimmington mine"
        private const val CONTAINER_LOST =
            "Talking to Ava having lost the container (or having it in the bank)"
        private const val TURAEL_AGAIN = "Talking to Turael or Aya again"
        private const val TURAEL_REPLACE = "Asking for a replacement blessed axe"
        private const val CHOP_MITHRIL = "Trying to chop an undead tree with mithril axe or better"
        private const val CHOP_NO_AXE =
            "Trying to chop an undead tree without mithril axe or better " +
                "(or without carrying an axe)"

        val ANIMAL_MAGNETISM =
            QuestDef(
                name = "Animal Magnetism",
                varbit = { AmVarBits.main },
                complete = COMPLETE,
                questPoints = 1,
                rewards =
                    listOf(
                        "1,000 Crafting XP",
                        "1,000 Fletching XP",
                        "1,000 Slayer XP",
                        "2,500 Woodcutting XP",
                        "Ava's attractor or accumulator",
                    ),
                scrollObj = { AmObjs.attractor },
            )
    }
}

// Every cache ref Animal Magnetism uses (re-check after cache updates).

internal object AmNpcs : NpcReferences() {
    /* Child of the anma_assistant_multi. */
    val ava = find("anma_assistant")

    /* Alice is also the farm's Farming shop (Trade). */
    val alice = find("farming_shopkeeper_4")
    val malcolm = find("anma_ghost_farmer")

    /** Children of the anma_ghost_farmer_multi (amulet from state 80). */
    val malcolms = listOf(malcolm, find("anma_ghost_farmer_amulet"))
    val crone = find("ahoy_crone")
    val witch = find("anma_witch")
    val turael = find("slayer_master_1_tureal")

    /* The nasty_tree multinpc's choppable child (from state 150). */
    val tree_choppable = find("nasty_tree_choppable")
}

internal object AmObjs : ObjReferences() {
    val chicken = find("anma_chicken_sack_full")
    val ghostspeak = find("amulet_of_ghostspeak")
    val ghostspeak_e = find("amulet_of_ghostspeak_enchanted")
    val crone_amulet = find("amulet_of_humanspeak")
    val ecto_token = find("ectotoken")
    val iron_bar = find("iron_bar")
    val selected_iron = find("anma_iron_bar")
    val magnet = find("anma_magnet")
    val hammer = find("hammer")
    val mithril_axe = find("mithril_axe")
    val holy_symbol = find("blessedstar")
    val blessed_axe = find("anma_axe")
    val twigs = find("anma_wood")
    val garbled_notes = find("anma_garb_notes")
    val translated_notes = find("anma_trans_notes")
    val pattern = find("anma_pattern")
    val hard_leather = find("hard_leather")
    val buttons = find("anma_p_buttons")
    val container = find("anma_container")
    val attractor = find("anma_30_reward")
    val accumulator = find("anma_50_reward")
    val steel_arrow = find("steel_arrow")
    val coins = find("coins")
}

internal object AmInterfaces : InterfaceReferences() {
    val notes = find("anma_rgb")
}

internal object AmComponents : ComponentReferences() {
    val orbs_on = (1..9).map { find("anma_rgb:anma_buton_${it}_on") }
    val orbs_off = (1..9).map { find("anma_rgb:anma_buton_${it}_off") }
    val complete = listOf("a", "b", "c").map { find("anma_rgb:anma_complete_$it") }
    val garbled = (1..6).map { find("anma_rgb:anma_random_$it") }
}

internal object AmVarBits : VarBitReferences() {
    val main = find("anma_main")
}

internal object AmVarps : VarpReferences() {
    /**
     * Server varp (65783): bit 0 asked Turael about the trees; bits 1-9 unlit note orbs; bit 10
     * met the Witch; bit 11 the crone took Alice's hair.
     */
    val progress = find("anma_progress")
}

internal object AmVarpBuilds : VarpBuilder() {
    init {
        build("anma_progress")
    }
}
