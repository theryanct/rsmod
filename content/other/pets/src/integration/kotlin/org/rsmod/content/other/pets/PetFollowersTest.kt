package org.rsmod.content.other.pets

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.events.interact.HeldObjEvents
import org.rsmod.api.player.events.interact.NpcEvents
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/**
 * Every pet item in the cache lets its follower out on Drop (instead of the engine's generic
 * drop-to-floor): the pet list enum (985), every form enum its objs point to (obj param 446, e.g.
 * rock golem ores, rift guardian runes) and the kittens/cats.
 */
// Same thread: the tests share the game state (collision map, type references).
@Execution(ExecutionMode.SAME_THREAD)
class PetFollowersTest {
    @Test
    fun GameTestState.`every cache pet obj has a drop script`() =
        runGameTest(Pets::class) {
            val objs = cacheTypes.objs
            val enums = cacheTypes.enums.types
            val ids = linkedSetOf<Int>()
            enums.getValue(PET_LIST_ENUM).primitiveMap.values.mapNotNullTo(ids) { it as? Int }
            for (type in objs.values) {
                if (type.isCert || type.isPlaceholder) continue
                val formEnum = type.paramMap?.primitiveMap?.get(FORMS_PARAM) as? Int
                if (formEnum != null) {
                    ids += type.id
                    enums[formEnum]?.primitiveMap?.values?.mapNotNullTo(ids) { it as? Int }
                }
                if (type.name in CAT_NAMES) ids += type.id
            }
            val unbound =
                ids.filterNot { eventBus.contains(HeldObjEvents.Op5::class.java, it) }
                    .map { "$it ${objs[it]?.name}" }
            println("PET DROP: ${ids.size} pet objs checked, ${unbound.size} without a drop script")
            unbound.forEach { println("PET DROP UNBOUND: $it") }
            assertTrue(ids.size >= MIN_PET_OBJS) { "Only ${ids.size} pet objs found in the cache." }
            assertTrue(unbound.isEmpty()) { "Pet objs that drop to the floor:\n" + unbound.joinToString("\n") }
        }

    /**
     * Class-wide: every cache follower npc with a Pick-up op (pets, kittens/cats, dogs/puppies, the
     * toy cat) has its Pick-up bound and maps to an item whose Drop/Release lets it out. The broav
     * is excluded: on the Wiki it stands still when dropped (not a follower).
     */
    @Test
    fun GameTestState.`every pick-up follower npc maps to an item with a drop script`() =
        runGameTest(Pets::class) {
            val formsByNpc = PetForms.forms.associateBy { PetFormNpcs.byName.getValue(it.npc).id }
            val followers =
                cacheTypes.npcs.values.filter { type ->
                    type.follower && type.id != BROAV_NPC && type.op.any { it.equals("Pick-up", ignoreCase = true) }
                }
            val problems = mutableListOf<String>()
            for (type in followers) {
                val pickUp = type.op.indexOfFirst { it.equals("Pick-up", ignoreCase = true) } + 1
                if (!eventBus.contains(npcOp(pickUp), type.id)) problems += "${type.id} ${type.name}: Pick-up op$pickUp unbound"
                val form = formsByNpc[type.id]
                if (form == null) {
                    problems += "${type.id} ${type.name}: no pet item"
                    continue
                }
                val item = PetFormObjs.byName.getValue(form.item)
                val letOut = PetForms.letOutOp(cacheTypes.objs.getValue(item.id).iop)
                if (!eventBus.contains(heldOp(letOut), item.id)) {
                    problems += "${type.id} ${type.name}: item ${item.id} op$letOut unbound"
                }
            }
            println("PET FOLLOWERS: ${followers.size} pick-up follower npcs checked, ${problems.size} problems")
            problems.forEach { println("PET FOLLOWER PROBLEM: $it") }
            assertTrue(followers.size >= MIN_FOLLOWER_NPCS) { "Only ${followers.size} follower npcs found." }
            assertTrue(problems.isEmpty()) { "Follower npcs without a pet item:\n" + problems.joinToString("\n") }
        }

    @Test
    fun GameTestState.`a puppy drops to a follower and picks back up`() =
        runGameTest(Pets::class) {
            val puppy = cacheTypes.objs.getValue(LAB_PUPPY_OBJ)
            check(puppy.name == "Labrador puppy") { "Unexpected obj $LAB_PUPPY_OBJ: ${puppy.name}" }
            val follower = dropAndExpectFollower(puppy, LAB_PUPPY_NPC)
            player.clearInv()
            player.opNpc3(follower)
            advance(ticks = 4)
            assertContains(player.inv, puppy)
            assertTrue(npcRepo.findAll(ZoneKey.from(follower.coords), 1).none { it === follower && it.isSlotAssigned }) {
                "The puppy was not picked up."
            }
        }

    @Test
    fun GameTestState.`a kitten out for its last growth cycle grows into a cat`() =
        runGameTest(Pets::class) {
            val kitten = cacheTypes.objs.getValue(BROWN_KITTEN_OBJ)
            player.setVarp(KittenVarps.state, KittenCare.pack(KittenCare.GROWN - 1, 0, 0, 0))
            dropAndExpectFollower(kitten, BROWN_KITTEN_NPC)
            advance(ticks = KittenCare.TICK * KittenCare.GROWTH_FIRES + 5)
            val near = nearbyNpcs(player.coords).map { it.id }
            println("PET KITTEN GROWTH: npcs near after growth $near, state ${player.vars[KittenVarps.state]}")
            assertTrue(BROWN_CAT_NPC in near) { "Kitten did not grow into a cat: $near" }
            assertTrue(BROWN_KITTEN_NPC !in near) { "Kitten still out: $near" }
        }

    @Test
    fun GameTestState.`a starving kitten stays when running away is off`() =
        runGameTest(Pets::class) {
            val kitten = cacheTypes.objs.getValue(BROWN_KITTEN_OBJ)
            player.setVarp(KittenVarps.state, KittenCare.pack(0, KittenCare.HUNGER_RUN - 1, 0, 0))
            dropAndExpectFollower(kitten, BROWN_KITTEN_NPC)
            advance(ticks = KittenCare.TICK + 5)
            val near = nearbyNpcs(player.coords).map { it.id }
            check(!KittenCare.RUNS_AWAY) { "Update this test: kitten run-away was turned on" }
            assertTrue(BROWN_KITTEN_NPC in near) { "Starving kitten ran away with RUNS_AWAY off: $near" }
            val hunger = KittenCare.hunger(player.vars[KittenVarps.state])
            assertTrue(hunger == KittenCare.HUNGER_RUN - 1) { "Hunger not held below run-away: $hunger" }
        }

    @Test
    fun GameTestState.`dropping a rock golem ore form lets out that form`() =
        runGameTest(Pets::class) {
            // enum 1691 key 1: skillpetmining_tin -> npc skillpet_mining_tin (7452).
            val tin = cacheTypes.objs.getValue(cacheTypes.enums.types.getValue(1691).primitiveMap[1] as Int)
            dropAndExpectFollower(tin, TIN_GOLEM_NPC)
        }

    @Test
    fun GameTestState.`dropping a kitten lets out the kitten`() =
        runGameTest(Pets::class) {
            // Ryan's case: obj 1557 kittenobject_brown (Gertrude's Cat reward) -> npc kittenpet_brown.
            val kitten = cacheTypes.objs.getValue(BROWN_KITTEN_OBJ)
            check(kitten.name == "Pet kitten") { "Unexpected obj 1557: ${kitten.name}" }
            dropAndExpectFollower(kitten, BROWN_KITTEN_NPC)
        }

    private fun GameTestScope.dropAndExpectFollower(
        item: UnpackedObjType,
        expectedNpc: Int,
    ): Npc {
        val start = CoordGrid(0, 50, 50, 21, 18)
        allocZoneCollision(start)
        player.teleport(start)
        player.clearInv()
        player.inv[0] = InvObj(item)
        val before = nearbyNpcs(start).toSet()

        player.withProtectedAccess { opHeld5(0) }
        advance(ticks = 2)

        assertDoesNotContain(player.inv, item)
        val spawned = nearbyNpcs(start).filter { it !in before }
        println("PET DROP ${item.id} ${item.name}: spawned ${spawned.map { it.id }}")
        assertTrue(spawned.any { it.id == expectedNpc }) {
            "No follower $expectedNpc after dropping ${item.id} ${item.name}; spawned ${spawned.map { it.id }}"
        }

        // One at a time.
        // The harness captures no message for this second opHeld5 (ci 46229556730), so check the outcome.
        player.inv[0] = InvObj(item)
        advance(ticks = 2)
        player.withProtectedAccess { opHeld5(0) }
        advance(ticks = 2)
        assertContains(player.inv, item)
        val followers = nearbyNpcs(start).filter { it !in before && it.id == expectedNpc }
        assertTrue(followers.size == 1) { "Second drop let out another follower: ${followers.size}" }
        player.clearInv()
        return followers.single()
    }

    private fun npcOp(op: Int): Class<out NpcEvents.Op> =
        when (op) {
            1 -> NpcEvents.Op1::class.java
            2 -> NpcEvents.Op2::class.java
            3 -> NpcEvents.Op3::class.java
            4 -> NpcEvents.Op4::class.java
            else -> NpcEvents.Op5::class.java
        }

    private fun heldOp(op: Int): Class<out HeldObjEvents> =
        when (op) {
            1 -> HeldObjEvents.Op1::class.java
            2 -> HeldObjEvents.Op2::class.java
            3 -> HeldObjEvents.Op3::class.java
            4 -> HeldObjEvents.Op4::class.java
            else -> HeldObjEvents.Op5::class.java
        }

    private fun GameTestScope.nearbyNpcs(at: CoordGrid): List<Npc> =
        npcRepo.findAll(ZoneKey.from(at), 1).toList()

    private companion object {
        const val PET_LIST_ENUM = 985
        const val FORMS_PARAM = 446
        const val MIN_PET_OBJS = 220
        const val MIN_FOLLOWER_NPCS = 290
        const val BROAV_NPC = 13518
        const val LAB_PUPPY_OBJ = 34503
        const val LAB_PUPPY_NPC = 16433
        const val BROWN_CAT_NPC = 1621
        const val TIN_GOLEM_NPC = 7452
        const val BROWN_KITTEN_OBJ = 1557
        const val BROWN_KITTEN_NPC = 5593
        val CAT_NAMES =
            setOf(
                "Pet kitten",
                "Hell-kitten",
                "Pet cat",
                "Hell cat",
                "Overgrown hellcat",
                "Lazy cat",
                "Lazy hell cat",
                "Wily cat",
                "Wily hellcat",
            )
    }
}
