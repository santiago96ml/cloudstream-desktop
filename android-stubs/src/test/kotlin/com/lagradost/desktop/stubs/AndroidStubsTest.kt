package com.lagradost.desktop.stubs

import android.content.Context
import android.content.DesktopContext
import android.net.Uri
import android.text.Html
import android.util.Base64
import android.webkit.CookieManager
import com.lagradost.cloudstream3.CloudStreamApp
import com.lagradost.desktop.storage.DesktopPaths
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class AndroidStubsTest {
    @Test
    fun `base64 uri html and cookie stubs work accurately`(@TempDir tmp: File) {
        DesktopPaths.overrideRootForTesting(tmp)
        try {
            val payload = "Hola CloudStream Latino!".toByteArray(Charsets.UTF_8)
            val b64 = Base64.encodeToString(payload, Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING)
            val decoded = Base64.decode(b64, Base64.DEFAULT)
            assertContentEquals(payload, decoded)

            val uri = Uri.parse("https://cuevana.example/ver?id=42&lang=es#top")
            assertEquals("https", uri.scheme)
            assertEquals("cuevana.example", uri.host)
            assertEquals("42", uri.getQueryParameter("id"))
            assertEquals("es", uri.getQueryParameter("lang"))
            val built = uri.buildUpon().appendQueryParameter("ep", "3").build()
            assertEquals("3", built.getQueryParameter("ep"))

            val html = Html.fromHtml("<p>Pel&iacute;cula <b>HD</b></p>", Html.FROM_HTML_MODE_LEGACY).toString()
            assertEquals("Película HD", html)

            val cm = CookieManager.getInstance()
            cm.removeAllCookies(null)
            cm.setCookie("https://sub.example.com/a", "session=abc123; Path=/")
            assertEquals("session=abc123", cm.getCookie("https://sub.example.com/b"))

            val ctx = DesktopContext()
            CloudStreamApp.context = ctx
            val sp = ctx.getSharedPreferences("test_prefs", Context.MODE_PRIVATE)
            sp.edit().putString("k1", "v1").apply()
            assertEquals("v1", sp.getString("k1", null))

            CloudStreamApp.setKey("plugin_cfg", mapOf("quality" to "1080p"))
            val readBack = CloudStreamApp.getKey<Map<String, String>>("plugin_cfg")
            assertEquals("1080p", readBack?.get("quality"))
        } finally {
            DesktopPaths.overrideRootForTesting(null)
        }
    }
}
