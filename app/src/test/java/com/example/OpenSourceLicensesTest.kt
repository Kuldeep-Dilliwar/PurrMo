package com.example

import com.example.ui.components.LicenseType
import com.example.ui.components.OpenSourceLicenses
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenSourceLicensesTest {

    @Test
    fun `bundled fonts include Fredoka and Quicksand under SIL OFL 1_1`() {
        val names = OpenSourceLicenses.bundledFonts.map { it.name }.toSet()
        assertEquals(setOf("Fredoka", "Quicksand"), names)
        assertTrue(OpenSourceLicenses.bundledFonts.all { it.licenseType == LicenseType.SIL_OFL_1_1 })
        assertTrue(OpenSourceLicenses.bundledFonts.all { it.copyright.isNotBlank() })
    }

    @Test
    fun `runtime libraries cover AndroidX Kotlin and Material Icons under Apache 2_0`() {
        val names = OpenSourceLicenses.runtimeLibraries.map { it.name }
        assertTrue(names.any { it.contains("AndroidX") })
        assertTrue(names.any { it.contains("Kotlin") })
        assertTrue(names.any { it.contains("Material Icons") })
        assertTrue(OpenSourceLicenses.runtimeLibraries.all { it.licenseType == LicenseType.APACHE_2_0 })
    }

    @Test
    fun `full verbatim license texts include required legal headers`() {
        val ofl = OpenSourceLicenses.fullTextFor(LicenseType.SIL_OFL_1_1)
        assertTrue(ofl.contains("SIL OPEN FONT LICENSE Version 1.1"))
        assertTrue(ofl.contains("PERMISSION & CONDITIONS"))

        val apache = OpenSourceLicenses.fullTextFor(LicenseType.APACHE_2_0)
        assertTrue(apache.contains("Apache License"))
        assertTrue(apache.contains("Version 2.0, January 2004"))
        assertTrue(apache.contains("4. Redistribution."))

        val gpl = OpenSourceLicenses.fullTextFor(LicenseType.GPL_3_0)
        assertTrue(gpl.contains("GNU General Public License"))
        assertTrue(gpl.contains("Kuldeep Dilliwar"))
    }
}
