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
4. Al terminar (≈5-8 min), abre la ejecución y descarga el artefacto **StreamVault-APK** (zip con `app-debug.apk`).
5. Instala el APK en el móvil (permitir "orígenes desconocidos").

## Estructura

- `www/index.html` — toda la app (HTML/CSS/JS)
- `capacitor.config.json` — configuración (HTTP permitido, plugin HTTP nativo para evitar CORS)
- `android-overlay/java/` — plugin nativo "ExternalPlayer" (abre VLC / MX Player) y `MainActivity`
- `.github/workflows/build-apk.yml` — compila el APK en la nube

La carpeta `android/` se genera en cada build, por eso no se sube.

## Cambios respecto al HTML original

- Pantalla de login/config; credenciales en `localStorage`; botón de usuario (arriba a la derecha) = cerrar sesión.
- Añadida `loadMore()` (faltaba y rompía "Cargar más").
- Peticiones a la API por HTTP nativo (sin CORS) y `usesCleartextTraffic` para servidores `http://`.
- Botón **▶ Externo** en el reproductor y en la pantalla de error (VLC / MX Player) para MKV con AC3/DTS.
- Eliminado el código de Chromecast (el SDK de Google Cast no funciona dentro de un WebView). Para emitir a la TV usa VLC o MX Player desde "Externo".
- Botón Atrás de Android: cierra reproductor → modal → vuelve a Inicio → sale.
- "Seguir viendo" ahora también funciona con episodios de series; textos escapados contra inyección HTML.
- Favoritos con id por tipo (antes un canal y una película podían colisionar).

## Si algo falla al reproducir

- Live/películas no arrancan: pulsa **▶ Externo**.
- Si el servidor usa HTTPS con certificado raro, puede fallar la API: prueba con `http://` si tu proveedor lo ofrece.
