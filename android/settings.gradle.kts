pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
        maven { url = uri("https://storage.zego.im/maven") }
        maven { url = uri("https://download.agora.io/maven/") }
        maven { url = uri("https://jitpack.io") }
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://storage.zego.im/maven") }
        maven { url = uri("https://download.agora.io/maven/") }
        maven { url = uri("https://jitpack.io") }
    }
}

rootProject.name = "AlMahala"
include(":app")

