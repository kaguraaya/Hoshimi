package com.acgcompass.data.backup

import com.acgcompass.architecture.findAppRoot
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainAll
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/**
 * 系统云备份和换机迁移不带走登录凭据和登录页的网站会话（Cookie、网页存储），
 * 否则在新手机上恢复后，点「登录」会直接以原来的网站身份进入授权页。
 */
class BackupRulesTest : StringSpec({
    val xmlDir = findAppRoot().resolve("src/main/res/xml")
    val required = listOf("sharedpref:acg_compass_credentials.xml", "root:app_webview/")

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
})
