plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "win.haya.doko"
    compileSdk = 35

    defaultConfig {
        applicationId = "win.haya.doko"
        minSdk = 24
        targetSdk = 35
        versionCode = 10
        versionName = "V.beta4.0"

        // 開発者へのメッセージ・店舗情報の修正申請の送信先。
        // サーバーを移すときはここだけ変える。
        buildConfigField(
            "String",
            "FEEDBACK_BASE_URL",
            "\"https://ramen-api.haya.win\""
        )

        // Susutter（ラーメン写真の SNS）の API。パスキーの RP ID でもあるので、
        // URL を変えるときはサーバーの assetlinks.json と SUSUTTER_RP_ID も合わせる。
        buildConfigField(
            "String",
            "SUSUTTER_BASE_URL",
            "\"https://susutter.haya.win\""
        )

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // 配布経路ごとにビルドを分ける。
    //  - github: GitHub Releases から APK を取得するアプリ内アップデートあり（従来どおり）
    //  - foss:   F-Droid 向け。アプリ内アップデートと REQUEST_INSTALL_PACKAGES を含めない
    flavorDimensions += "distribution"
    productFlavors {
        create("github") {
            dimension = "distribution"
            buildConfigField("boolean", "SELF_UPDATE_ENABLED", "true")
        }
        create("foss") {
            dimension = "distribution"
            buildConfigField("boolean", "SELF_UPDATE_ENABLED", "false")
        }
    }

    // Release signing secrets are read from environment variables so they are never committed.
    // Set these before building a release APK:
    //   RELEASE_KEYSTORE_PATH
    //   RELEASE_KEYSTORE_PASSWORD
    //   RELEASE_KEY_ALIAS
    //   RELEASE_KEY_PASSWORD
    val releaseKeystorePath = providers.environmentVariable("RELEASE_KEYSTORE_PATH").orNull
    val releaseStorePassword = providers.environmentVariable("RELEASE_KEYSTORE_PASSWORD").orNull
    val releaseKeyAlias = providers.environmentVariable("RELEASE_KEY_ALIAS").orNull
    val releaseKeyPassword = providers.environmentVariable("RELEASE_KEY_PASSWORD").orNull
    val canSignRelease = releaseKeystorePath != null &&
            releaseStorePassword != null &&
            releaseKeyAlias != null &&
            releaseKeyPassword != null

    signingConfigs {
        if (canSignRelease) {
            create("release") {
                storeFile = file(releaseKeystorePath)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            if (canSignRelease) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        // Robolectric（ユニットテスト）から Android のリソースとマージ済みマニフェストを参照できるようにする。
        // Compose のスクリーンショット確認（WidgetScreenshotTest）で必要。
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    // Compose BOM — バージョンを一括管理
    val composeBomVersion = "2024.05.00"
    val composeBom = platform("androidx.compose:compose-bom:$composeBomVersion")
    implementation(composeBom)

    // Compose UI
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // Compose Material3
    implementation("androidx.compose.material3:material3")

    // Compose Material Icons Extended（AddAPhoto 等）
    implementation("androidx.compose.material:material-icons-extended")

    // Compose Foundation (layout, scroll, shapes, clickable, Image, etc.)
    implementation("androidx.compose.foundation:foundation")

    // Compose Animation
    implementation("androidx.compose.animation:animation")

    // Activity Compose (setContent, rememberLauncherForActivityResult)
    implementation("androidx.activity:activity-compose:1.9.0")

    // ViewModel Compose
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    // osmdroid（OpenStreetMap タイルの地図表示）
    implementation("org.osmdroid:osmdroid-android:6.1.20")

    // WorkManager（アップデートの定期チェックと通知）
    implementation("androidx.work:work-runtime-ktx:2.9.1")

    // AndroidX Browser (CustomTabsIntent)
    implementation("androidx.browser:browser:1.8.0")

    // パスキー（WebAuthn）。Credential Manager + Google Play services の認証器
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")

    // Susutter のトークンは android Keystore の鍵で暗号化して保存する
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    // Susutter の画像表示（Bearer ヘッダ付きで取得するため OkHttp と組み合わせる）
    implementation("io.coil-kt:coil-compose:2.6.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // AndroidX Core
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.core:core-splashscreen:1.0.1")

    // Kotlin Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Material (XML views)
    implementation("com.google.android.material:material:1.12.0")

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    // ウィジェットのスクリーンショット確認用（WidgetScreenshotTest）
    testImplementation(platform("androidx.compose:compose-bom:$composeBomVersion"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

