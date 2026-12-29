package org.rsmod.content.bosses

import java.util.EnumSet
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.formulas.attributes.CombatSpellAttributes
import org.rsmod.api.combat.formulas.attributes.collector.CombatNpcAttributeCollector
import org.rsmod.api.combat.formulas.maxhit.magic.MagicMaxHitOperations
import org.rsmod.api.config.refs.params
import org.rsmod.api.testing.GameTestState

/**
 * The newer bosses' elemental weaknesses (Wiki infoboxes, tools/bosses/wiki_snapshot; rsmod-backlog#1477), carried as
 * the cache enricher's npc params as Thermy's: a spell of the weak element gains its share of the base max hit, any
 * other element doesn't (the game's own max-hit rules, MagicMaxHitOperations).
 */
@Execution(ExecutionMode.SAME_THREAD)
class BossElementalWeaknessTest {
    @Test
    fun GameTestState.`each boss's weak element hits harder and another element does not`() = runGameTest {
        val bad = ArrayList<String>()
        for ((name, weak, percent) in WEAKNESSES) {
            val type = npcTypes.values.firstOrNull { it.internalName == name }
            if (type == null) {
                bad += "no npc $name"
                continue
            }
            val got = type.param(params.elemental_weakness_percent)
            if (got != percent) bad += "$name: weakness percent $got, not $percent"
            val attributes = CombatNpcAttributeCollector().collect(type, currHp = 100, maxHp = 100, slayerTask = false)
            fun max(spell: CombatSpellAttributes): Int =
                MagicMaxHitOperations.modifySpellDamageRange(
                        modifiedDamage = BASE_HIT,
                        baseDamage = BASE_HIT,
                        attackRate = 5,
                        targetWeaknessPercent = got,
                        spellAttributes = EnumSet.of(spell),
                        npcAttributes = attributes,
                    )
                    .last
            val other = if (weak == CombatSpellAttributes.WindSpell) CombatSpellAttributes.EarthSpell else CombatSpellAttributes.WindSpell
            if (max(weak) != BASE_HIT + BASE_HIT * percent / 100) bad += "$name: $weak max ${max(weak)}; attributes $attributes"
            if (max(other) != BASE_HIT) bad += "$name: $other max ${max(other)}, not $BASE_HIT"
        }
        check(bad.isEmpty()) { bad.joinToString("\n") }
    }

    private companion object {
        const val BASE_HIT = 20

        /** Wiki infoboxes: elementalweaknesstype / elementalweaknesspercent (every id the boss is fought as). */
        val WEAKNESSES =
            listOf(
                Triple("tormented_demon_1", CombatSpellAttributes.WaterSpell, 30),
                Triple("tormented_demon_2", CombatSpellAttributes.WaterSpell, 30),
                Triple("vardorvis", CombatSpellAttributes.FireSpell, 35),
                Triple("amoxliatl", CombatSpellAttributes.FireSpell, 30),
                Triple("corp_beast", CombatSpellAttributes.EarthSpell, 10),
                Triple("araxxor", CombatSpellAttributes.FireSpell, 50),
                // The_Whisperer.infobox: her ranged/magic form and her melee form.
                Triple("whisperer", CombatSpellAttributes.EarthSpell, 60),
                Triple("whisperer_melee", CombatSpellAttributes.EarthSpell, 60),
                Triple("vorkath", CombatSpellAttributes.FireSpell, 40),
                Triple("vorkath_sleeping", CombatSpellAttributes.FireSpell, 40),
                // Vorkath.infobox's one weakness field covers Dragon Slayer II's form too.
                Triple("vorkath_quest", CombatSpellAttributes.FireSpell, 40),
                Triple("vorkath_spawn", CombatSpellAttributes.FireSpell, 50),
                // Galvek's one weakness field covers his four forms.
                Triple("galvek_fire", CombatSpellAttributes.WaterSpell, 40),
                Triple("galvek_wind", CombatSpellAttributes.WaterSpell, 40),
                Triple("galvek_water", CombatSpellAttributes.WaterSpell, 40),
                Triple("galvek_earth", CombatSpellAttributes.WaterSpell, 40),
                Triple("snakeboss_boss_ranged", CombatSpellAttributes.FireSpell, 50),
                Triple("snakeboss_boss_melee", CombatSpellAttributes.FireSpell, 50),
                Triple("snakeboss_boss_magic", CombatSpellAttributes.FireSpell, 50),
                // Dragon Slayer II's grand ship dragons, the forms fought (their kinds' infoboxes).
                Triple("ds2_black_dragon", CombatSpellAttributes.WaterSpell, 50),
                Triple("ds2_steel_dragon", CombatSpellAttributes.EarthSpell, 50),
                Triple("ds2_brut_red_dragon", CombatSpellAttributes.WaterSpell, 50),
                Triple("ds2_mithril_dragon", CombatSpellAttributes.EarthSpell, 50),
                Triple("ds2_adamant_dragon", CombatSpellAttributes.EarthSpell, 50),
                Triple("ds2_rune_dragon", CombatSpellAttributes.EarthSpell, 50),
            ) +
                listOf("1_melee", "1_ranged", "1_magic", "2_melee", "2_ranged", "2_magic").map {
                    Triple("mm2_demon_gorilla_$it", CombatSpellAttributes.WaterSpell, 35)
                }
    }
}
