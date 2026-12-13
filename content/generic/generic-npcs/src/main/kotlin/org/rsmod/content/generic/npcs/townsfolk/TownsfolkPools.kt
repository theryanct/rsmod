package org.rsmod.content.generic.npcs.townsfolk

import org.rsmod.api.combat.commons.npc.queueCombatRetaliate
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.objs
import org.rsmod.api.invtx.invAdd
import org.rsmod.api.player.dialogue.Dialogue

/*
 * Talk-to pools for unnamed townsfolk, copied word for word from the OSRS Wiki transcripts
 * cached in wiki-cache (Transcript_<Page>.wiki). Only the wiki markup is dropped: {{trandom}}
 * is a random pick, {{topt|..}} an option or variant, {{tact|end}} the end of the chat. The
 * transcripts mark no emotions except the drunk gnome, so other lines use the neutral expression.
 */

/** Says one of [lines], picked at random. */
private suspend fun Dialogue.chatNpcRandom(vararg lines: String) {
    chatNpc(neutral, lines[access.random.of(maxExclusive = lines.size)])
}

/** Wiki: Transcript:Citizen (Cam Torum). */
internal suspend fun Dialogue.citizenCamTorum() {
    chatPlayer(neutral, "Hello there. How's it going?")
    chatNpcRandom(
        "Another human? Do what you need to and then be gone from here.",
        "Every day they let more of your kind in.",
        "Hmph!",
        "I don't talk to you lot.",
        "Not interested!",
    )
}

/** Wiki: Transcript:Citizen (Aldarin). */
internal suspend fun Dialogue.citizenAldarin() {
    chatPlayer(neutral, "Hello there. How's it going?")
    chatNpcRandom(
        "I'm very well, thank you.",
        "Sorry, but I don't want to buy anything.",
        "Not too bad thanks.",
        "Hello!",
        "Nilsal! I'm pretty good, thank you.",
        "Nilsal!",
    )
}

/**
 * Wiki: Transcript:Guard (Cam Torum), 'Standard dialogue' (the same five lines as Transcript:Guard
 * (Mistrock)). The guard speaks first; there is no player opener.
 */
internal suspend fun Dialogue.guardCamTorumMistrock() {
    chatNpcRandom(
        "Be on your way.",
        "You don't want to mess with me, human.",
        "If you're thinking of trying anything, you'll quickly find yourself regretting it.",
        "I'm watching you, human.",
        "Move along.",
    )
}

/**
 * Wiki: Transcript:Citizen (Kastori) (byte-identical to Transcript:Citizen (Civitas illa Fortis),
 * Transcript:Citizen (Auburnvale) and Transcript:Citizen (Tal Teklan)).
 */
internal suspend fun Dialogue.citizenVarlamore() {
    chatPlayer(neutral, "Hello there. How's it going?")
    when (access.random.of(maxExclusive = 10)) {
        0 -> chatNpc(neutral, "Hello!")
        1 -> chatNpc(neutral, "Hello there! Nice weather we've been having.")
        2 -> {
            chatNpc(neutral, "I'm fine, how are you?")
            chatPlayer(neutral, "Very well, thank you.")
        }
        3 -> chatNpc(neutral, "I'm very well, thank you.")
        4 -> chatNpc(neutral, "Nilsal!")
        5 -> chatNpc(neutral, "Nilsal! I'm pretty good, thank you.")
        6 -> chatNpc(neutral, "Not too bad thanks.")
        7 -> chatNpc(neutral, "Sorry, but I don't want to buy anything.")
        8 -> chatNpc(neutral, "Sorry, but I'm busy right now.")
        9 -> {
            chatNpc(neutral, "Who are you?")
            chatPlayer(neutral, "I'm a bold adventurer.")
            chatNpc(neutral, "Ah, a very noble profession.")
        }
    }
}

/** Wiki: Transcript:Farmer (Varlamore) (the same lines as Transcript:Farmer (Kastori)). */
internal suspend fun Dialogue.farmerVarlamore() {
    chatPlayer(neutral, "Hello there. How's it going?")
    when (access.random.of(maxExclusive = 5)) {
        0 -> chatNpc(neutral, "Well the work is going well, so I'm very good, thank you.")
        1 -> chatNpc(neutral, "Not too bad thanks.")
        2 -> {
            chatNpc(neutral, "I'm fine, how are you?")
            chatPlayer(neutral, "Very well, thank you.")
        }
        3 ->
            chatNpc(
                neutral,
                "Nilsal! I'm pretty good, thank you. It's always nice to be out in the sun.",
            )
        4 ->
            chatNpc(
                neutral,
                "Hello there! Nice weather we've been having. Perfect for a day outdoors!",
            )
    }
}

/** Wiki: Transcript:Farmer (Tal Teklan). */
internal suspend fun Dialogue.farmerTalTeklan() {
    chatPlayer(neutral, "Hello there. How's it going?")
    when (access.random.of(maxExclusive = 5)) {
        0 -> chatNpc(neutral, "Well, the work is going well, so I'm very good, thank you.")
        1 -> chatNpc(neutral, "Not too bad thanks.")
        2 -> {
            chatNpc(neutral, "I'm fine, how are you?")
            chatPlayer(neutral, "Very well, thank you.")
        }
        3 -> chatNpc(neutral, "Nilsal! I'm pretty good, thank you.")
        4 -> chatNpc(neutral, "Hello there! Nice weather we've been having.")
    }
}

/** Wiki: Transcript:Gnome. The plain-text lines (no speaker) are message boxes. */
internal suspend fun Dialogue.gnome() {
    chatPlayer(neutral, "Hello.")
    when (access.random.of(maxExclusive = 5)) {
        0 -> {
            chatNpc(neutral, "Can't stop sorry! Busy, busy, busy!")
            mesbox("The gnome is too busy to talk.")
        }
        1 -> {
            chatNpc(neutral, "Hello traveller. Are you enjoying your stay?")
            chatPlayer(neutral, "It's a nice place.")
            chatNpc(neutral, "Yes, we try to keep it that way.")
        }
        2 -> {
            chatPlayer(neutral, "Are you OK?")
            mesbox("The gnome seems a little drunk.")
            chatNpc(drunk, "Youssh go gesshh em.")
            chatPlayer(neutral, "Pardon?")
            chatNpc(drunk, "Gessh ush a cosshtail.")
            chatPlayer(neutral, "A what?")
            chatNpc(drunk, "Blurssh berry.")
            mesbox("I think he's had enough!")
        }
        3 -> {
            chatNpc(neutral, "I don't think I can take much more!")
            chatPlayer(neutral, "What's wrong?")
            chatNpc(neutral, "It's just the wife, she won't stop moaning!")
            chatPlayer(neutral, "Maybe you should give her less to moan about.")
            chatNpc(neutral, "She'll always find something.")
        }
        4 -> {
            chatNpc(neutral, "How's life treating you?")
            chatPlayer(neutral, "Not bad, not bad at all.")
            chatNpc(neutral, "It's good to see a human with a positive attitude.")
        }
    }
}

/**
 * Wiki: Transcript:Child (Civitas illa Fortis) (byte-identical to Transcript:Child (Aldarin),
 * Transcript:Child (Kastori) and Transcript:Child (Tal Teklan)).
 */
internal suspend fun Dialogue.childVarlamore() {
    chatPlayer(neutral, "Hello there. How's it going?")
    chatNpcRandom(
        "I don't know you.",
        "I don't want to talk to you.",
        "I shouldn't be talking to you.",
        "I shouldn't speak with strangers.",
        "I'm not allowed to talk to strangers.",
    )
}

/**
 * Wiki: Transcript:Citizen (Mistrock). The Wiki lists "I don't talk to you lot." twice (Dialogue 1
 * and 5); both entries are kept as listed.
 */
internal suspend fun Dialogue.citizenMistrock() {
    chatPlayer(neutral, "Hello there. How's it going?")
    chatNpcRandom(
        "I don't talk to you lot.",
        "Hmph!",
        "Why are you here? This isn't a place for humans.",
        "A human? Why don't you go back to where you came from?",
        "I don't talk to you lot.",
        "Not interested!",
    )
}

/** Wiki: Transcript:Child (Cam Torum). */
internal suspend fun Dialogue.childCamTorum() {
    chatPlayer(neutral, "Hello there.")
    chatNpcRandom(
        "I don't know you.",
        "I don't want to talk to you.",
        "I shouldn't speak with humans.",
        "I'm not allowed to talk to your kind.",
        "Mummy said I should stay away from humans.",
    )
}

/** Wiki: Transcript:Child (Mistrock). */
internal suspend fun Dialogue.childMistrock() {
    chatPlayer(neutral, "Hello there. How's it going?")
    chatNpcRandom(
        "I'm not allowed to talk to your kind.",
        "I don't want to talk to you.",
        "I shouldn't speak with humans.",
        "Mummy said I should stay away from humans.",
        "I don't know you.",
    )
}

/**
 * Wiki: Transcript:Man (The Warrens) and Transcript:Woman (The Warrens) (the same six lines, only
 * the speaker differs). No player opener.
 */
internal suspend fun Dialogue.warrensCitizen() {
    chatNpcRandom(
        "It stinks down here.",
        "Can't you just leave me alone.",
        "I don't trust that fish monger.",
        "Lighting fires in an enclosed space is probably not a good idea. Oh well.",
        "I guess it's not all bad down here. At least we have a pub.",
        "I'll leave this place one day. You'll see.",
    )
}

/**
 * Wiki: Transcript:Man (level 4) (West Ardougne). Default branch only: the third option, "I'm
 * looking for a woman called Elena.", is shown only during Plague City and is left out until that
 * quest state is wired here.
 */
internal suspend fun Dialogue.westArdougneCurseKingMan() {
    chatPlayer(neutral, "Good day.")
    chatNpc(neutral, "We don't have good days here anymore. Curse King Tyras.")
    val choice = choice2("Oh okay, bad day then.", 1, "Why, what has he done?", 2)
    when (choice) {
        1 -> chatPlayer(neutral, "Oh okay, bad day then.")
        2 -> {
            chatPlayer(neutral, "Why, what has he done?")
            chatNpc(
                neutral,
                "His army curses our city with this plague then wanders off again, " +
                    "leaving us to clear up the pieces.",
            )
        }
    }
}

/** Wiki: Transcript:Guard (Cave goblin) (Dorgesh-Kaan). The guard speaks first. */
internal suspend fun Dialogue.dorgeshKaanGuard() {
    when (access.random.of(maxExclusive = 5)) {
        0 -> chatNpc(neutral, "Don't you try anything, surface-dweller. I'm keeping an eye on you.")
        1 -> chatNpc(neutral, "Welcome, surface-dweller, to the hidden city of Dorgesh-Kaan!")
        2 -> {
            chatNpc(neutral, "Surface-dweller!")
            chatPlayer(neutral, "What?")
            chatNpc(neutral, "Have a nice day!")
        }
        3 ->
            chatNpc(
                neutral,
                "I don't want to be unfriendly, but I can't help noticing that since " +
                    "surface-dwellers started coming into the city there has been an " +
                    "increase in CRIME!",
            )
        4 -> {
            chatNpc(
                neutral,
                "Surface-dweller! I don't know how you got into the city, but you will " +
                    "never escape!",
            )
            chatPlayer(neutral, "But... I thought I was allowed into the city!")
            chatNpc(
                neutral,
                "You are. I just wanted to say that. And now that you're allowed into the " +
                    "city, I'll never be able to!",
            )
        }
    }
}

/**
 * Wiki: Transcript:Child, 'Standard dialogue' (West Ardougne). Default branch only: the line for a
 * player in full Mourner gear is left out until that equipment check is wired here.
 */
internal suspend fun Dialogue.westArdougneChild() {
    chatPlayer(neutral, "Hello there.")
    chatNpc(neutral, "I'm not allowed to speak with strangers.")
}

/** Wiki: Transcript:Man, 'Man with backpack by Musa Point'. No player opener. */
internal suspend fun Dialogue.musaPointMan() {
    chatNpcRandom(
        "Molten lava! MOLTEN LAVA!",
        "Snakes! Snakes! Ohhhh, there are snakes!",
        "Why don't I have a 'Teleport Home to Lumbridge' button like everyone else?",
        "Too many monkeys - I can't stand it!",
        "I should have stayed in Port Sarim.",
        "So... many... trees...",
        "I can't take the heat!",
    )
}

/**
 * Wiki: Transcript:Woman (East Ardougne), Dialogue 1-25. Default branch only: Dialogue 26 is said
 * only after Song of the Elves and is left out until that quest state is wired here. Dialogue 22
 * (the flyer) is the 1/128 roll that Woman.wiki cites, as in GenericPerson.
 */
internal suspend fun Dialogue.eastArdougneWoman() {
    chatPlayer(neutral, "Hello, how's it going?")
    if (canGetFlyer()) {
        chatNpc(neutral, "Have this flyer...")
        player.invAdd(player.inv, objs.bobs_axe_flyer)
        return
    }
    when (access.random.of(maxExclusive = 24)) {
        0 -> {
            chatNpc(
                neutral,
                "Not too bad, but I'm a little worried about the increase of goblins these days.",
            )
            chatPlayer(neutral, "Don't worry, I'll kill them.")
        }
        1 -> eastArdougneWomanHelp()
        2 -> chatNpc(neutral, "Get out of my way, I'm in a hurry!")
        3 -> {
            chatNpc(neutral, "I'm fine, how are you?")
            chatPlayer(neutral, "Very well thank you.")
        }
        4 -> chatNpc(neutral, "Hello there! Nice weather we've been having.")
        5 -> chatNpc(neutral, "I'm very well thank you.")
        6 -> {
            chatNpc(neutral, "Who are you?")
            chatPlayer(neutral, "I'm a bold adventurer.")
            chatNpc(neutral, "Ah, a very noble profession.")
        }
        7 -> chatNpc(neutral, "Do I know you? I'm in a hurry!")
        8 -> chatNpc(neutral, "I think we need a new king. The one we've got isn't very good.")
        9 -> chatNpc(neutral, "Not too bad thanks.")
        10 -> {
            chatNpc(neutral, "Are you asking for a fight?")
            npc?.queueCombatRetaliate(player)
        }
        11 -> chatNpc(neutral, "I'm busy right now.")
        12 -> chatNpc(neutral, "Hello.")
        13 -> chatNpc(neutral, "None of your business.")
        14 -> {
            chatPlayer(neutral, "Do you wish to trade?")
            eastArdougneWomanNoTrade()
        }
        15 -> {
            chatPlayer(neutral, "I'm in search of a quest.")
            chatNpc(neutral, "I'm sorry I can't help you there.")
        }
        16 -> {
            chatPlayer(neutral, "I'm in search of enemies to kill.")
            eastArdougneWomanCreatures()
        }
        17 -> chatNpc(neutral, "No I don't have any spare change.")
        18 ->
            chatNpc(
                neutral,
                "I'm a little worried - I've heard there's lots of people going about, " +
                    "killing citizens at random.",
            )
        19 -> chatNpc(neutral, "No, I don't want to buy anything!")
        20 -> chatNpc(neutral, "That is classified information.")
        21 -> chatNpc(neutral, "Yo, wassup!")
        22 ->
            chatNpc(
                neutral,
                "I like our king, he's keeping the poor and infected away from us decent folk.",
            )
        23 -> {
            chatNpc(
                neutral,
                "Not too bad. Glad that plague hasn't touched the better areas of town.",
            )
            chatPlayer(neutral, "Err... yeah.")
        }
    }
}

private fun Dialogue.canGetFlyer(): Boolean =
    access.random.randomBoolean(128) &&
        player.inv.hasFreeSpace() &&
        objs.bobs_axe_flyer !in player.inv

private suspend fun Dialogue.eastArdougneWomanHelp() {
    chatNpc(neutral, "How can I help you?")
    val choice =
        choice3(
            "Do you want to trade?",
            1,
            "I'm in search of a quest.",
            2,
            "I'm in search of enemies to kill.",
            3,
        )
    when (choice) {
        1 -> {
            chatPlayer(neutral, "Do you want to trade?")
            eastArdougneWomanNoTrade()
        }
        2 -> {
            chatPlayer(neutral, "I'm in search of a quest.")
            chatNpc(neutral, "I'm sorry I can't help you there.")
        }
        3 -> {
            chatPlayer(neutral, "I'm in search of enemies to kill.")
            eastArdougneWomanCreatures()
        }
    }
}

private suspend fun Dialogue.eastArdougneWomanNoTrade() {
    chatNpc(
        neutral,
        "No, I have nothing I wish to get rid of. If you want to do some trading, there are " +
            "plenty of shops and market stalls around though.",
    )
}

private suspend fun Dialogue.eastArdougneWomanCreatures() {
    chatNpc(neutral, "I've heard there are many fearsome creatures that dwell under the ground...")
}

/**
 * Wiki: Transcript:Man, 'The suited man on the top floor of the Blue Moon Inn or the Jolly Boar
 * Inn' (L152-161).
 */
internal suspend fun Dialogue.drunkSuitedMan() {
    chatPlayer(neutral, "Hello.")
    chatNpc(neutral, "... whassup?")
    chatPlayer(neutral, "Are you alright?")
    chatNpc(neutral, "... see... two of you... why there two of you?")
    chatPlayer(neutral, "There's only one of me, friend.")
    chatNpc(neutral, "... no, two of you... you can't count... ... maybe you drunk too much...")
    chatPlayer(neutral, "Whatever you say, friend.")
    chatNpc(neutral, "... giant hairy cabbages...")
}

/**
 * Wiki: Transcript:Man, 'The Fancily Clad Man in the house south-east of the Falador Park'
 * (L129-141). The closing {{qact|NPC backs away from the player}} gives no distance or path, so
 * only the lines are here.
 */
internal suspend fun Dialogue.fancilyCladMan() {
    chatPlayer(neutral, "Hello.")
    chatNpc(neutral, "What are you doing in my house?")
    chatPlayer(neutral, "I was just exploring.")
    chatNpc(neutral, "You're exploring my house?")
    chatPlayer(neutral, "You don't mind, do you?")
    chatNpc(neutral, "But... why are you exploring in my house?")
    chatPlayer(
        neutral,
        "Oh, I don't know, I just wandered in, saw you and thought it'd be fun to speak to you.",
    )
    chatNpc(neutral, "... you are very strange...")
    chatPlayer(neutral, "Perhaps I should go now.")
    chatNpc(neutral, "Yes, please go away now.")
}

/**
 * Wiki: Transcript:Man, 'The man with the pink cap in the house north-east of the Falador
 * fountain' (L143-150). The greeting is "[Good day, sir/Good day, madam/Good day]"; sir/madam
 * follow the body type as elsewhere in the repo. The page does not say when the bare "Good day"
 * is used, so it is not used.
 */
internal suspend fun Dialogue.pinkCapMan() {
    val greeting =
        if (player.appearance.bodyType == constants.bodytype_a) {
            "Good day, sir"
        } else {
            "Good day, madam"
        }
    chatPlayer(neutral, "Hello.")
    chatNpc(neutral, "$greeting. What brings you to this end of town?")
    chatPlayer(neutral, "Well, what is there to do around here?")
    chatNpc(
        neutral,
        "If you're into Mining, plenty! The dwarves have one of the largest mines in the world " +
            "just under our feet. There's an entrance in the building just north-east of my house.",
    )
    chatNpc(
        neutral,
        "If you'd rather enjoy yourself, there's the party room just north of here! Or you might " +
            "like to climb up onto the city wall - you can get a good view of Falador from there.",
    )
    chatPlayer(neutral, "Thanks.")
}

/** Wiki: Transcript:Guard (The Darkfrost), 'Standard dialogue': {{tbox}} only. */
internal suspend fun Dialogue.guardDarkfrost() {
    mesbox("The guard stares at you suspiciously.")
}
