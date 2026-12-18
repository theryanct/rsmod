package org.rsmod.content.quests.recipefordisaster.awowogei

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.statAdvance
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.generic.food.EatingHooks
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestBranch
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.monkeymadness1.AwowogeiAudience
import org.rsmod.content.quests.monkeymadness1.MmObjs
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI.Companion.MONKEY_MADNESS_I
import org.rsmod.content.quests.monkeymadness1.MonkeyRemains
import org.rsmod.content.quests.recipefordisaster.MONKEY_FREED
import org.rsmod.content.quests.recipefordisaster.RfdLocs
import org.rsmod.content.quests.recipefordisaster.RfdNpcs
import org.rsmod.content.quests.recipefordisaster.RfdStatues
import org.rsmod.content.quests.recipefordisaster.RfdVarBits
import org.rsmod.content.quests.recipefordisaster.awowogei.SnakePit.Companion.DISH_KNOWN
import org.rsmod.content.quests.recipefordisaster.councilLeft
import org.rsmod.content.quests.recipefordisaster.freeMember
import org.rsmod.content.quests.recipefordisaster.setVarbit
import org.rsmod.content.quests.recipefordisaster.varbit
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Recipe for Disaster: Freeing King Awowogei (OSRS Wiki, Transcript:Recipe for Disaster/Freeing
 * King Awowogei). Cache row `subquest_rfd_monkey`, var `hundred_ilm_quest`. The values are Quest
 * Helper's, which treats 15-40 alike; what 20, 30 and 40 stand for is authored: 5 the statue
 * inspected, 10 Awowogei asked, 15 the wise monkeys named the dish, 20 a snake stuffed, 30 told how to
 * cook it, 40 cooked, 50 freed.
 *
 * `hundred_ilm_banana` / `hundred_ilm_nuts`: 10 the ordinary kind was shown and the right one named
 * (Quest Helper), 20 (authored) Mizaru ate the first right one. `hundred_ilm_red_banana_tree` picks
 * the tree's look: 1 once the red banana is named, 3 after the first is taken (authored). The pit and
 * its snakes are [SnakePit]'s, the room with the long hot rock [HotRocks]'.
 *
 * Simplified: the rock never shows the snake lying on it; no monkey-form animations; only a knife
 * slices the banana; a snake can't be stuffed with the wrong things; Mizaru eats an ingredient only
 * when it is used on one of the three, not when they are talked to.
 */
class RfdAwowogei
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val xpMods: XpModifiers,
    private val statues: RfdStatues,
    private val audience: AwowogeiAudience,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(RfdAwowogei::class.java, "rfd_awowogei") }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
                "Aris" to RfdNpcs.aris,
                "King Awowogei" to RfdNpcs.council_awowogei,
                "Mizaru" to IlmNpcs.mizaru,
                "Kikazaru" to IlmNpcs.kikazaru,
                "Iwazaru" to IlmNpcs.iwazaru,
            )
            .mapValues { npcTypes[it.value] }
    }

    override fun ScriptContext.startup() {
        QuestRewards.register(RFD_AWOWOGEI) {
            for (stat in listOf(stats.cooking, stats.agility)) {
                statAdvance(stat, SKILL_XP * xpMods.get(player, stat))
            }
        }
        statues.register(RfdLocs.statue_awowogei) { inspect() }
        onOpLocU(RfdLocs.statue_awowogei, IlmObjs.cooked_snake) { free() }
        audience.register(claims = { state in INSPECTED until MONKEY_FREED }) { talkAwowogei() }
        for (monkey in IlmNpcs.wise_monkeys) {
            with(QuestTalk) { register(npcTypes, monkey, RFD_AWOWOGEI, wants = { true }) { talkMonkeys(it) } }
            for (obj in IlmObjs.shown) onOpNpcU(monkey, obj) { show(it.npc, obj) }
        }
        bindIngredients()
        bindFood()
    }

    private fun ScriptContext.bindIngredients() {
        onLocOpLabel(locTypes, IlmLocs.vine_hole, "Enter") { enterNutCave() }
        onLocOpLabel(locTypes, IlmLocs.nut_cave_rope, "Climb-up") { telejump(NUT_CAVE_MOUTH) }
        onLocOpLabel(locTypes, IlmLocs.nut_bush, "Pick") { pickNuts() }
        // The tree is a multiloc: its events carry the child the player sees.
        for (tree in IlmLocs.banana_trees) {
            onLocOpLabel(locTypes, tree, "Pick") { section(null, "Picking from it as a human") }
            onOpLocU(tree, IlmObjs.rope) { bendTree() }
        }
        onOpHeldU(IlmObjs.pestle, IlmObjs.tchiki_nuts) { grindNuts() }
        onOpHeldU(IlmObjs.knife, IlmObjs.red_banana) { sliceBanana() }
        val parts = IlmObjs.stuffing
        for (i in parts.indices) for (j in i + 1 until parts.size) onOpHeldU(parts[i], parts[j]) { stuff() }
        for (rock in IlmLocs.hot_rocks) {
            onOpLocU(rock, IlmObjs.stuffed_snake) { cook() }
            onOpLocU(rock, IlmObjs.corpse) { section(null, "Attempting to cook the snake unstuffed") }
        }
    }

    /** The transcript's own lines for eating them; the cooked snake asks first. */
    private fun ScriptContext.bindFood() {
        EatingHooks.prepare("hundred_ilm_red_banana", text = "You eat the red banana. They're tastier than your average banana.")
        EatingHooks.prepare("hundred_ilm_sliced_red_banana", text = "You eat the sliced red banana. Yum.")
        EatingHooks.prepare("hundred_ilm_tchiki_monkey_nuts", text = "You eat the Tchiki monkey nuts. They taste nutty.")
        EatingHooks.prepare(
            "hundred_ilm_cooked_stuffed_snake",
            text = "You eat the stuffed snake - it's quite a meal! It tastes like chicken.",
        ) {
            choice2("Yes", true, "No", false, title = "Are you sure you want to eat the cooked snake?")
        }
        // Not in food.tsv: no heal is sourced, so it heals nothing.
        onHeldOpLabel(objTypes, IlmObjs.nut_paste, "Eat") {
            invDel(inv, IlmObjs.nut_paste, 1)
            section(null, "Eating nut paste")
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(RFD_AWOWOGEI)

    /** Never moves the quest back. */
    private fun ProtectedAccess.reach(value: Int) {
        if (state < value) player.setQuestState(RFD_AWOWOGEI, value)
    }

    private fun ProtectedAccess.wears(obj: ObjType): Boolean = invTotal(worn, obj) > 0

    private suspend fun ProtectedAccess.section(npc: Npc?, title: String, rewrites: (String) -> String = { it }) {
        runQuestSection(npc, dialogue, title, SimpleQuestHooks(rewrites = rewrites), speakers)
    }

    /* The dining room */

    private suspend fun ProtectedAccess.inspect() {
        if (!player.isQuestComplete(MONKEY_MADNESS_I)) {
            mes("You need to complete Monkey Madness I to help King Awowogei.") // Authored (not Wiki).
            return
        }
        section(null, "Inspecting King Awowogei")
        reach(INSPECTED)
    }

    private suspend fun ProtectedAccess.free() {
        if (state != COOKED || !carries(IlmObjs.cooked_snake)) return
        if (!wears(MmObjs.amulet)) {
            section(null, "Trying to feed King Awowogei without wearing m'speak amulet")
            return
        }
        invDel(inv, IlmObjs.cooked_snake, 1)
        freeMember(RFD_AWOWOGEI) {
            val left = councilLeft(player)
            section(null, "Feeding King Awowogei") {
                it.replace("[X]", left.toString()).replace("member[s]", if (left == 1) "member" else "members")
            }
        }
    }

    /* Ape Atoll: the king and the wise monkeys */

    private suspend fun ProtectedAccess.talkAwowogei() {
        if (state == INSPECTED) {
            section(null, "King Awowogei")
            reach(KING_ASKED)
        } else {
            section(null, "Talking to Awowogei again")
        }
    }

    private suspend fun ProtectedAccess.talkMonkeys(npc: Npc) {
        val cooked = carries(IlmObjs.cooked_snake)
        when {
            state < KING_ASKED -> section(npc, "Three Wise Monkeys")
            !wears(MmObjs.amulet) ->
                if (cooked && state == COOKED) {
                    section(npc, "Talking without m'speak amulet to wise monkeys with cooked snake")
                } else {
                    section(npc, "Talking to the wise monkeys without an amulet")
                }
            state >= MONKEY_FREED -> section(npc, "Talking to the wise old monkeys")
            state < DISH_KNOWN -> askDish(npc)
            cooked -> section(npc, "Talking to wise monkeys with cooked snake")
            carries(IlmObjs.stuffed_snake) -> {
                section(npc, "Talking to the monkeys with a stuffed snake")
                reach(COOKING_TOLD)
            }
            state >= COOKED -> section(npc, "Talking to wise monkeys after cooking without the cooked snake in inventory")
            state >= STUFFED -> section(npc, "Talking to the wise monkeys without a stuffed snake after making one")
            else -> talkIngredients(npc)
        }
    }

    private suspend fun ProtectedAccess.talkIngredients(npc: Npc) {
        val nuts = varbit(IlmVarBits.nuts)
        val banana = varbit(IlmVarBits.banana)
        val hasNuts = carries(IlmObjs.tchiki_nuts) || carries(IlmObjs.nut_paste)
        val hasBanana = carries(IlmObjs.red_banana) || carries(IlmObjs.sliced_banana)
        when {
            nuts < NAMED && carries(IlmObjs.monkey_nuts) -> nameNuts(npc)
            banana < NAMED && carries(MmObjs.banana) -> nameBanana(npc)
            carries(IlmObjs.corpse) -> section(npc, "Talking to the wise monkeys with a snake")
            nuts >= NAMED && !hasNuts -> section(npc, "Talking to them again")
            banana >= NAMED && !hasBanana -> section(npc, "Talking to them again (2)")
            else -> section(npc, "Talking to the monkeys again without bananas or nuts")
        }
    }

    /**
     * Only "What are you doing here?" carries the recipe in the transcript. The Wiki: either question
     * leads to it, so the two other ways of asking continue into that answer.
     */
    private suspend fun ProtectedAccess.askDish(npc: Npc) {
        var told = false
        var asked = false
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf(
                        RECIPE_OPTION to suspend { told = true },
                        "So What exactly are you doing here?" to suspend { asked = true },
                        "Do you know anything about Awowogei's favourite dish?" to suspend { asked = true },
                        "Do you know anything about the King's favourite dish?" to suspend { asked = true },
                    )
            )
        runQuestSection(npc, dialogue, DISH_SECTION, hooks, speakers)
        if (!told && asked) {
            runQuestBranch(npc, dialogue, DISH_SECTION, RECIPE_OPTION, SimpleQuestHooks(), speakers)
            told = true
        }
        if (told) reach(DISH_KNOWN)
    }

    /** An item used on one of the three. */
    private suspend fun ProtectedAccess.show(npc: Npc, obj: ObjType) {
        if (state !in DISH_KNOWN until MONKEY_FREED || !wears(MmObjs.amulet)) return talkMonkeys(npc)
        when (obj) {
            IlmObjs.monkey_nuts -> nameNuts(npc)
            MmObjs.banana -> nameBanana(npc)
            IlmObjs.tchiki_nuts,
            IlmObjs.nut_paste ->
                showRight(npc, obj, IlmVarBits.nuts, "Showing the Tchiki monkey nuts or paste to the wise monkeys", "Showing them the nuts again")
            IlmObjs.red_banana ->
                showRight(npc, obj, IlmVarBits.banana, "Showing the red banana to the wise monkeys", "Showing them a red banana again")
            IlmObjs.corpse -> section(npc, "Talking to the wise monkeys with a snake")
            else -> talkMonkeys(npc)
        }
    }

    private suspend fun ProtectedAccess.nameNuts(npc: Npc) {
        section(npc, "Monkey nuts")
        if (varbit(IlmVarBits.nuts) < NAMED) setVarbit(IlmVarBits.nuts, NAMED)
    }

    private suspend fun ProtectedAccess.nameBanana(npc: Npc) {
        section(npc, "Banana")
        if (varbit(IlmVarBits.banana) < NAMED) setVarbit(IlmVarBits.banana, NAMED)
        if (varbit(IlmVarBits.tree) == TREE_UNKNOWN) setVarbit(IlmVarBits.tree, TREE_NAMED)
    }

    /** Mizaru eats the first one; after that the player holds on to it. Eaten before the chat, with its flag. */
    private suspend fun ProtectedAccess.showRight(npc: Npc, obj: ObjType, flag: VarBitType, first: String, again: String) {
        if (varbit(flag) >= EATEN) return section(npc, again)
        invDel(inv, obj, 1)
        setVarbit(flag, EATEN)
        section(npc, first)
    }

    /* Tchiki monkey nuts */

    private suspend fun ProtectedAccess.enterNutCave() {
        when {
            IlmObjs.ninja_greegrees.any { wears(it) } -> section(null, "Tchiki nuts")
            MonkeyRemains.entries.any { wears(it.greegree()) } -> {
                section(null, "Trying to enter the tchiki cave as gorilla or zombie monkey")
                return
            }
            else -> section(null, "Entering as a human")
        }
        telejump(NUT_CAVE)
    }

    private suspend fun ProtectedAccess.pickNuts() {
        when {
            state >= MONKEY_FREED -> section(null, "Trying to get more red bananas or tchiki monkey nuts")
            varbit(IlmVarBits.nuts) < NAMED -> section(null, "Nutless bush")
            carries(IlmObjs.tchiki_nuts) -> section(null, "Trying to take more nuts")
            inv.isFull() -> section(null, "No inventory room")
            else -> {
                invAdd(inv, IlmObjs.tchiki_nuts, 1)
                val eaten = varbit(IlmVarBits.nuts) >= EATEN
                section(null, if (eaten) "Taking nuts after having them previously stolen by Mizaru" else "Taking nuts")
            }
        }
    }

    private suspend fun ProtectedAccess.grindNuts() {
        invReplace(inv, IlmObjs.tchiki_nuts, 1, IlmObjs.nut_paste)
        section(null, "Grinding nuts")
    }

    /* The red banana */

    private suspend fun ProtectedAccess.bendTree() {
        when {
            state >= MONKEY_FREED -> section(null, "Trying to get more red bananas or tchiki monkey nuts")
            MonkeyRemains.entries.none { wears(it.greegree()) } && IlmObjs.ninja_greegrees.none { wears(it) } ->
                section(null, "Using rope on it as a human")
            IlmObjs.gorilla_greegrees.none { wears(it) } -> section(null, "Using rope on it as a non-gorilla monkey")
            varbit(IlmVarBits.banana) < NAMED -> section(null, "No bananas")
            carries(IlmObjs.red_banana) -> section(null, "Trying to take another red banana")
            inv.isFull() -> section(null, "Using rope on tree with a full inventory")
            else -> {
                invAdd(inv, IlmObjs.red_banana, 1)
                setVarbit(IlmVarBits.tree, TREE_PICKED)
                mes("You bend the tree down with the rope and take a red banana.") // Authored (not Wiki).
                if (varbit(IlmVarBits.banana) >= EATEN) section(null, "Taking banana after it was previously stolen by Miazure")
            }
        }
    }

    private suspend fun ProtectedAccess.sliceBanana() {
        anim(IlmSeqs.slice)
        invReplace(inv, IlmObjs.red_banana, 1, IlmObjs.sliced_banana)
        section(null, "Cutting the red banana")
    }

    /* The snake */

    private suspend fun ProtectedAccess.stuff() {
        if (IlmObjs.stuffing.any { !carries(it) }) {
            // Authored (not Wiki).
            mes("You need a snake corpse, a sliced red banana and some tchiki nut paste to make the dish.")
            return
        }
        for (part in IlmObjs.stuffing) invDel(inv, part, 1)
        invAdd(inv, IlmObjs.stuffed_snake, 1)
        if (state < MONKEY_FREED) reach(STUFFED)
        section(null, "Stuffing the snake")
    }

    private suspend fun ProtectedAccess.cook() {
        // Wiki: 70 Cooking, boostable.
        if (stat(stats.cooking) < COOKING_LEVEL) {
            mes("You need level $COOKING_LEVEL Cooking to cook the stuffed snake.") // Authored (not Wiki).
            return
        }
        anim(IlmSeqs.cook)
        if (!statRandom(stats.cooking, COOK_LOW, COOK_HIGH, invisibleBoost = 0)) {
            invReplace(inv, IlmObjs.stuffed_snake, 1, IlmObjs.burnt_snake)
            section(null, "Burning the stuffed snake")
            return
        }
        invReplace(inv, IlmObjs.stuffed_snake, 1, IlmObjs.cooked_snake)
        statAdvance(stats.cooking, COOK_XP * xpMods.get(player, stats.cooking))
        if (state < MONKEY_FREED) reach(COOKED)
        section(null, "Cooking the stuffed snake")
    }

    companion object {
        const val INSPECTED = 5
        const val KING_ASKED = 10
        const val STUFFED = 20
        const val COOKING_TOLD = 30
        const val COOKED = 40

        /** `hundred_ilm_banana` / `hundred_ilm_nuts`. */
        const val NAMED = 10
        const val EATEN = 20

        /** `hundred_ilm_red_banana_tree`: the cache's children "super before", "before" and "after". */
        const val TREE_UNKNOWN = 0
        const val TREE_NAMED = 1
        const val TREE_PICKED = 3

        private const val COOKING_LEVEL = 70
        private const val SKILL_XP = 10_000.0

        /** OSRS Wiki, "Stuffed snake": 180 Cooking xp; a burnt one gives none. */
        private const val COOK_XP = 180.0

        /**
         * The roll behind the success chart on the OSRS Wiki's "Stuffed snake" page ("approximately a 1/4
         * chance to burn" at 70): these two reproduce its 70.7% at 70, 81% at 80, 91% at 90, 100% at 99.
         */
        private const val COOK_LOW = 1
        private const val COOK_HIGH = 255

        private const val DISH_SECTION = "Talking to the three wise monkeys"
        private const val RECIPE_OPTION = "What are you doing here?"

        /** Authored open tiles (cache map): under the cave's rope, and beside the hole on the hill. */
        val NUT_CAVE = CoordGrid(3024, 5457, 0)
        val NUT_CAVE_MOUTH = CoordGrid(2758, 2731, 0)

        val RFD_AWOWOGEI =
            QuestDef(
                name = "Freeing King Awowogei",
                varbit = { RfdVarBits.monkey },
                complete = MONKEY_FREED,
                questPoints = 1,
                rewards = listOf("10,000 Cooking XP", "10,000 Agility XP", "Access to the Ape Atoll Teleport spell"),
                scrollObj = { IlmObjs.cooked_snake },
                listRow = "subquest_rfd_monkey",
            )
    }
}

internal object IlmNpcs : NpcReferences() {
    val mizaru = find("hundred_ilm_mizaru")
    val kikazaru = find("hundred_ilm_kikazaru")
    val iwazaru = find("hundred_ilm_iwazaru")
    val wise_monkeys = listOf(mizaru, kikazaru, iwazaru)
}

internal object IlmObjs : ObjReferences() {
    val rope = find("rope")
    val knife = find("knife")
    val pestle = find("pestle_and_mortar")
    val monkey_nuts = find("mm_monkey_nuts")
    val red_banana = find("hundred_ilm_red_banana")
    val sliced_banana = find("hundred_ilm_sliced_red_banana")
    val tchiki_nuts = find("hundred_ilm_tchiki_monkey_nuts")
    val nut_paste = find("hundred_ilm_tchiki_monkey_nut_paste")
    val corpse = find("hundred_ilm_snake_corpse")
    val stuffed_snake = find("hundred_ilm_correctly_stuffed_snake")
    val cooked_snake = find("hundred_ilm_cooked_stuffed_snake")
    val burnt_snake = find("100_ilm_snake_burnt")
    /** Kruk's counts as a ninja's (Quest Helper). */
    val kruk_greegree = find("mm2_kruk_greegree")

    val stuffing = listOf(corpse, sliced_banana, nut_paste)
    val shown: List<ObjType> =
        listOf(monkey_nuts, MmObjs.banana, tchiki_nuts, nut_paste, red_banana, corpse, stuffed_snake, cooked_snake)
    val ninja_greegrees: List<ObjType> =
        listOf(MmObjs.small_ninja_greegree, MmObjs.medium_ninja_greegree, kruk_greegree)
    val gorilla_greegrees: List<ObjType> =
        listOf(MmObjs.gorilla_greegree, MmObjs.bearded_gorilla_greegree, MmObjs.ancient_greegree)
}

internal object IlmLocs : LocReferences() {
    val vine_hole = find("100_ilm_vine_hole")
    val nut_cave_rope = find("100_ilm_light_exit_with_rope")
    val nut_bush = find("100_ilm_monkey_nut_bush_01")
    /** `100_ilm_banana_tree_multiloc`'s children, by `hundred_ilm_red_banana_tree`. */
    val banana_trees =
        listOf(
            find("100_ilm_banana_tree_super_before"),
            find("100_ilm_banana_tree_before"),
            find("100_ilm_banana_tree_during"),
            find("100_ilm_banana_tree_after"),
        )
    /** `100_ilm_long_hot_rock_multi`'s children; only the empty one shows (its varbit is never written). */
    val hot_rocks =
        listOf(
            find("100_ilm_long_hot_rock_empty"),
            find("100_ilm_long_hot_rock_snake"),
            find("100_ilm_long_hot_rock_snake_burnt"),
            find("100_ilm_long_hot_rock_snake_cooked"),
        )
}

internal object IlmSeqs : SeqReferences() {
    val slice = find("100_ilm_human_slicing_banana")
    val cook = find("human_cooking")
}

internal object IlmVarBits : VarBitReferences() {
    val banana = find("hundred_ilm_banana")
    val nuts = find("hundred_ilm_nuts")
    val tree = find("hundred_ilm_red_banana_tree")
}
