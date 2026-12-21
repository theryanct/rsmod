package org.rsmod.content.quests.grimtales

import jakarta.inject.Inject
import org.rsmod.api.config.refs.content
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.disablePrayers
import org.rsmod.api.player.features.FollowerRegistry
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.player.tools.bestTool
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.grimtales.GrimTales.Companion.GRIM_TALES
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/** Glod's per-player key: [Player.userId] (kept by a relog), or a uid stand-in where unset. */
private val Player.glodKey: Long
    get() = runCatching { userId }.getOrElse { -1L - uid.packed }

/**
 * Grim Tales part 4: the magic beans, Glod and the beanstalk (Wiki walkthrough, Transcript; Quest
 * Helper stages 20 / 30 / 40 / 50 and `grim_stalk_state` 1 planted, 2 grown, 3 shrunk).
 *
 * With the feather given, Rupert's helmet earns Sylas's magic beans (20). Planted with a seed
 * dibber in the Earth Mound south-east of Taverley (2922,3425) and watered, they grow into the
 * beanstalk (30). Climbing it (59 Agility, no follower) reaches the cloud, where Glod (cache stats:
 * 160 HP, 115/120/110) drops the golden goblin, two uncut gems, a watering can (4) and two big
 * bones (Wiki, 100%). Sylas takes the goblin (40); a Shrink-me-quick on the stalk thins it (3) and
 * any axe chops it (50); Sylas then rewards you (complete 60).
 *
 * Glod's fight is content/bosses/specs/glod.toml; his specials (boost, bellow, taunt, quake, heal) are its hook
 * glod_turn, after each of his attacks (see glodAttacked);
 * the enricher gives him crush melee, a 50% earth weakness and poison/venom immunity (Wiki).
 * Authored: climbing again after Glod died with the goblin unowned puts it back on the cloud; Sylas re-gives
 * lost beans; a watering can loses one dose; the chopped stalk becomes the stump (stalk state 4).
 */
class GrimTalesBeanstalk
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val npcRepo: NpcRepository,
    private val followers: FollowerRegistry,
    private val aiInteractions: AiPlayerInteractions,
    private val collision: CollisionFlagMap,
    private val random: GameRandom,
    private val glodFight: QuestBossFight,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(GrimTales::class.java, "grimtales") }
    // transient: Glod despawns on logout; climbing again respawns him while grim_giant_dead is 0.
    private val glods = HashMap<Long, Npc>()
    // transient: per-fight flags of a live Glod; a respawned Glod starts a fresh fight.
    private val boosted = HashSet<Npc>()

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, GtbNpcs.sylas, GRIM_TALES, wants = { state in BEANS..CHOPPED }) { talkSylas(it) }
        }

        onOpLocU(GtbLocs.mound) { useOnMound(it.objType.id) }
        onOpLocU(GtbLocs.bean_mound) { useOnBeanMound(it.objType.id) }
        onOpLocU(GtbLocs.grown) { useOnStalk(it.objType) }
        onOpLocU(GtbLocs.shrunk) { useOnStalk(it.objType) }
        onLocOpLabel(locTypes, GtbLocs.grown, "Climb") { climbStalk() }
        onLocOpLabel(locTypes, GtbLocs.grown, "Chop") {
            runQuestSection(null, dialogue, "Chopping the beanstalk without shrinking it")
        }
        onLocOpLabel(locTypes, GtbLocs.shrunk, "Chop") { chopStalk() }
        onLocOpLabel(locTypes, GtbLocs.top, "Climb-down") { telejump(STALK_FOOT) }
        onEvent<NpcKilledEvent> { glodKilled(this) }
        // Glod's fight: boss spec glod; his random turns are its hook glod_turn, after each of his attacks.
        glodFight.start(this, "glod", hooks = mapOf("glod_turn" to ::glodAttacked))
        onPlayerLogout { despawnGlod(player) }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(GRIM_TALES)

    private fun speakers() = mapOf("Glod" to npcTypes[GtbNpcs.glod])

    /* Sylas */

    private suspend fun ProtectedAccess.talkSylas(npc: Npc) {
        when (state) {
            BEANS -> sylasBeans(npc)
            STALK -> sylasStalk(npc)
            CHOP -> runQuestSection(npc, dialogue, "Asking Sylas how to cut down the stock")
            else -> finish(npc)
        }
    }

    private suspend fun ProtectedAccess.sylasBeans(npc: Npc) {
        runQuestSection(npc, dialogue, "Asking Sylas about the bean again")
        val planted = vars[GtbVarBits.stalk_state] > 0
        if (!planted && GtbObjs.beans !in inv && GtbObjs.beans !in bank) invAddOrDrop(objRepo, GtbObjs.beans)
    }

    private suspend fun ProtectedAccess.sylasStalk(npc: Npc) {
        if (GtbObjs.golden_goblin in inv) {
            runQuestSection(npc, dialogue, "Speaking to Sylas after defeating Glod")
            invDel(inv, GtbObjs.golden_goblin, 1)
            player.setQuestState(GRIM_TALES, CHOP)
            return
        }
        runQuestSection(npc, dialogue, "Talking to Sylas after growing the beanstalk")
    }

    private suspend fun ProtectedAccess.finish(npc: Npc) {
        if (inv.isFull()) {
            runQuestSection(npc, dialogue, "Talking to Sylas without a free inventory space")
            return
        }
        runQuestSection(npc, dialogue, "Finishing up", SimpleQuestHooks(actions = mapOf("" to {})))
        completeQuest(GRIM_TALES)
    }

    /* The mound and the stalk */

    private suspend fun ProtectedAccess.useOnMound(obj: Int) {
        when {
            obj in GtbObjs.cans.map { it.id } -> runQuestSection(null, dialogue, "Watering the mound before planting the bean")
            obj == GtbObjs.beans.id && state == BEANS -> {
                if (GtbObjs.dibber !in inv) {
                    // Authored (not Wiki).
                    mes("You need a seed dibber to plant the beans.")
                    return
                }
                invDel(inv, GtbObjs.beans, 1)
                vars[GtbVarBits.stalk_state] = PLANTED
                runQuestSection(null, dialogue, "Planting the bean in the Earth Mound")
            }
            else -> runQuestSection(null, dialogue, "Using any item besides axe on the stalk")
        }
    }

    private suspend fun ProtectedAccess.useOnBeanMound(obj: Int) {
        val can = GtbObjs.cans.indexOfFirst { it.id == obj }
        if (can < 0 || state != BEANS) {
            runQuestSection(null, dialogue, "Using any item besides axe on the stalk")
            return
        }
        // cans[0] is watering_can_1; it empties to watering_can_0.
        invDel(inv, GtbObjs.cans[can], 1)
        invAddOrDrop(objRepo, if (can == 0) GtbObjs.empty_can else GtbObjs.cans[can - 1])
        val hooks = SimpleQuestHooks(actions = mapOf("(Player waters the soil and it immediately grows into a giant beanstalk.)" to {
            vars[GtbVarBits.stalk_state] = GROWN
        }))
        runQuestSection(null, dialogue, "Watering the Bean Mound", hooks)
        vars[GtbVarBits.stalk_state] = GROWN
        player.setQuestState(GRIM_TALES, STALK)
    }

    private suspend fun ProtectedAccess.useOnStalk(obj: UnpackedObjType) {
        when {
            obj.id == GtbObjs.shrink_potion.id && vars[GtbVarBits.stalk_state] == GROWN && state == CHOP -> {
                invDel(inv, GtbObjs.shrink_potion, 1)
                runQuestSection(null, dialogue, "Shrinking the beanstalk")
                vars[GtbVarBits.stalk_state] = SHRUNK
            }
            obj.isContentType(content.woodcutting_axe) ->
                if (vars[GtbVarBits.stalk_state] == SHRUNK) chopStalk()
                else runQuestSection(null, dialogue, "Chopping the beanstalk without shrinking it")
            else -> runQuestSection(null, dialogue, "Using any item besides axe on the stalk")
        }
    }

    private suspend fun ProtectedAccess.chopStalk() {
        if (state != CHOP) return
        val axe = player.bestTool(objTypes, usable = { it.isContentType(content.woodcutting_axe) }, rank = { 0 })
        if (axe == null) {
            runQuestSection(null, dialogue, "Trying to chop down the stalk without an axe")
            return
        }
        runQuestSection(null, dialogue, "Chopping down the beanstalk")
        vars[GtbVarBits.stalk_state] = STUMP
        vars[GtbVarBits.stalk_cut] = 1
        player.setQuestState(GRIM_TALES, CHOPPED)
    }

    private suspend fun ProtectedAccess.climbStalk() {
        if (state >= CHOP) {
            runQuestSection(null, dialogue, "Trying to climb back up")
            return
        }
        if (state != STALK) return
        if (followers.current(player) != null) {
            // Authored (not Wiki).
            mes("You can't climb the beanstalk with a follower. You'd better leave it behind.")
            return
        }
        telejump(walkableNear(CLOUD_LANDING))
        if (vars[GtbVarBits.giant_dead] == 0) {
            spawnGlod(player)
        } else if (!ownsGoblin()) {
            objRepo.add(GtbObjs.golden_goblin, CLOUD_DROP, DROP_TICKS, receiver = player)
        }
    }

    private fun walkableNear(c: CoordGrid): CoordGrid {
        for (r in 0..3) {
            for (dx in -r..r) for (dz in -r..r) {
                if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dz)) != r) continue
                val x = c.x + dx
                val z = c.z + dz
                if (!collision.isZoneAllocated(x, z, c.level)) continue
                if (collision[x, z, c.level] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK) == 0) {
                    return CoordGrid(x, z, c.level)
                }
            }
        }
        return c
    }

    private fun ProtectedAccess.ownsGoblin(): Boolean = GtbObjs.golden_goblin in inv || GtbObjs.golden_goblin in bank

    /* Glod */

    private fun spawnGlod(player: Player) {
        val key = player.glodKey
        if (glods[key]?.isSlotAssigned == true) return
        val glod = Npc(npcTypes[GtbNpcs.glod], GLOD_SPAWN)
        npcRepo.add(glod, GLOD_TICKS)
        glods[key] = glod
        glod.opPlayer2(player, aiInteractions)
    }

    private fun despawnGlod(player: Player) {
        val glod = glods.remove(player.glodKey) ?: return
        boosted.remove(glod)
        if (glod.isSlotAssigned) npcRepo.del(glod, Int.MAX_VALUE)
    }

    /*
     * Glod's mechanics (Wiki Glod / Transcript "The battle with Glod"): early in the fight he
     * calls on the gods once and gains Attack and Strength (level 118 -> 138); during his attacks he
     * may bellow you away, taunt you into charging, or smash the ground (drains 2% + 20 Prayer and
     * turns prayers off); under 75 Hitpoints he heals himself slightly.
     * Authored: the boost is +30 Attack and +30 Strength (about +20 combat levels); each attack has
     * a 1 in 6 chance of a special; the low-HP heal is 10 Hitpoints on a 1 in 3 chance per attack;
     * the bellow pushes you 4 tiles away, the taunt pulls you beside him.
     */
    private fun glodAttacked(glod: Npc, target: Player) {
        if (boosted.add(glod)) {
            glod.say("Gods, give Glod strength!")
            glod.attackLvl += BOOST
            glod.strengthLvl += BOOST
            target.mes("Glod appears to have more Strength and Attack power than before!")
            return
        }
        if (glod.hitpoints < LOW_HP && random.of(HEAL_CHANCE) == 0) {
            glod.say("Glod not die so easily!")
            glod.hitpoints = minOf(glod.type.hitpoints, glod.hitpoints + HEAL)
            target.mes("Glod heals himself slightly.")
            return
        }
        if (random.of(SPECIAL_CHANCE) != 0) {
            if (random.of(SHOUT_CHANCE) == 0) glod.say(SHOUTS[random.of(SHOUTS.size)])
            return
        }
        when (random.of(3)) {
            0 -> {
                glod.say("Flee, pesky mortal!")
                target.mes("At Glod's cry you are forced to run away!")
                val dx = Integer.signum(target.coords.x - glod.coords.x)
                val dz = Integer.signum(target.coords.z - glod.coords.z)
                target.walk(walkableNear(target.coords.translate(dx * PUSH, dz * PUSH)))
            }
            1 -> {
                glod.say("You puny human. Come to Glod!")
                target.mes("You are enraged by Glod's taunts and forced to charge towards him to fight!")
                target.walk(glod.coords)
            }
            else -> {
                glod.say("GLOD SMASH!")
                target.mes("Your prayer is drained by Glod's attack!")
                if (target.prayerLvl > 0) target.statSub(stats.prayer, constant = QUAKE_DRAIN, percent = QUAKE_PERCENT)
                target.disablePrayers()
            }
        }
    }

    private fun glodKilled(event: NpcKilledEvent) {
        if (event.npc.type.id != GtbNpcs.glod.id) return
        boosted.remove(event.npc)
        val player = event.hero
        if (player.questState(GRIM_TALES) != STALK) return
        glods.remove(player.glodKey)
        VarPlayerIntMapSetter.set(player, GtbVarBits.giant_dead, 1)
        val at = event.npc.coords
        for ((obj, count) in GLOD_DROPS()) objRepo.add(obj, at, DROP_TICKS, receiver = player, count = count)
    }

    companion object {
        const val BEANS = 20
        const val STALK = 30
        const val CHOP = 40
        const val CHOPPED = 50

        const val PLANTED = 1
        const val GROWN = 2
        const val SHRUNK = 3
        const val STUMP = 4

        const val GLOD_TICKS = 1_000
        const val BOOST = 30
        const val LOW_HP = 75
        const val HEAL = 10
        const val HEAL_CHANCE = 3
        const val SPECIAL_CHANCE = 6
        const val SHOUT_CHANCE = 4
        const val PUSH = 4
        const val QUAKE_DRAIN = 20
        const val QUAKE_PERCENT = 2

        /** Glod's shouts during the fight (Transcript). */
        val SHOUTS =
            listOf(
                "You wouldn't like Glod when Glod angry!",
                "Glod bash!",
                "Glod smash!",
                "Stupid clouds make Glod angry!",
                "Grind your bones!",
                "Why everyone attack Glod?",
            )
        const val DROP_TICKS = 200

        /** Beside the Earth Mound (2922,3425); the cloud by the stalk's top (2139,5518,3). */
        val STALK_FOOT = CoordGrid(2922, 3423, 0)
        val CLOUD_LANDING = CoordGrid(2140, 5522, 3)
        val GLOD_SPAWN = CoordGrid(2142, 5532, 3)
        val CLOUD_DROP = CoordGrid(2141, 5524, 3)

        /** Wiki: Glod always drops these. */
        fun GLOD_DROPS(): List<Pair<ObjType, Int>> =
            listOf(
                GtbObjs.golden_goblin to 1,
                GtbObjs.uncut_ruby to 1,
                GtbObjs.uncut_sapphire to 1,
                GtbObjs.cans[3] to 1,
                GtbObjs.big_bones to 2,
            )
    }
}

internal object GtbNpcs : NpcReferences() {
    val sylas = find("grim_sylas")
    val glod = find("grim_glod")
}

internal object GtbObjs : ObjReferences() {
    val helmet = find("grim_helmet")
    val beans = find("grim_beans")
    val golden_goblin = find("grim_golden_goblin")
    val shrink_potion = find("grim_shrinking_potion")
    val dibber = find("dibber")
    val empty_can = find("watering_can_0")
    val cans = (1..8).map { find("watering_can_$it") }
    val uncut_ruby = find("uncut_ruby")
    val uncut_sapphire = find("uncut_sapphire")
    val big_bones = find("big_bones")
}

internal object GtbLocs : LocReferences() {
    val mound = find("grim_bean_planting_mound")
    val bean_mound = find("grim_beans_mound")
    val grown = find("grim_beanstalk_3x3_grown_static")
    val shrunk = find("grim_beanstalk_3x3_shrunk_static")
    val top = find("grim_beanstalk_top_top")
}

internal object GtbVarBits : VarBitReferences() {
    val given_feather = find("grim_given_feather")
    val given_helmet = find("grim_given_helmet")
    val stalk_state = find("grim_stalk_state")
    val giant_dead = find("grim_giant_dead")
    val stalk_cut = find("grim_stalk_cut")
}
