package org.rsmod.content.skills.runecraft

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.events.interact.NpcEvents
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc2
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onOpNpc5
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.events.UnboundEvent
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The rune essence mine teleporters (OSRS Wiki "Rune Essence mine"): Aubury (Varrock, see
 * [Runecraft]), Archmage Sedridor (Wizards' Tower basement), Wizard Cromperty (East Ardougne),
 * Brimstail (Tree Gnome Stronghold cave) and Wizard Distentor (Wizards' Guild). Their "Teleport" op
 * appears once Rune Mysteries is complete (the cache multinpcs on `runemysteries`).
 *
 * Every teleport also charges a carried Enter the Abyss scrying orb: each teleporter sets its
 * cache varbit (`rcu_essencespot_*`, varp `abyssal_warp` bits 13-17); three different ones fill
 * the orb (OSRS Wiki "Scrying orb"). The varbits are kept, so a lost orb doesn't lose progress.
 *
 * The mine's portals return the player to the teleporter that sent them (OSRS Wiki "Rune essence
 * mine"), kept in a saved varp so a relog in the mine still returns there; none recorded -> Aubury
 * (Authored, not Wiki). The landing tile is the teleporter's Wiki map tile (Authored, not Wiki).
 */
class EssenceMine
@Inject
constructor(private val npcTypes: NpcTypeList, private val diaries: AchievementDiaries) : PluginScript() {
    override fun ScriptContext.startup() {
        bindTeleport(EssenceMineNpcs.sedridor, EssenceSpot.WizardsTower)
        for (cromperty in EssenceMineNpcs.crompertys) bindTeleport(cromperty, EssenceSpot.Cromperty)
        bindTeleport(EssenceMineNpcs.brimstail, EssenceSpot.Brimstail)
        bindTeleport(EssenceMineNpcs.distentor, EssenceSpot.WizardsGuild)
    }

    /** Binds [npc]'s "Teleport" op, unless a higher-tier script (a quest) already claims it. */
    private fun ScriptContext.bindTeleport(npc: NpcType, spot: EssenceSpot) {
        val op = npcTypes[npc].op.indexOfFirst { it.equals("Teleport", ignoreCase = true) } + 1
        val event =
            when (op) {
                1 -> NpcEvents.Op1::class.java
                2 -> NpcEvents.Op2::class.java
                3 -> NpcEvents.Op3::class.java
                4 -> NpcEvents.Op4::class.java
                5 -> NpcEvents.Op5::class.java
                else -> error("EssenceMine: ${npc.internalName} has no Teleport op")
            }
        if (eventBus.isClaimed(event, npc.id)) return
        val action: suspend ProtectedAccess.(Npc) -> Unit = {
            val went = teleportToEssenceMine(it, spot)
            // Ardougne Easy: "Have Wizard Cromperty teleport you to the Rune Essence mine."
            if (went && spot == EssenceSpot.Cromperty) diaries.complete(player, DiaryTask.ArdyCromperty)
            // Lumbridge & Draynor Easy: "Have Sedridor teleport you to the Rune essence mine."
            if (went && spot == EssenceSpot.WizardsTower) diaries.complete(player, DiaryTask.LumbSedridor)
            // Western Provinces Easy: "Have Brimstail teleport you to the Essence Mine."
            if (went && spot == EssenceSpot.Brimstail) diaries.complete(player, DiaryTask.WesternBrimstail)
        }
        when (op) {
            1 -> onOpNpc1(npc) { action(it.npc) }
            2 -> onOpNpc2(npc) { action(it.npc) }
            3 -> onOpNpc3(npc) { action(it.npc) }
            4 -> onOpNpc4(npc) { action(it.npc) }
            5 -> onOpNpc5(npc) { action(it.npc) }
        }
    }
}

/** The five essence-mine teleporters, each with the cache varbit a scrying orb records. */
public enum class EssenceSpot(internal val varbit: () -> VarBitType, internal val exit: CoordGrid) {
    // Wiki npc map pins: Aubury's shop, Archmage Sedridor, Wizard Cromperty, Brimstail, Distentor.
    Aubury({ EssenceMineVarBits.aubury }, RunecraftData.auburyShop),
    WizardsTower({ EssenceMineVarBits.wizardstower }, CoordGrid(3103, 9571, 0)),
    Cromperty({ EssenceMineVarBits.cromperty }, CoordGrid(2684, 3325, 0)),
    Brimstail({ EssenceMineVarBits.brimstail }, CoordGrid(2409, 9817, 0)),
    WizardsGuild({ EssenceMineVarBits.wizardsguild }, CoordGrid(2591, 3088, 0)),
}

/** Where the mine's portals send the player: back to whoever teleported them in. */
internal fun Player.essenceMineExit(): CoordGrid =
    EssenceSpot.entries.getOrNull(vars[RunecraftVarps.essence_teleporter] - 1)?.exit
        ?: EssenceSpot.Aubury.exit

/** How many different teleporters have charged the player's scrying orb (Enter the Abyss). */
public fun Player.essenceSpotsCharged(): Int = EssenceSpot.entries.count { vars[it.varbit()] != 0 }

/** With the QuestGates toggle on, the essence mine needs Rune Mysteries (cache end state 6). */
internal fun ProtectedAccess.passesRuneMysteriesGate(): Boolean {
    if (!player.isFeatureOn(Feature.QuestGates)) return true
    if (player.vars[RunecraftVarps.runemysteries] >= RUNE_MYSTERIES_END) return true
    mes("You need to complete Rune Mysteries to do that.")
    return false
}

/** [npc]'s incantation and the teleport to the rune essence mine (charges a scrying orb). */
internal suspend fun ProtectedAccess.teleportToEssenceMine(npc: Npc, spot: EssenceSpot): Boolean {
    if (!passesRuneMysteriesGate()) return false
    npc.say("Senventior Disthine Molenko!")
    delay(2)
    telejump(RunecraftData.essenceMine)
    VarPlayerIntMapSetter.set(player, RunecraftVarps.essence_teleporter, spot.ordinal + 1)
    chargeScryingOrb(spot)
    return true
}

/** Brimstail's Talk-to "Can you teleport me to the Rune Essence Mine?" (The Eyes of Glouphrie / his transcript). */
public suspend fun ProtectedAccess.brimstailEssenceTeleport(npc: Npc): Boolean =
    teleportToEssenceMine(npc, EssenceSpot.Brimstail)

private fun ProtectedAccess.chargeScryingOrb(spot: EssenceSpot) {
    if (invTotal(inv, EssenceMineObjs.orb_empty) == 0) return
    val varbit = spot.varbit()
    val fresh = player.vars[varbit] == 0
    if (fresh) VarPlayerIntMapSetter.set(player, varbit, 1)
    if (player.essenceSpotsCharged() >= ORB_SPOTS) {
        invReplace(inv, EssenceMineObjs.orb_empty, 1, EssenceMineObjs.orb_full)
        mes("Your scrying orb is now full of mystical teleport energy.") // Authored (not Wiki).
        publish(ScryingOrbFilledEvent(player))
    } else if (fresh) {
        mes("Your scrying orb absorbs some of the teleport's energy.") // Authored (not Wiki).
    }
}

/** Published when [player]'s scrying orb fills (Enter the Abyss moves to its QH stage 3). */
public class ScryingOrbFilledEvent(public val player: Player) : UnboundEvent

private const val RUNE_MYSTERIES_END = 6
private const val ORB_SPOTS = 3

internal object EssenceMineNpcs : NpcReferences() {
    val sedridor = find("head_wizard_2op")
    val crompertys = listOf(find("cromperty_pre_diary"), find("cromperty_post_diary"))
    val brimstail = find("gnome_brimstail_2op")
    val distentor = find("guild_wizard_2op")
}

internal object EssenceMineObjs : ObjReferences() {
    val orb_empty = find("scrying_orb_empty")
    val orb_full = find("scrying_orb_full")
}

internal object EssenceMineVarBits : VarBitReferences() {
    val aubury = find("rcu_essencespot_aubury")
    val wizardstower = find("rcu_essencespot_wizardstower")
    val cromperty = find("rcu_essencespot_cromperty")
    val brimstail = find("rcu_essencespot_brimstail")
    val wizardsguild = find("rcu_essencespot_wizardsguild")
}
