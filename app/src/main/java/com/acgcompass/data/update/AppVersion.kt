package com.acgcompass.data.update

/**
 * 「主.次.修」三段版本号。发布标签写作 `v0.60.0`，应用自己的版本名可能带后缀（`0.60.0-preview`），
 * 两边都只取三段数字比较。
 */
data class AppVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<AppVersion> {

    override fun compareTo(other: AppVersion): Int =
        compareValuesBy(this, other, AppVersion::major, AppVersion::minor, AppVersion::patch)

    override fun toString(): String = "$major.$minor.$patch"

    companion object {
        private val TAG = Regex("""^v(\d{1,4})\.(\d{1,4})\.(\d{1,4})$""")
        private val NAME = Regex("""^(\d{1,4})\.(\d{1,4})\.(\d{1,4})(?:-[0-9A-Za-z.-]+)?$""")

        private const val PARTS = 3

        /** 发布标签：必须正好是 `v主.次.修`，别的写法（预发布后缀、少一段）一律不认。 */
        fun parseTag(tag: String): AppVersion? = TAG.matchEntire(tag)?.toVersion()

        /** 应用版本名：三段数字，允许 `-preview` 这类后缀。 */
        fun parseName(name: String): AppVersion? = NAME.matchEntire(name)?.toVersion()

        private fun MatchResult.toVersion(): AppVersion? = groupValues.drop(1).mapNotNull { it.toIntOrNull() }
            .takeIf { it.size == PARTS }
            ?.let { (major, minor, patch) -> AppVersion(major, minor, patch) }
    }
}
