package org.rsmod.content.quests.fairytale2

import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences

// Every cache ref Fairytale II uses (re-check after cache updates).

internal object Ft2Npcs : NpcReferences() {
    val martin = find("martin_the_master_farmer")
    val fairy_cow = find("fairy_cow")
    val sheep = listOf("sheepsheered", "sheepsheered2", "sheepsheered3", "sheepunsheered", "sheepunsheered2").map { find(it) }
    /** The throne-room spawn: a multinpc (no ops) showing fairy_godfather / fairy_godfather2. */
    val godfather_multi = find("fairy_godfather_multi")
    val godfather = find("fairy_godfather")
    /** fairy_godfather_check = 2: the Fairytale II Godfather, with Pick-pocket. */
    val godfather2 = find("fairy_godfather2")
    val rocco = find("fairy_henchman2")
    val coordinator = find("fairy_coordinator")
    val chef = find("fairy_chef")
    val gatekeeper = find("fairy_mindslayer_guard")
    val fixit = find("fairy2_repair_2ops")
    /** The Fairy Resistance Hideout's Fairy Nuff (world spawn) and her quest variant. */
    val nuff = find("fairy_nuff")
    val nuff2 = find("fairy_nuff2")
    /** Fairy Very Wise: shown in the hideout at 45-90 (multi) and from 100 (multi2). */
    val advisor_multi = find("fairyliquid_multi")
    val advisor_multi2 = find("fairyliquid_multi2")
    val advisor = find("fairy2_advisor")
    /** The awake Fairy Queen: 80-90 (multi2), from 100 (multi3). */
    val queen_multi2 = find("fairy_queen_multi2")
    val queen_multi3 = find("fairyqueen_multi3")
    val queen2 = find("fairy_queen2")
    /** Hideout fairies (Fairy (Fairy Resistance Hideout)). */
    val fairy_multi = find("fairyresistance_multi2")
    val fairy = find("fairy2_bandages")
    val cosmic_being = find("fairytale2_cosmic_entity")
    val starflower = find("fairy2_starflower_fullgrown")
    val gorak = find("fairytale2_gorak")
}

internal object Ft2Locs : LocReferences() {
    /** The certificate on the grotto floor (fairynuff_cert_taken = 1). */
    val cert_floor = find("fairytale2_cert_large_broken_a")
    val shelves =
        listOf(
            find("fairytale2_shelves_broken"),
            find("fairytale2_shelves_var_broken"),
            find("fairytale2_shelf_broken"),
            find("fairytale2_shelf_var_broken"),
        )
    val sign = find("fairy2_runetemple_sign")
    /** The sleeping Fairy Queen on her stretcher (fairy_queen_sleeping_multi2 at 40-75). */
    val stretcher_queen = find("fairy2_stretcher_queen")
    val stretcher_queen2 = find("fairy2_stretcher_queen2")
}

internal object Ft2Objs : ObjReferences() {
    val certificate = find("fairytale2_nuffs_certificate")
    val secateurs = find("fairy_queen_secateurs2")
    val star_flower = find("fairytale2_flower_herbs")
    val gorak_claws = find("fairytale2_gorak_claws")
    val claw_powder = find("fairytale2_ground_gorak_claws")
    val essence_unf = find("fairytale2_starflowervial")
    val essence4 = find("4dosemagicess")
    val essence3 = find("3dosemagicess")
    val essence2 = find("2dosemagicess")
    val essence1 = find("1dosemagicess")
    val vial = find("vial_empty")
    val lamp = find("twocats_rewardlamp")
}

internal object Ft2Interfaces : InterfaceReferences() {
    val certificate = find("fairy_certificate")
    val certificate_back = find("fairy2_message")
    val sign = find("fairy2_runetemple_sign")
}

internal object Ft2VarBits : VarBitReferences() {
    val quest = find("fairy2_queencure_quest")
    /** 0 on the wall (FT1), 1 on the grotto floor, 2 taken. */
    val cert_taken = find("fairynuff_cert_taken")
    val permission = find("fairyring_permission")
    val ring_use = find("fairyring_use")
    val cosmic_plane = find("fairyring_cosmic_plane")
    val gorak_plane = find("fairyring_gorack_plane")
    /** 1 hides Fairy Nuff in her grotto (fairy_nuff_multi). */
    val nuff_hidden = find("fairy2_nuffvisible")
    val reward_given = find("fairy2_rewardgiven")
    val cert_studied = find("fairy2_certificute_examined")
    val chef_chat = find("fairy2_chefchat")
    val sign_read = find("fairy2_sign_read")
    val grotto_seen = find("fairy2_trashed_camera_pan")
    /**
     * Jagex's own Fairytale II migration flag; here the one-time ring-access migration marker
     * (see [FairytaleII.migrateRings]).
     */
    val migrated = find("fairy2_varbits_changed")
    val gorak_killed = find("fairy2_gorak_killed")
    val ft1_quest = find("fairy_farmers_quest")
    val queen_check = find("fairy_queen_check")
    val godfather_check = find("fairy_godfather_check")
}

internal object Ft2Varps : VarpReferences() {
    val playtime = find("playtime")
    /** Server varp (65041): `playtime` when Martin first sent you away (his crops' timer). */
    val martin_start = find("ft2_martin_start")
    /** Server varp (65042): progress bits (see FairytaleII's FLAG_ constants). */
    val flags = find("ft2_flags")
}

internal object Ft2VarpBuilds : VarpBuilder() {
    init {
        build("ft2_martin_start")
        build("ft2_flags")
    }
}

internal object Ft2Timers : TimerReferences() {
    /** Custom (65590): the star flower growing on the cosmic plane after you arrive. */
    val starflower = find("fairy2_starflower")
}
