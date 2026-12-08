@file:Suppress("SpellCheckingInspection", "unused")

package org.rsmod.api.config.refs

import org.rsmod.api.type.builders.varobjbit.VarObjBitBuilder

typealias varobjs = BaseVarObjBits

object BaseVarObjBits : VarObjBitBuilder() {
    val charges_16383 =
        build("charges_16383") {
            startBit = 0
            endBit = 13
        }

    /** Custom varobj (65700, world range): 15-bit charges for the powered staves (up to 20,000). */
    val charges_32767 =
        build("charges_32767") {
            startBit = 0
            endBit = 14
        }

    val tumeken_charges =
        build("tumeken_charges") {
            startBit = 0
            endBit = 14
        }

    val stamina_charges =
        build("stamina_charges") {
            startBit = 0
            endBit = 10
        }

    val snakeboss_blowpipe_darrtype =
        build("snakeboss_blowpipe_darttype") {
            startBit = 0
            endBit = 3
        }

    val snakeboss_blowpipe_dartcount =
        build("snakeboss_blowpipe_dartcount") {
            startBit = 4
            endBit = 17
        }

    val snakeboss_blowpipe_flakes =
        build("snakeboss_blowpipe_flakes") {
            startBit = 18
            endBit = 31
        }
}
