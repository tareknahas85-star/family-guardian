package com.tarek.guardian.data

import org.junit.Assert.assertEquals
import org.junit.Test

class FirebaseKeyEncodingTest {

    @Test fun standardPackageMapsCleanlyAndRoundTrips() {
        val pkg = "com.whatsapp"
        val encoded = FirebaseRepo.encodePkgKey(pkg)
        assertEquals("com_whatsapp", encoded)
        assertEquals(pkg, FirebaseRepo.decodePkgKey(encoded))
    }

    @Test fun underscorePackagesPreserveUnderscores() {
        val packages = listOf(
            "com.zhiliaoapp.musically_go",
            "com.google.android.apps.youtube_music",
            "org.example.app_1_2"
        )
        for (pkg in packages) {
            val encoded = FirebaseRepo.encodePkgKey(pkg)
            assertEquals(false, encoded.contains('.'))
            assertEquals(pkg, FirebaseRepo.decodePkgKey(encoded))
        }
    }

    @Test fun percentSignsRoundTripSafely() {
        val pkg = "com.example.foo%5Fbar"
        val encoded = FirebaseRepo.encodePkgKey(pkg)
        assertEquals(pkg, FirebaseRepo.decodePkgKey(encoded))
    }
}
