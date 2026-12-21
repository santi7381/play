# StreamVault (IPTV · Xtream Codes) — Capacitor + GitHub Actions

Cliente IPTV para Android. **No lleva credenciales en el código**: al abrir la app
introduces servidor, usuario y contraseña y se guardan solo en el dispositivo.

## Cómo obtener el APK

1. Crea un repositorio en GitHub (puede ser **privado**).
2. Sube TODO el contenido de esta carpeta (incluida `.github/`).
   - Recomendado desde terminal:
     ```
     git init
     git add .
     git commit -m "StreamVault"
     git branch -M main
     git remote add origin https://github.com/TU_USUARIO/TU_REPO.git
     git push -u origin main
     ```
   - Si usas la web de GitHub, la carpeta oculta `.github` a veces no se sube al arrastrar:
     crea a mano el archivo `.github/workflows/build-apk.yml` (botón *Add file → Create new file*).
3. Entra en la pestaña **Actions** → *Build APK*. Se lanza solo con cada push; también con *Run workflow*.
4. Al terminar (≈5-8 min), el APK (`StreamVault.apk`) aparece en **Releases** y también como artefacto **StreamVault-APK** dentro de la ejecución.
5. Instala el APK en el móvil (permitir "orígenes desconocidos").

## Estructura

- `index.html` — toda la app (HTML/CSS/JS); es la fuente de verdad. `www/index.html` es su copia para Capacitor: edita solo el de la raíz y copia el resultado a `www/` antes de subir (deben quedar idénticos).
- `plugins/chromecast/` — plugin nativo local de Chromecast (Google Cast SDK, receptor por defecto). Capacitor lo descubre solo al sincronizar.
- `plugins/nativeplayer/` — reproductor nativo Media3/ExoPlayer: pistas de audio/subtítulos, PiP, doble toque ±10s y Cast. El reproductor web (Video.js) queda de respaldo.
- `capacitor.config.json` — configuración (HTTP permitido; las peticiones usan `fetch` del WebView y HTTP nativo solo como respaldo)
- `android-overlay/java/` — plugin nativo "ExternalPlayer" (abre VLC / MX Player) y `MainActivity`
- `.github/workflows/build-apk.yml` — compila el APK en la nube

La carpeta `android/` se genera en cada build, por eso no se sube.

## Cambios respecto al HTML original

- Pantalla de login/config; credenciales en `localStorage`; botón de usuario (arriba a la derecha) = cerrar sesión.
- Añadida `loadMore()` (faltaba y rompía "Cargar más").
- Peticiones a la API por HTTP nativo (sin CORS) y `usesCleartextTraffic` para servidores `http://`.
- Botón **▶ Externo** en el reproductor y en la pantalla de error (VLC / MX Player) para MKV con AC3/DTS.
- Botón **Cast** en el reproductor: envía películas/series (y directo HLS) a un Chromecast con el SDK nativo de Google Cast, retomando la posición y con controles de pausa/±10s/detener. El receptor de Chromecast solo admite ciertos formatos (MP4 H.264/AAC, HLS, WebM); MKV con AC3/DTS suele fallar y para eso sigue el botón **▶ Externo**.
- Botón Atrás de Android: cierra reproductor → modal → vuelve a Inicio → sale.
- "Seguir viendo" ahora también funciona con episodios de series; textos escapados contra inyección HTML.
- Favoritos con id por tipo (antes un canal y una película podían colisionar).

## Si algo falla al reproducir

- Live/películas no arrancan: pulsa **▶ Externo**.
- Si el servidor usa HTTPS con certificado raro, puede fallar la API: prueba con `http://` si tu proveedor lo ofrece.
