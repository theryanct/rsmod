package org.rsmod.content.quests.recipefordisaster.ogre

import jakarta.inject.Inject
import org.rsmod.api.config.refs.queues
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.statAdvance
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.script.onOpHeldLabel
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.bigchompy.BigChompy
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcApLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.recipefordisaster.OGRE_FREED
import org.rsmod.content.quests.recipefordisaster.RfdLocs
import org.rsmod.content.quests.recipefordisaster.RfdNpcs
import org.rsmod.content.quests.recipefordisaster.RfdRequirements
import org.rsmod.content.quests.recipefordisaster.RfdRequirements.meets
import org.rsmod.content.quests.recipefordisaster.RfdStatues
import org.rsmod.content.quests.recipefordisaster.councilLeft
import org.rsmod.content.quests.recipefordisaster.freeMember
import org.rsmod.content.quests.recipefordisaster.setVarbit
import org.rsmod.content.quests.recipefordisaster.varbit
import org.rsmod.content.skills.cooking.scripts.CookingOverrides
import org.rsmod.content.skills.mining.scripts.Mining
import org.rsmod.content.skills.mining.scripts.Mining.Companion.pickaxeAnim
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Recipe for Disaster: Freeing Skrach Uglogwee (OSRS Wiki, Transcript:Recipe for
 * Disaster/Freeing Skrach Uglogwee). Cache row `subquest_rfd_ogre`, var `100_ogre_prog`
 * (Quest Helper's values, each the step you do next there): 10 inspected, 30 Rantz agreed, 50 the
 * tree kicked over, 60 its roots trimmed, 70 hollowed into a boat, 80 Rantz's arrow in the Karamja
 * tree, 90 the chompy cooked by it, 100 back on Fycie and Bugs's boat, 110 Rantz told you about
 * Jubbly, 150 a Jubbly plucked (authored use of a value Quest Helper lists: a bought one doesn't
 * count), 160 it's cooked, 170 freed. `100_ogre_jubbly_push_tree` shows the log (5 roots, 3
 * trimmed, 4 crude boat: authored mapping of the cache's stages).
 *
 * Authored simplifications: the boat trip is a teleport (the transcript's boxes), any fire within
 * a few tiles of the arrow tree counts (Cooking tells [CookingOverrides] listeners), the balloon
 * toad's lure always brings a Jubbly bird after a short wait, the Jubbly cooks on Rantz's spit
 * with an authored burn curve, and the post-quest paid boat trip is not built.
 */
class RfdOgre
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val npcRepo: NpcRepository,
    private val xpMods: XpModifiers,
    private val statues: RfdStatues,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(RfdOgre::class.java, "rfd_skrach") }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
                "Aris" to RfdNpcs.aris,
                "Fortuneteller" to RfdNpcs.aris,
                "Rantz" to OgreNpcs.rantz_tree,
                "Bugs" to OgreNpcs.bugs,
            )
            .mapValues { npcTypes[it.value] }
    }

    override fun ScriptContext.startup() {
        QuestRewards.register(RFD_OGRE) {
            for (stat in listOf(stats.woodcutting, stats.cooking, stats.crafting, stats.ranged)) {
                statAdvance(stat, SKILL_XP * xpMods.get(player, stat))
            }
        }
        statues.register(RfdLocs.statue_skrach) { inspect() }
        onOpLocU(RfdLocs.statue_skrach, OgreObjs.jubbly_cooked) { free() }
        with(QuestTalk) {
            // Big Chompy's `rantz` multi: both children (pre/post quest).
            register(npcTypes, OgreNpcs.rantz_pre, RFD_OGRE, wants = { player.questState(RFD_OGRE) in SKRACH_INSPECTED until OGRE_FREED }) { talkCaveRantz(it) }
            register(npcTypes, OgreNpcs.rantz_post, RFD_OGRE, wants = { player.questState(RFD_OGRE) in SKRACH_INSPECTED until OGRE_FREED }) { talkCaveRantz(it) }
            default(npcTypes, OgreNpcs.rantz_tree) { talkTreeRantz(it) }
        }
        for (stage in OgreLocs.logStages) {
            for (axe in OgreObjs.axes) onOpLocU(stage, axe) { axeLog() }
        }
        onNpcOpLabel(npcTypes, OgreNpcs.boat_karamja, "Board") { boardKaramja(it) }
        onNpcOpLabel(npcTypes, OgreNpcs.boat_feldip, "Board") {
            mes("Fycie and Bugs are waiting with the boat on Karamja.") // Authored (not Wiki).
        }
        CookingOverrides.listen { player, raw, _, heat -> chompyCooked(player, raw, heat) }
        for (rock in OgreLocs.swampRocks) onLocOpLabel(locTypes, rock, "Mine") { mineRock() }
        for (bellows in OgreObjs.chargedBellows) onOpHeldU(bellows, OgreObjs.bloated_toad) { balloonToad(bellows) }
        for (toad in OgreObjs.balloonToads) onOpHeldLabel(objTypes, toad, "Drop") { placeBalloon(toad) }
        // Op 5 in the cache, like the chompy's.
        onNpcOpLabel(npcTypes, OgreNpcs.jubbly, "Attack") { opNpc2(it) }
        onNpcApLabel(npcTypes, OgreNpcs.jubbly, "Attack", range = BigChompy.ATTACK_RANGE) { opNpc2(it) }
        onModifyNpcHit(OgreNpcs.jubbly) { BigChompy.ogreBowShotsOnly(hit) }
        onNpcQueue(OgreNpcs.jubbly, queues.com_retaliate_player) {} // Wiki: "They do not actually attack players".
        onEvent<NpcKilledEvent> { jubblyKilled(this) }
        onNpcOpLabel(npcTypes, OgreNpcs.jubbly_dead, "Pluck") { pluck(it) }
        onOpLocU(OgreLocs.spit, OgreObjs.jubbly_raw) { cookJubbly() }
        onOpHeldU(OgreObjs.iron_spit, OgreObjs.jubbly_raw) { section(null, "Attempting to use an iron spit on a raw jubbly") }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(RFD_OGRE)

    private fun ProtectedAccess.setState(value: Int) = player.setQuestState(RFD_OGRE, value)

    private suspend fun ProtectedAccess.section(
        npc: Npc?,
        title: String,
        options: Map<String, suspend () -> Unit> = emptyMap(),
        rewrites: (String) -> String = { it },
    ) {
        val hooks = SimpleQuestHooks(options = options, rewrites = rewrites)
        runQuestSection(npc, dialogue, title, hooks, speakers)
    }

    /* The dining room */

    private suspend fun ProtectedAccess.inspect() {
        if (state > 0) {
            section(null, "Inspecting Skrach Uglogwee again")
            return
        }
        // Wiki: 41 Cooking and 20 Firemaking aren't needed to start; the jubbly's spit and the iron spit check them.
        if (!meets(RfdRequirements.OGRE)) {
            mes("You need to have completed Big Chompy Bird Hunting to help Skrach Uglogwee.") // Authored (not Wiki).
            return
        }
        val agree: suspend () -> Unit = { setState(SKRACH_INSPECTED) }
        section(null, "Inspecting Skrach Uglogwee", options = mapOf("Oh Ok then, I guess I'll talk to Rantz." to agree))
    }

    private suspend fun ProtectedAccess.free() {
        if (state != JUBBLY_COOKED) {
            mes("You need to cook your own jubbly meat to set Skrach free.")
            return
        }
        invDel(inv, OgreObjs.jubbly_cooked, 1)
        freeMember(RFD_OGRE) {
            section(null, "Freeing Skrach Uglogwee", rewrites = { it.replace("[number]", councilLeft(player).toString()) })
        }
    }

    /* Rantz */

    private suspend fun ProtectedAccess.talkCaveRantz(npc: Npc) {
        if (state >= AGREED) {
            section(npc, "Talking to Rantz near his cave after agreeing to help him")
            return
        }
        val agree: suspend () -> Unit = {
            setState(AGREED)
            setVarbit(OgreVarBits.rantz_visible, 1)
        }
        section(npc, "Talking to Rantz", options = mapOf("Ok, I'll do it." to agree))
    }

    private suspend fun ProtectedAccess.talkTreeRantz(npc: Npc) {
        when (state) {
            AGREED -> {
                val kick: suspend () -> Unit = {
                    setState(TREE_DOWN)
                    setVarbit(OgreVarBits.push_tree, LOG_ROOTS)
                }
                section(npc, "Talking to Rantz near the large tree", options = mapOf("Ok, here I am...I guess this is the watery place? What now?" to kick))
            }
            TREE_DOWN -> section(npc, "Talking to Rantz again")
            TRIMMED -> section(npc, "Talking to Rantz after trimming the log's roots")
            HOLLOWED -> {
                val shoot: suspend () -> Unit = {
                    setState(ARROW_SHOT)
                    setVarbit(OgreVarBits.arrow_tree, 1)
                }
                section(npc, "Talking to Rantz after hollowing out the boat", options = mapOf("Ok, the boat's ready, now tell me how to get a Jubbly?" to shoot))
            }
            ARROW_SHOT -> section(npc, "Talking to Rantz again (2)")
            // The chompy is cooked but the lift back wasn't taken. The Transcripts of this subquest and of Big Chompy
            // Bird Hunting have no talk for it (checked 12-29); ours just points to the boat waiting on the beach.
            CHOMPY_COOKED ->
                startDialogue(npc) {
                    chatNpc(neutral, "Fycie and Bugs got da boatsie by da stabber. Yous go get da lift!") // Authored (not Wiki).
                }
            else -> {
                val told: suspend () -> Unit = { if (state == RETURNED) setState(TOLD_JUBBLY) }
                section(npc, "Talking to Rantz after arriving on the ogre boat", options = mapOf("Ok, now tell me how to get Jubbly!" to told))
            }
        }
    }

    /** The axe on the fallen tree: once to trim the roots, again to hollow it out. */
    private suspend fun ProtectedAccess.axeLog() {
        when (state) {
            TREE_DOWN -> {
                setState(TRIMMED)
                setVarbit(OgreVarBits.push_tree, LOG_TRIMMED)
                section(null, "Trimming the log's roots")
            }
            TRIMMED -> {
                setState(HOLLOWED)
                setVarbit(OgreVarBits.push_tree, LOG_BOAT)
                section(null, "Hollowing out the boat")
            }
            else -> mes("Nothing interesting happens.")
        }
    }

    /* Karamja */

    /** Cooking tells us of every cook: the skewered chompy by Rantz's arrow brings the boat. */
    private fun chompyCooked(player: Player, raw: ObjType, heat: CoordGrid) {
        if (raw.id != OgreObjs.skewered_chompy.id) return
        if (player.questState(RFD_OGRE) != ARROW_SHOT) return
        if (heat.level != ARROW_TREE.level || heat.chebyshevDistance(ARROW_TREE) > FIRE_RANGE) return
        player.setQuestState(RFD_OGRE, CHOMPY_COOKED)
        VarPlayerIntMapSetter.set(player, OgreVarBits.boat_visible, 1)
        player.mes("You hear a commotion out to sea...")
    }

    private suspend fun ProtectedAccess.boardKaramja(npc: Npc) {
        if (state != CHOMPY_COOKED) {
            mes("Fycie and Bugs have nothing to say to you.") // Authored (not Wiki).
            return
        }
        section(npc, "After cooking the chompy on the beach")
        var ride = false
        val yes: suspend () -> Unit = { ride = true }
        section(npc, "Boarding the ogre boat", options = mapOf("Yes please, I'll get a lift back with you." to yes))
        if (!ride) return
        setVarbit(OgreVarBits.boat_visible, 0)
        setState(RETURNED)
        telejump(FELDIP_LANDING)
    }

    /* The Jubbly hunt */

    /** The piles of rock in the Feldip swamp: the rock that tethers the toad. */
    private suspend fun ProtectedAccess.mineRock() {
        val pickaxe = Mining.findPickaxe(player, objTypes)
        if (pickaxe == null) {
            mes("You need a pickaxe to mine this rock.") // Authored (not Wiki).
            return
        }
        if (inv.isFull()) {
            mes("You don't have enough inventory space.") // Authored (not Wiki).
            return
        }
        mes("You swing your pick at the rock.")
        anim(objTypes[pickaxe].pickaxeAnim)
        delay(MINE_TICKS)
        invAdd(inv, OgreObjs.rock, 1)
        mes("You manage to mine a rock.")
    }

    private fun ProtectedAccess.balloonToad(bellows: ObjType) {
        if (state < TOLD_JUBBLY) {
            mes("Nothing interesting happens.")
            return
        }
        if (invTotal(inv, OgreObjs.rock) == 0 || invTotal(inv, OgreObjs.wool) == 0) {
            mes("You need a rock and a ball of wool to tether the toad.") // Authored (not Wiki).
            return
        }
        invDel(inv, OgreObjs.rock, 1)
        invDel(inv, OgreObjs.bloated_toad, 1)
        invDel(inv, bellows, 1)
        invAdd(inv, OgreObjs.bellowsAfter(bellows), 1)
        invAdd(inv, OgreObjs.balloonToads[random.of(OgreObjs.balloonToads.size)], 1)
        mes("You blow the bloated toad up into a balloon toad.")
    }

    private suspend fun ProtectedAccess.placeBalloon(toad: ObjType) {
        if (state < TOLD_JUBBLY || !player.coords.inFeldip()) {
            mes("You can't place that here.") // Authored (not Wiki).
            return
        }
        val at = player.coords
        invDel(inv, toad, 1)
        mes("You carefully place the balloon toad bait.")
        val bait = Npc(npcTypes[OgreNpcs.balloonFor(toad)], at)
        npcRepo.add(bait, BAIT_TICKS)
        delay(BAIT_WAIT)
        if (bait.isSlotAssigned) npcRepo.del(bait, Int.MAX_VALUE)
        val bird = Npc(npcTypes[OgreNpcs.jubbly], at.translate(1, 0))
        npcRepo.add(bird, BIRD_TICKS)
        bird.say("Sqwirk!")
    }

    private fun jubblyKilled(event: NpcKilledEvent) {
        if (event.npc.type.id != OgreNpcs.jubbly.id) return
        npcRepo.add(Npc(npcTypes[OgreNpcs.jubbly_dead], event.npc.coords), CARCASS_TICKS)
        event.hero.mes("You scratch a notch on your bow for the jubbly bird kill.")
    }

    private fun ProtectedAccess.pluck(carcass: Npc) {
        if (inv.isFull()) {
            mes("You don't have enough inventory space.") // Authored (not Wiki).
            return
        }
        mes("You start plucking the Jubbly bird.")
        npcRepo.del(carcass, Int.MAX_VALUE)
        invAdd(inv, OgreObjs.jubbly_raw, 1)
        if (state in TOLD_JUBBLY until JUBBLY_PLUCKED) setState(JUBBLY_PLUCKED)
    }

    /** The Feldip Hills by Rantz (Authored bounds). */
    private fun CoordGrid.inFeldip(): Boolean = level == 0 && x in 2496..2687 && z in 2880..3007

    private suspend fun ProtectedAccess.cookJubbly() {
        if (stat(stats.cooking) < COOKING_LEVEL) {
            mes("You need a Cooking level of $COOKING_LEVEL to cook Jubbly.") // Authored (not Wiki).
            return
        }
        section(null, "Cooking a jubbly")
        delay(SPIT_TICKS)
        // Authored burn curve (as Big Chompy's spit): 30% at 41, none from 56.
        val burn = (BURN_BASE - (stat(stats.cooking) - COOKING_LEVEL) * 2).coerceAtLeast(0)
        invDel(inv, OgreObjs.jubbly_raw, 1)
        if (random.of(100) < burn) {
            invAdd(inv, OgreObjs.jubbly_burned, 1)
            mes("You accidentally burn the Jubbly.") // Authored (not Wiki).
            return
        }
        invAdd(inv, OgreObjs.jubbly_cooked, 1)
        // Wiki: a bought jubbly doesn't free Skrach, so one must have been plucked first.
        if (state == JUBBLY_PLUCKED) setState(JUBBLY_COOKED)
    }

    companion object {
        const val SKRACH_INSPECTED = 10
        const val AGREED = 30
        const val TREE_DOWN = 50
        const val TRIMMED = 60
        const val HOLLOWED = 70
        const val ARROW_SHOT = 80
        const val CHOMPY_COOKED = 90
        const val RETURNED = 100
        const val TOLD_JUBBLY = 110
        const val JUBBLY_PLUCKED = 150
        const val JUBBLY_COOKED = 160

        private const val LOG_ROOTS = 5
        private const val LOG_TRIMMED = 3
        private const val LOG_BOAT = 4
        private const val COOKING_LEVEL = 41
        private const val SKILL_XP = 1500.0
        private const val FIRE_RANGE = 6
        private const val MINE_TICKS = 4
        private const val BAIT_TICKS = 50
        private const val BAIT_WAIT = 8
        private const val BIRD_TICKS = 200
        private const val CARCASS_TICKS = 100
        private const val SPIT_TICKS = 5
        private const val BURN_BASE = 30

        /** Rantz's arrow tree north-west of Tai Bwo Wannai (`100_jubbly_multi_arrow_tree`). */
        private val ARROW_TREE = CoordGrid(2762, 3081, 0)
        /** Beside the boat by the fallen tree (`100_jubbly_multi_boat_feldip`, 2654,2964). */
        private val FELDIP_LANDING = CoordGrid(2652, 2966, 0)

        val RFD_OGRE =
            QuestDef(
                name = "Freeing Skrach Uglogwee",
                varbit = { OgreVarBits.quest },
                complete = OGRE_FREED,
                questPoints = 1,
                rewards = listOf("1,500 Woodcutting XP", "1,500 Cooking XP", "1,500 Crafting XP", "1,500 Ranged XP"),
                scrollObj = { OgreObjs.jubbly_cooked },
                listRow = "subquest_rfd_ogre",
            )
    }
}

internal object OgreNpcs : NpcReferences() {
    /** Children of Big Chompy's `rantz` multi (the cave). */
    val rantz_pre = find("rantz_pre_quest")
    val rantz_post = find("rantz_post_quest")
    /** Rantz by the large tree: `100_rantz_multi_npc` shows him once he agreed. */
    val rantz_tree = find("100_rantz")
    val bugs = find("bugs")
    val boat_karamja = find("100_jubbly_ogre_boat_full")
    val boat_feldip = find("100_jubbly_ogre_boat")
    val jubbly = find("100_jubbly_bird")
    val jubbly_dead = find("100_jubbly_bird_dead")
    private val balloon_brown = find("100_jubbly_balloon_toad_brown")
    private val balloon_white = find("100_jubbly_balloon_toad_white")

    fun balloonFor(toad: ObjType): NpcType = if (toad == OgreObjs.balloonToads[0]) balloon_brown else balloon_white
}

internal object OgreLocs : LocReferences() {
    /** The fallen tree's stages (`100_jubbly_multi_push_tree`): any of them takes the axe. */
    val logStages = (2..6).map { find("100_jubbly_tree_stage$it") }
    /** Rantz's spit north of his cave (Big Chompy's). */
    val spit = find("chompybird_spitroast_empty")
    /** "Pile of Rock" in the Feldip swamp (Quest Helper's getRock mines the first). */
    val swampRocks = listOf(find("swamp_rock1"), find("swamp_rock2"), find("swamp_rock3"))
}

internal object OgreObjs : ObjReferences() {
    /**
     * Wiki (Freeing Skrach Uglogwee): "Axe (a blessed axe will not work)", so every woodcutting axe but anma_axe
     * (rsmod-backlog#1263). Names as in BaseObjs' axe refs.
     */
    val axes =
        listOf(
            "bronze_axe", "iron_axe", "steel_axe", "black_axe", "mithril_axe", "adamant_axe", "rune_axe",
            "trail_gilded_axe", "dragon_axe", "trailblazer_axe_no_infernal", "3a_axe", "infernal_axe",
            "trailblazer_axe", "crystal_axe",
        ).map { find(it) }
    val skewered_chompy = find("spit_skewered_chompy")
    val iron_spit = find("spit_iron")
    val bloated_toad = find("bloated_toad")
    val rock = find("swamprocks1")
    val wool = find("ball_of_wool")
    val balloonToads = listOf(find("100_jubbly_balloon_toad_brown"), find("100_jubbly_balloon_toad_white"))
    val jubbly_raw = find("100_jubbly_meat_raw")
    val jubbly_cooked = find("100_jubbly_meat_cooked")
    val jubbly_burned = find("100_jubbly_meat_burned")
    private val empty_bellows = find("empty_ogre_bellows")
    private val bellows1 = find("filled_ogre_bellow1")
    private val bellows2 = find("filled_ogre_bellow2")
    private val bellows3 = find("filled_ogre_bellow3")
    val chargedBellows = listOf(bellows1, bellows2, bellows3)

    fun bellowsAfter(charged: ObjType): ObjType =
        when (charged) {
            bellows3 -> bellows2
            bellows2 -> bellows1
            else -> empty_bellows
        }
}

internal object OgreVarBits : VarBitReferences() {
    val quest = find("100_ogre_prog")
    val rantz_visible = find("100_ogre_rantz_visible")
    val push_tree = find("100_ogre_jubbly_push_tree")
    val arrow_tree = find("100_ogre_jubbly_arrow_tree")
    val boat_visible = find("100_ogre_jubbly_boat_visible")
}
