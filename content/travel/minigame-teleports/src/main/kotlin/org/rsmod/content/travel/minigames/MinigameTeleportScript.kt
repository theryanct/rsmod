package org.rsmod.content.travel.minigames

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.area.AreaBlocks
import org.rsmod.api.player.isInCombat
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.stat.PlayerSkillXP
import org.rsmod.api.player.ui.ifOpenSub
import org.rsmod.api.player.ui.ifSetEvents
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onIfOverlayButton
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.other.teleportjewellery.WildernessLevel
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Player
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.game.type.interf.IfSubType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Grouping tab + Minigame Teleport. The chat-channel side panel's 4th tab (side_channels:tab_3)
 * opens the Grouping interface (76). Its Teleport button opens a server menu of the minigames
 * (stopgap: the real dropdown keeps its pick in client varc 64, and how that reaches the server
 * isn't decoded yet), then casts with the Wiki's 20-minute cooldown (custom varp
 * minigame_tele_last, minutes since the epoch). Destinations are the OSRS Wiki's Minigame
 * Teleport arrival spots (wiki-cache/Minigame_Teleport.md); Rat Pits asks which city.
 *
 * The spellbooks' Minigame Teleport spell opens the same menu (same cooldown).
 *
 * Later polish: the real dropdown selection, the cast's full animation stages and interruption.
 */
class MinigameTeleportScript
@Inject
constructor(
    private val eventBus: EventBus,
    private val protectedAccess: ProtectedAccessLauncher,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private class Minigame(val name: String, val spots: List<Pair<String, CoordGrid>>)

    private val minigames =
        listOf(
            Minigame("Barbarian Assault", listOf("" to CoordGrid(2531, 3577))),
            Minigame("Blast Furnace", listOf("" to CoordGrid(2930, 10193))),
            Minigame("Burthorpe Games Room", listOf("" to CoordGrid(2899, 3553))),
            Minigame("Castle Wars", listOf("" to CoordGrid(2442, 3093))),
            Minigame("Clan Wars", listOf("" to CoordGrid(3149, 3634))),
            Minigame("Fishing Trawler", listOf("" to CoordGrid(2658, 3157))),
            Minigame("Giants' Foundry", listOf("" to CoordGrid(3361, 3149))),
            Minigame("Guardians of the Rift", listOf("" to CoordGrid(3615, 9477))),
            Minigame("Last Man Standing", listOf("" to CoordGrid(3149, 3634))),
            Minigame("Mage Training Arena", listOf("" to CoordGrid(3363, 3295))),
            Minigame("Mastering Mixology", listOf("" to CoordGrid(1388, 2918))),
            Minigame("Nightmare Zone", listOf("" to CoordGrid(2609, 3114))),
            Minigame(PEST_CONTROL, listOf("" to CoordGrid(2658, 2663))),
            Minigame(
                "Rat Pits",
                listOf(
                    "Ardougne" to CoordGrid(2561, 3320),
                    "Varrock" to CoordGrid(3267, 3400),
                    "Keldagrim" to CoordGrid(2914, 10193),
                    "Port Sarim" to CoordGrid(3018, 3232),
                ),
            ),
            Minigame("Shades of Mort'ton", listOf("" to CoordGrid(3506, 3304))),
            Minigame("Sorceress's Garden", listOf("" to CoordGrid(3321, 3138))),
            Minigame("Soul Wars", listOf("" to CoordGrid(2210, 2857))),
            Minigame("Tithe Farm", listOf("" to CoordGrid(1792, 3501))),
            Minigame("Trouble Brewing", listOf("" to CoordGrid(3816, 3024))),
            Minigame("TzHaar Fight Pit", listOf("" to CoordGrid(2399, 5177))),
        )

    private var Player.lastMinute: Int
        get() = vars[MinigameVarps.last]
        set(value) = VarPlayerIntMapSetter.set(this, MinigameVarps.last, value)

    override fun ScriptContext.startup() {
        onIfOverlayButton(MinigameComponents.grouping_tab) { player.openGrouping() }
        onIfOverlayButton(MinigameComponents.teleport) { player.chooseTeleport() }
        // The spellbooks' Minigame Teleport spell: same menu and cooldown.
        for (spell in MinigameComponents.spellbook_teleports) {
            onIfOverlayButton(spell) { player.chooseTeleport() }
        }
    }

    private fun Player.openGrouping() {
        ifOpenSub(MinigameInterfaces.grouping, MinigameComponents.contents, IfSubType.Overlay, eventBus)
        ifSetEvents(MinigameComponents.teleport, -1..-1, IfEvent.Op1)
    }

    private fun Player.chooseTeleport() {
        if (AreaBlocks.teleportBlocked(this)) return
        // Wiki "Minigame Teleport": "Minigame teleports cannot be cast from ... the Wilderness, player-owned
        // houses" (the house is not checked yet). Ferox Enclave is the Wilderness's safe zone (Wiki "Ferox Enclave": "(safezone)"), where its
        // own Clan Wars and Last Man Standing teleports land: it works there.
        if (WildernessLevel.of(coords) > 0 && !inFeroxEnclave(coords)) {
            mes("You can't use this teleport in the Wilderness.") // Authored (not Wiki).
            return
        }
        if (isInCombat()) {
            mes("You can't use this teleport while you are in combat.")
            return
        }
        val left = COOLDOWN_MINUTES - (currentMinute() - lastMinute)
        if (lastMinute > 0 && left > 0) {
            val unit = if (left == 1) "minute" else "minutes"
            mes("You need to wait another $left $unit to use the minigame teleport.")
            return
        }
        val started =
            protectedAccess.launch(this, busyText = "You're busy right now.") { pickAndCast() }
        if (!started) {
            mes("Please finish what you're doing first.")
        }
    }

    private suspend fun ProtectedAccess.pickAndCast() {
        val picked =
            menu("Minigame Teleport", hotkeys = false, choices = minigames.map { it.name } + "Cancel")
        val minigame = minigames.getOrNull(picked) ?: return
        val spot =
            if (minigame.spots.size == 1) {
                minigame.spots.first().second
            } else {
                val which =
                    menu(minigame.name, hotkeys = false, choices = minigame.spots.map { it.first })
                minigame.spots.getOrNull(which)?.second ?: return
            }
        // Close the menu before the cast: delay() aborts (protected access lost) when the main
        // modal it saw at the start has changed, and the menu closing mid-cast did exactly that,
        // so the teleport silently never happened.
        ifClose()
        anim(MinigameSeqs.incantation)
        delay(CAST_TICKS)
        anim(MinigameSeqs.teleporting)
        spotanim(MinigameSpots.teleport)
        delay(TELEPORT_TICKS)
        player.lastMinute = currentMinute()
        telejump(spot)
        resetAnim()
        // Western Provinces Easy: "Teleport to Pest Control using the Minigame Teleport." (Wiki: 40
        // combat, the destination's requirement; this menu doesn't refuse below it, so the credit does).
        if (minigame.name == PEST_CONTROL && PlayerSkillXP.calculateCombatLevel(player) >= PEST_CONTROL_COMBAT) {
            diaries.complete(player, DiaryTask.WesternPestTeleport)
        }
    }

    private fun currentMinute(): Int = (System.currentTimeMillis() / 60_000L).toInt()

    /**
     * Authored bounds, no source gives the enclave's edge: a box around its walls, from the Wiki's pins inside
     * it (Ferox 3127,3635; the banker 3135,3629; Sigismund 3135,3622; the ring of dueling's landing 3151,3635;
     * the Wiki map's centre 3137,3623).
     */
    private fun inFeroxEnclave(c: CoordGrid): Boolean = c.level == 0 && c.x in FEROX_X && c.z in FEROX_Z

    private companion object {
        private const val COOLDOWN_MINUTES = 20
        private const val CAST_TICKS = 8
        private const val TELEPORT_TICKS = 4
        private const val PEST_CONTROL = "Pest Control"
        private const val PEST_CONTROL_COMBAT = 40
        private val FEROX_X = 3123..3156
        private val FEROX_Z = 3617..3647
    }
}

internal object MinigameInterfaces : InterfaceReferences() {
    val grouping = find("grouping")
}

internal object MinigameComponents : ComponentReferences() {
    /** The chat-channel side panel's Grouping tab button. */
    val grouping_tab = find("side_channels:tab_3")
    val contents = find("side_channels:contents")
    val teleport = find("grouping:teleport")
    /** Minigame Teleport on the standard, ancient, lunar and arceuus spellbooks. */
    val spellbook_teleports =
        listOf(
            find("magic_spellbook:teleport_minigame_standard"),
            find("magic_spellbook:teleport_minigame_ancient"),
            find("magic_spellbook:teleport_minigame_lunar"),
            find("magic_spellbook:teleport_minigame_arceuus"),
        )
}

internal object MinigameSeqs : SeqReferences() {
    val incantation = find("aide_reciting_incantation")
    val teleporting = find("aide_player_teleporting")
}

internal object MinigameSpots : SpotanimReferences() {
    val teleport = find("aide_player_teleport")
}

/** Custom (ui range, 65329): minute (since the epoch) of the last minigame teleport, 0 = never. */
internal object MinigameVarps : VarpReferences() {
    val last = find("minigame_tele_last")
}

internal object MinigameVarpBuilder : VarpBuilder() {
    init {
        build("minigame_tele_last")
    }
}
