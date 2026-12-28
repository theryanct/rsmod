package org.rsmod.content.quests.totc

import jakarta.inject.Inject
import kotlin.math.atan2
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onIfModalButton
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.script.onPlayerTimer
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.other.pets.PetHooks
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.deathplateau.DeathPlateau.Companion.DEATH_PLATEAU
import org.rsmod.content.quests.icthlarinslittlehelper.IcthlarinsLittleHelper.Companion.ICTHLARINS_LITTLE_HELPER
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.isType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * A Tail of Two Cats (OSRS Wiki "A Tail of Two Cats" and its transcript). States are the real
 * `twocats_quest` values (Quest Helper ATailOfTwoCats 0-65; the cache quest row's endstate 70).
 *
 * Built so far (WIP: the quest doesn't ship until a start-to-finish playthrough):
 * - Unferth (0 -> 5) with your cat (following, or carried: it jumps out to talk) and the amulet of
 *   catspeak worn; Hild (5 -> 10), who enchants the amulet for 5 death runes (-> 15).
 * - Finding Bob (15 -> 20, and again at 30 and 60). Scripted from the start (the simplify rule,
 *   agreed up front): the Wiki says he roams "up to 30,000 tiles"; here he waits at one of the
 *   Wiki's three common spots, one per search: Catherby archery shop, then Draynor Manor's north
 *   fence, then the Varrock west anvil (no extra state saved).
 *   The amulet (e)'s Open shows the cache's whisker compass: the whiskers turn the nose
 *   (`twocats_locator_direction`) and the eyes and mouth light when it points his way, or always
 *   once he's close (Hild's instructions).
 */
class TailOfTwoCats
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val spawns: TempSpawns,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(TailOfTwoCats::class.java, "totc") }

    override fun ScriptContext.startup() {
        // Wiki Rewards: the present (2 lamps + the mouse toy) is under Unferth's bed; the hat came
        // from the Apothecary; Kudos are Historian Minas's display (VarrockMuseumScript).
        QuestRewards.register(TOTC) { invAdd(inv, TotcObjs.present, 1, strict = false) }
        onOpHeld1(TotcObjs.present) { openPresent() }
        with(QuestTalk) {
            // Unferth and Bob are multinpcs: Talk-to is on the shown variants, not the base.
            for (unferth in TotcNpcs.unferths) register(npcTypes, unferth, TOTC, wants = { state < COMPLETE }) { unferth(it) }
            register(npcTypes, TotcNpcs.hild, TOTC, wants = { state in STARTED..HILD_TOLD }) { hild(it) }
            default(npcTypes, TotcNpcs.bob_vis) { bob(it) }
            default(npcTypes, TotcNpcs.hild) { hildStandard(it) }
            register(npcTypes, TotcNpcs.gertrude, TOTC, wants = { state == BOB_FOUND || state == GERTRUDE_ASKED }) { gertrude(it) }
            for (reldo in TotcNpcs.reldos) {
                register(npcTypes, reldo, TOTC, wants = { state == GERTRUDE_ASKED || state == RELDO_READ }) { reldo(it) }
            }
            register(npcTypes, TotcNpcs.sphinx, TOTC, wants = { state == LINEAGE_TOLD || state == CHORES }) { sphinx(it) }
            register(npcTypes, TotcNpcs.apothecary, TOTC, wants = { state == MEDICAL || state == CURE_KNOWN }) {
                apothecary(it)
            }
        }
        onHeldOpLabel(objTypes, TotcObjs.amulet_e, "Open") { openLocator() }
        onIfModalButton(TotcComponents.l_whisker) { turnNose(-1) }
        onIfModalButton(TotcComponents.r_whisker) { turnNose(1) }
        BobSearches.spawner = { spawns.despawn(it, BOB_KEY); spawnBob(it) }
        onPlayerLogin {
            if (bobSpot(player) != null) spawnBob(player)
            if (player.vars[TotcVarBits.tidy_garden] in PLANTED until GROWN) player.timer(TotcTimers.potatoes, stageTicks(player))
        }
        chores()
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(TOTC)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(TOTC, value)
        // A new search: he leaves the last spot (spawn() would return the live one there).
        if (bobSearch(value) != null) {
            spawns.despawn(player, BOB_KEY)
            spawnBob(player)
        }
    }

    /* The cat: following, or carried (Wiki: it jumps out for the dialogues). Hellcats work. */

    private fun ProtectedAccess.hasCat(): Boolean = catSpeaker(player) != null

    private fun ProtectedAccess.speakers(): Map<String, NpcType> {
        val map = mutableMapOf<String, NpcType>("Unferth" to npcTypes[TotcNpcs.unferths[0]], "Hild" to npcTypes[TotcNpcs.hild])
        map["Bob"] = npcTypes[TotcNpcs.bob_vis]
        map["Neite"] = npcTypes[TotcNpcs.neite]
        map["Robert the Strong"] = npcTypes[TotcNpcs.robert]
        map["Dragonkin"] = npcTypes[TotcNpcs.dragonkin]
        map["King Black Dragon"] = npcTypes[TotcNpcs.kbd]
        map["R4ng3rNo0b889"] = npcTypes[TotcNpcs.adventurer]
        catSpeaker(player)?.let { map["Cat"] = it }
        return map
    }

    private fun catSpeaker(player: Player): NpcType? {
        PetHooks.follower(player)?.let { if (isCat(it.type.internalName)) return it.type }
        for (obj in player.inv.objs) {
            val name = obj?.let { objTypes[it].internalName } ?: continue
            if (isCatItem(name)) return npcTypes.values.firstOrNull { it.internalName == catNpcFor(name) }
        }
        return null
    }

    /** Cats talk to the player: an amulet of catspeak worn, or Dragon Slayer II's enchantment (pets' check). */
    private fun ProtectedAccess.wearsCatspeak(): Boolean = PetHooks.talksToCats(player)

    /* Unferth */

    private suspend fun ProtectedAccess.unferth(npc: Npc) {
        when (state) {
            0 -> {
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "Without the requirements to start the quest:" to { !player.isQuestComplete(ICTHLARINS_LITTLE_HELPER) },
                                "If the player doesn't own a cat:" to { false },
                                "If the player owns a cat but doesn't have it with them:" to {
                                    player.isQuestComplete(ICTHLARINS_LITTLE_HELPER) && !hasCat()
                                },
                                "If the player has their cat with them:" to {
                                    player.isQuestComplete(ICTHLARINS_LITTLE_HELPER) && hasCat()
                                },
                                "If the player isn't wearing an amulet of catspeak:" to { !wearsCatspeak() },
                                "If the player is wearing an amulet of catspeak:" to { wearsCatspeak() },
                            ),
                        options = mapOf("Yes." to { if (state == 0) setState(STARTED) }),
                    )
                runQuestSection(npc, dialogue, "Starting out", hooks, speakers())
            }
            STARTED, HILD_TOLD -> runQuestSection(npc, dialogue, "Talking to Unferth again", SimpleQuestHooks(), speakers())
            AMULET_ENCHANTED, BOB_FOUND, GERTRUDE_ASKED, RELDO_READ, RELDO_DONE, LINEAGE_TOLD ->
                runQuestSection(npc, dialogue, "Talking to Unferth", SimpleQuestHooks(), speakers())
            CHORES -> runQuestSection(npc, dialogue, "Unferth's chores", catspeakHooks(npc = npc), speakers())
            CHORES_DONE -> {
                setState(MEDICAL)
                runQuestSection(npc, dialogue, "Medical emergency?", SimpleQuestHooks(), speakers())
            }
            MEDICAL -> runQuestSection(npc, dialogue, "Talking to Unferth again (2)", SimpleQuestHooks(), speakers())
            CURE_KNOWN -> cure(npc)
            CURED -> runQuestSection(npc, dialogue, "Talking to Unferth after \"curing\" him", catspeakHooks(npc = npc), speakers())
            BOB_HOME -> {
                runQuestSection(npc, dialogue, "Returning to Unferth (2)", SimpleQuestHooks(), speakers())
                completeQuest(TOTC)
            }
            else -> Unit
        }
    }

    /* Hild */

    private suspend fun ProtectedAccess.hild(npc: Npc) {
        val runes = mapOf("Without 5 death runes:" to { !hasRunes() }, "With 5 death runes:" to { hasRunes() })
        val enchant =
            SimpleQuestHooks(conditions = runes, boxes = mapOf("Hild gives you the enchanted amulet." to { enchant(); false }))
        if (state == STARTED) {
            setState(HILD_TOLD)
            runQuestSection(npc, dialogue, "Talking to Hild", SimpleQuestHooks(conditions = runes), speakers())
            if (!hasRunes()) return
        }
        runQuestSection(npc, dialogue, "Talking to Hild again before enchanting the amulet", enchant, speakers())
    }

    private fun ProtectedAccess.hasRunes(): Boolean = invTotal(inv, TotcObjs.death_rune) >= DEATH_RUNES

    private fun ProtectedAccess.enchant() {
        if (state != HILD_TOLD || !hasRunes()) return
        if (swapAmulet()) setState(AMULET_ENCHANTED)
    }

    /** The amulet for its (e), worn or carried (a worn one stays on), for 5 death runes. */
    private fun ProtectedAccess.swapAmulet(): Boolean {
        val slot = worn.objs.indexOfFirst { it.isType(TotcObjs.amulet) }
        if (slot >= 0) {
            invDel(worn, TotcObjs.amulet, 1, slot = slot)
            invAdd(worn, TotcObjs.amulet_e, 1, slot = slot)
        } else if (TotcObjs.amulet in inv) {
            invDel(inv, TotcObjs.amulet, 1)
            invAdd(inv, TotcObjs.amulet_e, 1)
        } else {
            return false
        }
        invDel(inv, TotcObjs.death_rune, DEATH_RUNES)
        return true
    }

    /* Bob */

    private suspend fun ProtectedAccess.bob(npc: Npc) {
        when (state) {
            AMULET_ENCHANTED -> {
                setState(BOB_FOUND)
                runQuestSection(npc, dialogue, "Finding Bob", SimpleQuestHooks(), speakers())
            }
            BOB_FOUND -> runQuestSection(npc, dialogue, "Talking to Bob again", SimpleQuestHooks(), speakers())
            RELDO_DONE -> {
                setState(LINEAGE_TOLD)
                runQuestSection(npc, dialogue, "Returning to Bob", SimpleQuestHooks(), speakers())
            }
            LINEAGE_TOLD -> runQuestSection(npc, dialogue, "Talking to Bob again (2)", SimpleQuestHooks(), speakers())
            CURED -> {
                // Wiki: the holiday cutscene, then "teleported in front of Unferth's house".
                runQuestSection(npc, dialogue, "Back to Bob", SimpleQuestHooks(), speakers())
                setState(BOB_HOME)
                spawns.despawn(player, BOB_KEY)
                telejump(UNFERTH_DOOR)
            }
            // Between searches he says his "again" line (he lingers until his spawn times out).
            GERTRUDE_ASKED, RELDO_READ -> runQuestSection(npc, dialogue, "Talking to Bob again", SimpleQuestHooks(), speakers())
            CHORES, CHORES_DONE, MEDICAL, CURE_KNOWN -> runQuestSection(npc, dialogue, "Talking to Bob again (2)", SimpleQuestHooks(), speakers())
            else -> Unit
        }
    }

    /* Hild's own talk (Wiki: Transcript:Hild): a random greeting; after the quest, a new amulet (e). */

    private suspend fun ProtectedAccess.hildStandard(npc: Npc) {
        val ownsE = TotcObjs.amulet_e in inv || worn.objs.any { it.isType(TotcObjs.amulet_e) } || TotcObjs.amulet_e in bank
        if (player.isQuestComplete(TOTC) && !ownsE) return reenchant(npc)
        val lines = if (player.isQuestComplete(DEATH_PLATEAU)) HILD_AFTER_DP else HILD_BEFORE_DP
        val pick = lines[random.of(0, lines.size - 1)]
        startDialogue(npc) {
            chatPlayer(neutral, "Hi!") // Wiki: Transcript:Hild
            chatNpc(neutral, pick)
            if (pick == "Welcome to Burthorpe!") chatPlayer(neutral, "Thanks!") // Wiki: Transcript:Hild
        }
    }

    private suspend fun ProtectedAccess.reenchant(npc: Npc) {
        val runes = hasRunes()
        val amulet = TotcObjs.amulet in inv || worn.objs.any { it.isType(TotcObjs.amulet) }
        val self = this
        startDialogue(npc) {
            // Wiki: Transcript:Hild, "After completing A Tale of Two Cats and losing the Catspeak amulet (e)".
            chatPlayer(neutral, "I've lost my enchanted Amulet of Catspeak.") // Wiki: Transcript:Hild
            chatNpc(neutral, "This can be rectified, simply bring me another Amulet of Catspeak and five death runes and I will enchant it for you.") // Wiki: Transcript:Hild
            when {
                !runes -> {
                    chatPlayer(neutral, "I don't have the five death runes on me.") // Wiki: Transcript:Hild
                    chatNpc(neutral, "Come back to me when you have them.") // Wiki: Transcript:Hild
                }
                !amulet -> {
                    chatPlayer(neutral, "I have the runes but don't have the amulet on me.") // Wiki: Transcript:Hild
                    chatNpc(neutral, "Bring me the amulet and I will enchant it for you.") // Wiki: Transcript:Hild
                }
                else -> {
                    chatPlayer(neutral, "I have the death runes with me now.") // Wiki: Transcript:Hild
                    chatNpc(neutral, "Good. Give me the amulet so that I may perform the enchantment.") // Wiki: Transcript:Hild
                    self.swapAmulet()
                    chatNpc(neutral, HILD_HOWTO_1)
                    chatNpc(neutral, HILD_HOWTO_2)
                    chatNpc(neutral, HILD_HOWTO_3)
                    chatPlayer(neutral, "Thanks!") // Wiki: Transcript:Hild
                }
            }
        }
    }

    /* Gertrude, Reldo, the Sphinx: their own talk stays behind "Talk about something else." */

    private fun ProtectedAccess.catspeakHooks(
        options: Map<String, suspend () -> Unit> = emptyMap(),
        npc: Npc,
    ): SimpleQuestHooks =
        SimpleQuestHooks(
            conditions =
                mapOf(
                    "If the player isn't wearing an amulet of catspeak:" to { !wearsCatspeak() },
                    "If the player is wearing an amulet of catspeak:" to { wearsCatspeak() },
                ),
            options = options + mapOf("Talk about something else." to { with(QuestTalk) { talkDefault(npc, npc.type) } }),
        )

    private suspend fun ProtectedAccess.gertrude(npc: Npc) {
        val first = state == BOB_FOUND
        val section = if (first) "Talking to Gertrude" else "Talking to Gertrude again"
        val hooks = catspeakHooks(mapOf("Ask about Bob's parents." to { if (wearsCatspeak() && state == BOB_FOUND) setState(GERTRUDE_ASKED) }), npc)
        runQuestSection(npc, dialogue, section, hooks, speakers() + ("Gertrude" to npc.type))
    }

    private suspend fun ProtectedAccess.reldo(npc: Npc) {
        val first = state == GERTRUDE_ASKED
        val section = if (first) "Talking to Reldo" else "Talking to Reldo again"
        val ask = if (first) "I have a cat related question." else "So, about Robert the Strong..."
        val hooks =
            catspeakHooks(
                mapOf(
                    ask to {
                        if (wearsCatspeak()) {
                            if (state == GERTRUDE_ASKED) setState(RELDO_READ) else if (state == RELDO_READ) setState(RELDO_DONE)
                        }
                    }
                ),
                npc,
            )
        runQuestSection(npc, dialogue, section, hooks, speakers() + ("Reldo" to npc.type))
    }

    private suspend fun ProtectedAccess.sphinx(npc: Npc) {
        if (state == CHORES) {
            runQuestSection(npc, dialogue, "Talking to the Sphinx again", catspeakHooks(npc = npc), speakers() + ("Sphinx" to npc.type))
            return
        }
        var long = false
        val hooks =
            catspeakHooks(
                mapOf(
                    "View the cutscene (5 mins 20 secs)." to { long = true },
                    "Skip cutscene and view summary." to { giveChores() },
                ),
                npc,
            )
        runQuestSection(npc, dialogue, "Talking to the Sphinx", hooks, speakers() + ("Sphinx" to npc.type))
        if (!long) return
        // The long version: its tale, then the offer of a teleport back to Burthorpe (only here).
        var home = false
        val tale =
            SimpleQuestHooks(
                options =
                    mapOf(
                        "Yes, teleport me to Unferth's house." to { home = true; giveChores() },
                        "No thanks, I'll stay in Sophanem." to { giveChores() },
                    )
            )
        runQuestSection(npc, dialogue, "Cutscene", tale, speakers() + ("Sphinx" to npc.type))
        if (home && state == CHORES) telejump(UNFERTH_HOUSE)
    }

    /** "Bob has given you a list of chores to help look after Unferth." (40): Unferth's hair is long. */
    private fun ProtectedAccess.giveChores() {
        if (state != LINEAGE_TOLD) return
        if (TotcObjs.chores !in inv) invAdd(inv, TotcObjs.chores, 1)
        // The house as Bob leaves it: long hair, an unmade bed, a cold fire, empty dishes, weeds.
        VarPlayerIntMapSetter.set(player, TotcVarBits.tidy_human, HAIR_LONG)
        VarPlayerIntMapSetter.set(player, TotcVarBits.tidy_house, 0)
        VarPlayerIntMapSetter.set(player, TotcVarBits.warm_human, 0)
        VarPlayerIntMapSetter.set(player, TotcVarBits.feed_human, TABLE_EMPTY)
        VarPlayerIntMapSetter.set(player, TotcVarBits.tidy_garden, 0)
        setState(CHORES)
    }

    /* The Apothecary and the 'cure' (45 -> 60) */

    private fun ProtectedAccess.hasHat(): Boolean =
        TotcObjs.hats.any { hat -> hat in inv || player.worn.objs.any { it.isType(hat) } }

    private fun ProtectedAccess.title(): String =
        if (player.worn.objs.any { it.isType(TotcObjs.nurses_hat) } || TotcObjs.nurses_hat in inv) "Nurse" else "Doctor"

    private suspend fun ProtectedAccess.apothecary(npc: Npc) {
        val again = state == CURE_KNOWN
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        // The transcript lists the lost-hat branch after the visit's end: split as conds.
                        "If you still have the Doctor/Nurse hat:" to { hasHat() },
                        "If you lost the Doctor/Nurse hat:" to { !hasHat() },
                        "If choosing the Doctor's hat:" to { true },
                        "If choosing the Nurse hat:" to { false },
                    ),
                options =
                    mapOf(
                        "Can you make potions for me?" to { with(QuestTalk) { talkDefault(npc, npc.type) } },
                        "Talk about something else." to { with(QuestTalk) { talkDefault(npc, npc.type) } },
                    ),
                // The transcript's two "If choosing" branches are the player's pick: ask it here.
                boxes =
                    mapOf(
                        "The Apothecary has given you a Doctor's Hat." to {
                            val nurse = choice2("Doctor's hat.", false, "Nurse hat.", true) // Authored (not Wiki).
                            val hat = if (nurse) TotcObjs.nurses_hat else TotcObjs.doctors_hat
                            invAdd(inv, hat, 1, strict = false)
                            if (state == MEDICAL) setState(CURE_KNOWN)
                            if (nurse) mesbox("The Apothecary has given you a Nurse's Hat.")
                            nurse
                        }
                    ),
                rewrites = { it.replace("[Doctor/Nurse]", title()) },
            )
        val section = if (again) "Talking to the Apothecary again" else "Talking to the Apothecary"
        runQuestSection(npc, dialogue, section, hooks, speakers() + ("Apothecary" to npc.type))
    }

    /** Wiki: the hat, white robes (top and bottom), nothing in the weapon or shield slot, a vial of water. */
    private fun ProtectedAccess.disguised(): Boolean {
        val worn = player.worn.objs
        fun wears(types: List<ObjType>) = types.any { type -> worn.any { it.isType(type) } }
        return wears(TotcObjs.hats) &&
            wears(TotcObjs.white_tops) &&
            wears(TotcObjs.white_bottoms) &&
            worn[WEAPON_SLOT] == null &&
            worn[SHIELD_SLOT] == null
    }

    private suspend fun ProtectedAccess.cure(npc: Npc) {
        val ready = disguised() && TotcObjs.vial_water in inv
        val hooks =
            SimpleQuestHooks(
                conditions = mapOf("If not wearing the right equipment:" to { !ready }, "If wearing the right equipment:" to { ready }),
                boxes =
                    mapOf(
                        "You give Unferth the 'potion'." to {
                            invDel(inv, TotcObjs.vial_water, 1)
                            setState(CURED)
                            false
                        }
                    ),
                rewrites = { it.replace("[Doctor/Nurse]", title()) },
            )
        runQuestSection(npc, dialogue, "Returning to Unferth", hooks, speakers())
    }

    /** The present (Wiki Present): two antique lamps (XpLampScript: 2,500 xp, level 30+) and the mouse toy. */
    private suspend fun ProtectedAccess.openPresent() {
        if (inv.freeSpace() < 2) return mes("You need at least two free inventory spaces to open the present.")
        invDel(inv, TotcObjs.present, 1)
        invAdd(inv, TotcObjs.reward_lamp, 2)
        invAdd(inv, TotcObjs.mouse_toy, 1)
    }

    /* The chores (40 -> 45): Wiki "Doing the chores"; the varbit values are Quest Helper's. */

    private fun ScriptContext.chores() {
        onOpLoc1(TotcLocs.bed_unmade) {
            if (state != CHORES) {
                runQuestSection(null, dialogue, "Tidying the house", SimpleQuestHooks(defaultCondition = { true }), speakers())
                return@onOpLoc1
            }
            anim(TotcSeqs.make_bed)
            delay(2)
            VarPlayerIntMapSetter.set(player, TotcVarBits.tidy_house, 1)
            choreDone()
        }
        for (log in TotcObjs.logs) {
            onOpLocU(TotcLocs.fireplace_out, log) {
                if (state != CHORES) return@onOpLocU mes("Nothing interesting happens.")
                invDel(inv, log, 1)
                VarPlayerIntMapSetter.set(player, TotcVarBits.warm_human, 1)
            }
        }
        onOpLocU(TotcLocs.fireplace_wood, TotcObjs.tinderbox) {
            anim(TotcSeqs.light_fire)
            delay(3)
            VarPlayerIntMapSetter.set(player, TotcVarBits.warm_human, 2)
            choreDone()
        }
        // Cake and milk, in either order: 1 empty -> 2 milk / 3 cake -> 4 both.
        onOpLocU(TotcLocs.table_empty, TotcObjs.chocolate_cake) { serve(cake = true) }
        onOpLocU(TotcLocs.table_milk, TotcObjs.chocolate_cake) { serve(cake = true) }
        onOpLocU(TotcLocs.table_empty, TotcObjs.bucket_milk) { serve(cake = false) }
        onOpLocU(TotcLocs.table_cake, TotcObjs.bucket_milk) { serve(cake = false) }
        for (table in TotcLocs.tables) onOpLoc1(table) { inspectTable() }
        onOpLoc1(TotcLocs.bookcase) { searchBookcase() }
        onOpNpcU(TotcNpcs.unferth, TotcObjs.shears) { shear(it.npc) }
        // OSRS takes a hand-in by Use as well as Talk-to.
        for (unferth in TotcNpcs.unferths) {
            onOpNpcU(unferth, TotcObjs.vial_water) { with(QuestTalk) { talkAs(it.npc, npcTypes[unferth]) } }
        }
        onOpNpcU(TotcNpcs.hild, TotcObjs.death_rune) { with(QuestTalk) { talkAs(it.npc, it.npc.type) } }
        onOpNpcU(TotcNpcs.hild, TotcObjs.amulet) { with(QuestTalk) { talkAs(it.npc, it.npc.type) } }
        for (weeds in TotcLocs.weeds) onOpLocU(weeds, TotcObjs.rake) { rake() }
        onOpLocU(TotcLocs.patch_weeded, TotcObjs.potato_seed) { plant() }
        onPlayerTimer(TotcTimers.potatoes) { grow() }
    }

    private suspend fun ProtectedAccess.serve(cake: Boolean) {
        if (state != CHORES) return mes("Nothing interesting happens.")
        val table = player.vars[TotcVarBits.feed_human]
        if (cake) {
            invDel(inv, TotcObjs.chocolate_cake, 1)
            VarPlayerIntMapSetter.set(player, TotcVarBits.feed_human, if (table == TABLE_MILK) TABLE_BOTH else TABLE_CAKE)
        } else {
            invDel(inv, TotcObjs.bucket_milk, 1)
            invAdd(inv, TotcObjs.bucket_empty, 1)
            VarPlayerIntMapSetter.set(player, TotcVarBits.feed_human, if (table == TABLE_CAKE) TABLE_BOTH else TABLE_MILK)
        }
        choreDone()
    }

    private suspend fun ProtectedAccess.searchBookcase() {
        val has = TotcObjs.recipe in inv
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "Searching the bookshelf without having the recipe item:" to { !has && inv.freeSpace() > 0 },
                        "Searching the bookshelf without having the recipe item or open inventory room:" to { !has },
                        "Searching the bookshelf while already having the recipe item:" to { has },
                    ),
                boxes = mapOf("You have found a recipe." to { invAdd(inv, TotcObjs.recipe, 1); false }),
            )
        runQuestSection(null, dialogue, "Bookshelf", hooks, speakers())
    }

    /** The transcript's four Inspect texts (none for milk without cake: that shows the empty one). */
    private suspend fun ProtectedAccess.inspectTable() {
        val table = player.vars[TotcVarBits.feed_human]
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "Inspecting the table before being assigned the chores:" to { table == 0 },
                        "Inspecting the table after being assigned the chores:" to { table == TABLE_EMPTY || table == TABLE_MILK },
                        "Inspecting the table after placing a chocolate cake on it:" to { table == TABLE_CAKE },
                        "Inspecting the table after placing a chocolate cake and milk on it:" to { table == TABLE_BOTH },
                    )
            )
        runQuestSection(null, dialogue, "Table", hooks, speakers())
    }

    /** Wiki: "You will continue this animation until he becomes bald": 4 long -> 8 bald. */
    private suspend fun ProtectedAccess.shear(npc: Npc) {
        if (state != CHORES || player.vars[TotcVarBits.tidy_human] !in HAIR_LONG until BALD) {
            return mes("Nothing interesting happens.")
        }
        faceEntitySquare(npc)
        while (player.vars[TotcVarBits.tidy_human] < BALD) {
            anim(TotcSeqs.shear)
            delay(SHEAR_TICKS)
            VarPlayerIntMapSetter.set(player, TotcVarBits.tidy_human, player.vars[TotcVarBits.tidy_human] + 1)
        }
        choreDone()
    }

    /** One rake per weed stage (0 -> 3), a weeds each, as on a farming patch. */
    private suspend fun ProtectedAccess.rake() {
        if (state != CHORES) return mes("Nothing interesting happens.")
        while (player.vars[TotcVarBits.tidy_garden] < WEEDED) {
            anim(TotcSeqs.rake)
            delay(RAKE_TICKS)
            VarPlayerIntMapSetter.set(player, TotcVarBits.tidy_garden, player.vars[TotcVarBits.tidy_garden] + 1)
            invAdd(inv, TotcObjs.weeds, 1, strict = false)
        }
    }

    private suspend fun ProtectedAccess.plant() {
        if (state != CHORES) return mes("Nothing interesting happens.")
        if (TotcObjs.dibber !in inv) return mes("You need a seed dibber to plant seeds.")
        if (invTotal(inv, TotcObjs.potato_seed) < POTATO_SEEDS) return mes("You need 4 potato seeds to plant this patch.")
        anim(TotcSeqs.dibber)
        delay(3)
        invDel(inv, TotcObjs.potato_seed, POTATO_SEEDS)
        VarPlayerIntMapSetter.set(player, TotcVarBits.tidy_garden, PLANTED)
        player.timer(TotcTimers.potatoes, stageTicks(player))
    }

    private suspend fun ProtectedAccess.grow() {
        val stage = player.vars[TotcVarBits.tidy_garden]
        if (stage !in PLANTED until GROWN) return player.clearTimer(TotcTimers.potatoes)
        VarPlayerIntMapSetter.set(player, TotcVarBits.tidy_garden, stage + 1)
        if (stage + 1 < GROWN) return
        player.clearTimer(TotcTimers.potatoes)
        // Wiki: "Your cat will notify you once it is done, assuming you completed the other chores".
        if (otherChoresDone()) runQuestSection(null, dialogue, "Tending the garden", SimpleQuestHooks(defaultCondition = { true }), speakers())
        choreDone()
    }

    private fun ProtectedAccess.otherChoresDone(): Boolean =
        player.vars[TotcVarBits.tidy_house] == 1 &&
            player.vars[TotcVarBits.warm_human] == 2 &&
            player.vars[TotcVarBits.feed_human] == TABLE_BOTH &&
            player.vars[TotcVarBits.tidy_human] == BALD

    private suspend fun ProtectedAccess.choreDone() {
        if (state != CHORES || !otherChoresDone() || player.vars[TotcVarBits.tidy_garden] != GROWN) return
        setState(CHORES_DONE)
        runQuestSection(null, dialogue, "After finishing the chores", SimpleQuestHooks(), speakers())
    }

    private fun spawnBob(player: Player) {
        val spot = bobSpot(player) ?: return
        spawns.spawn(player, BOB_KEY, TotcNpcs.bob, spot, lifetime = BOB_LIFETIME)
    }

    private fun bobSpot(player: Player): CoordGrid? {
        val state = player.questState(TOTC)
        // Another quest's search (BobSearches) when this one has none (DS2 finds him again).
        val search = bobSearch(state) ?: bobStays(state) ?: return BobSearches.spot(player)
        return BOB_SPOTS[search]
    }

    /* The whisker compass (bob_locator_amulet) */

    private fun ProtectedAccess.openLocator() {
        ifOpenMainModal(TotcInterfaces.locator)
        updateLocator()
    }

    private fun ProtectedAccess.turnNose(step: Int) {
        val current = player.vars[TotcVarBits.locator]
        VarPlayerIntMapSetter.set(player, TotcVarBits.locator, Math.floorMod(current + step, DIRECTIONS))
        updateLocator()
    }

    private fun ProtectedAccess.updateLocator() {
        val bob = bobSpot(player)
        val lit =
            bob != null &&
                (player.coords.chebyshev(bob) <= CLOSE ||
                    player.vars[TotcVarBits.locator] == direction(player.coords, bob))
        ifSetHide(TotcComponents.l_eye, !lit)
        ifSetHide(TotcComponents.r_eye, !lit)
        ifSetHide(TotcComponents.mouth, !lit)
    }

    companion object {
        const val STARTED = 5
        const val HILD_TOLD = 10
        const val AMULET_ENCHANTED = 15
        const val BOB_FOUND = 20
        const val GERTRUDE_ASKED = 25
        const val RELDO_READ = 28
        const val RELDO_DONE = 30
        const val LINEAGE_TOLD = 35
        const val CHORES = 40
        const val CHORES_DONE = 45
        const val MEDICAL = 50
        const val CURE_KNOWN = 55
        const val CURED = 60
        const val BOB_HOME = 65
        private const val WEAPON_SLOT = 3
        private const val SHIELD_SLOT = 5
        /** Wiki: "teleported in front of Unferth's house" (his door, south side). */
        val UNFERTH_DOOR = CoordGrid(2919, 3554, 0)
        const val BALD = 8
        const val TABLE_EMPTY = 1
        const val TABLE_MILK = 2
        const val TABLE_CAKE = 3
        const val TABLE_BOTH = 4
        const val WEEDED = 3
        const val PLANTED = 4
        const val GROWN = 8
        private const val POTATO_SEEDS = 4
        private const val SHEAR_TICKS = 3
        private const val RAKE_TICKS = 4

        /**
         * One growth stage, 375-875 ticks per account. Planted is stage 4 and grown is 8: four
         * stages, so 1,500-3,500 ticks (Wiki: "The patch will take 15–35 minutes to grow").
         */
        fun stageTicks(player: Player): Int = 375 + Math.floorMod(player.userId.toInt() * 31, 501)

        /** `twocats_chores_tidyhuman` 4: the long-haired Unferth (shears take him to 8, bald). */
        const val HAIR_LONG = 4
        val UNFERTH_HOUSE = CoordGrid(2919, 3557, 0)
        const val COMPLETE = 70

        private const val DEATH_RUNES = 5

        // Wiki: Transcript:Hild, the standard dialogue (one at random).
        private val HILD_BEFORE_DP =
            listOf(
                "Let me at 'em!", "Trolls? Schmolls!", "The trolls are coming!", "The trolls took my baby son!",
                "Welcome to Burthorpe!", "Trolls!", "Hello stranger.", "Go away!", "Run!", "Hi!",
                "The Imperial Guard can no longer protect us!", "The White Knights will soon have control!",
            )
        private val HILD_AFTER_DP =
            listOf(
                "I heard about what you did, thank you!", "The White Knights are still going to take over.",
                "I hear the Imperial Guard are preparing an attack!", "Thank you so much!", "Surely we are safe now!",
            )
        // Wiki: Transcript:Hild (the same instructions as the quest's).
        private const val HILD_HOWTO_1 =
            "Using the enchanted amulet is easy; open up the amulet and you'll see a cat's face, use the whiskers to rotate the cats nose. You'll see the nose move and the new direction highlighted. When the nose points in the"
        private const val HILD_HOWTO_2 =
            "direction that Bob is in, the eyes will light up and the mouth will open. You'll need to head in that direction and then check the direction again. If you are very close to Bob then the eyes and mouth will animate no"
        private const val HILD_HOWTO_3 = "matter which way the nose is pointing. That's all there is to it, good luck!"
        private const val DIRECTIONS = 8
        private const val CLOSE = 8
        private const val BOB_KEY = "totc_bob"
        private const val BOB_LIFETIME = 6000

        /** Wiki: Bob's common spots (the quest page's table). */
        val BOB_SPOTS = listOf(CoordGrid(2817, 3442, 0), CoordGrid(3105, 3385, 0), CoordGrid(3188, 3422, 0))

        /** The searches for Bob: the quest states he's looked for at (one spot each). */
        fun bobSearch(state: Int): Int? =
            when (state) {
                AMULET_ENCHANTED -> 0
                30 -> 1
                CURED -> 2
                else -> null
            }

        /**
         * Between searches, where he was last found: Wiki quick guide, "Bob may be in the same location you previously
         * found him", and "you may need to logout and login again to get him to reappear". A login puts him back there
         * (strict run 52144704428: a relog in his first chat left nobody to talk to again).
         */
        fun bobStays(state: Int): Int? =
            when (state) {
                BOB_FOUND, GERTRUDE_ASKED, RELDO_READ -> 0
                LINEAGE_TOLD, CHORES, CHORES_DONE, MEDICAL, CURE_KNOWN -> 1
                else -> null
            }

        /** The nose's eight directions, 0 = north, clockwise. */
        fun direction(from: CoordGrid, to: CoordGrid): Int {
            val angle = Math.toDegrees(atan2((to.x - from.x).toDouble(), (to.z - from.z).toDouble()))
            return Math.floorMod(Math.round(angle / 45.0).toInt(), DIRECTIONS)
        }

        fun isCat(npcName: String?): Boolean =
            npcName != null && (npcName.startsWith("kittenpet") || npcName.startsWith("growncat"))

        fun isCatItem(objName: String): Boolean =
            objName.startsWith("kittenobject") || objName.startsWith("growncatobject")

        private fun catNpcFor(objName: String): String =
            if (objName.startsWith("kittenobject")) objName.replace("kittenobject", "kittenpet")
            else objName.replace("growncatobject", "growncat")

        val TOTC =
            QuestDef(
                name = "A Tail of Two Cats",
                varbit = { TotcVarBits.main },
                complete = COMPLETE,
                questPoints = 2,
                rewards =
                    listOf(
                        "2 Quest Points",
                        "Doctor's or nurse hat",
                        "Present",
                        "5 Kudos",
                    ),
                scrollObj = { TotcObjs.amulet_e },
                listRow = "quest_tailoftwocats",
            )
    }
}

private fun CoordGrid.chebyshev(other: CoordGrid): Int =
    if (level != other.level) Int.MAX_VALUE else maxOf(kotlin.math.abs(x - other.x), kotlin.math.abs(z - other.z))

internal object TotcNpcs : NpcReferences() {
    val unferth = find("twocats_unferth")
    /** twocats_unferth's shown forms by `twocats_chores_tidyhuman` (bald, short, medium, spikey, long). */
    val unferths =
        listOf(
            find("twocats_unferth_bald"), find("twocats_unferth_shorthair"), find("twocats_unferth_mediumhair"),
            find("twocats_unferth_spikeyhair"), find("twocats_unferth_longhair"),
        )
    val hild = find("death_woman_indoors1")
    /** Bob's base type: shown (the `_vis` child) while `bob_invisible` is 0. */
    val bob = find("death_growncat_black")
    val bob_vis = find("death_growncat_black_vis")
    val gertrude = find("gertrude_post")
    /** `reldo` is the multinpc base (twocats_reldo): its shown forms carry Talk-to. */
    val reldos = listOf(find("reldo_normal"), find("reldo_withbook"))
    val sphinx = find("ics_little_sphinx")
    val apothecary = find("apothecary")
    val neite = find("twocats_niete_cutscene")
    val robert = find("twocats_robert_cutscene")
    val dragonkin = find("twocats_dragonkin_cutscene")
    val kbd = find("twocats_kbd_cutscene")
    val adventurer = find("twocats_adventurer_cutscene")
}

internal object TotcObjs : ObjReferences() {
    val amulet = find("ics_little_amulet_of_catspeak")
    val amulet_e = find("twocats_amuletofcatspeak")
    val death_rune = find("deathrune")
    val chores = find("twocats_chores")
    val recipe = find("twocats_recipe")
    val logs: List<ObjType> =
        listOf(find("logs"), find("oak_logs"), find("willow_logs"), find("maple_logs"), find("yew_logs"), find("magic_logs"))
    val tinderbox = find("tinderbox")
    val chocolate_cake = find("chocolate_cake")
    val bucket_milk = find("bucket_milk")
    val bucket_empty = find("bucket_empty")
    val shears = find("shears")
    val rake = find("rake")
    val dibber = find("dibber")
    val potato_seed = find("potato_seed")
    val weeds = find("weeds")
    val doctors_hat = find("twocats_doctors_hat")
    val nurses_hat = find("twocats_nurses_hat")
    val hats = listOf(doctors_hat, nurses_hat)
    /** Wiki Needed: desert shirt, druid's robe top or medical gown; desert robe or druid's robe. */
    val white_tops = listOf(find("desert_shirt"), find("druidrobetop"), find("doctor_gown"))
    val white_bottoms = listOf(find("desert_robe"), find("druidrobebottom"))
    val vial_water = find("vial_water")
    val present = find("twocats_present")
    val reward_lamp = find("twocats_rewardlamp")
    val mouse_toy = find("twocats_mouse_toy")
}

internal object TotcVarBits : VarBitReferences() {
    val main = find("twocats_quest")
    val locator = find("twocats_locator_direction")
    val tidy_human = find("twocats_chores_tidyhuman")
    val tidy_house = find("twocats_chores_tidyhouse")
    val warm_human = find("twocats_chores_warmhuman")
    val feed_human = find("twocats_chores_feedhuman")
    val tidy_garden = find("twocats_chores_tidygarden")
}

internal object TotcInterfaces : InterfaceReferences() {
    val locator = find("bob_locator_amulet")
}

internal object TotcComponents : ComponentReferences() {
    val l_whisker = find("bob_locator_amulet:bob_button_l_whisker")
    val r_whisker = find("bob_locator_amulet:bob_button_r_whisker")
    val l_eye = find("bob_locator_amulet:bob_locator_l_eye")
    val r_eye = find("bob_locator_amulet:bob_locator_r_eye")
    val mouth = find("bob_locator_amulet:bob_locator_mouth")
}

/** The chore locs by their visible variant (loc ops key on it). */
internal object TotcLocs : LocReferences() {
    val bed_unmade = find("twocats_bed_unmade")
    val fireplace_out = find("twocats_fireplace_gone_out")
    val fireplace_wood = find("twocats_fireplace_got_wood")
    val table_bare = find("twocats_table_bare")
    val table_empty = find("twocats_table_empty")
    val table_milk = find("twocats_table_milk")
    val table_cake = find("twocats_table_cake")
    val table_cake_milk = find("twocats_table_cake_milk")
    val tables = listOf(table_bare, table_empty, table_milk, table_cake, table_cake_milk)
    val weeds = listOf(find("twocats_patch_weed3"), find("twocats_patch_weed2"), find("twocats_patch_weed1"))
    val patch_weeded = find("twocats_patch_weeded")
    val bookcase = find("twocats_bookcase")
}

internal object TotcSeqs : SeqReferences() {
    val shear = find("human_shearing_unferth")
    val rake = find("human_farming")
    val dibber = find("human_farming")
    val make_bed = find("human_pickupfloor")
    val light_fire = find("human_createfire")
}

internal object TotcTimers : TimerReferences() {
    /** Custom timer (65670): Unferth's potatoes grow one stage per fire. */
    val potatoes = find("twocats_potatoes")
}
