package org.rsmod.content.skills.magic.utility

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.ui.IfOverlayButtonT
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.spells.MagicSpellRegistry
import org.rsmod.api.spells.runes.combo.ComboRuneRepository
import org.rsmod.api.spells.runes.combo.ComboRuneScript
import org.rsmod.api.spells.runes.compact.CompactRuneRepository
import org.rsmod.api.spells.runes.compact.CompactRuneScript
import org.rsmod.api.spells.runes.fake.FakeRuneRepository
import org.rsmod.api.spells.runes.fake.FakeRuneScript
import org.rsmod.api.spells.runes.staves.StaffSubstituteRepository
import org.rsmod.api.spells.runes.staves.StaffSubstituteScript
import org.rsmod.api.spells.runes.subs.RuneSubstituteRepository
import org.rsmod.api.spells.runes.subs.RuneSubstituteScript
import org.rsmod.api.spells.runes.unlimited.UnlimitedRuneRepository
import org.rsmod.api.spells.runes.unlimited.UnlimitedRuneScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.events.EventBus
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.ui.Component
import org.rsmod.map.CoordGrid

/**
 * Lvl-1 Enchant through the overlay button, the path a client click takes. IAOTM's rod enchant
 * (CI 48133045826) went through with no conversion and no message; these split the plain spell from
 * an [EnchantHooks] conversion.
 */
@Execution(ExecutionMode.SAME_THREAD)
class EnchantCastTest {
    class Deps @Inject constructor(val registry: MagicSpellRegistry)

    private lateinit var injected: Deps

    private class Cast(val bus: EventBus, val spell: Component, val inv: Component)

    /**
     * Every spell the spellbooks list, and the jewellery enchants in the "Jewellery Enchantments"
     * folder's sub-list (an unnamed enum the walk over `spellbooks` never reaches), is a registered
     * spell: an unregistered one makes every cast a silent no-op.
     */
    @Test
    fun GameTestState.`every spellbook entry and jewellery enchant is a registered spell`() =
        runSpellTest { _ ->
            val registry = injected.registry
            val enums = cacheTypes.enums
            val books = enums.values.first { it.internalName == "spellbooks" }
            val missing = mutableListOf<String>()
            for (book in books.primitiveMap.values) {
                val spells = enums.getValue(book as Int)
                for (id in spells.primitiveMap.values) {
                    val obj = cacheTypes.objs[id as Int] ?: continue
                    if (registry.getObjSpell(obj) == null) missing += obj.internalName ?: "obj $id"
                }
            }
            for (level in 1..7) {
                val name = ENCHANT_NAMES[level - 1]
                if (registry.getObjSpell(obj(name)) == null) missing += name
            }
            assertTrue(missing.isEmpty()) { "unregistered spells: $missing" }
        }

    @Test
    fun GameTestState.`lvl-1 enchant turns a sapphire ring into a ring of recoil`() =
        runSpellTest { cast ->
            prepare(obj("sapphire_ring"))
            enchant(cast, obj("sapphire_ring"))
            assertEquals(obj("ring_of_recoil").id, player.inv[0]?.id) {
                "inv=${player.inv.filterNotNull().map { it.id }}"
            }
        }

    @Test
    fun GameTestState.`an enchant hook converts its own item`() = runSpellTest { cast ->
        val rod = obj("burgh_rod_command1")
        val enchanted = obj("burgh_rod_command2")
        EnchantHooks.override { _, o, level ->
            if (o.id == rod.id && level == 1) EnchantHooks.Answer.Convert(enchanted) else null
        }
        prepare(rod)
        enchant(cast, rod)
        assertEquals(enchanted.id, player.inv[0]?.id) {
            "inv=${player.inv.filterNotNull().map { it.id }}"
        }
    }

    private fun GameTestScope.prepare(target: UnpackedObjType) {
        allocZoneCollision(TILE)
        player.clearInv()
        player.setBaseLevel(stats.magic, 7)
        player.setCurrentLevel(stats.magic, 7)
        player.inv[0] = InvObj(target)
        player.inv[26] = InvObj(obj("waterrune"), 1)
        player.inv[27] = InvObj(obj("cosmicrune"), 1)
        player.teleport(TILE)
        advance(ticks = 2)
    }

    private fun GameTestScope.enchant(cast: Cast, target: UnpackedObjType) {
        cast.bus.publish(IfOverlayButtonT(player, -1, null, 0, target, cast.spell, cast.inv))
        advance(ticks = 2)
    }

    private fun GameTestScope.obj(name: String): UnpackedObjType = firstObjType {
        it.internalName == name
    }

    private fun GameTestState.runSpellTest(body: GameTestScope.(Cast) -> Unit) {
        val spell =
            cacheTypes.components.values.first { it.internalName == "magic_spellbook:enchant_1" }
        val inv = cacheTypes.components.values.first { it.internalName == "inventory:items" }
        val cast =
            Cast(
                eventBus,
                Component(spell.interfaceId, spell.component),
                Component(inv.interfaceId, inv.component),
            )
        runInjectedGameTest(
            Deps::class,
            SpellTestModule,
            MagicUtilityScript::class,
            ComboRuneScript::class,
            CompactRuneScript::class,
            FakeRuneScript::class,
            StaffSubstituteScript::class,
            RuneSubstituteScript::class,
            UnlimitedRuneScript::class,
        ) { deps ->
            injected = deps
            body(cast)
        }
    }

    private object SpellTestModule : AbstractModule() {
        override fun configure() {
            install(MagicSpellModule())
            bind(ComboRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(CompactRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(FakeRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(RuneSubstituteRepository::class.java).`in`(Scopes.SINGLETON)
            bind(StaffSubstituteRepository::class.java).`in`(Scopes.SINGLETON)
            bind(UnlimitedRuneRepository::class.java).`in`(Scopes.SINGLETON)
        }
    }

    private companion object {
        val TILE = CoordGrid(0, 50, 50, 0, 0)

        /** The "Jewellery Enchantments" sub-list (obj.sym names). */
        val ENCHANT_NAMES =
            listOf(
                "07_enchant_amulet_lvl1",
                "27_enchant_amulet_lvl2",
                "49_enchant_amulet_lvl3",
                "57_enchant_amulet_lvl4",
                "68_enchant_amulet_lvl5",
                "87_enchant_amulet_lvl6",
                "93_enchant_amulet_lvl7",
            )
    }
}
