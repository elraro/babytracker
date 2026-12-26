package eu.elraro.babytracker.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import eu.elraro.babytracker.ui.common.SharedFiles
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class SharedFilesTest {
    @Test
    fun `clearing deletes what was shared and allows sharing again`() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Application>()
            val file = File(context.cacheDir, "shared/export.csv")
            val write =
                suspend {
                    SharedFiles.write(context, "export.csv") {
                        it.write(1)
                        true
                    }
                }
            assertNotNull(write())
            assertTrue(file.exists())
            SharedFiles.clear(context)
            assertFalse(file.exists())
            assertNotNull(write())
        }
}
