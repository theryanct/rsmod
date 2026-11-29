package org.rsmod.content.other.pets

import org.junit.jupiter.api.Test
import org.rsmod.api.player.events.interact.HeldObjEvents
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
    ) {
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
    }

    private fun GameTestScope.nearbyNpcs(at: CoordGrid): List<Npc> =
        npcRepo.findAll(ZoneKey.from(at), 1).toList()

    private companion object {
        const val PET_LIST_ENUM = 985
        const val FORMS_PARAM = 446
        const val MIN_PET_OBJS = 220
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
