package org.rsmod.content.other.pets

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.components
import org.rsmod.api.player.events.interact.HeldObjEvents
import org.rsmod.api.player.events.interact.NpcEvents
import org.rsmod.api.player.features.FollowerRegistry
import org.rsmod.api.player.features.FollowerVarps
import org.rsmod.api.player.ui.ifClose
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.player.SessionStateEvent
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.varp.VarpSaveRules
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

    /**
     * Ryan's find (can't Pick-up his cat): every follower form in pet_forms.tsv (base pets and
     * their metamorph/ore forms, kittens, grown/overgrown/lazy/wily cats and hellcats, dogs and
     * puppies, the toy cat) is let out with its Drop/Release and picked back up with its npc's
     * cache Pick-up op (op 1 on the cats, op 3 or 4 on most pets), returning that form's item.
     */
    @Test
    fun GameTestState.`every follower form picks up and returns its item`() =
        runGameTest(Pets::class) {
            val start = CoordGrid(0, 50, 50, 21, 18)
            allocZoneCollision(start)
            val problems = mutableListOf<String>()
            var checked = 0
            for (form in PetForms.forms) {
                val item = cacheTypes.objs.getValue(PetFormObjs.byName.getValue(form.item).id)
                val npcType = cacheTypes.npcs.getValue(PetFormNpcs.byName.getValue(form.npc).id)
                val label = "${form.item} (${item.id}) -> ${form.npc} (${npcType.id})"
                val pickUp = npcType.op.indexOfFirst { it.equals("Pick-up", ignoreCase = true) } + 1
                if (pickUp == 0) {
                    problems += "$label: npc has no Pick-up op ${npcType.op.toList()}"
                    continue
                }
                player.teleport(start)
                player.clearInv()
                player.inv[0] = InvObj(item)
                val before = nearbyNpcs(start).toSet()
                val letOut = PetForms.letOutOp(item.iop)
                player.withProtectedAccess {
                    when (letOut) {
                        1 -> opHeld1(0)
                        2 -> opHeld2(0)
                        3 -> opHeld3(0)
                        4 -> opHeld4(0)
                        else -> opHeld5(0)
                    }
                }
                advance(ticks = 2)
                val follower = nearbyNpcs(start).firstOrNull { it !in before && it.id == npcType.id && it.isSlotAssigned }
                if (follower == null) {
                    problems += "$label: no follower after op$letOut (${messages()})"
                    resetFollower()
                    continue
                }
                player.clearInv()
                client.clear()
                when (pickUp) {
                    1 -> player.opNpc1(follower)
                    2 -> player.opNpc2(follower)
                    3 -> player.opNpc3(follower)
                    4 -> player.opNpc4(follower)
                    else -> player.opNpc5(follower)
                }
                advance(ticks = 4)
                checked++
                val back = player.inv.count { it?.id == item.id }
                val others = player.inv.filterNotNull().filter { it.id != item.id }.map { it.id }
                if (back != 1 || others.isNotEmpty() || follower.isSlotAssigned) {
                    problems +=
                        "$label: Pick-up op$pickUp gave $back of the item, others $others, " +
                            "follower still out ${follower.isSlotAssigned} at ${follower.coords} " +
                            "(player ${player.coords}; ${messages()})"
                    resetFollower()
                }
            }
            println("PET PICKUP: ${PetForms.forms.size} forms, $checked picked up, ${problems.size} problems")
            problems.forEach { println("PET PICKUP PROBLEM: $it") }
            assertTrue(checked >= MIN_FOLLOWER_NPCS) { "Only $checked forms checked." }
            assertTrue(problems.isEmpty()) { "Follower forms that don't pick up:" + problems.joinToString("\n", prefix = "\n") }
        }

    /**
     * Ryan's find (the kitten talked without catspeak): Talk-to without an amulet of catspeak is the
     * player's line then "Meow!" (chat_right opens first); with one worn it is the catspeak menu.
     */
    @Test
    fun GameTestState.`a kitten only talks with an amulet of catspeak`() =
        runGameTest(Pets::class) {
            val kitten = cacheTypes.objs.getValue(BROWN_KITTEN_OBJ)
            val follower = dropAndExpectFollower(kitten, BROWN_KITTEN_NPC)
            player.opNpc3(follower)
            advance(ticks = 6)
            val plain = player.ui.getModalOrNull(components.chatbox_chatmodal)
            println("PET CATSPEAK: without amulet modal ${plain?.packed}")
            // Separate lines so a failure's line number says which (CI shows no assert message).
            assertNotNull(plain)
            assertFalse(plain?.packed == CHATMENU)
            player.ifClose(eventBus)
            advance(ticks = 1)
            player.worn[AMULET_SLOT] = InvObj(cacheTypes.objs.getValue(CATSPEAK_AMULET))
            player.opNpc3(follower)
            advance(ticks = 6)
            val catspeak = player.ui.getModalOrNull(components.chatbox_chatmodal)
            println("PET CATSPEAK: with amulet modal ${catspeak?.packed}")
            assertTrue(catspeak?.packed == CHATMENU) { "With catspeak the kitten's menu should open: ${catspeak?.packed}" }
            // The catspeak menu repeats until closed: closing it must end the talk, so Talk-to works again.
            player.ifClose(eventBus)
            advance(ticks = 1)
            assertTrue(player.ui.getModalOrNull(components.chatbox_chatmodal) == null) { "Closing should end the catspeak talk" }
            player.opNpc3(follower)
            advance(ticks = 6)
            val again = player.ui.getModalOrNull(components.chatbox_chatmodal)
            assertTrue(again?.packed == CHATMENU) { "Talk-to after closing should open the menu again: ${again?.packed}" }
        }

    /** A kitten that grew up out in the world is a cat whose Pick-up (op 1) returns the cat item. */
    @Test
    fun GameTestState.`a kitten that grew into a cat picks up as the cat`() =
        runGameTest(Pets::class) {
            val kitten = cacheTypes.objs.getValue(BROWN_KITTEN_OBJ)
            player.setVarp(KittenVarps.state, KittenCare.pack(KittenCare.GROWN - 1, 0, 0, 0))
            dropAndExpectFollower(kitten, BROWN_KITTEN_NPC)
            advance(ticks = KittenCare.TICK * KittenCare.GROWTH_FIRES + 5)
            val cat = nearbyNpcs(player.coords).single { it.id == BROWN_CAT_NPC && it.isSlotAssigned }
            // The client only gives its own follower's ops priority (left-click Pick-up on cats).
            val varp = FollowerVarps.follower_npc
            println("PET FOLLOWER VARP ${varp.id} transmit ${varp.transmit}: ${player.vars[varp]} cat slot ${cat.slotId}")
            assertEquals(cat.slotId, player.vars[varp])
            player.clearInv()
            client.clear()
            player.opNpc1(cat)
            advance(ticks = 4)
            assertEquals(FollowerRegistry.NO_FOLLOWER, player.vars[varp])
            val item = PetFormObjs.byName.getValue("growncatobject_brown")
            assertTrue(player.inv.count { it?.id == item.id } == 1) {
                "Grown cat not picked up: inv ${player.inv.filterNotNull().map { it.id }}, cat out " +
                    "${cat.isSlotAssigned} at ${cat.coords}, player ${player.coords} (${messages()})"
            }
            assertTrue(!cat.isSlotAssigned) { "Grown cat still out after Pick-up" }
        }

    /** The same after a relog: the saved cat comes back at login and picks up. */
    @Test
    fun GameTestState.`a cat restored at login picks up`() =
        runGameTest(Pets::class) {
            val catItem = cacheTypes.objs.getValue(PetFormObjs.byName.getValue("growncatobject_brown").id)
            dropAndExpectFollower(catItem, BROWN_CAT_NPC)
            relog()
            advance(ticks = 3)
            val cat = nearbyNpcs(player.coords).single { it.id == BROWN_CAT_NPC && it.isSlotAssigned }
            // follower_npc is a client slot pointer: never saved, set again by the restore.
            assertTrue(!VarpSaveRules.isSaved(FollowerVarps.follower_npc)) { "follower_npc would be saved" }
            assertEquals(cat.slotId, player.vars[FollowerVarps.follower_npc])
            player.clearInv()
            client.clear()
            player.opNpc1(cat)
            advance(ticks = 4)
            assertTrue(player.inv.count { it?.id == catItem.id } == 1) {
                "Restored cat not picked up: inv ${player.inv.filterNotNull().map { it.id }}, cat out " +
                    "${cat.isSlotAssigned} at ${cat.coords}, player ${player.coords} (${messages()})"
            }
        }

    /**
     * Live-like pick-ups: right after walking (the cat trails, often diagonal) and while the player
     * is still walking (the cat keeps moving onto the tile the player leaves).
     */
    @Test
    fun GameTestState.`a trailing cat picks up after and during a walk`() =
        runGameTest(Pets::class) {
            for (dx in -24..48 step 8) for (dz in -16..16 step 8) allocZoneCollision(FOLLOW_START.translate(dx, dz))
            val catItem = cacheTypes.objs.getValue(PetFormObjs.byName.getValue("growncatobject_brown").id)
            val results = mutableListOf<String>()
            for ((label, whileWalking) in listOf("after a diagonal walk" to false, "while walking" to true)) {
                val cat = dropAndExpectFollower(catItem, BROWN_CAT_NPC)
                player.teleport(FOLLOW_START)
                advance(ticks = 3)
                player.moveGameClick(FOLLOW_START.translate(4, 4))
                advance(ticks = if (whileWalking) 2 else 8)
                println("PET PICKUP walk $label: cat ${cat.coords} player ${player.coords}")
                player.clearInv()
                client.clear()
                player.opNpc1(cat)
                var picked = false
                for (tick in 0 until 10) {
                    advance()
                    if (player.inv.count { it?.id == catItem.id } == 1) {
                        picked = true
                        break
                    }
                }
                if (!picked || cat.isSlotAssigned) {
                    results +=
                        "$label: not picked up (cat out ${cat.isSlotAssigned} at ${cat.coords}, player " +
                            "${player.coords}; ${messages()})"
                    resetFollower()
                }
            }
            assertTrue(results.isEmpty()) { results.joinToString("\n") }
        }

    private fun GameTestScope.messages(): List<String> =
        client.filterIsInstance<MessageGame>().map { it.message }

    /** Logout handlers put the follower away, so the next form can be let out. */
    private fun GameTestScope.resetFollower() {
        eventBus.publish(SessionStateEvent.Logout(player))
        advance(ticks = 1)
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

    /**
     * OSRS follower movement (engine NpcPlayerFollowModeProcessor, shared with quest companions and
     * thralls): the pet trails onto the tile the player just left, never stands on the player's
     * square, ends next to the player when they stop, and only teleports when too far away.
     */
    @Test
    fun GameTestState.`a follower trails the player and never stands on the player's tile`() =
        runGameTest(Pets::class) {
            val pet = dropPuppyWithRoom(cacheTypes.objs.getValue(LAB_PUPPY_OBJ))
            assertFollowing(pet, "after drop")
            walkAndWatch(pet, FOLLOW_START.translate(6, 0), maxGap = 2, label = "walk east")
            walkAndWatch(pet, FOLLOW_START.translate(6, 5), maxGap = 2, label = "walk north (corner)")
            advance(ticks = 2)
            assertFollowing(pet, "after stopping")
            val trail = FOLLOW_START.translate(6, 4)
            assertTrue(pet.coords == trail) { "Pet not on the trailing tile $trail: ${diag(pet)}" }

            player.enableRun()
            walkAndWatch(pet, FOLLOW_START.translate(-4, 5), maxGap = 3, label = "run west")
            advance(ticks = 2)
            assertFollowing(pet, "after running")
        }

    @Test
    fun GameTestState.`a follower paths around a wall to reach the player`() =
        runGameTest(Pets::class) {
            val pet = dropPuppyWithRoom(cacheTypes.objs.getValue(LAB_PUPPY_OBJ))
            val wall = findLocTypes { it.width == 1 && it.length == 1 && it.blockWalk != 0 }.first()
            // A 5-tile wall west of the player; the pet starts behind it.
            val walls = (-2..2).map { placeMapLoc(FOLLOW_START.translate(-1, it), wall) }
            try {
                pet.telejump(FOLLOW_START.translate(-2, 0))
                println("PET FOLLOW wall: telejumped ${diag(pet)}")
                var last = pet.coords
                repeat(8) { tick ->
                    advance()
                    println("PET FOLLOW wall t$tick: ${diag(pet)}")
                    val moved = pet.coords.chebyshevDistance(last)
                    assertTrue(moved <= 2) { "wall t$tick: pet teleported from $last: ${diag(pet)}" }
                    assertTrue(pet.coords != player.coords) { "wall t$tick: pet on the player's tile: ${diag(pet)}" }
                    last = pet.coords
                }
                assertFollowing(pet, "around the wall")
                assertTrue(pet.coords.x != FOLLOW_START.x - 1) { "Pet stuck in/at the wall: ${diag(pet)}" }
            } finally {
                walls.forEach { locDel(it) }
            }
        }

    @Test
    fun GameTestState.`a follower catches up after a teleport and a plane change`() =
        runGameTest(Pets::class) {
            val pet = dropPuppyWithRoom(cacheTypes.objs.getValue(LAB_PUPPY_OBJ))
            println("PET FOLLOW teleport before: ${diag(pet)}")
            player.teleport(FOLLOW_START.translate(30, 0))
            repeat(3) { tick ->
                advance()
                println("PET FOLLOW teleport t$tick: ${diag(pet)}")
            }
            assertFollowing(pet, "after teleport")
            player.teleport(CoordGrid(player.coords.x, player.coords.z, 1))
            advance(ticks = 3)
            assertEquals(1, pet.coords.level)
            assertFollowing(pet, "after plane change")
        }

    /**
     * DttD's Zanik (CI 48125243199 / 48129137024): short hops up x=3241 east of Lumbridge castle put
     * the player on the River Lum (3241,3232 is water), so the follower stops on the west bank; the
     * next hop lands 13 tiles from her across the river. Past VALID_DISTANCE (10) she must teleport
     * next to the player, not stay stranded on the bank. Real Lumbridge collision.
     */
    @Test
    fun GameTestState.`a follower stranded across the river catches up once the player is far`() =
        runGameTest(Pets::class) {
            val pet = dropAndExpectFollower(cacheTypes.objs.getValue(LAB_PUPPY_OBJ), LAB_PUPPY_NPC)
            for (z in listOf(3214, 3220, 3226, 3232)) {
                player.teleport(CoordGrid(3241, z, 0))
                advance(ticks = 2)
                println("PET FOLLOW river z$z: ${diag(pet)}")
            }
            // Zanik's case: where the pet stands before the last jump is more than VALID_DISTANCE from
            // it, so only the catch-up teleport (not walking) can put her adjacent within 4 ticks.
            val stranded = pet.coords
            assertTrue(stranded.chebyshevDistance(RIVER_GOBLINS) > 10) {
                "not Zanik's case: the pet at $stranded is within 10 of $RIVER_GOBLINS before the jump"
            }
            player.teleport(RIVER_GOBLINS)
            repeat(4) { tick ->
                advance()
                println("PET FOLLOW river goblins t$tick: ${diag(pet)}")
            }
            assertFollowing(pet, "across the river")
        }

    private fun GameTestScope.dropPuppyWithRoom(puppy: UnpackedObjType): Npc {
        for (dx in -24..48 step 8) for (dz in -16..16 step 8) allocZoneCollision(FOLLOW_START.translate(dx, dz))
        val pet = dropAndExpectFollower(puppy, LAB_PUPPY_NPC)
        // Lumbridge has real map collision; move to the open test square (the pet catches up).
        player.teleport(FOLLOW_START)
        advance(ticks = 3)
        check(player.coords == FOLLOW_START) { "Unexpected start ${player.coords}" }
        println("PET FOLLOW dropped: ${diag(pet)}")
        return pet
    }

    private fun GameTestScope.walkAndWatch(pet: Npc, dest: CoordGrid, maxGap: Int, label: String) {
        player.moveGameClick(dest)
        var last = pet.coords
        for (tick in 0 until 20) {
            advance()
            val gap = pet.coords.chebyshevDistance(player.coords)
            println("PET FOLLOW $label t$tick gap $gap: ${diag(pet)}")
            assertTrue(pet.coords != player.coords) { "$label t$tick: pet on the player's tile: ${diag(pet)}" }
            assertTrue(gap <= maxGap) { "$label t$tick: pet $gap behind (max $maxGap): ${diag(pet)}" }
            assertTrue(pet.coords.chebyshevDistance(last) <= 2) { "$label t$tick: pet teleported from $last: ${diag(pet)}" }
            last = pet.coords
            if (player.coords == dest) break
        }
        assertEquals(dest, player.coords)
    }

    private fun GameTestScope.diag(pet: Npc): String =
        "pet ${pet.coords} mode ${pet.mode} facingPlayer ${pet.isFacingPlayer}:${if (pet.isFacingPlayer) pet.faceEntity.playerSlot else -1} " +
            "route ${pet.routeDestination.toList()} speed ${pet.moveSpeed} restrict ${pet.type.moveRestrict} " +
            "| player ${player.coords} follow ${player.followCoord} last ${player.lastProcessedCoord} " +
            "slot ${player.slotId} clock ${mapClock.cycle}"

    private fun GameTestScope.assertFollowing(pet: Npc, label: String) {
        assertTrue(pet.isSlotAssigned) { "$label: pet was removed" }
        assertTrue(pet.coords.level == player.coords.level) { "$label: pet on level ${pet.coords.level}" }
        val gap = pet.coords.chebyshevDistance(player.coords)
        assertTrue(gap == 1) { "$label: not adjacent (gap $gap): ${diag(pet)}" }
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
        /** A map square with no cache map data: allocated zones are open floor (no real collision). */
        val FOLLOW_START = CoordGrid(0, 100, 100, 32, 32)
        /** DttD's goblin spot, east bank of the River Lum. */
        val RIVER_GOBLINS = CoordGrid(3241, 3244, 0)
        const val FORMS_PARAM = 446
        const val MIN_PET_OBJS = 220
        const val MIN_FOLLOWER_NPCS = 290
        const val BROAV_NPC = 13518
        const val LAB_PUPPY_OBJ = 34503
        const val LAB_PUPPY_NPC = 16433
        const val BROWN_CAT_NPC = 1621
        const val TIN_GOLEM_NPC = 7452
        const val BROWN_KITTEN_OBJ = 1557
        const val CATSPEAK_AMULET = 6544
        const val AMULET_SLOT = 2
        const val CHATMENU = 219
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
