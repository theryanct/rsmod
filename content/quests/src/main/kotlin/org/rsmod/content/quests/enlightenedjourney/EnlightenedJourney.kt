package org.rsmod.content.quests.enlightenedjourney

import jakarta.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.player.events.interact.HeldUEvents
import org.rsmod.api.player.events.interact.LocUEvents
import org.rsmod.api.player.events.interact.NpcUEvents
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questPoints
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Enlightened Journey (OSRS Wiki). Cache quest varbit `zep_quest`, end state 200 (dbrow
 * `quest_enlightenedjourney`); start needs 20 QP, Crafting 36, Farming 30, Firemaking 20 (all
 * boostable). Hand-ins use the cache `zep_*` varbits. Stages are ours:
 * - 10 Auguste shows the balloon blueprint; 20 he asks for 3 papyrus, a ball of wool, a full sack
 *   of potatoes and an unlit candle; 30 with all of them, make an origami balloon (papyrus on
 *   wool, then the candle: Crafting 36, 35 xp); 40 balloon handed over (first test); 50 two more
 *   papyrus and the sack (second test); 60 he gives his willow sapling and a basket of apples and
 *   wants yellow and red dye, 10 silk, a bowl and 8 sandbags (empty sacks on a sand pit, or a
 *   bucket of sand on a sack); 70 all handed in.
 * - Plant the sapling in a tree patch (Farming; Auguste sells another for 30,000 until planted),
 *   check its health, cut willow branches with secateurs (1 per 5 minutes, up to 6).
 * - 80 twelve willow branches on the metal frame weave the basket and the balloon appears; with
 *   10 normal logs, a tinderbox, Firemaking 20 and at most 40 kg, fly to Taverley (Auguste or the
 *   basket); 100 landed; Auguste at Taverley gives the bomber jacket and cap: 200, 1 QP, 2,000
 *   Crafting, 3,000 Farming, 1,500 Woodcutting, 4,000 Firemaking xp and the balloon transport
 *   system ([Balloons]).
 *
 * Simplified: the flight is three plan choices ([Balloons.flight]); no cutscenes (the test
 * launches and the mob just happen in dialogue); no log storage; no spare bowl in the glass
 * blower's house; the sapling "in your bank" check is skipped.
 */
class EnlightenedJourney
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val collision: CollisionFlagMap,
    private val random: GameRandom,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(EnlightenedJourney::class.java, "enlightened_journey") }
    private val augusteDialogue by lazy { QuestDialogue.load(EnlightenedJourney::class.java, "auguste") }

    private val balloons by lazy { Balloons(objTypes, collision, random, xpMods, diaries) { dialogue } }

    private val speakers: Map<String, NpcType> by lazy { mapOf("Auguste" to EjNpcs.auguste, "Moe" to EjNpcs.moe) }

    /** Assistant -> its transcript resource and Wiki speaker name. */
    private val assistants: List<Triple<NpcType, String, String>> by lazy {
        listOf(
            Triple(EjNpcs.stan, "assistant_stan", "Assistant Stan"),
            Triple(EjNpcs.brock, "assistant_brock", "Assistant Brock"),
            Triple(EjNpcs.serf, "assistant_serf", "Assistant Serf"),
            Triple(EjNpcs.marrow, "assistant_marrow", "Assistant Marrow"),
            Triple(EjNpcs.le_smith, "assistant_le_smith", "Assistant Le Smith"),
        )
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, EjNpcs.auguste, ENLIGHTENED_JOURNEY, wants = { state < COMPLETE }) {
                talkAuguste(it)
            }
            default(npcTypes, EjNpcs.auguste) { augusteAfter(it) }
            for ((npc, file, name) in assistants) {
                val talk by lazy { QuestDialogue.load(EnlightenedJourney::class.java, file) }
                default(npcTypes, npc) { talkAssistant(it, talk, npc, name) }
            }
        }
        // Bound on the visible (child) types: the spawns are multinpcs.
        val flyers = listOf(EjNpcs.auguste to "Auguste") + assistants.map { it.first to it.third }
        for ((npc, name) in flyers) {
            val op = npcTypes[npc].op.indexOfFirst { it.equals("Fly", ignoreCase = true) } + 1
            if (op > 0 && !isNpcOpBound(npc, op)) {
                onNpcOpLabel(npcTypes, npc, "Fly") { with(balloons) { travelMenu(it, name to npc) } }
            }
        }
        if (!isLocOpBound(EjLocs.basket_entrana, 1)) {
            onLocOpLabel(locTypes, EjLocs.basket_entrana, "Use") { useEntranaBasket() }
        }
        if (!isLocOpBound(EjLocs.basket, 1)) {
            onLocOpLabel(locTypes, EjLocs.basket, "Use") { with(balloons) { travelMenu(null) } }
        }
        if (!isLocOpBound(EjLocs.candles, 1)) {
            onLocOpLabel(locTypes, EjLocs.candles, "Steal") { stealCandle() }
        }

        locU(EjLocs.metal_frame, EjObjs.willow_branch) { weaveBasket() }
        for (pit in EjLocs.sandpits) locU(pit, EjObjs.empty_sack) { fillSandbags() }
        val branchKey = EventBus.composeLongKey(EjNpcs.auguste.id, EjObjs.willow_branch.id)
        if (!eventBus.isClaimed(NpcUEvents.Op::class.java, branchKey)) {
            onOpNpcU(EjNpcs.auguste, EjObjs.willow_branch) {
                runQuestSection(it.npc, dialogue, "Using a willow branch on Auguste", speakers = speakers)
            }
        }

        heldU(EjObjs.papyrus, EjObjs.ball_of_wool) { foldStructure() }
        heldU(EjObjs.unlit_candle, EjObjs.structure) { addCandle(EjObjs.unlit_candle) }
        heldU(EjObjs.unlit_black_candle, EjObjs.structure) { addCandle(EjObjs.unlit_black_candle) }
        for ((dye, balloon) in EjObjs.dyed) {
            heldU(dye, EjObjs.origami) { dyeBalloon(dye, balloon) }
        }
        for (balloon in EjObjs.balloons) {
            heldU(EjObjs.tinderbox, balloon) { release(balloon) }
        }
        heldU(EjObjs.bucket_sand, EjObjs.empty_sack) {
            invDel(inv, EjObjs.bucket_sand, 1)
            invReplace(inv, EjObjs.empty_sack, 1, EjObjs.sandbag)
            invAdd(inv, EjObjs.bucket)
            mes("You fill the sack with sand.") // Authored (not Wiki).
        }
    }

    /** loc + obj, unless another script already handles the pair (duplicate binds crash boot). */
    private fun ScriptContext.locU(loc: LocType, obj: ObjType, action: suspend ProtectedAccess.(BoundLocInfo) -> Unit) {
        if (eventBus.isClaimed(LocUEvents.Op::class.java, EventBus.composeLongKey(loc.id, obj.id))) return
        onOpLocU(loc, obj) { action(it.loc) }
    }

    /** obj + obj, unless either order is already bound. */
    private fun ScriptContext.heldU(a: ObjType, b: ObjType, action: suspend ProtectedAccess.() -> Unit) {
        val type = HeldUEvents.Type::class.java
        if (eventBus.isClaimed(type, EventBus.composeLongKey(a.id, b.id))) return
        if (eventBus.isClaimed(type, EventBus.composeLongKey(b.id, a.id))) return
        onOpHeldU(a, b) { action() }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(ENLIGHTENED_JOURNEY)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(ENLIGHTENED_JOURNEY, value)
    }

    private fun ProtectedAccess.bit(varbit: VarBitType): Int = player.vars[varbit]

    private fun ProtectedAccess.setBit(varbit: VarBitType, value: Int) {
        VarPlayerIntMapSetter.set(player, varbit, value)
    }

    private fun ProtectedAccess.atTaverley(): Boolean =
        with(balloons) { nearestStation() } == Balloons.Station.TAVERLEY

    /* Auguste during the quest */

    private suspend fun ProtectedAccess.talkAuguste(npc: Npc) {
        when (state) {
            0 -> start(npc)
            STARTED -> {
                runQuestSection(npc, dialogue, "Talking to Auguste a second time", speakers = speakers)
                setState(MATERIALS)
            }
            MATERIALS -> materials(npc)
            ORIGAMI -> origami(npc)
            FIRST_TEST -> secondTest(npc)
            SECOND_TEST -> sapling(npc)
            EXPEDITION -> expedition(npc)
            HANDED_IN -> handedIn(npc)
            BASKET -> getReady(npc)
            LANDED -> landed(npc)
        }
    }

    private fun ProtectedAccess.meetsRequirements(): Boolean =
        stat(stats.crafting) >= CRAFTING_LEVEL &&
            stat(stats.farming) >= FARMING_LEVEL &&
            stat(stats.firemaking) >= FIREMAKING_LEVEL &&
            (!player.isFeatureOn(Feature.QuestGates) || player.questPoints >= REQUIRED_QP)

    private suspend fun ProtectedAccess.start(npc: Npc) {
        val meets = meetsRequirements()
        var start = false
        val hooks =
            SimpleQuestHooks(
                conditions = mapOf("Without the requirements:" to { !meets }),
                options = mapOf("Yes." to { start = true }),
            )
        runQuestSection(npc, dialogue, "Starting off", hooks, speakers)
        if (start && meets) {
            setState(STARTED)
            ifOpenMainModal(EjInterfaces.blueprint) // "Let me show you!"
        }
    }

    private fun ProtectedAccess.candle(): ObjType? =
        listOf(EjObjs.unlit_candle, EjObjs.unlit_black_candle).firstOrNull { carries(it) }

    private suspend fun ProtectedAccess.materials(npc: Npc) {
        val papyrus = invTotal(inv, EjObjs.papyrus)
        val wool = carries(EjObjs.ball_of_wool)
        val sack = carries(EjObjs.sack_of_potatoes)
        val hasCandle = candle() != null
        val all = papyrus >= 3 && wool && sack && hasCandle
        var yes = false
        val nodes =
            dialogue.section(RETURNING).map { node ->
                if (node !is Node.Option || node.label != "Yes.") return@map node
                Node.Option(node.label).also { option ->
                    option.children += node.children.filterIsInstance<Node.Line>()
                    option.children += materialsReply(papyrus, wool, sack, hasCandle)
                }
            }
        val hooks = SimpleQuestHooks(options = mapOf("Yes." to { yes = true }))
        startDialogue(npc) { QuestDialogueRunner(hooks, speakers).run(this, nodes) }
        if (all && yes) setState(ORIGAMI)
    }

    /** Whether a Wiki "With ..." / "If the player has all ..." hand-in branch fits the items. */
    private fun matches(tag: String, papyrus: Int, wool: Boolean, sack: Boolean, candle: Boolean, strict: Boolean): Boolean {
        val text = tag.replace('–', '-')
        if (text.startsWith("If the player has all")) return papyrus >= 3 && wool && sack && candle
        if (!text.startsWith("With ")) return false
        if (text.startsWith("With none")) return papyrus == 0 && !wool && !sack && !candle
        if (text.contains("sack of potatoes") != sack) return false
        if (text.contains("unlit candle") != candle) return false
        if (text.contains("ball of wool") != wool) return false
        if (!strict) return papyrus < 3
        return when {
            text.contains("0-2 papyrus") -> papyrus < 3
            text.contains("1-2 papyrus") -> papyrus in 1..2
            text.contains("3 papyrus") -> papyrus >= 3
            else -> papyrus == 0
        }
    }

    /**
     * The Wiki writes the hand-in checks as "With ..." actions, which the runner doesn't evaluate:
     * Auguste's answer under "Returning to Auguste"'s "Yes." that matches the player's items.
     */
    private fun materialsReply(papyrus: Int, wool: Boolean, sack: Boolean, candle: Boolean): List<Node> {
        val yes = dialogue.section(RETURNING).filterIsInstance<Node.Option>().first { it.label == "Yes." }
        val actions = yes.children.filterIsInstance<Node.Action>()
        val pick =
            actions.firstOrNull { matches(it.tag, papyrus, wool, sack, candle, strict = true) }
                ?: actions.firstOrNull { matches(it.tag, papyrus, wool, sack, candle, strict = false) }
        return pick?.children.orEmpty()
    }

    private suspend fun ProtectedAccess.origami(npc: Npc) {
        val candle = candle() != null
        val canMake =
            (carries(EjObjs.structure) && candle) ||
                (carries(EjObjs.papyrus) && carries(EjObjs.ball_of_wool) && candle)
        when {
            // The balloon is shown: a chat closed part-way still counts it, once.
            carries(EjObjs.origami) ->
                commitOnClose({
                    invDel(inv, EjObjs.origami, 1)
                    setState(FIRST_TEST)
                }) {
                    runQuestSection(npc, dialogue, "Showing Auguste the finished origami balloon", speakers = speakers)
                }
            EjObjs.dyed.any { carries(it.second) } -> origamiMenu(npc, "Giving Auguste a dyed origami balloon")
            canMake -> runQuestSection(npc, dialogue, WITH_MATERIALS, speakers = speakers)
            else ->
                origamiMenu(
                    npc,
                    "Talking to Auguste after losing the required materials before finishing origami balloon",
                )
        }
    }

    /**
     * The dyed-balloon and lost-materials menus: both options are a bare Wiki "above" with no
     * same-label answer in the file, so the runner ends there; the answer is played here:
     * the how-to (the with-materials section) or what's still needed ("Returning to Auguste").
     */
    private suspend fun ProtectedAccess.origamiMenu(npc: Npc, section: String) {
        var picked: String? = null
        val hooks =
            SimpleQuestHooks(
                options = mapOf(HOW_ORIGAMI to { picked = HOW_ORIGAMI }, LOST_ITEMS to { picked = LOST_ITEMS })
            )
        runQuestSection(npc, dialogue, section, hooks, speakers)
        when (picked) {
            HOW_ORIGAMI -> runQuestSection(npc, dialogue, WITH_MATERIALS, speakers = speakers)
            LOST_ITEMS -> {
                val reply =
                    materialsReply(
                        invTotal(inv, EjObjs.papyrus),
                        carries(EjObjs.ball_of_wool),
                        carries(EjObjs.sack_of_potatoes),
                        candle() != null,
                    )
                startDialogue(npc) { QuestDialogueRunner(SimpleQuestHooks(), speakers).run(this, reply) }
            }
        }
    }

    private suspend fun ProtectedAccess.secondTest(npc: Npc) {
        val papyrus = carries(EjObjs.papyrus, 2)
        val sack = carries(EjObjs.sack_of_potatoes)
        var offered = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has them:" to { papyrus && sack },
                        "If the player does not have potatoes or enough papyrus:" to { !papyrus && !sack },
                        "If the player does not have potatoes:" to { !sack },
                        "If the player does not have enough papyrus:" to { !papyrus },
                    ),
                options = mapOf(HAVE_THEM to { offered = true }),
            )
        // Checked before the chat: once "Yes, I have them here." is picked, a close part-way still hands them in, once.
        commitOnClose({
            if (offered && papyrus && sack) {
                invDel(inv, EjObjs.papyrus, 2)
                invDel(inv, EjObjs.sack_of_potatoes, 1)
                setState(SECOND_TEST)
            }
        }) {
            runQuestSection(npc, dialogue, "Second experiment", hooks, speakers)
        }
    }

    private suspend fun ProtectedAccess.sapling(npc: Npc) {
        val room = inv.freeSpace() >= 2
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If there are two open inventory spaces:" to { room },
                        "If there are not two open inventory spaces:" to { !room },
                    )
            )
        // The room is checked before the chat, which has no choice: a close part-way still gives them, once.
        commitOnClose({
            if (room) {
                invAdd(inv, EjObjs.sapling)
                invAdd(inv, EjObjs.apples)
                setState(EXPEDITION)
            }
        }) {
            runQuestSection(npc, dialogue, "Talking to him after the second experiment", hooks, speakers)
        }
    }

    /* The expedition materials */

    private fun ProtectedAccess.allHandedIn(): Boolean =
        bit(EjVarBits.red_dye) == 1 &&
            bit(EjVarBits.yellow_dye) == 1 &&
            bit(EjVarBits.sandbags) >= SANDBAGS &&
            bit(EjVarBits.silk) >= SILK &&
            bit(EjVarBits.bowl) == 1

    private suspend fun ProtectedAccess.expedition(npc: Npc) {
        // The stage moves on with the last hand-in also when the chat is closed after it.
        commitOnClose({ if (allHandedIn()) setState(HANDED_IN) }) { runPreparation(npc, preparation) }
    }

    /**
     * The preparation section with each "If all the materials are finally handed in: above" (the
     * sandbags, silk, bowl and one-dye answers) given the dye answer's "That's the last of it!"
     * run, as the Wiki means: the framework's `above` would show the item menu again.
     */
    private val preparation: List<Node> by lazy {
        val section = dialogue.section(PREPARING)
        val last =
            checkNotNull(findCond(section, ALL_HANDED_IN) { it.children.any { c -> c is Node.Line } }).children
        section.withLastHandIn(last)
    }

    private fun findCond(nodes: List<Node>, text: String, accept: (Node.Cond) -> Boolean): Node.Cond? {
        for (node in nodes) {
            if (node is Node.Cond && node.text == text && accept(node)) return node
            findCond(node.children, text, accept)?.let { return it }
        }
        return null
    }

    private fun List<Node>.withLastHandIn(last: List<Node>): List<Node> =
        map { node ->
            val above =
                node is Node.Cond && node.text == ALL_HANDED_IN && node.children.size == 1 &&
                    (node.children[0] as? Node.Action)?.tag == "above"
            val copy =
                when (node) {
                    is Node.Line -> Node.Line(node.speaker, node.text)
                    is Node.Select -> Node.Select(node.title)
                    is Node.Option -> Node.Option(node.label)
                    is Node.Cond -> Node.Cond(node.text)
                    is Node.Box -> Node.Box(node.text)
                    is Node.Action -> Node.Action(node.tag)
                }
            copy.children += if (above) last else node.children.withLastHandIn(last)
            copy
        }

    /**
     * After every hand-in: Auguste's "How are you getting on with the willow?" menu (the Wiki's
     * dedicated sections only point "above" at it), with the replacement sapling while it isn't
     * planted.
     */
    private suspend fun ProtectedAccess.handedIn(npc: Npc) {
        val section = dialogue.section(PREPARING)
        val planted = bit(EjVarBits.sapling_planted) == 1
        val buy =
            section.filterIsInstance<Node.Option>().first { it.label == LOST_SAPLING }.children
        val nodes =
            checkNotNull(findRun(section, "You just need to build the basket")).mapNotNull { node ->
                when {
                    node !is Node.Option || node.label != LOST_SAPLING -> node
                    planted -> null
                    else -> Node.Option(LOST_SAPLING).also { it.children += buy }
                }
            }
        runPreparation(npc, nodes)
    }

    private fun findRun(nodes: List<Node>, prefix: String): List<Node>? {
        val index = nodes.indexOfFirst { it is Node.Line && it.text.startsWith(prefix) }
        if (index >= 0) return nodes.drop(index)
        for (node in nodes) findRun(node.children, prefix)?.let { return it }
        return null
    }

    /** "Preparing for the expedition": hand-ins (taken when the option is picked) and the sapling. */
    private suspend fun ProtectedAccess.runPreparation(npc: Npc, nodes: List<Node>) {
        var helping = false
        var red = false
        var yellow = false
        var sand = false
        var silk = false
        var bowl = false
        var unfired = false
        var buy = false
        val planted = bit(EjVarBits.sapling_planted) == 1
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has red and yellow dye:" to { red && yellow },
                        "If the player only has yellow dye:" to { yellow && !red },
                        "If the player only has red dye:" to { red && !yellow },
                        "If the player has neither dye and hasn't handed in either:" to {
                            bit(EjVarBits.red_dye) == 0 && bit(EjVarBits.yellow_dye) == 0
                        },
                        "If the player does not have red dye and has handed in yellow:" to { bit(EjVarBits.red_dye) == 0 },
                        "If the player does not have yellow dye and has handed in red:" to { bit(EjVarBits.yellow_dye) == 0 },
                        "If the player has not handed in red dye yet:" to { bit(EjVarBits.red_dye) == 0 },
                        "If the player has not handed in yellow dye yet:" to { bit(EjVarBits.yellow_dye) == 0 },
                        "If all the materials are finally handed in:" to { allHandedIn() },
                        "If not all the materials are finally handed in:" to { !allHandedIn() },
                        "If the player has 8 sandbags:" to { sand },
                        "If the player does not have 8 sandbags:" to { !sand },
                        "If the player has 10 silk:" to { silk },
                        "If the player does not have 10 silk:" to { !silk },
                        "If the player has an unfired bowl:" to { unfired },
                        "If the player has a bowl:" to { bowl },
                        "If the player does not have a bowl:" to { !bowl && !unfired },
                        "If his sapling is still in the inventory:" to { carries(EjObjs.sapling) || planted },
                        "If the player does not have enough money:" to { !carries(EjObjs.coins, SAPLING_PRICE) },
                        "If the player does not have enough inventory space:" to { inv.isFull() },
                        "If the player does not have the sapling, has enough money and inventory space:" to {
                            buy = true
                            true
                        },
                    ),
                options =
                    mapOf(
                        "Yes, I want to give you some items." to { helping = false },
                        "I'm having some trouble finding some of the items." to { helping = true },
                        "Dye." to {
                            if (!helping) {
                                red = bit(EjVarBits.red_dye) == 0 && carries(EjObjs.red_dye)
                                yellow = bit(EjVarBits.yellow_dye) == 0 && carries(EjObjs.yellow_dye)
                                if (red) handIn(EjObjs.red_dye, 1, EjVarBits.red_dye, 1)
                                if (yellow) handIn(EjObjs.yellow_dye, 1, EjVarBits.yellow_dye, 1)
                                if (bit(EjVarBits.red_dye) == 1 && bit(EjVarBits.yellow_dye) == 1) {
                                    setBit(EjVarBits.all_dye, 1)
                                }
                            }
                        },
                        "Sandbags." to {
                            if (!helping) {
                                sand = bit(EjVarBits.sandbags) < SANDBAGS && carries(EjObjs.sandbag, SANDBAGS)
                                if (sand) handIn(EjObjs.sandbag, SANDBAGS, EjVarBits.sandbags, SANDBAGS)
                            }
                        },
                        "Silk." to {
                            if (!helping) {
                                silk = bit(EjVarBits.silk) < SILK && carries(EjObjs.silk, SILK)
                                if (silk) handIn(EjObjs.silk, SILK, EjVarBits.silk, SILK)
                            }
                        },
                        "Bowl." to {
                            if (!helping) {
                                bowl = bit(EjVarBits.bowl) == 0 && carries(EjObjs.bowl)
                                unfired = !bowl && carries(EjObjs.unfired_bowl)
                                if (bowl) handIn(EjObjs.bowl, 1, EjVarBits.bowl, 1)
                            }
                        },
                    ),
            )
        startDialogue(npc) { QuestDialogueRunner(hooks, speakers).run(this, nodes) }
        if (buy && !carries(EjObjs.sapling) && !planted && carries(EjObjs.coins, SAPLING_PRICE) && !inv.isFull()) {
            invDel(inv, EjObjs.coins, SAPLING_PRICE)
            invAdd(inv, EjObjs.sapling)
        }
    }

    /** Taken when the option is picked (a chat closed after it still counts; the stage moves in [expedition]). */
    private fun ProtectedAccess.handIn(obj: ObjType, count: Int, varbit: VarBitType, value: Int) {
        invDel(inv, obj, count)
        setBit(varbit, value)
    }

    /* The basket and the first flight */

    private suspend fun ProtectedAccess.weaveBasket() {
        // A character left at 70 with all five handed in (a chat closed after the last, before the stage moved there).
        if (state != HANDED_IN && !(state == EXPEDITION && allHandedIn())) {
            // Authored (not Wiki): the frame waits for the other materials.
            mes("Auguste still needs the other materials for the balloon.")
            return
        }
        if (!carries(EjObjs.willow_branch, BRANCHES)) {
            runQuestSection(null, dialogue, "Using a willow branch on the basket frame with less than 12 of them")
            return
        }
        invDel(inv, EjObjs.willow_branch, BRANCHES)
        setBit(EjVarBits.basket, 1)
        // The 12 branches are gone: the basket is made even if the chat is closed.
        commitOnClose({
            setBit(EjVarBits.basket, 2)
            setState(BASKET)
        }) {
            runQuestSection(null, dialogue, "Making the basket frame", speakers = speakers)
        }
    }

    private suspend fun ProtectedAccess.getReady(npc: Npc) {
        var okay = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player weighs more than 40kg:" to { player.runWeight > MAX_GRAMS },
                        "If the player does not have a tinderbox:" to { !carries(EjObjs.tinderbox) },
                        "If the player does not have 10 normal logs:" to { !carries(EjObjs.logs, QUEST_LOGS) },
                    ),
                // "Yes." answers "Are you ready to go?" after the briefing.
                options = mapOf("Okay." to { okay = true }, "Yes." to { okay = true }),
            )
        runQuestSection(npc, dialogue, "Getting ready for first flight", hooks, speakers)
        if (okay) firstFlight()
    }

    private suspend fun ProtectedAccess.useEntranaBasket() {
        when {
            // Wiki Quick guide / QH 90: the first flight starts by talking to Auguste ("Okay.").
            state == BASKET -> mes("You should speak to Auguste before taking off.") // Authored (not Wiki).
            state >= COMPLETE -> with(balloons) { travelMenu(null) }
            // Authored (not Wiki): the balloon isn't ready before the quest gets this far.
            else -> mes("The balloon isn't ready to fly yet.")
        }
    }

    private suspend fun ProtectedAccess.firstFlight() {
        if (!carries(EjObjs.tinderbox) || !carries(EjObjs.logs, QUEST_LOGS)) {
            mes("You need ten normal logs and a tinderbox.") // Authored from Auguste's lines.
            return
        }
        if (stat(stats.firemaking) < FIREMAKING_LEVEL) {
            mes("You need a Firemaking level of $FIREMAKING_LEVEL to fly the balloon.") // Authored.
            return
        }
        val landed =
            with(balloons) {
                if (!weightOk()) return
                invDel(inv, EjObjs.logs, QUEST_LOGS)
                try {
                    flight(Balloons.Station.TAVERLEY, quest = true)
                } catch (e: CancellationException) {
                    // The flight's chat was closed (not a crash): the logs come back for another
                    // go; they were lost with the quest stuck before.
                    invAdd(inv, EjObjs.logs, QUEST_LOGS) // Their slots were just freed.
                    throw e
                }
            }
        if (!landed) return
        setBit(EjVarBits.piccard, 1)
        setState(LANDED)
        with(balloons) { arrive(Balloons.Station.TAVERLEY) }
    }

    private suspend fun ProtectedAccess.landed(npc: Npc) {
        val room = inv.freeSpace() >= 2
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has 2 free inventory spaces:" to { room },
                        "If the player does not have 2 free inventory spaces:" to { !room },
                    )
            )
        // The room is checked before the chat, which has no choice: a close part-way still finishes the quest, once.
        commitOnClose({
            if (room) {
                invAdd(inv, EjObjs.bomber_jacket)
                invAdd(inv, EjObjs.bomber_cap)
                statAdvance(stats.crafting, CRAFTING_XP * xpMods.get(player, stats.crafting))
                statAdvance(stats.farming, FARMING_XP * xpMods.get(player, stats.farming))
                statAdvance(stats.woodcutting, WOODCUTTING_XP * xpMods.get(player, stats.woodcutting))
                statAdvance(stats.firemaking, FIREMAKING_XP * xpMods.get(player, stats.firemaking))
                completeQuest(ENLIGHTENED_JOURNEY)
            }
        }) {
            runQuestSection(npc, dialogue, "Talking to Auguste", hooks, speakers)
        }
    }

    /* After the quest */

    private suspend fun ProtectedAccess.augusteAfter(npc: Npc) {
        if (state < COMPLETE) return
        if (atTaverley()) {
            augusteAtTaverley(npc)
            return
        }
        val first = bit(EjVarBits.return_check) == 0
        val intro = augusteDialogue.section("Initial dialogue after Enlightened Journey")
        val lines =
            if (first) {
                intro.filterIsInstance<Node.Line>()
            } else {
                augusteDialogue.section("Subsequent dialogues after Enlightened Journey").filterIsInstance<Node.Line>()
            }
        if (first) setBit(EjVarBits.return_check, 1)
        val replace = lostCap() || lostJacket()
        val combine = carries(EjObjs.bomber_cap) && carries(EjObjs.gnome_goggles)
        val labels =
            buildList {
                add(YES)
                add(NO)
                add(ORIGAMI_OPT)
                if (replace) add(REPLACE)
                if (combine) add(COMBINE)
                add(MOTIVATES)
            }.let { if (it.size > 5) it - NO else it }
        var picked = -1
        startDialogue(npc) {
            QuestDialogueRunner(SimpleQuestHooks(), speakers).run(this, lines)
            picked =
                when (labels.size) {
                    4 -> choice4(labels[0], 0, labels[1], 1, labels[2], 2, labels[3], 3)
                    else -> choice5(labels[0], 0, labels[1], 1, labels[2], 2, labels[3], 3, labels[4], 4)
                }
        }
        when (labels.getOrNull(picked)) {
            YES -> with(balloons) { travelMenu(npc, "Auguste" to EjNpcs.auguste) }
            REPLACE -> replaceItems(npc)
            COMBINE -> combine(npc)
            NO,
            ORIGAMI_OPT,
            MOTIVATES -> {
                val nodes = intro.filterIsInstance<Node.Option>().first { it.label == labels[picked] }.children
                startDialogue(npc) { QuestDialogueRunner(SimpleQuestHooks(), speakers).run(this, nodes) }
            }
        }
    }

    private suspend fun ProtectedAccess.augusteAtTaverley(npc: Npc) {
        var fly = false
        val arms =
            (worn.objs.filterNotNull() + inv.objs.filterNotNull()).any { objTypes[it].wearpos1 in ARMS_SLOTS }
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has contraband:" to { arms },
                        "If the player does not have contraband:" to {
                            fly = true
                            true
                        },
                    )
            )
        runQuestSection(npc, dialogue, "Talking to Auguste again before he is replaced with Assistant Stan", hooks, speakers)
        if (!fly) return
        // An opened route costs no logs (see Balloons).
        with(balloons) { if (!weightOk()) return }
        setBit(EjVarBits.piccard, 2)
        with(balloons) { arrive(Balloons.Station.ENTRANA) }
    }

    private fun ProtectedAccess.has(obj: ObjType): Boolean = carries(obj) || invTotal(worn, obj) > 0

    private fun ProtectedAccess.lostCap(): Boolean = !has(EjObjs.bomber_cap) && !has(EjObjs.cap_goggles)

    private fun ProtectedAccess.lostJacket(): Boolean = !has(EjObjs.bomber_jacket)

    /** Wiki (Transcript:Auguste, "Could you replace some items for me?"). */
    private suspend fun ProtectedAccess.replaceItems(npc: Npc) {
        startDialogue(npc) {
            when {
                !lostCap() -> chatNpc(neutral, "You still seem to have your cap.")
                inv.isFull() -> chatNpc(neutral, "You don't have enough free space for your cap.")
                else -> {
                    invAdd(inv, EjObjs.bomber_cap)
                    chatNpc(neutral, "Here's your cap. Try to keep better track of it.")
                }
            }
            when {
                !lostJacket() -> chatNpc(neutral, "You don't need a new jacket; you still have your original one.")
                inv.isFull() -> chatNpc(neutral, "You don't have enough free space for your jacket.")
                else -> {
                    invAdd(inv, EjObjs.bomber_jacket)
                    chatNpc(neutral, "Here's your jacket, to keep you warm during flight.")
                }
            }
        }
    }

    /** Wiki (Transcript:Auguste, "Could you combine my cap and goggles?"). */
    private suspend fun ProtectedAccess.combine(npc: Npc) {
        startDialogue(npc) {
            if (!carries(EjObjs.bomber_cap) || !carries(EjObjs.gnome_goggles)) {
                chatNpc(neutral, "I can't combine them if you are wearing them.")
                return@startDialogue
            }
            invDel(inv, EjObjs.gnome_goggles, 1)
            invReplace(inv, EjObjs.bomber_cap, 1, EjObjs.cap_goggles)
            chatNpc(neutral, "There you go! You look like a true airship pilot now.")
        }
    }

    private suspend fun ProtectedAccess.talkAssistant(npc: Npc, talk: QuestDialogue, type: NpcType, name: String) {
        if (state < COMPLETE) return
        var fly = false
        val hooks = SimpleQuestHooks(options = mapOf("Yes." to { fly = true }))
        runQuestSection(npc, talk, "Standard dialogue", hooks, mapOf(name to type))
        if (fly) with(balloons) { travelMenu(npc, name to type) }
    }

    /* Items */

    private suspend fun ProtectedAccess.foldStructure() {
        if (state < ORIGAMI) {
            mes("Nothing interesting happens.")
            return
        }
        invDel(inv, EjObjs.papyrus, 1)
        invReplace(inv, EjObjs.ball_of_wool, 1, EjObjs.structure)
        runQuestSection(null, dialogue, "Using papyrus on the ball of wool")
    }

    private suspend fun ProtectedAccess.addCandle(candle: ObjType) {
        if (stat(stats.crafting) < CRAFTING_LEVEL) {
            mes("You need a Crafting level of $CRAFTING_LEVEL to make an origami balloon.") // Authored.
            return
        }
        invDel(inv, candle, 1)
        invReplace(inv, EjObjs.structure, 1, EjObjs.origami)
        statAdvance(stats.crafting, ORIGAMI_XP * xpMods.get(player, stats.crafting))
        runQuestSection(null, dialogue, "Using the unlit candle on the balloon structure")
    }

    private fun ProtectedAccess.dyeBalloon(dye: ObjType, balloon: ObjType) {
        invDel(inv, dye, 1)
        invReplace(inv, EjObjs.origami, 1, balloon)
        mes("You dye the origami balloon.") // Authored (not Wiki).
    }

    /** Wiki "Origami balloon": a tinderbox releases it (Firemaking 20, 20 xp) and it burns up. */
    private fun ProtectedAccess.release(balloon: ObjType) {
        if (stat(stats.firemaking) < RELEASE_LEVEL) {
            mes("You need a Firemaking level of $RELEASE_LEVEL to release the balloon.") // Authored.
            return
        }
        invDel(inv, balloon, 1)
        statAdvance(stats.firemaking, RELEASE_XP * xpMods.get(player, stats.firemaking))
        mes("You light the candle and release the balloon. It floats away and burns up.") // Authored.
    }

    private fun ProtectedAccess.fillSandbags() {
        val sacks = invTotal(inv, EjObjs.empty_sack)
        repeat(sacks) { invReplace(inv, EjObjs.empty_sack, 1, EjObjs.sandbag) }
        mes(if (sacks == 1) "You fill the sack with sand." else "You fill the sacks with sand.") // Authored.
    }

    private fun ProtectedAccess.stealCandle() {
        if (inv.isFull()) {
            mes("You don't have enough inventory space.") // Authored (not Wiki).
            return
        }
        invAdd(inv, EjObjs.unlit_candle)
        mes("You take a candle.") // Authored (not Wiki).
    }

    companion object {
        // Quest Helper's values: 5 blueprint shown, 10 asked for the materials, 20 making the
        // origami balloon, 40 first test done, 60 second test (flash mob), 70 gathering the final
        // materials, 80 all handed in (basket next), 90 basket built (flight), 100 landed.
        const val STARTED = 5
        const val MATERIALS = 10
        const val ORIGAMI = 20
        const val FIRST_TEST = 40
        const val SECOND_TEST = 60
        const val EXPEDITION = 70
        const val HANDED_IN = 80
        const val BASKET = 90
        const val LANDED = 100

        /** dbrow `quest_enlightenedjourney` endstate. */
        const val COMPLETE = 200

        private const val REQUIRED_QP = 20
        private const val CRAFTING_LEVEL = 36
        private const val FARMING_LEVEL = 30
        private const val FIREMAKING_LEVEL = 20
        private const val SANDBAGS = 8
        private const val SILK = 10
        private const val BRANCHES = 12
        private const val QUEST_LOGS = 10
        private const val SAPLING_PRICE = 30_000
        private const val MAX_GRAMS = 40_000
        private const val ORIGAMI_XP = 35.0
        private const val RELEASE_LEVEL = 20
        private const val RELEASE_XP = 20.0
        private val ARMS_SLOTS = setOf(0, 3, 4, 5, 7, 9, 10)

        /** dbrow stat_xp_awarded (tenths): crafting 20000, farming 30000, woodcutting 15000, firemaking 40000. */
        private const val CRAFTING_XP = 2000.0
        private const val FARMING_XP = 3000.0
        private const val WOODCUTTING_XP = 1500.0
        private const val FIREMAKING_XP = 4000.0

        private const val PREPARING = "Preparing for the expedition"
        private const val RETURNING = "Returning to Auguste"
        private const val WITH_MATERIALS =
            "Talking to Auguste with the required materials before making an origami balloon"
        private const val HOW_ORIGAMI = "How do you make the origami balloon?"
        private const val LOST_ITEMS = "I lost some items, what do I need again?"
        private const val HAVE_THEM = "Yes, I have them here."
        private const val ALL_HANDED_IN = "If all the materials are finally handed in:"
        private const val LOST_SAPLING = "I have lost my willow sapling. Can I buy a replacement?"
        private const val YES = "Yes."
        private const val NO = "No."
        private const val ORIGAMI_OPT = "Could you tell me how to make an origami balloon?"
        private const val REPLACE = "Could you replace some items for me?"
        private const val COMBINE = "Could you combine my cap and goggles?"
        private const val MOTIVATES = "What motivates you?"

        val ENLIGHTENED_JOURNEY =
            QuestDef(
                name = "Enlightened Journey",
                varbit = { EjVarBits.quest },
                complete = COMPLETE,
                questPoints = 1,
                rewards =
                    listOf(
                        "2,000 Crafting XP",
                        "3,000 Farming XP",
                        "1,500 Woodcutting XP",
                        "4,000 Firemaking XP",
                        "Balloon transport system",
                        "Bomber jacket and cap",
                    ),
                scrollObj = { EjObjs.bomber_cap },
            )
    }
}
