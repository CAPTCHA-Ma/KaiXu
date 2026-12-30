import java.net.URI

// 子模块按需应用插件。版本集中在 gradle/libs.versions.toml。
plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.compose.compiler) apply false
}

val apiUrl = providers.environmentVariable("KAIXU_API_URL").orNull?.trimEnd('/')
val releaseApiUrl = apiUrl?.takeIf {
    val uri = URI(it)
    val host = uri.host?.lowercase() ?: return@takeIf false
    // 正式包只接受 HTTPS 域名，排除本机、模拟器及数字形式的回环地址。
    uri.scheme == "https" && uri.rawPath == "/api/v1" && uri.rawUserInfo == null &&
        uri.rawQuery == null && uri.rawFragment == null && uri.port in -1..65535 && uri.port != 0 &&
        '.' in host && host.substringAfterLast('.').any(Char::isLetter) &&
        !host.endsWith(".localhost") && !host.startsWith("[")
}
extra["releaseApiUrl"] = releaseApiUrl.orEmpty()
extra["clientVersion"] = "1.0.0"

tasks.register("checkReleaseApi") {
    doLast {
        require(releaseApiUrl != null) {
            "请将 KAIXU_API_URL 设为正式 HTTPS 域名下的 /api/v1 地址。"
        }
    }
}
