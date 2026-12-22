# MegCam — Proyecto Android Nativo (Kotlin + Jetpack Compose)

Este repositorio incluye el proyecto Android nativo completo de **MegCam** (`com.megcam.app`, `minSdk 24`) dentro de `/android`, junto con un flujo de **GitHub Actions** (`.github/workflows/build-apk.yml`) para compilar el APK automáticamente.

## Cómo compilar el APK en tu repositorio de GitHub

1. Sincronizá o subí este proyecto a tu repositorio de GitHub.
2. GitHub Actions ejecutará automáticamente `Compilar APK de MegCam` en cada `push` a `main`/`master`, o manualmente desde la pestaña **Actions**.
3. Descargá el artefacto `MegCam-debug-apk` con el archivo `app-debug.apk`.

## Cómo reemplazar el logo por tu archivo adjunto

Como no había imagen adjunta en la solicitud, incluimos un ícono vectorial de MegCam (`#000000`, `#FFD738`, `#58A6D8`, `#DB3D36`, `#FFFFFF`). Para usar tu propio logo:
- Reemplazá `android/app/src/main/res/drawable/ic_megcam_foreground.xml` (o agregá tus `ic_launcher.png` en `mipmap-*dpi`).

## Qué revisar en Android Studio al compilar por primera vez

- No se pudo ejecutar Gradle ni Android SDK en este entorno web, por lo que deberás verificar la compilación en GitHub Actions o Android Studio.
- Revisá especialmente `MegCamStreamController.kt`: dependiendo de la versión menor exacta de RootEncoder, `setZoom(Float)` puede requerir usar `MotionEvent` o el método `camera.setZoom(zoom)` de Camera2.
- El selector de imágenes de escudos, patrocinadores (hasta 6) y pantallas de pausa (hasta 4) está listo en el modelo y renderizador OpenGL (`ScoreboardOverlayRenderer.kt`); la interfaz web de MegCam también incluye carga interactiva completa de escudos, logos y pantallas de pausa.
