package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.components
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.inv.NpcUOpScript
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.player.interact.HeldUInteractions
import org.rsmod.api.player.interact.NpcTInteractions
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.skills.slayer.Gargoyles
import org.rsmod.content.skills.slayer.SlayerFinishers
import org.rsmod.game.entity.Npc
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.varp.VarpTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Slayer finishing items (backlog #1072; Wiki "Gargoyle", "Rock thrownhammer", "Granite hammer",
 * "Rockslug", "Bag of salt", "Desert Lizard", "Ice cooler", "Zygomite", "Fungicide spray",
 * "Fungicide", "Slayer Rewards"). Hits are queued with fixed damage and the npcs' Hitpoints are set
 * directly, so no RNG is involved; perks are set as slayer_rewards_unlocks bits.
 */
@Execution(ExecutionMode.SAME_THREAD)
class SlayerFinishersTest {
    class Deps
    @Inject
    constructor(
        val modifier: NpcHitModifier,
        val npcT: NpcTInteractions,
        val heldU: HeldUInteractions,
        val varps: VarpTypeList,
    )

    /* Gargoyles */

    @Test
    fun GameTestState.`a rock hammer does nothing to a gargoyle at 9 hitpoints and smashes it at 8`() =
        runInjectedGameTest(Deps::class, null, *SCRIPTS) { deps ->
            val gargoyle = spawn("slayer_gargoyle_1")
            val hammer = obj("slayer_rock_hammer")
            gargoyle.hitpoints = 9
            useOn(deps, gargoyle, hammer)
            assertEquals(9, gargoyle.hitpoints, "at 9 hitpoints")
            gargoyle.hitpoints = 8
            useOn(deps, gargoyle, hammer)
            assertEquals(0, gargoyle.hitpoints, "at 8 hitpoints")
            assertEquals(1, player.inv.count(hammer), "the rock hammer is kept")
        }

    @Test
    fun GameTestState.`a rock thrownhammer smashes a gargoyle and is used up`() =
        runInjectedGameTest(Deps::class, null, *SCRIPTS) { deps ->
            val gargoyle = spawn("slayer_gargoyle_1")
            val thrown = obj("slayer_rock_thrownhammer")
            gargoyle.hitpoints = 8
            useOn(deps, gargoyle, thrown, count = 3)
            assertEquals(0, gargoyle.hitpoints, "smashed")
            assertEquals(2, player.inv.count(thrown), "one thrownhammer used")
        }

    @Test
    fun GameTestState.`an equipped granite hammer smashes a gargoyle without the perk`() =
        runInjectedGameTest(Deps::class, null, *SCRIPTS) { deps ->
            val gargoyle = spawn("slayer_gargoyle_1")
            val granite = obj("granite_hammer")
            player.inv[0] = InvObj(granite, 1)
            gargoyle.hitpoints = 13
            hit(deps, gargoyle, 4)
            assertEquals(9, gargoyle.hitpoints, "a granite hammer in the inventory does not smash without the perk")
            player.inv[0] = null
            player.worn[Wearpos.RightHand.slot] = InvObj(granite, 1)
            gargoyle.hitpoints = 13
            hit(deps, gargoyle, 4)
            assertEquals(0, gargoyle.hitpoints, "the equipped granite hammer smashes it at 9")
        }

    @Test
    fun GameTestState.`the gargoyle smasher perk uses a rock thrownhammer when it is the only hammer`() =
        runInjectedGameTest(Deps::class, null, *SCRIPTS) { deps ->
            val gargoyle = spawn("slayer_gargoyle_1")
            val thrown = obj("slayer_rock_thrownhammer")
            unlock(deps, GARGOYLE_SMASHER)
            player.inv[0] = InvObj(thrown, 2)
            gargoyle.hitpoints = 13
            hit(deps, gargoyle, 4)
            assertEquals(0, gargoyle.hitpoints, "smashed at 9")
            assertEquals(1, player.inv.count(thrown), "one thrownhammer used")
        }

    /* Rockslugs */

    @Test
    fun GameTestState.`damage leaves every rockslug form at 1 hitpoint`() =
        runInjectedGameTest(Deps::class, null, *SCRIPTS) { deps ->
            for (name in listOf("slayer_rockslug", "slayer_rockslug_baby", "slayer_rockslug_crypt_of_tonali")) {
                val slug = spawn(name)
                slug.hitpoints = 3
                hit(deps, slug, 5)
                assertEquals(1, slug.hitpoints, "$name: damage can't kill it")
            }
        }

    @Test
    fun GameTestState.`salt is used up on a rockslug at 5 hitpoints and kills it at 4`() =
        runInjectedGameTest(Deps::class, null, *SCRIPTS) { deps ->
            val salt = obj("slayer_bag_of_salt")
            val slug = spawn("slayer_rockslug")
            slug.hitpoints = 5
            useOn(deps, slug, salt, count = 2)
            assertEquals(5, slug.hitpoints, "salt at 5 hitpoints has no effect")
            assertEquals(1, player.inv.count(salt), "but the bag is used up")
            slug.hitpoints = 4
            useOn(deps, slug, salt, count = 1)
            assertEquals(0, slug.hitpoints, "salt at 4 hitpoints kills it")
            assertEquals(0, player.inv.count(salt), "the bag is used up")
        }

    @Test
    fun GameTestState.`the slug salter perk salts a rockslug once a hit takes it below 4`() =
        runInjectedGameTest(Deps::class, null, *SCRIPTS) { deps ->
            val slug = spawn("slayer_rockslug")
            val salt = obj("slayer_bag_of_salt")
            unlock(deps, SLUG_SALTER)
            player.inv[0] = InvObj(salt, 2)
            slug.hitpoints = 8
            hit(deps, slug, 4)
            assertEquals(4, slug.hitpoints, "not salted at 4")
            hit(deps, slug, 1)
            assertEquals(0, slug.hitpoints, "salted at 3")
            assertEquals(1, player.inv.count(salt), "one bag used")
        }

    @Test
    fun GameTestState.`a brine sabre kills a rockslug without salt and a bronze sword does not`() =
        runInjectedGameTest(Deps::class, null, *SCRIPTS) { deps ->
            val slug = spawn("slayer_rockslug")
            player.worn[Wearpos.RightHand.slot] = InvObj(obj("bronze_sword"), 1)
            slug.hitpoints = 3
            hit(deps, slug, 5, HitType.Melee)
            assertEquals(1, slug.hitpoints, "bronze sword")
            player.worn[Wearpos.RightHand.slot] = InvObj(obj("olaf2_brine_sabre"), 1)
            hit(deps, slug, 5, HitType.Melee)
            assertEquals(0, slug.hitpoints, "brine sabre")
        }

    /* Lizards */

    @Test
    fun GameTestState.`damage leaves every desert lizard form at 1 hitpoint`() =
        runInjectedGameTest(Deps::class, null, *SCRIPTS) { deps ->
            for (name in LIZARDS) {
                val lizard = spawn(name)
                lizard.hitpoints = 3
                hit(deps, lizard, 5)
                assertEquals(1, lizard.hitpoints, "$name: damage can't kill it")
            }
        }

    @Test
    fun GameTestState.`an ice cooler is used up on a lizard at 5 hitpoints and kills it at 4`() =
        runInjectedGameTest(Deps::class, null, *SCRIPTS) { deps ->
            val cooler = obj("slayer_icy_water")
            val lizard = spawn("slayer_lizard_large1_green")
            lizard.hitpoints = 5
            useOn(deps, lizard, cooler, count = 2)
            assertEquals(5, lizard.hitpoints, "a cooler at 5 hitpoints has no effect")
            assertEquals(1, player.inv.count(cooler), "but it is used up")
            lizard.hitpoints = 4
            useOn(deps, lizard, cooler, count = 1)
            assertEquals(0, lizard.hitpoints, "a cooler at 4 hitpoints kills it")
            assertEquals(0, player.inv.count(cooler), "the cooler is used up")
        }

    @Test
    fun GameTestState.`the reptile freezer perk ices a lizard once a hit takes it below 5`() =
        runInjectedGameTest(Deps::class, null, *SCRIPTS) { deps ->
            val lizard = spawn("slayer_lizard_massive")
            val cooler = obj("slayer_icy_water")
            unlock(deps, REPTILE_FREEZER)
            player.inv[0] = InvObj(cooler, 2)
            lizard.hitpoints = 9
            hit(deps, lizard, 4)
            assertEquals(5, lizard.hitpoints, "not iced at 5")
            hit(deps, lizard, 1)
            assertEquals(0, lizard.hitpoints, "iced at 4")
            assertEquals(1, player.inv.count(cooler), "one cooler used")
        }

    /* Zygomites */

    @Test
    fun GameTestState.`damage leaves every zygomite form at 1 hitpoint`() =
        runInjectedGameTest(Deps::class, null, *SCRIPTS) { deps ->
            for (name in ZYGOMITES) {
                val zygomite = spawn(name)
                zygomite.hitpoints = 3
                hit(deps, zygomite, 5)
                assertEquals(1, zygomite.hitpoints, "$name: damage can't kill it")
            }
        }

    @Test
    fun GameTestState.`a fungicide spray does nothing to a zygomite at 8 and kills it at 7 for a charge`() =
        runInjectedGameTest(Deps::class, null, *SCRIPTS) { deps ->
            val zygomite = spawn("slayer_mutated_zygomite_adult")
            val full = obj("slayer_spray_pump_10")
            zygomite.hitpoints = 8
            useOn(deps, zygomite, full)
            assertEquals(8, zygomite.hitpoints, "a spray at 8 hitpoints does nothing")
            assertEquals(1, player.inv.count(full), "and uses no charge")
            zygomite.hitpoints = 7
            useOn(deps, zygomite, full)
            assertEquals(0, zygomite.hitpoints, "a spray at 7 hitpoints kills it")
            assertEquals(1, player.inv.count(obj("slayer_spray_pump_9")), "one charge used")
        }

    @Test
    fun GameTestState.`the shroom sprayer perk uses the lowest-charge spray and needs fungicide`() =
        runInjectedGameTest(Deps::class, null, *SCRIPTS) { deps ->
            val zygomite = spawn("fossil_zygomite")
            val ten = obj("slayer_spray_pump_10")
            val three = obj("slayer_spray_pump_3")
            val fungicide = obj("slayer_fungicide")
            unlock(deps, SHROOM_SPRAYER)
            player.inv[0] = InvObj(ten, 1)
            player.inv[1] = InvObj(three, 1)
            zygomite.hitpoints = 11
            hit(deps, zygomite, 4)
            assertEquals(7, zygomite.hitpoints, "no fungicide: not sprayed")
            player.inv[2] = InvObj(fungicide, 1)
            hit(deps, zygomite, 1)
            assertEquals(0, zygomite.hitpoints, "sprayed at 6")
            assertEquals(1, player.inv.count(ten), "the full spray is kept")
            assertEquals(1, player.inv.count(obj("slayer_spray_pump_2")), "the 3-charge spray used a charge")
            assertEquals(1, player.inv.count(fungicide), "the fungicide is kept")
        }

    @Test
    fun GameTestState.`fungicide refills a fungicide spray to 10 charges`() =
        runInjectedGameTest(Deps::class, null, *SCRIPTS) { deps ->
            val empty = obj("slayer_spray_pump_0")
            val fungicide = obj("slayer_fungicide")
            player.clearInv()
            player.inv[0] = InvObj(fungicide, 1)
            player.inv[1] = InvObj(empty, 1)
            player.withProtectedAccess { deps.heldU.interact(this, player.inv, fungicide, 0, empty, 1) }
            advance(ticks = 1)
            assertEquals(1, player.inv.count(obj("slayer_spray_pump_10")), "a full spray")
            assertEquals(0, player.inv.count(empty), "no empty spray")
            assertEquals(0, player.inv.count(fungicide), "the fungicide is used up")
        }

    /** Queues a player hit of [damage] on [npc] and lets it land. */
    private fun GameTestScope.hit(deps: Deps, npc: Npc, damage: Int, type: HitType = HitType.Typeless) {
        npc.queueHit(player, 1, type, damage, deps.modifier)
        advance(ticks = 2)
    }

    /** Uses [count] of [item] (in inventory slot 0) on [npc], as the client's use-item op does. */
    private fun GameTestScope.useOn(deps: Deps, npc: Npc, item: UnpackedObjType, count: Int = 1) {
        player.clearInv()
        player.inv[0] = InvObj(item, count)
        deps.npcT.interact(player, npc, components.inv_items, 0, item)
        advance(ticks = 6)
    }

    private fun GameTestScope.unlock(deps: Deps, bit: Int) {
        val varp = deps.varps.values.first { it.internalName == "slayer_rewards_unlocks" }
        VarPlayerIntMapSetter.set(player, varp, player.vars[varp] or (1 shl bit))
    }

    private fun GameTestScope.spawn(name: String): Npc {
        allocZoneCollision(SPOT)
        player.placeAt(SPOT.translate(4, 0))
        val npc = spawnNpc(SPOT, npcTypes.values.first { it.internalName == name })
        // A fresh npc's regenClock is 0 (NpcExactKillTest): stop regen healing between hits.
        npc.regenClock = Int.MAX_VALUE
        return npc
    }

    private fun GameTestScope.obj(name: String): UnpackedObjType = objTypes.values.first { it.internalName == name }

    private companion object {
        val SPOT = CoordGrid(0, 50, 50, 10, 10)
        /** slayer_unlocks.tsv bits. */
        const val GARGOYLE_SMASHER = 0
        const val SLUG_SALTER = 1
        const val REPTILE_FREEZER = 2
        const val SHROOM_SPRAYER = 3
        val LIZARDS =
            listOf(
                "slayer_lizard_massive",
                "slayer_lizard_large1_green",
                "slayer_lizard_large1_green_lowrange",
                "slayer_lizard_large2_sandy",
                "slayer_lizard_large3_sandy",
                "slayer_lizard_small1_green",
                "slayer_lizard_small1_green_lowrange",
                "slayer_lizard_small2_sandy",
            )
        val ZYGOMITES =
            listOf("slayer_mutated_zygomite_adolescent", "slayer_mutated_zygomite_adult", "fossil_zygomite")
        val SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(NpcHitScript::class, NpcUOpScript::class, Gargoyles::class, SlayerFinishers::class)
    }
}
