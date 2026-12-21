import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import org.gradle.language.jvm.tasks.ProcessResources

// Windows ships the .NET Framework compiler. Keep the WebView2 host separate from Compose/JBR.
val sdk = configurations.create("tongjiWebViewSdk")
dependencies.add(sdk.name, "nuget:microsoft.web.webview2:1.0.3650.58@nupkg")

val host = layout.buildDirectory.dir("tongji/host")
val source = file("src/windows/TongjiBrowser.cs")
val manifest = file("src/windows/TongjiBrowser.manifest")
val config = file("src/windows/TongjiBrowser.exe.config")
val compiler = File(System.getenv("WINDIR"), "Microsoft.NET/Framework64/v4.0.30319/csc.exe")
val compileArgs = listOf(compiler, "/nologo", "/codepage:65001", "/target:winexe", "/platform:x64",
    "/reference:Microsoft.Web.WebView2.Core.dll", "/reference:Microsoft.Web.WebView2.WinForms.dll",
    "/win32manifest:$manifest", "/out:TongjiBrowser.exe", source)
val buildBrowser = tasks.register<Exec>("buildTongjiBrowser") {
    inputs.files(sdk, source, manifest, config)
    outputs.dir(host)
    val dir = host.get().asFile
    workingDir(dir)
    commandLine(compileArgs)
    doFirst {
        val pkg = sdk.singleFile
        val hash = MessageDigest.getInstance("SHA-256").digest(pkg.readBytes()).joinToString("") { "%02x".format(it) }
        check(hash == "911a472128c82ac8baa0c486c23342cc9dd6e7dc50d754e676726642ca065c60")
        project.copy {
            from(config)
            from(zipTree(pkg))
            include(config.name, "lib/net462/*Core.dll", "lib/net462/*WinForms.dll", "build/native/x64/WebView2Loader.dll", "LICENSE.txt")
            eachFile { path = name }
            includeEmptyDirs = false
            into(dir)
        }
    }
}

tasks.named<ProcessResources>("processResources") {
    from(buildBrowser) { into("tongji") }
}

// Separate test entrypoint. Only local fixtures are served in this WebView2 instance.
val testDir = layout.buildDirectory.dir("tongji/browser-test")
val compileBrowserTest = tasks.register<Exec>("compileTongjiBrowserTest") {
    dependsOn(buildBrowser)
    workingDir(testDir)
    doFirst {
        project.copy {
            from(host) { include("*.dll", "*.config") }
            from("src/main/resources/tongji-extract.js")
            into(testDir)
        }
    }
    commandLine(compileArgs + listOf("/main:BrowserTest", file("src/test/windows/TongjiBrowserTest.cs")))
}

tasks.register<Exec>("testTongjiBrowser") {
    group = "verification"
    dependsOn(compileBrowserTest)
    workingDir(testDir)
    commandLine(testDir.get().file("TongjiBrowser.exe").asFile)
    val output = ByteArrayOutputStream()
    standardOutput = output
    doLast {
        val json = output.toString("UTF-8")
        check("操作系统" in json && "星期三 3-4节 [1-16]" in json &&
            "博楼 B111" in json && "济事楼 201" in json) { "模拟课表未能正确提取" }
    }
}
