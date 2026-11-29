package org.rsmod.content.other.pets

import jakarta.inject.Inject
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.player.events.CollectionLogObtained
import org.rsmod.api.player.events.StatAdvanced
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.isHeldOpBound
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpHeld5
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc2
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onOpNpc5
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerQueueWithArgs
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.stat.StatType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Pets (OSRS Wiki "Pet"; rolled pets in `pets.tsv` from tools/pets/pets.py):
 * - Followers: "Drop" a pet item to let it out (one at a time); it follows its owner (the npc
 *   PlayerFollow mode, which also teleports it along). "Pick-up" puts it back in the inventory.
 *   The active pet is saved and comes back at login; it leaves at logout.
 * - Every pet item the cache has (`pet_forms.tsv`: the enum 985 pets, their obj param 446 form
 *   enums such as rock golem ores or rift guardian runes, and the kittens/cats) is its own follower
 *   form: Drop lets out that form's npc and Pick-up returns that form's item. "Metamorphosis" on a
 *   follower whose npc has the op cycles to the next metamorph form of its family (file order).
 * - Skilling pets roll on every xp gain in their skill ([StatAdvanced]): 1/(base - 25 x level)
 *   per typical action (base level, capped at 99), scaled by the xp of the gain.
 * - Boss pets roll on the hero's kill of the boss ([NpcKilledEvent]) at the Wiki rate.
 * - Getting one: no pet out -> "You have a funny feeling like you're being followed." (it
 *   follows); else into the inventory ("...something weird sneaking into your backpack."); a pet
 *   you already own (any form out, carried, banked or worn) gives "...you would have been
 *   followed..." instead. Lost pets can simply be obtained again (no insurance). Every pet
 *   obtained is recorded in the collection log ([CollectionLogObtained]).
 * Not included: metamorphosis unlock items, Probita, the 200M xp bonus, per-activity skilling
 * rates, kitten growth/feeding.
 */
class Pets
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val npcRepo: NpcRepository,
    private val random: GameRandom,
    private val eventBus: EventBus,
) : PluginScript() {
    /** Active follower per player uid. */
    private val followers = HashMap<Int, Npc>()

    private val formsByItem by lazy { PetForms.forms.associateBy { PetFormObjs.byName.getValue(it.item).id } }
    private val formsByNpc by lazy { PetForms.forms.associateBy { PetFormNpcs.byName.getValue(it.npc).id } }
    private val bossPets by lazy {
        PetData.pets.filter { it.boss }.flatMap { pet -> pet.bosses.map { PetNpcs.byName.getValue(it).id to pet } }.toMap()
    }

    override fun ScriptContext.startup() {
        for (form in PetForms.forms) {
            val item = PetFormObjs.byName.getValue(form.item)
            if (!isHeldOpBound(item, 5)) onOpHeld5(item) { letOut(form, item) }
            val follower = PetFormNpcs.byName.getValue(form.npc)
            val ops = npcTypes[follower].op
            val pickUpOp = ops.indexOfFirst { it.equals("Pick-up", ignoreCase = true) } + 1
            bindNpcOp(follower, pickUpOp) { pickUp(it) }
            if (form.metamorph) {
                val morphOp = ops.indexOfFirst { it?.startsWith("Metamorph", ignoreCase = true) == true } + 1
                bindNpcOp(follower, morphOp) { metamorph(it) }
            }
        }
        onEvent<StatAdvanced> { rollSkillPet(player, stat, xp) }
        onEvent<NpcKilledEvent> { bossPets[npc.id]?.let { roll(hero, it, it.rate.toDouble()) } }
        onPlayerQueueWithArgs<String>(PetQueues.award) { award(it.args) }
        onPlayerLogin { restoreFollower(player) }
        onPlayerLogout { removeFollower(player) }
    }

    /** Binds [action] to npc op [op] of [follower] unless another script (a quest) already has. */
    private fun ScriptContext.bindNpcOp(
        follower: NpcType,
        op: Int,
        action: suspend ProtectedAccess.(Npc) -> Unit,
    ) {
        if (op !in 1..5 || isNpcOpBound(follower, op)) return
        when (op) {
            1 -> onOpNpc1(follower) { action(it.npc) }
            2 -> onOpNpc2(follower) { action(it.npc) }
            3 -> onOpNpc3(follower) { action(it.npc) }
            4 -> onOpNpc4(follower) { action(it.npc) }
            else -> onOpNpc5(follower) { action(it.npc) }
        }
    }

    /* Rolls */

    private fun rollSkillPet(player: Player, stat: StatType, xp: Double) {
        val pet = PetData.skillPets[stat.internalName ?: return] ?: return
        val level = minOf(player.statBase(stat), MAX_LEVEL)
        val perAction = (pet.base - SKILL_LEVEL_FACTOR * level).coerceAtLeast(1)
        // A gain of `xp` counts as xp / actionXp typical actions.
        val odds = perAction * pet.actionXp / xp
        roll(player, pet, odds)
    }

    private fun roll(player: Player, pet: PetData.Pet, odds: Double) {
        val chance = if (odds <= 1.0) 0 else random.of(odds.toInt().coerceAtLeast(1))
        if (chance != 0) return
        player.queue(PetQueues.award, 1, pet.key)
    }

    /* Awarding */

    private fun ProtectedAccess.award(key: String) {
        val pet = PetData.byKey[key] ?: return
        val item = PetObjs.byName.getValue(pet.item)
        val form = formsByItem[item.id] ?: return
        markObtained(player, pet)
        eventBus.publish(CollectionLogObtained(player, item.id, 1))
        if (owns(form)) {
            mes("You have a funny feeling like you would have been followed...")
            return
        }
        if (followers[player.uid.packed] == null) {
            spawnFollower(player, form, player.coords)
            setActive(player, form)
            mes("You have a funny feeling like you're being followed.")
        } else if (!inv.isFull()) {
            invAdd(inv, item)
            mes("You feel something weird sneaking into your backpack.")
        } else {
            mes("You have a funny feeling like you would have been followed...")
        }
    }

    /** Any form of [form]'s family out, carried, banked or worn. */
    private fun ProtectedAccess.owns(form: PetForms.Form): Boolean {
        val out = followers[player.uid.packed]?.let { formsByNpc[it.id] }
        if (out != null && out.family == form.family) return true
        for (other in PetForms.byFamily.getValue(form.family)) {
            val item = PetFormObjs.byName.getValue(other.item)
            if (invTotal(inv, item) > 0 || invTotal(bank, item) > 0 || item in player.worn) return true
        }
        return false
    }

    private fun markObtained(player: Player, pet: PetData.Pet) {
        val index = PetData.pets.indexOf(pet)
        val varp = PetVarps.obtained[index / 31]
        val bit = 1 shl (index % 31)
        VarPlayerIntMapSetter.set(player, varp, player.vars[varp] or bit)
    }

    /* Followers */

    private fun ProtectedAccess.letOut(form: PetForms.Form, item: ObjType) {
        if (followers[player.uid.packed] != null) {
            mes("You already have a follower.")
            return
        }
        invDel(inv, item, 1)
        spawnFollower(player, form, player.coords)
        setActive(player, form)
    }

    private fun ProtectedAccess.pickUp(npc: Npc) {
        val owned = followers[player.uid.packed]
        if (owned !== npc) {
            mes("This is not your pet.")
            return
        }
        val form = formsByNpc[npc.id] ?: return
        if (inv.isFull()) {
            mes("You don't have enough inventory space.")
            return
        }
        removeFollower(player)
        setActive(player, null)
        invAdd(inv, PetFormObjs.byName.getValue(form.item))
        mes("You pick up your pet.")
    }

    /** Swaps the follower for the next metamorph form of its family, wrapping round. */
    private fun ProtectedAccess.metamorph(npc: Npc) {
        if (followers[player.uid.packed] !== npc) {
            mes("This is not your pet.")
            return
        }
        val form = formsByNpc[npc.id] ?: return
        val cycle = PetForms.byFamily.getValue(form.family).filter { it.metamorph }
        val index = cycle.indexOf(form)
        if (cycle.size < 2 || index < 0) return
        val next = cycle[(index + 1) % cycle.size]
        val at = npc.coords
        removeFollower(player)
        spawnFollower(player, next, at)
        setActive(player, next)
    }

    private fun spawnFollower(player: Player, form: PetForms.Form, at: CoordGrid) {
        val type = npcTypes[PetFormNpcs.byName.getValue(form.npc)]
        val npc = Npc(type, at)
        npcRepo.add(npc, FOLLOWER_LIFETIME)
        npc.resetMovement()
        npc.mode = NpcMode.PlayerFollow
        npc.facePlayer(player)
        followers[player.uid.packed] = npc
    }

    private fun removeFollower(player: Player) {
        val npc = followers.remove(player.uid.packed) ?: return
        npcRepo.del(npc, Int.MAX_VALUE)
    }

    /** The saved form ([PetVarps.activeForm]), else a save from before forms ([PetVarps.active]). */
    private fun restoreFollower(player: Player) {
        if (followers[player.uid.packed] != null) return
        val saved = PetForms.forms.getOrNull(player.vars[PetVarps.activeForm] - 1)
        val legacy =
            PetData.pets.getOrNull(player.vars[PetVarps.active] - 1)?.let {
                formsByItem[PetObjs.byName.getValue(it.item).id]
            }
        val form = saved ?: legacy ?: return
        spawnFollower(player, form, player.coords)
    }

    /** Every path that lets out, changes or puts away a follower saves through here. */
    private fun setActive(player: Player, form: PetForms.Form?) {
        val formValue = if (form == null) 0 else PetForms.forms.indexOf(form) + 1
        val pet = form?.let { PetData.byItem[it.item] ?: PetData.byItem[it.family] }
        val petValue = if (pet == null) 0 else PetData.pets.indexOf(pet) + 1
        VarPlayerIntMapSetter.set(player, PetVarps.activeForm, formValue)
        VarPlayerIntMapSetter.set(player, PetVarps.active, petValue)
    }

    private companion object {
        const val MAX_LEVEL = 99
        const val SKILL_LEVEL_FACTOR = 25
        /** Not Int.MAX_VALUE: that marks an npc as a respawning map spawn. */
        const val FOLLOWER_LIFETIME = Int.MAX_VALUE - 1
    }
}

internal object PetData {
    class Pet(
        val key: String,
        val item: String,
        val npc: String,
        val boss: Boolean,
        val stat: String?,
        val base: Int,
        val actionXp: Double,
        val rate: Int,
        val bosses: List<String>,
    )

    /** pets.tsv order is the saved index (active pet, obtained bits): append only. */
    val pets: List<Pet> by lazy {
        val input =
            PetData::class.java.getResourceAsStream("pets.tsv") ?: error("Pets resource not found: pets.tsv")
        input.bufferedReader().use { it.readLines() }
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.split('\t') }
            .map { p ->
                if (p[0] == "skill") {
                    Pet(p[1], p[2], p[3], false, p[4], p[5].toInt(), p[6].toDouble(), 0, emptyList())
                } else {
                    Pet(p[1], p[2], p[3], true, null, 0, 0.0, p[4].toInt(), p[5].split(','))
                }
            }
    }

    val byKey: Map<String, Pet> by lazy { pets.associateBy { it.key } }

    /** Rolled pet by its item's internal name. */
    val byItem: Map<String, Pet> by lazy { pets.associateBy { it.item } }

    /** Skilling pet by stat internal name (e.g. "fishing"). */
    val skillPets: Map<String, Pet> by lazy { pets.filter { !it.boss }.associateBy { it.stat!! } }
}

/** Every pet item form and its follower npc (`pet_forms.tsv`, generated from the cache). */
internal object PetForms {
    class Form(val item: String, val npc: String, val family: String, val metamorph: Boolean)

    /** pet_forms.tsv order is the saved index ([PetVarps.activeForm]): append only. */
    val forms: List<Form> by lazy {
        val input =
            PetForms::class.java.getResourceAsStream("pet_forms.tsv")
                ?: error("Pets resource not found: pet_forms.tsv")
        input.bufferedReader().use { it.readLines() }
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.split('\t') }
            .map { p -> Form(p[0], p[1], p[2], p[3] == "1") }
    }

    /** Forms by family (the family's first form's item), in file order. */
    val byFamily: Map<String, List<Form>> by lazy { forms.groupBy { it.family } }
}

internal object PetFormObjs : ObjReferences() {
    val byName: Map<String, ObjType> = PetForms.forms.map { it.item }.distinct().associateWith { find(it) }
}

internal object PetFormNpcs : NpcReferences() {
    val byName: Map<String, NpcType> = PetForms.forms.map { it.npc }.distinct().associateWith { find(it) }
}

internal object PetObjs : ObjReferences() {
    val byName: Map<String, ObjType> = PetData.pets.map { it.item }.distinct().associateWith { find(it) }
}

internal object PetNpcs : NpcReferences() {
    val byName: Map<String, NpcType> =
        PetData.pets.flatMap { listOf(it.npc) + it.bosses }.distinct().associateWith { find(it) }
}

internal object PetQueues : QueueReferences() {
    /** Custom queue (65505, skilling range): award a pet outside the xp/kill event. */
    val award = find("pets_award")
}

/** Saved per character (skilling symbol range 65674-65676, 65679). */
internal object PetVarpBuilds : VarpBuilder() {
    init {
        build("pets_active")
        build("pets_obtained_1")
        build("pets_obtained_2")
        build("pets_active_form")
    }
}

internal object PetVarps : VarpReferences() {
    /** Index + 1 in [PetData.pets] of the pet following the player (0 = none). */
    val active = find("pets_active")
    /** Index + 1 in [PetForms.forms] of the follower's form (0 = none); preferred over [active]. */
    val activeForm = find("pets_active_form")
    /** 31 obtained flags per varp, in [PetData.pets] order. */
    val obtained = listOf(find("pets_obtained_1"), find("pets_obtained_2"))
}
