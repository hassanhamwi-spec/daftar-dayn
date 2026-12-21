plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "org.daftardayn.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "org.daftardayn.app"
        minSdk = 29
        targetSdk = 34
        versionCode = 2
        versionName = "1.1.0"
        // قارئ الصور (Tesseract) مكتبة أصلية: بس لمعالجات الجوالات (بيصغّر حجم التطبيق)
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        // بصمة النسخة: رقم النسخة واسم صاحبها بيجوا من متغيرات البيئة وقت البناء (النسخة الأساسية بتضلّ فاضية).
        // الأحرف غير ASCII بتتحوّل لـ \uXXXX حتى ما تتخربط بأي ترميز.
        fun jlit(s: String): String = s.map { ch ->
            when {
                ch == '"' || ch == '\\' -> ""
                ch.code in 32..126 -> ch.toString()
                else -> "\\u%04x".format(ch.code)
            }
        }.joinToString("")
        buildConfigField("String", "COPY_ID", "\"" + jlit(System.getenv("COPY_ID") ?: "") + "\"")
        buildConfigField("String", "COPY_NAME", "\"" + jlit(System.getenv("COPY_NAME") ?: "") + "\"")
    }

    buildFeatures {
        buildConfig = true
    }

    // ملفات لغة قارئ الصور لازم تنحفظ بدون ضغط (بتنسخ لمسار عادي أول مرة)
    androidResources {
        noCompress += listOf("traineddata")
    }

    // توقيع الإصدار: مفتاح خاص بكلمة سر من إعدادات GitHub (KEYSTORE_PASSWORD) — لا شي مكتوب هون.
    // بدون KEYSTORE_FILE (بناء محلي/اختباري) الإصدار بيطلع غير موقّع، والـ debug بيستعمل مفتاح الـ SDK الافتراضي.
    val releaseKeystore: String? = System.getenv("KEYSTORE_FILE")
    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS") ?: "daftardayn"
                keyPassword = System.getenv("KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            if (releaseKeystore != null) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    // قراءة جدول الأسعار من صورة، على الجوال بالكامل (Apache-2.0)
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    testImplementation("junit:junit:4.13.2")
}
