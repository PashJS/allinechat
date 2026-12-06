plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// liquid_preview.apk: our Liquid Glass engine next to the Kyant glass :app ships today,
// on the same backgrounds, to decide whether :app should switch.
android {
    namespace = "com.alline.liquidpreview"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.alline.liquidpreview"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "0.1"
    }

    buildTypes {
        release {
            // Compose is only fast after R8; measure performance on this build.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Sideloaded preview: signed with the debug key so it installs without setup.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
}

kotlin {
    jvmToolchain(17)
}

composeCompiler {
    // Only used to de-obfuscate Compose stack traces; not needed for a preview build.
    includeComposeMappingFile.set(false)
}

// Name the APK liquid_preview.apk (liquid_preview-debug.apk for debug builds).
androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            val suffix = if (variant.buildType == "release") "" else "-${variant.buildType}"
            (output as com.android.build.api.variant.impl.VariantOutputImpl).outputFileName.set("liquid_preview$suffix.apk")
        }
    }
}

dependencies {
    implementation(project(":liquidglass"))
    // Only for the side-by-side comparison with what :app uses today.
    implementation("io.github.kyant0:backdrop:1.0.6")
    implementation("io.github.kyant0:shapes:1.2.0")

    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.activity:activity-compose:1.8.2")
    implementation(platform("androidx.compose:compose-bom:2025.04.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("com.adamglin:phosphor-icon:1.0.0")
}
