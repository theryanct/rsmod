package org.rsmod.content.generic.npcs.townsfolk

import jakarta.inject.Inject
import org.rsmod.api.config.refs.varobjs
import org.rsmod.api.obj.charges.ObjChargeManager
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Lieve McCracken, by the Kraken Cove's entrance (Wiki "Lieve McCracken", "Transcript:Lieve McCracken"). Talk-to runs her
 * dialogue. Kraken tentacles used on her (noted too) are kept for the player, never given back (varbit
 * kraken_cove_tentaclesstored). A trident of the seas or of the swamp, charged or not, used on her with 10 stored
 * becomes its enhanced form (20,000 charges at most, PoweredStaffSpecs).
 * Estimates (not on the Wiki pages read): its charges are kept; a "full" trident becomes the enhanced one with 2,500
 * charges; ornamented tridents are taken too and keep their ornament.
 * Not here: her stopping a player off a Slayer task from attacking the cove's monsters (her "leave m' Kraken alone!"
 * lines); the transcript's "don't stick that too near the waterfiends" line, whose condition the Wiki doesn't know.
 * The transcript's "Bit early to be drinking" branch ends there (`{{tact|other}}`: no next line given).
 */
class LieveMcCrackenScript @Inject constructor(private val charges: ObjChargeManager) : PluginScript() {
    override fun ScriptContext.startup() {
        onOpNpc1(LieveNpcs.lieve) { startDialogue(it.npc) { greeting() } }
        onOpNpcU(LieveNpcs.lieve) { usedOn(it.npc, it.objType, it.invSlot) }
    }

    /* Talk-to */

    private suspend fun Dialogue.greeting() {
        chatNpc(drunk, "*hic* G'day! Do ya... ... well, do ya need any help with yer trident? *buuurrrp*")
        when (choice4(EARLY, 1, WHO, 2, CAVE, 3, TRIDENTS, 4)) {
            1 -> early()
            2 -> who()
            3 -> cave()
            4 -> tridents()
        }
    }

    private suspend fun Dialogue.early() {
        chatPlayer(quiz, EARLY)
        chatNpc(drunk, "Why?! What time *hic* is it?")
        chatPlayer(confused, "Hmm, I've no idea.")
        chatNpc(drunk, "I can drink to that!")
    }

    private suspend fun Dialogue.who() {
        chatPlayer(quiz, WHO)
        chatNpc(drunk, "What!? Why I'm the infamous pirate Lieve McCracken! You've not heard of me?")
        chatPlayer(neutral, "Hmm, can't say I have.")
        chatNpc(drunk, "I'm wanted in several *hic* kingdoms - murder, armed robbery and even *hic* flag desecration!")
        chatPlayer(quiz, "Shouldn't you be in hiding?")
        chatNpc(drunk, "I'm sorry, but *hic* do ya see anyone here?")
        chatPlayer(neutral, "I guess you could call this hiding. If you're some famous pirate, where's you ship?")
        chatNpc(drunk, "*hic* My last expedition didn't end too well for my boat... or crew *hic*.")
        when (choice4(CAVE, 1, EARLY, 2, TRIDENTS, 3, LEAVE, 4)) {
            1 -> cave()
            2 -> early()
            3 -> tridents()
            4 -> leave()
        }
    }

    private suspend fun Dialogue.cave() {
        chatPlayer(quiz, CAVE)
        chatNpc(drunk, "The fruits o' my labour... and some waterfiends, those were a surprise *hic* to be sure, but a welcome one.")
        chatPlayer(confused, "Umm, fruits?")
        chatNpc(drunk, "Oh, not *hic* actual fruits, silly! A relative o' mine wanted a cave full o' Krakens, so here *hic* I am.")
        chatPlayer(quiz, "And why are you so drunk?")
        chatNpc(sad, "Well, the Krakens destroyed m' ship, killed m' crew, the rum it's... all I 'ave left.")
        chatPlayer(quiz, "Sorry about that, so... Can I kill some Krakens?")
        chatNpc(drunk, "If you've been assigned some by a slayer master, I don't see *hic* why not.")
        chatPlayer(quiz, "And if I havn't been?")
        chatNpc(drunk, "Then ya can leave m' Krakens *hic* alone.")
        chatPlayer(confused, "Umm... ok then.")
        when (choice4(WHO, 1, EARLY, 2, TRIDENTS, 3, LEAVE, 4)) {
            1 -> who()
            2 -> early()
            3 -> tridents()
            4 -> leave()
        }
    }

    private suspend fun Dialogue.tridents() {
        chatPlayer(neutral, TRIDENTS)
        val stored = stored(access)
        val intro = "If ya brings me a trident, I can enhance it for ya. It'll store 20,000 charges, not just 2,500."
        when {
            stored == 0 -> {
                chatNpc(drunk, "$intro But I wants payin' fer the job.")
                chatNpc(drunk, "Give me 10 kraken tentacles first. I'll hold onto 'em for ya. Then ya can bring me a trident to enhance, an' I'll get to work for ya.")
            }
            stored < ENHANCE_COST -> {
                val brought = if (stored == 1) "one tentacle" else "$stored tentacles"
                val more = ENHANCE_COST - stored
                val pass = if (more == 1) "one more tentacle" else "$more more tentacles"
                chatNpc(drunk, "$intro Ya brought me $brought so far, but I'll want 10 of 'em to do the job.")
                chatNpc(drunk, "Just pass me $pass, then give me yer trident an' I'll get to work for ya.")
            }
            else -> {
                chatNpc(drunk, "$intro Ya brought me $stored tentacles; I'll use up 10 of 'em to do the job.")
                chatNpc(drunk, "Just pass me yer trident an' I'll get to work for ya.")
            }
        }
        when (choice3(CAVE, 1, WHO, 2, LEAVE, 3)) {
            1 -> cave()
            2 -> who()
            3 -> leave()
        }
    }

    private suspend fun Dialogue.leave() {
        chatPlayer(neutral, LEAVE)
        chatNpc(drunk, "Wow, so original.")
    }

    /* Items used on her */

    private suspend fun ProtectedAccess.usedOn(npc: Npc, obj: UnpackedObjType, slot: Int) {
        when {
            obj.id == LieveObjs.kraken_tentacle.id || obj.id == LieveObjs.cert_kraken_tentacle.id -> startDialogue(npc) { tentacles() }
            obj.id == LieveObjs.abyssal_tentacle.id ->
                startDialogue(npc) { chatNpc(angry, "Ugh - what's that? It's got a whip stuck in it! I don't want that! Take it away!") }
            ENHANCED.any { it.id == obj.id } -> startDialogue(npc) { chatNpc(drunk, "That trident's already been enhanced, ya ninny!") }
            ENHANCES.keys.any { it.id == obj.id } -> enhance(npc, obj, slot)
            else -> startDialogue(npc) { chatNpc(drunk, "No thanks.") }
        }
    }

    private suspend fun Dialogue.tentacles() {
        val held = held(access)
        if (held == 0) return
        val already = stored(access)
        val one = held == 1
        chatNpc(
            drunk,
            (if (one) "I see ya got a tentacle there. Do ya want me to hold onto it for ya?" else "I see ya got $held tentacles there. Do ya want me to hold onto 'em for ya?") +
                " For every 10 ya gives me, I'll enhance a trident for ya.",
        )
        val keep = "Remember, I won't give 'em back. Once ya gives me a tentacle, I keep it."
        chatNpc(drunk, if (already == 0) keep else "$keep Ya already gave me $already.")
        val give =
            if (one) choice2("Give it to her.", true, "Do not give it to her.", false, title = "Lieve will not return your tentacle.")
            else choice2("Give them to her.", true, "Do not give them to her.", false, title = "Lieve will not return your tentacles.")
        if (!give) {
            chatPlayer(neutral, if (one) "No, I think I'll hold onto it myself." else "No, I think I'll hold onto them myself.")
            return
        }
        // Counted again after the waits: what she takes is what is still held, up to what her varbit holds.
        val room = maxStored() - stored(access)
        var given = 0
        for (type in listOf(LieveObjs.kraken_tentacle, LieveObjs.cert_kraken_tentacle)) {
            val take = minOf(access.invTotal(player.inv, type), room - given)
            if (take <= 0) continue
            access.invDel(player.inv, type, take)
            given += take
        }
        if (given == 0) return
        val now = stored(access) + given
        VarPlayerIntMapSetter.set(player, LieveVarBits.tentacles_stored, now)
        val count = if (now == 1) "one tentacle" else "$now tentacles"
        val then = if (now < ENHANCE_COST) "Once ye've brought me 10, ya can hand me a trident, an' I'll enhance it." else "For every 10, ya can hand me a trident, an' I'll enhance it."
        chatNpc(drunk, "Thanks. I've got $count stored for ya now. $then")
    }

    private suspend fun ProtectedAccess.enhance(npc: Npc, obj: UnpackedObjType, slot: Int) {
        val stored = stored(this)
        if (stored < ENHANCE_COST) {
            val text = "Ya gotta bring me 10 tentacles before I'll enhance yer tridents for ya."
            startDialogue(npc) {
                chatNpc(
                    drunk,
                    when (stored) {
                        0 -> "$text Just hand 'em to me when ye've got 'em."
                        1 -> "$text So far ya brought me one."
                        else -> "$text So far ya brought me $stored."
                    },
                )
            }
            return
        }
        val held = inv[slot]
        if (held == null || held.id != obj.id) return
        val (into, fullCharges) = ENHANCES.entries.first { it.key.id == obj.id }.value
        if (fullCharges > 0) {
            // A "full" trident's 2,500 charges are its type, not its vars: the enhanced one holds them as charges.
            inv[slot] = InvObj(into, 1)
            charges.addCharges(inv, slot, fullCharges, varobjs.charges_32767, ENHANCED_MAX)
        } else {
            inv[slot] = InvObj(into, held.count, held.vars)
        }
        val left = stored - ENHANCE_COST
        VarPlayerIntMapSetter.set(player, LieveVarBits.tentacles_stored, left)
        val more =
            when (left) {
                0 -> "She has no more tentacles stored for you."
                1 -> "She has one more tentacle stored for you."
                else -> "She has $left more tentacles stored for you."
            }
        startDialogue(npc) { objbox(inv[slot] ?: InvObj(into, 1), "Lieve enhances your trident. $more") }
    }

    private fun stored(access: ProtectedAccess): Int = access.player.vars[LieveVarBits.tentacles_stored]

    private fun held(access: ProtectedAccess): Int =
        access.invTotal(access.player.inv, LieveObjs.kraken_tentacle) + access.invTotal(access.player.inv, LieveObjs.cert_kraken_tentacle)

    /** The most her varbit holds. */
    private fun maxStored(): Int = LieveVarBits.tentacles_stored.let { (1 shl (it.msb - it.lsb + 1)) - 1 }

    private companion object {
        const val ENHANCE_COST = 10
        /** PoweredStaffSpecs: the enhanced tridents hold 20,000. */
        const val ENHANCED_MAX = 20_000
        const val EARLY = "Bit early to be drinking, isn't it?"
        const val WHO = "Who are you?"
        const val CAVE = "So, what's in the cave?"
        const val TRIDENTS = "Let's talk about tridents."
        const val LEAVE = "I'll be, heh, leaving you now..."

        /** Trident -> (its enhanced form, the charges a "full" one brings: 0 = its vars are kept). */
        val ENHANCES: Map<ObjType, Pair<ObjType, Int>> =
            with(LieveObjs) {
                mapOf(
                    tots_charged to (tots_i_charged to 0),
                    tots_uncharged to (tots_i_uncharged to 0),
                    tots_charged_orn to (tots_i_charged_orn to 0),
                    tots_uncharged_orn to (tots_i_uncharged_orn to 0),
                    tots to (tots_i_uncharged to 2_500),
                    tots_orn to (tots_i_uncharged_orn to 2_500),
                    toxic_tots_charged to (toxic_tots_i_charged to 0),
                    toxic_tots_uncharged to (toxic_tots_i_uncharged to 0),
                    toxic_tots_charged_orn to (toxic_tots_i_charged_orn to 0),
                    toxic_tots_uncharged_orn to (toxic_tots_i_uncharged_orn to 0),
                )
            }

        val ENHANCED: List<ObjType> =
            with(LieveObjs) {
                listOf(
                    tots_i_charged, tots_i_uncharged, tots_i_charged_orn, tots_i_uncharged_orn,
                    toxic_tots_i_charged, toxic_tots_i_uncharged, toxic_tots_i_charged_orn, toxic_tots_i_uncharged_orn,
                )
            }
    }
}

object LieveNpcs : NpcReferences() {
    val lieve = find("slayer_kraken_cove_lieve")
}

object LieveVarBits : VarBitReferences() {
    val tentacles_stored = find("kraken_cove_tentaclesstored")
}

object LieveObjs : ObjReferences() {
    val kraken_tentacle = find("kraken_tentacle")
    val cert_kraken_tentacle = find("cert_kraken_tentacle")
    val abyssal_tentacle = find("abyssal_tentacle")
    val tots = find("tots")
    val tots_orn = find("tots_orn")
    val tots_charged = find("tots_charged")
    val tots_uncharged = find("tots_uncharged")
    val tots_charged_orn = find("tots_charged_orn")
    val tots_uncharged_orn = find("tots_uncharged_orn")
    val tots_i_charged = find("tots_i_charged")
    val tots_i_uncharged = find("tots_i_uncharged")
    val tots_i_charged_orn = find("tots_i_charged_orn")
    val tots_i_uncharged_orn = find("tots_i_uncharged_orn")
    val toxic_tots_charged = find("toxic_tots_charged")
    val toxic_tots_uncharged = find("toxic_tots_uncharged")
    val toxic_tots_charged_orn = find("toxic_tots_charged_orn")
    val toxic_tots_uncharged_orn = find("toxic_tots_uncharged_orn")
    val toxic_tots_i_charged = find("toxic_tots_i_charged")
    val toxic_tots_i_uncharged = find("toxic_tots_i_uncharged")
    val toxic_tots_i_charged_orn = find("toxic_tots_i_charged_orn")
    val toxic_tots_i_uncharged_orn = find("toxic_tots_i_uncharged_orn")
}
