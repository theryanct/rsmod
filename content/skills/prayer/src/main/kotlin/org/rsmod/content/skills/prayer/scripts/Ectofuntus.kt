package org.rsmod.content.skills.prayer.scripts

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onPlayerQueueWithArgs
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.skills.prayer.configs.BoneXp
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Ectofuntus (OSRS Wiki), north of Port Phasmatys:
 * - use bones on the bone grinder's loader (upstairs) with empty pots: each bone is loaded,
 *   ground and emptied into a pot as that bone's bonemeal, for every bone/pot pair carried;
 * - use buckets on the Pool of Slime (in the cellar under the trapdoor) for buckets of slime;
 * - worship the Ectofuntus with a bonemeal and a bucket of slime for 4x the bone's burying xp (the
 *   server Prayer rate applies in `statAdvance`), per pair carried; each worship earns 5
 *   ecto-tokens, collected from a ghost disciple while wearing a ghostspeak amulet.
 *
 * Each repeat (grind, fill, worship) runs on a weak queue, so a walk or any other click stops it
 * (a `delay()` loop dropped those clicks until everything was used up).
 *
 * Server varp `ecto_tokens_owed` (65784) holds the uncollected tokens. Port Phasmatys's barrier,
 * trapdoor and stairs are in the quests module (content/quests/.../phasmatys/PortPhasmatys.kt).
 */
class Ectofuntus
@Inject
constructor(private val objTypes: ObjTypeList, private val diaries: AchievementDiaries) : PluginScript() {
    override fun ScriptContext.startup() {
        for ((bone, _) in EctoObjs.meals) {
            onOpLocU(EctoLocs.loader, bone) { grindAll() }
        }
        onOpLocU(EctoLocs.loader, EctoObjs.silver_bar) { grindSilver() }
        onOpLoc1(EctoLocs.grinder_handle) { grindAll() }
        onOpLoc1(EctoLocs.grinder) { grindAll() }
        onOpLoc1(EctoLocs.bin) { grindAll() }
        for (pool in EctoLocs.pools) {
            onOpLocU(pool, EctoObjs.bucket) { fillSlime() }
        }
        onOpLoc1(EctoLocs.ectofuntus) { worship() }
        onOpNpc1(EctoNpcs.disciple) { collectTokens() }
        onPlayerQueueWithArgs<EctoJob>(EctoQueues.repeat) {
            when (val job = it.args) {
                is EctoJob.Wind -> wind(job)
                is EctoJob.Fill -> fillPot(job)
                is EctoJob.Silver -> silverGround()
                is EctoJob.Slime -> fillSlime(job.filled)
                is EctoJob.Worship -> worship(job.worshipped)
            }
        }
    }

    /** Bones carried that have a bonemeal, in inventory order. */
    private fun ProtectedAccess.nextBone(): Pair<ObjType, ObjType>? =
        EctoObjs.meals.firstOrNull { (bone, _) -> invTotal(inv, bone) > 0 }

    private fun ProtectedAccess.grindAll() {
        if (nextBone() == null) {
            mes("You need some bones to grind.")
            return
        }
        if (invTotal(inv, EctoObjs.pot) == 0) {
            mes("You need an empty pot to collect the bonemeal.")
            return
        }
        loadHopper()
    }

    /** Loads the next bone; it is used up when its bonemeal fills a pot ([fillPot]). */
    private fun ProtectedAccess.loadHopper() {
        val (bone, meal) = nextBone() ?: return
        if (invTotal(inv, EctoObjs.pot) == 0) return
        mes("You put some ${objTypes[bone].name.lowercase()} in the hopper.")
        weakQueue(EctoQueues.repeat, GRIND_TICKS, EctoJob.Wind(bone, meal))
    }

    private fun ProtectedAccess.wind(job: EctoJob.Wind) {
        mes("You wind the handle and the bones are ground into the bin.")
        weakQueue(EctoQueues.repeat, GRIND_TICKS, EctoJob.Fill(job.bone, job.meal))
    }

    private fun ProtectedAccess.fillPot(job: EctoJob.Fill) {
        if (invTotal(inv, job.bone) == 0 || invTotal(inv, EctoObjs.pot) == 0) return
        invDel(inv, job.bone)
        invDel(inv, EctoObjs.pot)
        invAdd(inv, job.meal)
        mes("You fill a pot with bonemeal.")
        loadHopper()
    }

    /**
     * Wiki "Silver dust": a silver bar ground in the bone grinder (4 ticks manually, no pot).
     * Simplified: loading and winding are one step per bar, repeated for every bar carried. The
     * messages are authored (not Wiki).
     */
    private fun ProtectedAccess.grindSilver() {
        if (invTotal(inv, EctoObjs.silver_bar) == 0) return
        mes("You put a silver bar in the hopper and wind the handle.")
        weakQueue(EctoQueues.repeat, SILVER_TICKS, EctoJob.Silver)
    }

    private fun ProtectedAccess.silverGround() {
        if (invTotal(inv, EctoObjs.silver_bar) == 0) return
        invDel(inv, EctoObjs.silver_bar)
        invAdd(inv, EctoObjs.silver_dust)
        mes("The silver bar is ground into dust.")
        grindSilver()
    }

    /** One bucket per tick. */
    private fun ProtectedAccess.fillSlime(filled: Int = 0) {
        if (invTotal(inv, EctoObjs.bucket) == 0) return
        invDel(inv, EctoObjs.bucket)
        invAdd(inv, EctoObjs.slime)
        val total = filled + 1
        if (invTotal(inv, EctoObjs.bucket) > 0) {
            weakQueue(EctoQueues.repeat, 1, EctoJob.Slime(total))
        } else {
            mes("You fill the bucket${if (total > 1) "s" else ""} with slime.")
        }
    }

    /** One worship (bonemeal + slime) every [WORSHIP_TICKS] ticks; tokens are owed per worship. */
    private fun ProtectedAccess.worship(worshipped: Int = 0) {
        val (bone, meal) =
            EctoObjs.meals.firstOrNull { (_, meal) -> invTotal(inv, meal) > 0 }
                ?.takeIf { invTotal(inv, EctoObjs.slime) > 0 }
                ?: return worshipMissing(worshipped)
        val xp = BoneXp.buryXp(objTypes[bone]) ?: return worshipMissing(worshipped)
        invDel(inv, meal)
        invDel(inv, EctoObjs.slime)
        invAdd(inv, EctoObjs.pot)
        invAdd(inv, EctoObjs.bucket)
        statAdvance(stats.prayer, xp * WORSHIP_MULTIPLIER)
        // Morytania Easy: "Offer some bonemeal at the Ectofuntus."
        diaries.complete(player, DiaryTask.MorytaniaEctofuntus)
        val owed = player.vars[EctoVarps.tokens_owed] + TOKENS_PER_WORSHIP
        VarPlayerIntMapSetter.set(player, EctoVarps.tokens_owed, owed)
        if (worshipped == 0) {
            mes("You pray to the Ectofuntus. You can collect your ecto-tokens from a ghost disciple.")
        }
        weakQueue(EctoQueues.repeat, WORSHIP_TICKS, EctoJob.Worship(worshipped + 1))
    }

    private fun ProtectedAccess.worshipMissing(worshipped: Int) {
        if (worshipped == 0) {
            mes("You need a bucket of slime and some bonemeal to worship the Ectofuntus.")
        }
    }

    private suspend fun ProtectedAccess.collectTokens() {
        val wearing =
            invTotal(worn, EctoObjs.ghostspeak) > 0 || invTotal(worn, EctoObjs.ghostspeak_e) > 0
        if (!wearing) {
            mes("The ghost disciple wails at you, but you can't understand a word.")
            return
        }
        val owed = player.vars[EctoVarps.tokens_owed]
        if (owed == 0) {
            mes("The ghost disciple says you have no ecto-tokens waiting.")
            return
        }
        invAdd(inv, EctoObjs.ecto_token, owed)
        VarPlayerIntMapSetter.set(player, EctoVarps.tokens_owed, 0)
        mes("The ghost disciple gives you $owed ecto-tokens.")
    }

    private sealed class EctoJob {
        class Wind(val bone: ObjType, val meal: ObjType) : EctoJob()

        class Fill(val bone: ObjType, val meal: ObjType) : EctoJob()

        class Slime(val filled: Int) : EctoJob()

        data object Silver : EctoJob()

        class Worship(val worshipped: Int) : EctoJob()
    }

    private companion object {
        const val WORSHIP_MULTIPLIER = 4.0
        const val TOKENS_PER_WORSHIP = 5
        /**
         * Authored (not Wiki): ticks per grinder step (load, wind, empty: 4 per bone) and per worship. Wiki
         * "Ectofuntus" (read 12-29) gives no tick for either, only "approximately 180 times per hour" for a whole
         * trip (rsmod-backlog#1228).
         */
        const val GRIND_TICKS = 2
        const val SILVER_TICKS = 4
        const val WORSHIP_TICKS = 3
    }
}

internal object EctoQueues : QueueReferences() {
    val repeat = find("prayer_ectofuntus")
}

internal object EctoLocs : LocReferences() {
    val loader = find("ahoy_grinder_loader")
    val grinder = find("ahoy_grinder")
    val grinder_handle = find("ahoy_grinder_handle")
    val bin = find("ahoy_grinder_chute")
    val pools: List<LocType> =
        listOf(
            find("ahoy_gloopbubbles"),
            find("ahoy_gloopbubbles_large"),
            find("ahoy_gloopbubbles_larger"),
            find("ahoy_new_green_floor"),
        )
    val ectofuntus = find("ahoy_ectofuntus")
}

internal object EctoNpcs : NpcReferences() {
    val disciple = find("ahoy_disciple")
}

internal object EctoObjs : ObjReferences() {
    val pot = find("pot_empty")
    val silver_bar = find("silver_bar")
    val silver_dust = find("silver_dust")
    val bucket = find("bucket_empty")
    val slime = find("bucket_ectoplasm")
    val ecto_token = find("ectotoken")
    val ghostspeak = find("amulet_of_ghostspeak")
    val ghostspeak_e = find("amulet_of_ghostspeak_enchanted")

    /** Bone -> its bonemeal. */
    val meals: List<Pair<ObjType, ObjType>> =
        listOf(
            find("bones") to find("pot_bonemeal"),
            find("bones_burnt") to find("pot_bonemeal_burnt"),
            find("wolf_bones") to find("pot_bonemeal_wolf"),
            find("bat_bones") to find("pot_bonemeal_bat"),
            find("big_bones") to find("pot_bonemeal_big"),
            find("tbwt_jogre_bones") to find("pot_bonemeal_jogre"),
            find("tbwt_burnt_jogre_bones") to find("pot_bonemeal_burnt_jogre"),
            find("zogre_bones") to find("pot_bonemeal_zogre"),
            find("babydragon_bones") to find("pot_bonemeal_babydragon"),
            find("babywyrm_bones") to find("pot_bonemeal_babywyrm"),
            find("wyrm_bones") to find("pot_bonemeal_wyrm"),
            find("dragon_bones") to find("pot_bonemeal_dragon"),
            find("wyvern_bones") to find("pot_bonemeal_wyvern"),
            find("drake_bones") to find("pot_bonemeal_drake"),
            find("lava_dragon_bones") to find("pot_bonemeal_lavadragon"),
            find("hydra_bones") to find("pot_bonemeal_hydra"),
            find("dragon_bones_superior") to find("pot_bonemeal_dragon_superior"),
            find("dagannoth_king_bones") to find("pot_bonemeal_dagannoth"),
        )
}

internal object EctoVarps : VarpReferences() {
    /** Server varp (65784): ecto-tokens earned but not yet collected. */
    val tokens_owed = find("ecto_tokens_owed")
}

internal object EctoVarpBuilds : VarpBuilder() {
    init {
        build("ecto_tokens_owed")
    }
}
