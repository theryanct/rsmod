package org.rsmod.content.quests.playthrough

import kotlin.math.abs
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.druidicritual.DruidicRitual.Companion.DRUIDIC_RITUAL
import org.rsmod.content.skills.herblore.Herblore
import org.rsmod.content.skills.herblore.HerbloreMixes

/**
 * New Herblore potions through the real actions (skilling 2026-12-06): ingredients used on each
 * other (the Make box for unf + secondary, direct for dose mixes), then the Herblore xp (OSRS Wiki
 * values) and, where built, the drink. No products are given.
 */
@Execution(ExecutionMode.SAME_THREAD)
class HerbloreNewPotionsTest {
    /** Every test here uses the Herblore skill: Druidic Ritual first (OSRS: Herblore needs it). */
    private fun GameTestState.run(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, Herblore::class, HerbloreMixes::class) {
                completeOtherQuest(DRUIDIC_RITUAL)
                block()
            }
        )

    /** Runs [steps] and checks they gave [xp] Herblore xp (fine xp, one tenth of a point). */
    private fun PlaythroughBuilder.gainsXp(desc: String, xp: Double, steps: PlaythroughBuilder.() -> Unit) {
        var before = 0
        server("$desc: xp before") { before = it.statMap.getFineXP(stats.herblore) }
        this.steps()
        server("$desc: xp") { p ->
            val gained = p.statMap.getFineXP(stats.herblore) - before
            val expected = (xp * 10).toInt()
            assertTrue(abs(gained - expected) <= 1, "$desc: herblore fine xp $gained, expected $expected")
        }
    }

    @Test
    fun GameTestState.`lava scale shards extend an antifire, one a dose`() = run {
        setLevel("herblore", 99)
        give("4dose1antidragon")
        give("lava_shard", 4)
        gainsXp("extended antifire(4)", 110.0) { useOnHeld("lava_shard", "4dose1antidragon") }
        expectCarrying("4dose2antidragon")
        expectNotCarrying("lava_shard")
    }

    @Test
    fun GameTestState.`crushed superior dragon bones make super antifires`() = run {
        setLevel("herblore", 99)
        give("pestle_and_mortar")
        give("dragon_bones_superior", 2)
        useOnHeld("pestle_and_mortar", "dragon_bones_superior")
        useOnHeld("pestle_and_mortar", "dragon_bones_superior")
        expectCarrying("crushed_dragon_bones", 2)
        give("4dose1antidragon")
        gainsXp("super antifire", 130.0) {
            useOnHeld("crushed_dragon_bones", "4dose1antidragon", expectDialogue = true)
        }
        expectCarrying("4dose3antidragon")
        // Extended super antifire, both Wiki routes.
        give("4dose2antidragon")
        gainsXp("extended super antifire from extended antifire", 180.0) {
            useOnHeld("crushed_dragon_bones", "4dose2antidragon", expectDialogue = true)
        }
        expectCarrying("4dose4antidragon")
        give("lava_shard", 4)
        gainsXp("extended super antifire(4) from shards", 160.0) {
            useOnHeld("lava_shard", "4dose3antidragon")
        }
        expectCarrying("4dose4antidragon", 2)
    }

    @Test
    fun GameTestState.`sanfew serum in three steps, then a drink`() = run {
        setLevel("herblore", 65)
        setVarbit("zogre", 14)
        give("4dose2restore")
        give("unicorn_horn_dust")
        give("snake_weed")
        give("nail_beast_nail")
        gainsXp("sanfew step 1", 57.0) { useOnHeld("unicorn_horn_dust", "4dose2restore") }
        expectCarrying("sanfew_salve_step_1_4_dose")
        gainsXp("sanfew step 2", 63.0) { useOnHeld("snake_weed", "sanfew_salve_step_1_4_dose") }
        expectCarrying("sanfew_salve_step_2_4_dose")
        gainsXp("sanfew step 3", 72.0) { useOnHeld("nail_beast_nail", "sanfew_salve_step_2_4_dose") }
        expectCarrying("sanfew_salve_4_dose")
        setLevel("prayer", 70)
        server("drain prayer") { p -> p.statSub(stats.prayer, 40, 0) }
        heldOp("sanfew_salve_4_dose", "Drink")
        expectCarrying("sanfew_salve_3_dose")
        // Wiki: 4 + 30% of 70 = 25 Prayer.
        server("prayer restored") { p -> assertEquals(55, p.stat(stats.prayer), "prayer") }
    }

    @Test
    fun GameTestState.`weapon poisons from their unfinished potions`() = run {
        setLevel("herblore", 99)
        give("vial_water")
        give("kwuarm")
        give("dragon_scale_dust")
        useOnHeld("kwuarm", "vial_water", expectDialogue = true)
        expectCarrying("kwuarmvial")
        gainsXp("weapon poison", 137.5) {
            useOnHeld("dragon_scale_dust", "kwuarmvial", expectDialogue = true)
        }
        expectCarrying("weapon_poison")

        give("vial_coconut_milk", 2)
        give("cactus_spine")
        give("red_spiders_eggs")
        useOnHeld("cactus_spine", "vial_coconut_milk", expectDialogue = true)
        expectCarrying("unfinished_weapon_poison+")
        gainsXp("weapon poison(+)", 190.0) {
            useOnHeld("red_spiders_eggs", "unfinished_weapon_poison+", expectDialogue = true)
        }
        expectCarrying("weapon_poison+")

        give("nightshade")
        give("poisonivy_berries")
        useOnHeld("nightshade", "vial_coconut_milk", expectDialogue = true)
        expectCarrying("unfinished_weapon_poison++")
        gainsXp("weapon poison(++)", 190.0) {
            useOnHeld("poisonivy_berries", "unfinished_weapon_poison++", expectDialogue = true)
        }
        expectCarrying("weapon_poison++")
    }

    @Test
    fun GameTestState.`prayer regeneration from grimy huasca, then a dose restores prayer`() = run {
        setLevel("herblore", 58)
        give("unidentified_huasca")
        give("vial_water")
        give("aldarium")
        gainsXp("clean huasca", 11.8) { heldOp("unidentified_huasca", "Clean") }
        useOnHeld("huasca", "vial_water", expectDialogue = true)
        expectCarrying("huascavial")
        gainsXp("prayer regeneration", 132.0) {
            useOnHeld("aldarium", "huascavial", expectDialogue = true)
        }
        expectCarrying("3dose1prayer_regeneration")
        setLevel("prayer", 70)
        server("drain prayer") { p -> p.statSub(stats.prayer, 20, 0) }
        heldOp("3dose1prayer_regeneration", "Drink")
        expectCarrying("2dose1prayer_regeneration")
        // One point every 12 ticks: two after 25 ticks.
        idle(25)
        server("prayer regenerating") { p ->
            val prayer = p.stat(stats.prayer)
            assertTrue(prayer in 51..53, "prayer $prayer after 25 ticks")
        }
    }

    @Test
    fun GameTestState.`hunter, compost and super fishing potions`() = run {
        setLevel("herblore", 99)
        give("vial_water", 3)
        give("avantoe")
        give("pestle_and_mortar")
        give("huntingbeast_sabreteeth")
        useOnHeld("pestle_and_mortar", "huntingbeast_sabreteeth")
        expectCarrying("huntingbeast_sabreteeth_dust")
        useOnHeld("avantoe", "vial_water", expectDialogue = true)
        gainsXp("hunter potion", 120.0) {
            useOnHeld("huntingbeast_sabreteeth_dust", "avantoevial", expectDialogue = true)
        }
        expectCarrying("3dosehunting")
        setLevel("hunter", 50)
        heldOp("3dosehunting", "Drink")
        server("hunter +3") { p -> assertEquals(53, p.stat(stats.hunter), "hunter") }

        give("harralander")
        give("fossil_volcanic_ash")
        useOnHeld("harralander", "vial_water", expectDialogue = true)
        gainsXp("compost potion", 60.0) {
            useOnHeld("fossil_volcanic_ash", "harralandervial", expectDialogue = true)
        }
        expectCarrying("supercompost_potion_3")

        give("coral_pillar")
        give("haddock_eye")
        useOnHeld("coral_pillar", "vial_water", expectDialogue = true)
        expectCarrying("pillarvial")
        gainsXp("super fishing potion", 140.5) {
            useOnHeld("haddock_eye", "pillarvial", expectDialogue = true)
        }
        expectCarrying("3dose2fisherspotion")
        setLevel("fishing", 60)
        heldOp("3dose2fisherspotion", "Drink")
        server("fishing +6") { p -> assertEquals(66, p.stat(stats.fishing), "fishing") }
    }

    @Test
    fun GameTestState.`bastion and battlemage potions, then their divine versions`() = run {
        setLevel("herblore", 99)
        give("cadantine", 2)
        give("vial_blood", 2)
        give("wine_of_zamorak")
        give("cactus_potato")
        give("prif_crystal_shard_crushed", 6)
        useOnHeld("cadantine", "vial_blood", expectDialogue = true)
        useOnHeld("cadantine", "vial_blood", expectDialogue = true)
        expectCarrying("cadantine_bloodvial", 2)
        gainsXp("bastion potion", 155.0) {
            useOnHeld("wine_of_zamorak", "cadantine_bloodvial", expectDialogue = true)
        }
        expectCarrying("3dosebastion")
        gainsXp("battlemage potion", 155.0) {
            useOnHeld("cactus_potato", "cadantine_bloodvial", expectDialogue = true)
        }
        expectCarrying("3dosebattlemage")
        gainsXp("divine bastion(3)", 1.5) { useOnHeld("prif_crystal_shard_crushed", "3dosebastion") }
        expectCarrying("3dosedivinebastion")
        gainsXp("divine battlemage(3)", 1.5) { useOnHeld("prif_crystal_shard_crushed", "3dosebattlemage") }
        expectCarrying("3dosedivinebattlemage")
        expectNotCarrying("prif_crystal_shard_crushed")
    }

    @Test
    fun GameTestState.`a divine super attack holds its boost for 5 minutes for 10 hitpoints`() = run {
        setLevel("herblore", 70)
        give("4dose2attack")
        give("prif_crystal_shard_crushed", 4)
        gainsXp("divine super attack(4)", 2.0) { useOnHeld("prif_crystal_shard_crushed", "4dose2attack") }
        expectCarrying("4dosedivineattack")
        setLevel("attack", 99)
        setLevel("hitpoints", 99)
        heldOp("4dosedivineattack", "Drink")
        expectCarrying("3dosedivineattack")
        // Wiki: 5 + 15% of 99 = +19, and 10 Hitpoints.
        server("boosted") { p ->
            assertEquals(118, p.stat(stats.attack), "attack")
            assertEquals(89, p.stat(stats.hitpoints), "hitpoints")
            p.statSub(stats.attack, 1, 0) // the one-point boost decay
        }
        idle(2)
        server("held") { p -> assertEquals(118, p.stat(stats.attack), "attack held") }
        idle(510)
        server("back to base") { p -> assertEquals(99, p.stat(stats.attack), "attack after 5 minutes") }
    }

    @Test
    fun GameTestState.`a divine potion needs more than 10 hitpoints`() = run {
        setLevel("herblore", 70)
        give("1dose2attack")
        give("prif_crystal_shard_crushed")
        useOnHeld("prif_crystal_shard_crushed", "1dose2attack")
        expectCarrying("1dosedivineattack")
        setLevel("hitpoints", 10)
        heldOp("1dosedivineattack", "Drink")
        expectCarrying("1dosedivineattack")
    }
}
