package org.rsmod.content.other.diaries

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onEvent
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Fremennik Achievement Diary, Elite tier (skilling 2026-12-08; Wiki "Fremennik Diary", Quest
 * Helper FremennikElite). Thorodin's Elite claim is [FREMENNIK_ELITE_CLAIM] (Fremennik sea boots
 * 4 + the elite lamp). Here: "Kill each of the Dagannoth Kings." (each king once, any order, in
 * the saved custom varp fremennik_elite_dks). Hooked elsewhere: Runecraft (56 astral runes),
 * Crafting (a dragonstone amulet at Neitiznot's clay forge), Agility (a Rellekka rooftop lap).
 *
 * BLOCKED (manager 2026-12-08, no stand-in for boss kills): the God Wars Dungeon isn't built, so
 * "Kill the generals of Armadyl, Bandos, Saradomin and Zamorak" and "Slay a Spiritual mage" can't
 * be done yet; BACKLOG "GWD" (world) hooks them when it ships.
 */
class FremennikEliteScript @Inject constructor(private val diaries: AchievementDiaries) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        logger.info { "Fremennik Elite: GWD generals + spiritual mage tasks blocked (God Wars Dungeon not built)" }
        onEvent<NpcKilledEvent> { killed(npc, hero) }
    }

    private fun killed(npc: Npc, hero: Player) {
        val king = FremennikEliteNpcs.kings.indexOfFirst { it.id == npc.id }
        if (king < 0 || diaries.isDone(hero, DiaryTask.FremennikDagannothKings)) return
        val killed = hero.vars[FremennikEliteVarps.dks] or (1 shl king)
        VarPlayerIntMapSetter.set(hero, FremennikEliteVarps.dks, killed)
        if (killed == ALL_KINGS) diaries.complete(hero, DiaryTask.FremennikDagannothKings)
    }

    companion object {
        /** Rex, Prime and Supreme: bits 0-2 of fremennik_elite_dks. */
        private const val ALL_KINGS = 0b111

        internal val FREMENNIK_ELITE_CLAIM by lazy {
            TierClaim(
                tier = DiaryTier.Elite,
                reward = FremennikEliteObjs.sea_boots_4,
                lamp = FremennikEliteObjs.elite_lamp,
                claimAsk = "I've completed all of the elite tasks in my Fremennik achievement diary!",
                // Authored (not Wiki): the transcript has {{tmissing}} here (as for Medium and Hard).
                previousIncomplete =
                    "You need to complete all of the easy, medium and hard tasks too before I can reward you for the elite set.",
                // Transcript:Thorodin, the elite claim.
                claimed =
                    listOf(
                        "I've upgraded your Fremennik sea boots for you. In addition to all of the previous " +
                            "benefits, your boots now have unlimited teleports to Rellekka, your lyre can now " +
                            "teleport you to Jatiszo or Neitiznot, you'll no longer",
                        "need a seal of passage on Lunar Isle, Dagannoth bones will be dropped as notes and " +
                            "your subjects will approve of your kingdom management even faster than before.",
                    ),
            )
        }
    }
}

internal object FremennikEliteNpcs : NpcReferences() {
    /** Dagannoth Rex, Prime and Supreme (content/bosses dks/spawns.toml). */
    val kings = listOf(find("dagcave_melee_boss"), find("dagcave_magic_boss"), find("dagcave_ranged_boss"))
}

internal object FremennikEliteObjs : ObjReferences() {
    val sea_boots_4 = find("fremennik_boots_elite")
    val elite_lamp = find("diary_elite_lamp")
}

/** Custom varp 65497 (skilling overflow): the Dagannoth Kings killed for the Elite task. */
internal object FremennikEliteVarpBuilds : VarpBuilder() {
    init {
        build("fremennik_elite_dks")
    }
}

internal object FremennikEliteVarps : VarpReferences() {
    val dks = find("fremennik_elite_dks")
}
