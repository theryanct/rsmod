package org.rsmod.content.other.pets

import jakarta.inject.Inject
import org.rsmod.api.config.refs.mesanims
import org.rsmod.api.death.BossRewards
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.queueDeath
import org.rsmod.api.player.events.CollectionLogObtained
import org.rsmod.api.player.events.StatAdvanced
import org.rsmod.api.player.events.interact.NpcUDefaultEvents
import org.rsmod.api.player.features.FollowerRegistry
import org.rsmod.api.player.features.bossDropMultiplier
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.isHeldOpBound
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.player.ui.IfModalButton
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onIfModalButton
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.script.onOpHeld2
import org.rsmod.api.script.onOpHeld3
import org.rsmod.api.script.onOpHeld4
import org.rsmod.api.script.onOpHeld5
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc2
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onOpNpc5
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerQueueWithArgs
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.shops.ShopBoughtEvent
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.type.enums.EnumTypeList
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.stat.StatType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The player's follower key: [Player.userId] (kept across a relog onto another slot), or, where it
 * was never set (engine test scopes publish login without one), a negative slot-uid stand-in.
 */
val Player.petKey: Long
    get() = runCatching { userId }.getOrElse { -1L - uid.packed }

/**
 * Pets (OSRS Wiki "Pet"; rolled pets in `pets.tsv` from tools/pets/pets.py):
 * - Followers: "Drop" a pet item to let it out (one at a time); it follows its owner (the npc
 *   PlayerFollow mode, which also teleports it along). "Pick-up" puts it back in the inventory.
 *   The active pet is saved and comes back at login; it leaves at logout.
 * - Every pet item the cache has (`pet_forms.tsv`: the enum 985 pets, their obj param 446 form
 *   enums such as rock golem ores or rift guardian runes, the kittens/cats, the dogs and puppies
 *   and the toy cat: every cache follower npc with a Pick-up op and a held item) is its own
 *   follower form: Drop (or Release, when the item has no Drop) lets out that form's npc and
 *   Pick-up returns that form's item. "Metamorphosis" on a follower whose npc has the op cycles to
 *   the next metamorph form of its family (file order).
 * - Kittens ([KittenCare], OSRS Wiki "Kitten"): grow into a cat after 3 hours out; hungry /
 *   wanting attention warnings, then run away if neglected; Use fish / milk / a ball of wool on
 *   them; Talk-to, Chase, Interact (Stroke, Chase Vermin, Guess age, Shoo away). Cats: Talk-to,
 *   Chase, Interact (Stroke, Chase Vermin, Shoo away). Overgrown/lazy/wily cats: Talk-to.
 * - Skilling pets roll on every xp gain in their skill ([StatAdvanced]): 1/(base - 25 x level)
 *   per typical action (base level, capped at 99), scaled by the xp of the gain.
 * - Boss pets roll on the hero's kill of the boss ([NpcKilledEvent]) at the Wiki rate.
 * - Getting one: no pet out -> "You have a funny feeling like you're being followed." (it
 *   follows); else into the inventory ("...something weird sneaking into your backpack."); a pet
 *   you already own (any form out, carried, banked or worn) gives "...you would have been
 *   followed..." instead. Lost pets can simply be obtained again. Every pet obtained is recorded
 *   in the collection log ([CollectionLogObtained]).
 * - Probita's Pet Insurance list ([PetInsurance]): every found pet is insured; the list shows
 *   which are reclaimable (Reclaim + Confirm gives the item back, free) and where the others are.
 * Not included: metamorphosis unlock items, the 200M xp bonus, per-activity
 * skilling rates; cat to overgrown cat growth (the Wiki gives only "five to six hours"), wily/lazy cat
 * chasing, hell-rats / hellcat milk revert (needs the original colour), catspeak dialogue, the
 * growth pause during dialogue, puppy growth and the dogs' Dig / Pet ops. The broav (While Guthix
 * Sleeps) is a cache follower, but on the Wiki it stands still when dropped: not a follower here.
 */
class Pets
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val npcRepo: NpcRepository,
    private val random: GameRandom,
    private val eventBus: EventBus,
    private val registry: FollowerRegistry,
    private val enumTypes: EnumTypeList,
) : PluginScript() {
    /** Active follower per player [Player.userId] (survives a relog onto another slot; uid does not). */
    private val followers = HashMap<Long, Npc>()
    /** Kitten care timer fires since the kitten came out, per player [petKey] (growth sub-cycle). */
    private val kittenFires = HashMap<Long, Int>()

    private val formsByItem by lazy { PetForms.forms.associateBy { PetFormObjs.byName.getValue(it.item).id } }
    private val formsByNpc by lazy { PetForms.forms.associateBy { PetFormNpcs.byName.getValue(it.npc).id } }
    private val formsByItemName by lazy { PetForms.forms.associateBy { it.item } }
    private val bossPets by lazy {
        PetData.pets.filter { it.boss }.flatMap { pet -> pet.bosses.map { PetNpcs.byName.getValue(it).id to pet } }.toMap()
    }

    /** Per-boss rate overrides (`npc:rate` in pets.tsv): Chaos Fanatic's chaos elemental pet is 1/1000. */
    private val bossRates by lazy {
        PetData.pets.filter { it.boss }.flatMap { pet -> pet.bossRates.map { (n, r) -> PetNpcs.byName.getValue(n).id to r } }.toMap()
    }

    override fun ScriptContext.startup() {
        PetHooks.followerLookup = { followers[it.petKey] }
        PetHooks.catKindLookup = { p -> followers[p.petKey]?.let { formsByNpc[it.id] }?.let { PetForms.catKind(it) } }
        PetHooks.formLookup = { p -> followers[p.petKey]?.let { formsByNpc[it.id] } }
        PetHooks.growLookup = { p, cycles -> growKitten(p, cycles) }
        PetHooks.insuranceLookup = { it.insuranceArgs() }
        onIfModalButton(PetInsuranceComponents.pets) { selectReclaim(it) }
        onIfModalButton(PetInsuranceComponents.confirm_click) { confirmReclaim(it) }
        for (form in PetForms.forms) {
            val item = PetFormObjs.byName.getValue(form.item)
            bindHeldOp(item, PetForms.letOutOp(objTypes[item].iop)) { letOut(form, item) }
            val follower = PetFormNpcs.byName.getValue(form.npc)
            val ops = npcTypes[follower].op
            bindNpcOp(follower, ops.opIndex("Pick-up")) { pickUp(it) }
            if (form.metamorph) {
                val morphOp = ops.indexOfFirst { it?.startsWith("Metamorph", ignoreCase = true) == true } + 1
                bindNpcOp(follower, morphOp) { metamorph(it) }
            }
            val cat = PetForms.catKind(form) ?: continue
            bindNpcOp(follower, ops.opIndex("Talk-to")) { talkCat(it) }
            if (cat == PetForms.CatKind.Other) continue
            bindNpcOp(follower, ops.opIndex("Chase")) { chaseVermin(it) }
            bindNpcOp(follower, ops.opIndex("Interact")) { interactCat(it) }
            if (!eventBus.contains(NpcUDefaultEvents.OpType::class.java, follower.id.toLong())) {
                onOpNpcU(follower) { useOnCat(it.npc, it.objType, it.invSlot) }
            }
        }
        // World animals' "Pet" op ([PettableNpcs]: Wiki-quoted results only).
        for (petting in PettableNpcs.all) {
            val type = PettableNpcTypes.byName.getValue(petting.npc)
            bindNpcOp(type, npcTypes[type].op.opIndex("Pet")) { npc -> with(PettableNpcs) { pet(npc, petting) } }
        }
        onPlayerSoftTimer(KittenTimers.care) { kittenTick(player) }
        onEvent<StatAdvanced> { rollSkillPet(player, stat, xp) }
        onEvent<NpcKilledEvent> {
            if (!BossRewards.eligible(npc)) return@onEvent
            bossPets[npc.id]?.let { rollBoss(hero, it, bossRates[npc.id] ?: it.rate) }
        }
        onPlayerQueueWithArgs<String>(PetQueues.award) { award(it.args) }
        // A pet bought from a free reward shop (minigames not playable here: BA, Soul Wars, the
        // Fight Cave...) counts as owned; the collection log records the purchase itself.
        onEvent<ShopBoughtEvent> { obj.internalName?.let(PetData.byItem::get)?.let { markObtained(player, it) } }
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

    /** Binds held op [op] of [item] unless another script already has. */
    private fun ScriptContext.bindHeldOp(
        item: ObjType,
        op: Int,
        action: suspend ProtectedAccess.() -> Unit,
    ) {
        if (op !in 1..5 || isHeldOpBound(item, op)) return
        when (op) {
            1 -> onOpHeld1(item) { action() }
            2 -> onOpHeld2(item) { action() }
            3 -> onOpHeld3(item) { action() }
            4 -> onOpHeld4(item) { action() }
            else -> onOpHeld5(item) { action() }
        }
    }

    private fun Array<String?>.opIndex(label: String): Int =
        indexOfFirst { it.equals(label, ignoreCase = true) } + 1

    /* Rolls */

    private fun rollSkillPet(player: Player, stat: StatType, xp: Double) {
        val pet = PetData.skillPets[stat.internalName ?: return] ?: return
        val level = minOf(player.statBase(stat), MAX_LEVEL)
        val perAction = (pet.base - SKILL_LEVEL_FACTOR * level).coerceAtLeast(1)
        // A gain of `xp` counts as xp / actionXp typical actions.
        val odds = perAction * pet.actionXp / xp
        roll(player, pet, odds)
    }

    /**
     * Ryan 2026-12-06: a boss pet honours the boss drop multiplier (::features): one roll per
     * multiple, stopping at the first hit, so at most one pet per kill.
     */
    private fun rollBoss(player: Player, pet: PetData.Pet, rate: Int) {
        val odds = rate.coerceAtLeast(1)
        if (PetRolls.anyHit(player.bossDropMultiplier) { odds <= 1 || random.of(odds) == 0 }) {
            player.queue(PetQueues.award, 1, pet.key)
        }
    }

    private fun roll(player: Player, pet: PetData.Pet, odds: Double) {
        val chance = if (odds <= 1.0) 0 else random.of(odds.toInt().coerceAtLeast(1))
        if (chance != 0) return
        player.queue(PetQueues.award, 1, pet.key)
    }

    /* Awarding */

    private suspend fun ProtectedAccess.award(key: String) {
        if (key.startsWith(KITTEN_EVENT)) {
            kittenEvent(key.removePrefix(KITTEN_EVENT))
            return
        }
        val pet = PetData.byKey[key] ?: return
        val item = PetObjs.byName.getValue(pet.item)
        val form = formsByItem[item.id] ?: return
        markObtained(player, pet)
        eventBus.publish(CollectionLogObtained(player, item.id, 1))
        if (owns(form)) {
            mes("You have a funny feeling like you would have been followed...")
            return
        }
        if (followers[player.petKey] == null) {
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
        val out = followers[player.petKey]?.let { formsByNpc[it.id] }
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

    /* Pet insurance (Probita) */

    private val familyByObj by lazy {
        PetForms.forms.associate { PetFormObjs.byName.getValue(it.item).id to it.family }
    }

    /** The cs2's pet list (enum 985): key (its bit) -> the key's pet obj id. */
    private val insuredObjs: Map<Int, Int> by lazy {
        val map = enumTypes[PetInsurance.PET_LIST_ENUM]?.primitiveMap ?: return@lazy emptyMap()
        map.entries.mapNotNull { (key, obj) -> if (key is Int && obj is Int) key to obj else null }.toMap()
    }

    /** The cs2's pet list (enum 985): key (its bit) -> the family of the key's pet obj. */
    private val insuredKeys: List<Pair<Int, String>> by lazy {
        insuredObjs.mapNotNull { (key, obj) -> familyByObj[obj]?.let { key to it } }
    }

    /** [key]'s family when its pet is insured (found) and not had, else null. */
    private fun ProtectedAccess.reclaimable(key: Int): String? {
        val family = insuredKeys.firstOrNull { it.first == key }?.second ?: return null
        if (family !in foundFamilies(player)) return null
        if (insuranceLocation(family) != null) return null
        return family
    }

    /** "Reclaim" on a Reclaimable row: remember the pick ([PetInsurance]). */
    private fun ProtectedAccess.selectReclaim(button: IfModalButton) {
        if (button.op != IfButtonOp.Op1) return
        val key = PetInsurance.rowKey(button.comsub) ?: return
        if (reclaimable(key) == null) return
        vars[PetInsuranceVarBits.reclaim] = key + 1
    }

    /** "Confirm": the picked pet's item into the inventory (free), then the list again. */
    private fun ProtectedAccess.confirmReclaim(button: IfModalButton) {
        if (button.op != IfButtonOp.Op1) return
        val key = vars[PetInsuranceVarBits.reclaim] - 1
        if (key < 0) return
        val obj = insuredObjs[key]?.let { objTypes.types[it] }
        if (obj == null || reclaimable(key) == null) {
            vars[PetInsuranceVarBits.reclaim] = 0
            PetInsurance.refresh(this)
            return
        }
        if (inv.isFull()) {
            mes("You don't have enough inventory space.")
            return
        }
        invAdd(inv, obj)
        vars[PetInsuranceVarBits.reclaim] = 0
        PetInsurance.refresh(this)
    }

    /**
     * Families of every pet [player] has found: its collection log (any form logged) and the
     * pets-found varps ([PetVarps.obtained]). Every found pet is insured (Probita).
     */
    private fun foundFamilies(player: Player): Set<String> {
        val found = HashSet<String>()
        for ((obj, count) in player.collectionLog.obtained) {
            if (count > 0) familyByObj[obj]?.let(found::add)
        }
        for ((index, pet) in PetData.pets.withIndex()) {
            val varp = PetVarps.obtained.getOrNull(index / 31) ?: continue
            if ((player.vars[varp] ushr (index % 31)) and 1 == 0) continue
            formsByItemName[pet.item]?.family?.let(found::add)
        }
        return found
    }

    /**
     * Where [family] is (enum 169: 1 Bank, 2 Inventory, 3 Follower), or null when the player
     * doesn't have it. Authored (not Wiki): a pet only worn counts as had, at location 0
     * ("Somewhere", the enum's default). Authored order when it is in more than one place:
     * follower, then inventory, then bank. No menagerie (4): the POH menagerie shows every found
     * pet, it doesn't hold them. Death piles / gravestones aren't counted as had: PlayerDeath
     * doesn't drop items yet (PlayerDeath.kt "TODO: Drop death invs"); revisit when it does.
     */
    private fun ProtectedAccess.insuranceLocation(family: String): Int? {
        val out = followers[player.petKey]?.let { formsByNpc[it.id] }
        if (out != null && out.family == family) return PetInsurance.LOCATION_FOLLOWER
        val items = PetForms.byFamily.getValue(family).map { PetFormObjs.byName.getValue(it.item) }
        return when {
            items.any { invTotal(inv, it) > 0 } -> PetInsurance.LOCATION_INVENTORY
            items.any { invTotal(bank, it) > 0 } -> PetInsurance.LOCATION_BANK
            items.any { it in player.worn } -> PetInsurance.LOCATION_SOMEWHERE
            else -> null
        }
    }

    /** The 15 int args of cs2 pet_insurance_init ([PetInsurance]). */
    private fun ProtectedAccess.insuranceArgs(): List<Int> {
        val found = foundFamilies(player)
        val args = IntArray(PetInsurance.ARG_COUNT)
        for ((key, family) in insuredKeys) {
            if (family !in found) continue
            val word = PetInsurance.word(key)
            val bit = 1 shl PetInsurance.bit(key)
            args[PetInsurance.INSURED_ARG + word] = args[PetInsurance.INSURED_ARG + word] or bit
            val location = insuranceLocation(family) ?: continue
            args[PetInsurance.OWNED_ARG + word] = args[PetInsurance.OWNED_ARG + word] or bit
            val slot = PetInsurance.LOCATION_ARG + key / PetInsurance.LOCATIONS_PER_ARG
            val shift = (key % PetInsurance.LOCATIONS_PER_ARG) * PetInsurance.LOCATION_BITS
            args[slot] = args[slot] or (location shl shift)
        }
        return args.toList()
    }

    /* Followers */

    private fun ProtectedAccess.letOut(form: PetForms.Form, item: ObjType) {
        if (followers[player.petKey] != null) {
            mes("You already have a follower.")
            return
        }
        invDel(inv, item, 1)
        spawnFollower(player, form, player.coords)
        setActive(player, form)
        startKittenCare(player, form)
    }

    private fun ProtectedAccess.pickUp(npc: Npc) {
        val owned = followers[player.petKey]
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
        player.clearSoftTimer(KittenTimers.care)
        invAdd(inv, PetFormObjs.byName.getValue(form.item))
        mes("You pick up your pet.")
    }

    /** Swaps the follower for the next metamorph form of its family, wrapping round. */
    private fun ProtectedAccess.metamorph(npc: Npc) {
        if (followers[player.petKey] !== npc) {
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
        followers[player.petKey] = npc
        registry.register(player, npc) { respawnFollower(it, form) }
    }

    private fun removeFollower(player: Player) {
        kittenFires.remove(player.petKey)
        val npc = followers.remove(player.petKey) ?: return
        registry.unregister(player, npc)
        if (npc.isSlotAssigned) npcRepo.del(npc, Int.MAX_VALUE)
    }

    /**
     * Call follower on a pet that left the world: the same form comes back next to [player]
     * (kitten care keeps going). Null when the player has since put it away or changed it.
     */
    private fun respawnFollower(player: Player, form: PetForms.Form): Npc? {
        val old = followers[player.petKey] ?: return null
        if (old.isSlotAssigned || old.id != PetFormNpcs.byName.getValue(form.npc).id) return null
        followers.remove(player.petKey)
        spawnFollower(player, form, player.coords)
        return followers[player.petKey]
    }

    /** The saved form ([PetVarps.activeForm]), else a save from before forms ([PetVarps.active]). */
    private fun restoreFollower(player: Player) {
        if (followers[player.petKey] != null) return
        val saved = PetForms.forms.getOrNull(player.vars[PetVarps.activeForm] - 1)
        val legacy =
            PetData.pets.getOrNull(player.vars[PetVarps.active] - 1)?.let {
                formsByItem[PetObjs.byName.getValue(it.item).id]
            }
        val form = saved ?: legacy ?: return
        spawnFollower(player, form, player.coords)
        startKittenCare(player, form)
    }

    /** Every path that lets out, changes or puts away a follower saves through here. */
    private fun setActive(player: Player, form: PetForms.Form?) {
        val formValue = if (form == null) 0 else PetForms.forms.indexOf(form) + 1
        val pet = form?.let { PetData.byItem[it.item] ?: PetData.byItem[it.family] }
        val petValue = if (pet == null) 0 else PetData.pets.indexOf(pet) + 1
        VarPlayerIntMapSetter.set(player, PetVarps.activeForm, formValue)
        VarPlayerIntMapSetter.set(player, PetVarps.active, petValue)
    }

    /* Kittens and cats */

    /** Starts the care timer when [form] is a kitten; a kitten past kitten age is a new kitten. */
    private fun startKittenCare(player: Player, form: PetForms.Form) {
        if (PetForms.catKind(form) != PetForms.CatKind.Kitten) return
        val state = player.vars[KittenVarps.state]
        if (KittenCare.growth(state) >= KittenCare.GROWN) VarPlayerIntMapSetter.set(player, KittenVarps.state, 0)
        kittenFires[player.petKey] = 0
        player.softTimer(KittenTimers.care, KittenCare.TICK)
    }

    private fun kittenTick(player: Player) {
        val npc = followers[player.petKey]
        val form = npc?.let { formsByNpc[it.id] }
        if (npc == null || form == null || PetForms.catKind(form) != PetForms.CatKind.Kitten) {
            player.clearSoftTimer(KittenTimers.care)
            return
        }
        val state = player.vars[KittenVarps.state]
        val fires = (kittenFires[player.petKey] ?: 0) + 1
        kittenFires[player.petKey] = fires
        var growth = KittenCare.growth(state)
        if (fires % KittenCare.GROWTH_FIRES == 0) growth++
        val hunger = KittenCare.hunger(state) + 1
        var attention = KittenCare.attention(state)
        var credit = KittenCare.credit(state)
        if (credit > 0) credit-- else attention++
        if (growth >= KittenCare.GROWN) {
            growUp(player, npc, form)
            return
        }
        if (hunger >= KittenCare.HUNGER_RUN || attention >= KittenCare.ATTENTION_RUN) {
            if (KittenCare.RUNS_AWAY) {
                runAway(player)
                return
            }
        }
        val keptHunger = if (KittenCare.RUNS_AWAY) hunger else minOf(hunger, KittenCare.HUNGER_RUN - 1)
        val keptAttention = if (KittenCare.RUNS_AWAY) attention else minOf(attention, KittenCare.ATTENTION_RUN - 1)
        VarPlayerIntMapSetter.set(player, KittenVarps.state, KittenCare.pack(growth, keptHunger, keptAttention, credit))
        when (hunger) {
            KittenCare.HUNGRY -> player.queue(PetQueues.award, 1, KITTEN_EVENT + HUNGRY)
            KittenCare.VERY_HUNGRY -> {
                npc.say("Meeeooowww!")
                player.queue(PetQueues.award, 1, KITTEN_EVENT + VERY_HUNGRY)
            }
        }
        when {
            credit > 0 -> Unit
            attention == KittenCare.ATTENTION -> player.queue(PetQueues.award, 1, KITTEN_EVENT + ATTENTION)
            attention == KittenCare.LONELY -> {
                npc.say("Meeeooowww...")
                player.queue(PetQueues.award, 1, KITTEN_EVENT + LONELY)
            }
        }
    }

    /** Wiki "Transcript:Kitten" life events: the player's line, then the red game message. */
    private suspend fun ProtectedAccess.kittenEvent(event: String) {
        when (event) {
            HUNGRY -> {
                chatPlayer(mesanims.neutral, "I think it's hungry!")
                mes("<col=ef1020>Your kitten is hungry.</col>")
            }
            VERY_HUNGRY -> {
                chatPlayer(mesanims.neutral, "I think it's very hungry!")
                mes("<col=ef1020>Your kitten is very hungry.</col>")
            }
            ATTENTION -> {
                chatPlayer(mesanims.neutral, "I think it wants some attention.")
                mes("<col=ef1020>Your kitten wants attention.</col>")
            }
            LONELY -> {
                chatPlayer(mesanims.neutral, "I think it's feeling lonely.")
                mes("<col=ef1020>Your kitten really wants attention.</col>")
            }
            GROWN -> mesbox("Your kitten has grown into a healthy cat that can hunt for itself.")
        }
    }

    /** The kitten form's cat (`kittenobject_x` -> `growncatobject_x`) takes its place. */
    private fun growUp(player: Player, npc: Npc, form: PetForms.Form) {
        player.clearSoftTimer(KittenTimers.care)
        VarPlayerIntMapSetter.set(player, KittenVarps.state, 0)
        val cat = formsByItemName[form.item.replaceFirst(KITTEN_PREFIX, CAT_PREFIX)] ?: return
        val at = npc.coords
        removeFollower(player)
        spawnFollower(player, cat, at)
        setActive(player, cat)
        followers[player.petKey]?.say("Meeeooow!")
        player.queue(PetQueues.award, 1, KITTEN_EVENT + GROWN)
    }

    /** Neglected: gone for good (the item does not come back). */
    /** Rat Pits: [cycles] growth cycles for a following kitten (it grows up on its next tick). */
    private fun growKitten(player: Player, cycles: Int) {
        val form = followers[player.petKey]?.let { formsByNpc[it.id] } ?: return
        if (PetForms.catKind(form) != PetForms.CatKind.Kitten) return
        val state = player.vars[KittenVarps.state]
        val growth = minOf(KittenCare.growth(state) + cycles, KittenCare.GROWN)
        val packed =
            KittenCare.pack(growth, KittenCare.hunger(state), KittenCare.attention(state), KittenCare.credit(state))
        VarPlayerIntMapSetter.set(player, KittenVarps.state, packed)
    }

    private fun runAway(player: Player) {
        removeFollower(player)
        setActive(player, null)
        player.clearSoftTimer(KittenTimers.care)
        VarPlayerIntMapSetter.set(player, KittenVarps.state, 0)
        // Authored: the Wiki gives no message for a kitten running away; this is its shoo line.
        player.mes("The cat has run away.")
    }

    private fun ProtectedAccess.ownsCat(npc: Npc): Boolean {
        if (followers[player.petKey] === npc) return true
        mes("This is not your pet.")
        return false
    }

    private fun isKitten(npc: Npc): Boolean =
        formsByNpc[npc.id]?.let { PetForms.catKind(it) } == PetForms.CatKind.Kitten

    private suspend fun ProtectedAccess.talkCat(npc: Npc) {
        if (!ownsCat(npc)) return
        // Without an amulet of catspeak (or Dragon Slayer II's enchantment) a cat only meows; with one
        // it talks (Wiki Transcript:Kitten / Transcript:Cat, "With a catspeak amulet").
        if (PetHooks.talksToCats(player)) {
            when {
                CatspeakObjs.ears.any { it in player.worn } -> catEars(npc)
                isKitten(npc) -> kittenCatspeak(npc)
                else -> catCatspeak(npc)
            }
            return
        }
        // Wiki transcripts, without a catspeak amulet.
        if (isKitten(npc)) {
            chatPlayer(mesanims.happy, "Hey kitty. What's new?")
            chatNpc(npc, mesanims.happy, "Meow!")
        } else {
            chatPlayer(mesanims.happy, "Hey puss! Any news?")
            chatNpc(npc, mesanims.happy, "Purr!")
        }
    }

    /** Wiki: "With a catspeak amulet and cat ears" (kitten and cat alike). */
    private suspend fun ProtectedAccess.catEars(npc: Npc) {
        chatNpc(npc, mesanims.neutral, "Sorry human, but what are you wearing?")
        chatPlayer(mesanims.happy, "I got some cat ears made for me, don't they look meeeeeeeooooowvalous.")
        mesbox("The cat looks you dead in the eye, unblinking.")
        chatNpc(npc, mesanims.neutral, "Am I a joke to you?")
        chatPlayer(mesanims.happy, "UwU?")
        chatNpc(npc, mesanims.neutral, "Why are you doing this?")
        chatPlayer(mesanims.neutral, "I thought it'd be cute and funny.")
        chatNpc(npc, mesanims.neutral, "It's not, take them off now human, before I get myself a pair of human ears to wear.")
    }

    /** Wiki Transcript:Kitten, "With a catspeak amulet": the menu comes back after each answer. */
    private suspend fun ProtectedAccess.kittenCatspeak(npc: Npc) {
        val state = player.vars[KittenVarps.state]
        while (true) {
            val picked =
                choice4("How are you doing?", 1, "How old are you now?", 2, "Where do you want to go?", 3, "What do you want to do now?", 4)
            when (picked) {
                1 -> {
                    chatPlayer(mesanims.neutral, "How are you doing?")
                    when {
                        KittenCare.hunger(state) >= KittenCare.VERY_HUNGRY ->
                            chatNpc(npc, mesanims.sad, "I'm really hungry, do you have any fish, meeaow?")
                        KittenCare.attention(state) >= KittenCare.LONELY ->
                            chatNpc(npc, mesanims.sad, "You don't think I'm cute and cuddly any more, do you? Is there another cat you like?")
                        else -> chatNpc(npc, mesanims.happy, "Meeow I'm happy.")
                    }
                }
                2 -> {
                    chatPlayer(mesanims.neutral, "How old are you now?")
                    val growth = KittenCare.growth(state)
                    // Growth steps of TICK game ticks (0.6 s each), in minutes.
                    val age = growth * KittenCare.TICK * 3 / 5 / 60
                    val left = (KittenCare.GROWN - growth).coerceAtLeast(0) * KittenCare.TICK * 3 / 5 / 60
                    when {
                        age < 15 -> chatNpc(npc, mesanims.happy, "I'm less than a month old.")
                        age < 30 -> chatNpc(npc, mesanims.happy, "I'm just a month old.")
                        left > 30 -> chatNpc(npc, mesanims.happy, "I'm ${age / 15} months old.")
                        else -> chatNpc(npc, mesanims.happy, "I'm almost fully grown!")
                    }
                    mesbox(
                        "Age of your kitten: ${age / 60} hour(s) ${age % 60} minutes. Approximate time until fully " +
                            "adult: ${left / 60} hour(s) ${left % 60} minutes, assuming you look after it."
                    )
                }
                3 -> {
                    chatPlayer(mesanims.neutral, "Where do you want to go?")
                    if (inVarrockSewers()) {
                        chatNpc(npc, mesanims.happy, "Can we stay here in the sewers and hunt rats? That would be fun.")
                    } else {
                        when (catRoll(3)) {
                            0 -> chatNpc(npc, mesanims.happy, "Can we go visit Gertrude, I'd like to see her again, she's very nice.")
                            1 -> chatNpc(npc, mesanims.happy, "Let's go to the ratpits in Ardougne. I think I fancy a fight!")
                            else -> chatNpc(npc, mesanims.happy, "Lets go to the sewers of Varrock.")
                        }
                    }
                }
                else -> {
                    chatPlayer(mesanims.neutral, "What do you want to do now?")
                    if (catRoll(2) == 0) {
                        chatNpc(npc, mesanims.happy, "I want to chase things.")
                    } else {
                        chatNpc(npc, mesanims.neutral, "I'm tired, I'd like to have a nap.")
                    }
                }
            }
        }
    }

    /** Wiki Transcript:Cat, "With catspeak" (adult cats): the menu comes back after each answer. */
    private suspend fun ProtectedAccess.catCatspeak(npc: Npc) {
        while (true) {
            val picked =
                choice4("How are you doing?", 1, "How old are you now?", 2, "Where do you want to go?", 3, "What do you want to do now?", 4)
            when (picked) {
                1 -> {
                    chatPlayer(mesanims.neutral, "How are you doing?")
                    if (invTotal(inv, CatspeakObjs.medal) > 0 || invTotal(bank, CatspeakObjs.medal) > 0) {
                        chatNpc(npc, mesanims.happy, "I'm good. But could we go adventuring soon, I'm tired of talking, meeoow?")
                    } else {
                        chatNpc(
                            npc,
                            mesanims.happy,
                            "Good but could we go hunting again soon? One of my friends got a medal from Gertrude for catching lots of mice.",
                        )
                    }
                }
                2 -> {
                    chatPlayer(mesanims.neutral, "How old are you now?")
                    chatNpc(npc, mesanims.happy, "I'm not too old, and not too young. In fact I think I'm just right.")
                }
                3 -> {
                    chatPlayer(mesanims.neutral, "Where do you want to go?")
                    if (inVarrockSewers()) {
                        chatNpc(npc, mesanims.happy, "Here's as good a spot as any for some hunting.")
                    } else {
                        chatNpc(npc, mesanims.happy, "Can we go to Varrock sewers and chase some rats?")
                    }
                }
                else -> {
                    chatPlayer(mesanims.neutral, "What do you want to do now?")
                    chatNpc(npc, mesanims.happy, "I want to go chase things kill them and then eat them, purrr.")
                }
            }
        }
    }

    /** The Varrock Sewers (the Wiki map's 3150-3300, 9850-9920). */
    private fun ProtectedAccess.inVarrockSewers(): Boolean =
        player.coords.level == 0 && player.coords.x in 3150..3300 && player.coords.z in 9850..9920

    private suspend fun ProtectedAccess.interactCat(npc: Npc) {
        if (!ownsCat(npc)) return
        val kitten = isKitten(npc)
        val picked =
            if (kitten) {
                choice4(
                    "Stroke", STROKE, "Chase Vermin", CHASE, "Guess age", AGE, "Shoo away", SHOO,
                    title = "Interact with kitten",
                )
            } else {
                choice3("Stroke", STROKE, "Chase Vermin", CHASE, "Shoo away", SHOO, title = "Interact with cat")
            }
        when (picked) {
            STROKE -> stroke(npc, kitten)
            CHASE -> chaseVermin(npc)
            AGE -> guessAge()
            SHOO -> shoo(npc, kitten)
        }
    }

    private suspend fun ProtectedAccess.stroke(npc: Npc, kitten: Boolean) {
        if (kitten) {
            mes("You softly stroke your cat.")
            npc.say("Purr...purr...")
            val state = player.vars[KittenVarps.state]
            if (KittenCare.credit(state) == 0) {
                // One stroke: 18 min to the next warning; stroked again: 25 min.
                val attention = KittenCare.attention(state)
                val after = if (attention <= KittenCare.STROKED) 0 else KittenCare.STROKED
                setCare(state, attention = after)
            }
            chatPlayer(mesanims.happy, "That cat sure loves to be stroked.")
        } else {
            npc.say("Purr...purr...")
            chatPlayer(mesanims.happy, "Who's a good cat then?")
            chatNpc(npc, mesanims.happy, "Me! Me! Scratch me behind the ears.")
        }
    }

    private suspend fun ProtectedAccess.guessAge() {
        val growth = KittenCare.growth(player.vars[KittenVarps.state])
        val ageMinutes = growth * GROWTH_SECONDS / 60
        val leftMinutes = (KittenCare.GROWN - growth) * GROWTH_SECONDS / 60
        chatPlayer(mesanims.quiz, "I wonder how old you are...")
        mesbox(
            "After taking a good look at your kitten you guess that its age is: " +
                "${ageMinutes / 60} hours ${ageMinutes % 60} minutes. And approximate time until " +
                "fully adult: ${hours(leftMinutes / 60)} ${leftMinutes % 60} minutes, assuming you " +
                "look after it."
        )
    }

    private fun hours(count: Int): String = if (count == 1) "1 hour" else "$count hours"

    private suspend fun ProtectedAccess.shoo(npc: Npc, kitten: Boolean) {
        val sure = choice2("Yes I am.", true, "No I'm not.", false, title = "Are you sure you want to shoo away the cat?")
        if (!sure) {
            mes("You choose not to shoo away the cat.")
            return
        }
        if (!kitten) {
            chatPlayer(mesanims.angry, "Go on, get lost.")
            chatNpc(
                npc,
                mesanims.angry,
                "I was going anyway, hiss. You're probably the worst adventurer ever, I bet you'll be " +
                    "killed by a chicken before too long, hisss!",
            )
        }
        if (followers[player.petKey] !== npc) return
        say("Shoo cat!")
        npc.say("Meeeooow!")
        removeFollower(player)
        setActive(player, null)
        player.clearSoftTimer(KittenTimers.care)
        VarPlayerIntMapSetter.set(player, KittenVarps.state, 0)
        mes("The cat has run away.")
    }

    /** Chase (Wiki: kittens catch rats 10% of the time, cats 50%). */
    private suspend fun ProtectedAccess.chaseVermin(npc: Npc) {
        if (!ownsCat(npc)) return
        for (finder in PetHooks.verminFinders.values) {
            val vermin = finder(this, npc) ?: continue
            say("Go on puss...kill that rat!")
            npc.say("Meeeeeoooowww!")
            vermin.rat.say("Eek!")
            if (!rollPercent(vermin.percent(isKitten(npc)))) {
                mes("The rat manages to get away!")
                return
            }
            say("Hey well done puss, you got it!")
            vermin.caught(this)
            return
        }
        val rat =
            npcRepo.findAll(ZoneKey.from(npc.coords), 1)
                .filter { it !== npc && it.isSlotAssigned && it.hitpoints > 0 }
                .filter { it.type.name.equals("Rat", ignoreCase = true) }
                .filter { it.coords.level == npc.coords.level && it.coords.chebyshevDistance(npc.coords) <= RAT_RANGE }
                .minByOrNull { it.coords.chebyshevDistance(npc.coords) }
        if (rat == null) {
            mes("There aren't any vermin around.")
            return
        }
        say("Go on puss...kill that rat!")
        npc.say("Meeeeeoooowww!")
        rat.say("Eek!")
        if (!catches(if (isKitten(npc)) KITTEN_CATCH else CAT_CATCH)) {
            mes("The rat manages to get away!")
            return
        }
        say("Hey well done puss, you got it!")
        rat.queueDeath()
        for (listener in PetHooks.ratCaught.values) listener(this, rat)
    }

    /** [percent] in 100 (the injected [random]). */
    private fun rollPercent(percent: Int): Boolean = random.of(100) < percent

    /** One in [odds] (the injected [random]; ProtectedAccess shadows `random`). */
    private fun catches(odds: Int): Boolean = random.of(odds) == 0

    /** 0 until [n] from the injected [random] (catspeak's random replies). */
    private fun catRoll(n: Int): Int = random.of(n)

    private suspend fun ProtectedAccess.useOnCat(npc: Npc, item: ObjType, slot: Int) {
        if (!ownsCat(npc)) return
        val fish = objTypes[item].category in KittenCare.FISH_CATEGORIES
        val milk = item.id == KittenObjs.bucket_milk.id
        val wool = item.id == KittenObjs.ball_of_wool.id
        if (!isKitten(npc)) {
            if (fish || milk) chatPlayer(mesanims.neutral, "I don't need to feed the cat anymore.")
            else mes("Nothing interesting happens.")
            return
        }
        val state = player.vars[KittenVarps.state]
        when {
            fish -> {
                invDel(inv, item, 1, slot = slot)
                setCare(state, hunger = 0)
                mes("The kitten gobbles up the fish.")
                npc.say("Purr!")
            }
            milk -> {
                invReplace(inv, KittenObjs.bucket_milk, 1, KittenObjs.bucket_empty)
                setCare(state, hunger = 0)
                mes("The kitten laps up the milk.")
                npc.say("Purpurr")
            }
            wool -> {
                setCare(state, attention = 0, credit = KittenCare.WOOL_CREDIT)
                npc.say("Purr!")
                chatPlayer(
                    mesanims.happy,
                    "That kitten loves to play with that ball of wool. I think it is its favourite.",
                )
            }
            else -> mes("Nothing interesting happens.")
        }
    }

    private fun ProtectedAccess.setCare(
        state: Int,
        hunger: Int = KittenCare.hunger(state),
        attention: Int = KittenCare.attention(state),
        credit: Int = KittenCare.credit(state),
    ) {
        val packed = KittenCare.pack(KittenCare.growth(state), hunger, attention, credit)
        VarPlayerIntMapSetter.set(player, KittenVarps.state, packed)
    }

    private companion object {
        const val KITTEN_EVENT = "kitten:"
        const val HUNGRY = "hungry"
        const val VERY_HUNGRY = "very_hungry"
        const val ATTENTION = "attention"
        const val LONELY = "lonely"
        const val GROWN = "grown"
        const val KITTEN_PREFIX = "kittenobject"
        const val CAT_PREFIX = "growncatobject"
        const val GROWTH_SECONDS = 90
        const val STROKE = 1
        const val CHASE = 2
        const val AGE = 3
        const val SHOO = 4
        const val RAT_RANGE = 8
        const val KITTEN_CATCH = 10
        const val CAT_CATCH = 2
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
        /** Bosses rolling this pet at their own rate (`npc:rate` entries), else [rate]. */
        val bossRates: Map<String, Int> = emptyMap(),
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
                } else if (p[0] == "reward") {
                    Pet(p[1], p[2], p[3], false, null, 0, 0.0, 0, emptyList())
                } else {
                    val entries = p[5].split(',')
                    val rates = entries.filter { ':' in it }.associate { it.substringBefore(':') to it.substringAfter(':').toInt() }
                    Pet(p[1], p[2], p[3], true, null, 0, 0.0, p[4].toInt(), entries.map { it.substringBefore(':') }, rates)
                }
            }
    }

    val byKey: Map<String, Pet> by lazy { pets.associateBy { it.key } }

    /** Rolled pet by its item's internal name. */
    val byItem: Map<String, Pet> by lazy { pets.associateBy { it.item } }

    /** Skilling pet by stat internal name (e.g. "fishing"). */
    val skillPets: Map<String, Pet> by lazy { pets.filter { it.stat != null }.associateBy { it.stat!! } }
}

/**
 * Every pet item form and its follower npc (`pet_forms.tsv`, generated from the cache). Public so
 * the integration test can map follower npcs to their items.
 */
object PetForms {
    class Form(val item: String, val npc: String, val family: String, val metamorph: Boolean)

    enum class CatKind {
        Kitten,
        Cat,
        /** Overgrown, lazy and wily cats. */
        Other,
    }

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

    fun catKind(form: Form): CatKind? =
        when {
            form.item.startsWith("kittenobject") -> CatKind.Kitten
            form.item.startsWith("growncatobject") -> CatKind.Cat
            form.item.startsWith("overgrowncatobject") ||
                form.item.startsWith("lazycatobject") ||
                form.item.startsWith("wileycatobject") -> CatKind.Other
            else -> null
        }

    /** The held op that lets a pet out: "Drop", else "Release" (toy cat), else op 5. */
    fun letOutOp(iop: Array<String?>): Int {
        val drop = iop.indexOfFirst { it.equals("Drop", ignoreCase = true) }
        val release = iop.indexOfFirst { it.equals("Release", ignoreCase = true) }
        return (if (drop >= 0) drop else if (release >= 0) release else DEFAULT_DROP_OP - 1) + 1
    }

    private const val DEFAULT_DROP_OP = 5
}

object PetFormObjs : ObjReferences() {
    val byName: Map<String, ObjType> = PetForms.forms.map { it.item }.distinct().associateWith { find(it) }
}

object PetFormNpcs : NpcReferences() {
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

/** Catspeak gear (Wiki): either amulet of catspeak; the cat ears get their own reply. */
internal object CatspeakObjs : ObjReferences() {
    val amulets = listOf(find("twocats_amuletofcatspeak"), find("ics_little_amulet_of_catspeak"))
    val ears = listOf(find("osb7_cat_ears"), find("osb7_reward_cat_ears"), find("osb7_reward_hellcat_ears"))

    /** Gertrude's cat training medal. */
    val medal = find("felinemedal")
}

/** For the POH menagerie (construction): the follower npcs of every pet [player] has obtained. */
object PetsObtained {
    fun npcs(player: Player): List<NpcType> =
        PetData.pets.withIndex()
            .filter { (index, _) -> (player.vars[PetVarps.obtained[index / 31]] ushr (index % 31)) and 1 == 1 }
            .mapNotNull { PetNpcs.byName[it.value.npc] }
}

/** Boss pet rolls under the boss drop multiplier. */
public object PetRolls {
    /** Runs [roll] up to [rolls] times (at least once); true at the first hit, which ends the rolls. */
    public fun anyHit(rolls: Int, roll: () -> Boolean): Boolean {
        repeat(rolls.coerceAtLeast(1)) { if (roll()) return true }
        return false
    }
}

/**
 * What other modules (quests: Ratcatchers) may read about a player's pet: the follower npc, its cat
 * kind, and a rat its cat caught (Chase Vermin).
 */
object PetHooks {
    internal var followerLookup: (Player) -> Npc? = { null }
    internal var catKindLookup: (Player) -> PetForms.CatKind? = { null }

    /**
     * Called as the owner with the rat after the owner's cat catches it, keyed by the listening
     * script so a restarted game (integration tests share the JVM) replaces, not stacks, it.
     */
    val ratCaught: MutableMap<String, suspend (ProtectedAccess, Npc) -> Unit> = LinkedHashMap()

    /**
     * A quest's own vermin near the cat (Ratcatchers' party rats, which are per-player multinpcs
     * the plain "Rat" search can't see), with its catch chance in percent (kitten or not) and what
     * a catch does (instead of the rat dying). Keyed like [ratCaught].
     */
    class Vermin(
        val rat: Npc,
        val percent: (kitten: Boolean) -> Int,
        val caught: suspend (ProtectedAccess) -> Unit,
    )

    /** Given the owner and the cat: a [Vermin] in reach, or null. */
    val verminFinders: MutableMap<String, (ProtectedAccess, Npc) -> Vermin?> = LinkedHashMap()

    fun follower(player: Player): Npc? = followerLookup(player)

    internal var formLookup: (Player) -> PetForms.Form? = { null }
    internal var growLookup: (Player, Int) -> Unit = { _, _ -> }

    /** The following pet's form (pet_forms.tsv), or null. */
    fun followerForm(player: Player): PetForms.Form? = formLookup(player)

    internal var insuranceLookup: (ProtectedAccess) -> List<Int> = { List(PetInsurance.ARG_COUNT) { 0 } }

    /** The pet_insurance_init args for the player of [access] ([PetInsurance]). */
    fun insuranceArgs(access: ProtectedAccess): List<Int> = insuranceLookup(access)

    /** Adds kitten growth cycles (150 ticks each) to a following kitten; other pets ignore it. */
    fun growKitten(player: Player, cycles: Int): Unit = growLookup(player, cycles)

    /** The kind of cat following [player], or null when no cat (or no pet) follows. */
    fun catKind(player: Player): PetForms.CatKind? = catKindLookup(player)

    /**
     * What else, besides a worn amulet of catspeak, lets a player talk to cats (Dragon Slayer II's
     * Sphinx enchantment), keyed by the granting script like [ratCaught].
     */
    val catTalkers: MutableMap<String, (Player) -> Boolean> = LinkedHashMap()

    /** Whether cats talk to [player]: an amulet of catspeak worn, or a [catTalkers] grant. */
    fun talksToCats(player: Player): Boolean =
        CatspeakObjs.amulets.any { it in player.worn } || catTalkers.values.any { it(player) }
}
