package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.config.refs.seqs
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.events.interact.HeldEquipEvents
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.shops.ShopBoughtEvent
import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder
import org.rsmod.api.type.refs.inv.InvReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.deserttreasure.ShadowDungeonEntered
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.isType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Kandarin Achievement Diary, Hard tier (skilling 2026-12-07): The 'Wedge''s Hard claim
 * ([KANDARIN_HARD_CLAIM]; Kandarin headgear 3 + the hard lamp), the Seers' courthouse doors, the
 * Shadow Dungeon (its ladders and Shadow Hounds), the Mithril dragon kill and the granite body.
 * The other tasks are hooked where their content is: Fishing (leaping sturgeon), Agility (Seers'
 * rooftop lap), Woodcutting + Fletching (the yew longbow), ChargeOrbs (water orb), Firemaking
 * (maple logs lit with a bow), PohEstateAgent (Fancy stone) and BarbarianSmithing (adamant spear).
 *
 * - "Enter the Seers' Village courthouse with piety turned on." The courthouse's double doors
 *   (2735-2736,3472; the courthouse is south of them, its walls 2731-2740 x 3464-3471) are bound
 *   here, like the Ranging Guild door: the player steps through. Piety itself needs King's Ransom
 *   and the Knight Waves (PrayerTab: `kr_knightwaves_state` 8); that's the real gate.
 * - "Kill a Shadow Hound in the Shadow dungeon." (Wiki "Shadow Dungeon": the ladder east of
 *   Baxtorian Falls shows only with a ring of visibility or ring of shadows equipped, the cache
 *   multiloc on `shadow_realm_visibility`; Quest Helper's shadow zone 2621-2754 x 5054-5121). The
 *   ring comes from Desert Treasure I, not built yet: the dungeon is built, the ring is the blocker.
 * - "Purchase and equip a granite body from Barbarian Assault." Stand-in (BA not built): Commander
 *   Connad's reward shop (TeamRewardsScript; free under Ryan's team-minigame rule) is the purchase,
 *   step 1; equipping a granite body after it is step 2 ([AchievementDiaries.COUNTED_SLOTS] 13).
 * - "Kill a Mithril Dragon." (anywhere: they live only in the Ancient Cavern)
 */
class KandarinHardScript
@Inject
constructor(private val diaries: AchievementDiaries, private val eventBus: EventBus) : PluginScript() {
    override fun ScriptContext.startup() {
        onOpLoc1(KandarinHardLocs.courthouse_door_l) { courthouseDoor() }
        onOpLoc1(KandarinHardLocs.courthouse_door_r) { courthouseDoor() }
        onOpLoc1(KandarinHardLocs.shadow_ladder_down) { shadowLadderDown() }
        onOpLoc1(KandarinHardLocs.shadow_ladder_up) { shadowLadderUp() }
        onEvent<NpcKilledEvent> { killed(npc, hero) }
        onEvent<ShopBoughtEvent> {
            if (shop.type.id == KandarinHardInvs.granite_shop.id && obj.id == KandarinHardObjs.granite_body.id) graniteBought(player)
        }
        onEvent<HeldEquipEvents.WearposChange> { wornChanged(player) }
        onPlayerLogin { syncShadowVisibility(player) }
    }

    /**
     * The courthouse's double doors: step through, south (in) or north (out). Entering with Piety
     * on is the Hard task.
     */
    private suspend fun ProtectedAccess.courthouseDoor() {
        val entering = player.coords.z >= COURTHOUSE_DOOR_Z
        val x = player.coords.x.coerceIn(COURTHOUSE_DOOR_X)
        telejump(CoordGrid(x, if (entering) COURTHOUSE_DOOR_Z - 1 else COURTHOUSE_DOOR_Z, 0))
        if (entering && vars[varbits.piety] == 1) diaries.complete(player, DiaryTask.KandarinPietyCourthouse)
    }

    /**
     * Wiki "Shadow Dungeon": "a ring of visibility or ring of shadows must be equipped to see the
     * ladder" (the multiloc's child is the one with Climb-down; checked again here).
     */
    private suspend fun ProtectedAccess.shadowLadderDown() {
        if (shadowRing(player) == 0) {
            mes("You can't see any way down.") // Authored (not Wiki): the ladder is invisible.
            return
        }
        anim(seqs.human_pickupfloor)
        delay(2)
        telejump(SHADOW_DUNGEON_LANDING)
        eventBus.publish(ShadowDungeonEntered(player))
    }

    private suspend fun ProtectedAccess.shadowLadderUp() {
        anim(seqs.human_reachforladder)
        delay(2)
        telejump(SHADOW_SURFACE_LANDING)
    }

    private fun killed(npc: Npc, hero: Player) {
        if (npc.id == KandarinHardNpcs.mithril_dragon.id) diaries.complete(hero, DiaryTask.KandarinMithrilDragon)
        if (npc.id == KandarinHardNpcs.shadow_hound.id && inShadowDungeon(npc.coords)) {
            diaries.complete(hero, DiaryTask.KandarinShadowHound)
        }
    }

    private fun graniteBought(player: Player) {
        val task = DiaryTask.KandarinGraniteBody
        if (diaries.isDone(player, task)) return
        diaries.progressPart(player, task, part = 0, parts = 2)
    }

    private fun wornChanged(player: Player) {
        syncShadowVisibility(player)
        val task = DiaryTask.KandarinGraniteBody
        if (diaries.isDone(player, task) || diaries.progressOf(player, task) and 1 == 0) return
        if (player.worn[Wearpos.Torso.slot].isType(KandarinHardObjs.granite_body)) {
            diaries.progressPart(player, task, part = 1, parts = 2)
        }
    }

    /** The shadow-realm visibility the cache ladder reads: 1 ring of visibility, 2 ring of shadows. */
    private fun syncShadowVisibility(player: Player) {
        val value = shadowRing(player)
        if (player.vars[KandarinHardVarBits.shadow_realm_visibility] != value) {
            VarPlayerIntMapSetter.set(player, KandarinHardVarBits.shadow_realm_visibility, value)
        }
    }

    private fun shadowRing(player: Player): Int {
        val ring = player.worn[Wearpos.Ring.slot]
        return when {
            ring.isType(KandarinHardObjs.ring_of_visibility) -> 1
            ring.isType(KandarinHardObjs.ring_of_shadows) -> 2
            else -> 0
        }
    }

    private fun inShadowDungeon(c: CoordGrid): Boolean = c.level == 0 && c.x in 2621..2754 && c.z in 5054..5121

    companion object {
        /** The doors' tile row; the courthouse is the rows south of it. */
        const val COURTHOUSE_DOOR_Z = 3472
        val COURTHOUSE_DOOR_X = 2735..2736

        /** Beside the dungeon's up-ladder (2629,5072) and the surface ladder (2547,3421). */
        val SHADOW_DUNGEON_LANDING = CoordGrid(2630, 5072, 0)
        val SHADOW_SURFACE_LANDING = CoordGrid(2547, 3422, 0)

        /** Transcript:The 'Wedge', "Hard tasks completed". */
        internal val KANDARIN_HARD_CLAIM by lazy {
            TierClaim(
                tier = DiaryTier.Hard,
                reward = KandarinHardObjs.kandarin_headgear_3,
                lamp = KandarinHardObjs.hard_lamp,
                claimAsk = "I've completed all of the hard tasks in my Kandarin achievement diary!",
                // Authored (not Wiki): the transcript has {{tmissing}} here (as for Medium).
                previousIncomplete =
                    "You need to complete all of the easy and medium tasks too before I can reward you for the more difficult sets.",
                claimed =
                    listOf(
                        "I've upgraded your Kandarin headgear for you. Thormac will now enchant battlestaves " +
                            "for 30,000 gold and you can move the Camelot teleport location to outside of " +
                            "Seers' bank. You'll now find 15% more",
                        "marks of grace on Seers' rooftop, receive 10% higher yield from Catherby farming " +
                            "patch, get the flax keeper to convert 120 flax to bowstrings each day and get 10% " +
                            "more points from Barbarian Assault, as well one",
                        "free daily teleport to Sherlock. Your chances of having an enchanted bolt use its " +
                            "special attack has increased by 10% too.",
                    ),
            )
        }
    }
}

/** The Shadow Dungeon's Shadow Hounds (Wiki "Shadow Hound" LocLine; kandarin_hard_npcs.toml). */
object KandarinHardSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<KandarinHardSpawns>("kandarin_hard_npcs.toml")
    }
}

internal object KandarinHardNpcs : NpcReferences() {
    val shadow_hound = find("shadow_dog_wild")
    val mithril_dragon = find("brut_mithril_dragon")
}

internal object KandarinHardLocs : LocReferences() {
    val courthouse_door_l = find("kr_courthouse_double_door_l")
    val courthouse_door_r = find("kr_courthouse_double_door_r")
    /** The surface ladder's visible child (multiloc fd_shadowladder1 on shadow_realm_visibility). */
    val shadow_ladder_down = find("fd_shadow_ladder_there")
    val shadow_ladder_up = find("fd_shadowladder")
}

internal object KandarinHardObjs : ObjReferences() {
    val kandarin_headgear_3 = find("seers_headband_hard")
    val hard_lamp = find("diary_hard_lamp")
    val granite_body = find("granite_body")
    val ring_of_visibility = find("fd_ring_visibility")
    val ring_of_shadows = find("ring_of_shadows")
}

internal object KandarinHardVarBits : VarBitReferences() {
    val shadow_realm_visibility = find("shadow_realm_visibility")
}

internal object KandarinHardInvs : InvReferences() {
    /** Commander Connad's reward shop (TeamRewardsData.invName("barbassault")). */
    val granite_shop = find("minigame_rewards_barbassault")
}
