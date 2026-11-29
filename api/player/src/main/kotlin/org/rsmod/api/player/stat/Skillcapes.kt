package org.rsmod.api.player.stat

import org.rsmod.api.config.refs.content
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.stat.StatType

/**
 * Skillcape ownership rules (OSRS Wiki "Cape of Accomplishment"): a skillcape or hood can only be
 * bought with a base level of 99 in its skill, and the trimmed cape only once the player has 99 in
 * at least one other skill as well. The skill comes from the `statreq1_skill` param ObjEdits puts
 * on every cape and hood (content groups `skill_cape` / `skill_hood`).
 */
public object Skillcapes {
    /** Every skill that has a cape of accomplishment (for counting 99s). */
    public val capeSkills: List<StatType> by lazy {
        listOf(
            stats.attack,
            stats.defence,
            stats.strength,
            stats.hitpoints,
            stats.ranged,
            stats.prayer,
            stats.magic,
            stats.cooking,
            stats.woodcutting,
            stats.fletching,
            stats.fishing,
            stats.firemaking,
            stats.crafting,
            stats.smithing,
            stats.mining,
            stats.herblore,
            stats.agility,
            stats.thieving,
            stats.slayer,
            stats.farming,
            stats.runecrafting,
            stats.hunter,
            stats.construction,
            stats.sailing,
        )
    }

    public fun isSkillcapeOrHood(type: UnpackedObjType): Boolean =
        type.isContentType(content.skill_cape) || type.isContentType(content.skill_hood)

    public fun isTrimmed(type: UnpackedObjType): Boolean =
        type.internalName?.endsWith("_trimmed") == true

    /** The skill [type] is the cape/hood of, or null if it is not a skillcape. */
    public fun skillOf(type: UnpackedObjType): StatType? =
        if (isSkillcapeOrHood(type)) type.paramOrNull(params.statreq1_skill) else null

    public fun count99s(player: Player): Int =
        capeSkills.count { player.statBase(it) >= it.maxLevel }

    /**
     * Returns null when [player] may buy [type], otherwise the reason they may not. Objs that are
     * not skillcapes or hoods are always allowed.
     */
    public fun buyRefusal(player: Player, type: UnpackedObjType): String? {
        val skill = skillOf(type) ?: return null
        if (player.statBase(skill) < skill.maxLevel) {
            return "You need ${skill.displayName.withArticle()} level of ${skill.maxLevel} " +
                "to buy that."
        }
        if (isTrimmed(type) && count99s(player) < 2) {
            return "You need level ${skill.maxLevel} in at least one other skill to buy that."
        }
        return null
    }

    private fun String.withArticle(): String =
        if (firstOrNull()?.lowercaseChar() in VOWELS) "an $this" else "a $this"

    private val VOWELS = setOf('a', 'e', 'i', 'o', 'u')
}
