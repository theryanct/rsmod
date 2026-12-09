package org.rsmod.content.minigames.wintertodt

import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences

internal object WintLocs : LocReferences() {
    val brazier = find("wint_brazier")
    val brazier_broken = find("wint_brazier_broken")
    val brazier_lit = find("wint_brazier_lit")
    val roots = find("wint_roots")
    val herb_roots = find("wint_herb_roots")
    val door = find("wint_door")
    val reward_cart = find("wint_reward_pile")
    val chest_axe = find("wint_chest_axe")
    val chest_hammer = find("wint_chest_hammer")
    val chest_knife = find("wint_chest_knife")
    val chest_tinderbox = find("wint_chest_tinderbox")
    val chest_vial = find("wint_chest_vial")
}

internal object WintNpcs : NpcReferences() {
    val pyromancer = find("wint_wizard")
    val pyromancer_down = find("wint_wizard_down")
    val brewma = find("wint_brewma")
}

internal object WintObjs : ObjReferences() {
    val root = find("wint_bruma_root")
    val kindling = find("wint_bruma_kindling")
    val unf = find("wint_vial")
    val herb = find("wint_herb")
    val potion4 = find("wint_potion4")
    val potion3 = find("wint_potion3")
    val potion2 = find("wint_potion2")
    val potion1 = find("wint_potion1")
    val torch = find("wint_torch")
    val torch_offhand = find("wint_torch_offhand")
    val bronze_axe = find("bronze_axe")
    val hammer = find("hammer")
    val knife = find("knife")
    val fletching_knife = find("fletching_knife")
    val tinderbox = find("tinderbox")
    val phoenix = find("phoenixpet")
    val dragon_axe = find("dragon_axe")
    val tome = find("tome_of_fire_uncharged")
    val warm_gloves = find("pyromancer_gloves")
    val pyro_garb = find("pyromancer_top")
    val pyro_hood = find("pyromancer_hood")
    val pyro_robe = find("pyromancer_bottom")
    val pyro_boots = find("pyromancer_boots")
    val burnt_page = find("wint_burnt_page")
    val magic_seed = find("magic_tree_seed")
    val torstol_seed = find("torstol_seed")

    /** Doses, full first: drinking or healing with one steps it down a slot. */
    val potions by lazy { listOf(potion4, potion3, potion2, potion1) }
}

/** Public: the integration tests read warmth and the reward pool. */
public object WintVarBits : VarBitReferences() {
    val warmth = find("wint_warmth")
    val reward_pool = find("wint_reward_pool")
    val respawn_delay = find("wint_transmit_respawndelay")
}

internal object WintVarps : VarpReferences() {
    val kills = find("total_wintertodt_kills")
}

internal object WintInterfaces : InterfaceReferences() {
    val status = find("wint_status")
}

internal object WintComponents : ComponentReferences() {
    val energy_title = find("wint_status:energy_title")
}

internal object WintSpotanims : SpotanimReferences() {
    val area_warning = find("wint_area_attack_spot")
    val area_impact = find("wint_area_attack_impact")
}

internal object WintTimers : TimerReferences() {
    /** Custom (skilling range 65650): the per-player game clock while in the prison. */
    val tick = find("wint_tick")
}

internal object WintQueues : QueueReferences() {
    /** Custom (skilling range 65555-65557): chopping, fletching and feeding repeats. */
    val chop = find("wint_chop")
    val fletch = find("wint_fletch")
    val feed = find("wint_feed")
}
