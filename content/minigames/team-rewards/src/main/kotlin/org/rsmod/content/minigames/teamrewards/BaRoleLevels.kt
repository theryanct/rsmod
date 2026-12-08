package org.rsmod.content.minigames.teamrewards

import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Barbarian Assault role levels, free (Ryan 2026-12-08: group minigames follow the Fishing Trawler
 * pattern, and Commander Connad's upgrades need no kills, waves or Honour points). Talking to Connad
 * raises a role one level, or every role to [MAX_LEVEL]; his rewards (Get-rewards) stay with
 * [TeamRewardsScript], free. The levels are the cache's barbassult_rolelevel_* varbits (1-5; a new
 * player's 0 reads as level 1), which Kandarin Elite's blackboard task checks.
 * All lines here are authored.
 */
class BaRoleLevels : PluginScript() {
    override fun ScriptContext.startup() {
        onOpNpc1(BaRoleNpcs.connad) { upgrade(it.npc) }
    }

    private suspend fun ProtectedAccess.upgrade(npc: Npc) {
        var pick: Role? = null
        var all = false
        startDialogue(npc) {
            chatNpc(neutral, "Which role would you like to train up?") // Authored (not Wiki).
            val choice =
                choice5(
                    label(Role.Attacker), Role.Attacker,
                    label(Role.Defender), Role.Defender,
                    label(Role.Collector), Role.Collector,
                    label(Role.Healer), Role.Healer,
                    "Every role to level $MAX_LEVEL.", null,
                )
            if (choice == null) all = true else pick = choice
        }
        val roles = if (all) Role.entries else listOfNotNull(pick)
        for (role in roles) setLevel(player, role, if (all) MAX_LEVEL else level(player, role) + 1)
        startDialogue(npc) {
            val line =
                if (all) "Every role is now level $MAX_LEVEL." // Authored (not Wiki).
                else "Your ${pick!!.title} level is now ${level(player, pick!!)}." // Authored (not Wiki).
            chatNpc(happy, line)
        }
    }

    private fun ProtectedAccess.label(role: Role): String {
        val lvl = level(player, role)
        return if (lvl >= MAX_LEVEL) "${role.title} (level $MAX_LEVEL)" else "${role.title} (level $lvl -> ${lvl + 1})"
    }

    enum class Role(val title: String) {
        Attacker("Attacker"),
        Defender("Defender"),
        Collector("Collector"),
        Healer("Healer"),
    }

    companion object {
        const val MAX_LEVEL = 5

        private fun bit(role: Role) =
            when (role) {
                Role.Attacker -> BaRoleVarBits.attacker
                Role.Defender -> BaRoleVarBits.defender
                Role.Collector -> BaRoleVarBits.collector
                Role.Healer -> BaRoleVarBits.healer
            }

        /** Role level 1-5. */
        fun level(player: Player, role: Role): Int = player.vars[bit(role)].coerceIn(1, MAX_LEVEL)

        fun setLevel(player: Player, role: Role, level: Int) =
            VarPlayerIntMapSetter.set(player, bit(role), level.coerceIn(1, MAX_LEVEL))
    }
}

internal object BaRoleNpcs : NpcReferences() {
    val connad = find("barbassault_barbarian_commander")
}

internal object BaRoleVarBits : VarBitReferences() {
    val attacker = find("barbassult_rolelevel_att")
    val defender = find("barbassult_rolelevel_def")
    val collector = find("barbassult_rolelevel_col")
    val healer = find("barbassult_rolelevel_heal")
}
