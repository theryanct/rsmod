package org.rsmod.api.combat.formulas.attributes

import com.google.inject.AbstractModule
import com.google.inject.Inject
import com.google.inject.Scopes
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.combat.commons.styles.MeleeAttackStyle
import org.rsmod.api.combat.commons.types.MeleeAttackType
import org.rsmod.api.combat.formulas.attributes.collector.CombatNpcAttributeCollector
import org.rsmod.api.combat.formulas.maxhit.melee.PvNMeleeMaxHit
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.npc.NpcAttributeTable
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.front
import org.rsmod.api.player.righthand
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.npc.UnpackedNpcType

/**
 * The Wiki per-form attribute table (NpcAttributeTable): demon, undead, leafy light up the combat
 * attributes no cache param sets, so demonbane (Silverlight), salve and leaf-bladed weapons apply.
 */
class NpcAttributeTableTest {
    private val collector = CombatNpcAttributeCollector()

    private fun GameTestState.npc(name: String): UnpackedNpcType =
        cacheTypes.npcs.values.first { it.internalName == name }

    private fun GameTestState.attrs(name: String) = collector.collect(npc(name), 1, 1, slayerTask = false)

    @Test
    fun GameTestState.`the table loads every wiki form`() = runBasicGameTest {
        assertEquals(1327, NpcAttributeTable.size)
    }

    @Test
    fun GameTestState.`demons, undead and leafy npcs get their attributes`() = runBasicGameTest {
        assertTrue(CombatNpcAttributes.Demon in attrs("lesser_demon"), "Wiki: Lesser demon is demonic")
        assertTrue(CombatNpcAttributes.Undead in attrs("brain_zombie_pirate_1"), "Wiki: Zombie pirate is undead")
        assertTrue(CombatNpcAttributes.Leafy in attrs("slayer_kursk_1"), "Wiki: Kurask is leafy")
        val man = attrs("man")
        assertFalse(CombatNpcAttributes.Demon in man || CombatNpcAttributes.Undead in man || CombatNpcAttributes.Leafy in man)
    }

    @Test
    fun GameTestState.`duke sucellus has his wiki demonbane vulnerability, a lesser demon has none`() = runBasicGameTest {
        // Wiki "Demonbane vulnerability": Duke Sucellus 70% (npcs.toml demonbane_vulnerability, rsmod-backlog#1513).
        assertTrue(CombatNpcAttributes.DemonbaneResistance in attrs("duke_sucellus_awake"), "Duke Sucellus 70%")
        assertTrue(CombatNpcAttributes.DemonbaneResistance in attrs("duke_sucellus_awake_quest"), "Duke Sucellus 70% (quest)")
        assertFalse(CombatNpcAttributes.DemonbaneResistance in attrs("lesser_demon"), "Lesser demon: 100%")
    }

    @Test
    fun GameTestState.`silverlight, salve and leaf-bladed apply against the wiki forms`() =
        runInjectedGameTest(
            MaxHitDeps::class,
            WeaponTestModule,
            WeaponAttackStylesScript::class,
            WeaponAttackTypesScript::class,
        ) {
            player.setBaseLevel(stats.strength, 99)
            player.setCurrentLevel(stats.strength, 99)
            fun obj(name: String) = InvObj(cacheTypes.objs.values.first { o -> o.internalName == name })
            fun max(target: String): Int =
                it.maxHit.getMaxHit(player, Npc(npc(target)), MeleeAttackType.Slash, MeleeAttackStyle.Aggressive, 1.0)

            // Silverlight (dyed + plain) and Darklight x Demon = max * 80 / 50 (Wiki: +60%).
            player.righthand = obj("agrith_silverlight_dyed")
            assertEquals(max("man") * 80 / 50, max("lesser_demon"), "Silverlight vs a lesser demon")
            player.righthand = obj("silverlight")
            assertEquals(max("man") * 80 / 50, max("lesser_demon"), "plain Silverlight vs a lesser demon")
            player.righthand = obj("darklight")
            assertEquals(max("man") * 80 / 50, max("lesser_demon"), "Darklight vs a lesser demon")

            // Leaf-bladed battleaxe x Leafy = max * 47 / 40; the sword has no bonus (Wiki).
            player.righthand = obj("leafbladed_battleaxe")
            assertEquals(max("man") * 47 / 40, max("slayer_kursk_1"), "leaf-bladed battleaxe vs a kurask")
            player.righthand = obj("leafbladed_sword")
            assertEquals(max("man"), max("slayer_kursk_1"), "leaf-bladed sword: no bonus vs a kurask")

            // Salve amulet x Undead = max * 7 / 6.
            player.righthand = null
            player.front = obj("crystalshard_necklace")
            assertEquals(max("man") * 7 / 6, max("brain_zombie_pirate_1"), "salve amulet vs a zombie pirate")
        }

    private class MaxHitDeps @Inject constructor(val maxHit: PvNMeleeMaxHit)

    /** As PvPFormulaTest: the test world doesn't load WeaponModule, so bind these as singletons. */
    private object WeaponTestModule : AbstractModule() {
        override fun configure() {
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
        }
    }
}
