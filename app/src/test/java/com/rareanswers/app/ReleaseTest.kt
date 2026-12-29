package com.rareanswers.app

import com.rareanswers.app.data.Release
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReleaseTest {
    private fun json(body: String, state: String = "uploaded") =
        """{"body":"$body","assets":[{"name":"RareAnswers.apk","state":"$state","size":5,"url":"api","browser_download_url":"web"}]}"""

    @Test
    fun readsVersionNotesAndFile() =
        assertEquals(Release(41, "- חדש", "api", "web", 5), Release.parse(json("versionCode=41\\n\\n- חדש")))

    @Test
    fun ignoresReleasesThatAreNotReady() {
        assertNull(Release.parse(json("nothing here")))
        assertNull(Release.parse(json("versionCode=41", state = "starter")))
        assertNull(Release.parse("""{"body":"versionCode=41","assets":[]}"""))
    }
}
