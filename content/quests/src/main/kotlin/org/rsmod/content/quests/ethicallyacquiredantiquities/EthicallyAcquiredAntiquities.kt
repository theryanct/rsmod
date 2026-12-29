package org.rsmod.content.quests.ethicallyacquiredantiquities

import jakarta.inject.Inject
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.mesanims
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.baseThievingLvl
import org.rsmod.api.player.stat.statAdvance
import org.rsmod.api.player.ui.ifCloseOverlay
import org.rsmod.api.player.ui.ifOpenOverlay
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.childrenofthesun.ChildrenOfTheSun.Companion.CHILDREN_OF_THE_SUN
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.LockedPassages.door
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.questTalk
import org.rsmod.content.quests.framework.runQuestBranch
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.grandmuseum.MuseumDisplay
import org.rsmod.content.quests.grandmuseum.showMuseumDisplay
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour.Companion.ONE_SMALL_FAVOUR
import org.rsmod.content.quests.shieldofarrav.ShieldOfArrav.Companion.SHIELD_OF_ARRAV
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Ethically Acquired Antiquities (OSRS Wiki, its Transcript and Quick guide). Progress is the cache
 * varbit `eaa` with Quest Helper's values (0..36, the quest row's endstate 38):
 * - 0 inspect the empty display in the Grand Museum (Thieving 25, Children of the Sun, Shield of
 *   Arrav) -> 2; 2 Curator Herminius -> 4; 4 the tools behind the display, the display again -> 6;
 * - 6 question a citizen, an academic and a tourist -> 8 (the third one asked saw the thief);
 * - 8 Regulus Cento -> 10; 10 a trader crewmember's favour (the tattered sails) -> 12;
 * - 12 Artima's favour repairs the sails -> 14; 14 the sails to the crew -> 16;
 * - 16 a trader crewmember in Port Sarim -> 18; 18 Betty's notes -> 20; reading them -> 22;
 * - 22 Curator Haig Halen -> 24; 24 his pocket holds the storeroom key, the door -> 26;
 * - 26 the crate holds Xerna's Diadem -> 28; 28 Haig: the Shame-o-meter (30) to 100% -> 32;
 * - 32 Haig's story (34) and the deal -> 36; 36 Herminius' reward -> complete (38).
 *
 * The Shame-o-meter is the cache's `eaa_shameometer` overlay on `eaa_shame` (0..100, the
 * clientscript draws it as a percentage). Authored, unverified step size (the Wiki gives the two
 * option lists but no amounts): each round offers four options from the Transcript's pool (two that
 * raise shame, two that lower it, the Wiki's lists); a raise is +[SHAME_STEP], a lower -[SHAME_STEP]
 * (not below 0); 100% wins; [SHAME_ROUNDS] rounds without it fail (the Transcript's "pish posh"
 * line) and the meter keeps its value for the next try.
 *
 * Simplified (authored): Haig's story at the Grand Museum is its Transcript dialogue, not a
 * cutscene; the visitor who saw the thief is the third one questioned (the Wiki: random per player);
 * Regulus' "Yes please." takes the player to his Varrock landing at once (the Quetzal Transport
 * System ride is its own branch) and Renu's appearance can't be changed yet.
 */
class EthicallyAcquiredAntiquities
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val xpMods: XpModifiers,
    private val random: GameRandom,
    private val eventBus: EventBus,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(EthicallyAcquiredAntiquities::class.java, "eaa") }
    private val herminiusTalk by lazy { QuestDialogue.load(EthicallyAcquiredAntiquities::class.java, "eaa_herminius") }
    private val regulusTalk by lazy { QuestDialogue.load(EthicallyAcquiredAntiquities::class.java, "eaa_regulus") }

    /** Each visitor kind with its flag. */
    private enum class Visitor(val prefix: String) {
        Citizen("varlamore_citizen_"),
        Academic("fortis_academic_"),
        Tourist("varlamore_tourist_"),
    }

    override fun ScriptContext.startup() {
        QuestRewards.register(ETHICALLY_ACQUIRED_ANTIQUITIES) {
            statAdvance(stats.thieving, THIEVING_XP * xpMods.get(player, stats.thieving))
            invAdd(inv, objs.coins, COINS)
        }
        onLocOpLabel(locTypes, EaaLocs.display_empty, "Inspect") { inspectDisplay() }
        onLocOpLabel(locTypes, EaaLocs.display_full, "Inspect") { inspectFullDisplay() }
        onLocOpLabel(locTypes, EaaLocs.tools_investigate, "Investigate") { investigateTools() }
        onLocOpLabel(locTypes, EaaLocs.crate, "Search") { searchCrate() }
        onLocOpLabel(locTypes, EaaLocs.crates, "Search") { section(null, "Searching the two crates") }
        onHeldOpLabel(objTypes, EaaObjs.notes, "Read") { inspectNotes() }
        onOpNpc3(EaaNpcs.haig) { pickpocketHaig() }
        // His Travel: the same trip as his talk's "Yes please.", without the talk.
        onOpNpc3(EaaNpcs.regulus) { telejump(VARROCK_LANDING) }
        // Using the sails on Artima runs the same conversation.
        onOpNpcU(EaaNpcs.artima, EaaObjs.tattered_sail) { questTalk(it.npc, EaaNpcs.artima) }
        with(QuestTalk) {
            register(npcTypes, EaaNpcs.herminius, ETHICALLY_ACQUIRED_ANTIQUITIES, wants = { state in STARTED until COMPLETE }) {
                herminius(it)
            }
            default(npcTypes, EaaNpcs.herminius) { herminiusStandard(it) }
            register(npcTypes, EaaNpcs.regulus, ETHICALLY_ACQUIRED_ANTIQUITIES, wants = { state in VISITORS_ASKED until COMPLETE }) {
                regulus(it)
            }
            default(npcTypes, EaaNpcs.regulus) { regulusStandard(it) }
            register(npcTypes, EaaNpcs.artima, ETHICALLY_ACQUIRED_ANTIQUITIES, wants = { wantsArtima() }) { artima(it) }
            register(npcTypes, EaaNpcs.betty, ETHICALLY_ACQUIRED_ANTIQUITIES, wants = { state in NOTES_ASKED until COMPLETE }) {
                betty(it)
            }
            register(npcTypes, EaaNpcs.haig, ETHICALLY_ACQUIRED_ANTIQUITIES, wants = { state in HAIG_MET - 2 until COMPLETE }) {
                haig(it)
            }
            for (type in npcTypes.values) {
                val name = type.internalName ?: continue
                if (name.startsWith(CREW_PREFIX) || name.startsWith(STAN_PREFIX)) {
                    register(npcTypes, type, ETHICALLY_ACQUIRED_ANTIQUITIES, wants = { wantsCrew() }) { crew(it) }
                }
                val visitor = Visitor.entries.firstOrNull { name.startsWith(it.prefix) } ?: continue
                register(npcTypes, type, ETHICALLY_ACQUIRED_ANTIQUITIES, wants = { wantsVisitor() }) { visitor(it, visitor) }
            }
        }
        door(
            locTypes,
            EaaLocs.storeroom_door,
            ETHICALLY_ACQUIRED_ANTIQUITIES,
            key = EaaObjs.key,
            unlocked = { false },
            unlock = { if (state == HAIG_MET) setState(STOREROOM) },
            onLocked = { mes("The door is locked.") }, // Authored (not Wiki).
        )
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(ETHICALLY_ACQUIRED_ANTIQUITIES)

    private fun ProtectedAccess.setState(value: Int) = player.setQuestState(ETHICALLY_ACQUIRED_ANTIQUITIES, value)

    private fun ProtectedAccess.bit(varbit: VarBitType): Int = vars[varbit]

    private fun ProtectedAccess.setBit(varbit: VarBitType, value: Int) = VarPlayerIntMapSetter.set(player, varbit, value)

    private suspend fun ProtectedAccess.section(npc: Npc?, title: String, hooks: SimpleQuestHooks = SimpleQuestHooks()) =
        runQuestSection(npc, dialogue, title, hooks)

    /** The npc's ordinary conversation (shop, Fossil Island, ...) for a quest menu's quest=no option. */
    private suspend fun ProtectedAccess.ordinary(npc: Npc) = with(QuestTalk) { talkDefault(npc, npc.type) }

    private fun ProtectedAccess.meetsRequirements(): Boolean =
        player.baseThievingLvl >= THIEVING_LEVEL &&
            player.isQuestComplete(CHILDREN_OF_THE_SUN) &&
            player.isQuestComplete(SHIELD_OF_ARRAV)

    /* The Grand Museum: the display, the tools and Curator Herminius */

    private suspend fun ProtectedAccess.inspectDisplay() {
        when {
            state >= COMPLETE -> mesbox(SIGN_RECOVERED) // Wiki: Transcript:Xerna's Diadem.
            state == 0 -> {
                mesbox(SIGN_STOLEN) // Wiki: Transcript:Xerna's Diadem.
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player does not meet the quest requirements:" to { !meetsRequirements() },
                                "If the player meets the quest requirements:" to { meetsRequirements() },
                            ),
                        options = mapOf("Yes." to { if (state == 0) setState(STARTED) }),
                    )
                section(null, "Inpecting the empty display", hooks)
            }
            state == INVESTIGATE && bit(EaaVarBits.investigated_tools) == 1 -> {
                setBit(EaaVarBits.investigated_display, 1)
                setState(VISITORS)
                section(null, "Inpecting the empty display once more")
            }
            else -> mesbox(SIGN_STOLEN) // Wiki: Transcript:Xerna's Diadem.
        }
    }

    /**
     * The Grand Museum's displays open `fortis_museum` (Wiki, Kualti Daggers: "inspecting any variant will show
     * an interface containing the display"), so the recovered diadem's card shows there like the others'.
     * Text: Wiki Transcript:Xerna's Diadem ("Inspecting with the diadem on display"), its two paragraphs.
     */
    private fun ProtectedAccess.inspectFullDisplay() = showMuseumDisplay(DIADEM_DISPLAY)

    private suspend fun ProtectedAccess.investigateTools() {
        if (state != INVESTIGATE) return
        setBit(EaaVarBits.investigated_tools, 1)
        section(null, "Investigating the tools on ground")
    }

    /** Herminius' standard topics (Transcript:Curator Herminius) for the quest menus' quest=no options. */
    private fun ProtectedAccess.herminiusTopics(npc: Npc): Map<String, suspend () -> Unit> =
        HERMINIUS_TOPICS.associateWith { label -> suspend { runQuestBranch(npc, herminiusTalk, "Standard dialogue", label) } }

    private suspend fun ProtectedAccess.herminiusStandard(npc: Npc) =
        runQuestSection(npc, herminiusTalk, "Standard dialogue")

    private suspend fun ProtectedAccess.herminius(npc: Npc) {
        val topics = herminiusTopics(npc)
        when (state) {
            STARTED ->
                section(
                    npc,
                    "Talking to Curator Herminius",
                    SimpleQuestHooks(
                        options = topics + ("Could you tell me more about that empty display?" to { if (state == STARTED) setState(INVESTIGATE) })
                    ),
                )
            in INVESTIGATE until HERMINIUS_DONE ->
                section(
                    npc,
                    "Talking to Curator Herminius (2)",
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player has not finished investigating:" to { state < VISITORS_ASKED },
                                "If the player has learned about the suspicious person:" to { state == VISITORS_ASKED },
                                "If the player has talking to Regulus Cento:" to { state in REGULUS_ASKED until DIADEM_FOUND },
                                "If the player has found Xerna's Diadem:" to { state >= DIADEM_FOUND },
                            ),
                        options = topics,
                    ),
                )
            HERMINIUS_DONE -> {
                var asked = false
                val full = { inv.isFull() && !carries(objs.coins) }
                section(
                    npc,
                    "Talking to Curator Herminius (3)",
                    SimpleQuestHooks(
                        conditions = mapOf("If the player's inventory is full:" to full),
                        options = topics + ("About that empty display..." to { asked = true }),
                    ),
                )
                if (asked && !full() && state == HERMINIUS_DONE) completeQuest(ETHICALLY_ACQUIRED_ANTIQUITIES)
            }
        }
    }

    /* The visitors */

    private fun ProtectedAccess.wantsVisitor(): Boolean =
        state == VISITORS && player.coords.chebyshevDistance(MUSEUM) <= MUSEUM_RADIUS

    private fun visitorBit(visitor: Visitor): VarBitType =
        when (visitor) {
            Visitor.Citizen -> EaaVarBits.questioned_citizen
            Visitor.Academic -> EaaVarBits.questioned_academic
            Visitor.Tourist -> EaaVarBits.questioned_tourist
        }

    private suspend fun ProtectedAccess.visitor(npc: Npc, visitor: Visitor) {
        setBit(visitorBit(visitor), 1)
        val asked = Visitor.entries.count { bit(visitorBit(it)) == 1 }
        if (asked < Visitor.entries.size) {
            section(npc, "Talking to an academic, citizen or tourist that didn't see anything")
            return
        }
        // Authored: the third one asked saw the thief (the Transcript's two lead variants).
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the correct NPC was a citizen:" to { visitor != Visitor.Tourist },
                        "If the correct NPC was a tourist:" to { visitor == Visitor.Tourist },
                    )
            )
        setState(VISITORS_ASKED)
        section(npc, "Talking to a tourist", hooks)
    }

    /* Regulus Cento */

    private fun ProtectedAccess.regulusOptions(): Map<String, suspend () -> Unit> =
        mapOf(
            "Yes please." to { telejump(VARROCK_LANDING) },
            // Authored (not Wiki): the Quetzal Transport System branch builds Renu's looks.
            "I'd like to change Renu's appearance." to { mes("Renu's appearance can't be changed yet.") },
        )

    private suspend fun ProtectedAccess.regulusStandard(npc: Npc) =
        runQuestSection(npc, regulusTalk, "Talking after being told about the Tullus twins", SimpleQuestHooks(options = regulusOptions()))

    private suspend fun ProtectedAccess.regulus(npc: Npc) {
        if (state == VISITORS_ASKED) {
            val options = regulusOptions() + ("Have you seen anybody suspicious around?" to { if (state == VISITORS_ASKED) setState(REGULUS_ASKED) })
            section(npc, "Talking to Regulus Cento", SimpleQuestHooks(options = options))
        } else {
            section(npc, "Talking to Regulus Cento again", SimpleQuestHooks(options = regulusOptions()))
        }
    }

    /* The trader crew (Fortis and Port Sarim) */

    private fun ProtectedAccess.inSarim(): Boolean = player.coords.x >= SARIM_WEST

    private fun ProtectedAccess.wantsCrew(): Boolean =
        if (inSarim()) state in SARIM_CREW until COMPLETE else state in REGULUS_ASKED until COMPLETE

    private fun ProtectedAccess.giveTatteredSails() {
        if (!inv.isFull()) invAdd(inv, EaaObjs.tattered_sail, 1)
    }

    private suspend fun ProtectedAccess.crew(npc: Npc) {
        val ordinary: Map<String, suspend () -> Unit> =
            mapOf("Yes, who are you?" to { ordinary(npc) }, "Yes, I would like to charter a ship." to { ordinary(npc) })
        if (inSarim()) {
            if (state == SARIM_CREW) {
                section(
                    npc,
                    "Talking to a trader crewmember in Port Sarim",
                    SimpleQuestHooks(options = ordinary + ("Have you seen a grey-haired man with a case?" to { if (state == SARIM_CREW) setState(NOTES_ASKED) })),
                )
            } else {
                section(npc, "Talking to a trader crewmember in Port Sarim again", SimpleQuestHooks(options = ordinary))
            }
            return
        }
        val osf = player.isQuestComplete(ONE_SMALL_FAVOUR)
        val accept: suspend () -> Unit = {
            if (state == REGULUS_ASKED) {
                setBit(EaaVarBits.crewmember_favour_asked, 1)
                setState(SAILS)
            }
        }
        val favourConditions =
            mapOf(
                "If the player hasn't completed One Small Favour:" to { !osf },
                "If the player has completed One Small Favour:" to { osf },
                "If the player's inventory is full:" to { inv.isFull() },
                "If the player has room in their inventory:" to { !inv.isFull() },
            )
        when {
            state == REGULUS_ASKED && bit(EaaVarBits.crewmember_favour_asked) == 0 ->
                section(
                    npc,
                    "Talking to a trader crewmember",
                    SimpleQuestHooks(
                        conditions = favourConditions,
                        options =
                            ordinary +
                                mapOf(
                                    "Sure. What do you need?" to accept,
                                    "As long as it is just the one favour..." to accept,
                                    "Not right now." to { setBit(EaaVarBits.crewmember_favour_asked, 1) },
                                ),
                        boxes = mapOf("The trader hands you some old tattered sails." to { giveTatteredSails(); false }),
                    ),
                )
            state == REGULUS_ASKED ->
                section(
                    npc,
                    "Talking to a trader crewmember after declining doing the favour",
                    SimpleQuestHooks(
                        conditions = favourConditions,
                        options = ordinary + mapOf("Sure. What do you need?" to accept, "As long as it is just the one favour..." to accept),
                        boxes = mapOf("The trader hands you some old tattered sails." to { giveTatteredSails(); false }),
                    ),
                )
            state == SAILS_FIXED && carries(EaaObjs.fixed_sail) ->
                section(
                    npc,
                    "Talking to a trader crewmember with the sails",
                    SimpleQuestHooks(
                        options = ordinary,
                        boxes =
                            mapOf(
                                "You hand the newly fixed sails over to the trader." to {
                                    invDel(inv, EaaObjs.fixed_sail, 1)
                                    setBit(EaaVarBits.given_sails, 1)
                                    setState(SARIM_CREW)
                                    false
                                }
                            ),
                    ),
                )
            state == SAILS || state == SAILS_FIXED -> {
                val hasSails = carries(EaaObjs.tattered_sail) || carries(EaaObjs.fixed_sail)
                section(
                    npc,
                    "Talking to trader crewmember after agreeing to the favour",
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "The player has the sails:" to { hasSails },
                                "The player lost the sails:" to { !hasSails && !inv.isFull() },
                                "The player's inventory is full:" to { !hasSails && inv.isFull() },
                            ),
                        options = ordinary,
                        boxes = mapOf("The trader hands you some old tattered sails." to { giveTatteredSails(); false }),
                    ),
                )
            }
            else -> section(npc, "Talking to a trader crewmember after having returned the sails", SimpleQuestHooks(options = ordinary))
        }
    }

    /* Artima */

    private fun ProtectedAccess.wantsArtima(): Boolean =
        carries(EaaObjs.tattered_sail) && (state == SAILS || (state == SAILS_FIXED && !carries(EaaObjs.fixed_sail)))

    private suspend fun ProtectedAccess.artima(npc: Npc) {
        val fix: suspend () -> Boolean = {
            if (carries(EaaObjs.tattered_sail)) {
                invDel(inv, EaaObjs.tattered_sail, 1)
                invAdd(inv, EaaObjs.fixed_sail, 1)
                setBit(EaaVarBits.fixed_sails, 1)
                if (state == SAILS) setState(SAILS_FIXED)
            }
            false
        }
        val options: Map<String, suspend () -> Unit> =
            mapOf("What do you have?" to { ordinary(npc) }, "Maybe later." to { setBit(EaaVarBits.crafting_favour_asked, 1) })
        val title =
            when {
                state == SAILS_FIXED -> "Talking to Artima after losing the repaired sails"
                bit(EaaVarBits.crafting_favour_asked) == 1 -> "Talking to Artima after declining doing the favour"
                else -> "Talking to Artima"
            }
        section(npc, title, SimpleQuestHooks(options = options, boxes = mapOf("Artima has repaired the sails for you." to fix)))
    }

    /* Betty and her notes */

    private fun ProtectedAccess.giveNotes(): Boolean {
        invAdd(inv, EaaObjs.notes, 1)
        setBit(EaaVarBits.given_notes, 1)
        if (state == NOTES_ASKED) setState(NOTES)
        return false
    }

    private suspend fun ProtectedAccess.betty(npc: Npc) {
        val ordinary: Map<String, suspend () -> Unit> =
            mapOf("Can I see your wares?" to { ordinary(npc) }, "Could I buy some more pink dye?" to { ordinary(npc) })
        val space =
            mapOf(
                "If the player has room in their inventory:" to { !inv.isFull() },
                "If the player's inventory is full:" to { inv.isFull() },
            )
        val notesBox = mapOf<String, suspend () -> Boolean>("Betty hands you the notes that she'd taken about the strange rune order." to { giveNotes() })
        when {
            state == NOTES_ASKED -> section(npc, "Talking to Betty", SimpleQuestHooks(conditions = space, options = ordinary, boxes = notesBox))
            state >= HAIG_MET && bit(EaaVarBits.betty_told_about_note) == 0 ->
                section(
                    npc,
                    "Talking to Betty again after visiting Curator Haig Halen",
                    SimpleQuestHooks(
                        options = ordinary + ("I managed to decipher those notes." to { setBit(EaaVarBits.betty_told_about_note, 1) })
                    ),
                )
            else ->
                section(
                    npc,
                    "Talking to Betty again",
                    SimpleQuestHooks(
                        conditions = space + mapOf("If the player has the notes:" to { carries(EaaObjs.notes) }, "If the player lost the notes:" to { !carries(EaaObjs.notes) }),
                        options = ordinary,
                        boxes = notesBox,
                    ),
                )
        }
    }

    private suspend fun ProtectedAccess.inspectNotes() {
        // Wiki: Transcript:Betty's notes.
        mesbox("One that lets me travel, but not fight.<br><br>Three that are needed to grab, but not weaken.")
        mesbox("One that doesn't make fruit, but instead makes gold.") // Wiki: Transcript:Betty's notes.
        if (state == NOTES) {
            setState(HAIG_NEXT)
            section(null, "Inspecting Betty's notes for the first time")
        }
    }

    /* The Varrock Museum: Haig, his pocket, the storeroom */

    private suspend fun ProtectedAccess.haig(npc: Npc) {
        val ordinary: Map<String, suspend () -> Unit> =
            HAIG_TOPICS.associateWith { suspend { ordinary(npc) } }
        when (state) {
            HAIG_NEXT ->
                section(
                    npc,
                    "Talking to Curtor Haig Halen",
                    SimpleQuestHooks(options = ordinary + ("I'm looking for Xerna's Diadem." to { if (state == HAIG_NEXT) setState(HAIG_MET) })),
                )
            HAIG_MET,
            STOREROOM -> section(npc, "Talking to Haig again", SimpleQuestHooks(options = ordinary))
            DIADEM_FOUND,
            SHAMING,
            SHAMED,
            STORY -> interrogate(npc, ordinary)
            HERMINIUS_DONE -> section(npc, "Talking to Curator Haig Halen after arranging the diadem's return", SimpleQuestHooks(options = ordinary))
        }
    }

    private suspend fun ProtectedAccess.pickpocketHaig() {
        val window = state in HAIG_MET until COMPLETE || state >= COMPLETE
        if (!window || carries(EaaObjs.key)) {
            mes("You can't find anything worth stealing.") // Authored (not Wiki).
            return
        }
        if (inv.isFull()) {
            mes("You don't have enough inventory space.")
            return
        }
        invAdd(inv, EaaObjs.key, 1)
        section(null, "Pickpocketing Curator Haig Halen")
    }

    private suspend fun ProtectedAccess.searchCrate() {
        when {
            state == STOREROOM -> {
                if (inv.isFull()) {
                    mes("You don't have enough inventory space.")
                    return
                }
                invAdd(inv, EaaObjs.diadem, 1)
                setBit(EaaVarBits.crate_search, 1)
                setState(DIADEM_FOUND)
                section(null, "Searching the crate")
            }
            state in DIADEM_FOUND until HERMINIUS_DONE && !carries(EaaObjs.diadem) && !inv.isFull() -> {
                invAdd(inv, EaaObjs.diadem, 1)
                section(null, "Searching the crate")
            }
            // Authored (not Wiki).
            else -> mes("You search the crate but find nothing of interest.")
        }
    }

    /* The Shame-o-meter */

    private class Interrogation(
        val greeting: QuestDialogue.Node.Line,
        val intro: List<QuestDialogue.Node.Line>,
        val pool: List<QuestDialogue.Node.Option>,
        val closing: QuestDialogue.Node.Line,
        val fail: List<QuestDialogue.Node.Line>,
        val success: List<QuestDialogue.Node.Line>,
    )

    private val interrogation by lazy {
        val title = INTERROGATION_TITLE
        val nodes = dialogue.branch(title, DIADEM_OPTION)
        val pool = nodes.filterIsInstance<QuestDialogue.Node.Option>()
        val after = nodes.dropWhile { it !is QuestDialogue.Node.Option }.dropWhile { it is QuestDialogue.Node.Option }
        val conds = after.filterIsInstance<QuestDialogue.Node.Cond>()
        fun lines(cond: String) =
            conds.first { it.text.startsWith(cond) }.children.filterIsInstance<QuestDialogue.Node.Line>()
        Interrogation(
            greeting = dialogue.section(title).filterIsInstance<QuestDialogue.Node.Line>().first(),
            intro = nodes.takeWhile { it !is QuestDialogue.Node.Select && it !is QuestDialogue.Node.Option }.filterIsInstance<QuestDialogue.Node.Line>(),
            pool = pool,
            closing = after.filterIsInstance<QuestDialogue.Node.Line>().first(),
            fail = lines("If the player fails"),
            success = lines("If the player is successful"),
        )
    }

    private suspend fun ProtectedAccess.say(npc: Npc, line: QuestDialogue.Node.Line) {
        if (line.speaker.equals("Player", ignoreCase = true)) {
            chatPlayer(mesanims.neutral, line.text)
        } else {
            chatNpc(npc, mesanims.neutral, line.text)
        }
    }

    private suspend fun ProtectedAccess.interrogate(npc: Npc, ordinary: Map<String, suspend () -> Unit>) {
        val start = state
        val talk = interrogation
        // Read the greeting from its transcript section each time (the lookup is what records the
        // section for the shared-npc probes; the rest comes from the parsed interrogation).
        say(npc, dialogue.section(INTERROGATION_TITLE).filterIsInstance<QuestDialogue.Node.Line>().first())
        // The Transcript's menu: Fossil Island, the diadem, then Haig's other topics.
        val labels = listOf(HAIG_TOPICS[0], DIADEM_OPTION) + HAIG_TOPICS.drop(1)
        val label = labels[menu("Select an option", hotkeys = false, choices = labels)]
        if (label != DIADEM_OPTION) {
            ordinary.getValue(label).invoke()
            return
        }
        say(npc, talk.intro.first())
        if (start < SHAMED) {
            for (line in talk.intro.drop(1)) say(npc, line)
            if (state == DIADEM_FOUND) setState(SHAMING)
            if (!shame(npc, talk)) return
        }
        storyAndDeal(npc, talk)
    }

    /** One interrogation: true once the meter reaches 100%. */
    private suspend fun ProtectedAccess.shame(npc: Npc, talk: Interrogation): Boolean {
        player.ifOpenOverlay(EaaInterfaces.shameometer, components.toplevel_target_overlay_hud, eventBus)
        try {
            val raises = talk.pool.filter { it.label in SHAME_RAISES }
            val lowers = talk.pool.filter { it.label !in SHAME_RAISES }
            repeat(SHAME_ROUNDS) {
                val offered = shuffle(pick(raises, 2) + pick(lowers, 2))
                val picked = offered[menu("Select an option", hotkeys = false, choices = offered.map { it.label })]
                for (line in picked.children.filterIsInstance<QuestDialogue.Node.Line>()) say(npc, line)
                val delta = if (picked.label in SHAME_RAISES) SHAME_STEP else -SHAME_STEP
                setBit(EaaVarBits.shame, (bit(EaaVarBits.shame) + delta).coerceIn(0, SHAME_MAX))
                if (bit(EaaVarBits.shame) >= SHAME_MAX) {
                    say(npc, talk.closing)
                    setState(SHAMED)
                    return true
                }
            }
            say(npc, talk.closing)
            for (line in talk.fail) say(npc, line)
            return false
        } finally {
            player.ifCloseOverlay(EaaInterfaces.shameometer, eventBus)
        }
    }

    private fun <T> pick(from: List<T>, count: Int): List<T> = shuffle(from).take(count)

    /** Fisher-Yates with the injected [GameRandom] (seedable in tests). */
    private fun <T> shuffle(from: List<T>): List<T> {
        val out = from.toMutableList()
        for (i in out.indices.reversed()) {
            val j = random.of(i + 1)
            val tmp = out[i]
            out[i] = out[j]
            out[j] = tmp
        }
        return out
    }

    private suspend fun ProtectedAccess.storyAndDeal(npc: Npc, talk: Interrogation) {
        val lines = talk.success
        // "Well..." opens Haig's story at the Grand Museum (the Transcript's cutscene).
        val story = lines.indexOfFirst { it.text == "Well..." }
        for ((index, line) in lines.withIndex()) {
            say(npc, line)
            if (index == story && state == SHAMED) setState(STORY)
        }
        if (state == STORY) {
            invDel(inv, EaaObjs.diadem, invTotal(inv, EaaObjs.diadem))
            setState(HERMINIUS_DONE)
        }
    }

    companion object {
        private const val INTERROGATION_TITLE = "Talking to Curator Haig Halen after finding the diadem"

        const val STARTED = 2
        const val INVESTIGATE = 4
        const val VISITORS = 6
        const val VISITORS_ASKED = 8
        const val REGULUS_ASKED = 10
        const val SAILS = 12
        const val SAILS_FIXED = 14
        const val SARIM_CREW = 16
        const val NOTES_ASKED = 18
        const val NOTES = 20
        const val HAIG_NEXT = 22
        const val HAIG_MET = 24
        const val STOREROOM = 26
        const val DIADEM_FOUND = 28
        const val SHAMING = 30
        const val SHAMED = 32
        const val STORY = 34
        const val HERMINIUS_DONE = 36
        const val COMPLETE = 38

        private const val THIEVING_LEVEL = 25
        private const val THIEVING_XP = 6_000.0
        private const val COINS = 5_000

        /** Authored, unverified (the Wiki gives no amounts): five net raises fill the meter. */
        const val SHAME_STEP = 20
        const val SHAME_MAX = 100

        /** Authored, unverified: rounds before Haig has had enough. */
        const val SHAME_ROUNDS = 10

        private const val CREW_PREFIX = "sailing_transport_trader_stan_crew_"
        private const val STAN_PREFIX = "sailing_transport_trader_stan_base"

        /** West edge of Port Sarim's docks: east of it the crew are Port Sarim's. */
        private const val SARIM_WEST = 2900
        private const val MUSEUM_RADIUS = 15

        /** Quest Helper's visitor step (the Grand Museum's ground floor). */
        val MUSEUM = CoordGrid(1712, 3165, 0)

        /** Wiki: Regulus Cento's Varrock map (3281, 3413). */
        val VARROCK_LANDING = CoordGrid(3281, 3413, 0)

        private const val SIGN_STOLEN =
            "Be aware that the diadem normally displayed here was recently stolen. The Grand Museum is willing to pay " +
                "a high price for information that leads to its return."
        private const val SIGN_RECOVERED =
            "Be aware that the diadem normally displayed here was recently stolen. However, thanks to a helpful " +
                "adventurer, the diadem has been recovered and will soon be back on display."

        private const val DIADEM_OPTION = "I found Xerna's Diadem..."

        /** Wiki: Transcript:Xerna's Diadem ("Inspecting with the diadem on display"); title: the loc's name. */
        private val DIADEM_DISPLAY =
            MuseumDisplay(
                EaaLocs.display_full,
                "Xerna's Diadem",
                listOf(
                    "The diadem on display here dates back to the earliest days of Varlamore. It was made for the hero " +
                        "Xerna and it is believed she wore it when she wed her long-time companion, Quoatlos.",
                    "While the diadem was safely displayed here for many years, it was recently stolen by an unknown " +
                        "party. However, thanks to a helpful adventurer, the diadem was quickly recovered.",
                ),
            )

        private val HERMINIUS_TOPICS =
            listOf(
                "Could you tell me more about the early history of Varlamore?",
                "Could you tell me more about religion in Varlamore?",
                "Could you tell me more about Varlamore's recent history?",
                "Thanks. If I have any questions, I'll be sure to ask.",
            )

        /** Haig's ordinary topics, Fossil Island first (the Transcript's menu). */
        private val HAIG_TOPICS =
            listOf(
                "Talk about Fossil Island.",
                "Have you any interesting news?",
                "Do you know where I could find any treasure?",
                "How do I get a medallion?",
            )

        /** Wiki "Options which increase shame" (Ethically Acquired Antiquities, the in-depth guide). */
        val SHAME_RAISES =
            setOf(
                "A real historian would never steal!",
                "Are you even a real historian, or just a petty criminal?",
                "Aren't you embarrassed to have stolen items in your collection?",
                "Did you know Varlamore sends thieves to the Colosseum?",
                "Do you really think you did the right thing?",
                "Do your colleagues know what you've done? What do they think?",
                "Hand that artefact back this instant!",
                "How will Varlamorians learn their history now?",
                "How would you feel if someone came in here and stole all your stuff?",
                "I guess you were just in it for the glory, were you?",
                "I thought archaeology was cool. I didn't realise it was just thieving!",
                "If you're looking for stolen goods, I can get my hands on plenty.",
                "Is everything here stolen from other museums?",
                "Just give it back already!",
                "Look me in the eye and tell me you did the right thing.",
                "Nobody wants to see stolen goods on display!",
                "So can anyone just go around stealing and call it archaeology?",
                "Stealing is against the law!",
                "Stealing is stealing, no matter how you try to justify it.",
                "Think of the Varlamorian children who won't get to see this artefact.",
                "This is stealing! Thieving! Taking what's not yours!",
                "Varlamore might close their lands again after this.",
                "Varlamore might never let you and your colleagues visit again!",
                "You can't justify theft by saying it's for preservation.",
                "You could have damaged the artefact!",
                "You ought to be ashamed.",
                "You should give Varlamore a chance before stealing their stuff.",
                "You're a disgrace to your entire profession!",
                "You're a loose cannon.",
                "You're hoarding artefacts, but you should be sharing them!",
                "You're not above the law! You stole this stuff!",
                "You're setting a terrible example.",
                "You're supposed to protect history, not steal it!",
                "You've betrayed the trust of Varlamore.",
                "You've committed a crime.",
            )

        val ETHICALLY_ACQUIRED_ANTIQUITIES =
            QuestDef(
                name = "Ethically Acquired Antiquities",
                varbit = { EaaVarBits.quest },
                complete = COMPLETE,
                questPoints = 1,
                rewards = listOf("6,000 Thieving XP", "5,000 coins"),
                scrollObj = { EaaObjs.diadem },
                listRow = "quest_ethicallyacquiredantiquities",
            )
    }
}

internal object EaaNpcs : NpcReferences() {
    val herminius = find("fortis_museum_curator")
    val regulus = find("vmq2_quetzal_keeper_fortis")
    val artima = find("fortis_shop_crafting")
    val betty = find("betty")
    val haig = find("curator")
}

internal object EaaLocs : LocReferences() {
    val display_empty = find("civitas_museum_display_diadem_empty")
    val display_full = find("civitas_museum_display_diadem_full")
    val tools_investigate = find("eaa_tools_investigate")
    val storeroom_door = find("vm_store_room_door")
    val crate = find("eaa_large_crate")
    val crates = find("eaa_large_crates")
}

internal object EaaObjs : ObjReferences() {
    val tattered_sail = find("eaa_tattered_sail")
    val fixed_sail = find("eaa_fixed_sail")
    val notes = find("eaa_rune_order")
    val key = find("eaa_store_room_key")
    val diadem = find("eaa_diadem")
}

internal object EaaInterfaces : InterfaceReferences() {
    val shameometer = find("eaa_shameometer")
}

internal object EaaVarBits : VarBitReferences() {
    val quest = find("eaa")
    val investigated_tools = find("eaa_investigated_tools")
    val investigated_display = find("eaa_investigated_display")
    val questioned_citizen = find("eaa_questioned_citizen")
    val questioned_tourist = find("eaa_questioned_tourist")
    val questioned_academic = find("eaa_questioned_academic")
    val shame = find("eaa_shame")
    val crewmember_favour_asked = find("eaa_crewmember_favour_asked")
    val crafting_favour_asked = find("eaa_crafting_favour_asked")
    val given_sails = find("eaa_given_sails")
    val fixed_sails = find("eaa_fixed_sails")
    val betty_told_about_note = find("eaa_betty_told_about_note")
    val given_notes = find("eaa_given_notes")
    val diadem = find("eaa_diadem")
    val crate_search = find("eaa_crate_search")
}
