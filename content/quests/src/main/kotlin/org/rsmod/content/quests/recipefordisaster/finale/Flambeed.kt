package org.rsmod.content.quests.recipefordisaster.finale

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.config.refs.invs
import org.rsmod.api.config.refs.queues
import org.rsmod.api.invtx.invAdd
import org.rsmod.api.invtx.invDel
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.worn.WornUnequipOp
import org.rsmod.api.player.worn.WornUnequipResult
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.Inventory
import org.rsmod.game.obj.Obj
import org.rsmod.game.type.inv.InvTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Flambeed, the finale's second boss.
 *
 * OSRS Wiki "Flambeed": "a fairly strong melee attack and close-range Magic", up to 25, every 4 ticks; he can't
 * attack a player who keeps away. Wiki "Flambeed (Nightmare Zone)": 13 of that is the melee, which is also what
 * his levels and bonuses come to. Without ice gloves he takes the weapon out of a player's hand when next to
 * them (Quest Helper: onto the floor with a full inventory).
 *
 * Authored (not Wiki): the message, that every attack of his does it, hit or miss, 1 attack in 3 being the
 * spell, that the 25 is the spell's (the pages name no other attack that could reach it), and its look (a fire
 * blast).
 */
class Flambeed
@Inject
constructor(
    private val weapons: KnockedWeapons,
    private val random: GameRandom,
    private val deaths: FinaleDeaths,
) : PluginScript() {
    private val spell by lazy {
        NpcAttackChoice.Magic(
            maxHit = FlambeedRules.MAX_SPELL,
            speed = FlambeedRules.SPEED,
            impact = FinaleSpots.fireblast_impact,
            travel = FinaleSpots.fireblast_travel,
        )
    }

    override fun ScriptContext.startup() {
        NpcAttackChoosers.register("hundred_minion2") { npc, target ->
            val close = NpcAttackChoosers.meleeReach(npc, target)
            if (FlambeedRules.casts(close) { random.of(it) }) spell else NpcAttackChoice.Melee
        }
        onNpcQueue(RfdFinaleNpcs.flambeed, queues.death) { deaths.die(this, FlambeedRules.drop, FlambeedRules.DROP_COUNT) }
        onEvent<NpcAttackHitEvent> {
            if (npc.type.id == RfdFinaleNpcs.flambeed.id && !target.wearsIceGloves()) weapons.knockOut(target)
        }
    }

    private fun Player.wearsIceGloves(): Boolean {
        val gloves = worn[Wearpos.Hands.slot] ?: return false
        return FlambeedObjs.ice_gloves.any { it.id == gloves.id }
    }
}

/**
 * The weapon Flambeed knocks out of a player's hand: into the inventory or, when that is full, onto the
 * floor for its owner only. Nothing is lost: a weapon still on the arena's floor is given back when its
 * owner leaves, dies or logs out ([giveBack]). What the floor can't hold as it was (charges, a stack)
 * goes to the bank instead. Authored (not Wiki): the giving back and the bank.
 */
@Singleton
class KnockedWeapons
@Inject
constructor(
    private val unequipOp: WornUnequipOp,
    private val objRepo: ObjRepository,
    private val objTypes: ObjTypeList,
    private val invTypes: InvTypeList,
    private val eventBus: EventBus,
) {
    private class Dropped(val item: InvObj, val obj: Obj)

    // transient: emptied by giveBack before the player's save at logout.
    private val onFloor = HashMap<Int, MutableList<Dropped>>()

    private fun bankOf(player: Player): Inventory = player.invMap.getOrPut(invTypes[invs.bank])

    fun knockOut(player: Player) {
        val weapon = player.worn[HAND] ?: return
        if (unequipOp.unequip(player, HAND, player.worn, player.inv) is WornUnequipResult.Success) {
            player.mes("The heat makes you let go of your weapon.")
            return
        }
        val type = objTypes[weapon]
        if (weapon.vars != 0 || weapon.count != 1 || type.stackable) {
            if (unequipOp.unequip(player, HAND, player.worn, bankOf(player)) is WornUnequipResult.Success) {
                player.mes("The heat makes you let go of your weapon. It has been sent to your bank.")
            }
            return
        }
        if (player.invDel(player.worn, weapon.id, 1, slot = HAND).failure) return
        WornUnequipOp.notifyWornUnequip(player, Wearpos.RightHand, type, eventBus)
        val dropped = Obj.fromOwner(player, player.coords, weapon)
        check(objRepo.add(dropped, FLOOR_TICKS, reveal = FLOOR_TICKS * 2)) { "couldn't drop $weapon" }
        onFloor.getOrPut(player.uid.packed) { mutableListOf() } += Dropped(weapon, dropped)
        player.mes("The heat makes you drop your weapon.")
    }

    /** Everything of [player]'s still on the floor: to the inventory, else the bank, else by the portal. */
    fun giveBack(player: Player) {
        for (dropped in onFloor.remove(player.uid.packed).orEmpty()) {
            val obj = dropped.obj
            // Picked up already. (The same item dropped again by hand is a new one.)
            if (objRepo.findAll(obj.coords).none { it === obj }) continue
            objRepo.del(obj)
            val kept =
                player.invAdd(player.inv, obj.type, 1).success || player.invAdd(bankOf(player), obj.type, 1).success
            if (!kept) {
                val moved = Obj.fromOwner(player, RfdFinale.CASTLE_SIDE, dropped.item)
                objRepo.add(moved, FLOOR_TICKS, reveal = FLOOR_TICKS * 2)
            }
        }
    }

    private companion object {
        val HAND = Wearpos.RightHand.slot

        /** A day, so no fight outlasts it; never shown to anyone else. */
        const val FLOOR_TICKS = 144_000
    }
}

internal object FlambeedObjs : ObjReferences() {
    /** The smiths gloves (i) work as ice gloves. */
    val ice_gloves = listOf(find("ice_gloves"), find("smithing_uniform_gloves_ice"))
}
