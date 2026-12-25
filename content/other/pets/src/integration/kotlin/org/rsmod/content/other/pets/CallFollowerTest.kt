package org.rsmod.content.other.pets

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.player.features.CompanionRoster
import org.rsmod.api.player.ui.IfOverlayButton
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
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
import org.rsmod.content.interfaces.equipment.EquipmentTabScript
import org.rsmod.content.interfaces.equipment.configs.equip_components
import org.rsmod.content.other.companions.Companions
import org.rsmod.content.quests.doricsquest.DoricsQuest.Companion.DORICS_QUEST
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.skills.magic.utility.ThrallScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.player.SessionStateEvent
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.game.interact.InteractionNpcOp
import org.rsmod.game.interact.InteractionOp
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/**
 * The equipment tab's Call follower (OSRS Wiki "Call follower"), across every follower owner that
 * registers with FollowerRegistry: pets (a base pet, a kitten, a grown cat, a dog), a quest
 * companion and a thrall. A follower 5+ tiles away appears on an open tile next to the player
 * (never on the player's own tile) at once; one that left the world is spawned again next to the
 * player; a close one gets "Your follower is already close enough."; none gets "You do not have a
 * follower.". Runs in a map square with no cache map data (no real collision).
 */
@Execution(ExecutionMode.SAME_THREAD)
class CallFollowerTest {
    @Test
    fun GameTestState.`no follower gets the wiki message`() =
        runGameTest(Pets::class, EquipmentTabScript::class) {
            openSquare()
            callFollower()
            assertMessageSent("You do not have a follower.")
        }

    @Test
    fun GameTestState.`call brings a base pet next to the player`() =
        runGameTest(Pets::class, EquipmentTabScript::class) {
            openSquare()
            // enum 1691 key 1: skillpetmining_tin -> skillpet_mining_tin (rock golem, tin form).
            val tin = cacheTypes.enums.types.getValue(1691).primitiveMap[1] as Int
            val pet = dropPet(tin, TIN_GOLEM_NPC)
            farThenCall(pet, "rock golem")
        }

    @Test
    fun GameTestState.`call brings a kitten next to the player`() =
        runGameTest(Pets::class, EquipmentTabScript::class) {
            openSquare()
            val pet = dropPet(BROWN_KITTEN_OBJ, BROWN_KITTEN_NPC)
            farThenCall(pet, "kitten")
        }

    @Test
    fun GameTestState.`call brings a grown cat next to the player`() =
        runGameTest(Pets::class, EquipmentTabScript::class) {
            openSquare()
            val cat = PetFormObjs.byName.getValue("growncatobject_brown").id
            val pet = dropPet(cat, BROWN_CAT_NPC)
            farThenCall(pet, "cat")
        }

    @Test
    fun GameTestState.`call brings a dog next to the player`() =
        runGameTest(Pets::class, EquipmentTabScript::class) {
            openSquare()
            val pet = dropPet(LAB_PUPPY_OBJ, LAB_PUPPY_NPC)
            farThenCall(pet, "puppy")
        }

    @Test
    fun GameTestState.`a close follower is already close enough`() =
        runGameTest(Pets::class, EquipmentTabScript::class) {
            openSquare()
            val pet = dropPet(BROWN_KITTEN_OBJ, BROWN_KITTEN_NPC)
            advance(ticks = 3)
            assertAdjacent(pet, "before call")
            val before = pet.coords
            callFollower()
            assertMessageSent("Your follower is already close enough.")
            assertEquals(before, pet.coords)
        }

    @Test
    fun GameTestState.`call brings a follower behind a wall`() =
        runGameTest(Pets::class, EquipmentTabScript::class) {
            openSquare()
            val pet = dropPet(LAB_PUPPY_OBJ, LAB_PUPPY_NPC)
            val wall = findLocTypes { it.width == 1 && it.length == 1 && it.blockWalk != 0 }.first()
            // A ring of walls 3 tiles west (under the 5-tile call distance): the pet inside is
            // close but can't walk out, which the Wiki counts as callable.
            val pen = START.translate(-3, 0)
            val ring = ringAround(pen).map { placeMapLoc(it, wall) }
            try {
                pet.telejump(pen)
                callFollower()
                println("CALL FOLLOWER pen: ${diag(pet)}")
                assertAdjacent(pet, "out of the pen")
            } finally {
                ring.forEach { locDel(it) }
            }
        }

    /** Logout clears the registry: nothing left behind for Call follower to find. */
    @Test
    fun GameTestState.`a logout leaves no follower to call`() =
        runGameTest(Pets::class, EquipmentTabScript::class) {
            openSquare()
            val pet = dropPet(BROWN_KITTEN_OBJ, BROWN_KITTEN_NPC)
            eventBus.publish(SessionStateEvent.Logout(player))
            advance(ticks = 1)
            assertTrue(!pet.isSlotAssigned) { "Pet still out after logout" }
            callFollower()
            assertMessageSent("You do not have a follower.")
        }

    @Test
    fun GameTestState.`call respawns a pet that left the world`() =
        runGameTest(Pets::class, EquipmentTabScript::class) {
            openSquare()
            val pet = dropPet(BROWN_KITTEN_OBJ, BROWN_KITTEN_NPC)
            // Out of the world with the owner still holding it (e.g. after an instance change).
            npcRepo.del(pet, Int.MAX_VALUE)
            advance(ticks = 1)
            assertTrue(!pet.isSlotAssigned) { "Pet still in the world" }
            callFollower()
            val back = npcsNear().filter { it.id == BROWN_KITTEN_NPC && it.isSlotAssigned }
            println("CALL FOLLOWER respawn: ${back.map { it.coords }} player ${player.coords}")
            assertTrue(back.size == 1) { "Kitten not respawned once: ${back.map { it.coords }}" }
            assertAdjacent(back.single(), "respawned")
            advance(ticks = 2)
            assertAdjacent(back.single(), "respawned, after a tick")
        }

    @Test
    fun GameTestState.`call brings a quest companion next to the player`() =
        runGameTest(Pets::class, EquipmentTabScript::class, Companions::class) {
            openSquare()
            player.setQuestState(DORICS_QUEST, DORICS_QUEST.complete)
            val before = npcsNear().toSet()
            player.withProtectedAccess { CompanionRoster.summon(this, "doric") }
            advance(ticks = 2)
            val doric = npcsNear().filter { it !in before && it.isSlotAssigned }
            println("CALL FOLLOWER companion: spawned ${doric.map { "${it.id} ${it.coords}" }}")
            assertTrue(doric.size == 1) { "Doric not summoned: ${doric.map { it.id }}" }
            farThenCall(doric.single(), "companion")
        }

    @Test
    fun GameTestState.`call brings a thrall next to the player`() =
        runInjectedGameTest(
            NoDependencies::class,
            SpellTestModule,
            EquipmentTabScript::class,
            ThrallScript::class,
            ComboRuneScript::class,
            CompactRuneScript::class,
            FakeRuneScript::class,
            StaffSubstituteScript::class,
            RuneSubstituteScript::class,
            UnlimitedRuneScript::class,
        ) {
            openSquare()
            player.setBaseLevel(stats.magic, 99)
            player.setCurrentLevel(stats.magic, 99)
            player.setBaseLevel(stats.prayer, 99)
            player.setCurrentLevel(stats.prayer, 99)
            VarPlayerIntMapSetter.set(player, varbits.spellbook, ARCEUUS)
            val button =
                cacheTypes.components.values.first { it.internalName == "magic_spellbook:resurrect_lesser_ghost" }
            val before = npcsNear().toSet()
            eventBus.publish(IfOverlayButton(player, button, -1, null, IfButtonOp.Op1))
            advance(ticks = 2)
            val thrall = npcsNear().filter { it !in before && it.isSlotAssigned }
            println("CALL FOLLOWER thrall: spawned ${thrall.map { "${it.id} ${it.coords}" }}")
            assertTrue(thrall.size == 1) { "No thrall: ${thrall.map { it.id }}" }
            farThenCall(thrall.single(), "thrall")
        }

    /**
     * Gemstone_Crab.infobox immunethrall (npcs.toml thrall_immunity): a thrall never attacks the crab, while it does
     * attack a man the player fights the same way.
     */
    @Test
    fun GameTestState.`a thrall never attacks the gemstone crab but does attack a man`() =
        runInjectedGameTest(
            NoDependencies::class,
            SpellTestModule,
            EquipmentTabScript::class,
            ThrallScript::class,
            ComboRuneScript::class,
            CompactRuneScript::class,
            FakeRuneScript::class,
            StaffSubstituteScript::class,
            RuneSubstituteScript::class,
            UnlimitedRuneScript::class,
        ) {
            openSquare()
            player.setBaseLevel(stats.magic, 99)
            player.setCurrentLevel(stats.magic, 99)
            player.setBaseLevel(stats.prayer, 99)
            player.setCurrentLevel(stats.prayer, 99)
            VarPlayerIntMapSetter.set(player, varbits.spellbook, ARCEUUS)
            val button =
                cacheTypes.components.values.first { it.internalName == "magic_spellbook:resurrect_lesser_ghost" }
            eventBus.publish(IfOverlayButton(player, button, -1, null, IfButtonOp.Op1))
            advance(ticks = 2)
            val crab = spawnNpc(START.translate(3, 0), npcTypes.values.first { it.internalName == "gemstone_crab" })
            val man = spawnNpc(START.translate(-3, 0), npcTypes.values.first { it.internalName == "man" })
            assertTrue(thrallHits(crab) == 0) { "the thrall attacked the gemstone crab" }
            assertTrue(thrallHits(man) > 0) { "the thrall never attacked the man: is it there at all?" }
        }

    /** Typeless hits queued on [npc] while the player fights it for [THRALL_TICKS] (the thrall's attacks). */
    private fun GameTestScope.thrallHits(npc: Npc): Int {
        var hits = 0
        val previous = CombatHooks.listener
        CombatHooks.listener =
            object : CombatListener {
                override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
                    if (target === npc && hit.type == HitType.Typeless) hits++
                }

                override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) {}

                override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {}

                override fun attackDelay(player: Player, cycles: Int) {}

                override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) {}
            }
        try {
            repeat(THRALL_TICKS) {
                // The fight as ThrallScript reads it: the player's interaction with the npc.
                player.interaction = InteractionNpcOp(InteractionOp.Op2, npc, hasOpTrigger = true, hasApTrigger = false)
                advance(ticks = 1)
            }
        } finally {
            CombatHooks.listener = previous
            player.interaction = null
        }
        return hits
    }

    /* Helpers */

    private fun GameTestScope.openSquare() {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(START.translate(dx, dz))
        player.teleport(START)
        player.clearInv()
        advance(ticks = 2)
        check(player.coords == START) { "Unexpected start ${player.coords}" }
    }

    private fun GameTestScope.dropPet(obj: Int, expectedNpc: Int): Npc {
        val type = objTypes.getValue(obj)
        val before = npcsNear().toSet()
        player.inv[0] = InvObj(type)
        player.withProtectedAccess { opHeld5(0) }
        advance(ticks = 2)
        val spawned = npcsNear().filter { it !in before && it.id == expectedNpc }
        println("CALL FOLLOWER drop $obj ${type.name}: spawned ${spawned.map { it.coords }}")
        assertTrue(spawned.size == 1) { "No follower $expectedNpc from $obj ${type.name}" }
        return spawned.single()
    }

    /** Puts [npc] 8 tiles away (too far to walk back in a tick) and calls it. */
    private fun GameTestScope.farThenCall(npc: Npc, label: String) {
        npc.telejump(player.coords.translate(8, 0))
        callFollower()
        println("CALL FOLLOWER $label: ${diag(npc)}")
        assertAdjacent(npc, "$label right after the call")
        advance(ticks = 1)
        assertAdjacent(npc, "$label a tick later")
    }

    private fun GameTestScope.callFollower() {
        eventBus.publish(IfOverlayButton(player, equip_components.call_follower, -1, null, IfButtonOp.Op1))
    }

    private fun GameTestScope.assertAdjacent(npc: Npc, label: String) {
        assertTrue(npc.isSlotAssigned) { "$label: follower gone: ${diag(npc)}" }
        assertTrue(npc.coords.level == player.coords.level) { "$label: other plane: ${diag(npc)}" }
        val gap = npc.coords.chebyshevDistance(player.coords)
        assertTrue(gap == 1) { "$label: not adjacent (gap $gap): ${diag(npc)}" }
    }

    private fun GameTestScope.diag(npc: Npc): String =
        "npc ${npc.id} ${npc.coords} slot ${npc.isSlotAssigned} mode ${npc.mode} | player ${player.coords} " +
            "follow ${player.followCoord}"

    private fun ringAround(center: CoordGrid): List<CoordGrid> =
        (-1..1).flatMap { dx -> (-1..1).map { dz -> center.translate(dx, dz) } }.filter { it != center }

    private fun GameTestScope.npcsNear(): List<Npc> = npcRepo.findAll(ZoneKey.from(player.coords), 2).toList()

    class NoDependencies @Inject constructor()

    /** The live server's spell and rune bindings (the test injector has neither by default). */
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
        /** A map square with no cache map data: allocated zones are open floor. */
        val START = CoordGrid(0, 100, 100, 32, 32)
        const val ARCEUUS = 3
        /** Five of the thrall's 4-tick attacks. */
        const val THRALL_TICKS = 20
        const val LAB_PUPPY_OBJ = 34503
        const val LAB_PUPPY_NPC = 16433
        const val BROWN_CAT_NPC = 1621
        const val TIN_GOLEM_NPC = 7452
        const val BROWN_KITTEN_OBJ = 1557
        const val BROWN_KITTEN_NPC = 5593
    }
}
