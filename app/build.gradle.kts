import java.security.MessageDigest
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val appVersionName = providers.gradleProperty("bloodStudioVersion").orElse("0.5.0").get()

// Fingerprint of the toolchain assets bundled in the APK. CompilerToolchain uses it as the
// extraction stamp so installing a new version over an old one refreshes every changed bundled
// toolchain automatically (even when the compiler/stdlib version did not change).
val toolchainFingerprint = run {
    val names = listOf("toolchain.zip", "clang-toolchain.zip", "git-toolchain.zip", "shell-toolchain.zip")
    val md = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    for (name in names) {
        md.update(name.toByteArray(Charsets.UTF_8))
        val f = file("src/main/assets/$name")
        if (f.isFile) {
            f.inputStream().use { input ->
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    md.update(buffer, 0, n)
                }
            }
        } else {
            md.update("missing".toByteArray(Charsets.UTF_8))
        }
    }
    md.digest().take(8).joinToString("") { "%02x".format(it) }
}

android {
    namespace = "dev.bloodstudio.ide"
    compileSdk = 35
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "dev.bloodstudio.ide"
        minSdk = 28
        // Kept at 28 on purpose: Android 10+ blocks executing files from an app's
        // writable data directory when targetSdk >= 29. Blood Studio executes
        // compiler toolchains and built programs (the same trade-off Termux makes).
        targetSdk = 28
        versionCode = 5
        versionName = appVersionName
        buildConfigField("String", "TOOLCHAIN_FINGERPRINT", "\"$toolchainFingerprint\"")
        ndk {
            abiFilters += "arm64-v8a"
        }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=none")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        // targetSdk 28 is intentional (Android 10+ blocks exec of app-data binaries for
        // targetSdk >= 29, and Blood Studio runs its compiler/clang/programs from app storage).
        disable += "ExpiredTargetSdkVersion"
    }

    // Native executables (Blood compiler, clang) will live in jniLibs as lib*.so
    // and must be extracted to nativeLibraryDir to be executable.
    packaging {
        jniLibs {
            useLegacyPackaging = true
            // libblood.so IS the Blood compiler: its exact bytes are bound to the sealed std-store.
            // AGP must never strip it (stripping changes the compiler identity and the compiler
            // then rejects the bundled std-store with "K2 sysroot manifest does not match").
            keepDebugSymbols += "**/libblood.so"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.drawerlayout:drawerlayout:1.2.0")
    implementation("androidx.coordinatorlayout:coordinatorlayout:1.2.0")
    implementation("com.google.android.material:material:1.12.0")
    testImplementation("junit:junit:4.13.2")
    // Real org.json for JVM tests (android.jar's org.json is a stub).
    testImplementation("org.json:json:20240303")
}
