package com.tennanova.media

import android.media.session.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaControlTest {
    @Test fun `playing or buffering outranks a paused session`() {
        assertEquals(
            1,
            MediaPolicy.preferredIndex(
                listOf(MediaPlayback.PAUSED, MediaPlayback.PLAYING, MediaPlayback.BUFFERING)
            )
        )
        assertEquals(
            2,
            MediaPolicy.preferredIndex(
                listOf(MediaPlayback.STOPPED, MediaPlayback.PAUSED, MediaPlayback.BUFFERING)
            )
        )
    }

    @Test fun `platform priority wins when nothing is active`() {
        assertEquals(
            0,
            MediaPolicy.preferredIndex(listOf(MediaPlayback.PAUSED, MediaPlayback.STOPPED))
        )
        assertEquals(null, MediaPolicy.preferredIndex(emptyList()))
    }

    @Test fun `play pause toggle advertises both explicit commands`() {
        val actions = MediaPolicy.actions(PlaybackState.ACTION_PLAY_PAUSE)
        assertTrue(MediaAction.PLAY in actions)
        assertTrue(MediaAction.PAUSE in actions)
        assertFalse(MediaAction.NEXT in actions)
    }

    @Test fun `only actions actually advertised by the session are exposed`() {
        val actions = MediaPolicy.actions(
            PlaybackState.ACTION_PLAY or PlaybackState.ACTION_SKIP_TO_NEXT or
                PlaybackState.ACTION_SEEK_TO
        )
        assertEquals(listOf(MediaAction.PLAY, MediaAction.NEXT, MediaAction.SEEK), actions)
    }

    @Test fun `framework playback states collapse to the wire states`() {
        assertEquals(MediaPlayback.PLAYING, MediaPolicy.playback(PlaybackState.STATE_PLAYING))
        assertEquals(MediaPlayback.BUFFERING, MediaPolicy.playback(PlaybackState.STATE_BUFFERING))
        assertEquals(MediaPlayback.PAUSED, MediaPolicy.playback(PlaybackState.STATE_PAUSED))
        assertEquals(MediaPlayback.STOPPED, MediaPolicy.playback(PlaybackState.STATE_ERROR))
    }

    @Test fun `stale unsupported and invalid commands are rejected`() {
        val allowed = listOf(MediaAction.PLAY, MediaAction.SEEK)
        assertEquals(
            "That media session is no longer active.",
            MediaPolicy.commandError(false, MediaAction.PLAY, allowed, null, null)
        )
        assertEquals(
            "This player does not support next.",
            MediaPolicy.commandError(true, MediaAction.NEXT, allowed, null, null)
        )
        assertEquals(
            "This item has no seekable timeline.",
            MediaPolicy.commandError(true, MediaAction.SEEK, allowed, 10, null)
        )
        assertEquals(
            "That seek position is invalid.",
            MediaPolicy.commandError(true, MediaAction.SEEK, allowed, 101, 100)
        )
        assertEquals(null, MediaPolicy.commandError(true, MediaAction.SEEK, allowed, 50, 100))
    }
}
