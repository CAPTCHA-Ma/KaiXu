import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.util.Properties

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}
kotlin { jvmToolchain(21) }

if (System.getProperty("os.name").startsWith("Windows")) {
    apply(from = "tongji-browser.gradle.kts")
}

// 本机路径通过用户级 Gradle 属性或环境变量提供，不提交到仓库。
val configuredJbrHome = providers.gradleProperty("jbrHome")
    .orElse(providers.environmentVariable("JBR_HOME"))
    .orNull
    ?.let { configuredPath ->
        val home = file(configuredPath)
        val releaseFile = home.resolve("release")
        require(releaseFile.isFile) { "JBR 路径无效，请将 jbrHome 或 JBR_HOME 指向包含 release 文件的 JBR 21 根目录。" }
        val release = Properties().apply { releaseFile.inputStream().use { load(it) } }
        require(release.getProperty("IMPLEMENTOR", "").contains("JetBrains")) {
            "指定的 Java 不是 JetBrains Runtime，请选择 JBR 21。"
        }
        require(release.getProperty("JAVA_VERSION", "").trim('"').startsWith("21.")) {
            "当前项目需要 JBR 21，请勿选择其他 Java 主版本。"
        }
        home.absolutePath
    }

dependencies {
    implementation("net.java.dev.jna:jna-platform:5.17.0")
    implementation(libs.jbr.api)
    implementation(libs.jsoup)
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime)
    implementation(libs.navigation.compose)
    implementation(libs.coroutines.swing)
    testImplementation(compose.desktop.uiTestJUnit4)
    testImplementation(libs.coroutines.test)
}
compose.desktop {
    application {
        configuredJbrHome?.let { javaHome = it }
        mainClass = "com.kaixu.desktop.MainKt"
        val releaseApiUrl = rootProject.extra["releaseApiUrl"] as String
        if (releaseApiUrl.isNotEmpty()) jvmArgs("-Dkaixu.api=$releaseApiUrl")
        nativeDistributions {
            modules("java.net.http", "java.instrument", "jdk.unsupported")
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            packageName = "KaiXu"
            packageVersion = rootProject.extra["clientVersion"] as String
            windows {
                iconFile.set(project.file("icons/KaiXu.ico"))
                upgradeUuid = "e50cb3af-ae1c-4bd5-85a2-9a1fca125729"
                shortcut = true
                menu = true
            }
        }
    }
}

tasks.withType<org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask>().configureEach {
    dependsOn(":checkReleaseApi")
}

val desktopRuntimeHome = configuredJbrHome ?: System.getProperty("java.home")
val desktopJavaExecutable = file(desktopRuntimeHome).resolve(
    if (System.getProperty("os.name").startsWith("Windows")) "bin/java.exe" else "bin/java"
)

tasks.withType<Test>().configureEach {
    configuredJbrHome?.let { executable = desktopJavaExecutable.absolutePath }
}

tasks.register<Exec>("desktopRuntimeInfo") {
    group = "help"
    description = "显示桌面启动和打包所选的 Java 路径、厂商及版本。"
    commandLine(desktopJavaExecutable.absolutePath, "-XshowSettings:properties", "-version")
}

tasks.register<JavaExec>("seedHomeAgendaPreview") {
    group = "development"
    description = "显式写入昨天至明天的首页预览安排（[预览] 标记，重复执行不重复插入）。"
    dependsOn(tasks.named("testClasses"))
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.kaixu.desktop.preview.HomeAgendaPreviewDataKt")
    executable = desktopJavaExecutable.absolutePath
    providers.gradleProperty("previewDatabase").orNull?.let { args(it) }
}

tasks.register<JavaExec>("seedCalendarShowcase") {
    group = "development"
    description = "清空混杂旧数据并向本地数据库写入一套完整的日历与任务正式示例数据。"
    dependsOn(tasks.named("testClasses"))
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.kaixu.desktop.preview.DesktopCalendarShowcaseDataKt")
    executable = desktopJavaExecutable.absolutePath
    providers.gradleProperty("previewDatabase").orNull?.let { args(it) }
}

tasks.register<JavaExec>("verifyWorkspaceSync") {
    group = "verification"
    description = "显式连接本机隔离测试服务，使用随机合成账号验证工作区同步。"
    dependsOn(tasks.named("testClasses"))
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.kaixu.desktop.WorkspaceSyncSmokeKt")
    executable = desktopJavaExecutable.absolutePath
    args(providers.gradleProperty("syncTestPort").getOrElse("58111"))
}

tasks.register<JavaExec>("verifyFixedEventSync") {
    group = "verification"
    description = "连接本机隔离服务，通过同账号两个 Windows 数据目录核对固定事件和提醒。"
    dependsOn(tasks.named("testClasses"))
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.kaixu.desktop.FixedEventSyncSmokeKt")
    executable = desktopJavaExecutable.absolutePath
    args(providers.gradleProperty("syncTestPort").getOrElse("58111"))
}

tasks.register<JavaExec>("verifyWindowsWrites") {
    group = "verification"
    description = "在隔离测试服务上验证 Windows 双端账号写入、回读和删除。"
    dependsOn(tasks.named("testClasses"))
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.kaixu.desktop.WindowsWritesSmokeKt")
    executable = desktopJavaExecutable.absolutePath
    args(providers.gradleProperty("syncTestPort").getOrElse("58111"))
}
