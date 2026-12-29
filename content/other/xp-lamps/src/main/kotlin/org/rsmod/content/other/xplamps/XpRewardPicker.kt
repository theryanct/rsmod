package org.rsmod.content.other.xplamps

import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.game.type.stat.StatType

/** A skill picked on the `xpreward` picker: its stat and its name as the lamps' lines show it. */
public class PickedSkill internal constructor(public val stat: StatType, public val label: String)

/**
 * The real skill picker (`xpreward`, interface 240) that the xp lamps open (XpLampScript), for anything else that
 * grants xp in a chosen skill (Ellen's combat training, rsmod-backlog#1578). Its cs2 greys a skill out unless varp
 * `if2` has its bit (enum 81: stat -> bit 1..24) and the base level is at least varp `if1`; Confirm resumes the
 * server's pause-button wait with sub = the skill's enum 681 key - 1.
 */
public object XpRewardPicker {
    /** Bits 1..24 (enum 81): every skill. */
    public const val ALL_SKILLS: Int = 0x1FFFFFE

    /** Attack, Strength, Ranged, Magic, Defence, Hitpoints (enum 81 bits 1-6). */
    public const val COMBAT_SKILLS: Int = 0x7E

    /**
     * Opens the picker for skills in [mask] at base level [minLevel] or more, and waits for Confirm. Returns the
     * picked skill, or null when Confirm came with no skill ("You need to choose which skill you wish to be
     * advanced.") or a skill outside [mask] ("This skill is not available."), or from another button. Closing the
     * picker does not return: it ends the caller's script. The mask is checked here, on the server, whatever the
     * client sends. The level is the caller's to check (its line names the reward).
     */
    public suspend fun ProtectedAccess.pickSkill(minLevel: Int, mask: Int): PickedSkill? {
        VarPlayerIntMapSetter.set(player, LampVarps.if1, minLevel)
        VarPlayerIntMapSetter.set(player, LampVarps.if2, mask)
        ifOpenMainModal(LampInterfaces.xpreward)
        ifSetEvents(LampComponents.universe, 0..SUB_MAX, IfEvent.PauseButton)
        val input = pauseButton()
        if (!LampComponents.universe.isType(input.component)) return null
        val skill = LampComponents.skills.firstOrNull { it.key == input.subcomponent + 1 }
        if (skill == null) {
            mes("You need to choose which skill you wish to be advanced.")
            return null
        }
        if (mask and (1 shl skill.key) == 0) { // enum 81 bit == enum 681 key
            mes("This skill is not available.")
            return null
        }
        return PickedSkill(skill.stat, skill.label)
    }

    /** Highest pause-button sub the picker sends (24 skills, keys 1..24). */
    private const val SUB_MAX = 24
}
