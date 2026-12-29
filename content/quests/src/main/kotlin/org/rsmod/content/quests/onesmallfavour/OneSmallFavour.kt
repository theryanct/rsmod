package org.rsmod.content.quests.onesmallfavour

import jakarta.inject.Inject
import org.rsmod.api.config.constants
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestBranch
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.runemysteries.RuneMysteries.Companion.RUNE_MYSTERIES
import org.rsmod.content.quests.shilovillage.ShiloVillage.Companion.SHILO_VILLAGE
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * One Small Favour (OSRS Wiki). Progress lives in the cache quest varp `onesmallfavour` (416, cache
 * db end state 285); the landing lights, bought gems, weather vane parts and the two loc multis
 * (`all_lights_fixed`, `weathervanefixed`) use the cache varbits on `onesmallfavourmulti`. The
 * stages are ours, one per favour, out and back:
 * - Yanni (5) -> jungle forester's blunt axe (10) -> Brian keeps the axe (15) -> Aggie wants Jimmy
 *   (20) -> Johanhus wants chickens (25) -> Fred (30) -> Seth wants cages + Horvik's 3 steel bars
 *   (35) -> Horvik takes the bars, is ill (40) -> the Apothecary's herbal tincture (43 refused
 *   Barbarian Village, 45 agreed) -> Tassie's loan shark (50) -> Hammerspike wants to be a druid
 *   (55) -> Sanfew wants a guthix rest for Bleemadge (60) -> Bleemadge drinks it (63) and wants
 *   T.R.A.S.H. (65) -> Arhein wants a weather report (70) -> Farsight wants Petra found (75) ->
 *   the sculpture's note (80) -> Cromperty wants iron oxide (85) -> Tindel's stodgy mattress (90)
 *   -> Rantz's chompies are scared off (95) -> Gnormadium's landing lights (100).
 * - Lights fixed (105) -> comfy mattress (110) -> iron oxide (115) -> animate rock scroll (120) ->
 *   Slagilith summoned (125), killed (130) -> Petra freed (135) -> Farsight's riddle (140) -> vane
 *   loosened (145), parts taken (150), vane fixed (155) -> weather report (160) -> Arhein (165) ->
 *   Bleemadge (170) -> Sanfew (175) -> Hammerspike's gang attacks (180), beaten (185), Tassie left
 *   alone (190) -> Tassie's clay (195) -> breathing salts (200) -> Horvik's medicine (205) ->
 *   chicken cages (210) -> Seth (215) -> Jimmy released (220) -> Aggie (225) -> sharpened axe (230)
 *   -> red mahogany (235) -> Yanni: complete (285). 2 QP, a steel key ring and two antique lamps
 *   (10,000 xp each in a skill of level 30+); no xp in the cache db row.
 *
 * Npc conversations go through QuestTalk; a menu's ordinary options (trade, other quests) hand
 * over to the npc's default conversation afterwards. The world side (tea, vane, lights, Slagilith,
 * H.A.M. hideout, gang fight, key ring) is in [OsfWorld] and [OsfItems].
 */
class OneSmallFavour
@Inject
constructor(private val npcTypes: NpcTypeList, private val objRepo: ObjRepository) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(OneSmallFavour::class.java, "one_small_favour") }

    /** Players who already asked Captain Shanks (until logout). */
    private val askedShanks = HashSet<Int>()

    override fun ScriptContext.startup() {
        osfTalk(OsfNpcs.yanni, { (state == 0 && eligible()) || state in STARTED until COMPLETE }) { npc, type ->
            talkYanni(npc, type)
        }
        for (forester in OsfNpcs.foresters) {
            osfTalk(forester, { state in STARTED until COMPLETE && !(state == LOGS && owns(OsfObjs.mahogany)) }) {
                npc,
                type ->
                talkForester(npc, type)
            }
        }
        osfTalk(OsfNpcs.shanks, { state == FORESTER }) { npc, type -> talkShanks(npc, type) }
        osfTalk(OsfNpcs.brian, { state in FORESTER until COMPLETE }) { npc, type ->
            talkBrian(npc, type)
        }
        for (aggie in OsfNpcs.aggies) {
            osfTalk(aggie, { state in BRIAN..JIMMY }) { npc, type -> talkAggie(npc, type) }
        }
        osfTalk(OsfNpcs.johanhus, { state in AGGIE until JIMMY }) { npc, type -> talkJohanhus(npc, type) }
        osfTalk(OsfNpcs.fred, { state == JOHANHUS || state == FRED || state in SETH_DONE..JIMMY }) {
            npc,
            type ->
            talkFred(npc, type)
        }
        osfTalk(OsfNpcs.seth, { state in FRED until JIMMY }) { npc, type ->
            talkSeth(npc, type)
        }
        osfTalk(OsfNpcs.horvik, { state in SETH until SETH_DONE }) { npc, type -> talkHorvik(npc, type) }
        osfTalk(OsfNpcs.apothecary, { state in HORVIK until MEDICINE }) { npc, type -> talkApothecary(npc, type) }
        osfTalk(OsfNpcs.tassie, { state in APOTHECARY..HAMMERSPIKE_DONE }) { npc, type ->
            talkTassie(npc, type)
        }
        osfTalk(OsfNpcs.hammerspike, { state in TASSIE until HAMMERSPIKE_DONE }) { npc, type ->
            talkHammerspike(npc, type)
        }
        for (gang in OsfNpcs.gang) {
            with(QuestTalk) { default(npcTypes, gang) { talk(it, gang, "Talking to Hammerspike's gang members") } }
        }
        osfTalk(OsfNpcs.sanfew, { state in HAMMERSPIKE until SANFEW_DONE }) { npc, type -> talkSanfew(npc, type) }
        for (bleemadge in OsfNpcs.bleemadges) {
            osfTalk(bleemadge, { state in SANFEW until BLEEMADGE_DONE }) { npc, type -> talkBleemadge(npc, type) }
        }
        val reporting: ProtectedAccess.() -> Boolean = { state == REPORT && carries(OsfObjs.weather_report) }
        osfTalk(OsfNpcs.arhein, { state == BLEEMADGE || reporting() || state in ARHEIN_DONE until BLEEMADGE_DONE }) {
            npc,
            type ->
            talkArhein(npc, type)
        }
        osfTalk(OsfNpcs.farsight, { state in ARHEIN until ARHEIN_DONE }) { npc, type -> talkFarsight(npc, type) }
        for (cromperty in OsfNpcs.crompertys) {
            osfTalk(cromperty, { state in SCULPTURE until PETRA }) { npc, type -> talkCromperty(npc, type) }
        }
        osfTalk(OsfNpcs.tindel, { state in CROMPERTY until SCROLL }) { npc, type -> talkTindel(npc, type) }
        for (rantz in OsfNpcs.rantzes) {
            osfTalk(rantz, { state in TINDEL until GNORMADIUM || state in LIGHTS_DONE until OXIDE }) { npc, type ->
                talkRantz(npc, type)
            }
        }
        for (gnome in OsfNpcs.gnormadiums) {
            osfTalk(gnome, { state in RANTZ until COMPLETE }) { npc, type -> talkGnormadium(npc, type) }
        }
    }

    private fun ScriptContext.osfTalk(
        type: NpcType,
        wants: ProtectedAccess.() -> Boolean,
        conversation: suspend ProtectedAccess.(Npc, NpcType) -> Unit,
    ) {
        with(QuestTalk) { register(npcTypes, type, ONE_SMALL_FAVOUR, wants) { conversation(it, type) } }
    }

    /* Shared helpers */

    private val ProtectedAccess.state: Int
        get() = player.osfState

    private fun ProtectedAccess.setState(value: Int) {
        player.setOsfState(value)
    }

    private fun ProtectedAccess.eligible(): Boolean =
        !player.isFeatureOn(Feature.QuestGates) ||
            (player.isQuestComplete(SHILO_VILLAGE) && player.isQuestComplete(RUNE_MYSTERIES))

    private fun ProtectedAccess.give(obj: ObjType, count: Int = 1) {
        invAddOrDrop(objRepo, obj, count)
    }

    /** A box hook that hands the player [obj] as the box shows. */
    /**
     * A box that hands over [obj]. [once]: the box comes before the stage moves on (a chat closed
     * after it is talked through again), so it only gives the item while the player has none; it
     * gave a fresh one per close (the Apothecary's tincture filled the inventory).
     */
    private fun ProtectedAccess.giving(obj: ObjType, once: Boolean = false, then: () -> Unit = {}): suspend () -> Boolean = {
        if (!once || !owns(obj)) give(obj)
        then()
        false
    }

    private fun ProtectedAccess.coins(count: Int): Boolean = carries(OsfObjs.coins, count)

    private fun ProtectedAccess.pay(count: Int): Boolean {
        if (!coins(count)) return false
        invDel(inv, OsfObjs.coins, count)
        return true
    }

    private fun ProtectedAccess.take(obj: ObjType, count: Int = 1): Boolean {
        if (!carries(obj, count)) return false
        invDel(inv, obj, count)
        return true
    }

    /** Runs [section] (or the branch under [option]) of the transcript with [npc]. */
    private suspend fun ProtectedAccess.talk(
        npc: Npc?,
        type: NpcType?,
        section: String,
        option: String? = null,
        conditions: Map<String, () -> Boolean> = emptyMap(),
        options: Map<String, suspend () -> Unit> = emptyMap(),
        boxes: Map<String, suspend () -> Boolean> = emptyMap(),
        actions: Map<String, suspend () -> Unit> = emptyMap(),
        rewrites: (String) -> String = { it },
        /** An option's line plus `above`/`below` that goes on as another branch (#1643). */
        jumps: Map<String, () -> List<Node>> = emptyMap(),
    ) {
        val hooks = OsfHooks(conditions, options, boxes, actions) { siblingRewrite(rewrites(it)) }
        val run: QuestDialogueHooks = if (jumps.isEmpty()) hooks else LoopJumpHooks(hooks, jumps)
        if (option == null) {
            runQuestSection(npc, dialogue, section, run, osfSpeakers)
        } else {
            runQuestBranch(npc, dialogue, section, option, run, osfSpeakers)
        }
        if (hooks.fallback && npc != null && type != null) with(QuestTalk) { talkDefault(npc, type) }
    }

    /** Runs some of a transcript section's nodes (a menu shown again, half of a section). */
    private suspend fun ProtectedAccess.talkNodes(npc: Npc, nodes: List<QuestDialogue.Node>, hooks: QuestDialogueHooks) {
        startDialogue(npc) { QuestDialogueRunner(hooks, osfSpeakers).run(this, nodes) }
    }

    /** A copy of [nodes] with option labels passed through [words] (labels skip the rewrite hook). */
    private fun relabel(nodes: List<QuestDialogue.Node>, words: (String) -> String): List<QuestDialogue.Node> =
        nodes.map { node ->
            val copy =
                when (node) {
                    is QuestDialogue.Node.Option -> QuestDialogue.Node.Option(words(node.label))
                    is QuestDialogue.Node.Line -> QuestDialogue.Node.Line(node.speaker, node.text)
                    is QuestDialogue.Node.Select -> QuestDialogue.Node.Select(node.title)
                    is QuestDialogue.Node.Cond -> QuestDialogue.Node.Cond(node.text)
                    is QuestDialogue.Node.Box -> QuestDialogue.Node.Box(node.text)
                    is QuestDialogue.Node.Action -> QuestDialogue.Node.Action(node.tag)
                }
            copy.children += relabel(node.children, words)
            copy
        }

    private fun ProtectedAccess.siblingRewrite(text: String): String {
        val first = player.appearance.bodyType == constants.bodytype_a
        return text.replace("[Brother/Sister]", if (first) "Brother" else "Sister")
    }

    /* Yanni Salika */

    private suspend fun ProtectedAccess.talkYanni(npc: Npc, type: NpcType) {
        when {
            state == 0 ->
                talk(
                    npc,
                    type,
                    "Speaking to Yanni Salika",
                    conditions =
                        mapOf(
                            "If the player has a combat level less than 45:" to {
                                player.combatLevel < RECOMMENDED_COMBAT
                            }
                        ),
                    options = mapOf("Yes." to { setState(STARTED) }),
                )
            state == LOGS && carries(OsfObjs.mahogany) -> {
                var handed = false
                // The red mahogany handed over completes the quest even if the chat is then
                // closed (Yanni only takes the quest's talk while it's carried).
                commitOnClose({ if (handed && state < COMPLETE) finish() }) {
                    talk(
                        npc,
                        type,
                        "Returning to Yanni Salika with the red mahogany",
                        options = mapOf("Here's the red mahogany you asked for." to { handed = take(OsfObjs.mahogany) }),
                        boxes = mapOf("Yanni shows you a small metallic ring." to giving(OsfObjs.key_ring)),
                    )
                }
            }
            else -> talk(npc, type, "Returning to Yanni without completing the favour")
        }
    }

    private fun ProtectedAccess.finish() {
        if (!owns(OsfObjs.key_ring)) give(OsfObjs.key_ring)
        give(OsfObjs.lamp, LAMPS)
        completeQuest(ONE_SMALL_FAVOUR)
    }

    /* Jungle forester */

    private suspend fun ProtectedAccess.talkForester(npc: Npc, type: NpcType) {
        when {
            state == STARTED ->
                talk(
                    npc,
                    type,
                    "Asking Jungle forester for Red mahogany",
                    options = mapOf("Okay, I'll take your axe to get it sharpened." to { setState(FORESTER) }),
                    boxes = mapOf("The Jungle Forester hands you the blunt axe." to giving(OsfObjs.blunt_axe, once = true)),
                )
            state == FORESTER && !owns(OsfObjs.blunt_axe) ->
                talk(
                    npc,
                    type,
                    "Returning to the jungle forester after losing the blunt axe",
                    options = mapOf("I've lost your unsharpened axe, I need a new one." to { give(OsfObjs.blunt_axe) }),
                )
            state == AXE && carries(OsfObjs.sharp_axe) ->
                talk(
                    npc,
                    type,
                    "With the sharpened axe",
                    boxes =
                        mapOf(
                            "The jungle forester shows you the red mahogany log." to {
                                if (take(OsfObjs.sharp_axe)) {
                                    give(OsfObjs.mahogany)
                                    setState(LOGS)
                                }
                                false
                            }
                        ),
                )
            state == LOGS ->
                talk(
                    npc,
                    type,
                    "Losing the red mahogany logs",
                    conditions = mapOf("Without 200 coins:" to { !coins(200) }, "With 200 coins:" to { coins(200) }),
                    options = mapOf("Okay, here's 200 coins for some red mahogany." to { if (pay(200)) give(OsfObjs.mahogany) }),
                )
            else -> talk(npc, type, "Returning to the jungle forester without completing the favour")
        }
    }

    /* Captain Shanks (optional) */

    private suspend fun ProtectedAccess.talkShanks(npc: Npc, type: NpcType) {
        val section =
            if (askedShanks.add(player.uid.packed)) {
                "Asking Captain Shanks for axe sharpening"
            } else {
                "Talking to Captain Shanks again"
            }
        talk(npc, type, section)
    }

    /* Brian */

    private suspend fun ProtectedAccess.talkBrian(npc: Npc, type: NpcType) {
        when {
            state == FORESTER ->
                talk(
                    npc,
                    type,
                    "Asking Brian to sharpen the axe",
                    conditions = mapOf("If the player doesn't have the blunt axe" to { !carries(OsfObjs.blunt_axe) }),
                    actions =
                        mapOf(
                            "(Blunt axe is removed from the player's inventory.)" to {
                                if (take(OsfObjs.blunt_axe)) setState(BRIAN)
                            }
                        ),
                )
            state < AGGIE_DONE -> talk(npc, type, "Returning to Brian without completing the favour")
            state == AGGIE_DONE ->
                talk(
                    npc,
                    type,
                    "Before getting the axe",
                    boxes = mapOf("Brian hands you the sharpened axe." to giving(OsfObjs.sharp_axe) { setState(AXE) }),
                )
            state == AXE && !owns(OsfObjs.sharp_axe) ->
                talk(
                    npc,
                    type,
                    "Without the axe",
                    options = mapOf("I've lost that sharpened axe you gave me?" to { give(OsfObjs.sharp_axe) }),
                )
            else -> talk(npc, type, "With the axe")
        }
    }

    /* Aggie */

    private suspend fun ProtectedAccess.talkAggie(npc: Npc, type: NpcType) {
        when (state) {
            BRIAN ->
                talk(
                    npc,
                    type,
                    "Asking Aggie to be a character witness",
                    options = mapOf("Oh, Ok, I'll see if I can find Jimmy." to { setState(AGGIE) }),
                )
            JIMMY ->
                talk(npc, type, "Aggie", options = mapOf("Good news! Jimmy has been released!" to { setState(AGGIE_DONE) }))
            else -> talk(npc, type, "Returning to Aggie without completing the favour")
        }
    }

    /* Johanhus Ulsbrecht (H.A.M. Hideout) */

    private suspend fun ProtectedAccess.talkJohanhus(npc: Npc, type: NpcType) {
        when (state) {
            AGGIE ->
                talk(
                    npc,
                    type,
                    "Asking Johanhus about Jimmy's release",
                    options =
                        mapOf("Ok, Jimmy has to be worth more than a few scrawny chickens!" to { setState(JOHANHUS) }),
                )
            SETH_DONE ->
                talk(
                    npc,
                    type,
                    "Johanhus",
                    options =
                        mapOf("You're in luck, I've managed to swing that chicken deal for you." to { setState(JIMMY) }),
                )
            else -> talk(npc, type, "Returning to Johanhus without completing the favour")
        }
    }

    /* Fred the Farmer */

    private suspend fun ProtectedAccess.talkFred(npc: Npc, type: NpcType) {
        when {
            state == JOHANHUS ->
                talk(
                    npc,
                    type,
                    "Asking Fred for chickens",
                    options = mapOf("I need to talk to you about Jimmy." to { setState(FRED) }),
                )
            state == FRED -> talk(npc, type, "Returning to Fred before speaking to Seth")
            else -> talk(npc, type, "Fred")
        }
    }

    /* Seth Groats */

    private suspend fun ProtectedAccess.talkSeth(npc: Npc, type: NpcType) {
        when {
            state == FRED ->
                talk(
                    npc,
                    type,
                    "Asking Seth Groats for chickens",
                    options = mapOf("Oh, ok! I guess it's not that much further to Varrock!" to { setState(SETH) }),
                )
            state == SETH -> talk(npc, type, "Talking to him again before talking to Horvik")
            state < CAGES -> talk(npc, type, "After accepting a new favour from Horvik")
            state == CAGES -> {
                val cages = invTotal(inv, OsfObjs.chicken_cage)
                if (cages >= CAGE_COUNT) {
                    talk(
                        npc,
                        type,
                        "With all chicken cages",
                        actions =
                            mapOf(
                                "(Chicken cages are removed from the player's inventory.)" to {
                                    if (take(OsfObjs.chicken_cage, CAGE_COUNT)) setState(SETH_DONE)
                                }
                            ),
                    )
                } else {
                    // The Wiki section holds both replies: none yet (first three nodes) or too few.
                    val nodes = dialogue.section("Without all the chicken cages")
                    val half = if (cages == 0) nodes.take(3) else nodes.drop(3)
                    talkNodes(npc, half, OsfHooks())
                }
            }
            else -> talk(npc, type, "After delivering the cages, before rescuing Jimmy")
        }
    }

    /* Horvik */

    private suspend fun ProtectedAccess.talkHorvik(npc: Npc, type: NpcType) {
        val tincture = carries(OsfObjs.tincture)
        val salts = carries(OsfObjs.salts)
        when {
            state == SETH ->
                talk(
                    npc,
                    type,
                    "Asking Horvik about chicken cages",
                    conditions =
                        mapOf(
                            "If player does not have enough steel bars:" to { !carries(OsfObjs.steel_bar, STEEL_BARS) },
                            "With at least 3 steel bars in inventory:" to { carries(OsfObjs.steel_bar, STEEL_BARS) },
                        ),
                    actions =
                        mapOf("Horvik takes the steel bars." to { if (take(OsfObjs.steel_bar, STEEL_BARS)) setState(HORVIK) }),
                )
            state == SALTS && tincture && salts ->
                talk(
                    npc,
                    type,
                    "With the tincture and breathing salts",
                    options =
                        mapOf(
                            "I have the tincture and the breathing salts." to {
                                if (take(OsfObjs.tincture) && take(OsfObjs.salts)) setState(MEDICINE)
                            }
                        ),
                )
            state < MEDICINE && tincture -> talk(npc, type, "With only the herbal tincture")
            state == SALTS && salts -> talk(npc, type, "With only breathing salts")
            state < MEDICINE -> talk(npc, type, "Returning to Horvik without medicine")
            else -> horvikCages(npc, type)
        }
    }

    /** Horvik turns five pigeon cages into chicken cages, or replaces the ones the player lost. */
    private suspend fun ProtectedAccess.horvikCages(npc: Npc, type: NpcType) {
        val pigeons = OsfObjs.pigeon_cages.sumOf { invTotal(inv, it) }
        if (state == CAGES) {
            val lost = CAGE_COUNT - invTotal(inv, OsfObjs.chicken_cage)
            if (lost <= 0) {
                talk(npc, type, "Without any pigeon cages")
                return
            }
            val cost = CAGE_PRICE * lost
            val words = cageWords(lost, cost)
            val nodes = relabel(dialogue.section("Without some of the chicken cages"), words)
            val hooks =
                OsfHooks(
                    conditions =
                        mapOf(
                            "If the player doesn't have enough pigeon cages:" to { pigeons < lost },
                            "If the player doesn't have enough coins:" to { pigeons >= lost && !coins(cost) },
                            "If the player has enough coins and pigeon cages:" to { pigeons >= lost && coins(cost) },
                        ),
                    options =
                        mapOf(
                            words("Ok, I'll pay, here's the pigeon cage[s] and [X] gold.") to {
                                if (pigeons >= lost && pay(cost)) convertCages(lost)
                            }
                        ),
                    rewrites = words,
                )
            talkNodes(npc, nodes, hooks)
            if (hooks.fallback) with(QuestTalk) { talkDefault(npc, type) }
            return
        }
        when {
            pigeons == 0 -> talk(npc, type, "Without any pigeon cages")
            pigeons < CAGE_COUNT -> {
                val words = cageWords(pigeons, 0)
                talkNodes(npc, relabel(dialogue.section("Without enough pigeon cages"), words), OsfHooks(rewrites = words))
            }
            else ->
                talk(
                    npc,
                    type,
                    "With enough pigeon cages",
                    actions =
                        mapOf(
                            "(The Pigeon cages in the player's inventory are replaced with Chicken cages.)" to {
                                convertCages(CAGE_COUNT)
                                setState(CAGES)
                            }
                        ),
                )
        }
    }

    private fun ProtectedAccess.convertCages(count: Int) {
        var left = count
        for (cage in OsfObjs.pigeon_cages) {
            val n = minOf(left, invTotal(inv, cage))
            if (n > 0) invDel(inv, cage, n)
            left -= n
        }
        give(OsfObjs.chicken_cage, count)
    }

    /** Fills the Wiki's "[a single/X]"-style placeholders in Horvik's cage lines for [n] cages. */
    private fun cageWords(n: Int, cost: Int): (String) -> String = { text ->
        val one = n == 1
        text
            .replace("[a single/X] pigeon cage[s]", if (one) "a single pigeon cage" else "$n pigeon cages")
            .replace("[number] pigeon cages", if (one) "a single pigeon cage" else "$n pigeon cages")
            .replace("[a chicken cage/X of the chicken cages]", if (one) "a chicken cage" else "$n of the chicken cages")
            .replace("[a 100 gold/100 gold per cage]", if (one) "a 100 gold" else "100 gold per cage")
            .replace("[a pigeon cage./X pigeon cages...]", if (one) "a pigeon cage." else "$n pigeon cages...")
            .replace("[one/some]", if (one) "one" else "some")
            .replace("[it/them]", if (one) "it" else "them")
            .replace("[a/the]", if (one) "a" else "the")
            .replace("pigeon cage[s]", if (one) "pigeon cage" else "pigeon cages")
            .replace("chicken cage[s]", if (one) "chicken cage" else "chicken cages")
            .replace("[X]", "$cost")
    }

    /* Apothecary */

    private suspend fun ProtectedAccess.talkApothecary(npc: Npc, type: NpcType) {
        val offer =
            mapOf<String, suspend () -> Unit>(
                "Oh, no way am I going to the Barbarian Village." to { setState(APOTHECARY_REFUSED) },
                "I guess I can go to the Barbarian Village." to { setState(APOTHECARY) },
            )
        when {
            state == HORVIK ->
                talk(
                    npc,
                    type,
                    "Asking the apothecary for medicine",
                    options = offer,
                    boxes = mapOf("The Apothecary shows you the herbal tincture." to giving(OsfObjs.tincture, once = true)),
                )
            state == APOTHECARY_REFUSED -> {
                talk(npc, type, "Speaking to the apothecary after refusing to go to Barbarian Village")
                val branch = dialogue.branch("Asking the apothecary for medicine", "Talk about One Small Favour.")
                talkNodes(npc, branch.filterIsInstance<QuestDialogue.Node.Option>(), OsfHooks(options = offer))
            }
            state < CLAY || (state == CLAY && !carries(OsfObjs.airtight_pot)) -> {
                var lost = false
                talk(
                    npc,
                    type,
                    "Returning to the apothecary without the airtight pot",
                    conditions =
                        mapOf(
                            "If the player has lost the herbal tincture:" to {
                                lost = !owns(OsfObjs.tincture)
                                lost
                            }
                        ),
                )
                if (lost) give(OsfObjs.tincture)
            }
            state == CLAY ->
                talk(
                    npc,
                    type,
                    "With an airtight pot",
                    boxes =
                        mapOf(
                            // The pot for the salts at the first box: a chat closed between the
                            // two lost the pot without the salts or the state.
                            "You show the Apothecary the airtight pot." to {
                                if (take(OsfObjs.airtight_pot)) {
                                    give(OsfObjs.salts)
                                    setState(SALTS)
                                }
                                false
                            },
                            "The Apothecary gives you a pot of breathing salts." to { false },
                        ),
                )
            owns(OsfObjs.salts) -> talk(npc, type, "With breathing salts")
            else ->
                talk(
                    npc,
                    type,
                    "Without breathing salts",
                    conditions =
                        mapOf(
                            "Without an airtight pot:" to { !carries(OsfObjs.airtight_pot) },
                            "With an airtight pot:" to { carries(OsfObjs.airtight_pot) },
                            "Without 200 coins:" to { !coins(200) },
                            "With 200 coins:" to { coins(200) },
                        ),
                    options =
                        mapOf(
                            "Ok, I'll buy it!" to {
                                if (carries(OsfObjs.airtight_pot) && pay(200)) {
                                    take(OsfObjs.airtight_pot)
                                    give(OsfObjs.salts)
                                }
                            }
                        ),
                )
        }
    }

    /* Tassie Slipcast */

    private suspend fun ProtectedAccess.talkTassie(npc: Npc, type: NpcType) {
        when {
            state == APOTHECARY ->
                talk(npc, type, "Tassie's request", options = mapOf("Ok, I'll deal with Hammerspike!" to { setState(TASSIE) }))
            state == HAMMERSPIKE_DONE ->
                talk(npc, type, "Tassie", boxes = mapOf("Tassie gives you some clay!" to giving(OsfObjs.softclay) { setState(CLAY) }))
            else -> talk(npc, type, "Returning to Tassie without completing the favour")
        }
    }

    /* Hammerspike Stoutbeard */

    private suspend fun ProtectedAccess.talkHammerspike(npc: Npc, type: NpcType) {
        when {
            state == TASSIE ->
                talk(
                    npc,
                    type,
                    "Talking to Hammerspike",
                    options = mapOf("Ok, another favour...I think I can manage that." to { setState(HAMMERSPIKE) }),
                )
            state < SANFEW_DONE -> talk(npc, type, "Returning to Hammerspike without completing the favour")
            state == GANG && OsfFight.beaten(player) -> {
                talk(npc, type, "After defeating his men")
                setState(HAMMERSPIKE_DONE)
                OsfFight.clear(player)
            }
            else ->
                talk(
                    npc,
                    type,
                    "Reporting to Hammerspike",
                    actions =
                        mapOf(
                            "(Hammerspike's men attack the player.)" to {
                                setState(GANG)
                                OsfFight.attack(player)
                            }
                        ),
                )
        }
    }

    /* Sanfew */

    private suspend fun ProtectedAccess.talkSanfew(npc: Npc, type: NpcType) {
        when {
            state == HAMMERSPIKE ->
                talk(
                    npc,
                    type,
                    "Asking Sanfew to take Hammerspike as an initiate",
                    options = mapOf("Yep, it's a deal." to { setState(SANFEW) }),
                )
            state == BLEEMADGE_DONE ->
                talk(
                    npc,
                    type,
                    "Sanfew",
                    options =
                        mapOf("Hi there, the Gnome Pilot has agreed to take you to see the ogres!" to { setState(SANFEW_DONE) }),
                )
            else -> talk(npc, type, "Returning to Sanfew without completing the favour")
        }
    }

    /* Captain Bleemadge */

    private suspend fun ProtectedAccess.talkBleemadge(npc: Npc, type: NpcType) {
        val accept =
            mapOf<String, suspend () -> Unit>("Ok, I'll go and get you some T.R.A.S.H." to { setState(BLEEMADGE) })
        when {
            state == SANFEW && OsfObjs.guthix_rests.any { carries(it) } ->
                talk(
                    npc,
                    type,
                    "Giving Bleemadge the tea and talking about Sanfew's favour",
                    options = accept,
                    actions =
                        mapOf(
                            "(Guthix rest tea is removed from the inventory.)" to {
                                val tea = OsfObjs.guthix_rests.firstOrNull { carries(it) }
                                if (tea != null && take(tea)) setState(TEA_GIVEN)
                            }
                        ),
                )
            state == SANFEW -> talk(npc, type, "Talking to Bleemadge without Guthix's rest")
            state == TEA_GIVEN -> {
                talk(npc, type, "Before accepting Bleemadge's favour")
                val branch =
                    dialogue.branch(
                        "Giving Bleemadge the tea and talking about Sanfew's favour",
                        "I have a special tea here for you from Sanfew!",
                    )
                talkNodes(npc, branch.filterIsInstance<QuestDialogue.Node.Option>(), OsfHooks(options = accept))
            }
            state == ARHEIN_DONE ->
                talk(npc, type, "Bleemadge", options = mapOf("Hey there, did you get your T.R.A.S.H?" to { setState(BLEEMADGE_DONE) }))
            else -> talk(npc, type, "Returning to Bleemadge without completing the favour")
        }
    }

    /* Arhein */

    private suspend fun ProtectedAccess.talkArhein(npc: Npc, type: NpcType) {
        when {
            state == BLEEMADGE ->
                talk(npc, type, "Talking T.R.A.S.H. to Arhein", options = mapOf("Yes, Ok, I'll do it!" to { setState(ARHEIN) }))
            state == REPORT && carries(OsfObjs.weather_report) ->
                talk(
                    npc,
                    type,
                    "With the weather report (2)",
                    boxes =
                        mapOf(
                            "You show the weather report to Arhein." to {
                                setState(ARHEIN_DONE)
                                false
                            }
                        ),
                )
            else -> talk(npc, type, "After submitting the weather report")
        }
    }

    /* Phantuwti Fanstuwi Farsight */

    /** After freeing Petra, the lines that follow the player's "Ok, show me where this weather vane is...". */
    private fun vaneTalk(): List<Node> =
        dialogue.branch("After freeing Petra", "What do you mean, 'special combination of items'?")
            .dropWhile { !(it is Node.Line && it.text == VANE) }
            .drop(1)

    private suspend fun ProtectedAccess.talkFarsight(npc: Npc, type: NpcType) {
        when {
            state == ARHEIN ->
                talk(npc, type, "Asking Farsight for a forecast", options = mapOf("Yes, Ok, I'll do it." to { setState(FARSIGHT) }))
            state < PETRA -> talk(npc, type, "Talking to Phantuwti Fanstuwi Farsight again")
            state == PETRA ->
                talk(
                    npc,
                    type,
                    "After freeing Petra",
                    options = mapOf("What do you mean, 'special combination of items'?" to { setState(VANE_TOLD) }),
                )
            // "Ok, show me where this weather vane is..." goes on as it does after freeing Petra (#1643):
            // "What for?" ... "Ok, ok, it's up on the roof...".
            state < PARTS_TAKEN -> talk(npc, type, "Before fixing the weather vane", jumps = mapOf(VANE to { vaneTalk() }))
            state < VANE_FIXED -> talk(npc, type, "Talking to Farsight after retrieving the parts")
            state == VANE_FIXED ->
                talk(
                    npc,
                    type,
                    "After repairing the weather vane",
                    boxes =
                        mapOf(
                            "Phantuwti starts compiling a weather report for you." to
                                giving(OsfObjs.weather_report) { setState(REPORT) }
                        ),
                )
            owns(OsfObjs.weather_report) -> talk(npc, type, "With the weather report")
            else ->
                talk(
                    npc,
                    type,
                    "After losing the weather report",
                    options = mapOf("I've lost the weather report." to { give(OsfObjs.weather_report) }),
                )
        }
    }

    /* Wizard Cromperty */

    private suspend fun ProtectedAccess.talkCromperty(npc: Npc, type: NpcType) {
        // Cromperty's "Claim free pure essence." / "Chat." menu is the Ardougne diary variant's.
        val chat = if (type.id == OsfNpcs.crompertys.first().id) "Chat." else null
        when {
            state == SCULPTURE ->
                talk(
                    npc,
                    type,
                    "Asking Wizard Cromperty for a spell",
                    options =
                        mapOf("Oh! Ok, one more 'small favour' isn't going to kill me...I hope!" to { setState(CROMPERTY) }),
                )
            state == OXIDE && carries(OsfObjs.iron_oxide) ->
                talk(
                    npc,
                    type,
                    "With the iron oxide (2)",
                    option = chat,
                    boxes =
                        mapOf(
                            // The oxide for the scroll at the first box: a chat closed between the
                            // two lost the oxide without the scroll or the state.
                            "Cromperty takes the iron oxide and starts preparing a spell." to {
                                if (take(OsfObjs.iron_oxide)) {
                                    give(OsfObjs.rock_scroll)
                                    setState(SCROLL)
                                }
                                false
                            },
                            "After some time, he comes back and gives you an animate rock spell." to { false },
                        ),
                )
            state < SCROLL -> talk(npc, type, "Returning to Wizard Cromperty without completing the favour")
            owns(OsfObjs.rock_scroll) -> talk(npc, type, "With the animate rock scroll", option = chat)
            else ->
                talk(
                    npc,
                    type,
                    "After losing the animate rock scroll",
                    option = chat,
                    conditions =
                        mapOf(
                            "If the player doesn't have enough coins:" to { !coins(100) },
                            "If the player has at least 100 coins:" to { coins(100) },
                        ),
                    options = mapOf("Ok, here you go!" to { if (pay(100)) give(OsfObjs.rock_scroll) }),
                )
        }
    }

    /* Tindel Marchant */

    private suspend fun ProtectedAccess.talkTindel(npc: Npc, type: NpcType) {
        val mattress = owns(OsfObjs.stodgy) || owns(OsfObjs.comfy)
        val buyMattress =
            mapOf<String, suspend () -> Boolean>(
                // Shown only when the 100 coins were paid.
                "Tindel gives you a new, old mattress!" to { !carries(OsfObjs.stodgy) }
            )
        when {
            state == CROMPERTY ->
                talk(
                    npc,
                    type,
                    "Asking Tindel Marchant for iron oxide",
                    // The mattress with the state: a chat closed before its box left the player
                    // without one.
                    options =
                        mapOf(
                            "Okay, I'll do it!" to {
                                setState(TINDEL)
                                give(OsfObjs.stodgy)
                            }
                        ),
                )
            state == COMFY && carries(OsfObjs.comfy) ->
                talk(
                    npc,
                    type,
                    "With the feathered mattress",
                    boxes =
                        mapOf(
                            "You hand Tindel the comfy mattress. Tindel gives you the iron oxide." to {
                                if (take(OsfObjs.comfy)) {
                                    give(OsfObjs.iron_oxide)
                                    setState(OXIDE)
                                }
                                false
                            }
                        ),
                )
            state < OXIDE && !mattress ->
                talk(
                    npc,
                    type,
                    "Returning to Tindel Marchant after losing the mattress",
                    options = mapOf("Okay, here's 100 coins for another mattress..." to { if (pay(100)) give(OsfObjs.stodgy) }),
                    boxes = buyMattress,
                )
            state < OXIDE -> talk(npc, type, "Returning to Tindel Marchant without completing the favour")
            owns(OsfObjs.iron_oxide) -> talk(npc, type, "With the iron oxide")
            else ->
                talk(
                    npc,
                    type,
                    "After losing the iron oxide",
                    conditions =
                        mapOf(
                            "If the player doesnt' have enough coins:" to { !coins(200) },
                            "If the player has at least 200 coins:" to { coins(200) },
                        ),
                    options = mapOf("Okay, I'll buy it." to { if (pay(200)) give(OsfObjs.iron_oxide) }),
                )
        }
    }

    /* Rantz */

    private suspend fun ProtectedAccess.talkRantz(npc: Npc, type: NpcType) {
        val stodgy = mapOf("If the player doesn't have the Stodgy mattress:" to { !carries(OsfObjs.stodgy) })
        when {
            state == TINDEL ->
                talk(
                    npc,
                    type,
                    "Asking Rantz the ogre for a mattress",
                    options = mapOf("Ok, I'll see what I can do." to { setState(RANTZ) }),
                )
            state < LIGHTS_DONE -> talk(npc, type, "Returning to Rantz without completing the favour")
            state == LIGHTS_DONE ->
                talk(
                    npc,
                    type,
                    "After helping with the gnome glider",
                    conditions = stodgy + ("If the player has the Stodgy mattress:" to { carries(OsfObjs.stodgy) }),
                    boxes =
                        mapOf(
                            "Rantz gives you a filled comfy mattress." to {
                                if (take(OsfObjs.stodgy)) {
                                    give(OsfObjs.comfy)
                                    setState(COMFY)
                                }
                                false
                            }
                        ),
                )
            owns(OsfObjs.comfy) -> talk(npc, type, "With the comfy mattress")
            else ->
                talk(
                    npc,
                    type,
                    "After losing the comfy mattress",
                    conditions =
                        mapOf(
                            "If the player doesn't have a stodgy mattress:" to { !carries(OsfObjs.stodgy) },
                            "If the player has a stodgy mattress:" to { carries(OsfObjs.stodgy) },
                            "If the player doesn't have enough coins:" to { !coins(200) },
                            "If the player has at least 200 coins:" to { coins(200) },
                        ),
                    options =
                        mapOf(
                            "Ok, I'll give you 200 bright pretties." to {
                                if (carries(OsfObjs.stodgy) && pay(200)) {
                                    take(OsfObjs.stodgy)
                                    give(OsfObjs.comfy)
                                }
                            }
                        ),
                )
        }
    }

    /* Gnormadium Avlafrim */

    private suspend fun ProtectedAccess.talkGnormadium(npc: Npc, type: NpcType) {
        when {
            state == RANTZ ->
                talk(
                    npc,
                    type,
                    "Helping Gnormadium with the gnome glider",
                    options = mapOf("Yes, I'll take a look at them." to { setState(GNORMADIUM) }),
                )
            state == GNORMADIUM && OsfLights.allFixed(player) ->
                talk(
                    npc,
                    type,
                    "After fixing the lights",
                    actions =
                        mapOf(
                            "Cutscene plays of the lights being turned on." to {
                                VarPlayerIntMapSetter.set(player, OsfVarBits.all_lights_fixed, 1)
                                setState(LIGHTS_DONE)
                            }
                        ),
                )
            state == GNORMADIUM && !carries(OsfObjs.chisel) ->
                talk(
                    npc,
                    type,
                    "Obtaining a chisel",
                    conditions =
                        mapOf(
                            "Without the right amount of coins in inventory:" to { !coins(10) },
                            "With at least 10 coins in inventory:" to { coins(10) },
                        ),
                    boxes = mapOf("You pay ten coins for the chisel." to { if (pay(10)) give(OsfObjs.chisel); false }),
                )
            state == GNORMADIUM -> {
                val gem = with(OsfLights) { replacementGem() }
                if (gem == null || !carries(OsfObjs.crushed_gem)) {
                    talk(npc, type, "Before repairing the lights")
                    return
                }
                talk(
                    npc,
                    type,
                    "Obtaining more uncut gems",
                    conditions =
                        mapOf(
                            "Without the right amount of coins in inventory:" to { !coins(GEM_PRICE) },
                            "With at least 500 coins in inventory:" to { coins(GEM_PRICE) },
                        ),
                    options =
                        mapOf(
                            "Okay, here's 500 coins, I'll buy one." to {
                                if (carries(OsfObjs.crushed_gem) && pay(GEM_PRICE)) {
                                    take(OsfObjs.crushed_gem)
                                    give(gem.uncut())
                                    OsfLights.bought(player, gem)
                                }
                            }
                        ),
                    rewrites = { it.replace("[opal/jade/red topaz]", gem.label) },
                )
            }
            else -> talk(npc, type, "Talking to Gnormadium again")
        }
    }

    companion object {
        const val STARTED = 5
        const val FORESTER = 10
        const val BRIAN = 15
        const val AGGIE = 20
        const val JOHANHUS = 25
        const val FRED = 30
        const val SETH = 35
        const val HORVIK = 40
        const val APOTHECARY_REFUSED = 43
        const val APOTHECARY = 45
        const val TASSIE = 50
        const val HAMMERSPIKE = 55
        const val SANFEW = 60
        const val TEA_GIVEN = 63
        const val BLEEMADGE = 65
        const val ARHEIN = 70
        const val FARSIGHT = 75
        const val SCULPTURE = 80
        const val CROMPERTY = 85
        const val TINDEL = 90
        const val RANTZ = 95
        const val GNORMADIUM = 100
        const val LIGHTS_DONE = 105
        const val COMFY = 110
        const val OXIDE = 115
        const val SCROLL = 120
        const val SLAGILITH = 125
        const val SLAGILITH_DEAD = 130
        const val PETRA = 135
        const val VANE_TOLD = 140
        const val VANE_LOOSE = 145
        const val PARTS_TAKEN = 150
        const val VANE_FIXED = 155
        const val REPORT = 160
        const val ARHEIN_DONE = 165
        const val BLEEMADGE_DONE = 170
        const val SANFEW_DONE = 175
        const val GANG = 180
        const val HAMMERSPIKE_DONE = 190
        const val CLAY = 195
        const val SALTS = 200
        const val MEDICINE = 205
        const val CAGES = 210
        const val SETH_DONE = 215
        const val JIMMY = 220
        const val AGGIE_DONE = 225
        const val AXE = 230
        const val LOGS = 235
        const val COMPLETE = 285

        /**
         * Our stage -> the value stored, Quest Helper's (QH sync). Ours name the favour just
         * agreed or done; QH's value names the step to do next (its steps.put(N, step)), so most
         * of ours shift (e.g. our BRIAN 15 = QH 20 'talk to Aggie'). Untracked QH values: 15,
         * 30-40 (Johanhus), 63, 81-84 (brewing the tea), 125, 155, 165/170, 176, 215/220, 225.
         * Our exact stage is kept in the server varp `osf_step`.
         */
        fun real(stage: Int): Int =
            when (stage) {
                STARTED -> 5
                FORESTER -> 10
                BRIAN -> 20
                AGGIE -> 25
                JOHANHUS -> 45
                FRED -> 50
                SETH -> 55
                HORVIK -> 60
                APOTHECARY_REFUSED -> 62
                APOTHECARY -> 65
                TASSIE -> 70
                HAMMERSPIKE -> 75
                SANFEW -> 80
                TEA_GIVEN -> 86
                BLEEMADGE -> 88
                ARHEIN -> 90
                FARSIGHT -> 95
                SCULPTURE -> 100
                CROMPERTY -> 105
                TINDEL -> 110
                RANTZ -> 115
                GNORMADIUM -> 120
                // Set by "I've fixed all the lights!" to Gnormadium: QH 130 (return to Rantz); 125 is
                // QH's lights-full-but-not-told value (untracked).
                LIGHTS_DONE -> 130
                COMFY -> 135
                OXIDE -> 140
                SCROLL -> 145
                SLAGILITH -> 150
                SLAGILITH_DEAD -> 152
                PETRA -> 160
                VANE_TOLD -> 175
                VANE_LOOSE -> 177
                PARTS_TAKEN -> 180
                VANE_FIXED -> 185
                REPORT -> 190
                ARHEIN_DONE -> 195
                BLEEMADGE_DONE -> 200
                SANFEW_DONE -> 205
                GANG -> 210
                HAMMERSPIKE_DONE -> 230
                CLAY -> 235
                SALTS -> 240
                MEDICINE -> 245
                CAGES -> 250
                SETH_DONE -> 255
                JIMMY -> 260
                AGGIE_DONE -> 265
                AXE -> 270
                LOGS -> 275
                else -> stage
            }

        private val STAGES = listOf(STARTED, FORESTER, BRIAN, AGGIE, JOHANHUS, FRED, SETH, HORVIK, APOTHECARY_REFUSED, APOTHECARY, TASSIE, HAMMERSPIKE, SANFEW, TEA_GIVEN, BLEEMADGE, ARHEIN, FARSIGHT, SCULPTURE, CROMPERTY, TINDEL, RANTZ, GNORMADIUM, LIGHTS_DONE, COMFY, OXIDE, SCROLL, SLAGILITH, SLAGILITH_DEAD, PETRA, VANE_TOLD, VANE_LOOSE, PARTS_TAKEN, VANE_FIXED, REPORT, ARHEIN_DONE, BLEEMADGE_DONE, SANFEW_DONE, GANG, HAMMERSPIKE_DONE, CLAY, SALTS, MEDICINE, CAGES, SETH_DONE, JIMMY, AGGIE_DONE, AXE, LOGS)

        /** The stored value + `osf_step` -> our stage (the first of ours for that value if they disagree). */
        fun logical(stored: Int, step: Int): Int =
            if (step in STAGES && real(step) == stored) step else STAGES.firstOrNull { real(it) == stored } ?: stored

        const val AGILITY_LEVEL = 36
        const val SMITHING_LEVEL = 30
        const val HERBLORE_LEVEL = 18
        private const val RECOMMENDED_COMBAT = 45
        private const val VANE = "Ok, show me where this weather vane is...I want to look at it."
        private const val STEEL_BARS = 3
        private const val CAGE_COUNT = 5
        private const val GEM_PRICE = 500
        private const val CAGE_PRICE = 100
        private const val LAMPS = 2

        val ONE_SMALL_FAVOUR =
            QuestDef(
                name = "One Small Favour",
                varp = { OsfVarps.quest },
                complete = COMPLETE,
                questPoints = 2,
                rewards =
                    listOf(
                        "Two 10,000 XP lamps (skills 30+)",
                        "A steel key ring",
                        "Making Guthix rest tea",
                        "Making pot lids",
                        "The gnome glider to Feldip Hills",
                    ),
                scrollObj = { OsfObjs.key_ring },
            )
    }
}

/* Shared by the One Small Favour scripts. */

internal fun ProtectedAccess.owns(obj: ObjType): Boolean =
    carries(obj) || invTotal(worn, obj) > 0 || invTotal(bank, obj) > 0

internal fun ProtectedAccess.bit(varbit: VarBitType): Int = player.vars[varbit]

internal val osfSpeakers: Map<String, NpcType> by lazy {
    mapOf("Dwarf gang member" to OsfNpcs.gang.first(), "Petra Fiyed" to OsfNpcs.petra)
}

/**
 * Hooks for the One Small Favour transcript; [fallback] records that the player picked one of the
 * npc's ordinary options (see [GENERIC_OPTIONS]), whose conversation runs afterwards.
 */
internal class OsfHooks(
    private val conditions: Map<String, () -> Boolean> = emptyMap(),
    private val options: Map<String, suspend () -> Unit> = emptyMap(),
    private val boxes: Map<String, suspend () -> Boolean> = emptyMap(),
    private val actions: Map<String, suspend () -> Unit> = emptyMap(),
    private val rewrites: (String) -> String = { it },
) : QuestDialogueHooks {
    var fallback = false
        private set

    override fun condition(text: String): Boolean = conditions[text]?.invoke() ?: false

    override suspend fun Dialogue.onOption(label: String) {
        if (label in GENERIC_OPTIONS) fallback = true
        options[label]?.invoke()
    }

    override suspend fun Dialogue.onBox(text: String): Boolean = boxes[text]?.invoke() ?: false

    override suspend fun Dialogue.onAction(tag: String) {
        actions[tag]?.invoke()
    }

    override fun rewrite(text: String): String = rewrites(text)
}

/** The npcs' own menu options in the transcript (trade, other quests, small talk). */
private val GENERIC_OPTIONS =
    setOf(
        "Tell me about this antiques business.",
        "Do you have any interesting items for sale?",
        "What do you do here?",
        "How do I get into the Kharazi Jungle?",
        "How do I get into the Kharazi jungle?",
        "Have you seen any Kharazi tribespeople in the jungle?",
        "Who are you?",
        "I have a question about my Achievement Diary.",
        "Hmm, I'm interested in a boat trip.",
        "So, are you selling something?",
        "'Ello",
        "Hey you're a witch aren't you?",
        "Can you make dyes for me, please?",
        "You mad old witch, you can't help me.",
        "I'm looking for something to kill.",
        "I'm lost.",
        "Do you want to trade?",
        "Can you make potions for me?",
        "Talk about something else.",
        "Ask questions relating to Eadgar.",
        "Ask about Sanfew Serum.",
        "Chat about Gliders",
        "Is that your ship?",
        "What do you have for sale?",
        "I think I might have misplaced that duck.",
        "More options...",
        "Two jobs? That's got to be tough.",
        "So what have you invented?",
        "Can you teleport me to the Rune Essence Mine?",
        "Claim free pure essence.",
        "Chat about Antiques store.",
        "General conversation.",
    )

/** Our stage (OneSmallFavour's consts) from Quest Helper's stored value and `osf_step` (QH sync). */
internal val Player.osfState: Int
    get() = OneSmallFavour.logical(questState(OneSmallFavour.ONE_SMALL_FAVOUR), vars[OsfVarps.step])

internal fun Player.setOsfState(value: Int) {
    VarPlayerIntMapSetter.set(this, OsfVarps.step, value)
    setQuestState(OneSmallFavour.ONE_SMALL_FAVOUR, OneSmallFavour.real(value))
}

/**
 * rsmod-backlog#1643: an option whose own lines end in `above`/`below` means "go on as the branch in
 * [jumps]"; the runner would only show the menu again. This runs that branch instead (on these
 * hooks), then ends the chat, so the option lands where the working path lands.
 */
private class LoopJumpHooks(
    private val base: QuestDialogueHooks,
    private val jumps: Map<String, () -> List<Node>>,
) : QuestDialogueHooks by base {
    private var picked: String? = null
    private var jumped = false

    override suspend fun Dialogue.onOption(label: String) {
        picked = label
        with(base) { onOption(label) }
    }

    override suspend fun Dialogue.onAction(tag: String) {
        val flow = tag.equals("above", ignoreCase = true) || tag.equals("below", ignoreCase = true)
        val jump = if (flow) picked?.let { jumps[it] } else null
        if (jump == null) {
            with(base) { onAction(tag) }
            return
        }
        picked = null
        QuestDialogueRunner(this@LoopJumpHooks).run(this, jump())
        jumped = true
    }

    override fun takesOver(tag: String): Boolean {
        if (jumped) {
            jumped = false
            return true
        }
        return base.takesOver(tag)
    }
}
