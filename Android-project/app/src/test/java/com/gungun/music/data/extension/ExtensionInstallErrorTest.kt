package com.gungun.music.data.extension

import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.InvocationTargetException

class ExtensionInstallErrorTest {
    @Test
    fun `reflectively wrapped NoClassDefFoundError surfaces real cause, not unknown error`() {
        val wrapped = InvocationTargetException(
            NoClassDefFoundError("okhttp3/OkHttpClient\$Builder")
        )
        val text = ExtensionManager.describeInstallError(wrapped)
        assertTrue(text, text.contains("NoClassDefFoundError"))
        assertTrue(text, text.contains("okhttp3/OkHttpClient"))
    }

    @Test
    fun `null-message exception still names its class`() {
        val text = ExtensionManager.describeInstallError(NullPointerException())
        assertTrue(text, text.contains("NullPointerException"))
    }
}
