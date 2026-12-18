package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.config.refs.objs
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.events.interact.HeldEquipEvents
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.onEvent
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.handinthesand.HandInTheSand.Companion.HAND_IN_THE_SAND
import org.rsmod.content.quests.undergroundpass.UndergroundPass.Companion.UNDERGROUND_PASS
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.isType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Ardougne Achievement Diary, Medium tier: the tasks whose content didn't exist yet.
 *
 * - Bert (Transcript:Bert, "Subsequent times following completion of The Hand in the Sand"): once
 *   a day he carries 84 buckets of sand to the bank (`yanille_sand_claimed`, cleared by the diary
 *   daily reset); claiming is "Claim buckets of sand from Bert in Yanille." His Sand op does the same.
 *   Not built: the Ardougne Elite reward (automatic delivery on login, and its notify toggles) - the
 *   Elite tier isn't built; the "no longer want deliveries" option only matters for that delivery.
 * - Dark Mage, West Ardougne (Transcript:Dark Mage, post-quest): "Can you upgrade my Staff of Iban?"
 *   for 200,000 coins turns Iban's staff into Iban's staff (u) (the upgrade's own lines are
 *   missing on the Wiki: an authored box). Staff charges aren't modelled on this server, so his
 *   recharge and repair options aren't offered. Upgrading, or equipping an upgraded staff anywhere,
 *   is "Equip Iban's upgraded staff or upgrade an Iban staff."
 * - Yanille's south wall: agility.tsv (Agility, the item-gated grapple rows). Swordchick: Creature
 *   Creation (Tower of Life).
 */
class ArdougneMediumScript
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val random: GameRandom,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        with(QuestTalk) {
            for (bert in ArdyMedNpcs.berts) {
                register(npcTypes, bert, HAND_IN_THE_SAND, wants = { player.isQuestComplete(HAND_IN_THE_SAND) }) { talkBert(it) }
            }
            for (mage in ArdyMedNpcs.dark_mages) default(npcTypes, mage) { talkDarkMage(it) }
        }
        for (bert in ArdyMedNpcs.berts) onNpcOpLabel(npcTypes, bert, "Sand") { claimSand(it, talked = false) }
        onEvent<HeldEquipEvents.WearposChange> {
            if (objType.isType(objs.ibans_staff_u)) diaries.complete(player, DiaryTask.ArdyIbanStaff)
        }
    }

    /* Bert (Yanille) */

    private suspend fun ProtectedAccess.talkBert(npc: Npc) {
        var claim = false
        startDialogue(npc) {
            chatNpc(neutral, "'Ello there ${player.displayName}!")
            claim =
                choice2(
                    "Can you deliver my sand to my bank, please?",
                    true,
                    "I'll see you another time.",
                    false,
                )
            if (claim) {
                chatPlayer(neutral, "Can you deliver my sand to my bank, please?")
            } else {
                chatPlayer(neutral, "I'll see you another time.")
            }
        }
        if (claim) claimSand(npc, talked = true)
    }

    private suspend fun ProtectedAccess.claimSand(npc: Npc, talked: Boolean) {
        diaryDailyReset()
        if (vars[DailyVarBits.yanille_sand_claimed] == 1) {
            startDialogue(npc) {
                if (!talked) chatPlayer(neutral, "Did you already give me some sand today?")
                chatNpc(neutral, "Yep, I dropped it off a while ago. Mebbe come back tomorrow fer some more.")
            }
            return
        }
        if (!invAdd(bank, ArdyMedObjs.bucket_sand, SAND_PER_DAY, strict = true).success) {
            startDialogue(npc) {
                chatNpc(
                    neutral,
                    "Eeee, ye've go' no free space in yon bank ${player.displayName}. Make some room " +
                        "'tween the fishes 'n boots fore ye come back ta me.",
                )
                chatPlayer(neutral, "Ok, I'll make some more space in my bank and come back!")
            }
            return
        }
        vars[DailyVarBits.yanille_sand_claimed] = 1
        diaries.complete(player, DiaryTask.ArdyBertSand)
        startDialogue(npc) {
            // Transcript: one of four random deliveries.
            when (random.of(4)) {
                0 -> chatNpc(neutral, "Aye, give me a minute cause I be rushed off me feet!")
                1 -> {
                    chatPlayer(neutral, "Hello Bert, could I have my sand today please?")
                    chatNpc(neutral, "Aye, give me a minute cause I be rushed off me feet!")
                    chatPlayer(neutral, "Thanks for the sand Bert!")
                    return@startDialogue
                }
                2 -> {
                    chatPlayer(neutral, "Hope you're having a good day!")
                    chatNpc(
                        neutral,
                        "Oh arr, no' too bad, though sometoimes, I could do wi' a second pair o' hands! " +
                            "I'll be gettin' on movin' them there buckets o' sand to yer bank!",
                    )
                    chatPlayer(neutral, "Thanks Bert, see you tomorrow!")
                }
                else ->
                    chatNpc(
                        neutral,
                        "I'll ge' on wi' movin' it. Thankee fer makin' sure Sandy go' it in t'neck fer " +
                            "'is double dealin's!",
                    )
            }
            objbox(ArdyMedObjs.bucket_sand, "Bert delivers the sand to your bank.")
        }
    }

    /* The Dark Mage (West Ardougne) */

    private suspend fun ProtectedAccess.talkDarkMage(npc: Npc) {
        if (!player.isQuestComplete(UNDERGROUND_PASS)) {
            startDialogue(npc) {
                chatNpc(
                    neutral,
                    "Why do you interrupt me, traveller? I am experimenting with dark magic; it is a " +
                        "dangerous craft, and I prefer not to be disturbed.",
                )
                chatPlayer(neutral, "I'm just looking around.")
                chatNpc(neutral, "There's nothing to see here, just despair and death.")
            }
            return
        }
        val hasStaff = invTotal(inv, objs.ibans_staff) > 0
        val canPay = invTotal(inv, objs.coins) >= UPGRADE_COST
        var upgrade = false
        startDialogue(npc) {
            chatNpc(
                neutral,
                "Can I help you with something, traveller? I am experimenting with dark magic; it is " +
                    "a dangerous craft, and I prefer not to be disturbed.",
            )
            if (!hasStaff) {
                chatPlayer(neutral, "I'll leave you to it.")
                return@startDialogue
            }
            if (!choice2("Can you upgrade my Staff of Iban?", true, "I'll leave you to it.", false)) {
                chatPlayer(neutral, "I'll leave you to it.")
                return@startDialogue
            }
            chatPlayer(neutral, "Can you upgrade my Staff of Iban?")
            chatNpc(
                neutral,
                "Hah! Yes, I can upgrade it to hold 2500 charges, enough to cast Iban's magic 2500 " +
                    "times at monsters or 1250 times at people like you. That'll cost you 200,000 coins.",
            )
            upgrade =
                if (canPay) {
                    choice2(
                        "Here's 200,000 coins. Please upgrade the staff.",
                        true,
                        "Thanks, I'll bear it in mind.",
                        false,
                    )
                } else {
                    false
                }
            if (upgrade) {
                chatPlayer(neutral, "Here's 200,000 coins. Please upgrade the staff.")
            } else {
                chatPlayer(neutral, "Thanks, I'll bear it in mind.")
            }
        }
        if (!upgrade) return
        if (invTotal(inv, objs.ibans_staff) == 0 || invTotal(inv, objs.coins) < UPGRADE_COST) return
        invDel(inv, objs.coins, UPGRADE_COST)
        invDel(inv, objs.ibans_staff, 1)
        invAdd(inv, objs.ibans_staff_u, 1)
        diaries.complete(player, DiaryTask.ArdyIbanStaff)
        startDialogue(npc) {
            // Authored: the Wiki's upgrade transcript is missing; worded like his repair.
            objbox(objs.ibans_staff_u, "You give the mage 200,000 coins and the staff... The mage upgrades the staff and returns it to you.")
            chatNpc(neutral, "You be careful with that thing!")
        }
    }

    private companion object {
        const val SAND_PER_DAY = 84
        const val UPGRADE_COST = 200_000
    }
}

internal object ArdyMedNpcs : NpcReferences() {
    /** The children of `handsand_bert` (Sand op once the quest is done). */
    val berts = listOf(find("handsand_bert_1op"), find("handsand_bert_2ops"))
    /** The children of `upassmage` (West Ardougne). */
    val dark_mages = listOf(find("upassmage_1op"), find("upassmage_2ops"))
}

internal object ArdyMedObjs : ObjReferences() {
    val bucket_sand = find("bucket_sand")
}
