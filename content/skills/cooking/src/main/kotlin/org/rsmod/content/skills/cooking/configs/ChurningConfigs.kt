package org.rsmod.content.skills.cooking.configs

import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.seq.SeqType

internal object ChurnObjs : ObjReferences() {
    val bucket_milk = find("bucket_milk")
    val bucket_empty = find("bucket_empty")
    val pot_of_cream = find("pot_of_cream")
    /** "Pat of butter" (obj 6697). */
    val pat_of_butter = find("pot_of_butter")
    val cheese = find("cheese")
}

/**
 * The four dairy churn loc types (OSRS Wiki "Dairy churn" infobox: 11695 regular, 11696 Cooks'
 * Guild, 25720 Hosidius & Sinclair Mansion, 35937 Prifddinas; none quest-related). Option "Churn".
 */
internal object ChurnLocs : LocReferences() {
    val dairy_churn = find("dairy_churn")
    val dairy_churn_metal = find("dairy_churn_metal")
    val kr_sin_dairy_churn = find("kr_sin_dairy_churn")
    val kr_sin_dairy_churn_north = find("kr_sin_dairy_churn_north")

    val all = listOf(dairy_churn, dairy_churn_metal, kr_sin_dairy_churn, kr_sin_dairy_churn_north)
}

/**
 * Player churning seqs from the cache (`player_churns_milk_short/medium/long`, 2793-2795, the human
 * skeleton like `human_cooking`). They share one 10-frame loop and differ only in max loops (seq
 * opcode 8: 14 / 26 / 34), so short < medium < long. Each recipe gets the seq whose rank matches
 * its Wiki duration rank (10 / 19 / 26 ticks): an inference, not a stated mapping (Authored (not
 * Wiki)).
 */
internal object ChurnSeqs : SeqReferences() {
    val short = find("player_churns_milk_short")
    val medium = find("player_churns_milk_medium")
    val long = find("player_churns_milk_long")
}

/** One churning recipe: one [input] in, one [product] out ([leftover] back for milk). */
internal data class ChurnRecipe(
    val input: ObjType,
    val product: ObjType,
    val level: Int,
    val xp: Double,
    /** Wiki recipe "ticks". */
    val ticks: Int,
    val seq: SeqType,
    val leftover: ObjType?,
)

/**
 * OSRS Wiki "Churning" products table and the "Pot of cream", "Pat of butter" and "Cheese" recipe
 * templates (level, xp, ticks). "Pat of butter": "Churning from milk turns one bucket of milk into
 * an empty bucket and a pat of butter". The "Pot of cream" and "Cheese" pages don't say; the bucket
 * back for milk into cream or cheese is extrapolated from that line and the "Dairy churn" page's
 * full-inventory line ("processing buckets of milk ... the product will automatically drop").
 * Cream and butter leave nothing (no container on any page).
 *
 * Not included: "Pat of not garlic butter" (a quest item the template marks as not consumed) and
 * the bottomless milk bucket (its non-consuming behaviour is not sourced here).
 */
internal object ChurnData {
    private val o = ChurnObjs
    val recipes: List<ChurnRecipe> =
        listOf(
            ChurnRecipe(o.bucket_milk, o.pot_of_cream, 21, 18.0, 10, ChurnSeqs.short, o.bucket_empty),
            ChurnRecipe(o.bucket_milk, o.pat_of_butter, 38, 40.5, 19, ChurnSeqs.medium, o.bucket_empty),
            ChurnRecipe(o.bucket_milk, o.cheese, 48, 64.0, 26, ChurnSeqs.long, o.bucket_empty),
            ChurnRecipe(o.pot_of_cream, o.pat_of_butter, 38, 22.5, 10, ChurnSeqs.short, null),
            ChurnRecipe(o.pot_of_cream, o.cheese, 48, 46.0, 19, ChurnSeqs.medium, null),
            ChurnRecipe(o.pat_of_butter, o.cheese, 48, 23.5, 10, ChurnSeqs.short, null),
        )

    /** The inputs, rawest first. */
    val inputs: List<ObjType> = listOf(o.bucket_milk, o.pot_of_cream, o.pat_of_butter)

    /** The products in skillmulti order. */
    val products: List<ObjType> = listOf(o.pot_of_cream, o.pat_of_butter, o.cheese)
}
