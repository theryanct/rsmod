package org.rsmod.content.quests.enakhraslament

import jakarta.inject.Inject
import org.rsmod.api.combat.manager.MagicRuneManager
import org.rsmod.api.combat.manager.MagicRuneManager.CastResult
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.invtx.invAddOrDrop
import org.rsmod.api.player.area.AreaBlocks
import org.rsmod.api.player.events.interact.HeldUEvents
import org.rsmod.api.player.events.interact.LocUEvents
import org.rsmod.api.player.events.interact.NpcTEvents
import org.rsmod.api.player.events.interact.NpcUDefaultEvents
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpcT
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.spells.MagicSpellRegistry
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.other.teleportjewellery.WildernessLevel
import org.rsmod.content.quests.enakhraslament.EnakhrasLament.Companion.BONEGUARD_FREED
import org.rsmod.content.quests.enakhraslament.EnakhrasLament.Companion.COMPLETE
import org.rsmod.content.quests.enakhraslament.EnakhrasLament.Companion.ENAKHRAS_LAMENT
import org.rsmod.content.quests.enakhraslament.EnakhrasLament.Companion.FALLEN
import org.rsmod.content.quests.enakhraslament.EnakhrasLament.Companion.HEAD_PLACED
import org.rsmod.content.quests.enakhraslament.EnakhrasLament.Companion.HELPING
import org.rsmod.content.quests.enakhraslament.EnakhrasLament.Companion.IN_TEMPLE
import org.rsmod.content.quests.enakhraslament.EnakhrasLament.Companion.WALL_BUILT
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.passThroughWall
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.travel.ships.nearestWalkable
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Enakhra's Lament inside Enakhra's Temple (OSRS Wiki). See [EnakhrasLament] for the stages. All
 * state is in the cache varbits the temple's multilocs/multinpcs read:
 * - bottom floor: chisel limbs off the fallen statue (`enakh_*_taken`); each limb opens its door
 *   once (`enakh_*lock`, with its vision), the sigils from the room pedestals open the middle doors
 *   (`enakh_*_door`); the sand piles climb out and open their secret entrance (`enakh_boulder_*`);
 * - middle floor: soft clay on the pedestal makes the camel mould, a granite head carved from it
 *   goes in (stage 40); Pentyn fed (blood), a fire spell on the fountain (ice), a wind spell on the
 *   furnace (smoke), the six braziers lit (shadow): the globes open the magic barrier;
 * - top floor: crumble undead on the Boneguard (50); with Protect from Melee the second Boneguard
 *   (Akthanakos) asks for help (60); three loads of rubble on the wall, each trimmed (65); he is
 *   freed, gives the Camulet and leaves with Enakhra (70). Soft clay on the filled pedestal makes a
 *   camel mask.
 *
 * Simplified: the visions and the Enakhra/Akthanakos ending are dialogue only (no cutscene camera);
 * the Boneguards hit the player once with a plain hit instead of fighting, and crumble undead always
 * frees the first one; Pentyn reacts to bread, pizza, cake, pies, baked potatoes, cabbage and
 * half-eaten food as the Wiki has it, and to anything else with the "doesn't like" lines; the dark
 * room's darkness damage is not done; the rubble gives 5 kg sandstone blocks; the Camulet's worn ops
 * and the Desert Diary teleport aren't bound.
 */
class ElTemple
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val collision: CollisionFlagMap,
    private val spells: MagicSpellRegistry,
    private val runes: MagicRuneManager,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private val quest
        get() = ElDialogue.quest

    private class Door(val loc: LocType, val key: ObjType, val lock: VarBitType, val section: String)

    private val doors by lazy {
        listOf(
            Door(ElLocs.door_right_arm, ElObjs.arm_right, ElVarBits.right_armlock, "Open door to the north"),
            Door(ElLocs.door_left_leg, ElObjs.leg_left, ElVarBits.left_leglock, "Open door to the north-west"),
            Door(ElLocs.door_left_arm, ElObjs.arm_left, ElVarBits.left_armlock, "Open door to the south-west"),
            Door(ElLocs.door_right_leg, ElObjs.leg_right, ElVarBits.right_leglock, "Open door to the south-east"),
            Door(ElLocs.door_z, ElObjs.sigil_z, ElVarBits.z_door, SIGIL_SECTION),
            Door(ElLocs.door_m, ElObjs.sigil_m, ElVarBits.m_door, SIGIL_SECTION),
            Door(ElLocs.door_r, ElObjs.sigil_r, ElVarBits.r_door, SIGIL_SECTION),
            Door(ElLocs.door_k, ElObjs.sigil_k, ElVarBits.k_door, SIGIL_SECTION),
        )
    }

    override fun ScriptContext.startup() {
        for (door in doors) bindLoc(door.loc, "Open") { openDoor(door, it) }
        for ((pedestal, door) in listOf(ElLocs.pedestal_z, ElLocs.pedestal_m, ElLocs.pedestal_r, ElLocs.pedestal_k).zip(doors.drop(4))) {
            bindLoc(pedestal, "Take-sigil") { takeSigil(door) }
        }
        bindLocU(ElLocs.fallen_statue, ElObjs.chisel) { removeLimb() }
        bindLoc(ElLocs.sand_pile, "Climb") { climbSandPile(it) }

        for (head in ElObjs.heads) bindLocU(ElLocs.pedestal, head) { wrongHead() }
        bindLocU(ElLocs.pedestal, ElObjs.soft_clay) { clayOnPedestal() }
        bindLocU(ElLocs.pedestal, ElObjs.akth_head) { placeHead() }
        bindLoc(ElLocs.magic_wall, "Pass-through") { passBarrier() }

        with(QuestTalk) {
            default(npcTypes, ElNpcs.pentyn) { talkPentyn(it) }
            default(npcTypes, ElNpcs.boneguard) { talkFirstBoneguard(it) }
            forwardBase(npcTypes, ElNpcs.boneguard_multi, ElNpcs.boneguard)
            default(npcTypes, ElNpcs.akth_boneguard) { talkAkthBoneguard(it) }
            forwardBase(npcTypes, ElNpcs.akth_boneguard_multi, ElNpcs.akth_boneguard)
            default(npcTypes, ElNpcs.akth_freed) { talkAkthFreed(it) }
            forwardBase(npcTypes, ElNpcs.akth_multi, ElNpcs.akth_freed)
            default(npcTypes, ElNpcs.enakhra) { talkEnakhra(it) }
            forwardBase(npcTypes, ElNpcs.enakhra_multi, ElNpcs.enakhra)
        }
        if (!eventBus.isClaimed(NpcUDefaultEvents.OpType::class.java, ElNpcs.pentyn.id.toLong())) {
            onOpNpcU(ElNpcs.pentyn) { feedPentyn(it.npc, it.objType) }
        }
        // The bone pile (the first Boneguard's multinpc from stage 50): Climb-over.
        if (!isNpcOpBound(ElNpcs.boneguard_multi, 1)) onOpNpc1(ElNpcs.boneguard_multi) { climbBones(it.npc) }

        val fire = listOf(
            ElComponents.fire_bolt to ElObjs.spell_fire_bolt,
            ElComponents.fire_blast to ElObjs.spell_fire_blast,
            ElComponents.fire_wave to ElObjs.spell_fire_wave,
            ElComponents.fire_surge to ElObjs.spell_fire_surge,
        )
        val wind = listOf(
            ElComponents.wind_bolt to ElObjs.spell_wind_bolt,
            ElComponents.wind_blast to ElObjs.spell_wind_blast,
            ElComponents.wind_wave to ElObjs.spell_wind_wave,
            ElComponents.wind_surge to ElObjs.spell_wind_surge,
        )
        for ((button, spell) in fire) bindNpcT(ElNpcs.fountain_multi, button) { meltFountain(spell) }
        for ((button, spell) in wind) bindNpcT(ElNpcs.furnace_multi, button) { clearFurnace(spell) }
        bindNpcT(ElNpcs.boneguard_multi, ElComponents.crumble_undead) { crumbleBoneguard() }

        // Brazier children are shared (log remains on braziers 1-4): bind each once, by base id.
        for (child in ElLocs.brazier_children) bindLoc(child, "Investigate") { investigateBrazier(it) }
        val fuel = listOf(ElObjs.logs, ElObjs.oak_logs, ElObjs.willow_logs, ElObjs.maple_logs, ElObjs.lit_candle, ElObjs.coal)
        for ((index, brazier) in ElLocs.braziers.withIndex()) bindLocU(brazier, fuel[index]) { lightBrazier(index) }

        for (wall in listOf(ElLocs.wall_r, ElLocs.wall_l)) {
            bindLocU(wall, ElObjs.sandstone_medium) { stoneOnWall() }
            bindLocU(wall, ElObjs.chisel) { trimWall() }
        }
        for (rubble in ElLocs.rubble) bindLoc(rubble, "Take-rock") { takeRock() }

        onHeldOpLabel(objTypes, ElObjs.camulet, "Rub") { rubCamulet() }
        onHeldOpLabel(objTypes, ElObjs.camulet, "Check-charge") { checkCamulet() }
        bindHeldU(ElObjs.dung, ElObjs.camulet) { rechargeCamulet() }
    }

    /* Binding helpers (duplicate binds crash boot: skip what another script already owns). */

    private fun ScriptContext.bindLoc(loc: LocType, label: String, action: suspend ProtectedAccess.(BoundLocInfo) -> Unit) {
        val op = locTypes[loc].op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
        if (op == 0 || isLocOpBound(loc, op)) return
        onLocOpLabel(locTypes, loc, label, action)
    }

    private fun ScriptContext.bindLocU(loc: LocType, obj: ObjType, action: suspend ProtectedAccess.(LocUEvents.Op) -> Unit) {
        if (eventBus.isClaimed(LocUEvents.Op::class.java, EventBus.composeLongKey(loc.id, obj.id))) return
        onOpLocU(loc, obj, action)
    }

    private fun ScriptContext.bindNpcT(npc: NpcType, button: ComponentType, action: suspend ProtectedAccess.(NpcTEvents.Op) -> Unit) {
        if (eventBus.isClaimed(NpcTEvents.Op::class.java, EventBus.composeLongKey(npc.id, button.packed))) return
        onOpNpcT(npc, button, action)
    }

    private fun ScriptContext.bindHeldU(first: ObjType, second: ObjType, action: suspend ProtectedAccess.() -> Unit) {
        val type = HeldUEvents.Type::class.java
        if (eventBus.isClaimed(type, EventBus.composeLongKey(first.id, second.id))) return
        if (eventBus.isClaimed(type, EventBus.composeLongKey(second.id, first.id))) return
        onOpHeldU(first, second) { action() }
    }

    /* Bottom floor: the statue's limbs, the doors, the sigils, the sand piles */

    private suspend fun ProtectedAccess.removeLimb() {
        if (elStage < FALLEN) return mes("Nothing interesting happens.")
        val limbs =
            listOf(
                Triple("Remove the statue's left arm", ElVarBits.left_arm_taken, ElObjs.arm_left),
                Triple("Remove the statue's right arm", ElVarBits.right_arm_taken, ElObjs.arm_right),
                Triple("Remove the statue's left leg", ElVarBits.left_leg_taken, ElObjs.leg_left),
                Triple("Remove the statue's right leg", ElVarBits.right_leg_taken, ElObjs.leg_right),
            )
        val left = limbs.filter { elVar(it.second) == 0 }
        if (left.isEmpty()) return mes("Nothing interesting happens.")
        if (inv.isFull()) return mes("You don't have enough inventory space.")
        var picked = -1
        startDialogue {
            picked =
                when (left.size) {
                    1 -> 0
                    2 -> choice2(left[0].first, 0, left[1].first, 1, title = "Select an Option")
                    3 -> choice3(left[0].first, 0, left[1].first, 1, left[2].first, 2, title = "Select an Option")
                    else -> choice4(left[0].first, 0, left[1].first, 1, left[2].first, 2, left[3].first, 3, title = "Select an Option")
                }
        }
        val limb = left.getOrNull(picked) ?: return
        anim(ElSeqs.chisel)
        delay(2)
        setElVar(limb.second, 1)
        invAdd(inv, limb.third, 1)
    }

    private suspend fun ProtectedAccess.openDoor(door: Door, loc: BoundLocInfo) {
        if (elVar(door.lock) == 1) return passThroughWall(loc)
        if (!carries(door.key)) return mes("The door is locked.") // Authored (not Wiki).
        invDel(inv, door.key, 1)
        setElVar(door.lock, 1)
        elSection(null, door.section)
        passThroughWall(loc)
    }

    private fun ProtectedAccess.takeSigil(door: Door) {
        if (elVar(door.lock) == 1 || elOwns(door.key)) return mes("The pedestal is empty.") // Authored.
        if (inv.isFull()) return mes("You don't have enough inventory space.")
        invAdd(inv, door.key, 1)
        mes("You take the metal sigil. It's cold to the touch.") // Wiki box text.
    }

    /** Each sand pile climbs to its secret entrance (tsv destinations) and opens it for good. */
    private fun ProtectedAccess.climbSandPile(loc: BoundLocInfo) {
        val pile = SAND_PILES.minBy { it.first.chebyshevDistance(loc.coords) }
        setElVar(pile.second(), 1)
        telejump(collision.nearestWalkable(pile.third, 2))
    }

    /* Middle floor: the pedestal and the barrier */

    private fun ProtectedAccess.wrongHead() {
        if (elStage < IN_TEMPLE || elVar(ElVarBits.pedestal_head) == 1) return mes("Nothing interesting happens.")
        setElVar(ElVarBits.seen_pedestal, 1)
        setElVar(ElVarBits.wrong_head_on_pedestal, 1)
        // Authored (not Wiki): Lazim's later line is "...but it didn't fit properly."
        mes("The head doesn't fit the hollow properly.")
    }

    private suspend fun ProtectedAccess.clayOnPedestal() {
        if (elStage < IN_TEMPLE) return mes("Nothing interesting happens.")
        invDel(inv, ElObjs.soft_clay, 1)
        if (elVar(ElVarBits.pedestal_head) == 1) {
            // Wiki rewards: soft clay on the pedestal with the head in makes a camel mask.
            invAdd(inv, ElObjs.camel_mask, 1)
            return
        }
        setElVar(ElVarBits.seen_pedestal, 1)
        invAdd(inv, ElObjs.mould, 1)
        elSection(null, "Using soft clay on the pedestal")
    }

    private suspend fun ProtectedAccess.placeHead() {
        if (elStage < IN_TEMPLE || elVar(ElVarBits.pedestal_head) == 1) return mes("Nothing interesting happens.")
        invDel(inv, ElObjs.akth_head, 1)
        setElVar(ElVarBits.pedestal_head, 1)
        setElVar(ElVarBits.seen_pedestal, 1)
        // Saved before the vision: a chat closed part-way keeps the head placed and the stage.
        // Wiki: Lazim appears next to you after the vision.
        setElVar(ElVarBits.where_is_lazim, 2)
        if (elStage < HEAD_PLACED) setElStage(HEAD_PLACED)
        elSection(null, "Using the stone head (cavity) on the pedestal")
    }

    private val ProtectedAccess.allRooms: Boolean
        get() = elVar(ElVarBits.pedestal) and ROOM_BITS == ROOM_BITS

    private suspend fun ProtectedAccess.passBarrier() {
        if (!allRooms || elVar(ElVarBits.pedestal_head) == 0) {
            return mes("The barrier won't let you through.") // Authored (not Wiki).
        }
        elSection(null, "Pass through Magic barrier")
        // Wiki map: the barrier spans x 3103-3105 at y 9319 (tsv: 9318 <-> 9320).
        val x = player.coords.x.coerceIn(BARRIER_X)
        val z = if (player.coords.z <= BARRIER_Z) BARRIER_Z + 2 else BARRIER_Z
        telejump(CoordGrid(x, z, 1))
        // Quest Helper: 30 the puzzles, 40 once they're done and the barrier is passed (top floor).
        if (player.questState(ENAKHRAS_LAMENT) == 30) player.setQuestState(ENAKHRAS_LAMENT, 40)
    }

    /* Middle floor: the four rooms */

    private suspend fun ProtectedAccess.talkPentyn(npc: Npc) {
        if (elVar(ElVarBits.blood_room) == 1) {
            elNodes(npc, pentynTail().dropWhile { it !is Node.Select })
        } else {
            elSection(npc, "Talking to Pentyn")
        }
    }

    /** The lines after Pentyn eats (his thanks and the room hints). */
    private fun pentynTail(): List<Node> {
        val section = quest.section("Using food on Pentyn")
        val first = section.indexOfFirst { it is Node.Cond }
        return section.drop(first).dropWhile { it is Node.Cond }
    }

    private suspend fun ProtectedAccess.feedPentyn(npc: Npc, type: ObjType) {
        val obj = type.id
        if (elVar(ElVarBits.blood_room) == 1) return mes("Nothing interesting happens.")
        val reaction: String? =
            when (obj) {
                ElObjs.bread.id -> "If the player gives bread:"
                in ElObjs.pizzas.map { it.id } -> "If the player gives pizza:"
                ElObjs.cake.id,
                ElObjs.chocolate_cake.id -> "If the player gives cake:"
                in ElObjs.potatoes_topped.map { it.id } -> "If the player gives a baked potato with toppings:"
                in ElObjs.pies.map { it.id } -> null
                ElObjs.potato_baked.id -> "If the player gives a baked potato:"
                ElObjs.cabbage.id -> "If the player gives cabbage:"
                in ElObjs.half_eaten.map { it.id } -> "If the player gives something half-eaten:"
                else -> "If the player gives anything else he doesn't like:"
            }
        val accepted =
            obj == ElObjs.bread.id || obj == ElObjs.cake.id || obj == ElObjs.chocolate_cake.id ||
                obj in ElObjs.pizzas.map { it.id } || obj in ElObjs.potatoes_topped.map { it.id } ||
                obj in ElObjs.pies.map { it.id }
        val section = quest.section("Using food on Pentyn")
        val first = section.indexOfFirst { it is Node.Cond }
        val conds = section.drop(first).takeWhile { it is Node.Cond }.map { it as Node.Cond }
        val nodes = ArrayList<Node>(section.take(first))
        conds.firstOrNull { it.text == reaction }?.let { nodes += it.children }
        if (accepted) {
            nodes += pentynTail()
        } else {
            conds.firstOrNull { it.text == "After giving him something he rejected:" }?.let { nodes += it.children }
        }
        if (accepted) {
            if (invTotal(inv, type) == 0) return
            invDel(inv, type, 1)
            setElVar(ElVarBits.blood_room, 1)
        }
        elNodes(npc, nodes)
    }

    private suspend fun ProtectedAccess.castOn(spellObj: ObjType): Boolean {
        val spell = spells.getObjSpell(spellObj) ?: return false
        if (runes.attemptCast(player, spell) is CastResult.Failure) return false
        anim(ElSeqs.cast)
        statAdvance(stats.magic, spell.castXp * xpMods.get(player, stats.magic))
        delay(2)
        return true
    }

    private suspend fun ProtectedAccess.meltFountain(spell: ObjType) {
        if (elStage < IN_TEMPLE || elVar(ElVarBits.ice_room) == 1) return
        if (!castOn(spell)) return
        setElVar(ElVarBits.ice_room, 1)
        elSection(null, "Cast Fire Bolt, Blast, Wave, or Surge on Crust of ice")
    }

    private suspend fun ProtectedAccess.clearFurnace(spell: ObjType) {
        if (elStage < IN_TEMPLE || elVar(ElVarBits.smoke_room) == 1) return
        if (!castOn(spell)) return
        setElVar(ElVarBits.smoke_room, 1)
        elSection(null, "Casting Wind Bolt, Blast, Wave, or Surge on Furnace grate")
    }

    private suspend fun ProtectedAccess.investigateBrazier(loc: BoundLocInfo) {
        val index = ElLocs.braziers.indexOfFirst { it.id == loc.id }
        if (index < 0) return
        // Wiki: the Firemaking level (45) tells what burned there.
        if (stat(stats.firemaking) < FIREMAKING_LEVEL) {
            return mes("You can't tell what was burning here.") // Authored (not Wiki).
        }
        startDialogue { mesbox(BRAZIER_REMAINS[index]) }
    }

    private suspend fun ProtectedAccess.lightBrazier(index: Int) {
        if (elStage < IN_TEMPLE || elVar(ElVarBits.braziers[index]) == 1) return mes("Nothing interesting happens.")
        val candle = index == CANDLE_BRAZIER
        if (!candle && !carries(ElObjs.tinderbox)) return mes("You need a tinderbox to light the fire.") // Authored.
        val fuel = listOf(ElObjs.logs, ElObjs.oak_logs, ElObjs.willow_logs, ElObjs.maple_logs, ElObjs.lit_candle, ElObjs.coal)[index]
        invDel(inv, fuel, 1)
        setElVar(ElVarBits.braziers[index], 1)
        // Before the box: closing it on the sixth brazier left the shadow room unsolved for good.
        if (ElVarBits.braziers.all { elVar(it) == 1 }) setElVar(ElVarBits.shadow_room, 1)
        startDialogue { mesbox(BRAZIER_LIT[index]) }
    }

    /* Top floor: the Boneguards, Enakhra, the wall */

    private suspend fun ProtectedAccess.talkFirstBoneguard(npc: Npc) {
        var attack = false
        elSection(npc, "Talking to the first Boneguard", elHooks(actions = mapOf("The Boneguard attacks the player." to { attack = true })))
        if (attack) boneguardHit()
    }

    private fun ProtectedAccess.boneguardHit() {
        player.queueHit(delay = 1, type = HitType.Typeless, damage = random.of(1, BONEGUARD_MAX_HIT))
    }

    private suspend fun ProtectedAccess.crumbleBoneguard() {
        val stage = elStage
        if (stage < HEAD_PLACED || stage >= BONEGUARD_FREED) return mes("Nothing interesting happens.")
        if (!castOn(ElObjs.spell_crumble)) return
        setElStage(BONEGUARD_FREED)
        elSection(null, "Casting crumble undead on the Boneguard")
        // Wiki: "please bury the five big bones it has left behind".
        player.invAddOrDrop(objRepo, ElObjs.big_bones, BIG_BONES)
    }

    private fun ProtectedAccess.climbBones(npc: Npc) {
        if (elStage < BONEGUARD_FREED) return
        val at = npc.coords
        val dest = if (player.coords.z > at.z) at.translate(0, -2) else at.translate(0, 2)
        telejump(collision.nearestWalkable(dest, 2))
    }

    private suspend fun ProtectedAccess.talkEnakhra(npc: Npc) {
        elSection(npc, if (elStage < HELPING) "Talking to Enakhra before the second Boneguard" else "Talking to Enakhra after the second Boneguard")
    }

    private suspend fun ProtectedAccess.talkAkthBoneguard(npc: Npc) {
        when (val stage = elStage) {
            in BONEGUARD_FREED until HELPING -> askForHelp(npc)
            HELPING -> elNodes(npc, wallMenu())
            WALL_BUILT -> freeAkthanakos(npc, "Talking to the Boneguard after finishing the wall")
            else -> if (stage < BONEGUARD_FREED) askForHelp(npc)
        }
    }

    private suspend fun ProtectedAccess.talkAkthFreed(npc: Npc) {
        if (elStage == WALL_BUILT) freeAkthanakos(npc, "Talking to Akthanakos before finishing the cutscene")
    }

    /** "About this wall..." and the rest of his menu (the second talk on). */
    private fun wallMenu(): List<Node> =
        quest.branch("Talk to the second Boneguard", "Why did you attack me?").dropWhile { it !is Node.Select }

    private suspend fun ProtectedAccess.askForHelp(npc: Npc) {
        setElVar(ElVarBits.seen_larger_boneguard, 1)
        val praying = elVar(ElVarBits.protect_from_melee) == 1
        var hit = false
        val attackBranch = quest.branch("Talk to the second Boneguard", "Why did you attack me?")
        val nodes =
            quest
                .section("Talk to the second Boneguard")
                .replaceOption("Who's trapped you in this form?", attackBranch.fromLine("Who's trapped you in this form?"))
                // Wiki: "Same as above from" his treasure question (the attack branch's line).
                .replaceOption(
                    "Of course, I'll help you out.",
                    attackBranch.fromLine("Of course, I'll help you out. But first of all, do you have any treasure?"),
                )
        val hooks =
            elHooks(
                conditions =
                    mapOf(
                        "If the player does not have protect from melee enabled:" to { !praying },
                        "If the player has protect from melee enabled:" to { praying },
                    ),
                actions = mapOf("The Boneguard attacks the player once." to { hit = true }),
            )
        elNodes(npc, nodes, hooks)
        if (hit) boneguardHit()
        if (praying && elStage in BONEGUARD_FREED until HELPING) {
            setElVar(ElVarBits.helps_akthanakos, 1)
            setElStage(HELPING)
        }
    }

    private suspend fun ProtectedAccess.freeAkthanakos(npc: Npc, section: String) {
        val full = inv.isFull()
        var cutscene = false
        val hooks =
            elHooks(
                conditions = mapOf("If the player has no inventory space:" to { full }),
                actions =
                    mapOf(
                        "The Boneguard turns into Akthanakos." to { setElVar(ElVarBits.akthanakos_form, 1) },
                        "Continues with Enakhra cutscene." to { cutscene = true },
                    ),
            )
        elSection(npc, section, hooks)
        setElVar(ElVarBits.akthanakos_form, 1)
        if (!cutscene || full) return
        finish()
    }

    private suspend fun ProtectedAccess.finish() {
        if (elStage >= COMPLETE) return
        invAdd(inv, ElObjs.camulet, 1)
        setElVar(ElVarBits.enakhra_form, 1)
        setElVar(ElVarBits.largewall, WALL_FALLEN)
        elSection(null, "Enakhra cutscene")
        // Wiki: both teleport away to fight in the North (no multinpc child shows at 2).
        setElVar(ElVarBits.enakhra_form, GONE)
        setElVar(ElVarBits.akthanakos_form, GONE)
        for (stat in listOf(stats.crafting, stats.mining, stats.firemaking, stats.magic)) {
            statAdvance(stat, REWARD_XP_TENTHS / 10.0 * xpMods.get(player, stat))
        }
        completeQuest(ENAKHRAS_LAMENT)
    }

    private fun ProtectedAccess.takeRock() {
        if (elStage != HELPING || elVar(ElVarBits.largewall) >= WALL_LOADS) return mes("Nothing interesting happens.")
        if (carries(ElObjs.sandstone_medium)) return mes("You already have a block to add to the wall.") // Authored.
        if (inv.isFull()) return mes("You don't have enough inventory space.")
        invAdd(inv, ElObjs.sandstone_medium, 1)
        val taken = elVar(ElVarBits.largewall) + elVar(ElVarBits.wall_needs_trimming) + 1
        setElVar(ElVarBits.rubble_limit, RUBBLE_SHOWN[taken.coerceAtMost(WALL_LOADS) - 1])
    }

    private suspend fun ProtectedAccess.stoneOnWall() {
        if (elStage != HELPING || elVar(ElVarBits.largewall) >= WALL_LOADS) return mes("Nothing interesting happens.")
        if (elVar(ElVarBits.wall_needs_trimming) == 1) return mes("You need to trim the stone first.") // Authored.
        invDel(inv, ElObjs.sandstone_medium, 1)
        setElVar(ElVarBits.wall_needs_trimming, 1)
        elSection(null, "Using sandstone on the wall")
    }

    private suspend fun ProtectedAccess.trimWall() {
        if (elStage != HELPING || elVar(ElVarBits.wall_needs_trimming) == 0) return mes("Nothing interesting happens.")
        anim(ElSeqs.chisel)
        delay(2)
        setElVar(ElVarBits.wall_needs_trimming, 0)
        val loads = elVar(ElVarBits.largewall) + 1
        setElVar(ElVarBits.largewall, loads)
        // The last load builds the wall even if the chat is closed (the chisel then had nothing
        // left to trim, so the quest stalled).
        commitOnClose({ if (loads >= WALL_LOADS && elStage == HELPING) setElStage(WALL_BUILT) }) {
            elSection(null, "Using chisel on the wall")
            if (loads >= WALL_LOADS) elSection(null, "Finishing the wall")
        }
    }

    /* The Camulet */

    private suspend fun ProtectedAccess.rubCamulet() {
        val used = elVar(ElVarBits.camulet_charge)
        if (used != UNLIMITED && used >= CAMULET_CHARGES) {
            return mes("Your Camulet has run out of charges.") // Authored (not Wiki).
        }
        if (AreaBlocks.teleportBlocked(player)) return
        // Wiki "Wilderness": teleports don't work above level 20 (not on the level-30 list).
        if (WildernessLevel.of(player.coords) > WildernessLevel.TELEPORT_MAX) {
            mes(WildernessLevel.refusal(WildernessLevel.TELEPORT_MAX))
            return
        }
        anim(ElSeqs.teleport)
        delay(3)
        telejump(collision.nearestWalkable(CAMULET_DEST, 2))
        // Desert Medium: "Teleport to Enakhra's Temple with the Camulet."
        diaries.complete(player, DiaryTask.DesertCamulet)
        if (used != UNLIMITED) {
            setElVar(ElVarBits.camulet_charge, used + 1)
            // Wiki changelog: teleporting tells you the charges left (wording authored).
            mes("Your Camulet has ${CAMULET_CHARGES - used - 1} charges left.")
        }
    }

    private fun ProtectedAccess.checkCamulet() {
        val used = elVar(ElVarBits.camulet_charge)
        // Authored wording (not Wiki).
        if (used == UNLIMITED) mes("Your Camulet has unlimited charges.") else mes("Your Camulet has ${CAMULET_CHARGES - used} charges left.")
    }

    private fun ProtectedAccess.rechargeCamulet() {
        val used = elVar(ElVarBits.camulet_charge)
        // Wiki: no dung is wasted on a full (or unlimited) Camulet.
        if (used == 0 || used == UNLIMITED) return mes("Your Camulet is already fully charged.") // Authored wording.
        invDel(inv, ElObjs.dung, 1)
        invAdd(inv, ElObjs.bucket, 1)
        setElVar(ElVarBits.camulet_charge, 0)
        mes("You recharge your Camulet.") // Authored wording.
    }

    companion object {
        const val SIGIL_SECTION = "Placing sigil in the door"
        const val ROOM_BITS = 0b1111
        const val FIREMAKING_LEVEL = 45
        const val CANDLE_BRAZIER = 4
        const val BONEGUARD_MAX_HIT = 5
        const val BIG_BONES = 5
        const val WALL_LOADS = 3
        /** `enakh_largewall_multivar` 4: the wall's falling child. */
        const val WALL_FALLEN = 4
        /** Enakhra / Akthanakos form with no multinpc child (both gone north). */
        const val GONE = 2
        const val REWARD_XP_TENTHS = 70000
        /** `enakh_camulet_charge` holds charges used (0-4); 7 = Lazim's unlimited upgrade. */
        const val CAMULET_CHARGES = 4
        const val UNLIMITED = 7
        const val BARRIER_Z = 9318
        val BARRIER_X = 3103..3105

        /** Wiki teleport spot: inside the temple by Lazim and the pedestal. */
        val CAMULET_DEST = CoordGrid(3105, 9315, 1)

        /** `enakh_rubble_limit` after 1 / 2 / 3 blocks taken (multiloc: 2 bricks, 1 brick, none). */
        val RUBBLE_SHOWN = listOf(2, 4, 5)

        /** Sand pile (level 1) -> its secret entrance bit -> the surface spot (loc_transports.tsv). */
        val SAND_PILES: List<Triple<CoordGrid, () -> VarBitType, CoordGrid>> =
            listOf(
                Triple(CoordGrid(3125, 9329, 1), { ElVarBits.boulder_e }, CoordGrid(3194, 2926, 0)),
                Triple(CoordGrid(3121, 9289, 1), { ElVarBits.boulder_s }, CoordGrid(3189, 2889, 0)),
                Triple(CoordGrid(3080, 9306, 1), { ElVarBits.boulder_w }, CoordGrid(3146, 2909, 0)),
                Triple(CoordGrid(3088, 9335, 1), { ElVarBits.boulder_n }, CoordGrid(3148, 2938, 0)),
            )

        /** "Investigating Braziers", by brazier (logs, oak, willow, maple, candle, coal). */
        val BRAZIER_REMAINS =
            listOf(
                "It looks like there was once a normal log fire burning here.",
                "It looks like there was once an oak fire burning here.",
                "It looks like there was once a willow log fire burning here.",
                "It looks like there was once a maple log fire burning here.",
                "It looks like there was once a candle burning here.",
                "It looks like there was once a coal fire burning here.",
            )

        /** "Using items on Braziers". */
        val BRAZIER_LIT =
            listOf(
                "You place the logs in the brazier, and carefully light them.",
                "You place the oak logs in the brazier, and carefully light them.",
                "You place the willow logs in the brazier, and carefully light them.",
                "You place the maple logs in the brazier, and carefully light them.",
                "You place the lit candle carefully in the brazier.",
                "You place the coal in the brazier, and carefully light it.",
            )
    }
}
