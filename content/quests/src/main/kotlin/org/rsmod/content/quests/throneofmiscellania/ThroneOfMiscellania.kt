package org.rsmod.content.quests.throneofmiscellania

import jakarta.inject.Inject
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.seqs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.events.PlayEmote
import org.rsmod.api.player.events.StatAdvanced
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.questTalk
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.fremenniktrials.FremennikTrials.Companion.FREMENNIK_TRIALS
import org.rsmod.content.quests.fremenniktrials.fremennikName
import org.rsmod.content.quests.heroesquest.HeroesQuest.Companion.HEROES_QUEST
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.seq.SeqType
import org.rsmod.game.type.stat.StatType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Throne of Miscellania (OSRS Wiki). Cache quest varp `misc_quest`, end state 100 (dbrow
 * `quest_throneofmiscellania` column 19; `misc_advisor_ghrim` switches from its `_1op` child to
 * `_2ops` at 100; no other decoded Miscellania npc keys on it, so 1-99 are ours). Heroes' Quest and The
 * Fremennik Trials to start. Rewards (Wiki + dbrow column 33): 1 QP, 1,000 Woodcutting, Mining,
 * Fishing and Farming XP, and the Kingdom (state only: Managing Miscellania isn't built).
 * Stages:
 * - 10 King Vargas (castle 1st floor) makes you a candidate for regent: win the trust of Prince
 *   Brand or Princess Astrid (server varp `tom_progress` holds the heir, the courtship milestones,
 *   trust and marriage), negotiate peace with Etceteria and win the people's support.
 * - Courtship (any time after 10): the cache's own `misc_s1_d1`...`misc_s3_d3` bits record each
 *   transcript "Dialogue N" answered correctly; set 1, then flowers (`misc_s1_give`) and Clap/Cheer
 *   for Brand or a dance for Astrid (`misc_s1_emote`); the formal introduction; set 2, then a cake
 *   for Brand or a bow for Astrid (`misc_s2_give`); "running the kingdom"; set 3, then Blow Kiss
 *   (`misc_s3_emote`) and a ring: trust (optionally marriage).
 * - 20 Queen Sigrid (Etceteria castle) wants Etceteria recognised; 30 Vargas wants her anthem
 *   changed; 40 she wants a new one; 50 Prince Brand writes the awful anthem; 60 Advisor Ghrim
 *   corrects it; 70 Sigrid signs a treaty; 80 Vargas needs a giant pen (Derrik turns an iron bar
 *   into a giant nib, the nib on logs makes the pen); 90 signed (needs the heir's trust).
 * - 90 public support (`misc_approval`, 0-127, shown as a percentage): starts at 25%, 75% needed.
 *   Every Woodcutting, Mining, Fishing or Farming action on Miscellania (x 2496-2589 in z row 60) and every
 *   bunch of flowers bought from the Flower Girl adds 1 point. Vargas then crowns you (100).
 *
 * Simplified: the approval meter (`misc_affection`) is only a counter; progress is the fixed
 * sequence above (a wrong answer just leaves that "Dialogue N" to retry, nothing is lost). Emote
 * reactions are the npc's overhead text (`PlayEmote` fires inside the emote's own access). Support
 * from killing or stealing isn't modelled, nor are the 10,000 coins in the coffers (`misc_coffers` units
 * unconfirmed). Ghrim's "What am I meant to be doing again?" and "Is
 * there anything else you can tell me?" in later sections run the first section's branch (the
 * Wiki's bare "above"). The throne room doors stay with the transport fallback (the guard grants
 * the audience in talk only). Switching heir before trust resets the courtship; after trust it
 * keeps it (Wiki: "you may switch as many times as you want"). Lines marked "Authored (not Wiki)"
 * fill gaps (the Flower Girl has no transcript).
 */
class ThroneOfMiscellania
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objRepo: ObjRepository,
    private val npcRepo: NpcRepository,
    private val xpMods: XpModifiers,
    private val gameRandom: GameRandom,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(ThroneOfMiscellania::class.java, "throne_of_miscellania") }

    private val brandSets by lazy {
        listOf(
            CourtSet(
                "Talking to Prince Brand after beginning the approval process",
                listOf(TomVarBits.s1_d1, TomVarBits.s1_d2, TomVarBits.s1_d3),
                listOf("Be still, my heart.", "They don't understand your poetry as I do.", "You will be the greatest bard!"),
            ),
            CourtSet(
                "Talking to Prince Brand again after formal introduction",
                listOf(TomVarBits.s2_d1, TomVarBits.s2_d2, TomVarBits.s2_d3),
                listOf("How poetic.", "How inspiring!", "A much nobler pursuit, to be sure."),
            ),
            CourtSet(
                "Talking to Prince Brand after asking about running the kingdom",
                listOf(TomVarBits.s3_d1, TomVarBits.s3_d2, TomVarBits.s3_d3),
                listOf("That was lovely. I'm touched!", "I wouldn't presume to have the skill...", "I'm glad to hear it."),
            ),
        )
    }

    private val astridSets by lazy {
        listOf(
            CourtSet(
                "Talking to Princess Astrid after beginning the approval process",
                listOf(TomVarBits.s1_d1, TomVarBits.s1_d2, TomVarBits.s1_d3),
                listOf("Archery is a noble art!", "Hahahaha!", "He's been very helpful."),
            ),
            CourtSet(
                "Talking to Princess Astrid again after formal introduction",
                listOf(TomVarBits.s2_d1, TomVarBits.s2_d2, TomVarBits.s2_d3),
                listOf("That sounds like a good idea.", "What happened next?", "I'm quite fond of it myself."),
            ),
            CourtSet(
                "Talking to Princess Astrid after asking about running the kingdom",
                listOf(TomVarBits.s3_d1, TomVarBits.s3_d2, TomVarBits.s3_d3),
                listOf("It's a lovely little country.", "And what a great bard he makes!", "I suppose you don't have much opportunity to."),
            ),
        )
    }

    /** Emote seq id (one-off and Loop) -> the word the transcript's emote conditions use. */
    private val emoteWords by lazy {
        val words =
            listOf(
                seqs.emote_bow to seqs.emote_bow_loop to "bow",
                seqs.emote_wave to seqs.emote_wave_loop to "wave",
                seqs.emote_angry to seqs.emote_angry_loop to "angry",
                seqs.emote_cry to seqs.emote_cry_loop to "cry",
                seqs.emote_fremmenik_salute to seqs.emote_fremmenik_salute_loop to "salute",
                seqs.emote_panic to seqs.emote_panic_loop to "panic",
                seqs.emote_cheer to seqs.emote_cheer_loop to "cheer",
                seqs.emote_clap to seqs.emote_clap_loop to "clap",
                seqs.emote_beckon to seqs.emote_beckon_loop to "beckon",
                seqs.emote_laugh to seqs.emote_laugh_loop to "laugh",
                seqs.emote_jump_with_joy to seqs.emote_jump_with_joy_loop to "jump for joy",
                seqs.emote_ya_boo_sucks to seqs.emote_ya_boo_sucks_loop to "raspberry",
                seqs.emote_dance to seqs.emote_dance_loop to "dance",
                seqs.emote_dance_scottish to seqs.emote_dance_scottish_loop to "jig",
                seqs.emote_dance_spin to seqs.emote_dance_spin_loop to "spin",
                seqs.emote_dance_headbang to seqs.emote_dance_headbang_loop to "headbang",
                seqs.emote_blow_kiss to seqs.emote_blow_kiss_loop to "blow kiss",
                seqs.emote_glass_box to seqs.emote_glass_box_loop to "glass box",
                seqs.emote_climbing_rope to seqs.emote_climbing_rope_loop to "climb rope",
                seqs.emote_mime_lean to seqs.emote_mime_lean_loop to "lean",
                seqs.emote_glass_wall to seqs.emote_glass_wall_loop to "glass wall",
                seqs.human_cave_goblin_bow to seqs.human_cave_goblin_bow_loop to "goblin bow",
                seqs.human_cave_goblin_dance to seqs.human_cave_goblin_dance_loop to "goblin salute",
            )
        val map = HashMap<Int, String>()
        for ((pair, word) in words) {
            map[pair.first.id] = word
            map[pair.second.id] = word
        }
        map
    }

    private val supportStats by lazy { setOf(stats.woodcutting.id, stats.mining.id, stats.fishing.id, stats.farming.id) }

    override fun ScriptContext.startup() {
        JournalStages.register(THRONE_OF_MISCELLANIA) { journalStep(it) }
        // The real ending and ::questcomplete both grant through this.
        QuestRewards.register(THRONE_OF_MISCELLANIA) {
            for (stat in listOf(stats.woodcutting, stats.mining, stats.fishing, stats.farming)) {
                statAdvance(stat, REWARD_XP * xpMods.get(player, stat))
            }
        }
        with(QuestTalk) {
            default(npcTypes, TomNpcs.vargas) { talkVargas(it) }
            // Using a hand-in item on the npc runs the same conversation (OSRS takes it either way).
            for (handIn in listOf(TomObjs.giant_pen, TomObjs.treaty)) {
                onOpNpcU(TomNpcs.vargas, handIn) { questTalk(it.npc, TomNpcs.vargas) }
            }
            default(npcTypes, TomNpcs.brand) { talkHeir(it, astrid = false) }
            default(npcTypes, TomNpcs.astrid) { talkHeir(it, astrid = true) }
            default(npcTypes, TomNpcs.sigrid) { talkSigrid(it) }
            onOpNpcU(TomNpcs.sigrid, TomObjs.good_anthem) { questTalk(it.npc, TomNpcs.sigrid) }
            default(npcTypes, TomNpcs.derrik) { talkDerrik(it) }
            onOpNpcU(TomNpcs.derrik, TomObjs.iron_bar) { questTalk(it.npc, TomNpcs.derrik) }
            default(npcTypes, TomNpcs.guard) { talkGuard(it) }
            default(npcTypes, TomNpcs.flower_girl) { talkFlowerGirl(it) }
            // `misc_advisor_ghrim` is an op-less multinpc (misc_quest: `_1op`, `_2ops` at 100).
            forwardBase(npcTypes, TomNpcs.ghrim, TomNpcs.ghrim_vis)
            default(npcTypes, TomNpcs.ghrim_vis) { talkGhrim(it) }
            onOpNpcU(TomNpcs.ghrim_vis, TomObjs.awful_anthem) {
                questTalk(it.npc, TomNpcs.ghrim_vis)
            }
        }

        for (heir in listOf(TomNpcs.brand, TomNpcs.astrid)) {
            val astrid = heir == TomNpcs.astrid
            for (flower in TomObjs.flowers) onOpNpcU(heir, flower) { giveHeir(it.npc, astrid, Gift.Flowers, flower) }
            for (ring in TomObjs.rings) onOpNpcU(heir, ring) { giveHeir(it.npc, astrid, Gift.Ring, ring) }
            onOpNpcU(heir) { giveHeir(it.npc, astrid, Gift.Other, null) }
        }
        for (cake in TomObjs.cakes) onOpNpcU(TomNpcs.brand, cake) { giveHeir(it.npc, false, Gift.Second, cake) }
        for (bow in TomObjs.bows) onOpNpcU(TomNpcs.astrid, bow) { giveHeir(it.npc, true, Gift.Second, bow) }

        onOpHeldU(TomObjs.giant_nib, TomObjs.logs) { makePen() }

        onEvent<PlayEmote> { emoted(player, seq) }
        onEvent<StatAdvanced> { worked(player, stat) }
    }

    /* Vars */

    /**
     * The journal snapshot within a stage. [STARTED] is the courtship: the Wiki walks Astrid's
     * (steps 4-13) then Brand's (14-24), so the chosen heir's milestones (`tom_progress` and the
     * cache's set/gift/emote bits) pick the step, and trust either way is step 24. [PEN]: the nib,
     * then the pen. [SIGNED]: 75% support (the ways to earn it are alternatives). `null`: the pins.
     */
    private fun journalStep(player: Player): Int? {
        val sets = brandSets // Both heirs' sets use the same cache bits.
        val carried = { obj: ObjType -> obj in player.inv }
        return when (player.questState(THRONE_OF_MISCELLANIA)) {
            STARTED ->
                if (player.heirAstrid) {
                    when {
                        !player.flag(INTRO) || !player.done(sets[0]) -> 4
                        !player.bit(TomVarBits.s1_give) -> 5
                        !player.bit(TomVarBits.s1_emote) -> 6
                        !player.done(sets[1]) -> 7
                        !player.bit(TomVarBits.s2_give) -> 8
                        !player.flag(KINGDOM) -> 9
                        !player.done(sets[2]) -> 10
                        !player.bit(TomVarBits.s3_emote) -> 12
                        !player.flag(TRUSTED) -> 13
                        else -> 24
                    }
                } else {
                    when {
                        !player.flag(INTRO) -> 14
                        !player.done(sets[0]) -> 15
                        !player.bit(TomVarBits.s1_emote) -> 16
                        !player.bit(TomVarBits.s1_give) -> 17
                        !player.done(sets[1]) -> 19
                        !player.bit(TomVarBits.s2_give) -> 20
                        !player.done(sets[2]) -> 21
                        !player.bit(TomVarBits.s3_emote) -> 22
                        !player.flag(TRUSTED) -> 23
                        else -> 24
                    }
                }
            PEN ->
                when {
                    carried(TomObjs.giant_pen) -> 35
                    carried(TomObjs.giant_nib) -> 34
                    else -> 32
                }
            SIGNED -> if (player.approval >= APPROVAL_NEEDED) 41 else 36
            else -> null
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(THRONE_OF_MISCELLANIA)

    private fun ProtectedAccess.setStage(stage: Int) = player.setQuestState(THRONE_OF_MISCELLANIA, stage)

    private fun Player.flag(bit: Int): Boolean = vars[TomVarps.progress] and bit != 0

    private fun ProtectedAccess.flag(bit: Int): Boolean = player.flag(bit)

    private fun Player.setFlag(bit: Int, on: Boolean = true) {
        val now = vars[TomVarps.progress]
        VarPlayerIntMapSetter.set(this, TomVarps.progress, if (on) now or bit else now and bit.inv())
    }

    private fun ProtectedAccess.setFlag(bit: Int, on: Boolean = true) = player.setFlag(bit, on)

    private fun Player.bit(varbit: VarBitType): Boolean = vars[varbit] != 0

    private fun Player.setBit(varbit: VarBitType, value: Int = 1) = VarPlayerIntMapSetter.set(this, varbit, value)

    /** The chosen heir is Princess Astrid (else Prince Brand). */
    private val Player.heirAstrid: Boolean
        get() = flag(ASTRID)

    private fun Player.addAffection(amount: Int) {
        setBit(TomVarBits.affection, (vars[TomVarBits.affection] + amount).coerceAtMost(METER_MAX))
    }

    private fun Player.done(set: CourtSet): Boolean = set.bits.all { bit(it) }

    private val Player.approval: Int
        get() = vars[TomVarBits.approval]

    /* Dialogue */

    private suspend fun ProtectedAccess.talk(
        npc: Npc?,
        section: String,
        hooks: TomHooks = tomHooks(),
        nodes: List<Node> = dialogue.section(section),
    ) {
        val conversation: suspend Dialogue.() -> Unit = { QuestDialogueRunner(hooks, hooks.speakers).run(this, nodes) }
        if (npc != null) startDialogue(npc, conversation = conversation) else startDialogue(conversation)
    }

    private fun ProtectedAccess.tomHooks(
        conds: Map<String, () -> Boolean> = emptyMap(),
        options: Map<String, suspend () -> Unit> = emptyMap(),
        boxes: Map<String, suspend () -> Boolean> = emptyMap(),
        forwards: Map<String, List<Node>> = emptyMap(),
        continues: Map<String, List<Node>> = emptyMap(),
        speakers: Map<String, NpcType> = emptyMap(),
    ): TomHooks = TomHooks(conds, options, boxes, forwards, continues, speakers, rewriter(player))

    /**
     * Resolves the transcript's placeholders: `[Fremennik name]`, the heir's `[son/daughter]` and
     * `[He/She]`, Ghrim's `[number]`% and the comma-bearing `[Good day, sir/Good day, madam/...]`
     * alternatives (the runner only knows single-word pairs): male first, female second; the
     * four-way `[Don't mention it, dear/...sir/...madam/...]` says "dear" once you are engaged.
     */
    private fun rewriter(player: Player): (String) -> String {
        val name = player.fremennikName
        val male = player.appearance.bodyType == constants.bodytype_a
        val astrid = player.heirAstrid
        val married = player.flag(MARRIED)
        val percent = player.approval * 100 / METER_MAX
        return { text ->
            val plain =
                text
                    .replace("[Fremennik name]", name)
                    .replace("[son/daughter]", if (astrid) "daughter" else "son")
                    .replace("[He/She]", if (astrid) "She" else "He")
                    .replace("[darling/dear]", "dear")
                    .replace("[number]", percent.toString())
            ALTERNATIVES.replace(plain) { match ->
                val parts = match.groupValues[1].split('/')
                when {
                    parts.size >= 4 -> if (married) parts[0] else if (male) parts[1] else parts[2]
                    male -> parts[0]
                    else -> parts[1]
                }
            }
        }
    }

    /* King Vargas */

    private suspend fun ProtectedAccess.talkVargas(npc: Npc) {
        when (state) {
            0 -> offerQuest(npc)
            STARTED ->
                talk(
                    npc,
                    when {
                        flag(TRUSTED) -> "Talking to King Vargas after gaining trust of the heir"
                        flag(INTRO) -> "Talking to King Vargas after starting to gain approval"
                        else -> "Talking to King Vargas again after starting the quest"
                    },
                    vargasHooks(),
                )
            RECOGNITION -> {
                talk(npc, "Talking to King Vargas after Queen Sigrid asks for him to recognize Etceteria", vargasHooks())
                if (state == RECOGNITION) setStage(ANTHEM_ASKED)
            }
            ANTHEM_ASKED,
            NEW_ANTHEM,
            AWFUL,
            GOOD -> talk(npc, "Talking to King Vargas again after he asks Sigrid to change the anthem", vargasHooks())
            TREATY ->
                if (carries(TomObjs.treaty)) {
                    talk(npc, "Talking to King Vargas after getting the treaty", vargasHooks())
                    if (state == TREATY) setStage(PEN)
                } else {
                    talk(npc, "Talking to King Vargas again after he asks Sigrid to change the anthem", vargasHooks())
                }
            PEN -> penForVargas(npc)
            SIGNED ->
                if (player.approval >= APPROVAL_NEEDED) {
                    crown(npc)
                } else {
                    talk(npc, "Talking to King Vargas after he signs the treaty", vargasHooks())
                }
            else -> talk(npc, "Talking to King Vargas after the quest", vargasHooks())
        }
    }

    private suspend fun ProtectedAccess.offerQuest(npc: Npc) {
        if (!player.isQuestComplete(HEROES_QUEST) || !player.isQuestComplete(FREMENNIK_TRIALS)) {
            startDialogue(npc) {
                chatNpc(neutral, "Who are you? Who seeks audience with the King of this fair land of Miscellania?")
                // Authored (not Wiki).
                chatNpc(neutral, "I seek a regent of proven worth: a hero of the Guild, and a friend of the Fremennik. Return when you are both.")
            }
            return
        }
        val hooks =
            tomHooks(
                options =
                    mapOf(
                        "Yes." to {
                            if (state == 0) {
                                setStage(STARTED)
                                player.setBit(TomVarBits.granted_audience)
                            }
                        },
                        "I want to earn Prince Brand's approval." to { setFlag(ASTRID, on = false) },
                        "I want to earn Princess Astrid's approval." to { setFlag(ASTRID) },
                    )
            )
        talk(npc, "Talking to King Vargas", hooks)
    }

    /**
     * King Vargas's conversations: heir changes ("...instead." / "...best heir." then "Yes, Your
     * Majesty.") and the transcript's "(Continues with ...)" pointers.
     */
    private fun ProtectedAccess.vargasHooks(
        speakers: Map<String, NpcType> = emptyMap(),
    ): TomHooks {
        var pending: Boolean? = null
        return tomHooks(
            options =
                mapOf(
                    "I want to earn Prince Brand's approval instead." to { pending = false },
                    "I want to earn Princess Astrid's approval instead." to { pending = true },
                    "I think Prince Brand would make the best heir." to { pending = false },
                    "I think Princess Astrid would make the best heir." to { pending = true },
                    "Yes, Your Majesty." to { pending?.let { switchHeir(it) } },
                ),
            continues =
                mapOf(
                    "(Continues with Changing heirs dialogue.)" to dialogue.section("Changing heirs dialogue"),
                    "(Continues with dialogue below.)" to dialogue.section("Talking to King Vargas after he signs the treaty"),
                ),
            speakers = speakers,
        )
    }

    private fun ProtectedAccess.switchHeir(astrid: Boolean) {
        if (player.heirAstrid == astrid) return
        setFlag(ASTRID, on = astrid)
        if (flag(TRUSTED)) {
            setFlag(MARRIED, on = false)
            setFlag(SWAPPED)
            return
        }
        for (bit in ALL_COURT_BITS) setFlag(bit, on = false)
        for (varbit in TomVarBits.court) player.setBit(varbit, 0)
        player.setBit(TomVarBits.affection, 0)
    }

    private suspend fun ProtectedAccess.penForVargas(npc: Npc) {
        when {
            !carries(TomObjs.giant_pen) -> talk(npc, "Talking to King Vargas after he asks for a pen", vargasHooks())
            !carries(TomObjs.treaty) ->
                startDialogue(npc) {
                    // Authored (not Wiki).
                    chatNpc(neutral, "A fine pen! But where is the treaty? Queen Sigrid will have to give you another.")
                }
            !flag(TRUSTED) ->
                startDialogue(npc) {
                    // Authored (not Wiki).
                    chatNpc(neutral, "A fine pen! But I will not sign until you have the trust of my heir.")
                }
            else -> {
                invDel(inv, TomObjs.giant_pen)
                invDel(inv, TomObjs.treaty)
                setStage(SIGNED)
                if (player.approval < APPROVAL_START) player.setBit(TomVarBits.approval, APPROVAL_START)
                talk(npc, "Talking to King Vargas after getting the giant pen", vargasHooks())
            }
        }
    }

    private suspend fun ProtectedAccess.crown(npc: Npc) {
        val speakers = mapOf("Advisor Ghrim" to TomNpcs.ghrim_vis)
        talk(npc, "Talking to King Vargas after gaining enough support", vargasHooks(speakers))
        if (state != SIGNED) return
        completeQuest(THRONE_OF_MISCELLANIA) // Rewards come from the reward hook.
    }

    /* Prince Brand and Princess Astrid */

    private fun heirName(astrid: Boolean) = if (astrid) "Princess Astrid" else "Prince Brand"

    private suspend fun ProtectedAccess.talkHeir(npc: Npc, astrid: Boolean) {
        val name = heirName(astrid)
        val other = heirName(!astrid)
        when {
            state == 0 -> talk(npc, "Talking to $name before the quest")
            !astrid && anthemDue() -> writeAnthem(npc)
            state >= COMPLETE -> postQuestHeir(npc, astrid)
            player.heirAstrid != astrid -> talk(npc, "Talking to $name while gaining the approval of $other")
            flag(TRUSTED) -> trustedHeir(npc, astrid)
            else -> court(npc, astrid)
        }
    }

    private suspend fun ProtectedAccess.court(npc: Npc, astrid: Boolean) {
        val name = heirName(astrid)
        val sets = if (astrid) astridSets else brandSets
        when {
            !flag(INTRO) -> {
                talk(npc, "Talking to $name")
                setFlag(INTRO)
            }
            !player.done(sets[0]) -> courtSet(npc, astrid, sets[0])
            !player.bit(TomVarBits.s1_give) || !player.bit(TomVarBits.s1_emote) ->
                // Astrid has no section of her own here: her "Good day" lines are the same.
                talk(
                    npc,
                    if (astrid) {
                        "Talking to Princess Astrid while gaining the approval of Prince Brand"
                    } else {
                        "Talking to Prince Brand after finishing the first set of dialogues"
                    },
                )
            !flag(FORMAL) -> {
                talk(npc, "Talking to $name after gaining sufficient approval")
                setFlag(FORMAL)
            }
            !player.done(sets[1]) -> courtSet(npc, astrid, sets[1])
            !player.bit(TomVarBits.s2_give) -> talk(npc, "Talking to $name after finishing the second set of dialogues")
            !flag(KINGDOM) -> {
                talk(npc, if (astrid) "Talking to Princess Astrid after giving her the bow" else "Talking to Prince Brand after giving him cake")
                setFlag(KINGDOM)
            }
            !player.done(sets[2]) -> courtSet(npc, astrid, sets[2])
            else -> talk(npc, "Talking to $name after finishing the third set of dialogues")
        }
    }

    /**
     * One unanswered "Dialogue N" of [set]: its first three answers shuffled, a random line from the
     * "Random dialogue options" section fourth (Wiki); the right answer ticks its cache bit.
     */
    private suspend fun ProtectedAccess.courtSet(npc: Npc, astrid: Boolean, set: CourtSet) {
        val open = set.bits.indices.filter { !player.bit(set.bits[it]) }
        val index = open[random.of(open.size)]
        val branch = dialogue.branch(set.section, "Dialogue ${index + 1}")
        val head = branch.filter { it !is Node.Option }
        val answers = branch.filterIsInstance<Node.Option>().filter { it.label != RANDOM_OPTION }.shuffledBy(gameRandom)
        val nodes = head + answers + randomOption(astrid)
        val hooks =
            tomHooks(
                options =
                    mapOf(
                        set.correct[index] to {
                            if (!player.bit(set.bits[index])) {
                                player.setBit(set.bits[index])
                                player.addAffection(AFFECTION_ANSWER)
                            }
                        }
                    )
            )
        talk(npc, set.section, hooks, nodes)
    }

    private fun randomOption(astrid: Boolean): Node.Option {
        val section = dialogue.section(if (astrid) "Random dialogue options (2)" else "Random dialogue options")
        val pick = gameRandom.pick(section.filterIsInstance<Node.Option>())
        val reply = section.filterIsInstance<Node.Line>().first()
        return Node.Option(pick.label).also {
            it.children += pick.children
            it.children += Node.Line(reply.speaker, reply.text)
        }
    }

    private suspend fun ProtectedAccess.trustedHeir(npc: Npc, astrid: Boolean) {
        val name = heirName(astrid)
        val hooks =
            tomHooks(
                options =
                    mapOf(
                        "$name, will you marry me?" to {
                            setFlag(MARRIED)
                            setFlag(SWAPPED, on = false)
                        },
                        "Yes, I think it's for the best." to { setFlag(MARRIED, on = false) },
                    )
            )
        val section =
            when {
                flag(MARRIED) -> "Talking to $name after agreeing to marry"
                astrid && flag(SWAPPED) -> "Talking to Princess Astrid after swapping to gain her approval"
                astrid -> "Talking to Princess Astrid after she takes the ring"
                else -> "Talking to Prince Brand after he takes the ring"
            }
        talk(npc, section, hooks)
    }

    private suspend fun ProtectedAccess.postQuestHeir(npc: Npc, astrid: Boolean) {
        val name = heirName(astrid)
        val hooks =
            tomHooks(
                options =
                    mapOf(
                        "$name, will you marry me?" to { setFlag(MARRIED) },
                        "Yes, I think it's for the best." to { setFlag(MARRIED, on = false) },
                    )
            )
        val section =
            when {
                player.heirAstrid != astrid -> "Talking to $name when ${heirName(!astrid)} is the heir"
                flag(MARRIED) -> if (astrid) "Talking to Princess Astrid when married to her" else "Talking to Prince Brand when married to him"
                astrid -> "Talking to Princess Astrid when she is the heir and not married"
                else -> "Talking to Prince Brand when he is the heir and not married"
            }
        talk(npc, section, hooks)
    }

    private suspend fun ProtectedAccess.giveHeir(npc: Npc, astrid: Boolean, gift: Gift, obj: ObjType?) {
        val name = heirName(astrid)
        val sets = if (astrid) astridSets else brandSets
        if (state == 0 || state >= COMPLETE) {
            mes("Nothing interesting happens.")
            return
        }
        if (player.heirAstrid != astrid) {
            talk(npc, "Giving items to $name while gaining the approval of ${heirName(!astrid)}")
            return
        }
        if (flag(TRUSTED)) {
            if (gift == Gift.Ring) talk(npc, "Giving a second ring to $name") else irrelevant(npc, astrid)
            return
        }
        when (gift) {
            Gift.Ring ->
                if (player.done(sets[2]) && player.bit(TomVarBits.s3_emote) && obj != null) {
                    giveRing(npc, astrid, obj)
                } else {
                    talk(npc, "Giving a ring to $name too early")
                }
            Gift.Flowers ->
                when {
                    player.bit(TomVarBits.s1_give) ->
                        talk(npc, if (astrid) "Giving a second boquet of flowers to Princess Astrid" else "Giving a second bouquet of flowers to Prince Brand")
                    player.done(sets[0]) && obj != null ->
                        offerGift(npc, "Giving flowers to $name", TomVarBits.s1_give, obj)
                    else -> irrelevant(npc, astrid)
                }
            Gift.Second ->
                when {
                    player.bit(TomVarBits.s2_give) ->
                        talk(npc, if (astrid) "Giving a second bow to Princess Astrid" else "Giving a second piece of cake to Prince Brand")
                    player.done(sets[1]) && obj != null ->
                        offerGift(
                            npc,
                            if (astrid) "Giving a bow to Princess Astrid" else "Giving cake, chocolate cake, or 1/3 or 2/3 cake to Prince Brand",
                            TomVarBits.s2_give,
                            obj,
                        )
                    else -> irrelevant(npc, astrid)
                }
            Gift.Other -> irrelevant(npc, astrid)
        }
    }

    private suspend fun ProtectedAccess.offerGift(npc: Npc, section: String, given: VarBitType, obj: ObjType) {
        val hooks =
            tomHooks(
                options =
                    mapOf(
                        "Yes" to {
                            if (!player.bit(given) && carries(obj)) {
                                invDel(inv, obj)
                                player.setBit(given)
                                player.addAffection(AFFECTION_GIFT)
                            }
                        }
                    )
            )
        talk(npc, section, hooks)
    }

    private suspend fun ProtectedAccess.irrelevant(npc: Npc, astrid: Boolean) {
        val name = heirName(astrid)
        val section =
            when {
                // Before the formal introduction they don't know your name: the "sir/madam" refusal.
                !flag(FORMAL) -> "Giving items to $name while gaining the approval of ${heirName(!astrid)}"
                !flag(KINGDOM) && !flag(TRUSTED) -> "Using irrelevant items on $name"
                else -> "Using irrelevant items on $name after asking about running the kingdom"
            }
        talk(npc, section)
    }

    /** The ring: the first "Yes" offers it, the second asks for marriage; "No" there is trust only. */
    private suspend fun ProtectedAccess.giveRing(npc: Npc, astrid: Boolean, ring: ObjType) {
        var yes = 0
        var friends = false
        val hooks =
            tomHooks(
                options =
                    mapOf(
                        "Yes" to { yes += 1 },
                        "No" to { if (yes > 0) friends = true },
                    )
            )
        val section =
            if (astrid) {
                "Giving a ring to Princess Astrid after finishing the third set of dialogues"
            } else {
                "Giving a ring to Prince Brand after blowing a kiss"
            }
        talk(npc, section, hooks)
        if ((yes >= 2 || friends) && carries(ring) && !flag(TRUSTED)) {
            invDel(inv, ring)
            setFlag(TRUSTED)
            if (yes >= 2) setFlag(MARRIED)
            player.addAffection(AFFECTION_GIFT)
        }
    }

    /* Emotes: the heir's overhead reaction (Wiki emote tables), and the courtship emotes. */

    private fun emoted(player: Player, seq: SeqType) {
        val word = emoteWords[seq.id] ?: return
        val state = player.questState(THRONE_OF_MISCELLANIA)
        if (state == 0 || state >= COMPLETE) return
        val heirs = setOf(npcTypes[TomNpcs.brand].id, npcTypes[TomNpcs.astrid].id)
        val npc =
            npcRepo.findAll(ZoneKey.from(player.coords), 1).firstOrNull {
                it.id in heirs &&
                    it.coords.level == player.coords.level &&
                    it.coords.chebyshevDistance(player.coords) <= EMOTE_RANGE
            } ?: return
        val astrid = npc.id == npcTypes[TomNpcs.astrid].id
        val courting = player.heirAstrid == astrid && !player.flag(TRUSTED)
        val sets = if (astrid) astridSets else brandSets
        if (courting) {
            val danced = if (astrid) word in ASTRID_DANCES else word == "clap" || word == "cheer"
            if (danced && player.done(sets[0]) && !player.flag(FORMAL) && !player.bit(TomVarBits.s1_emote)) {
                player.setBit(TomVarBits.s1_emote)
                player.addAffection(AFFECTION_EMOTE)
            }
            if (word == "blow kiss" && player.done(sets[2]) && !player.bit(TomVarBits.s3_emote)) {
                player.setBit(TomVarBits.s3_emote)
                player.addAffection(AFFECTION_EMOTE)
            }
        }
        val section = emoteSection(player, astrid, sets)
        val reaction = reactionLine(dialogue.section(section), word) ?: return
        npc.say(rewriter(player)(reaction))
    }

    private fun emoteSection(player: Player, astrid: Boolean, sets: List<CourtSet>): String =
        when {
            player.heirAstrid != astrid ->
                "Using emotes toward ${heirName(astrid)} while gaining the approval of ${heirName(!astrid)}"
            astrid && (player.flag(TRUSTED) || player.flag(KINGDOM)) ->
                "Using emotes toward Princess Astrid after asking about running the kingdom"
            !astrid && (player.flag(TRUSTED) || player.done(sets[2])) ->
                "Using emotes toward Prince Brand after the third set of dialogues"
            player.flag(FORMAL) -> "Using emotes toward ${heirName(astrid)} after formal introduction"
            else -> "Using emotes toward ${heirName(astrid)}"
        }

    /** The line under the first condition naming [word] ("Bow, wave, or goblin bow:"). */
    private fun reactionLine(nodes: List<Node>, word: String): String? {
        val cond =
            nodes.filterIsInstance<Node.Cond>().firstOrNull { node ->
                node.text.removeSuffix(":").lowercase().split(", ").flatMap { it.removePrefix("or ").split(" or ") }.any { it.trim() == word }
            } ?: return null
        val line = cond.children.filterIsInstance<Node.Line>().firstOrNull()
        if (line != null) return line.text
        // Astrid's Blow Kiss has two random replies.
        val replies = cond.children.filterIsInstance<Node.Option>().mapNotNull { option -> option.children.filterIsInstance<Node.Line>().firstOrNull() }
        return gameRandom.pickOrNull(replies)?.text
    }

    /** Fisher-Yates with the injected [GameRandom], so tests can seed it. */
    private fun <T> List<T>.shuffledBy(random: GameRandom): List<T> {
        val out = toMutableList()
        for (i in out.lastIndex downTo 1) {
            val j = random.of(i + 1)
            val tmp = out[i]
            out[i] = out[j]
            out[j] = tmp
        }
        return out
    }

    /* The anthem */

    private fun ProtectedAccess.anthemDue(): Boolean =
        state == NEW_ANTHEM ||
            (state in AWFUL until TREATY && !carries(TomObjs.awful_anthem) && !carries(TomObjs.good_anthem))

    private suspend fun ProtectedAccess.writeAnthem(npc: Npc) {
        val first = state == NEW_ANTHEM
        talk(npc, if (first) "Talking to Prince Brand to ask for a new anthem" else "Talking to Prince Brand after losing the anthem")
        if (!carries(TomObjs.awful_anthem)) invAddOrDrop(objRepo, TomObjs.awful_anthem)
        if (state == NEW_ANTHEM) setStage(AWFUL)
    }

    /* Advisor Ghrim */

    private suspend fun ProtectedAccess.talkGhrim(npc: Npc) {
        val base = "Talking to Advisor Ghrim after starting the quest"
        val section =
            when {
                state == 0 -> "Talking to Advisor Ghrim before the quest"
                state >= COMPLETE -> "Talking to Advisor Ghrim after the quest"
                state < NEW_ANTHEM -> base
                state == NEW_ANTHEM -> "Talking to Advisor Ghrim after Sigrid asks for a new anthem"
                state == AWFUL && carries(TomObjs.awful_anthem) -> "Talking to Advisor Ghrim with the awful anthem"
                state == AWFUL -> "Talking to Advisor Ghrim after Sigrid asks for a new anthem"
                state == GOOD && carries(TomObjs.good_anthem) -> "Talking to Advisor Ghrim with the good anthem"
                state == GOOD -> "Talking to Advisor Ghrim after losing the good anthem"
                state == TREATY -> "Talking to Advisor Ghrim after getting the treaty"
                state == PEN -> "Talking to Advisor Ghrim after King Vargas asks for a pen"
                else -> "Talking to Advisor Ghrim about becoming regent"
            }
        if (section == "Talking to Advisor Ghrim with the awful anthem") {
            invReplace(inv, TomObjs.awful_anthem, 1, TomObjs.good_anthem)
            setStage(GOOD)
        }
        // The later sections' bare "above" pointers run the first section's answers.
        val forwards =
            when {
                state < NEW_ANTHEM || state >= COMPLETE -> emptyMap()
                state == SIGNED -> mapOf(ANYTHING_ELSE to dialogue.branch(base, ANYTHING_ELSE))
                else -> mapOf(ANYTHING_ELSE to dialogue.branch(base, ANYTHING_ELSE), DOING to dialogue.branch(base, DOING))
            }
        var bookAsked = false
        val trustedAstrid = flag(TRUSTED) && player.heirAstrid
        val hooks =
            tomHooks(
                conds =
                    mapOf(
                        "If the player has not gained the trust of Princess Astrid:" to { !trustedAstrid },
                        "If the player has gained the trust of Princess Astrid:" to { trustedAstrid },
                        "If the player has another bad anthem:" to {
                            val has = carries(TomObjs.awful_anthem)
                            if (has) invReplace(inv, TomObjs.awful_anthem, 1, TomObjs.good_anthem)
                            has
                        },
                        "If the player does not have another bad anthem:" to { !carries(TomObjs.good_anthem) },
                        "If the player has killed a citizen of Miscellania:" to { false },
                        "If the player has at least 75%:" to { player.approval >= APPROVAL_NEEDED },
                        "If the player has less than 75%:" to { player.approval < APPROVAL_NEEDED },
                        "If the player has agreed to marry:" to { flag(MARRIED) },
                        "If the player has not agreed to marry:" to { !flag(MARRIED) },
                    ),
                options = mapOf("How do I manage the kingdom?" to { bookAsked = true }),
                forwards = forwards,
            )
        talk(npc, section, hooks)
        if (bookAsked && !carries(TomObjs.ghrim_book)) invAddOrDrop(objRepo, TomObjs.ghrim_book)
    }

    /* Queen Sigrid */

    private suspend fun ProtectedAccess.talkSigrid(npc: Npc) {
        when (state) {
            0 -> talk(npc, "Talking to Queen Sigrid before the quest")
            STARTED -> {
                talk(npc, "Talking to Queen Sigrid")
                if (state == STARTED) setStage(RECOGNITION)
            }
            RECOGNITION -> talk(npc, "Talking to Queen Sigrid again after being asked to talk to King Vargas")
            ANTHEM_ASKED -> {
                talk(npc, "Talking to Queen Sigrid after King Vargas asks to change the anthem")
                if (state == ANTHEM_ASKED) setStage(NEW_ANTHEM)
            }
            NEW_ANTHEM -> talk(npc, "Talking to Queen Sigrid again after she asks for a new anthem")
            AWFUL ->
                if (carries(TomObjs.awful_anthem)) {
                    talk(npc, "Talking to Queen Sigrid after getting the awful anthem")
                } else {
                    talk(npc, "Talking to Queen Sigrid again after she asks for a new anthem")
                }
            GOOD ->
                if (carries(TomObjs.good_anthem)) {
                    talk(npc, "Talking to Queen Sigrid with the good anthem")
                    if (state == GOOD && carries(TomObjs.good_anthem)) {
                        invReplace(inv, TomObjs.good_anthem, 1, TomObjs.treaty)
                        setStage(TREATY)
                    }
                } else {
                    talk(npc, "Talking to Queen Sigrid again after she asks for a new anthem")
                }
            TREATY,
            PEN -> {
                val hooks =
                    tomHooks(
                        conds =
                            mapOf(
                                "If the player still has the treaty:" to { carries(TomObjs.treaty) },
                                "If the player lost the treaty:" to {
                                    invAddOrDrop(objRepo, TomObjs.treaty)
                                    true
                                },
                            )
                    )
                talk(npc, "Talking to Queen Sigrid after getting the treaty", hooks)
            }
            SIGNED ->
                startDialogue(npc) {
                    // Authored (not Wiki).
                    chatNpc(neutral, "So Vargas has signed at last. Peace! I suppose I shall have to find something else to complain about.")
                }
            else -> talk(npc, "Talking to Queen Sigrid after the quest")
        }
    }

    /* The giant pen */

    private suspend fun ProtectedAccess.talkDerrik(npc: Npc) {
        if (state == PEN && !carries(TomObjs.giant_nib) && !carries(TomObjs.giant_pen)) {
            val hooks =
                tomHooks(
                    conds =
                        mapOf(
                            "If the player does not have an iron bar:" to {
                                val missing = !carries(TomObjs.iron_bar)
                                if (!missing) invReplace(inv, TomObjs.iron_bar, 1, TomObjs.giant_nib)
                                missing
                            }
                        )
                )
            talk(npc, "Talking to Derrik after King Vargas asks for a pen", hooks)
            return
        }
        startDialogue(npc) {
            // Authored (not Wiki).
            chatNpc(neutral, "Good day. I've plenty of smithing to keep me busy, so if you'll excuse me...")
        }
    }

    private suspend fun ProtectedAccess.makePen() {
        invDel(inv, TomObjs.giant_nib)
        invReplace(inv, TomObjs.logs, 1, TomObjs.giant_pen)
        talk(null, "Using the giant nib on logs")
    }

    /* The throne room guard */

    private suspend fun ProtectedAccess.talkGuard(npc: Npc) {
        if (player.bit(TomVarBits.granted_audience)) {
            talk(npc, "Talking to Guard at the throne room after entering once")
            return
        }
        val hero = player.isQuestComplete(HEROES_QUEST)
        talk(npc, "Talking to Guard at door to throne room", tomHooks(conds = mapOf("If the player has not completed Heroes' Quest:" to { !hero })))
        if (hero) player.setBit(TomVarBits.granted_audience)
    }

    /* Public support */

    private suspend fun ProtectedAccess.talkFlowerGirl(npc: Npc) {
        var bunches = 0
        startDialogue(npc) {
            // Authored lines (not Wiki): the Flower Girl has no transcript.
            chatNpc(happy, "Flowers! Lovely flowers! Only $FLOWER_PRICE coins a bunch!")
            bunches =
                choice3(
                    "One bunch, please.",
                    1,
                    "Ten bunches, please.",
                    10,
                    "No, thank you.",
                    0,
                )
        }
        if (bunches == 0) return
        val affordable = minOf(bunches, invTotal(inv, TomObjs.coins) / FLOWER_PRICE, inv.freeSpace())
        if (affordable <= 0) {
            mes(if (invTotal(inv, TomObjs.coins) < FLOWER_PRICE) "You don't have enough coins." else "You don't have enough inventory space.")
            return
        }
        invDel(inv, TomObjs.coins, affordable * FLOWER_PRICE)
        invAddOrDrop(objRepo, TomObjs.mixed_flowers, affordable)
        repeat(affordable) { gainSupport(player) }
    }

    private fun worked(player: Player, stat: StatType) {
        if (stat.id !in supportStats) return
        val at = player.coords
        // Miscellania: region 39_60 plus its south-east fishing pier (40_60, west of Etceteria).
        if (at.z / REGION_SIZE != MISC_REGION_Z || at.x < MISC_WEST_X || at.x >= ETCETERIA_WEST_X) return
        gainSupport(player)
    }

    private fun gainSupport(player: Player) {
        if (player.questState(THRONE_OF_MISCELLANIA) != SIGNED) return
        val before = player.approval
        if (before >= METER_MAX) return
        player.setBit(TomVarBits.approval, before + 1)
        if (before + 1 == APPROVAL_NEEDED) {
            player.mes("The people of Miscellania would now support you as regent. Speak to King Vargas.") // Authored (not Wiki).
        }
    }

    private enum class Gift {
        Flowers,
        Second,
        Ring,
        Other,
    }

    /** One set of three courtship conversations: the cache bits and the right answers. */
    private class CourtSet(val section: String, val bits: List<VarBitType>, val correct: List<String>)

    /**
     * Hooks for this quest. [forwards]: an option whose branch is a bare "above" runs these nodes
     * instead; [continues]: a "(Continues with ...)" action runs these nodes inline.
     */
    private class TomHooks(
        private val conds: Map<String, () -> Boolean>,
        private val options: Map<String, suspend () -> Unit>,
        private val boxes: Map<String, suspend () -> Boolean>,
        private val forwards: Map<String, List<Node>>,
        private val continues: Map<String, List<Node>>,
        val speakers: Map<String, NpcType>,
        private val rewrites: (String) -> String,
    ) : QuestDialogueHooks {
        override fun condition(text: String): Boolean = conds[text]?.invoke() ?: false

        override suspend fun Dialogue.onOption(label: String) {
            options[label]?.invoke()
            val nodes = forwards[label] ?: return
            QuestDialogueRunner(this@TomHooks, speakers).run(this, nodes)
        }

        override suspend fun Dialogue.onBox(text: String): Boolean = boxes[text]?.invoke() ?: false

        override suspend fun Dialogue.onAction(tag: String) {
            val nodes = continues[tag] ?: return
            QuestDialogueRunner(this@TomHooks, speakers).run(this, nodes)
        }

        override fun rewrite(text: String): String = rewrites(text)
    }

    companion object {
        const val STARTED = 10
        private const val RECOGNITION = 20
        private const val ANTHEM_ASKED = 30
        private const val NEW_ANTHEM = 40
        private const val AWFUL = 50
        private const val GOOD = 60
        private const val TREATY = 70
        private const val PEN = 80
        private const val SIGNED = 90
        const val COMPLETE = 100

        /* tom_progress bits */
        private const val ASTRID = 1
        private const val INTRO = 1 shl 1
        private const val FORMAL = 1 shl 2
        private const val KINGDOM = 1 shl 3
        private const val TRUSTED = 1 shl 4
        private const val MARRIED = 1 shl 5
        private const val SWAPPED = 1 shl 6
        private val ALL_COURT_BITS = listOf(INTRO, FORMAL, KINGDOM)

        /** `misc_approval` / `misc_affection` are 7-bit: 127 is 100%. */
        private const val METER_MAX = 127
        private const val APPROVAL_START = 32 // 25%
        private const val APPROVAL_NEEDED = 96 // 75%
        private const val AFFECTION_ANSWER = 8
        private const val AFFECTION_GIFT = 12
        private const val AFFECTION_EMOTE = 8
        private const val REWARD_XP = 1_000.0
        private const val FLOWER_PRICE = 15
        private const val EMOTE_RANGE = 6
        private const val REGION_SIZE = 64
        private const val MISC_REGION_Z = 60
        private const val MISC_WEST_X = 39 * 64
        private const val ETCETERIA_WEST_X = 2590
        private const val RANDOM_OPTION = "[Random option]"
        private const val ANYTHING_ELSE = "Is there anything else you can tell me?"
        private const val DOING = "What am I meant to be doing again?"
        private val ASTRID_DANCES = setOf("dance", "jig", "spin", "headbang", "goblin salute")

        /* "[Good day, sir/Good day, madam/Good day]" and the like. */
        private val ALTERNATIVES = Regex("""\[([^\[\]]*/[^\[\]]*)]""")

        val THRONE_OF_MISCELLANIA =
            QuestDef(
                name = "Throne of Miscellania",
                varp = { TomVarps.quest },
                complete = COMPLETE,
                questPoints = 1,
                rewards =
                    listOf(
                        "Management of Miscellania",
                        "1,000 Woodcutting XP",
                        "1,000 Mining XP",
                        "1,000 Fishing XP",
                        "1,000 Farming XP",
                    ),
                scrollObj = { TomObjs.treaty },
                listRow = "quest_throneofmiscellania",
            )
    }
}

internal object TomNpcs : NpcReferences() {
    val vargas = find("misc_king_vargas")
    val brand = find("misc_prince_brand")
    val astrid = find("misc_princess_astrid")
    val ghrim = find("misc_advisor_ghrim")
    val ghrim_vis = find("misc_advisor_ghrim_1op")
    val sigrid = find("misc_queen_sigrid")
    val derrik = find("misc_smithy")
    val guard = find("misc_ulby_doorguard")
    val flower_girl = find("misc_flowergirl")
}

internal object TomObjs : ObjReferences() {
    val coins = find("coins")
    val logs = find("logs")
    val iron_bar = find("iron_bar")
    val awful_anthem = find("misc_awful_anthem")
    val good_anthem = find("misc_good_anthem")
    val treaty = find("misc_treaty")
    val giant_nib = find("misc_giant_nib")
    val giant_pen = find("misc_giant_pen")
    val ghrim_book = find("misc_ghrimbook")
    val mixed_flowers = find("flowers_waterfall_quest_mixed")
    val flowers =
        listOf(
            find("flowers_waterfall_quest"),
            find("flowers_waterfall_quest_red"),
            find("flowers_waterfall_quest_blue"),
            find("flowers_waterfall_quest_yellow"),
            find("flowers_waterfall_quest_purple"),
            find("flowers_waterfall_quest_orange"),
            find("flowers_waterfall_quest_mixed"),
            find("flowers_waterfall_quest_white"),
            find("flowers_waterfall_quest_black"),
        )
    val rings =
        listOf(find("gold_ring"), find("sapphire_ring"), find("emerald_ring"), find("ruby_ring"), find("diamond_ring"))
    val cakes =
        listOf(
            find("cake"),
            find("partial_cake"),
            find("cake_slice"),
            find("chocolate_cake"),
            find("partial_chocolate_cake"),
            find("chocolate_slice"),
        )
    val bows =
        listOf(
            find("shortbow"),
            find("longbow"),
            find("oak_shortbow"),
            find("oak_longbow"),
            find("willow_shortbow"),
            find("willow_longbow"),
            find("maple_shortbow"),
            find("maple_longbow"),
            find("yew_shortbow"),
            find("yew_longbow"),
            find("magic_shortbow"),
            find("magic_longbow"),
        )
}

internal object TomVarBits : VarBitReferences() {
    val approval = find("misc_approval")
    val affection = find("misc_affection")
    val granted_audience = find("misc_grantedaudience")
    val s1_d1 = find("misc_s1_d1")
    val s1_d2 = find("misc_s1_d2")
    val s1_d3 = find("misc_s1_d3")
    val s2_d1 = find("misc_s2_d1")
    val s2_d2 = find("misc_s2_d2")
    val s2_d3 = find("misc_s2_d3")
    val s3_d1 = find("misc_s3_d1")
    val s3_d2 = find("misc_s3_d2")
    val s3_d3 = find("misc_s3_d3")
    val s1_give = find("misc_s1_give")
    val s2_give = find("misc_s2_give")
    val s1_emote = find("misc_s1_emote")
    val s3_emote = find("misc_s3_emote")
    val court = listOf(s1_d1, s1_d2, s1_d3, s2_d1, s2_d2, s2_d3, s3_d1, s3_d2, s3_d3, s1_give, s2_give, s1_emote, s3_emote)
}

internal object TomVarps : VarpReferences() {
    val quest = find("misc_quest")

    /** Server varp (65810): the `tom_progress` bits in [ThroneOfMiscellania.Companion]. */
    val progress = find("tom_progress")
}

internal object TomVarpBuilds : VarpBuilder() {
    init {
        build("tom_progress")
    }
}
