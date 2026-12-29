plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "cn.shibaba.diary"
    compileSdk = 35
    defaultConfig {
        applicationId = "cn.shibaba.diary"
        minSdk = 26
        targetSdk = 35
        versionCode = 5
        versionName = "2.1.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        resourceConfigurations += "zh"
    }
    val signingDir = rootProject.file(".signing")
    val hasKey = signingDir.resolve("shibaba.p12").isFile && signingDir.resolve("password").isFile
    if (hasKey) signingConfigs.create("personal") {
        storeFile = signingDir.resolve("shibaba.p12")
        storePassword = signingDir.resolve("password").readText().trim()
        keyAlias = "shibaba"
        keyPassword = storePassword
        storeType = "PKCS12"
    }
    buildTypes {
        getByName("debug") {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasKey) signingConfig = signingConfigs.getByName("personal")
        }
    }
    bundle { language { enableSplit = false } }
    sourceSets.getByName("androidTest").assets.srcDir("schemas")
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    // From Xiaomi's official interconnect demo. scripts/fetch-xms.sh pins the AAR digest.
    val xms = file("libs/xms-wearable-lib_1.4_release.aar")
    check(xms.isFile) { "请先运行 ./scripts/fetch-xms.sh 获取小米官方 SDK" }
    implementation(files(xms))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.tracing:tracing:1.2.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("junit:junit:4.13.2")
}
