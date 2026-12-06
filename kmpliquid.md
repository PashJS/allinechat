KMPLiquidGlass

A Liquid Glass / Frosted Glass Effect Library for Compose Multiplatform
Bring iOS-style translucent blur, refraction, and lighting effects to Android, iOS, Desktop, and Web — all with shared Kotlin code.

Features
Gaussian Blur – Configurable radius and edge treatment.
Lens Refraction – Realistic liquid distortion with optional chromatic aberration.
Vibrancy / Color Controls – Adjust brightness, contrast, saturation, and vibrancy.
Dynamic Highlights – Ambient or directional lighting effects.
Shadows – Drop shadows and inner shadows for depth.
Progressive / Gradient Blur – Great for scrollable containers.
Platform Support – Android (API 31+), iOS, Desktop, Web.
Installation

Add the library to your commonMain dependencies:

commonMain.dependencies {
    implementation("io.github.kashif-mehmood-km:backdrop:0.0.1-alpha02")
}

Or via version catalog:

[libraries]
backdrop = { module = "io.github.kashif-mehmood-km:backdrop", version = "0.0.1-alpha02" }
Basic Usage
1. Create a Backdrop

The backdrop captures the content you want to show through your glass elements.

val backdrop = rememberLayerBackdrop()

Image(
    painter = painterResource(R.drawable.wallpaper),
    modifier = Modifier.layerBackdrop(backdrop).fillMaxSize()
)
2. Draw Glass Elements

Use drawBackdrop to apply blur, refraction, and other effects.

Box(
    modifier = Modifier
        .drawBackdrop(
            backdrop = backdrop,
            shape = { RoundedCornerShape(24.dp) },
            effects = {
                blur(16.dp.toPx())
                lens(refractionHeight = 32.dp.toPx(), chromaticAberration = true)
            },
            highlight = { Highlight.Ambient },
            shadow = { Shadow(radius = 8.dp) },
            innerShadow = { InnerShadow(radius = 4.dp) }
        )
        .size(200.dp)
)
Effects Reference
Effect	Description
blur(radius)	Gaussian blur on the backdrop.
colorControls(brightness, contrast, saturation)	Adjust colors.
vibrancy()	iOS-style vibrancy effect.
lens(refractionHeight, refractionAmount, chromaticAberration)	Liquid distortion.
opacity(alpha)	Transparency control.
SDF shader	Advanced 3D-like glass texture using Signed Distance Field.
Advanced: SDF Shader
val sdfBitmap = imageResource(R.drawable.sdf_texture)
val sdfShader = rememberSdfShader(sdfBitmap)

Modifier.drawPlainBackdrop(
    backdrop = backdrop,
    shape = { RoundedCornerShape(50.dp) },
    effects = {
        blur(2.dp.toPx())
        with(sdfShader) {
            apply(refractionHeight = 48.dp.toPx(), lightAngle = 45f)
        }
    }
)

The SDF texture encodes edge distances, surface normals, and alpha masks for realistic refraction and lighting.

Platform Support
Platform	Rendering	Notes
Android	AGSL shaders / RenderEffect	Full effects API 31+
iOS	Skia / SkSL	Fully supported via Skia runtime shaders
Desktop	Skia	Fully supported
Web	Skia	Fully supported
Demos

The repository includes a catalog app to see all effects:

# Desktop
./gradlew :catalog:desktopApp:run

# Android
./gradlew :catalog:androidApp:installDebug

# Web
./gradlew :catalog:webApp:wasmJsBrowserRun

# iOS
Open catalog/iosApp/iosApp.xcodeproj in Xcode
Project Structure
backdrop/           # Core library
 ├── commonMain/     # Shared code
 ├── androidMain/    # Android implementation
 └── skiaMain/       # iOS, Desktop, Web implementation

catalog/            # Demo application
 ├── sharedUI/       # Shared UI components
 ├── androidApp/     # Android demo
 ├── desktopApp/     # Desktop demo  
 ├── webApp/         # Web demo
 └── iosApp/         # iOS demo
License

Apache License 2.0
Original by Kyant, KMP port by Kashif Mehmood