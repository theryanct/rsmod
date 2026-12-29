package org.rsmod.content.areas.misc.warriorsguild

import jakarta.inject.Inject
import java.util.WeakHashMap
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.death.PlayerDeath
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.npc.owner.NpcOwners
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onAiTimer
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Warriors' Guild animation room (rsmod-backlog#1455 part A): the magical animators, the
 * animated armour, and Shanomi. Wiki pages "Magical Animator", "Animated armour", "Animated <metal>
 * Armour" and "Transcript:Shanomi"; the animator's box from "Transcript:Magical Animator".
 *
 * - A full helm, platebody and platelegs of one metal go into the animator ([AnimatorSets]) and an
 *   armour of that metal comes alive, fighting only the player who made it ([NpcOwners]: anyone else
 *   gets [NOT_YOURS]). It takes melee hits only (Wiki "Animated armour": "immune to ranged and magic
 *   attacks").
 * - Killed, it drops its tokens and the set (drop_tables.tsv, "Animated <metal> Armour"). The hold
 *   ends in the same tick the pieces drop (NpcDeath: the kill event, then the drops), so no save
 *   falls between: a set is never both on the ground and with Shanomi. From then on the pieces
 *   are ordinary drops: a logout treats them like any other, and a crash before they are picked
 *   up loses them, as it loses any monster's drops (the manager's call, 12-28).
 * - Not killed (the 5 minutes run out, the player dies, logs out, or the server goes down), Shanomi
 *   has the set: "My armour disappeared!" gives it back. The 5 minutes and the death are the Wiki's
 *   ("Warriors' Guild": "It will despawn if not defeated within five minutes. Should this happen, or
 *   should the player die against one, the equipment may be retrieved from Shanomi."). Ours: a
 *   logout and a crash count the same, so nothing is lost and nothing is copied. Shanomi's "If kill
 *   you the armour does, also lose armour you will" is kept as her transcript gives it.
 * - One set at a time: a second set is refused until the first is collected (authored message).
 */
class AnimationRoom
@Inject
constructor(
    private val npcRepo: NpcRepository,
    private val aiInteractions: AiPlayerInteractions,
    private val playerDeath: PlayerDeath,
    private val npcTypes: NpcTypeList,
) : PluginScript() {
    /** Shanomi's next overhead line (Wiki: in order, every 15 ticks, then from the start). */
    private val overheadIndex = WeakHashMap<Npc, Int>()

    override fun ScriptContext.startup() {
        onOpLoc1(WarriorsGuildLocs.animator) { animate(it.loc.coords, piece = null) }
        onOpLocU(WarriorsGuildLocs.animator) {
            if (AnimatorSets.isPiece(it.objType.id)) {
                animate(it.loc.coords, piece = it.objType.id)
            } else {
                startDialogue { wrongItem() }
            }
        }
        onOpNpc1(WarriorsGuildNpcs.shanomi) { startDialogue(it.npc) { shanomi() } }
        onOpNpc3(WarriorsGuildNpcs.shanomi) { startDialogue(it.npc) { claimTokens() } }
        onAiTimer(WarriorsGuildNpcs.shanomi) { overhead(npc) }
        for (set in AnimatorSets.all) {
            onModifyNpcHit(set.npc) { if (hit.type != HitType.Melee) hit.damage = 0 }
        }
        onEvent<NpcKilledEvent> { onKill(npc, hero) }
        onPlayerLogout { despawnArmour(player) }
        playerDeath.registerReset { player -> despawnArmour(player) }
    }

    private suspend fun ProtectedAccess.animate(animator: CoordGrid, piece: Int?) {
        if (AnimatorSets.held(player) != null) {
            // Authored (not Wiki): one set at a time.
            mesbox("Shanomi is still looking after your last set of armour. Speak to her first.")
            return
        }
        val set =
            if (piece != null) {
                AnimatorSets.all.firstOrNull { s -> s.pieces.any { it.id == piece } }
                    ?.takeIf { s -> s.pieces.all { player.inv.contains(it) } }
            } else {
                AnimatorSets.carried(player)
            }
        if (set == null) {
            mesbox(
                "You need a suitable platebody, legs and full helm of the same type to activate " +
                    "the armour animator."
            )
            return
        }
        if (!AnimatorSets.take(player, set)) return
        anim(WarriorsGuildSeqs.pickup)
        mesboxNp(
            "You place your armour on the platform where it disappears... The animator hums; " +
                "something appears to be working..."
        )
        delay(2)
        val npc = spawn(player, set, animator)
        delay(1)
        ifClose()
        if (npc.isSlotAssigned && npc.hitpoints > 0) npc.opPlayer2(player, aiInteractions)
    }

    private fun spawn(player: Player, set: AnimatorSets.Set, at: CoordGrid): Npc {
        val npc = Npc(npcTypes[set.npc], at)
        npcRepo.add(npc, LIFETIME_TICKS)
        NpcOwners.claim(npc, player, NOT_YOURS)
        npc.anim(WarriorsGuildSeqs.animate)
        npc.say("I'm ALIVE!")
        return npc
    }

    private fun armourOf(player: Player): Npc? =
        NpcOwners.ownedBy(player).firstOrNull { AnimatorSets.byNpc(it.id) != null }

    /** Not killed: the armour goes and the set stays with Shanomi (the hold is not touched). */
    private fun despawnArmour(player: Player) {
        val npc = armourOf(player) ?: return
        NpcOwners.release(npc)
        if (npc.isSlotAssigned) npcRepo.del(npc, Int.MAX_VALUE)
    }

    private fun onKill(npc: Npc, hero: Player) {
        val set = AnimatorSets.byNpc(npc.id) ?: return
        // The owner is the only one who can hurt it, so the hero is the owner.
        if (!NpcOwners.isOwnedBy(npc, hero)) return
        NpcOwners.release(npc)
        AnimatorSets.releaseOnKill(hero, set)
    }

    private fun overhead(npc: Npc) {
        val index = overheadIndex[npc] ?: 0
        npc.say(OVERHEADS[index])
        overheadIndex[npc] = (index + 1) % OVERHEADS.size
    }

    private suspend fun Dialogue.wrongItem() {
        chatNpcSpecific(
            "Shanomi",
            WarriorsGuildNpcs.shanomi,
            neutral,
            "Plain full plate armour in those machines only you may use, of appropriate " +
                "materials. When other items used, bad things happen, yes!",
        )
        chatPlayer(
            quiz,
            "Okay, so I can only use plain full plate armour of appropriate materials, no trimmed " +
                "armour or unusual kit?",
        )
        chatNpcSpecific("Shanomi", WarriorsGuildNpcs.shanomi, neutral, "It is as you say.")
    }

    private suspend fun Dialogue.shanomi() {
        chatNpc(neutral, "Greetings ${player.displayName}. Welcome you are in the test of combat.")
        options()
    }

    private suspend fun Dialogue.options() {
        val topic =
            if (AnimatorSets.held(player) != null && armourOf(player) == null) {
                choice5(
                    "My armour disappeared!",
                    Topic.Lost,
                    "What do I do here?",
                    Topic.WhatToDo,
                    "Where do the machines come from?",
                    Topic.Machines,
                    "May I claim my tokens please?",
                    Topic.Tokens,
                    "Bye!",
                    Topic.Bye,
                )
            } else {
                choice4(
                    "What do I do here?",
                    Topic.WhatToDo,
                    "Where do the machines come from?",
                    Topic.Machines,
                    "May I claim my tokens please?",
                    Topic.Tokens,
                    "Bye!",
                    Topic.Bye,
                )
            }
        when (topic) {
            Topic.Lost -> lostArmour()
            Topic.WhatToDo -> {
                whatToDo()
                options()
            }
            Topic.Machines -> {
                machines()
                options()
            }
            Topic.Tokens -> {
                chatPlayer(quiz, "May I claim my tokens please?")
                claimTokens()
            }
            Topic.Bye -> {
                chatPlayer(neutral, "Bye!")
                chatNpc(neutral, "Health be with you travelling.")
            }
        }
    }

    private suspend fun Dialogue.lostArmour() {
        chatPlayer(sad, "My armour disappeared!")
        chatNpc(neutral, "Correct you are. Not killed it was. Collected your armour I did.")
        chatPlayer(quiz, "Excellent, may I have it so I can try the machine again?")
        when (AnimatorSets.returnHeld(player)) {
            AnimatorSets.Return.NoSpace -> {
                chatNpc(neutral, "Space you will need in your pack.")
                chatPlayer(neutral, "Okay, I'll go make some room in my inventory and come back.")
            }
            AnimatorSets.Return.Returned -> {
                chatNpc(neutral, "It is as you say.")
                chatPlayer(happy, "Thanks!")
            }
            AnimatorSets.Return.NothingHeld -> Unit
        }
    }

    /**
     * Part A drops the armour's tokens straight from its table, so Shanomi never owes any yet: the
     * Wiki's "not earned" branch. Owed tokens come with the rooms that earn them (part C).
     */
    private suspend fun Dialogue.claimTokens() {
        chatNpc(neutral, "No tokens earned have you. In training activities participate you must.")
        chatPlayer(neutral, "Okay, I'll go see what I can find to do around here to earn some tokens.")
    }

    private suspend fun Dialogue.whatToDo() {
        chatPlayer(quiz, "What do I do here?")
        chatNpc(
            neutral,
            "A spare suit of plate armour need you will. Full helm, plate leggings and platebody " +
                "yes? Placing it in the centre of the magical machines you will be doing. KA- " +
                "POOF! The armour, it attacks most furiously as if",
        )
        chatNpc(neutral, "alive! Kill it you must, yes.")
        chatPlayer(
            confused,
            "So I use a full set of plate armour on the centre plate of the machines and it will " +
                "animate it? Then I have to kill my own armour... how bizarre!",
        )
        chatNpc(
            neutral,
            "Yes. It is as you are saying. For this earn tokens you will. Also gain experience in " +
                "combat you will. Trained long and hard here have I.",
        )
        chatPlayer(quiz, "You're not from around here are you...?")
        chatNpc(neutral, "It is as you say.")
        chatPlayer(quiz, "So will I lose my armour?")
        chatNpc(
            neutral,
            "Lose armour you will if damaged too much it becomes. Rare this is, but still " +
                "possible. If kill you the armour does, also lose armour you will.",
        )
        chatPlayer(
            neutral,
            "So, occasionally I might lose a bit because it's being bashed about and I'll " +
                "obviously lose it if I die... that it?",
        )
        chatNpc(neutral, "It is as you say.")
    }

    private suspend fun Dialogue.machines() {
        chatPlayer(quiz, "Where do the machines come from?")
        chatNpc(neutral, "Make them I did, with magics.")
        chatPlayer(confused, "Magic, in the Warrior's Guild?")
        chatNpc(
            neutral,
            "A skilled warrior also am I. Harrallak mistakes does not make. Potential in my " +
                "invention he sees and opportunity grasps.",
        )
        chatPlayer(
            neutral,
            "I see, so you made the magical machines and Harrallak saw how they could be used in " +
                "the guild to train warrior's combat... interesting. Harrallak certainly is an " +
                "intelligent guy.",
        )
        chatNpc(neutral, "It is as you say.")
    }

    private enum class Topic {
        Lost,
        WhatToDo,
        Machines,
        Tokens,
        Bye,
    }

    companion object {
        /** Wiki "Animated armour": it despawns after 5 minutes if not killed. */
        const val LIFETIME_TICKS: Int = 500

        /** Authored (not Wiki): another player's armour. */
        const val NOT_YOURS: String = "That's not your armour to fight."

        val OVERHEADS: List<String> =
            listOf(
                "Think not dishonestly.",
                "The Way in training is.",
                "Acquainted with every art become.",
                "Ways of all professions know you.",
                "Gain and loss between you must distinguish.",
                "Judgment and understanding for everything develop you must.",
                "Those things which cannot be seen, perceive them.",
                "Trifles pay attention even to.",
                "Do nothing which is of no use.",
                "Way of the Warrior this is.",
            )
    }
}

/**
 * The overhead lines' timers: Shanomi every 15 ticks (Wiki "Transcript:Shanomi"), Kamfreena every
 * 50 (Wiki "Transcript:Kamfreena").
 */
internal object WarriorsGuildNpcEditor : NpcEditor() {
    init {
        edit(WarriorsGuildNpcs.shanomi) { timer = 15 }
        edit(WarriorsGuildNpcs.kamfreena) { timer = 50 }
    }
}
