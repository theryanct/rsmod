package org.rsmod.content.skills.cooking.configs

import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.game.type.obj.ObjType

internal typealias cooking_objs = CookingObjs

internal typealias cooking_seqs = CookingSeqs

internal typealias cooking_locs = CookingLocs

internal object CookingObjs : ObjReferences() {
    val gauntlets_of_cooking = find("gauntlets_of_cooking")
    val bread = find("bread")
    val bass = find("bass")
    val shark = find("shark")
    val dark_crab = find("dark_crab")
    val anglerfish = find("anglerfish")
    val spider_on_stick = find("tbw_spider_on_stick_cooked")
    val spider_on_shaft = find("tbw_spider_on_shaft_cooked")
    val monkfish = find("monkfish")
    val mantaray = find("mantaray")
    val karambwan_cooked = find("tbwt_cooked_karambwan")
    val raw_oomlie = find("raw_oomlie")
    val burnt_oomlie = find("burnt_oomlie")

    val byName: Map<String, ObjType> = CookingData.objNames.associateWith { find(it) }
}

/**
 * Deliberate burning (OSRS Wiki "Burnt meat"/"Burnt chicken"): using cooked meat, cooked mystery
 * meat or cooked chicken on a fire or range always burns it, for no xp.
 */
internal object DeliberateBurnObjs : ObjReferences() {
    val cooked_meat = find("cooked_meat")
    val cooked_mystery_meat = find("cooked_mystery_meat")
    val cooked_chicken = find("cooked_chicken")
    val burnt_meat = find("burnt_meat")
    val burnt_chicken = find("burnt_chicken")

    /** Cooked -> burnt obj, and the noun in "You deliberately burn the nicely cooked ...". */
    val burns: List<Triple<ObjType, ObjType, String>> =
        listOf(
            Triple(cooked_meat, burnt_meat, "meat"),
            Triple(cooked_mystery_meat, burnt_meat, "meat"),
            Triple(cooked_chicken, burnt_chicken, "chicken"),
        )
}

internal object CookingLocs : LocReferences() {
    /** Lumbridge Castle kitchen range (lower burn rates; Cook's Assistant gate skipped). */
    val lumbridge_range = find("cooksquestrange")

    /**
     * The Hosidius Kitchen's two "Clay oven"s (1677,3622 and 1680,3622 in the cache map; Wiki
     * "Hosidius Kitchen"): +5% burn bonus, Kourend & Kebos Easy to use. The elite +10% is not
     * implemented.
     */
    val hosidius_oven = find("iznot_clay_range")
}

/** Make-X repeats (heat, combinations, multi-ingredient): weak, so any walk or click stops them. */
internal object CookingQueues : QueueReferences() {
    val repeat = find("cooking_repeat")
}

internal object CookingTimers : TimerReferences() {
    /** Wine fermentation: restarted by every jug made, ferments the inventory when it fires. */
    val wine_ferment = find("wine_ferment")
}

internal object CookingSeqs : SeqReferences() {
    val human_cooking = find("human_cooking")
    val human_firecooking = find("human_firecooking")
}
