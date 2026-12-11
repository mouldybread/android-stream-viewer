package com.tpn.streamviewer.security

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/** Reads the real resource files, so a change that puts the secrets back into a backup fails here. */
class BackupRulesTest {
    private val secretsFile = "${PrefsSecretStore.FILE}.xml"

    private fun xml(name: String): Element =
        DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/res/xml/$name")).documentElement

    private fun excluded(parent: Element): Set<Pair<String, String>> {
        val nodes = parent.getElementsByTagName("exclude")
        val result = HashSet<Pair<String, String>>()
        for (i in 0 until nodes.length) {
            val node = nodes.item(i) as Element
            result.add(node.getAttribute("domain") to node.getAttribute("path"))
        }
        return result
    }

    @Test
    fun fullBackupLeavesOutTheSecretsFile() {
        val root = xml("backup_rules.xml")
        assertEquals("full-backup-content", root.tagName)
        assertTrue(excluded(root).contains("sharedpref" to secretsFile))
    }

    @Test
    fun cloudBackupAndDeviceTransferLeaveOutTheSecretsFile() {
        val root = xml("data_extraction_rules.xml")
        assertEquals("data-extraction-rules", root.tagName)
        for (section in listOf("cloud-backup", "device-transfer")) {
            val nodes = root.getElementsByTagName(section)
            assertEquals("missing <$section>", 1, nodes.length)
            assertTrue(
                "$section must exclude $secretsFile",
                excluded(nodes.item(0) as Element).contains("sharedpref" to secretsFile)
            )
        }
    }

    @Test
    fun theManifestUsesBothRuleFiles() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("@xml/backup_rules"))
        assertTrue(manifest.contains("@xml/data_extraction_rules"))
    }
}
