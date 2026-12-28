package org.rsmod.content.quests.cabinfever

// HOOK-owned npcs: fever_harmless_port_ship_teach (Talk-to + Travel: the lift after the quest)
// HOOK-owned npcs: fever_pirate_island_01 to _10, fever_pirate_millitia_01 to _10 (Talk-to: the
// Mos Le'Harmless pirates, FeverNpcs.harmless_pirates)
// HOOK-owned locs (one op handler per id; the spec binds none of these):
//   fever_gangplank, fever_gangplank_exit            boarding / leaving the Adventurous in Port
// Phasmatys
//   fever_climbing_net, fever_climb_down_location    the masts' nets, same tile, level +/- 1 (both
// ships)
//   fever_sail1_hoistedl_climb                       rope swing between the masts (both ships)
//   fever_multi_gunpowder_barrel, fever_multi_fuse_2 the enemy powder barrel and its fuse (stage
// 30)
//   fever_multi_hole_1, _2, _3                       the hull holes (stage 50)
//   fever_multi_chest, fever_multi_crate, fever_multi_barrel, fever_plunder_deposit   plunder
// (stage 70)
//   fever_multi_cannon, fever_your_gunpowder_barrel  the Adventurous' cannon and powder (stages
// 90-130)
// The spec owns Bill Teach's talk, the state sets between scenes, both lockers and the journal; the
// ships' ladders are the generic LadderFallback.

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.annotations.InternalApi
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onApLoc1
import org.rsmod.api.script.onApLocU
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.framework.spec.QuestSpecHooks
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Cabin Fever's scenes (skilling, the second hooks writer; boundary agreed with world 12-08). The
 * spec's anchor wires them in:
 * ```
 * with(fever) { bindScenes(CABIN_FEVER) }
 * with(spec) { bind(CABIN_FEVER, SPEC, CabinFever::class.java, fever.hooks(CABIN_FEVER)) }
 * ```
 *
 * Spec actions: `hook:fever_set_sail` (Bill's "Let's go Cap'n!": the cutscene, state 30, the
 * battle), `hook:fever_to_port` (Return-Home) and `hook:fever_to_battle` (back out from port).
 *
 * Stages (Quest Helper, varp `fever_quest`) the hooks set: 30->40 the enemy powder barrel blown,
 * 50->60 three holes planked and waterproofed, 70->80 ten plunder stored, 90->100 the new barrel on
 * the cannon, 110->120 a canister hit on the crew, 130->140 the third hole in the enemy hull (end
 * sections, completion, Mos Le'Harmless). Both ships are static regions (Quest Helper tiles);
 * everything per player lives in the quest's own varbits, so a relog keeps it.
 *
 * Wiki numbers kept: two ropes a round trip (the swing uses one), two planks, ten tacks and a swamp
 * paste a hole, plunder 3 / 2 / 1 from the chest / crate / barrel (refilled on each trip back; the
 * Wiki's relog refill isn't kept, so a login changes no saved var), ten to store; the cannon order
 * powder, ramrod, ammunition, fuse, fire, ramrod to clean, and it blows up (5 damage, broken
 * barrel) when powder goes into a dirty cannon or ammunition onto untamped powder. Chances the Wiki
 * doesn't give are authored and marked.
 */
// launchLenient: the login guard runs outside any script.
@OptIn(InternalApi::class)
@Singleton
class CabinFeverHooks
@Inject
constructor(
    private val spawns: TempSpawns,
    private val objRepo: ObjRepository,
    private val launcher: ProtectedAccessLauncher,
    private val npcTypes: NpcTypeList,
) {
    private val dialogue: QuestDialogue by lazy {
        QuestDialogue.load(CabinFeverHooks::class.java, DIALOGUE)
    }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf("Bill Teach" to FeverNpcs.quest_ship_teach, "Mama" to FeverNpcs.cutscene_mama)
    }

    private lateinit var quest: QuestDef

    fun hooks(quest: QuestDef): QuestSpecHooks {
        this.quest = quest
        return QuestSpecHooks().apply {
            action(SET_SAIL) { setSail() }
            action(TO_PORT) { toPort() }
            action(TO_BATTLE) { toBattle() }
            action(LOCKER_NOTHING) { lockerNothing() }
        }
    }

    fun ScriptContext.bindScenes(quest: QuestDef) {
        this@CabinFeverHooks.quest = quest
        onPlayerLogin { login(player) }
        // After the quest: Bill's lift between Port Phasmatys and Mos Le'Harmless (Transcript:Bill
        // Teach; the port ship's multinpc shows this form from 140, the Mos ship spawns it).
        onNpcOpLabel(npcTypes, FeverNpcs.harmless_port_ship_teach, "Talk-to") { talkLift(it) }
        onNpcOpLabel(npcTypes, FeverNpcs.harmless_port_ship_teach, "Travel") { travel() }
        // Transcript:Pirate (Mos Le'Harmless): pirate slang without the book in the inventory
        // (Book o' Piracy), else one of the 20 chats at random (the Wiki doesn't say which
        // pirate says which).
        for (pirate in FeverNpcs.harmless_pirates) {
            onNpcOpLabel(npcTypes, pirate, "Talk-to") { talkHarmlessPirate(it) }
        }

        onOpLoc1(FeverLocs.gangplank) { board() }
        onOpLoc1(FeverLocs.gangplank_exit) {
            spawns.despawn(player, PORT_BILL_KEY)
            telejump(PORT_DOCK)
        }

        // world 12-08: same tile, one level up / down, on either ship.
        onOpLoc1(FeverLocs.climbing_net) {
            telejump(CoordGrid(it.loc.coords.x, it.loc.coords.z, 2))
        }
        onOpLoc1(FeverLocs.climb_down) { telejump(CoordGrid(it.loc.coords.x, it.loc.coords.z, 1)) }
        for (rope in FeverObjs.ropes) onOpLocU(FeverLocs.hoisted_sail, rope) { swing(rope) }

        onOpLocU(FeverLocs.enemy_powder_barrel, FeverObjs.fuse) { fuseBarrel() }
        onOpLoc1(FeverLocs.enemy_powder_barrel) { takePowder() }
        for (box in FeverObjs.tinderboxes) {
            onOpLocU(FeverLocs.enemy_powder_barrel, box) {
                runQuestSection(
                    null,
                    dialogue,
                    "Attempting to light the barrel instead of the fuse",
                )
            }
            onOpLocU(FeverLocs.enemy_fuse, box) { lightFuse() }
        }
        onOpLocU(FeverLocs.enemy_fuse, FeverObjs.bullseye_lit) {
            runQuestSection(null, dialogue, "Attempting to light the fuse using a Bullseye lantern")
        }

        for ((index, hole) in FeverLocs.holes.withIndex()) {
            val varbit = FeverVarBits.holes[index]
            onOpLoc1(hole) { repairHole(varbit) }
            onOpLocU(hole, FeverObjs.repair_plank) { repairHole(varbit) }
            onOpLocU(hole, FeverObjs.swamp_paste) { repairHole(varbit) }
            // Hull holes sit in the ship's side (hole 2's tile is fenced by the hull): patch them
            // from
            // approach range like the rest (loc reach sweep).
            onApLoc1(hole) { if (isWithinApRange(it.loc, HOLE_REACH)) repairHole(varbit) }
            onApLocU(hole, FeverObjs.repair_plank) {
                if (isWithinApRange(it.loc, HOLE_REACH)) repairHole(varbit)
            }
            onApLocU(hole, FeverObjs.swamp_paste) {
                if (isWithinApRange(it.loc, HOLE_REACH)) repairHole(varbit)
            }
        }

        onOpLoc1(FeverLocs.chest) { loot(FeverVarBits.chest, 3, "Plundering the chest") }
        onOpLoc1(FeverLocs.crate) { loot(FeverVarBits.crate, 2, "Looting the crate") }
        onOpLoc1(FeverLocs.barrel) { loot(FeverVarBits.barrel, 1, "Ransacking the barrel") }
        onOpLoc1(FeverLocs.deposit) { countPlunder() }
        onOpLoc2(FeverLocs.deposit) { storePlunder() }
        onOpLocU(FeverLocs.deposit, FeverObjs.plunder) { storePlunder() }

        onOpLoc1(FeverLocs.cannon) { cannonOp1() }
        onOpLoc2(FeverLocs.cannon) { emptyOut() }
        onOpLocU(FeverLocs.cannon, FeverObjs.barrel) { replaceBarrel() }
        onOpLocU(FeverLocs.cannon, FeverObjs.gunpowder) { addPowder() }
        onOpLocU(FeverLocs.cannon, FeverObjs.ramrod) { ramrod() }
        onOpLocU(FeverLocs.cannon, FeverObjs.canister) { loadAmmo(AMMO_CANISTER) }
        onOpLocU(FeverLocs.cannon, FeverObjs.cannon_ball) { loadAmmo(AMMO_BALL) }
        onOpLocU(FeverLocs.cannon, FeverObjs.fuse) { addFuse() }
        onOpLocU(FeverLocs.cannon, FeverObjs.steel_cannonball) {
            runQuestSection(null, dialogue, "Attempting to load a steel cannonball into the cannon")
        }
        for (box in FeverObjs.tinderboxes) onOpLocU(FeverLocs.cannon, box) { fire() }
        onOpLoc1(FeverLocs.our_powder_barrel) { takePowder() }
    }

    private fun ProtectedAccess.state(): Int = player.questState(quest)

    private fun ProtectedAccess.setState(value: Int) = player.setQuestState(quest, value)

    /**
     * The gun locker with nothing to give now: the Wiki's box names the locker's item you don't
     * need. Which one is authored (not Wiki): a fuse while sabotaging (30), else the ramrod.
     */
    private suspend fun ProtectedAccess.lockerNothing() {
        val item = if (state() == SABOTAGE) "any Fuse" else "a Ramrod" // Authored (not Wiki).
        runQuestSection(
            null,
            dialogue,
            "Attempting to take other items from the gun locker",
            SimpleQuestHooks(
                rewrites = { it.replace("[a Ramrod/a cannon ball/a canister/any Fuse]", item) }
            ),
        )
    }

    private fun ProtectedAccess.carriesAny(objs: List<ObjType>): ObjType? =
        objs.firstOrNull { invTotal(inv, it) > 0 }

    // --- Port Phasmatys and the trips --------------------------------------------------------

    private suspend fun ProtectedAccess.board() {
        if (state() < AGREED) {
            runQuestSection(
                null,
                dialogue,
                "Trying to board the Adventurous before starting the quest",
            )
            return
        }
        telejump(PORT_DECK)
        spawnPortBill()
    }

    private fun ProtectedAccess.spawnPortBill() {
        spawns.spawn(player, PORT_BILL_KEY, FeverNpcs.port_ship_teach, PORT_BILL, LIFETIME)
    }

    private suspend fun ProtectedAccess.setSail() {
        telejump(BATTLE_DECK)
        spawnBattle()
        runQuestSection(null, dialogue, "Cutscene on the ship", speakers = speakers)
        if (state() < SABOTAGE) setState(SABOTAGE)
        // Wiki cutscene: the first shots hole the hull and take the barrel off the cannon.
        vars[FeverVarBits.cannon] = CANNON_NO_BARREL
        resetCannon(clean = true)
    }

    private fun ProtectedAccess.toPort() {
        despawnBattle(player)
        telejump(PORT_DECK)
        spawnPortBill()
    }

    private fun ProtectedAccess.toBattle() {
        spawns.despawn(player, PORT_BILL_KEY)
        telejump(BATTLE_DECK)
        spawnBattle()
    }

    /** Bill on deck, the enemy crew, the plunder refilled and the tinderbox by the stern. */
    private fun ProtectedAccess.spawnBattle(refill: Boolean = true) {
        spawns.spawn(player, BATTLE_BILL_KEY, FeverNpcs.quest_ship_teach, BATTLE_BILL, LIFETIME)
        if (state() < COMPLETE) {
            for ((i, at) in PIRATE_POSTS.withIndex()) spawns.spawn(
                player,
                pirateKey(i),
                FeverNpcs.pirates[i],
                at,
                LIFETIME,
            )
        }
        if (refill) refillPlunder()
        // Wiki: a tinderbox in the southern corner of the Adventurous' bottom deck; one at a time
        // (world review: re-adding on every trip stacked them).
        val lying = objRepo.findAll(TINDERBOX_SPOT).any { it.type == FeverObjs.tinderbox_spawn.id }
        if (refill && !lying)
            objRepo.add(FeverObjs.tinderbox_spawn, TINDERBOX_SPOT, LIFETIME, receiver = player)
    }

    private fun despawnBattle(player: Player) {
        spawns.despawn(player, BATTLE_BILL_KEY)
        for (i in PIRATE_POSTS.indices) spawns.despawn(player, pirateKey(i))
    }

    // transient: when this player's hold was first emptied since the last refill (a relog
    // restarts it in login(); the trip back from port refills anyway).
    private val emptiedAt = java.util.WeakHashMap<Player, Int>()

    private fun ProtectedAccess.refillPlunder() {
        vars[FeverVarBits.chest] = 0
        vars[FeverVarBits.crate] = 0
        vars[FeverVarBits.barrel] = 0
    }

    /**
     * Relog guard: a login on either battle ship mid-quest puts Bill and the crew back. It changes
     * no saved var (the plunder refills on the trips instead), so a relog keeps every Perm var as
     * saved.
     */
    private fun login(player: Player) {
        val state = player.questState(quest)
        // The refill timer is transient but the looted flags are saved: a relog restarts the minute
        // (without this a relog left the hold empty for good: the playthrough's automatic mid-relog).
        val looted = listOf(FeverVarBits.chest, FeverVarBits.crate, FeverVarBits.barrel).any { player.vars[it] != 0 }
        if (looted) emptiedAt[player] = player.currentMapClock
        if (state !in SABOTAGE until COMPLETE || !onBattleShips(player.coords)) return
        launcher.launchLenient(player) { spawnBattle(refill = false) }
    }

    // --- Nets and the rope swing ---------------------------------------------------------------

    private suspend fun ProtectedAccess.swing(rope: ObjType) {
        val here = player.coords
        if (here.level != 2) return
        val toEnemy = here.x < SHIP_SPLIT_X
        invDel(inv, rope)
        // Wiki: "If you fail the jump, your run energy will drop to 0." Authored chance: 1 in 10 at
        // 42 Agility, none from 72.
        val agility = statBase(stats.agility)
        val fell = random.of(0, 99) < (72 - agility).coerceIn(0, 30) / 3
        if (fell) player.runEnergy = 0
        // The crossing lands before the boxes: closing a box must not leave you on the mast.
        if (toEnemy) {
            telejump(ENEMY_MAST_TOP)
            // Wiki: a spare rope in the enemy ship's south-western corner.
            objRepo.add(FeverObjs.spare_rope, ENEMY_ROPE_SPOT, LIFETIME, receiver = player)
        } else {
            telejump(OUR_MAST_TOP)
        }
        runQuestSection(null, dialogue, "Using a rope swing")
        if (fell) runQuestSection(null, dialogue, "Falling on a rope swing")
    }

    // --- Stage 30: the enemy cannon ------------------------------------------------------------

    private suspend fun ProtectedAccess.fuseBarrel() {
        if (state() != SABOTAGE || vars[FeverVarBits.enemy_powder] != 0) {
            mes("Nothing interesting happens.") // wrong state: the default use-on reply
            return
        }
        invDel(inv, FeverObjs.fuse)
        vars[FeverVarBits.enemy_powder] = POWDER_FUSED
        vars[FeverVarBits.fuse_2] = 1
        runQuestSection(null, dialogue, "Using fuse on the barrel")
    }

    private suspend fun ProtectedAccess.lightFuse() {
        if (state() != SABOTAGE || vars[FeverVarBits.fuse_2] == 0) {
            mes("Nothing interesting happens.") // wrong state: the default use-on reply
            return
        }
        // Wiki: "this can fail". Authored: 3 in 4 light.
        if (random.of(0, 3) == 0) {
            runQuestSection(null, dialogue, "Failing to light the fuse")
            return
        }
        runQuestSection(null, dialogue, "The fuse is lit!")
        vars[FeverVarBits.fuse_2] = 0
        vars[FeverVarBits.enemy_powder] = POWDER_EXPLODED
        vars[FeverVarBits.enemy_cannon] = 1
        setState(SABOTAGE_DONE)
    }

    private suspend fun ProtectedAccess.takePowder() {
        if (state() < CANNON_FIX) {
            mes("Nothing interesting happens.") // wrong state: the default op reply
            return
        }
        invAdd(inv, FeverObjs.gunpowder)
        runQuestSection(null, dialogue, "Taking powder from the barrel")
    }

    // --- Stage 50: the holes -------------------------------------------------------------------

    private suspend fun ProtectedAccess.repairHole(varbit: VarBitType) {
        if (state() < LEAKS) {
            runQuestSection(
                null,
                dialogue,
                "Trying to fill the ship hull before taking out the cannon",
            )
            return
        }
        when (vars[varbit]) {
            HOLE_OPEN -> {
                when {
                    invTotal(inv, FeverObjs.repair_plank) < PLANKS_PER_HOLE ->
                        runQuestSection(null, dialogue, "Trying to patch a hole without planks")
                    invTotal(inv, FeverObjs.tacks) < TACKS_PER_HOLE ->
                        runQuestSection(null, dialogue, "Trying to patch a hole without tacks")
                    carriesAny(FeverObjs.hammers) == null ->
                        runQuestSection(null, dialogue, "Trying to repair a hole without a hammer")
                    else -> {
                        invDel(inv, FeverObjs.repair_plank, PLANKS_PER_HOLE)
                        invDel(inv, FeverObjs.tacks, TACKS_PER_HOLE)
                        vars[varbit] = HOLE_PLANKED
                        vars[FeverVarBits.holes_patched] = vars[FeverVarBits.holes_patched] + 1
                        runQuestSection(null, dialogue, "Planking up a hole")
                    }
                }
            }
            HOLE_PLANKED -> {
                if (invTotal(inv, FeverObjs.swamp_paste) == 0) {
                    runQuestSection(
                        null,
                        dialogue,
                        "Trying to waterproof a hole without swamp paste",
                    )
                    return
                }
                invDel(inv, FeverObjs.swamp_paste)
                vars[varbit] = HOLE_PROOFED
                vars[FeverVarBits.holes_proofed] = vars[FeverVarBits.holes_proofed] + 1
                runQuestSection(null, dialogue, "Patching up a hole")
                if (state() == LEAKS && FeverVarBits.holes.all { vars[it] == HOLE_PROOFED })
                    setState(LEAKS_DONE)
            }
        }
    }

    // --- Stage 70: plunder ---------------------------------------------------------------------

    private suspend fun ProtectedAccess.loot(varbit: VarBitType, count: Int, section: String) {
        if (state() < PLUNDER) {
            runQuestSection(
                null,
                dialogue,
                "Trying to plunder the chest or ransack the barrel before dealing with the cannon",
            )
            return
        }
        if (vars[FeverVarBits.plunder_points] >= PLUNDER_NEEDED) {
            runQuestSection(
                null,
                dialogue,
                "Attempting to plunder more after filling up the storage",
            )
            return
        }
        // Wiki (Bill): "ye wait for the pirates to stash some more in the hold ... Just give it a
        // minute and head back!" The hold refills a minute after it was first emptied.
        val since = emptiedAt[player]
        if (since != null && mapClock - since >= REFILL_TICKS) {
            emptiedAt.remove(player)
            refillPlunder()
        }
        val looted = vars[varbit] != 0
        val hooks = SimpleQuestHooks(defaultCondition = { looted })
        if (!looted) {
            vars[varbit] = 1
            invAdd(inv, FeverObjs.plunder, count)
            emptiedAt.putIfAbsent(player, mapClock)
        }
        runQuestSection(null, dialogue, section, hooks)
    }

    private suspend fun ProtectedAccess.storePlunder() {
        val stored = vars[FeverVarBits.plunder_points]
        val held = invTotal(inv, FeverObjs.plunder)
        if (held == 0 || state() < PLUNDER) {
            mes(
                "You have no plunder to deposit."
            ) // the Wiki box reads "You have plunder to deposit." (typo)
            return
        }
        val moved = minOf(held, PLUNDER_NEEDED - stored)
        if (moved <= 0) {
            runQuestSection(
                null,
                dialogue,
                "Attempting to plunder more after filling up the storage",
            )
            return
        }
        invDel(inv, FeverObjs.plunder, moved)
        vars[FeverVarBits.plunder_points] = stored + moved
        if (moved < held) {
            runQuestSection(null, dialogue, "Filling up the storage")
        } else {
            mes("You deposit $moved loads of plunder in the chest.")
        }
        if (state() == PLUNDER && stored + moved >= PLUNDER_NEEDED) setState(PLUNDER_DONE)
    }

    private fun ProtectedAccess.countPlunder() {
        val stored = vars[FeverVarBits.plunder_points]
        if (stored >= PLUNDER_NEEDED) mes("This chest is full of plunder.")
        else mes("This chest has $stored loads of plunder inside.")
    }

    // --- Stages 90-130: the cannon -------------------------------------------------------------

    private suspend fun ProtectedAccess.cannonOp1() {
        when (vars[FeverVarBits.cannon]) {
            CANNON_WORKING -> inspect()
            CANNON_LOADED -> fire()
            else -> replaceBarrel()
        }
    }

    private suspend fun ProtectedAccess.replaceBarrel() {
        if (vars[FeverVarBits.cannon] !in CANNON_DESTROYED..CANNON_NO_BARREL) return
        if (invTotal(inv, FeverObjs.barrel) == 0) {
            mes("You need a new barrel to repair the cannon.") // Authored (not Wiki).
            return
        }
        invDel(inv, FeverObjs.barrel)
        vars[FeverVarBits.cannon] = CANNON_WORKING
        resetCannon(clean = true)
        runQuestSection(null, dialogue, "Using a new barrel on the cannon")
        if (state() == CANNON_FIX) setState(CANNON_FIXED)
    }

    private fun ProtectedAccess.resetCannon(clean: Boolean) {
        vars[FeverVarBits.cannon_powder] = 0
        vars[FeverVarBits.cannon_tamp] = 0
        vars[FeverVarBits.cannon_ammo] = 0
        vars[FeverVarBits.cannon_fuse] = 0
        vars[FeverVarBits.cannon_clean] = if (clean) 1 else 0
    }

    private fun ProtectedAccess.cannonReady(): Boolean =
        vars[FeverVarBits.cannon] == CANNON_WORKING || vars[FeverVarBits.cannon] == CANNON_LOADED

    private suspend fun ProtectedAccess.inspect() {
        val clean = vars[FeverVarBits.cannon_clean] == 1
        val powder = vars[FeverVarBits.cannon_powder] == 1
        val tamped = vars[FeverVarBits.cannon_tamp] == 1
        val ammo = vars[FeverVarBits.cannon_ammo] != 0
        val proper = clean && (!powder || tamped)
        val conditions =
            mapOf(
                "The cannon has not been cleaned out after firing:" to { !clean && !powder },
                "The cannon has powder in it:" to { powder },
                "The powder has not been packed down:" to { powder && !tamped },
                "The cannon has been loaded with a canister or cannonball:" to { ammo },
                "The cannon was loaded properly:" to { proper },
                "The cannon was loaded improperly:" to { !proper },
            )
        runQuestSection(null, dialogue, "Inspecting the cannon", SimpleQuestHooks(conditions))
    }

    /** Wiki: "Empty-Out" empties it but does not clean it. */
    private suspend fun ProtectedAccess.emptyOut() {
        if (vars[FeverVarBits.cannon] != CANNON_WORKING) return
        val clean = vars[FeverVarBits.cannon_clean] == 1 && vars[FeverVarBits.cannon_powder] == 0
        resetCannon(clean = clean)
        runQuestSection(null, dialogue, "Cleaning the cannon")
    }

    private suspend fun ProtectedAccess.addPowder() {
        if (!cannonReady() || vars[FeverVarBits.cannon_powder] == 1) return
        invDel(inv, FeverObjs.gunpowder)
        if (vars[FeverVarBits.cannon_clean] == 0) {
            blowUp()
            return
        }
        vars[FeverVarBits.cannon_powder] = 1
        mes("You pour the powder into the cannon.")
    }

    private fun ProtectedAccess.ramrod() {
        if (!cannonReady()) return
        when {
            vars[FeverVarBits.cannon_powder] == 1 && vars[FeverVarBits.cannon_tamp] == 0 -> {
                vars[FeverVarBits.cannon_tamp] = 1
                mes("You shove the Ramrod into the cannon barrel.")
            }
            vars[FeverVarBits.cannon_powder] == 0 && vars[FeverVarBits.cannon_clean] == 0 -> {
                vars[FeverVarBits.cannon_clean] = 1
                mes("You clean out the cannon.")
            }
            else -> mes("Nothing interesting happens.")
        }
    }

    private suspend fun ProtectedAccess.loadAmmo(kind: Int) {
        if (!cannonReady() || vars[FeverVarBits.cannon_ammo] != 0) return
        if (vars[FeverVarBits.cannon_powder] == 0) {
            mes("You should add some powder first.") // Authored (not Wiki).
            return
        }
        invDel(inv, if (kind == AMMO_CANISTER) FeverObjs.canister else FeverObjs.cannon_ball)
        if (vars[FeverVarBits.cannon_tamp] == 0) {
            blowUp()
            return
        }
        vars[FeverVarBits.cannon_ammo] = kind
        mes(
            if (kind == AMMO_CANISTER) "You roll the canister round into the cannon."
            else "You roll the cannon ball into the cannon."
        )
    }

    private fun ProtectedAccess.addFuse() {
        if (vars[FeverVarBits.cannon] != CANNON_WORKING || vars[FeverVarBits.cannon_fuse] == 1)
            return
        invDel(inv, FeverObjs.fuse)
        vars[FeverVarBits.cannon_fuse] = 1
        vars[FeverVarBits.cannon] = CANNON_LOADED
        mes("You ready the cannon for firing.")
    }

    private suspend fun ProtectedAccess.fire() {
        if (vars[FeverVarBits.cannon] != CANNON_LOADED) return
        if (carriesAny(FeverObjs.tinderboxes) == null) {
            mes("You need a tinderbox to light the fuse.") // Authored (not Wiki).
            return
        }
        val powder = vars[FeverVarBits.cannon_powder] == 1
        val ammo = vars[FeverVarBits.cannon_ammo]
        vars[FeverVarBits.cannon] = CANNON_WORKING
        resetCannon(clean = false)
        when {
            !powder ->
                runQuestSection(
                    null,
                    dialogue,
                    "Firing the cannon without adding powder or ammunition",
                )
            ammo == 0 ->
                runQuestSection(null, dialogue, "Firing the cannon without adding ammunition")
            ammo == AMMO_CANISTER -> fireCanister()
            else -> fireBall()
        }
    }

    private suspend fun ProtectedAccess.fireCanister() {
        // Wiki: it hits when pirates stand in front of the cannon. Authored: 1 in 2 while any of
        // the
        // crew is on the enemy's main deck.
        val target =
            PIRATE_POSTS.indices
                .mapNotNull { spawns.active(player, pirateKey(it)) }
                .firstOrNull { it.coords.level == 1 }
        val hit = target != null && random.of(0, 1) == 1
        runQuestSection(
            null,
            dialogue,
            "Firing the cannon",
            SimpleQuestHooks(
                mapOf(
                    "If the player hits the enemy:" to { hit },
                    "If the player misses the enemy:" to { !hit },
                )
            ),
        )
        if (!hit || target == null) return
        PIRATE_POSTS.indices
            .firstOrNull { spawns.active(player, pirateKey(it)) === target }
            ?.let { spawns.despawn(player, pirateKey(it)) }
        if (state() == CANISTER) setState(CANISTER_DONE)
    }

    private suspend fun ProtectedAccess.fireBall() {
        if (state() != SINKING) {
            runQuestSection(
                null,
                dialogue,
                "Fire at will!",
                SimpleQuestHooks(defaultCondition = { it.contains("misses") }),
            )
            return
        }
        // Authored: 1 in 2 shots hole the hull (the Wiki: "you will likely have to fire it more
        // than three times").
        val hit = random.of(0, 1) == 1
        val holes = vars[FeverVarBits.holes_in_hull]
        if (!hit) {
            runQuestSection(
                null,
                dialogue,
                "Fire at will!",
                SimpleQuestHooks(defaultCondition = { it.contains("misses") }),
            )
            return
        }
        vars[FeverVarBits.holes_in_hull] = holes + 1
        if (holes == 0) {
            runQuestSection(
                null,
                dialogue,
                "Fire at will!",
                SimpleQuestHooks(defaultCondition = { it.contains("hits") }),
            )
        } else {
            runQuestSection(null, dialogue, "Shooting at the hull again")
        }
        if (holes + 1 >= HULL_HITS) finish()
    }

    private suspend fun ProtectedAccess.blowUp() {
        vars[FeverVarBits.cannon] = CANNON_DESTROYED
        resetCannon(clean = false)
        runQuestSection(null, dialogue, "Blowing up the cannon")
        player.queueHit(delay = 0, type = HitType.Typeless, damage = BLOW_UP_DAMAGE)
    }

    private suspend fun ProtectedAccess.finish() {
        runQuestSection(null, dialogue, "After the third and final hit", speakers = speakers)
        despawnBattle(player)
        runQuestSection(null, dialogue, "End of quest cutscene", speakers = speakers)
        // Wiki: the ship's own supplies stay behind (plunder included); your hammer, tinderbox,
        // rope
        // and swamp paste are yours to keep.
        for (obj in FeverObjs.ship_items) {
            val held = invTotal(inv, obj)
            if (held > 0) invDel(inv, obj, held)
        }
        completeQuest(quest)
        telejump(HARMLESS_DECK)
    }

    // --- After the quest: the lift ------------------------------------------------------------

    private fun ProtectedAccess.atPort(): Boolean = player.coords.z >= PORT_MIN_Z

    private suspend fun ProtectedAccess.talkLift(npc: Npc) {
        var go = false
        runQuestSection(
            npc,
            dialogue,
            "Talking to Bill Teach on the Adventurous after the quest",
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player is at Port Phasmatys:" to { atPort() },
                        "If the player is at Mos Le'Harmless:" to { !atPort() },
                    ),
                actions =
                    mapOf(
                        "(The player receives a Book o' Piracy.)" to
                            {
                                invAdd(inv, FeverObjs.piracy_book)
                            },
                        "(The player is transported to Mos Le'Harmless.)" to { go = true },
                        "(The player is transported to Port Phasmatys.)" to { go = true },
                    ),
                visibility = mapOf("Cap'n, I lost that book you gave me." to { !ownsBook() }),
            ),
        )
        if (go) travel()
    }

    private suspend fun ProtectedAccess.talkHarmlessPirate(npc: Npc) {
        val section =
            if (invTotal(inv, FeverObjs.piracy_book) > 0) {
                "Talking to a pirate on Mos Le'Harmless with the Book o' Piracy"
            } else {
                "Talking to a pirate on Mos Le'Harmless without the Book o' Piracy"
            }
        runQuestSection(npc, dialogue, section)
    }

    private fun ProtectedAccess.ownsBook(): Boolean =
        invTotal(inv, FeverObjs.piracy_book) > 0 ||
            invTotal(worn, FeverObjs.piracy_book) > 0 ||
            invTotal(bank, FeverObjs.piracy_book) > 0

    /** Wiki: Port Phasmatys <-> Mos Le'Harmless on the Adventurous; Travel skips the talk. */
    private fun ProtectedAccess.travel() {
        if (!player.isQuestComplete(quest)) return
        if (atPort()) {
            spawns.despawn(player, PORT_BILL_KEY)
            telejump(HARMLESS_DECK)
        } else {
            telejump(PORT_DECK)
            spawnPortBill()
        }
    }

    private fun onBattleShips(c: CoordGrid): Boolean = c.x in 1810..1830 && c.z in 4820..4842

    private fun pirateKey(i: Int): String = "fever_pirate_$i"

    companion object {
        private const val HOLE_REACH = 2
        const val SET_SAIL = "fever_set_sail"
        const val TO_PORT = "fever_to_port"
        const val TO_BATTLE = "fever_to_battle"
        const val LOCKER_NOTHING = "fever_locker_nothing"
        const val DIALOGUE = "cabin_fever"

        // Quest Helper stages (varp fever_quest).
        private const val AGREED = 10
        private const val SABOTAGE = 30
        private const val SABOTAGE_DONE = 40
        private const val LEAKS = 50
        private const val LEAKS_DONE = 60
        private const val PLUNDER = 70
        private const val PLUNDER_DONE = 80
        private const val CANNON_FIX = 90
        private const val CANNON_FIXED = 100
        private const val CANISTER = 110
        private const val CANISTER_DONE = 120
        private const val SINKING = 130
        private const val COMPLETE = 140

        // fever_cannon (world 12-08): 0 working, 1 blown up, 2 no barrel, 3 loaded.
        private const val CANNON_WORKING = 0
        private const val CANNON_DESTROYED = 1
        private const val CANNON_NO_BARREL = 2
        private const val CANNON_LOADED = 3
        private const val AMMO_CANISTER = 1
        private const val AMMO_BALL = 2

        // fever_gunpowder_barrel multiloc: 0 whole, 1 exploded, 2 fuse attached.
        private const val POWDER_EXPLODED = 1
        private const val POWDER_FUSED = 2

        // fever_hole_N multiloc: 0 leaking, 1 planked, 2 waterproofed.
        private const val HOLE_OPEN = 0
        private const val HOLE_PLANKED = 1
        private const val HOLE_PROOFED = 2

        private const val PLANKS_PER_HOLE = 2
        private const val TACKS_PER_HOLE = 10
        private const val PLUNDER_NEEDED = 10
        /** One minute (100 ticks): Bill's "give it a minute" for the hold to refill. */
        private const val REFILL_TICKS = 100
        private const val HULL_HITS = 3
        private const val BLOW_UP_DAMAGE = 5
        private const val LIFETIME = 6000

        private const val PORT_BILL_KEY = "fever_port_bill"
        private const val BATTLE_BILL_KEY = "fever_battle_bill"

        /** The ships meet at x 1820: the Adventurous west of it, the enemy east. */
        private const val SHIP_SPLIT_X = 1820

        private val PORT_DOCK =
            CoordGrid(3709, 3496, 0) // Quest Helper gangplank 3710,3496, its dock side.
        private val PORT_DECK =
            CoordGrid(3713, 3496, 1) // Authored: beside Bill (Quest Helper 3714,3496,1).
        private val PORT_BILL = CoordGrid(3714, 3496, 1) // Quest Helper.
        private val BATTLE_DECK = CoordGrid(1816, 4834, 1) // Authored: beside Bill.
        private val BATTLE_BILL = CoordGrid(1815, 4834, 1) // Quest Helper.
        private val OUR_MAST_TOP = CoordGrid(1816, 4831, 2) // Quest Helper net 1816,4831.
        private val ENEMY_MAST_TOP = CoordGrid(1823, 4834, 2) // Quest Helper net 1823,4834.
        private val ENEMY_ROPE_SPOT = CoordGrid(1822, 4827, 1) // Quest Helper.
        private val TINDERBOX_SPOT = CoordGrid(1814, 4825, 0) // Quest Helper.
        /** Port Phasmatys is north of z 3200; Mos Le'Harmless is south of it. */
        private const val PORT_MIN_Z = 3200
        private val HARMLESS_DECK =
            CoordGrid(3677, 2949, 1) // Authored: Bill's ship at Mos Le'Harmless (ladder 3678,2948).

        /** Authored: the enemy crew, main deck (canister targets) and hold. */
        private val PIRATE_POSTS =
            listOf(
                CoordGrid(1822, 4829, 1),
                CoordGrid(1825, 4829, 1),
                CoordGrid(1822, 4833, 1),
                CoordGrid(1825, 4833, 1),
                CoordGrid(1822, 4836, 1),
                CoordGrid(1825, 4836, 1),
                CoordGrid(1822, 4832, 0),
                CoordGrid(1825, 4832, 0),
            )
    }
}

internal object FeverNpcs : NpcReferences() {
    val port_ship_teach = find("fever_port_ship_teach")
    val harmless_port_ship_teach = find("fever_harmless_port_ship_teach")
    val quest_ship_teach = find("fever_quest_ship_teach")
    val cutscene_mama = find("fever_cutscene_mama_la_fiette")
    val pirates =
        listOf(
            find("fever_pirate_enemy_01"),
            find("fever_pirate_enemy_02"),
            find("fever_pirate_enemy_03"),
            find("fever_pirate_enemy_04"),
            find("fever_pirate_enemy_05"),
            find("fever_pirate_enemy_06"),
            find("fever_pirate_enemy_07"),
            find("fever_pirate_enemy_08"),
        )
    /** The 20 versions of Pirate (Mos Le'Harmless), ids 4023-4042 (Wiki infobox). */
    val harmless_pirates =
        listOf(
            find("fever_pirate_island_01"),
            find("fever_pirate_island_02"),
            find("fever_pirate_island_03"),
            find("fever_pirate_island_04"),
            find("fever_pirate_island_05"),
            find("fever_pirate_island_06"),
            find("fever_pirate_island_07"),
            find("fever_pirate_island_08"),
            find("fever_pirate_island_09"),
            find("fever_pirate_island_10"),
            find("fever_pirate_millitia_01"),
            find("fever_pirate_millitia_02"),
            find("fever_pirate_millitia_03"),
            find("fever_pirate_millitia_04"),
            find("fever_pirate_millitia_05"),
            find("fever_pirate_millitia_06"),
            find("fever_pirate_millitia_07"),
            find("fever_pirate_millitia_08"),
            find("fever_pirate_millitia_09"),
            find("fever_pirate_millitia_10"),
        )
}

internal object FeverLocs : LocReferences() {
    val gangplank = find("fever_gangplank")
    val gangplank_exit = find("fever_gangplank_exit")
    val climbing_net = find("fever_climbing_net")
    val climb_down = find("fever_climb_down_location")
    val hoisted_sail = find("fever_sail1_hoistedl_climb")
    val enemy_powder_barrel = find("fever_multi_gunpowder_barrel")
    val enemy_fuse = find("fever_multi_fuse_2")
    val holes: List<LocType> =
        listOf(find("fever_multi_hole_1"), find("fever_multi_hole_2"), find("fever_multi_hole_3"))
    val chest = find("fever_multi_chest")
    val crate = find("fever_multi_crate")
    val barrel = find("fever_multi_barrel")
    val deposit = find("fever_plunder_deposit")
    val cannon = find("fever_multi_cannon")
    val our_powder_barrel = find("fever_your_gunpowder_barrel")
}

internal object FeverObjs : ObjReferences() {
    val rope = find("rope")
    val spare_rope = find("fever_rope")
    val piracy_book = find("fever_piracy_book")
    val ropes = listOf(rope, spare_rope)
    val tinderbox = find("tinderbox")
    val tinderbox_spawn = find("fever_tinderbox")
    val tinderboxes = listOf(tinderbox, tinderbox_spawn)
    val bullseye_lit = find("bullseye_lantern_lit")
    val fuse = find("fever_fuse")
    val repair_plank = find("fever_repair_plank")
    val tacks = find("fever_tack")
    val swamp_paste = find("swamppaste")
    val hammers = listOf(find("hammer"))
    val plunder = find("fever_plunder")
    val barrel = find("fever_cannon")
    val gunpowder = find("fever_gunpowder")
    val ramrod = find("fever_cannon_prod")
    val canister = find("fever_cannister")
    val cannon_ball = find("fever_cannon_ball")
    val steel_cannonball = find("mcannonball")

    /** Taken back at the end (Wiki): everything the ship handed out. */
    val ship_items =
        listOf(
            spare_rope,
            tinderbox_spawn,
            fuse,
            repair_plank,
            tacks,
            plunder,
            barrel,
            gunpowder,
            ramrod,
            canister,
            cannon_ball,
        )
}

internal object FeverVarBits : VarBitReferences() {
    val cannon = find("fever_cannon")
    val cannon_powder = find("fever_cannon_powder")
    val cannon_tamp = find("fever_cannon_tamp")
    val cannon_ammo = find("fever_cannon_ammo")
    val cannon_fuse = find("fever_cannon_fuse")
    val cannon_clean = find("fever_cannon_clean")
    val enemy_cannon = find("fever_enemy_cannon")
    val enemy_powder = find("fever_gunpowder_barrel")
    val fuse_2 = find("fever_fuse_2")
    val holes = listOf(find("fever_hole_1"), find("fever_hole_2"), find("fever_hole_3"))
    val holes_patched = find("fever_holes_patched")
    val holes_proofed = find("fever_holes_proofed")
    val holes_in_hull = find("fever_holes_in_the_hull")
    val plunder_points = find("fever_plunder_points")
    val chest = find("fever_chest")
    val crate = find("fever_crate")
    val barrel = find("fever_barrel")
}
