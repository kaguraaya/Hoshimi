package com.acgcompass.data.update

/** 测试用的发布信息：默认是一个完整、合规的 v0.60.0 发布。 */
internal object UpdateTestData {
    const val SHA = "6afad4db07fd6f49398b7de2afe076b8063b745c4ef9c5eccc46945fba7cc726"

    @Suppress("LongParameterList") // 每个参数都有默认值，测试只改要测的那一项
    fun release(
        tag: String = "v0.60.0",
        assetName: String = "Hoshimi-${tag.removePrefix("v")}.apk",
        size: Long = 3_683_320,
        digest: String? = "sha256:$SHA",
        downloadUrl: String = "${UpdateEndpoints.GITHUB.downloadPrefix}$tag/$assetName",
        htmlUrl: String = "${UpdateEndpoints.GITHUB.releasePagePrefix}tag/$tag",
        draft: Boolean = false,
        prerelease: Boolean = false,
        state: String = "uploaded",
        body: String = "- 打开应用时检查新版本",
    ): String {
        val digestJson = digest?.let { "\"$it\"" } ?: "null"
        return """
            {"tag_name":"$tag","html_url":"$htmlUrl","draft":$draft,"prerelease":$prerelease,
             "body":${kotlinx.serialization.json.JsonPrimitive(body)},"unknown_field":1,
             "assets":[
               {"name":"other.txt","size":3,"state":"uploaded","digest":null,"browser_download_url":"https://example.com/x"},
               {"name":"$assetName","size":$size,"state":"$state","digest":$digestJson,
                "browser_download_url":"$downloadUrl","content_type":"application/vnd.android.package-archive"}
             ]}
        """.trimIndent()
    }

    fun candidate(
        version: AppVersion = AppVersion(0, 60, 0),
        endpoints: UpdateEndpoints = UpdateEndpoints.GITHUB,
        sizeBytes: Long = 3_683_320,
        sha256: String = SHA,
    ): UpdateCandidate {
        val tag = "v$version"
        val name = "Hoshimi-$version.apk"
        return UpdateCandidate(
            version = version,
            tag = tag,
            notes = "",
            pageUrl = "${endpoints.releasePagePrefix}tag/$tag",
            apkUrl = "${endpoints.downloadPrefix}$tag/$name",
            apkName = name,
            sizeBytes = sizeBytes,
            sha256 = sha256,
        )
    }
}
