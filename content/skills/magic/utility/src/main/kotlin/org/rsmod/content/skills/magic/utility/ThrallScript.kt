package org.rsmod.content.skills.magic.utility

import jakarta.inject.Inject
import org.rsmod.api.combat.manager.MagicRuneManager
import org.rsmod.api.combat.manager.MagicRuneManager.CastResult
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.player.features.FollowerRegistry
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onIfOverlayButton
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.spells.MagicSpellRegistry
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.hit.HitType
import org.rsmod.game.interact.InteractionNpc
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.seq.SeqType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Arceuus thralls (OSRS Wiki "Thralls"): the nine Resurrect spells summon a thrall that follows
 * the player and, every 4 ticks, hits the npc the player is fighting for 0 to its max (1 / 2 / 3
 * by tier; thralls always hit). It costs 2 / 4 / 6 Prayer points, lasts 1 tick per current Magic
 * level, and the next resurrection waits 10 seconds (it replaces the current thrall).
 *
 * Simplified: no Book of the Dead check (A Kingdom Divided isn't built, so the book can't be
 * had), attack anims but no projectiles, no location restrictions, and the thrall hits from
 * anywhere within [MAX_REACH] tiles of the player (no per-style attack range).
 */
class ThrallScript
@Inject
constructor(
    private val spells: MagicSpellRegistry,
    private val runes: MagicRuneManager,
    private val xpMods: XpModifiers,
    private val protectedAccess: ProtectedAccessLauncher,
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val npcHitModifier: NpcHitModifier,
    private val random: GameRandom,
    private val clock: MapClock,
    private val registry: FollowerRegistry,
) : PluginScript() {
    private class Thrall(val npc: Npc, val maxHit: Int, val attack: SeqType, val spell: ObjType)

    private val thralls = HashMap<Int, Thrall>()
    /** Player uid -> the map cycle the next resurrection may be cast. */
    private val readyAt = HashMap<Int, Int>()

    override fun ScriptContext.startup() {
        for (spell in SPELLS) {
            onIfOverlayButton(spell.button) { protectedAccess.launch(player) { resurrect(spell) } }
        }
        onPlayerSoftTimer(ThrallTimers.tick) { attack(player) }
        onPlayerLogout { dismiss(player) }
    }

    private fun ProtectedAccess.resurrect(spell: ThrallSpell) {
        val ready = readyAt[player.uid.packed] ?: 0
        if (clock.cycle < ready) {
            mes("You can only resurrect a thrall every 10 seconds.") // Authored (not Wiki).
            return
        }
        if (stat(stats.prayer) < spell.prayer) {
            mes("You need at least ${spell.prayer} Prayer points to cast this spell.") // Authored.
            return
        }
        val magicSpell = spells.getObjSpell(spell.obj) ?: return
        if (runes.attemptCast(player, magicSpell) is CastResult.Failure) return
        statAdvance(stats.magic, magicSpell.castXp * xpMods.get(player, stats.magic))
        statSub(stats.prayer, spell.prayer, 0)
        dismiss(player)
        val npc = Npc(npcTypes[spell.npc], player.coords)
        npcRepo.add(npc, stat(stats.magic).coerceAtLeast(1))
        npc.resetMovement()
        npc.mode = NpcMode.PlayerFollow
        npc.facePlayer(player)
        thralls[player.uid.packed] = Thrall(npc, spell.maxHit, spell.attack, spell.obj)
        // Call follower brings it along; no respawn: a thrall whose time ran out is gone.
        registry.register(player, npc)
        readyAt[player.uid.packed] = clock.cycle + COOLDOWN
        player.softTimer(ThrallTimers.tick, ATTACK_SPEED)
        mes("You resurrect a ${spell.label}.") // Authored (not Wiki).
    }

    private fun attack(player: Player) {
        val thrall = thralls[player.uid.packed]
        if (thrall == null || !thrall.npc.isSlotAssigned) {
            thralls.remove(player.uid.packed)?.let { registry.unregister(player, it.npc) }
            player.clearSoftTimer(ThrallTimers.tick)
            return
        }
        val target = (player.interaction as? InteractionNpc)?.target ?: return
        if (!target.isSlotAssigned || target.hitpoints <= 0) return
        if (target.coords.level != player.coords.level) return
        if (target.coords.chebyshevDistance(player.coords) > MAX_REACH) return
        // Wiki infobox "immunethrall" (npcs.toml thrall_immunity): a thrall doesn't attack that npc at all.
        if (target.type.paramOrNull(params.thrall_immunity) == 1) return
        thrall.npc.faceNpc(target)
        thrall.npc.anim(thrall.attack)
        val damage = random.of(0, thrall.maxHit)
        // The resurrect spell rides as the hit's secondary obj so npc hit modifiers can tell a
        // thrall hit apart (e.g. LeafyMonsters: Wiki, thralls deal no damage to kurask/turoth).
        target.queueHit(player, 1, HitType.Typeless, damage, npcHitModifier, sourceSecondary = thrall.spell)
    }

    private fun dismiss(player: Player) {
        val thrall = thralls.remove(player.uid.packed) ?: return
        registry.unregister(player, thrall.npc)
        player.clearSoftTimer(ThrallTimers.tick)
        if (thrall.npc.isSlotAssigned) npcRepo.del(thrall.npc, Int.MAX_VALUE)
    }

    private class ThrallSpell(
        val button: ComponentType,
        val obj: ObjType,
        val npc: NpcType,
        val maxHit: Int,
        val prayer: Int,
        val label: String,
    ) {
        val attack: SeqType
            get() =
                when {
                    "ghost" in label -> ThrallSeqs.ghost_attack
                    "skeletal" in label -> ThrallSeqs.skeleton_attack
                    else -> ThrallSeqs.zombie_attack
                }
    }

    private companion object {
        const val ATTACK_SPEED = 4
        /** Wiki: ten seconds. */
        const val COOLDOWN = 17
        const val MAX_REACH = 10

        val SPELLS =
            listOf(
                ThrallSpell(ThrallComponents.lesser_ghost, objs.spell_resurrect_lesser_ghost, ThrallNpcs.ghost_lesser, 1, 2, "lesser ghostly thrall"),
                ThrallSpell(ThrallComponents.lesser_skeleton, objs.spell_resurrect_lesser_skeleton, ThrallNpcs.skeleton_lesser, 1, 2, "lesser skeletal thrall"),
                ThrallSpell(ThrallComponents.lesser_zombie, objs.spell_resurrect_lesser_zombie, ThrallNpcs.zombie_lesser, 1, 2, "lesser zombified thrall"),
                ThrallSpell(ThrallComponents.superior_ghost, objs.spell_resurrect_superior_ghost, ThrallNpcs.ghost_superior, 2, 4, "superior ghostly thrall"),
                ThrallSpell(ThrallComponents.superior_skeleton, objs.spell_resurrect_superior_skeleton, ThrallNpcs.skeleton_superior, 2, 4, "superior skeletal thrall"),
                ThrallSpell(ThrallComponents.superior_zombie, objs.spell_resurrect_superior_zombie, ThrallNpcs.zombie_superior, 2, 4, "superior zombified thrall"),
                ThrallSpell(ThrallComponents.greater_ghost, objs.spell_resurrect_greater_ghost, ThrallNpcs.ghost_greater, 3, 6, "greater ghostly thrall"),
                ThrallSpell(ThrallComponents.greater_skeleton, objs.spell_resurrect_greater_skeleton, ThrallNpcs.skeleton_greater, 3, 6, "greater skeletal thrall"),
                ThrallSpell(ThrallComponents.greater_zombie, objs.spell_resurrect_greater_zombie, ThrallNpcs.zombie_greater, 3, 6, "greater zombified thrall"),
            )
    }
}

internal object ThrallComponents : ComponentReferences() {
    val lesser_ghost = find("magic_spellbook:resurrect_lesser_ghost")
    val lesser_skeleton = find("magic_spellbook:resurrect_lesser_skeleton")
    val lesser_zombie = find("magic_spellbook:resurrect_lesser_zombie")
    val superior_ghost = find("magic_spellbook:resurrect_superior_ghost")
    val superior_skeleton = find("magic_spellbook:resurrect_superior_skeleton")
    val superior_zombie = find("magic_spellbook:resurrect_superior_zombie")
    val greater_ghost = find("magic_spellbook:resurrect_greater_ghost")
    val greater_skeleton = find("magic_spellbook:resurrect_greater_skeleton")
    val greater_zombie = find("magic_spellbook:resurrect_greater_zombie")
}

internal object ThrallNpcs : NpcReferences() {
    val ghost_lesser = find("arceuus_thrall_ghost_lesser")
    val ghost_superior = find("arceuus_thrall_ghost_superior")
    val ghost_greater = find("arceuus_thrall_ghost_greater")
    val skeleton_lesser = find("arceuus_thrall_skeleton_lesser")
    val skeleton_superior = find("arceuus_thrall_skeleton_superior")
    val skeleton_greater = find("arceuus_thrall_skeleton_greater")
    val zombie_lesser = find("arceuus_thrall_zombie_lesser")
    val zombie_superior = find("arceuus_thrall_zombie_superior")
    val zombie_greater = find("arceuus_thrall_zombie_greater")
}

internal object ThrallSeqs : SeqReferences() {
    val ghost_attack = find("ghost_update_tendrill_attack_thrall")
    val skeleton_attack = find("skeleton_update_champion_attack_thrall")
    val zombie_attack = find("zombie_update_attack_normal_thrall")
}

internal object ThrallTimers : TimerReferences() {
    /** Custom soft timer (65307, ui range): a thrall's 4-tick attack. */
    val tick = find("thrall_tick")
}
