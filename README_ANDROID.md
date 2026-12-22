# MegCam — Proyecto Android Nativo (Kotlin + Jetpack Compose)

Este repositorio incluye el proyecto Android nativo completo de **MegCam** (`com.megcam.app`, `minSdk 24`) dentro de `/android`, junto con un flujo de **GitHub Actions** (`.github/workflows/build-apk.yml`) para compilar el APK automáticamente.

## Logo deportivo incluido

El logo deportivo basado en tu diseño original (arcos concéntricos `#FFD738`, `#58A6D8`, `#DB3D36`, `#6AAC6F` y triángulo central blanco sobre `#000000`) ya está integrado en:
- `android/app/src/main/res/drawable-nodpi/megcam_logo.jpg` (pantalla de inicio y pantallas de pausa del video)
- `android/app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml` y `ic_launcher_round.xml` (ícono adaptativo y splash screen en Android 8–15)
- `android/app/src/main/res/mipmap-nodpi/ic_launcher.jpg` (respaldo para Android 7.0–7.1)
- `android/app/src/main/res/drawable/ic_megcam_foreground.xml` (ícono vectorial de notificación en barra de estado)

## Cómo compilar el APK en tu repositorio de GitHub

1. Sincronizá o subí este proyecto a tu repositorio `MegCam` en GitHub.
2. GitHub Actions ejecutará automáticamente **Compilar APK de MegCam** en cada `push` a `main`/`master`, o manualmente desde la pestaña **Actions**.
3. Descargá el artefacto `MegCam-debug-apk` con el archivo `app-debug.apk`.
