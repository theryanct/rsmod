package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varns
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.other.multicannon.Multicannon
import org.rsmod.content.skills.slayer.LeafyMonsters
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.stat.StatType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Backlog #1226: combat xp follows the damage the queued hit deals after the target's hit
 * modifiers, for melee, ranged, a combat spell and the dwarf multicannon. Each class has a zeroed
 * case (a kurask, which only leaf-bladed/broad/Magic Dart attacks damage: the hit lands as 0) and a
 * partial one (flat armour 2 on a man takes 2 off the hit). Every roll is pinned to one value, so
 * the rolled damage is known, and the fine xp (xp x 10) of the first hit is asserted exactly:
 * - Wiki "Combat": "4 experience per damage in ranged and melee combat styles, and 2 experience per
 *   damage in Magic combat style"; "1.33 experience per damage done" in Hitpoints; "Magic spells
 *   also grant experience for the spell cast, even if the spell splashes".
 * - Wiki "Wind Strike": `exp = 5.5` (the cast).
 * - Wiki "Dwarf multicannon": "2 Ranged experience per damage rather than the standard 4, and does
 *   not yield any Hitpoints experience".
 */
@Execution(ExecutionMode.SAME_THREAD)
class CombatXpFollowsHitTest {
    @Test
    fun GameTestState.`a melee hit a kurask zeroes gives no xp`() =
        runInjectedGameTest(PlaythroughDeps::class, StrictScripts.childModule(all = false, extra = CombatScripts.MODULES), *MELEE_SCRIPTS) { _ ->
            val kurask = ready("slayer_kursk_1", weapon = "bronze_sword")
            val (queued, gained) = firstHit(kurask, MELEE_ROLL) { player.opNpc2(kurask) }
            assertEquals(listOf(0), queued, "the rolled $MELEE_ROLL lands as 0")
            assertEquals(xp(), gained, "fine xp for a zeroed hit")
        }

    @Test
    fun GameTestState.`a melee hit cut by flat armour gives xp for the damage dealt`() =
        runInjectedGameTest(PlaythroughDeps::class, StrictScripts.childModule(all = false, extra = CombatScripts.MODULES), *MELEE_SCRIPTS) { _ ->
            val man = ready("man", weapon = "bronze_sword", flatArmour = ARMOUR)
            val (queued, gained) = firstHit(man, MELEE_ROLL) { player.opNpc2(man) }
            assertEquals(listOf(DEALT), queued, "the rolled $MELEE_ROLL less $ARMOUR flat armour")
            // Accurate (the sword's first style): Attack 4/dmg; Hitpoints 1.33/dmg (39.9 fine, floored).
            assertEquals(xp(attack = 120, hitpoints = 39), gained, "fine xp for $DEALT damage")
        }

    @Test
    fun GameTestState.`a ranged hit a kurask zeroes gives no xp`() =
        runInjectedGameTest(PlaythroughDeps::class, StrictScripts.childModule(all = false, extra = CombatScripts.MODULES), *MELEE_SCRIPTS) { _ ->
            val kurask = ready("slayer_kursk_1", weapon = "shortbow", ammo = "bronze_arrow")
            val (queued, gained) = firstHit(kurask, RANGED_ROLL) { player.opNpc2(kurask) }
            assertEquals(listOf(0), queued, "the rolled $RANGED_ROLL lands as 0 (bronze arrows)")
            assertEquals(xp(), gained, "fine xp for a zeroed hit")
        }

    @Test
    fun GameTestState.`a ranged hit cut by flat armour gives xp for the damage dealt`() =
        runInjectedGameTest(PlaythroughDeps::class, StrictScripts.childModule(all = false, extra = CombatScripts.MODULES), *MELEE_SCRIPTS) { _ ->
            val man = ready("man", weapon = "shortbow", ammo = "bronze_arrow", flatArmour = ARMOUR)
            val (queued, gained) = firstHit(man, RANGED_ROLL) { player.opNpc2(man) }
            assertEquals(listOf(DEALT), queued, "the rolled $RANGED_ROLL less $ARMOUR flat armour")
            // Accurate (the bow's first style): Ranged 4/dmg; Hitpoints 1.33/dmg.
            assertEquals(xp(ranged = 120, hitpoints = 39), gained, "fine xp for $DEALT damage")
        }

    /** The cast xp (5.5) is paid either way; the damage xp is not. */
    @Test
    fun GameTestState.`a Wind Strike a kurask zeroes gives only the cast xp`() =
        runInjectedGameTest(PlaythroughDeps::class, StrictScripts.childModule(all = false, extra = SPELL_MODULES), *SPELL_SCRIPTS) { deps ->
            val kurask = ready("slayer_kursk_1", runes = true)
            val (queued, gained) = firstHit(kurask, SPELL_ROLL) { windStrike(deps, kurask) }
            assertEquals(listOf(0), queued, "the rolled $SPELL_ROLL lands as 0")
            assertEquals(xp(magic = WIND_STRIKE_CAST), gained, "fine xp for a zeroed Wind Strike")
        }

    @Test
    fun GameTestState.`a Wind Strike cut by flat armour gives xp for the damage dealt`() =
        runInjectedGameTest(PlaythroughDeps::class, StrictScripts.childModule(all = false, extra = SPELL_MODULES), *SPELL_SCRIPTS) { deps ->
            val man = ready("man", runes = true, flatArmour = SPELL_ARMOUR)
            val (queued, gained) = firstHit(man, SPELL_ROLL) { windStrike(deps, man) }
            assertEquals(listOf(SPELL_DEALT), queued, "the rolled $SPELL_ROLL less $SPELL_ARMOUR flat armour")
            // Magic: the 5.5 cast + 2/dmg; Hitpoints 1.33/dmg (13.3 fine, floored).
            assertEquals(xp(magic = WIND_STRIKE_CAST + 20, hitpoints = 13), gained, "fine xp for $SPELL_DEALT damage")
        }

    /** Flat armour above the roll absorbs the whole cannonball: no Ranged xp. */
    @Test
    fun GameTestState.`a cannonball flat armour absorbs gives no xp`() =
        runInjectedGameTest(PlaythroughDeps::class, StrictScripts.childModule(all = false, extra = CombatScripts.MODULES), *CANNON_SCRIPTS) { deps ->
            val (queued, gained) = cannonShot(deps, flatArmour = CANNON_ROLL + 10)
            assertEquals(listOf(0), queued, "the rolled $CANNON_ROLL absorbed")
            assertEquals(xp(), gained, "fine xp for an absorbed cannonball")
        }

    @Test
    fun GameTestState.`a cannonball cut by flat armour gives xp for the damage dealt`() =
        runInjectedGameTest(PlaythroughDeps::class, StrictScripts.childModule(all = false, extra = CombatScripts.MODULES), *CANNON_SCRIPTS) { deps ->
            val (queued, gained) = cannonShot(deps, flatArmour = ARMOUR)
            assertEquals(listOf(DEALT), queued, "the rolled $CANNON_ROLL less $ARMOUR flat armour")
            // Ranged 2/dmg, no Hitpoints xp.
            assertEquals(xp(ranged = 60), gained, "fine xp for $DEALT cannon damage")
        }

    /**
     * Sets up a multicannon centred on [SPOT] (Set-up on the base, Dwarf Cannon done), loads it and
     * returns its first shot at a man with [flatArmour]. The man stands 3 tiles north-east of the
     * centre: the cannon faces north and turns 45 degrees a tick once loaded, so north-east is the
     * first direction it fires in.
     */
    private fun GameTestScope.cannonShot(deps: PlaythroughDeps, flatArmour: Int): Pair<List<Int>, Map<String, Int>> {
        for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        level(stats.ranged, stats.hitpoints)
        VarPlayerIntMapSetter.set(player, deps.varpTypes.values.first { it.internalName == "mcannon" }, DWARF_CANNON_DONE)
        for ((slot, part) in CANNON_PARTS.withIndex()) player.inv[slot] = InvObj(obj(part), 1)
        deps.protectedAccess.launch(player) { opHeld1(0) }
        advance(ticks = 12)
        val cannonType = locTypes.values.first { it.internalName == "dwarf_multicannon1" }
        val origin = SPOT.translate(-1, -1)
        val cannon = findLocs(origin).firstOrNull { it.coords == origin && it.id == cannonType.id }
        assertNotNull(cannon, "no cannon set up at $origin (inv ${player.inv.indices.map { player.inv[it]?.id }})")
        // Beside the cannon's west side, so Fire is a plain adjacent op.
        player.placeAt(SPOT.translate(-2, 0))
        player.inv[0] = InvObj(obj("mcannonball"), 10)
        val man = target("man", SPOT.translate(3, 3), flatArmour)
        man.mode = NpcMode.None
        return firstHit(man, CANNON_ROLL) { player.opLoc1(BoundLocInfo(cannon!!, cannonType)) }
    }

    /** Casts Wind Strike on [npc] through the spellbook component (as PlaythroughRunner does). */
    private fun GameTestScope.windStrike(deps: PlaythroughDeps, npc: Npc) {
        val type = deps.componentTypes[org.rsmod.game.ui.Component(PlaythroughNames.component("magic_spellbook:wind_strike"))]
        deps.npcTInteractions.interact(player, npc, type, -1, null)
    }

    /**
     * The player (99 combat stats, [weapon] and [ammo] worn, air and mind runes if [runes]) beside
     * an npc named [npcName] with fixed high hp, the 1.0 xp multiplier and [flatArmour].
     */
    private fun GameTestScope.ready(
        npcName: String,
        weapon: String? = null,
        ammo: String? = null,
        runes: Boolean = false,
        flatArmour: Int = 0,
    ): Npc {
        level(stats.attack, stats.strength, stats.defence, stats.ranged, stats.magic, stats.hitpoints, stats.slayer)
        if (weapon != null) player.worn[Wearpos.RightHand.slot] = InvObj(obj(weapon), 1)
        if (ammo != null) player.worn[Wearpos.Quiver.slot] = InvObj(obj(ammo), 100)
        if (runes) {
            player.inv[0] = InvObj(obj("airrune"), 100)
            player.inv[1] = InvObj(obj("mindrune"), 100)
        }
        advance(ticks = 10)
        val size = npcTypes.values.first { it.internalName == npcName }.size
        return target(npcName, player.coords.translate(-size, 0), flatArmour)
    }

    private fun GameTestScope.target(npcName: String, at: CoordGrid, flatArmour: Int): Npc {
        val npc = spawnNpc(at, npcTypes.values.first { it.internalName == npcName })
        npc.baseHitpointsLvl = NPC_HP
        npc.hitpoints = NPC_HP
        npc.regenClock = Int.MAX_VALUE
        // AiSpawnScript (not loaded here) sets this at spawn; pinned so xp is damage-only.
        npc.combatXpMultiplier = 1000
        npc.vars[varns.flat_armour] = flatArmour
        return npc
    }

    private fun GameTestScope.level(vararg types: StatType) {
        for (st in types) {
            player.setBaseLevel(st, 99)
            player.setCurrentLevel(st, 99)
        }
    }

    /**
     * Pins every roll to [roll], runs [start] and ticks until the first hit is queued on [npc].
     * Returns the queued damages (after the npc's hit modifiers) and the fine xp gained meanwhile.
     */
    private fun GameTestScope.firstHit(npc: Npc, roll: Int, start: () -> Unit): Pair<List<Int>, Map<String, Int>> {
        val before = fineXp()
        val log = HitLog(npc)
        val previous = CombatHooks.listener
        CombatHooks.listener = log
        try {
            repeat(PINS) { random.next = roll }
            start()
            var ticks = 0
            while (log.queued.isEmpty() && ticks++ < MAX_TICKS) {
                advance(ticks = 1)
                player.setCurrentLevel(stats.hitpoints, 99)
            }
        } finally {
            CombatHooks.listener = previous
            random.clearQueued()
        }
        val after = fineXp()
        return log.queued.toList() to after.mapValues { (name, fine) -> fine - before.getValue(name) }
    }

    private fun GameTestScope.fineXp(): Map<String, Int> =
        mapOf(
            "attack" to player.statMap.getFineXP(stats.attack),
            "strength" to player.statMap.getFineXP(stats.strength),
            "defence" to player.statMap.getFineXP(stats.defence),
            "ranged" to player.statMap.getFineXP(stats.ranged),
            "magic" to player.statMap.getFineXP(stats.magic),
            "hitpoints" to player.statMap.getFineXP(stats.hitpoints),
        )

    /** Expected fine xp gains (xp x 10); every other combat stat gains nothing. */
    private fun xp(attack: Int = 0, ranged: Int = 0, magic: Int = 0, hitpoints: Int = 0): Map<String, Int> =
        mapOf(
            "attack" to attack,
            "strength" to 0,
            "defence" to 0,
            "ranged" to ranged,
            "magic" to magic,
            "hitpoints" to hitpoints,
        )

    /** Hits queued on [target], after its hit modifiers. */
    private class HitLog(private val target: Npc) : CombatListener {
        val queued = ArrayList<Int>()

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            if (target === this.target) queued += hit.damage
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) = Unit

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) = Unit

        override fun attackDelay(player: Player, cycles: Int) = Unit

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) = Unit
    }

    private fun GameTestScope.obj(name: String): UnpackedObjType = objTypes.values.first { it.internalName == name }

    private companion object {
        /** Off the real map: allocZoneCollision never clears a real zone's walls (MulticannonFiresTest). */
        val SPOT = CoordGrid(6400, 6400)

        /** The pinned damage roll (also every other roll: accuracy lands as hit chance > roll / 10000). */
        const val MELEE_ROLL = 5
        const val RANGED_ROLL = 5
        const val CANNON_ROLL = 5
        const val ARMOUR = 2
        const val DEALT = 3

        /** Wind Strike's max hit is 2. */
        const val SPELL_ROLL = 2
        const val SPELL_ARMOUR = 1
        const val SPELL_DEALT = 1

        /** Wiki "Wind Strike" `exp = 5.5`, in fine xp. */
        const val WIND_STRIKE_CAST = 55

        const val NPC_HP = 500
        const val PINS = 32
        const val MAX_TICKS = 20
        const val DWARF_CANNON_DONE = 11
        val CANNON_PARTS = listOf("twpart1", "twpart2", "twpart3", "twpart4")

        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> = (Class.forName(name) as Class<out PluginScript>).kotlin

        val MELEE_SCRIPTS: Array<KClass<out PluginScript>>
            get() = (CombatScripts.scripts + LeafyMonsters::class).toTypedArray()

        /** Combat plus the spell attack registry (api) and the standard spells (content). */
        val SPELL_SCRIPTS: Array<KClass<out PluginScript>>
            get() = (CombatScripts.scripts + LeafyMonsters::class + script("org.rsmod.api.spells.attack.scripts.SpellAttackScript")).toTypedArray()

        val SPELL_MODULES: List<String>
            get() =
                CombatScripts.MODULES +
                    listOf(
                        "org.rsmod.api.spells.attack.SpellAttackModule",
                        "org.rsmod.content.skills.magic.spell.attacks.SpellAttacksModule",
                    )

        val CANNON_SCRIPTS: Array<KClass<out PluginScript>>
            get() = (CombatScripts.scripts + Multicannon::class).toTypedArray()
    }
}
