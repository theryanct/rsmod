package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.merlinscrystal.MerlinsCrystal
import org.rsmod.content.quests.merlinscrystal.MerlinsCrystal.Companion.MERLINS_CRYSTAL
import org.rsmod.map.CoordGrid

/**
 * Merlin's Crystal, one step per Quick guide step. The steps live in [merlinsCrystalSteps] so Holy
 * Grail (which needs this quest complete, and its `arthur` varp has no varbit to set) can replay
 * them.
 *
 * Not covered: Arhein's chat and the boat (the crate is the way in), the renegade knights and the
 * Mordred fight itself (`kill` deals one hit to a spawned Sir Mordred), the keep's crate back out,
 * buying the bread, repellent, bucket, bat bones and tinderbox (given), Merlin's chat after the
 * smash, and the hammer / no-boon branches of the crystal.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MerlinsCrystalPlaythroughTest {
    @Test
    fun GameTestState.`merlins crystal playthrough`() =
        runPlaythrough(
            playthrough(
                MERLINS_CRYSTAL,
                MerlinsCrystal::class,
                NpcHitScript::class,
                NpcDeathScript::class,
            ) {
                merlinsCrystalSteps(check = true)
            }
        )
}

/**
 * The Merlin's Crystal steps. With [check] false (another quest's playthrough), the state checks
 * and the standard-dialogue talks are left out (the checks would read the other quest's varp).
 * Excalibur is earned either way: the Lady of the Lake's test and bread for her beggar.
 */
internal fun PlaythroughBuilder.merlinsCrystalSteps(check: Boolean) {
    val arthur = coords("0_43_54_12_59") // 2764,3515
    val candleMaker = coords("0_43_53_47_48") // 2799,3440
    fun state(n: Int) {
        if (check) expectState(n)
    }
    // Before the quest no quest wants Sir Gawain: his ordinary talk (Wiki standard dialogue).
    if (check) {
        talk("sir_gawain", at = coords("0_43_54_11_50"), options = listOf("Good day."))
        state(0)
    }
    // Quick guide 1: King Arthur in Camelot.
    talk(
        "king_arthur",
        at = arthur,
        options = listOf("I want to become a Knight of the Round Table!", "Yes."),
    )
    state(MerlinsCrystal.STARTED)
    // Outside their quest windows Arhein, the candle maker and the Lady of the Lake talk as
    // ordinary npcs (Wiki standard dialogue): silent_progress_npcs had them mute at states 1-6.
    if (check) {
        talk("arhein", at = coords("0_43_53_51_40"), options = listOf("I'd best be off."))
        talk("candle_maker", at = candleMaker, options = listOf("No thank you."))
        talk("ladyofthelake", at = coords("0_45_53_45_13"), options = listOf("Good day."))
        state(MerlinsCrystal.STARTED)
    }
    // 2: Sir Gawain: Morgan Le Faye trapped Merlin.
    talk(
        "sir_gawain",
        at = coords("0_43_54_11_50"), // 2763,3506
        options = listOf("Do you know how Merlin got trapped?", "Thank you for the information."),
    )
    state(MerlinsCrystal.LEARNED)
    // 3: Sir Lancelot (upstairs): hide in a crate bound for Keep Le Faye.
    talk(
        "sir_lancelot",
        at = coords("1_43_54_7_59"), // 2759,3515,1
        options = listOf("Any ideas on how to get into Morgan Le Faye's stronghold?"),
    )
    state(MerlinsCrystal.KEEP)
    // 4: Arhein's crate in Catherby ships you into the keep; Sir Mordred attacks.
    locOp(
        "merlincrate_empty",
        "Hide-in",
        near = CoordGrid(2801, 3442, 0),
        options = listOf("Yes.", "Yes."),
        radius = 2,
        expectDialogue = true,
    )
    // 5: defeat Sir Mordred; Morgan Le Faye begs for his life and explains the ritual.
    // Morgan is runtime-only: absent until Mordred falls (Ryan 2026-11-30: she stood there early).
    expectNpc("morgan_le_faye", near = coords("2_43_53_18_12"), present = false)
    kill("sir_mordred", at = coords("2_43_53_18_10"), scripted = true) // 2770,3402,2
    expectNpc("morgan_le_faye", near = coords("2_43_53_18_12"))
    // Refused first (rsmod-backlog#71): nothing told, still state 3; asked again, she bargains.
    if (check) {
        talk("morgan_le_faye", at = coords("2_43_53_18_12"), options = listOf("Ok then."), scripted = true)
        state(MerlinsCrystal.KEEP)
    }
    talk(
        "morgan_le_faye",
        at = coords("2_43_53_18_12"), // 2770,3404,2
        options = listOf("Tell me how to untrap Merlin and I might.", "OK I will do all that."),
        scripted = true,
    )
    state(MerlinsCrystal.RITUAL)
    // 6: the candle maker wants a bucket of wax for a black candle.
    talk("candle_maker", at = candleMaker, options = listOf("Have you got any black candles?"))
    give("insect_repellent")
    give("bucket_empty")
    locOp("merlin_beehive", "Take-from", near = CoordGrid(2758, 3444, 0), radius = 4)
    expectCarrying("bucket_wax")
    talk("candle_maker", at = candleMaker)
    expectNotCarrying("bucket_wax")
    expectCarrying("unlit_black_candle")
    // 7: Excalibur: the Lady of the Lake's test, then bread for the beggar at the Port Sarim
    // jeweller's door (played in both modes: Excalibur is never given).
    talk(
        "ladyofthelake",
        at = coords("0_45_53_45_13"), // 2925,3405
        options = listOf("I seek the sword Excalibur."),
    )
    give("bread")
    // The beggar is runtime-only: absent until you try the door from the street (north) side.
    expectNpc("lake_beggar", near = CoordGrid(3014, 3247, 0), present = false)
    locOp(
        "jewellersdoor",
        "Open",
        near = CoordGrid(3016, 3246, 0),
        options = listOf("Yes certainly."),
        radius = 1,
        expectDialogue = true,
        from = CoordGrid(3016, 3247, 0),
    )
    expectNotCarrying("bread")
    expectCarrying("excalibur")
    // 8: the incantation under the chaos altar in Varrock.
    locOp(
        "thrantaxaltar",
        "Check",
        near = CoordGrid(3259, 3381, 0),
        radius = 2,
        expectDialogue = true,
    )
    // 9: light the black candle; bat bones on the star in Camelot's grounds summon Thrantax.
    give("tinderbox")
    useOnHeld("tinderbox", "unlit_black_candle")
    expectCarrying("lit_black_candle")
    // The Wiki quick guide drops the bat bones while standing on the star (Ryan, b141: Drop did
    // nothing); using them on the star works too (MerlinsCrystal binds both).
    give("bat_bones")
    standAt(CoordGrid(2780, 3515, 0))
    heldOp("bat_bones", "Drop", options = listOf("Snarthon Candtrick Termanto"), expectDialogue = true)
    state(MerlinsCrystal.BOUND)
    expectNotCarrying("bat_bones")
    // 10: smash the crystal with Excalibur, then back to King Arthur.
    locOp(
        "merlins_crystal",
        "Smash",
        near = CoordGrid(2767, 3493, 2),
        radius = 2,
        expectDialogue = true,
    )
    state(MerlinsCrystal.SMASHED)
    talk("king_arthur", at = arthur)
    if (check) expectComplete()
}
