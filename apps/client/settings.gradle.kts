pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        exclusiveContent {
            forRepository {
                ivy {
                    url = uri("https://api.nuget.org/v3-flatcontainer/")
                    patternLayout { artifact("[module]/[revision]/[module].[revision].[ext]") }
                    metadataSources { artifact() }
                }
            }
            filter { includeModule("nuget", "microsoft.web.webview2") }
        }
        google()
        mavenCentral()
    }
}
rootProject.name = "KaiXu"
include(":shared", ":desktopApp")

// 桌面单独学习与测试时无需安装 Android SDK；默认同时启用 Android。
if (!providers.gradleProperty("desktopOnly").orNull.toBoolean()) {
    include(":androidApp")
}

