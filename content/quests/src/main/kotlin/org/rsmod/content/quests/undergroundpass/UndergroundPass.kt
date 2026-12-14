package org.rsmod.content.quests.undergroundpass

import jakarta.inject.Inject
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onApLoc1
import org.rsmod.api.script.onApLocT
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.biohazard.Biohazard.Companion.BIOHAZARD
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDigSpots
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.passThroughWall
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestBranch
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Underground Pass (OSRS Wiki). Cache quest varp `upass`, end state 11 (Biohazard and 25 Ranged).
 * The cache's npc multis fix the stage numbers: the caged unicorn shows at 0-4 (crushed = 5), the
 * pass npcs (Iban, his disciples, the demons, Kardia, the half-soulless, slaves) at 0-9 and the
 * Dark Mage gains "Staves" at 11, so:
 * 1 King Lathas; 2 Koftik outside the pass; 3 across the guide-rope bridge (fire arrow); 4 down
 * the Well of Iban (all four orbs of light destroyed in the furnace); 5 unicorn crushed (railing on
 * the boulder); 6 Doors of Iban open (three paladins' badges and the unicorn horn in the well);
 * 7 Niloof; 8 Doll of Iban from Kardia's chest (cat distraction); 9 inside Iban's temple with the
 * finished doll (shadow, ashes, Kalrag's venom, dove); 10 doll thrown into the Well of Voyage
 * (Iban's staff); 11 King Lathas, done.
 *
 * Side state uses the cache's `ibanmulti` varbits where multis read them: `upass_caveorb_N` hides
 * orb N once taken, `upass_paladinbadge_N` hides paladin N once his badge is in the well (the
 * Wiki's no-respawn change), `upass_gavecat` hides the cat, `upass_venom_on_doll` hides Kalrag, and
 * `upass_*_on_doll` are the doll's four parts. Server varp `upass_progress` holds the rest.
 *
 * Simplified: no Agility failures or trap damage while walking (the swamp, grid pit tiles and
 * wall traps are inert; searching odd markings / flat rocks can still hurt); Iban doesn't attack
 * in his temple; the Diary of Randas and the History of Iban have no book interface; Kamen's brew
 * drains 4 Agility but deals no damage (Wiki: since Song of the Elves); after the doll goes into
 * the well, Koftik's closing conversation plays at once and the player lands outside the pass.
 * The pass is the static map (not an instance), so the quest npcs are spawned there for everyone;
 * positions the Wiki doesn't give (the grid / maze / lair Koftiks, the boulder, the cat, the
 * paladins round their fire) are authored. Pass obstacles nothing gates (rockslides, ledges, stone
 * bridges, pipes, broken bridges, lockpick gates, tunnels) are left to the generic obstacle and
 * transport fallbacks.
 */
class UndergroundPass
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(UndergroundPass::class.java, "underground_pass") }

    private val speakers by lazy {
        mapOf(
            "Koftik" to UpNpcs.koftik_vis,
            "Kardia" to UpNpcs.kardia_vis,
            "Iban" to UpNpcs.iban_vis,
            "Half-soulless" to UpNpcs.half_soulless_vis,
            "Sir Jerro" to UpNpcs.jerro_vis,
            "Sir Carl" to UpNpcs.carl_vis,
            "Witch's cat" to UpNpcs.cat_vis,
            "King Lathas" to UpNpcs.lathas_vis,
        )
    }

    override fun ScriptContext.startup() {
        JournalStages.register(UNDERGROUND_PASS) { journalStep(it) }
        // ::questcomplete only: Iban's staff and Klank's gauntlets are got mid-quest.
        QuestRewards.keepItems(
            UNDERGROUND_PASS,
            QuestRewards.KeptItem(UpObjs.iban_staff),
            QuestRewards.KeptItem(UpObjs.gauntlets),
        )
        // The real ending and ::questcomplete both grant through this.
        QuestRewards.register(UNDERGROUND_PASS) {
            statAdvance(stats.agility, REWARD_XP * xpMods.get(player, stats.agility))
            statAdvance(stats.attack, REWARD_XP * xpMods.get(player, stats.attack))
        }
        with(QuestTalk) {
            // Tagged: the start and the finish stay offered while Biohazard / Making History want him.
            default(npcTypes, UpNpcs.lathas_vis, UNDERGROUND_PASS, wants = { state == 0 || state == IBAN_DEAD }) {
                talkLathas(it)
            }
            forwardBase(npcTypes, UpNpcs.lathas, UpNpcs.lathas_vis)
        }

        // Koftik (one base per spot; the cache shows each while its varbit is 0).
        talkTo(UpNpcs.koftik_outside) { talkKoftikOutside(it) }
        talkTo(UpNpcs.koftik_bridge) { talkKoftikBridge(it) }
        talkTo(UpNpcs.koftik_grid) { runQuestSection(it, dialogue, "Talking to Koftik at the grid puzzle") }
        talkTo(UpNpcs.koftik_maze) { runQuestSection(it, dialogue, "Talking to Koftik after the stone bridge maze") }
        talkTo(UpNpcs.koftik_lair) { talkKoftikLair(it) }

        // Entrance, bridge and the first cave.
        locOp(UpLocs.cave_entrance, "Enter") { caveEntrance() }
        // The rope is across the river: fire from range (an ap-op), as the Wiki's "I can't reach that!" hints.
        onApLoc1(UpLocs.guide_rope) { if (isWithinApRange(it.loc, FIRE_REACH)) fireAtRope(it.loc) }
        locOp(UpLocs.bridge_lever, "Pull") { bridgeLever() }
        locOp(UpLocs.abandoned_gear, "Search") { searchGear() }
        for ((arrow, unlit) in UpObjs.arrowTiers) onOpHeldU(UpObjs.oily_cloth, arrow) { wrapArrow(arrow, unlit) }
        bindArrowLighting()
        onOpLocU(UpLocs.rope_swing_rock, UpObjs.rope) { ropeSwing() }
        locOp(UpLocs.odd_markings, "Search") { oddMarkings() }
        locOp(UpLocs.flat_rock, "Search") { runFlatRock(searching = true, rock = it) }
        onOpLocU(UpLocs.flat_rock, UpObjs.plank) { runFlatRock(searching = false, rock = it.loc) }
        locOp(UpLocs.log_trap_rock, "Search") { orbTrap() }
        locOp(UpLocs.orb, "Take") { takeOrb(it) }
        for (orb in UpObjs.orbs) {
            onOpLocU(UpLocs.furnace, orb) { destroyOrb(orb) }
            onOpLocU(UpLocs.well_of_iban, orb) { runQuestSection(null, dialogue, "Using an orb on the well") }
        }
        locOp(UpLocs.well_of_iban, "Climb-down") { climbWell() }

        // Below the well: cells, crate, the unicorn.
        locOp(UpLocs.food_crate, "Search") { searchFoodCrate() }
        locOp(UpLocs.unicorn_pipe, "Squeeze-through") { unicornPipe(it) }
        for ((index, slave) in UpNpcs.slaves.withIndex()) {
            onOpNpc1(slave) { runQuestSection(it.npc, dialogue, "Slave ${index + 1}") }
            // The slaves are caged behind railing: talked to through the bars (npc_barriers.tsv).
        }
        onOpLocU(UpLocs.loose_mud, UpObjs.spade) { digMud() }
        // The mud is two diagonal tiles; only 2545,2863 passes the walk reach (reach sweep):
        // the other is used from an adjacent tile with line of sight (ap).
        onApLocT(UpLocs.loose_mud, components.inv_items) {
            if (!isWithinApRange(it.loc, 1)) return@onApLocT
            if (it.objType?.id == UpObjs.spade.id) digMud() else mes("Nothing interesting happens.")
        }
        QuestDigSpots.register {
            if (coords.chebyshevDistance(MUD_DIG) > 1) return@register false
            digMud()
            true
        }
        locOp(UpLocs.unicorn_cage, "Search") { searchUnicornCage() }
        locOp(UpLocs.smashed_cage, "Search") { searchUnicornCage() }
        require(onNpcOpLabel(npcTypes, UpNpcs.boulder, "Push") { pushBoulder() })

        // The paladins, the well and the Doors of Iban.
        for (paladin in UpNpcs.paladins) onOpNpc1(paladin) { talkPaladin(it.npc) }
        locOp(UpLocs.blood_well, "Search") { mes("A strange inscription is carved into the well.") } // Authored (not Wiki).
        for (badge in UpObjs.badges) onOpLocU(UpLocs.blood_well, badge) { throwBadge(badge) }
        onOpLocU(UpLocs.blood_well, UpObjs.unicorn_horn) { throwHorn() }
        for (door in UpLocs.iban_doors) locOp(door, "Open") { doorsOfIban() }

        // Iban's lair and the dwarves below it.
        locOp(UpLocs.tunnel_down, "Descend") { tunnel(it, down = true) }
        locOp(UpLocs.tunnel_up, "Ascend") { tunnel(it, down = false) }
        talkTo(UpNpcs.niloof) { talkNiloof(it) }
        talkTo(UpNpcs.klank) { talkKlank(it) }
        talkTo(UpNpcs.kamen) { talkKamen(it) }
        locOp(UpLocs.brew_barrel, "Search") { brewBarrel() }
        onOpLocU(UpLocs.brew_barrel, UpObjs.bucket) { brewBarrel() }

        // Kardia and the doll.
        locOp(UpLocs.witch_door, "Open") { witchDoor(it) }
        locOp(UpLocs.witch_window, "Search") { witchWindow() }
        locOp(UpLocs.witch_chest, "Open") { witchChest() }
        onOpNpc1(UpNpcs.kardia) {
            val hooks = SimpleQuestHooks(conditions = mapOf("Trying to talk to the witch:" to { true }))
            runQuestSection(it.npc, dialogue, "Distracted witch", hooks)
        }
        onOpNpc1(UpNpcs.cat) { pickUpCat() }
        onOpNpc3(UpNpcs.cat) { talkCat(it.npc) }
        onHeldOpLabel(objTypes, UpObjs.doll, "Search") { searchDoll() }
        onOpHeldU(UpObjs.doll, UpObjs.ashes) { smear(UpObjs.ashes, UpVarBits.ashes_on_doll, "Ashes") }
        onOpHeldU(UpObjs.doll, UpObjs.dove) { smear(UpObjs.dove, UpVarBits.dove_on_doll, "Dove") }
        onOpHeldU(UpObjs.doll, UpObjs.shadow) { smear(UpObjs.shadow, UpVarBits.shadow_on_doll, "Shadow") }

        // Iban's ashes, shadow and dove.
        for (tomb in UpLocs.tombs) {
            locOp(tomb, "Search") { searchTomb() }
            onOpLocU(tomb, UpObjs.dwarf_brew) { pourBrew() }
            onOpLocU(tomb, UpObjs.tinderbox) { lightTomb() }
        }
        locOp(UpLocs.shadow_chest, "Open") { shadowChest() }
        locOp(UpLocs.dove_cage, "Search") { doveCage() }
        locOp(UpLocs.soulless_cage, "Search") { soullessCage() }

        // Iban's temple.
        onOpNpc1(UpNpcs.disciple) { talkDisciple(it.npc) }
        for (door in UpLocs.temple_doors) locOp(door, "Open") { templeDoor() }
        locOp(UpLocs.well_of_voyage, "Search") { wellOfVoyage() }
        onOpLocU(UpLocs.well_of_voyage, UpObjs.doll) { wellOfVoyage() }

        onEvent<NpcKilledEvent> { npcKilled(this) }
    }

    private fun ScriptContext.talkTo(npc: NpcType, action: suspend ProtectedAccess.(Npc) -> Unit) {
        require(onNpcOpLabel(npcTypes, npc, "Talk-to", action)) { "Underground Pass: ${npc.id} has no Talk-to" }
    }

    private fun ScriptContext.locOp(
        loc: LocType,
        label: String,
        action: suspend ProtectedAccess.(BoundLocInfo) -> Unit,
    ) {
        require(onLocOpLabel(locTypes, loc, label, action)) { "Underground Pass: loc ${loc.id} has no $label" }
    }

    /* Vars */

    private val ProtectedAccess.state: Int
        get() = player.questState(UNDERGROUND_PASS)

    private fun ProtectedAccess.advance(stage: Int) {
        if (state < stage) player.setQuestState(UNDERGROUND_PASS, stage)
    }

    private fun Player.flag(bit: Int): Boolean = vars[UpVarps.progress] and bit != 0

    /**
     * The journal snapshot within a stage, from `upass_progress`, the `ibanmulti` varbits (orbs,
     * badges, cat, doll parts) and what you carry; places only where the code itself lands you
     * (the pass entrance, the dwarf outpost tunnel). The Doll of Iban stage follows the Wiki's
     * order: shadow, ashes, venom, dove, then the robes. Walking the pass's sections leaves no
     * trace (earliest step). `null`: the pins.
     */
    private fun journalStep(player: Player): Int? {
        val here = player.coords
        val near = { spot: CoordGrid -> here.level == spot.level && here.chebyshevDistance(spot) <= NEAR_RADIUS }
        val carried = { obj: ObjType -> obj in player.inv }
        val bitSet = { varbit: VarBitType -> player.vars[varbit] != 0 }
        return when (player.questState(UNDERGROUND_PASS)) {
            KOFTIK_MET ->
                when {
                    player.flag(KOFTIK_BRIDGE) -> 5
                    near(PASS_START) -> 4
                    else -> 3
                }
            BRIDGE_CROSSED -> {
                val orbs = UpVarBits.orbs.indices.count {
                    bitSet(UpVarBits.orbs[it]) || player.flag(ORB_DESTROYED[it])
                }
                when {
                    ORB_DESTROYED.all { player.flag(it) } -> 20
                    orbs > 0 -> 14 + orbs
                    player.flag(ROPE_TIED) -> 9
                    carried(UpObjs.plank) -> 8
                    else -> 7
                }
            }
            WELL_DESCENDED ->
                when {
                    carried(UpObjs.railing) -> 29
                    bitSet(UpVarBits.crate_food) -> 22
                    else -> 21
                }
            UNICORN_CRUSHED ->
                when {
                    player.flag(HORN_IN_WELL) || UpVarBits.badges.any(bitSet) -> 34
                    UpObjs.badges.all(carried) -> 33
                    carried(UpObjs.unicorn_horn) -> 31
                    else -> 30
                }
            DOORS_OPEN ->
                when {
                    near(DWARF_OUTPOST) -> 37
                    bitSet(UpVarBits.seen_temple) -> 36
                    else -> 35
                }
            NILOOF_MET ->
                when {
                    bitSet(UpVarBits.gave_cat) -> 42
                    carried(UpObjs.cat) -> 41
                    player.flag(KLANK_GAVE) -> 39
                    else -> 38
                }
            DOLL_FOUND -> {
                val robes = { worn: Boolean ->
                    val held = if (worn) player.worn else player.inv
                    UpObjs.robe_top in held && UpObjs.robe_bottom in held
                }
                when {
                    !player.flag(SHADOW_FOUND) && !bitSet(UpVarBits.shadow_on_doll) && !carried(UpObjs.shadow) ->
                        if (UpObjs.amulets.all(carried)) 44 else 43
                    !player.flag(ASHES_FOUND) && !bitSet(UpVarBits.ashes_on_doll) && !carried(UpObjs.ashes) ->
                        if (carried(UpObjs.dwarf_brew)) 46 else 45
                    !bitSet(UpVarBits.venom_on_doll) -> 47
                    !player.flag(DOVE_FOUND) && !bitSet(UpVarBits.dove_on_doll) -> 48
                    robes(true) -> 53
                    robes(false) -> 52
                    else -> 50
                }
            }
            else -> null
        }
    }

    private fun ProtectedAccess.flag(bit: Int): Boolean = player.flag(bit)

    private fun ProtectedAccess.setFlag(bit: Int) {
        VarPlayerIntMapSetter.set(player, UpVarps.progress, player.vars[UpVarps.progress] or bit)
    }

    private fun ProtectedAccess.bit(varbit: VarBitType): Boolean = player.vars[varbit] != 0

    private fun ProtectedAccess.setBit(varbit: VarBitType, value: Int = 1) {
        VarPlayerIntMapSetter.set(player, varbit, value)
    }

    private fun ProtectedAccess.wears(obj: ObjType): Boolean = invTotal(worn, obj) > 0

    private fun ProtectedAccess.has(obj: ObjType): Boolean = carries(obj) || wears(obj)

    private fun ProtectedAccess.freeSlots(): Int = inv.freeSpace()

    private fun ProtectedAccess.hurt(damage: Int) {
        if (damage > 0) queueHit(0, HitType.Typeless, damage)
    }

    private fun ProtectedAccess.dollComplete(): Boolean =
        UpVarBits.doll_parts.all { bit(it) }

    private fun ProtectedAccess.wearsRobes(): Boolean = wears(UpObjs.robe_top) && wears(UpObjs.robe_bottom)

    private fun ProtectedAccess.wearsGauntlets(): Boolean = wears(UpObjs.gauntlets)

    /* King Lathas */

    private fun ProtectedAccess.canStart(): Boolean =
        player.isQuestComplete(BIOHAZARD) && stat(stats.ranged) >= RANGED_LEVEL

    private suspend fun ProtectedAccess.talkLathas(npc: Npc) {
        when {
            state == 0 && !canStart() ->
                startDialogue(npc) {
                    chatNpc(neutral, "Greetings adventurer. I may have a task for you once you've proven yourself further.") // Authored (not Wiki).
                }
            state == 0 -> {
                val hooks =
                    SimpleQuestHooks(
                        options =
                            mapOf(
                                "Yes." to {
                                    if (canStart()) {
                                        player.setQuestState(UNDERGROUND_PASS, STARTED)
                                        setBit(UpVarBits.lathas_met)
                                    }
                                }
                            )
                    )
                runQuestSection(npc, dialogue, "Starting off", hooks)
            }
            state == IBAN_DEAD -> finishQuest(npc)
            state >= COMPLETE -> runQuestSection(npc, dialogue, "Talking to King Lathas again (2)")
            else -> runQuestSection(npc, dialogue, "Talking to King Lathas again")
        }
    }

    private suspend fun ProtectedAccess.finishQuest(npc: Npc) {
        runQuestSection(npc, dialogue, "Finishing up")
        if (state != IBAN_DEAD) return
        // Wiki: all quest items are removed on completion.
        for (obj in UpObjs.questItems) {
            val count = invTotal(inv, obj)
            if (count > 0) invDel(inv, obj, count)
        }
        completeQuest(UNDERGROUND_PASS) // Rewards come from the reward hook.
    }

    /* Koftik */

    private suspend fun ProtectedAccess.talkKoftikOutside(npc: Npc?) {
        when {
            state == STARTED -> {
                val hooks =
                    SimpleQuestHooks(
                        options =
                            mapOf(
                                "I'll take my chances." to { advance(KOFTIK_MET) },
                                "Tell me more..." to { advance(KOFTIK_MET) },
                            )
                    )
                runQuestSection(npc, dialogue, "Talking to Koftik or attempting to enter the pass", hooks, speakers)
            }
            state == IBAN_DEAD ->
                runQuestSection(npc, dialogue, "Talking to Koftik outside the pass after killing Iban", speakers = speakers)
            else -> runQuestSection(npc, dialogue, "Talking to Koftik outside the pass again", speakers = speakers)
        }
    }

    private suspend fun ProtectedAccess.talkKoftikBridge(npc: Npc) {
        if (flag(KOFTIK_BRIDGE)) {
            runQuestSection(npc, dialogue, "Talking to Koftik after lowering the bridge")
            return
        }
        val room = freeSlots() > 0
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has no room in their inventory:" to { !room },
                        "If the player has room in their inventory:" to { room },
                    ),
                boxes =
                    mapOf(
                        "Koftik gives you some cloth. It's coated in an oily substance." to {
                            invAddOrDrop(objRepo, UpObjs.oily_cloth)
                            setFlag(KOFTIK_BRIDGE)
                            setBit(UpVarBits.koftik_chat)
                            false
                        }
                    ),
            )
        runQuestSection(npc, dialogue, "Talking to Koftik at the bridge", hooks)
    }

    private suspend fun ProtectedAccess.talkKoftikLair(npc: Npc) {
        if (flag(KOFTIK_LAIR)) {
            runQuestSection(npc, dialogue, "Talking to Koftik again")
            return
        }
        runQuestSection(npc, dialogue, "Talking to Koftik in Iban's Lair")
        setFlag(KOFTIK_LAIR)
    }

    /* Entrance and the bridge */

    private suspend fun ProtectedAccess.caveEntrance() {
        when {
            state == 0 -> mes("You have no reason to go in there.") // Wiki line (Iban's temple door) reused.
            state == STARTED -> talkKoftikOutside(null)
            else -> {
                runQuestSection(null, dialogue, "Entering the cave entrance")
                telejump(PASS_START)
            }
        }
    }

    private suspend fun ProtectedAccess.searchGear() {
        val talked = flag(KOFTIK_BRIDGE)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "Before talking to Koftik:" to { !talked },
                        "After talking to Koftik but with a full inventory:" to { talked && inv.isFull() },
                        "Taking one cloth:" to { talked && !inv.isFull() },
                    )
            )
        runQuestSection(null, dialogue, "Searching the abandoned equipment", hooks)
        if (talked && !inv.isFull()) invAdd(inv, UpObjs.oily_cloth)
    }

    private fun ProtectedAccess.wrapArrow(arrow: ObjType, unlit: ObjType) {
        invDel(inv, UpObjs.oily_cloth)
        invReplace(inv, arrow, 1, unlit)
        mes("You wrap the oily cloth around the arrow.") // Authored (not Wiki).
    }

    /** Unlit fire arrows light on any fire (the camp fire by Koftik in the pass). */
    private fun ScriptContext.bindArrowLighting() {
        val fires = locTypes.values.filter { it.name.equals("Fire", ignoreCase = true) }
        for (fire in fires) {
            for ((unlit, lit) in UpObjs.litTiers) onOpLocU(fire, unlit) { lightArrows(unlit, lit) }
        }
    }

    private fun ProtectedAccess.lightArrows(unlit: ObjType, lit: ObjType) {
        val count = invTotal(inv, unlit)
        if (count <= 0) return
        invDel(inv, unlit, count)
        invAdd(inv, lit, count)
        mes("You light the arrow${if (count == 1) "" else "s"} in the fire.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.wieldsBow(): Boolean {
        val weapon = player.worn[Wearpos.RightHand.slot] ?: return false
        val name = objTypes[weapon].name.lowercase()
        return "bow" in name && "crossbow" !in name
    }

    /** A lit arrow from the quiver first, else the inventory; `null` if there is none. */
    private fun ProtectedAccess.litArrow(): Pair<ObjType, Boolean>? {
        for (lit in UpObjs.litArrows) {
            if (wears(lit)) return lit to true
        }
        for (lit in UpObjs.litArrows) {
            if (carries(lit)) return lit to false
        }
        return null
    }

    private suspend fun ProtectedAccess.fireAtRope(rope: BoundLocInfo) {
        val here = player.coords
        val otherSide = here.x < rope.coords.x
        val rightSpot =
            !otherSide && here.x - rope.coords.x in FIRE_RANGE && kotlin.math.abs(here.z - BRIDGE_Z) <= 2
        val bow = wieldsBow()
        val arrow = litArrow()
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "Without having a bow:" to { !bow },
                        "Without fire arrows:" to { bow && arrow == null },
                        "From the other side of the bridge:" to { bow && arrow != null && otherSide },
                        "From the wrong position:" to { bow && arrow != null && !otherSide && !rightSpot },
                        "From the right position:" to { bow && arrow != null && rightSpot },
                    )
            )
        val fired = bow && arrow != null && rightSpot
        if (fired) {
            val (lit, quiver) = arrow!!
            invDel(if (quiver) worn else inv, lit)
        }
        // The arrow is spent and the rope burns through: a chat closed on the way across still crosses.
        commitOnClose({
            if (fired) {
                telejump(BRIDGE_WEST)
                setBit(UpVarBits.found_bridge)
                advance(BRIDGE_CROSSED)
            }
        }) {
            runQuestSection(null, dialogue, "Firing arrows at the bridge", hooks)
        }
    }

    private suspend fun ProtectedAccess.bridgeLever() {
        var cross = false
        val hooks = SimpleQuestHooks(options = mapOf("Yes." to { cross = true }))
        runQuestSection(null, dialogue, "Pulling the lever to lower the bridge", hooks)
        if (cross) telejump(BRIDGE_EAST)
    }

    /* The pit, traps and orbs */

    private suspend fun ProtectedAccess.ropeSwing() {
        val west = player.coords.x <= ROPE_SWING_WEST.x + 1
        val tying = west && !flag(ROPE_TIED)
        val hooks =
            SimpleQuestHooks(
                conditions = mapOf("Tying the rope:" to { tying }, "Swinging back the other way:" to { !tying })
            )
        if (tying) {
            invDel(inv, UpObjs.rope)
            setFlag(ROPE_TIED)
        }
        runQuestSection(null, dialogue, "Rope swinging across", hooks)
        telejump(if (west) ROPE_SWING_EAST else ROPE_SWING_WEST)
    }

    /** Wiki: disarming can fail; trap odds are authored from Thieving. */
    private fun ProtectedAccess.disarms(): Boolean = random.of(100) < DISARM_BASE + stat(stats.thieving)

    private suspend fun ProtectedAccess.oddMarkings() {
        var success = false
        var tried = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If successfully disarmed:" to { success },
                        "If unsuccessfully disarmed:" to { !success },
                    ),
                options =
                    mapOf(
                        "Yes, I'll give it a go." to {
                            tried = true
                            success = disarms()
                        }
                    ),
            )
        runQuestSection(null, dialogue, "Odd markings", hooks)
        if (tried && !success) hurt(random.of(SPEAR_MIN, SPEAR_MAX)) // Wiki: 5 to 14 damage.
    }

    private suspend fun ProtectedAccess.runFlatRock(searching: Boolean, rock: BoundLocInfo) {
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf("Searching the rock:" to { searching }, "Crossing the rock with a plank:" to { !searching })
            )
        runQuestSection(null, dialogue, "Flat rock", hooks)
        if (!searching) {
            val at = rock.coords
            val dx = Integer.signum(at.x - player.coords.x)
            val dz = Integer.signum(at.z - player.coords.z)
            telejump(at.translate(dx, dz))
        }
    }

    private suspend fun ProtectedAccess.orbTrap() {
        val orb = UpObjs.orbs[0]
        if (carries(orb) || flag(ORB_DESTROYED[0])) {
            mes("You no longer feel the need to mess around with this.")
            return
        }
        var tried = false
        var success = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If successfully disarmed with a full inventory:" to { success && inv.isFull() },
                        "If successfully disarmed with free space in the inventory:" to { success && !inv.isFull() },
                        "If unsuccessfully disarmed:" to { !success },
                        "While already having the orb in your inventory:" to { false },
                    ),
                options =
                    mapOf(
                        "Yes, I'll give it a go." to {
                            tried = true
                            success = disarms()
                        }
                    ),
                boxes =
                    mapOf(
                        "You succeed at disarming the trap. You take the orb. You hear the trap resetting itself as you do so." to {
                            invAdd(inv, orb)
                            setBit(UpVarBits.orbs[0])
                            false
                        }
                    ),
            )
        runQuestSection(null, dialogue, "Flat rock beneath an orb", hooks)
        if (tried && !success) hurt(random.of(LOG_MIN, LOG_MAX)) // Wiki: 6 to 13 damage.
    }

    private suspend fun ProtectedAccess.takeOrb(loc: BoundLocInfo) {
        val index = ORB_SPOTS.indexOfFirst { it.x == loc.coords.x && it.z == loc.coords.z }
        if (index < 0) return
        if (index == 0) {
            orbTrap()
            return
        }
        val orb = UpObjs.orbs[index]
        when {
            carries(orb) -> runQuestSection(null, dialogue, "Trying to pick up duplicate orbs of light")
            inv.isFull() -> mes("You don't have enough inventory space to take the orb.") // Authored (not Wiki).
            else -> {
                invAdd(inv, orb)
                setBit(UpVarBits.orbs[index])
            }
        }
    }

    private suspend fun ProtectedAccess.destroyOrb(orb: ObjType) {
        val index = UpObjs.orbs.indexOf(orb)
        invDel(inv, orb)
        setFlag(ORB_DESTROYED[index])
        runQuestSection(null, dialogue, "Destroying the orbs in the furnace")
    }

    /** An orb taken (so hidden) but neither carried nor destroyed was lost: put it back. */
    private fun ProtectedAccess.restoreLostOrbs() {
        for ((index, orb) in UpObjs.orbs.withIndex()) {
            if (bit(UpVarBits.orbs[index]) && !flag(ORB_DESTROYED[index]) && !carries(orb)) {
                setBit(UpVarBits.orbs[index], 0)
            }
        }
    }

    private suspend fun ProtectedAccess.climbWell() {
        if (ORB_DESTROYED.any { !flag(it) }) {
            restoreLostOrbs()
            runQuestSection(null, dialogue, "Trying to climb down the well before destroying the orbs")
            return
        }
        runQuestSection(null, dialogue, "Climbing down the well")
        telejump(WELL_BOTTOM)
        advance(WELL_DESCENDED)
    }

    /* Below the well */

    private suspend fun ProtectedAccess.searchFoodCrate() {
        val taken = bit(UpVarBits.crate_food)
        val room = freeSlots() >= 4
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "Without 4 or more inventory spaces open:" to { !taken && !room },
                        "With 4 or more inventory spaces open:" to { !taken && room },
                        "Searching the crate again after getting the food:" to { taken },
                    )
            )
        runQuestSection(null, dialogue, "Searching crate", hooks)
        if (!taken && room) {
            invAdd(inv, UpObjs.salmon, 2)
            invAdd(inv, UpObjs.meat_pie, 2)
            setBit(UpVarBits.crate_food)
        }
    }

    private suspend fun ProtectedAccess.digMud() {
        runQuestSection(null, dialogue, "Digging the loose mud")
        telejump(MUD_TUNNEL)
    }

    /** The long pipe into the unicorn room (Shortest Path row 2419,9605 <-> 2412,9605). */
    private suspend fun ProtectedAccess.unicornPipe(pipe: BoundLocInfo) {
        if (pipe.coords.x !in UNICORN_PIPE_X) {
            mes("The pipe is blocked and can't be used.") // Wiki line (pipe shortcut) reused.
            return
        }
        runQuestSection(null, dialogue, "Crawling through the pipe into the unicorn room")
        telejump(if (player.coords.x >= UNICORN_PIPE_EAST.x - 1) UNICORN_PIPE_WEST else UNICORN_PIPE_EAST)
    }

    private suspend fun ProtectedAccess.searchUnicornCage() {
        if (state >= UNICORN_CRUSHED) {
            val has = carries(UpObjs.unicorn_horn) || flag(HORN_IN_WELL)
            val hooks =
                SimpleQuestHooks(
                    conditions =
                        mapOf(
                            "If the player has no room in their inventory:" to { !has && inv.isFull() },
                            "If the player has room in their inventory:" to { !has && !inv.isFull() },
                            "While already having the unicorn horn:" to { has },
                        )
                )
            runQuestSection(null, dialogue, "Searching smashed cage", hooks)
            if (!has && !inv.isFull()) invAdd(inv, UpObjs.unicorn_horn)
            return
        }
        val has = carries(UpObjs.railing)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has no room in their inventory:" to { !has && inv.isFull() },
                        "If the player has room in their inventory:" to { !has && !inv.isFull() },
                        "While already having a railing piece:" to { has },
                    )
            )
        runQuestSection(null, dialogue, "Searching the cage", hooks)
        if (!has && !inv.isFull()) invAdd(inv, UpObjs.railing)
    }

    private suspend fun ProtectedAccess.pushBoulder() {
        if (state >= UNICORN_CRUSHED) {
            mes("The boulder has already been pushed down the slope.") // Authored (not Wiki).
            return
        }
        val railing = carries(UpObjs.railing) && state in WELL_DESCENDED until UNICORN_CRUSHED
        val hooks =
            SimpleQuestHooks(
                conditions = mapOf("Without a railing piece:" to { !railing }, "With a railing piece:" to { railing })
            )
        runQuestSection(null, dialogue, "Pushing the boulder", hooks)
        if (railing) {
            setBit(UpVarBits.cave_unicorn)
            advance(UNICORN_CRUSHED)
        }
    }

    /* Paladins and the Doors of Iban */

    private suspend fun ProtectedAccess.talkPaladin(npc: Npc) {
        if (bit(UpVarBits.paladin_food)) {
            runQuestSection(npc, dialogue, "Talking to the paladins again after receiving supplies", speakers = speakers)
            return
        }
        val room = freeSlots() >= 7
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player doesn't have enough room in their inventory:" to { !room },
                        "If the player has 7 or more free inventory slots:" to { room },
                    ),
                boxes =
                    mapOf(
                        "The Paladin gives you some supplies." to {
                            for ((obj, count) in UpObjs.paladinSupplies) invAdd(inv, obj, count)
                            setBit(UpVarBits.paladin_food)
                            false
                        }
                    ),
            )
        runQuestSection(npc, dialogue, "Speaking to any of the paladins", hooks, speakers)
    }

    private suspend fun ProtectedAccess.throwBadge(badge: ObjType) {
        val index = UpObjs.badges.indexOf(badge)
        invDel(inv, badge)
        setBit(UpVarBits.badges[index])
        // The last item in opens the doors even if the chat is closed (the item is gone).
        commitOnClose({ if (offeringComplete()) advance(DOORS_OPEN) }) {
            runQuestSection(null, dialogue, BADGE_SECTIONS[index])
            checkWellOffering()
        }
    }

    private suspend fun ProtectedAccess.throwHorn() {
        invDel(inv, UpObjs.unicorn_horn)
        setFlag(HORN_IN_WELL)
        commitOnClose({ if (offeringComplete()) advance(DOORS_OPEN) }) {
            runQuestSection(null, dialogue, "Unicorn Horn")
            checkWellOffering()
        }
    }

    private fun ProtectedAccess.offeringComplete(): Boolean =
        state < DOORS_OPEN && flag(HORN_IN_WELL) && UpVarBits.badges.all { bit(it) }

    private suspend fun ProtectedAccess.checkWellOffering() {
        if (!offeringComplete()) return
        runQuestSection(null, dialogue, "After throwing all 4 items in")
        advance(DOORS_OPEN)
    }

    private suspend fun ProtectedAccess.doorsOfIban() {
        if (player.coords.level == LAIR_LEVEL) {
            telejump(IBAN_DOORS_PASS)
            return
        }
        val open = state >= DOORS_OPEN
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf("Before throwing all 4 items in:" to { !open }, "After unlocking the doors:" to { open })
            )
        runQuestSection(null, dialogue, "Opening the door", hooks)
        if (!open) return
        telejump(IBAN_DOORS_LAIR)
        if (!bit(UpVarBits.seen_temple)) {
            setBit(UpVarBits.seen_temple)
            runQuestSection(null, dialogue, "Iban's temple cutscene")
        }
    }

    /* Iban's lair: tunnels and dwarves */

    private suspend fun ProtectedAccess.tunnel(loc: BoundLocInfo, down: Boolean) {
        val dest = TUNNELS.minByOrNull { (from, _) -> from.chebyshevDistance(loc.coords) }?.second ?: return
        val hooks = SimpleQuestHooks(conditions = mapOf("Going down:" to { down }, "Going back up:" to { !down }))
        runQuestSection(null, dialogue, "Tunnel to the dwarf outpost", hooks)
        telejump(dest)
    }

    private suspend fun ProtectedAccess.talkNiloof(npc: Npc) {
        when {
            state >= IBAN_DEAD -> runQuestSection(npc, dialogue, "Talking to Niloof after killing Iban")
            state == TEMPLE_ENTERED -> niloofDoll(npc, "Talking to Niloof after encountering Iban")
            state == DOLL_FOUND && (!flag(NILOOF_DOLL) || !carries(UpObjs.doll)) -> {
                niloofDoll(npc, "Returning to Niloof")
                setFlag(NILOOF_DOLL)
            }
            state == DOORS_OPEN -> {
                runQuestSection(npc, dialogue, "Talking to Niloof")
                advance(NILOOF_MET)
            }
            else -> runQuestSection(npc, dialogue, "Talking to Niloof again")
        }
    }

    /** Niloof hands back a lost doll (and book). */
    private suspend fun ProtectedAccess.niloofDoll(npc: Npc, section: String) {
        val doll = carries(UpObjs.doll)
        val book = carries(UpObjs.history)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "Without the doll of Iban or book:" to { !doll },
                        "With the doll and book:" to { doll },
                        "If the player lost the doll:" to { !doll },
                        "If the player also lost the book:" to { !book },
                        "With a full inventory:" to { inv.isFull() },
                        "With open inventory space:" to { !inv.isFull() },
                    ),
                boxes =
                    mapOf(
                        "Niloof gives you the doll." to {
                            invAdd(inv, UpObjs.doll)
                            false
                        },
                        "Niloof gives you a book." to {
                            if (!carries(UpObjs.history)) invAdd(inv, UpObjs.history)
                            false
                        },
                    ),
            )
        runQuestSection(npc, dialogue, section, hooks)
    }

    private suspend fun ProtectedAccess.talkKlank(npc: Npc) {
        if (flag(KLANK_GAVE)) {
            val rich = invTotal(inv, UpObjs.coins) >= GAUNTLET_PRICE
            val hooks =
                SimpleQuestHooks(
                    conditions = mapOf("Without enough coins:" to { !rich }),
                    options =
                        mapOf(
                            "Okay then, I'll take a pair." to {
                                if (rich) {
                                    invDel(inv, UpObjs.coins, GAUNTLET_PRICE)
                                    invAddOrDrop(objRepo, UpObjs.gauntlets)
                                }
                            }
                        ),
                )
            runQuestSection(npc, dialogue, "Talking to Klank again", hooks)
            return
        }
        val owns = has(UpObjs.gauntlets)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "Without having Klank's gauntlets in the inventory:" to { !owns },
                        "Without room in the inventory:" to { inv.isFull() },
                        "With open inventory space:" to { !inv.isFull() },
                    ),
                boxes =
                    mapOf(
                        "Klank gives you some gauntlets." to {
                            invAdd(inv, UpObjs.gauntlets)
                            setFlag(KLANK_GAVE)
                            false
                        }
                    ),
            )
        runQuestSection(npc, dialogue, "Talking to Klank", hooks)
        if (owns) setFlag(KLANK_GAVE)
    }

    private suspend fun ProtectedAccess.talkKamen(npc: Npc) {
        val firstFood = !bit(UpVarBits.dwarf_food)
        var firstChoice = true
        val room = freeSlots() >= 3
        val coins = invTotal(inv, UpObjs.coins) >= KAMEN_PRICE
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "With 3 or more inventory spaces open:" to { room },
                        "Without enough inventory space:" to { !room },
                        "Without enough coins:" to { room && !coins },
                        "With enough coins and inventory space:" to { room && coins },
                    ),
                options =
                    mapOf(
                        "Okay then." to {
                            // The first "Okay then." is Kamen's brew (Wiki: Agility -4).
                            if (firstChoice) statSub(stats.agility, BREW_DRAIN, 0)
                            firstChoice = false
                        },
                        "No thanks." to { firstChoice = false },
                    ),
                boxes =
                    mapOf(
                        "The dwarf gives you some food." to {
                            if (!firstFood) invDel(inv, UpObjs.coins, KAMEN_PRICE)
                            for (obj in UpObjs.kamenFood) invAdd(inv, obj)
                            setBit(UpVarBits.dwarf_food)
                            false
                        }
                    ),
            )
        val section = if (firstFood) "Talking to Kamen" else "Talking to Kamen again after receiving free food"
        runQuestSection(npc, dialogue, section, hooks)
    }

    private suspend fun ProtectedAccess.brewBarrel() {
        val bucket = carries(UpObjs.bucket)
        val hooks =
            SimpleQuestHooks(conditions = mapOf("Filling bucket:" to { bucket }, "Without a bucket:" to { !bucket }))
        if (bucket) invReplace(inv, UpObjs.bucket, 1, UpObjs.dwarf_brew)
        runQuestSection(null, dialogue, "Brew barrel", hooks)
    }

    /* Kardia */

    private fun ProtectedAccess.insideWitchHouse(door: BoundLocInfo): Boolean = player.coords.x < door.coords.x

    private suspend fun ProtectedAccess.witchDoor(door: BoundLocInfo) {
        when {
            insideWitchHouse(door) -> passThroughWall(door)
            bit(UpVarBits.gave_cat) -> {
                val hooks = SimpleQuestHooks(conditions = mapOf("Opening the door:" to { true }))
                runQuestSection(null, dialogue, "Distracted witch", hooks)
                passThroughWall(door)
            }
            state < NILOOF_MET ->
                runQuestSection(
                    null,
                    dialogue,
                    "Attempting to open the door or search the window of the witch's house before talking to Niloof",
                    speakers = speakers,
                )
            carries(UpObjs.cat) -> {
                invDel(inv, UpObjs.cat)
                setBit(UpVarBits.gave_cat)
                runQuestSection(null, dialogue, "Opening the witch's door after finding the cat")
            }
            else -> runQuestSection(null, dialogue, "Opening the witch's door or searching window", speakers = speakers)
        }
    }

    private suspend fun ProtectedAccess.witchWindow() {
        when {
            bit(UpVarBits.gave_cat) -> {
                val hooks = SimpleQuestHooks(conditions = mapOf("Searching the window:" to { true }))
                runQuestSection(null, dialogue, "Distracted witch", hooks)
            }
            state < NILOOF_MET ->
                runQuestSection(
                    null,
                    dialogue,
                    "Attempting to open the door or search the window of the witch's house before talking to Niloof",
                    speakers = speakers,
                )
            else -> runQuestSection(null, dialogue, "Opening the witch's door or searching window", speakers = speakers)
        }
    }

    private suspend fun ProtectedAccess.witchChest() {
        if (!bit(UpVarBits.gave_cat)) {
            mes("The chest is locked.") // Authored (not Wiki).
            return
        }
        val space = freeSlots()
        if (!flag(CHEST_LOOTED)) {
            val room = space >= 4
            val hooks =
                SimpleQuestHooks(
                    conditions =
                        mapOf(
                            "Without enough inventory spots open:" to { !room },
                            "With 4 or more inventory spots open:" to { room },
                        )
                )
            runQuestSection(null, dialogue, "Opening the witch's chest", hooks)
            if (room) {
                invAdd(inv, UpObjs.doll)
                invAdd(inv, UpObjs.history)
                invAdd(inv, UpObjs.stat_restore)
                invAdd(inv, UpObjs.super_attack)
                setFlag(CHEST_LOOTED)
                advance(DOLL_FOUND)
            }
            return
        }
        val needDoll = !carries(UpObjs.doll)
        val needBook = !carries(UpObjs.history)
        if (!needDoll && !needBook) {
            mes("The chest is empty.") // Authored (not Wiki).
            return
        }
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "Searching the chest after dropping the doll and/or book while not having any open inventory spaces:" to {
                            space == 0
                        },
                        "Searching the chest after dropping the doll with open inventory spaces:" to {
                            space > 0 && needDoll && !needBook
                        },
                        "Searching the chest after dropping the book with open inventory spaces:" to {
                            space > 0 && needBook && !needDoll
                        },
                        "Searching the chest after dropping both the book and doll with only 1 open inventory space:" to {
                            space == 1 && needDoll && needBook
                        },
                        "Searching the chest after dropping both the book and doll with 2 or more open inventory space:" to {
                            space >= 2 && needDoll && needBook
                        },
                    )
            )
        runQuestSection(null, dialogue, "Opening the witch's chest", hooks)
        if (space > 0 && needDoll) invAdd(inv, UpObjs.doll)
        if (needBook && ((needDoll && space >= 2) || (!needDoll && space >= 1))) invAdd(inv, UpObjs.history)
        advance(DOLL_FOUND)
    }

    private fun ProtectedAccess.catspeak(): Boolean = UpObjs.catspeak.any { wears(it) }

    private suspend fun ProtectedAccess.pickUpCat() {
        val holding = carries(UpObjs.cat)
        val full = inv.isFull()
        if (!holding && !full && state >= NILOOF_MET) {
            invAdd(inv, UpObjs.cat)
            return
        }
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "Trying to pick it up with a full inventory:" to { !holding && full },
                        "Picking it up with inventory space early:" to { !holding && !full },
                        "Trying to pick up a second cat:" to { holding },
                    )
            )
        runQuestSection(null, dialogue, "The Witch's cat", hooks, speakers)
    }

    private suspend fun ProtectedAccess.talkCat(npc: Npc) {
        val speaks = catspeak()
        val hooks =
            SimpleQuestHooks(
                conditions = mapOf("Without a catspeak amulet:" to { !speaks }, "With a catspeak amulet:" to { speaks })
            )
        runQuestSection(npc, dialogue, "The Witch's cat", hooks)
    }

    /* The doll */

    private suspend fun ProtectedAccess.searchDoll() {
        val parts =
            mapOf(
                "Blood has been smeared onto the doll." to UpVarBits.venom_on_doll,
                "Crushed bones have been spread onto the doll." to UpVarBits.dove_on_doll,
                "Burnt ash has been smeared onto the doll." to UpVarBits.ashes_on_doll,
                "A dark liquid has been smeared onto the doll." to UpVarBits.shadow_on_doll,
            )
        val hooks =
            SimpleQuestHooks(
                boxes = parts.mapValues { (_, varbit) -> suspend { !bit(varbit) } }
            )
        runQuestSection(null, dialogue, "Searching the doll", hooks)
    }

    private suspend fun ProtectedAccess.smear(item: ObjType, varbit: VarBitType, section: String) {
        invDel(inv, item)
        setBit(varbit)
        runQuestSection(null, dialogue, section)
    }

    /** Wiki (Song of the Elves change): a part found with the doll carried goes straight on it. */
    private fun ProtectedAccess.giveDollPart(item: ObjType, varbit: VarBitType, smearLine: String) {
        if (carries(UpObjs.doll)) {
            setBit(varbit)
            mes(smearLine)
        } else {
            invAddOrDrop(objRepo, item)
        }
    }

    /* Iban's tomb (ashes) */

    private fun ProtectedAccess.ashesTaken(): Boolean =
        flag(ASHES_FOUND) || bit(UpVarBits.ashes_on_doll) || carries(UpObjs.ashes)

    private suspend fun ProtectedAccess.searchTomb() {
        when {
            bit(UpVarBits.ashes_on_doll) -> {
                val hooks = SimpleQuestHooks(conditions = mapOf("After smearing the ashes on the doll:" to { true }))
                runQuestSection(null, dialogue, "Iban's tomb", hooks)
            }
            ashesTaken() -> {
                val hooks =
                    SimpleQuestHooks(conditions = mapOf("Searching the tomb while already having Iban's ashes:" to { true }))
                runQuestSection(null, dialogue, "Iban's tomb", hooks)
            }
            bit(UpVarBits.brew_tomb) && carries(UpObjs.tinderbox) -> lightTomb()
            else -> {
                runQuestSection(null, dialogue, "Attempting to open Iban's Tomb")
                hurt(TOMB_CLAW_DAMAGE) // Wiki: a yellow claw hits for 10.
            }
        }
    }

    private suspend fun ProtectedAccess.pourBrew() {
        val read = state >= DOLL_FOUND
        val poured = bit(UpVarBits.brew_tomb)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "Attempting to use dwarf brew on the tomb before reading the history of Iban:" to { !read },
                        "After reading the history of Iban:" to { read && !poured },
                        "Attempting to pour brew on the tomb a second time:" to { read && poured },
                    )
            )
        if (read && !poured) {
            invReplace(inv, UpObjs.dwarf_brew, 1, UpObjs.bucket)
            setBit(UpVarBits.brew_tomb)
        }
        runQuestSection(null, dialogue, "Iban's tomb", hooks)
    }

    private suspend fun ProtectedAccess.lightTomb() {
        if (!bit(UpVarBits.brew_tomb) || ashesTaken()) {
            mes("You have no reason to do that.") // Wiki line (tomb, before reading) reused.
            return
        }
        val room = !inv.isFull()
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "Lighting the tomb:" to { true },
                        "Without open inventory space:" to { !room && !carries(UpObjs.doll) },
                        "With open inventory space:" to { room || carries(UpObjs.doll) },
                    )
            )
        runQuestSection(null, dialogue, "Iban's tomb", hooks)
        if (room || carries(UpObjs.doll)) {
            setFlag(ASHES_FOUND)
            giveDollPart(UpObjs.ashes, UpVarBits.ashes_on_doll, "You smear the ashes onto the doll.")
        }
    }

    /* Iban's shadow and dove */

    private suspend fun ProtectedAccess.shadowChest() {
        val taken = flag(SHADOW_FOUND) || bit(UpVarBits.shadow_on_doll) || carries(UpObjs.shadow)
        val amulets = UpObjs.amulets.all { carries(it) }
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "Without all 3 amulets:" to { !amulets && !taken },
                        "With all 3 amulets:" to { amulets && !taken },
                        "Searching again after getting Iban's shadow:" to { taken },
                    )
            )
        runQuestSection(null, dialogue, "Opening Iban's shadow chest", hooks)
        if (amulets && !taken) {
            for (amulet in UpObjs.amulets) invDel(inv, amulet)
            setFlag(SHADOW_FOUND)
            giveDollPart(UpObjs.shadow, UpVarBits.shadow_on_doll, "You pour the strange liquid over the doll.")
        }
    }

    private suspend fun ProtectedAccess.doveCage() {
        val taken = flag(DOVE_FOUND) || bit(UpVarBits.dove_on_doll) || carries(UpObjs.dove)
        if (taken) {
            runQuestSection(null, dialogue, "Searching empty cages")
            return
        }
        val gloves = wearsGauntlets()
        val full = inv.isFull() && !carries(UpObjs.doll)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "With a full inventory:" to { full },
                        "Without wearing Klank's gauntlets:" to { !gloves },
                        "While wearing Klank's gauntlets:" to { gloves },
                        "With open inventory space while wearing the gauntlets:" to { !full },
                    ),
                rewrites = {
                    if (!gloves && it == GLOVED_BITE) BARE_BITE else it
                },
            )
        runQuestSection(null, dialogue, "Searching the cage with the dove", hooks, speakers)
        if (!gloves) hurt(SOULLESS_BITE_DAMAGE)
        if (!full) {
            setFlag(DOVE_FOUND)
            giveDollPart(UpObjs.dove, UpVarBits.dove_on_doll, "You smear the remains of the dove onto the doll.")
        }
    }

    private suspend fun ProtectedAccess.soullessCage() {
        val gloves = wearsGauntlets()
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "Without wearing Klank's gauntlets:" to { !gloves },
                        "While wearing Klank's gauntlets:" to { gloves },
                    )
            )
        runQuestSection(null, dialogue, "Searching half-soulless cages", hooks, speakers)
        if (!gloves) hurt(SOULLESS_BITE_DAMAGE)
    }

    /* Iban's temple */

    private suspend fun ProtectedAccess.talkDisciple(npc: Npc) {
        if (!wearsRobes()) {
            runQuestSection(npc, dialogue, "If not wearing Zamorak robes")
            return
        }
        runQuestBranch(npc, dialogue, "While wearing Zamorak robes", "Dialogue ${random.of(1, 4)}")
    }

    private suspend fun ProtectedAccess.templeDoor() {
        val here = player.coords
        // The far copy (by the Well of Voyage used in Regicide) only leads back out.
        if (here.x < REGICIDE_TEMPLE_MAX_X) {
            runQuestSection(null, dialogue, "Entering Iban's Temple", templeHooks(leaving = true), speakers)
            telejump(TEMPLE_OUTSIDE)
            return
        }
        val inside = here.x < TEMPLE_DOOR_X
        if (inside) {
            runQuestSection(null, dialogue, "Entering Iban's Temple", templeHooks(leaving = true), speakers)
            telejump(TEMPLE_OUTSIDE)
            return
        }
        if (state >= COMPLETE) {
            telejump(REGICIDE_TEMPLE) // Shortest Path data: the doors lead to the rebuilt temple.
            return
        }
        val enters = state in DOLL_FOUND until IBAN_DEAD && wearsRobes() && dollComplete() && carries(UpObjs.doll)
        runQuestSection(null, dialogue, "Entering Iban's Temple", templeHooks(leaving = false), speakers)
        if (enters) {
            telejump(TEMPLE_INSIDE)
            advance(TEMPLE_ENTERED)
        }
    }

    private fun ProtectedAccess.templeHooks(leaving: Boolean): SimpleQuestHooks {
        val alive = state < IBAN_DEAD
        val read = state >= DOLL_FOUND
        val robes = wearsRobes()
        val doll = dollComplete() && carries(UpObjs.doll)
        return SimpleQuestHooks(
            conditions =
                mapOf(
                    "Before reading the history of Iban:" to { !leaving && alive && !read },
                    "After reading the history of Iban:" to { !leaving && alive && read && !doll },
                    "Without wearing Zamorak robes:" to { !leaving && alive && read && doll && !robes },
                    "While wearing Zamorak robes with the finished doll:" to { !leaving && alive && read && doll && robes },
                    "Leaving the temple:" to { leaving },
                    "After killing Iban:" to { !leaving && !alive },
                )
        )
    }

    private suspend fun ProtectedAccess.wellOfVoyage() {
        val ready = carries(UpObjs.doll) && dollComplete() && state in DOLL_FOUND until IBAN_DEAD
        if (carries(UpObjs.doll) && !ready && state < IBAN_DEAD) {
            mes("The doll isn't ready yet. Iban's essence isn't complete.") // Authored (not Wiki).
            return
        }
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf("Without the doll of Iban:" to { !ready }, "Throwing the doll into the well:" to { ready }),
                boxes =
                    mapOf(
                        // The doll goes in and the staff comes back together: a chat closed between the two
                        // boxes must not cost the doll.
                        "You throw the doll of Iban into the pit." to {
                            invDel(inv, UpObjs.doll)
                            invAddOrDrop(objRepo, UpObjs.iban_staff)
                            false
                        },
                    ),
            )
        // The doll is in the well: Iban is dead from then on, whether or not the chat is read to the end.
        commitOnClose({
            if (ready && !carries(UpObjs.doll) && state < IBAN_DEAD) {
                player.setQuestState(UNDERGROUND_PASS, IBAN_DEAD)
                // Koftik "moves on" from his spots in the pass; outside he shows again (cache value 2).
                for (varbit in UpVarBits.koftik_spots) setBit(varbit)
                setBit(UpVarBits.koftik_end)
                setBit(UpVarBits.koftik_outside, 2)
            }
        }) {
            runQuestSection(null, dialogue, "The Well of Voyage", hooks)
        }
        if (!ready || carries(UpObjs.doll)) return
        commitOnClose({ telejump(OUTSIDE_PASS) }) {
            runQuestSection(null, dialogue, "Talking to Koftik", speakers = speakers)
        }
    }

    /* Kills */

    private fun npcKilled(event: NpcKilledEvent) {
        val player = event.hero
        val state = player.questState(UNDERGROUND_PASS)
        if (state !in STARTED until IBAN_DEAD) return
        val at = event.npc.coords
        val id = event.npc.type.id
        val paladin = UpNpcs.paladins.indexOfFirst { npcTypes[it].id == id }
        if (paladin >= 0) {
            val badge = UpObjs.badges[paladin]
            if (player.vars[UpVarBits.badges[paladin]] == 0 && player.inv.count(objTypes[badge]) == 0) {
                objRepo.add(badge, at, DROP_TICKS, player)
            }
            return
        }
        val demon = UpNpcs.demons.indexOfFirst { npcTypes[it].id == id }
        if (demon >= 0) {
            val amulet = UpObjs.amulets[demon]
            if (!player.flag(SHADOW_FOUND) && player.inv.count(objTypes[amulet]) == 0) {
                objRepo.add(amulet, at, DROP_TICKS, player)
            }
            return
        }
        when (id) {
            npcTypes[UpNpcs.disciple].id -> {
                objRepo.add(UpObjs.robe_top, at, DROP_TICKS, player)
                objRepo.add(UpObjs.robe_bottom, at, DROP_TICKS, player)
            }
            npcTypes[UpNpcs.kalrag].id -> kalragKilled(player)
        }
    }

    private fun kalragKilled(player: Player) {
        player.mes("Kalrag slumps to the floor...")
        if (player.questState(UNDERGROUND_PASS) < DOLL_FOUND || player.vars[UpVarBits.venom_on_doll] != 0) return
        player.mes("...poisonous blood flows from the corpse over the soil.")
        if (player.inv.count(objTypes[UpObjs.doll]) == 0) {
            player.mes("But it seeps away into the earth. You can't collect it without the doll.")
            return
        }
        player.mes("You smear the doll of Iban in the poisoned blood.")
        VarPlayerIntMapSetter.set(player, UpVarBits.venom_on_doll, 1)
    }

    companion object {
        const val STARTED = 1
        const val KOFTIK_MET = 2
        const val BRIDGE_CROSSED = 3
        const val WELL_DESCENDED = 4
        const val UNICORN_CRUSHED = 5
        const val DOORS_OPEN = 6
        const val NILOOF_MET = 7
        const val DOLL_FOUND = 8
        const val TEMPLE_ENTERED = 9
        const val IBAN_DEAD = 10
        const val COMPLETE = 11

        /* upass_progress bits */
        private const val KOFTIK_BRIDGE = 1
        private const val ROPE_TIED = 1 shl 1
        private val ORB_DESTROYED = intArrayOf(1 shl 2, 1 shl 3, 1 shl 4, 1 shl 5)
        private const val HORN_IN_WELL = 1 shl 6
        private const val KOFTIK_LAIR = 1 shl 7
        private const val KLANK_GAVE = 1 shl 8
        private const val CHEST_LOOTED = 1 shl 9
        private const val NILOOF_DOLL = 1 shl 10
        private const val ASHES_FOUND = 1 shl 11
        private const val SHADOW_FOUND = 1 shl 12
        private const val DOVE_FOUND = 1 shl 13

        private const val RANGED_LEVEL = 25
        private const val REWARD_XP = 3_000.0
        private const val DROP_TICKS = 200
        private const val GAUNTLET_PRICE = 5_000
        private const val KAMEN_PRICE = 75
        private const val BREW_DRAIN = 4
        private const val DISARM_BASE = 40
        private const val SPEAR_MIN = 5
        private const val SPEAR_MAX = 14
        private const val LOG_MIN = 6
        private const val LOG_MAX = 13
        private const val TOMB_CLAW_DAMAGE = 10
        private const val SOULLESS_BITE_DAMAGE = 2 // Authored (Wiki gives no number).
        private const val LAIR_LEVEL = 1

        private const val GLOVED_BITE = "The soulless being bites into your arm but Klank's gauntlets protect you."
        private const val BARE_BITE = "The soulless being bites into your arm."

        private val BADGE_SECTIONS = listOf("Sir Jerro", "Sir Carl", "Sir Harry")

        /* Map positions: Shortest Path transport rows and the cache map's loc placements. */
        private val OUTSIDE_PASS = CoordGrid(2433, 3312, 0)
        private val PASS_START = CoordGrid(2495, 9714, 0)
        private const val BRIDGE_Z = 9717
        private const val FIRE_REACH = 6
        private val FIRE_RANGE = 3..7
        private val BRIDGE_WEST = CoordGrid(2442, 9717, 0)
        private val BRIDGE_EAST = CoordGrid(2447, 9717, 0)
        private val ROPE_SWING_WEST = CoordGrid(2460, 9697, 0)
        private val ROPE_SWING_EAST = CoordGrid(2466, 9697, 0)
        private val ORB_SPOTS =
            listOf(CoordGrid(2382, 9668, 0), CoordGrid(2386, 9677, 0), CoordGrid(2385, 9685, 0), CoordGrid(2416, 9698, 0))
        private val WELL_BOTTOM = CoordGrid(2420, 9660, 0)
        private val UNICORN_PIPE_X = 2413..2418
        private val UNICORN_PIPE_EAST = CoordGrid(2419, 9605, 0)
        private val UNICORN_PIPE_WEST = CoordGrid(2412, 9605, 0)
        private val MUD_DIG = CoordGrid(2394, 9650, 0)
        private val MUD_TUNNEL = CoordGrid(2392, 9646, 0)
        private val IBAN_DOORS_PASS = CoordGrid(2370, 9718, 0)
        private val IBAN_DOORS_LAIR = CoordGrid(2173, 4725, 1)
        /** The dwarf outpost, where the lair's cave mouth drops you ([TUNNELS]). */
        private val DWARF_OUTPOST = CoordGrid(2336, 9794, 0)
        private const val NEAR_RADIUS = 20

        /** Lair cave mouth -> destination (dwarf outpost and Kalrag's corridor, both ways). */
        private val TUNNELS =
            listOf(
                CoordGrid(2150, 4545, 1) to CoordGrid(2336, 9794, 0),
                CoordGrid(2336, 9793, 0) to CoordGrid(2150, 4546, 1),
                CoordGrid(2112, 4729, 1) to CoordGrid(2305, 9915, 0),
                CoordGrid(2304, 9915, 0) to CoordGrid(2113, 4729, 1),
            )

        private const val TEMPLE_DOOR_X = 2143
        private const val REGICIDE_TEMPLE_MAX_X = 2100
        private val TEMPLE_OUTSIDE = CoordGrid(2145, 4648, 1)
        private val TEMPLE_INSIDE = CoordGrid(2142, 4648, 1) // Authored: the tile inside the doors.
        private val REGICIDE_TEMPLE = CoordGrid(2014, 4712, 1)

        val UNDERGROUND_PASS =
            QuestDef(
                name = "Underground Pass",
                varp = { UpVarps.quest },
                complete = COMPLETE,
                questPoints = 5,
                rewards =
                    listOf(
                        "3,000 Agility XP",
                        "3,000 Attack XP",
                        "Iban's staff",
                        "Klank's gauntlets",
                    ),
                scrollObj = { UpObjs.iban_staff },
                listRow = "quest_undergroundpass",
            )
    }
}

internal object UpNpcs : NpcReferences() {
    /** Spawned `kinglathas` is a multinpc base (no ops); its child carries Talk-to. */
    val lathas = find("kinglathas")
    val lathas_vis = find("kinglathas_vis")
    val koftik_outside = find("caveguide1")
    val koftik_bridge = find("caveguide2")
    val koftik_grid = find("caveguide3")
    val koftik_maze = find("caveguide4")
    val koftik_lair = find("caveguide5")
    val koftik_vis = find("caveguide_vis")
    val slaves =
        listOf(
            find("cave_slave1"),
            find("cave_slave2"),
            find("cave_slave3"),
            find("cave_slave4"),
            find("cave_slave5"),
            find("cave_slave6"),
            find("cave_slave7"),
        )
    val boulder = find("boulder_upass")
    val paladins = listOf(find("upass_paladin1"), find("upass_paladin2"), find("upass_paladin3"))
    val jerro_vis = find("upass_paladin1_vis")
    val carl_vis = find("upass_paladin2_vis")
    val niloof = find("upassdwarf1")
    val klank = find("upassdwarf2")
    val kamen = find("upassdwarf3")
    val kardia = find("cavewitch")
    val kardia_vis = find("cavewitch_vis")
    val cat = find("cavewitchcat")
    val cat_vis = find("cavewitchcat_vis")
    val kalrag = find("kalrag")
    val demons = listOf(find("othainian"), find("doomion"), find("holthion"))
    val disciple = find("ibanmonk")
    val iban_vis = find("iban_vis")
    val half_soulless_vis = find("soulman_vis")
}

internal object UpLocs : LocReferences() {
    val cave_entrance = find("upass_caveentrance2")
    val guide_rope = find("oldbridge_guiderope")
    val bridge_lever = find("upass_lever_up")
    val abandoned_gear = find("upass_gear")
    val rope_swing_rock = find("obstical_rockswing_norope")
    val odd_markings = find("upass_speartrap")
    val flat_rock = find("upass_double_springtrap_trigger")
    val log_trap_rock = find("upass_logtrap_trigger")
    /** The visible child of the `caveorb` .. `caveorb4` multilocs (hidden by `upass_caveorb_N`). */
    val orb = find("caveorb_vis")
    val furnace = find("furnace_upass")
    val well_of_iban = find("cave_well")
    val food_crate = find("cavefood1")
    val unicorn_pipe = find("upass_pipe6")
    val loose_mud = find("upass_mud")
    val unicorn_cage = find("cave_railings3")
    val smashed_cage = find("unicorncage_destroyed_upass")
    val blood_well = find("bloodwell_upass")
    val iban_doors = listOf(find("cavetempledoor2l"), find("cavetempledoor2r"))
    val tunnel_down = find("cavewalltunnel_upass_down")
    val tunnel_up = find("cavewalltunnel_upass_up")
    val brew_barrel = find("upassdwarfbrewbarrel")
    val witch_door = find("cavewitch_door")
    val witch_window = find("upass_witchwindow")
    val witch_chest = find("cavewitchchest")
    val tombs = listOf(find("ibantomb_left"), find("ibantomb_right"))
    val shadow_chest = find("upassshutchest1")
    val dove_cage = find("upass_cage_dummy")
    val soulless_cage = find("upass_cage_dummy_dummy")
    val temple_doors = listOf(find("upass_templedoor_closed_right"), find("upass_templedoor_closed_left"))
    val well_of_voyage = find("cave_temple_altar")
}

internal object UpObjs : ObjReferences() {
    val oily_cloth = find("damp_cloth")
    val rope = find("rope")
    val plank = find("woodplank")
    val spade = find("spade")
    val bucket = find("bucket_empty")
    val tinderbox = find("tinderbox")
    val coins = find("coins")
    val orbs = listOf(find("caveorb1"), find("caveorb2"), find("caveorb3"), find("caveorb4"))
    val railing = find("caverailing")
    val unicorn_horn = find("cave_unicorn_horn")
    val badges = listOf(find("paladinbadge1"), find("paladinbadge2"), find("paladinbadge3"))
    val cat = find("cavewitchcat")
    val doll = find("ibandoll")
    val journal = find("upass_journal")
    val history = find("old_journal")
    val gauntlets = find("klanks_gauntlets")
    val dove = find("ibansdove")
    val amulets = listOf(find("othainian_amulet"), find("doomion_amulet"), find("holthion_amulet"))
    val shadow = find("ibansshadow")
    val dwarf_brew = find("upassdwarfbrew")
    val ashes = find("ibans_ashes")
    val iban_staff = find("ibanstaff")
    val robe_top = find("zamrobetop")
    val robe_bottom = find("zamrobebottom")
    val stat_restore = find("4dosestatrestore")
    val super_attack = find("4dose2attack")
    val salmon = find("salmon")
    val meat_pie = find("meat_pie")
    val bread = find("bread")
    val stew = find("stew")
    val prayer_potion = find("2doseprayerrestore")
    val attack_potion = find("2dose1attack")
    val catspeak = listOf(find("twocats_amuletofcatspeak"), find("ics_little_amulet_of_catspeak"))

    /** Arrow -> its oily-cloth (unlit fire arrow) form. */
    val arrowTiers: List<Pair<ObjType, ObjType>> =
        listOf(
            find("bronze_arrow") to find("unlitarrow"),
            find("iron_arrow") to find("iron_unlitarrow"),
            find("steel_arrow") to find("steel_unlitarrow"),
            find("mithril_arrow") to find("mithril_unlitarrow"),
            find("adamant_arrow") to find("adamant_unlitarrow"),
            find("rune_arrow") to find("rune_unlitarrow"),
            find("amethyst_arrow") to find("amethyst_unlitarrow"),
            find("dragon_arrow") to find("dragon_unlitarrow"),
        )

    /** Unlit fire arrow -> lit. */
    val litTiers: List<Pair<ObjType, ObjType>> =
        listOf(
            find("unlitarrow") to find("litarrow"),
            find("iron_unlitarrow") to find("iron_litarrow"),
            find("steel_unlitarrow") to find("steel_litarrow"),
            find("mithril_unlitarrow") to find("mithril_litarrow"),
            find("adamant_unlitarrow") to find("adamant_litarrow"),
            find("rune_unlitarrow") to find("rune_litarrow"),
            find("amethyst_unlitarrow") to find("amethyst_litarrow"),
            find("dragon_unlitarrow") to find("dragon_litarrow"),
        )

    val litArrows: List<ObjType> = litTiers.map { it.second }

    /** Wiki: two bread, two meat pies, a stew, a prayer potion (2) and an attack potion (2). */
    val paladinSupplies: List<Pair<ObjType, Int>> =
        listOf(bread to 2, meat_pie to 2, stew to 1, prayer_potion to 1, attack_potion to 1)

    /** Wiki: bread, stew and a meat pie. */
    val kamenFood: List<ObjType> = listOf(bread, stew, meat_pie)

    /** Wiki: all quest items are removed when the quest is completed. */
    val questItems: List<ObjType> =
        listOf(oily_cloth, railing, unicorn_horn, cat, doll, journal, history, dove, shadow, dwarf_brew, ashes) +
            orbs + badges + amulets
}

internal object UpVarps : VarpReferences() {
    val quest = find("upass")

    /** Server varp (65806): the `upass_progress` bits in [UndergroundPass.Companion]. */
    val progress = find("upass_progress")
}

internal object UpVarBits : VarBitReferences() {
    val found_bridge = find("upass_found_bridge")
    val venom_on_doll = find("upass_venom_on_doll")
    val dove_on_doll = find("upass_dove_on_doll")
    val ashes_on_doll = find("upass_ashes_on_doll")
    val shadow_on_doll = find("upass_shadow_on_doll")
    val orbs =
        listOf(find("upass_caveorb_1"), find("upass_caveorb_2"), find("upass_caveorb_3"), find("upass_caveorb_4"))
    val gave_cat = find("upass_gavecat")
    val seen_temple = find("upass_seen_temple")
    val lathas_met = find("upass_lathas_met")
    val crate_food = find("upass_crate_food")
    val paladin_food = find("upass_paladin_food")
    val badges =
        listOf(find("upass_paladinbadge_1"), find("upass_paladinbadge_2"), find("upass_paladinbadge_3"))
    val brew_tomb = find("upass_brew_tomb")
    val koftik_chat = find("upass_koftik_chat")
    val cave_unicorn = find("upass_cave_unicorn")
    val dwarf_food = find("upass_dwarf_food")
    val koftik_outside = find("upass_koftik_outside")
    val koftik_end = find("upass_koftik_end")
    val koftik_spots =
        listOf(
            find("upass_koftik_bridge"),
            find("upass_koftik_grid"),
            find("upass_koftik_maze"),
            find("upass_koftik_temple"),
        )

    val doll_parts: List<VarBitType> = listOf(venom_on_doll, dove_on_doll, ashes_on_doll, shadow_on_doll)
}

internal object UpVarpBuilds : VarpBuilder() {
    init {
        build("upass_progress")
    }
}
