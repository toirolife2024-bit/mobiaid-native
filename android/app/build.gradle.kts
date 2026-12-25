plugins {
    // AGP 9 から Kotlin は AGP に組み込み（org.jetbrains.kotlin.android を付けるとビルドが止まる。2026-10-25 にビルドで確認）
    id("com.android.application")
}

// 2026-10-25：Firebase の設定ファイル（app/google-services.json）があるときだけ Google Services を使う。
// 無いとき（Firebase 未登録の検証用ビルド）も APK を作れる。その場合、端末の通知は「使えない」と画面へ返す（MobiaidPushManager）。
// google-services.json は秘密の鍵ではないが、Firebase の登録後に扱いを決めるまでリポジトリに入れない
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}

// 検証用（debug）だけ、手元のサーバーを開ける： -PmobiaidWebOrigin=http://10.0.2.2:8788
val debugOrigin = (findProperty("mobiaidWebOrigin") as String?) ?: "https://app.mobiaid-app.com"
// 署名の鍵はリポジトリに入れない。環境変数で渡したときだけ署名する
val storeFilePath: String? = System.getenv("MOBIAID_ANDROID_KEYSTORE")

android {
    namespace = "jp.mobiaid.app"
    // 2026-10-25：androidx.core 1.19.1 は compileSdk 37 以上を求める（ビルドで確認）。targetSdk は Google Play の要件の 36 のまま
    compileSdk = 37

    defaultConfig {
        applicationId = "jp.mobiaid.app"
        minSdk = 26
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 1
        versionName = "1.0.0"
    }

    buildFeatures { buildConfig = true }

    signingConfigs {
        if (storeFilePath != null) create("release") {
            storeFile = file(storeFilePath)
            storePassword = System.getenv("MOBIAID_ANDROID_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("MOBIAID_ANDROID_KEY_ALIAS")
            keyPassword = System.getenv("MOBIAID_ANDROID_KEY_PASSWORD")
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            buildConfigField("String", "WEB_ORIGIN", "\"$debugOrigin\"")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            buildConfigField("String", "WEB_ORIGIN", "\"https://app.mobiaid-app.com\"")
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(platform("com.google.firebase:firebase-bom:35.1.0"))
    implementation("com.google.firebase:firebase-messaging")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("androidx.activity:activity-ktx:1.13.0")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.webkit:webkit:1.18.0")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
}
