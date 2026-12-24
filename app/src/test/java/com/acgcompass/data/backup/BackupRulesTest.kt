package com.acgcompass.data.backup

import com.acgcompass.architecture.findAppRoot
import com.acgcompass.data.credential.CredentialStoreImpl
import com.acgcompass.data.credential.EncryptedPrefsLegacySource
import com.acgcompass.data.local.AcgCompassDatabase
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/**
 * 系统云备份和换机迁移不带走登录凭据和登录页的网站会话（Cookie、网页存储），
 * 否则在新手机上恢复后，点「登录」会直接以原来的网站身份进入授权页。
 */
class BackupRulesTest : StringSpec({
    val xmlDir = findAppRoot().resolve("src/main/res/xml")
    // 新旧两个凭据文件都排除（旧文件迁移后会删掉，但迁移失败时会留着）。
    val required = listOf(
        "sharedpref:${CredentialStoreImpl.PREFS_FILE_NAME}.xml",
        "sharedpref:${EncryptedPrefsLegacySource.FILE_NAME}.xml",
        "root:app_webview/",
    )

    fun excludes(parent: Element): List<String> {
        val nodes = parent.getElementsByTagName("exclude")
        return (0 until nodes.length).map { i ->
            val e = nodes.item(i) as Element
            "${e.getAttribute("domain")}:${e.getAttribute("path")}"
        }
    }

    fun parse(name: String): Element =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xmlDir.resolve(name).toFile()).documentElement

    "Android 11 and below: credentials and the login page's web data stay out of backups" {
        excludes(parse("backup_rules.xml")) shouldContainAll required
    }

    "Android 12 and above: excluded from both cloud backup and device transfer" {
        val root = parse("data_extraction_rules.xml")
        for (section in listOf("cloud-backup", "device-transfer")) {
            excludes(root.getElementsByTagName(section).item(0) as Element) shouldContainAll required
        }
    }

    // 收藏、评分和短评以 Bangumi 为准，不进云备份；同步进度跟着数据库一起排除，恢复后完整拉取一次。
    // 数据库目录只能按文件名排除，改了库名要跟着改规则。
    val db = AcgCompassDatabase.DATABASE_NAME
    val library = listOf(
        "database:$db",
        "database:$db-wal",
        "database:$db-shm",
        "database:$db-journal",
        "file:auto-backups/",
        "file:db-backups/",
        "file:taste-snapshot/",
        "file:datastore/bangumi_sync_state.preferences_pb",
        "file:datastore/acg_compass_sync_status.preferences_pb",
    )

    "the library stays out of cloud backup on every version" {
        excludes(parse("backup_rules.xml")) shouldContainAll library
        val cloud = parse("data_extraction_rules.xml").getElementsByTagName("cloud-backup").item(0) as Element
        excludes(cloud) shouldContainAll library
    }

    "a direct device-to-device transfer still copies the library" {
        val transfer = parse("data_extraction_rules.xml").getElementsByTagName("device-transfer").item(0) as Element
        excludes(transfer).none { it.startsWith("database:") } shouldBe true
    }
})
