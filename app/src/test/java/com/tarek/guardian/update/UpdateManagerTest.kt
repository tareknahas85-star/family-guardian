package com.tarek.guardian.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateManagerTest {

    @Test fun parsesVersionJson() {
        val raw = """
            {
              "versionCode": 41,
              "versionName": "6.2",
              "apkUrl": "https://example.com/family-guardian.apk",
              "sha256": "ABCD1234"
            }
        """.trimIndent()
        val info = UpdateManager.parseVersionJson(raw)
        assertNotNull(info)
        assertEquals(41, info!!.versionCode)
        assertEquals("6.2", info.versionName)
        assertEquals("https://example.com/family-guardian.apk", info.apkUrl)
        assertEquals("abcd1234", info.sha256)
    }

    @Test fun parsesGithubApiFallback() {
        val api = """
            {
              "name": "Family Guardian v6.1",
              "body": "**v6.1** (versionCode 40) — 11M",
              "assets": [
                {
                  "name": "family-guardian.apk",
                  "browser_download_url": "https://github.com/tareknahas85-star/family-guardian/releases/download/latest/family-guardian.apk"
                }
              ]
            }
        """.trimIndent()
        val info = UpdateManager.parseGithubApiRelease(api)
        assertNotNull(info)
        assertEquals(40, info!!.versionCode)
        assertEquals("6.1", info.versionName)
        assertTrue(info.apkUrl.endsWith("family-guardian.apk"))
    }

    @Test fun comparesVersionCorrectly() {
        val newer = UpdateManager.ReleaseInfo(41, "6.2", "https://example.com/a.apk")
        val same = UpdateManager.ReleaseInfo(40, "6.1", "https://example.com/a.apk")
        val older = UpdateManager.ReleaseInfo(39, "6.0", "https://example.com/a.apk")
        assertTrue(UpdateManager.isNewer(newer, currentCode = 40, currentName = "6.1"))
        assertFalse(UpdateManager.isNewer(same, currentCode = 40, currentName = "6.1"))
        assertFalse(UpdateManager.isNewer(older, currentCode = 40, currentName = "6.1"))
    }

    @Test fun rejectsEmptyJson() {
        assertNull(UpdateManager.parseVersionJson("{}"))
        assertNull(UpdateManager.parseVersionJson("not-json"))
    }
}
