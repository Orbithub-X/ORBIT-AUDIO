package com.orbit.voice

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class PlaybackServiceInstrumentedTest {
    @Test fun serviceConnectsAndControllerCanSetPauseAndClearMedia() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val future = MediaController.Builder(
            context,
            SessionToken(context, ComponentName(context, PlaybackService::class.java))
        ).buildAsync()
        val controller = future.get(15, TimeUnit.SECONDS)
        try {
            assertTrue(controller.isCommandAvailable(androidx.media3.common.Player.COMMAND_SET_MEDIA_ITEM))
            controller.setMediaItem(
                MediaItem.Builder()
                    .setMediaId(PlaybackStateRules.mediaId("article-test", 2))
                    .setUri(Uri.parse("file:///does-not-exist/test.mp3"))
                    .build()
            )
            assertEquals("article-test|2", controller.currentMediaItem?.mediaId)
            controller.pause()
            assertFalse(controller.isPlaying)

            assertTrue(PlaybackCoordinator.clearIfPlayingArticle(controller, "article-test"))
            assertNull(controller.currentMediaItem)
            assertFalse(PlaybackCoordinator.clearIfPlayingArticle(controller, "another-article"))
        } finally {
            MediaController.releaseFuture(future)
        }
    }
}
