package org.rsmod.content.quests.recipefordisaster.pirate

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.statAdvance
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpObj3
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SharedHeldUse
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.recipefordisaster.PIRATE_FREED
import org.rsmod.content.quests.recipefordisaster.RfdLocs
import org.rsmod.content.quests.recipefordisaster.RfdNpcs
import org.rsmod.content.quests.recipefordisaster.RfdRequirements
import org.rsmod.content.quests.recipefordisaster.RfdRequirements.meets
import org.rsmod.content.quests.recipefordisaster.RfdStatues
import org.rsmod.content.quests.recipefordisaster.councilLeft
import org.rsmod.content.quests.recipefordisaster.freeMember
import org.rsmod.content.quests.recipefordisaster.setVarbit
import org.rsmod.content.quests.recipefordisaster.varbit
import org.rsmod.game.entity.Npc
import org.rsmod.game.obj.Obj
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Recipe for Disaster: Freeing Pirate Pete (OSRS Wiki, Transcript:Recipe for Disaster/Freeing
 * Pirate Pete). Cache row `subquest_rfd_pirate`, var `100_pirate_quest_var` (Quest Helper's values,
 * each the step you do next there; the transcript's "Varbit 1895 changed" notes agree): 10 Pete
 * inspected, 20 the Cook told the ingredients, 30 Murphy's diving plan, 40 diving gear made, 50
 * Nung's hide task, 70 the five hides given and wire wanted, 80 needle and wire given (the crab
 * pen), 100 the Cook told how to make the fishcake, 110 freed.
 *
 * Not used: 60, only during Nung's speech between the fifth hide and the wire (we set 70 before the
 * speech, so closing it can't leave him asking for hides); 90, a crab killed, the same step as 80.
 *
 * The seabed off Mudskipper Point is level 1 of the map (its locs, Quest Helper's tiles). Pockets
 * of rocks (`hundred_pirate_rocks`) let you stand on the floor: the cavern and the crab pen.
 *
 * Simplified: no swimming animations or weapon restrictions while swimming, no boat cutscene, no
 * pet checks (the cat lines); fishcakes don't burn; the Mogre Guards and the rocks are authored
 * positions (the Wiki has no pins for them).
 */
class RfdPirate
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val statues: RfdStatues,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(RfdPirate::class.java, "rfd_pirate_pete") }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
                "Aris" to RfdNpcs.aris,
                "Cook" to RfdNpcs.cook,
                "Murphy" to PirateNpcs.murphy,
                "Nung" to PirateNpcs.nung,
                "Mogre Guard" to PirateNpcs.guard,
            )
            .mapValues { npcTypes[it.value] }
    }

    override fun ScriptContext.startup() {
        QuestRewards.register(RFD_PIRATE) {
            for (stat in listOf(stats.cooking, stats.crafting, stats.fishing, stats.smithing)) {
                statAdvance(stat, SKILL_XP * xpMods.get(player, stat))
            }
        }
        statues.register(RfdLocs.statue_pirate) { inspect() }
        onOpLocU(RfdLocs.statue_pirate, PirateObjs.fishcake) { free() }
        with(QuestTalk) {
            register(npcTypes, RfdNpcs.cook, RFD_PIRATE, wants = { state in PETE_INSPECTED until PIRATE_FREED }) {
                askFishcake(it)
            }
            register(npcTypes, PirateNpcs.murphy, RFD_PIRATE, wants = { state in COOK_TOLD until PIRATE_FREED }) {
                talkMurphy(it)
            }
            register(npcTypes, PirateNpcs.nung, RFD_PIRATE, wants = { true }) { talkNung(it) }
            register(npcTypes, PirateNpcs.guard, RFD_PIRATE, wants = { true }) { section(it, "Talking to a Mogre Guard") }
        }
        onOpObj3(PirateObjs.rock) { takeRock(it.obj) }
        onLocOpLabel(locTypes, PirateLocs.kelp, "Pick") { pickKelp() }
        onLocOpLabel(locTypes, PirateLocs.anchor, "Climb") { surface() }
        for (entrance in PirateLocs.cave_entrances) {
            onLocOpLabel(locTypes, entrance, "Enter") { enterCave() }
        }
        for (exit in PirateLocs.cave_exits) {
            onLocOpLabel(locTypes, exit, "Exit") { exitCave() }
        }
        for (door in PirateLocs.pen_doors) {
            onLocOpLabel(locTypes, door, "Open") { penDoor() }
        }
        onEvent<NpcKilledEvent> { killed(this) }
        // The fishcake's ingredients.
        onOpHeldU(PirateObjs.pestle, PirateObjs.raw_cod) {
            grind(PirateVarBits.cod_intro, PirateObjs.raw_cod, PirateObjs.ground_cod, "Using raw cod on a pestle and mortar")
        }
        onOpHeldU(PirateObjs.pestle, PirateObjs.kelp) {
            grind(PirateVarBits.kelp_intro, PirateObjs.kelp, PirateObjs.ground_kelp, "Using kelp on a pestle and mortar")
        }
        onOpHeldU(PirateObjs.pestle, PirateObjs.crab_meat) {
            grind(
                PirateVarBits.meat_intro,
                PirateObjs.crab_meat,
                PirateObjs.ground_crab_meat,
                "Using crab meat on a pestle and mortar",
            )
        }
        // Knife on bread is Below Ice Mountain's sandwich too: breadcrumbs once the Cook has told us.
        with(SharedHeldUse) {
            register(PirateObjs.knife, PirateObjs.bread, claims = { varbit(PirateVarBits.crumb_intro) != 0 && state < PIRATE_FREED }) {
                grind(PirateVarBits.crumb_intro, PirateObjs.bread, PirateObjs.breadcrumbs, "Using a knife on bread")
            }
        }
        val parts = PirateObjs.fishcake_parts
        for (i in parts.indices) for (j in i + 1 until parts.size) onOpHeldU(parts[i], parts[j]) { combine() }
        for (range in ranges()) onOpLocU(range, PirateObjs.raw_fishcake) { cookFishcake() }
    }

    /** The ranges a fishcake cooks on: the Cook's, and any other "Range" with a Cook op. */
    private fun ranges(): List<UnpackedLocType> =
        locTypes.values
            .filter { type ->
                val named = type.name.equals("Range", ignoreCase = true) || type.name.equals("Cooking range", ignoreCase = true)
                named && type.op.any { it?.trim().equals("Cook", ignoreCase = true) }
            }

    private val ProtectedAccess.state: Int
        get() = player.questState(RFD_PIRATE)

    private fun ProtectedAccess.setState(value: Int) = player.setQuestState(RFD_PIRATE, value)

    private fun ProtectedAccess.has(obj: ObjType, count: Int = 1): Boolean = invTotal(inv, obj) >= count

    private suspend fun ProtectedAccess.section(
        npc: Npc?,
        title: String,
        conditions: Map<String, () -> Boolean> = emptyMap(),
        options: Map<String, suspend () -> Unit> = emptyMap(),
        boxes: Map<String, suspend () -> Boolean> = emptyMap(),
        actions: Map<String, suspend () -> Unit> = emptyMap(),
        rewrites: (String) -> String = { it },
    ) {
        val hooks =
            SimpleQuestHooks(
                conditions = conditions,
                options = options,
                boxes = boxes,
                actions = actions,
                rewrites = rewrites,
            )
        runQuestSection(npc, dialogue, title, hooks, speakers)
    }

    /* The dining room */

    private suspend fun ProtectedAccess.inspect() {
        when {
            state >= RECIPE_KNOWN && has(PirateObjs.fishcake) -> section(null, "Inspecting Pirate Pete while holding fishcakes")
            state == 0 -> {
                // Wiki: 31 Cooking, boostable.
                if (!meets(RfdRequirements.PIRATE)) {
                    mes("You need level ${RfdRequirements.PIRATE.cooking} Cooking to help Pirate Pete.") // Authored (not Wiki).
                    return
                }
                section(null, "Inspecting Pirate Pete")
                setState(PETE_INSPECTED)
            }
            else -> section(null, "Inspecting Pirate Pete again")
        }
    }

    private suspend fun ProtectedAccess.free() {
        if (state != RECIPE_KNOWN || !has(PirateObjs.fishcake)) return
        invDel(inv, PirateObjs.fishcake, 1)
        freeMember(RFD_PIRATE) {
            section(null, "Using the fishcake on Pirate Pete", rewrites = { it.replace("[number]", councilLeft(player).toString()) })
        }
    }

    /* The Cook's recipe */

    private suspend fun ProtectedAccess.askFishcake(npc: Npc) {
        val ready = PirateObjs.ground_parts.all { has(it) }
        if (state >= PEN_OPEN && ready) {
            // The second "Talking to the Cook" (the recipe is known: combine, then a range).
            section(npc, "Talking to the Cook (2)")
            if (state < RECIPE_KNOWN) setState(RECIPE_KNOWN)
            return
        }
        val asked = { intros: List<VarBitType> -> suspend { for (intro in intros) setVarbit(intro, 1) } }
        // Transcript: the kelp answer sets both; it guesses the crab answer does too (both name both).
        val murphys = listOf(PirateVarBits.meat_intro, PirateVarBits.kelp_intro)
        section(
            npc,
            "Talking to the Cook",
            options =
                mapOf(
                    "Where do I get Ground Cod?" to asked(listOf(PirateVarBits.cod_intro)),
                    "Where do I get Ground Kelp?" to asked(murphys),
                    "Where do I get Ground Giant Crab Meat?" to asked(murphys),
                    "Where do I get Breadcrumbs?" to asked(listOf(PirateVarBits.crumb_intro)),
                ),
            // Transcript: 10 -> 20 when he finds the recipe, before any question.
            boxes =
                mapOf(
                    "The Chef checks one of his cookbooks." to {
                        if (state == PETE_INSPECTED) setState(COOK_TOLD)
                        false
                    }
                ),
        )
    }

    /* Murphy */

    private fun ProtectedAccess.hasGear(): Boolean = owns(PirateObjs.helmet) && owns(PirateObjs.backpack)

    private fun ProtectedAccess.owns(obj: ObjType): Boolean =
        invTotal(inv, obj) > 0 || invTotal(worn, obj) > 0 || invTotal(bank, obj) > 0

    private fun ProtectedAccess.wearsGear(): Boolean =
        invTotal(worn, PirateObjs.helmet) > 0 && invTotal(worn, PirateObjs.backpack) > 0

    /**
     * Each Murphy menu (Transcript RFD Pirate Pete "Select an Option") also offers "Talk about
     * something else.", which runs his own conversation (Fishing Trawler's QuestTalk default).
     * Wiki lists it under the first and third menus; on "Talking to Murphy again" it is Authored
     * (not Wiki): the same quest=no option inferred for the second menu.
     */
    private suspend fun ProtectedAccess.talkMurphy(npc: Npc) {
        var other = false
        val elseOption = mapOf(SOMETHING_ELSE to suspend { other = true })
        when {
            state == COOK_TOLD -> {
                section(npc, "Talking to Murphy", options = elseOption)
                if (!other) setState(MURPHY_TOLD)
            }
            state == MURPHY_TOLD ->
                section(
                    npc,
                    "Talking to Murphy again",
                    options = elseOption,
                    conditions =
                        mapOf(
                            "If the player doesn't have a fishbowl:" to { !has(PirateObjs.fishbowl) },
                            "If the player has a fishbowl:" to { has(PirateObjs.fishbowl) },
                        ),
                    boxes =
                        mapOf(
                            "Murphy attaches some tubes to the backpack and the fishbowl and puts a rubber hood inside." to {
                                invDel(inv, PirateObjs.fishbowl, 1)
                                invAdd(inv, PirateObjs.helmet, 1)
                                invAdd(inv, PirateObjs.backpack, 1)
                                setState(GEARED)
                                false
                            }
                        ),
                )
            else -> other = murphyAgain(npc)
        }
        if (other) with(QuestTalk) { talkDefault(npc, PirateNpcs.murphy) }
    }

    /** @return whether the player picked "Talk about something else.". */
    private suspend fun ProtectedAccess.murphyAgain(npc: Npc): Boolean {
        var other = false
        val kg = player.runWeight / 1000
        // The replacement lines ("Sure, here you go...") hand the lost piece over.
        var lostHelmet = false
        var lostBackpack = false
        section(
            npc,
            "Talking to Murphy again again",
            options = mapOf(SOMETHING_ELSE to suspend { other = true }),
            conditions =
                mapOf(
                    "If the player has lost their diving helmet:" to { (!owns(PirateObjs.helmet)).also { lostHelmet = it } },
                    "If the player has lost their diving apparatus:" to {
                        (owns(PirateObjs.helmet) && !owns(PirateObjs.backpack)).also { lostBackpack = it }
                    },
                    "If the player has a full inventory:" to { inv.isFull() },
                    "If the player has all their equipment:" to { hasGear() },
                    "If the player doesn't have the diving equipment on:" to { !wearsGear() },
                    "If the player weighs more than 27kg:" to { wearsGear() && kg > MAX_KG },
                    "If the player has any pet other than a cat following them:" to { false },
                    "If the player has a cat following them:" to { false },
                    "If the player has a cat in their inventory:" to { false },
                    "If the player is properly equipped:" to { wearsGear() && kg <= MAX_KG },
                ),
            actions =
                mapOf(
                    "(Cutscene plays of Murphy taking the player out on a boat.)" to {
                        // A dive left by teleport or death never climbed the anchor: start it as surfacing
                        // would have left it (rsmod-backlog#1263).
                        setVarbit(PirateVarBits.rocks, 0)
                        setVarbit(PirateVarBits.onfloor, 0)
                        telejump(SEABED_ARRIVAL)
                    }
                ),
        )
        if (lostHelmet && !inv.isFull()) invAdd(inv, PirateObjs.helmet, 1)
        if (lostBackpack && !inv.isFull()) invAdd(inv, PirateObjs.backpack, 1)
        return other
    }

    /* The seabed */

    private suspend fun ProtectedAccess.takeRock(obj: Obj) {
        val rocks = varbit(PirateVarBits.rocks)
        if (!objRepo.del(obj)) return
        if (rocks >= ROCKS) {
            section(null, "Picking up rocks", conditions = mapOf("If the player picks up a 6th rock:" to { true }))
            return
        }
        setVarbit(PirateVarBits.rocks, rocks + 1)
        section(null, "Picking up rocks", conditions = mapOf("If the player is holding less than 5 rocks:" to { true }))
    }

    private suspend fun ProtectedAccess.pickKelp() {
        if (inv.isFull()) {
            mes("You don't have enough inventory space.")
            return
        }
        invAdd(inv, PirateObjs.kelp, 1)
        section(null, "Picking kelp")
    }

    private suspend fun ProtectedAccess.enterCave() {
        if (state < NUNG_TASK) {
            section(null, "Trying to enter the Underwater Cavern Entrance early")
            return
        }
        val enough = varbit(PirateVarBits.rocks) >= ROCKS
        section(
            null,
            "Entering the Underwater Cavern Entrance",
            conditions =
                mapOf(
                    "If the player hasn't collected 5 rocks:" to { !enough },
                    "If the player has enough rocks:" to { enough },
                ),
        )
        if (!enough) return
        setVarbit(PirateVarBits.onfloor, 1)
        telejump(CAVE_INSIDE)
    }

    private suspend fun ProtectedAccess.exitCave() {
        telejump(CAVE_OUTSIDE)
        setVarbit(PirateVarBits.onfloor, 0)
        section(null, "Exit the Underwater Cavern Entrance")
    }

    private suspend fun ProtectedAccess.penDoor() {
        if (player.coords.z >= PEN_INSIDE.z) {
            telejump(PEN_OUTSIDE)
            setVarbit(PirateVarBits.onfloor, 0)
            section(null, "Exiting the crab pen")
            return
        }
        if (state < PEN_OPEN) {
            section(null, "Trying to open the Pen Door early")
            return
        }
        val enough = varbit(PirateVarBits.rocks) >= ROCKS
        section(null, "Trying to enter the crab pen", conditions = mapOf("If the player does not have enough rocks:" to { !enough }))
        if (!enough) return
        setVarbit(PirateVarBits.onfloor, 1)
        telejump(PEN_INSIDE)
    }

    private suspend fun ProtectedAccess.surface() {
        val rocks = varbit(PirateVarBits.rocks) > 0
        section(null, "Climbing the anchor", conditions = mapOf("If the player is holding any rocks:" to { rocks }))
        setVarbit(PirateVarBits.rocks, 0)
        setVarbit(PirateVarBits.onfloor, 0)
        // Wiki: hides not yet given to Nung don't survive the surface.
        val hides = invTotal(inv, PirateObjs.hide)
        if (hides > 0) invDel(inv, PirateObjs.hide, hides)
        telejump(PORT_KHAZARD)
    }

    /* Nung */

    private suspend fun ProtectedAccess.talkNung(npc: Npc) {
        when {
            state < GEARED -> section(npc, "Talking to Nung again")
            state == GEARED -> {
                section(npc, "Talking to Nung", actions = mapOf("(Cutscene highlighting the Underwater Cavern Entrance plays.)" to {}))
                setState(NUNG_TASK)
            }
            state == NUNG_TASK && has(PirateObjs.hide) -> giveHides(npc)
            state == NUNG_TASK -> section(npc, "Talking to Nung again")
            state == HIDES_DONE && has(PirateObjs.needle) && has(PirateObjs.wire, WIRES) -> {
                section(npc, "Talking to Nung with the wire and needle")
                invDel(inv, PirateObjs.needle, 1)
                invDel(inv, PirateObjs.wire, WIRES)
                setState(PEN_OPEN)
            }
            state == HIDES_DONE -> section(npc, "Talking to Nung without the wire and needle")
            else -> section(npc, "Talking to Nung again (2)")
        }
    }

    private suspend fun ProtectedAccess.giveHides(npc: Npc) {
        val given = varbit(PirateVarBits.hides)
        val take = minOf(invTotal(inv, PirateObjs.hide), HIDES - given)
        invDel(inv, PirateObjs.hide, take)
        val total = given + take
        setVarbit(PirateVarBits.hides, total)
        // Before the speech: closing it must not leave all five hides given and Nung still asking.
        if (total >= HIDES) setState(HIDES_DONE)
        section(
            npc,
            "Bringing Nung the Mudskipper hides",
            conditions =
                mapOf(
                    "If the player has given Nung fewer than 5 hides:" to { total < HIDES },
                    "If the player has given Nung 5 hides:" to { total >= HIDES },
                ),
            rewrites = { it.replace("[number]", (HIDES - total).toString()) },
        )
    }

    /** Mudskippers drop a hide, crabs their meat (Wiki drop tables: always). */
    private fun killed(event: NpcKilledEvent) {
        val type = event.npc.type.id
        val drop =
            when (type) {
                in PirateNpcs.mudskippers.map { it.id } -> PirateObjs.hide
                in PirateNpcs.crabs.map { it.id } -> PirateObjs.crab_meat
                else -> return
            }
        objRepo.add(drop, event.npc.coords, DROP_TICKS, receiver = event.hero)
    }

    /* Ingredients and the fishcake */

    private suspend fun ProtectedAccess.grind(intro: VarBitType, from: ObjType, to: ObjType, title: String) {
        if (varbit(intro) == 0) {
            mes("Nothing interesting happens.")
            return
        }
        invDel(inv, from, 1)
        invAdd(inv, to, 1)
        section(null, title)
    }

    private suspend fun ProtectedAccess.combine() {
        if (state < RECIPE_KNOWN) {
            section(null, "Trying to combine the ingredients early")
            return
        }
        if (!PirateObjs.ground_parts.all { has(it) }) return
        for (obj in PirateObjs.ground_parts) invDel(inv, obj, 1)
        invAdd(inv, PirateObjs.raw_fishcake, 1)
        section(null, "Combining the ingredients")
    }

    private suspend fun ProtectedAccess.cookFishcake() {
        invDel(inv, PirateObjs.raw_fishcake, 1)
        invAdd(inv, PirateObjs.fishcake, 1)
        section(null, "Cooking a fishcake")
    }

    companion object {
        const val PETE_INSPECTED = 10
        const val COOK_TOLD = 20
        const val MURPHY_TOLD = 30
        const val GEARED = 40
        const val NUNG_TASK = 50
        const val HIDES_DONE = 70
        const val PEN_OPEN = 80
        const val RECIPE_KNOWN = 100

        private const val ROCKS = 5
        private const val HIDES = 5
        private const val WIRES = 3
        private const val MAX_KG = 27
        private const val SOMETHING_ELSE = "Talk about something else."
        private const val DROP_TICKS = 200
        private const val SKILL_XP = 1000.0

        /** Beside the anchor chain (2963,9477): where Murphy drops you. Authored tile. */
        val SEABED_ARRIVAL = CoordGrid(2963, 9479, 1)
        /** Either side of the Underwater Cavern Entrance (2949-2950,9516) and its exit (9519). */
        val CAVE_OUTSIDE = CoordGrid(2950, 9515, 1)
        val CAVE_INSIDE = CoordGrid(2950, 9520, 1)
        /** Either side of the Pen Door (2974-2975,9514). */
        val PEN_OUTSIDE = CoordGrid(2974, 9513, 1)
        val PEN_INSIDE = CoordGrid(2974, 9515, 1)
        /** Murphy's quay at Port Khazard. */
        val PORT_KHAZARD = CoordGrid(2667, 3162, 0)

        val RFD_PIRATE =
            QuestDef(
                name = "Freeing Pirate Pete",
                varbit = { PirateVarBits.quest },
                complete = PIRATE_FREED,
                questPoints = 1,
                rewards = listOf("1,000 Cooking XP", "1,000 Crafting XP", "1,000 Fishing XP", "1,000 Smithing XP"),
                scrollObj = { PirateObjs.fishcake },
                listRow = "subquest_rfd_pirate",
            )
    }
}

internal object PirateNpcs : NpcReferences() {
    val murphy = find("murphy")
    val nung = find("100_pirate_mogre_nung")
    val guard = find("100_pirate_mogre_guard")
    val mudskippers = listOf(find("hundred_pirate_giant_mudskipper"), find("hundred_pirate_giant_mudskipper_2"))
    val crabs = listOf(find("hundred_pirate_giant_crab"), find("hundred_pirate_giant_crab_2"))
}

internal object PirateLocs : LocReferences() {
    val kelp = find("kelp_pickingpoint")
    val anchor = find("anchor_middle")
    val cave_entrances =
        listOf(find("seabed2_cavewall_mudskipper_caveentrancel"), find("seabed2_cavewall_mudskipper_caveentrancer"))
    val cave_exits = listOf(find("seabed2_cavewall_mudskipper_caveexitl"), find("seabed2_cavewall_mudskipper_caveexitr"))
    val pen_doors = listOf(find("pen_wall_doorl"), find("pen_wall_doorr"))
}

internal object PirateObjs : ObjReferences() {
    val fishbowl = find("fishbowl_empty")
    val helmet = find("hundred_pirate_diving_helmet")
    val backpack = find("hundred_pirate_diving_backpack")
    val rock = find("hundred_pirate_rock")
    val kelp = find("hundred_pirate_kelp")
    val hide = find("hundred_pirate_mudskipper_hide")
    val crab_meat = find("hundred_pirate_giant_crab_meat")
    val needle = find("needle")
    val wire = find("bronzecraftwire")
    val pestle = find("pestle_and_mortar")
    val knife = find("knife")
    val raw_cod = find("raw_cod")
    val bread = find("bread")
    val ground_cod = find("hundred_pirate_ground_cod")
    val ground_kelp = find("hundred_pirate_ground_kelp")
    val ground_crab_meat = find("hundred_pirate_ground_giant_crab_meat")
    val breadcrumbs = find("hundred_pirate_breadcrumbs")
    val ground_parts = listOf(ground_cod, ground_kelp, ground_crab_meat, breadcrumbs)
    val fishcake_parts = ground_parts
    val raw_fishcake = find("hundred_pirate_raw_fishcake")
    val fishcake = find("hundred_pirate_fishcake")
}

internal object PirateVarBits : VarBitReferences() {
    val quest = find("100_pirate_quest_var")
    val rocks = find("hundred_pirate_rocks")
    val onfloor = find("hundred_pirate_underwater_onfloor")
    val hides = find("hundred_pirate_number_of_hides")
    val cod_intro = find("hundred_pirate_cod_intro")
    val kelp_intro = find("hundred_pirate_kelp_intro")
    val meat_intro = find("hundred_pirate_meat_intro")
    val crumb_intro = find("hundred_pirate_crumb_intro")
}
