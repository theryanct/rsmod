package org.rsmod.api.player.music

import org.rsmod.game.entity.Player

/**
 * Track unlocks for content without an injected [MusicPlayer] (quests, world, minigames; e.g.
 * world's QuestRewards hook): `MusicUnlocks.unlock(player, "Harmony")`. Names are the Wiki /
 * music tab display names. Installed by the music plugin at startup; until then (or without it)
 * calls do nothing and return `false`.
 */
public object MusicUnlocks {
    @Volatile private var player: MusicPlayer? = null

    public fun install(musicPlayer: MusicPlayer) {
        player = musicPlayer
    }

    /** Unlocks [track] for [player] (message + varp bit). `false` if the name is unknown. */
    public fun unlock(player: Player, track: String): Boolean =
        this.player?.unlockByName(player, track) ?: false

    /**
     * Special tracks only unlocked by content (quest / minigame / cutscene tracks per the Wiki):
     * same as [unlock], and also plays it now.
     */
    public fun unlockAndPlay(player: Player, track: String): Boolean =
        this.player?.unlockByName(player, track, play = true) ?: false

    /** Unlocks the tracks the cache ties to [quest] ("during the X quest"); count unlocked. */
    public fun unlockQuestTracks(player: Player, quest: String): Int =
        this.player?.unlockQuestTracks(player, quest) ?: 0
}
