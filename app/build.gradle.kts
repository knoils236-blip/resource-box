plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 换成自己的后端地址，或打包时用 -PapiUrl=https://… 指定
val apiUrl = providers.gradleProperty("apiUrl")
    .getOrElse("https://example.com/appApi")

android {
    namespace = "com.knoils.resourcebox"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.knoils.resourcebox"
        minSdk = 28
        targetSdk = 36
        versionCode = 2
        versionName = "1.0.1"
        buildConfigField("String", "API_URL", "\"$apiUrl\"")
    }
    buildTypes {
        // 可调试的包会关掉系统的运行优化，滑动明显比正式包卡；要断点调试时改回 true
        debug { isDebuggable = false }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.12.1")
    implementation("androidx.navigation:navigation-compose:2.9.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("io.coil-kt.coil3:coil-compose:3.3.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.3.0")
    implementation("io.coil-kt.coil3:coil-svg:3.3.0")
    implementation("com.squareup.okhttp3:okhttp:5.3.2")
    testImplementation("junit:junit:4.13.2")
}
