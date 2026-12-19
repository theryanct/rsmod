package org.rsmod.content.quests.recipefordisaster

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.baseCookingLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.grantQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.framework.showQuestComplete
import org.rsmod.content.quests.recipefordisaster.finale.FinaleScenes
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocType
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
 * Recipe for Disaster, the core (OSRS Wiki "Recipe for Disaster/Another Cook's Quest", Transcript:
 * Recipe for Disaster/Another Cook's Quest). Each subquest is its own cache quest row with its own
 * progress var, scroll and quest point (`subquest_rfd_*`, quest_end_states.tsv); this script owns
 * the first one (`subquest_rfd_intro`, `hundred_main_quest_var` 0..2) plus the dining room the rest
 * share: the Lumbridge Cook, the council cutscene (main var 3), Aris, the barriers out and the eight
 * frozen council members' Inspect (each subquest registers its own in [RfdStatues]).
 *
 * Main var (Quest Helper RFDStart): 0 not started, 1 fetching the ingredients, 2 handed over
 * (Another Cook's Quest complete), 3 the council frozen (the subquests open), 4 the final fight, 5
 * complete ([RfdFinale]).
 */
class RecipeForDisaster
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val statues: RfdStatues,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(RecipeForDisaster::class.java, "rfd_another_cooks_quest") }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "Cook" to RfdNpcs.cook,
            "Aris" to RfdNpcs.aris,
            "Duke Horacio" to RfdNpcs.duke,
            "Osman" to RfdNpcs.osman,
            "Osman/Selim" to RfdNpcs.osman,
            "Mountain Dwarf" to RfdNpcs.council_dwarf,
            "Pirate Pete" to RfdNpcs.council_pirate,
            "General Bentnoze" to RfdNpcs.council_bentnoze,
            "General Wartface" to RfdNpcs.council_wartface,
            "Skrach Uglogwee" to RfdNpcs.council_skrach,
            "Lumbridge Guide" to RfdNpcs.council_guide,
            "Evil Dave" to RfdNpcs.council_dave,
            "Sir Amik Varze" to RfdNpcs.council_amik,
            "Awowogei" to RfdNpcs.council_awowogei,
            "Mysterious Old Man" to RfdNpcs.old_man,
            "Evil Bob" to RfdNpcs.evil_bob,
            "Culinaromancer" to RfdNpcs.culinaromancer,
        ).mapValues { npcTypes[it.value] }
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            // The Cook is Cook's Assistant's until that's done; after it, this quest's.
            register(npcTypes, RfdNpcs.cook, RFD_INTRO, wants = { player.isQuestComplete(COOKS_ASSISTANT) }) {
                talkCook(it)
            }
            register(npcTypes, RfdNpcs.aris_base, RFD_INTRO, wants = { true }) { talkAris(it) }
        }
        // Using an ingredient on the Cook is the same as talking to him about them.
        for (obj in RfdObjs.ingredients) onOpNpcU(RfdNpcs.cook, obj) { talkCook(it.npc) }
        onOpHeldU(RfdObjs.ashes, RfdObjs.fruit_blast) { makeDirtyBlast() }
        onHeldOpLabel(objTypes, RfdObjs.dirty_blast, "Drink") { section(null, "Attempting to drink the dirty blast") }
        onLocOpLabel(locTypes, RfdLocs.kitchen_door, "Open") { throughKitchenDoor() }
        onLocOpLabel(locTypes, RfdLocs.hall_door_left, "Open") { throughHallDoor() }
        onLocOpLabel(locTypes, RfdLocs.hall_door_right, "Open") { throughHallDoor() }
        onLocOpLabel(locTypes, RfdLocs.barrier_kitchen, "Pass-through") { telejumpNear(KITCHEN_SIDE) }
        for (barrier in RfdLocs.barriers_hall) {
            onLocOpLabel(locTypes, barrier, "Pass-through") { telejumpNear(HALL_SIDE) }
        }
        for ((statue, _) in RfdStatues.SECTIONS) {
            onLocOpLabel(locTypes, statue(), "Inspect") { inspect(statue()) }
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(RFD_INTRO)

    private suspend fun ProtectedAccess.section(
        npc: Npc?,
        title: String,
        conditions: Map<String, () -> Boolean> = emptyMap(),
        options: Map<String, suspend () -> Unit> = emptyMap(),
        rewrites: (String) -> String = { it },
    ) {
        val hooks = SimpleQuestHooks(conditions = conditions, options = options, rewrites = rewrites)
        runQuestSection(npc, dialogue, title, hooks, speakers)
    }

    /* The Cook */

    private suspend fun ProtectedAccess.talkCook(npc: Npc) {
        when {
            state == 0 -> section(npc, "Starting out", options = mapOf("Yes." to { start() }))
            state == FETCHING && hasAll() -> {
                section(npc, "Talking to the cook with all of the ingredients")
                handIn()
            }
            state == FETCHING -> talkCookMissing(npc)
            state == HANDED_IN -> section(npc, "Talking to the Cook again")
            state == RfdFinale.PORTAL_OPEN -> with(FinaleScenes) { cookDuringTheFinale(npc) }
            else -> talkRecipeForSuccess(npc)
        }
    }

    private fun ProtectedAccess.meetsRequirements(): Boolean =
        player.isQuestComplete(COOKS_ASSISTANT) && player.baseCookingLvl >= COOKING_LEVEL

    private fun ProtectedAccess.start() {
        if (!meetsRequirements()) {
            mes("You need level $COOKING_LEVEL Cooking to start Recipe for Disaster.") // Authored (not Wiki).
            return
        }
        player.setQuestState(RFD_INTRO, FETCHING)
        // "I have given you 100 coins to cover any expenses you may incur."
        invAddOrDrop(objRepo, RfdObjs.coins, EXPENSES)
    }

    private fun ProtectedAccess.has(obj: ObjType): Boolean = invTotal(inv, obj) > 0

    private fun ProtectedAccess.hasAll(): Boolean = RfdObjs.ingredients.all { has(it) }

    private suspend fun ProtectedAccess.talkCookMissing(npc: Npc) {
        val held = RfdObjs.ingredients.filter { has(it) }
        val missing = RfdObjs.ingredients.filterNot { has(it) }
        val only = { obj: ObjType -> missing.size == 1 && missing.single() == obj }
        section(
            npc,
            "Talking to the cook without all of the ingredients",
            conditions =
                mapOf(
                    "If the player has none of the ingredients:" to { held.isEmpty() },
                    "If the player has some of the ingredients:" to { held.isNotEmpty() },
                    "If the player has only one of the ingredients:" to { held.size == 1 },
                    "If the player has only two of the ingredients:" to { held.size == 2 },
                    "If the player is missing only the eye of newt:" to { only(RfdObjs.eye_of_newt) },
                    "If the player is missing only the rotten tomato:" to { only(RfdObjs.rotten_tomato) },
                    "If the player is missing only the greenman's ale:" to { only(RfdObjs.greenmans_ale) },
                    "If the player is missing only the dirty blast:" to { only(RfdObjs.dirty_blast) },
                ),
            rewrites = { text -> heldItems(text, held) },
        )
    }

    /** The transcript's "[a/an] [item name]" / "[a/an] [item 1] and [a/an] [item 2]". */
    private fun heldItems(text: String, held: List<ObjType>): String {
        val names = held.map { INGREDIENT_NAMES[it.internalName] ?: "" }
        return when {
            "[item name]" in text && names.isNotEmpty() -> text.replace("[a/an] [item name]", names[0])
            "[item 1]" in text && names.size >= 2 ->
                text.replace("[a/an] [item 1]", names[0]).replace("[a/an] [item 2]", names[1])
            else -> text
        }
    }

    private fun ProtectedAccess.handIn() {
        if (state != FETCHING || !hasAll()) return
        for (obj in RfdObjs.ingredients) invDel(inv, obj, 1)
        completeQuest(RFD_INTRO) // main var 2, HANDED_IN
    }

    /** Main var 3+: the Cook remembers the player saving the council (the time bubble). */
    private suspend fun ProtectedAccess.talkRecipeForSuccess(npc: Npc) {
        val first = varbit(RfdVarBits.timebubble_exposition) == 0
        if (first) setVarbit(RfdVarBits.timebubble_exposition, 1)
        section(
            npc,
            "Recipe for Success",
            conditions =
                RfdStatues.INSPECTED.mapValues { (_, inspected) -> { inspected(this) } } +
                    ("When talking to the cook for the first time:" to { first }),
        )
    }

    /* The dirty blast */

    private suspend fun ProtectedAccess.makeDirtyBlast() {
        invDel(inv, RfdObjs.ashes, 1)
        invDel(inv, RfdObjs.fruit_blast, 1)
        invAdd(inv, RfdObjs.dirty_blast, 1)
        section(null, "Using ashes on a fruit blast")
    }

    /* The dining room */

    /** Time runs again from main var 4: the doors lead into the castle's own room, and back out. */
    private suspend fun ProtectedAccess.throughKitchenDoor() {
        when {
            state < RfdFinale.PORTAL_OPEN -> enterDiningRoom(FROM_KITCHEN)
            player.coords.z > KITCHEN_DOOR_Z -> telejumpNear(KITCHEN_SIDE)
            else -> telejumpNear(INSIDE_KITCHEN_DOOR)
        }
    }

    private suspend fun ProtectedAccess.throughHallDoor() {
        when {
            state < RfdFinale.PORTAL_OPEN -> enterDiningRoom(FROM_HALL)
            player.coords.x < HALL_DOOR_X -> telejumpNear(HALL_SIDE)
            else -> telejumpNear(INSIDE_HALL_DOOR)
        }
    }

    private suspend fun ProtectedAccess.enterDiningRoom(landing: CoordGrid) {
        when {
            state < HANDED_IN -> mes("The door won't open.") // Authored (not Wiki): before the feast.
            state == HANDED_IN -> {
                telejumpNear(landing)
                section(null, "The Lumbridge Secret Council", conditions = COUNCIL_CONDITIONS)
                player.setQuestState(RFD_INTRO, FROZEN)
            }
            else -> {
                telejumpNear(landing)
                // Everyone was freed before this part existed, or the server stopped in between.
                if (councilLeft(player) == 0) with(FinaleScenes) { restartTime() }
            }
        }
    }

    private suspend fun ProtectedAccess.talkAris(npc: Npc) {
        when {
            state == RfdFinale.PORTAL_OPEN -> with(FinaleScenes) { arisByThePortal(npc) }
            state == FROZEN && councilLeft(player) == 0 -> with(FinaleScenes) { restartTime() }
            else -> section(npc, "Talking to Aris")
        }
    }

    private suspend fun ProtectedAccess.inspect(statue: LocType) {
        if (state < FROZEN) return
        statues.inspect(this, statue)
    }

    companion object {
        const val FETCHING = 1
        const val HANDED_IN = 2
        /** The council frozen in the time bubble: the subquests open (QH: main var >= 3). */
        const val FROZEN = 3

        private const val COOKING_LEVEL = 10
        private const val EXPENSES = 100

        /** Beneath Cursed Sands isn't built: Osman is still the Emir's spymaster. */
        private val COUNCIL_CONDITIONS: Map<String, () -> Boolean> =
            mapOf(
                "If Beneath Cursed Sands hasn't been completed:" to { true },
                "If Beneath Cursed Sands has been completed:" to { false },
            )

        private val INGREDIENT_NAMES =
            mapOf(
                "eye_of_newt" to "an eye of newt",
                "greenmans_ale" to "a Greenman's ale",
                "rotten_tomato" to "a rotten tomato",
                "hundred_fruit_blast" to "a 'Dirty Blast'",
            )

        /** Through the kitchen door / the hall's double doors (the room's matching barriers). */
        val FROM_KITCHEN = CoordGrid(1861, 5317, 0)
        val FROM_HALL = CoordGrid(1866, 5323, 0)
        /** Back out: the kitchen side of its door / the hall side of the double doors. */
        val KITCHEN_SIDE = CoordGrid(3207, 3216, 0)
        val HALL_SIDE = CoordGrid(3214, 3222, 0)
        /** The castle's own dining room, just inside its two doors (cache map). */
        val INSIDE_KITCHEN_DOOR = CoordGrid(3207, 3218, 0)
        val INSIDE_HALL_DOOR = CoordGrid(3212, 3222, 0)
        private const val KITCHEN_DOOR_Z = 3217
        private const val HALL_DOOR_X = 3213

        val RFD_INTRO =
            QuestDef(
                name = "Another Cook's Quest",
                varbit = { RfdVarBits.main },
                complete = HANDED_IN,
                questPoints = 1,
                rewards =
                    listOf(
                        "The invitation to the feast of a lifetime!",
                        "Access to the Culinaromancer's Chest",
                    ),
                scrollObj = { RfdObjs.dirty_blast },
                listRow = "subquest_rfd_intro",
            )
    }
}

/**
 * The dining room's eight frozen council members. Each subquest registers what its member's
 * Inspect does ([register]); until one does (chapters B and C), Inspect plays that member's
 * transcript section with no progress. Per world (injected), so test worlds don't share it.
 */
@Singleton
class RfdStatues @Inject constructor(private val npcTypes: NpcTypeList) {
    private val handlers = HashMap<Int, suspend ProtectedAccess.() -> Unit>()
    private val fallbacks = HashMap<String, QuestDialogue>()

    fun register(statue: LocType, handler: suspend ProtectedAccess.() -> Unit) {
        handlers[statue.id] = handler
    }

    internal suspend fun inspect(access: ProtectedAccess, statue: LocType) {
        handlers[statue.id]?.let { return it(access) }
        val (_, file, title) = SECTIONS.first { it.first().id == statue.id }
        val dialogue = fallbacks.getOrPut(file) { QuestDialogue.load(RfdStatues::class.java, file) }
        with(access) { runQuestSection(null, dialogue, title, SimpleQuestHooks(), mapOf("Aris" to npcTypes[RfdNpcs.aris])) }
    }

    companion object {
        /** Statue loc, its subquest's dialogue file, its first Inspect section. */
        val SECTIONS: List<Triple<() -> LocType, String, String>> =
            listOf(
                Triple({ RfdLocs.statue_dwarf }, "dwarf/rfd_mountain_dwarf", "Inspecting the dwarf"),
                Triple({ RfdLocs.statue_bentnoze }, "goblins/rfd_goblin_generals", "Inspecting the Goblin Generals"),
                Triple({ RfdLocs.statue_wartface }, "goblins/rfd_goblin_generals", "Inspecting the Goblin Generals"),
                Triple({ RfdLocs.statue_pirate }, "pirate/rfd_pirate_pete", "Inspecting Pirate Pete"),
                Triple({ RfdLocs.statue_guide }, "guide/rfd_lumbridge_guide", "Inspecting the Lumbridge Guide"),
                Triple({ RfdLocs.statue_dave }, "dave/rfd_evil_dave", "Inspecting Evil Dave"),
                Triple({ RfdLocs.statue_skrach }, "ogre/rfd_skrach", "Inspecting Skrach Uglogwee"),
                Triple({ RfdLocs.statue_amik }, "amik/rfd_sir_amik", "Inspecting Sir Amik Varze"),
                Triple({ RfdLocs.statue_awowogei }, "awowogei/rfd_awowogei", "Inspecting King Awowogei"),
            )

        /** The Cook's "If the player has inspected ..." conditions: that subquest's var moved off 0. */
        val INSPECTED: Map<String, (ProtectedAccess) -> Boolean> =
            mapOf(
                "If the player has inspected the mountain dwarf:" to { a -> a.varbit(RfdVarBits.dwarf) > 0 },
                "If the player has not inspected the mountain dwarf:" to { a -> a.varbit(RfdVarBits.dwarf) == 0 },
                "If the player has inspected the goblin generals:" to { a -> a.varbit(RfdVarBits.goblins) > 0 },
                "If the player has not inspected the goblin generals:" to { a -> a.varbit(RfdVarBits.goblins) == 0 },
                "If the player has inspected Pirate Pete:" to { a -> a.varbit(RfdVarBits.pirate) > 0 },
                "If the player has not inspected Pirate Pete:" to { a -> a.varbit(RfdVarBits.pirate) == 0 },
                "If the player has inspected the Lumbridge Guide:" to { a -> a.varbit(RfdVarBits.guide) > 0 },
                "If the player has not inspected the Lumbridge Guide:" to { a -> a.varbit(RfdVarBits.guide) == 0 },
                "If the player has inspected Evil Dave:" to { a -> a.varbit(RfdVarBits.dave) > 0 },
                "If the player has not inspected Evil Dave:" to { a -> a.varbit(RfdVarBits.dave) == 0 },
                "If the player has inspected Skrach Uglogwee:" to { a -> a.varbit(RfdVarBits.ogre) > 0 },
                "If the player has not inspected Skrach Uglogwee:" to { a -> a.varbit(RfdVarBits.ogre) == 0 },
                "If the player has inspected Sir Amik Varze:" to { a -> a.varbit(RfdVarBits.amik) > 0 },
                "If the player has not inspected Sir Amik Varze:" to { a -> a.varbit(RfdVarBits.amik) == 0 },
                "If the player has inspected King Awowogei:" to { a -> a.varbit(RfdVarBits.monkey) > 0 },
                "If the player has not inspected King Awowogei:" to { a -> a.varbit(RfdVarBits.monkey) == 0 },
            )
    }
}

internal fun ProtectedAccess.varbit(type: VarBitType): Int = vars[type]

internal fun ProtectedAccess.setVarbit(type: VarBitType, value: Int) =
    VarPlayerIntMapSetter.set(player, type, value)

internal object RfdNpcs : NpcReferences() {
    val cook = find("cook")
    val aris = find("hundred_aris")
    /** `hundred_aris`'s face from the council on (`hundred_main_quest_var` 3+); the base has no ops. */
    val aris_base = find("hundred_aris_base")
    val duke = find("duke_of_lumbridge")
    val osman = find("100_osman")
    val council_dwarf = find("100_dwarf_mountain")
    val council_pirate = find("100_pirate")
    val council_bentnoze = find("100_general_bentnoze")
    val council_wartface = find("100_general_wartface")
    val council_skrach = find("100_skrach_uglogwee")
    val council_guide = find("100_lumbridge_guide")
    val council_dave = find("100_agrith_dave")
    val council_amik = find("100_sir_amik_varze")
    val council_awowogei = find("100_mm_awowogei_cutscene")
    val old_man = find("macro_mysterious_old_man")
    val evil_bob = find("macro_evil_bob_outside")
    val culinaromancer = find("hundred_culinaromancer")
}

internal object RfdObjs : ObjReferences() {
    val coins = find("coins")
    val eye_of_newt = find("eye_of_newt")
    val greenmans_ale = find("greenmans_ale")
    val rotten_tomato = find("rotten_tomato")
    val fruit_blast = find("fruit_blast")
    val ashes = find("ashes")
    /** The 'Dirty Blast' (fruit blast + ashes). */
    val dirty_blast = find("hundred_fruit_blast")
    val ingredients = listOf(eye_of_newt, greenmans_ale, rotten_tomato, dirty_blast)
}

internal object RfdLocs : LocReferences() {
    val kitchen_door = find("hundred_lumbridge_door")
    val hall_door_left = find("hundred_lumbridge_doubledoorl")
    val hall_door_right = find("hundred_lumbridge_doubledoorr")
    val barrier_kitchen = find("hundred_portal_door1")
    val barriers_hall = listOf(find("hundred_portal_door2"), find("hundred_portal_door3"))
    val statue_dwarf = find("hundred_dwarf_ambassador_base")
    val statue_bentnoze = find("hundred_goblin1_base")
    val statue_wartface = find("hundred_goblin2_base")
    val statue_pirate = find("hundred_pirate_base")
    val statue_guide = find("hundred_guide_base")
    val statue_dave = find("hundred_dave_base")
    val statue_skrach = find("hundred_ogre_base")
    val statue_amik = find("hundred_varze_base")
    val statue_awowogei = find("hundred_monkey_base")
}

internal object RfdVarBits : VarBitReferences() {
    val main = find("hundred_main_quest_var")
    val timebubble_exposition = find("hundred_timebubble_exposition")
    val dwarf = find("hundred_dwarf_quest")
    val goblins = find("100goblin")
    val pirate = find("100_pirate_quest_var")
    val guide = find("100guide_prog")
    val dave = find("hundred_dave_main")
    val ogre = find("100_ogre_prog")
    val amik = find("chickenquest")
    val monkey = find("hundred_ilm_quest")
}

/**
 * Frees a council member: end state, quest point and xp are granted together, before Aris's [lastLine],
 * so no save can hold the freed member without his reward (the autosave runs during a chat too). The
 * scroll follows the line, also when the chat is closed. Freeing the last one restarts time first
 * (main var 4).
 */
internal suspend fun ProtectedAccess.freeMember(quest: QuestDef, lastLine: suspend ProtectedAccess.() -> Unit) {
    if (player.grantQuest(quest)) with(QuestRewards) { grant(quest) }
    if (councilLeft(player) > 0 || player.questState(RecipeForDisaster.RFD_INTRO) != RecipeForDisaster.FROZEN) {
        commitOnClose({ showQuestComplete(quest) }) { lastLine() }
        return
    }
    with(FinaleScenes) { restartTime(before = lastLine) { showQuestComplete(quest) } }
}

/** Council members still frozen (of the eight seats; the goblin generals are one). */
internal fun councilLeft(player: Player): Int =
    listOf(
            RfdVarBits.dwarf to DWARF_FREED,
            RfdVarBits.goblins to GOBLINS_FREED,
            RfdVarBits.pirate to PIRATE_FREED,
            RfdVarBits.guide to GUIDE_FREED,
            RfdVarBits.dave to DAVE_FREED,
            RfdVarBits.ogre to OGRE_FREED,
            RfdVarBits.amik to AMIK_FREED,
            RfdVarBits.monkey to MONKEY_FREED,
        )
        .count { (varbit, freed) -> player.vars[varbit] < freed }

/** The subquests' end states (quest_end_states.tsv). */
internal const val DWARF_FREED = 60
internal const val GOBLINS_FREED = 40
internal const val PIRATE_FREED = 110
internal const val GUIDE_FREED = 5
internal const val DAVE_FREED = 5
internal const val OGRE_FREED = 170
internal const val AMIK_FREED = 20
internal const val MONKEY_FREED = 50
