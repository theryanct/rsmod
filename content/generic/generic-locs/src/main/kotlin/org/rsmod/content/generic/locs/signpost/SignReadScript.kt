package org.rsmod.content.generic.locs.signpost

import org.rsmod.api.config.refs.mesanims
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Signs whose op1 (Read, or Search for Mort'ton's) shows a line of text rather than the compass.
 * Every text is the Wiki's, cited per sign (pages cached in ~/code/wiki-cache).
 */
class SignReadScript : PluginScript() {
    override fun ScriptContext.startup() {
        // Transcript:Signpost (Mudskipper Point), "Reading".
        onOpLoc1(sign_locs.mudskipper) {
            mesbox("Mudskipper Point.<br>WARNING!<br>BEWARE OF THE MUDSKIPPERS!")
        }
        // Transcript:Grim Tales (Taverley signpost by the earth mound); Signpost (Taverley).
        onOpLoc1(sign_locs.grim) {
            mesbox(
                "There is more writing on the sign. It reads: 'This earth mound has been " +
                    "magically prepared. Please keep off. Farming strictly prohibited. You have " +
                    "been warned!'"
            )
        }
        // Signpost (Digsite), "Transcripts"; Signpost (Exam Centre).
        onOpLoc1(sign_locs.dig_training) { mes("This site is for training purposes only.") }
        onOpLoc1(sign_locs.dig_level1) { mes("Level 1 digs only.") }
        onOpLoc1(sign_locs.dig_level2) { mes("Level 2 digs only.") }
        onOpLoc1(sign_locs.dig_level3) { mes("Level 3 digs only.") }
        onOpLoc1(sign_locs.dig_private) { mes("Private dig.") }
        onOpLoc1(sign_locs.dig_centre) { mes("Digsite information and exam centre.") }
        // Transcript:Signpost (Observatory).
        onOpLoc1(sign_locs.observatory) { readObservatory() }
        // Transcript:Danger sign (Slayer areas), "Reading" (a text box, WARNING! in red).
        // The line breaks match the transcript's raw text (<br> after WARNING! and after the first sentence).
        onOpLoc1(sign_locs.slayer_danger) {
            mesbox(
                "<col=ff0000>WARNING!</col><br>This area contains very dangerous creatures!<br>" +
                    "Do not pass unless properly prepared!"
            )
        }
        // Transcript:Signpost (Mort'ton), "Searching the sign".
        onOpLoc1(sign_locs.mortton) {
            mesbox(
                "You inspect the signpost more closely. You see nothing wrong with it initially, " +
                    "but after some time you notice teeth marks in the wood... it looks like " +
                    "several people have tried eating the post."
            )
        }
    }

    private suspend fun ProtectedAccess.readObservatory() {
        mesbox(
            "~ The Observatory ~<br>Step ahead to the reception if you wish to explore " +
                "Gielinor's most magnificent invention."
        )
        chatPlayer(
            mesanims.quiz,
            "Magnificent invention? I've seen some pretty magnificent things in my time. " +
                "It'll have to be pretty impressive.",
        )
    }
}

internal typealias sign_locs = SignLocs

internal object SignLocs : LocReferences() {
    val mudskipper = find("mudskipper_sign")
    val grim = find("grim_signpost")
    val dig_training = find("digsigntrain")
    val dig_level1 = find("digsign1")
    val dig_level2 = find("digsign2")
    val dig_level3 = find("digsign3")
    val dig_private = find("digsignprivate")
    val dig_centre = find("digcentresign")
    val observatory = find("qip_obs_signpost")
    val mortton = find("mortton_signpost")
    val slayer_danger = find("slayer_dangersign")
}
