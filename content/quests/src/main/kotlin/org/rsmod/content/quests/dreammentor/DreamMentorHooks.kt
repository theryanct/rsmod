package org.rsmod.content.quests.dreammentor

// HOOK-owned (one op handler per id; the spec binds none of these):
//   dream_cave_wall_entrance  Crawl-through (both ends of the passage to Cyrisus' cave)
//   dream_cyrisus_unconscious, dream_cyrisus_barely_conscious, dream_cyrisus_sitting, dream_cyrisus
//     Inspect (his status screen) and item-on-npc (feeding)

import jakarta.inject.Inject
import jakarta.inject.Provider
import org.rsmod.annotations.InternalApi
import jakarta.inject.Singleton
import java.util.WeakHashMap
import org.rsmod.api.combat.commons.player.combatPlayDefendAnim
import org.rsmod.api.combat.formulas.AccuracyFormulae
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.config.refs.stats
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.PlayerSkillXP
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.onApNpc1
import org.rsmod.api.script.onIfModalButton
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.inv.InvReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.launchWinScene
import org.rsmod.content.quests.framework.questTalk
import org.rsmod.content.quests.framework.blocks.SharedLocUse
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.blocks.ownerKey
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.framework.spec.QuestSpecHooks
import org.rsmod.content.quests.lunardiplomacy.LunarDiplomacy
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Dream Mentor's scenes. The anchor wires them in:
 * ```
 * with(dream) { bindScenes(DREAM_MENTOR) }
 * with(spec) { bind(DREAM_MENTOR, SPEC, DreamMentor::class.java, dream.hooks()) }
 * ```
 *
 * Stage 1, Cyrisus in the Lunar Isle mine (Wiki walkthrough, Quest Helper stages 0..16): feed him
 * (health), talk him round (spirit), then send the player to 'Bird's-Eye' Jack for his armour.
 * His three meters are 7-bit percents on varp dream_main: dream_health, dream_spirit and
 * dream_armament; his status screen (Inspect) is the cache's interface dream_cyrisus, which reads
 * them. His form follows the stage: a personal spawn ([TempSpawns]) made when the player crawls into
 * the cave (or logs in there) and swapped at each stage change. The spec runs his Talk-to openers.
 */
@Singleton
class DreamMentorHooks
@Inject
constructor(
    private val spawns: TempSpawns,
    private val objTypes: ObjTypeList,
    private val npcTypes: NpcTypeList,
    private val launcher: ProtectedAccessLauncher,
    private val fights: Provider<QuestBossFight>,
    private val accuracy: AccuracyFormulae,
    private val random: GameRandom,
    private val eventBus: EventBus,
    private val aiInteractions: AiPlayerInteractions,
) {
    private val dialogue: QuestDialogue by lazy { QuestDialogue.load(DreamMentorHooks::class.java, DIALOGUE) }
    private val lunarDialogue: QuestDialogue by lazy { QuestDialogue.load(LunarDiplomacy::class.java, LunarDiplomacy.SPEC) }

    private lateinit var quest: QuestDef

    /** The last two foods each player fed him. Transient: Wiki "logging out after each piece" resets it. */
    // transient: the Wiki says a relog clears it ("logging out after using each piece").
    private val recentFood = WeakHashMap<Player, ArrayDeque<Int>>()

    // transient: "Yes, let's go!" picked in this chat, for the rule's then; a logout before it ends drops the choice.
    private val enterChosen = WeakHashMap<Player, Any>()

    fun hooks(): QuestSpecHooks =
        QuestSpecHooks().apply {
            action(INSPECT) { inspect() }
            action(SPIRIT) { npc -> if (npc != null) spirit(npc) }
            action(GEAR) { npc -> if (npc != null) gearTalk(npc) }
            action(JACK_BANK) { jackChoice[player] = JackChoice.Bank }
            action(JACK_CYRISUS) { jackChoice[player] = JackChoice.Cyrisus }
            action(JACK_AFTER) { jackAfter() }
            action(VIAL) { npc -> giveVial(npc) }
            // "Yes, let's go!" only marks the choice; the rule's then enters once the chat (and that line) is over.
            // Marked with this chat's own script: a choice from a chat closed on its line never enters from a later one.
            action(ENTER_CHOSEN) { _ -> player.activeCoroutine?.let { chat -> enterChosen[player] = chat } }
            action(ENTER_DECLINED) { enterChosen.remove(player) }
            action(ENTER) { npc ->
                val chosen = enterChosen.remove(player)
                if (chosen != null && chosen === player.activeCoroutine && npc != null) enterDream(npc)
            }
            // Wiki Quest details: "Level 85 Combat".
            predicate(COMBAT_85) { PlayerSkillXP.calculateCombatLevel(it) >= 85 }
            // Dragon Slayer II makes the same potion (ds2 105, the Potion of Shared Dreaming).
            predicate(DS2_POTION) { it.questState(DRAGON_SLAYER_II) == DragonSlayerII.POTION }
        }

    @OptIn(InternalApi::class)
    fun ScriptContext.bindScenes(quest: QuestDef) {
        this@DreamMentorHooks.quest = quest
        // The Illusive still fights on the game's own melee.
        fights.get().start(this, "the_inadequacy", hooks = mapOf("shot" to ::shot))
        for (fear in listOf("the_everlasting", "the_untouchable")) fights.get().start(this, fear)
        // Wiki Quick guide: "You cannot use Prayer. You cannot use emergency teleports - the only way to
        // leave during the fight" is the lectern. No message is recorded, so the action does nothing.
        org.rsmod.api.player.area.AreaBlocks.register(
            org.rsmod.api.player.area.AreaBlocks.Block("Dream Mentor", teleport = true, prayer = true) { inArena(it.coords) }
        )
        onOpLoc1(DreamLocs.cave_wall_entrance) { crawl(it.loc.coords) }
        onPlayerLogin {
            // Back in the dream after a logout (Authored (not Wiki)): the fear you were fighting comes
            // back (the lectern's Leave is what restarts from the beginning); out of the fight, you wake up.
            if (inArena(player.coords)) {
                launcher.launchLenient(player) { if (player.questState(quest) == POTION) startFight(resume = true) else wakeUp() }
            }
            if (inCave(player.coords) || player.questState(quest) in RESTORED..POTION) showCyrisus(player)
        }
        onOpLoc2(DreamLocs.plinth) { leaveDreamPrompt() }
        // The Oneiromancer (shared with Lunar Diplomacy) when neither quest wants her: the Wiki's
        // "Talking to the Oneiromancer after the quest" (Lunar Diplomacy's), her everyday chat.
        with(QuestTalk) {
            default(npcTypes, DreamNpcs.oneiromancer) { runQuestSection(it, lunarDialogue, "Talking to the Oneiromancer after the quest") }
        }
        // Jack stands behind the Lunar Isle bank booths: talked to across them, like any banker.
        onApNpc1(DreamNpcs.jack_multi) { if (isWithinApRange(it.npc, 2)) questTalk(it.npc, DreamNpcs.jack) }
        with(SharedLocUse) {
            claim(DreamLocs.brazier, DreamObjs.tinderbox, "Dream Mentor", claims = { braziersTurn() }) { lightBrazier() }
        }
        for (form in DreamNpcs.cave_forms) {
            onOpNpc3(form) { inspect() }
            onOpNpcU(form) { feed(it.npc, it.objType, it.invSlot) }
        }
        onIfModalButton(DreamComponents.bank_layer) { withdraw(it.comsub) }
        onIfModalButton(DreamComponents.chest_layer) { deposit(it.comsub) }
        onOpHeld1(DreamObjs.chest) { lookInChest() }
    }

    // ------------------------------------------------------------------ the cave

    /**
     * The crawl between the mine and Cyrisus' cave: two wall entrances (cache map, 2335,10346 on
     * the mine side and 2341,10355 in the cave). Quest Helper: "Enter the cave entrance on the
     * north wall." The Wiki's cave is an instance; it is the static cave here (no instances).
     */
    private fun ProtectedAccess.crawl(entrance: CoordGrid) {
        val toCave = entrance.chebyshevDistance(MINE_ENTRANCE) <= 1
        telejump(if (toCave) CAVE_SIDE else MINE_SIDE)
        // Restored, he follows the player out ("I'll make my way there myself") to the Oneiromancer.
        if (!toCave && player.questState(quest) == RESTORED) player.setQuestState(quest, LEFT_CAVE)
        showCyrisus(player)
    }

    // Authored bounds (the Wiki gives none): the small cave east of the passage.
    private fun inCave(c: CoordGrid): Boolean = c.level == 2 && c.x in 2338..2354 && c.z in 10356..10368

    /** His form for the player's stage (Quest Helper: unconscious 0-4, barely conscious 10, sitting 12-14, standing 16-18). */
    private fun form(state: Int): NpcType? =
        when {
            state < AWAKE -> DreamNpcs.unconscious
            state < SITTING -> DreamNpcs.barely_conscious
            state < ARMAMENT -> DreamNpcs.sitting
            state < LEFT_CAVE -> DreamNpcs.cyrisus
            else -> null
        }

    /** Dressed for the player's style once his armament is full (cache: dream_cyrisus_melee / _caster / _ranger). */
    private fun formFor(player: Player): NpcType? {
        val state = player.questState(quest)
        if (state !in ARMAMENT until LEFT_CAVE || player.vars[DreamVarbits.armament] < FULL) return form(state)
        return when (player.vars[DreamVarbits.combattype]) {
            STYLE_MAGIC -> DreamNpcs.caster
            STYLE_RANGED -> DreamNpcs.ranger
            else -> DreamNpcs.melee
        }
    }

    private fun showCyrisus(player: Player) {
        val state = player.questState(quest)
        // Restored, he leaves the cave when the player does, by any route ("I'll make my way there myself").
        val outside = state in LEFT_CAVE..POTION || (state == RESTORED && !inCave(player.coords))
        val want = if (outside) outsideForm(player, state) else formFor(player)
        val at = if (state <= LEFT_CAVE) BY_ONEIROMANCER else if (outside) BY_BRAZIER else CYRISUS_AT
        if (!outside && !inCave(player.coords)) return spawns.despawn(player, CYRISUS_KEY)
        val live = spawns.active(player, CYRISUS_KEY)
        if (live != null && want != null && live.type.isType(want) && live.coords.chebyshevDistance(at) <= 8) return
        spawns.despawn(player, CYRISUS_KEY)
        if (want != null) spawns.spawn(player, CYRISUS_KEY, want, at, SPAWN_LIFETIME)
    }

    /**
     * Out of the cave, dressed (cache multinpcs on dream_cyris_multi): dream_cyrisus_outsidemulti
     * 1-3 by the Oneiromancer, dream_cyrisus_outsidebraziermulti 4-6 by the brazier, in the order
     * melee / caster / ranger.
     */
    private fun outsideForm(player: Player, state: Int): NpcType {
        val style = player.vars[DreamVarbits.combattype].coerceIn(STYLE_MELEE, STYLE_RANGED)
        val byOneiromancer = state <= LEFT_CAVE
        VarPlayerIntMapSetter.set(player, DreamVarbits.cyris_multi, if (byOneiromancer) style else style + 3)
        return if (byOneiromancer) DreamNpcs.outside else DreamNpcs.outside_brazier
    }

    /** The dream arena: Quest Helper's zone 1806,5135 .. 1840,5167 on level 2 (LD's dream is level 0). */
    private fun inArena(c: CoordGrid): Boolean = c.level == 2 && c.x in 1806..1840 && c.z in 5135..5167

    private fun ProtectedAccess.stage(state: Int) {
        player.setQuestState(quest, state)
        showCyrisus(player)
    }

    // ------------------------------------------------------------------ his status screen

    /** Wiki: "The following screen will show you the man's stats." (Inspect; also on starting.) */
    private fun ProtectedAccess.inspect() {
        if (player.questState(quest) < STARTED) return
        ifOpenMainModal(DreamInterfaces.cyrisus)
    }

    // ------------------------------------------------------------------ health: feeding

    /**
     * Any edible food (Wiki: "beverages other than wine and Guthix Rest will not work"), a type he
     * hasn't had in the last two pieces ("If you feed him a type you used recently, he will reject
     * it"). 20 pieces fill his health (Wiki), 5% each.
     */
    private suspend fun ProtectedAccess.feed(npc: Npc, obj: ObjType, slot: Int) {
        val state = player.questState(quest)
        if (state < STARTED || state > ARMAMENT) return mes("Nothing interesting happens.")
        val named = state >= NAMED
        if (!edible(obj)) return runQuestSection(npc, dialogue, "Using inedible items on him")
        if (player.vars[DreamVarbits.health] >= FULL) {
            return runQuestSection(npc, dialogue, "Using food on him after reaching food threshold")
        }
        val recent = recentFood.getOrPut(player) { ArrayDeque() }
        if (obj.id in recent) {
            val section =
                if (named) "Feeding him something he recently ate after learning his name"
                else "Feeding him something he recently ate"
            return runQuestSection(npc, dialogue, section)
        }
        invDel(inv, obj, count = 1, slot = slot)
        recent.addLast(obj.id)
        while (recent.size > 2) recent.removeFirst()
        set(DreamVarbits.health, (player.vars[DreamVarbits.health] + HEALTH_PER_FOOD).coerceAtMost(FULL))
        if (state == STARTED) stage(FEEDING)
        val section = if (named) "Using edible items on him after learning his name" else "Using edible items on him"
        val from = player.questState(quest)
        commitOnClose({ commitStage(from) }) {
            runQuestSection(npc, dialogue, section)
            advance(npc)
        }
    }

    private fun edible(objType: ObjType): Boolean {
        val obj = objTypes[objType]
        val ops = obj.iop.filterNotNull()
        if (ops.any { it.equals("Eat", ignoreCase = true) }) return true
        val drink = ops.any { it.equals("Drink", ignoreCase = true) }
        return drink && (obj.name.contains("wine", ignoreCase = true) || obj.name.startsWith("Guthix rest", ignoreCase = true))
    }

    // ------------------------------------------------------------------ spirit: talking

    /**
     * Talk-to from stage 10, after the spec's opener for the stage: the next of the transcript's 14
     * conversations (dream_spirit_ques, 4 bits, holds which). Wiki: "choose the most positive things
     * ... no dire consequences if you get it wrong", so a positive answer raises his spirit and the
     * others do nothing.
     */
    private suspend fun ProtectedAccess.spirit(npc: Npc) {
        val from = player.questState(quest)
        commitOnClose({ commitStage(from) }) {
            conversation(npc)
            advance(npc)
        }
    }

    /** One of the transcript's conversations: a menu of four openers, some with a follow-up menu. */
    private suspend fun ProtectedAccess.conversation(npc: Npc) {
        val sets = conversations()
        val index = player.vars[DreamVarbits.spirit_ques] % sets.size
        var positive = false
        val hooks =
            object : QuestDialogueHooks {
                override suspend fun Dialogue.onOption(label: String) {
                    if (label in POSITIVE) positive = true
                }
            }
        // Closed before it ends, nothing counts and the same conversation is offered again.
        startDialogue(npc) { QuestDialogueRunner(hooks).run(this, sets[index]) }
        set(DreamVarbits.spirit_ques, (index + 1) % sets.size)
        if (positive) {
            set(DreamVarbits.spirit, (player.vars[DreamVarbits.spirit] + SPIRIT_PER_ANSWER).coerceAtMost(FULL))
        }
    }

    private fun conversations(): List<List<Node>> = conversations(dialogue)

    // ------------------------------------------------------------------ armament: Jack and the chest

    /** Which of Jack's options the player picked this talk (the rule's `then` acts on it). */
    private enum class JackChoice { Bank, Cyrisus }

    // transient: one talk's menu choice, read by the same talk's `then` hook.
    private val jackChoice = WeakHashMap<Player, JackChoice>()

    /**
     * After 'Bird's-Eye' Jack's talk (Wiki transcript): "Using the bank" opens the player's bank;
     * "Cyrisus in the mine" hands over the chest the first time (or again if it was lost) and opens
     * Cyrisus' bank, as long as the player carries the chest.
     */
    private fun ProtectedAccess.jackAfter() {
        when (jackChoice.remove(player)) {
            JackChoice.Bank -> ifOpenMainSidePair(main = interfaces.bank_main, side = interfaces.bank_side)
            JackChoice.Cyrisus -> {
                if (player.questState(quest) != ARMAMENT) return
                val first = player.vars[DreamVarbits.banker_intro] == 0
                if (first && inv.freeSpace() == 0) return // "Ah, I would if you had any space."
                if (!owns(DreamObjs.chest)) {
                    if (inv.freeSpace() == 0) return
                    invAdd(inv, DreamObjs.chest)
                }
                if (first) set(DreamVarbits.banker_intro, 1)
                if (invTotal(inv, DreamObjs.chest) > 0) openArmour()
            }
            null -> {}
        }
    }

    private fun ProtectedAccess.owns(obj: ObjType): Boolean = invTotal(inv, obj) > 0 || invTotal(bank, obj) > 0

    /**
     * Cyrisus' bank (cache interface dream_armour): his 36-slot bank (inv dream_bank_inventory,
     * clientscript dream_bank_init) and the chest's five slots (dream_crate_inventory,
     * dream_chest_init: weapon, helm, body, legs, boots). The picks live in dream_arma_item1..5.
     */
    private fun ProtectedAccess.openArmour() {
        if (player.vars[DreamVarbits.combattype] == 0) set(DreamVarbits.combattype, style())
        val bankInv = inv(DreamInvs.bank)
        invClear(bankInv)
        for ((slot, stock) in BANK_STOCK.withIndex()) {
            if (stock != null) invAdd(bankInv, stock.first, count = stock.second, slot = slot)
        }
        fillCrate()
        ifOpenMainModal(DreamInterfaces.armour)
        invTransmit(bankInv)
        invTransmit(inv(DreamInvs.crate))
        ifSetEvents(DreamComponents.bank_layer, 0 until BANK_STOCK.size, IfEvent.Op1)
        ifSetEvents(DreamComponents.chest_layer, 0 until CHEST_SLOTS, IfEvent.Op1)
        runClientScript(BANK_INIT)
        runClientScript(CHEST_INIT)
    }

    private fun ProtectedAccess.fillCrate() {
        val crate = inv(DreamInvs.crate)
        invClear(crate)
        for (slot in 0 until CHEST_SLOTS) pick(slot)?.let { invAdd(crate, it, slot = slot) }
    }

    /** The armour picked for chest [slot], if any (dream_arma_item<n> = 1-based index into [ARMOUR]). */
    private fun ProtectedAccess.pick(slot: Int): ObjType? {
        val index = player.vars[DreamVarbits.picks[slot]]
        return ARMOUR[slot].getOrNull(index - 1)
    }

    private suspend fun ProtectedAccess.withdraw(bankSlot: Int) {
        val obj = BANK_STOCK.getOrNull(bankSlot)?.first ?: return
        val slot = ARMOUR.indexOfFirst { kinds -> kinds.any { it.id == obj.id } }
        if (slot < 0) {
            mesbox("Cyrisus isn't going to want to wear that!") // Wiki: "Withdrawing unequippable items"
            return
        }
        set(DreamVarbits.picks[slot], ARMOUR[slot].indexOfFirst { it.id == obj.id } + 1)
        fillCrate()
        runClientScript(CHEST_INIT)
    }

    private fun ProtectedAccess.deposit(slot: Int) {
        if (slot !in 0 until CHEST_SLOTS) return
        set(DreamVarbits.picks[slot], 0)
        fillCrate()
        runClientScript(CHEST_INIT)
    }

    /** The chest's Look-in: Wiki "Looking in the chest while it's empty"; otherwise its contents. */
    private suspend fun ProtectedAccess.lookInChest() {
        val items = (0 until CHEST_SLOTS).mapNotNull { pick(it) }
        if (items.isEmpty()) return runQuestSection(null, dialogue, "Looking in the chest while it's empty")
        mes("The chest holds: ${items.joinToString(", ") { ocName(it) }}.") // Authored (not Wiki).
    }

    /** Wiki: the set "for players with combat level determined by melee / ranged / magic skills". */
    private fun ProtectedAccess.style(): Int {
        val melee = statBase(stats.attack) + statBase(stats.strength)
        val ranged = statBase(stats.ranged) * 3 / 2
        val magic = statBase(stats.magic) * 3 / 2
        return when {
            ranged > melee && ranged >= magic -> STYLE_RANGED
            magic > melee && magic > ranged -> STYLE_MAGIC
            else -> STYLE_MELEE
        }
    }

    private fun ProtectedAccess.wrongSlots(): List<Int> {
        val want = CORRECT.getValue(player.vars[DreamVarbits.combattype].coerceAtLeast(STYLE_MELEE))
        return (0 until CHEST_SLOTS).filter { slot -> pick(slot)?.let { it.id != want[slot].id } ?: true }
    }

    /**
     * Talk-to at stage 16 (transcript "Talking to Cyrisus again" / "Bringing him gear in person"):
     * the armament (his verdict on the chest, slot by slot) or another spirit conversation.
     */
    private suspend fun ProtectedAccess.gearTalk(npc: Npc) {
        val withChest = invTotal(inv, DreamObjs.chest) > 0 && player.vars[DreamVarbits.armament] < FULL
        val section = if (withChest) "Bringing him gear in person" else "Talking to Cyrisus again"
        var raiseSpirit = false
        // The section's menu, with "Try and raise his Spirit" emptied (the conversation follows the
        // dialogue) and, with the chest, the armament branch ending in his verdict.
        val nodes =
            dialogue.section(section).mapNotNull { node ->
                when (node) {
                    is Node.Action -> null // the transcript's editor note ("Dialogue varies ...")
                    is Node.Select ->
                        Node.Select(node.title).also { menu ->
                            for (option in node.children.filterIsInstance<Node.Option>()) {
                                menu.children +=
                                    when {
                                        option.label == "Try and raise his Spirit" -> Node.Option(option.label)
                                        withChest && option.label == "Talk about the Armament" ->
                                            Node.Option(option.label).also { it.children += verdict(option) }
                                        else -> option
                                    }
                            }
                        }
                    else -> node
                }
            }
        val hooks =
            object : QuestDialogueHooks {
                override suspend fun Dialogue.onOption(label: String) {
                    if (label == "Try and raise his Spirit") raiseSpirit = true
                }
            }
        startDialogue(npc) { QuestDialogueRunner(hooks).run(this, nodes) }
        if (withChest && wrongSlots().isEmpty() && player.vars[DreamVarbits.armament] < FULL && !raiseSpirit) {
            invDel(inv, DreamObjs.chest)
            for (slot in 0 until CHEST_SLOTS) set(DreamVarbits.picks[slot], 0)
            set(DreamVarbits.armament, FULL)
            showCyrisus(player)
        }
        if (raiseSpirit) {
            val opener = if (player.vars[DreamVarbits.armament] >= FULL) "Checkpoint reached (3)" else "Checkpoint reached (2)"
            runQuestSection(npc, dialogue, opener)
            conversation(npc)
        }
        advance(npc)
    }

    /**
     * The transcript's "Talk about the Armament" branch with the right ending: his try-on, then
     * either "Perfect!" or one complaint per wrong slot (the transcript lists all five; he names
     * only what's wrong).
     */
    private fun ProtectedAccess.verdict(option: Node.Option): List<Node> {
        val wrong = wrongSlots()
        val conds = option.children.filterIsInstance<Node.Cond>()
        val intro = option.children.takeWhile { it !is Node.Cond }
        if (wrong.isEmpty()) {
            // Up to his try-on ("Hmmm...."), then the all-correct branch.
            // (the branch repeats his "Hmmm...." at its start, so stop before the intro's one).
            val tryOn = intro.take(intro.indexOfFirst { it is Node.Line && it.text.startsWith("I've put the clothes back") } - 1)
            return tryOn + conds.first { it.text.startsWith("If the items are all correct") }.children
        }
        val complaints = conds.first { it.text.startsWith("If he doesn't like") }.children.filterIsInstance<Node.Line>()
        // Complaint order in the transcript: headgear, body, legs, footwear, weapon.
        val order = listOf(SLOT_HELM, SLOT_BODY, SLOT_LEGS, SLOT_BOOTS, SLOT_WEAPON)
        return intro + order.withIndex().filter { (_, slot) -> slot in wrong }.mapNotNull { (i, _) -> complaints.getOrNull(i) }
    }

    /**
     * NPC Contact (Lunar spellbook) on Cyrisus: the entry point for the spell (skilling's), Wiki
     * "The easiest way to check is using ... Astral Contact, to ask Cyrisus whether you chose right".
     * Without the chest: "Astral Contacting Cyrisus"; with it, he answers item by item.
     */
    suspend fun ProtectedAccess.contactCyrisus() {
        if (player.questState(quest) != ARMAMENT) return
        if (invTotal(inv, DreamObjs.chest) == 0 || (0 until CHEST_SLOTS).none { pick(it) != null }) {
            return runQuestSection(null, dialogue, "Astral Contacting Cyrisus")
        }
        val wrong = wrongSlots()
        val right = dialogue.section("Showing him the correct gear through NPC Contract").filterIsInstance<Node.Line>()
        val mixed = dialogue.section("Showing him gear through Astral Contact").filterIsInstance<Node.Line>()
        val intro = right.take(right.indexOfFirst { it.speaker == "Player" && it.text == "There is..." } + 1)
        val nodes = ArrayList<Node>(intro)
        // Each slot's answer, in the transcript's order (helm, body, legs, boots, weapon): its "right"
        // line from the all-correct contact, its "wrong" line from the mixed one.
        val order = listOf(SLOT_HELM, SLOT_BODY, SLOT_LEGS, SLOT_BOOTS, SLOT_WEAPON)
        for ((i, slot) in order.withIndex()) {
            val obj = pick(slot) ?: continue
            nodes += Node.Line("Player", ocName(obj))
            val answer =
                when {
                    slot !in wrong -> right.getOrNull(intro.size + i * 2 + 1)?.text
                    // The mixed contact has no wrong boots (its ranger boots were right).
                    slot == SLOT_BOOTS -> "I don't think those will do." // Authored (not Wiki).
                    else -> mixed.getOrNull(intro.size + i * 2 + 1)?.text
                } ?: continue
            nodes += Node.Line("Cyrisus", answer)
        }
        nodes += right.last { it.speaker == "Player" }
        startDialogue { QuestDialogueRunner(object : QuestDialogueHooks {}, mapOf("Cyrisus" to DreamNpcs.cyrisus)).run(this, nodes) }
    }

    // ------------------------------------------------------------------ the Oneiromancer and the potion

    /**
     * "Cyrisus." in her menu: at 20 the transcript's "I shall give you a vial" (stage 24, Cyrisus
     * moves to the brazier); later, a replacement for a lost vial or potion ("Now that wasn't
     * difficult, was it?"). The vial and the stage go together: no space, neither. After the first
     * dream there's no need ("a little potion left in the bottle").
     */
    private fun ProtectedAccess.giveVial(npc: Npc?) {
        val state = player.questState(quest)
        // "Cyrisus." after conquering his fears: the transcript's ending, then the quest completes
        // (rewards from the spec). A full inventory gets his "clear some inventory space" branch only.
        if (state == CONQUERED) {
            if (inv.freeSpace() == 0) return
            spawns.despawn(player, CYRISUS_KEY)
            completeQuest(quest)
            return
        }
        if (state !in RESTORED..POTION) return
        val again = state >= MAKING
        if (again && player.vars[DreamVarbits.cutscene_seen] != 0) return
        if (again && DreamObjs.vials.any { invTotal(inv, it) > 0 || invTotal(bank, it) > 0 }) return
        if (inv.freeSpace() == 0) {
            // The first vial's talk has no full-inventory branch (the replacement's has its own line).
            if (!again) mes("You don't have enough inventory space.") // Authored (not Wiki).
            return
        }
        invAdd(inv, DreamObjs.vial_empty)
        player.setQuestState(quest, POTION)
        if (!again) {
            // The brazier is shared with Lunar Diplomacy's dream: DM starts it unlit (the player lights it).
            set(DreamVarbits.brazier_lit, 0)
            showCyrisus(player)
        }
    }

    /** The ceremonial brazier is DM's to light from the potion stage until it's lit (Lunar Diplomacy claims it at LD 160). */
    private fun ProtectedAccess.braziersTurn(): Boolean =
        player.questState(quest) in MAKING..POTION && player.vars[DreamVarbits.brazier_lit] == 0

    private fun ProtectedAccess.lightBrazier() {
        set(DreamVarbits.brazier_lit, 1)
        mes("You light the brazier.") // Authored (not Wiki).
    }

    /** "Yes, let's go!": the brazier must be lit (Cyrisus: "light the brazier with a tinderbox first"). */
    private suspend fun ProtectedAccess.enterDream(npc: Npc) {
        if (player.vars[DreamVarbits.brazier_lit] == 0) {
            return runQuestSection(npc, dialogue, "Trying to re-enter with the brazier unlit")
        }
        val seen = player.vars[DreamVarbits.cutscene_seen] != 0
        if (!seen) {
            // The first entry uses the potion; after that "there is a little potion left in the bottle".
            if (invTotal(inv, DreamObjs.vial_full) == 0) return
            invDel(inv, DreamObjs.vial_full, count = 1)
            if (player.questState(quest) == MAKING) player.setQuestState(quest, POTION) // an old save: the fight counts at 24
        }
        telejump(ARENA_ENTRY)
        // The first entry's scene (Transcript "Cyrisus' Courage", 20 lines) shows the Inadequacy ("This huge creature")
        // but marks no fight in it: he attacks once it ends. Attacking through it, he killed a 99 Hitpoints player
        // before the scene was over (strict run 52148031609 step 104).
        val cyrisus = startFight(attack = seen)
        if (!seen) {
            set(DreamVarbits.cutscene_seen, 1)
            // No hold on his hunt for the scene: it can't reach the player. His hunt (aggressive_npcs.tsv, constant_melee)
            // has his type's range, 5 (the server-only opcode isn't in the cache: the engine default), counted from his SW
            // tile. He wanders at most 5 from FEAR_POST (z 5150), so never north of z 5155, and the player stands at the
            // entry (z 5163) through the scene: 8 tiles at the least. A step away is a click, which ends the scene (the
            // finally). The exact scene test, with his live hunt, goes red if that ever changes. The hit it once saw came
            // after the scene, under the player's "Yes, let's go!" that the option used to show last (now the rule's then).
            val fear = spawns.active(player, FEAR_KEY)
            try {
                runQuestSection(cyrisus, dialogue, "Cyrisus' Courage", speakers = mapOf("Cyrisus" to battleForm()))
            } finally {
                // A scene cut short (a walk click, a close) ends the script here too: his hunt alone doesn't start him
                // (probe 52167564551: no attack in 12 ticks), so his attack starts here either way. Gone at a logout
                // (TempSpawns), he is not found and nothing starts. Only the same live spawn, at a player still in the
                // world, in the arena and alive: a logout, a death or the lectern's Leave starts nothing.
                val still = spawns.active(player, FEAR_KEY)
                if (still != null && still === fear && still.isSlotAssigned && player.isSlotAssigned && inArena(player.coords) && player.hitpoints > 0) {
                    still.opPlayer2(player, aiInteractions)
                }
            }
        }
        cyrisus?.say(courageLine(3)) // "Fight to give me courage."
    }

    // ------------------------------------------------------------------ the dream (stage 4)

    /**
     * Quest Helper / Wiki: four of his fears in turn, The Inadequacy, The Everlasting, The
     * Untouchable and The Illusive, each spawned as the last dies (personal spawns, so the arena is
     * per player like the Wiki's instance). Cyrisus fights at your side in his chosen style.
     */
    private fun ProtectedAccess.startFight(resume: Boolean = false, attack: Boolean = true): Npc? {
        val from = if (resume) currentFear[player.ownerKey] ?: 0 else 0
        endFight(player)
        spawnFear(player, from, attack)
        return spawns.spawn(player, ALLY_KEY, battleForm(), ALLY_POST, SPAWN_LIFETIME)
    }

    private fun ProtectedAccess.battleForm(): NpcType =
        when (player.vars[DreamVarbits.combattype]) {
            STYLE_MAGIC -> DreamNpcs.battle_caster
            STYLE_RANGED -> DreamNpcs.battle_ranger
            else -> DreamNpcs.battle_melee
        }

    /** The Inadequacy's ranged attack: by his Wiki page it "uses its attack stat to determine its ranged accuracy". */
    private fun shot(npc: Npc, target: Player) {
        val landed = accuracy.rollRangedMeleeAccuracy(npc, target, random)
        val hit = target.queueHit(npc, SHOT_DELAY, HitType.Ranged, if (landed) random.of(0..SHOT_MAX) else 0)
        target.combatPlayDefendAnim(objTypes)
        eventBus.publish(NpcAttackHitEvent(npc, target, HitType.Ranged, hit.damage, landed))
    }

    /** Which fear each player is on (transient: a server restart starts the fight over). */
    // transient: the fight is in-memory; a server restart sends you back to the first fear.
    private val currentFear = java.util.concurrent.ConcurrentHashMap<Long, Int>()

    private fun spawnFear(player: Player, i: Int, attack: Boolean = true) {
        currentFear[player.ownerKey] = i
        val fear = spawns.spawn(player, FEAR_KEY, DreamNpcs.fears[i], FEAR_POST, SPAWN_LIFETIME, attack = attack, onKilled = { p -> fearKilled(p, i) })
        if (i == 0) fear.say("Graaaaarrr!") // the transcript's overhead line for The Inadequacy
    }

    private fun fearKilled(player: Player, i: Int) {
        if (player.questState(quest) != POTION) return
        val ally = spawns.active(player, ALLY_KEY)
        if (i < DreamNpcs.fears.lastIndex) {
            ally?.say(courageLine(i))
            spawnFear(player, i + 1)
            return
        }
        player.setQuestState(quest, CONQUERED)
        val scene =
            launcher.launchWinScene(player) {
                runQuestSection(ally, dialogue, "Defeating the Illusive")
                wakeUp()
            }
        // Dying: Cyrisus leaves the dream with them all the same.
        if (!scene) endFight(player)
    }

    /** The transcript's "Randomly when courage isn't full" lines, in order. */
    private fun courageLine(i: Int): String =
        listOf(
            "Oh, I can't attack. I'm too afraid!",
            "I'm building up my courage. I'll attack soon.",
            "I don't know if I can do this.",
            "Fight to give me courage.",
        )[i.coerceIn(0, 3)]

    private fun endFight(player: Player) {
        spawns.despawn(player, FEAR_KEY)
        spawns.despawn(player, ALLY_KEY)
    }

    /** Lectern "Leave": the transcript's prompt; leaving restarts the fight next time. */
    private suspend fun ProtectedAccess.leaveDreamPrompt() {
        var leave = false
        runQuestSection(null, dialogue, "Leaving the dream", SimpleQuestHooks(options = mapOf("Leave" to { leave = true })))
        if (leave) wakeUp()
    }

    /** Back on Lunar Isle by the brazier (Authored (not Wiki): where you wake). */
    private fun ProtectedAccess.wakeUp() {
        endFight(player)
        telejump(BY_BRAZIER)
        showCyrisus(player)
    }

    // ------------------------------------------------------------------ stage changes

    /**
     * The four feeding dialogues (Wiki: "There will be four lots of dialogue to complete while
     * feeding him"), each when health and spirit reach the stage's marks. Wiki marks: 70% health
     * and 72% spirit before he sends the player to the bank; the earlier marks are authored.
     */
    private suspend fun ProtectedAccess.advance(npc: Npc) {
        val target = nextStage() ?: return
        val section =
            when (target) {
                AWAKE -> "Waking up"
                SITTING -> "Reaching the first spirit checkpoint"
                NAMED -> "Reaching food and spirit threshold"
                ARMAMENT -> "Reaching both thresholds again"
                else -> "Fully restored"
            }
        // The stage counts even if the chat is closed on the way (closed mid-chat).
        commitOnClose({ stage(target) }) {
            runQuestSection(npc, dialogue, section)
            if (target == SITTING) conversation(npc)
        }
    }

    /** The stage his health and spirit have reached, or null while he stays where he is. */
    private fun ProtectedAccess.nextStage(): Int? {
        val health = player.vars[DreamVarbits.health]
        val spirit = player.vars[DreamVarbits.spirit]
        return when (player.questState(quest)) {
            FEEDING -> AWAKE.takeIf { health >= WAKE_HEALTH }
            AWAKE -> SITTING.takeIf { health >= SIT_HEALTH && spirit >= SIT_SPIRIT }
            SITTING -> NAMED.takeIf { health >= NAME_HEALTH && spirit >= NAME_SPIRIT }
            NAMED -> ARMAMENT.takeIf { health >= BANK_HEALTH && spirit >= BANK_SPIRIT }
            ARMAMENT ->
                RESTORED.takeIf {
                    health >= FULL && spirit >= FULL && player.vars[DreamVarbits.armament] >= FULL
                }
            else -> null
        }
    }

    /**
     * What a closed chat keeps of [advance]: the stage, without its dialogue. Only if the stage is
     * still [from] (the advance's own commit may already have moved it one step).
     */
    private fun ProtectedAccess.commitStage(from: Int) {
        if (player.questState(quest) == from) nextStage()?.let { stage(it) }
    }

    private fun ProtectedAccess.set(varbit: VarBitType, value: Int) {
        VarPlayerIntMapSetter.set(player, varbit, value)
    }

    companion object {
        const val DIALOGUE = "dream_mentor"
        const val INSPECT = "dream_inspect"
        const val SPIRIT = "dream_spirit"
        const val GEAR = "dream_gear"
        const val JACK_BANK = "dream_jack_bank"
        const val JACK_CYRISUS = "dream_jack_cyrisus"
        const val JACK_AFTER = "dream_jack_after"
        const val VIAL = "dream_vial"
        const val ENTER = "dream_enter"
        const val ENTER_CHOSEN = "dream_enter_chosen"
        const val ENTER_DECLINED = "dream_enter_declined"
        const val COMBAT_85 = "dream_combat85"
        const val DS2_POTION = "dream_ds2_potion"
        const val CYRISUS_KEY = "cyrisus"
        const val SPAWN_LIFETIME = 100_000 // ticks: he stays while the player is in the cave
        const val CONVERSATIONS = "Possible conversations"

        /** "Possible conversations" split at each top-level menu title: one node list per conversation. */
        fun conversations(dialogue: QuestDialogue): List<List<Node>> {
            val sets = mutableListOf<MutableList<Node>>()
            for (node in dialogue.section(CONVERSATIONS)) {
                if (node is Node.Select) sets += mutableListOf<Node>()
                sets.lastOrNull()?.add(node) // the leading stage note (an action) belongs to no set
            }
            return sets
        }

        // Quest Helper stages (varbit dream_prog).
        const val STARTED = 2
        const val FEEDING = 4
        const val AWAKE = 10
        const val SITTING = 12
        const val NAMED = 14
        const val ARMAMENT = 16
        const val RESTORED = 18
        const val LEFT_CAVE = 20 // Quest Helper 20: he waits by the Oneiromancer
        const val MAKING = 22 // old saves only (the vial given, until 2026-12-19); works like 24
        const val POTION = 24 // Quest Helper 24: the vial given, the potion, the brazier and the fights
        const val CONQUERED = 26 // Quest Helper 26: the Illusive beaten, back to the Oneiromancer

        /** The spec's max_hit, and ours: the ticks until it lands. */
        private const val SHOT_MAX = 20
        private const val SHOT_DELAY = 2

        // dream_combattype, in the order of the cache's dream_cyrisus_outsidemulti (1 melee, 2 caster, 3 ranger).
        const val STYLE_MELEE = 1
        const val STYLE_MAGIC = 2
        const val STYLE_RANGED = 3

        // The chest's slots (clientscript dream_chest_init).
        const val SLOT_WEAPON = 0
        const val SLOT_HELM = 1
        const val SLOT_BODY = 2
        const val SLOT_LEGS = 3
        const val SLOT_BOOTS = 4
        const val CHEST_SLOTS = 5
        const val BANK_INIT = 60 // [clientscript,dream_bank_init]
        const val CHEST_INIT = 61 // [clientscript,dream_chest_init]

        const val FULL = 100
        const val HEALTH_PER_FOOD = 5 // Wiki: 20 pieces of food
        const val SPIRIT_PER_ANSWER = 8 // Authored (not Wiki): 13 positive answers from 0 to 100
        const val WAKE_HEALTH = 20 // Quest Helper: feed 4 food, then talk (stage 4)
        const val SIT_HEALTH = 40 // Quest Helper: feed 4 more (stage 10)
        const val SIT_SPIRIT = 24 // Authored (not Wiki)
        const val NAME_HEALTH = 55 // Authored (not Wiki)
        const val NAME_SPIRIT = 48 // Authored (not Wiki)
        const val BANK_HEALTH = 70 // Wiki: "at least at 70 and 72% respectively"
        const val BANK_SPIRIT = 72

        val MINE_ENTRANCE = CoordGrid(2335, 10346, 2)
        /** South of the crack: its own tile is rock, with no step out. */
        val MINE_SIDE = CoordGrid(2335, 10345, 2)
        // Authored tiles: beside the Oneiromancer (world spawn 2151,3868) and the ceremonial brazier
        // (cache map: lunar_moonclan_brazier_multi 2072,3911, 2x2).
        val BY_ONEIROMANCER = CoordGrid(2152, 3866, 0)
        val BY_BRAZIER = CoordGrid(2074, 3911, 0)
        val ARENA_ENTRY = CoordGrid(1824, 5163, 2) // Authored (not Wiki): just south of the lectern (1824,5166)
        val FEAR_POST = CoordGrid(1824, 5150, 2) // Quest Helper's kill tile for each fear
        val ALLY_POST = CoordGrid(1822, 5161, 2) // Authored (not Wiki)
        const val ALLY_KEY = "cyrisus_battle"
        const val FEAR_KEY = "dream_fear"
        val CAVE_SIDE = CoordGrid(2341, 10356, 2)
        val CYRISUS_AT = CoordGrid(2346, 10360, 2) // Quest Helper

        /**
         * Cyrisus' bank, row by row (Wiki File:Dream mentor bank.png, read with the Wiki's own
         * trivia list of its tradeables and their counts). Three untradeables in the screenshot (a
         * book, a key, a green item) can't be identified: those slots stay empty.
         */
        val BANK_STOCK: List<Pair<ObjType, Int>?> by lazy {
            with(DreamObjs) {
                listOf(
                    logs to 1, dragon_chainbody to 1, ahrim_body to 1, karil_body to 1, vial_water to 1, chisel to 1,
                    antipoison to 1, lobster to 1, hammer to 1, knife to 1, magic_logs to 1464, null,
                    null, plantpot to 1, strength to 1, dragon_med_helm to 1, splitbark_helm to 1, robin_hood_hat to 1,
                    coins to 230000, abyssal_whip to 1, ancient_staff to 1, magic_shortbow to 1, ranarr to 594, shark to 1,
                    bucket to 1, rope to 1, torag_legs to 1, ahrim_legs to 1, dhide_chaps to 1, infinity_boots to 1,
                    ranger_boots to 1, adamant_boots to 1, null, air_rune to 52584, blood_rune to 3524, cosmic_rune to 9864,
                )
            }
        }

        /** The wearable choices per chest slot (the 15 Wiki set items). */
        val ARMOUR: List<List<ObjType>> by lazy {
            with(DreamObjs) {
                listOf(
                    listOf(abyssal_whip, magic_shortbow, ancient_staff),
                    listOf(dragon_med_helm, splitbark_helm, robin_hood_hat),
                    listOf(ahrim_body, karil_body, dragon_chainbody),
                    listOf(ahrim_legs, torag_legs, dhide_chaps),
                    listOf(ranger_boots, adamant_boots, infinity_boots),
                )
            }
        }

        /** Wiki walkthrough: the set he wants for the player's style (weapon, helm, body, legs, boots). */
        val CORRECT: Map<Int, List<ObjType>> by lazy {
            with(DreamObjs) {
                mapOf(
                    STYLE_MELEE to listOf(abyssal_whip, dragon_med_helm, ahrim_body, ahrim_legs, ranger_boots),
                    STYLE_RANGED to listOf(magic_shortbow, splitbark_helm, karil_body, torag_legs, adamant_boots),
                    STYLE_MAGIC to listOf(ancient_staff, robin_hood_hat, dragon_chainbody, dhide_chaps, infinity_boots),
                )
            }
        }

        /** Each conversation's positive answer (one per conversation: the hopeful, reassuring choice). */
        val POSITIVE =
            setOf(
                "Of course.",
                "Well, you look and sound more lively.",
                "That's the spirit!",
                "Just being honest.",
                "Whatever and wherever you want - my treat.",
                "I would have given up personally.",
                "Think of all the places you can visit when you get out!",
                "That's up to you. You could travel with me!",
                "Not that I'm bragging or anything.",
                "On whether you mind me helping you further.",
                "If you need anything, just let me know.",
                "The perfect environment for getting back on your feet!",
                "The suqah will never fit through that tunnel.",
                "Fishing!",
            )
    }
}

internal object DreamLocs : LocReferences() {
    val cave_wall_entrance = find("dream_cave_wall_entrance")
    val brazier = find("lunar_moonclan_brazier_multi")
    val plinth = find("dream_plinth")
}

internal object DreamNpcs : NpcReferences() {
    val unconscious = find("dream_cyrisus_unconscious")
    val barely_conscious = find("dream_cyrisus_barely_conscious")
    val sitting = find("dream_cyrisus_sitting")
    val cyrisus = find("dream_cyrisus")
    val melee = find("dream_cyrisus_melee")
    val caster = find("dream_cyrisus_caster")
    val ranger = find("dream_cyrisus_ranger")

    val outside = find("dream_cyrisus_outsidemulti")
    val outside_brazier = find("dream_cyrisus_outsidebraziermulti")
    val jack = find("dream_birds_eye_jack")
    val oneiromancer = find("lunar_oneiromancer")
    val jack_multi = find("dream_birds_eye_jack_multi")
    val battle_melee = find("dream_cyrisus_battle_melee")
    val battle_caster = find("dream_cyrisus_battle_caster")
    val battle_ranger = find("dream_cyrisus_battle_ranger")
    val fears = listOf(find("dream_inadequacy"), find("dream_everlasting"), find("dream_untouchable"), find("dream_illusive"))

    val cave_forms = listOf(unconscious, barely_conscious, sitting, cyrisus, melee, caster, ranger)
}

internal object DreamInterfaces : InterfaceReferences() {
    val cyrisus = find("dream_cyrisus")
    val armour = find("dream_armour")
}

internal object DreamComponents : ComponentReferences() {
    val bank_layer = find("dream_armour:bank_layer")
    val chest_layer = find("dream_armour:chest_layer")
}

internal object DreamInvs : InvReferences() {
    val bank = find("dream_bank_inventory")
    val crate = find("dream_crate_inventory")
}

internal object DreamObjs : ObjReferences() {
    val chest = find("dream_chest")
    val tinderbox = find("tinderbox")
    val vial_empty = find("dream_vial_empty")
    val vial_full = find("dream_vial_full")
    val vials = listOf(vial_empty, find("dream_vial_water"), find("dream_vial_weed"), vial_full)
    val logs = find("logs")
    val dragon_chainbody = find("dragon_chainbody")
    val ahrim_body = find("barrows_ahrim_body")
    val karil_body = find("barrows_karil_body")
    val vial_water = find("vial_water")
    val chisel = find("chisel")
    val antipoison = find("1doseantipoison")
    val lobster = find("lobster")
    val hammer = find("hammer")
    val knife = find("knife")
    val magic_logs = find("magic_logs")
    val plantpot = find("plantpot_empty")
    val strength = find("2dose1strength")
    val dragon_med_helm = find("dragon_med_helm")
    val splitbark_helm = find("splitbark_helm")
    val robin_hood_hat = find("robinhoodhat")
    val coins = find("coins")
    val abyssal_whip = find("abyssal_whip")
    val ancient_staff = find("staff_of_zaros")
    val magic_shortbow = find("magic_shortbow")
    val ranarr = find("ranarr_weed")
    val shark = find("shark")
    val bucket = find("bucket_empty")
    val rope = find("rope")
    val torag_legs = find("barrows_torag_legs")
    val ahrim_legs = find("barrows_ahrim_legs")
    val dhide_chaps = find("black_dragonhide_chaps")
    val infinity_boots = find("magictraining_infinityboots")
    val ranger_boots = find("boots_ranger")
    val adamant_boots = find("adamant_armoured_boots")
    val air_rune = find("airrune")
    val blood_rune = find("bloodrune")
    val cosmic_rune = find("cosmicrune")
}

internal object DreamVarbits : VarBitReferences() {
    val health = find("dream_health")
    val spirit = find("dream_spirit")
    val spirit_ques = find("dream_spirit_ques")
    val armament = find("dream_armament")
    val combattype = find("dream_combattype")
    val banker_intro = find("dream_banker_intro")
    val cyris_multi = find("dream_cyris_multi")
    val brazier_lit = find("lunar_brazier_lit")
    val cutscene_seen = find("dream_cutscene_seen")
    val picks = listOf(find("dream_arma_item1"), find("dream_arma_item2"), find("dream_arma_item3"), find("dream_arma_item4"), find("dream_arma_item5"))
}
