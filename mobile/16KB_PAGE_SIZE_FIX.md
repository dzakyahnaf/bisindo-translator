# 🔧 16 KB Page Size Compatibility Fix

## Masalah

APK tidak kompatibel dengan perangkat 16 KB karena native library `libimage_processing_util_jni.so` memiliki LOAD segments yang tidak aligned pada 16 KB boundaries.

**Mulai 1 November 2025**, semua aplikasi baru dan update aplikasi yang ditargetkan ke Android 15+ harus mendukung 16 KB page sizes.

## Solusi yang Diterapkan

### 1. **build.gradle (Module: app)**

Ditambahkan konfigurasi:

```gradle
defaultConfig {
    // ...

    // Support for 16 KB page sizes
    ndk {
        abiFilters 'armeabi-v7a', 'arm64-v8a', 'x86', 'x86_64'
    }
}

packaging {
    jniLibs {
        useLegacyPackaging = false
    }
}
```

**Penjelasan:**

- `ndk.abiFilters`: Menentukan arsitektur CPU yang didukung
- `packaging.jniLibs.useLegacyPackaging = false`: Menggunakan packaging modern yang support 16 KB alignment

### 2. **gradle.properties**

Ditambahkan:

```properties
# Enable 16 KB page size support
android.bundle.enableUncompressedNativeLibs=false
```

**Penjelasan:**

- Native libraries akan di-compress, mengurangi ukuran APK dan memastikan alignment yang benar

## Cara Testing

### 1. Clean & Rebuild Project

```bash
cd mobile
./gradlew clean
./gradlew assembleDebug
```

### 2. Verifikasi dengan APK Analyzer

1. Buka Android Studio
2. **Build → Analyze APK**
3. Pilih `app/build/outputs/apk/debug/app-debug.apk`
4. Periksa `lib/` folder untuk memastikan native libraries ter-align dengan benar

### 3. Test di Perangkat 16 KB

Jika memiliki perangkat dengan 16 KB page size (Android 15+):

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### 4. Upload ke Google Play Console (Internal Testing)

Google Play Console akan otomatis memvalidasi kompatibilitas 16 KB saat upload APK/AAB.

## Informasi Tambahan

### Perangkat dengan 16 KB Page Size

- Pixel 9, Pixel 9 Pro, Pixel 9 Pro XL, Pixel 9 Pro Fold (dan yang lebih baru)
- Beberapa perangkat Android 15+ dengan custom kernel

### Referensi

- [Android Developer: 16 KB Page Size](https://developer.android.com/16kb-page-size)
- [Google Play Policy](https://support.google.com/googleplay/android-developer/answer/14500505)

## Checklist

- ✅ NDK filters ditambahkan
- ✅ Packaging configuration diupdate
- ✅ Gradle properties diatur
- ⬜ Clean build berhasil
- ⬜ APK diverifikasi dengan APK Analyzer
- ⬜ Testing di perangkat fisik/emulator

## Troubleshooting

**Jika masih error:**

1. **Update Gradle Plugin**

   ```gradle
   // build.gradle (Project level)
   classpath 'com.android.tools.build:gradle:8.3.0' // atau lebih baru
   ```

2. **Update NDK**

   - Android Studio → Tools → SDK Manager → SDK Tools
   - Install/Update NDK (Side by side)

3. **Force rebuild native libraries**

   ```bash
   ./gradlew clean
   rm -rf .gradle
   ./gradlew build --refresh-dependencies
   ```

4. **Check library dependencies**
   Jika menggunakan library pihak ketiga dengan native code, pastikan versi terbaru yang mendukung 16 KB page size.
