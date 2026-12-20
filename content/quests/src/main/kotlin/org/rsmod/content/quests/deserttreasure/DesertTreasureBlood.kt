package org.rsmod.content.quests.deserttreasure

import jakarta.inject.Inject
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.COMPLETE
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.DESERT_TREASURE
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.FIND_DIAMONDS
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.questState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Desert Treasure I, the Diamond of Blood (OSRS Wiki "Desert Treasure I", "Dessous";
 * `desert_treasure.dialogue` "Blood diamond"). `fdvw_subquest` follows Quest Helper: 1 agreed with
 * Malak (Canifis, the Hair of the Dog), 2 asked how to kill Dessous, 3 Dessous dead, 4 the diamond.
 * - Ruantun (Draynor sewers) turns a silver bar into a silver pot; the High Priest of Entrana blesses
 *   it; Malak fills it with the player's blood; crushed garlic (a pestle and mortar on garlic) and
 *   spices go in, in either order. Each step works on any form of the pot (blessed or not, blood
 *   or not) and keeps the others.
 * - The finished blessed pot poured on the vampyre tomb south-east of Canifis brings out Dessous;
 *   killed -> 3; Malak hands over the diamond and takes the pot -> 4.
 *
 * Simplified: The Blood Moon Rises is not in this world, so its branches read as not completed;
 * Malak's side options (worship, tithes, Drakan) play the transcript and change nothing.
 */
class DesertTreasureBlood
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objRepo: ObjRepository,
    private val npcRepo: NpcRepository,
    private val launcher: ProtectedAccessLauncher,
    private val fight: QuestBossFight,
) : PluginScript() {
    private val dialogue: QuestDialogue by lazy { QuestDialogue.load(DesertTreasure::class.java, "desert_treasure") }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "Malak" to DtBloodNpcs.malak,
            "Ruantun" to DtBloodNpcs.ruantun,
            "High Priest" to DtBloodNpcs.priest,
            "Dessous" to DtBloodNpcs.dessous,
            "Roavar" to DtBloodNpcs.roavar,
        )
    }

    /** A pot's form: blessed, blood, garlic, spice. */
    private data class Pot(val blessed: Boolean, val blood: Boolean, val garlic: Boolean, val spice: Boolean)

    private val pots: Map<Pot, () -> ObjType> =
        mapOf(
            Pot(false, false, false, false) to { DtBloodObjs.pot },
            Pot(true, false, false, false) to { DtBloodObjs.pot_blessed },
            Pot(false, true, false, false) to { DtBloodObjs.pot_blood },
            Pot(true, true, false, false) to { DtBloodObjs.pot_blood_blessed },
            Pot(false, true, true, false) to { DtBloodObjs.pot_blood_garlic },
            Pot(true, true, true, false) to { DtBloodObjs.pot_blood_garlic_blessed },
            Pot(false, true, false, true) to { DtBloodObjs.pot_blood_spiced },
            Pot(true, true, false, true) to { DtBloodObjs.pot_blood_spiced_blessed },
            Pot(false, true, true, true) to { DtBloodObjs.pot_blood_garlic_spiced },
            Pot(true, true, true, true) to { DtBloodObjs.pot_complete },
        )

    /** Per player (uid), the Dessous they called out of the tomb. */
    // transient: Dessous despawns on his own timer; a relog just means pouring a new pot.
    private val summoned = HashMap<Int, Npc>()

    override fun ScriptContext.startup() {
        // His fight: boss spec dessous (who hits him from afar finds him beside them; the third time he goes).
        fight.start(this, "dessous")
        with(QuestTalk) {
            register(npcTypes, DtBloodNpcs.malak, DESERT_TREASURE, wants = { wantsMalak() }) { talkMalak(it) }
            register(npcTypes, DtBloodNpcs.ruantun, DESERT_TREASURE, wants = { wantsBlood() && blood >= AGREED }) {
                talkRuantun(it)
            }
            // Off the quest (before, after the diamond): the Wiki lines with no progress.
            default(npcTypes, DtBloodNpcs.malak) {
                if (blood >= DIAMOND) play(it, "Talking to Malak after obtaining the blood diamond")
                else play(it, "Talking to Malak", malakHooks())
            }
            default(npcTypes, DtBloodNpcs.ruantun) {
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player has a silver bar." to { false },
                                "If the player doesn't have a silver bar." to { true },
                            )
                    )
                play(it, "Talking to Ruantun", hooks)
            }
            // Off both quests (Holy Grail also asks him): his greeting from the Wiki transcript.
            default(npcTypes, DtBloodNpcs.priest) {
                startDialogue(it) { chatNpc(neutral, "Many greetings. Welcome to our fair island.") }
            }
            register(npcTypes, DtBloodNpcs.priest, DESERT_TREASURE, wants = { carriesPot { !it.blessed } }) {
                bless(it)
            }
        }
        onOpHeldU(DtBloodObjs.pestle, DtBloodObjs.garlic) { crushGarlic() }
        for ((form, obj) in pots) {
            if (form.blood && !form.garlic) onOpHeldU(obj(), DtBloodObjs.crushed_garlic) { addGarlic(form) }
            if (form.blood && !form.spice) onOpHeldU(obj(), DtBloodObjs.spice) { addSpice(form) }
            onOpLocU(DtBloodLocs.tomb, obj()) { pour(form) }
        }
        onOpNpcU(DtBloodNpcs.ruantun, DtBloodObjs.silver_bar) { talkRuantun(it.npc) }
        onEvent<NpcKilledEvent> { if (npc.type.id == DtBloodNpcs.dessous.id) dessousKilled(hero, npc) }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(DESERT_TREASURE)

    private val ProtectedAccess.blood: Int
        get() = player.vars[DtBloodVarBits.blood]

    private fun ProtectedAccess.setBlood(value: Int) {
        VarPlayerIntMapSetter.set(player, DtBloodVarBits.blood, value)
    }

    private fun ProtectedAccess.wantsBlood(): Boolean = state in FIND_DIAMONDS until COMPLETE && blood < DIAMOND

    private fun ProtectedAccess.wantsMalak(): Boolean =
        state in FIND_DIAMONDS until COMPLETE &&
            (blood < DIAMOND || (blood == DIAMOND && !owns(DtBloodObjs.diamond) && !columnPlaced()))

    private fun ProtectedAccess.columnPlaced(): Boolean = player.vars[DtBloodVarBits.column_blood] == 1

    private fun ProtectedAccess.owns(obj: ObjType): Boolean = invTotal(inv, obj) + invTotal(bank, obj) > 0

    private fun ProtectedAccess.carriesPot(test: (Pot) -> Boolean): Boolean =
        pots.any { (form, obj) -> test(form) && invTotal(inv, obj()) > 0 }

    private fun ProtectedAccess.heldPot(test: (Pot) -> Boolean): Pair<Pot, ObjType>? =
        pots.entries.firstOrNull { (form, obj) -> test(form) && invTotal(inv, obj()) > 0 }?.let { it.key to it.value() }

    private fun ProtectedAccess.swapPot(from: Pot, to: Pot): Boolean {
        val old = pots.getValue(from)()
        val new = pots[to]?.invoke() ?: return false
        if (!invDel(inv, old, 1).success) return false
        invAddOrDrop(objRepo, new)
        return true
    }

    private suspend fun ProtectedAccess.play(npc: Npc?, section: String, hooks: QuestDialogueHooks = SimpleQuestHooks()) {
        val nodes = dialogue.section(section)
        val run: suspend org.rsmod.api.player.dialogue.Dialogue.() -> Unit = {
            QuestDialogueRunner(hooks, speakers).run(this, nodes)
        }
        if (npc != null) startDialogue(npc, conversation = run) else startDialogue(run)
    }

    /* Malak */

    private suspend fun ProtectedAccess.talkMalak(npc: Npc) {
        when {
            blood == DIAMOND -> {
                play(npc, "Talking to Malak after losing the blood diamond")
                invAddOrDrop(objRepo, DtBloodObjs.diamond)
            }
            blood == DESSOUS_DEAD -> {
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player has not completed The Blood Moon Rises:" to { true },
                                "If the player has completed The Blood Moon Rises:" to { false },
                            )
                    )
                play(npc, "Talking to Malak after defeating Dessous", hooks)
                invAddOrDrop(objRepo, DtBloodObjs.diamond)
                for (obj in pots.values) {
                    val count = invTotal(inv, obj())
                    if (count > 0) invDel(inv, obj(), count)
                }
                setBlood(DIAMOND)
            }
            blood >= AGREED && carriesPot { !it.blood } -> {
                play(npc, "Talking to Malak with the blessed pot")
                val (form, _) = heldPot { !it.blood } ?: return
                swapPot(form, form.copy(blood = true))
            }
            blood >= AGREED -> {
                val hooks =
                    SimpleQuestHooks(options = mapOf("How do I kill Dessous again?" to { setBlood(maxOf(blood, ASKED)) }))
                play(npc, "Talking to Malak after agreeing to kill Dessous", hooks)
            }
            else -> {
                // B2-17: the Wiki's arrival scene (Malak collecting Roavar's tithe), once per character,
                // on the cache's own fdvw_cutscene bit. Authored: before the first meeting, as the
                // trigger (walking in) isn't tracked. Set before playing, so a closed scene isn't replayed.
                if (player.vars[DtBloodVarBits.cutscene] == 0) {
                    VarPlayerIntMapSetter.set(player, DtBloodVarBits.cutscene, 1)
                    val bmr =
                        SimpleQuestHooks(
                            conditions =
                                mapOf(
                                    // Authored: The Blood Moon Rises isn't built, so never complete.
                                    "If the player has not completed The Blood Moon Rises:" to { true },
                                    "If the player has completed The Blood Moon Rises quest:" to { false },
                                )
                        )
                    play(npc, "Entering the Hair of the Dog tavern", bmr)
                }
                var agreed = false
                var asked = false
                val hooks =
                    malakHooks(
                        options =
                            mapOf(
                                "Yes" to { agreed = true },
                                "How can I kill Dessous?" to { asked = true },
                            )
                    )
                play(npc, "Talking to Malak", hooks)
                // QH: 1 agreed, 2 asked how to kill him.
                if (asked && agreed) setBlood(maxOf(blood, ASKED)) else if (agreed && blood < AGREED) setBlood(AGREED)
            }
        }
    }

    private fun malakHooks(options: Map<String, suspend () -> Unit> = emptyMap()): SimpleQuestHooks =
        SimpleQuestHooks(
            conditions =
                mapOf(
                    "If the player is wearing a Ring of Charos(a):" to { false },
                    "If the player is wearing a Ring of Charos(a) and has completed The Blood Moon Rises:" to { false },
                    "If the player is not wearing a Ring of Charos(a):" to { true },
                    "If the player is not wearing a Ring of Charos(a) and has completed the Blood Moon Rises:" to { false },
                    "If the player has completed Vampyre Slayer:" to { false },
                    "If the player has not completed Vampyre Slayer:" to { true },
                    "If the player has not completed The Blood Moon Rises:" to { true },
                    "If the player has completed The Blood Moon Rises:" to { false },
                ),
            options = options,
        )

    /* Ruantun and the High Priest */

    private suspend fun ProtectedAccess.talkRuantun(npc: Npc) {
        val bar = invTotal(inv, DtBloodObjs.silver_bar) > 0
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has a silver bar." to { bar },
                        "If the player doesn't have a silver bar." to { !bar },
                    )
            )
        play(npc, "Talking to Ruantun", hooks)
        if (bar && invDel(inv, DtBloodObjs.silver_bar, 1).success) invAddOrDrop(objRepo, DtBloodObjs.pot)
    }

    private suspend fun ProtectedAccess.bless(npc: Npc) {
        val (form, _) = heldPot { !it.blessed } ?: return
        val section =
            if (form.blood) "Talking to the High Priest with a silver pot of your own blood" else "Talking to the High Priest"
        play(npc, section)
        swapPot(form, form.copy(blessed = true))
    }

    /* The pot */

    private suspend fun ProtectedAccess.crushGarlic() {
        if (!invDel(inv, DtBloodObjs.garlic, 1).success) return
        invAddOrDrop(objRepo, DtBloodObjs.crushed_garlic)
        mes("You crush the garlic into a powder.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.addGarlic(form: Pot) {
        if (!invDel(inv, DtBloodObjs.crushed_garlic, 1).success) return
        swapPot(form, form.copy(garlic = true))
        startDialogue { mesbox("You add some crushed garlic to the pot.") }
    }

    private suspend fun ProtectedAccess.addSpice(form: Pot) {
        if (!invDel(inv, DtBloodObjs.spice, 1).success) return
        swapPot(form, form.copy(spice = true))
        startDialogue { mesbox("You add some spices to the pot.") }
    }

    private suspend fun ProtectedAccess.pour(form: Pot) {
        if (!form.blood) {
            startDialogue { mesbox("There is nothing in the pot to pour onto the grave.") }
            return
        }
        val ready = form.blessed && form.garlic && form.spice
        if (!ready || blood != ASKED && blood != AGREED || state !in FIND_DIAMONDS until COMPLETE) {
            mes("Nothing interesting happens.") // Authored (not Wiki): an unfinished pot.
            return
        }
        summoned[player.uid.packed]?.let { if (it.isSlotAssigned) return }
        startDialogue { mesbox("You pour the blood from the pot onto the tomb.") }
        swapPot(form, form.copy(blood = false, garlic = false, spice = false))
        val dessous = Npc(npcTypes[DtBloodNpcs.dessous], DESSOUS_SPAWN)
        npcRepo.add(dessous, DESSOUS_TICKS)
        summoned[player.uid.packed] = dessous
    }

    private fun dessousKilled(player: Player, npc: Npc) {
        // Keyed by the summoner's slot uid, which a relog changes: the killer's own vars decide
        // the credit (a Dessous is only ever summoned by a player on this step).
        summoned.values.remove(npc)
        val blood = player.vars[DtBloodVarBits.blood]
        if (blood !in AGREED..ASKED || player.questState(DESERT_TREASURE) !in FIND_DIAMONDS until COMPLETE) return
        VarPlayerIntMapSetter.set(player, DtBloodVarBits.blood, DESSOUS_DEAD)
        launcher.launch(player) { play(null, "After defeating Dessous") }
    }

    companion object {
        const val AGREED = 1
        const val ASKED = 2
        const val DESSOUS_DEAD = 3
        const val DIAMOND = 4

        /** QH: Dessous at 3570,3403, beside the tomb. */
        private val DESSOUS_SPAWN = CoordGrid(3570, 3403, 0)
        private const val DESSOUS_TICKS = 500
    }
}

internal object DtBloodNpcs : NpcReferences() {
    /** Malak in the Hair of the Dog (cache `fourdiamonds_vampire_lord`). */
    val malak = find("fourdiamonds_vampire_lord")
    /** Roavar, the Hair of the Dog's barman. */
    val roavar = find("werewolfinnkeeper")
    /** Ruantun in the Draynor sewers (cache `malak`). */
    val ruantun = find("malak")
    val priest = find("high_priest_of_entrana")
    val dessous = find("blooddiamond_vampirewarrior")
}

internal object DtBloodLocs : LocReferences() {
    /** The vampyre tomb south-east of Canifis (QH 3570,3402). */
    val tomb = find("vampire_big_grave_noblood")
}

internal object DtBloodObjs : ObjReferences() {
    val silver_bar = find("silver_bar")
    val pestle = find("pestle_and_mortar")
    val garlic = find("garlic")
    val crushed_garlic = find("fd_crushed_garlic")
    val spice = find("spicespot")
    val pot = find("fd_silver_pot")
    val pot_blessed = find("fd_silver_pot_blessed")
    val pot_blood = find("fd_silver_pot_blood")
    val pot_blood_blessed = find("fd_silver_pot_blood_blessed")
    val pot_blood_garlic = find("fd_silver_pot_blood_garlic")
    val pot_blood_garlic_blessed = find("fd_silver_pot_blood_garlic_blessed")
    val pot_blood_spiced = find("fd_silver_pot_blood_spiced")
    val pot_blood_spiced_blessed = find("fd_silver_pot_blood_spiced_blessed")
    val pot_blood_garlic_spiced = find("fd_silver_pot_blood_garlic_spiced")
    val pot_complete = find("fd_silver_pot_blood_garlic_spiced_blessed")
    val diamond = find("fd_blood_diamond")
}

internal object DtBloodVarBits : VarBitReferences() {
    val blood = find("fdvw_subquest")
    /** Malak's arrival scene in the Hair of the Dog seen (cache bit, persisted). */
    val cutscene = find("fdvw_cutscene")
    val column_blood = find("fd_column_blood")
}
