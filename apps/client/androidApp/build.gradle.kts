import java.net.URI

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}
// 仅将服务根地址编入 APK。认证信息由本次登录取得。
val apiRoot = providers.environmentVariable("KAIXU_API_URL")
    .orElse("http://10.0.2.2:8000/api/v1").get().trimEnd('/')
val endpoint = URI(apiRoot)
require(endpoint.host != null && endpoint.userInfo == null && endpoint.query == null &&
    endpoint.fragment == null && endpoint.path == "/api/v1" &&
    (endpoint.scheme == "https" || endpoint.scheme == "http" &&
        (endpoint.host == "127.0.0.1" || endpoint.host == "10.0.2.2" && endpoint.port == 8000)))

android {
    namespace = "com.kaixu.android"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.kaixu.demo"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        buildConfigField("String", "API_ROOT", "\"$apiRoot\"")
    }
    if (providers.gradleProperty("isolatedAndroidTest").isPresent) {
        buildTypes.getByName("debug").applicationIdSuffix = ".integration"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}
kotlin { jvmToolchain(21) }
dependencies {
    implementation(project(":shared"))
    implementation(libs.activity.compose)
    implementation(compose.runtime)
    implementation(compose.foundation)
    implementation(compose.material3)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime)
    implementation(libs.navigation.compose)
    implementation(libs.coroutines.core)
    testImplementation(kotlin("test-junit"))
    testImplementation(libs.coroutines.test)
}

