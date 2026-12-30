plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "local.sidekeyshot"
    compileSdk = 35
    buildToolsVersion = "35.0.1"
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "local.sidekeyshot.standard"
        minSdk = 30
        targetSdk = 33
        versionCode = 3
        versionName = "1.2"
    }

    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3:1.3.2")
    implementation("androidx.compose.ui:ui-tooling-preview:1.7.8")
    debugImplementation("androidx.compose.ui:ui-tooling:1.7.8")
    testImplementation("junit:junit:4.13.2")
}

val nativeSource = rootProject.layout.projectDirectory.dir("native")
val nativeBuild = layout.buildDirectory.dir("native/arm64-v8a")
val overlayAssets = layout.buildDirectory.dir("generated/overlay-assets")
val nativeExecutable = overlayAssets.map { it.file("arm64-v8a/ovl") }
val buildOverlay by tasks.registering {
    inputs.dir(nativeSource)
    outputs.file(nativeExecutable)
    doLast {
        val sdk = androidComponents.sdkComponents.sdkDirectory.get().asFile
        val ndk = androidComponents.sdkComponents.ndkDirectory.get().asFile
        val windows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)
        val suffix = if (windows) ".exe" else ""
        val cmakeHome = sdk.resolve("cmake/3.22.1/bin")
        val cmake = cmakeHome.resolve("cmake$suffix")
        val ninja = cmakeHome.resolve("ninja$suffix")
        check(cmake.isFile && ninja.isFile) { "Install Android SDK CMake 3.22.1 and NDK 27.2.12479018." }
        val buildDir = nativeBuild.get().asFile
        exec {
            commandLine(cmake, "-S", nativeSource.asFile, "-B", buildDir, "-G", "Ninja",
                "-DCMAKE_MAKE_PROGRAM=$ninja", "-DCMAKE_TOOLCHAIN_FILE=${ndk.resolve("build/cmake/android.toolchain.cmake")}",
                "-DANDROID_ABI=arm64-v8a", "-DANDROID_PLATFORM=android-30", "-DANDROID_STL=c++_static",
                "-DCMAKE_BUILD_TYPE=Release")
        }
        exec { commandLine(cmake, "--build", buildDir) }
        val executable = nativeExecutable.get().asFile
        executable.parentFile.mkdirs()
        buildDir.resolve("ovl").copyTo(executable, overwrite = true)
    }
}

android.sourceSets.getByName("main").assets.srcDir(overlayAssets)
tasks.named("preBuild") { dependsOn(buildOverlay) }
