package com.solutions5060.aria.service

import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Any future backup-rule change must explicitly account for credentials and call data. */
class BackupRulesTest {
    private fun xml(path: String) = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(File("src/main/$path")).documentElement

    @Test fun onlyTheTypedMarkerMayBeTransferred() {
        val manifest = xml("AndroidManifest.xml").getElementsByTagName("application").item(0) as Element
        assertEquals(".service.PhoneBackupAgent", manifest.getAttribute("android:backupAgent"))
        assertEquals("true", manifest.getAttribute("android:fullBackupOnly"))
        assertEquals("@xml/backup_rules", manifest.getAttribute("android:fullBackupContent"))
        assertEquals("@xml/data_extraction_rules", manifest.getAttribute("android:dataExtractionRules"))
        val rules = xml("res/xml/data_extraction_rules.xml")
        val cloud = rules.getElementsByTagName("cloud-backup").item(0) as Element
        assertEquals("true", cloud.getAttribute("disableIfNoEncryptionCapabilities"))
        val transfer = rules.getElementsByTagName("device-transfer").item(0) as Element
        for (channel in listOf(xml("res/xml/backup_rules.xml"), cloud, transfer)) {
            val includes = channel.getElementsByTagName("include")
            assertEquals(1, includes.length)
            val item = includes.item(0) as Element
            assertEquals("file", item.getAttribute("domain"))
            assertEquals(TransferPreferences.NAME, item.getAttribute("path"))
        }
    }
}
